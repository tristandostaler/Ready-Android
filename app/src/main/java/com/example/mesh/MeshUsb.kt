package com.example.mesh

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbRequest
import android.os.Build
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.nio.ByteBuffer

/**
 * The serial chips of LoRa boards, and what each must be told: 115200 baud, 8N1. The commands follow the drivers of
 * github.com/mik3y/usb-serial-for-android (MIT licence).
 *
 * DTR and RTS always get the same value: on many ESP32 boards, two different ones reset the board or hold down its button.
 */
enum class UsbChip {
    /** Boards that speak USB themselves (nRF52, ESP32-S3), and the CH9102 and CH343. */
    CDC {
        override fun setUp(control: UsbControl, port: Int) {
            control.need(0x21, 0x20, 0, port, ByteWriter().u32(BAUD.toLong()).u8(0).u8(0).u8(8).done())
            // An nRF52 only talks to a computer that raised DTR.
            control.need(0x21, 0x22, 3, port)
        }
        override fun release(control: UsbControl, port: Int) { control.send(0x21, 0x22, 0, port, null) }
    },
    CP210X {
        override fun setUp(control: UsbControl, port: Int) {
            control.need(0x41, 0x00, 1, port)
            control.need(0x41, 0x07, 0x300, port)
            control.need(0x41, 0x13, 0, port, ByteArray(16))
            control.need(0x41, 0x1E, 0, port, ByteWriter().u32(BAUD.toLong()).done())
            control.need(0x41, 0x03, 0x0800, port)
        }
        override fun release(control: UsbControl, port: Int) { control.send(0x41, 0x00, 0, port, null) }
    },
    CH34X {
        override fun setUp(control: UsbControl, port: Int) {
            control.need(0xC0, 0x5F, 0, 0, ByteArray(2))
            control.need(0x40, 0xA1, 0, 0)
            speed(control)
            control.need(0xC0, 0x95, 0x2518, 0, ByteArray(2))
            control.need(0x40, 0x9A, 0x2518, 0xC3)
            control.need(0xC0, 0x95, 0x0706, 0, ByteArray(2))
            control.need(0x40, 0xA1, 0x501F, 0xD90A)
            speed(control)
            // The lines are inverted: all ones is off.
            control.need(0x40, 0xA4, 0xFFFF, 0)
            control.need(0x40, 0x9A, 0x2727, 0)
        }
        private fun speed(control: UsbControl) {
            val factor = 0x10000 - 1532620800 / BAUD
            control.need(0x40, 0x9A, 0x1312, (factor and 0xFF00) or 0x83)
            control.need(0x40, 0x9A, 0x0F2C, factor and 0xFF)
        }
    };

    abstract fun setUp(control: UsbControl, port: Int)
    open fun release(control: UsbControl, port: Int) {}

    companion object {
        const val BAUD = 115200

        /** By its numbers; [serial]: it says itself that it is a serial port. Null when it is something else. */
        fun of(vendor: Int, product: Int, serial: Boolean): UsbChip? = when {
            vendor == 0x10C4 && product in setOf(0xEA60, 0xEA63, 0xEA70, 0xEA71) -> CP210X
            vendor == 0x1A86 && product in setOf(0x5523, 0x7522, 0x7523) -> CH34X
            serial -> CDC
            else -> null
        }
    }
}

/** A control transfer: the count of bytes moved, negative when it failed. */
fun interface UsbControl {
    fun send(type: Int, request: Int, value: Int, index: Int, data: ByteArray?): Int
    fun need(type: Int, request: Int, value: Int, index: Int, data: ByteArray? = null) {
        if (send(type, request, value, index, data) < 0) throw IOException("The USB connection to the radio could not be set up")
    }
}

/** An open serial port. */
interface UsbPort {
    /** Waits for bytes. Null when the port is gone. */
    fun read(): ByteArray?
    fun write(data: ByteArray)
    fun close()
}

