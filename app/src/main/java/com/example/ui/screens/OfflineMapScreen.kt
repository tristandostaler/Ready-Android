package com.example.ui.screens

import com.example.ui.components.rememberFilePicker
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.mutableIntStateOf
import kotlin.math.roundToInt
import androidx.compose.material3.RangeSlider
import androidx.compose.foundation.clickable
import com.example.ui.components.SelectableColumn
import com.example.ui.components.copyOnLongPress
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.material3.CircularProgressIndicator
import android.provider.OpenableColumns
import android.net.Uri
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateCentroidSize
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.positionChanged
import kotlinx.coroutines.CoroutineScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.People
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.ui.platform.testTag
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.GeoPos
import com.example.data.local.MapRoute
import com.example.data.local.OnlineMap
import com.example.data.local.OnlineMaps
import com.example.data.local.PictureRouter
import com.example.data.local.ReadyCalc
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyRoute
import com.example.data.model.ReadyWaypoint
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.HubTiles
import com.example.data.repository.TileList
import com.example.data.repository.PersonPosition
import com.example.data.repository.SharedPlace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import java.util.Locale
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.tan

/** Web Mercator in normalized world coordinates (0..1 on both axes) and the tiles a view needs. */
internal object MapMath {
    /** How far any map can be zoomed in: past its own closest zoom, its pictures are enlarged. The Hub has the same one. */
    const val VIEW_MAX_ZOOM = 26f

    /** Clamps the view centre's mercator y so the world covers the view vertically (centred when it is shorter). */
    fun clampMy(my: Double, zoom: Float, viewHeight: Int): Double {
        val worldPx = 256.0 * 2.0.pow(zoom.toDouble())
        val half = viewHeight / 2.0 / worldPx
        return if (half >= 0.5) 0.5 else my.coerceIn(half, 1.0 - half)
    }

    fun lonToMx(lon: Double) = (lon + 180.0) / 360.0
    fun latToMy(lat: Double): Double {
        val phi = lat.coerceIn(-85.05112878, 85.05112878) * PI / 180
        return (1 - ln(tan(phi) + 1 / kotlin.math.cos(phi)) / PI) / 2
    }
    fun mxToLon(mx: Double) = mx * 360.0 - 180.0
    fun myToLat(my: Double) = atan(kotlin.math.sinh(PI * (1 - 2 * my))) * 180 / PI

    /**
     * How many tiles at zoom `z` cover a width×height view centred on (mx, my) and shown at `viewZoom`, without
     * listing them (a high zoom over a wide view can be millions of tiles).
     */
    fun tileCount(mx: Double, my: Double, viewZoom: Float, width: Int, height: Int, z: Int): Long {
        if (width <= 0 || height <= 0) return 0
        val n = 1L shl z
        val world = 256.0 * 2.0.pow(viewZoom.toDouble())
        val hw = width / 2.0 / world
        val hh = height / 2.0 / world
        val cols = (floor((mx + hw) * n) - floor((mx - hw) * n) + 1).toLong().coerceAtMost(n)
        val top = floor((my - hh) * n).toLong().coerceIn(0, n - 1)
        val bottom = floor((my + hh) * n).toLong().coerceIn(0, n - 1)
        return cols * (bottom - top + 1)
    }

    /** A point, from the middle of the view, turned clockwise by `degrees` around it. */
    fun turned(p: Offset, degrees: Float): Offset {
        if (degrees == 0f) return p
        val a = degrees * PI / 180
        val c = kotlin.math.cos(a); val s = kotlin.math.sin(a)
        return Offset((p.x * c - p.y * s).toFloat(), (p.x * s + p.y * c).toFloat())
    }

    /** The size of the upright view that holds a width×height one of a map turned by `degrees`. */
    fun turnedSize(width: Int, height: Int, degrees: Float): IntSize {
        if (degrees == 0f) return IntSize(width, height)
        val c = kotlin.math.abs(kotlin.math.cos(degrees * PI / 180)); val s = kotlin.math.abs(kotlin.math.sin(degrees * PI / 180))
        return IntSize(kotlin.math.ceil(width * c + height * s).toInt(), kotlin.math.ceil(width * s + height * c).toInt())
    }

    /**
     * Tiles (z, x wrapped into 0..2^z-1, y) covering a width×height view centred on (mx, my), drawn at `scale`, of a
     * map turned by `degrees`.
     */
    fun visibleTiles(mx: Double, my: Double, z: Int, scale: Float, width: Int, height: Int, degrees: Float = 0f): List<Triple<Int, Int, Int>> {
        if (width <= 0 || height <= 0) return emptyList()
        if (degrees != 0f) {
            // Those of the upright view around it, without the ones in its corners that are out of sight.
            val box = turnedSize(width, height, degrees)
            val n = 1 shl z
            val reach = turnedSize(256, 256, degrees).width / 2f
            return visibleTiles(mx, my, z, scale, box.width, box.height).filter { (_, x, y) ->
                var dx = x + 0.5 - mx * n
                if (dx > n / 2.0) dx -= n
                if (dx < -n / 2.0) dx += n
                val p = turned(Offset((dx * 256).toFloat(), ((y + 0.5 - my * n) * 256).toFloat()), degrees)
                kotlin.math.abs(p.x) <= width / 2f / scale + reach && kotlin.math.abs(p.y) <= height / 2f / scale + reach
            }
        }
        val n = 1 shl z
        val cx = mx * n * 256
        val cy = my * n * 256
        val left = cx - width / 2f / scale
        val right = cx + width / 2f / scale
        val top = cy - height / 2f / scale
        val bottom = cy + height / 2f / scale
        val out = mutableListOf<Triple<Int, Int, Int>>()
        for (ty in floor(top / 256).toInt()..floor(bottom / 256).toInt()) {
            if (ty < 0 || ty >= n) continue
            for (tx in floor(left / 256).toInt()..floor(right / 256).toInt()) out.add(Triple(z, ((tx % n) + n) % n, ty))
        }
        return out.distinct()
    }

    /** The tile `levels` zooms up that covers tile (x, y). */
    fun ancestor(x: Int, y: Int, levels: Int): Pair<Int, Int> = (x shr levels) to (y shr levels)

    /**
     * The part of the tile `levels` zooms up, a width×height picture, that covers tile (x, y): left, top, width,
     * height in its pixels. Never smaller than one pixel, so any zoom can be drawn from any coarser tile.
     */
    fun ancestorPart(x: Int, y: Int, levels: Int, width: Int, height: Int): IntArray {
        val f = 1L shl levels
        val left = ((x % f) * width / f).toInt()
        val top = ((y % f) * height / f).toInt()
        return intArrayOf(left, top, (width / f).toInt().coerceAtLeast(1), (height / f).toInt().coerceAtLeast(1))
    }

    /**
     * One axis of a picture enlarged far past the view: only the pixels in view, plus one on each side for smoothing.
     * `count` pixels from `first` are drawn over `length` screen pixels from `start`. Returns first pixel, pixels, start
     * and length on screen, or null when none is in view. Drawing the whole picture would be millions of pixels wide,
     * more than the drawing code places exactly.
     */
    fun cropAxis(first: Int, count: Int, start: Double, length: Double, view: Int): IntArray? {
        if (start >= view || start + length <= 0) return null
        val px = length / count
        val from = (floor(-start / px).toInt() - 1).coerceIn(0, count - 1)
        val to = (kotlin.math.ceil((view - start) / px).toInt() + 1).coerceIn(from + 1, count)
        val a = floor(start + from * px).toInt()
        return intArrayOf(first + from, to - from, a, floor(start + to * px).toInt() - a)
    }
}

private fun lonToMx(lon: Double) = MapMath.lonToMx(lon)
private fun latToMy(lat: Double) = MapMath.latToMy(lat)
private fun mxToLon(mx: Double) = MapMath.mxToLon(mx)
private fun myToLat(my: Double) = MapMath.myToLat(my)

private data class MapMarker(
    val key: String,
    val lat: Double,
    val lon: Double,
    val label: String,
    val sub: String,
    val color: Color,
    val glyph: String,
    /** Somebody who shares their position, and how sure their device is of it. */
    val person: PersonPosition? = null
)

internal val MAP_WAYPOINT_KINDS = listOf(
    "water" to "💧", "cache" to "📦", "shelter" to "⛺", "medical" to "⚕️", "fuel" to "⛽",
    "food" to "🥫", "hazard" to "⚠️", "checkpoint" to "🚩", "other" to "📍"
)
internal val MEETING_KIND_GLYPH = mapOf(
    "home" to "🏠", "neighborhood" to "🏘️", "town" to "🏙️", "out-of-area" to "🧭", "evacuation-destination" to "🏁"
)

/** A place to show on the in-app map: a marker key ("wp12", "mp3", "home") when it is one, else a pin with [label]. */
data class MapFocus(
    val key: String? = null,
    val label: String,
    val lat: Double? = null,
    val lon: Double? = null,
    val address: String = "",
    /** The map to show it on, by its source key, such as one opened from the Library. Without a place, the whole map is shown. */
    val source: String? = null,
    /** [label] is the name of the place, such as one somebody sent, and not its address. */
    val named: Boolean = false
)

/** Opens the in-app offline map on a place; provided by the app's navigation host. */
val LocalOpenInAppMap = androidx.compose.runtime.staticCompositionLocalOf<(MapFocus) -> Unit> { {} }

/** Which sheet or dialog is open over the map. Together, as OfflineMapScreen is close to the largest function that Android can load. */
private class MapSheets {
    var people by mutableStateOf(false)
    var places by mutableStateOf(false)
    var maps by mutableStateOf(false)
    var routes by mutableStateOf(false)
    var editing by mutableStateOf<MapPlace?>(null)
    var delete by mutableStateOf<MapPlace?>(null)
    /** "waypoint" or "meeting": what is being added at the dropped pin. */
    var adding by mutableStateOf<String?>(null)
    /** The view (centre, zoom, size) captured when "Save this area offline" was tapped. */
    var saveArea by mutableStateOf<SaveArea?>(null)
    var clear by mutableStateOf(false)
    /** An online map to copy from the Hub. */
    var copy by mutableStateOf<String?>(null)
    /** A map file to remove from this phone. */
    var remove by mutableStateOf<FieldsteadRepository.HubMap?>(null)
    /** A PDF without positions, in the page viewer: its name and file. */
    var pdf by mutableStateOf<Pair<String, File>?>(null)
}

/**
 * How the map is turned, clockwise in degrees (0 is north up), around the middle of the view. The map is worked out
 * upright: [toScreen] and [toMap] go between that and what is on the screen.
 */
private class MapTurn(angle: Float = 0f) {
    var angle by mutableFloatStateOf(angle)
        private set
    private var back: Job? = null

    fun set(degrees: Float) { back?.cancel(); angle = ((degrees + 180f) % 360f + 360f) % 360f - 180f }
    fun north(scope: CoroutineScope) {
        back?.cancel()
        back = scope.launch { animate(angle, 0f) { v, _ -> angle = v } }
    }
    fun toScreen(p: Offset, view: IntSize): Offset = view.middle().let { it + MapMath.turned(p - it, angle) }
    fun toMap(p: Offset, view: IntSize): Offset = view.middle().let { it + MapMath.turned(p - it, -angle) }
    /** The upright view around what is on the screen. */
    fun cover(view: IntSize): IntSize = MapMath.turnedSize(view.width, view.height, angle)

