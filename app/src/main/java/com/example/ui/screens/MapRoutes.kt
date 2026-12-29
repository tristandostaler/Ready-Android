package com.example.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.DirectionsWalk
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Colorize
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Draw
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.GeoPos
import com.example.data.local.GeoRef
import com.example.data.local.MapRoute
import com.example.data.local.PictureRouter
import com.example.data.local.PxPos
import com.example.data.local.RouteLeg
import com.example.data.local.TileBlock
import com.example.data.model.ReadyRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A problem to tell the user about, in plain words. */
internal class RouteProblem(message: String) : Exception(message)

private const val TOO_FAR = "These points are too far apart to follow the roads in one go. Add a stop between them."
private const val NOT_ENOUGH = "This part of the map is not on the phone in enough detail. View it zoomed in while online first, or draw this part by hand."
/** Missing tiles: like land, not a road. */
private val BLANK = PictureRouter.rgb(235, 235, 230)

/** Part of a map as a picture, and where its pixels are. */
internal class MapPicture(val px: IntArray, val w: Int, val h: Int, val toPx: (GeoPos) -> PxPos, val toPos: (PxPos) -> GeoPos)

/** Draws the part of the map around two positions, for the route planner to read. */
internal interface PictureSource {
    val id: String
    /** The map is drawn in OpenStreetMap's own colours, so its road colours are known; others can be taught. */
    val known: Boolean
    suspend fun picture(a: GeoPos, b: GeoPos): MapPicture
}

