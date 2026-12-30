package com.example.mesh

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater

/** A small file as it travels over the mesh. [id]: 8 hex digits, chosen by the sender. */
class MeshFile(val id: String, val time: Long, val sender: String, val name: String, val mime: String, val content: ByteArray)

/**
 * Files over the mesh: cut into numbered pieces, each fit for one message. Piece 0 says what the file is; every piece says how many there are, so
 * whoever misses some can ask for them. In a channel a piece is data of type [MeshAppData.READY]; to one person it is text, `rf1:` and basE91.
 */
object MeshFiles {
    /** Bytes of a file after compression: what fits in 255 pieces, also when they go as text. */
    const val MAX_BYTES = 23_000
    /** A sealed picture up to this size goes as it is, and a larger one as a small copy. */
    const val PICTURE_BYTES = 6500
    const val TEXT_PREFIX = "rf1:"
    private const val KIND_PIECE = 0x11
    private const val KIND_MISSING = 0x12
    private const val KIND_STOPPED = 0x13
    private const val KIND_HELLO = 0x14
    /** Versions before 1.66 ignore it. */
    private const val KIND_PARCEL = 0x15
    /** From 1.67. */
    private const val KIND_HAVE = 0x16
    /** The type of a message too long for one packet, which travels as a file. */
    const val LONG_TEXT = "text/x-ready-message"
    private const val HEAD = 7
    private const val STORED = 0
    private const val DEFLATED = 1
    private const val MCMP = 2
    private const val MAX_UNPACKED = 200_000

    sealed class Packet {
        /** [parcel]: not of a file, but of something sealed between phones. */
        class Piece(val id: String, val index: Int, val total: Int, val data: ByteArray, val parcel: Boolean = false) : Packet()
        class Missing(val id: String, val indexes: List<Int>) : Packet()
        /** [name] no longer shares a position. */
        class Stopped(val name: String) : Packet()
        /** [name] has these of what was said after [since], and may lack the rest. [ids]: 8 hex digits each. */
        class Have(val name: String, val since: Long, val ids: List<String>) : Packet()
        /** The radio of [name] in the family has the public key [key]: others can now write to them directly. */
        class Hello(val name: String, val key: String, val radioName: String) : Packet()
    }

    /** The bytes a file takes, and how they are packed: as they are, deflated, or MCMP for short texts, whichever is smallest. */
    fun pack(mcmp: Mcmp?, mime: String, content: ByteArray): Pair<Int, ByteArray> {
        val options = mutableListOf(STORED to content)
        if (content.size <= MAX_UNPACKED) options += DEFLATED to deflate(content)
        if (mcmp != null && mime.startsWith("text/") && content.size <= 4000) runCatching { strictUtf8(content) }.getOrNull()?.let { t ->
            val packed = mcmp.compress(t)
            if (runCatching { mcmp.decompress(packed) == t }.getOrDefault(false)) options += MCMP to packed
        }
        return options.minBy { it.second.size }
    }

    /** [room]: the most bytes one piece may take. */
    fun cut(mcmp: Mcmp?, f: MeshFile, room: Int): List<ByteArray> {
        val (how, packed) = pack(mcmp, f.mime, f.content)
        require(packed.size <= MAX_BYTES) { "Too large for MeshCore" }
        val step = room - HEAD
        val total = 1 + (packed.size + step - 1) / step
        val crc = CRC32().apply { update(packed) }.value
        val sender = fitUtf8(f.sender, 40)
        val mime = f.mime.take(40).toByteArray()
        val head = ByteWriter().u32(f.time).u32(crc).u8(how).u8(mime.size).bytes(mime).u8(sender.size).bytes(sender)
        head.bytes(fitUtf8(f.name, step - head.done().size))
        fun piece(i: Int, data: ByteArray) = ByteWriter().u8(KIND_PIECE).bytes(f.id.unhex()).u8(i).u8(total).bytes(data).done()
        return listOf(piece(0, head.done())) + (1 until total).map { i -> piece(i, packed.copyOfRange((i - 1) * step, minOf(packed.size, i * step))) }
    }

