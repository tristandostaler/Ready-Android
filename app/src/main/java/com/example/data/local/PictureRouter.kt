package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sinh
import kotlin.math.sqrt
import kotlin.math.tan

data class GeoPos(val lat: Double, val lon: Double)

/** A place in a picture, in pixels. */
data class PxPos(val x: Double, val y: Double)

/** One part of a route, between two stops. [off]: stretches not on a recognised road. [todo]: a straight line, still to be worked out. */
data class RouteLeg(val line: List<GeoPos>, val drawn: Boolean = false, val off: List<List<GeoPos>> = emptyList(), val todo: Boolean = false)

/** legs[i] joins stops i and i + 1. */
data class MapRoute(val stops: List<GeoPos> = emptyList(), val legs: List<RouteLeg> = emptyList())

/** A block of map tiles. */
data class TileBlock(val z: Int, val x: Int, val y: Int, val cols: Int, val rows: Int)

/**
 * Finds a route along the roads drawn in a map picture. No road data is used: road-coloured pixels are cheap to
 * travel, everything else is expensive, and the cheapest way wins. A port of the Hub's `shared/pictureroute.mjs`:
 * keep the two alike.
 */
object PictureRouter {
    // What a pixel is. Everything from MOTORWAY to MINOR is road; GAP is a road hidden by lettering or a road number.
    private const val OTHER: Byte = 0
    private const val MOTORWAY: Byte = 1
    private const val TRUNK: Byte = 2
    private const val PRIMARY: Byte = 3
    private const val SECONDARY: Byte = 4
    private const val MINOR: Byte = 5
    private const val PATH: Byte = 6
    private const val GAP: Byte = 7
    private const val WATER: Byte = 8

    /** Fill colours of OpenStreetMap's main roads. Smaller roads are white. */
    private val FILL = listOf(MOTORWAY to rgb(232, 146, 162), TRUNK to rgb(249, 178, 156), PRIMARY to rgb(252, 214, 164), SECONDARY to rgb(247, 250, 191))
    /** Fill colours of OpenStreetMap's road-number boxes. */
    private val SHIELD = intArrayOf(rgb(246, 228, 207), rgb(241, 242, 214), rgb(246, 208, 214), rgb(248, 219, 209))

    /** Cost of one pixel by kind. Bigger roads are cheaper, so they are preferred. */
    private val DRIVE = floatArrayOf(30f, 0.5f, 0.55f, 0.65f, 0.75f, 1f, 30f, 1.6f, 60f)
    private val WALK = floatArrayOf(12f, 12f, 3f, 1.2f, 1f, 1f, 0.9f, 1.6f, 60f)
    private fun cost(walk: Boolean) = if (walk) WALK else DRIVE
    /** Above this a pixel is not on anything recognised as a road (or path, when walking). */
    private const val OFF_ROAD = 2.6f
    /** Pixels at the edge of a road cost a little more, so the route keeps to the middle. */
    private const val EDGE = 1.35f

    fun rgb(r: Int, g: Int, b: Int): Int = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    private fun red(c: Int) = (c shr 16) and 255
    private fun green(c: Int) = (c shr 8) and 255
    private fun blue(c: Int) = c and 255
    private fun near(p: Int, c: Int, tol: Int) = abs(red(p) - red(c)) + abs(green(p) - green(c)) + abs(blue(p) - blue(c)) <= tol
    private fun isRoad(k: Byte) = k in MOTORWAY..MINOR

    class Picture internal constructor(internal val kind: ByteArray, val w: Int, val h: Int, val roads: Int)

    private class IntQueue(size: Int = 1024) {
        var a = IntArray(size); var n = 0
        fun add(v: Int) { if (n == a.size) a = a.copyOf(n * 2); a[n++] = v }
    }

    /** Grows the marked pixels by r in every direction. */
    private fun grow(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val a = BooleanArray(src.size)
        val out = BooleanArray(src.size)
        fun line(from: BooleanArray, to: BooleanArray, start: Int, step: Int, n: Int) {
            var last = -1_000_000
            var i = start
            for (k in 0 until n) { if (from[i]) last = k; if (k - last <= r) to[i] = true; i += step }
            last = 1_000_000_000
            i = start + step * (n - 1)
            for (k in n - 1 downTo 0) { if (from[i]) last = k; if (last - k <= r) to[i] = true; i -= step }
        }
        for (y in 0 until h) line(src, a, y * w, 1, w)
        for (x in 0 until w) line(a, out, x, w, h)
        return out
    }

