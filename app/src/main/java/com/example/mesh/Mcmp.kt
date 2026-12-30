package com.example.mesh

import android.content.Context
import android.util.JsonReader
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.Reader
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

/**
 * MCMP v3, the text compression of MCO Advanced (github.com/HDDen/meshcore-open, MIT licence, © 2025 zjs81; see docs/MCMP_V3_PROTOCOL.md there).
 * An arithmetic coder driven by a language model of English and Russian; other languages work too, with less gain. Both ends must work out
 * exactly the same figures, so the arithmetic below follows the original step by step. `McmpTest` holds its reference messages: a change that
 * breaks one of them can no longer be read by other apps. The model is the asset `mesh/model-en-ru.json`, byte for byte the original's.
 */
class Mcmp internal constructor(private val vocab: IntArray, private val order: Int, private val levels: List<Map<String, IntArray>>) {
    private val index = HashMap<Int, Int>(vocab.size * 2).apply { vocab.forEachIndexed { i, c -> put(c, i) } }
    private val scripts = IntArray(vocab.size) { script(vocab[it]) }
    private val esc = index.getValue(ESC)
    private val eof = index.getValue(EOF)

    /** The text as it goes inside a v3 body: compressed, or plain UTF-8 when that is shorter. */
    fun compress(text: String): ByteArray {
        if (text.isEmpty()) return ByteArray(0)
        val cps = text.codePoints().toArray()
        val escapes = cps.any { it !in index }
        val coder = Encoder()
        val context = Context(order)
        for (c in cps) {
            val highs = cdf(context, escapes)
            val i = index[c]
            coder.symbol(highs, i ?: esc)
            if (i == null) escape(coder, c)
            context.add(c)
        }
        coder.symbol(cdf(context, escapes), eof)
        val packed = byteArrayOf(if (escapes) 1 else 0) + coder.finish()
        val plain = text.toByteArray()
        return if (packed.size > plain.size && plain[0].toInt() and 0xFF >= 2) plain else packed
    }

    /** Throws [MeshFormatException] when it is not valid. */
    fun decompress(data: ByteArray): String {
        if (data.isEmpty()) return ""
        val first = data[0].toInt() and 0xFF
        if (first > 1) return strictUtf8(data)
        if (data.size == 1) return ""
        return decode(data.copyOfRange(1, data.size), first == 1)
    }

    /** The older `mcmp2:` text form, only read. */
    fun readV2(text: String): String = when (text.firstOrNull()) {
        '!' -> ""
        '"' -> decode(Base91.decode(text.substring(1)), false)
        '#' -> decode(Base91.decode(text.substring(1)), true)
        else -> throw MeshFormatException("not MCMP v2")
    }

    private fun decode(data: ByteArray, escapes: Boolean): String {
        val coder = Decoder(data)
        val context = Context(order)
        val out = StringBuilder()
        repeat(DECODE_LIMIT) {
            val i = coder.symbol(cdf(context, escapes))
            if (i == eof) return out.toString()
            var c = vocab[i]
            if (i == esc && escapes) {
                c = unescape(coder)
                if (c > 0x10FFFF || c in 0xD800..0xDFFF) throw MeshFormatException("invalid character")
            }
            out.appendCodePoint(c)
            context.add(c)
        }
        return out.toString()
    }

    /** The last [order] characters. */
    private class Context(private val order: Int) {
        val last = IntArray(order) { BOS }
        fun add(c: Int) { last.copyInto(last, 0, 1); last[order - 1] = c }
        fun tail(n: Int) = String(last, order - n, n)
    }