    /** A parcel of nearby phones, as it is: it cannot be compressed, and says itself what it is. [id]: the first 8 digits of its own. */
    fun cutParcel(id: String, bytes: ByteArray, room: Int): List<ByteArray> {
        require(bytes.size <= MAX_BYTES) { "Too large for MeshCore" }
        val parts = bytes.asList().chunked(room - HEAD) { it.toByteArray() }
        return parts.mapIndexed { i, p -> ByteWriter().u8(KIND_PARCEL).bytes(id.unhex()).u8(i).u8(parts.size).bytes(p).done() }
    }

    fun missing(id: String, indexes: List<Int>) = ByteWriter().u8(KIND_MISSING).bytes(id.unhex()).bytes(indexes.take(80).map { it.toByte() }.toByteArray()).done()
    /** [all]: ids and times, newest first. Those that do not fit in [room] are left out, and so is their time. [since]: when they all fit. */
    fun have(name: String, since: Long, all: List<Pair<String, Long>>, room: Int): ByteArray {
        val n = fitUtf8(name, 40)
        val fit = (room - 6 - n.size) / 4
        val w = ByteWriter().u8(KIND_HAVE).u32(all.getOrNull(fit)?.second ?: since).u8(n.size).bytes(n)
        all.take(fit).forEach { w.bytes(it.first.unhex()) }
        return w.done()
    }
    fun stopped(name: String) = ByteWriter().u8(KIND_STOPPED).bytes(fitUtf8(name, 60)).done()
    fun hello(name: String, key: String, radioName: String) = fitUtf8(name, 60).let { ByteWriter().u8(KIND_HELLO).bytes(key.unhex()).u8(it.size).bytes(it).bytes(fitUtf8(radioName, 32)).done() }

    fun read(data: ByteArray): Packet {
        val r = ByteReader(data)
        return when (val kind = r.u8()) {
            KIND_PIECE, KIND_PARCEL -> {
                val id = r.bytes(4).hex(); val i = r.u8(); val total = r.u8()
                if (total < 1 || i >= total) throw MeshFormatException("not a piece")
                Packet.Piece(id, i, total, r.rest(), kind == KIND_PARCEL)
            }
            KIND_MISSING -> Packet.Missing(r.bytes(4).hex(), r.rest().map { it.toInt() and 0xFF })
            KIND_HAVE -> { val since = r.u32(); val name = strictUtf8(r.bytes(r.u8())); Packet.Have(name, since, r.rest().asList().chunked(4).filter { it.size == 4 }.map { it.toByteArray().hex() }) }
            KIND_STOPPED -> Packet.Stopped(strictUtf8(r.rest()))
            KIND_HELLO -> { val key = r.bytes(32).hex(); val name = strictUtf8(r.bytes(r.u8())); Packet.Hello(name, key, strictUtf8(r.rest())) }
            else -> throw MeshFormatException("from a newer Ready")
        }
    }

    fun text(piece: ByteArray) = TEXT_PREFIX + Base91.encode(piece)
    /** The most bytes of a piece that still fit in one direct message. */
    val TEXT_ROOM = textRoom(MeshProtocol.MAX_TEXT)
    fun textRoom(limit: Int) = (1..limit).last { n -> TEXT_PREFIX.length + (n * 8 + 12) / 13 * 2 <= limit }

    fun join(mcmp: Mcmp?, id: String, pieces: List<ByteArray>): MeshFile {
        val r = ByteReader(pieces[0])
        val time = r.u32(); val crc = r.u32(); val how = r.u8()
        val mime = strictUtf8(r.bytes(r.u8()))
        val sender = strictUtf8(r.bytes(r.u8()))
        val name = strictUtf8(r.rest())
        val packed = ByteArrayOutputStream().apply { pieces.drop(1).forEach { write(it) } }.toByteArray()
        if (CRC32().apply { update(packed) }.value != crc) throw MeshFormatException("damaged file")
        val content = when (how) {
            STORED -> packed
            DEFLATED -> inflate(packed)
            MCMP -> (mcmp ?: throw MeshFormatException("no model")).decompress(packed).toByteArray()
            else -> throw MeshFormatException("from a newer Ready")
        }
        return MeshFile(id, time, sender, name, mime, content)
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(9, true).apply { setInput(b); finish() }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (!d.finished()) out.write(buffer, 0, d.deflate(buffer))
        d.end()
        return out.toByteArray()
    }