    /** Closes holes and breaks up to 2r wide in the marked pixels. */
    private fun close(src: BooleanArray, w: Int, h: Int, r: Int): BooleanArray {
        val a = grow(src, w, h, r)
        for (i in a.indices) a[i] = !a[i]
        val b = grow(a, w, h, r)
        for (i in b.indices) b[i] = !b[i]
        return b
    }

    /** Marks road-number boxes as GAP: they cover the road they stand on. */
    private fun markShields(px: IntArray, kind: ByteArray, w: Int, h: Int) {
        val seen = BooleanArray(kind.size)
        fun isShield(i: Int): Boolean { for (c in SHIELD) if (near(px[i], c, 9)) return true; return false }
        for (s in kind.indices) {
            if (seen[s] || !isShield(s)) continue
            val todo = IntQueue(256)
            fun visit(j: Int) { if (!seen[j] && isShield(j)) { seen[j] = true; todo.add(j) } }
            seen[s] = true
            todo.add(s)
            var x0 = w; var x1 = 0; var y0 = h; var y1 = 0; var n = 0
            while (todo.n > 0) {
                val i = todo.a[--todo.n]
                val x = i % w
                val y = i / w
                n++
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                if (x > 0) visit(i - 1)
                if (x < w - 1) visit(i + 1)
                if (y > 0) visit(i - w)
                if (y < h - 1) visit(i + w)
            }
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            if (bw < 10 || bw > 70 || bh < 10 || bh > 40 || n < bw * bh * 0.45) continue
            for (y in max(0, y0 - 3)..min(h - 1, y1 + 3)) for (x in max(0, x0 - 3)..min(w - 1, x1 + 3)) {
                if (!isRoad(kind[y * w + x])) kind[y * w + x] = GAP
            }
        }
    }

    /** Drops bits of road colour too small to be a road: letter halos, icons, white buildings. */
    private fun dropSpecks(kind: ByteArray, w: Int, h: Int, least: Int) {
        val seen = BooleanArray(kind.size)
        fun road(k: Byte) = isRoad(k) || k == GAP
        val todo = IntQueue()
        for (s in kind.indices) {
            if (seen[s] || !road(kind[s])) continue
            todo.n = 0
            var head = 0
            var count = 0
            todo.add(s)
            seen[s] = true
            while (head < todo.n) {
                val i = todo.a[head++]
                val x = i % w
                val y = i / w
                if (kind[i] != GAP) count++
                for (ny in max(0, y - 1)..min(h - 1, y + 1)) for (nx in max(0, x - 1)..min(w - 1, x + 1)) {
                    val j = ny * w + nx
                    if (!seen[j] && road(kind[j])) { seen[j] = true; todo.add(j) }
                }
            }
            if (count < least) for (i in 0 until todo.n) kind[todo.a[i]] = OTHER
        }
    }

