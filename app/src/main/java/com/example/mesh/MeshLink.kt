package com.example.mesh

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Build
import android.os.ParcelUuid
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Socket
import java.util.UUID

/** Where the radio is: `ble:<address>`, `usb:<vendor>:<product>` (hexadecimal) or `tcp:<host>:<port>`. */
data class RadioAddress(val kind: String, val target: String) {
    override fun toString() = "$kind:$target"
    val host get() = target.substringBeforeLast(':')
    val port get() = target.substringAfterLast(':').toIntOrNull() ?: 5000

    companion object {
        fun parse(s: String): RadioAddress? = s.split(':', limit = 2).takeIf { it.size == 2 && it[0] in setOf("ble", "usb", "tcp") && it[1].isNotBlank() }?.let { RadioAddress(it[0], it[1]) }

        /** What someone typed: `192.168.1.20`, `radio.local:5000`. Null when it cannot be an address. */
        fun network(typed: String): RadioAddress? {
            val t = typed.trim().removePrefix("tcp://").trimEnd('/')
            val host = t.substringBeforeLast(':', t)
            val port = if (':' in t) t.substringAfterLast(':').toIntOrNull() ?: return null else 5000
            if (host.isEmpty() || port !in 1..65535 || !host.matches(Regex("[A-Za-z0-9._-]+"))) return null
            return RadioAddress("tcp", "$host:$port")
        }
    }
}

/** Carries whole frames to and from a radio. */
interface MeshLink {
    /** Frames from the radio; closed, with the reason, when the connection is lost. */
    val frames: Channel<ByteArray>
    suspend fun open()
    suspend fun send(frame: ByteArray)
    fun close()
}

/** Finds the frames in bytes from a cable or the network: '>', length, data. Anything else is passed over. */
class FrameReader(private val longest: Int = 512, private val onFrame: (ByteArray) -> Unit) {
    private var at = 0
    private var size = 0
    private var frame = ByteArray(0)

    fun reset() { at = 0 }

    fun feed(bytes: ByteArray, count: Int = bytes.size) {
        for (i in 0 until count) {
            val b = bytes[i]
            when (at) {
                0 -> if (b == '>'.code.toByte()) at = 1
                1 -> { size = b.toInt() and 0xFF; at = 2 }
                2 -> {
                    val low = size
                    size = low or ((b.toInt() and 0xFF) shl 8)
                    if (size in 1..longest) { frame = ByteArray(size); at = 3 }
                    // Not a frame, but one can start in what was taken for its length.
                    else if (low == '>'.code) size = b.toInt() and 0xFF
                    else at = if (b == '>'.code.toByte()) 1 else 0
                }
                else -> {
                    frame[at - 3] = b
                    if (++at - 3 == size) { at = 0; onFrame(frame) }
                }
            }
        }
    }

    companion object {
        fun pack(frame: ByteArray) = byteArrayOf('<'.code.toByte(), frame.size.toByte(), (frame.size shr 8).toByte()) + frame
    }
}

/** A radio on the network: one with Wi-Fi firmware, or an app that shares its radio (RemoteTerm's virtual node). */
class TcpLink(private val connect: () -> Socket) : MeshLink {
    override val frames = Channel<ByteArray>(Channel.UNLIMITED)
    @Volatile private var socket: Socket? = null
    @Volatile private var closed = false

    override suspend fun open() = withContext(Dispatchers.IO) {
        val s = connect()
        socket = s
        if (closed) { s.close(); throw IOException("The connection was closed") }
        s.tcpNoDelay = true
        s.keepAlive = true
        Thread({
            val reader = FrameReader { frames.trySend(it) }
            val bytes = ByteArray(2048)
            try {
                val input = s.getInputStream()
                while (true) { val n = input.read(bytes); if (n < 0) break; reader.feed(bytes, n) }
            } catch (_: IOException) { }
            frames.close(IOException("The connection to the radio was lost"))
        }, "mesh-tcp").apply { isDaemon = true }.start()
    }

    override suspend fun send(frame: ByteArray) = withContext(Dispatchers.IO) {
        (socket ?: throw IOException("Not connected")).getOutputStream().run { write(FrameReader.pack(frame)); flush() }
    }

    override fun close() { closed = true; runCatching { socket?.close() }; frames.close() }
}

/** The way to a chosen radio. */
fun linkTo(context: Context, address: RadioAddress): MeshLink = when (address.kind) {
    "ble" -> BleLink(context, address.target)
    "usb" -> UsbLink(context, address)
    else -> TcpLink { WifiRadios.connect(context, address) }
}

/** What a kind of radio offers over Bluetooth: its service, where the phone writes and where the radio answers. [name]: for one that does not say its own. */
class BleKind(val service: UUID, val write: UUID, val answers: UUID, /** It wants to be paired, and whole frames in each packet. */ val pairs: Boolean, val name: String, val wrong: String, val refused: String)

/**
 * A radio over Bluetooth Low Energy. Android shows the pairing code prompt when the radio asks for one. [find]: looks for the radio first, for those with an address that Android
 * only knows how to call after it was heard.
 */
