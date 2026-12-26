package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.CustomizeSettings
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.HouseholdSettings
import com.example.data.local.ReadyTemplates
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyCrisisLogEntry
import com.example.data.model.ReadyGoPlan
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyPlanSettings
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ReadyReadinessCalculator
import com.example.ui.screens.RecoveryScreen
import com.example.ui.screens.StayOrGoCard
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList

/** Recovery & claims, the stay-or-go plan, and how both reach the Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RecoveryTest {
    @get:Rule val compose = createComposeRule()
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

    private fun entry(id: Long, kind: String, text: String, amount: Double? = null, days: Long? = null, resolved: Boolean = false) =
        ReadyCrisisLogEntry(id, "2026-05-01T10:00", kind, text, "", "", "", false, null, amount, "", days?.let { LocalDate.now().plusDays(it).toString() }, resolved)

    @Test
    fun claimsToFollowUpAreAlertsUntilResolved() {
        fun alerts(vararg e: ReadyCrisisLogEntry) = ReadyReadinessCalculator.planAlerts(
            HouseholdSettings(), CustomizeSettings(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), crisisLog = e.toList()
        ).filter { it.type == "claim" }
        assertEquals("info", alerts(entry(1, "claim", "Roof", days = 2)).single().severity)
        assertEquals("yellow", alerts(entry(1, "claim", "Roof", days = -2)).single().severity)
        assertTrue(alerts(entry(1, "claim", "Roof", days = 20), entry(2, "claim", "Car", days = -1, resolved = true), entry(3, "claim", "Shed")).isEmpty())
    }

    @Test
    fun theNewTemplatesAreThere() {
        assertNotNull(ReadyTemplates.KITS.firstOrNull { it.id == "recovery" })
        assertTrue(ReadyTemplates.TASKS.isNotEmpty())
        val ids = ReadyTemplates.SCENARIOS.map { it.id }
        assertTrue("$ids", ids.any { "cyber" in it } && ids.any { "lost" in it || "strand" in it })
    }

    @Test
    fun readsTheStayOrGoPlan() {
        val go = ReadyPlanSettings.fromJson(JSONObject().put("go_trigger", "Water in the street").put("go_primary_point", 4).put("go_backup_point", JSONObject.NULL)).go
        assertEquals("Water in the street", go.trigger)
        assertEquals(4L to null, go.primaryPoint to go.backupPoint)
    }

    /** A made-up Hub that gives new records id 40 and, when [old], refuses settings it does not know. */
    private fun startHub(old: Boolean): List<JSONObject> {
        val patches = CopyOnWriteArrayList<JSONObject>()
        val points = JSONArray()
        hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                var code = 200
                val sent = x.requestBody.readBytes().decodeToString()
                val body = when {
                    x.requestURI.path == "/api/bootstrap" -> JSONObject().put("rev", "r").put("settings", JSONObject()).put("data", JSONObject().put("meeting_points", points))
                    x.requestURI.path == "/api/settings" && x.requestMethod == "PATCH" -> JSONObject(sent).let { p ->
                        if (old && p.keys().asSequence().any { it.startsWith("go_") || it == "shelter_room" }) { code = 400; JSONObject().put("error", "Unknown setting") }
                        else { patches.add(p); JSONObject() }
                    }
                    x.requestMethod == "POST" && x.requestURI.path.endsWith("/meeting_points") -> JSONObject(sent).put("id", 40).also { points.put(it) }
                    else -> JSONObject()
                }.toString().toByteArray()
                x.sendResponseHeaders(code, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        return patches
    }
    private suspend fun connect() = prefs.saveServerConnection("http://127.0.0.1:${hub!!.address.port}", "", "", "", true)

    @Test
    fun aMeetingPointMadeOnThePhoneKeepsItsPlaceInThePlan() = runBlocking {
        val patches = startHub(old = false)
        connect()
        val point = repo.createRecordOfflineFirst(ReadyCollections.MEETING_POINTS, JSONObject().put("name", "Library"))
        assertTrue(point < 0)
        repo.savePlanSettings(JSONObject().put("go_trigger", "Smoke").put("go_primary_point", point))
        repo.syncNow()
        val sent = JSONObject().also { all -> patches.forEach { p -> p.keys().forEach { k -> all.put(k, p.get(k)) } } }
        assertEquals("Smoke", sent.optString("go_trigger"))
        assertEquals("$patches", 40L, sent.optLong("go_primary_point"))
        assertFalse("a number only the phone knows was sent", patches.any { it.optLong("go_primary_point") < 0 })
    }

    @Test
    fun anOlderHubStillGetsTheOtherSettings() = runBlocking {
        repo.savePlanSettings(JSONObject().put("go_trigger", "Smoke").put("poison_control", "555"))
        val patches = startHub(old = true)
        connect()
        repo.syncNow()
        assertTrue("$patches", patches.any { it.optString("poison_control") == "555" })
        assertTrue(patches.none { it.has("go_trigger") })
        assertEquals("kept for when the Hub is updated", "Smoke", ReadyPlanSettings.fromJson(JSONObject(db.cachedSnapshotDao().getSnapshot("settings")!!.payloadJson)).go.trigger)
    }

    @Test
    fun theRecoveryPageAddsUp() {
        var opened = false
        val log = listOf(
            entry(1, "claim", "Insurance claim for the roof", 1200.0, days = 0), entry(2, "expense", "Hotel, two nights", 240.5),
            entry(3, "damage", "Roof and attic", 3000.0), entry(4, "note", "Just a note")
        )
        compose.setContent { FieldsteadTheme { RecoveryScreen(log, "CAD", false, {}, { _, _ -> }, {}, { opened = true }) } }
        saveScreen(compose, "recovery")
        compose.onNodeWithText("Just a note").assertDoesNotExist()
        compose.onNodeWithText("Start the recovery checklist").performClick()
        assertTrue(opened)
    }

    @Test
    fun showsTheStayOrGoPlan() {
        val go = ReadyGoPlan("Water reaches the street", "Upstairs bathroom", "Whoever is home", "Time for ice cream", 1, null, "2026-05-01")
        compose.setContent { FieldsteadTheme { androidx.compose.material3.Surface { Column { StayOrGoCard(go, listOf(ReadyMeetingPoint.fromRecord(com.example.data.model.ReadyRecordEntity(collection = "meeting_points", recordId = 1, payloadJson = """{"id":1,"name":"Aunt's farm","address":"12 Hill Rd"}"""))), {}, {}) } } } }
        saveScreen(compose, "stay_or_go")
        compose.onNodeWithText("Aunt's farm, 12 Hill Rd").assertExists()
        compose.onNodeWithTag("stay_or_go").assertExists()
    }
}