    companion object {
        val saver = androidx.compose.runtime.saveable.Saver<MapTurn, Float>({ it.angle }, { MapTurn(it) })
    }
}

private fun IntSize.middle() = Offset(width / 2f, height / 2f)

/** Let go this close to north, the map turns back to it, as on the Hub. */
private const val NORTH_SNAP = 7f

/**
 * Moving, zooming and turning the map with the fingers. It turns only once the fingers clearly do (25 dp around
 * their circle, as on the Hub), so that zooming does not tilt it.
 */
private suspend fun PointerInputScope.detectMapGestures(turn: MapTurn, scope: CoroutineScope, onMove: (centroid: Offset, pan: Offset, zoom: Float, rotation: Float) -> Unit) = awaitEachGesture {
    var zoom = 1f
    var pan = Offset.Zero
    var rotation = 0f
    var moving = false
    var turning = false
    awaitFirstDown(requireUnconsumed = false)
    do {
        val event = awaitPointerEvent()
        val taken = event.changes.any { it.isConsumed }
        if (!taken) {
            val dz = event.calculateZoom()
            val dp = event.calculatePan()
            val dr = event.calculateRotation()
            val radius = event.calculateCentroidSize(useCurrent = false)
            // Fingers put down again start over.
            if (event.changes.count { it.pressed } < 2) { rotation = 0f; turning = false }
            rotation += dr
            val arc = kotlin.math.abs(rotation) * PI / 180 * radius
            val starts = !turning && arc > 25.dp.toPx()
            if (!moving) {
                zoom *= dz
                pan += dp
                // Also a small turn, or a slow one would become a long press.
                moving = arc > viewConfiguration.touchSlop || kotlin.math.abs(1 - zoom) * radius > viewConfiguration.touchSlop || pan.getDistance() > viewConfiguration.touchSlop
            }
            if (moving) {
                val by = if (turning) dr else 0f
                if (dz != 1f || dp != Offset.Zero || by != 0f) onMove(event.calculateCentroid(useCurrent = false), dp, dz, by)
                event.changes.forEach { if (it.positionChanged()) it.consume() }
            }
            if (starts) turning = true
        }
    } while (!taken && event.changes.any { it.pressed })
    if (turn.angle != 0f && kotlin.math.abs(turn.angle) < NORTH_SNAP) turn.north(scope)
}

/** Shown while the map is turned: points to north, and a tap puts north up again. */
@Composable
private fun MapCompass(turn: MapTurn, modifier: Modifier = Modifier) {
    if (turn.angle == 0f) return
    val scope = rememberCoroutineScope()
    SmallFloatingActionButton(onClick = { turn.north(scope) }, modifier = modifier.testTag("map_compass")) {
        Icon(Icons.Filled.Navigation, "Turn north up", Modifier.graphicsLayer { rotationZ = turn.angle }, tint = Color(0xFFDC2626))
    }
}

/** The page of a GeoPDF shown in the map, and how it is panned and zoomed. */
private class PdfPage {
    var bitmap by mutableStateOf<ImageBitmap?>(null)
    /** In points. */
    var pageSize by mutableStateOf(0f to 0f)
    var error by mutableStateOf<String?>(null)
    /** Screen pixels for one pixel of the bitmap. */
    var scale by mutableFloatStateOf(1f)
    /** Where the bitmap's top left is on the screen, before the map is turned. */
    var offset by mutableStateOf(Offset.Zero)
    var fitted by mutableStateOf(false)
    /** The offset the page got by itself, not by the user; null once it stays where it is. */
    var placed: Offset? = null
}

/** A position older than this no longer says where the phone is: the map opens on home until there is a newer one. */
private const val OPEN_ON_FIX_MS = 60 * 60_000L

private fun Location?.recent(): Location? = this?.takeIf { System.currentTimeMillis() - it.time <= OPEN_ON_FIX_MS }

private fun Location.live(): Boolean = System.currentTimeMillis() - time < 60_000

/**
 * Where the map opens: on the phone's position when it is known and on the map ([covers]), else on [home]. The first
 * position may take a while, so it is followed until there is a live one, but never once the user moved the map or is
 * [busy] with something on it.
 */
@Composable
private fun OpenOnPosition(
    gps: Location?, home: Pair<Double, Double>?, source: String, busy: Boolean,
    view: () -> Triple<Double, Double, Float>, covers: (Location) -> Boolean, show: (lat: Double, lon: Double, zoom: Float) -> Unit
) {
    // What was shown by itself: a view that differs from it was chosen by the user. Null from then on.
    var placed by rememberSaveable { mutableStateOf<Triple<Double, Double, Float>?>(view()) }
    var settledOn by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(gps, home, source, busy) {
        if (placed == null) return@LaunchedEffect
        if (busy || view() != placed) { placed = null; return@LaunchedEffect }
        if (settledOn == source) return@LaunchedEffect
        val me = gps.recent()?.takeIf(covers)
        if (me != null) show(me.latitude, me.longitude, 15f) else if (home != null) show(home.first, home.second, 13f) else return@LaunchedEffect
        placed = view()
        if (me != null && me.live()) settledOn = source
    }
}

/** The same for a GeoPDF, once its page is drawn. A place [asked] for by another screen comes first. */
@Composable
private fun OpenPdfOnPosition(
    page: PdfPage, asked: Pair<Double, Double>?, gps: Location?, home: Pair<Double, Double>?, busy: Boolean,
    inside: (Pair<Double, Double>) -> Boolean, centre: (Pair<Double, Double>) -> Unit
) {
    LaunchedEffect(page.fitted, asked, gps, home, busy) {
        if (!page.fitted || page.placed == null) return@LaunchedEffect
        if (page.offset != page.placed || (busy && asked == null)) { page.placed = null; return@LaunchedEffect }
        val me = gps.recent()
        val at = listOfNotNull(asked, me?.let { it.latitude to it.longitude }, home).firstOrNull(inside) ?: return@LaunchedEffect
        centre(at)
        page.placed = page.offset.takeIf { asked == null && me?.live() != true }
    }
}

/** The [phones] around that can give maps, what they have saved of the online maps ([tiles]), and how to copy a map file of theirs to this phone. */
data class NearOnMap(val phones: Set<String> = emptySet(), val tiles: Map<String, TileList.Status> = emptyMap(), val save: (print: String) -> Unit = {}) {
    /** What of an online map is saved elsewhere and not here: how many tiles, about how large, and [where]. */
    internal class Elsewhere(val tiles: Int, val bytes: Long, val where: String)
    internal fun elsewhere(key: String, hub: HubTiles.Status?): Elsewhere? {
        val there = tiles[key]?.takeIf { it.missing > 0 }
        val onHub = hub?.takeIf { it.count > 0 && it.missing > 0 }
        return when {
            onHub != null && there != null -> Elsewhere(onHub.missing + there.onlyThere, onHub.missingBytes + there.onlyThereBytes, "the Hub and phones nearby")
            onHub != null -> Elsewhere(onHub.missing, onHub.missingBytes, "the Hub")
            there != null -> Elsewhere(there.missing, there.missingBytes, "phones nearby")
            else -> null
        }
    }
    /** The same for the list of maps, one line for each place. */
    internal fun about(key: String, hub: HubTiles.Status?): String = buildString {
        if (hub != null && hub.count > 0) append(if (hub.missing == 0) "\nAll the Hub has of it is on this phone (${sizeLabel(hub.bytes)})" else "\nOn the Hub: ${sizeLabel(hub.missingBytes)} that is not on this phone")
        tiles[key]?.takeIf { it.missing > 0 }?.let { append("\nOn phones nearby: ${sizeLabel(it.missingBytes)} that is not on this phone") }
    }

    /** What to say over the map when it can't show everything. */
    internal fun notice(source: String, isOnline: Boolean, map: FieldsteadRepository.HubMap?): String? = when {
        source.startsWith("near") -> if (map == null) "The phone with this map is out of reach" else "From a phone nearby"
        isOnline || OnlineMaps.byKey(source) == null && !source.startsWith("hub") -> null
        phones.isEmpty() -> "Offline — saved tiles only, blurry where enlarged"
        else -> "Offline — saved tiles, and those of phones nearby"
    }
}