    /** The upper bound of each symbol's share of [SCALE], given what came before. */
    private fun cdf(context: Context, escapes: Boolean): IntArray {
        val found = arrayOfNulls<IntArray>(order + 1)
        val weights = DoubleArray(order + 1)
        var totalWeight = 0.0
        var longest = -1
        for (n in order downTo 0) {
            val counts = levels[n][context.tail(n)] ?: continue
            val total = counts[0]
            if (total <= 0) continue
            val weight = ((n + 1) * (n + 1) * (n + 1)).toDouble() * ln((total + 1).toDouble()) * (total / (total + 1.5))
            found[n] = counts; weights[n] = weight; totalWeight += weight
            longest = max(longest, n)
        }
        val boost = if (longest <= 2) 32 else 8
        var near = NONE
        for (i in order - 1 downTo 0) {
            if (context.last[i] == BOS) continue
            near = script(context.last[i])
            if (near != COMMON) break
        }
        val freqs = IntArray(vocab.size)
        var small = 0
        for (i in vocab.indices) {
            val s = scripts[i]
            freqs[i] = when {
                i == esc -> if (escapes) ESC_SHARE else 0
                near != NONE && near != COMMON && (s == near || s == COMMON) -> boost
                s == COMMON -> max(1, boost / 3)
                else -> 1
            }
            small += freqs[i]
        }
        if (totalWeight > 0) {
            val scale = SCALE - small
            for (n in order downTo 0) {
                val counts = found[n] ?: continue
                val factor = (weights[n] / totalWeight) * scale / counts[0]
                for (k in 1 until counts.size) freqs[counts[k] ushr COUNT_BITS] += ((counts[k] and COUNT_MASK) * factor).toInt()
            }
        }
        var diff = SCALE - freqs.sum()
        if (diff > 0) {
            var top = 0
            for (i in 1 until freqs.size) if (freqs[i] > freqs[top]) top = i
            freqs[top] += diff
        } else if (diff < 0) {
            for (i in freqs.indices.sortedByDescending { freqs[it] }) {
                val less = min(freqs[i] - 1, -diff)
                freqs[i] -= less; diff += less
                if (diff >= 0) break
            }
        }
        var sum = 0
        for (i in freqs.indices) { sum += freqs[i]; freqs[i] = sum }
        return freqs
    }

    private fun escape(coder: Encoder, c: Int) {
        val block = BLOCKS.indexOfFirst { c in it }
        if (block >= 0) {
            coder.uniform(block, BLOCKS.size + 1)
            coder.uniform(c - BLOCKS[block].first, BLOCKS[block].last - BLOCKS[block].first + 1)
        } else {
            coder.uniform(BLOCKS.size, BLOCKS.size + 1)
            for (shift in intArrayOf(0, 7, 14)) coder.uniform((c shr shift) and 0x7F, 128)
        }
    }

    private fun unescape(coder: Decoder): Int {
        val block = coder.uniform(BLOCKS.size + 1)
        if (block < BLOCKS.size) return BLOCKS[block].first + coder.uniform(BLOCKS[block].last - BLOCKS[block].first + 1)
        return coder.uniform(128) or (coder.uniform(128) shl 7) or (coder.uniform(128) shl 14)
    }

    private class Encoder {
        private var low = 0L
        private var high = MASK
        private var pending = 0
        private val out = ByteArrayOutputStream()
        private var bits = 0
        private var count = 0

        fun symbol(highs: IntArray, i: Int) = code(if (i > 0) highs[i - 1].toLong() else 0L, highs[i].toLong(), SCALE.toLong())
        fun uniform(i: Int, of: Int) = code(i.toLong(), i + 1L, of.toLong())

        private fun code(from: Long, to: Long, total: Long) {
            val range = high - low + 1
            high = low + range * to / total - 1
            low += range * from / total
            while (true) {
                if (high < HALF) bit(0)
                else if (low >= HALF) { bit(1); low -= HALF; high -= HALF }
                else if (low >= QUARTER && high < 3 * QUARTER) { pending++; low -= QUARTER; high -= QUARTER }
                else break
                low = (low shl 1) and MASK
                high = ((high shl 1) or 1) and MASK
            }
        }

        private fun bit(b: Int) {
            put(b)
            while (pending > 0) { put(1 - b); pending-- }
        }

