package com.example.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A GeoPDF's georeference, as the Hub reads it on upload: an affine transform from (lon, lat) to PDF user-space
 * points on page 1 (origin bottom-left), the map's bounds [west, south, east, north] and the page's MediaBox.
 */
data class GeoRef(
    val ax: DoubleArray, // x = ax[0]*lon + ax[1]*lat + ax[2]
    val ay: DoubleArray, // y = ay[0]*lon + ay[1]*lat + ay[2]
    val bounds: DoubleArray,
    val mediaBox: DoubleArray?
) {
    /** PDF user-space point for a position. */
    fun toPdf(lat: Double, lon: Double): Pair<Double, Double> =
        (ax[0] * lon + ax[1] * lat + ax[2]) to (ay[0] * lon + ay[1] * lat + ay[2])

    /** Position for a PDF user-space point, or null when the transform cannot be inverted. */
    fun fromPdf(x: Double, y: Double): Pair<Double, Double>? {
        val (a, b, c) = Triple(ax[0], ax[1], ax[2])
        val (d, e, f) = Triple(ay[0], ay[1], ay[2])
        val det = a * e - b * d
        if (det == 0.0) return null
        val lon = (e * (x - c) - b * (y - f)) / det
        val lat = (a * (y - f) - d * (x - c)) / det
        return lat to lon
    }

    /** True when the position is on the map (with a small margin, as the web app does). */
    fun inside(lat: Double, lon: Double): Boolean =
        lon >= bounds[0] - 0.02 && lon <= bounds[2] + 0.02 && lat >= bounds[1] - 0.02 && lat <= bounds[3] + 0.02

    companion object {
        fun parse(o: JSONObject?): GeoRef? = runCatching {
            if (o == null) return null
            val aff = o.getJSONObject("affine")
            fun arr(a: JSONArray?, n: Int) = a?.takeIf { it.length() >= n }?.let { j -> DoubleArray(n) { j.getDouble(it) } }
            val ax = arr(aff.optJSONArray("x"), 3) ?: return null
            val ay = arr(aff.optJSONArray("y"), 3) ?: return null
            val b = arr(o.optJSONArray("bounds"), 4) ?: return null
            GeoRef(ax, ay, b, arr(o.optJSONArray("mediabox"), 4))
        }.getOrNull()
    }
}

