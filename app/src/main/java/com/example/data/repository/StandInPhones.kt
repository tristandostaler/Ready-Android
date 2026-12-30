package com.example.data.repository

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import com.example.data.local.ThemePreferences
import com.example.mesh.RadioAddress
import com.example.mesh.WifiRadios
import com.example.mesh.hex
import com.example.mesh.unhex
import com.example.nearby.NearCrypto
import com.example.nearby.NearStream
import com.example.nearby.Nearby
import com.example.nearby.SecureStream
import com.example.nearby.ShareNetwork
import com.example.nearby.StandInMessage
import com.example.nearby.Way
import com.example.notifications.StandInService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import kotlin.concurrent.thread

/** This phone as the one that stands in. [guests]: who called, and when last, in milliseconds. */
data class StandInState(val on: Boolean = false, val addresses: List<String> = emptyList(), val port: Int = 0, val guests: Map<String, Long> = emptyMap(), val hubBack: Boolean = false, val problem: String = "")

/** The phone that stands in, as this one sees it. [at]: when both were last the same, in milliseconds; 0 when never. */
data class StandInHelper(val name: String = "", val way: String = "", val at: Long = 0, val looking: Boolean = false, val problem: String = "")

/** Messages of any size over a [SecureStream]. */
internal object StandInWire {
    fun send(to: SecureStream, b: ByteArray) {
        to.send(ByteBuffer.allocate(4).putInt(b.size).array())
        for (from in b.indices step SecureStream.MAX_FRAME) to.send(b.copyOfRange(from, minOf(b.size, from + SecureStream.MAX_FRAME)))
    }
    fun receive(from: SecureStream): ByteArray {
        val n = from.receive().let { if (it.size != 4) throw IOException("Not a message") else ByteBuffer.wrap(it).int }
        if (n !in 0..StandInMessage.MAX) throw IOException("Too much")
        // Grows with what comes, not with what is announced.
        val out = java.io.ByteArrayOutputStream()
        while (out.size() < n) out.write(from.receive().also { if (it.isEmpty() || out.size() + it.size > n) throw IOException("Not a message") })
        return out.toByteArray()
    }

    /** Over a connection of nearby phones: only phones of the same Hub can read it. */
    fun seal(key: ByteArray, b: ByteArray) = NearCrypto.random(12).let { it + NearCrypto.seal(NearCrypto.derive(key, "stand-in"), it, b) }
    fun open(key: ByteArray, b: ByteArray): ByteArray? = if (b.size < 28) null else try { NearCrypto.open(NearCrypto.derive(key, "stand-in"), b.copyOf(12), b.copyOfRange(12, b.size)) } catch (_: GeneralSecurityException) { null }
}

/**
 * How phones reach the one that stands in for the Hub ([StandIn] says what they tell each other): on the local network, where it makes itself known without a name, or
 * at an address that the user types; and over the connections of nearby phones, when those are on. A phone starts to stand in only when its user says so.
 */