        private fun put(b: Int) {
            bits = (bits shl 1) or b
            if (++count == 8) { out.write(bits); bits = 0; count = 0 }
        }

        fun finish(): ByteArray {
            pending++
            bit(if (low < QUARTER) 0 else 1)
            while (count != 0) put(0)
            return out.toByteArray()
        }
    }

    private class Decoder(private val data: ByteArray) {
        private var low = 0L
        private var high = MASK
        private var value = 0L
        private var pos = 0

        init { repeat(32) { value = (value shl 1) or next() } }

        private fun next(): Long {
            if (pos >= data.size * 8) return 0
            val b = (data[pos shr 3].toInt() shr (7 - (pos and 7))) and 1
            pos++
            return b.toLong()
        }

        fun symbol(highs: IntArray): Int {
            val at = ((value - low + 1) * SCALE - 1) / (high - low + 1)
            var l = 0
            var r = highs.size - 1
            while (l < r) { val m = (l + r) ushr 1; if (highs[m] <= at) l = m + 1 else r = m }
            take(if (l > 0) highs[l - 1].toLong() else 0L, highs[l].toLong(), SCALE.toLong())
            return l
        }

        fun uniform(of: Int): Int {
            val i = (((value - low + 1) * of - 1) / (high - low + 1)).toInt().coerceIn(0, of - 1)
            take(i.toLong(), i + 1L, of.toLong())
            return i
        }

        private fun take(from: Long, to: Long, total: Long) {
            val range = high - low + 1
            high = low + range * to / total - 1
            low += range * from / total
            while (true) {
                val less = if (high < HALF) 0L else if (low >= HALF) HALF else if (low >= QUARTER && high < 3 * QUARTER) QUARTER else break
                low = ((low - less) shl 1) and MASK
                high = (((high - less) shl 1) or 1) and MASK
                value = (((value - less) shl 1) or next()) and MASK
            }
        }
    }

    companion object {
        private const val BOS = 2
        private const val EOF = 3
        private const val ESC = 4
        private const val ESC_SHARE = 500
        private const val SCALE = 1 shl 20
        private const val DECODE_LIMIT = 4096
        private const val MASK = 0xFFFFFFFFL
        private const val HALF = 0x80000000L
        private const val QUARTER = 0x40000000L
        // A count of the model with its symbol, in one Int.
        private const val COUNT_BITS = 20
        private const val COUNT_MASK = (1 shl COUNT_BITS) - 1

        private const val NONE = -1
        private const val COMMON = 0
        private fun script(c: Int) = when {
            c < 0x41 -> COMMON
            c <= 0x24F || c in 0x1E00..0x1EFF -> 1
            c in 0x400..0x52F -> 2
            c > 0xFFFF -> COMMON
            else -> 3
        }

        private val BLOCKS = listOf(
            0x0400..0x04FF, 0x0100..0x024F, 0x2000..0x206F, 0x2190..0x21FF, 0x2600..0x27BF,
            0x1F300..0x1F5FF, 0x1F600..0x1F64F, 0x1F900..0x1F9FF, 0xFE00..0xFE0F, 0x1FA70..0x1FAFF
        )

        @Volatile private var loaded: Mcmp? = null

        /** Reads the model once (about a second on a phone): not on the main thread. */
        fun get(context: android.content.Context): Mcmp = loaded ?: synchronized(this) {
            loaded ?: load(context.assets.open("mesh/model-en-ru.json")).also { loaded = it }
        }

        internal fun load(input: InputStream): Mcmp = input.bufferedReader().use(::read)

        private fun read(reader: Reader): Mcmp {
            val json = JsonReader(reader)
            var order = 0
            val symbols = sortedSetOf<String>()
            val raw = mutableListOf<Map<String, List<Pair<String, Int>>>>()
            json.beginObject()
            while (json.hasNext()) when (json.nextName()) {
                "o" -> order = json.nextInt()
                "v" -> { json.beginArray(); while (json.hasNext()) symbols += json.nextString(); json.endArray() }
                "c" -> {
                    json.beginArray()
                    while (json.hasNext()) {
                        val level = HashMap<String, List<Pair<String, Int>>>()
                        json.beginObject()
                        while (json.hasNext()) {
                            val context = json.nextName()
                            val counts = ArrayList<Pair<String, Int>>(4)
                            json.beginObject()
                            while (json.hasNext()) counts += json.nextName() to json.nextInt()
                            json.endObject()
                            level[context] = counts
                        }
                        json.endObject()
                        raw += level
                    }
                    json.endArray()
                }
                else -> json.skipValue()
            }
            // Sorted by UTF-16 unit, as the original does: each symbol's place in the coding depends on it.
            symbols += EOF.toChar().toString(); symbols += ESC.toChar().toString()
            val place = symbols.withIndex().associate { it.value to it.index }
            val levels = raw.map { level ->
                level.mapValues { (_, counts) ->
                    // The first number is the total, also of symbols that are not in the list.
                    val known = counts.filter { it.first in place }
                    IntArray(known.size + 1).also { a ->
                        a[0] = counts.sumOf { it.second }
                        known.forEachIndexed { i, (s, n) -> a[i + 1] = (place.getValue(s) shl COUNT_BITS) or n }
                    }
                }
            }
            return Mcmp(symbols.map { it.codePointAt(0) }.toIntArray(), order, levels)
        }
    }
}

