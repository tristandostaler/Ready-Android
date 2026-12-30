package com.example.nearby

import com.example.mesh.hex
import kotlinx.coroutines.CancellationException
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
    private class Peer(val stream: NearStream, val secure: SecureStream, val dev: String, val initiator: String) {
        @Volatile var name = ""
        @Volatile var tag = ""
        val since = System.nanoTime()
        @Volatile var heard = since
        val offers = HashMap<String, Offer>()
        val control = ArrayDeque<ByteArray>()
        /** What it asked for, and from where on. */
        val wants = HashMap<String, Int>()
        val wake = Channel<Unit>(Channel.CONFLATED)
    }

    private val lock = Any()
    private val connected = mutableListOf<Peer>()
    private val asked = HashMap<String, Peer>()
    private val refused = HashSet<String>()

    private val _peers = MutableStateFlow<List<NearPeer>>(emptyList())
    val peers: StateFlow<List<NearPeer>> = _peers
    /** What keeps a way from working. */
    val problems = MutableStateFlow<Map<Way, String>>(emptyMap())
    fun problem(way: Way, text: String) = problems.update { if (text.isEmpty()) it - way else it + (way to text) }
    /** Grows when the family's key changes: everything that was made from it is to be made again. */
    val keyChanges = MutableStateFlow(0)
    @Volatile var onBusy: () -> Unit = {}

    /** What this phone calls itself in the open, over Bluetooth. Changes often, so that nobody can follow it around. */
    @Volatile var tag = ""; private set
    suspend fun newTag(): String {
        tag = NearCrypto.random(6).hex()
        val f = meFrame()
        synchronized(lock) { connected.forEach { say(it, f) } }
        return tag
    }
    fun mark(tag: String) = NearCrypto.mac(NearCrypto.derive(family(), "mark"), tag.toByteArray()).copyOf(4).hex()
    fun isConnected(tag: String) = synchronized(lock) { connected.any { it.tag == tag && it.stream.way == Way.BLUETOOTH } }
    fun count(way: Way) = synchronized(lock) { connected.count { it.stream.way == way } }
    fun family() = families().first()

    fun keyChanged() {
        synchronized(lock) { refused.clear(); connected.toList() }.forEach { it.stream.close() }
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
        val o = parcels[id] ?: return
        val f = have(listOf(o))
        synchronized(lock) { connected.forEach { if (it !== from && id !in it.offers) say(it, f) } }
    }

    private fun say(p: Peer, frame: ByteArray) { synchronized(lock) { p.control.addLast(frame) }; p.wake.trySend(Unit) }

    // ---------------- one connection ----------------

    /** Talks to the phone at the other end until it is gone. */
    suspend fun run(stream: NearStream) {
        var peer: Peer? = null
        try {
            coroutineScope {
                // A read only ends when the connection does.
                val closer = launch { try { awaitCancellation() } finally { stream.close() } }
                val hurry = launch { delay(15_000); stream.close() }
                val p = withContext(Dispatchers.IO) {
                    val secure = SecureStream.open(stream, family())
                    secure.send(meFrame())
                    // Another family's phone fails here.
                    val f = DataInputStream(ByteArrayInputStream(secure.receive()))
                    if (f.readByte().toInt() != ME) throw IOException("Not a greeting")
                    val dev = f.readUTF()
                    val mine = me().first
                    if (dev == mine) throw IOException("This phone itself")
                    Peer(stream, secure, dev, if (stream.outgoing) mine else dev).apply { name = f.readUTF(); tag = f.readUTF() }
                }
                hurry.cancel()
                if (join(p)) {
                    peer = p
                    onBusy()
                    parcels.prune()
                    parcels.list().chunked(1000).forEach { say(p, have(it)) }
                    val writer = launch(Dispatchers.IO) { try { write(p) } catch (e: IOException) { stream.close() } }
                    val watch = launch { while (true) { delay(15_000); if (System.nanoTime() - p.heard > 90_000_000_000L) stream.close() } }
                    try { withContext(Dispatchers.IO) { while (isActive) heard(p, p.secure.receive()) } } finally { stream.close(); writer.cancel(); watch.cancel(); closer.cancel() }
                }
                closer.cancel()
            }
        } catch (e: CancellationException) { throw e } catch (_: IOException) { } catch (_: GeneralSecurityException) { } finally {
            stream.close()
            peer?.let(::leave)
        }
    }

    private fun join(p: Peer): Boolean {
        val old = synchronized(lock) {
            val same = connected.find { it.dev == p.dev && it.stream.way == p.stream.way }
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
        synchronized(lock) { connected -= p; asked.values.removeAll { it === p } }
        show()
        askMissing()
    }

    private fun show() { _peers.value = synchronized(lock) { connected.map { NearPeer(it.dev, it.name, it.stream.way) } }.distinct().sortedBy { it.name } }

    private suspend fun write(p: Peer) {
        while (true) {
            val frame = synchronized(lock) { p.control.removeFirstOrNull() } ?: chunk(p)
            if (frame != null) p.secure.send(frame)
            else if (withTimeoutOrNull(25_000) { p.wake.receive() } == null) p.secure.send(byteArrayOf(PING.toByte()))
        }
    }

    /** The next piece of the smallest thing it waits for: a text does not wait for a picture. */
    private fun chunk(p: Peer): ByteArray? {
        val (id, from, o) = synchronized(lock) {
            val (id, from) = p.wants.entries.minByOrNull { parcels[it.key]?.size ?: 0 }?.toPair() ?: return null
            val o = parcels[id]
            if (o == null || from !in 0 until o.size) { p.wants.remove(id); return frame(GONE) { writeUTF(id) } }
            Triple(id, from, o)
        }
        val data = ByteArray(minOf(CHUNK, o.size - from))
        try { RandomAccessFile(parcels.file(id), "r").use { it.seek(from.toLong()); it.readFully(data) } } catch (_: IOException) { synchronized(lock) { p.wants.remove(id) }; return frame(GONE) { writeUTF(id) } }
        // Unless it was asked for anew in between.
        synchronized(lock) { if (p.wants[id] == from) { if (from + data.size >= o.size) p.wants.remove(id) else p.wants[id] = from + data.size } }
        onBusy()
        return frame(DATA) { writeUTF(id); writeInt(from); write(data) }
    }

    private suspend fun heard(p: Peer, bytes: ByteArray) {
        p.heard = System.nanoTime()
        val raw = ByteArrayInputStream(bytes)
        val f = DataInputStream(raw)
        val kind = f.readByte().toInt()
        if (kind != PING && kind != PONG) onBusy()
        when (kind) {
            ME -> { f.readUTF(); p.name = f.readUTF(); p.tag = f.readUTF(); show() }
            HAVE -> {
                val offers = List(f.readUnsignedShort()) { Offer(f.readUTF(), f.readInt(), f.readInt().toLong() and 0xFFFFFFFFL) }
                synchronized(lock) { offers.forEach { p.offers[it.id] = it } }
                offers.map { it.id }.filter { parcels[it] != null }.takeIf { it.isNotEmpty() }?.let(onTaken)
                askMissing()
            }
            WANT -> { val id = f.readUTF(); val from = f.readInt(); synchronized(lock) { p.wants[id] = from }; p.wake.trySend(Unit) }
            DATA -> {
                val id = f.readUTF(); val from = f.readInt()
                val o = synchronized(lock) { p.offers[id]?.takeIf { asked[id] === p } } ?: return
                if (from != parcels.arrived(id)) return
                val whole = parcels.piece(o, ByteArray(raw.available()).also(f::readFully)) ?: return
                took(p, o, whole)
            }
            GOT -> onTaken(listOf(f.readUTF()))
            GONE -> { val id = f.readUTF(); synchronized(lock) { p.offers.remove(id); if (asked[id] === p) asked.remove(id) }; askMissing() }
            PING -> say(p, byteArrayOf(PONG.toByte()))
        }
    }

    private suspend fun took(p: Peer, o: Offer, bytes: ByteArray) {
        val body = Parcel.open(families(), bytes)
        // Carried first, so that what comes of it finds it here.
        parcels.add(bytes)
        val useful = body != null && onParcel(o.id, body, Parcel.created(bytes))
        if (!useful) { synchronized(lock) { refused += o.id }; parcels.remove(o.id) }
        synchronized(lock) { asked.remove(o.id) }
        if (useful) { say(p, frame(GOT) { writeUTF(o.id) }); offer(o.id, p) }
    }

    /** Asks for everything that someone here has and this phone does not, once each. Wi-Fi is faster. */
    private fun askMissing() {
        synchronized(lock) {
            for (p in connected.sortedByDescending { it.stream.way == Way.WIFI }) for (o in p.offers.values)
                if (o.id !in asked && o.id !in refused && parcels.wants(o)) { asked[o.id] = p; say(p, frame(WANT) { writeUTF(o.id); writeInt(parcels.arrived(o.id)) }) }
        }
    }

    private suspend fun meFrame(): ByteArray = me().let { (dev, name) -> frame(ME) { writeUTF(dev); writeUTF(name); writeUTF(tag) } }
    private fun have(all: List<Offer>) = frame(HAVE) { writeShort(all.size); all.forEach { writeUTF(it.id); writeInt(it.size); writeInt(it.created.toInt()) } }
    private inline fun frame(kind: Int, fill: DataOutputStream.() -> Unit): ByteArray = ByteArrayOutputStream().also { DataOutputStream(it).run { writeByte(kind); fill() } }.toByteArray()

    private companion object {
        const val ME = 1; const val HAVE = 2; const val WANT = 3; const val DATA = 4; const val GOT = 5; const val PING = 6; const val PONG = 7; const val GONE = 8
        const val CHUNK = 8192
    }
}
