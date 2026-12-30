package com.example.nearby

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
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
import androidx.annotation.RequiresApi
import com.example.mesh.BleLink
import com.example.mesh.hex
import com.example.mesh.unhex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID

/** Which phones can do it, and what Android wants allowed. Both ways need Android 10. */
object NearSupport {
    fun bluetooth(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    fun wifi(context: Context) = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)

    fun permissions(way: Way): List<String> = when {
        way == Way.BLUETOOTH && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
        way == Way.WIFI && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> listOf(Manifest.permission.NEARBY_WIFI_DEVICES)
        else -> listOf(Manifest.permission.ACCESS_FINE_LOCATION)
    }
    fun allowed(context: Context, way: Way) = permissions(way).all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
    /** Before Android 12 (Wi-Fi: 13), a phone finds nothing while location is off, and does not say so. */
    fun needsLocation(context: Context, way: Way) =
        Build.VERSION.SDK_INT < (if (way == Way.BLUETOOTH) Build.VERSION_CODES.S else Build.VERSION_CODES.TIRAMISU) &&
            (context.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager)?.isLocationEnabled == false
    const val LOCATION_OFF = "Turn on location in Android's settings: this version of Android finds no phones without it."
    const val NOT_ALLOWED = "Android does not let Ready find nearby phones. Turn this off and on again to be asked."
}

/** What a phone says of itself over Bluetooth, for anyone to hear: how to connect, a passing tag, and a mark that only the family can check. */
class NearAdvert(val psm: Int, val tag: String, val mark: String) {
    fun bytes(): ByteArray = byteArrayOf((psm shr 8).toByte(), psm.toByte()) + tag.unhex() + mark.unhex()
    companion object {
        fun parse(b: ByteArray?): NearAdvert? = b?.takeIf { it.size == 12 }?.let { NearAdvert(((it[0].toInt() and 0xFF) shl 8) or (it[1].toInt() and 0xFF), it.copyOfRange(2, 8).hex(), it.copyOfRange(8, 12).hex()) }
    }
}

/** Finds phones with Bluetooth LE and connects to them without pairing (L2CAP channels). */
@SuppressLint("MissingPermission")
@RequiresApi(Build.VERSION_CODES.Q)
class NearBluetooth(private val context: Context, private val nearby: Nearby) {
    private val service = ParcelUuid(UUID.fromString("5c0f1d6e-7a3b-4a52-9d0e-52656164794e"))
    /** For phones of any family, next to the other. Its mark is the family's too, so that they do not meet twice. */
    private val openService = ParcelUuid(UUID.fromString("5c0f1d6e-7a3b-4a52-9d0e-52656164794f"))

    suspend fun run() {
        try {
            while (true) {
                val a = BleLink.adapter(context)
                nearby.problem(Way.BLUETOOTH, when {
                    a == null -> "This phone has no Bluetooth."
                    !NearSupport.allowed(context, Way.BLUETOOTH) -> NearSupport.NOT_ALLOWED
                    !a.isEnabled -> "Bluetooth is turned off."
                    NearSupport.needsLocation(context, Way.BLUETOOTH) -> NearSupport.LOCATION_OFF
                    else -> ""
                })
                if (a != null && a.isEnabled && NearSupport.allowed(context, Way.BLUETOOTH)) {
                    try { session(a) } catch (e: CancellationException) { throw e } catch (e: IOException) { nearby.problem(Way.BLUETOOTH, e.message ?: "Bluetooth stopped.") } catch (_: SecurityException) { nearby.problem(Way.BLUETOOTH, NearSupport.NOT_ALLOWED) }
                }
                delay(5_000)
            }
        } finally { nearby.problem(Way.BLUETOOTH, "") }
    }

    private class Seen(val since: Long) { var fails = 0; var notBefore = 0L }