    /**
     * Works out what each pixel (ARGB) of a picture is. [colors] are the road colours the user showed on this map;
     * without them OpenStreetMap's colours are looked for. [known] says the picture is OpenStreetMap's own style;
     * for other maps a "road" colour covering much of the picture is its background.
     */
    fun analyse(px: IntArray, w: Int, h: Int, colors: List<Int> = emptyList(), known: Boolean = false): Picture {
        val n = w * h
        val kind = ByteArray(n)
        val text = BooleanArray(n)
        val taught = colors.isNotEmpty()
        for (i in 0 until n) {
            val p = px[i]
            val r = red(p); val g = green(p); val b = blue(p)
            val hi = max(r, max(g, b)); val lo = min(r, min(g, b))
            if (taught) {
                if (colors.any { near(p, it, 36) }) { kind[i] = MINOR; continue }
            } else {
                if (lo >= 253) { kind[i] = MINOR; continue }
                var found = false
                for ((k, c) in FILL) if (near(p, c, 14)) { kind[i] = k; found = true; break }
                if (found) continue
                if (r > 215 && g > 100 && g < 175 && b > 90 && b < 165 && r - g > 70 && abs(g - b) < 25) { kind[i] = PATH; continue } // the dots of a footpath
                if (abs(r - 170) < 14 && abs(g - 211) < 14 && abs(b - 223) < 14) { kind[i] = WATER; continue }
            }
            if (hi < 150 && hi - lo < 45) text[i] = true // lettering
        }
        if (!taught) {
            // Thin roads are blurred, so not pure white. Take near-white too, away from lettering, whose halo looks the same.
            val byText = grow(text, w, h, 3)
            for (i in 0 until n) {
                if (kind[i] != OTHER || byText[i]) continue
                val p = px[i]
                val lo = min(red(p), min(green(p), blue(p)))
                if (lo >= 244 && max(red(p), max(green(p), blue(p))) - lo < 9) kind[i] = MINOR
            }
            if (!known) {
                val count = IntArray(9)
                for (k in kind) count[k.toInt()]++
                for (i in 0 until n) if (isRoad(kind[i]) && count[kind[i].toInt()] > n * 0.3) kind[i] = OTHER
            }
        }
        // Lettering drawn over a road hides it: fill it in where the road goes on around it.
        val closed = close(BooleanArray(n) { isRoad(kind[it]) }, w, h, 6)
        val byText = grow(text, w, h, 2)
        for (i in 0 until n) if (closed[i] && byText[i] && !isRoad(kind[i])) kind[i] = GAP
        if (!taught) {
            markShields(px, kind, w, h)
            val path = close(BooleanArray(n) { kind[it] == PATH }, w, h, 3) // join the dots
            for (i in 0 until n) if (path[i] && kind[i] == OTHER) kind[i] = PATH
        }
        dropSpecks(kind, w, h, 120)
        return Picture(kind, w, h, kind.count { isRoad(it) })
    }

    /** The closest road pixel within [reach], so a tap beside a road starts on it. */
    private fun snap(map: Picture, walk: Boolean, at: PxPos, reach: Int = 40): Int? {
        val cost = cost(walk)
        var best: Int? = null
        var bd = reach * reach + 1.0
        val cx = at.x.roundToInt()
        val cy = at.y.roundToInt()
        for (ny in max(0, cy - reach)..min(map.h - 1, cy + reach)) for (nx in max(0, cx - reach)..min(map.w - 1, cx + reach)) {
            val d = (nx - at.x) * (nx - at.x) + (ny - at.y) * (ny - at.y)
            if (d < bd && cost[map.kind[ny * map.w + nx].toInt()] < OFF_ROAD) { bd = d; best = ny * map.w + nx }
        }
        return best
    }

    private val DX = intArrayOf(-1, 0, 1, -1, 1, -1, 0, 1)
    private val DY = intArrayOf(-1, -1, -1, 0, 0, 1, 1, 1)