class StandInPhones internal constructor(
    private val context: Context, private val scope: CoroutineScope, private val repo: FieldsteadRepository, private val standIn: StandIn,
    private val prefs: ThemePreferences, private val nearby: () -> Nearby,
    private val _helper: MutableStateFlow<StandInHelper>,
    private val background: (Boolean) -> Unit = { StandInService.set(context, it) },
    private val announce: Boolean = true
) {
    private val _state = MutableStateFlow(StandInState())
    val state: StateFlow<StandInState> = _state
    val helper: StateFlow<StandInHelper> = _helper
    private val nsd by lazy { context.getSystemService(Context.NSD_SERVICE) as? NsdManager }

    suspend fun hasKey() = standIn.key() != null
    private suspend fun key() = standIn.key()?.unhex()

    // ---------------- Standing in ----------------

    private var job: Job? = null

    @Synchronized fun start() {
        if (job?.isActive == true) return
        _state.value = StandInState(on = true)
        job = scope.launch(Dispatchers.IO) {
            var server: Server? = null
            var announced: NsdManager.RegistrationListener? = null
            try {
                val key = key() ?: throw IOException("This phone has not synced with a Hub that knows this yet. Update the Hub to version 1.68 or later, and sync once.")
                server = Server(key)
                _state.update { it.copy(port = server.port) }
                nearby().onCall = { _, b -> StandInWire.open(key, b)?.let { StandInWire.seal(key, answer(it, "nearby")) } }
                if (announce) announced = register(server.port)
                background(true)
                var asked = 0L
                val began = System.currentTimeMillis()
                while (true) {
                    val now = System.currentTimeMillis()
                    _state.update { it.copy(addresses = ShareNetwork.addresses()) }
                    if (now - asked >= 60_000) {
                        asked = now
                        val back = repo.reachHub()
                        _state.update { it.copy(hubBack = back) }
                        // Nobody needs it any more.
                        if (back && now - maxOf(began, _state.value.guests.values.maxOrNull() ?: 0) > IDLE_MS) break
                    }
                    delay(5_000)
                }
                _state.value = StandInState()
            } catch (e: CancellationException) { _state.value = StandInState(); throw e } catch (e: Exception) {
                _state.value = StandInState(problem = if (e is IOException) e.message.orEmpty() else "It could not start.")
            } finally {
                nearby().onCall = null
                server?.close()
                announced?.let { runCatching { nsd?.unregisterService(it) } }
                background(false)
            }
        }
    }

    @Synchronized fun stop() { job?.cancel() }

    private suspend fun answer(b: ByteArray, from: String): ByteArray {
        val ask = StandInMessage.of(b)
        val who = ask.json.optString("name").take(60)
        if (ask.json.optString("op") == "hello") _state.update { it.copy(guests = it.guests + (who.ifBlank { "A phone" } to System.currentTimeMillis())) }
        return standIn.answer(ask).bytes()
    }

    private inner class Server(private val key: ByteArray) : Closeable {
        private val socket = listen(PORT) ?: listen(0) ?: throw IOException("This phone could not open a connection for others.")
        private fun listen(port: Int): ServerSocket? { val s = ServerSocket(); return try { s.reuseAddress = true; s.bind(InetSocketAddress(port)); s } catch (_: IOException) { runCatching { s.close() }; null } }
        val port get() = socket.localPort
        private val open = ConcurrentHashMap.newKeySet<Socket>()
        private val room = Semaphore(16)
        init {
            thread(name = "ready-standin", isDaemon = true) {
                while (!socket.isClosed) {
                    val s = try { socket.accept() } catch (_: IOException) { if (socket.isClosed) break else continue }
                    if (!room.tryAcquire()) { runCatching { s.close() }; continue }
                    open += s
                    thread(name = "ready-standin-guest", isDaemon = true) {
                        try {
                            s.soTimeout = 15_000; s.tcpNoDelay = true
                            // A phone of another Hub does not get past the first message.
                            val secure = SecureStream.open(s.near(false), key)
                            val first = StandInWire.receive(secure)
                            s.soTimeout = 120_000
                            var b = first
                            while (true) { StandInWire.send(secure, runBlocking { answer(b, "network") }); b = StandInWire.receive(secure) }
                        } catch (_: Exception) { /* It left, or is no phone of this Hub. */ } finally { runCatching { s.close() }; open -= s; room.release() }
                    }
                }
            }
        }
        override fun close() { runCatching { socket.close() }; open.forEach { runCatching { it.close() } } }
    }

    private fun Socket.near(out: Boolean) = NearStream(Way.WIFI, out, BufferedInputStream(getInputStream()), BufferedOutputStream(getOutputStream(), 1 shl 16)) { close() }

    // ---------------- Making it known on the network ----------------

    private fun register(port: Int): NsdManager.RegistrationListener? {
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(i: NsdServiceInfo) {}
            override fun onRegistrationFailed(i: NsdServiceInfo, code: Int) {}
            override fun onServiceUnregistered(i: NsdServiceInfo) {}
            override fun onUnregistrationFailed(i: NsdServiceInfo, code: Int) {}
        }
        val info = NsdServiceInfo().apply { serviceName = "Ready ${NearCrypto.random(3).hex()}"; serviceType = SERVICE; setPort(port) }
        return runCatching { nsd?.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.map { l }.getOrNull()
    }

    /** Phones on this network that stand in, for a Hub of whoever: the key tells whether it is this one. */
    private suspend fun discover(): List<String> {
        val nsd = nsd ?: return emptyList()
        val found = Channel<NsdServiceInfo>(16)
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) { found.close() }
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(i: NsdServiceInfo) { found.trySend(i) }
            override fun onServiceLost(i: NsdServiceInfo) {}
        }
        if (runCatching { nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, l) }.isFailure) return emptyList()
        val out = mutableListOf<String>()
        try {
            withTimeoutOrNull(4_000) {
                for (i in found) {
                    // One at a time, or older versions of Android refuse.
                    val got = CompletableDeferred<String?>()
                    @Suppress("DEPRECATION") nsd.resolveService(i, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(i: NsdServiceInfo, code: Int) { got.complete(null) }
                        override fun onServiceResolved(i: NsdServiceInfo) { got.complete(i.host?.hostAddress?.takeIf { ':' !in it }?.let { "$it:${i.port}" }) }
                    })
                    got.await()?.let { out += it }
                }
            }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { } finally { runCatching { nsd.stopServiceDiscovery(l) } }
        return out.distinct()
    }

    // ---------------- Finding it ----------------

    /** Where it was last, and the one the user typed. */
    @Volatile private var lastAt: String? = null
    val typed: MutableStateFlow<String> = MutableStateFlow("")

    /** Looks for the phone that stands in and brings both to the same plan. Whether there is one. */
    suspend fun look(byUser: Boolean = false): Boolean {
        if (_state.value.on) return false
        val key = key() ?: run { if (byUser) _helper.value = StandInHelper(problem = "This phone has not synced with a Hub that knows this yet. Update the Hub to version 1.68 or later, and sync once."); return false }
        if (_helper.value.looking) return false
        _helper.update { it.copy(looking = true) }
        var problem = ""
        try {
            val first = listOfNotNull(typed.value.trim().ifEmpty { null }, lastAt).distinct()
            for (address in first + "?") {
                for (a in if (address == "?") discover() - first.toSet() else listOf(address)) try { return overNetwork(a, key) } catch (e: CancellationException) { throw e } catch (e: Exception) { if (a == typed.value.trim()) problem = "No phone of this Hub answers at $a." }
            }
            val n = nearby()
            // Only the one that stands in answers with anything.
            val peers = n.peers.value.distinctBy { it.dev }
            val here = coroutineScope { peers.map { p -> async { p.takeIf { runCatching { nearCall(n, p.dev, key, StandInMessage(org.json.JSONObject().put("op", "hello").put("name", prefs.getMessaging().name)), 12_000) }.isSuccess } } }.awaitAll() }.filterNotNull().firstOrNull()
            if (here != null) try {
                val name = standIn.exchange { nearCall(n, here.dev, key, it, 180_000) }
                _helper.value = StandInHelper(name.ifBlank { here.name }, here.way.label, System.currentTimeMillis())
                return true
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = "The connection to ${here.name.ifBlank { "the other phone" }} was lost. It is tried again by itself." }
            _helper.update { StandInHelper(it.name, it.way, it.at, problem = problem.ifEmpty { "No phone that stands in is in reach." }) }
            return false
        } finally { _helper.update { it.copy(looking = false) } }
    }

    private suspend fun overNetwork(address: String, key: ByteArray): Boolean = withContext(Dispatchers.IO) {
        val a = address.substringBeforeLast(':', address) to (address.substringAfterLast(':', "").toIntOrNull() ?: PORT)
        val s = WifiRadios.connect(context, RadioAddress("tcp", "${a.first}:${a.second}"), 3_000)
        // Closing it is what ends a read.
        val closer = launch { try { awaitCancellation() } finally { runCatching { s.close() } } }
        try {
            s.soTimeout = 90_000; s.tcpNoDelay = true
            val secure = runInterruptible { SecureStream.open(s.near(true), key) }
            val name = standIn.exchange { StandInWire.send(secure, it.bytes()); StandInMessage.of(StandInWire.receive(secure)) }
            lastAt = address
            _helper.value = StandInHelper(name.ifBlank { "A phone" }, "local network", System.currentTimeMillis())
            true
        } finally { closer.cancel(); runCatching { s.close() } }
    }

    private suspend fun nearCall(n: Nearby, dev: String, key: ByteArray, m: StandInMessage, timeout: Long): StandInMessage =
        n.call(dev, StandInWire.seal(key, m.bytes()), timeout)?.let { StandInWire.open(key, it) }?.let(StandInMessage::of) ?: throw IOException("No answer")

    /** While the app is on screen and the Hub is away: keeps this phone and the one that stands in the same. Runs until cancelled. */
    suspend fun follow() {
        while (true) {
            val away = prefs.getServerConfigSnapshot().isConfigured && (repo.hubAway.value || !repo.isNetworkOnline.value)
            val found = try { away && look() } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
            if (!away && _helper.value.at > 0) _helper.value = StandInHelper()
            delay(if (found) 10_000 else if (away) 30_000 else 5_000)
        }
    }

    companion object {
        const val PORT = 47393
        private const val SERVICE = "_ready-standin._tcp"
        private const val IDLE_MS = 30 * 60_000L
    }
}
