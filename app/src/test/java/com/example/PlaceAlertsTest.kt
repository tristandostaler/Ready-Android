package com.example

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.PhonePosition
import com.example.data.local.ThemePreferences
import com.example.data.local.HouseholdSettings
import com.example.data.model.HubAlerts
import com.example.data.model.PlaceAlerts
import com.example.data.model.ReadyAlertItem
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.remote.OfficialAlertClient
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.screens.AlertsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.net.InetSocketAddress
import java.util.Collections

/** Official alerts that the phone asks for by itself: for where it is, and for home when no Hub tells. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1500dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlaceAlertsTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private fun iso(offsetHours: Double) = java.time.Instant.ofEpochMilli(now + (offsetHours * 3_600_000).toLong()).toString()
    private fun square(w: Double, s: Double, e: Double, n: Double) = """{"type":"Polygon","coordinates":[[[$w,$s],[$e,$s],[$e,$n],[$w,$n],[$w,$s]]]}"""
    private fun canadian(code: String, name: String, type: String, area: String, shape: String, ends: String = iso(5.0), status: String = "issued") =
        """{"geometry":$shape,"properties":{"alert_code":"$code","feature_id":"$area","publication_datetime":"p","alert_type":"$type","alert_short_name_en":"$name",
           "alert_name_en":"$name $type","feature_name_en":"$area","alert_text_en":"Take cover.","status_en":"$status","expiration_datetime":"$ends"}}"""

    private val quebec = square(-72.0, 46.0, -70.0, 48.0)
    private val montreal = square(-74.5, 45.0, -73.0, 46.0)

    @Test
    fun `canadian alerts are read as the hub reads them`() {
        val json = JSONObject("""{"features":[${canadian("WS", "snowfall", "warning", "Québec", quebec)},${canadian("WS", "snowfall", "warning", "Lévis", quebec)},
            ${canadian("FR", "frost", "advisory", "Montréal", montreal)},${canadian("TO", "tornado", "watch", "Québec", quebec, ends = iso(-1.0))},
            ${canadian("SP", "special weather", "statement", "Québec", quebec, status = "ended")}]}""")
        val got = OfficialAlertClient.parseEccc(json, 46.8, -71.2, now)
        assertEquals(listOf("snowfall warning"), got.map { it.getString("event") })
        assertEquals("danger", got[0].getString("level"))
        assertEquals("WS-Québec-p", got[0].getString("id"))
        val advisory = JSONObject("""{"features":[${canadian("BS", "Blowing snow (advisory)", "advisory", "Québec", quebec)}]}""")
        val read = OfficialAlertClient.parseEccc(advisory, 46.8, -71.2, now)[0]
        assertEquals("Blowing snow advisory" to "warn", read.getString("event") to read.getString("level"))
        val statement = JSONObject("""{"features":[${canadian("SP", "special weather", "statement", "Québec", quebec)}]}""")
        assertEquals("info", OfficialAlertClient.parseEccc(statement, 46.8, -71.2, now)[0].getString("level"))
        assertTrue(OfficialAlertClient.covers(JSONObject("""{"type":"MultiPolygon","coordinates":[${JSONObject(quebec).getJSONArray("coordinates")},${JSONObject(montreal).getJSONArray("coordinates")}]}"""), 45.5, -73.5))
    }

    @Test
    fun `american alerts are read as the hub reads them`() {
        val got = OfficialAlertClient.parseNws(JSONObject("""{"features":[
            {"properties":{"id":"a1","event":"Winter Storm Warning","severity":"Severe","areaDesc":"Kings","ends":"${iso(1.0)}","description":"Heavy snow.","instruction":"Stay home."}},
            {"properties":{"id":"a2","event":"Old Advisory","severity":"Minor","ends":"${iso(-1.0)}"}},
            {"properties":{"id":"a3","event":"Test","status":"Test","expires":"${iso(1.0)}"}},
            {"properties":{"id":"a4","event":"Flood Watch","severity":"Moderate","ends":null,"expires":"${iso(2.0)}"}}]}"""), now)
        assertEquals(listOf("a1" to "danger", "a4" to "warn"), got.map { it.getString("id") to it.getString("level") })
        assertEquals("Heavy snow.\n\nStay home.", got[0].getString("text"))
        val minor = JSONObject("""{"features":[{"properties":{"event":"Frost Advisory","severity":"Minor","ends":"${iso(1.0)}"}},{"properties":{"event":"Special Weather Statement","severity":"Minor","ends":"${iso(1.0)}"}}]}""")
        assertEquals("advisories notify, statements do not", listOf("warn", "info"), OfficialAlertClient.parseNws(minor, now).map { it.getString("level") })
    }

    @Test
    fun `each place is asked of the services that may cover it`() {
        assertEquals(listOf("ca"), OfficialAlertClient.servicesFor(53.5, -113.5))
        assertEquals(listOf("us"), OfficialAlertClient.servicesFor(33.4, -112.1))
        assertEquals("by the border", listOf("ca", "us"), OfficialAlertClient.servicesFor(43.65, -79.38))
        assertEquals(listOf("us"), OfficialAlertClient.servicesFor(21.3, -157.8))
        assertTrue(OfficialAlertClient.servicesFor(48.85, 2.35).isEmpty())
        assertEquals(OfficialAlertClient.NOT_COVERED, OfficialAlertClient().alertsAt(48.85, 2.35).error)
    }

    private fun place(vararg alerts: Triple<String, String, String>, fixAt: Long? = null) = HubAlerts.parsePlace(
        JSONObject().put("at", now).put("source", "Environment Canada").put("fixAt", fixAt ?: 0L).put("items", JSONArray(alerts.map { (level, event, area) ->
            JSONObject().put("id", "$event$area").put("event", event).put("level", level).put("area", area).put("text", "Take cover.").put("ends", iso(3.0))
        }))
    )!!

    @Test
    fun `an alert for both places shows once`() {
        val all = HubAlerts().withPlaces(
            home = place(Triple("danger", "snowfall warning", "Québec")),
            here = place(Triple("danger", "snowfall warning", "Québec"), Triple("warn", "flood watch", "Lévis"))
        )
        assertEquals(listOf("Home and where you are", "Where you are"), all.official.map { it.placeText })
        assertEquals(listOf("Snowfall warning · Québec", "Flood watch · Lévis"), all.dashboardAlerts(now).map { it.title })
        assertEquals("the Hub is not told where the phone is", listOf(true, false), all.official.map { all.isShared(it.readKey) })
        assertTrue(all.dashboardAlerts(now)[1].subtitle.startsWith("Where you are · Official alert until"))
        assertTrue(all.notifiable(now).values.any { it.startsWith("Flood watch · Lévis · where you are") })
        assertEquals("home first, then also here: not news again", all.notifiable(now).keys.first(), HubAlerts().withPlaces(place(Triple("danger", "snowfall warning", "Québec")), null).notifiable(now).keys.first())
    }

    @Test
    fun `a hub that has just started does not end what was read`() {
        val key = place(Triple("danger", "snowfall warning", "Québec")).items.single().readKey
        val old = PlaceAlerts(at = now - 5 * 3_600_000L)
        assertEquals("the phone's own look at home is hours old", setOf(key), HubAlerts(fetchedAt = now).withPlaces(old, null).stillOn(setOf(key), now))
        assertEquals("a fresh look without it: over", emptySet<String>(), HubAlerts(fetchedAt = now).withPlaces(place(), null).stillOn(setOf(key), now))
        assertEquals("the hub looked: over", emptySet<String>(), HubAlerts(fetchedAt = now, officialAt = now).withPlaces(old, null).stillOn(setOf(key), now))
    }

    @Test
    fun `no alerts is only said once checked`() {
        assertTrue(HubAlerts().quietText(home = false).contains("off"))
        assertTrue(HubAlerts().quietText(home = true).contains("not checked yet"))
        assertTrue(HubAlerts(officialAt = now).withPlaces(null, PlaceAlerts()).quietText(home = true).contains("not checked yet"))
        assertEquals("No weather or emergency alerts for your home or where you are (checked less than a minute ago).", HubAlerts(officialAt = now).withPlaces(null, place()).quietText(true, now))
        assertEquals("Out", HubAlerts(officialAt = now).withPlaces(null, PlaceAlerts(error = "Out")).quietText(true, now))
    }

    @Test
    fun `follows the phone and home without a hub`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        val asked = Collections.synchronizedList(mutableListOf<String>())
        var down = false
        var fix: PhonePosition.Fix? = PhonePosition.Fix(45.512345, -73.567891, now)
        val service = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                asked += x.requestURI.toString()
                val us = x.requestURI.path.startsWith("/alerts")
                val bytes = """{"features":[${canadian("WS", "snowfall", "warning", "Québec", quebec)},${canadian("WI", "wind", "warning", "Montréal", montreal)}]}""".toByteArray()
                x.sendResponseHeaders(if (down) 503 else if (us) 400 else 200, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try {
            prefs.disconnectServer()
            prefs.setPositionAlerts(false)
            val base = "http://127.0.0.1:${service.address.port}"
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs,
                alertClient = OfficialAlertClient(base, base), locate = { fix }
            )
            assertFalse(repo.refreshPlaceAlerts())
            assertTrue("nothing is sent while both are off", asked.isEmpty())

            repo.savePlanSettings(JSONObject().put("home_lat", 46.812345).put("home_lon", -71.212345))
            repo.setOfficialAlerts("ca").getOrThrow()
            assertEquals(listOf("Snowfall warning"), repo.hubAlerts.first().official.map { it.event })
            assertNull(repo.hubAlerts.first().here)
            assertEquals(1, asked.size)

            // The test button tells of what is going on, also a second time.
            val app = ApplicationProvider.getApplicationContext<android.app.Application>()
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val nm = app.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
            val on = com.example.data.local.ReminderSettings(enabled = true)
            repeat(2) {
                nm.cancelAll()
                assertEquals("Alerts: 1 sent.", com.example.notifications.ReadyReminderScheduler.checkAlertsNow(app, on, repo))
                assertEquals("Ready alert", shadowOf(nm).allNotifications.single().extras.getString("android.title"))
            }
            repo.savePlanSettings(JSONObject().put("official_alerts", "off"))
            nm.cancelAll()
            assertTrue(com.example.notifications.ReadyReminderScheduler.checkAlertsNow(app, on, repo).contains("alerts are off"))
            assertEquals("Ready test alert", shadowOf(nm).allNotifications.single().extras.getString("android.title"))
            repo.savePlanSettings(JSONObject().put("official_alerts", "ca"))

            repo.setPositionAlerts(true)
            assertEquals(listOf("Snowfall warning" to "Home", "Wind warning" to "Where you are"), repo.hubAlerts.first().official.map { it.event to it.placeText })
            assertTrue("only rounded coordinates leave the phone: $asked", asked.none { it.contains("512") || it.contains("812") || it.contains("567") })

            down = true
            assertFalse(repo.refreshPlaceAlerts())
            val kept = repo.hubAlerts.first()
            assertEquals("the last alerts stay when the service does not answer", 2, kept.official.size)
            assertTrue(kept.here!!.error.contains("503"))

            fix = PhonePosition.Fix(53.55, -113.5, now)
            repo.refreshPlaceAlerts()
            assertEquals("but not those of a place left behind", listOf("Home"), repo.hubAlerts.first().official.map { it.placeText })

            down = false
            fix = PhonePosition.Fix(46.81, -71.21, now)
            assertTrue(repo.refreshPlaceAlerts())
            assertEquals(listOf("Home and where you are"), repo.hubAlerts.first().official.map { it.placeText })
            fix = null
            assertTrue("Android does not tell in the background: the last place counts", repo.refreshPlaceAlerts())
            assertEquals(listOf("Home and where you are"), repo.hubAlerts.first().official.map { it.placeText })

            // Read, then the position is lost for more than a day, as when the app was closed.
            fix = PhonePosition.Fix(45.51, -73.57, now - 25 * 3_600_000L)
            repo.refreshPlaceAlerts()
            val wind = repo.hubAlerts.first().official.first { it.event == "Wind warning" }
            repo.setAlertRead(wind.readKey, true)
            fix = null
            repeat(2) { repo.refreshPlaceAlerts() }
            assertEquals("not shown while the place is not known", listOf("Home"), repo.hubAlerts.first().official.map { it.placeText })
            fix = PhonePosition.Fix(45.51, -73.57, now)
            down = true
            repo.refreshPlaceAlerts()
            down = false
            repo.refreshPlaceAlerts()
            assertTrue("still read once it is known again", repo.hubAlerts.first().let { a -> a.isRead(a.official.first { it.event == "Wind warning" }) })
            fix = PhonePosition.Fix(46.81, -71.21, now)
            repo.refreshPlaceAlerts()
            assertFalse("left behind: forgotten", wind.readKey in repo.hubAlerts.first().read)

            repo.setPositionAlerts(false)
            assertNull(repo.hubAlerts.first().here)
            assertFalse("where the phone was is forgotten", db.cachedSnapshotDao().getSnapshot("place_alerts")!!.payloadJson.contains("here"))
        } finally {
            prefs.setPositionAlerts(false)
            service.stop(0)
            db.close()
        }
    }

    @Test
    fun `a recent position is used as it is`() = runBlocking {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        assertNull("not without the permission", PhonePosition.current(app))
        shadowOf(app).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as android.location.LocationManager
        shadowOf(lm).setProviderEnabled("network", true)
        shadowOf(lm).setLastKnownLocation("network", android.location.Location("network").apply { latitude = 45.5; longitude = -73.5; time = now - 60_000L; elapsedRealtimeNanos = 1L })
        assertEquals(45.5, PhonePosition.current(app)!!.lat, 0.0001)
        assertFalse(PhonePosition.allowedInBackground(app))
    }

    @Test
    fun `the page works without a hub and says what android must still allow`() {
        shadowOf(ApplicationProvider.getApplicationContext<android.app.Application>()).grantPermissions(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        var follow: Boolean? = null
        compose.setContent {
            FieldsteadTheme {
                AlertsScreen(
                    alerts = HubAlerts().withPlaces(place(Triple("danger", "snowfall warning", "Québec")), place(Triple("warn", "flood watch", "Lévis"))),
                    source = "ca", hasHome = true, hasHub = false, checking = false, onBack = {}, onRefresh = {}, onChooseSource = {}, onOpenRoute = {},
                    notifies = false, onFollowPosition = { follow = it }
                )
            }
        }
        compose.onNodeWithText("Flood watch").assertIsDisplayed()
        compose.onNodeWithText("Allow all the time").assertIsDisplayed()
        compose.onNodeWithText("Turn on notifications").assertIsDisplayed()
        saveScreen(compose, "alerts_here")
        compose.onNodeWithTag("alerts_here_switch").assertIsOn().performClick()
        assertEquals(false, follow)
    }

    @Test
    fun `the dashboard shows alerts at the top`() {
        var opened = ""
        val alerts = HubAlerts().withPlaces(place(Triple("danger", "snowfall warning", "Québec")), place(Triple("info", "special weather statement", "Lévis"))).dashboardAlerts(now)
        val plan = (1..12).map { ReadyAlertItem("expired", "red", "Beans $it expired", "", "supplies_expiring") }
        compose.setContent {
            FieldsteadTheme {
                DashboardScreen(
                    householdSettings = HouseholdSettings(), metrics = ReadyDashboardMetrics.EMPTY.copy(alerts = alerts + plan), syncStatus = SyncStatusSnapshot(),
                    scenarios = emptyList(), onAskAssistant = {}, onAddShortfallsToShopping = {}, onOpenSyncSettings = {}, onSyncNow = {},
                    onNavigateRoute = { opened = it }, onNavigateSupplies = { _, _ -> }, onOpenScenario = {}
                )
            }
        }
        compose.onNodeWithText("Snowfall warning · Québec").assertIsDisplayed()
        compose.onNodeWithText("Special weather statement · Lévis").assertIsDisplayed()
        saveScreen(compose, "dashboard_alerts")
        compose.onNodeWithTag("dashboard_alerts").performClick()
        assertEquals("alerts", opened)
    }

    @Test
    fun `a read alert no longer stands out on the dashboard`() {
        var alerts by androidx.compose.runtime.mutableStateOf(HubAlerts().withPlaces(place(Triple("danger", "snowfall warning", "Québec")), null))
        compose.setContent {
            FieldsteadTheme {
                DashboardScreen(
                    householdSettings = HouseholdSettings(), metrics = ReadyDashboardMetrics.EMPTY.copy(alerts = alerts.dashboardAlerts(now)), syncStatus = SyncStatusSnapshot(),
                    scenarios = emptyList(), onAskAssistant = {}, onAddShortfallsToShopping = {}, onOpenSyncSettings = {}, onSyncNow = {},
                    onNavigateRoute = {}, onNavigateSupplies = { _, _ -> }, onOpenScenario = {}, onReadAlert = { alerts = alerts.copy(read = alerts.read + it) }
                )
            }
        }
        saveScreen(compose, "dashboard_unread")
        compose.onNode(androidx.compose.ui.test.hasContentDescription("Mark as read: Snowfall warning · Québec")).performClick()
        compose.onNodeWithText("Read, still on: Snowfall warning · Québec").assertIsDisplayed()
        saveScreen(compose, "dashboard_read")
    }

    @Test
    fun `alerts are marked as read and unread on their page`() {
        var alerts by androidx.compose.runtime.mutableStateOf(HubAlerts().withPlaces(place(Triple("danger", "snowfall warning", "Québec")), null))
        compose.setContent {
            FieldsteadTheme {
                AlertsScreen(
                    alerts = alerts, source = "ca", hasHome = true, hasHub = false, checking = false, onBack = {}, onRefresh = {}, onChooseSource = {}, onOpenRoute = {},
                    onRead = { key, read -> alerts = alerts.copy(read = if (read) alerts.read + key else alerts.read - key) }
                )
            }
        }
        compose.onNodeWithText("Mark as read").performClick()
        saveScreen(compose, "alerts_read")
        compose.onNodeWithText("Mark as unread").performClick()
        assertTrue(alerts.read.isEmpty())
    }
}