/** A tile map. The closest zoom that is there is read: every zoom that fits is tried until one is nearly complete. */
internal class TileSource(
    override val id: String, private val minZoom: Int, private val maxZoom: Int,
    override val known: Boolean = id == "osm",
    private val load: suspend (z: Int, x: Int, y: Int) -> ByteArray?
) : PictureSource {
    override suspend fun picture(a: GeoPos, b: GeoPos): MapPicture {
        var best: Triple<TileBlock, IntArray, Double>? = null
        for (t in PictureRouter.legTiles(a, b, minZoom, maxZoom).ifEmpty { throw RouteProblem(TOO_FAR) }) {
            val w = t.cols * 256
            val px = IntArray(w * t.rows * 256) { BLANK }
            val limit = Semaphore(4)
            val total = t.cols * t.rows
            val missing = coroutineScope {
                (0 until total).map { i ->
                    async(Dispatchers.Default) {
                        limit.withPermit {
                            val bytes = try { load(t.z, t.x + i % t.cols, t.y + i / t.cols) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                            val decoded = bytes?.let { BitmapFactory.decodeByteArray(it, 0, it.size) } ?: return@withPermit 1
                            val tile = if (decoded.width == 256 && decoded.height == 256) decoded else Bitmap.createScaledBitmap(decoded, 256, 256, true)
                            // Not straight into px: getPixels may copy the whole array out and back, wiping tiles read at the same time.
                            val own = IntArray(256 * 256)
                            tile.getPixels(own, 0, 256, 0, 0, 256, 256)
                            for (y in 0 until 256) own.copyInto(px, ((i / t.cols) * 256 + y) * w + (i % t.cols) * 256, y * 256, (y + 1) * 256)
                            0
                        }
                    }
                }.awaitAll().sum()
            } / total.toDouble()
            if (missing < (best?.third ?: 2.0)) best = Triple(t, px, missing)
            if (missing <= 0.1) break
        }
        val (t, px, missing) = best!!
        if (missing > 0.5) throw RouteProblem(NOT_ENOUGH)
        for (i in px.indices) if (px[i] ushr 24 < 128) px[i] = BLANK // see-through parts of a tile
        return MapPicture(px, t.cols * 256, t.rows * 256, { PictureRouter.tilePixel(t, it) }, { PictureRouter.tilePosition(t, it) })
    }
}

/** Where the part of a PDF page around a leg is, and how large to draw it. In points from the page's top left corner. */
internal class PdfCrop(geo: GeoRef, pageW: Double, pageH: Double, a: GeoPos, b: GeoPos) {
    private val box = geo.mediaBox ?: doubleArrayOf(0.0, 0.0, pageW, pageH)
    private val kx = pageW / (box[2] - box[0])
    private val ky = pageH / (box[3] - box[1])
    private val onPage = { p: GeoPos -> geo.toPdf(p.lat, p.lon).let { (x, y) -> PxPos((x - box[0]) * kx, (box[3] - y) * ky) } }
    val left: Double; val top: Double; val scale: Double; val w: Int; val h: Int

    init {
        val p = onPage(a); val q = onPage(b)
        val room = max(40.0, max(abs(p.x - q.x), abs(p.y - q.y)) * 0.3)
        left = max(0.0, min(p.x, q.x) - room); top = max(0.0, min(p.y, q.y) - room)
        val width = min(pageW, max(p.x, q.x) + room) - left; val height = min(pageH, max(p.y, q.y) + room) - top
        if (width < 2 || height < 2) throw RouteProblem("That point is outside this map.")
        // 3 pixels a point (216 dpi) shows the thinnest roads; less for a long leg, to keep the picture small enough.
        scale = min(3.0, sqrt(4.5e6 / (width * height)))
        if (scale < 0.8) throw RouteProblem(TOO_FAR)
        w = ceil(width * scale).toInt(); h = ceil(height * scale).toInt()
    }

    val toPx = { p: GeoPos -> onPage(p).let { PxPos((it.x - left) * scale, (it.y - top) * scale) } }
    val toPos = { p: PxPos ->
        val (lat, lon) = geo.fromPdf((p.x / scale + left) / kx + box[0], box[3] - (p.y / scale + top) / ky) ?: (0.0 to 0.0)
        GeoPos(lat, lon)
    }
}

/** A GeoPDF's first page. */
internal class PdfSource(override val id: String, private val geo: GeoRef, private val file: suspend () -> File) : PictureSource {
    override val known = false
    override suspend fun picture(a: GeoPos, b: GeoPos): MapPicture {
        val f = file()
        return withContext(Dispatchers.IO) {
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r ->
                    r.openPage(0).use { page ->
                        val c = PdfCrop(geo, page.width.toDouble(), page.height.toDouble(), a, b)
                        val bmp = Bitmap.createBitmap(c.w, c.h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(android.graphics.Color.WHITE)
                        val m = Matrix().apply { setTranslate(-c.left.toFloat(), -c.top.toFloat()); postScale(c.scale.toFloat(), c.scale.toFloat()) }
                        page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        val px = IntArray(c.w * c.h)
                        bmp.getPixels(px, 0, c.w, 0, 0, c.w, c.h)
                        bmp.recycle()
                        MapPicture(px, c.w, c.h, c.toPx, c.toPos)
                    }
                }
            }
        }
    }
}

/** The road colours the user showed, by map, on this phone. */
internal class RoadColors(context: Context) {
    private val prefs = context.getSharedPreferences("road_colors", Context.MODE_PRIVATE)
    fun get(id: String): List<Int> = prefs.getString(id, null)?.split(',')?.mapNotNull { it.toIntOrNull() }.orEmpty()
    fun set(id: String, colors: List<Int>) = prefs.edit().apply { if (colors.isEmpty()) remove(id) else putString(id, colors.joinToString(",")) }.apply()
}

/** One at a time: each picture takes tens of megabytes. */
private val finding = Mutex()

/** One leg of a route, following the roads in the picture of the map. */
internal suspend fun findLeg(src: PictureSource, colors: List<Int>, walk: Boolean, a: GeoPos, b: GeoPos): RouteLeg = finding.withLock {
    withContext(Dispatchers.Default) {
        try {
            val pic = src.picture(a, b)
            val map = PictureRouter.analyse(pic.px, pic.w, pic.h, colors, src.known)
            if (map.roads == 0) throw RouteProblem(
                if (src.known) "No roads found on this part of the map."
                else "No roads recognised here. Tap Road colour, then a road, to show Ready what they look like on this map."
            )
            val r = PictureRouter.routeBetween(map, walk, pic.toPx(a), pic.toPx(b))
            val line = r.path.map(pic.toPos)
            RouteLeg(if (line.size < 2) listOf(a, b) else listOf(a) + line.subList(1, line.size - 1) + b, off = r.off.map { it.map(pic.toPos) })
        } catch (e: OutOfMemoryError) {
            throw RouteProblem("Not enough memory for a leg this long. Add a stop between these points.")
        }
    }
}