    /** Until Bluetooth is turned off. */
    private suspend fun session(a: BluetoothAdapter) = coroutineScope {
        val server = a.listenUsingInsecureL2capChannel()
        // Not every phone has room for a second one. The family comes first.
        val openServer = if (nearby.relay) runCatching { a.listenUsingInsecureL2capChannel() }.getOrNull() else null
        val found = Channel<ScanResult>(64)
        launch { try { awaitCancellation() } finally { runCatching { server.close() }; runCatching { openServer?.close() } } }
        if (openServer != null) launch(Dispatchers.IO) {
            while (true) {
                val s = try { openServer.accept() } catch (e: IOException) { if (isActive) throw e else break }
                if (nearby.count(Way.BLUETOOTH) >= MOST || nearby.strangers.value >= Nearby.MOST_OPEN) s.close() else this@coroutineScope.launch { nearby.run(stream(s, false), open = true) }
            }
        }
        launch(Dispatchers.IO) {
            while (true) {
                val s = try { server.accept() } catch (e: IOException) { if (isActive) throw e else break }
                if (nearby.count(Way.BLUETOOTH) >= MOST && !nearby.makeRoom(0)) s.close() else this@coroutineScope.launch { nearby.run(stream(s, false)) }
            }
        }
        launch {
            var off = NearSupport.needsLocation(context, Way.BLUETOOTH)
            while (true) {
                delay(5_000)
                if (!a.isEnabled) throw IOException("Bluetooth is turned off.")
                nearby.forgetOtherKey()
                val now = NearSupport.needsLocation(context, Way.BLUETOOTH)
                if (now != off) { off = now; nearby.problem(Way.BLUETOOTH, if (now) NearSupport.LOCATION_OFF else "") }
            }
        }
        launch {
            // Android quietly slows down a search that lasts half an hour, so both start again before.
            while (true) {
                val tag = nearby.newTag()
                val scan = object : ScanCallback() {
                    override fun onScanResult(type: Int, r: ScanResult) { found.trySend(r) }
                    override fun onScanFailed(code: Int) { nearby.problem(Way.BLUETOOTH, "Bluetooth could not search ($code).") }
                }
                val advert = object : AdvertiseCallback() {
                    override fun onStartFailure(code: Int) { nearby.problem(Way.BLUETOOTH, "Other phones may not find this one by Bluetooth ($code).") }
                }
                // Some phones cannot announce themselves. They still find others.
                val speaker = a.bluetoothLeAdvertiser
                val openAdvert = object : AdvertiseCallback() {}
                try {
                    speaker?.startAdvertising(
                        AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_BALANCED).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).build(),
                        AdvertiseData.Builder().addServiceUuid(service).build(),
                        AdvertiseData.Builder().addServiceData(service, NearAdvert(server.psm, tag, nearby.mark(tag)).bytes()).build(), advert
                    )
                    if (openServer != null) speaker?.startAdvertising(
                        AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_POWER).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(true).build(),
                        AdvertiseData.Builder().addServiceUuid(openService).build(),
                        AdvertiseData.Builder().addServiceData(openService, NearAdvert(openServer.psm, tag, nearby.mark(tag)).bytes()).build(), openAdvert
                    )
                    (a.bluetoothLeScanner ?: throw IOException("Bluetooth is turned off.")).startScan(
                        listOfNotNull(service, openService.takeIf { nearby.relay }).map { ScanFilter.Builder().setServiceUuid(it).build() }, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build(), scan
                    )
                    delay(14 * 60_000L)
                } finally {
                    runCatching { a.bluetoothLeScanner?.stopScan(scan) }
                    runCatching { speaker?.stopAdvertising(advert) }
                    runCatching { speaker?.stopAdvertising(openAdvert) }
                }
            }
        }
        val seen = HashMap<String, Seen>()
        // One at a time: Android manages no more.
        for (r in found) {
            val forFamily = NearAdvert.parse(r.scanRecord?.getServiceData(service))
            val open = forFamily == null
            val advert = forFamily ?: NearAdvert.parse(r.scanRecord?.getServiceData(openService)) ?: continue
            if (forFamily != null && advert.mark != nearby.mark(advert.tag)) nearby.sawOtherKey()
            if (advert.tag == nearby.tag || nearby.isConnected(advert.tag) || (advert.mark == nearby.mark(advert.tag)) == open || open && !nearby.relay) continue
            val now = System.nanoTime() / 1_000_000
            if (seen.size > 200) seen.clear()
            val s = seen.getOrPut(advert.tag) { Seen(now) }
            // One of the two calls. The other only when that did not work, such as when it cannot hear this one.
            if (now < s.notBefore || nearby.tag > advert.tag && now - s.since < 25_000) continue
            // Among many strangers, each gets its turn, so that parcels spread.
            if (open && (nearby.strangers.value >= Nearby.MOST_OPEN || nearby.count(Way.BLUETOOTH) >= MOST) && !nearby.makeRoom(60_000)) continue
            if (!open && nearby.count(Way.BLUETOOTH) >= MOST && !nearby.makeRoom(0)) continue
            val socket = connect(r.device, advert.psm)
            s.fails = if (socket == null) s.fails + 1 else 0
            s.notBefore = System.nanoTime() / 1_000_000 + if (socket == null) (5_000L shl s.fails.coerceAtMost(4)) else if (open) 120_000L else 15_000L
            if (socket != null) launch { nearby.run(stream(socket, true), open) }
        }
    }

    private suspend fun connect(device: BluetoothDevice, psm: Int): BluetoothSocket? = coroutineScope {
        val s = try { device.createInsecureL2capChannel(psm) } catch (_: IOException) { return@coroutineScope null }
        // Closing it is the only way to end an attempt.
        val late = launch { var done = false; try { delay(15_000); done = true } finally { if (done || !s.isConnected) runCatching { s.close() } } }
        try { withContext(Dispatchers.IO) { s.connect() }; s } catch (_: IOException) { runCatching { s.close() }; null } finally { late.cancel() }
    }

    private fun stream(s: BluetoothSocket, outgoing: Boolean) = NearStream(Way.BLUETOOTH, outgoing, s.inputStream, s.outputStream) { s.close() }

    private companion object { /** Phones manage about seven connections, and one can be a radio. The others are reached through these. */ const val MOST = 5 }
}