@SuppressLint("MissingPermission")
@Composable
fun OfflineMapScreen(
    planSettings: ReadyPlanSettings,
    defaultMapPref: String = "",
    onSetDefaultMap: (source: String, label: String) -> Unit = { _, _ -> },
    focus: MapFocus? = null,
    onFocusShown: () -> Unit = {},
    meetingPoints: List<ReadyMeetingPoint>,
    waypoints: List<ReadyWaypoint>,
    hubMaps: List<FieldsteadRepository.HubMap>,
    localMaps: List<FieldsteadRepository.HubMap>,
    onImportLocalMap: (uri: Uri, displayName: String?, onAdded: (FieldsteadRepository.HubMap) -> Unit) -> Unit,
    onDeleteLocalMap: (id: Long) -> Unit,
    isTileCached: (source: String, z: Int, x: Int, y: Int) -> Boolean,
    /** A tile already on the phone, never downloaded: null when it is not saved. */
    loadSavedTile: suspend (source: String, z: Int, x: Int, y: Int) -> ByteArray?,
    tileCacheSize: suspend () -> Long,
    onClearTileCache: suspend () -> Unit,
    isOnline: Boolean,
    onBack: () -> Unit,
    onRefreshHubMaps: () -> Unit,
    loadTile: suspend (source: String, z: Int, x: Int, y: Int) -> ByteArray?,
    onDownloadArea: (source: String, tiles: List<Triple<Int, Int, Int>>, onProgress: (Int, Int) -> Unit) -> Unit,
    onOpenPdfMap: suspend (FieldsteadRepository.HubMap) -> Result<File>,
    onAddWaypoint: (name: String, kind: String, address: String, lat: Double, lon: Double) -> Unit,
    onAddMeetingPoint: (name: String, kind: String, address: String, lat: Double, lon: Double) -> Unit,
    onSaveWaypoint: (ReadyWaypoint) -> Unit,
    onSaveMeetingPoint: (id: Long, name: String, kind: String, address: String, notes: String, lat: Double?, lon: Double?) -> Unit,
    onDeleteWaypoint: (id: Long) -> Unit,
    onDeleteMeetingPoint: (id: Long) -> Unit,
    geocode: suspend (String) -> Result<List<FieldsteadRepository.GeoHit>>,
    onSetHome: (lat: Double, lon: Double) -> Unit,
    onToast: (String) -> Unit,
    modifier: Modifier = Modifier,
    routes: List<ReadyRoute> = emptyList(),
    imperial: Boolean = false,
    /** Saves a route (a new one when the id is null) and returns its id. */
    onSaveRoute: suspend (id: Long?, name: String, walk: Boolean, route: MapRoute) -> Long = { id, _, _, _ -> id ?: 0L },
    onEditRoute: (id: Long, name: String, notes: String) -> Unit = { _, _, _ -> },
    onDeleteRoute: (id: Long) -> Unit = {},
    /** Everyone who shares their position, this phone included. */
    people: List<PersonPosition> = emptyList(),
    sharing: SharingState = SharingState(),
    /** What the Hub has of the online maps, by their key. */
    hubTiles: Map<String, com.example.data.repository.HubTiles.Status> = emptyMap(),
    hubHasTile: (source: String, z: Int, x: Int, y: Int) -> Boolean = { _, _, _, _ -> false },
    onCopyHubTiles: (source: String, onProgress: (Int, Int) -> Unit) -> Unit = { _, _ -> },
    /** Puts a place in a new message. */
    onSend: ((SharedPlace) -> Unit)? = null,
    /** The map was opened to choose a place for a message. */
    choosing: Boolean = false,
    near: NearOnMap = NearOnMap()
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sheets = remember { MapSheets() }
    val page = remember { PdfPage() }
    val turn = rememberSaveable(saver = MapTurn.saver) { MapTurn() }
    LaunchedEffect(Unit) { onRefreshHubMaps() }

    val pdfMaps = hubMaps.filter { it.isPdf }
    // Tile maps: the Hub's, then those on this phone.
    val tileMaps = hubMaps.filter { !it.isPdf } + localMaps
    // The default map: this phone's own choice, else the Hub's (Settings → Default map), else the first tile map.
    fun available(key: String): Boolean = OnlineMaps.byKey(key) != null || tileMaps.any { it.sourceKey == key } ||
        pdfMaps.any { "pdf${it.id}" == key && it.georef != null }
    // A map downloaded in the Library opens by itself only when nothing else was added: it may be of another country.
    val automatic = tileMaps.firstOrNull { !it.library && it.libraryId == null && it.near == null }?.sourceKey ?: "osm"
    /** The key of a map as it is here: one of the Hub's library may be on this phone too. */
    fun here(key: String): String = localMaps.firstOrNull { it.hubMapId != null && "hub${it.hubMapId}" == key || it.was == key }?.sourceKey ?: key
    val hubDefault = when (val d = planSettings.defaultMap.trim()) {
        "" -> null
        else -> OnlineMaps.byHubKey(d)?.key ?: hubMaps.firstOrNull { !it.local && it.id.toString() == d }?.let { m -> if (m.isPdf) "pdf${m.id}" else m.sourceKey } ?: here("hub$d")
    }
    val defaultSource = listOfNotNull(defaultMapPref.ifBlank { null }?.let(::here), hubDefault).firstOrNull { available(it) } ?: automatic
    fun sourceLabel(key: String): String = when {
        OnlineMaps.byKey(key) != null -> OnlineMaps.byKey(key)!!.name
        key.startsWith("pdf") -> pdfMaps.firstOrNull { "pdf${it.id}" == key }?.name ?: "PDF map"
        else -> tileMaps.firstOrNull { it.sourceKey == key }?.name ?: "Map"
    }
    var source by rememberSaveable { mutableStateOf(defaultSource) }
    // Until the user picks a map here, follow the default as the maps and settings load.
    var sourcePicked by rememberSaveable { mutableStateOf(false) }
    // The place another screen asked for. It opens on the default map too, unless that one doesn't reach it.
    var askedAt by rememberSaveable { mutableStateOf<Pair<Double, Double>?>(null) }
    fun reaches(m: FieldsteadRepository.HubMap, at: Pair<Double, Double>): Boolean =
        m.bounds?.let { b -> at.second in b[0]..b[2] && at.first in b[1]..b[3] } ?: false
    val opening = askedAt?.let { at ->
        val pdf = pdfMaps.firstOrNull { "pdf${it.id}" == defaultSource }
        val tiles = tileMaps.firstOrNull { it.sourceKey == defaultSource }
        val covered = when {
            pdf != null -> pdf.georef?.inside(at.first, at.second) == true
            tiles != null -> tiles.bounds == null || reaches(tiles, at)
            else -> true // an online map
        }
        if (covered) defaultSource else tileMaps.firstOrNull { reaches(it, at) }?.sourceKey ?: if (pdf != null) automatic else defaultSource
    } ?: defaultSource
    // A map that was copied to this phone meanwhile goes on from its copy.
    LaunchedEffect(opening, sourcePicked, here(source)) { source = if (sourcePicked) here(source) else opening }
    val onlineMap = OnlineMaps.byKey(source)
    val activeHub = tileMaps.firstOrNull { it.sourceKey == source }
    // A GeoPDF shown in the map itself, with places and GPS on it ("pdf<id>").
    val activePdf = pdfMaps.firstOrNull { "pdf${it.id}" == source && it.georef != null }
    val pdfMode = activePdf != null
    val minZ = activeHub?.minZoom ?: 0
    val maxZ = activeHub?.maxZoom ?: onlineMap?.maxZoom ?: 19
    val home = if (planSettings.homeLat != null && planSettings.homeLon != null) planSettings.homeLat to planSettings.homeLon else null
    val start = home ?: activeHub?.let { m -> if (m.centerLat != null && m.centerLon != null) m.centerLat to m.centerLon else null } ?: (45.0 to -40.0)
    var mx by rememberSaveable { mutableDoubleStateOf(lonToMx(start.second)) }
    var my by rememberSaveable { mutableDoubleStateOf(latToMy(start.first)) }
    var zoom by rememberSaveable { mutableFloatStateOf(if (home != null) 13f else (activeHub?.centerZoom?.toFloat() ?: 3f)) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    /** Shows a whole map, or its middle when it only says that. */
    fun fit(m: FieldsteadRepository.HubMap) {
        val b = m.bounds
        if (m.centerLat == null || m.centerLon == null) return
        turn.set(0f)
        mx = lonToMx(m.centerLon); my = latToMy(m.centerLat)
        zoom = m.centerZoom?.toFloat() ?: if (b == null || size == IntSize.Zero) (m.minZoom + 2).toFloat() else {
            my = (latToMy(b[1]) + latToMy(b[3])) / 2
            log2(minOf(size.width / 256.0 / (lonToMx(b[2]) - lonToMx(b[0])).coerceAtLeast(1e-9), size.height / 256.0 / (latToMy(b[1]) - latToMy(b[3])).coerceAtLeast(1e-9))).toFloat().coerceIn(2f, 14f)
        }
    }
    val pickMapFile = rememberFilePicker(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val display = runCatching {
                context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                    if (c.moveToFirst()) c.getString(0) else null
                }
            }.getOrNull()
            onImportLocalMap(uri, display) { m ->
                source = m.sourceKey
                sourcePicked = true
                fit(m)
            }
        }
    }


    // Tiles decoded in memory; the phone's disk cache (repository) keeps them offline.
    val tiles = remember { mutableStateMapOf<String, ImageBitmap>() }
    val missing = remember { HashSet<String>() }
    // Goes up when a tile turns out not to exist, so a coarser saved one is looked for in its place.
    var missCount by remember { mutableIntStateOf(0) }
    // Downloads in flight, by tile key. They run in the screen's scope, so a pan or zoom never cancels them by
    // accident; only tiles that have left the view are cancelled on purpose.
    val jobs = remember { HashMap<String, Job>() }
    val loadLimit = remember { Semaphore(6) }
    LaunchedEffect(source) {
        jobs.values.forEach { it.cancel() }
        jobs.clear(); tiles.clear(); missing.clear()
    }
    // Tiles that could not be fetched while offline get another try once a connection is back, or another phone is near.
    LaunchedEffect(isOnline, near) { if (isOnline || near.phones.isNotEmpty()) missing.clear() }

    // ---- GPS ----
    var gps by remember { mutableStateOf<Location?>(null) }
    var hasLocationPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED)
    }
    var centerOnFix by remember { mutableStateOf(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hasLocationPermission = r.values.any { it }
        if (hasLocationPermission) centerOnFix = true
    }
    DisposableEffect(hasLocationPermission) {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val listener = LocationListener { loc ->
            gps = loc
            if (centerOnFix) { mx = lonToMx(loc.longitude); my = latToMy(loc.latitude); if (zoom < 14f) zoom = 15f; centerOnFix = false }
        }
        if (hasLocationPermission && lm != null) {
            runCatching {
                lm.getProviders(true).mapNotNull { lm.getLastKnownLocation(it) }.maxByOrNull { it.time }?.let { gps = it }
                lm.getProviders(true).filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }.forEach {
                    lm.requestLocationUpdates(it, 5000L, 5f, listener, Looper.getMainLooper())
                }
            }
        }
        onDispose { runCatching { lm?.removeUpdates(listener) } }
    }

    val placeMarkers = remember(meetingPoints, waypoints, home) {
        buildList {
            home?.let { add(MapMarker("home", it.first, it.second, "Home", "Home location", Color(0xFF2563EB), "🏠")) }
            meetingPoints.forEach { mp ->
                if (mp.lat != null && mp.lon != null) add(MapMarker("mp${mp.id}", mp.lat, mp.lon, mp.name, "Meeting point · ${mp.kind}", Color(0xFFD97706), MEETING_KIND_GLYPH[mp.kind] ?: "🚩"))
            }
            waypoints.forEach { w ->
                if (w.lat != null && w.lng != null) add(MapMarker("wp${w.id}", w.lat, w.lng, w.name, "Waypoint · ${w.kind}", Color(0xFF059669), MAP_WAYPOINT_KINDS.toMap()[w.kind] ?: "📍"))
            }
        }
    }
    // People move and their positions age.
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(people) { while (true) { now = System.currentTimeMillis(); delay(10_000) } }
    val others = remember(people, sharing.saved.deviceId) { people.filter { it.id != sharing.saved.deviceId } }
    val markers = remember(placeMarkers, others, now, imperial) {
        placeMarkers + others.map { p ->
            val old = p.isStale(now)
            MapMarker("who${p.id}", p.lat, p.lon, if (old) "${p.name} · ${personAge(p, now)}" else p.name, personDetail(p, now, imperial), personColor(p, now), p.initials, p)
        }
    }
    val tapMarkers by androidx.compose.runtime.rememberUpdatedState(markers)
    // Every place, with or without a position, for the places list and editing.
    val places = remember(meetingPoints, waypoints, home) {
        buildList {
            home?.let { add(MapPlace("home", "Home", "🏠", "Home", "home", "", "", it.first, it.second)) }
            meetingPoints.forEach { mp ->
                add(MapPlace("mp${mp.id}", mp.name, MEETING_KIND_GLYPH[mp.kind] ?: "🚩", "Meeting point", mp.kind, mp.address, mp.notes, mp.lat, mp.lon))
            }
            waypoints.forEach { w ->
                add(MapPlace("wp${w.id}", w.name, MAP_WAYPOINT_KINDS.toMap()[w.kind] ?: "📍", "Waypoint", w.kind, w.address, w.notes, w.lat, w.lng))
            }
        }
    }
    var selected by remember { mutableStateOf<MapMarker?>(null) }
    // The selected place's card follows the place when it is moved or renamed, and closes when it is deleted.
    LaunchedEffect(markers) { selected = selected?.let { s -> markers.firstOrNull { it.key == s.key } } }
    var pressed by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    // What a dropped pin is, when it came from a search ("1 Main St, Town") rather than a long-press.
    var pressedLabel by remember { mutableStateOf<String?>(null) }
    // The label that is a name: a waypoint saved there gets it.
    var pressedName by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    // Space used by saved street/Hub tiles: every tile the map downloads, browsing or saving, is kept offline.
    var cacheBytes by remember { mutableStateOf<Long?>(null) }
    var cacheVersion by remember { mutableIntStateOf(0) }
    LaunchedEffect(tiles.size / 10, progress, cacheVersion) {
        delay(1500)
        cacheBytes = runCatching { tileCacheSize() }.getOrNull()
    }

    val tileZ = floor(zoom).toInt().coerceIn(minZ, maxZ)
    val scale = 2.0.pow((zoom - tileZ).toDouble()).toFloat()
    val worldTiles = 1 shl tileZ

    fun visibleTiles(z: Int, sc: Float) = MapMath.visibleTiles(mx, my, z, sc, size.width, size.height, turn.angle)

    val visible = if (pdfMode) emptyList() else visibleTiles(tileZ, scale)
    val visibleKeys = visible.map { (z, x, y) -> "$source/$z/$x/$y" }
    fun launchLoad(key: String, src: String, z: Int, x: Int, y: Int, download: Boolean) {
        jobs[key] = scope.launch {
            try {
                val bytes = if (download) loadLimit.withPermit {
                    try { loadTile(src, z, x, y) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                } else {
                    // Saved on the phone: read it straight away, outside the download queue.
                    try { loadTile(src, z, x, y) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                }
                val bmp = bytes?.let { b -> withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
                if (bmp != null) tiles[key] = bmp else { missing.add(key); missCount++ }
            } finally {
                if (jobs[key] == coroutineContext[Job]) jobs.remove(key)
            }
        }
    }
    LaunchedEffect(visibleKeys, isOnline, near) {
        val src = source
        val todo = visible.indices.filter { i -> visibleKeys[i].let { it !in tiles && it !in missing && it !in jobs } }
        // 1. Tiles already saved on the phone show at once, even while the map is still moving.
        val saved = withContext(Dispatchers.IO) { todo.filter { i -> visible[i].let { (z, x, y) -> isTileCached(src, z, x, y) } }.toSet() }
        saved.forEach { i -> val (z, x, y) = visible[i]; if (visibleKeys[i] !in jobs) launchLoad(visibleKeys[i], src, z, x, y, download = false) }
        // 2. The rest are downloaded once the view settles, so a pinch or fling does not start downloads for
        // every zoom it passes.
        delay(120)
        val wanted = visibleKeys.toSet()
        jobs.keys.filter { it !in wanted }.forEach { k -> jobs.remove(k)?.cancel() }
        todo.filter { it !in saved }.forEach { i ->
            val key = visibleKeys[i]
            if (key in tiles || key in missing || key in jobs) return@forEach
            val (z, x, y) = visible[i]
            launchLoad(key, src, z, x, y, download = true)
        }
        // Keep memory bounded: drop tiles far from the view (lower zooms stay longest, they fill gaps while loading).
        // Coarser tiles covering the view are kept: they may be standing in for tiles that are not on the phone.
        if (tiles.size > 220) {
            val standIns = visible.flatMapTo(HashSet()) { (z, x, y) ->
                (1..z).map { d -> MapMath.ancestor(x, y, d).let { (px, py) -> "$src/${z - d}/$px/$py" } }
            }
            tiles.keys.filter { it !in wanted && it !in standIns }.sortedByDescending { it.split('/').getOrNull(1)?.toIntOrNull() ?: 0 }
                .take(tiles.size - 150).forEach { tiles.remove(it) }
        }
    }
    // Where a tile is not on the phone, load the closest coarser one that is, however far up, so the map can be
    // enlarged past what was saved (blurry, but better than blank), and shows something while a tile downloads.
    LaunchedEffect(source, visibleKeys, isOnline, missCount) {
        val src = source
        val gaps = visible.filterIndexed { i, _ -> visibleKeys[i] !in tiles }
        for ((z, x, y) in gaps) {
            val key = "$src/$z/$x/$y"
            if (key !in missing && withContext(Dispatchers.IO) { isTileCached(src, z, x, y) }) continue // about to show
            // The online map has no picture at this zoom (that is remembered on the phone): get the closest one there is.
            val none = key in missing && OnlineMaps.byKey(src)?.hasGaps == true && withContext(Dispatchers.IO) { isTileCached(src, z, x, y) }
            for (d in 1..(z - minZ)) {
                val (px, py) = MapMath.ancestor(x, y, d)
                val parentKey = "$src/${z - d}/$px/$py"
                if (parentKey in tiles) break
                val bytes = try { if (none) loadTile(src, z - d, px, py) else loadSavedTile(src, z - d, px, py) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                val bmp = bytes?.let { b -> withContext(Dispatchers.Default) { runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
                if (bmp != null) { tiles[parentKey] = bmp; break }
            }
        }
    }
    DisposableEffect(Unit) { onDispose { jobs.values.forEach { it.cancel() }; jobs.clear() } }

    // ---- GeoPDF shown in the map: page 1 rendered once, then panned and zoomed; places drawn from its georeference ----
    LaunchedEffect(activePdf?.id) {
        page.bitmap = null; page.error = null; page.fitted = false
        val m = activePdf ?: return@LaunchedEffect
        onOpenPdfMap(m).onSuccess { f ->
            val r = withContext(Dispatchers.IO) { runCatching { renderPdfPage(f) } }
            r.onSuccess { (bmp, w, h) -> page.bitmap = bmp.asImageBitmap(); page.pageSize = w to h }
                .onFailure { page.error = it.message ?: "Could not draw the map PDF" }
        }.onFailure { page.error = it.message ?: "Could not open the map PDF" }
    }
    // Fit the page to the view once it is drawn; OpenPdfOnPosition then centres it.
    LaunchedEffect(page.bitmap, size) {
        val b = page.bitmap ?: return@LaunchedEffect
        if (page.fitted || size.width == 0) return@LaunchedEffect
        page.scale = size.width.toFloat() / b.width
        page.offset = Offset(0f, (size.height - b.height * page.scale) / 2f)
        page.fitted = true
        page.placed = page.offset
    }

    /** Bitmap pixel for a position on the GeoPDF, or null when there is none. */
    fun pdfBitmapPoint(lat: Double, lon: Double): Offset? {
        val g = activePdf?.georef ?: return null
        val b = page.bitmap ?: return null
        val (pw, ph) = page.pageSize
        val mb = g.mediaBox ?: doubleArrayOf(0.0, 0.0, pw.toDouble(), ph.toDouble())
        val (x, y) = g.toPdf(lat, lon)
        val bw = mb[2] - mb[0]
        val bh = mb[3] - mb[1]
        if (bw <= 0 || bh <= 0) return null
        return Offset(((x - mb[0]) / bw * b.width).toFloat(), ((mb[3] - y) / bh * b.height).toFloat())
    }

    fun pdfToScreen(lat: Double, lon: Double): Offset? = pdfBitmapPoint(lat, lon)?.let { turn.toScreen(page.offset + it * page.scale, size) }

    fun pdfScreenToLatLon(p: Offset): Pair<Double, Double>? {
        val g = activePdf?.georef ?: return null
        val b = page.bitmap ?: return null
        val (pw, ph) = page.pageSize
        val mb = g.mediaBox ?: doubleArrayOf(0.0, 0.0, pw.toDouble(), ph.toDouble())
        val bp = (turn.toMap(p, size) - page.offset) / page.scale
        val x = mb[0] + bp.x / b.width * (mb[2] - mb[0])
        val y = mb[3] - bp.y / b.height * (mb[3] - mb[1])
        return g.fromPdf(x, y)
    }

    fun pdfCenterOn(lat: Double, lon: Double) {
        val bp = pdfBitmapPoint(lat, lon) ?: return
        page.offset = Offset(size.width / 2f, size.height / 2f) - bp * page.scale
    }

    /** `about` is where it would be with the map upright. */
    fun pdfZoomBy(f: Float, about: Offset = Offset(size.width / 2f, size.height / 2f)) {
        val b = page.bitmap ?: return
        val min = size.width.toFloat() / b.width * 0.5f
        val newScale = (page.scale * f).coerceIn(min, PDF_MAX_SCALE)
        page.offset = about - (about - page.offset) * (newScale / page.scale)
        page.scale = newScale
    }

    fun screenToLatLon(p: Offset): Pair<Double, Double> {
        val w = 256.0 * 2.0.pow(zoom.toDouble())
        val up = turn.toMap(p, size)
        val wx = mx + (up.x - size.width / 2f) / w
        val wy = my + (up.y - size.height / 2f) / w
        return myToLat(wy.coerceIn(0.0, 1.0)) to mxToLon(((wx % 1.0) + 1.0) % 1.0)
    }

    fun latLonToScreen(lat: Double, lon: Double): Offset {
        val w = 256.0 * 2.0.pow(zoom.toDouble())
        var dx = lonToMx(lon) - mx
        if (dx > 0.5) dx -= 1.0
        if (dx < -0.5) dx += 1.0
        return turn.toScreen(Offset((size.width / 2f + dx * w).toFloat(), (size.height / 2f + (latToMy(lat) - my) * w).toFloat()), size)
    }

    /** Centres the map on a position (on a GeoPDF only when it is inside it). */
    fun goTo(lat: Double, lon: Double): Boolean {
        if (pdfMode) {
            if (activePdf?.georef?.inside(lat, lon) != true) { onToast("That place is outside this map"); return false }
            pdfCenterOn(lat, lon)
        } else {
            mx = lonToMx(lon); my = latToMy(lat); if (zoom < 15f) zoom = 15f
        }
        return true
    }

    // A map opened from the Library: shown as soon as the lists of maps have loaded.
    val listed by androidx.compose.runtime.rememberUpdatedState { key: String ->
        val k = here(key)
        tileMaps.firstOrNull { it.sourceKey == k } ?: pdfMaps.firstOrNull { "pdf${it.id}" == k && it.georef != null }
    }
    suspend fun showMap(f: MapFocus, key: String) {
        sourcePicked = true
        val m = kotlinx.coroutines.withTimeoutOrNull(10_000) { androidx.compose.runtime.snapshotFlow { listed(key).takeIf { size != IntSize.Zero } }.filterNotNull().first() }
        if (m == null) { onToast("“${f.label}” is not among the maps of this phone yet. Try again in a moment."); return }
        source = if (m.isPdf) "pdf${m.id}" else m.sourceKey
        if (m.isPdf) return
        if (f.lat != null && f.lon != null) {
            mx = lonToMx(f.lon); my = latToMy(f.lat); zoom = 13f
            selected = null; pressed = f.lat to f.lon; pressedLabel = f.label
        } else fit(m)
    }

    // "Open map" from another screen: centre on that place and select it, or look its address up.
    suspend fun showFocus(f: MapFocus) {
        // On the default map, which may still be loading: see `opening`.
        sourcePicked = false
        if (f.lat != null && f.lon != null) {
            askedAt = f.lat to f.lon
            mx = lonToMx(f.lon); my = latToMy(f.lat); if (zoom < 15f) zoom = 15f
            val marker = markers.firstOrNull { it.key == f.key }
            if (marker != null) { selected = marker; pressed = null; pressedLabel = null }
            else { selected = null; pressed = f.lat to f.lon; pressedLabel = f.label; pressedName = f.label.takeIf { f.named } }
            return
        }
        val query = f.address.ifBlank { f.label }.trim()
        if (query.isEmpty()) return
        if (!isOnline) {
            onToast("${f.label} has no position yet. Set one from the places list (long-press the map or use GPS).")
            sheets.places = true
            return
        }
        val hit = geocode(query).getOrNull()?.firstOrNull()
        if (hit == null) {
            onToast("Couldn't find \"$query\" on the map")
            sheets.places = true
        } else {
            askedAt = hit.lat to hit.lon
            mx = lonToMx(hit.lon); my = latToMy(hit.lat); if (zoom < 15f) zoom = 15f
            selected = null; pressed = hit.lat to hit.lon; pressedLabel = f.label.ifBlank { hit.name }
        }
    }

    LaunchedEffect(focus) {
        val f = focus ?: return@LaunchedEffect
        // Cleared only once shown: clearing it first would restart this effect and cancel an address lookup.
        try {
            if (f.source != null) showMap(f, f.source) else showFocus(f)
        } finally {
            onFocusShown()
        }
    }

    // ---- Route planner: follows the roads in the picture of the map on screen (MapRoutes.kt) ----
    val planner = rememberSaveable(saver = RoutePlanner.saver) { RoutePlanner() }
    val roadColors = remember { RoadColors(context) }
    val pictures: PictureSource? = remember(source, minZ, maxZ, activePdf?.id, activeHub?.isVector) {
        when {
            activePdf != null -> PdfSource("pdf${activePdf.id}", activePdf.georef!!) { onOpenPdfMap(activePdf).getOrThrow() }
            source.startsWith("pdf") -> null
            activeHub?.isVector == true -> TileSource(source, minZ, maxZ, known = true) { z, x, y -> loadTile("roads:$source", z, x, y) }
            else -> TileSource(source, minZ, maxZ) { z, x, y -> loadTile(source, z, x, y) }
        }
    }
    var taught by remember(source) { mutableStateOf(roadColors.get(source)) }
    fun teach(colors: List<Int>) { roadColors.set(source, colors); taught = colors; planner.again() }
    RouteWorker(planner, pictures, taught)
    // A route saved offline gets its real id when it syncs; one deleted elsewhere is no longer saved.
    LaunchedEffect(routes) {
        val id = planner.savedId ?: return@LaunchedEffect
        if (routes.isEmpty() || routes.any { it.id == id }) return@LaunchedEffect
        val same = routes.firstOrNull { it.name == planner.name && it.id > 0 && id < 0 }
        planner.savedId = same?.id
        if (same == null) planner.dirty = true
    }
    val busy = focus != null || selected != null || pressed != null || planner.open
    OpenOnPosition(
        gps, home, source, busy, view = { Triple(mx, my, zoom) },
        covers = { l -> activeHub?.bounds == null || reaches(activeHub, l.latitude to l.longitude) },
        show = { lat, lon, z -> mx = lonToMx(lon); my = latToMy(lat); zoom = z }
    )
    OpenPdfOnPosition(
        page, askedAt, gps, home, busy,
        inside = { activePdf?.georef?.inside(it.first, it.second) == true }, centre = { pdfCenterOn(it.first, it.second) }
    )
    fun startPlanning() { sheets.routes = false; selected = null; pressed = null; pressedLabel = null; planner.open = true }
    /** From your position when it is known, else from home (unless that is where it goes), else it asks. */
    fun routeTo(lat: Double, lon: Double) {
        val from = gps?.let { GeoPos(it.latitude, it.longitude) }
            ?: home?.takeIf { kotlin.math.abs(it.first - lat) + kotlin.math.abs(it.second - lon) > 1e-5 }?.let { GeoPos(it.first, it.second) }
        planner.routeTo(GeoPos(lat, lon), from)
        selected = null; pressed = null; pressedLabel = null
    }
    /** A tap while planning: a stop (at a place, when one was tapped), or a road to learn the colour of. */
    fun planTap(at: GeoPos, place: MapMarker?) {
        when (planner.tool) {
            RouteTool.STOP -> planner.add(place?.let { GeoPos(it.lat, it.lon) } ?: at)
            RouteTool.COLOR -> scope.launch {
                try {
                    val pic = pictures?.picture(at, at) ?: return@launch
                    val c = PictureRouter.roadColorAt(pic.px, pic.w, pic.h, pic.toPx(at))
                    if (c == null) planner.problem = "No clear colour there. Zoom in and tap the middle of a road."
                    else { planner.problem = null; teach((taught + c).takeLast(8)) }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { planner.problem = (e as? RouteProblem)?.message ?: "Could not read the map there." }
            }
            RouteTool.DRAW -> {}
        }
    }
    fun showRoute(r: MapRoute) {
        val line = r.legs.flatMap { it.line }
        val lats = line.map { it.lat }; val lons = line.map { it.lon }
        val lat = (lats.min() + lats.max()) / 2; val lon = (lons.min() + lons.max()) / 2
        if (pdfMode) {
            if (activePdf?.georef?.inside(lat, lon) == true) pdfCenterOn(lat, lon) else onToast("That route is outside this map")
            return
        }
        turn.set(0f)
        val dx = lonToMx(lons.max()) - lonToMx(lons.min()); val dy = latToMy(lats.min()) - latToMy(lats.max())
        zoom = log2(minOf(size.width * 0.8 / 256 / dx.coerceAtLeast(1e-9), size.height * 0.45 / 256 / dy.coerceAtLeast(1e-9))).toFloat().coerceIn(2f, 16f)
        // Above the middle: the planner's buttons cover the bottom of the map.
        mx = lonToMx(lon); my = (latToMy(lats.min()) + latToMy(lats.max())) / 2 + size.height * 0.15 / (256 * 2.0.pow(zoom.toDouble()))
    }

    fun savePlace(p: MapPlace, name: String, kind: String, address: String, notes: String, lat: Double?, lon: Double?) {
        when {
            p.isHome -> if (lat != null && lon != null) onSetHome(lat, lon)
            p.key.startsWith("wp") -> waypoints.firstOrNull { "wp${it.id}" == p.key }?.let { w ->
                onSaveWaypoint(w.copy(name = name, kind = kind, address = address, notes = notes, lat = lat, lng = lon))
            }
            p.key.startsWith("mp") -> onSaveMeetingPoint(p.key.removePrefix("mp").toLong(), name, kind, address, notes, lat, lon)
        }
        selected = null
    }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        MapTopBar(sourceLabel(source), onBack, onPickMap = { sheets.maps = true })

        // Keep the map filling the view top to bottom: no empty band past the poles.
        LaunchedEffect(my, zoom, size, turn.angle) {
            val c = MapMath.clampMy(my, zoom, turn.cover(size).height)
            if (c != my) my = c
        }
        Box(modifier = Modifier.fillMaxSize().clipToBounds().background(Color(0xFFE5E7EB)).onSizeChanged { size = it }.testTag("map_view")) {
            if (pdfMode) Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(activePdf?.id) {
                        detectMapGestures(turn, scope) { centroid, pan, zoomChange, rotation ->
                            // The point under the fingers stays under them.
                            val from = turn.toMap(centroid, size)
                            pdfZoomBy(zoomChange, from)
                            if (rotation != 0f) turn.set(turn.angle + rotation)
                            page.offset += turn.toMap(centroid + pan, size) - from
                        }
                    }
                    .pointerInput(activePdf?.id, page.bitmap, pictures, taught) {
                        detectTapGestures(
                            onTap = { p ->
                                val g = activePdf?.georef
                                val hit = tapMarkers.filter { g?.inside(it.lat, it.lon) == true }
                                    .mapNotNull { m -> pdfToScreen(m.lat, m.lon)?.let { m to (it - p).getDistance() } }
                                    .minByOrNull { it.second }?.takeIf { it.second < 48f }?.first
                                if (planner.open) { pdfScreenToLatLon(p)?.let { planTap(GeoPos(it.first, it.second), hit) }; return@detectTapGestures }
                                selected = hit
                                pressed = null
                            },
                            onLongPress = { p -> if (!planner.open) pdfScreenToLatLon(p)?.let { pressed = it; selected = null } },
                            onDoubleTap = { p -> pdfZoomBy(2f, turn.toMap(p, size)) }
                        )
                    }
                    .routeGestures(planner, { pdfToScreen(it.lat, it.lon) }, { p -> pdfScreenToLatLon(p)?.let { GeoPos(it.first, it.second) } })
            ) {
                val b = page.bitmap ?: return@Canvas
                rotate(turn.angle) {
                    drawEnlarged(b, 0, 0, b.width, b.height, page.offset.x.toDouble(), page.offset.y.toDouble(), b.width.toDouble() * page.scale, b.height.toDouble() * page.scale, turn.angle)
                }
                val g = activePdf?.georef ?: return@Canvas
                drawPlaces(markers.filter { g.inside(it.lat, it.lon) }, selected, true) { lat, lon -> pdfToScreen(lat, lon) }
                drawRoute(planner) { pdfToScreen(it.lat, it.lon) }
                gps?.takeIf { g.inside(it.latitude, it.longitude) }?.let { fix -> pdfToScreen(fix.latitude, fix.longitude)?.let { drawGpsDot(it, null) } }
                pressed?.let { (lat, lon) -> pdfToScreen(lat, lon)?.let { drawPin(it) } }
            } else Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        detectMapGestures(turn, scope) { centroid, pan, zoomChange, rotation ->
                            val oldZoom = zoom
                            val newZoom = (oldZoom + log2(zoomChange)).coerceIn(1f, MapMath.VIEW_MAX_ZOOM)
                            val wOld = 256.0 * 2.0.pow(oldZoom.toDouble())
                            val wNew = 256.0 * 2.0.pow(newZoom.toDouble())
                            // The point that was under the fingers stays under them, wherever they moved to.
                            val from = turn.toMap(centroid, size) - size.middle()
                            if (rotation != 0f) turn.set(turn.angle + rotation)
                            val to = turn.toMap(centroid + pan, size) - size.middle()
                            mx = mx + from.x / wOld - to.x / wNew
                            my = MapMath.clampMy(my + from.y / wOld - to.y / wNew, newZoom, turn.cover(size).height)
                            mx = ((mx % 1.0) + 1.0) % 1.0
                            zoom = newZoom
                        }
                    }
                    .pointerInput(pictures, taught) {
                        detectTapGestures(
                            onTap = { p ->
                                val hit = tapMarkers.minByOrNull { (latLonToScreen(it.lat, it.lon) - p).getDistance() }
                                    ?.takeIf { (latLonToScreen(it.lat, it.lon) - p).getDistance() < 48f }
                                if (planner.open) { planTap(screenToLatLon(p).let { GeoPos(it.first, it.second) }, hit); return@detectTapGestures }
                                selected = hit
                                pressed = null
                            },
                            onLongPress = { p -> if (!planner.open) { pressed = screenToLatLon(p); pressedLabel = null; selected = null } },
                            onDoubleTap = { p ->
                                val target = screenToLatLon(p)
                                mx = lonToMx(target.second); my = latToMy(target.first); zoom = (zoom + 1f).coerceAtMost(MapMath.VIEW_MAX_ZOOM)
                            }
                        )
                    }
                    .routeGestures(planner, { latLonToScreen(it.lat, it.lon) }, { p -> screenToLatLon(p).let { GeoPos(it.first, it.second) } })
            ) {
                val n = worldTiles
                val cx = mx * n * 256
                val cy = my * n * 256
                val ts = 256.0 * scale
                rotate(turn.angle) {
                    for ((z, wx, ty) in visible) {
                        // x is wrapped into the world; draw it at the copy nearest the view centre.
                        var tx = wx.toDouble()
                        val centreTile = cx / 256
                        while (tx - centreTile > n / 2.0) tx -= n
                        while (centreTile - tx > n / 2.0) tx += n
                        val left = (tx * 256 - cx) * scale + this.size.width / 2
                        val top = (ty * 256 - cy) * scale + this.size.height / 2
                        val img = tiles["$source/$z/$wx/$ty"]
                        if (img != null) {
                            drawEnlarged(img, 0, 0, img.width, img.height, left, top, ts, ts, turn.angle)
                        } else {
                            // Show the closest coarser tile, magnified, while this one loads or when it is not on the phone.
                            for (d in 1..(z - minZ)) {
                                val (px, py) = MapMath.ancestor(wx, ty, d)
                                val parent = tiles["$source/${z - d}/$px/$py"] ?: continue
                                val (sx, sy, sw, sh) = MapMath.ancestorPart(wx, ty, d, parent.width, parent.height)
                                drawEnlarged(parent, sx, sy, sw, sh, left, top, ts, ts, turn.angle)
                                break
                            }
                        }
                    }
                }
                val metre = (256.0 * 2.0.pow(zoom.toDouble()) / 40075016.686)
                others.forEach { p ->
                    val r = ((p.acc ?: 0.0) * metre / kotlin.math.cos(p.lat * PI / 180)).toFloat()
                    if (r > 20f) latLonToScreen(p.lat, p.lon).let { c ->
                        drawCircle(personColor(p, now).copy(alpha = 0.15f), r, c)
                        drawCircle(personColor(p, now), r, c, style = Stroke(width = 2f))
                    }
                }
                drawPlaces(markers, selected, zoom >= 11f) { lat, lon -> latLonToScreen(lat, lon) }
                drawRoute(planner) { latLonToScreen(it.lat, it.lon) }
                gps?.let { g ->
                    val accPx = (g.accuracy / (40075016.686 * kotlin.math.cos(g.latitude * PI / 180) / (256.0 * 2.0.pow(zoom.toDouble())))).toFloat()
                    drawGpsDot(latLonToScreen(g.latitude, g.longitude), accPx)
                }
                pressed?.let { (lat, lon) -> drawPin(latLonToScreen(lat, lon)) }
            }

            if (pdfMode) {
                if (page.bitmap == null && page.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            } else (onlineMap?.attribution ?: activeHub?.attribution)?.let {
                // Credits can be long: one line, tap to read them all.
                var full by remember(source) { mutableStateOf(false) }
                Text(it.replace(Regex("<[^>]+>"), ""), style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF1F2937),
                    maxLines = if (full) 8 else 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.BottomStart).navigationBarsPadding().padding(4.dp).widthIn(max = if (full) Dp.Unspecified else 300.dp)
                        .background(Color.White.copy(alpha = 0.8f)).clickable { full = !full }.padding(horizontal = 4.dp))
            }
            // Below the notices, which take the width of a small screen.
            MapCompass(turn, Modifier.align(Alignment.TopStart).padding(start = 10.dp, top = 44.dp))
            // Short notices float over the map, so they take room only while they matter.
            Column(
                modifier = Modifier.align(Alignment.TopCenter).padding(8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val colors = MaterialTheme.colorScheme
                near.notice(source, isOnline, activeHub)?.let { MapNotice(it, colors.tertiaryContainer) }
                if (pdfMode) {
                    val g = gps
                    val error = page.error
                    if (error != null) MapNotice(error, colors.errorContainer)
                    else if (g != null && activePdf?.georef?.inside(g.latitude, g.longitude) == false) MapNotice("You are outside this map", colors.tertiaryContainer)
                }
                progress?.let { (d, t) -> if (d < t) MapNotice("Saving tiles $d / $t", colors.secondaryContainer) }
            }

            Column(
                modifier = Modifier.align(if (planner.open) Alignment.TopEnd else Alignment.CenterEnd).padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SmallFloatingActionButton(onClick = { sheets.places = true }, modifier = Modifier.testTag("map_places_button")) { Icon(Icons.Filled.Search, "Places and search") }
                SmallFloatingActionButton(onClick = { if (pdfMode) pdfZoomBy(1.5f) else zoom = (zoom + 1f).coerceAtMost(MapMath.VIEW_MAX_ZOOM) }) { Icon(Icons.Filled.Add, "Zoom in") }
                SmallFloatingActionButton(onClick = { if (pdfMode) pdfZoomBy(1 / 1.5f) else zoom = (zoom - 1f).coerceAtLeast(1f) }) { Icon(Icons.Filled.Remove, "Zoom out") }
                SmallFloatingActionButton(onClick = {
                    val g = gps
                    if (!hasLocationPermission) {
                        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                    } else if (g != null && pdfMode) {
                        if (activePdf?.georef?.inside(g.latitude, g.longitude) == true) pdfCenterOn(g.latitude, g.longitude)
                        else onToast("You are outside this map")
                    } else if (g != null) {
                        mx = lonToMx(g.longitude); my = latToMy(g.latitude); if (zoom < 14f) zoom = 15f
                    } else { centerOnFix = true; onToast("Waiting for a GPS fix…") }
                }) { Icon(Icons.Filled.MyLocation, "My location") }
                if (sharing.hub || sharing.radio || sharing.near) SmallFloatingActionButton(onClick = { sheets.people = true }, modifier = Modifier.testTag("map_people_button")) { Icon(Icons.Filled.People, "People") }
                if (home != null) SmallFloatingActionButton(onClick = {
                    if (pdfMode) {
                        if (activePdf?.georef?.inside(home.first, home.second) == true) pdfCenterOn(home.first, home.second)
                        else onToast("Home is outside this map")
                    } else { mx = lonToMx(home.second); my = latToMy(home.first); if (zoom < 12f) zoom = 13f }
                }) {
                    Icon(Icons.Filled.Home, "Home")
                }
                if (!planner.open) SmallFloatingActionButton(onClick = {
                    if (routes.isEmpty()) startPlanning() else sheets.routes = true
                }, modifier = Modifier.testTag("map_routes_button")) { Icon(Icons.Filled.Route, "Routes") }
                // Map files on the phone and PDFs are already offline: nothing to save.
                if (!planner.open && !pdfMode && activeHub?.local != true) SmallFloatingActionButton(onClick = {
                    if (!isOnline && near.phones.isEmpty()) { onToast("Connect to the internet or your Hub to save map tiles"); return@SmallFloatingActionButton }
                    val last = activeHub?.tileZoom ?: maxZ // past it, a vector map is drawn from the same tiles
                    val box = turn.cover(size)
                    sheets.saveArea = SaveArea(mx, my, zoom, box.width, box.height, minOf(tileZ, last), minZ, last)
                }) { Icon(Icons.Filled.Download, "Save this area offline") }
            }

            if (planner.open) RoutePanel(
                planner = planner, imperial = imperial, teachable = pictures?.known == false, colors = taught, onForgetColor = { i -> teach(taught.filterIndexed { k, _ -> k != i }) },
                gps = gps?.let { GeoPos(it.latitude, it.longitude) }, home = home?.let { GeoPos(it.first, it.second) },
                onSave = onSaveRoute, onToast = onToast, modifier = Modifier.align(Alignment.BottomCenter)
            )
            if (choosing && !planner.open && selected == null && pressed == null) Surface(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp).testTag("map_choosing"), shape = RoundedCornerShape(14.dp), tonalElevation = 4.dp, shadowElevation = 6.dp) {
                Text("Tap a place, or hold your finger on any spot of the map. Then tap Send in Messages.", Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
            }
            val info = if (planner.open) null else selected?.let { Triple(it.label, it.sub, it.lat to it.lon) }
                ?: pressed?.let { Triple("Dropped pin", pressedLabel ?: "Long-press anywhere to drop a pin", it) }
            info?.let { (title, sub, ll) ->
                Surface(
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp),
                    shape = RoundedCornerShape(14.dp),
                    tonalElevation = 4.dp,
                    shadowElevation = 6.dp
                ) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // Another place starts without the selection made on the last one.
                        key(selected?.person?.id ?: ll) {
                            SelectableColumn(Modifier.fillMaxWidth(), spacing = 4.dp) {
                                // Full-width lines: a long press beside the text selects it too, not only one on its letters.
                                val line = Modifier.fillMaxWidth()
                                Text(title, style = MaterialTheme.typography.titleMedium, modifier = line)
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = line)
                                gps?.takeIf { selected?.person != null }?.let { g ->
                                    val (km, brg) = ReadyCalc.distanceBearing(g.latitude, g.longitude, ll.first, ll.second)
                                    Text("${distance(km * 1000, imperial)} from you · bearing ${brg.roundToInt()}° true", style = MaterialTheme.typography.bodyMedium, modifier = line)
                                }
                                val position = formatLatLon(ll.first, ll.second)
                                Text(position, style = MaterialTheme.typography.bodyMedium, modifier = line.copyOnLongPress(position))
                                runCatching { ReadyCalc.toMgrs(ll.first, ll.second) }.getOrNull()?.let { Text("MGRS $it", style = MaterialTheme.typography.bodyMedium, modifier = line.copyOnLongPress(it)) }
                                if (home != null && selected?.key != "home") {
                                    val (km, brg) = ReadyCalc.distanceBearing(home.first, home.second, ll.first, ll.second)
                                    val mag = planSettings.magneticDeclination?.let { d -> String.format(Locale.US, " · %.0f° magnetic", ReadyCalc.magneticFromTrue(brg, d)) } ?: ""
                                    Text(String.format(Locale.US, "%.2f km from home · bearing %.0f° true", km, brg) + mag, style = MaterialTheme.typography.bodySmall, modifier = line)
                                }
                            }
                        }
                        if (pressed != null && selected == null) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { sheets.adding = "waypoint" }) { Text("Waypoint") }
                                OutlinedButton(onClick = { sheets.adding = "meeting" }) { Text("Meeting pt") }
                                OutlinedButton(onClick = { onSetHome(ll.first, ll.second); pressed = null; pressedLabel = null }) { Text("Set home") }
                            }
                        }
                        val place = selected?.let { m -> places.firstOrNull { it.key == m.key } }
                        // Where somebody is, is theirs to send.
                        if (onSend != null && selected?.person == null) Button(
                            { onSend(SharedPlace(ll.first, ll.second, selected?.label ?: pressedLabel?.takeIf { it != GPS_POSITION && it != ENTERED_POSITION }.orEmpty())) }, Modifier.testTag("map_send")
                        ) { Text("Send in Messages") }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (place != null) {
                                OutlinedButton(onClick = { sheets.editing = place }) { Text(if (place.isHome) "Move" else "Edit") }
                                if (!place.isHome) OutlinedButton(onClick = { sheets.delete = place }) { Text("Delete") }
                            }
                            OutlinedButton(onClick = { routeTo(ll.first, ll.second) }) { Text("Route to here") }
                            TextButton(onClick = { selected = null; pressed = null; pressedLabel = null }) { Text("Close") }
                        }
                    }
                }
            }
        }
    }

    if (sheets.people) PeopleSheet(
        others = others, mine = people.firstOrNull { it.id == sharing.saved.deviceId }, sharing = sharing, now = now, imperial = imperial,
        from = gps?.let { it.latitude to it.longitude },
        onAllowed = { hasLocationPermission = true },
        onShow = { p -> sheets.people = false; if (goTo(p.lat, p.lon)) { selected = markers.firstOrNull { it.key == "who${p.id}" }; pressed = null; pressedLabel = null } },
        onDismiss = { sheets.people = false }
    )

    if (sheets.routes) RoutesSheet(
        routes = routes, imperial = imperial, onPlan = { startPlanning() },
        onOpen = { r -> if (planner.load(r)) { startPlanning(); r.route?.let { showRoute(it) } } else onToast("This route has no line saved") },
        onEdit = onEditRoute, onDelete = onDeleteRoute, onDismiss = { sheets.routes = false }
    )

    if (sheets.maps) {
        val choices = buildList {
            OnlineMaps.ALL.forEach { m ->
                add(MapChoice(
                    m.key, m.name, "${m.by} · ${m.about}${near.about(m.key, hubTiles[m.key])}",
                    onSelect = { source = m.key; sourcePicked = true; sheets.maps = false },
                    onCopy = if (near.elsewhere(m.key, hubTiles[m.key]) != null && progress?.let { (d, t) -> d < t } != true) ({ sheets.maps = false; sheets.copy = m.key }) else null
                ))
            }
            tileMaps.forEach { m ->
                val zooms = "zoom ${m.minZoom}–${m.tileZoom}"
                add(MapChoice(
                    m.sourceKey, m.name,
                    if (m.near != null) "On a phone nearby · $zooms · copy it to use it anywhere" else if (m.library) "From the Library · on this phone · works offline" else if (m.local) "On this phone · ${if (m.isVector) "VECTOR" else m.format.uppercase()} · $zooms · works offline" else if (m.libraryId != null) "From the Hub's library · $zooms" else "From the Hub · $zooms",
                    onSelect = {
                        source = m.sourceKey
                        sourcePicked = true
                        sheets.maps = false
                        // Jump to the map's area unless the view is already on it.
                        val c = MapMath.mxToLon(mx) to MapMath.myToLat(my)
                        val onIt = m.bounds?.let { b -> c.first in b[0]..b[2] && c.second in b[1]..b[3] } ?: (home != null)
                        if (!onIt) fit(m)
                    },
                    canBeDefault = m.near == null,
                    onRemove = if (m.local && !m.library && m.near == null) ({ sheets.remove = m }) else null,
                    onCopy = m.near?.let { print -> { sheets.maps = false; near.save(print) } }
                ))
            }
            pdfMaps.forEach { m ->
                add(MapChoice(
                    "pdf${m.id}", m.name,
                    if (m.georef != null) "GeoPDF · shows your places and GPS position" else "PDF · opens in the page viewer",
                    canBeDefault = m.georef != null,
                    onSelect = {
                        sheets.maps = false
                        if (m.georef != null) {
                            source = "pdf${m.id}"
                            sourcePicked = true
                        } else scope.launch {
                            // Not georeferenced: nothing can be placed on it, so it opens in the page viewer.
                            onOpenPdfMap(m).onSuccess { sheets.pdf = m.name to it }.onFailure { onToast(it.message ?: "Could not open the map") }
                        }
                    }
                ))
            }
        }
        MapPickerSheet(
            maps = choices,
            selectedKey = source,
            defaultKey = defaultSource,
            hasOwnDefault = defaultMapPref.isNotBlank(),
            savedSize = cacheBytes?.let { sizeLabel(it) },
            canClear = (cacheBytes ?: 0L) > 0L,
            onSetDefault = { key ->
                sourcePicked = true // the new default is for next time: keep showing the current map
                onSetDefaultMap(key, sourceLabel(key))
            },
            onUseHubDefault = { sourcePicked = true; onSetDefaultMap("", "") },
            onAddFile = { sheets.maps = false; pickMapFile.launch(arrayOf("*/*")) },
            onClearSaved = { sheets.clear = true },
            onDismiss = { sheets.maps = false }
        )
    }

    sheets.adding?.let { what ->
        val at = pressed
        if (at != null) AddPlaceDialog(
            what, at, pressedLabel, pressedName,
            onAdd = { name, kind, address ->
                if (what == "waypoint") onAddWaypoint(name, kind, address, at.first, at.second) else onAddMeetingPoint(name, kind, address, at.first, at.second)
                sheets.adding = null
                pressed = null
                pressedLabel = null
            },
            onDismiss = { sheets.adding = null }
        ) else sheets.adding = null
    }

    sheets.saveArea?.let { area ->
        SaveAreaDialog(
            area, source, onlineMap, isTileCached, hubHasTile,
            onSave = { list ->
                progress = 0 to list.size
                onDownloadArea(source, list) { d, t -> progress = d to t }
                sheets.saveArea = null
            },
            onDismiss = { sheets.saveArea = null }
        )
    }

    sheets.copy?.let { key ->
        // What is offered may change or go while the question is open.
        val there = remember(key) { near.elsewhere(key, hubTiles[key]) }
        ConfirmDialog(
            title = "Copy \"${sourceLabel(key)}\" from ${there?.where}?",
            text = "Copies all the areas of this map that are saved there and are not on this phone yet: about ${sizeLabel(there?.bytes ?: 0L)}. They then work without internet and without the Hub. Keep the app open until it is done.",
            button = "Copy",
            onDismiss = { sheets.copy = null }
        ) {
            sheets.copy = null
            progress = 0 to (there?.tiles ?: 1)
            onCopyHubTiles(key) { d, t ->
                progress = d to t
                if (d >= t) { missing.clear(); cacheVersion++ }
            }
        }
    }

    if (sheets.clear) {
        ConfirmDialog(
            title = "Clear saved map tiles?",
            text = "Deletes the ${cacheBytes?.let { sizeLabel(it) } ?: ""} of online and Hub map tiles saved on this phone, from browsing and from saved areas. They download again when you view the map online. Map files you added, PDF maps and your places are kept.",
            button = "Clear",
            onDismiss = { sheets.clear = false }
        ) {
            sheets.clear = false
            scope.launch {
                onClearTileCache()
                missing.clear()
                cacheVersion++
            }
        }
    }

    sheets.remove?.let { m ->
        ConfirmDialog(
            title = "Remove \"${m.name}\"?",
            text = "The map file is deleted from this phone. Your waypoints and meeting points are kept.",
            button = "Remove",
            onDismiss = { sheets.remove = null }
        ) {
            if (source == m.sourceKey) source = "osm"
            onDeleteLocalMap(m.id)
            sheets.remove = null
        }
    }

    val gpsPos = gps?.let { it.latitude to it.longitude }
    if (sheets.places) {
        MapPlacesSheet(
            places = places,
            from = gpsPos ?: home,
            fromLabel = if (gpsPos != null) "from you" else "from home",
            gps = gpsPos,
            isOnline = isOnline,
            geocode = geocode,
            onGoTo = { p ->
                if (goTo(p.lat!!, p.lon!!)) {
                    selected = markers.firstOrNull { it.key == p.key }; pressed = null; pressedLabel = null; sheets.places = false
                }
            },
            onEdit = { p -> sheets.editing = p },
            onDropPin = { lat, lon, label ->
                if (goTo(lat, lon)) { pressed = lat to lon; pressedLabel = label; selected = null; sheets.places = false }
            },
            onSetLocation = { p, lat, lon ->
                savePlace(p, p.name, p.kind, p.address, p.notes, lat, lon)
                goTo(lat, lon)
                sheets.places = false
            },
            onDismiss = { sheets.places = false }
        )
    }

    sheets.editing?.let { p ->
        val kinds = when {
            p.key.startsWith("wp") -> MAP_WAYPOINT_KINDS
            p.key.startsWith("mp") -> com.example.data.model.ReadyChoices.current.values("meeting_point_kind").map { it to (MEETING_KIND_GLYPH[it] ?: "") }
            else -> emptyList()
        }
        MapPlaceEditDialog(
            place = p,
            kinds = kinds,
            gps = gpsPos,
            isOnline = isOnline,
            geocode = geocode,
            onSave = { name, kind, address, notes, lat, lon ->
                savePlace(p, name, kind, address, notes, lat, lon)
                sheets.editing = null
                if (lat != null && lon != null && !sheets.places) goTo(lat, lon)
            },
            onDelete = if (p.isHome) null else ({ sheets.delete = p; sheets.editing = null }),
            onDismiss = { sheets.editing = null }
        )
    }

    sheets.delete?.let { p ->
        ConfirmDialog(
            title = "Delete \"${p.name}\"?",
            text = "The ${p.kindLabel.lowercase()} is removed from your plan, on this phone and on the Hub when it syncs.",
            button = "Delete",
            onDismiss = { sheets.delete = null }
        ) {
            val id = p.key.drop(2).toLong()
            if (p.key.startsWith("wp")) onDeleteWaypoint(id) else onDeleteMeetingPoint(id)
            if (selected?.key == p.key) selected = null
            sheets.delete = null
        }
    }

    sheets.pdf?.let { (title, file) ->
        HubFileViewerDialog(title = title, file = file, initialPage = 1, onDismiss = { sheets.pdf = null })
    }
}