internal enum class RouteTool { STOP, DRAW, COLOR }

/** The route being planned, and everything that can be done to it. */
@Stable
internal class RoutePlanner {
    var open by mutableStateOf(false)
    var route by mutableStateOf(MapRoute())
        private set
    var walk by mutableStateOf(false)
        private set
    var tool by mutableStateOf(RouteTool.STOP)
    var past by mutableStateOf(listOf<MapRoute>())
        private set
    var savedId by mutableStateOf<Long?>(null)
    var name by mutableStateOf("")
    var dirty by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    /** The destination is set: the next tap is the start. */
    var wantStart by mutableStateOf(false)
        private set
    // What the finger is doing: dragging a stop, pulling the line of a leg, or drawing.
    var dragStop by mutableStateOf<Int?>(null)
    var dragLeg by mutableStateOf<Int?>(null)
    var dragAt by mutableStateOf<Offset?>(null)
    var pen by mutableStateOf<List<Offset>>(emptyList())

    val working get() = route.legs.any { it.todo }

    fun clear() {
        route = MapRoute(); past = emptyList(); savedId = null; name = ""; dirty = false; problem = null; tool = RouteTool.STOP; wantStart = false
    }
    fun close() { open = false; clear() }
    fun change(next: MapRoute) { past = past.takeLast(49) + route; route = next; dirty = true }
    fun undo() { past.lastOrNull()?.let { route = it; past = past.dropLast(1); problem = null; dirty = true } }
    fun add(p: GeoPos) { val first = wantStart && route.stops.isNotEmpty(); wantStart = false; change(PictureRouter.withStopAdded(route, p, first)) }
    fun again() { route = PictureRouter.again(route) }
    fun travel(onFoot: Boolean) { if (onFoot != walk) { walk = onFoot; again(); dirty = true } }
    fun draw(line: List<GeoPos>) { if (line.size > 1 && route.legs.isNotEmpty()) change(PictureRouter.drawInto(route, line)); tool = RouteTool.STOP }
    /** The answer for [leg]; dropped when an edit replaced that leg meanwhile. */
    fun put(leg: RouteLeg, found: RouteLeg) { route = route.copy(legs = route.legs.map { if (it === leg) found else it }) }

    /** From a known start to a place; asks for the start when there is none. */
    fun routeTo(p: GeoPos, from: GeoPos?) {
        if (open && route.stops.isNotEmpty()) { add(p); return }
        clear()
        open = true
        dirty = true
        route = PictureRouter.withStopAdded(MapRoute(), from ?: p)
        if (from != null) route = PictureRouter.withStopAdded(route, p) else wantStart = true
    }

    fun load(r: ReadyRoute): Boolean {
        val line = r.route ?: return false
        clear()
        open = true; walk = r.walk; route = line; savedId = r.id; name = r.name
        return true
    }

    companion object {
        val saver = Saver<RoutePlanner, String>(
            save = { p ->
                JSONObject().put("open", p.open).put("walk", p.walk).put("name", p.name).put("dirty", p.dirty).put("start", p.wantStart).put("saved", p.savedId ?: 0L)
                    .put("stops", PictureRouter.encodeLine(p.route.stops)).put("shape", PictureRouter.pack(p.route))
                    .put("todo", JSONArray(p.route.legs.map { it.todo })).toString()
            },
            restore = { s ->
                val j = JSONObject(s)
                RoutePlanner().apply {
                    open = j.optBoolean("open"); walk = j.optBoolean("walk"); name = j.optString("name"); dirty = j.optBoolean("dirty")
                    wantStart = j.optBoolean("start"); savedId = j.optLong("saved").takeIf { it != 0L }
                    val r = PictureRouter.unpack(j.optJSONObject("shape")) ?: MapRoute(PictureRouter.decodeLine(j.optString("stops")).take(1))
                    route = r.copy(legs = r.legs.mapIndexed { i, l -> l.copy(todo = j.optJSONArray("todo")?.optBoolean(i) == true) })
                }
            }
        )
    }
}