    private fun inflate(b: ByteArray): ByteArray {
        val i = Inflater(true).apply { setInput(b + 0) }
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        try {
            while (!i.finished()) {
                val n = i.inflate(buffer)
                if (n == 0 && (i.needsInput() || i.needsDictionary())) throw MeshFormatException("damaged file")
                out.write(buffer, 0, n)
                // Something small that unpacks to something huge.
                if (out.size() > MAX_UNPACKED) throw MeshFormatException("too large")
            }
        } catch (e: java.util.zip.DataFormatException) { throw MeshFormatException("damaged file") } finally { i.end() }
        return out.toByteArray()
    }
}

/** Puts arriving pieces together. Not thread-safe: used by the one coroutine that takes messages. */
class MeshFileReader(private val mcmp: () -> Mcmp?) {
    private class Partial(val total: Int, val from: String, var heard: Long) {
        val pieces = arrayOfNulls<ByteArray>(total)
        var asked = 0
        val missing get() = pieces.indices.filter { pieces[it] == null }
    }
    private val open = LinkedHashMap<String, Partial>()
    private val done = LinkedHashSet<String>()

    /** How far each unfinished file is: received pieces and total, by file id. */
    fun progress(): Map<String, Pair<Int, Int>> = open.filterValues { it.from != PARCELS }.mapValues { (_, p) -> p.pieces.count { it != null } to p.total }

    /** The file when [p] completes it. [from] keeps apart what different chats send. */
    fun add(from: String, p: MeshFiles.Packet.Piece, now: Long): MeshFile? = whole(from, p, now) { MeshFiles.join(mcmp(), p.id, it) }
    /** The same for a parcel. [ok]: whether it is what its id says. */
    fun addParcel(p: MeshFiles.Packet.Piece, now: Long, ok: (ByteArray) -> Boolean): ByteArray? = whole(PARCELS, p, now) { all ->
        ByteArrayOutputStream().apply { all.forEach { write(it) } }.toByteArray().also { if (!ok(it)) throw MeshFormatException("damaged parcel") }
    }

    private fun <T> whole(from: String, p: MeshFiles.Packet.Piece, now: Long, join: (List<ByteArray>) -> T): T? {
        if ("$from ${p.id}" in done) return null
        val f = open[p.id]?.takeIf { it.total == p.total && it.from == from } ?: Partial(p.total, from, now).also {
            open[p.id] = it
            if (open.size > 20) open.remove(open.keys.first())
        }
        f.pieces[p.index] = p.data
        f.heard = now
        f.asked = 0
        if (f.missing.isNotEmpty()) return null
        open.remove(p.id)
        // Two phones may have sent the same picture, each made small in its own way: mixed pieces are of no use, and it may come again.
        val t = runCatching { join(f.pieces.map { it!! }) }.getOrNull() ?: return null
        done += "$from ${p.id}"
        if (done.size > 200) done.remove(done.first())
        return t
    }

    /** Someone else asked for these: no need to ask again soon. */
    fun othersAsked(id: String, now: Long) { open[id]?.heard = now }

    /** Files that stopped arriving [quiet] ms ago: from whom, and the request to send. Asked for three times, then given up. */
    fun toAsk(now: Long, quiet: Long): List<Pair<String, ByteArray>> {
        open.entries.removeAll { it.value.asked >= 3 && now - it.value.heard > quiet }
        return open.entries.filter { now - it.value.heard > quiet }.map { (id, f) ->
            f.asked++
            f.heard = now
            f.from to MeshFiles.missing(id, f.missing)
        }
    }

    companion object { /** Where parcels come from: the family's channel, but not a file in it. */ const val PARCELS = "parcels" }
}