    /** The cheapest way from pixel [start] to pixel [end] (A*), as every pixel on it. */
    private fun cheapest(map: Picture, walk: Boolean, start: Int, end: Int): List<PxPos> {
        val kind = map.kind; val w = map.w; val h = map.h
        val cost = cost(walk)
        val least = cost.min()
        val ex = end % w; val ey = end / w
        fun price(i: Int, x: Int, y: Int): Float {
            val k = kind[i]
            if (isRoad(k) && x > 0 && y > 0 && x < w - 1 && y < h - 1 &&
                (kind[i - 1] == OTHER || kind[i + 1] == OTHER || kind[i - w] == OTHER || kind[i + w] == OTHER)) return cost[k.toInt()] * EDGE
            return cost[k.toInt()]
        }
        val best = FloatArray(w * h) { Float.POSITIVE_INFINITY }
        val from = ByteArray(w * h) // 0 = not reached, 1–8 = direction, 9 = start; +16 = done
        var node = IntArray(1 shl 16); var key = FloatArray(1 shl 16); var size = 0
        fun push(i: Int, f: Float) {
            if (size == node.size) { node = node.copyOf(size * 2); key = key.copyOf(size * 2) }
            var k = size++
            while (k > 0) { val p = (k - 1) shr 1; if (key[p] <= f) break; node[k] = node[p]; key[k] = key[p]; k = p }
            node[k] = i; key[k] = f
        }
        fun pop(): Int {
            val top = node[0]
            size--
            val i = node[size]; val f = key[size]
            var k = 0
            while (true) {
                var c = 2 * k + 1
                if (c >= size) break
                if (c + 1 < size && key[c + 1] < key[c]) c++
                if (key[c] >= f) break
                node[k] = node[c]; key[k] = key[c]
                k = c
            }
            node[k] = i; key[k] = f
            return top
        }
        fun left(x: Int, y: Int): Float { val dx = abs(x - ex); val dy = abs(y - ey); return least * (max(dx, dy) + 0.4142f * min(dx, dy)) }
        best[start] = 0f; from[start] = 9
        push(start, left(start % w, start / w))
        while (size > 0) {
            val i = pop()
            if (from[i].toInt() and 16 != 0) continue
            from[i] = (from[i].toInt() or 16).toByte()
            if (i == end) break
            val x = i % w; val y = i / w
            val here = price(i, x, y)
            for (d in 0 until 8) {
                val nx = x + DX[d]; val ny = y + DY[d]
                if (nx < 0 || ny < 0 || nx >= w || ny >= h) continue
                val j = ny * w + nx
                if (from[j].toInt() and 16 != 0) continue
                val v = best[i] + (if (DX[d] != 0 && DY[d] != 0) 1.4142f else 1f) * (here + price(j, nx, ny)) / 2
                if (v < best[j]) { best[j] = v; from[j] = (d + 1).toByte(); push(j, v + left(nx, ny)) }
            }
        }
        val out = ArrayList<PxPos>()
        var x = ex; var y = ey
        while (true) {
            out.add(PxPos(x.toDouble(), y.toDouble()))
            val d = (from[y * w + x].toInt() and 15) - 1
            if (d == 8) break
            x -= DX[d]; y -= DY[d]
        }
        return out.asReversed()
    }

    /** Straightens the staircase of pixels (Douglas–Peucker). */
    fun simplify(p: List<PxPos>, tol: Double = 1.5): List<PxPos> {
        if (p.size < 3) return p.toList()
        val keep = BooleanArray(p.size)
        keep[0] = true; keep[p.size - 1] = true
        val todo = ArrayDeque(listOf(0 to p.size - 1))
        while (todo.isNotEmpty()) {
            val (a, b) = todo.removeLast()
            val dx = p[b].x - p[a].x; val dy = p[b].y - p[a].y
            val len = hypot(dx, dy)
            var most = 0.0; var at = -1
            for (i in a + 1 until b) {
                val qx = p[i].x - p[a].x; val qy = p[i].y - p[a].y
                val d = if (len > 0) abs(qx * dy - qy * dx) / len else hypot(qx, qy)
                if (d > most) { most = d; at = i }
            }
            if (most > tol) { keep[at] = true; todo.add(a to at); todo.add(at to b) }
        }
        return p.filterIndexed { i, _ -> keep[i] }
    }

    class PixelRoute(val path: List<PxPos>, val off: List<List<PxPos>>)

    /**
     * The route between two pixels, and the stretches of it that are not on anything recognised as a road, for the
     * user to check. Both ends are joined to the closest road.
     */
    fun routeBetween(map: Picture, walk: Boolean, a: PxPos, b: PxPos): PixelRoute {
        fun inside(p: PxPos) = p.y.roundToInt().coerceIn(0, map.h - 1) * map.w + p.x.roundToInt().coerceIn(0, map.w - 1)
        val start = snap(map, walk, a) ?: inside(a)
        val end = snap(map, walk, b) ?: inside(b)
        val raw = cheapest(map, walk, start, end)
        val cost = cost(walk)
        val off = ArrayList<List<PxPos>>()
        var run = ArrayList<PxPos>()
        fun finish() { if (run.size > 12) off.add(simplify(run)); run = ArrayList() }
        for (p in raw) if (cost[map.kind[p.y.toInt() * map.w + p.x.toInt()].toInt()] > OFF_ROAD) run.add(p) else finish()
        finish()
        val path = simplify(raw).toMutableList()
        if (hypot(start % map.w - a.x, start / map.w - a.y) > 1) path.add(0, a)
        if (hypot(end % map.w - b.x, end / map.w - b.y) > 1) path.add(b)
        return PixelRoute(path, off)
    }