/** Works the legs out one by one, on the map on screen, while the planner is open. */
@Composable
internal fun RouteWorker(planner: RoutePlanner, src: PictureSource?, colors: List<Int>) {
    val i = if (planner.open) planner.route.legs.indexOfFirst { it.todo } else -1
    val leg = planner.route.legs.getOrNull(i)
    LaunchedEffect(leg?.let { System.identityHashCode(it) }, src?.id, colors, planner.walk) {
        if (leg == null || src == null) return@LaunchedEffect
        val a = leg.line.first()
        val b = leg.line.last()
        try {
            val found = findLeg(src, colors, planner.walk, a, b)
            planner.problem = null
            planner.put(leg, found)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            planner.problem = if (e is RouteProblem) e.message else "Could not work out this part of the route."
            planner.put(leg, RouteLeg(listOf(a, b), off = listOf(listOf(a, b))))
        }
    }
}

private fun distanceToSegment(p: Offset, a: Offset, b: Offset): Float {
    val d = b - a
    val len = d.x * d.x + d.y * d.y
    val t = if (len > 0) (((p.x - a.x) * d.x + (p.y - a.y) * d.y) / len).coerceIn(0f, 1f) else 0f
    return (p - (a + d * t)).getDistance()
}

/**
 * Dragging the route's line and stops, and drawing. Goes last on the map's modifier chain, so it sees touches before
 * the map's own gestures; those it does not take still move and zoom the map.
 */
internal fun Modifier.routeGestures(planner: RoutePlanner, toScreen: (GeoPos) -> Offset?, toPos: (Offset) -> GeoPos?): Modifier = composed {
    val screen by rememberUpdatedState(toScreen)
    val pos by rememberUpdatedState(toPos)
    pointerInput(planner) {
        val reach = 22.dp.toPx()
        val slop = 8.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            if (!planner.open || planner.tool == RouteTool.COLOR) return@awaitEachGesture
            val drawing = planner.tool == RouteTool.DRAW
            val at = down.position
            val r = planner.route
            val stop = if (drawing) null else r.stops.indices.mapNotNull { i -> screen(r.stops[i])?.let { i to (it - at).getDistance() } }.minByOrNull { it.second }?.takeIf { it.second < reach }?.first
            val leg = if (drawing || stop != null) null else r.legs.indices.map { i ->
                val pts = r.legs[i].line.mapNotNull(screen)
                i to (pts.zipWithNext { a, b -> distanceToSegment(at, a, b) }.minOrNull() ?: Float.MAX_VALUE)
            }.minByOrNull { it.second }?.takeIf { it.second < reach * 0.8f }?.first
            if (!drawing && stop == null && leg == null) return@awaitEachGesture
            // A tap on the line is a tap on the map: only a drag is taken.
            if (leg == null) down.consume()
            var moved = false
            var end: Offset? = null
            val line = ArrayList<Offset>()
            if (drawing) line.add(at)
            while (true) {
                val event = awaitPointerEvent()
                val change = event.changes.firstOrNull { it.id == down.id }
                if (change == null || event.changes.size > 1) { end = null; moved = false; line.clear(); break } // a second finger: let go
                if (!moved && (change.position - at).getDistance() > slop) moved = true
                if (drawing) { line.add(change.position); planner.pen = line.toList() }
                else if (moved) { planner.dragStop = stop; planner.dragLeg = leg; planner.dragAt = change.position }
                if (moved || leg == null) change.consume()
                end = change.position
                if (!change.pressed) break
            }
            planner.dragStop = null; planner.dragLeg = null; planner.dragAt = null; planner.pen = emptyList()
            val to = end ?: return@awaitEachGesture
            // The route may have changed under the finger (a leg was worked out), but its stops are the same.
            when {
                drawing -> if (line.size > 2) planner.draw(PictureRouter.simplify(line.map { PxPos(it.x.toDouble(), it.y.toDouble()) }).mapNotNull { pos(Offset(it.x.toFloat(), it.y.toFloat())) })
                stop != null && stop < planner.route.stops.size -> if (moved) pos(to)?.let { planner.change(PictureRouter.withStopAt(planner.route, stop, it)) } else planner.change(PictureRouter.withoutStop(planner.route, stop))
                leg != null && moved && leg < planner.route.legs.size -> pos(to)?.let { planner.change(PictureRouter.withStopIn(planner.route, leg, it)) }
            }
        }
    }
}

