package com.example

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.view.View
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import com.example.data.local.OnlineMaps
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.overlayTile
import com.example.data.repository.FieldsteadRepository.HubMap
import com.example.ui.screens.MapFocus
import com.example.ui.screens.OfflineMapScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap

/** The online maps to choose from: their tiles, and what shows where one has no picture. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OnlineMapsTest {
    @get:Rule
    val compose = createComposeRule()

    private val red = 0xFFFF0000.toInt()
    private fun png(draw: Canvas.() -> Unit) = ByteArrayOutputStream().also {
        Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888).apply { Canvas(this).draw() }.compress(Bitmap.CompressFormat.PNG, 100, it)
    }.toByteArray()

    @Test
    fun addressesAndHubNames() {
        assertEquals(listOf("osm", "opentopo", "esri-dark", "esri-satellite"), OnlineMaps.ALL.map { it.key })
        assertEquals("https://tile.openstreetmap.org/13/2421/2930.png", OnlineMaps.STREET.tileUrl(13, 2421, 2930))
        assertEquals("https://a.tile.opentopomap.org/13/2421/2930.png", OnlineMaps.byKey("opentopo")!!.tileUrl(13, 2421, 2930))
        // Esri puts the row before the column.
        assertTrue(OnlineMaps.byKey("esri-satellite")!!.tileUrl(13, 2421, 2930).endsWith("/World_Imagery/MapServer/tile/13/2930/2421?blankTile=false"))
        assertTrue(OnlineMaps.byKey("esri-dark")!!.labelsUrl(13, 2421, 2930)!!.contains("Reference/MapServer/tile/13/2930/2421"))
        assertEquals("osm", OnlineMaps.byHubKey("online")?.key)
        assertNull(OnlineMaps.byHubKey("3"))
        // Their folders are ones the phone data export takes along.
        OnlineMaps.ALL.forEach { assertTrue(it.key.matches(Regex("[A-Za-z0-9-]+"))) }
    }

    @Test
    fun namesAreDrawnOverTheTile() {
        val out = overlayTile(png { drawColor(0xFF202020.toInt()) }, png { clipRect(0, 0, 128, 256); drawColor(-1) })!!
        val b = BitmapFactory.decodeByteArray(out, 0, out.size)
        assertTrue(b.getPixel(40, 128) and 0xFF > 240)
        assertTrue(b.getPixel(200, 128) and 0xFF < 50)
        assertNull(overlayTile("not a picture".toByteArray(), png { }))
    }

    @Test
    fun choosingSatelliteShowsTheClosestPictureWhereThereIsNoneThisClose() {
        lateinit var view: View
        val tile = png { drawColor(red) }
        // The satellite has pictures up to zoom 11 here; the map opens on home at zoom 13.
        val known = ConcurrentHashMap.newKeySet<String>()
        fun fetch(s: String, z: Int, x: Int, y: Int): ByteArray? {
            if (s != "esri-satellite") return null
            known += "$z/$x/$y"
            return tile.takeIf { z <= 11 }
        }
        compose.setContent {
            view = LocalView.current
            OfflineMapScreen(
                planSettings = ReadyPlanSettings(homeLat = 45.5017, homeLon = -73.5673, defaultMap = "esri-dark"),
                meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = emptyList(),
                onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
                isTileCached = { s, z, x, y -> s == "esri-satellite" && "$z/$x/$y" in known },
                loadSavedTile = { _, z, x, y -> tile.takeIf { z <= 11 && "$z/$x/$y" in known } },
                loadTile = { s, z, x, y -> fetch(s, z, x, y) },
                tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = true, onBack = {}, onRefreshHubMaps = {},
                onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}
            )
        }
        compose.onNodeWithText("Dark map").assertExists() // the Hub's default map
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_choice_esri-dark").assertIsSelected()
        compose.onNodeWithTag("map_picker_sheet").performScrollToNode(hasTestTag("map_choice_esri-satellite"))
        compose.onNodeWithTag("map_choice_esri-satellite").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Esri, Vantor", substring = true).assertExists()

        fun color(): Int {
            val b = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            compose.runOnUiThread { view.draw(Canvas(b)) }
            return b.getPixel(b.width / 6, b.height * 7 / 10)
        }
        compose.waitUntil(15_000) { compose.mainClock.advanceTimeBy(200); color() == red }
        assertTrue(known.any { it.startsWith("11/") })
    }

    private fun hubMap(id: Long, name: String, w: Double, e: Double) =
        HubMap(id, name, "mbtiles", "png", 0, 14, doubleArrayOf(w, 45.0, e, 46.0), 45.5, (w + e) / 2, 10, null)

    /** Opens a place of a message; the maps of the Hub load after it. [expected] must then be the map on screen. */
    private fun opensPlaceOn(default: String, expected: String) {
        var maps by mutableStateOf(emptyList<HubMap>())
        var focus by mutableStateOf<MapFocus?>(MapFocus(label = "Meet here", lat = 45.5, lon = -73.5, named = true))
        compose.setContent {
            OfflineMapScreen(
                planSettings = ReadyPlanSettings(defaultMap = default),
                meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = maps, localMaps = emptyList(),
                onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {}, isTileCached = { _, _, _, _ -> false },
                loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = false, onBack = {}, onRefreshHubMaps = {},
                onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {},
                focus = focus, onFocusShown = { focus = null }
            )
        }
        compose.waitUntil(5000) { focus == null }
        maps = listOf(hubMap(1, "First map", -75.0, -72.0), hubMap(2, "Second map", -75.0, -72.0), hubMap(3, "Far map", 5.0, 8.0))
        compose.waitForIdle()
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_picker_sheet").performScrollToNode(hasTestTag("map_choice_$expected"))
        compose.onNodeWithTag("map_choice_$expected").assertIsSelected()
    }

    @Test
    fun aPlaceOpensOnTheDefaultMapEvenWhenItLoadsLater() = opensPlaceOn("2", "hub2")

    @Test
    fun aPlaceOpensOnTheDefaultOnlineMap() = opensPlaceOn("esri-satellite", "esri-satellite")

    @Test
    fun aPlaceOutsideTheDefaultMapOpensOnOneThatCoversIt() = opensPlaceOn("3", "hub1")
}
