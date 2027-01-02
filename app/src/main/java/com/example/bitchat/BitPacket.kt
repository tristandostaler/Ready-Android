package com.example.bitchat

import com.example.mesh.hex
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

/** What a Bitchat packet is about. Kinds that are not here are only passed on. */
object BitType {
    const val ANNOUNCE = 0x01
    const val MESSAGE = 0x02
    const val LEAVE = 0x03
    const val HANDSHAKE = 0x10
    const val ENCRYPTED = 0x11
    const val FRAGMENT = 0x20
    const val REQUEST_SYNC = 0x21
    const val FILE = 0x22
    const val VOICE = 0x29
    const val VIDEO = 0x2D
}

internal fun sha256(vararg parts: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").run { parts.forEach(::update); digest() }

/**
 * One packet of Bitchat's Bluetooth mesh. Ported from `BinaryProtocol` of permissionlesstech/bitchat and bitchat-android, whose test vectors are in `resources/bitchat`.
 *
 * [packed]: the payload as it was compressed by its sender. It is kept, as another deflater makes other bytes and the signature is over these. [received]: it is not one of this phone,
 * so it is never compressed differently than it came.
 */
class BitPacket(
    val type: Int, val ttl: Int, val time: Long, val sender: ByteArray, val recipient: ByteArray?, val payload: ByteArray,
    val signature: ByteArray? = null, val version: Int = if (payload.size > 0xFFFF) 2 else 1, val route: List<ByteArray> = emptyList(), val syncReply: Boolean = false,
    private val packed: ByteArray? = null, private val received: Boolean = false
) {
    val from: String get() = sender.hex()
    val to: String? get() = recipient?.takeUnless { r -> r.all { it == (-1).toByte() } }?.hex()
    val broadcast get() = to == null

    /** What tells packets apart, also for other phones (`PacketIdUtil`). */
    val id: String by lazy { sha256(byteArrayOf(type.toByte()), sender, ByteBuffer.allocate(8).putLong(time).array(), payload).copyOf(16).hex() }

    fun with(ttl: Int = this.ttl, signature: ByteArray? = this.signature, syncReply: Boolean = this.syncReply) =
        BitPacket(type, ttl, time, sender, recipient, payload, signature, version, route, syncReply, packed, received)

    fun encode(): ByteArray {
        val wire = packed ?: if (received) null else pack(type, payload)
        val body = wire ?: payload
        val routed = version >= 2 && route.isNotEmpty()
        val sizeBytes = if (version >= 2) 4 else 2
        val length = body.size + if (wire != null) sizeBytes else 0
        require(version >= 2 || length <= 0xFFFF && payload.size <= 0xFFFF) { "Too long" }
        val b = ByteBuffer.allocate(12 + sizeBytes + 8 + (if (recipient != null) 8 else 0) + (if (routed) 1 + 8 * route.size else 0) + length + (if (signature != null) 64 else 0))
        b.put(version.toByte()).put(type.toByte()).put(ttl.toByte()).putLong(time)
        b.put(((if (recipient != null) RECIPIENT else 0) or (if (signature != null) SIGNATURE else 0) or (if (wire != null) PACKED else 0) or (if (routed) ROUTE else 0) or (if (syncReply) REPLY else 0)).toByte())
        fun size(n: Int) { if (version >= 2) b.putInt(n) else b.putShort(n.toShort()) }
        size(length)
        b.put(sender)
        recipient?.let(b::put)
        if (routed) { b.put(route.size.toByte()); route.forEach(b::put) }
        if (wire != null) size(payload.size)
        b.put(body)
        signature?.let(b::put)
        return b.array()
    }

    private fun unsigned() = BitPacket(type, 0, time, sender, recipient, payload, null, version, route, false, packed, received).encode()
    /** What the signature is over. Phones in between change the rest. */
    fun signed(): ByteArray = unsigned().let { pad(it, signingBlock(it.size)) }
    /** The second one is what Bitchat 2.0 and 2.1 on iPhones sign. */
    fun signedForms(): List<ByteArray> = unsigned().let { u -> listOf(signingBlock(u.size), wireBlock(u.size)).distinct().map { pad(u, it) }.distinctBy { it.size } }

    companion object {
        private const val RECIPIENT = 0x01
        private const val SIGNATURE = 0x02
        private const val PACKED = 0x04
        private const val ROUTE = 0x08
        private const val REPLY = 0x10
        /** More than a file of the largest size allowed. */
        const val MAX_PAYLOAD = 1_182_156
        private val BLOCKS = listOf(256, 512, 1024, 2048)

        fun signingBlock(n: Int) = BLOCKS.firstOrNull { n + 16 <= it } ?: n
        fun wireBlock(n: Int) = if (n > 2048) n else (n + 255) / 256 * 256
        /** PKCS#7, which can only say up to 255. */
        fun pad(b: ByteArray, to: Int): ByteArray { val n = to - b.size; return if (n !in 1..255) b else b.copyOf(to).also { it.fill(n.toByte(), b.size) } }
        fun unpad(b: ByteArray): ByteArray? {
            val n = (b.lastOrNull() ?: return null).toInt() and 0xFF
            if (n == 0 || n > b.size || (b.size - n until b.size).any { b[it] != n.toByte() }) return null
            return b.copyOf(b.size - n)
        }

        /** How long the packet that starts with [b] is, without padding. Null while that is not known, and for what is not one. */
        fun length(b: ByteArray): Int? {
            if (b.size < 22) return null
            val version = b[0].toInt()
            if (version != 1 && version != 2) return null
            val flags = b[11].toInt()
            var n = (if (version == 2) 24L + (ByteBuffer.wrap(b, 12, 4).int.toLong() and 0xFFFFFFFFL) else 22L + (ByteBuffer.wrap(b, 12, 2).short.toInt() and 0xFFFF))
            if (flags and RECIPIENT != 0) n += 8
            if (version == 2 && flags and ROUTE != 0) n += 1 + 8 * ((b.getOrNull(24 + if (flags and RECIPIENT != 0) 8 else 0) ?: return null).toInt() and 0xFF)
            if (flags and SIGNATURE != 0) n += 64
            return n.takeIf { it <= MAX_PAYLOAD + 4096 }?.toInt()
        }

        /** Null for anything that is not a whole packet: this comes from strangers. */
        fun decode(b: ByteArray): BitPacket? = read(b) ?: unpad(b)?.let(::read)

        private fun read(bytes: ByteArray): BitPacket? = runCatching {
            if (bytes.size < 22) return null
            val b = ByteBuffer.wrap(bytes)
            fun take(n: Int): ByteArray { require(n >= 0 && n <= b.remaining()); return ByteArray(n).also { b.get(it) } }
            val version = b.get().toInt()
            if (version != 1 && version != 2) return null
            val type = b.get().toInt() and 0xFF; val ttl = b.get().toInt() and 0xFF; val time = b.getLong(); val flags = b.get().toInt()
            fun size() = if (version == 2) b.getInt() else b.getShort().toInt() and 0xFFFF
            var length = size()
            val sender = take(8)
            val recipient = if (flags and RECIPIENT != 0) take(8) else null
            val route = if (version == 2 && flags and ROUTE != 0) List(b.get().toInt() and 0xFF) { take(8) } else emptyList()
            var packed: ByteArray? = null
            val payload = if (flags and PACKED != 0) {
                val full = size()
                length -= if (version == 2) 4 else 2
                if (length <= 0 || full !in 1..MAX_PAYLOAD || full > length.toLong() * mostPacked(type)) return null
                packed = take(length)
                inflate(packed, full) ?: return null
            } else { if (length > MAX_PAYLOAD) return null; take(length) }
            val signature = if (flags and SIGNATURE != 0) take(64) else null
            if (b.hasRemaining() || time < 0) return null
            BitPacket(type, ttl, time, sender, recipient, payload, signature, version, route, flags and REPLY != 0, packed, received = true)
        }.getOrNull()

        private fun mostPacked(type: Int) = if (type == BitType.FILE || type == BitType.ENCRYPTED) 32L else 1032L

        /** As Bitchat does it: older ones compress again to check a signature, and must get the same. */
        private fun pack(type: Int, data: ByteArray): ByteArray? {
            if (data.size < 100) return null
            val limit = minOf(data.size, 256) * 0.9
            val seen = BooleanArray(256); var n = 0
            for (x in data) { val i = x.toInt() and 0xFF; if (!seen[i]) { seen[i] = true; if (++n >= limit) return null } }
            val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
            return try {
                d.setInput(data); d.finish()
                val out = ByteArrayOutputStream(data.size); val part = ByteArray(1024)
                while (!d.finished()) out.write(part, 0, d.deflate(part))
                out.toByteArray().takeIf { it.isNotEmpty() && it.size < data.size && data.size <= it.size.toLong() * mostPacked(type) }
            } finally { d.end() }
        }

        private fun inflate(data: ByteArray, size: Int): ByteArray? {
            fun attempt(raw: Boolean): ByteArray? {
                val i = Inflater(raw)
                return try {
                    i.setInput(data)
                    val out = ByteArray(size); var n = 0
                    while (n < size) { val k = i.inflate(out, n, size - n); if (k == 0) break; n += k }
                    out.takeIf { n == size && i.inflate(ByteArray(1)) == 0 && i.finished() && i.remaining == 0 }
                } catch (_: DataFormatException) { null } finally { i.end() }
            }
            return attempt(true) ?: attempt(false)
        }
    }
}

/** Kind, length and value, one after another. [wide]: lengths of two bytes. */
internal object Tlv {
    fun write(vararg parts: Pair<Int, ByteArray>, wide: Boolean = false): ByteArray = ByteArrayOutputStream().apply {
        for ((kind, v) in parts) { write(kind); if (wide) write(v.size shr 8) else require(v.size <= 255); write(v.size and 0xFF); write(v) }
    }.toByteArray()

    /** Null when it is cut off. The last of a kind counts. */
    fun read(b: ByteArray, start: Int = 0, wide: (Int) -> Int = { 1 }): Map<Int, ByteArray>? {
        val out = HashMap<Int, ByteArray>()
        var i = start
        while (i < b.size) {
            val kind = b[i++].toInt() and 0xFF
            var n = 0L
            repeat(wide(kind)) { n = (n shl 8) or ((b.getOrNull(i++) ?: return null).toLong() and 0xFF) }
            if (n > b.size - i) return null
            out[kind] = b.copyOfRange(i, i + n.toInt()); i += n.toInt()
        }
        return out
    }
}

internal fun littleEndian(v: Long): ByteArray { var x = v; val out = ArrayList<Byte>(); do { out += x.toByte(); x = x ushr 8 } while (x != 0L); return out.toByteArray() }
internal fun fromLittleEndian(b: ByteArray): Long { var v = 0L; for (i in minOf(b.size, 8) - 1 downTo 0) v = (v shl 8) or (b[i].toLong() and 0xFF); return v }

/** Who someone is, as they say it themselves every few seconds. [mark]: Ready's own, see `BitFamily`; other apps skip it. */
class Announcement(val name: String, val noise: ByteArray, val signing: ByteArray, val neighbours: List<ByteArray> = emptyList(), val can: Long? = null, val mark: ByteArray? = null) {
    fun encode(): ByteArray = Tlv.write(*listOfNotNull(
        1 to name.toByteArray(), 2 to noise, 3 to signing,
        neighbours.takeIf { it.isNotEmpty() }?.let { n -> 4 to n.take(10).fold(ByteArray(0)) { a, b -> a + b } },
        can?.let { 5 to littleEndian(it) }, mark?.let { MARK to it }
    ).toTypedArray())

    companion object {
        /** Other Bitchat apps use 1 to 6. */
        const val MARK = 0x52
        /** Can get files in private messages. */
        const val MEDIA = 1L shl 8
        fun decode(b: ByteArray): Announcement? {
            val t = Tlv.read(b) ?: return null
            val noise = t[2]?.takeIf { it.size == 32 } ?: return null
            val signing = t[3]?.takeIf { it.size == 32 } ?: return null
            val near = t[4]?.takeIf { it.size % 8 == 0 }?.let { n -> (0 until n.size / 8).map { n.copyOfRange(it * 8, it * 8 + 8) } }.orEmpty()
            return Announcement(cleanName(t[1]?.toString(Charsets.UTF_8) ?: return null), noise, signing, near, t[5]?.let(::fromLittleEndian), t[MARK])
        }
        fun cleanName(s: String) = s.replace(Regex("\\p{C}"), "").trim().take(40)
    }
}

/** What is inside an encrypted packet: a kind and its data. */
object BitInside {
    const val MESSAGE = 0x01
    const val READ = 0x02
    const val DELIVERED = 0x03
    const val FILE_OLD = 0x09
    const val FILE = 0x20
    const val STATE = 0x21
    /** Between phones with Ready only: a file, with what Ready needs to know of it. */
    const val READY_FILE = 0x52

    /** [longer]: also what older apps do not understand. */
    fun message(id: String, text: String, longer: Boolean): ByteArray {
        val t = text.toByteArray()
        if (t.size <= 255) return byteArrayOf(MESSAGE.toByte()) + Tlv.write(0 to id.toByteArray(), 1 to t)
        require(longer && t.size <= MAX_TEXT) { "Too long" }
        return byteArrayOf(MESSAGE.toByte()) + Tlv.write(0 to id.toByteArray()) + Tlv.write(2 to t, wide = true)
    }
    fun readMessage(b: ByteArray): Pair<String, String>? {
        val t = Tlv.read(b) { if (it == 2) 2 else 1 } ?: return null
        val id = t[0]?.toString(Charsets.UTF_8)?.takeIf { it.isNotEmpty() } ?: return null
        return id to ((t[2] ?: t[1])?.takeIf { it.size <= MAX_TEXT }?.toString(Charsets.UTF_8) ?: return null)
    }
    const val MAX_TEXT = 16_000

    /** What was announced, now from someone who proved to have the key. Needed before files are sent. */
    fun state(can: Long, signing: ByteArray) = byteArrayOf(STATE.toByte(), 1) + Tlv.write(1 to littleEndian(can), 2 to signing)
    fun readState(b: ByteArray): Pair<Long, ByteArray>? {
        if (b.firstOrNull() != 1.toByte()) return null
        val t = Tlv.read(b, 1) ?: return null
        return fromLittleEndian(t[1]?.takeIf { it.size in 1..8 } ?: return null) to (t[2]?.takeIf { it.size == 32 } ?: return null)
    }
}

/** A picture or another file. */
class BitFile(val name: String, val mime: String, val content: ByteArray) {
    fun encode(): ByteArray = Tlv.write(1 to name.toByteArray(), 2 to ByteBuffer.allocate(4).putInt(content.size).array(), 3 to mime.toByteArray(), wide = true) +
        byteArrayOf(4) + ByteBuffer.allocate(4).putInt(content.size).array() + content
    companion object {
        const val MOST = 1024 * 1024
        fun decode(b: ByteArray): BitFile? {
            val t = Tlv.read(b) { if (it == 4) 4 else 2 } ?: return null
            val content = t[4]?.takeIf { it.isNotEmpty() && it.size <= MOST } ?: return null
            return BitFile(t[1]?.toString(Charsets.UTF_8).orEmpty(), t[3]?.toString(Charsets.UTF_8)?.ifEmpty { null } ?: "application/octet-stream", content)
        }
        /** The number by which Bitchat confirms a picture sent in private, where a message has one of its own. Only for names like `img_20260101_120000_<UUID>.jpg`. */
        fun privateId(from: String, to: String, name: String): String {
            val parts = listOf(from, to, name).map { it.toByteArray() }.flatMap { listOf(ByteBuffer.allocate(4).putInt(it.size).array(), it) }
            return "media-" + sha256("bitchat-private-media-message-v1".toByteArray(), *parts.toTypedArray()).hex().take(32)
        }
    }
}

/** A part of a packet that is too long for one go over Bluetooth. */
class BitPiece(val id: String, val index: Int, val total: Int, val type: Int, val data: ByteArray) {
    companion object {
        /** What every phone takes in one go. */
        const val ROOM = 512
        private const val HEAD = 13
        /** More pieces are not taken for private messages. */
        const val MOST = 256

        fun cut(p: BitPacket, id: ByteArray, room: Int = ROOM): List<BitPacket> {
            val whole = p.encode()
            val size = minOf(469, room - 22 - (if (p.recipient != null) 8 else 0) - HEAD)
            val total = (whole.size + size - 1) / size
            require(total <= 0xFFFF)
            return List(total) { i ->
                val head = ByteBuffer.allocate(HEAD).put(id).putShort(i.toShort()).putShort(total.toShort()).put(p.type.toByte()).array()
                BitPacket(BitType.FRAGMENT, p.ttl, p.time, p.sender, p.recipient, head + whole.copyOfRange(i * size, minOf(whole.size, (i + 1) * size)), syncReply = p.syncReply, received = true)
            }
        }
        fun read(b: ByteArray): BitPiece? {
            if (b.size <= HEAD) return null
            val w = ByteBuffer.wrap(b, 8, 5)
            val index = w.short.toInt() and 0xFFFF; val total = w.short.toInt() and 0xFFFF
            return if (index < total && total <= 10_000) BitPiece(b.copyOf(8).hex(), index, total, w.get().toInt() and 0xFF, b.copyOfRange(HEAD, b.size)) else null
        }
    }
}

/** "This is what I have": phones next to each other fill each other's gaps in the public chat. Ported from `GCSFilter` and `RequestSyncPacket`. */
class BitSync(val p: Int, val m: Long, val data: ByteArray, val types: Long?, val since: Long?, /** Only the pieces of these. */ val pieces: Set<String>? = null) {
    private val values by lazy { values() }
    fun has(id: ByteArray): Boolean = values.binarySearch(place(id, m)) >= 0
    fun wants(type: Int) = ((types ?: 0b11L) shr bit(type)) and 1L == 1L

    fun encode(): ByteArray = Tlv.write(*listOfNotNull(
        1 to byteArrayOf(p.toByte()), 2 to ByteBuffer.allocate(4).putInt(m.toInt()).array(), 3 to data, types?.let { 4 to littleEndian(it) }, since?.let { 5 to ByteBuffer.allocate(8).putLong(it).array() }
    ).toTypedArray(), wide = true)

    private fun values(): LongArray {
        val out = ArrayList<Long>(); var at = 0; var sum = 0L
        val bits = data.size * 8
        fun bit(): Int = if (at >= bits) -1 else ((data[at / 8].toInt() shr (7 - at % 8)) and 1).also { at++ }
        while (true) {
            var q = 0L
            while (true) { val b = bit(); if (b < 0) return out.toLongArray(); if (b == 0) break; q++ }
            var r = 0L
            repeat(p) { val b = bit(); if (b < 0) return out.toLongArray(); r = (r shl 1) or b.toLong() }
            sum += (q shl p) + r + 1
            if (sum >= m) return out.toLongArray()
            out += sum
        }
    }

    companion object {
        private const val ROOM = 256
        fun bit(type: Int) = when (type) { BitType.ANNOUNCE -> 0; BitType.MESSAGE -> 1; BitType.FRAGMENT -> 5; BitType.FILE -> 7; else -> 63 }
        private fun place(id: ByteArray, m: Long): Long = ((ByteBuffer.wrap(sha256(id)).long and Long.MAX_VALUE) % m).coerceAtLeast(1)

        /** [all]: number and time of each packet, the latest first. What does not fit is left out, and `since` says so. */
        fun of(all: List<Pair<ByteArray, Long>>, types: Long): BitSync {
            val p = 7
            var n = minOf(all.size, ROOM * 8 / (p + 2))
            while (true) {
                val m = (n.toLong() shl p).coerceAtLeast(1)
                val bits = StringBuilder(); var last = 0L
                for (v in all.take(n).map { place(it.first, m) }.toSortedSet()) {
                    val x = v - last - 1; last = v
                    repeat((x shr p).toInt()) { bits.append('1') }
                    bits.append('0'); for (i in p - 1 downTo 0) bits.append(if ((x shr i) and 1L == 1L) '1' else '0')
                }
                val data = bits.chunked(8).map { it.padEnd(8, '0').toInt(2).toByte() }.toByteArray()
                if (data.size <= ROOM) return BitSync(p, m, data, types, if (n < all.size) all[n - 1].second else null)
                n = n * 9 / 10
            }
        }
        fun decode(b: ByteArray): BitSync? {
            val t = Tlv.read(b) { 2 } ?: return null
            val p = t[1]?.singleOrNull()?.toInt()?.takeIf { it in 1..32 } ?: return null
            val m = t[2]?.takeIf { it.size == 4 }?.let { ByteBuffer.wrap(it).int.toLong() and 0xFFFFFFFFL }?.takeIf { it > 0 } ?: return null
            val pieces = t[6]?.takeIf { it.size <= 1024 }?.toString(Charsets.UTF_8)?.split(",")?.take(60)?.filter { it.length == 16 }?.toSet()?.ifEmpty { null }
            return BitSync(p, m, t[3]?.takeIf { it.size <= 1024 } ?: return null, t[4]?.takeIf { it.size in 1..8 }?.let(::fromLittleEndian), t[5]?.takeIf { it.size == 8 }?.let { ByteBuffer.wrap(it).long }, pieces)
        }
    }
}
