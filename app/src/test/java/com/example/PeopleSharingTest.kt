package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.PositionSharing
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.PersonPosition
import com.example.data.repository.PositionFix
import com.example.data.repository.Route
import com.example.ui.screens.OfflineMapScreen
import com.example.ui.screens.PeopleSheet
import androidx.compose.runtime.mutableStateOf
import com.example.ui.screens.SharingState
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.Collections

/** "Share my position": what goes to the Hub and when it is taken back, and how people show on the map. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PeopleSharingTest {
    @get:Rule
    val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun sendsThePrecisePositionOnlyWhileSharingIsOn() = runBlocking {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        var answers = true
        var row: JSONObject? = null
        val hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/api/people") { x ->
                val id = x.requestURI.path.substringAfterLast('/')
                asked += x.requestMethod
                val sent = x.requestBody.readBytes().decodeToString()
                if (answers) when (x.requestMethod) { "PUT" -> row = JSONObject(sent).put("id", id); "DELETE" -> row = null }
                val bytes = JSONObject().put("people", JSONArray(listOfNotNull(row))).toString().toByteArray()
                x.sendResponseHeaders(if (answers) 200 else 500, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        val repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        try {
            prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", autoSyncOnReconnect = true)
            val fix = PositionFix(45.5017123, -73.5673124, 3.2, System.currentTimeMillis() - 2000)
            assertTrue(repo.sendPosition(fix).isFailure)
            assertEquals("nothing leaves the phone before it is turned on", emptyList<String>(), asked)

            repo.startPositionSharing(" Alex ")
            assertTrue(repo.sendPosition(fix).isSuccess)
            val p = repo.people.first().single()
            assertEquals(listOf("Alex", 45.5017123, -73.5673124, 3.2, prefs.getPositionSharing().deviceId), listOf(p.name, p.lat, p.lon, p.acc, p.id))
            assertFalse("the choice to share does not move to another phone", prefs.exportPhoneSettings().toString().contains("ready_share_position"))

            answers = false
            repo.stopPositionSharing()
            assertTrue("asked again later", prefs.getPositionSharing().forget)
            assertTrue(repo.sendPosition(fix).isFailure)
            answers = true
            repo.refreshPeople()
            assertFalse(prefs.getPositionSharing().forget)
            assertEquals(emptyList<PersonPosition>(), repo.people.first())
            assertEquals(listOf("PUT", "DELETE", "DELETE", "GET"), asked)
        } finally {
            hub.stop(0)
            db.close()
            prefs.disconnectServer()
        }
    }

    @Test
    fun peopleShowOnTheMapAndInTheList() {
        val lat = 45.5017
        val lon = -73.5673
        val now = System.currentTimeMillis()
        compose.setContent {
            OfflineMapScreen(
                planSettings = ReadyPlanSettings(homeLat = lat, homeLon = lon), modifier = Modifier.fillMaxSize(),
                meetingPoints = emptyList(), waypoints = emptyList(), hubMaps = emptyList(), localMaps = emptyList(),
                onImportLocalMap = { _, _, _ -> }, onDeleteLocalMap = {}, isTileCached = { _, _, _, _ -> false },
                loadSavedTile = { _, _, _, _ -> null }, loadTile = { _, _, _, _ -> null },
                tileCacheSize = { 0L }, onClearTileCache = {}, isOnline = false, onBack = {}, onRefreshHubMaps = {},
                onDownloadArea = { _, _, _ -> }, onOpenPdfMap = { Result.failure(Exception()) },
                onAddWaypoint = { _, _, _, _, _ -> }, onAddMeetingPoint = { _, _, _, _, _ -> },
                onSaveWaypoint = {}, onSaveMeetingPoint = { _, _, _, _, _, _, _ -> }, onDeleteWaypoint = {}, onDeleteMeetingPoint = {},
                geocode = { Result.success(emptyList()) }, onSetHome = { _, _ -> }, onToast = {},
                people = listOf(
                    PersonPosition("device-sam", "Sam Roy", lat + 0.0005, lon + 0.0005, 40.0, null, now),
                    PersonPosition("device-old", "Grandma", lat - 0.001, lon - 0.001, 10.0, null, now - 25 * 60_000L),
                    PersonPosition("device-me", "Alex", lat, lon, 3.0, null, now)
                ),
                sharing = SharingState(hub = true, saved = PositionSharing(false, "Alex", "device-me"), names = listOf("Alex", "Sam Roy"))
            )
        }
        compose.onNodeWithTag("map_people_button").performClick()
        compose.onNodeWithTag("share_position_switch").performClick()
        compose.onNodeWithTag("share_position_start").assertIsEnabled()
        compose.waitForIdle()
        saveScreen(compose, "people_sheet")
        compose.onNodeWithText("Last seen 25 min ago").assertExists()
        compose.onNodeWithText("now · ±40 m").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Sam Roy").assertExists()
        compose.onNodeWithText("Route to here").assertExists()
        compose.onNodeWithText("Edit").assertDoesNotExist()
        saveScreen(compose, "people_map")
    }

    @Test
    fun choosesHowThePositionGoes() {
        val now = System.currentTimeMillis()
        val chosen = mutableListOf<Route>()
        var sent = 0
        val state = mutableStateOf(SharingState(
            hub = true, saved = PositionSharing(true, "Alex", "device-me"), radio = true, onRoute = { chosen += it }, onSendNow = { sent++ }, radioSentAt = now - 4 * 60_000
        ))
        compose.setContent { PeopleSheet(emptyList(), null, state.value, now, false, null, {}, {}, {}) }
        compose.onNodeWithText("Shared as Alex by MeshCore: 4 min ago", substring = true).assertDoesNotExist() // no permission here
        compose.onNodeWithTag("position_route_MESH").performClick()
        compose.onNodeWithTag("position_send_now").performClick()
        assertEquals(listOf(Route.MESH), chosen)
        assertEquals(1, sent)
        compose.waitForIdle()
        saveScreen(compose, "people_routes")
        state.value = state.value.copy(route = Route.HUB)
        compose.onNodeWithTag("position_send_now").assertDoesNotExist()
        state.value = state.value.copy(hub = false)
        compose.onNodeWithTag("position_route_MESH").assertDoesNotExist()
        compose.onNodeWithTag("position_send_now").assertExists()
        // With nearby phones as well.
        state.value = state.value.copy(hub = true, near = true, route = Route.BOTH)
        compose.onNodeWithText("Through the Hub, by MeshCore and by nearby phones.", substring = true).assertExists()
        compose.waitForIdle()
        saveScreen(compose, "people_routes_near")
        compose.onNodeWithTag("position_route_NEARBY").performClick()
        assertEquals(Route.NEARBY, chosen.last())
        state.value = state.value.copy(route = Route.NEARBY)
        compose.onNodeWithText("Only by nearby phones, and not passed on to the Hub.", substring = true).assertExists()
        compose.onNodeWithTag("position_send_now").assertDoesNotExist()
        // Turned off since: nothing goes another way by itself, and there is a way out.
        state.value = state.value.copy(near = false)
        compose.onNodeWithText("Nearby phones are off, so nothing is shared.", substring = true).assertExists()
        compose.onNodeWithTag("position_route_AUTO").assertExists()
        state.value = state.value.copy(hub = false, radio = false, near = true, route = Route.AUTO)
        compose.onNodeWithText("By nearby phones.", substring = true).assertExists()
        compose.onNodeWithTag("position_route_AUTO").assertDoesNotExist()
    }
}