/** A radio on a USB cable, with MeshCore's companion firmware for USB. Frames are as over the network. */
class UsbLink(private val connect: suspend () -> UsbPort) : MeshLink {
    constructor(context: Context, address: RadioAddress) : this({ UsbRadios.open(context, address) })

    override val frames = Channel<ByteArray>(Channel.UNLIMITED)
    @Volatile private var port: UsbPort? = null

    override suspend fun open() = withContext(Dispatchers.IO) {
        val p = connect()
        port = p
        Thread({
            // Debug texts of the firmware can come between the frames.
            val reader = FrameReader(MeshProtocol.MAX_FRAME * 2) { frames.trySend(it) }
            var last = System.nanoTime()
            try {
                while (true) {
                    val bytes = p.read() ?: break
                    val now = System.nanoTime()
                    // A frame comes in one go: after a pause, what is left was not one.
                    if (now - last > 1_000_000_000L) reader.reset()
                    last = now
                    reader.feed(bytes)
                }
            } catch (_: Exception) { }
            frames.close(IOException("The radio was unplugged"))
        }, "mesh-usb").apply { isDaemon = true }.start()
    }

    override suspend fun send(frame: ByteArray) = withContext(Dispatchers.IO) { (port ?: throw IOException("Not connected")).write(FrameReader.pack(frame)) }

    override fun close() { port?.close(); port = null; frames.close() }
}

/** The radios plugged into this phone. */
object UsbRadios {
    data class Plugged(val address: RadioAddress, val name: String, val device: UsbDevice)

    private const val ALLOWED = "com.example.USB_RADIO_ALLOWED"
    private fun manager(context: Context) = context.getSystemService(Context.USB_SERVICE) as? UsbManager

    fun supported(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_USB_HOST)

    private fun UsbDevice.interfaces() = (0 until interfaceCount).map(::getInterface)
    private fun UsbInterface.bulk(direction: Int) = (0 until endpointCount).map(::getEndpoint).find { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == direction }
    private fun chip(d: UsbDevice) = UsbChip.of(d.vendorId, d.productId, d.interfaces().any { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA && it.bulk(UsbConstants.USB_DIR_IN) != null })
    private fun addressOf(d: UsbDevice) = RadioAddress("usb", "%04x:%04x".format(d.vendorId, d.productId))

    fun list(context: Context): List<Plugged> = runCatching { manager(context)?.deviceList?.values.orEmpty() }.getOrDefault(emptyList())
        .filter { chip(it) != null }.map { Plugged(addressOf(it), it.productName?.trim()?.ifEmpty { null } ?: "USB radio", it) }

