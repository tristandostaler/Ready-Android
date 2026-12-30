package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AiMode
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.LocalAiPreset
import com.example.data.local.ReadyCalc
import com.example.data.local.ThemePreferences
import com.example.data.model.HubAiStatus
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.remote.AiTurnResult
import com.example.data.remote.HomeAssistantAuthClient
import com.example.data.remote.toolArguments
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ManualTexts
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** Whole turns of the assistant, against a scripted AI server and a small Hub. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AssistantTurnTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private lateinit var db: FieldsteadDatabase
    private lateinit var prefs: ThemePreferences
    private lateinit var repo: FieldsteadRepository
    private lateinit var server: HttpServer
    private val threads = Executors.newCachedThreadPool()

    /** What the model answers, round by round; the last one again when they run out. */
    private val script = ArrayDeque<String>()
    private val asked = CopyOnWriteArrayList<JSONObject>()
    private val hubCalls = CopyOnWriteArrayList<String>()
    private val hubChats = java.util.concurrent.ConcurrentHashMap<Long, JSONArray>()
    private val hubSettings = JSONObject().put("ai_model", "one")
    private val hold = CompletableDeferred<Unit>()

    @Before
    fun setUp() = runBlocking {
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
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = threads
            createContext("/v1/chat/completions") { x ->
                asked.add(JSONObject(String(x.requestBody.readBytes())))
                val s = if (script.size > 1) script.removeFirst() else script.first()
                x.responseHeaders.add("Content-Type", "text/event-stream")
                x.sendResponseHeaders(200, 0)
                if (s == HANG) runCatching { runBlocking { hold.await() } } else x.responseBody.write(s.toByteArray())
                runCatching { x.responseBody.close() }
            }
            createContext("/api") { x ->
                val body = String(x.requestBody.readBytes())
                val path = x.requestURI.path
                hubCalls.add("${x.requestMethod} $path")
                val chat = Regex("/api/chats/(\\d+).*").find(path)?.groupValues?.get(1)?.toLong()
                val (code, out) = when {
                    path == "/api/bootstrap" -> 200 to JSONObject().put("rev", "1").put("settings", hubSettings).put("data", JSONObject()).toString()
                    path == "/api/settings" -> 200 to hubSettings.apply { JSONObject(body).let { b -> b.keys().forEach { put(it, b.get(it)) } } }.toString()
                    path == "/api/chats" -> (hubChats.size + 50L).let { hubChats[it] = JSONArray(); 200 to """{"id":$it}""" }
                    chat != null && !hubChats.containsKey(chat) -> 404 to """{"error":"Not found"}"""
                    path.endsWith("/messages") -> {
                        hubChats[chat]!!.put(JSONObject().put("id", hubChats[chat]!!.length() + 1).put("role", "user").put("content", JSONObject(body).getString("text")))
                        200 to "event: text\ndata: {\"delta\":\"Hub says hi\"}\n\nevent: done\ndata: {\"changes\":0}\n\n"
                    }
                    chat != null -> 200 to JSONObject().put("messages", hubChats[chat]).toString()
                    else -> 404 to "{}"
                }
                x.sendResponseHeaders(code, out.toByteArray().size.toLong())
                x.responseBody.use { it.write(out.toByteArray()) }
            }
            start()
        }
    }

    @After
    fun tearDown() {
        hold.complete(Unit)
        runBlocking { prefs.disconnectServer() }
        server.stop(0)
        threads.shutdownNow()
        db.close()
    }

    private suspend fun mode(m: AiMode) = prefs.saveAiConfig(m, LocalAiPreset.OLLAMA, "http://127.0.0.1:${server.address.port}/v1", "test", "", "")
    private suspend fun connect() = prefs.saveServerConnection("http://127.0.0.1:${server.address.port}", "", "", "", false)

    private fun chunk(delta: JSONObject) = "data: ${JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta)))}\n\n"
    private fun says(text: String) = chunk(JSONObject().put("content", text)) + "data: [DONE]\n\n"
    private fun calls(vararg calls: Pair<String, String>) = calls.mapIndexed { i, (name, args) ->
        // All with the number 0, as some servers do.
        chunk(JSONObject().put("content", JSONObject.NULL).put("tool_calls", JSONArray().put(JSONObject().put("index", 0).put("id", "c$i").put("function", JSONObject().put("name", name).put("arguments", args)))))
    }.joinToString("") + "data: [DONE]\n\n"

    private suspend fun chat(text: String) = repo.prepareChatForMessage(null, text, emptyList(), HubAiStatus())
    private suspend fun ask(chat: Long, text: String, replace: Long? = null, partial: (Long) -> Unit = {}): Result<AiTurnResult> =
        repo.sendAssistantMessage(chat, text, emptyList(), "", ReadyDashboardMetrics.EMPTY, HubAiStatus(), replace, partial) { _, _, _, _ -> }.map { it.second }
    private suspend fun messages(chat: Long) = db.readyAiDao().getMessagesOnce(chat)
    private suspend fun here(col: String) = db.readyRecordDao().getAllForCollection(col).filter { !it.isDeleted }.map { JSONObject(it.payloadJson).put("id", it.recordId) }
    private fun toolAnswers(request: JSONObject) = request.getJSONArray("messages").let { a -> (0 until a.length()).map(a::getJSONObject) }.filter { it.getString("role") == "tool" }.map { JSONObject(it.getString("content")) }

    @Test
    fun `nulls and broken arguments do no harm`() = runBlocking {
        mode(AiMode.LOCAL)
        script += calls(
            "add_supply" to """{"name":"Rice","category":null,"location":null,"unit":null}""",
            "add_supply" to """{"name":"Bea""",
            "create_record" to """{"collection":"tasks"}""",
            "no_such_tool" to "{}"
        )
        script += says("Added rice.")
        val res = ask(chat("Add rice"), "Add rice").getOrThrow()
        val item = here("inventory").single()
        assertEquals("Rice / Other / pcs / ", "${item["name"]} / ${item["category"]} / ${item["unit"]} / ${item["location"]}")
        assertEquals(0, here("tasks").size)
        assertEquals(listOf("done", "error", "error", "error"), res.tools.map { it.status })
        assertEquals(1, res.changesCount)
        assertEquals("the model hears what went wrong", 3, toolAnswers(asked[1]).count { it.has("error") })
    }

    @Test
    fun `undo puts back only what the assistant changed`() = runBlocking {
        mode(AiMode.LOCAL)
        val id = repo.createRecordOfflineFirst("tasks", JSONObject().put("title", "One").put("notes", ""))
        script += calls("update_record" to """{"collection":"tasks","id":$id,"fields":{"title":"Two","due_date":"2030-01-01"}}""")
        script += says("Done.")
        val res = ask(chat("x"), "x").getOrThrow()
        repo.patchRecordOfflineFirst("tasks", id, JSONObject().put("notes", "Mine"))
        assertEquals("Two", here("tasks").single().getString("title"))
        repo.undoHubAiBatch(res.batchId!!).getOrThrow()
        val t = here("tasks").single()
        assertEquals("One / Mine", "${t["title"]} / ${t["notes"]}")
        assertTrue(t.isNull("due_date"))
    }

    @Test
    fun `an answer stopped after a change stays with its undo`() = runBlocking {
        mode(AiMode.LOCAL)
        script += calls("create_task" to """{"title":"Fill the tank"}""")
        script += HANG
        val chat = chat("x")
        var partial: Long? = null
        val turn = async(Dispatchers.Default) { ask(chat, "x") { partial = it } }
        while (asked.size < 2) kotlinx.coroutines.delay(20)
        turn.cancel()
        turn.join()
        val saved = messages(chat).last()
        assertEquals("assistant", saved.role)
        assertEquals(saved.id, partial)
        assertEquals("Add task", saved.parsedTools().single().label)
        repo.undoHubAiBatch(saved.batchId!!).getOrThrow()
        assertEquals(0, here("tasks").size)
    }

    @Test
    fun `an error in the middle of the answer is an error`() = runBlocking {
        mode(AiMode.LOCAL)
        script += "data: {\"error\":{\"message\":\"Out of memory\"}}\n\n"
        val chat = chat("x")
        assertEquals("Out of memory", ask(chat, "x").exceptionOrNull()?.message)
        assertEquals(listOf("user"), messages(chat).map { it.role })
        script.clear()
        script += "data: [DONE]\n\n"
        assertTrue(ask(chat, "x").isFailure)
    }

    @Test
    fun `a model that only looks things up is asked for an answer at the end`() = runBlocking {
        mode(AiMode.LOCAL)
        repeat(45) { repo.createRecordOfflineFirst("tasks", JSONObject().put("title", "Task $it")) }
        repeat(6) { script += calls("list_records" to """{"collection":"tasks","offset":${it * 40}}""") }
        script += says("You have 45 tasks.")
        val res = ask(chat("x"), "x").getOrThrow()
        assertEquals("You have 45 tasks.", res.text)
        assertEquals(0, res.changesCount)
        assertFalse(asked.last().has("tools"))
        val (first, second) = toolAnswers(asked[2])
        assertEquals("45 / 40 / 40", "${first["total"]} / ${first["count"]} / ${first["next_offset"]}")
        assertEquals("45 / 5 / false", "${second["total"]} / ${second["count"]} / ${second.has("next_offset")}")
        assertEquals("one card for each step", 6, res.tools.size)
    }

    @Test
    fun `a chat deleted on the hub goes on in a new one`() = runBlocking {
        connect()
        mode(AiMode.HUB)
        val chat = chat("First")
        ask(chat, "First").getOrThrow()
        val old = db.readyAiDao().getChat(chat)!!.hubChatId!!
        hubChats[99L] = JSONArray(); hubChats.remove(old)
        ask(chat, "Second").getOrThrow()
        val new = db.readyAiDao().getChat(chat)!!.hubChatId!!
        assertTrue(new != old)
        val sent = hubChats[new]!!.getJSONObject(0).getString("content")
        assertTrue(sent, sent.contains("Me: First") && sent.endsWith("Second"))
        assertEquals(4, messages(chat).size)
    }

    @Test
    fun `a chat of another hub is never cut or continued`() = runBlocking {
        connect()
        mode(AiMode.HUB)
        val chat = chat("Mine")
        ask(chat, "Mine").getOrThrow()
        val id = db.readyAiDao().getChat(chat)!!.hubChatId!!
        // Under the same number: someone else's.
        hubChats[id] = JSONArray().put(JSONObject().put("id", 7).put("role", "user").put("content", "Theirs"))
        ask(chat, "Mine again", replace = messages(chat).first().id).getOrThrow()
        assertTrue(hubCalls.none { it.startsWith("DELETE") })
        assertEquals("Theirs", hubChats[id]!!.getJSONObject(0).getString("content"))
        assertEquals(1, hubChats[id]!!.length())
        repo.disconnectServer()
        assertNull(db.readyAiDao().getChat(chat)!!.hubChatId)
    }

    @Test
    fun `the hub's model is the hub's own setting`() = runBlocking {
        connect()
        repo.syncNow().getOrThrow()
        assertEquals("one", repo.aiConfig.first().hubModel)
        repo.saveHubModel("two")
        repo.syncNow().getOrThrow()
        assertEquals("two", hubSettings.getString("ai_model"))
        assertEquals("two", repo.aiConfig.first().hubModel)
    }

    @Test
    fun `small rules`() {
        assertNull(toolArguments("""{"a":"""))
        assertEquals(0, toolArguments("")!!.length())
        val a = toolArguments("""{"x":null,"fields":{"notes":null}}""")!!
        assertFalse(a.has("x"))
        assertTrue(a.getJSONObject("fields").has("notes"))

        assertEquals("http://[fd00::5]:8123", HomeAssistantAuthClient.extractHaOrigin("http://[fd00::5]:8123/lovelace"))
        assertEquals("https://ha.example.com", HomeAssistantAuthClient.extractHaOrigin("https://ha.example.com/lovelace"))

        listOf("", null, "2028-02-29", " 2027-01-31 ").forEach { assertFalse("$it", ReadyDateUtil.isBadDate(it)) }
        listOf("2027-02-30", "31/01/2027", "2027-1-3", "soon").forEach { assertTrue(it, ReadyDateUtil.isBadDate(it)) }

        listOf("manual_12", "doc_12", "manual_-3", "doc_-3").forEach { assertEquals(it, ManualTexts.nameOf(ManualTexts.idOf(it))) }

        // From the table of the US weather service.
        assertEquals(105.0, ReadyCalc.heatIndexF(95.0, 50.0), 1.0)
        assertEquals(80.0, ReadyCalc.heatIndexF(80.0, 40.0), 1.0)
        assertTrue(ReadyCalc.heatIndexF(60.0, 50.0) < 62)
    }

    private companion object { const val HANG = "hang" }
}
