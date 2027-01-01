package com.example.bitchat

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import com.example.mesh.BleLink
import com.example.mesh.hex
import com.example.nearby.NearSupport
import com.example.nearby.Way
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/** Puts packets together again that came in more than one go, as iPhones send them. */
internal class BitFrames(private val clock: () -> Long = System::currentTimeMillis) {
    private var part = ByteArrayOutputStream(); private var need = 0; private var at = 0L
    /** The whole packet, once it is there. */
    fun add(b: ByteArray): ByteArray? {
        val now = clock()
        if (need > 0 && now - at > 2_000) reset()
        at = now
        if (BitPacket.length(b)?.let { it <= b.size } == true && (need == 0 || BitPacket.decode(b) != null)) { reset(); return b }
        if (need == 0) { need = BitPacket.length(b) ?: return null; if (need > MOST) { need = 0; return null } }
        part.write(b)
        if (part.size() < need) return null
        return part.toByteArray().also { reset() }
    }
    private fun reset() { part = ByteArrayOutputStream(); need = 0 }
    /** Everything larger comes in pieces. */
    private companion object { const val MOST = 4096 }
}

/** What goes out over one connection: one packet at a time, and those of files after all others. */
internal abstract class BitLine : BitLink {
    private val first = ArrayDeque<ByteArray>()
    private val later = ArrayDeque<ByteArray>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    @Volatile private var going: CompletableDeferred<Boolean>? = null
    @Volatile var closed = false; private set

    override fun send(packet: ByteArray, bulk: Boolean) {
        synchronized(first) { val q = if (bulk) later else first; q += packet; while (q.size > if (bulk) 1_500 else 200) q.removeFirst() }
        wake.trySend(Unit)
    }
    override fun close() { closed = true; wake.trySend(Unit); going?.complete(false) }
    /** Android is done with the last one. */
    fun done(ok: Boolean) { going?.complete(ok) }

    /** Gives a packet to Android; false when it cannot take it now. */
    protected abstract fun start(packet: ByteArray): Boolean

    /** Until the connection is closed or stuck. */
    suspend fun run() {
        while (!closed) {
            val p = synchronized(first) { first.removeFirstOrNull() ?: later.removeFirstOrNull() }
            if (p == null) { wake.receive(); continue }
            var tries = 0
            while (!closed) {
                val d = CompletableDeferred<Boolean>(); going = d
                if (start(p)) { if (withTimeoutOrNull(5_000) { d.await() } != true) closed = true; break }
                if (++tries > 50) { closed = true; break }
                delay(20)
            }
            going = null
        }
    }
}

/**
 * The way Bitchat phones meet: each shows itself and looks for others with Bluetooth LE, and is both the one that connects (GATT client) and the one that is connected to (server).
 * Packets go through one characteristic, by writing to it or by notification. Nothing is paired or encrypted at this level.
 */
@SuppressLint("MissingPermission")
class BitBluetooth(private val context: Context, private val mesh: BitMesh, private val problem: (String) -> Unit) {
    private val manager get() = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager

    suspend fun run() {
        try {
            while (true) {
                val a = BleLink.adapter(context)
                problem(when {
                    a == null || !supported(context) -> "This phone has no Bluetooth."
                    !NearSupport.allowed(context, Way.BLUETOOTH) -> NearSupport.NOT_ALLOWED
                    !a.isEnabled -> "Bluetooth is turned off."
                    NearSupport.needsLocation(context, Way.BLUETOOTH) -> NearSupport.LOCATION_OFF
                    else -> ""
                })
                if (a != null && a.isEnabled && NearSupport.allowed(context, Way.BLUETOOTH)) {
                    try { session(a) } catch (e: CancellationException) { throw e } catch (e: IOException) { problem(e.message ?: "Bluetooth stopped.") } catch (_: SecurityException) { problem(NearSupport.NOT_ALLOWED) }
                }
                delay(5_000)
            }
        } finally { problem("") }
    }

