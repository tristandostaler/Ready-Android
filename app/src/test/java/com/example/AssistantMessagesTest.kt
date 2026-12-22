package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ServerConfig
import com.example.data.model.AiMessageEntity
import com.example.data.model.HubAiStatus
import com.example.data.model.LiveAssistantTurn
import com.example.data.remote.HUB_TRANSCRIPT_MARK
import com.example.data.remote.hubRewindIndex
import com.example.data.remote.withTranscript
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.screens.AssistantScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Editing and retrying messages in the assistant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1600dp")
class AssistantMessagesTest {
    @get:Rule
    val compose = createComposeRule()

    private fun msg(id: Long, role: String, text: String, tools: String = "[]") =
        AiMessageEntity(id = id, chatId = 1, role = role, content = text, toolsJson = tools, createdAtMillis = id)

    private val chat = listOf(msg(1, "user", "q1"), msg(2, "assistant", "a1"), msg(3, "user", "q2"), msg(4, "assistant", "a2"))
    private val replaced = mutableListOf<Pair<Long, String>>()
    private val sent = mutableListOf<String>()
    private var live by mutableStateOf<LiveAssistantTurn?>(null)

    private fun show(messages: List<AiMessageEntity> = chat) = compose.setContent {
        AssistantScreen(
            aiConfig = AiConfig(mode = AiMode.LOCAL, localBaseUrl = "http://localhost:11434", localModel = "m"),
            serverConfig = ServerConfig(), hubAiStatus = HubAiStatus(), syncStatus = SyncStatusSnapshot(),
            chats = emptyList(), activeChatId = 1, messages = messages,
            liveTurn = live, liveTurnsByChat = emptyMap(), initialPrompt = null,
            onConsumeInitialPrompt = {}, onBack = {}, onOpenSettings = {}, onOpenConflicts = {},
            onSendMessage = { t, _ -> sent += t }, onReplaceMessage = { id, t, _ -> replaced += id to t },
            onStopStream = {}, onNewChat = {}, onSelectChat = {}, onDeleteChat = {}, onUndoBatch = {}
        )
    }

    @Test
    fun editReplacesTheMessageAndBringsTheDraftBack() {
        show()
        compose.onNodeWithTag("assistant_input").performTextReplacement("my draft")
        compose.onAllNodesWithContentDescription("Edit message").onFirst().performClick()
        compose.onNodeWithTag("assistant_input").assertTextContains("q1")
        compose.onNodeWithTag("assistant_input").performTextReplacement("q1 better")
        compose.onNodeWithTag("assistant_send_button").performClick()
        assertEquals(listOf(1L to "q1 better"), replaced)
        assertTrue(sent.isEmpty())
        compose.onNodeWithTag("assistant_input").assertTextContains("my draft")
    }

    @Test
    fun cancelledEditSendsNothing() {
        show()
        compose.onAllNodesWithContentDescription("Edit message").onLast().performClick()
        compose.onNodeWithTag("assistant_cancel_edit").performClick()
        compose.onNodeWithTag("assistant_input").performTextReplacement("new")
        compose.onNodeWithTag("assistant_send_button").performClick()
        assertEquals(listOf("new"), sent)
        assertTrue(replaced.isEmpty())
    }

    @Test
    fun retryingTheLastAnswerNeedsNoConfirmation() {
        show()
        compose.onAllNodesWithText("Retry").onLast().performClick()
        assertEquals(listOf(3L to "q2"), replaced)
    }

    @Test
    fun retryingAnOlderMessageAsksFirst() {
        show()
        compose.onAllNodesWithContentDescription("Retry message").onFirst().performClick()
        assertTrue(replaced.isEmpty())
        compose.onNodeWithTag("assistant_confirm_retry").performClick()
        assertEquals(listOf(1L to "q1"), replaced)
    }

    @Test
    fun retryingAnAnswerThatUsedToolsAsksFirst() {
        show(listOf(msg(1, "user", "add rice"), msg(2, "assistant", "Added", """[{"id":"t","label":"Creating"}]""")))
        compose.onAllNodesWithContentDescription("Retry message").onFirst().performClick()
        assertTrue(replaced.isEmpty())
        compose.onNodeWithTag("assistant_confirm_retry").assertExists()
    }

    @Test
    fun whileReplacingTheOldMessagesAreHiddenAndNothingElseCanBeRetried() {
        live = LiveAssistantTurn(chatId = 1, userText = "q2 new", isStreaming = true, replacesFromId = 3)
        show()
        compose.onAllNodesWithText("a1").assertCountEquals(1)
        compose.onAllNodesWithText("q2 new").assertCountEquals(1)
        compose.onAllNodesWithText("q2").assertCountEquals(0)
        compose.onAllNodesWithText("a2").assertCountEquals(0)
        compose.onAllNodesWithContentDescription("Retry message").assertCountEquals(0)
    }

    @Test
    fun aFailedReplacementCanBeRetried() {
        live = LiveAssistantTurn(chatId = 1, userText = "q2 new", error = "No connection", replacesFromId = 3)
        show()
        compose.onNodeWithTag("assistant_retry_failed").performClick()
        assertEquals(listOf(3L to "q2 new"), replaced)
    }

    @Test
    fun aMessageThatFailedBeforeBeingSavedIsSentAgain() {
        live = LiveAssistantTurn(chatId = 1, userText = "q3", error = "Offline")
        show()
        compose.onNodeWithTag("assistant_retry_failed").performClick()
        assertEquals(listOf("q3"), sent)
    }

    @Test
    fun findsWhereToCutTheHubsCopy() {
        val hub = listOf("a", "b", "a", "c")
        assertEquals(0, hubRewindIndex(emptyList(), "a", hub))
        assertEquals(2, hubRewindIndex(listOf("a", "b"), "a", hub)) // the second "a", not the first
        assertEquals(4, hubRewindIndex(listOf("a", "b", "a", "c"), "failed", hub)) // never reached the Hub
        assertEquals(1, hubRewindIndex(listOf("a"), "b", listOf("a", "b")))
        assertEquals(1, hubRewindIndex(listOf("old", "a"), "b", listOf("Our chat${HUB_TRANSCRIPT_MARK}a", "b")))
        assertEquals(0, hubRewindIndex(listOf("old"), "a", listOf("Our chat${HUB_TRANSCRIPT_MARK}a", "b")))
    }

    @Test
    fun aNewHubChatGetsTheConversationSoFar() {
        assertEquals("q2", withTranscript(listOf(msg(1, "user", "unanswered")), "q2"))
        val text = withTranscript(chat.take(2), "q2")
        assertTrue(text.contains("Me: q1") && text.contains("You: a1") && text.endsWith(HUB_TRANSCRIPT_MARK + "q2"))
    }

    @Test
    fun deletesAMessageAndWhatFollowsInThatChatOnly() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), FieldsteadDatabase::class.java).build()
        val dao = db.readyAiDao()
        (chat + chat[3].copy(id = 9, chatId = 2)).forEach { dao.insertMessage(it) }
        dao.deleteMessagesFrom(1, 3, 3)
        assertEquals(listOf(1L, 2L), dao.getMessagesOnce(1).map { it.id })
        assertEquals(1, dao.getMessagesOnce(2).size)
        db.close()
    }
}