    /** What is plugged in, now and each time something is plugged in or out. */
    fun follow(context: Context): Flow<List<Plugged>> = callbackFlow {
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { trySend(list(context)) } }
        ContextCompat.registerReceiver(context, r, IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED).apply { addAction(UsbManager.ACTION_USB_DEVICE_DETACHED) }, ContextCompat.RECEIVER_EXPORTED)
        trySend(list(context))
        awaitClose { context.unregisterReceiver(r) }
    }.conflate()

    /** Has Android ask whether Ready may use the radio, unless it may already. */
    suspend fun allow(context: Context, device: UsbDevice): Boolean {
        val m = manager(context) ?: return false
        if (m.hasPermission(device)) return true
        val answered = CompletableDeferred<Unit>()
        val r = object : BroadcastReceiver() { override fun onReceive(c: Context, i: Intent) { answered.complete(Unit) } }
        ContextCompat.registerReceiver(context, r, IntentFilter(ALLOWED), ContextCompat.RECEIVER_NOT_EXPORTED)
        try {
            // Android adds its answer to the intent.
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            m.requestPermission(device, PendingIntent.getBroadcast(context, 0, Intent(ALLOWED).setPackage(context.packageName), flags))
            withTimeoutOrNull(120_000) { answered.await() }
            return m.hasPermission(device)
        } finally { context.unregisterReceiver(r) }
    }

    /** [allow] for the radio of [address], when it is plugged in. */
    suspend fun allow(context: Context, address: RadioAddress): Boolean = list(context).find { it.address == address }?.let { allow(context, it.device) } ?: false

    /**
     * Whether Android offers to open Ready when a radio is plugged in. That is also how it remembers the permission, which otherwise ends when the
     * cable comes out. Only for whoever uses a USB radio: other apps use the same chips.
     */
    fun openWhenPlugged(context: Context, on: Boolean) {
        val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        val name = ComponentName(context, "com.example.UsbRadioPlugged")
        runCatching { if (context.packageManager.getComponentEnabledSetting(name) != state) context.packageManager.setComponentEnabledSetting(name, state, PackageManager.DONT_KILL_APP) }
    }

    fun open(context: Context, address: RadioAddress): UsbPort {
        val m = manager(context) ?: throw IOException("This phone cannot use USB devices")
        val all = list(context).filter { it.address == address }.map { it.device }
        val d = all.find(m::hasPermission) ?: throw IOException(if (all.isEmpty()) "The radio is not plugged in" else "Android does not let Ready use the radio yet. Tap \"Try again\" in Messages, under Radio and family channel.")
        val chip = chip(d)!!
        val parts = d.interfaces()
        val data = (if (chip == UsbChip.CDC) parts.find { it.interfaceClass == UsbConstants.USB_CLASS_CDC_DATA && it.bulk(UsbConstants.USB_DIR_IN) != null } else parts.find { it.bulk(UsbConstants.USB_DIR_IN) != null })
            ?: throw IOException("This USB device is not a radio that Ready knows")
        val control = if (chip == UsbChip.CDC) parts.lastOrNull { it.interfaceClass == UsbConstants.USB_CLASS_COMM && it.id < data.id } ?: data else data
        val input = data.bulk(UsbConstants.USB_DIR_IN)
        val output = data.bulk(UsbConstants.USB_DIR_OUT)
        if (input == null || output == null) throw IOException("This USB device is not a radio that Ready knows")
        val c = m.openDevice(d) ?: throw IOException("The radio's USB port could not be opened")
        try {
            for (i in setOf(control, data)) if (!c.claimInterface(i, true)) throw IOException("Another app uses the radio's USB port")
            val port = AndroidUsbPort(c, chip, setOf(control, data), control.id, input, output)
            chip.setUp(port.control, control.id)
            return port
        } catch (e: IOException) { c.close(); throw e }
    }
}

private class AndroidUsbPort(
    private val c: UsbDeviceConnection, private val chip: UsbChip, private val claimed: Set<UsbInterface>, private val number: Int,
    private val input: UsbEndpoint, private val output: UsbEndpoint
) : UsbPort {
    val control = UsbControl { type, request, value, index, data -> c.controlTransfer(type, request, value, index, data, data?.size ?: 0, 2000) }
    @Volatile private var closed = false
    // Not bulkTransfer: with a timeout it can lose bytes, and without one it cannot be ended.
    private val request = UsbRequest().apply { if (!initialize(c, input)) throw IOException("The radio's USB port could not be read") }
    private val buffer = ByteBuffer.allocate(maxOf(input.maxPacketSize, 64) * 4)

    override fun read(): ByteArray? {
        while (!closed) {
            buffer.clear()
            @Suppress("DEPRECATION") // the newer one needs Android 8
            if (!request.queue(buffer, buffer.capacity())) return null
            if (c.requestWait() == null || closed) return null
            val n = buffer.position()
            if (n > 0) return buffer.array().copyOf(n)
            // Nothing: an empty packet, or the cable is out. The device's status tells.
            if (control.send(0x80, 0, 0, 0, ByteArray(2)) < 0) return null
        }
        return null
    }

    @Synchronized
    override fun write(data: ByteArray) {
        var done = 0
        while (done < data.size) {
            val n = if (closed) -1 else c.bulkTransfer(output, data, done, data.size - done, 3000)
            if (n <= 0) throw IOException("The radio did not take the message")
            done += n
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { request.cancel() }
        runCatching { chip.release(control, number) }
        claimed.forEach { runCatching { c.releaseInterface(it) } }
        runCatching { c.close() }
    }
}