    /** Until Bluetooth is turned off. */
    private suspend fun session(a: BluetoothAdapter) = coroutineScope {
        val server = Server(this)
        val clients = ConcurrentHashMap<String, Client>()
        try {
            server.open()
            launch { while (true) { delay(5_000); if (!a.isEnabled) throw IOException("Bluetooth is turned off.") } }
            val found = Channel<ScanResult>(64)
            launch { lookAndShow(a, found) }
            val notBefore = HashMap<String, Long>(); val fails = HashMap<String, Int>()
            // One at a time: Android manages no more.
            for (r in found) {
                val at = r.device.address
                val id = r.scanRecord?.getServiceData(SERVICE_ID)?.takeIf { it.size == 8 }?.hex()
                val now = System.nanoTime() / 1_000_000
                if (notBefore.size > 300) { notBefore.clear(); fails.clear() }
                if (clients.containsKey(at) || server.has(at) || id == mesh.me.id || id != null && mesh.isConnected(id) || now < (notBefore[at] ?: 0)) continue
                // Too faint to last.
                if (r.rssi < -92 || clients.size >= OUT || clients.size + server.size >= MOST) continue
                val c = Client(r.device)
                clients[at] = c
                val ok = try { c.connect() } catch (e: Throwable) { c.end(); clients.remove(at); throw e }
                fails[at] = if (ok) 0 else (fails[at] ?: 0) + 1
                notBefore[at] = System.nanoTime() / 1_000_000 + if (ok) 10_000L else 5_000L shl fails.getValue(at).coerceAtMost(5)
                if (!ok) { c.end(); clients.remove(at); continue }
                launch {
                    mesh.attach(c)
                    try { c.run() } finally { mesh.detach(c); c.end(); clients.remove(at) }
                }
            }
        } finally { clients.values.forEach { it.end() }; server.end() }
    }

