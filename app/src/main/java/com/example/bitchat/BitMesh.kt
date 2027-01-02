package com.example.bitchat

import com.example.mesh.hex
import com.example.mesh.unhex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.security.GeneralSecurityException
import java.security.SecureRandom

/** One connection to one phone. [send] returns at once. */
interface BitLink {
    /** The largest packet that goes in one piece. */
    val room: Int
    /** [bulk]: may wait for everything else. */
    fun send(packet: ByteArray, bulk: Boolean)
    fun close()
}

/** Someone with Bitchat within reach of the mesh. [name]: what they call themselves; anyone can take any name. [family]: the real name, of a phone with this family's key. [direct]: in reach of this very phone. */
data class BitPeer(val fingerprint: String, val name: String, val family: String?, val direct: Boolean, val seen: Long) {
    val id get() = fingerprint.take(16)
}

/** What the mesh brought. [BitMesh.events] gives them one by one. */
sealed interface BitEvent {
    /** They came in reach, or can be written to now. */
    data class Ready(val peer: BitPeer) : BitEvent
    data class Private(val peer: BitPeer, val id: String, val text: String, val time: Long) : BitEvent
    /** [about]: what Ready adds, from a phone with Ready. */
    class PrivateFile(val peer: BitPeer, val id: String, val file: BitFile, val about: String?, val time: Long) : BitEvent
    /** They have message [id], or read it. */
    data class Receipt(val peer: BitPeer, val id: String, val read: Boolean) : BitEvent
    /** To everyone. */
    data class Public(val peer: BitPeer, val text: String, val time: Long) : BitEvent
    class PublicFile(val peer: BitPeer, val id: String, val file: BitFile, val time: Long) : BitEvent
}

/**
 * This phone in Bitchat's Bluetooth mesh: who is there, what is said, and passing on what is for others. It knows nothing of Bluetooth: [attach] gives it connections, whatever they are made of.
 * Ported from permissionlesstech/bitchat and bitchat-android. Not ported: Nostr and location channels (they need the internet), couriers, groups, notices and live voice and video; the mesh passes those on.
 *
 * Everything that arrives may come from anyone: what is not signed or sealed by who it says is dropped, and everything kept has a limit.
 */