/** A new waypoint or meeting point ([what]) at a dropped pin. */
@Composable
private fun AddPlaceDialog(
    what: String, at: Pair<Double, Double>, pressedLabel: String?, pressedName: String?,
    onAdd: (name: String, kind: String, address: String) -> Unit, onDismiss: () -> Unit
) {
    val given = pressedLabel?.takeIf { it == pressedName }
    var name by remember(what) { mutableStateOf(given.orEmpty()) }
    var address by remember(what) { mutableStateOf(pressedLabel?.takeIf { given == null && it != GPS_POSITION && it != ENTERED_POSITION } ?: "") }
    val kinds = if (what == "waypoint") MAP_WAYPOINT_KINDS.map { it.first } else com.example.data.model.ReadyChoices.current.values("meeting_point_kind")
    var kind by remember(what) { mutableStateOf(if (what == "waypoint") "other" else kinds.firstOrNull { it == "neighborhood" } ?: kinds.first()) }
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text(if (what == "waypoint") "New waypoint" else "New meeting point") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address (optional)") }, modifier = Modifier.fillMaxWidth())
                SelectableColumn {
                    val position = formatLatLon(at.first, at.second)
                    Text(position, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.copyOnLongPress(position))
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(kinds) { k ->
                        val glyph = if (what == "waypoint") MAP_WAYPOINT_KINDS.toMap()[k] else MEETING_KIND_GLYPH[k]
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text("${glyph ?: ""} $k".trim()) })
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = name.isNotBlank(), onClick = { onAdd(name, kind, address) }) { Text("Add") }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } }
    )
}