    /**
     * The road colour under a tap, for maps with their own style: of the colours right there, the one that is
     * rarest around it (the land around a road is common, the road is not).
     */
    fun roadColorAt(px: IntArray, w: Int, h: Int, at: PxPos): Int? {
        val x = at.x.roundToInt(); val y = at.y.roundToInt()
        fun count(r: Int): Map<Int, IntArray> {
            val m = LinkedHashMap<Int, IntArray>()
            for (ny in max(0, y - r)..min(h - 1, y + r)) for (nx in max(0, x - r)..min(w - 1, x + r)) {
                val p = px[ny * w + nx]
                val e = m.getOrPut(((red(p) shr 4) shl 8) or ((green(p) shr 4) shl 4) or (blue(p) shr 4)) { IntArray(4) }
                e[0]++; e[1] += red(p); e[2] += green(p); e[3] += blue(p)
            }
            return m
        }
        val around = count(24)
        val (_, e) = count(3).filter { it.value[0] >= 5 }.maxByOrNull { (k, v) -> v[0] / sqrt(around.getValue(k)[0].toDouble()) } ?: return null
        fun mean(i: Int) = (e[i].toDouble() / e[0]).roundToInt()
        return rgb(mean(1), mean(2), mean(3))
    }

    // ---- which part of a tile map to read ----

    private fun mercX(lon: Double) = (lon + 180) / 360
    private fun mercY(lat: Double): Double {
        val r = lat.coerceIn(-85.05112878, 85.05112878) * PI / 180
        return (1 - ln(tan(r) + 1 / cos(r)) / PI) / 2
    }

    /** Most tiles read for one leg: enough for about 20 km, and small enough for a phone's memory. */
    const val LEG_TILES = 100
    /** The zooms roads can be followed at: closer adds nothing, and further out small roads are not drawn. */
    private const val BEST_ZOOM = 16
    private const val LEAST_ZOOM = 13

    /** The blocks of tiles that cover a leg with room around it, closest zoom first. Empty when it is too long. */
    fun legTiles(a: GeoPos, b: GeoPos, minZoom: Int = 0, maxZoom: Int = 19): List<TileBlock> {
        val x0 = min(mercX(a.lon), mercX(b.lon)); val x1 = max(mercX(a.lon), mercX(b.lon))
        val y0 = min(mercY(a.lat), mercY(b.lat)); val y1 = max(mercY(a.lat), mercY(b.lat))
        return (min(BEST_ZOOM, maxZoom) downTo max(minZoom, min(LEAST_ZOOM, maxZoom))).mapNotNull { z ->
            val n = 1 shl z
            val room = max(1.0, max(x1 - x0, y1 - y0) * n * 0.25)
            val x = max(0, floor(x0 * n - room).toInt()); val y = max(0, floor(y0 * n - room).toInt())
            val cols = min(n - 1, floor(x1 * n + room).toInt()) - x + 1
            val rows = min(n - 1, floor(y1 * n + room).toInt()) - y + 1
            if (cols.toLong() * rows <= LEG_TILES) TileBlock(z, x, y, cols, rows) else null
        }
    }

    fun tilePixel(t: TileBlock, p: GeoPos): PxPos { val n = (1 shl t.z).toDouble(); return PxPos((mercX(p.lon) * n - t.x) * 256, (mercY(p.lat) * n - t.y) * 256) }
    fun tilePosition(t: TileBlock, p: PxPos): GeoPos {
        val n = (1 shl t.z).toDouble()
        return GeoPos(atan(sinh(PI * (1 - 2 * (t.y + p.y / 256) / n))) * 180 / PI, (t.x + p.x / 256) / n * 360 - 180)
    }

    // ---- the route itself ----

    /** Metres along a line of positions. */
    fun lineLength(line: List<GeoPos>): Double {
        val r = PI / 180
        return line.zipWithNext { a, b ->
            val s = sin((b.lat - a.lat) * r / 2); val t = sin((b.lon - a.lon) * r / 2)
            12742017.6 * asin(min(1.0, sqrt(s * s + cos(a.lat * r) * cos(b.lat * r) * t * t)))
        }.sum()
    }
    fun length(r: MapRoute) = r.legs.sumOf { lineLength(it.line) }
    fun offRoadLength(r: MapRoute) = r.legs.sumOf { l -> l.off.sumOf { lineLength(it) } }

