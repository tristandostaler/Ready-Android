package com.example.nearby

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.net.wifi.WifiNetworkSpecifier
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.annotation.RequiresApi
import com.example.mesh.RadioAddress
import com.example.mesh.WifiRadios
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.IOException
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** A Wi-Fi network that this phone makes, for others to join. It has no internet. */
class OwnWifi(val ssid: String, val password: String, private val end: () -> Unit) : Closeable { override fun close() { runCatching(end) } }

/** A network this phone joined for the length of a transfer. The app alone uses it. */
class JoinedWifi(val network: Network, private val end: () -> Unit) : Closeable { override fun close() { runCatching(end) } }

/** Getting two phones onto one network, without internet. */
class ShareNetwork(private val context: Context) {
    private val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    /** What keeps this phone from making a network; empty when nothing does. */
    fun problem(): String = when {
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || wifi == null -> "This phone cannot make its own Wi-Fi for this. Turn on its hotspot, or use a Wi-Fi that both phones are on."
        !NearSupport.allowed(context, Way.WIFI) -> "Allow Ready to use nearby devices, so that it can make a Wi-Fi network."
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && NearSupport.needsLocation(context, Way.WIFI) -> "Turn on location in Android's settings: this version of Android makes no Wi-Fi network without it."
        else -> ""
    }

    /** Makes a network. [onLost]: Android ended it. */
    @SuppressLint("MissingPermission")
    @RequiresApi(Build.VERSION_CODES.O)
    suspend fun host(onLost: () -> Unit): OwnWifi {
        val got = CompletableDeferred<WifiManager.LocalOnlyHotspotReservation?>()
        val refused = "Android did not make a Wi-Fi network. Turn off this phone's hotspot if it is on, or use a Wi-Fi that both phones are on."
        try {
            wifi!!.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(r: WifiManager.LocalOnlyHotspotReservation) { if (!got.complete(r)) r.close() }
                override fun onStopped() { if (!got.complete(null)) onLost() }
                override fun onFailed(reason: Int) { got.complete(null) }
            }, Handler(Looper.getMainLooper()))
        } catch (e: SecurityException) { throw IOException(problem().ifEmpty { "Android does not let Ready make a Wi-Fi network." }) } catch (e: IllegalStateException) { throw IOException(refused) }
        val r = try { withTimeoutOrNull(20_000) { got.await() } } finally { got.complete(null) } ?: throw IOException(refused)
        val (name, password) = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) r.softApConfiguration.let { name(it) to it.passphrase }
            else @Suppress("DEPRECATION") r.wifiConfiguration.let { it?.SSID to it?.preSharedKey }
        if (name.isNullOrEmpty()) { r.close(); throw IOException(refused) }
        return OwnWifi(name, password.orEmpty()) { r.close() }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun name(c: android.net.wifi.SoftApConfiguration): String? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) c.wifiSsid?.let { String(it.bytes) } else @Suppress("DEPRECATION") c.ssid

    /** Joins the network another phone made. Android asks the user first. Null when they said no, or it is out of reach. */
    @RequiresApi(Build.VERSION_CODES.Q)
    suspend fun join(ssid: String, password: String): JoinedWifi? {
        val cm = cm ?: return null
        val got = CompletableDeferred<Network?>()
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { got.complete(network) }
            override fun onUnavailable() { got.complete(null) }
        }
        val specifier = WifiNetworkSpecifier.Builder().setSsid(ssid).apply { if (password.isNotEmpty()) setWpa2Passphrase(password) }.build()
        val request = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(specifier).build()
        try { cm.requestNetwork(request, callback) } catch (e: RuntimeException) { throw IOException("Android did not let Ready join the other phone's Wi-Fi. Join it in Android's settings, then try again.") }
        var joined: Network? = null
        try { joined = withTimeoutOrNull(120_000) { got.await() } } finally { if (joined == null) runCatching { cm.unregisterNetworkCallback(callback) } }
        return joined?.let { JoinedWifi(it) { cm.unregisterNetworkCallback(callback) } }
    }

    /** A connection to the phone that shares; null when it is not on any network this phone is on. */
    fun reach(link: ShareLink, joined: JoinedWifi?): Socket? = link.hosts.firstNotNullOfOrNull { host ->
        try {
            if (joined == null) WifiRadios.connect(context, RadioAddress("tcp", "$host:${link.port}"), 3_000)
            else joined.network.socketFactory.createSocket().also { s -> try { s.connect(InetSocketAddress(host, link.port), 6_000) } catch (e: IOException) { runCatching { s.close() }; throw e } }
        } catch (_: IOException) { null }
    }

    companion object {
        /** Not where other phones are: mobile data, VPNs, Wi-Fi Direct of the family's phones. */
        private val NOT = Regex("^(rmnet|v4-rmnet|ccmni|pdp|ppp|tun|tap|ipsec|dummy|lo|p2p|wwan|clat|v4-).*")

        /** The addresses this phone has on local networks. */
        fun addresses(): List<String> = runCatching {
            NetworkInterface.getNetworkInterfaces().toList().filter { i -> !NOT.matches(i.name) && runCatching { i.isUp && !i.isLoopback }.getOrDefault(false) }
                // The one of the phone's own network is often called ap or swlan; both kinds can be there at once.
                .flatMap { i -> i.inetAddresses.toList().filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress } }.filter(ShareLink::isLocal).distinct()
        }.getOrDefault(emptyList())

        /** The addresses once the network the phone just made is among them; that one is first. */
        suspend fun addressesAfter(before: List<String>): List<String> {
            repeat(16) { addresses().let { now -> if (now.any { it !in before }) return now.sortedBy { it in before } }; delay(500) }
            return addresses()
        }
    }
}
