package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.repository.FieldsteadRepository
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

/** Places move on the map by themselves: the ones linked together, and the ones moved on the Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinkedPlacesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private var hub: HttpServer? = null

    @Before
    fun setUp() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
    }

    @After
    fun tearDown() {
        runBlocking { prefs.disconnectServer() }
        hub?.stop(0)
        db.close()
    }

    private fun at(lat: Double, lon: Double) = JSONObject().put("lat", lat).put("lon", lon)
    private suspend fun waypoint(id: Long) = repo.waypoints.first().first { it.id == id }.let { it.lat to it.lng }
    private suspend fun meetingPoint(id: Long) = repo.meetingPoints.first().first { it.id == id }.let { it.lat to it.lon }

    @Test
    fun linkedPlacesMoveTogetherWithoutAHub() = runBlocking {
        val wp = repo.createRecordOfflineFirst(ReadyCollections.WAYPOINTS, at(45.0, -73.0).put("name", "Gate"))
        val mp = repo.createRecordOfflineFirst(ReadyCollections.MEETING_POINTS, at(1.0, 1.0).put("name", "Park"))
        val other = repo.createRecordOfflineFirst(ReadyCollections.MEETING_POINTS, at(2.0, 2.0).put("name", "School"))

        repo.patchRecordOfflineFirst(ReadyCollections.MEETING_POINTS, mp, JSONObject().put("waypoint_id", wp))
        assertEquals(45.0 to -73.0, meetingPoint(mp))

        repo.patchRecordOfflineFirst(ReadyCollections.WAYPOINTS, wp, at(45.2, -73.2))
        assertEquals(45.2 to -73.2, meetingPoint(mp))

        repo.patchRecordOfflineFirst(ReadyCollections.MEETING_POINTS, mp, at(45.3, -73.3))
        assertEquals(45.3 to -73.3, waypoint(wp))
        assertEquals(2.0 to 2.0, meetingPoint(other))
    }

    @Test
    fun aMoveOnTheHubShowsWithoutRestarting() = runBlocking {
        var lat = 45.0
        var rev = "a-1"
        val pulls = AtomicInteger()
        fun row() = at(lat, -73.0).put("id", 7).put("name", "Gate")
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val body = when (x.requestURI.path) {
                    "/api/changes" -> JSONObject().put("rev", rev)
                    "/api/bootstrap" -> {
                        pulls.incrementAndGet()
                        JSONObject().put("rev", rev).put("settings", JSONObject())
                            .put("data", JSONObject().put("waypoints", JSONArray().put(row())))
                    }
                    else -> JSONObject()
                }.toString().toByteArray()
                x.sendResponseHeaders(200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        prefs.saveServerConnection("http://127.0.0.1:${hub!!.address.port}", "", "", "", true)
        val following = launch(Dispatchers.IO) { repo.followHub(checkEveryMillis = 50) }
        try {
            withTimeout(20_000) { repo.waypoints.first { l -> l.any { it.id == 7L && it.lat == 45.0 } } }
            kotlinx.coroutines.delay(500)
            assertEquals("nothing changed, nothing pulled", 1, pulls.get())
            lat = 45.5
            rev = "a-2"
            withTimeout(20_000) { repo.waypoints.first { l -> l.any { it.id == 7L && it.lat == 45.5 } } }
        } finally {
            following.cancel()
        }
        Unit
    }
}