    /** A line of positions as text (Google's encoded polyline format, 5 decimals: about a metre). */
    fun encodeLine(line: List<GeoPos>): String {
        val out = StringBuilder()
        fun add(v: Int) { var n = if (v < 0) (v shl 1).inv() else v shl 1; while (n >= 32) { out.append(((32 or (n and 31)) + 63).toChar()); n = n ushr 5 }; out.append((n + 63).toChar()) }
        var lat = 0; var lon = 0
        for (p in line) {
            // As JavaScript rounds (halves go up), so both apps write the same text.
            val a = floor(p.lat * 1e5 + 0.5).toInt(); val o = floor(p.lon * 1e5 + 0.5).toInt()
            add(a - lat); add(o - lon); lat = a; lon = o
        }
        return out.toString()
    }
    fun decodeLine(text: String): List<GeoPos> {
        val out = ArrayList<GeoPos>()
        var i = 0; var lat = 0; var lon = 0
        fun next(): Int? {
            var v = 0; var s = 0
            while (true) {
                val c = (text.getOrNull(i++) ?: return null).code - 63
                if (c !in 0..63 || s > 30) return null
                v = v or ((c and 31) shl s); s += 5
                if (c < 32) return if (v and 1 != 0) (v shr 1).inv() else v shr 1
            }
        }
        while (i < text.length) { lat += next() ?: break; lon += next() ?: break; out.add(GeoPos(lat / 1e5, lon / 1e5)) }
        return out
    }

    /** As saved in a record's `shape`, the same as the Hub's. */
    fun pack(r: MapRoute): JSONObject = JSONObject().put("v", 1).put("stops", encodeLine(r.stops)).put("legs", JSONArray().apply {
        r.legs.forEach { l -> put(JSONObject().put("line", encodeLine(l.line)).put("drawn", l.drawn).put("off", JSONArray().apply { l.off.forEach { put(encodeLine(it)) } })) }
    })
    fun unpack(s: JSONObject?): MapRoute? {
        val legs = s?.optJSONArray("legs") ?: return null
        val stops = decodeLine(s.optString("stops"))
        val out = (0 until legs.length()).map { i ->
            val l = legs.optJSONObject(i) ?: return null
            val off = l.optJSONArray("off")
            RouteLeg(decodeLine(l.optString("line")), l.optBoolean("drawn"), (0 until (off?.length() ?: 0)).map { decodeLine(off!!.optString(it)) })
        }
        return if (stops.size > 1 && out.size == stops.size - 1 && out.all { it.line.size > 1 }) MapRoute(stops, out) else null
    }

    private class On(val leg: Int, val at: Double, val pos: GeoPos)

    /** The place on the route closest to a position: which leg, how far along its points (2.5 = halfway from point 2 to 3). */
    private fun nearest(r: MapRoute, p: GeoPos): On? {
        val k = cos(p.lat * PI / 180)
        var best: On? = null
        var bd = Double.POSITIVE_INFINITY
        r.legs.forEachIndexed { i, leg ->
            for (j in 1 until leg.line.size) {
                val a = leg.line[j - 1]; val b = leg.line[j]
                val bx = (b.lon - a.lon) * k; val by = b.lat - a.lat; val px = (p.lon - a.lon) * k; val py = p.lat - a.lat
                val len = bx * bx + by * by
                val t = if (len > 0) ((px * bx + py * by) / len).coerceIn(0.0, 1.0) else 0.0
                val d = hypot(px - t * bx, py - t * by)
                if (d < bd) { bd = d; best = On(i, j - 1 + t, GeoPos(a.lat + t * by, a.lon + t * bx / k)) }
            }
        }
        return best
    }

