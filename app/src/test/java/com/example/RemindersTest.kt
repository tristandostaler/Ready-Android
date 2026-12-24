package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.model.HubAlerts
import com.example.data.model.ReadyAlertItem
import com.example.data.repository.FieldsteadRepository
import com.example.notifications.HubAlertService
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.screens.ReminderSettingsCard
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue

/** Settings → Reminders & notifications, and instant alerts from the Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemindersTest {
    @get:Rule
    val compose = createComposeRule()
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `each switch covers its own kind`() {
        val alerts = listOf(
            ReadyAlertItem("expired", "red", "Beans expired", "", "supplies_expiring"),
            ReadyAlertItem("expired", "red", "Rice expired", "", "supplies_expiring"),
            ReadyAlertItem("expired", "red", "Insulin expired", "", "household"),
            ReadyAlertItem("overdue", "red", "Rotate water", "", "tasks"),
            ReadyAlertItem("warranty", "yellow", "Warranty ends 2027-01-02", "Freezer", "manuals"),
            ReadyAlertItem("low", "yellow", "Batteries short", "", "supplies_low")
        )
        val all = ReminderSettings(enabled = true)
        assertEquals(
            listOf("Beans expired (+1 more)", "Insulin expired", "Overdue: Rotate water", "Warranty ends 2027-01-02: Freezer"),
            ReadyReminderScheduler.reminderLines(alerts, all)
        )
        assertEquals(
            listOf("Insulin expired", "Batteries short"),
            ReadyReminderScheduler.reminderLines(alerts, all.copy(notifyExpiringSupplies = false, notifyOverdueTasks = false, notifyWarranties = false, notifyLowStock = true))
        )
    }

    @Test
    fun `the old switch for both kinds of hub alerts still counts`() = runBlocking {
        val prefs = ThemePreferences(context)
        val s = ReminderSettings(enabled = true, notifyHubAlerts = false, notifySensorAlerts = true, instantAlerts = true, notifyKits = false)
        prefs.saveReminderSettings(s)
        assertEquals(s, prefs.getReminderSettingsSnapshot())
        assertTrue(HubAlertService.wanted(s))
        assertFalse(HubAlertService.wanted(s.copy(notifySensorAlerts = false)))
        assertFalse(HubAlertService.wanted(s.copy(enabled = false)))
        prefs.saveReminderSettings(ReminderSettings())
    }

    @Test
    fun `the service shows its notification while it is connected`() {
        val service = Robolectric.buildService(HubAlertService::class.java, Intent(context, HubAlertService::class.java)).create().startCommand(0, 1)
        assertNotNull(shadowOf(service.get()).lastForegroundNotification)
        service.destroy()
    }

    @Test
    fun `a leak is passed on as soon as the hub says so`() = runBlocking {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        val prefs = ThemePreferences(context)
        val says = LinkedBlockingQueue<String>()
        val leak = java.util.concurrent.atomic.AtomicBoolean()
        val hub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { x ->
                when (x.requestURI.path) {
                    "/api/alerts/stream" -> {
                        x.sendResponseHeaders(200, 0)
                        runCatching {
                            while (true) {
                                val s = says.take()
                                if (s == "end") break
                                x.responseBody.write(s.toByteArray()); x.responseBody.flush()
                            }
                        }
                        x.close()
                    }
                    else -> {
                        val body = when (x.requestURI.path) {
                            "/api/dashboard" -> """{"alerts":[${if (leak.get()) """{"level":"danger","type":"ha-alarm","text":"Water detected: Basement"}""" else ""}]}"""
                            else -> "{}"
                        }.toByteArray()
                        x.sendResponseHeaders(200, body.size.toLong())
                        x.responseBody.use { it.write(body) }
                    }
                }
            }
            start()
        }
        try {
            prefs.saveServerConnection("http://127.0.0.1:${hub.address.port}", "", "", "", false)
            val repo = FieldsteadRepository(
                context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
                db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
            )
            val got = Channel<HubAlerts>(Channel.UNLIMITED)
            val watch = launch(Dispatchers.Default) { repo.watchHubAlerts(onAlerts = { got.send(it) }, retryMillis = 50L) }
            withTimeout(10_000) {
                assertTrue(got.receive().notifiable().isEmpty())
                leak.set(true)
                says.put(": alive\n\nevent: alerts\ndata: {\"rev\":\"1\"}\n\n")
                assertEquals(listOf("Water detected: Basement"), got.receive().notifiable().values.toList())
                // Connects again by itself, and looks at once in case something was missed.
                says.put("end")
                assertTrue(got.receive().notifiable(sensors = false).isEmpty())
            }
            withTimeout(5_000) { watch.cancelAndJoin() }
        } finally {
            prefs.disconnectServer()
            says.put("end")
            hub.stop(0)
            db.close()
        }
    }

    @Test
    fun `the page says how often and saves each choice`() {
        var s by mutableStateOf(ReminderSettings(enabled = true))
        compose.setContent {
            FieldsteadTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    ReminderSettingsCard(
                        settings = s, expiryWarnDays = 30, generatorRuns = listOf("Firman" to "Test every 365 days (from your task) · next 2027-10-01"),
                        hasHub = true, onEnable = { s = s.copy(enabled = it) }, onSave = { s = it }, onTest = {}
                    )
                }
            }
        }
        compose.onNodeWithText("Test every 365 days (from your task) · next 2027-10-01").assertExists()
        compose.onNodeWithTag("remind_kits").performScrollTo().performClick()
        assertFalse(s.notifyKits)
        compose.onNodeWithTag("remind_instant").performScrollTo().performClick()
        assertTrue(s.instantAlerts)
        compose.onNodeWithText("Open battery settings").assertExists()
        saveScreen(compose, "reminders")
    }
}
