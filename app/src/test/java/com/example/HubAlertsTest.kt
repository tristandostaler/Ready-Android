package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.HubAlerts
import com.example.data.repository.FieldsteadRepository
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.screens.AlertsScreen
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

/** Weather alerts and home sensors, which only the Hub knows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1200dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HubAlertsTest {
    @get:Rule
    val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private fun iso(offsetHours: Double) = java.time.Instant.ofEpochMilli(now + (offsetHours * 3_600_000).toLong()).toString()

    private val official = """{"source":"ca","at":"${iso(0.0)}","error":null,"sources":{"us":"US National Weather Service","ca":"Environment Canada"},"items":[
        {"id":"a","event":"snow squall warning","headline":"Snow squalls","area":"Quebec City","level":"warn","starts":null,"ends":"${iso(5.0)}","text":"Zero visibility at times.","url":"https://weather.gc.ca"},
        {"id":"b","event":"tornado warning","headline":"","area":"","level":"danger","ends":"${iso(-1.0)}","text":"","url":""},
        {"id":"c","event":"special statement","headline":"","area":"","level":"info","ends":null,"text":"","url":""}]}"""
    private val dashboard = """{"readiness":{},"alerts":[
        {"level":"danger","type":"official","text":"Already in the other answer"},{"level":"danger","type":"expired","text":"The phone knows this"},
        {"level":"danger","type":"ha-high","text":"Freezer is at -9.5 °C (above -15): check it and eat or cook what is thawing first"},
        {"level":"info","type":"grid-back","text":"Grid power came back at 14:05"}]}"""
    private val ha = """{"available":true,"url":"http://192.168.1.5:8123","links":[
        {"id":1,"label":"Freezer","kind":"temperature","entity_id":"sensor.private_name","reading":{"ok":true,"state":"-9.52","value":-9.52,"unit":"°C","at":"${iso(-0.1)}"}},
        {"id":2,"label":null,"kind":"grid","reading":{"ok":true,"state":"on","value":null,"unit":null,"name":"Mains"}},
        {"id":3,"label":"Tank","kind":"level","reading":{"ok":false,"error":"Entity not found"}}]}"""

    private fun alerts(fetchedAt: Long = now) =
        HubAlerts.parse(HubAlerts.pack(JSONObject(official), JSONObject(dashboard), JSONObject(ha)).toString(), fetchedAt)

    @Test
    fun `what is over is not shown and the worst comes first`() {
        val a = alerts()
        assertEquals("Environment Canada", a.source)
        assertEquals(listOf("Snow squall warning", "Special statement"), a.current(now).official.map { it.event })
        val lines = a.dashboardAlerts(now)
        assertEquals(listOf("red" to "Freezer is at -9.5 °C (above -15)", "yellow" to "Snow squall warning · Quebec City", "info" to "Special statement", "info" to "Grid power came back at 14:05"), lines.map { it.severity to it.title })
        assertEquals("Check it and eat or cook what is thawing first", lines[0].subtitle)
        assertEquals(listOf("Freezer: -9.5 °C", "Mains: on", "Tank: "), a.readings.map { "${it.label}: ${it.value}" })
    }

    @Test
    fun `old ones say so and then go away`() {
        val twoHours = alerts(now - 2 * 3_600_000L)
        assertTrue(twoHours.dashboardAlerts(now).all { it.subtitle.endsWith("as of 2 h ago") })
        val twoDays = alerts(now - 48 * 3_600_000L).current(now)
        assertEquals("only an alert with an end still ahead", listOf("a"), twoDays.official.map { it.id })
        assertTrue(twoDays.sensors.isEmpty())
    }

    @Test
    fun `addresses and entity names of home assistant are not kept`() {
        val kept = HubAlerts.pack(JSONObject(official), JSONObject(dashboard), JSONObject(ha)).toString()
        assertFalse(kept.contains("192.168"))
        assertFalse(kept.contains("private_name"))
    }

    @Test
    fun `times with and without a zone offset`() {
        assertEquals(1767225600000L, HubAlerts.isoMillis("2026-01-01T00:00:00.000Z"))
        assertEquals(1767243600000L, HubAlerts.isoMillis("2026-01-01T00:00:00-05:00"))
        assertEquals(null, HubAlerts.isoMillis("soon"))
    }

    @Test
    fun `a new alert notifies once, and again only when it comes back`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val first = alerts().notifiable(now)
        assertEquals(3, ReadyReminderScheduler.notifyHubAlerts(context, first))
        // The freezer warms up further: same trouble, other figure.
        val warmer = HubAlerts.parse(HubAlerts.pack(JSONObject(official), JSONObject(dashboard.replace("-9.5", "-7")), null).toString(), now)
        assertEquals(0, ReadyReminderScheduler.notifyHubAlerts(context, warmer.notifiable(now)))
        assertEquals(0, ReadyReminderScheduler.notifyHubAlerts(context, emptyMap()))
        assertEquals(3, ReadyReminderScheduler.notifyHubAlerts(context, first))
    }

    @Test
    fun `a weather statement notifies, more quietly than a warning`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        fun shown() = shadowOf(nm).allNotifications.single()
        val statement = mapOf("official:info:Special weather statement:Lévis" to "Special weather statement · Lévis")
        val warning = mapOf("official:danger:Wind warning:Lévis" to "Wind warning · Lévis")
        ReadyReminderScheduler.notifyHubAlerts(context, emptyMap())
        assertEquals(1, ReadyReminderScheduler.notifyHubAlerts(context, statement))
        assertEquals(android.app.NotificationManager.IMPORTANCE_DEFAULT, nm.getNotificationChannel(shown().channelId).importance)
        assertEquals(1, ReadyReminderScheduler.notifyHubAlerts(context, statement + warning))
        assertEquals(android.app.NotificationManager.IMPORTANCE_HIGH, nm.getNotificationChannel(shown().channelId).importance)
        ReadyReminderScheduler.notifyHubAlerts(context, emptyMap())
    }

    @Test
    fun `one marked as read steps back until it changes`() {
        val context = ApplicationProvider.getApplicationContext<android.app.Application>()
        shadowOf(context).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        ReadyReminderScheduler.notifyHubAlerts(context, emptyMap())
        val squall = alerts().official.first { it.id == "a" }
        val freezer = alerts().sensors.first { it.type == "ha-high" }
        val a = alerts().current(now).copy(read = setOf(squall.readKey, freezer.readKey))
        assertEquals(0, a.unread)
        assertEquals("read ones come last", listOf(false, false, true, true), a.dashboardAlerts(now).map { it.read })
        assertEquals("only the statement notifies", 1, ReadyReminderScheduler.notifyHubAlerts(context, a.notifiable(now), read = a.readNotices))
        assertEquals("marked as unread again: no second notification", 0, ReadyReminderScheduler.notifyHubAlerts(context, a.notifiable(now)))
        assertFalse(a.isRead(squall.copy(level = "danger")))
        assertTrue(a.isRead(freezer.copy(text = freezer.text.replace("-9.5", "-7"))))
        assertEquals(a.read, a.stillOn(now = now))
        assertEquals("over: news again when it comes back", setOf(freezer.readKey), a.copy(official = emptyList()).stillOn(now = now))
    }

    @Test
    fun `the keys are those of the hub`() {
        // The same cases as in test/alertread.test.mjs of the Hub.
        assertEquals("ha-high:danger:freezer is at # °c (above #)", com.example.data.model.SensorAlert("ha-high", "danger", "Freezer is at -9.5 °C (above -15)").readKey)
        fun official(event: String, area: String, level: String) = com.example.data.model.OfficialAlert("1", event, "", area, level, null, "", "").readKey
        assertEquals("official:warn:wind watch · lévis", official("Wind watch", "Lévis", "warn"))
        assertEquals("official:danger:flood warning", official("Flood Warning", "", "danger"))
    }

    @Test
    fun `read alerts are shared with the hub`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        val read = Collections.synchronizedSet(linkedSetOf<String>())
        var down = false
        val hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val sent = x.requestBody.readBytes().decodeToString()
                val body = when (x.requestURI.path) {
                    "/api/dashboard" -> dashboard
                    "/api/official-alerts" -> JSONObject(official).put("read", org.json.JSONArray(read.toList())).toString()
                    "/api/ha" -> ha
                    "/api/alerts/read" -> if (down) "{}" else JSONObject(sent).let { if (it.getBoolean("read")) read += it.getString("key") else read -= it.getString("key"); "{}" }
                    else -> "{}"
                }.toByteArray()
                x.sendResponseHeaders(if (down) 503 else 200, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            start()
        }
        suspend fun until(what: String, ok: suspend () -> Boolean) = kotlinx.coroutines.withTimeoutOrNull(5_000) { while (!ok()) kotlinx.coroutines.delay(20) } ?: throw AssertionError(what)
        try {
            prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", false)
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
            )
            repo.refreshHubAlerts().getOrThrow()
            val squall = repo.hubAlerts.first().official.first { it.id == "a" }
            val freezer = repo.hubAlerts.first().sensors.first { it.type == "ha-high" }

            repo.setAlertRead(squall.readKey, true)
            assertTrue("at once on the phone", repo.hubAlerts.first().isRead(squall))
            until("the hub is told") { squall.readKey in read && prefs.unsentReads().isEmpty() }

            read.clear(); read += freezer.readKey
            repo.refreshHubAlerts().getOrThrow()
            assertTrue("read elsewhere", repo.hubAlerts.first().isRead(freezer))
            assertFalse("marked as unread elsewhere", repo.hubAlerts.first().isRead(squall))

            // The Hub does not answer: the weather alert waits, the sensor's does not.
            down = true
            repo.setAlertRead(squall.readKey, true)
            repo.setAlertRead(freezer.readKey, false)
            until("only the weather alert waits") { prefs.unsentReads() == mapOf(squall.readKey to true) }
            down = false
            repo.refreshHubAlerts().getOrThrow()
            assertTrue(squall.readKey in read && prefs.unsentReads().isEmpty())
            assertTrue(repo.hubAlerts.first().isRead(squall))
            assertTrue("the hub still says so", repo.hubAlerts.first().isRead(freezer))
        } finally {
            prefs.forgetReadAlerts(prefs.readAlerts.first())
            prefs.disconnectServer()
            hub.stop(0)
            db.close()
        }
    }

    @Test
    fun `the phone asks the hub, and an older hub has none`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        var old = false
        val asked = Collections.synchronizedList(mutableListOf<String>())
        val hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { x ->
                val call = "${x.requestMethod} ${x.requestURI.path}"
                asked += call
                val body = when (call) {
                    "GET /api/dashboard" -> dashboard
                    "GET /api/official-alerts", "POST /api/official-alerts/refresh" -> official.takeIf { !old }
                    "GET /api/ha" -> ha.takeIf { !old }
                    "PATCH /api/settings" -> "{}"
                    else -> null
                }
                val bytes = (body ?: "{}").toByteArray()
                x.requestBody.readBytes()
                x.sendResponseHeaders(if (body == null) 404 else 200, bytes.size.toLong())
                x.responseBody.use { it.write(bytes) }
            }
            start()
        }
        try {
            prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", false)
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
            )
            repo.refreshHubAlerts().getOrThrow()
            assertEquals(3, repo.hubAlerts.first().readings.size)
            repo.setOfficialAlerts("ca").getOrThrow()
            assertTrue("the setting is on the Hub before it asks the service", asked.indexOf("PATCH /api/settings") in 0 until asked.indexOf("POST /api/official-alerts/refresh"))
            val squall = repo.hubAlerts.first().official.first { it.level != "info" }
            repo.setAlertRead(squall.readKey, true)
            repo.refreshHubAlerts().getOrThrow()
            assertTrue("a look that still finds it keeps it read", repo.hubAlerts.first().isRead(squall))
            old = true
            repo.refreshHubAlerts().getOrThrow()
            val none = repo.hubAlerts.first()
            assertTrue(none.official.isEmpty() && none.readings.isEmpty())
        } finally {
            prefs.disconnectServer()
            hub.stop(0)
            db.close()
        }
    }

    @Test
    fun `the page shows the whole alert and changes the service`() {
        var chosen = ""
        compose.setContent {
            FieldsteadTheme {
                AlertsScreen(
                    alerts = alerts().current(now), source = "ca", hasHome = true, hasHub = true, checking = false,
                    onBack = {}, onRefresh = {}, onChooseSource = { chosen = it }, onOpenRoute = {}
                )
            }
        }
        compose.onNodeWithText("Snow squall warning").assertIsDisplayed()
        compose.onAllNodes(androidx.compose.ui.test.hasText("Read it"))[0].performClick()
        compose.onNodeWithText("Zero visibility at times.").assertIsDisplayed()
        compose.onNodeWithText("United States").performClick()
        assertEquals("us", chosen)
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(androidx.compose.ui.test.hasText("-9.5 °C"))
        compose.onNodeWithText("-9.5 °C").assertIsDisplayed()
        saveScreen(compose, "alerts")
    }
}
