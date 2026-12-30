package com.example.data.local

import android.database.sqlite.SQLiteDatabase
import com.github.luben.zstd.ZstdInputStreamNoFinalizer
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.GZIPInputStream

/** A map file of the library that holds only tiles: MBTiles or PMTiles. */
interface TileFile : Closeable {
    val map: LibraryMap
    val title: String
    /** One tile (counted from the top), or null when the file has none there. */
    fun tile(z: Int, x: Int, y: Int): ByteArray?

    companion object {
        val KINDS = setOf("mbtiles", "pmtiles")

        /** Opens a map file. Throws with a message for the user when it can't be used. */
        fun open(kind: String, file: File): TileFile = try {
            if (kind == "mbtiles") MbtilesFile(file) else PmtilesFile(FileBytes.of(file))
        } catch (e: LibraryException) { throw e } catch (e: Exception) {
            throw LibraryException("That map file can't be read: it may be damaged")
        }

        /** What the tiles are, from one of them: what the file says of itself is not always right. */
        internal fun formatOf(tile: ByteArray): String = MbtilesMeta.sniff(tile)
            ?: runCatching { VectorTile.parse(tile) }.getOrNull()?.takeIf { it.layers.isNotEmpty() }?.let { "pbf" }
            ?: throw LibraryException("Ready can't draw the tiles of this map. Use a map with png, jpg, webp or vector (pbf) tiles.")

        internal val WORLD = listOf(-180.0, -85.05, 180.0, 85.05)
    }
}

/** MBTiles: an SQLite database, with rows counted from the bottom. */
private class MbtilesFile(file: File) : TileFile {
    private val db = SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY)
    override val map: LibraryMap
    override val title: String

    init {
        try {
            val meta = HashMap<String, String>()
            runCatching { db.rawQuery("SELECT name, value FROM metadata", null).use { c -> while (c.moveToNext()) meta[c.getString(0).lowercase()] = c.getString(1).orEmpty() } }
            val first = db.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { c -> if (c.moveToFirst()) c.getBlob(0) else null } ?: throw LibraryException("This map file has no tiles")
            // The zooms that really have tiles win over what the file says.
            val (low, high) = db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c -> c.moveToFirst(); c.getInt(0) to c.getInt(1) }
            val format = TileFile.formatOf(first)
            val bounds = MbtilesMeta.bounds(meta["bounds"])?.let { b -> ZimMap.bounds(JSONArray(b.toList())) } ?: TileFile.WORLD
            map = LibraryMap(format, format, low, high, bounds, meta["attribution"].orEmpty())
            title = meta["name"].orEmpty().trim()
        } catch (e: Throwable) { db.close(); throw e }
    }

    override fun tile(z: Int, x: Int, y: Int): ByteArray? =
        db.rawQuery("SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?", arrayOf("$z", "$x", "${MbtilesMeta.tmsRow(z, y)}")).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }

    override fun close() = db.close()
}

/** PMTiles version 3: directories of tile numbers along a Hilbert curve. Ported from the Hub's `server/maps.mjs`: change both. */
internal class PmtilesFile(private val bytes: FileBytes) : TileFile {
    private class Entry(val tile: Long, var offset: Long = 0, var length: Int = 0, var run: Long = 0)

    override val map: LibraryMap
    override val title: String
    private val rootOffset: Long
    private val rootLength: Int
    private val leafOffset: Long
    private val dataOffset: Long
    private val packing: Int
    private val tilePacking: Int
    private val directories = object : LinkedHashMap<Long, List<Entry>>(16, 0.75f, true) { override fun removeEldestEntry(e: Map.Entry<Long, List<Entry>>) = size > 64 }