private val ROUTE_BLUE = Color(0xFF2563EB)
private val ROUTE_HAND = Color(0xFF7C3AED)
private val ROUTE_RED = Color(0xFFDC2626)

internal fun DrawScope.drawRoute(planner: RoutePlanner, toScreen: (GeoPos) -> Offset?) {
    if (!planner.open) return
    fun path(pts: List<Offset>) = Path().apply { pts.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }
    fun stroke(w: Float, dash: PathEffect? = null) = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = dash)
    val r = planner.route
    val dashes = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 9.dp.toPx()))
    r.legs.forEach { l ->
        val p = path(l.line.mapNotNull(toScreen))
        drawPath(p, Color.White.copy(alpha = 0.85f), style = stroke(9.dp.toPx()))
        drawPath(p, if (l.drawn) ROUTE_HAND else ROUTE_BLUE, style = stroke(5.dp.toPx(), if (l.todo) dashes else null))
        l.off.forEach { drawPath(path(it.mapNotNull(toScreen)), ROUTE_RED, style = stroke(5.dp.toPx(), dashes)) }
    }
    val at = planner.dragAt
    if (at != null) {
        val ends = planner.dragStop?.let { listOfNotNull(r.stops.getOrNull(it - 1), r.stops.getOrNull(it + 1)) }
            ?: planner.dragLeg?.let { listOfNotNull(r.stops.getOrNull(it), r.stops.getOrNull(it + 1)) }.orEmpty()
        ends.mapNotNull(toScreen).forEach { drawLine(ROUTE_BLUE, it, at, 3.dp.toPx(), pathEffect = dashes) }
    }
    r.stops.forEachIndexed { i, s ->
        val p = (if (planner.dragStop == i) at else null) ?: toScreen(s) ?: return@forEachIndexed
        val end = if (i == 0) Color(0xFF16A34A) else if (i == r.stops.lastIndex) ROUTE_RED else null
        drawCircle(if (end != null) Color.White else ROUTE_BLUE, (if (end != null) 11 else 9).dp.toPx(), p)
        drawCircle(end ?: Color.White, (if (end != null) 8 else 6).dp.toPx(), p)
    }
    if (planner.dragLeg != null && at != null) { drawCircle(ROUTE_BLUE, 9.dp.toPx(), at); drawCircle(Color.White, 6.dp.toPx(), at) }
    if (planner.pen.size > 1) drawPath(path(planner.pen), ROUTE_HAND, style = stroke(5.dp.toPx()))
}

internal fun distance(m: Double, imperial: Boolean) = when {
    imperial && m < 160 -> "${(m * 3.28084).roundToInt()} ft"
    imperial -> (m / 1609.344).let { if (m < 16_000) String.format(Locale.US, "%.1f mi", it) else "${it.roundToInt()} mi" }
    m < 1000 -> "${m.roundToInt()} m"
    m < 10_000 -> String.format(Locale.US, "%.1f km", m / 1000)
    else -> "${(m / 1000).roundToInt()} km"
}
/** At 4.5 km/h, as on the Hub. */
private fun walkTime(m: Double): String {
    val min = max(1, (m / 75).roundToInt())
    return if (min < 60) "$min min" else String.format(Locale.US, "%d h %02d", min / 60, min % 60)
}

