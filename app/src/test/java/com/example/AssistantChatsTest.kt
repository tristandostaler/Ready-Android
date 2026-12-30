package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AiMode
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalAiPreset
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.mergeAiInstructions
import com.example.ui.FieldsteadViewModel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore

/** Several chats answering at the same time, and custom instructions shared with the Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantChatsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private var server: HttpServer? = null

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
        runBlocking { prefs.disconnectServer(); prefs.saveAiInstructions("", hub = "") }
        server?.stop(0)
        db.close()
    }

    private fun serve(handler: (com.sun.net.httpserver.HttpExchange) -> Unit): String {
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { x -> runCatching { handler(x) }; x.close() }
            start()
        }
        return "http://127.0.0.1:${server!!.address.port}"
    }

    private fun waitFor(what: String, check: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!check()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            ShadowLooper.idleMainLooper()
            Thread.sleep(10)
        }
    }

    @Test
    fun twoChatsAnswerAtOnceAndStoppingOneLeavesTheOther() {
        // Each answer is written one word per permit, so the test decides who advances
        val gates = ConcurrentHashMap<String, Semaphore>()
        val url = serve { x ->
            val messages = JSONObject(x.requestBody.reader().readText()).getJSONArray("messages")
            val question = messages.getJSONObject(messages.length() - 1).getString("content")
            val gate = gates.getOrPut(question) { Semaphore(0) }
            x.responseHeaders.add("Content-Type", "text/event-stream")
            x.sendResponseHeaders(200, 0)
            repeat(3) { i ->
                gate.acquire()
                val delta = JSONObject().put("content", "$question$i ")
                x.responseBody.write("data: ${JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta)))}\n\n".toByteArray())
                x.responseBody.flush()
            }
            x.responseBody.write("data: [DONE]\n\n".toByteArray())
        }
        fun word(q: String) = gates.getOrPut(q) { Semaphore(0) }.release()
        runBlocking { prefs.saveAiConfig(AiMode.LOCAL, LocalAiPreset.OLLAMA, "$url/v1", "m", "", "") }
        val vm = FieldsteadViewModel(repo, prefs)
        fun turn(id: Long) = vm.liveTurnsByChat.value[id]

        vm.sendAiMessage("a")
        waitFor("chat a opens") { vm.activeAiChatId.value != null }
        val a = vm.activeAiChatId.value!!
        word("a")
        waitFor("a's first word") { turn(a)?.text == "a0 " }

        vm.startNewAiChat()
        vm.sendAiMessage("b")
        waitFor("chat b opens") { vm.activeAiChatId.value.let { it != null && it != a } }
        val b = vm.activeAiChatId.value!!
        word("b"); word("a")
        waitFor("both answering") { turn(b)?.text == "b0 " && turn(a)?.text == "a0 a1 " }
        assertTrue(turn(a)!!.isStreaming && turn(b)!!.isStreaming)

        vm.stopAiStream(b)
        word("b"); word("b"); word("a")
        waitFor("a is saved") { runBlocking { repo.observeAiMessages(a).first() }.any { it.role == "assistant" && it.content == "a0 a1 a2 " } }
        waitFor("a is unread") { a in vm.unreadAiChats.value }
        Thread.sleep(300)
        ShadowLooper.idleMainLooper()
        assertEquals("a stopped answer does not come back", false to "b0 ", turn(b)!!.let { it.isStreaming to it.text })
        assertEquals("only what was there when it was stopped is kept", listOf("b", "b0 "), runBlocking { repo.observeAiMessages(b).first() }.map { it.content })
        vm.selectAiChat(a)
        assertTrue(vm.unreadAiChats.value.isEmpty())
    }

    @Test
    fun instructionsAreSharedWithTheHub() = runBlocking {
        var hub: String? = null // null: a Hub too old to know the setting
        val url = serve { x ->
            val sent = x.requestBody.reader().readText()
            if (x.requestURI.path == "/api/settings" && x.requestMethod == "PATCH") JSONObject(sent).let { if (it.has("ai_instructions")) hub = it.getString("ai_instructions") }
            val settings = JSONObject().apply { hub?.let { put("ai_instructions", it) } }
            val body = (if (x.requestURI.path == "/api/bootstrap") JSONObject().put("rev", "1").put("settings", settings).put("data", JSONObject()) else JSONObject()).toString().toByteArray()
            x.sendResponseHeaders(200, body.size.toLong())
            x.responseBody.write(body)
        }
        suspend fun phone() = prefs.getAiConfigSnapshot().customSystemPrompt
        suspend fun until(what: String, check: suspend () -> Boolean) {
            repeat(500) { if (check()) return; kotlinx.coroutines.delay(10) }
            throw AssertionError("timed out: $what")
        }
        repo.saveAiInstructions("Wood stove")
        prefs.saveServerConnection(url, "", "", "", true)
        repo.syncNow().getOrThrow()
        assertEquals("an old Hub is not sent a setting it would refuse", null, hub)
        assertEquals("Wood stove", phone())

        hub = "Answer in French"
        repo.syncNow().getOrThrow()
        until("both texts are kept the first time") { hub == "Answer in French\n\nWood stove" && phone() == hub }

        hub = "Changed on the web"
        repo.syncNow().getOrThrow()
        assertEquals("Changed on the web", phone())

        repo.saveAiInstructions("")
        until("clearing on the phone reaches the Hub") { hub == "" }
        repo.syncNow().getOrThrow()
        assertEquals("", phone())
    }

    @Test
    fun mergesInstructionsWithoutRepeatingThem() {
        assertEquals("a", mergeAiInstructions("a", ""))
        assertEquals("a", mergeAiInstructions("", "a"))
        assertEquals("a and b", mergeAiInstructions("a and b", "b"))
        assertEquals("a\n\nb", mergeAiInstructions("a", "b"))
    }
}
