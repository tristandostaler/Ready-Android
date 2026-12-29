package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.example.data.model.ReadyPlanSettings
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
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}
            )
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
}
