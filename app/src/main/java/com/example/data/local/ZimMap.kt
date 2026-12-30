package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject

/** The tiles of a map archive: what the map screen needs to know to show it. */
data class LibraryMap(
    /** "pbf" for vector tiles, else the picture format. */
    val format: String,
    /** How the files of its tiles end. */
    val ext: String,
    val minZoom: Int,
    val maxZoom: Int,
    /** West, south, east, north. */
    val bounds: List<Double>,
    /** Who made it, for a map that says so. */
    val attribution: String = ""
) {
    fun toJson(): JSONObject = JSONObject().put("format", format).put("ext", ext).put("minzoom", minZoom).put("maxzoom", maxZoom).put("bounds", JSONArray(bounds)).put("attribution", attribution)

    companion object {
        fun fromJson(o: JSONObject?): LibraryMap? = runCatching {
            val b = o!!.getJSONArray("bounds")
            LibraryMap(o.getString("format"), o.getString("ext"), o.getInt("minzoom"), o.getInt("maxzoom"), List(4) { b.getDouble(it) }, o.optString("attribution"))
        }.getOrNull()
    }
}

/**
 * The maps of the Kiwix catalogue (made by openZIM's maps2zim, one per country): an archive that holds a tile set. Its own
 * page is a script, which Ready never runs, so it is shown on the offline map, from the archive itself. Ported from the
 * Hub's `server/zim-map.mjs`: change both.
 */
object ZimMap {
    private val TILE = Regex("tiles/(\\d+)/\\d+/\\d+\\.(pbf|mvt|png|jpe?g|webp)")
    private val POSITION = Regex("#lat=(-?[\\d.]+)&(?:amp;)?lon=(-?[\\d.]+)")
    private val WORLD = listOf(-180.0, -85.05, 180.0, 85.05)

    fun isMap(z: ZimFile) = z.meta("Scraper").orEmpty().startsWith("maps2zim", ignoreCase = true)

    private fun json(z: ZimFile, path: String): JSONObject? = z.find('C', path)?.let { e -> runCatching { JSONObject(String(z.content(z.resolve(e), 8 shl 20), Charsets.UTF_8)) }.getOrNull() }

    /** Four numbers when they are a real box. One that crosses the date line gets the whole width. */
    internal fun bounds(a: JSONArray?): List<Double>? {
        val v = ArrayList<Double>()
        fun take(x: Any?) { if (x is JSONArray) for (i in 0 until x.length()) take(x.opt(i)) else v.add((x as? Number)?.toDouble() ?: Double.NaN) }
        take(a ?: return null)
        if (v.size != 4 || v.any { !it.isFinite() }) return null
        val s = v[1].coerceAtLeast(-85.05); val n = v[3].coerceAtMost(85.05)
        if (s >= n) return null
        return if (v[0] < v[2] && v[0] >= -180 && v[2] <= 180) listOf(v[0], s, v[2], n) else listOf(-180.0, s, 180.0, n)
    }

    /** What a map archive holds, or null when it is not one. */
    fun read(z: ZimFile): LibraryMap? {
        if (!isMap(z)) return null
        var ext: String? = null
        var min = 0
        var max = 0
        for (level in 0..22) {
            val i = z.lowerBound('C', "tiles/$level/")
            val m = (if (i < z.count) TILE.matchEntire(z.entry(i).path) else null)?.groupValues ?: continue
            if (m[1].toInt() != level) continue
            if (ext == null) { ext = m[2]; min = level }
            max = level
        }
        val format = when (ext ?: return null) { "mvt" -> "pbf"; "jpeg" -> "jpg"; else -> ext }
        return LibraryMap(format, ext, min, max, bounds(json(z, "content/config.json")?.optJSONArray("boundingBox")) ?: bounds(json(z, "planet")?.optJSONArray("bounds")) ?: WORLD)
    }

    fun tile(zim: ZimFile, map: LibraryMap, z: Int, x: Int, y: Int): ByteArray? = zim.find('C', "tiles/$z/$x/$y.${map.ext}")?.let { zim.content(zim.resolve(it), 32 shl 20) }

    /** Where a place page of the archive ("C/search/Atafu") points: latitude and longitude, or null. */
    fun place(z: ZimFile, path: String): Pair<Double, Double>? {
        val e = (if (path.startsWith("C/search/")) z.lookup(path) else null) ?: return null
        val m = POSITION.find(String(z.content(e, 1 shl 20), Charsets.UTF_8)) ?: return null
        val lat = m.groupValues[1].toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].toDoubleOrNull() ?: return null
        return (lat to lon).takeIf { lat in -90.0..90.0 && lon in -180.0..180.0 }
    }
}
