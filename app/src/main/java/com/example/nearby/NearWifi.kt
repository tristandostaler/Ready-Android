package com.example.nearby

import com.example.mesh.hex
import android.annotation.SuppressLint
import android.content.Context
import android.net.wifi.WifiManager
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pGroup
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Looper
import androidx.annotation.RequiresApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Phones connected by Wi-Fi without a router (Wi-Fi Direct). The name and password of the network come from the family's key, so that the phones find and join it
 * without anyone being asked. One of them holds the network; a phone that finds none starts it, and now and then looks again when nobody comes.
 */
@SuppressLint("MissingPermission")
@RequiresApi(Build.VERSION_CODES.Q)
class NearWifi(private val context: Context, private val nearby: Nearby) {
    private val manager = context.getSystemService(Context.WIFI_P2P_SERVICE) as? WifiP2pManager
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager

    suspend fun run() {
        val m = manager ?: return nearby.problem(Way.WIFI, "This phone has no Wi-Fi Direct.")
        val c = m.initialize(context, Looper.getMainLooper(), null) ?: return nearby.problem(Way.WIFI, "Wi-Fi Direct could not start.")
        val (name, password) = network(nearby.family())
        val config = WifiP2pConfig.Builder().setNetworkName(name).setPassphrase(password).build()
        var alone = 0
        try {
            while (true) {
                val group = if (NearSupport.allowed(context, Way.WIFI)) group(m, c) else null
                val why = when {
                    !NearSupport.allowed(context, Way.WIFI) -> NearSupport.NOT_ALLOWED
                    wifi?.isWifiEnabled == false -> "Wi-Fi is turned off."
                    NearSupport.needsLocation(context, Way.WIFI) -> NearSupport.LOCATION_OFF
                    // Such as casting to a television.
                    group != null && group.networkName != name -> "Something else uses Wi-Fi Direct now."
                    else -> ""
                }
                nearby.problem(Way.WIFI, why)
                if (why.isNotEmpty()) { delay(15_000); continue }
                try {
                    // Left by an earlier run.
                    if (group != null) ask { m.removeGroup(c, it) }
                    val info = if (ask { m.connect(c, config, it) }) joined(m, c) else null
                    if (info != null && !info.isGroupOwner) { alone = 0; member(info.groupOwnerAddress) }
                    else {
                        ask { m.cancelConnect(c, it) }
                        if (info == null && !ask { m.createGroup(c, config, it) }) { nearby.problem(Way.WIFI, "Wi-Fi Direct could not start."); delay(20_000); continue }
                        // Two that start together both hold a network. They look again at different moments: soon at first, then less often.
                        val met = hold((20_000L..60_000L).random() * (1 + alone.coerceAtMost(5)))
                        alone = if (met) 0 else alone + 1
                    }
                } catch (e: IOException) { nearby.problem(Way.WIFI, e.message ?: "Wi-Fi Direct stopped.") } catch (_: SecurityException) { nearby.problem(Way.WIFI, NearSupport.NOT_ALLOWED) }
                ask { m.removeGroup(c, it) }
                delay(2_000)
            }
        } finally {
            withContext(NonCancellable) { runCatching { ask { m.cancelConnect(c, it) }; if (group(m, c)?.networkName == name) ask { m.removeGroup(c, it) } } }
            runCatching { c.close() }
            nearby.problem(Way.WIFI, "")
        }
    }

    /** Whether Android agreed. */
    private suspend fun ask(what: (WifiP2pManager.ActionListener) -> Unit): Boolean {
        val done = CompletableDeferred<Boolean>()
        what(object : WifiP2pManager.ActionListener {
            override fun onSuccess() { done.complete(true) }
            override fun onFailure(reason: Int) { done.complete(false) }
        })
        return withTimeoutOrNull(10_000) { done.await() } ?: false
    }

    private suspend fun group(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pGroup? {
        val got = CompletableDeferred<WifiP2pGroup?>()
        try { m.requestGroupInfo(c) { got.complete(it) } } catch (_: SecurityException) { return null }
        return withTimeoutOrNull(5_000) { got.await() }
    }

    /** The network, once this phone is in it. */
    private suspend fun joined(m: WifiP2pManager, c: WifiP2pManager.Channel): WifiP2pInfo? = withTimeoutOrNull(25_000) {
        while (true) {
            val got = CompletableDeferred<WifiP2pInfo?>()
            m.requestConnectionInfo(c) { got.complete(it) }
            val i = withTimeoutOrNull(5_000) { got.await() }
            if (i != null && i.groupFormed && i.groupOwnerAddress != null) return@withTimeoutOrNull i
            delay(1_000)
        }
        @Suppress("UNREACHABLE_CODE") null
    }

    /** In another phone's network, for as long as that phone answers. */
    private suspend fun member(holder: InetAddress) {
        var tries = 0
        while (tries < 4) {
            val s = Socket()
            val ok = withContext(Dispatchers.IO) { try { s.connect(InetSocketAddress(holder, PORT), 5_000); true } catch (_: IOException) { runCatching { s.close() }; false } }
            if (!ok) { tries++; delay(2_000); continue }
            val since = System.nanoTime()
            nearby.run(stream(s, true))
            tries = if (System.nanoTime() - since > 30_000_000_000L) 0 else tries + 1
            delay(2_000)
        }
    }

    /** Holds the network. Ends when nobody was there for [patience]. True when someone came. */
    private suspend fun hold(patience: Long): Boolean {
        val server = withContext(Dispatchers.IO) { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }
        var met = false
        coroutineScope {
            launch { try { awaitCancellation() } finally { runCatching { server.close() } } }
            launch(Dispatchers.IO) { while (true) { val s = try { server.accept() } catch (e: IOException) { if (isActive) throw e else break }; if (nearby.count(Way.WIFI) >= MOST) s.close() else this@coroutineScope.launch { nearby.run(stream(s, false)) } } }
            var quiet = System.nanoTime()
            while (System.nanoTime() - quiet < patience * 1_000_000) {
                delay(3_000)
                if (nearby.count(Way.WIFI) > 0) { met = true; quiet = System.nanoTime() }
                if (wifi?.isWifiEnabled == false) break
            }
            coroutineContext.cancelChildren()
        }
        return met
    }

    private fun stream(s: Socket, outgoing: Boolean): NearStream { s.tcpNoDelay = true; return NearStream(Way.WIFI, outgoing, s.getInputStream(), s.getOutputStream()) { s.close() } }

    companion object {
        private const val PORT = 47_391
        private const val MOST = 8

        /** Name and password. */
        fun network(family: ByteArray): Pair<String, String> {
            val h = NearCrypto.derive(family, "wifi").hex()
            return "DIRECT-${h.take(2)}-Ready-${h.substring(2, 8)}" to h.substring(8, 40)
        }
    }
}