    init {
        try {
            val h = bytes.read(0, 127)
            if (h.size < 127 || String(h, 0, 7, Charsets.ISO_8859_1) != "PMTiles") throw LibraryException("That is not a PMTiles file")
            if (h[7].toInt() != 3) throw LibraryException("Only PMTiles version 3 is supported")
            val b = ByteBuffer.wrap(h).order(ByteOrder.LITTLE_ENDIAN)
            rootOffset = b.getLong(8); rootLength = length(b.getLong(16)); leafOffset = b.getLong(40); dataOffset = b.getLong(56)
            packing = h[97].toInt(); tilePacking = h[98].toInt()
            val meta = runCatching { JSONObject(String(unpack(bytes.read(b.getLong(24), length(b.getLong(32))), packing), Charsets.UTF_8)) }.getOrDefault(JSONObject())
            title = meta.optString("name").trim()
            val format = when (h[99].toInt()) { 1 -> "pbf"; 2 -> "png"; 3 -> "jpg"; 4 -> "webp"; else -> throw LibraryException("Ready can't draw the tiles of this map. Use a map with png, jpg, webp or vector (pbf) tiles.") }
            if (tilePacking !in setOf(0, 1, 2, 4)) throw LibraryException(PACKED)
            val box = JSONArray(listOf(102, 106, 110, 114).map { b.getInt(it) / 1e7 })
            map = LibraryMap(format, format, h[100].toInt().coerceIn(0, 26), h[101].toInt().coerceIn(0, 26), ZimMap.bounds(box) ?: TileFile.WORLD, meta.optString("attribution"))
            directory(rootOffset, rootLength) // a damaged file is refused now
        } catch (e: Throwable) { bytes.close(); throw e }
    }

    private fun length(n: Long): Int = if (n in 0..MAX) n.toInt() else throw LibraryException("That map file can't be read: it may be damaged")

    private fun unpack(b: ByteArray, how: Int): ByteArray = when (how) {
        0, 1 -> b
        2 -> whole(GZIPInputStream(b.inputStream()))
        4 -> whole(ZstdInputStreamNoFinalizer(b.inputStream()))
        else -> throw LibraryException(PACKED)
    }

    private fun whole(from: InputStream): ByteArray = from.use { i ->
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(1 shl 16)
        while (true) { val n = i.read(part); if (n < 0) break; out.write(part, 0, n); if (out.size() > MAX) throw LibraryException("That map file can't be read: it may be damaged") }
        out.toByteArray()
    }

    private fun directory(offset: Long, length: Int): List<Entry> = synchronized(directories) {
        directories.getOrPut(offset) {
            val r = VectorTile.Reader(unpack(bytes.read(offset, length), packing))
            val n = r.long()
            if (n !in 0..MAX / 4) throw LibraryException("That map file can't be read: it may be damaged")
            var last = 0L
            val e = ArrayList<Entry>()
            repeat(n.toInt()) { last += r.long(); e.add(Entry(last)) }
            e.forEach { it.run = r.long() }
            e.forEach { it.length = length(r.long()) }
            e.forEachIndexed { i, x -> val v = r.long(); x.offset = if (v == 0L && i > 0) e[i - 1].offset + e[i - 1].length else v - 1 }
            e
        }
    }

    override fun tile(z: Int, x: Int, y: Int): ByteArray? {
        if (z !in 0..26 || x < 0 || y < 0 || x >= 1 shl z || y >= 1 shl z) return null
        val id = tileId(z, x, y)
        var offset = rootOffset
        var length = rootLength
        repeat(4) {
            val entries = directory(offset, length)
            val at = entries.binarySearch { it.tile.compareTo(id) }.let { if (it >= 0) it else -it - 2 }
            val e = entries.getOrNull(at) ?: return null
            if (e.run > 0) return if (id - e.tile < e.run) unpack(bytes.read(dataOffset + e.offset, e.length), tilePacking) else null
            offset = leafOffset + e.offset; length = e.length
        }
        return null
    }

    override fun close() = bytes.close()

    companion object {
        private const val MAX = 64L shl 20
        private const val PACKED = "This PMTiles file uses a compression Ready cannot read; convert it with gzip compression"

        /** The number of a tile along the Hilbert curve, after those of all lower zooms. */
        fun tileId(z: Int, x: Int, y: Int): Long {
            var d = ((1L shl (2 * z)) - 1) / 3
            var px = x
            var py = y
            var s = (1 shl z) / 2
            while (s >= 1) {
                val rx = if (px and s > 0) 1 else 0
                val ry = if (py and s > 0) 1 else 0
                d += s.toLong() * s * ((3 * rx) xor ry)
                if (ry == 0) {
                    if (rx == 1) { px = s - 1 - px; py = s - 1 - py }
                    val t = px; px = py; py = t
                }
                s /= 2
            }
            return d
        }
    }
}
