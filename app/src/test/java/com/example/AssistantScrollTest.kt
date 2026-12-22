package com.example

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.local.ServerConfig
import com.example.data.model.AiChatEntity
import com.example.data.model.AiMessageEntity
import com.example.data.model.HubAiStatus
import com.example.data.model.LiveAssistantTurn
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.screens.AssistantScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Reading back while an answer is being written, and moving between chats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h800dp")
class AssistantScrollTest {
    @get:Rule
    val compose = createComposeRule()

    private fun history(chatId: Long) = (1L..8L).map {
        AiMessageEntity(id = chatId * 100 + it, chatId = chatId, role = if (it % 2 == 1L) "user" else "assistant", content = "Message $it\n".repeat(6), createdAtMillis = it)
    }

    private var chatId by mutableStateOf<Long?>(1L)
    private var messages by mutableStateOf(history(1))
    private var live by mutableStateOf<LiveAssistantTurn?>(null)

    private fun show() = compose.setContent {
        AssistantScreen(
            aiConfig = AiConfig(mode = AiMode.LOCAL, localBaseUrl = "http://localhost:11434", localModel = "m"),
            serverConfig = ServerConfig(), hubAiStatus = HubAiStatus(), syncStatus = SyncStatusSnapshot(),
            chats = listOf(AiChatEntity(id = 1, title = "One"), AiChatEntity(id = 2, title = "Two")),
            activeChatId = chatId, messages = messages,
            liveTurn = live, liveTurnsByChat = listOfNotNull(live).associateBy { it.chatId }, initialPrompt = null,
            onConsumeInitialPrompt = {}, onBack = {}, onOpenSettings = {}, onOpenConflicts = {},
            onSendMessage = { _, _ -> }, onReplaceMessage = { _, _, _ -> },
            onStopStream = {}, onNewChat = { chatId = null; messages = emptyList(); live = null },
            onSelectChat = { chatId = it; messages = history(it); live = null }, onDeleteChat = {}, onUndoBatch = {}
        )
    }

    private fun scroll() = compose.onNodeWithTag("assistant_messages").fetchSemanticsNode()
        .config[SemanticsProperties.VerticalScrollAxisRange].let { it.value() to it.maxValue() }
    private fun atBottom() = scroll().let { (at, max) -> at >= max }

    private fun stream(words: Int, before: String = live?.text.orEmpty()) {
        var text = before
        repeat(words) {
            text += "word $it and some more of the answer\n"
            live = LiveAssistantTurn(chatId = chatId!!, userText = messages.last { it.role == "user" }.content, text = text, isStreaming = true)
            compose.waitForIdle()
        }
    }

    /** Drags slowly, a few pixels per event, as when reading. */
    private fun readBack(pixels: Int = 300) {
        compose.onNodeWithTag("assistant_messages").performTouchInput {
            down(center)
            repeat(pixels / 3) { moveBy(Offset(0f, 3f)) }
            up()
        }
        compose.waitForIdle()
    }

    private fun readBackStays() {
        messages = messages.dropLast(1)
        stream(10)
        assertTrue("follows the answer", atBottom())
        readBack()
        assertTrue("scrolled up", !atBottom())
        val at = scroll().first
        stream(20)
        assertEquals("stays where the user reads", at, scroll().first)
        compose.onNodeWithTag("assistant_jump_to_latest").performClick()
        compose.waitForIdle()
        stream(5)
        assertTrue("follows again", atBottom())
    }

    @Test
    fun readingBackIsLeftAloneInTheFirstChat() { show(); readBackStays() }

    @Test
    fun readingBackIsLeftAloneAfterSwitchingChats() {
        show()
        compose.onNodeWithTag("assistant_strip_chat_2").performClick()
        compose.waitForIdle()
        readBackStays()
    }

    @Test
    fun readingBackIsLeftAloneWhenTheAnswerFinishes() {
        show()
        messages = messages.dropLast(1)
        stream(40)
        readBack()
        val at = scroll().first
        val saved = AiMessageEntity(id = 999, chatId = 1, role = "assistant", content = live!!.text, createdAtMillis = 99)
        live = live!!.copy(isStreaming = false, savedMessageId = 999)
        compose.waitForIdle()
        messages = messages + saved
        compose.waitForIdle()
        assertEquals(at, scroll().first)
        live = null
        compose.waitForIdle()
        assertEquals(at, scroll().first)
    }

    @Test
    fun eachChatKeepsItsOwnDraft() {
        show()
        compose.onNodeWithTag("assistant_input").performTextReplacement("for one")
        compose.onNodeWithTag("assistant_strip_chat_2").performClick()
        compose.onNodeWithTag("assistant_input").assertTextContains("")
        compose.onNodeWithTag("assistant_input").performTextReplacement("for two")
        compose.onNodeWithTag("assistant_strip_chat_1").performClick()
        compose.onNodeWithTag("assistant_input").assertTextContains("for one")
        compose.onNodeWithTag("assistant_strip_chat_2").performClick()
        compose.onNodeWithTag("assistant_input").assertTextContains("for two")
        assertTrue(compose.onAllNodesWithTag("assistant_cancel_edit").fetchSemanticsNodes().isEmpty())
    }
}
