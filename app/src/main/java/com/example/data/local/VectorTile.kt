package com.example.data.local

import java.io.ByteArrayInputStream
import java.util.zip.GZIPInputStream

/** A Mapbox vector tile (what .pbf map tiles are), read just far enough to draw it. */
class VectorTile private constructor(val layers: List<Layer>) {
    class Layer(val name: String, val extent: Int, val features: List<Feature>)

    class Feature(private val b: ByteArray, val type: Int, private val tags: IntArray, private val from: Int, private val to: Int, private val keys: List<String>, private val values: List<Any>) {
        /** The value of a tag, as text. */
        operator fun get(key: String): String? {
            for (i in 0 until tags.size - 1 step 2) if (keys.getOrNull(tags[i]) == key) return values.getOrNull(tags[i + 1])?.toString()
            return null
        }
        fun number(key: String): Double? = get(key)?.toDoubleOrNull()

        /** Walks over the shape, in units of [Layer.extent]. */
        fun draw(move: (Int, Int) -> Unit, line: (Int, Int) -> Unit = { _, _ -> }, close: () -> Unit = {}) {
            val r = Reader(b, from, to)
            var x = 0
            var y = 0
            while (r.more) {
                val c = r.int()
                val n = c ushr 3
                when (c and 7) {
                    1 -> repeat(n) { x += r.zigzag(); y += r.zigzag(); move(x, y) }
                    2 -> repeat(n) { x += r.zigzag(); y += r.zigzag(); line(x, y) }
                    7 -> close()
                    else -> return
                }
            }
        }
    }

    internal class Reader(val b: ByteArray, var at: Int = 0, val end: Int = b.size) {
        val more get() = at < end
        fun long(): Long {
            var v = 0L
            var shift = 0
            while (true) {
                if (at >= end || shift > 63) throw IllegalArgumentException("damaged tile")
                val c = b[at++].toInt()
                v = v or ((c and 0x7f).toLong() shl shift)
                if (c and 0x80 == 0) return v
                shift += 7
            }
        }
        fun int() = long().toInt()
        fun zigzag(): Int { val v = int(); return (v ushr 1) xor -(v and 1) }
        /** The part that follows, by its length. */
        fun part(): Reader { val n = int(); if (n < 0 || n > end - at) throw IllegalArgumentException("damaged tile"); return Reader(b, at, at + n).also { at += n } }
        fun text() = part().let { String(b, it.at, it.end - it.at, Charsets.UTF_8) }
        fun fixed(n: Int): Long { if (at + n > end) throw IllegalArgumentException("damaged tile"); var v = 0L; for (i in 0 until n) v = v or ((b[at + i].toLong() and 0xff) shl (8 * i)); at += n; return v }
        fun skip(wire: Int) { when (wire) { 0 -> long(); 1 -> fixed(8); 2 -> part(); 5 -> fixed(4); else -> throw IllegalArgumentException("damaged tile") } }
        fun ints(): IntArray { val p = part(); var a = IntArray(16); var n = 0; while (p.more) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = p.int() }; return a.copyOf(n) }
    }

    companion object {
        private const val MAX = 32 shl 20

        /** Reads a tile, compressed or not. Throws when it is not one. */
        fun parse(data: ByteArray): VectorTile {
            val b = if (data.size > 2 && data[0] == 0x1f.toByte() && data[1] == 0x8b.toByte()) GZIPInputStream(ByteArrayInputStream(data)).use { g ->
                val out = java.io.ByteArrayOutputStream(data.size * 3)
                val part = ByteArray(1 shl 16)
                while (true) { val n = g.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MAX) throw IllegalArgumentException("tile too large") }
                out.toByteArray()
            } else data
            val r = Reader(b)
            val layers = ArrayList<Layer>()
            while (r.more) {
                val tag = r.int()
                if (tag == 0x1a) layers.add(layer(r.part())) else r.skip(tag and 7)
            }
            return VectorTile(layers)
        }

        private fun layer(r: Reader): Layer {
            var name = ""
            var extent = 4096
            val keys = ArrayList<String>()
            val values = ArrayList<Any>()
            val features = ArrayList<Feature>()
            while (r.more) {
                val tag = r.int()
                when (tag) {
                    0x0a -> name = r.text()
                    0x12 -> feature(r.part(), keys, values)?.let(features::add)
                    0x1a -> keys.add(r.text())
                    0x22 -> values.add(value(r.part()))
                    0x28 -> extent = r.int().coerceAtLeast(1)
                    else -> r.skip(tag and 7)
                }
            }
            return Layer(name, extent, features)
        }

        private fun feature(r: Reader, keys: List<String>, values: List<Any>): Feature? {
            var tags = IntArray(0)
            var type = 0
            var shape: Reader? = null
            while (r.more) {
                val tag = r.int()
                when (tag) { 0x12 -> tags = r.ints(); 0x18 -> type = r.int(); 0x22 -> shape = r.part(); else -> r.skip(tag and 7) }
            }
            return shape?.let { Feature(it.b, type, tags, it.at, it.end, keys, values) }
        }

        private fun value(r: Reader): Any {
            var v: Any = ""
            while (r.more) {
                val tag = r.int()
                when (tag) {
                    0x0a -> v = r.text()
                    0x15 -> v = Float.fromBits(r.fixed(4).toInt())
                    0x19 -> v = Double.fromBits(r.fixed(8))
                    0x20, 0x28 -> v = r.long()
                    0x30 -> v = r.long().let { (it ushr 1) xor -(it and 1) }
                    0x38 -> v = r.long() != 0L
                    else -> r.skip(tag and 7)
                }
            }
            return v
        }
    }
}