class MeshFormatException(message: String) : Exception(message)

internal fun strictUtf8(data: ByteArray): String =
    try { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(data)).toString() } catch (_: java.nio.charset.CharacterCodingException) { throw MeshFormatException("not UTF-8") }

/** A message in an MCMP v3 container: what it says, when it was sent, and who sent it when that is inside. */
data class McmpMessage(val text: String, val time: Long, val sender: String? = null, val signed: Boolean = false)

/** The v3 container (`docs/MCMP_V3_PROTOCOL.md` upstream). Signatures are read past, not checked. */
object McmpV3 {
    const val PREFIX = "mcmp3:"

    fun body(mcmp: Mcmp, m: McmpMessage): ByteArray {
        val w = ByteWriter().u8(if (m.sender != null) 4 else 0).u32(m.time)
        m.sender?.let { val b = it.toByteArray(); w.varuint(b.size).bytes(b) }
        return w.bytes(mcmp.compress(m.text)).done()
    }

    fun read(mcmp: Mcmp, body: ByteArray): McmpMessage {
        val r = ByteReader(body)
        val flags = r.u8()
        if (flags and 7.inv() != 0) throw MeshFormatException("a newer MCMP v3")
        val time = r.u32()
        val sender = if (flags and 4 != 0) strictUtf8(r.bytes(r.varuint())) else null
        if (flags and 2 != 0) r.bytes(64)
        if (flags and 1 != 0) { r.bytes(r.varuint()); r.u32() }
        return McmpMessage(mcmp.decompress(r.rest()), time, sender, flags and 2 != 0)
    }

    fun text(mcmp: Mcmp, m: McmpMessage) = PREFIX + Base91.encode(body(mcmp, m))

    /** The message when [text] is compressed (v3, or the older v2), null when it is ordinary text or damaged. */
    fun fromText(mcmp: Mcmp, text: String, time: Long): McmpMessage? {
        val t = text.trim()
        return try {
            when {
                t.startsWith(PREFIX) && t.length > PREFIX.length -> read(mcmp, Base91.decode(t.substring(PREFIX.length)))
                t.startsWith("mcmp2:") -> McmpMessage(mcmp.readV2(t.substring(6)), time)
                else -> null
            }
        } catch (_: MeshFormatException) { null }
    }
}