    /** Replaces the part of the route between the ends of a hand-drawn line with that line. */
    fun drawInto(r: MapRoute, line: List<GeoPos>): MapRoute {
        if (line.size < 2) return r
        var a = nearest(r, line.first()) ?: return r
        var b = nearest(r, line.last()) ?: return r
        var mid = line
        if (a.leg > b.leg || (a.leg == b.leg && a.at > b.at)) { val t = a; a = b; b = t; mid = line.reversed() }
        // The rest of a leg. Its off-road stretches are left out: the red would no longer line up.
        fun part(leg: RouteLeg, from: Double, to: Double, first: GeoPos, last: GeoPos) =
            RouteLeg(listOf(first) + leg.line.filterIndexed { i, _ -> i > from && i < to } + last, leg.drawn)
        val head = r.legs[a.leg]; val tail = r.legs[b.leg]
        return MapRoute(
            r.stops.take(a.leg + 1) + a.pos + b.pos + r.stops.drop(b.leg + 1),
            r.legs.take(a.leg) + part(head, 0.0, a.at, head.line.first(), a.pos) + RouteLeg(listOf(a.pos) + mid + b.pos, drawn = true) +
                part(tail, b.at, tail.line.size - 1.0, b.pos, tail.line.last()) + r.legs.drop(b.leg + 1)
        )
    }

    private fun straight(a: GeoPos, b: GeoPos) = RouteLeg(listOf(a, b), todo = true)

    fun withStopAdded(r: MapRoute, p: GeoPos, first: Boolean = false): MapRoute = when {
        r.stops.isEmpty() -> MapRoute(listOf(p))
        first -> MapRoute(listOf(p) + r.stops, listOf(straight(p, r.stops.first())) + r.legs)
        else -> MapRoute(r.stops + p, r.legs + straight(r.stops.last(), p))
    }
    /** Removes stop i: its two legs become one (still by hand when both were). */
    fun withoutStop(r: MapRoute, i: Int): MapRoute {
        val stops = r.stops.filterIndexed { k, _ -> k != i }
        val legs = when (i) {
            0 -> r.legs.drop(1)
            r.stops.lastIndex -> r.legs.dropLast(1)
            else -> {
                val a = r.legs[i - 1]; val b = r.legs[i]
                r.legs.take(i - 1) + (if (a.drawn && b.drawn) RouteLeg(a.line + b.line.drop(1), drawn = true) else straight(stops[i - 1], stops[i])) + r.legs.drop(i + 1)
            }
        }
        return MapRoute(stops, legs)
    }
    /** Moves stop i. A leg drawn by hand keeps its shape, all but the end that moved. */
    fun withStopAt(r: MapRoute, i: Int, p: GeoPos): MapRoute {
        val stops = r.stops.toMutableList().also { it[i] = p }
        val legs = r.legs.toMutableList()
        if (i > 0) legs[i - 1] = legs[i - 1].let { if (it.drawn) it.copy(line = it.line.dropLast(1) + p) else straight(stops[i - 1], p) }
        if (i < legs.size) legs[i] = legs[i].let { if (it.drawn) it.copy(line = listOf(p) + it.line.drop(1)) else straight(p, stops[i + 1]) }
        return MapRoute(stops, legs)
    }
    /** Puts a new stop on leg i. */
    fun withStopIn(r: MapRoute, i: Int, p: GeoPos) = MapRoute(
        r.stops.take(i + 1) + p + r.stops.drop(i + 1),
        r.legs.take(i) + straight(r.stops[i], p) + straight(p, r.stops[i + 1]) + r.legs.drop(i + 1)
    )
    /** Works everything out again but the parts drawn by hand. */
    fun again(r: MapRoute) = r.copy(legs = r.legs.mapIndexed { i, l -> if (l.drawn) l else straight(r.stops[i], r.stops[i + 1]) })

    /** The route as a GPX track, for other navigation apps. */
    fun toGpx(name: String, r: MapRoute): String {
        val safe = name.replace(Regex("[&<>\"']")) { "&#${it.value[0].code};" }
        val pts = r.legs.flatMapIndexed { i, l -> if (i > 0) l.line.drop(1) else l.line }
            .joinToString("") { String.format(Locale.US, "<trkpt lat=\"%.5f\" lon=\"%.5f\"/>", it.lat, it.lon) }
        return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<gpx version=\"1.1\" creator=\"Ready\" xmlns=\"http://www.topografix.com/GPX/1/1\"><trk><name>$safe</name><trkseg>$pts</trkseg></trk></gpx>\n"
    }
}
