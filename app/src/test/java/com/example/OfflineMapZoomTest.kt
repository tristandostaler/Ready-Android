package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.SharedPlace
import com.example.ui.screens.MapFocus
import com.example.ui.screens.MapMath
import com.example.ui.screens.OfflineMapScreen
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.math.floor

/** Offline with only a zoomed-out tile saved, the map can still be zoomed in: that tile is enlarged. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapZoomTest {
    @get:Rule
    val compose = createComposeRule()

    private val lat = 45.5017
    private val lon = -73.5673
    private val red = 0xFFFF0000.toInt()
    private val tile = ByteArrayOutputStream().also {
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { eraseColor(red) }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    private lateinit var view: View

    @Composable
    private fun Screen(read: (Int, Int, Int) -> ByteArray?, focus: MapFocus? = null, choosing: Boolean = false, onSend: ((SharedPlace) -> Unit)? = null) {
        OfflineMapScreen(
            planSettings = ReadyPlanSettings(homeLat = lat, homeLon = lon), // opens on home at zoom 13
            meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = emptyList(),
            onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
            isTileCached = { _, z, x, y -> read(z, x, y) != null },
            loadSavedTile = { _, z, x, y -> read(z, x, y) },
            loadTile = { _, z, x, y -> read(z, x, y) },
            tileCacheSize = { 0L }, onClearTileCache = {},
            isOnline = false, onBack = {}, onRefreshHubMaps = {},
            onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
            onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
            onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
            onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
            geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {},
            focus = focus, choosing = choosing, onSend = onSend
        )
    }

    /** A place that somebody sent can be passed on or kept, by its name. */
    @Test
    fun sendsAPlaceInMessages() {
        val sent = mutableListOf<SharedPlace>()
        val focus = mutableStateOf<MapFocus?>(null)
        compose.setContent { view = LocalView.current; Screen({ _, _, _ -> null }, focus.value, choosing = true) { sent += it } }
        compose.onNodeWithTag("map_choosing").assertExists()
        focus.value = MapFocus(label = "ABCD", lat = lat, lon = lon, named = true)
        compose.waitUntil(5000) { compose.onAllNodesWithTag("map_send").fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle(); saveScreen(compose, "map_send")
        compose.onNodeWithTag("map_send").performClick()
        assertEquals(listOf(SharedPlace(lat, lon, "ABCD")), sent)
    }

    /** The colour of the map away from its markers and buttons. */
    private fun mapColor(): Int {
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(b)) }
        return b.getPixel(b.width / 6, b.height * 7 / 10)
    }

    @Test
    fun zoomsPastTheSavedTiles() {
        val n = 1 shl 5
        val saved = Triple(5, floor(MapMath.lonToMx(lon) * n).toInt(), floor(MapMath.latToMy(lat) * n).toInt())
        fun read(z: Int, x: Int, y: Int) = tile.takeIf { Triple(z, x, y) == saved }
        compose.setContent {
            view = LocalView.current
            Screen(::read)
        }
        compose.waitUntil(20_000) { mapColor() == red }
        repeat(7) { compose.onNodeWithContentDescription("Zoom in").performClick() }
        compose.waitForIdle()
        compose.waitUntil(20_000) { mapColor() == red }
        assertEquals(red, mapColor())
        // As far as the map goes, past the closest zoom it has.
        repeat(MapMath.VIEW_MAX_ZOOM.toInt() - 20 + 2) { compose.onNodeWithContentDescription("Zoom in").performClick() }
        compose.waitForIdle()
        compose.waitUntil(20_000) { mapColor() == red }
    }

    /** Whether a colour is drawn around a point of the view (0..1), where an arrow or a label may cover some of it. */
    private fun shows(color: Int, x: Float, y: Float): Boolean {
        val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        compose.runOnUiThread { view.draw(Canvas(b)) }
        val cx = (b.width * x).toInt(); val cy = (b.height * y).toInt()
        return (-12..12).count { b.getPixel(cx + it, cy) == color } > 12
    }

    /** Two fingers on opposite sides of (cx, cy), turned around it by `degrees`. */
    private fun twist(degrees: Float, cx: Float, cy: Float, steps: Int = 60) = compose.onRoot().performTouchInput {
        val r = 100f
        fun at(i: Int, a: Double) = Offset(cx + (if (i == 0) r else -r) * kotlin.math.cos(a).toFloat(), cy + (if (i == 0) r else -r) * kotlin.math.sin(a).toFloat())
        down(0, at(0, 0.0)); down(1, at(1, 0.0))
        for (k in 1..steps) {
            val a = Math.toRadians(degrees.toDouble() * k / steps)
            updatePointerTo(0, at(0, a)); updatePointerTo(1, at(1, a)); move()
        }
        up(0); up(1)
    }

    @Test
    fun turnsWithTwoFingersAndBackToNorth() {
        val homeX = floor(MapMath.lonToMx(lon) * (1 shl 13)).toInt()
        fun png(color: Int) = ByteArrayOutputStream().also { out ->
            Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply {
                eraseColor(color)
                // An arrow to north in every tile, to look at in the saved pictures.
                Canvas(this).drawLines(floatArrayOf(128f, 200f, 128f, 60f, 128f, 60f, 100f, 100f, 128f, 60f, 156f, 100f), android.graphics.Paint().apply { strokeWidth = 6f; this.color = 0xFFFFFFFF.toInt() })
            }.compress(Bitmap.CompressFormat.PNG, 100, out)
        }.toByteArray()
        val blue = 0xFF0000FF.toInt()
        val west = png(red); val east = png(blue)
        compose.setContent { view = LocalView.current; Screen({ z, x, _ -> if (z != 13) null else if (x <= homeX) west else east }) }
        // Home is just west of where the colour changes.
        val upright = { shows(red, 0.25f, 0.25f) && shows(red, 0.25f, 0.8f) && shows(blue, 0.7f, 0.25f) && shows(blue, 0.7f, 0.8f) }
        compose.waitUntil(20_000) { upright() }
        compose.onNodeWithTag("map_compass").assertDoesNotExist()

        // A pinch that turns a little is only a pinch.
        twist(10f, view.width / 2f, view.height / 2f, steps = 20)
        compose.waitForIdle()
        compose.onNodeWithTag("map_compass").assertDoesNotExist()

        // Turned clockwise, the west is at the top and the east at the bottom.
        twist(100f, view.width / 2f, view.height / 2f)
        compose.onNodeWithTag("map_compass").assertExists()
        compose.waitForIdle(); saveScreen(compose, "map_turned")
        compose.waitUntil(20_000) { shows(red, 0.25f, 0.35f) && shows(red, 0.7f, 0.35f) && shows(blue, 0.25f, 0.7f) && shows(blue, 0.7f, 0.7f) }

        compose.onNodeWithTag("map_compass").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_compass").assertDoesNotExist()
        compose.waitUntil(20_000) { upright() }
        saveScreen(compose, "map_north")
    }

    /** The place under the fingers stays there while the map turns: a tap afterwards still finds it. */
    @Test
    fun tapsFindPlacesOnATurnedMap() {
        compose.setContent { view = LocalView.current; Screen({ _, _, _ -> null }) }
        compose.waitForIdle()
        val top = compose.onNodeWithTag("map_view").fetchSemanticsNode().boundsInRoot
        // Home is in the middle; turn around a point beside it, then it is found where the turn put it.
        val c = Offset(top.center.x, top.center.y + 60f)
        twist(100f, c.x, c.y)
        compose.waitForIdle()
        // 25 dp of the turn (about 15 degrees with these fingers) go by before the map starts to turn.
        val p = c + MapMath.turned(top.center - c, 85f)
        compose.onRoot().performTouchInput { down(p); up() }
        compose.waitUntil(5000) { compose.mainClock.advanceTimeBy(500); compose.onAllNodesWithText("Home location").fetchSemanticsNodes().isNotEmpty() }
    }
}
