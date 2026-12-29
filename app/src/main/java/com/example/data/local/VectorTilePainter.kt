package com.example.data.local

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.pow

/**
 * Draws vector tiles as pictures, with street and place names, so the map screen shows them like any other tile. Knows the
 * layers of OpenMapTiles (Kiwix maps, most .mbtiles) and Protomaps (.pmtiles); layers of other maps are told by their
 * name, as the Hub does. Zooming in past the last tiles draws a part of one of them, still sharp.
 */
class VectorTilePainter(private val language: String = java.util.Locale.getDefault().language) {
    private val parsed = object : LinkedHashMap<String, VectorTile>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, VectorTile>?) = size > 12
    }

    /**
     * The picture (PNG) of the tile at zoom [z]. [data] is that tile, or when [up] is above 0 the one [up] levels out, of
     * which column [col] and row [row] are drawn. [roads]: only the roads, in OpenStreetMap's colours, for the route
     * planner. [key] names [data]. Null when it can't be read.
     */
    fun paint(key: String, data: ByteArray, z: Int, up: Int = 0, col: Int = 0, row: Int = 0, roads: Boolean = false): ByteArray? {
        val tile = synchronized(parsed) { parsed[key] } ?: try { VectorTile.parse(data).also { synchronized(parsed) { parsed[key] = it } } } catch (e: IllegalArgumentException) { return null } catch (e: java.io.IOException) { return null }
        val size = if (roads) 256 else SIZE
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Drawing(Canvas(bmp), size, z, up, col, row).run { try { if (roads) roads(tile) else all(tile) } catch (_: IllegalArgumentException) { /* damaged further on: what was drawn is kept */ } }
        return ByteArrayOutputStream(1 shl 16).also { bmp.compress(Bitmap.CompressFormat.PNG, 100, it); bmp.recycle() }.toByteArray()
    }

    private enum class Kind { LAND, WATER, BUILDING, ROAD, STREET_NAMES, BOUNDARY, NAMES, OTHER }

    private inner class Drawing(private val c: Canvas, private val size: Int, private val z: Int, private val up: Int, private val col: Int, private val row: Int) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; strokeJoin = Paint.Join.ROUND }
        private val taken = ArrayList<RectF>()
        private var minX = 0f; private var minY = 0f; private var maxX = 0f; private var maxY = 0f

        private fun x(l: VectorTile.Layer, v: Int) = v.toFloat() / l.extent * size * (1 shl up) - col * size
        private fun y(l: VectorTile.Layer, v: Int) = v.toFloat() / l.extent * size * (1 shl up) - row * size

        /** The shape of a feature, or null when none of it is in this picture. */
        private fun path(l: VectorTile.Layer, f: VectorTile.Feature): Path? {
            val out = Path().apply { fillType = Path.FillType.EVEN_ODD }
            minX = Float.MAX_VALUE; minY = Float.MAX_VALUE; maxX = -Float.MAX_VALUE; maxY = -Float.MAX_VALUE
            fun see(a: Float, b: Float) { if (a < minX) minX = a; if (a > maxX) maxX = a; if (b < minY) minY = b; if (b > maxY) maxY = b }
            f.draw({ a, b -> val px = x(l, a); val py = y(l, b); see(px, py); out.moveTo(px, py) }, { a, b -> val px = x(l, a); val py = y(l, b); see(px, py); out.lineTo(px, py) }, { out.close() })
            return out.takeIf { maxX >= -MARGIN && minX <= size + MARGIN && maxY >= -MARGIN && minY <= size + MARGIN }
        }

        private fun fill(color: Int, path: Path) { p.style = Paint.Style.FILL; p.color = color; p.pathEffect = null; c.drawPath(path, p) }
        private fun stroke(color: Int, width: Float, path: Path, dash: FloatArray? = null) {
            p.style = Paint.Style.STROKE; p.color = color; p.strokeWidth = width; p.pathEffect = dash?.let { DashPathEffect(it, 0f) }
            c.drawPath(path, p)
        }

        private fun each(t: VectorTile, kind: Kind, use: (VectorTile.Layer, VectorTile.Feature) -> Unit) = t.layers.forEach { l -> if (kindOf(l.name) == kind) l.features.forEach { use(l, it) } }

        fun all(t: VectorTile) {
            c.drawColor(LAND)
            each(t, Kind.LAND) { l, f -> if (f.type == 3) landColor(f)?.let { color -> path(l, f)?.let { fill(color, it) } } }
            each(t, Kind.OTHER) { l, f -> if (f.type == 3 && l.name != "earth") path(l, f)?.let { fill(0x22c9c4b6, it) } else if (f.type == 2) path(l, f)?.let { stroke(0xffd5cfc2.toInt(), if (l.name == "aeroway" && f["class"] == "runway") width(9f) else width(2f), it) } }
            each(t, Kind.WATER) { l, f -> path(l, f)?.let { if (f.type == 3) fill(WATER, it) else if (f.type == 2) stroke(WATER, width(if (f["class"] == "river" || f["kind"] == "river") 5f else 2f).coerceAtLeast(1.5f), it) } }
            if (z >= 13) each(t, Kind.BUILDING) { l, f -> if (f.type == 3) path(l, f)?.let { fill(0xffdcd3c7.toInt(), it); if (z >= 16) stroke(0xffc4b8a8.toInt(), 1.5f, it) } }
            ways(t)
            each(t, Kind.BOUNDARY) { l, f ->
                val level = f.number("admin_level") ?: f.number("kind_detail") ?: 2.0
                if (f.type == 2 && level <= 4 && f["maritime"] != "1") path(l, f)?.let { stroke(0xaa8e6fb8.toInt(), if (level <= 2) 4f else 2.5f, it, floatArrayOf(14f, 8f)) }
            }
            names(t)
        }

        private inner class Way(val rank: Int, val path: Path, val width: Float, val tunnel: Boolean)

        private fun ways(t: VectorTile) {
            val ways = ArrayList<Way>()
            each(t, Kind.ROAD) { l, f -> if (f.type == 2) {
                val rank = rankOf(f)
                if (rank != NOT_A_WAY) path(l, f)?.let { ways.add(Way(rank, it, if (rank > 0) width(ROAD_WIDTH[rank]) * (if (f["ramp"] == "1" || f["is_link"] == "true") 0.65f else 1f) else 0f, f["brunnel"] == "tunnel" || f["is_tunnel"] == "true")) }
            } }
            ways.sortBy { it.rank }
            ways.filter { it.rank == PATH }.forEach { if (z >= 14) width(1.4f).coerceIn(2f, 6f).let { w -> stroke(0xffc06a4a.toInt(), w, it.path, floatArrayOf(w * 2.5f, w * 2.2f)) } }
            ways.filter { it.rank == RAIL }.forEach { stroke(0xff9a9a9a.toInt(), width(2f).coerceAtLeast(1.5f), it.path); if (z >= 14) stroke(Color.WHITE, width(1f), it.path, floatArrayOf(10f, 10f)) }
            ways.filter { it.rank == FERRY }.forEach { stroke(0xff6f93c7.toInt(), 2.5f, it.path, floatArrayOf(12f, 9f)) }
            // All the edges first, so that roads that meet are open to each other.
            for (w in ways) if (w.rank > 0) stroke(if (w.rank >= 5) 0xffb5776f.toInt() else 0xffbdb4a4.toInt(), w.width + if (z >= 14) 3f else 2f, w.path, if (w.tunnel) floatArrayOf(10f, 8f) else null)
            for (w in ways) if (w.rank > 0) stroke(if (w.tunnel) 0xfff3efe8.toInt() else ROAD_COLOR[w.rank], w.width, w.path)
        }

        /** Width on the picture of something that is [w] wide at zoom 14. */
        private fun width(w: Float) = (w * (if (z >= 14) 1.55 else 1.3).pow(z - 14)).toFloat()

        fun roads(t: VectorTile) {
            c.drawColor(0xffebebe6.toInt())
            val ways = ArrayList<Triple<Int, Int, Path>>() // order, colour, line
            each(t, Kind.ROAD) { l, f -> if (f.type == 2) when (rankOf(f)) {
                PATH -> 0 to 0xfffa8072.toInt()
                in 5..6 -> 3 to 0xffe892a2.toInt()
                in 2..4 -> 2 to 0xfffcd6a4.toInt()
                1 -> 1 to Color.WHITE
                else -> null
            }?.let { (order, color) -> path(l, f)?.let { ways.add(Triple(order, color, it)) } } }
            ways.sortBy { it.first }
            for ((order, color, line) in ways) stroke(color, ROUTE_WIDTH[order], line)
        }

        // ---------------- names ----------------

        private fun nameOf(f: VectorTile.Feature): String? = (f["name:$language"] ?: f["name_$language"] ?: f["name"] ?: f["name:latin"])?.trim()?.takeIf { it.isNotEmpty() }

        private fun write(s: String, x: Float, y: Float, color: Int) {
            text.style = Paint.Style.STROKE; text.strokeWidth = 5f; text.color = 0xe6ffffff.toInt(); c.drawText(s, x, y, text)
            text.style = Paint.Style.FILL; text.color = color; c.drawText(s, x, y, text)
        }

        /** Takes the room for a label when it is free. */
        private fun claim(r: RectF): Boolean { if (taken.any { RectF.intersects(it, r) }) return false; taken.add(r); return true }

        /** A name at a point: kept whole inside its tile, as the neighbours are drawn on their own. */
        private fun label(s: String, x: Float, y: Float, px: Float, color: Int, bold: Boolean = false, italic: Boolean = false, dot: Boolean = false) {
            if (x < 0 || y < 0 || x >= size || y >= size) return // the neighbour's
            text.textSize = px; text.isFakeBoldText = bold; text.textSkewX = if (italic) -0.2f else 0f
            val half = text.measureText(s) / 2 + 4
            if (half * 2 > size) return
            val cx = x.coerceIn(half, size - half)
            val cy = (if (dot) y + px + 4 else y + px * 0.35f).coerceIn(px + 2, size - px * 0.3f)
            if (!claim(RectF(cx - half, cy - px, cx + half, cy + px * 0.3f))) return
            if (dot) { p.style = Paint.Style.FILL; p.pathEffect = null; p.color = Color.WHITE; c.drawCircle(x, y, 7f, p); p.color = color; c.drawCircle(x, y, 5f, p) }
            write(s, cx, cy, color)
        }

        private fun point(l: VectorTile.Layer, f: VectorTile.Feature): Pair<Float, Float>? { var at: Pair<Float, Float>? = null; f.draw({ a, b -> if (at == null) at = x(l, a) to y(l, b) }); return at }

        private fun names(t: VectorTile) {
            val labels = t.layers.filter { kindOf(it.name) == Kind.NAMES }
            // The most important first: they get the room.
            val places = labels.filter { "place" in it.name }.flatMap { l -> l.features.filter { it.type == 1 }.map { l to it } }
                .sortedWith(compareBy({ PLACES.indexOf(placeOf(it.second)).let { i -> if (i < 0) 99 else i } }, { it.second.number("rank") ?: 99.0 }))
            for ((l, f) in places) {
                val s = nameOf(f) ?: continue
                val (x, y) = point(l, f) ?: continue
                val k = PLACES.indexOf(placeOf(f))
                if (k > 5 && z < 13) continue
                label(s, x, y, if (k in 0..5) PLACE_SIZE[k] else 24f, 0xff2b2f2c.toInt(), bold = k in 0..3)
            }
            // Roads: along the line, once in each tile, where they are named in it.
            val done = HashSet<String>()
            for (l in t.layers.filter { kindOf(it.name) == Kind.ROAD || kindOf(it.name) == Kind.STREET_NAMES }) {
                if (z < 13) break
                for (f in l.features.filter { it.type == 2 }.sortedByDescending(::rankOf)) {
                    val s = (nameOf(f) ?: f["ref"]) ?: continue
                    if (s in done || (z < 15 && rankOf(f) in -9..1)) continue
                    if (path(l, f)?.let { along(s, it) } == true) done.add(s)
                }
            }
            for (l in labels + t.layers.filter { kindOf(it.name) == Kind.WATER }) for (f in l.features) {
                val s = nameOf(f) ?: continue
                if (f.type != 1) { if (f.type == 2 && z >= 13 && s !in done && path(l, f)?.let { along(s, it, 0xff3f6f94.toInt()) } == true) done.add(s); continue }
                val (x, y) = point(l, f) ?: continue
                when {
                    "water" in l.name || "marine" in l.name -> label(s, x, y, 24f, 0xff3f6f94.toInt(), italic = true)
                    "place" in l.name || "housenumber" in l.name -> {}
                    "peak" in l.name -> if (z >= 12) label("▲ $s", x, y, 22f, 0xff7a5a3a.toInt())
                    "aerodrome" in l.name -> if (z >= 11) label("✈ $s", x, y, 22f, 0xff5a5f8a.toInt())
                    else -> {
                        val sign = SIGNS[f["class"]] ?: SIGNS[f["subclass"]] ?: SIGNS[f["kind"]]
                        if (z >= (if (sign != null) 14 else 16) && (z >= 17 || sign != null || (f.number("rank") ?: 1.0) < 20)) label(if (sign != null) "$sign $s" else s, x, y, 21f, if (sign != null) 0xffa3312b.toInt() else 0xff6b5a48.toInt(), dot = sign == null)
                    }
                }
            }
            if (z >= 17) for (l in t.layers.filter { "housenumber" in it.name }) for (f in l.features) f["housenumber"]?.let { n -> point(l, f)?.let { (x, y) -> label(n, x, y, 18f, 0xff8a7f72.toInt()) } }
        }

        /** A name written along a line, where it is straight enough and inside the tile. */
        private fun along(s: String, line: Path, color: Int = 0xff3a3a3a.toInt()): Boolean {
            text.textSize = if (z >= 16) 24f else 21f; text.isFakeBoldText = false; text.textSkewX = 0f
            val need = text.measureText(s) + 10
            val m = PathMeasure(line, false)
            val a = FloatArray(2); val b = FloatArray(2); val mid = FloatArray(2)
            do {
                var from = 0f
                while (from + need <= m.length) {
                    m.getPosTan(from, a, null); m.getPosTan(from + need, b, null); m.getPosTan(from + need / 2, mid, null)
                    val inside = listOf(a, b).all { it[0] in 14f..size - 14f && it[1] in 14f..size - 14f }
                    val far = kotlin.math.hypot(b[0] - a[0], b[1] - a[1])
                    val bend = kotlin.math.hypot(mid[0] - (a[0] + b[0]) / 2, mid[1] - (a[1] + b[1]) / 2)
                    if (inside && far > need * 0.93f && bend < need * 0.12f &&
                        claim(RectF(minOf(a[0], b[0]) - 10, minOf(a[1], b[1]) - 10, maxOf(a[0], b[0]) + 10, maxOf(a[1], b[1]) + 10))
                    ) {
                        val part = Path()
                        m.getSegment(from, from + need, part, true)
                        val at = if (b[0] < a[0] || (abs(b[0] - a[0]) < 1 && b[1] < a[1])) backwards(part) else part // never upside down
                        val drop = text.textSize * 0.35f
                        text.style = Paint.Style.STROKE; text.strokeWidth = 5f; text.color = 0xe6ffffff.toInt(); c.drawTextOnPath(s, at, 0f, drop, text)
                        text.style = Paint.Style.FILL; text.color = color; c.drawTextOnPath(s, at, 0f, drop, text)
                        return true
                    }
                    from += need / 2
                }
            } while (m.nextContour())
            return false
        }

        private fun backwards(line: Path): Path {
            val m = PathMeasure(line, false)
            val out = Path()
            val at = FloatArray(2)
            val steps = (m.length / 6).toInt().coerceAtLeast(1)
            for (i in steps downTo 0) { m.getPosTan(m.length * i / steps, at, null); if (i == steps) out.moveTo(at[0], at[1]) else out.lineTo(at[0], at[1]) }
            return out
        }
    }

    companion object {
        /** The map counts zoom for 256 pixel tiles; drawn twice as large to stay sharp between two zooms. */
        const val SIZE = 512
        /** How many zooms past the last tiles are still drawn from them. */
        const val PAST = 4
        private const val MARGIN = 24
        private const val LAND = 0xfff5f2ea.toInt()
        private const val WATER = 0xffa9cbe3.toInt()
        private const val PATH = 0
        private const val RAIL = -1
        private const val FERRY = -2
        private const val NOT_A_WAY = -10
        /** By rank: 1 is a street, 6 a motorway. */
        private val ROAD_WIDTH = floatArrayOf(0f, 5f, 8f, 9f, 10f, 11f, 12f)
        private val ROAD_COLOR = intArrayOf(0, Color.WHITE, 0xfffffbd8.toInt(), 0xfffcf2b0.toInt(), 0xfffcd6a4.toInt(), 0xfff9b29c.toInt(), 0xffe892a2.toInt())
        private val ROUTE_WIDTH = floatArrayOf(3f, 4f, 5f, 5f)
        private val PLACES = listOf("continent", "country", "state", "city", "town", "village", "island", "suburb", "hamlet", "quarter", "neighbourhood", "isolated_dwelling", "islet")
        private val PLACE_SIZE = floatArrayOf(34f, 32f, 28f, 34f, 30f, 27f)
        /** What matters in an emergency gets a sign, and shows from further out. */
        private val SIGNS = mapOf(
            "hospital" to "🏥", "clinic" to "🏥", "doctors" to "🏥", "pharmacy" to "💊", "fuel" to "⛽", "drinking_water" to "🚰", "police" to "👮", "fire_station" to "🚒",
            "grocery" to "🛒", "supermarket" to "🛒", "campsite" to "⛺", "camp_site" to "⛺", "shelter" to "⛺", "school" to "🏫", "ferry_terminal" to "⛴", "harbor" to "⚓"
        )

        private fun kindOf(layer: String): Kind {
            val s = layer.lowercase()
            return when {
                Regex("name|label|place|poi|housenumber|peak").containsMatchIn(s) -> if (Regex("transport|road|street").containsMatchIn(s)) Kind.STREET_NAMES else Kind.NAMES
                Regex("water|ocean|lake|river|sea").containsMatchIn(s) -> Kind.WATER
                Regex("landuse|landcover|park|wood|forest|grass|natur|vegetation").containsMatchIn(s) -> Kind.LAND
                "building" in s -> Kind.BUILDING
                Regex("road|transport|street|highway|rail|path").containsMatchIn(s) -> Kind.ROAD
                Regex("boundar|admin").containsMatchIn(s) -> Kind.BOUNDARY
                else -> Kind.OTHER
            }
        }

        private fun placeOf(f: VectorTile.Feature) = when (val k = f["class"] ?: f["kind"].orEmpty()) { "locality" -> f["kind_detail"] ?: "town"; "region" -> "state"; else -> k }

        private fun landColor(f: VectorTile.Feature): Int? = when (f["class"] ?: f["kind"] ?: f["pmap:kind"] ?: "park") {
            "wood", "forest", "tree" -> 0xffc5dbb4.toInt()
            "grass", "park", "national_park", "nature_reserve", "protected_area", "meadow", "scrub", "garden", "golf_course", "pitch", "playground", "zoo", "public_park", "recreation_ground", "stadium", "cemetery" -> 0xffd9e8c8.toInt()
            "farmland", "farm", "orchard", "vineyard" -> 0xffedebd3.toInt()
            "wetland" -> 0xffd3e4dc.toInt()
            "sand", "beach" -> 0xfff3e8c0.toInt()
            "ice", "glacier" -> 0xffeaf4fa.toInt()
            "rock", "bare_rock", "barren" -> 0xffe3dfd8.toInt()
            "residential", "suburb", "neighbourhood", "urban_area", "quarter" -> 0xffebe7df.toInt()
            "commercial", "retail", "industrial", "railway", "quarry", "garages" -> 0xffe9e2dc.toInt()
            "hospital", "school", "university", "college", "kindergarten" -> 0xfff3e6dd.toInt()
            "military" -> 0xfff1d9d3.toInt()
            else -> null
        }

        private fun rankOf(f: VectorTile.Feature): Int {
            val detail = f["kind_detail"] ?: f["pmap:kind_detail"]
            return when (f["class"] ?: detail?.takeIf { it in setOf("motorway", "trunk", "primary", "secondary", "tertiary") } ?: f["kind"] ?: f["pmap:kind"] ?: f["highway"] ?: "") {
                "motorway", "highway" -> 6
                "trunk" -> 5
                "primary", "major_road" -> 4
                "secondary", "medium_road" -> 3
                "tertiary" -> 2
                "path", "footway", "cycleway", "track", "steps", "pedestrian", "bridleway" -> PATH
                "rail", "transit", "railway" -> RAIL
                "ferry" -> FERRY
                "aerialway", "pier", "aeroway", "runway", "taxiway" -> NOT_A_WAY
                else -> 1
            }
        }
    }
}