/** Which zoom levels of the area on screen to save, and how many tiles that is. */
@Composable
private fun SaveAreaDialog(
    area: SaveArea, src: String, onlineMap: OnlineMap?,
    isTileCached: (source: String, z: Int, x: Int, y: Int) -> Boolean, hubHasTile: (source: String, z: Int, x: Int, y: Int) -> Boolean,
    onSave: (List<Triple<Int, Int, Int>>) -> Unit, onDismiss: () -> Unit
) {
    val cap = OnlineMaps.AREA_TILE_LIMIT
    fun countFor(lo: Int, hi: Int) = (lo..hi).sumOf { z -> MapMath.tileCount(area.mx, area.my, area.zoom, area.width, area.height, z) }
    // Start at this zoom plus up to 2 (online maps) or 4 (Hub) closer levels, as many as fit under the cap.
    var range by remember(area) {
        val lo = area.tileZ
        var hi = minOf(area.maxZ, lo + if (onlineMap != null) 2 else 4)
        while (hi > lo && countFor(lo, hi) > cap) hi--
        mutableStateOf(lo.toFloat()..hi.toFloat())
    }
    val lo = range.start.roundToInt()
    val hi = range.endInclusive.roundToInt()
    val total = countFor(lo, hi)
    // Tiles already on the phone (browsed or saved before) are not downloaded again and don't count toward
    // the limit: list the range's tiles and keep the new ones. Ranges far over the limit are not listed.
    var newTiles by remember(area) { mutableStateOf<List<Triple<Int, Int, Int>>?>(null) }
    var checking by remember(area) { mutableStateOf(true) }
    LaunchedEffect(area, lo, hi) {
        checking = true
        delay(150) // the slider is still moving
        newTiles = if (total > 50_000) null else withContext(Dispatchers.IO) {
            (lo..hi).flatMap { z ->
                MapMath.visibleTiles(area.mx, area.my, z, 2.0.pow((area.zoom - z).toDouble()).toFloat(), area.width, area.height)
            }.distinct().filter { (z, x, y) -> !isTileCached(src, z, x, y) }
        }
        checking = false
    }
    val count = newTiles?.size?.toLong() ?: total
    val saved = if (newTiles != null) total - count else 0L
    // What the Hub has does not come from the map's service, so it doesn't count toward the limit either.
    val fromHub = remember(newTiles) { newTiles?.count { (z, x, y) -> hubHasTile(src, z, x, y) }?.toLong() ?: 0L }
    val tooMany = count - fromHub > cap
    AlertDialog(
        onDismissRequest = { onDismiss() },
        title = { Text("Save this area offline") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Saves the area on screen. Pick the zoom levels: lower levels cover a big area with little detail, higher levels add detail but many more tiles.", style = MaterialTheme.typography.bodySmall)
                Text("Zoom $lo – $hi", style = MaterialTheme.typography.titleMedium)
                RangeSlider(
                    value = range,
                    onValueChange = { range = it },
                    valueRange = area.minZ.toFloat()..area.maxZ.toFloat(),
                    steps = (area.maxZ - area.minZ - 1).coerceAtLeast(0)
                )
                Text(zoomDetail(lo, hi), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    when {
                        checking && newTiles == null -> String.format(Locale.US, "%,d tiles · checking what is already saved…", total)
                        count == 0L -> "Everything in this range is already saved on the phone."
                        else -> String.format(Locale.US, "%,d tiles to download · about %s", count, sizeLabel(count * (onlineMap?.tileBytes ?: 30_000L))) +
                            (if (fromHub > 0) String.format(Locale.US, "\n%,d of them from the Hub", fromHub) else "") +
                            (if (saved > 0) String.format(Locale.US, "\n%,d already saved", saved) else "")
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (tooMany) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
                if (tooMany) Text(
                    "More than the ${String.format(Locale.US, "%,d", cap)} tiles allowed at once${if (onlineMap != null) " (the map services do not allow bulk downloads)" else ""}. Lower the top zoom, or zoom in on the map to save a smaller area.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        },
        confirmButton = {
            Button(enabled = !checking && !tooMany && count > 0, onClick = {
                val list = newTiles ?: return@Button
                onSave(list)
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { onDismiss() }) { Text("Cancel") } }
    )
}

/** Asks before something that takes long or cannot be undone. */
@Composable
private fun ConfirmDialog(title: String, text: String, button: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = onConfirm) { Text(button) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** Places (home, meeting points, waypoints) as round badges; names shown when `labels` or when selected. */
/** How far a map PDF can be zoomed in: screen pixels for one pixel of its picture. */
private const val PDF_MAX_SCALE = 64f

/**
 * Draws a part of a picture over a rectangle of the screen, however far past the view that reaches. While the map is
 * turned by `degrees` (the caller turns the drawing), more of it is in view than what is upright.
 */
private fun DrawScope.drawEnlarged(img: ImageBitmap, sx: Int, sy: Int, sw: Int, sh: Int, left: Double, top: Double, width: Double, height: Double, degrees: Float) {
    val w = size.width.toInt() + 1
    val h = size.height.toInt() + 1
    val box = MapMath.turnedSize(w, h, degrees)
    val mx = ((box.width - w) / 2).coerceAtLeast(0) + if (degrees == 0f) 0 else 1
    val my = ((box.height - h) / 2).coerceAtLeast(0) + if (degrees == 0f) 0 else 1
    val x = MapMath.cropAxis(sx, sw, left + mx, width, w + 2 * mx) ?: return
    val y = MapMath.cropAxis(sy, sh, top + my, height, h + 2 * my) ?: return
    // Turned edges are smoothed: a pixel more, under the next tile, leaves no line between two tiles.
    val more = if (degrees == 0f) 0 else 1
    drawImage(img, srcOffset = IntOffset(x[0], y[0]), srcSize = IntSize(x[1], y[1]), dstOffset = IntOffset(x[2] - mx, y[2] - my), dstSize = IntSize(x[3] + more, y[3] + more))
}

private fun DrawScope.drawPlaces(markers: List<MapMarker>, selected: MapMarker?, labels: Boolean, toScreen: (Double, Double) -> Offset?) {
    val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 30f
        color = android.graphics.Color.BLACK
        setShadowLayer(4f, 0f, 0f, android.graphics.Color.WHITE)
    }
    val glyphPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 34f
        textAlign = android.graphics.Paint.Align.CENTER
    }
    val initialsPaint = android.graphics.Paint(glyphPaint).apply { textSize = 24f; color = android.graphics.Color.WHITE; isFakeBoldText = true }
    markers.forEach { m ->
        val p = toScreen(m.lat, m.lon) ?: return@forEach
        if (p.x < -50 || p.y < -50 || p.x > size.width + 50 || p.y > size.height + 50) return@forEach
        if (m.person != null) {
            drawCircle(Color.White, radius = 27f, center = p)
            drawCircle(m.color, radius = 23f, center = p)
            drawContext.canvas.nativeCanvas.drawText(m.glyph, p.x, p.y + 9f, initialsPaint)
            drawContext.canvas.nativeCanvas.drawText(m.label, p.x + 34f, p.y + 10f, labelPaint)
            return@forEach
        }
        drawCircle(Color.White, radius = 24f, center = p)
        drawCircle(m.color, radius = 24f, center = p, style = Stroke(width = 5f))
        drawContext.canvas.nativeCanvas.drawText(m.glyph, p.x, p.y + 12f, glyphPaint)
        if (labels || m == selected) drawContext.canvas.nativeCanvas.drawText(m.label, p.x + 30f, p.y + 10f, labelPaint)
    }
}

/** Your GPS position, with its accuracy circle when known (in screen px). */
private fun DrawScope.drawGpsDot(p: Offset, accuracyPx: Float?) {
    if (accuracyPx != null && accuracyPx > 12f) drawCircle(Color(0x332563EB), radius = accuracyPx, center = p)
    drawCircle(Color.White, radius = 14f, center = p)
    drawCircle(Color(0xFF2563EB), radius = 10f, center = p)
}

/** A dropped pin. */
private fun DrawScope.drawPin(p: Offset) {
    drawCircle(Color(0xFFDC2626), radius = 10f, center = p)
    drawCircle(Color.White, radius = 10f, center = p, style = Stroke(width = 3f))
}

/**
 * Draws page 1 of a PDF on white, at most 3072 px on its long side (enough to read a topo map when zoomed,
 * small enough for phone memory). Returns the bitmap and the page size in points.
 */
private fun renderPdfPage(file: File): Triple<android.graphics.Bitmap, Float, Float> {
    android.os.ParcelFileDescriptor.open(file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        android.graphics.pdf.PdfRenderer(fd).use { r ->
            require(r.pageCount > 0) { "The map PDF has no pages" }
            r.openPage(0).use { page ->
                val w = page.width.toFloat()
                val h = page.height.toFloat()
                val k = 3072f / maxOf(w, h)
                val bmp = android.graphics.Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return Triple(bmp, w, h)
            }
        }
    }
}

/** The map view at the moment the user asked to save it offline. */
private data class SaveArea(
    val mx: Double, val my: Double, val zoom: Float, val width: Int, val height: Int,
    val tileZ: Int, val minZ: Int, val maxZ: Int
)

/** What a range of zoom levels shows, in plain words. */
private fun zoomDetail(lo: Int, hi: Int): String {
    fun d(z: Int) = when {
        z <= 5 -> "countries"
        z <= 8 -> "regions and highways"
        z <= 11 -> "towns and main roads"
        z <= 13 -> "all roads and villages"
        z <= 15 -> "streets, trails and rivers"
        z <= 17 -> "paths and buildings"
        else -> "house numbers"
    }
    return if (d(lo) == d(hi)) "Shows ${d(hi)}." else "From ${d(lo)} down to ${d(hi)}."
}

@Composable
private fun MapNotice(text: String, color: Color) {
    Surface(color = color, shape = RoundedCornerShape(8.dp)) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

internal fun sizeLabel(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.1f GB", bytes / 1e9)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.0f MB", bytes / 1e6)
    else -> String.format(Locale.US, "%.0f KB", bytes / 1e3)
}
