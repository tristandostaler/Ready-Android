package com.example

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.FieldsteadRepository.HubMap
import com.example.data.repository.HubTiles
import com.example.ui.screens.OfflineMapScreen
import com.example.ui.theme.FieldsteadTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The map keeps one slim bar on top; choosing, adding, removing maps and saved tiles are behind it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h850dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineMapPickerTest {
    @get:Rule
    val compose = createComposeRule()

    private fun map(id: Long, name: String, local: Boolean, format: String = "png", kind: String = "raster") =
        HubMap(id, name, kind, format, 0, 16, null, 45.5, -73.5, 12, null, local)

    @Test
    fun everythingAboveTheMapIsInThePicker() {
        var default: String? = null
        var removed: Long? = null
        var cleared = false
        compose.setContent {
            FieldsteadTheme {
                OfflineMapScreen(
                    planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5),
                    defaultMapPref = "osm", onSetDefaultMap = { key, _ -> default = key },
                    meetingPoints = emptyList(), waypoints = emptyList(),
                    hubMaps = listOf(map(1, "Topo", false), map(2, "Trail guide", false, "pdf", "pdf"), map(3, "Roads", false, "pbf", "vector")),
                    localMaps = listOf(map(4, "Cabin", true)),
                    onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = { removed = it },
                    isTileCached = { _, _, _, _ -> false }, loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                    tileCacheSize = { 5_000_000L }, onClearTileCache = { cleared = true },
                    isOnline = false, onBack = {}, onRefreshHubMaps = {},
                    onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                    onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                    onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                    onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                    geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {}
                )
            }
        }
        val bar = compose.onNodeWithTag("map_picker_button").getUnclippedBoundsInRoot()
        assertTrue("the map starts right under the bar, not at ${bar.bottom}", bar.bottom <= 60.dp)
        compose.mainClock.advanceTimeBy(2_000) // the saved size is measured after a pause

        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_choice_osm").assertIsSelected()
        compose.onNodeWithText("Trail guide").assertExists()
        compose.onNodeWithText("Add map file").assertExists()
        compose.onNodeWithTag("map_choice_hub3").assertExists() // a vector map is drawn like the others

        compose.onNodeWithContentDescription("Open Topo by default").performClick()
        assertEquals("hub1", default)
        compose.onNodeWithText("Use the same default as the Hub").performClick()
        assertEquals("", default)

        compose.onNodeWithText("Clear").performClick()
        compose.onNodeWithText("Clear saved map tiles?").assertExists()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(false, cleared)

        compose.onNodeWithContentDescription("Remove Cabin").performClick()
        compose.onNodeWithText("Remove").performClick()
        assertEquals(4L, removed)

        compose.onNodeWithTag("map_choice_hub1").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_picker_sheet").assertDoesNotExist()
        compose.onNodeWithText("Topo").assertExists()
    }

    @Test
    fun aMapOfAPhoneNearbyIsShownAndCopied() {
        var saved: String? = null
        val toasts = ArrayList<String>()
        val theirs = map(9, "Province", true, "pbf", "zim").copy(near = "123-abc")
        val maps = androidx.compose.runtime.mutableStateOf(listOf(theirs))
        compose.setContent {
            FieldsteadTheme {
                OfflineMapScreen(
                    planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5),
                    meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = maps.value,
                    onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
                    isTileCached = { _, _, _, _ -> false }, loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                    tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = false, onBack = {}, onRefreshHubMaps = {},
                    onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                    onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                    onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                    onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                    geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = { toasts += it },
                    near = com.example.ui.screens.NearOnMap(setOf("a"), mapOf("esri-dark" to com.example.data.repository.TileList.Status(300, 6_000_000))) { saved = it }
                )
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        // It is not shown by itself.
        compose.onNodeWithText("Offline — saved tiles, and those of phones nearby").assertExists()
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_choice_osm").assertIsSelected()
        compose.onNodeWithContentDescription("Remove Province").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open Province by default").assertDoesNotExist()
        saveScreen(compose, "map_nearby_picker")
        compose.onNodeWithText("On phones nearby: ", substring = true).assertExists()
        compose.onNodeWithTag("map_copy_esri-dark").assertExists()
        compose.onNodeWithTag("map_copy_osm").assertDoesNotExist()
        compose.onNodeWithTag("map_copy_near123-abc").performClick()
        assertEquals("123-abc", saved)
        compose.waitForIdle()
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.onNodeWithTag("map_choice_near123-abc").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("From a phone nearby").assertExists()
        // Once it is copied, the screen goes on from the copy.
        maps.value = listOf(theirs.copy(id = 4, near = null, library = true, was = "near123-abc"))
        compose.waitForIdle()
        compose.onNodeWithText("From a phone nearby").assertDoesNotExist()
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithTag("map_choice_lib4").assertIsSelected()
        compose.onNodeWithTag("map_choice_osm").performClick()
        compose.waitForIdle()
        // An area can be saved through the other phone. Last, as the test cannot close that dialog.
        compose.onNodeWithContentDescription("Save this area offline").performClick()
        assertTrue(toasts.toString(), toasts.isEmpty())
    }

    @Test
    fun whatIsSavedElsewhereIsCountedOnce() {
        val near = com.example.ui.screens.NearOnMap(setOf("a"), mapOf("osm" to com.example.data.repository.TileList.Status(300, 3000, 100, 1000)))
        fun of(key: String, hub: HubTiles.Status?) = near.elsewhere(key, hub)?.let { Triple(it.tiles, it.bytes, it.where) }
        assertEquals(Triple(600, 11_000L, "the Hub and phones nearby"), of("osm", HubTiles.Status(1000, 20_000, 500)))
        assertEquals(Triple(300, 3000L, "phones nearby"), of("osm", HubTiles.Status(1000, 20_000, 0)))
        assertEquals(Triple(500, 10_000L, "the Hub"), of("opentopo", HubTiles.Status(1000, 20_000, 500)))
        assertEquals(null, of("opentopo", null))
    }

    @Test
    fun whatTheHubHasOfAnOnlineMapCanBeCopied() {
        var copied: String? = null
        compose.setContent {
            FieldsteadTheme {
                OfflineMapScreen(
                    planSettings = ReadyPlanSettings(homeLat = 45.5, homeLon = -73.5), defaultMapPref = "osm",
                    meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = emptyList(),
                    onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {},
                    isTileCached = { _, _, _, _ -> false }, loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                    tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = true, onBack = {}, onRefreshHubMaps = {},
                    onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                    onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                    onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> },
                    onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                    geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {},
                    hubTiles = mapOf("osm" to HubTiles.Status(1000, 20_000_000, 500), "opentopo" to HubTiles.Status(10, 400_000, 0)),
                    onCopyHubTiles = { key, progress -> copied = key; progress(500, 500) }
                )
            }
        }
        compose.onNodeWithTag("map_picker_button").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("that is not on this phone", substring = true).assertExists()
        compose.onNodeWithText("All the Hub has of it is on this phone", substring = true).assertExists()
        compose.onNodeWithTag("map_copy_opentopo").assertDoesNotExist()
        compose.onNodeWithTag("map_copy_osm").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Copy \"Street map\" from the Hub?").assertExists()
        assertEquals(null, copied)
        compose.onNodeWithText("Copy").performClick()
        assertEquals("osm", copied)
    }
}