/** The planner's buttons, at the bottom of the map. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoutePanel(
    planner: RoutePlanner, imperial: Boolean, teachable: Boolean, colors: List<Int>, onForgetColor: (Int) -> Unit,
    gps: GeoPos?, home: GeoPos?, onSave: suspend (Long?, String, Boolean, MapRoute) -> Long, onToast: (String) -> Unit, modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val stops = planner.route.stops.size
    val ready = stops > 1 && !planner.working
    var naming by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    fun leave() { if (planner.dirty && stops > 1) leaving = true else planner.close() }
    BackHandler { leave() }
    fun save(name: String) {
        val route = planner.route
        scope.launch {
            planner.savedId = onSave(planner.savedId, name, planner.walk, route)
            planner.name = name
            if (planner.route === route) planner.dirty = false
            onToast("Saved $name")
        }
    }
    val gpxFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) {
            val text = PictureRouter.toGpx(planner.name.ifBlank { "Route" }, planner.route)
            scope.launch {
                val ok = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray()) } }.isSuccess }
                onToast(if (ok) "GPX file saved" else "Could not save the GPX file")
            }
        }
    }
    val tight = PaddingValues(horizontal = 10.dp)
    Surface(modifier.fillMaxWidth().testTag("route_panel"), shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp), tonalElevation = 4.dp, shadowElevation = 6.dp) {
        Column(Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(!planner.walk, { planner.travel(false) }, { Text("Drive") }, leadingIcon = { Icon(Icons.Filled.DirectionsCar, null, Modifier.size(18.dp)) })
                FilterChip(planner.walk, { planner.travel(true) }, { Text("Walk") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.DirectionsWalk, null, Modifier.size(18.dp)) })
                Spacer(Modifier.weight(1f))
                IconButton(planner::undo, enabled = planner.past.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, "Undo") }
                IconButton(planner::clear, enabled = stops > 0) { Icon(Icons.Filled.Delete, "Clear the route") }
                IconButton(::leave) { Icon(Icons.Filled.Close, "Close the route planner") }
            }
            if (stops > 0 || teachable) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(planner.tool == RouteTool.DRAW, { planner.tool = if (planner.tool == RouteTool.DRAW) RouteTool.STOP else RouteTool.DRAW }, { Text("Draw") }, enabled = ready, leadingIcon = { Icon(Icons.Filled.Draw, null, Modifier.size(18.dp)) })
                if (teachable) FilterChip(planner.tool == RouteTool.COLOR, { planner.tool = if (planner.tool == RouteTool.COLOR) RouteTool.STOP else RouteTool.COLOR }, { Text("Road colour") }, leadingIcon = { Icon(Icons.Filled.Colorize, null, Modifier.size(18.dp)) })
                OutlinedButton({ if (planner.savedId != null) save(planner.name) else naming = true }, enabled = ready && (planner.dirty || planner.savedId == null), contentPadding = tight) {
                    Icon(Icons.Filled.Save, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(if (planner.savedId != null && !planner.dirty) "Saved" else "Save")
                }
                OutlinedButton({
                    val file = planner.name.replace(Regex("[^\\p{L}\\p{N} _-]+"), "").trim().ifBlank { "route" }
                    runCatching { gpxFile.launch("$file.gpx") }.onFailure { onToast("This phone has no app to save files with") }
                }, enabled = ready, contentPadding = tight) { Icon(Icons.Filled.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("GPX") }
            }
            if (colors.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Road colours (tap to forget)", style = MaterialTheme.typography.bodySmall)
                colors.forEachIndexed { i, c ->
                    Box(Modifier.size(28.dp).background(Color(c), CircleShape).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape).clickable(onClickLabel = "Forget this colour") { onForgetColor(i) }.testTag("road_color_$i"))
                }
            }
            if (stops > 1) {
                val length = PictureRouter.length(planner.route)
                val off = PictureRouter.offRoadLength(planner.route)
                if (planner.working) Text("Following the roads…", style = MaterialTheme.typography.titleMedium)
                else Text(distance(length, imperial) + if (planner.walk) " · about ${walkTime(length)} on foot" else "", style = MaterialTheme.typography.titleMedium, modifier = Modifier.testTag("route_length"))
                if (!planner.working && off > 20) Text("${distance(off, imperial)} not on a road it recognised (red)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            planner.problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("route_problem")) }
            Text(
                when {
                    planner.tool == RouteTool.DRAW -> "Draw along the way you want to go. Start and end on the route."
                    planner.tool == RouteTool.COLOR -> "Tap the middle of a road. Do it once for each kind of road on this map."
                    planner.wantStart -> "Tap where you start from."
                    stops == 0 -> "Tap the map or a place where you start."
                    stops == 1 -> "Tap where you want to go."
                    else -> "Tap to go on further. Drag the line to change the way, tap a point to remove it."
                }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if ((stops == 0 || planner.wantStart) && (gps != null || home != null)) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (gps != null) OutlinedButton({ planner.add(gps) }, contentPadding = tight) { Text("From my position") }
                if (home != null) OutlinedButton({ planner.add(home) }, contentPadding = tight) { Text("From home") }
            }
            if (stops > 1) Text(
                "Read from the roads drawn on the map: it can't know about one-way streets, closed roads, or roads that cross on a bridge. Check it before you rely on it.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
    if (naming) RouteDialog("Save route", "", null, { naming = false }) { name, _ -> naming = false; save(name) }
    if (leaving) AlertDialog(
        onDismissRequest = { leaving = false },
        title = { Text(if (planner.savedId != null) "Leave without saving your changes?" else "Leave without saving this route?") },
        confirmButton = { Button({ leaving = false; planner.close() }) { Text("Leave") } },
        dismissButton = { TextButton({ leaving = false }) { Text("Keep planning") } }
    )
}

@Composable
private fun RouteDialog(title: String, name: String, notes: String?, onDismiss: () -> Unit, onDone: (name: String, notes: String) -> Unit) {
    var n by remember { mutableStateOf(name) }
    var t by remember { mutableStateOf(notes.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(n, { n = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth().testTag("route_name"))
                if (notes != null) OutlinedTextField(t, { t = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { Button({ onDone(n.trim(), t.trim()) }, enabled = n.isNotBlank()) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } }
    )
}

/** The saved routes, and the way into planning a new one. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RoutesSheet(routes: List<ReadyRoute>, imperial: Boolean, onPlan: () -> Unit, onOpen: (ReadyRoute) -> Unit, onEdit: (Long, String, String) -> Unit, onDelete: (Long) -> Unit, onDismiss: () -> Unit) {
    var editing by remember { mutableStateOf<ReadyRoute?>(null) }
    var deleting by remember { mutableStateOf<ReadyRoute?>(null) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("routes_sheet"), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Routes", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    Button(onPlan) { Text("Plan a route") }
                }
            }
            items(routes, key = { it.id }) { r ->
                Row(Modifier.fillMaxWidth().clickable { onOpen(r) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (r.walk) Icons.AutoMirrored.Filled.DirectionsWalk else Icons.Filled.DirectionsCar, if (r.walk) "On foot" else "By car")
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.name, style = MaterialTheme.typography.titleMedium)
                        val m = r.distanceKm?.times(1000)
                        val sub = listOfNotNull(m?.let { distance(it, imperial) }, m?.takeIf { r.walk }?.let { "${walkTime(it)} on foot" }, r.notes.ifBlank { null }).joinToString(" · ")
                        if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ editing = r }) { Icon(Icons.Filled.Edit, "Edit ${r.name}") }
                    IconButton({ deleting = r }) { Icon(Icons.Filled.Delete, "Delete ${r.name}") }
                }
            }
        }
    }
    editing?.let { r -> RouteDialog("Edit route", r.name, r.notes, { editing = null }) { n, t -> onEdit(r.id, n, t); editing = null } }
    deleting?.let { r ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete \"${r.name}\"?") },
            text = { Text("The route is removed from your plan, on this phone and on the Hub when it syncs.") },
            confirmButton = { Button({ onDelete(r.id); deleting = null }) { Text("Delete") } },
            dismissButton = { TextButton({ deleting = null }) { Text("Cancel") } }
        )
    }
}
