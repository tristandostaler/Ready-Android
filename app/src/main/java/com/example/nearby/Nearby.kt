package com.example.nearby

import com.example.mesh.hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.GeneralSecurityException

enum class Way(val label: String) { BLUETOOTH("Bluetooth"), WIFI("Wi-Fi Direct") }

/** A connection to another phone, before anything is known about it. [outgoing]: this phone made it. */
class NearStream(val way: Way, val outgoing: Boolean, val input: InputStream, val output: OutputStream, private val onClose: () -> Unit) {
    fun close() { runCatching(onClose) }
}

/**
 * Encrypts a connection. Each side sends a new public key; the keys of the connection come from both and from the family's key, so only phones of the family
 * understand each other, and a recording cannot be read later, even with the family's key.
 */
class SecureStream private constructor(private val input: DataInputStream, private val output: OutputStream, private val sendKey: ByteArray, private val readKey: ByteArray) {
    private var sent = 0L
    private var got = 0L
    private fun nonce(n: Long) = ByteBuffer.allocate(12).putInt(0).putLong(n).array()

    @Synchronized fun send(frame: ByteArray) {
        val sealed = NearCrypto.seal(sendKey, nonce(sent++), frame)
        output.write(ByteBuffer.allocate(4 + sealed.size).putInt(sealed.size).put(sealed).array())
        output.flush()
    }

    fun receive(): ByteArray {
        val n = input.readInt()
        if (n !in 17..MAX_FRAME + 16) throw IOException("Not a frame")
        return NearCrypto.open(readKey, nonce(got++), ByteArray(n).also(input::readFully))
    }

    companion object {
        const val MAX_FRAME = 65_536
        private val MAGIC = "RDN1".toByteArray()

        fun open(s: NearStream, family: ByteArray): SecureStream {
            val pair = NearCrypto.newPair()
            val pub = pair.public.encoded
            val mine = MAGIC + NearCrypto.random(16) + pub.size.toByte() + pub
            s.output.write(mine); s.output.flush()
            val input = DataInputStream(s.input)
            val head = ByteArray(21).also(input::readFully)
            if (!head.copyOf(4).contentEquals(MAGIC)) throw IOException("Not a phone with Ready")
            val theirPub = ByteArray(head[20].toInt() and 0xFF).also(input::readFully)
            val theirs = head + theirPub
            // Its own words sent back.
            if (theirs.contentEquals(mine)) throw IOException("An echo")
            val secret = NearCrypto.mac(NearCrypto.derive(family, "link"), NearCrypto.agree(pair.private, theirPub))
            val first = mine.hex() < theirs.hex()
            val both = if (first) mine + theirs else theirs + mine
            val a = NearCrypto.mac(secret, both, byteArrayOf(1)); val b = NearCrypto.mac(secret, both, byteArrayOf(2))
            return SecureStream(input, s.output, if (first) a else b, if (first) b else a)
        }
    }
}

/** A phone of the family that is connected now. */
data class NearPeer(val dev: String, val name: String, val way: Way)

/**
 * Hands parcels from phone to phone. When two meet, each says what it carries and asks for what it lacks; what is new goes on to the others at once. So a message
 * crosses the family by any chain of phones, also one that someone carried from here to there.
 *
 * With [relay], phones of other families are links of that chain too. Such a connection is open to any phone with Ready ("open"): nothing on it says who anyone
 * is, and the parcels stay sealed with their family's key. What this phone cannot open it carries in [others], apart from the family's own.
 */
