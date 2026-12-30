package com.example

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.NearbyShare
import com.example.data.repository.SendState
import com.example.data.repository.StandInHelper
import com.example.data.repository.StandInState
import com.example.nearby.ShareGuest
import com.example.nearby.ShareLink
import com.example.nearby.ShareServer
import com.example.ui.screens.ShareScreen
import com.example.ui.screens.Sharing
import com.example.ui.screens.StandInContent
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The pages for giving things to a phone nearby, and for standing in for the Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h1600dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShareScreenTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = ThemePreferences(context)
    private val db = Room.inMemoryDatabaseBuilder(context, FieldsteadDatabase::class.java).build()
    private val repo = FieldsteadRepository(
        context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
        db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
    )
    private val share = NearbyShare(context, scope, repo.shareContents, prefs, MutableStateFlow(false), background = {})
    private var server: ShareServer? = null

    @After fun tearDown() { scope.cancel(); server?.close(); db.close() }

    private fun names() = runBlocking { db.readyRecordDao().getAllForCollection("inventory").map { JSONObject(it.payloadJson).getString("name") } }

    @Test fun receivingShowsTheOfferFirst() {
        val link = runBlocking {
            for (n in listOf("Rice", "Beans")) repo.createRecordOfflineFirst("inventory", JSONObject().put("name", n).put("qty", 5))
            repo.createRecordOfflineFirst("members", JSONObject().put("name", "Sam"))
            val (list, files) = repo.shareContents.offer(repo.shareContents.list(), "Alex", "1.0", File(context.cacheDir, "out").apply { mkdirs() })
            for (c in listOf("inventory", "members")) db.readyRecordDao().getAllForCollection(c).forEach { db.readyRecordDao().deleteByKey(c, it.recordId) }
            val code = ShareLink.newCode()
            val s = ShareServer(null, "Ready.apk", "", ShareLink.keyOf(code), list, files).also { server = it }
            ShareLink(listOf("127.0.0.1"), s.port, code)
        }
        val opened = MutableStateFlow<ShareLink?>(null)
        compose.setContent { FieldsteadTheme { ShareScreen(share, opened, {}, {}) } }
        compose.onNodeWithTag("share_tab_receive").performClick()
        compose.onNodeWithTag("share_connect").assertIsNotEnabled()
        saveScreen(compose, "share_receive")
        compose.onNodeWithTag("share_address").performTextInput("127.0.0.1:${link.port}")
        compose.onNodeWithTag("share_code").performTextInput(ShareLink.shown(link.code))
        compose.onNodeWithTag("share_connect").assertIsEnabled().performClick()
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("share_offer")).fetchSemanticsNodes().isNotEmpty() }
        assertEquals("nothing is added before the user says so", emptyList<String>(), names())
        saveScreen(compose, "share_offer")
        compose.onNodeWithTag("share_offer").performScrollToNode(hasTestTag("share_accept"))
        compose.onNodeWithTag("share_accept").performClick()
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("share_done")).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "share_received")
        assertEquals(setOf("Rice", "Beans"), names().toSet())
        compose.onNodeWithTag("share_done").performClick()
        compose.onNodeWithTag("share_scan").assertIsDisplayed()
    }

    @Test fun aLinkFromOutsideAsksFirst() {
        val opened = MutableStateFlow<ShareLink?>(ShareLink(listOf("127.0.0.1"), 1, ShareLink.newCode()))
        compose.setContent { FieldsteadTheme { ShareScreen(share, opened, {}, {}) } }
        compose.onNodeWithTag("share_connect_opened").assertIsDisplayed()
        assertTrue(share.receiving.value is com.example.data.repository.ReceiveState.Idle)
        compose.onNodeWithTag("share_connect_opened").performClick()
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("share_retry")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test fun choosingWhatToSend() {
        runBlocking { for (n in listOf("Rice", "Beans")) repo.createRecordOfflineFirst("inventory", JSONObject().put("name", n).put("qty", 5)) }
        compose.setContent { FieldsteadTheme { ShareScreen(share, MutableStateFlow(null), {}, {}) } }
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("share_group_SUPPLIES")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("share_send_list").performScrollToNode(hasTestTag("share_start"))
        compose.onNodeWithText("Share the app").assertIsDisplayed()
        compose.onNodeWithTag("share_all").performScrollTo().performClick()
        saveScreen(compose, "share_send")
        compose.onNodeWithTag("share_send_list").performScrollToNode(hasTestTag("share_start"))
        compose.onNode(hasText("Share the app and", substring = true)).assertIsDisplayed()
    }

    @Test fun whatAPhoneShowsWhileItShares() {
        val on = SendState.On(ShareLink(listOf("192.168.49.1"), 47392, ShareLink.newCode(), "AndroidShare_1234", "abcdefgh1234567"), true, 12, 5_000_000, listOf(ShareGuest(1, "Bea", 2_000_000, 5_000_000, false, true)), 1)
        compose.setContent { FieldsteadTheme { Sharing(on) {} } }
        compose.onNodeWithTag("share_stop").assertIsDisplayed()
        compose.onNode(hasText("AndroidShare_1234", substring = true)).assertIsDisplayed()
        saveScreen(compose, "share_on")
    }

    private fun standIn(state: StandInState = StandInState(), helper: StandInHelper = StandInHelper(), hasHub: Boolean = true, hasKey: Boolean? = true, away: Boolean = true, onStart: () -> Unit = {}) =
        compose.setContent { FieldsteadTheme { StandInContent(state, helper, "", hasHub, hasKey, away, onStart, {}, {}, {}, {}) } }

    @Test fun startingToStandIn() {
        var started = 0
        standIn(helper = StandInHelper("Bea", "same network", System.currentTimeMillis())) { started++ }
        saveScreen(compose, "standin_off")
        compose.onNode(hasText("Bea's phone", substring = true)).assertIsDisplayed()
        compose.onNodeWithTag("standin_start").assertIsEnabled().performClick()
        assertEquals(1, started)
    }

    @Test fun withoutTheKeyOfTheHubItSaysWhatIsMissing() {
        standIn(hasKey = false)
        compose.onNodeWithTag("standin_start").assertIsNotEnabled()
        compose.onNode(hasText("1.68", substring = true)).assertIsDisplayed()
    }

    @Test fun standingInShowsWhereItIsAndWhoCame() {
        standIn(StandInState(true, listOf("192.168.1.20"), 47393, mapOf("Bea" to System.currentTimeMillis()), hubBack = true))
        compose.onNodeWithTag("standin_on").assertIsDisplayed()
        compose.onNodeWithText("192.168.1.20:47393").assertIsDisplayed()
        saveScreen(compose, "standin_on")
    }

    @Test fun withoutAHubThereIsNothingToStandInFor() {
        standIn(hasHub = false)
        compose.onNodeWithTag("standin_start").assertDoesNotExist()
    }
}