@SuppressLint("MissingPermission")
class BleLink(private val context: Context, private val address: String, private val kind: BleKind = MESHCORE, private val find: (suspend () -> BluetoothDevice)? = null) : MeshLink {
    override val frames = Channel<ByteArray>(Channel.UNLIMITED)
    private var gatt: BluetoothGatt? = null
    private var rx: BluetoothGattCharacteristic? = null
    private val writes = Mutex()
    // Android does one operation at a time and answers in the callback.
    @Volatile private var waiting: CompletableDeferred<Int>? = null
    private val connected = CompletableDeferred<Unit>()

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED) connected.complete(Unit)
            else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                val why = IOException(if (status == 0) "The radio disconnected" else "The Bluetooth connection to the radio was lost ($status)")
                connected.completeExceptionally(why)
                waiting?.completeExceptionally(why)
                frames.close(why)
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { waiting?.complete(status) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { waiting?.complete(status) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { waiting?.complete(status) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { waiting?.complete(status) }

        @Deprecated("Before Android 13")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) @Suppress("DEPRECATION") c.value?.let { frames.trySend(it.copyOf()) }
        }
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { frames.trySend(value.copyOf()) }
    }

    private suspend fun step(timeout: Long, start: () -> Boolean): Int {
        val done = CompletableDeferred<Int>()
        waiting = done
        try {
            if (!start()) return -1
            return withTimeoutOrNull(timeout) { done.await() } ?: -1
        } finally {
            waiting = null
        }
    }

    override suspend fun open() {
        val adapter = adapter(context) ?: throw IOException("This phone has no Bluetooth")
        if (!adapter.isEnabled) throw IOException("Bluetooth is turned off")
        val device = find?.invoke() ?: adapter.getRemoteDevice(address)
        val g = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE) ?: throw IOException("Bluetooth could not connect")
        gatt = g
        withTimeoutOrNull(20_000) { connected.await() } ?: throw IOException("The radio did not answer. Is it on and close enough?")
        // A frame is up to 176 bytes and must arrive whole.
        if (kind.pairs) step(5_000) { g.requestMtu(185) }
        if (step(15_000) { g.discoverServices() } != 0) throw IOException("The radio's Bluetooth service could not be read")
        val service = g.getService(kind.service) ?: throw IOException(kind.wrong)
        rx = service.getCharacteristic(kind.write) ?: throw IOException(kind.wrong)
        val tx = service.getCharacteristic(kind.answers) ?: throw IOException(kind.wrong)
        // Pair first when the radio is new: it refuses to talk before.
        if (kind.pairs && device.bondState != BluetoothDevice.BOND_BONDED && device.createBond()) {
            withTimeoutOrNull(60_000) {
                delay(500)
                while (device.bondState == BluetoothDevice.BOND_BONDING) delay(300)
            }
        }
        g.setCharacteristicNotification(tx, true)
        val config = tx.getDescriptor(CONFIG) ?: throw IOException("The radio cannot send to this phone")
        var status = -1
        for (attempt in 1..3) {
            status = step(30_000) { write(g, config) }
            if (status == 0) break
            delay(1000)
        }
        if (status != 0) throw IOException(kind.refused)
    }

    private fun write(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
        else @Suppress("DEPRECATION") { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }

    override suspend fun send(frame: ByteArray) = writes.withLock {
        val g = gatt ?: throw IOException("Not connected")
        val c = rx ?: throw IOException("Not connected")
        // Some only take it without an answer.
        val type = if (c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0) BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        val status = step(10_000) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeCharacteristic(c, frame, type) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") { c.writeType = type; c.value = frame; g.writeCharacteristic(c) }
        }
        if (status != 0) throw IOException("The radio did not take the message ($status)")
    }

    override fun close() {
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
        frames.close()
    }

    companion object {
        val SERVICE: UUID = UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e")
        private val RX = UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e")
        private val TX = UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e")
        val MESHCORE = BleKind(
            SERVICE, RX, TX, pairs = true, "MeshCore radio", "This device is not a MeshCore companion radio",
            "The radio refused the connection. Pair it again with the code it shows (often 123456), and close other apps that use it."
        )
        private val CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        fun adapter(context: Context): BluetoothAdapter? = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter

        /** What Android wants allowed before Bluetooth can be used. */
        val PERMISSIONS = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) arrayOf(android.Manifest.permission.BLUETOOTH_SCAN, android.Manifest.permission.BLUETOOTH_CONNECT)
        else arrayOf(android.Manifest.permission.ACCESS_FINE_LOCATION)

        fun allowed(context: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED

        /** Radios nearby, as address and name, each time one is heard. */
        fun scan(context: Context, kind: BleKind = MESHCORE): Flow<Pair<String, String>> = devices(context, kind).map { (d, name) -> d.address to name }

        fun devices(context: Context, kind: BleKind): Flow<Pair<BluetoothDevice, String>> = callbackFlow {
            val scanner = adapter(context)?.takeIf { it.isEnabled }?.bluetoothLeScanner ?: throw IOException("Turn on Bluetooth first")
            val cb = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) { trySend(r.device to (r.scanRecord?.deviceName ?: runCatching { r.device.name }.getOrNull() ?: kind.name)) }
                override fun onScanFailed(code: Int) { close(IOException("Bluetooth could not search ($code)")) }
            }
            scanner.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(kind.service)).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb
            )
            awaitClose { runCatching { scanner.stopScan(cb) } }
        }
    }
}