/** basE91, which puts bytes in printable characters (about 23% longer). */
object Base91 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789!#$%&()*+,./:;<=>?@[]^_`{|}~\""
    private val VALUES = IntArray(128) { ALPHABET.indexOf(it.toChar()) }

    fun encode(data: ByteArray): String {
        val out = StringBuilder(data.size * 5 / 4 + 2)
        var n = 0
        var bits = 0
        for (b in data) {
            n = n or ((b.toInt() and 0xFF) shl bits)
            bits += 8
            if (bits > 13) {
                var v = n and 8191
                if (v > 88) { n = n ushr 13; bits -= 13 } else { v = n and 16383; n = n ushr 14; bits -= 14 }
                out.append(ALPHABET[v % 91]).append(ALPHABET[v / 91])
            }
        }
        if (bits > 0) {
            out.append(ALPHABET[n % 91])
            if (bits > 7 || n > 90) out.append(ALPHABET[n / 91])
        }
        return out.toString()
    }

    fun decode(text: String): ByteArray {
        val out = ByteArrayOutputStream(text.length)
        var b = 0
        var n = 0
        var v = -1
        for (ch in text) {
            val d = if (ch.code < 128) VALUES[ch.code] else -1
            if (d < 0) throw MeshFormatException("not basE91")
            if (v < 0) { v = d; continue }
            v += d * 91
            b = b or (v shl n)
            n += if (v and 8191 > 88) 13 else 14
            do { out.write(b and 0xFF); b = b ushr 8; n -= 8 } while (n > 7)
            v = -1
        }
        if (v >= 0) out.write((b or (v shl n)) and 0xFF)
        return out.toByteArray()
    }
}

/** Little-endian numbers, as MeshCore uses. */
class ByteWriter {
    private val out = ByteArrayOutputStream()
    fun u8(v: Int) = apply { out.write(v) }
    fun u16(v: Int) = apply { out.write(v); out.write(v shr 8) }
    fun u32(v: Long) = apply { for (s in 0..24 step 8) out.write((v shr s).toInt()) }
    fun varuint(v: Int) = apply { var x = v; while (x > 0x7F) { out.write(x or 0x80); x = x ushr 7 }; out.write(x) }
    fun bytes(b: ByteArray) = apply { out.write(b, 0, b.size) }
    /** [text] in exactly [size] bytes, ended by at least one zero, never cut inside a character. */
    fun fixed(text: String, size: Int) = apply { val b = fitUtf8(text, size - 1); bytes(b.copyOf(size)) }
    fun done(): ByteArray = out.toByteArray()
}

class ByteReader(private val data: ByteArray, private var at: Int = 0) {
    val left get() = data.size - at
    fun u8(): Int { if (left < 1) throw MeshFormatException("too short"); return data[at++].toInt() and 0xFF }
    fun s8(): Int = u8().toByte().toInt()
    fun u16() = u8() or (u8() shl 8)
    fun u32(): Long { var v = 0L; for (s in 0..24 step 8) v = v or (u8().toLong() shl s); return v }
    fun i32() = u32().toInt()
    fun varuint(): Int {
        var v = 0
        for (s in 0..21 step 7) { val b = u8(); v = v or ((b and 0x7F) shl s); if (b and 0x80 == 0) return v }
        throw MeshFormatException("number too long")
    }
    fun bytes(n: Int): ByteArray { if (n < 0 || n > left) throw MeshFormatException("too short"); return data.copyOfRange(at, at + n).also { at += n } }
    fun rest() = bytes(left)
    fun fixed(n: Int): String { val b = bytes(n); val end = b.indexOf(0).let { if (it < 0) b.size else it }; return String(b, 0, end) }
}

/** As much of [text] as fits in [max] bytes of UTF-8. */
fun fitUtf8(text: String, max: Int): ByteArray {
    val b = text.toByteArray()
    if (b.size <= max) return b
    var end = max.coerceAtLeast(0)
    while (end > 0 && b[end].toInt() and 0xC0 == 0x80) end--
    return b.copyOf(end)
}

fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
fun String.unhex(): ByteArray = ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