class Nearby(
    dir: File,
    /** The family's keys: the one in use, and before it. */
    private val families: () -> List<ByteArray>,
    private val me: suspend () -> Pair<String, String>,
    /** A parcel came. False when it is of no use to anyone: it is not carried on. */
    private val onParcel: suspend (id: String, body: NearBody, created: Long) -> Boolean,
    /** Another phone has these. */
    private val onTaken: (List<String>) -> Unit
) {
    val parcels = ParcelStore(dir)
    /** What this phone carries for other families. Bounded, whatever strangers send. */
    val others = ParcelStore(File(dir.parentFile, dir.name + "_others"), 50L * 1024 * 1024, OTHERS_S, OTHERS_MAX, 3600)
    @Volatile var relay = false; private set
    fun setRelay(on: Boolean) {
        relay = on
        if (on) return
        synchronized(lock) { connected.filter { it.open } }.forEach { it.stream.close() }
        others.clear()
    }

    /** [open]: a phone of any family. */
    private class Peer(val stream: NearStream, val secure: SecureStream, val dev: String, val initiator: String, val open: Boolean) {
        @Volatile var name = ""
        @Volatile var tag = ""
        val since = System.nanoTime()
        @Volatile var heard = since
        val offers = HashMap<String, Offer>()
        /** Those of its offers that it cannot read itself, as far as it says. */
        val foreign = HashSet<String>()
        /** When it last sent what it was asked for. */
        @Volatile var gave = since
        fun isForeign(id: String) = open || id in foreign
        val control = ArrayDeque<ByteArray>()
        /** Pieces of maps and files: sent when nothing else waits. */
        val bulk = ArrayDeque<ByteArray>()
        /** What it asked of [onSource] that is not answered yet. */
        val pending = java.util.concurrent.atomic.AtomicInteger()
        /** What it asked for, and from where on. */
        val wants = HashMap<String, Int>()
        val wake = Channel<Unit>(Channel.CONFLATED)
        /** What it asks, or answers, as far as it came. */
        val asks = HashMap<Int, ByteArrayOutputStream>()
        val answers = java.util.concurrent.ConcurrentHashMap<Int, Pair<ByteArrayOutputStream, CompletableDeferred<ByteArray>>>()
    }

    /** Answers another phone of the family; null when this phone has nothing to say to it. Set while it stands in for the Hub. */
    @Volatile var onCall: (suspend (dev: String, ask: ByteArray) -> ByteArray?)? = null
    /** Answers asks that start with [SOURCE]: maps and files for other phones ([com.example.data.repository.NearSources]). Its answers let everything else go first. */
    @Volatile var onSource: (suspend (dev: String, ask: ByteArray) -> ByteArray?)? = null
    private val calls = java.util.concurrent.atomic.AtomicInteger()

    /** Asks the family's phone [dev]. Null without an answer: it left, does not answer such things, or is of an older version. */
    suspend fun call(dev: String, ask: ByteArray, timeoutMs: Long): ByteArray? {
        val p = synchronized(lock) { connected.filter { !it.open && it.dev == dev }.maxByOrNull { it.stream.way == Way.WIFI } } ?: return null
        val n = calls.incrementAndGet()
        val got = CompletableDeferred<ByteArray>()
        p.answers[n] = ByteArrayOutputStream() to got
        try {
            sayAll(p, CALL, n, ask)
            return withTimeoutOrNull(timeoutMs) { got.await() }?.takeIf { it.isNotEmpty() }
        } catch (_: IOException) { return null } finally { p.answers.remove(n) }
    }
    private fun sayAll(p: Peer, kind: Int, n: Int, b: ByteArray, bulk: Boolean = false) {
        // Over Bluetooth in small ones, so that a message gets in between.
        val chunk = if (bulk && p.stream.way == Way.WIFI) BULK_CHUNK else CHUNK
        for (from in 0..b.size step chunk) say(p, frame(kind) { writeInt(n); writeBoolean(from + chunk > b.size); write(b, from, minOf(chunk, b.size - from)) }, bulk)
    }

    private suspend fun answer(p: Peer, n: Int, ask: ByteArray) {
        val source = isSource(ask)
        try {
            // It asks for a few things at a time; one that asks for more gets nothing.
            val busy = source && p.pending.incrementAndGet() > MOST_PENDING
            val told = try { if (busy) null else (if (source) onSource else onCall)?.invoke(p.dev, ask) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
            sayAll(p, REPLY, n, told ?: ByteArray(0), source)
        } finally { if (source) p.pending.decrementAndGet() }
    }

    private val lock = Any()
    private val connected = mutableListOf<Peer>()
    private val asked = HashMap<String, Peer>()
    private val refused = HashSet<String>()

    private val _peers = MutableStateFlow<List<NearPeer>>(emptyList())
    /** The family's phones that are connected. */
    val peers: StateFlow<List<NearPeer>> = _peers
    private val _strangers = MutableStateFlow(0)
    /** How many phones of others are connected. */
    val strangers: StateFlow<Int> = _strangers
    /** What keeps a way from working. */
    val problems = MutableStateFlow<Map<Way, String>>(emptyMap())
    fun problem(way: Way, text: String) = problems.update { if (text.isEmpty()) it - way else it + (way to text) }
    /** Grows when the family's key changes: everything that was made from it is to be made again. */
    val keyChanges = MutableStateFlow(0)
    /** While this phone shares something ([com.example.data.repository.NearbyShare]), the Wi-Fi is needed for that: Wi-Fi Direct waits. */
    val wifiBusy = MutableStateFlow(false)
    @Volatile var onBusy: () -> Unit = {}

    /** What this phone calls itself in the open, over Bluetooth. Changes often, so that nobody can follow it around. */
    @Volatile var tag = ""; private set
    suspend fun newTag(): String {
        tag = NearCrypto.random(6).hex()
        val f = meFrame(false); val o = meFrame(true)
        synchronized(lock) { connected.forEach { say(it, if (it.open) o else f) } }
        return tag
    }
    fun mark(tag: String) = NearCrypto.mac(NearCrypto.derive(family(), "mark"), tag.toByteArray()).copyOf(4).hex()
    fun isConnected(tag: String) = synchronized(lock) { connected.any { it.tag == tag && it.stream.way == Way.BLUETOOTH } }
    fun count(way: Way) = synchronized(lock) { connected.count { it.stream.way == way } }
    /** When a phone was last seen that has another family's key; 0 when not lately. It may be the family's own, without the key typed in. */
    val otherKey = MutableStateFlow(0L)
    fun sawOtherKey() { otherKey.value = System.currentTimeMillis() }
    fun forgetOtherKey() { if (otherKey.value != 0L && System.currentTimeMillis() - otherKey.value !in 0..120_000) otherKey.value = 0 }

    /** Ends the connection to another family's phone that has been there longest and quiet for [quietMs]. False when there is none. */
    fun makeRoom(quietMs: Long): Boolean {
        val now = System.nanoTime()
        val p = synchronized(lock) { connected.filter { it.open && now - maxOf(it.since, it.gave) >= quietMs * 1_000_000 }.minByOrNull { it.since } } ?: return false
        p.stream.close()
        return true
    }
    fun family() = families().first()

    fun keyChanged() {
        synchronized(lock) { refused.clear(); connected.toList() }.forEach { it.stream.close() }
        otherKey.value = 0
        // Some of it may be readable now: it is asked for again.
        others.clear()
        keyChanges.update { it + 1 }
    }

    /** A parcel of this phone's own. Its id. */
    fun add(bytes: ByteArray): String = parcels.add(bytes).also { offer(it, null) }

    /** A newer one takes its place: it is neither carried nor asked for again. */
    fun drop(id: String) {
        synchronized(lock) { connected.forEach { it.offers.remove(id); it.wants.remove(id) }; asked.remove(id) }
        parcels.remove(id)
    }

    private fun offer(id: String, from: Peer?) {
        val own = parcels[id]
        val o = own ?: others[id] ?: return
        val f = have(listOf(o), own == null); val open = have(listOf(o), true)
        val fits = others.fits(o)
        synchronized(lock) { connected.forEach { if (it !== from && id !in it.offers && (!it.open || fits)) say(it, if (it.open) open else f) } }
    }
    /** Where [id] is, when [p] may have it. */
    private fun shelf(p: Peer, id: String): Pair<ParcelStore, Offer>? =
        parcels[id]?.takeIf { !p.open || others.fits(it) }?.let { parcels to it } ?: others[id]?.let { others to it }

    private fun say(p: Peer, frame: ByteArray, bulk: Boolean = false) { synchronized(lock) { (if (bulk) p.bulk else p.control).addLast(frame) }; p.wake.trySend(Unit) }

    // ---------------- one connection ----------------

    /** Talks to the phone at the other end until it is gone. [open]: it may be anyone's. */
    suspend fun run(stream: NearStream, open: Boolean = false) {
        if (open && !relay) { stream.close(); return }
        var peer: Peer? = null
        try {
            coroutineScope {
                // A read only ends when the connection does.
                val closer = launch { try { awaitCancellation() } finally { stream.close() } }
                val hurry = launch { delay(15_000); stream.close() }
                val p = withContext(Dispatchers.IO) {
                    val secure = SecureStream.open(stream, if (open) OPEN else family())
                    val hello = meFrame(open)
                    secure.send(hello)
                    // Another family's phone fails here.
                    val f = DataInputStream(ByteArrayInputStream(secure.receive()))
                    if (f.readByte().toInt() != ME) throw IOException("Not a greeting")
                    val dev = f.readUTF()
                    val mine = if (open) tag else me().first
                    if (dev == mine) throw IOException("This phone itself")
                    Peer(stream, secure, dev, if (stream.outgoing) mine else dev, open).apply { name = f.readUTF(); tag = f.readUTF() }
                }
                hurry.cancel()
                if (join(p)) {
                    peer = p
                    onBusy()
                    parcels.prune()
                    others.prune()
                    if (!open) parcels.list().chunked(1000).forEach { say(p, have(it, false)) }
                    (if (open) parcels.list().filter(others::fits) + others.list() else others.list()).chunked(1000).forEach { say(p, have(it, true)) }
                    val writer = launch(Dispatchers.IO) { try { write(p) } catch (e: IOException) { stream.close() } }
                    val watch = launch { while (true) { delay(15_000); if (System.nanoTime() - p.heard > 90_000_000_000L || p.open && stalls(p)) stream.close() } }
                    try { withContext(Dispatchers.IO) { while (isActive) heard(p, p.secure.receive(), this@coroutineScope) } } finally { stream.close(); writer.cancel(); watch.cancel(); closer.cancel() }
                }
                closer.cancel()
            }
        } catch (e: CancellationException) { throw e } catch (_: IOException) { } catch (_: GeneralSecurityException) { } finally {
            stream.close()
            peer?.let(::leave)
        }
    }

    /** It offered something and does not give it, which keeps others from being asked. */
    private fun stalls(p: Peer) = synchronized(lock) { asked.values.any { it === p } } && System.nanoTime() - p.gave > 60_000_000_000L

    private fun join(p: Peer): Boolean {
        val old = synchronized(lock) {
            if (p.open && (!relay || connected.count { it.open && it.dev != p.dev } >= MOST_OPEN)) return false
            val same = connected.find { it.dev == p.dev && it.open == p.open && it.stream.way == p.stream.way }
            // Both called each other at the same moment: both sides must keep the same one of the two. Otherwise the old one is dead.
            if (same != null && p.since - same.since < 10_000_000_000L && same.initiator < p.initiator) return false
            connected += p
            same
        }
        old?.stream?.close()
        show()
        return true
    }

    private fun leave(p: Peer) {
        p.answers.values.forEach { it.second.completeExceptionally(IOException("It left")) }
        synchronized(lock) { connected -= p; asked.values.removeAll { it === p } }
        show()
        askMissing()
    }

    private fun show() {
        _strangers.value = synchronized(lock) { connected.count { it.open } }
        _peers.value = synchronized(lock) { connected.filter { !it.open }.map { NearPeer(it.dev, it.name, it.stream.way) } }.distinct().sortedBy { it.name }
    }

    private suspend fun write(p: Peer) {
        while (true) {
            val frame = synchronized(lock) { p.control.removeFirstOrNull() } ?: chunk(p) ?: synchronized(lock) { p.bulk.removeFirstOrNull() }?.also { onBusy() }
            if (frame != null) p.secure.send(frame)
            else if (withTimeoutOrNull(25_000) { p.wake.receive() } == null) p.secure.send(byteArrayOf(PING.toByte()))
        }
    }

    /** The next piece of the smallest thing it waits for: a text does not wait for a picture. */
    private fun chunk(p: Peer): ByteArray? {
        val (id, from, found) = synchronized(lock) {
            val (id, from) = p.wants.entries.minByOrNull { shelf(p, it.key)?.second?.size ?: 0 }?.toPair() ?: return null
            val found = shelf(p, id)
            if (found == null || from !in 0 until found.second.size) { p.wants.remove(id); return frame(GONE) { writeUTF(id) } }
            Triple(id, from, found)
        }
        val (store, o) = found
        val data = ByteArray(minOf(CHUNK, o.size - from))
        try { RandomAccessFile(store.file(id), "r").use { it.seek(from.toLong()); it.readFully(data) } } catch (_: IOException) { synchronized(lock) { p.wants.remove(id) }; return frame(GONE) { writeUTF(id) } }
        // Unless it was asked for anew in between.
        synchronized(lock) { if (p.wants[id] == from) { if (from + data.size >= o.size) p.wants.remove(id) else p.wants[id] = from + data.size } }
        onBusy()
        return frame(DATA) { writeUTF(id); writeInt(from); write(data) }
    }

    private suspend fun heard(p: Peer, bytes: ByteArray, scope: CoroutineScope) {
        p.heard = System.nanoTime()
        val raw = ByteArrayInputStream(bytes)
        val f = DataInputStream(raw)
        val kind = f.readByte().toInt()
        if (kind != PING && kind != PONG) onBusy()
        when (kind) {
            ME -> { f.readUTF(); p.name = f.readUTF(); p.tag = f.readUTF(); show() }
            HAVE, HAVE_FOREIGN -> {
                val offers = List(f.readUnsignedShort()) { Offer(f.readUTF(), f.readInt(), f.readInt().toLong() and 0xFFFFFFFFL) }
                val foreign = p.open || kind == HAVE_FOREIGN
                synchronized(lock) {
                    offers.forEach { p.offers[it.id] = it; if (foreign) p.foreign += it.id else p.foreign -= it.id }
                    if (p.open && p.offers.size > MOST_OFFERS) throw IOException("Too much")
                }
                // A phone of another family has it: that is not yet anyone it is for.
                if (!foreign) offers.map { it.id }.filter { parcels[it] != null }.takeIf { it.isNotEmpty() }?.let(onTaken)
                askMissing()
            }
            WANT -> { val id = f.readUTF(); val from = f.readInt(); synchronized(lock) { p.wants[id] = from; if (p.open && p.wants.size > MOST_OFFERS) throw IOException("Too much") }; p.wake.trySend(Unit) }
            DATA -> {
                val id = f.readUTF(); val from = f.readInt()
                val o = synchronized(lock) { p.offers[id]?.takeIf { asked[id] === p } } ?: return
                val store = if (p.isForeign(id)) others else parcels
                if (from != store.arrived(id)) return
                p.gave = System.nanoTime()
                val whole = store.piece(o, ByteArray(raw.available()).also(f::readFully)) ?: return
                took(p, o, whole)
            }
            GOT -> if (!p.open) onTaken(listOf(f.readUTF()))
            GONE -> { val id = f.readUTF(); synchronized(lock) { p.offers.remove(id); if (asked[id] === p) asked.remove(id) }; askMissing() }
            // Strangers are not answered.
            CALL -> if (!p.open) {
                val n = f.readInt(); val last = f.readBoolean()
                val b = p.asks.getOrPut(n) { ByteArrayOutputStream() }
                b.write(ByteArray(raw.available()).also(f::readFully))
                if (b.size() > MOST_CALL || p.asks.size > 8) throw IOException("Too much")
                if (last) { p.asks.remove(n); scope.launch(Dispatchers.IO) { answer(p, n, b.toByteArray()) } }
            }
            REPLY -> if (!p.open) {
                val n = f.readInt(); val last = f.readBoolean()
                val (b, got) = p.answers[n] ?: return
                b.write(ByteArray(raw.available()).also(f::readFully))
                if (b.size() > MOST_CALL) throw IOException("Too much")
                if (last) got.complete(b.toByteArray())
            }
            PING -> if (synchronized(lock) { p.control.size } < 1000) say(p, byteArrayOf(PONG.toByte()))
        }
    }

    private suspend fun took(p: Peer, o: Offer, bytes: ByteArray) {
        val body = Parcel.open(families(), bytes)
        if (p.isForeign(o.id)) {
            // Also the pieces of one that turns out to be the family's.
            others.remove(o.id)
            if (body == null) {
                val fits = relay && others.fits(Offer(o.id, bytes.size, Parcel.created(bytes)))
                if (fits) others.add(bytes)
                synchronized(lock) { if (!fits) refused += o.id; asked.remove(o.id) }
                if (fits) offer(o.id, p)
                return
            }
        }
        // Carried first, so that what comes of it finds it here.
        parcels.add(bytes)
        val useful = body != null && onParcel(o.id, body, Parcel.created(bytes))
        if (!useful) { synchronized(lock) { refused += o.id }; parcels.remove(o.id) }
        synchronized(lock) { asked.remove(o.id) }
        if (useful) { if (!p.open) say(p, frame(GOT) { writeUTF(o.id) }); offer(o.id, p) }
    }

    /** Asks for everything that someone here has and this phone does not, once each. Wi-Fi is faster. */
    private fun askMissing() {
        synchronized(lock) {
            for (p in connected.sortedByDescending { (if (it.open) 0 else 2) + (if (it.stream.way == Way.WIFI) 1 else 0) }) for (o in p.offers.values) {
                val foreign = p.isForeign(o.id)
                // A stranger must not keep the family from giving it.
                if (asked[o.id]?.let { !it.open || p.open } == true || o.id in refused || parcels[o.id] != null) continue
                if (if (foreign) !relay || !others.wants(o) else !parcels.wants(o)) continue
                if (asked.values.none { it === p }) p.gave = System.nanoTime()
                asked[o.id] = p
                say(p, frame(WANT) { writeUTF(o.id); writeInt((if (foreign) others else parcels).arrived(o.id)) })
            }
        }
    }

    /** To strangers: only what this phone calls itself over Bluetooth for now. */
    private suspend fun meFrame(open: Boolean): ByteArray = (if (open) tag to "" else me()).let { (dev, name) -> frame(ME) { writeUTF(dev); writeUTF(name); writeUTF(tag) } }
    private fun have(all: List<Offer>, foreign: Boolean) = frame(if (foreign) HAVE_FOREIGN else HAVE) { writeShort(all.size); all.forEach { writeUTF(it.id); writeInt(it.size); writeInt(it.created.toInt()) } }
    private inline fun frame(kind: Int, fill: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).run { writeByte(kind); fill() } }.toByteArray()

    companion object {
        const val MOST_OPEN = 3
        private const val ME = 1; private const val HAVE = 2; private const val WANT = 3; private const val DATA = 4; private const val GOT = 5; private const val PING = 6; private const val PONG = 7; private const val GONE = 8; private const val HAVE_FOREIGN = 9; private const val CALL = 10; private const val REPLY = 11
        private const val MOST_CALL = 32 * 1024 * 1024
        private const val CHUNK = 8192
        private const val BULK_CHUNK = 32_768
        private const val MOST_PENDING = 24
        /** How asks for [onSource] start. Versions before 1.84 have no answer to them. */
        val SOURCE = "RDYSRC01".toByteArray()
        private fun isSource(b: ByteArray) = b.size > SOURCE.size && SOURCE.indices.all { b[it] == SOURCE[it] }
        /** The key of open connections. Everyone knows it: it only makes them look like the others. */
        private val OPEN = "Ready, phones of any family".toByteArray()
        private const val OTHERS_S = 2 * 86400L
        private const val OTHERS_MAX = 256 * 1024
        private const val MOST_OFFERS = 50_000
    }
}
