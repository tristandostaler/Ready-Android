package com.example

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.example.data.local.GeoPos
import com.example.data.local.MapRoute
import com.example.data.local.PictureRouter
import com.example.data.local.RouteLeg
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyRoute
import com.example.data.repository.FieldsteadRepository.HubMap
import com.example.ui.screens.MapMath
import com.example.ui.screens.OfflineMapScreen
import com.example.ui.theme.FieldsteadTheme
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import kotlin.math.floor

/** Planning a route by hand on the map: it follows the roads drawn on the tiles, and every correction works. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapRouteTest {
    @get:Rule
    val compose = createComposeRule()

    private class Saved(val id: Long?, val name: String, val walk: Boolean, val route: MapRoute)
    private val saves = mutableListOf<Saved>()
    private val routes = mutableStateOf(listOf<ReadyRoute>())
    private val imperial = mutableStateOf(false)
    private var deleted: Long? = null

    /** Every tile has one road across and one down: a grid of streets. */
    private fun tile(road: Int, land: Int): ByteArray = ByteArrayOutputStream().also { out ->
        val b = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
        b.eraseColor(land)
        val p = Paint().apply { color = road }
        Canvas(b).apply { drawRect(0f, 120f, 256f, 128f, p); drawRect(120f, 0f, 128f, 256f, p) }
        b.compress(Bitmap.CompressFormat.PNG, 100, out)
    }.toByteArray()
    private val street by lazy { tile(PictureRouter.rgb(255, 255, 255), PictureRouter.rgb(242, 239, 233)) }
    private val brown by lazy { tile(PictureRouter.rgb(150, 70, 40), PictureRouter.rgb(225, 235, 205)) }

    private fun screen(source: String = "osm"): @androidx.compose.runtime.Composable () -> Unit = {
        FieldsteadTheme {
            OfflineMapScreen(
                planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5), defaultMapPref = source,
                meetingPoints = emptyList(), waypoints = emptyList(),
                hubMaps = listOf(HubMap(1, "Topo", "raster", "png", 0, 16, null, 45.5, -73.5, 13, null, false)), localMaps = emptyList(),
                onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
                isTileCached = { _, _, _, _ -> true },
                loadSavedTile = { s, _, _, _ -> if (s == "osm") street else brown }, loadTile = { s, _, _, _ -> if (s == "osm") street else brown },
                tileCacheSize = { 0L }, onClearTileCache = {},
                isOnline = false, onBack = {}, onRefreshHubMaps = {},
                onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {},
                routes = routes.value, imperial = imperial.value,
                onSaveRoute = { id, name, walk, route -> saves.add(Saved(id, name, walk, route)); id ?: 7L },
                onDeleteRoute = { deleted = it }
            )
        }
    }

    private fun tap(p: Offset) {
        compose.onRoot().performTouchInput { down(p); up() }
        compose.mainClock.advanceTimeBy(600) // past the wait for a double tap
        compose.waitForIdle()
    }
    private fun drag(p: List<Offset>) {
        compose.onRoot().performTouchInput { down(p[0]); p.zipWithNext { a, b -> for (i in 1..8) moveTo(a + (b - a) * (i / 8f)) }; up() }
        compose.waitForIdle()
    }
    private fun found() = compose.waitUntil(30_000) { compose.onAllNodesWithTag("route_length").fetchSemanticsNodes().isNotEmpty() }
    private fun save(): MapRoute {
        val n = saves.size
        compose.onNodeWithText("Save").performClick()
        compose.waitUntil(5_000) { saves.size > n }
        return saves.last().route
    }

    private val a = GeoPos(45.502, -73.515)
    private val b = GeoPos(45.494, -73.486)

    /**
     * Opens a saved straight line from [a] to [b], to correct it. (A new route asks for its name in a dialog, and a text
     * field in a dialog never becomes idle under Robolectric.)
     */
    private fun openSaved() {
        val shape = PictureRouter.pack(MapRoute(listOf(a, b), listOf(RouteLeg(listOf(a, b)))))
        routes.value = listOf(ReadyRoute.fromRecord(ReadyRecordEntity("routes", 7, JSONObject().put("id", 7).put("name", "Way out").put("mode", "walk").put("shape", shape).toString())))
        compose.setContent(screen())
        compose.onNodeWithTag("map_routes_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Way out").performClick()
        compose.waitForIdle()
        found()
    }

    // The map fits the opened route: where a position is on the screen then.
    private val top get() = compose.onRoot().fetchSemanticsNode().size.height - mapHeight
    private val mapHeight get() = compose.onRoot().fetchSemanticsNode().size.height - compose.onNodeWithTag("map_picker_button").fetchSemanticsNode().boundsInRoot.bottom
    private fun at(p: GeoPos): Offset {
        val w = compose.onRoot().fetchSemanticsNode().size.width
        val x0 = MapMath.lonToMx(a.lon); val x1 = MapMath.lonToMx(b.lon); val y0 = MapMath.latToMy(a.lat); val y1 = MapMath.latToMy(b.lat)
        val world = minOf(w * 0.8 / (x1 - x0), mapHeight * 0.45 / (y1 - y0))
        return Offset((w / 2 + (MapMath.lonToMx(p.lon) - (x0 + x1) / 2) * world).toFloat(), (top + mapHeight * 0.35 + (MapMath.latToMy(p.lat) - (y0 + y1) / 2) * world).toFloat())
    }

    private fun straight(r: MapRoute) = PictureRouter.lineLength(listOf(r.stops.first(), r.stops.last()))

    private fun near(p: GeoPos, q: GeoPos) = PictureRouter.lineLength(listOf(p, q)) < 60

    @Test
    fun aRouteFollowsTheStreetsAndCanBeCorrected() {
        openSaved()
        compose.onNodeWithText("Drive").performClick()
        found()
        val first = save()
        assertEquals(7L, saves.last().id)
        assertEquals("Way out", saves.last().name)
        assertEquals(false, saves.last().walk)
        assertEquals(listOf(a, b), first.stops)
        assertTrue("on streets, but for the way to the first and from the last", PictureRouter.offRoadLength(first) < 300)
        assertTrue("round the corners, not straight across", PictureRouter.length(first) > straight(first) * 1.1)

        // Tap to go on further.
        val c = GeoPos(45.494, -73.505)
        tap(at(c))
        found()
        val longer = save()
        assertEquals(3, longer.stops.size)
        assertTrue(near(c, longer.stops[2]))

        // A tap on a point takes it out; undo brings it back.
        tap(at(b))
        found()
        assertEquals(listOf(a, longer.stops[2]), save().stops)
        compose.onNodeWithContentDescription("Undo").performClick()
        found()
        assertEquals(longer.stops, save().stops)

        // Drag the last point somewhere else.
        val d = GeoPos(45.4985, -73.498)
        drag(listOf(at(longer.stops[2]), at(d)))
        found()
        val moved = save()
        assertEquals(longer.stops.take(2), moved.stops.take(2))
        assertTrue(near(d, moved.stops[2]))

        // Pull the line: a point is added there.
        val leg = moved.legs[0].line
        val e = GeoPos(45.5005, -73.49)
        drag(listOf(at(middle(leg)), at(e)))
        found()
        val pulled = save()
        assertEquals(4, pulled.stops.size)
        assertTrue(near(e, pulled.stops[1]))
    }

    /** Halfway along a line's longest straight part. */
    private fun middle(line: List<GeoPos>) = line.zipWithNext().maxBy { (p, q) -> PictureRouter.lineLength(listOf(p, q)) }.let { (p, q) -> GeoPos((p.lat + q.lat) / 2, (p.lon + q.lon) / 2) }

    @Test
    fun aPartCanBeDrawnByHand() {
        openSaved()
        compose.onNodeWithText("Draw").performClick()
        val bend = GeoPos(45.4945, -73.511)
        drag(listOf(at(a), at(bend), at(b)))
        found()
        val drawn = save()
        assertTrue(drawn.legs.any { it.drawn })
        assertTrue(drawn.legs.any { l -> l.line.any { near(it, bend) } })
        assertEquals(a, drawn.stops.first())
        assertEquals(b, drawn.stops.last())
    }

    @Test
    fun aMapWithItsOwnColoursIsShownOneRoadFirst() {
        compose.setContent(screen("hub1"))
        compose.onNodeWithTag("map_routes_button").performClick()
        tap(Offset(150f, 500f))
        tap(Offset(620f, 900f))
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("route_problem").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("No roads recognised here", substring = true).assertExists()
        compose.onNodeWithText("not on a road it recognised", substring = true).assertExists()
        compose.onNodeWithText("Road colour").performClick()
        // Home is in the middle at zoom 13, and each tile has its crossing at (124, 124).
        val n = 1 shl 13
        val x = MapMath.lonToMx(-73.5) * n; val y = MapMath.latToMy(45.5) * n
        tap(Offset((400 + (floor(x) + 124 / 256.0 - x) * 256).toFloat(), (top + mapHeight / 2 + (floor(y) + 124 / 256.0 - y) * 256).toFloat()))
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("road_color_0").fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("route_problem").fetchSemanticsNodes().isEmpty() }
        found()
        compose.onNodeWithText("not on a road it recognised", substring = true).assertDoesNotExist()
        // Forgetting the colour takes it back.
        compose.onNodeWithTag("road_color_0").performClick()
        compose.waitUntil(30_000) { compose.onAllNodesWithTag("route_problem").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun savedRoutesAreListedOpenedEditedAndDeleted() {
        val b = GeoPos(45.51, -73.48); val a = GeoPos(45.5, -73.5)
        val shape = PictureRouter.pack(MapRoute(listOf(a, b), listOf(RouteLeg(listOf(a, GeoPos(45.5, -73.48), b)))))
        routes.value = listOf(ReadyRoute.fromRecord(ReadyRecordEntity("routes", 3, JSONObject().put("id", 3).put("name", "To the cabin").put("mode", "drive").put("distance_km", 2.7).put("shape", shape).toString())))
        compose.setContent(screen())
        compose.onNodeWithTag("map_routes_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("routes_sheet").assertExists()
        compose.onNodeWithText("To the cabin").performClick()
        compose.waitForIdle()
        found()
        compose.onNodeWithText("2.7 km").assertExists()
        imperial.value = true
        compose.waitForIdle()
        compose.onNodeWithText("1.7 mi").assertExists()
        compose.onNodeWithText("Saved").assertExists()
        // Nothing changed: closing does not ask.
        compose.onNodeWithContentDescription("Close the route planner").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("route_panel").assertDoesNotExist()

        compose.onNodeWithTag("map_routes_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Delete To the cabin").performClick()
        compose.onNodeWithText("Delete").performClick()
        assertEquals(3L, deleted)
    }

    @Test
    fun leavingAnUnsavedRouteAsksAndItSurvivesARotation() {
        val restore = StateRestorationTester(compose)
        restore.setContent(screen())
        compose.onNodeWithTag("map_routes_button").performClick()
        tap(Offset(150f, 500f))
        tap(Offset(620f, 900f))
        found()
        restore.emulateSavedInstanceStateRestore()
        found()
        compose.onNodeWithText("Save").assertIsEnabled()
        compose.onNodeWithContentDescription("Close the route planner").performClick()
        compose.onNodeWithText("Leave without saving this route?").assertExists()
        compose.onNodeWithText("Leave").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("route_panel").assertDoesNotExist()
    }
}
