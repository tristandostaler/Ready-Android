package com.example.mesh

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket

/** Radios on the Wi-Fi this phone is on, with or without internet. */
object WifiRadios {
    const val PORT = 5000

    /** Wi-Fi and wired networks. The one Android uses by itself may be another: it prefers mobile data over a Wi-Fi without internet. */
    private fun local(context: Context): List<Pair<Network, LinkProperties>> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return emptyList()
        @Suppress("DEPRECATION") // the replacement only tells of networks to come
        return cm.allNetworks.filter { n -> cm.getNetworkCapabilities(n)?.let { c -> !c.hasTransport(NetworkCapabilities.TRANSPORT_VPN) && (c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || c.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) } == true }
            .mapNotNull { n -> cm.getLinkProperties(n)?.let { n to it } }
    }

    private fun bits(a: ByteArray) = a.fold(0) { v, b -> (v shl 8) or (b.toInt() and 0xFF) }

    /** Whether [a] is in the network of [own], whose first [prefix] bits are the network's. */
    fun near(a: ByteArray, own: ByteArray, prefix: Int): Boolean {
        if (a.size != 4 || own.size != 4 || prefix !in 1..32) return false
        return (bits(a) xor bits(own)) ushr (32 - prefix) == 0
    }

    /** The other addresses of a home network. Of a larger one, only the 254 around this phone. */
    fun neighbours(own: ByteArray, prefix: Int): List<String> {
        if (own.size != 4 || prefix > 30) return emptyList()
        val me = bits(own)
        val size = 1 shl (32 - prefix.coerceAtLeast(24))
        val first = me and (size - 1).inv()
        return (first + 1 until first + size - 1).filter { it != me }.map { a -> (3 downTo 0).joinToString(".") { "${(a ushr (it * 8)) and 0xFF}" } }
    }

    /** A connection to a radio, through the Wi-Fi when that is where it is. */
    fun connect(context: Context, address: RadioAddress, timeout: Int = 10_000): Socket {
        val nets = local(context)
        val target = try { InetAddress.getByName(address.host) } catch (e: IOException) {
            // Its name may only be known on the Wi-Fi.
            nets.firstNotNullOfOrNull { (n, _) -> runCatching { n.getByName(address.host) }.getOrNull() } ?: throw IOException("There is no ${address.host} on this network")
        }
        val on = nets.find { (_, p) -> p.linkAddresses.any { near(target.address, it.address.address, it.prefixLength) } }?.first
        return open(on, target, address.port, timeout)
    }

    private fun open(on: Network?, target: InetAddress, port: Int, timeout: Int): Socket {
        var s = Socket()
        // Some VPNs do not allow it: then it goes the usual way.
        if (on != null && runCatching { on.bindSocket(s) }.isFailure) { runCatching { s.close() }; s = Socket() }
        try { s.connect(InetSocketAddress(target, port), timeout) } catch (e: IOException) {
            runCatching { s.close() }
            throw IOException("The radio does not answer on the network. Is it on, and on the same Wi-Fi as this phone?")
        }
        return s
    }

    /** Asks every address around for a radio; gives each one's address and name. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun search(context: Context): Flow<Pair<String, String>> = channelFlow {
        val places = local(context).flatMap { (n, p) -> p.linkAddresses.filter { it.address is Inet4Address && !it.address.isLinkLocalAddress }.flatMap { a -> neighbours(a.address.address, a.prefixLength).map { n to it } } }
        if (places.isEmpty()) throw IOException("Connect this phone to the radio's Wi-Fi network first")
        for ((n, host) in places) launch {
            val s = try { open(n, InetAddress.getByName(host), PORT, 1500) } catch (_: IOException) { return@launch }
            nameOf(TcpLink { s })?.let { send(RadioAddress("tcp", "$host:$PORT").toString() to it) }
        }
    }.flowOn(Dispatchers.IO.limitedParallelism(48))

    /** The name of the radio at the other end; null when it is something else. */
    suspend fun nameOf(link: MeshLink): String? = try {
        withTimeoutOrNull(5000) {
            link.open()
            suspend fun answer(code: Int): ByteArray { while (true) link.frames.receive().let { if (it.isNotEmpty() && it[0].toInt() == code) return it } }
            link.send(MeshProtocol.deviceQuery()); answer(MeshProtocol.DEVICE_INFO)
            link.send(MeshProtocol.appStart("Ready")); MeshProtocol.readSelf(answer(MeshProtocol.SELF_INFO)).name.ifBlank { "MeshCore radio" }
        }
    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null } finally { link.close() }
}