/** An MBTiles file kept on the phone. */
data class LocalMap(
    val id: Long,
    val name: String,
    val file: String,
    val format: String,
    val minZoom: Int,
    val maxZoom: Int,
    val bounds: DoubleArray?,
    val centerLat: Double?,
    val centerLon: Double?,
    val centerZoom: Int?,
    val attribution: String?
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("file", file).put("format", format)
        .put("minzoom", minZoom).put("maxzoom", maxZoom)
        .put("bounds", bounds?.let { b -> JSONArray().apply { b.forEach { put(it) } } } ?: JSONObject.NULL)
        .put("center", if (centerLat != null && centerLon != null) JSONArray().put(centerLon).put(centerLat).put(centerZoom ?: minZoom) else JSONObject.NULL)
        .put("attribution", attribution ?: JSONObject.NULL)

    companion object {
        fun fromJson(o: JSONObject): LocalMap {
            val b = o.optJSONArray("bounds")?.takeIf { it.length() == 4 }?.let { a -> DoubleArray(4) { a.optDouble(it) } }
            val c = o.optJSONArray("center")
            return LocalMap(
                id = o.optLong("id"),
                name = o.optString("name", "Map"),
                file = o.optString("file"),
                format = o.optString("format", "png"),
                minZoom = o.optInt("minzoom", 0),
                maxZoom = o.optInt("maxzoom", 18),
                bounds = b,
                centerLat = c?.optDouble(1)?.takeIf { !it.isNaN() },
                centerLon = c?.optDouble(0)?.takeIf { !it.isNaN() },
                centerZoom = c?.takeIf { it.length() > 2 }?.optInt(2),
                attribution = o.optString("attribution").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }
}

/** Metadata read from an MBTiles file, before it is added. */
internal object MbtilesMeta {
    /** Parses "w,s,e,n" bounds. */
    fun bounds(v: String?): DoubleArray? = v?.split(',')?.mapNotNull { it.trim().toDoubleOrNull() }?.takeIf { it.size == 4 }?.toDoubleArray()

    /** Parses "lon,lat[,zoom]" centre. */
    fun center(v: String?): Triple<Double, Double, Int?>? {
        val p = v?.split(',')?.map { it.trim() } ?: return null
        val lon = p.getOrNull(0)?.toDoubleOrNull() ?: return null
        val lat = p.getOrNull(1)?.toDoubleOrNull() ?: return null
        return Triple(lat, lon, p.getOrNull(2)?.toDoubleOrNull()?.toInt())
    }

    /** Picture format from a tile's first bytes, or null for vector (pbf, often gzipped) or unknown data. */
    fun sniff(b: ByteArray?): String? = when {
        b == null || b.size < 4 -> null
        b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "png"
        b[0] == 0xFF.toByte() && b[1] == 0xD8.toByte() -> "jpg"
        b.size >= 12 && String(b, 0, 4, Charsets.US_ASCII) == "RIFF" && String(b, 8, 4, Charsets.US_ASCII) == "WEBP" -> "webp"
        else -> null
    }

    /** MBTiles stores rows bottom-up (TMS); the map asks for them top-down (XYZ). */
    fun tmsRow(z: Int, y: Int) = (1 shl z) - 1 - y
}

/**
 * MBTiles files the user adds from the phone. They are copied into the app's storage, so they work with no
 * Hub and no internet, and their tiles are read straight from the file (no tile cache needed).
 */
class LocalMapStore(context: Context) {
    private val app = context.applicationContext
    private val dir = File(app.filesDir, "local_maps").apply { mkdirs() }
    private val index = File(dir, "index.json")
    private val open = HashMap<Long, SQLiteDatabase>()

    @Synchronized
    fun list(): List<LocalMap> = runCatching {
        val a = JSONArray(index.takeIf { it.exists() }?.readText() ?: "[]")
        (0 until a.length()).map { LocalMap.fromJson(a.getJSONObject(it)) }
    }.getOrDefault(emptyList())

    @Synchronized
    private fun save(maps: List<LocalMap>) {
        val tmp = File(dir, "index.json.part")
        tmp.writeText(JSONArray().apply { maps.forEach { put(it.toJson()) } }.toString())
        if (!tmp.renameTo(index)) { tmp.copyTo(index, overwrite = true); tmp.delete() }
    }

    /** Lists maps whose files are already in this folder (imported from another phone), under the ids they had there. */
    @Synchronized
    fun adopt(maps: List<LocalMap>) {
        val have = list()
        val new = maps.filter { m -> have.none { it.id == m.id } && File(dir, m.file).isFile }
        if (new.isNotEmpty()) save(have + new)
    }

    /** Copies an .mbtiles file into the app and adds it. Throws with a readable message when it can't be used. */
    fun import(uri: Uri, displayName: String?): LocalMap = add(displayName) { part ->
        app.contentResolver.openInputStream(uri)?.use { input -> part.outputStream().use { input.copyTo(it, 1 shl 16) } }
            ?: throw IllegalArgumentException("Could not read the file")
    }

    /** Adds the .mbtiles file of another phone, and takes it from where it is. Null when that map is here already. */
    fun take(file: File, name: String): LocalMap? {
        if (list().any { it.name == name && File(dir, it.file).length() == file.length() }) return null
        val map = add(name) { part -> if (!file.renameTo(part)) file.copyTo(part, overwrite = true) }
        rename(map.id, name)
        return map.copy(name = name)
    }

    fun fileOf(map: LocalMap) = File(dir, map.file)

    private fun add(displayName: String?, copy: (File) -> Unit): LocalMap {
        var id = System.currentTimeMillis()
        while (File(dir, "$id.mbtiles").exists()) id++
        val dest = File(dir, "$id.mbtiles")
        val part = File(dir, "$id.part")
        try {
            copy(part)
            if (!part.renameTo(dest)) { part.copyTo(dest, overwrite = true); part.delete() }
            val map = SQLiteDatabase.openDatabase(dest.path, null, SQLiteDatabase.OPEN_READONLY).use { db -> describe(db, id, dest.name, displayName) }
            synchronized(this) { save(list() + map) }
            return map
        } catch (e: Exception) {
            part.delete(); dest.delete()
            throw if (e is IllegalArgumentException) e else IllegalArgumentException("Not an MBTiles map file (${e.message ?: e.javaClass.simpleName})")
        }
    }

    private fun describe(db: SQLiteDatabase, id: Long, file: String, displayName: String?): LocalMap {
        val meta = HashMap<String, String>()
        runCatching {
            db.rawQuery("SELECT name, value FROM metadata", null).use { c -> while (c.moveToNext()) meta[c.getString(0).lowercase()] = c.getString(1) ?: "" }
        }
        val first: ByteArray = runCatching {
            db.rawQuery("SELECT tile_data FROM tiles LIMIT 1", null).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
        }.getOrElse { throw IllegalArgumentException("This file has no map tiles: is it an MBTiles file?") }
            ?: throw IllegalArgumentException("This map file has no tiles")
        val declared = meta["format"]?.lowercase()?.trim()
        val format = MbtilesMeta.sniff(first) ?: runCatching { VectorTile.parse(first) }.getOrNull()?.takeIf { it.layers.isNotEmpty() }?.let { "pbf" }
            ?: declared?.takeIf { it in setOf("png", "jpg", "jpeg", "webp") }
            ?: throw IllegalArgumentException("Ready can't draw the tiles of this map. Use a map with png, jpg, webp or vector (pbf) tiles.")
        var minZ = meta["minzoom"]?.toIntOrNull()
        var maxZ = meta["maxzoom"]?.toIntOrNull()
        if (minZ == null || maxZ == null) {
            db.rawQuery("SELECT MIN(zoom_level), MAX(zoom_level) FROM tiles", null).use { c ->
                if (c.moveToFirst()) { minZ = minZ ?: c.getInt(0); maxZ = maxZ ?: c.getInt(1) }
            }
        }
        val b = MbtilesMeta.bounds(meta["bounds"])
        val ctr = MbtilesMeta.center(meta["center"])
            ?: b?.let { Triple((it[1] + it[3]) / 2, (it[0] + it[2]) / 2, null) }
        val name = meta["name"]?.takeIf { it.isNotBlank() }
            ?: displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Map"
        val lo = (minZ ?: 0).coerceIn(0, 22)
        val hi = (maxZ ?: 18).coerceIn(lo, 22)
        return LocalMap(
            id = id, name = name, file = file, format = format, minZoom = lo, maxZoom = hi, bounds = b,
            centerLat = ctr?.first, centerLon = ctr?.second,
            centerZoom = (ctr?.third ?: (lo + 2)).coerceIn(lo, hi),
            attribution = meta["attribution"]?.takeIf { it.isNotBlank() }
        )
    }

    /** One tile (XYZ numbering), or null when the file has none there. */
    fun tile(id: Long, z: Int, x: Int, y: Int): ByteArray? {
        val db = synchronized(this) {
            open[id] ?: run {
                val m = list().firstOrNull { it.id == id } ?: return null
                val f = File(dir, m.file).takeIf { it.exists() } ?: return null
                SQLiteDatabase.openDatabase(f.path, null, SQLiteDatabase.OPEN_READONLY).also { open[id] = it }
            }
        }
        return runCatching {
            db.rawQuery(
                "SELECT tile_data FROM tiles WHERE zoom_level = ? AND tile_column = ? AND tile_row = ?",
                arrayOf(z.toString(), x.toString(), MbtilesMeta.tmsRow(z, y).toString())
            ).use { c -> if (c.moveToFirst()) c.getBlob(0) else null }
        }.getOrNull()
    }

    fun rename(id: Long, name: String) = synchronized(this) {
        save(list().map { if (it.id == id) it.copy(name = name.trim().take(200).ifBlank { it.name }) else it })
    }

    fun delete(id: Long) = synchronized(this) {
        open.remove(id)?.close()
        val m = list().firstOrNull { it.id == id } ?: return@synchronized
        File(dir, m.file).delete()
        save(list().filter { it.id != id })
    }

    fun totalBytes(): Long = dir.listFiles()?.filter { it.name.endsWith(".mbtiles") }?.sumOf { it.length() } ?: 0L
}