class BitMesh(
    val me: BitIdentity, private val scope: CoroutineScope, private val clock: () -> Long = System::currentTimeMillis,
    /** Before passing something on, so that not all phones speak at once. */
    private val relayAfter: LongRange = 10L..120L
) {
    /** What others see. */
    var name: String = "anon"
        set(v) { if (v != field) { field = v; synchronized(this) { announceDue = true } } }
    /** What Ready adds to the announcement, and how it reads that of others: the noise key and the mark give a name. */
    var mark: ByteArray? = null; private set
    private var readMark: (ByteArray, ByteArray) -> String? = { _, _ -> null }

    val events = Channel<BitEvent>(Channel.UNLIMITED)
    private val _peers = MutableStateFlow<List<BitPeer>>(emptyList())
    val peers: StateFlow<List<BitPeer>> = _peers

    private val random = SecureRandom()

    private class Peer(val fingerprint: String, val noise: ByteArray) {
        var name = ""; var signing = ByteArray(0); var mark: ByteArray? = null; var family: String? = null; var announcement: BitPacket? = null; var seen = 0L
    }
    private class Line {
        var session: NoiseSession? = null; var since = 0L
        /** Still good for what was on its way when it was replaced. */
        var old: NoiseSession? = null; var oldUntil = 0L
        var hands: NoiseHandshake? = null; var handsSince = 0L
        /** Greetings since there was a line: each waits longer for its answer, as that can come from far. */
        var tried = 0
        val patience get() = minOf(4_000L + 4_000L * tried, 12_000L)
        /** Sealed for the line that is being made: through other phones it can come before the end of the greeting. */
        val early = ArrayDeque<BitPacket>()
        var failed = 0; var media = false; val asked = ArrayDeque<Long>()
    }
    private class Side(val link: BitLink) { var peer: String? = null; val arrived = ArrayDeque<Long>() }
    private class Pieces(val type: Int, val total: Int, val since: Long) { val parts = HashMap<Int, ByteArray>(); var size = 0; var last = since }

    private val sides = LinkedHashMap<BitLink, Side>()
    private val people = HashMap<String, Peer>()
    private val lines = HashMap<String, Line>()
    /** False: only from a neighbour that filled a gap, which is not for passing on. */
    private val heard = object : LinkedHashMap<String, Boolean>() { override fun removeEldestEntry(e: Map.Entry<String, Boolean>) = size > 10_000 }
    private val coming = LinkedHashMap<String, Pieces>()
    /** What was said to everyone lately, for those who come later. */
    private val said = LinkedHashMap<String, BitPacket>()
    private val saidPieces = LinkedHashMap<String, BitPacket>()
    private val answered = HashMap<String, ArrayDeque<Long>>()
    private val handshakes = ArrayDeque<Long>()
    private var announceDue = false
    private var announced = 0L
    private var synced = 0L
    private var syncs = 0
    private var lastTime = 0L

    // ---------------- from outside ----------------

    fun setFamily(mark: ByteArray?, read: (ByteArray, ByteArray) -> String?) = synchronized(this) {
        readMark = read
        if (!mark.contentEquals(this.mark)) { this.mark = mark; announceDue = true }
        for (p in people.values) {
            val before = p.family
            p.family = p.mark?.let { read(p.noise, it) }
            if (p.family != null && p.family != before) events.trySend(BitEvent.Ready(shown(p)))
        }
        show()
    }

    fun attach(link: BitLink) { synchronized(this) { sides[link] = Side(link); announce(listOf(link)) } }

    fun detach(link: BitLink) { synchronized(this) { sides.remove(link); show() } }

    fun isConnected(id: String) = synchronized(this) { sides.values.any { it.peer == id } }
    val connections get() = synchronized(this) { sides.size }

    fun received(link: BitLink, frame: ByteArray) = synchronized(this) {
        val side = sides[link] ?: return@synchronized
        val now = clock()
        // More than Bluetooth can carry of full packets: nobody sends this much who means well.
        if (!allow(side.arrived, now, 1_000, 1_000)) return@synchronized
        BitPacket.decode(frame)?.let { take(it, side, now, whole = false) }
    }

    /** From time to time: about every second. */
    fun tick() = synchronized(this) {
        val now = clock()
        coming.values.removeAll { now - it.last > 30_000 || now - it.since > 300_000 }
        said.values.removeAll { now - it.time > if (it.type == BitType.FILE) PIECES_KEPT else SAID_KEPT }
        saidPieces.values.removeAll { now - it.time > PIECES_KEPT }
        for (l in lines.values) { if (l.hands != null && now - l.handsSince > 12_000) { l.hands = null; l.early.clear() }; if (l.old != null && now > l.oldUntil) l.old = null }
        val near = sides.values.mapNotNull { it.peer }.toSet()
        val gone = people.filter { (id, p) -> now - p.seen > (if (id in near) 600_000 else GONE) }.keys
        if (gone.isNotEmpty()) { people.keys.removeAll(gone); lines.keys.removeAll(gone); answered.keys.removeAll(gone); show() }
        if (sides.isNotEmpty() && (announceDue || now - announced > 20_000)) announce(sides.keys.toList())
        if (near.isNotEmpty() && now - synced > 30_000) { synced = now; near.forEach(::ask) }
    }

    /** Says goodbye, so that others do not wait for this phone. */
    fun leave() = synchronized(this) {
        if (sides.isNotEmpty()) out(me.sign(packet(BitType.LEAVE, null, ByteArray(0))))
        people.clear(); lines.clear(); show()
    }

    fun say(text: String): Boolean = synchronized(this) {
        if (sides.values.none { it.peer != null }) return@synchronized false
        val p = me.sign(packet(BitType.MESSAGE, null, text.toByteArray()))
        remember(said, p); out(p); true
    }

    fun sayFile(f: BitFile): Boolean = synchronized(this) {
        if (sides.values.none { it.peer != null }) return@synchronized false
        val p = me.sign(packet(BitType.FILE, null, f.encode(), version = 2))
        remember(said, p); out(p); true
    }

    /** True when there is a line to them; otherwise one is made, and [BitEvent.Ready] comes once it is there. */
    fun canWrite(id: String): Boolean = synchronized(this) {
        if (id !in people) return@synchronized false
        val l = lines.getOrPut(id, ::Line); val now = clock()
        val s = l.session
        // A new one now and then.
        if (s != null && (now - l.since > 3_600_000 || s.used > 9_000)) greet(id, l, now)
        if (s != null) return@synchronized true
        greet(id, l, now); false
    }
    /** Whether they said, over the line, that they take files. */
    fun takesFiles(id: String) = synchronized(this) { lines[id]?.media == true }

    /** [inside]: see [BitInside]. [everyWay]: not only straight to them, when that did not work. False without a line. */
    fun write(id: String, inside: ByteArray, everyWay: Boolean = false): Boolean = synchronized(this) {
        val s = lines[id]?.session ?: return@synchronized false
        val p = packet(BitType.ENCRYPTED, id.unhex(), s.seal(inside))
        if (p.encode().size > 120_000) return@synchronized false
        out(p, everyWay = everyWay); true
    }

    // ---------------- sending ----------------

    /** A time of its own for each packet: it is part of what tells them apart. */
    private fun packet(type: Int, to: ByteArray?, payload: ByteArray, ttl: Int = TTL, version: Int = if (payload.size > 0xFFFF) 2 else 1): BitPacket {
        lastTime = maxOf(clock(), lastTime + 1)
        return BitPacket(type, ttl, lastTime, me.idBytes, to, payload, version = version)
    }

    private fun announce(to: List<BitLink>) {
        val near = sides.values.mapNotNull { it.peer }.distinct().take(10).map { it.unhex() }
        val p = me.sign(packet(BitType.ANNOUNCE, null, Announcement(name, me.noise, me.signing, near, Announcement.MEDIA, mark).encode()))
        if (to.size == sides.size) { announced = clock(); announceDue = false }
        to.forEach { send(it, p) }
    }

    /** To everyone in reach but [not], or straight to who it is for. */
    private fun out(p: BitPacket, not: BitLink? = null, everyWay: Boolean = false) {
        if (!everyWay) p.to?.let { to -> sides.values.find { it.peer == to && it.link !== not }?.let { send(it.link, p); return } }
        // Two phones can be connected twice, once from each side.
        val done = HashSet<String>()
        sides[not]?.peer?.let(done::add)
        for (s in sides.values) if (s.link !== not && (s.peer == null || done.add(s.peer!!))) send(s.link, p)
    }

    private val pieceIds = object : LinkedHashMap<String, ByteArray>() { override fun removeEldestEntry(e: Map.Entry<String, ByteArray>) = size > 100 }
    private fun send(link: BitLink, p: BitPacket) {
        val room = minOf(BitPiece.ROOM, link.room)
        val plain = p.encode()
        if (plain.size <= room || p.type == BitType.FRAGMENT) {
            // Only what is sealed hides its length.
            val b = if (p.type == BitType.ENCRYPTED || p.type == BitType.HANDSHAKE) BitPacket.wireBlock(plain.size).let { if (it <= room) BitPacket.pad(plain, it) else plain } else plain
            link.send(b, bulk = p.type == BitType.FRAGMENT)
            return
        }
        // The same pieces for everyone, so that each helps the other out.
        val id = pieceIds.getOrPut("${p.id}/$room") { ByteArray(8).also(random::nextBytes) }
        for (piece in BitPiece.cut(p, id, room)) {
            if (p.broadcast && !p.syncReply && p.type == BitType.FILE) remember(saidPieces, piece)
            link.send(piece.encode(), bulk = true)
        }
    }

    private fun remember(where: LinkedHashMap<String, BitPacket>, p: BitPacket) {
        where[p.id] = p
        while (where.size > KEPT) where.remove(where.keys.first())
    }

    // ---------------- what arrives ----------------

    private fun allow(times: ArrayDeque<Long>, now: Long, within: Long, most: Int): Boolean {
        while (times.isNotEmpty() && (now - times.first() > within || times.first() > now)) times.removeFirst()
        if (times.size >= most) return false
        times.addLast(now); return true
    }

    /** [whole]: put together from pieces, which were passed on by themselves. */
    private fun take(p: BitPacket, side: Side, now: Long, whole: Boolean) {
        if (p.from == me.id || p.route.size != p.route.distinctBy { it.hex() }.size) return
        val age = now - p.time
        val forMe = p.to == me.id
        when (p.type) {
            BitType.ANNOUNCE -> announcement(p, side, now, age, whole)
            BitType.MESSAGE, BitType.FILE -> {
                if (!p.broadcast || age > (if (p.type == BitType.FILE) PIECES_KEPT else SAID_KEPT) || age < -AHEAD) return
                if (p.id in heard) { passOn(p, side, whole); return }
                val who = people[p.from] ?: return
                if (!BitIdentity.verify(p, who.signing)) return
                heard[p.id] = p.ttl > 0
                who.seen = maxOf(who.seen, minOf(p.time, now))
                remember(said, p)
                if (p.type == BitType.FILE) BitFile.decode(p.payload)?.let { events.trySend(BitEvent.PublicFile(shown(who), p.id, it, p.time)) }
                else p.payload.toString(Charsets.UTF_8).trim().takeIf { it.isNotEmpty() && it.length <= BitInside.MAX_TEXT }?.let { events.trySend(BitEvent.Public(shown(who), it, p.time)) }
                if (!whole) relay(p, side)
            }
            BitType.LEAVE -> {
                if (age !in -AHEAD..CLOCKS || p.id in heard) return
                val who = people[p.from] ?: return
                if (!BitIdentity.verify(p, who.signing)) return
                heard[p.id] = true
                people.remove(p.from); lines.remove(p.from); show()
                relay(p, side)
            }
            BitType.REQUEST_SYNC -> {
                // Only between neighbours.
                if (p.ttl != 0 || p.syncReply || side.peer != p.from || !p.broadcast && !forMe || age !in -CLOCKS..CLOCKS || p.id in heard) return
                heard[p.id] = true
                if (allow(answered.getOrPut(p.from) { ArrayDeque() }, now, 30_000, 8)) BitSync.decode(p.payload)?.let { answer(it, side.link, now) }
            }
            BitType.FRAGMENT -> {
                if (age !in -AHEAD..(if (p.broadcast) PIECES_KEPT else CLOCKS)) return
                if (p.id in heard) { passOn(p, side, whole); return }
                heard[p.id] = p.ttl > 0
                val piece = BitPiece.read(p.payload) ?: return
                if (forMe || p.broadcast) {
                    if (p.broadcast && piece.type == BitType.FILE) remember(saidPieces, p)
                    gather(p, piece, now)?.let { take(it, side, now, whole = true) }
                }
                if (!forMe) relay(p, side)
            }
            BitType.HANDSHAKE, BitType.ENCRYPTED -> {
                if (p.broadcast || age !in -CLOCKS..CLOCKS || p.id in heard) return
                heard[p.id] = true
                if (!forMe) { if (!whole) relay(p, side); return }
                if (p.type == BitType.HANDSHAKE) greeted(p, now) else opened(p, now)
            }
            // Live voice and video would empty the battery for strangers.
            BitType.VOICE, BitType.VIDEO -> return
            else -> {
                if (forMe || whole || age !in -CLOCKS..SAID_KEPT || p.id in heard) return
                heard[p.id] = true
                relay(p, side)
            }
        }
    }

    /** Heard before, but that copy went no further: this one may be the only one that reaches those behind this phone. */
    private fun passOn(p: BitPacket, side: Side, whole: Boolean) {
        if (whole || p.ttl <= 1 || heard[p.id] != false) return
        if (p.type != BitType.FRAGMENT && people[p.from]?.let { BitIdentity.verify(p, it.signing) } != true) return
        heard[p.id] = true
        relay(p, side)
    }

    private fun relay(p: BitPacket, from: Side) {
        if (p.ttl <= 1 || p.syncReply) return
        val on = p.with(ttl = minOf(p.ttl, TTL) - 1)
        scope.launch {
            delay(relayAfter.random())
            synchronized(this@BitMesh) {
                // The sender may have said which way.
                val at = p.route.indexOfFirst { it.contentEquals(me.idBytes) }
                val next = if (at >= 0) p.route.getOrNull(at + 1)?.hex() ?: p.to else null
                val straight = next?.let { n -> sides.values.find { it.peer == n } }
                if (straight != null) send(straight.link, on) else out(on, not = from.link)
            }
        }
    }

    private fun announcement(p: BitPacket, side: Side, now: Long, age: Long, whole: Boolean) {
        // Old ones come with old messages, to know who wrote them.
        if (age < -CLOCKS || age > if (p.ttl == 0) SAID_KEPT else CLOCKS) return
        val direct = p.ttl >= TTL && !whole
        val before = people[p.from]
        if (p.id in heard) { if (direct && before?.announcement?.id == p.id) bind(side, p.from); passOn(p, side, whole); return }
        val a = Announcement.decode(p.payload) ?: return
        val fingerprint = BitIdentity.fingerprint(a.noise)
        if (!fingerprint.startsWith(p.from) || !BitIdentity.verify(p, a.signing)) return
        // Whoever has the encryption key decides which one they sign with; who came first, until they prove it.
        if (before != null && (!before.noise.contentEquals(a.noise) || !before.signing.contentEquals(a.signing))) return
        heard[p.id] = p.ttl > 0
        if (before == null && people.size >= 500) return
        val who = before ?: Peer(fingerprint, a.noise).also { people[p.from] = it; it.signing = a.signing }
        val family = who.family
        if ((who.announcement?.time ?: 0) <= p.time) {
            who.name = a.name.ifBlank { "anon" }; who.mark = a.mark; who.family = a.mark?.let { readMark(a.noise, it) }; who.announcement = p
        }
        // An old one only says who they are, not that they are here.
        if (age <= CLOCKS) {
            val new = now - who.seen > GONE || who.family != family && who.family != null
            who.seen = maxOf(who.seen, minOf(p.time.coerceAtLeast(now - 60_000), now))
            if (direct) bind(side, p.from)
            if (new) { announceDue = true; events.trySend(BitEvent.Ready(shown(who))) }
        }
        show()
        if (!whole) relay(p, side)
    }

    private fun bind(side: Side, id: String) {
        if (side.peer == id) return
        side.peer = id
        // They may not have been ready yet when this phone said who it is.
        announceDue = true
        people[id]?.seen = clock()
        show()
        // What was said before they came.
        ask(id)
        people[id]?.let { events.trySend(BitEvent.Ready(shown(it))) }
    }

    private fun shown(p: Peer) = BitPeer(p.fingerprint, p.name, p.family, sides.values.any { it.peer == p.fingerprint.take(16) }, p.seen)
    private fun show() { val now = clock(); _peers.value = people.values.filter { now - it.seen <= 600_000 }.map(::shown).sortedWith(compareBy({ it.family == null }, { !it.direct }, { it.name.lowercase() })) }

    private fun gather(p: BitPacket, piece: BitPiece, now: Long): BitPacket? {
        if (piece.type == BitType.FRAGMENT) return null
        val most = if (p.broadcast) 2_600 else BitPiece.MOST
        if (piece.total > most) return null
        val key = "${p.from}/${p.to}/${piece.id}"
        val c = coming.getOrPut(key) {
            // The oldest makes room, and nobody takes all of it.
            if (coming.keys.count { it.startsWith(p.from) } >= 16) return null
            while (coming.size >= 64) coming.remove(coming.keys.first())
            Pieces(piece.type, piece.total, now)
        }
        if (c.type != piece.type || c.total != piece.total || piece.index in c.parts) return null
        c.parts[piece.index] = piece.data; c.size += piece.data.size; c.last = now
        if (c.size > BitPacket.MAX_PAYLOAD) { coming.remove(key); return null }
        while (coming.values.sumOf { it.size } > 4 * 1024 * 1024) coming.remove(coming.keys.first { it != key })
        if (c.parts.size < c.total) return null
        coming.remove(key)
        val b = ByteArray(c.size); var at = 0
        for (i in 0 until c.total) c.parts[i]!!.let { it.copyInto(b, at); at += it.size }
        return BitPacket.decode(b)?.takeIf { it.type == piece.type && it.from == p.from && it.to == p.to }
    }

    // ---------------- lines to one person ----------------

    private fun greet(id: String, l: Line, now: Long) {
        if (l.hands != null && now - l.handsSince < l.patience) return
        if (!allow(l.asked, now, 60_000, 8) || !allow(handshakes, now, 60_000, 60)) return
        if (l.hands != null) l.tried++
        val h = me.handshake(initiator = true)
        l.hands = h; l.handsSince = now
        // Every way: who they are connected to is only what was heard.
        out(packet(BitType.HANDSHAKE, id.unhex(), h.write()), everyWay = true)
    }

    private fun greeted(p: BitPacket, now: Long) {
        val id = p.from
        val l = lines[id] ?: if (lines.size < 500) Line().also { lines[id] = it } else return
        try {
            when (p.payload.size) {
                32 -> {
                    // Both began at once: the one with the larger address lets the other go on.
                    val mine = l.hands?.takeIf { it.initiator && now - l.handsSince < 10_000 }
                    if (mine != null && me.id < id) return
                    if (!allow(l.asked, now, 60_000, 12) || !allow(handshakes, now, 60_000, 60)) return
                    val h = me.handshake(initiator = false)
                    h.read(p.payload)
                    l.hands = h; l.handsSince = now
                    out(packet(BitType.HANDSHAKE, p.sender, h.write()), everyWay = true)
                }
                96 -> {
                    val h = l.hands?.takeIf { it.initiator } ?: return
                    l.hands = null
                    h.read(p.payload)
                    if (!isThem(id, h)) return
                    out(packet(BitType.HANDSHAKE, p.sender, h.write()), everyWay = true)
                    open(id, l, h, now)
                }
                64 -> {
                    val h = l.hands?.takeIf { !it.initiator } ?: return
                    l.hands = null
                    h.read(p.payload)
                    if (isThem(id, h)) open(id, l, h, now)
                }
            }
        } catch (_: GeneralSecurityException) { l.hands = null } catch (_: IllegalStateException) { l.hands = null }
    }

    private fun isThem(id: String, h: NoiseHandshake): Boolean {
        val key = h.theirs!!
        if (!BitIdentity.fingerprint(key).startsWith(id)) return false
        // Someone announced another key for this address.
        people[id]?.let { if (!it.noise.contentEquals(key)) people.remove(id) }
        return true
    }

    private fun open(id: String, l: Line, h: NoiseHandshake, now: Long) {
        l.old = l.session; l.oldUntil = now + 30_000
        l.session = h.session(); l.since = now; l.failed = 0; l.tried = 0; l.media = false
        write(id, BitInside.state(Announcement.MEDIA, me.signing))
        people[id]?.let { events.trySend(BitEvent.Ready(shown(it))) }
        val early = l.early.toList(); l.early.clear()
        early.forEach { opened(it, now) }
    }

    private fun opened(p: BitPacket, now: Long) {
        val l = lines[p.from]
        fun NoiseSession.attempt() = try { open(p.payload) } catch (_: GeneralSecurityException) { null }
        val b = l?.session?.attempt() ?: l?.old?.takeIf { now < l.oldUntil }?.attempt()
        if (b == null || b.isEmpty()) {
            if (l?.hands?.initiator == false) { if (l.early.size < 16 && p.payload.size <= 4096) l.early.addLast(p); return }
            // They have a line that this phone lost, as after a restart. A few, as anyone can send nonsense in their name.
            if (p.from in people) { val k = l ?: Line().also { lines[p.from] = it }; if (k.session == null || ++k.failed >= 3) { k.failed = 0; greet(p.from, k, now) } }
            return
        }
        l!!.failed = 0
        val who = people[p.from] ?: return
        who.seen = maxOf(who.seen, minOf(p.time, now))
        val data = b.copyOfRange(1, b.size)
        when (b[0].toInt()) {
            BitInside.MESSAGE -> BitInside.readMessage(data)?.let { (id, text) -> events.trySend(BitEvent.Private(shown(who), id, text, p.time)) }
            BitInside.DELIVERED, BitInside.READ -> if (data.size <= 255) events.trySend(BitEvent.Receipt(shown(who), data.toString(Charsets.UTF_8), b[0].toInt() == BitInside.READ))
            BitInside.STATE -> BitInside.readState(data)?.let { (can, signing) ->
                l.media = can and Announcement.MEDIA != 0L
                // Proven now, whoever announced what before.
                if (!who.signing.contentEquals(signing)) { who.signing = signing; who.mark = null; who.family = null; who.announcement = null; show() }
                if (l.media) events.trySend(BitEvent.Ready(shown(who)))
            }
            BitInside.FILE, BitInside.FILE_OLD -> BitFile.decode(data)?.let { f -> events.trySend(BitEvent.PrivateFile(shown(who), BitFile.privateId(p.from, me.id, f.name), f, null, p.time)) }
            BitInside.READY_FILE -> {
                val n = if (data.size < 2) return else ((data[0].toInt() and 0xFF) shl 8) or (data[1].toInt() and 0xFF)
                if (n > data.size - 2) return
                BitFile.decode(data.copyOfRange(2 + n, data.size))?.let { f -> events.trySend(BitEvent.PrivateFile(shown(who), "", f, data.copyOfRange(2, 2 + n).toString(Charsets.UTF_8), p.time)) }
            }
        }
    }

    // ---------------- filling gaps ----------------

    private fun fresh(types: BitSync, now: Long): List<BitPacket> = people.values.filter { now - it.seen <= GONE }.mapNotNull { it.announcement }.filter { types.wants(BitType.ANNOUNCE) && now - it.time <= GONE } +
        said.values.filter { types.wants(it.type) } + saidPieces.values.filter { types.wants(BitType.FRAGMENT) }

    private fun ask(id: String) {
        val link = sides.values.find { it.peer == id }?.link ?: return
        fun request(vararg types: Int) {
            val bits = types.fold(0L) { a, t -> a or (1L shl BitSync.bit(t)) }
            val all = fresh(BitSync(1, 1, ByteArray(0), bits, null), clock()).sortedByDescending { it.time }.map { it.id.unhex() to it.time }
            send(link, me.sign(packet(BitType.REQUEST_SYNC, id.unhex(), BitSync.of(all, bits).encode(), ttl = 0)))
        }
        request(BitType.ANNOUNCE, BitType.MESSAGE)
        if (syncs++ % 4 == 0) request(BitType.FRAGMENT, BitType.FILE)
    }

    private fun answer(r: BitSync, link: BitLink, now: Long) {
        val missing = fresh(r, now).filter { p ->
            val piece = if (p.type == BitType.FRAGMENT) p.payload.copyOf(8).hex() else null
            if (r.pieces != null) piece in r.pieces && !r.has(p.id.unhex()) else !(r.since != null && p.time < r.since) && !r.has(p.id.unhex())
        }.toMutableList()
        // Who wrote it must be known before what they wrote.
        val writers = missing.filter { it.type == BitType.MESSAGE || it.type == BitType.FILE }.map { it.from }.toSet()
        for (w in writers) people[w]?.announcement?.let { a -> if (missing.none { it.id == a.id } && !r.has(a.id.unhex())) missing += a }
        for (p in missing.sortedWith(compareBy({ it.type != BitType.ANNOUNCE }, { it.time })).take(200)) send(link, p.with(ttl = 0, syncReply = true))
    }

    companion object {
        const val TTL = 7
        /** Not heard for this long: out of reach. */
        const val GONE = 180_000L
        private const val CLOCKS = 600_000L
        private const val AHEAD = 120_000L
        private const val SAID_KEPT = 6 * 3_600_000L
        private const val PIECES_KEPT = 15 * 60_000L
        private const val KEPT = 600
    }
}