    private suspend fun lookAndShow(a: BluetoothAdapter, found: Channel<ScanResult>) {
        // Android quietly slows down a search that lasts half an hour, so both start again before.
        while (true) {
            val scan = object : ScanCallback() {
                override fun onScanResult(type: Int, r: ScanResult) { found.trySend(r) }
                override fun onScanFailed(code: Int) { problem("Bluetooth could not search ($code).") }
            }
            val advert = object : AdvertiseCallback() {
                override fun onStartFailure(code: Int) { problem("Other phones may not find this one by Bluetooth ($code).") }
            }
            // Some phones cannot show themselves. They still find others.
            val speaker = a.bluetoothLeAdvertiser
            try {
                speaker?.startAdvertising(
                    AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM).setConnectable(true).build(),
                    AdvertiseData.Builder().addServiceUuid(SERVICE_ID).setIncludeDeviceName(false).build(),
                    // The same that is in every packet: it spares connecting twice.
                    AdvertiseData.Builder().addServiceData(SERVICE_ID, mesh.me.idBytes).setIncludeDeviceName(false).build(), advert
                )
                (a.bluetoothLeScanner ?: throw IOException("Bluetooth is turned off.")).startScan(
                    listOf(ScanFilter.Builder().setServiceUuid(SERVICE_ID).build()), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), scan
                )
                delay(14 * 60_000L)
            } finally {
                runCatching { a.bluetoothLeScanner?.stopScan(scan) }
                runCatching { speaker?.stopAdvertising(advert) }
            }
        }
    }

    // ---------------- this phone connects ----------------

    private inner class Client(private val device: BluetoothDevice) : BitLine() {
        @Volatile private var gatt: BluetoothGatt? = null
        @Volatile private var point: BluetoothGattCharacteristic? = null
        @Volatile private var mtu = 23
        private val frames = BitFrames()
        private val steps = Channel<Boolean>(Channel.UNLIMITED)
        // Android cuts what is longer than the connection takes into several writes by itself.
        override val room = BitPiece.ROOM

        private val callback = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
                if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) steps.trySend(true)
                else { steps.trySend(false); close() }
            }
            override fun onMtuChanged(g: BluetoothGatt, size: Int, status: Int) { if (status == BluetoothGatt.GATT_SUCCESS) mtu = size; steps.trySend(true) }
            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { steps.trySend(status == BluetoothGatt.GATT_SUCCESS) }
            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { steps.trySend(status == BluetoothGatt.GATT_SUCCESS) }
            override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) = done(status == BluetoothGatt.GATT_SUCCESS)
            @Deprecated("Before Android 13") @Suppress("DEPRECATION")
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) { if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) c.value?.let { take(it.clone()) } }
            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) = take(value)
        }
        private fun take(b: ByteArray) { synchronized(frames) { frames.add(b) }?.let { mesh.received(this, it) } }

        private suspend fun step(ms: Long, go: () -> Boolean): Boolean { while (steps.tryReceive().isSuccess) Unit; return go() && withTimeoutOrNull(ms) { steps.receive() } == true }

        /** Makes the connection ready for packets. */
        suspend fun connect(): Boolean {
            if (!step(12_000) { device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE).also { gatt = it } != null }) return false
            val g = gatt ?: return false
            // Some phones fail when asked at once.
            delay(200)
            step(3_000) { g.requestMtu(517) }
            if (closed || !step(10_000) { g.discoverServices() }) return false
            val c = g.getService(SERVICE)?.getCharacteristic(POINT) ?: return false
            val d = c.getDescriptor(NOTIFY) ?: return false
            if (!g.setCharacteristicNotification(c, true)) return false
            var ok = false
            for (i in 0 until 5) { if (closed) return false; ok = step(3_000) { subscribe(g, d) }; if (ok) break; delay(150) }
            if (!ok) return false
            point = c
            delay(200)
            return !closed
        }
        private fun subscribe(g: BluetoothGatt, d: BluetoothGattDescriptor): Boolean = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) == BluetoothStatusCodes.SUCCESS
            else @Suppress("DEPRECATION") { d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE; g.writeDescriptor(d) }

        override fun start(packet: ByteArray): Boolean {
            val g = gatt ?: return false; val c = point ?: return false
            val how = if (packet.size <= mtu - 3) BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE else BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) g.writeCharacteristic(c, packet, how) == BluetoothStatusCodes.SUCCESS
                else @Suppress("DEPRECATION") { c.writeType = how; c.value = packet; g.writeCharacteristic(c) }
            } catch (_: SecurityException) { false }
        }
        fun end() { close(); gatt?.let { g -> gatt = null; runCatching { g.disconnect() }; runCatching { g.close() } } }
    }

    // ---------------- others connect ----------------

    private inner class Server(private val scope: CoroutineScope) {
        private lateinit var gatt: BluetoothGattServer
        private val sides = ConcurrentHashMap<String, Side>()
        val size get() = sides.size
        fun has(address: String) = sides.containsKey(address)

        private inner class Side(val device: BluetoothDevice) : BitLine() {
            @Volatile var mtu = 23
            override val room get() = minOf(BitPiece.ROOM, mtu - 3)
            val frames = BitFrames()
            /** A long packet that is being written bit by bit. */
            var long: ByteArrayOutputStream? = null
            var job: Job? = null
            override fun start(packet: ByteArray): Boolean = try {
                val c = gatt.getService(SERVICE).getCharacteristic(POINT)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) gatt.notifyCharacteristicChanged(device, c, false, packet) == BluetoothStatusCodes.SUCCESS
                else @Suppress("DEPRECATION") { c.value = packet; gatt.notifyCharacteristicChanged(device, c, false) }
            } catch (_: SecurityException) { false }
            fun take(b: ByteArray) { synchronized(frames) { frames.add(b) }?.let { mesh.received(this, it) } }
        }

        private val ready = CompletableDeferred<Boolean>()
        private val callback = object : BluetoothGattServerCallback() {
            override fun onServiceAdded(status: Int, service: BluetoothGattService) { ready.complete(status == BluetoothGatt.GATT_SUCCESS) }
            override fun onConnectionStateChange(d: BluetoothDevice, status: Int, state: Int) {
                // Those this phone connected to show up here too: they only count once they subscribe.
                if (state == BluetoothProfile.STATE_DISCONNECTED) sides.remove(d.address)?.let { it.close(); it.job?.cancel() }
            }
            override fun onMtuChanged(d: BluetoothDevice, mtu: Int) { sides[d.address]?.mtu = mtu; if (sizes.size > 100) sizes.clear(); sizes[d.address] = mtu }
            override fun onNotificationSent(d: BluetoothDevice, status: Int) { sides[d.address]?.done(status == BluetoothGatt.GATT_SUCCESS) }
            override fun onDescriptorWriteRequest(d: BluetoothDevice, request: Int, descriptor: BluetoothGattDescriptor, prepared: Boolean, respond: Boolean, offset: Int, value: ByteArray?) {
                if (respond) runCatching { gatt.sendResponse(d, request, BluetoothGatt.GATT_SUCCESS, 0, null) }
                if (descriptor.uuid != NOTIFY || value == null || value.isEmpty()) return
                if (value[0].toInt() and 3 != 0) subscribed(d) else sides.remove(d.address)?.let { it.close(); it.job?.cancel() }
            }
            override fun onDescriptorReadRequest(d: BluetoothDevice, request: Int, offset: Int, descriptor: BluetoothGattDescriptor) {
                runCatching { gatt.sendResponse(d, request, BluetoothGatt.GATT_SUCCESS, 0, if (sides.containsKey(d.address)) BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE) }
            }
            override fun onCharacteristicReadRequest(d: BluetoothDevice, request: Int, offset: Int, c: BluetoothGattCharacteristic) { runCatching { gatt.sendResponse(d, request, BluetoothGatt.GATT_SUCCESS, 0, ByteArray(0)) } }
            override fun onCharacteristicWriteRequest(d: BluetoothDevice, request: Int, c: BluetoothGattCharacteristic, prepared: Boolean, respond: Boolean, offset: Int, value: ByteArray?) {
                if (respond) runCatching { gatt.sendResponse(d, request, BluetoothGatt.GATT_SUCCESS, offset, value) }
                val s = sides[d.address] ?: return
                if (value == null || c.uuid != POINT) return
                if (!prepared) { s.take(value); return }
                if (offset == 0) s.long = ByteArrayOutputStream()
                val l = s.long ?: return
                if (offset == l.size() && offset + value.size <= 4096) l.write(value) else s.long = null
            }
            override fun onExecuteWrite(d: BluetoothDevice, request: Int, execute: Boolean) {
                runCatching { gatt.sendResponse(d, request, BluetoothGatt.GATT_SUCCESS, 0, null) }
                val s = sides[d.address] ?: return
                s.long?.toByteArray()?.takeIf { execute && it.isNotEmpty() }?.let(s::take)
                s.long = null
            }
        }
        private val sizes = ConcurrentHashMap<String, Int>()

        private fun subscribed(d: BluetoothDevice) {
            val s = Side(d).apply { mtu = sizes[d.address] ?: 23 }
            if (sides.size >= IN) { runCatching { gatt.cancelConnection(d) }; return }
            if (sides.putIfAbsent(d.address, s) != null) return
            s.job = scope.launch {
                try {
                    // They agree on a larger size about now; without one, nothing useful fits.
                    withTimeoutOrNull(3_000) { while (s.mtu < SMALLEST) delay(50) } ?: return@launch
                    delay(100)
                    mesh.attach(s)
                    s.run()
                } finally {
                    mesh.detach(s)
                    sides.remove(d.address, s)
                    runCatching { gatt.cancelConnection(d) }
                }
            }
        }

        suspend fun open() {
            gatt = manager?.openGattServer(context, callback) ?: throw IOException("Bluetooth could not start for Bitchat.")
            val c = BluetoothGattCharacteristic(
                POINT, BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            c.addDescriptor(BluetoothGattDescriptor(NOTIFY, BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE))
            val added = gatt.addService(BluetoothGattService(SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY).apply { addCharacteristic(c) })
            if (!added || withTimeoutOrNull(5_000) { ready.await() } != true) throw IOException("Bluetooth could not start for Bitchat.")
        }
        fun end() { if (::gatt.isInitialized) { sides.values.forEach { it.close() }; runCatching { gatt.clearServices() }; runCatching { gatt.close() } } }
    }

    companion object {
        private val SERVICE = UUID.fromString("F47B5E2D-4A9E-4C5A-9B3F-8E1D2C3A4B5C")
        private val SERVICE_ID = ParcelUuid(SERVICE)
        private val POINT = UUID.fromString("A1B2C3D4-E5F6-4A5B-8C9D-0E1F2A3B4C5D")
        private val NOTIFY = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
        /** Phones manage about seven connections; a radio and nearby phones need some too. */
        private const val OUT = 3
        private const val IN = 3
        private const val MOST = 5
        /** An announcement fits in pieces of this. */
        private const val SMALLEST = 100
        fun supported(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    }
}
