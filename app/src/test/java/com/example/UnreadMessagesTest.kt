package com.example

import android.app.NotificationManager
import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.local.ChatMessage
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ReminderSettings
import com.example.data.local.Sent
import com.example.data.local.ThemePreferences
import com.example.data.repository.Chats
import com.example.data.repository.FieldsteadRepository
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.FieldsteadApp
import com.example.ui.FieldsteadViewModel
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What says that a message came: the dashboard, the dot on More, and the look at the Hub while the app is closed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnreadMessagesTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository

    @Before fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
        prefs = ThemePreferences(context)
        repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
    }
    @After fun tearDown() = db.close()

    private var n = 0L
    private fun came(chat: String, from: String, text: String) {
        n++
        repo.messenger.store.add(ChatMessage(0, chat, "uid$n", false, from, 1_790_000_000 + n, text, null, Sent.CONFIRMED, Sent.NO, "", false, ""), if (chat == Chats.FAMILY) "Family" else from)
    }
    private fun shown(tag: String) = compose.onAllNodesWithTag(tag, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test fun theDashboardAndMoreSayIt() {
        runBlocking { prefs.setMessagingName("Alex") }
        val viewModel = FieldsteadViewModel(repo, prefs)
        compose.setContent { FieldsteadTheme { FieldsteadApp(viewModel) } }
        compose.waitUntil(10_000) { shown("nav_tab_hub") && shown("dashboard_alerts") }
        assertEquals("nothing unread, nothing said", false, shown("dashboard_messages") || shown("nav_tab_hub_dot"))
        came(Chats.FAMILY, "Sam", "The bridge is closed")
        came(Chats.person("Zoé"), "Zoé", "Are you home?")
        came(Chats.person("Zoé"), "Zoé", "Call me")
        came(Chats.channel("ab".repeat(16)), "Stranger", "Hello all")
        compose.waitUntil(10_000) { shown("dashboard_messages") && shown("nav_tab_hub_dot") }
        compose.onNodeWithText("Sam: The bridge is closed").assertIsDisplayed()
        compose.onNodeWithText("Call me").assertIsDisplayed()
        compose.onNodeWithText("Hello all", substring = true).assertDoesNotExist()
        compose.waitForIdle()
        saveScreen(compose, "dashboard_messages")
        compose.onNodeWithTag("dashboard_chat_${Chats.person("Zoé")}", useUnmergedTree = true).performClick()
        compose.waitUntil(10_000) { repo.messenger.store.chats().first { it.chat == Chats.person("Zoé") }.unread == 0 }
        compose.onNodeWithText("Are you home?").assertIsDisplayed()
        assertEquals(1, repo.messenger.store.chats().first { it.chat == Chats.FAMILY }.unread)
    }

    @Test fun saysWhenAndroidHoldsNotificationsBack() {
        runBlocking { prefs.setMessagingName("Alex") }
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        compose.setContent { FieldsteadTheme { com.example.ui.screens.MessagesScreen(repo.messenger, true, emptyList(), com.example.ui.screens.MessagesActions(), {}) } }
        compose.waitUntil(10_000) { shown("messages_notifications_off") }
        compose.waitForIdle()
        saveScreen(compose, "messages_notifications_off")
        compose.onNodeWithText("Open the settings").performClick()
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(compose.activity).nextStartedActivity.action)
    }

    @Test fun looksForMessagesWithoutReminders() = runBlocking {
        WorkManager.initialize(context, androidx.work.Configuration.Builder().build())
        fun looks() = WorkManager.getInstance(context).getWorkInfosForUniqueWork("ready_hub_alerts").get().any { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING }
        prefs.saveReminderSettings(ReminderSettings(enabled = false))
        ReadyReminderScheduler.scheduleHubAlerts(context)
        assertEquals("nobody asked for anything", false, looks())
        prefs.setMessagingName("Alex")
        ReadyReminderScheduler.scheduleHubAlerts(context)
        assertEquals("without a Hub there is nothing to ask", false, looks())
        prefs.saveServerConnection("http://192.168.1.5:8787", "", "", "", true)
        ReadyReminderScheduler.scheduleHubAlerts(context)
        assertEquals(true, looks())
        // Saving the reminders, still off, leaves it alone.
        ReadyReminderScheduler.syncSchedule(context, prefs.getReminderSettingsSnapshot())
        assertEquals(true, looks())
        prefs.disconnectServer()
        ReadyReminderScheduler.scheduleHubAlerts(context)
        assertEquals(false, looks())
    }
}
