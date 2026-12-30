package com.example

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FieldsteadDatabase
import com.example.data.local.ThemePreferences
import com.example.data.model.ReadyCollections
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.StandInPhones
import com.example.nearby.StandInMessage
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URL
import java.util.UUID
import kotlin.random.Random

/**
 * Phones that share their changes by way of one that stands in for the Hub, and then find the Hub again. With READY_HUB_DIR set to a checkout of the Hub
 * (after `npm install`), the same runs against the real server instead of the small one here.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StandInTest {
    @get:Rule val folder = TemporaryFolder()
    private val app = ApplicationProvider.getApplicationContext<Context>()
    private val prefs = ThemePreferences(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var hub: Hub
    private val phones = mutableListOf<Phone>()

    private interface Hub { val url: String; fun stop() }

    /** What the Hub does with records, as far as this needs it. */
    private class SmallHub : Hub {
        val rows = LinkedHashMap<String, LinkedHashMap<Long, JSONObject>>()
        val log = mutableListOf<JSONObject>()
        val settings = JSONObject().put("household_name", "Us")
        val photos = LinkedHashMap<Long, ByteArray>()
        var next = 10L; var clock = 1000L
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/api") { x ->
                val body = x.requestBody.readBytes()
                val (code, answer) = synchronized(this@SmallHub) { runCatching { answer(x.requestMethod, x.requestURI.path.removePrefix("/api/").split('/'), body, x.requestHeaders.getFirst("x-batch") ?: UUID.randomUUID().toString(), x.requestHeaders.getFirst("x-create-once") != null) }.getOrElse { 500 to "$it".toByteArray() } }
                x.sendResponseHeaders(code, answer.size.toLong().let { if (it == 0L) -1 else it }); x.responseBody.use { it.write(answer) }
            }
            start()
        }
        override val url = "http://127.0.0.1:${server.address.port}"
        override fun stop() = server.stop(0)
        private fun now() = "2026-01-01T00:00:00.%06dZ".format(++clock)
        private fun note(batch: String, c: String, id: Long, op: String) { log += JSONObject().put("batch", batch).put("collection", c).put("record_id", id).put("op", op) }
        fun answer(method: String, path: List<String>, body: ByteArray, batch: String, once: Boolean): Pair<Int, ByteArray> {
            fun ok(o: Any) = 200 to o.toString().toByteArray()
            fun json() = JSONObject(String(body))
            return when {
                path[0] == "bootstrap" -> ok(JSONObject().put("settings", settings).put("rev", "r$clock").put("at", 1_000_000 + ++clock).put("data", JSONObject().apply { ReadyCollections.ALL_SYNCED.forEach { put(it, JSONArray(rows[it].orEmpty().values.toList())) } }))
                path[0] == "meta" -> ok(JSONObject().put("collections", JSONObject().put("inventory", JSONObject().put("fields", JSONObject(INVENTORY.associateWith { JSONObject() })))))
                path[0] == "changes" -> ok(JSONObject().put("rev", "r$clock"))
                path[0] == "standin" -> ok(JSONObject().put("key", "ab".repeat(32)))
                path[0] == "history" -> ok(JSONArray(log.filter { it.getString("batch") == path[1] }))
                path[0] == "settings" -> { json().let { j -> j.keys().forEach { settings.put(it, j.get(it)) } }; note(batch, "settings", 0, "update"); ok(settings) }
                path[0] == "photos" && method == "POST" -> { val id = photos.entries.firstOrNull { it.value.contentEquals(body) }?.key ?: ++next; photos[id] = body; ok(JSONObject().put("id", id)) }
                path[0] == "photos" -> 200 to photos.getValue(path[1].toLong())
                path[0] == "c" && method == "POST" -> {
                    val old = log.firstOrNull { it.getString("batch") == batch && it.getString("op") == "create" }
                    if (once && old != null) return rows[path[1]]?.get(old.getLong("record_id"))?.let(::ok) ?: (410 to "{\"code\":\"DELETED\"}".toByteArray())
                    val id = ++next; val at = now()
                    val o = json(); if (path[1] == "inventory") o.keys().asSequence().toList().forEach { if (it !in INVENTORY) o.remove(it) }; listOf("qty", "target_qty", "calories_per_unit", "location", "notes", "done", "interval_days", "due_date", "photo_id").forEach { if (!o.has(it)) o.put(it, JSONObject.NULL) }
                    o.put("id", id).put("created_at", at).put("updated_at", at)
                    rows.getOrPut(path[1]) { LinkedHashMap() }[id] = o; note(batch, path[1], id, "create"); ok(o)
                }
                path[0] == "c" -> {
                    val c = rows.getOrPut(path[1]) { LinkedHashMap() }; val id = path[2].toLong()
                    val o = c[id] ?: return 404 to "{}".toByteArray()
                    if (method == "DELETE") { c.remove(id); note(batch, path[1], id, "delete"); if (path[1] == "lists") rows["list_items"]?.values?.removeAll { it.optLong("list_id") == id }; return ok(JSONObject()) }
                    json().let { j ->
                        // A recurring task that is done starts anew.
                        if (path[1] == "tasks" && j.optBoolean("done") && o.optInt("interval_days") > 0) j.put("done", false).put("due_date", "2027-01-01")
                        j.keys().forEach { if (path[1] != "inventory" || it in INVENTORY) o.put(it, j.get(it)) }
                    }
                    o.put("updated_at", now()); note(batch, path[1], id, "update"); ok(o)
                }
                else -> 404 to "{}".toByteArray()
            }
        }
    }

    private companion object { val INVENTORY = listOf("name", "category", "qty", "target_qty", "calories_per_unit", "location", "notes", "photo_id") }

    private class RealHub(dir: File, data: File) : Hub {
        private val port = ServerSocket(0).use { it.localPort }
        private val process = ProcessBuilder("node", "server/index.mjs").directory(dir).redirectErrorStream(true).redirectOutput(File(data, "log.txt"))
            .apply { environment().let { it["DATA_DIR"] = data.path; it["PORT"] = "$port"; it["APP_SYNC"] = "0"; it["ALERTS_SYNC"] = "0" } }.start()
        override val url = "http://127.0.0.1:$port"
        init { val end = System.currentTimeMillis() + 20_000; while (runCatching { URL("$url/api/changes").readText() }.isFailure) { check(System.currentTimeMillis() < end && process.isAlive) { File(data, "log.txt").readText() }; Thread.sleep(50) } }
        override fun stop() { process.destroy(); process.waitFor() }
    }

    /** A phone with a database and files of its own. All have the same settings. */
    private inner class Phone(val name: String) {
        private val dir = folder.newFolder()
        private val context = object : ContextWrapper(app) {
            override fun getApplicationContext() = this
            override fun getFilesDir() = File(dir, "files").apply { mkdirs() }
            override fun getCacheDir() = File(dir, "cache").apply { mkdirs() }
            override fun getNoBackupFilesDir() = File(dir, "nobackup").apply { mkdirs() }
        }
        val db = Room.inMemoryDatabaseBuilder(app, FieldsteadDatabase::class.java).build()
        val repo = FieldsteadRepository(
            context, db, db.survivalGuideDao(), db.readyRecordDao(), db.pendingMutationDao(), db.syncConflictDao(),
            db.cachedSnapshotDao(), db.readyAiDao(), db.recordHistoryDao(), db.documentAttachmentDao(), prefs
        )
        val standIn get() = repo.standIn
        init { phones += this }

        suspend fun sync(first: Boolean = false) = repo.syncNow(first).getOrThrow()
        suspend fun rows(c: String) = db.readyRecordDao().getAllForCollection(c).filter { !it.isDeleted }.associate { it.recordId to JSONObject(it.payloadJson) }
        suspend fun names(c: String) = rows(c).values.map { it.optString("name").ifEmpty { it.optString("title").ifEmpty { it.optString("text") } } }.sorted()
        suspend fun id(c: String, name: String) = rows(c).entries.first { (_, o) -> name in listOf(o.optString("name"), o.optString("title"), o.optString("text")) }.key
        suspend fun get(c: String, name: String) = rows(c).getValue(id(c, name))
        suspend fun add(c: String, vararg f: Pair<String, Any>) = repo.createRecordOfflineFirst(c, JSONObject(f.toMap()))
        suspend fun edit(c: String, name: String, vararg f: Pair<String, Any>) { delay(2); repo.patchRecordOfflineFirst(c, id(c, name), JSONObject(f.toMap())) }
        suspend fun delete(c: String, name: String) { repo.deleteRecordOfflineFirst(c, id(c, name)); standIn.noteDeleted() }
        suspend fun pending() = db.pendingMutationDao().getAllOrdered()
        /** For the message of a failure: what this phone knows of a record. */
        suspend fun about(c: String, name: String): String {
            val all = db.readyRecordDao().getAllForCollection(c).filter { JSONObject(it.payloadJson).optString("name") == name }
            return "\n$name on ${this.name}: " + all.map { r -> "${r.recordId} gone=${r.isDeleted} dirty=${r.isDirty} ${r.payloadJson}\n  base ${r.basePayloadJson}\n  waiting ${pending().filter { it.recordId == r.recordId }.map { "${it.op} ${it.batchId} ${it.payloadJson} ${it.lastError}" }}\n  seen ${JSONObject(db.cachedSnapshotDao().getSnapshot("standin")?.payloadJson ?: "{}").optJSONObject("seen")?.optJSONArray("$c:${r.recordId}")}" }.joinToString()
        }
        suspend fun conflicts() = db.syncConflictDao().getAll()
        /** This phone asks [other], which stands in. */
        suspend fun meet(other: Phone) = standIn.exchange { ask -> StandInMessage.of(other.standIn.answer(StandInMessage.of(ask.bytes())).bytes()) }
    }

    @Before fun setUp() = runBlocking {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = ShadowNetworkCapabilities.newInstance()
        shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
        hub = System.getenv("READY_HUB_DIR")?.let { RealHub(File(it), folder.newFolder()) } ?: SmallHub()
        prefs.saveServerConnection(hub.url, "", "", "", false)
    }
    @After fun tearDown() = runBlocking { scope.cancel(); prefs.disconnectServer(); phones.forEach { it.db.close() }; hub.stop() }

    /** Someone at the Hub itself. */
    private fun atHub(method: String, path: String, vararg f: Pair<String, Any>): String = (URL("${hub.url}/api/$path").openConnection() as HttpURLConnection).run {
        // Java's own client knows no PATCH.
        if (method == "PATCH") okhttp3.OkHttpClient().newCall(okhttp3.Request.Builder().url(url).patch(okhttp3.RequestBody.create(null, JSONObject(f.toMap()).toString().toByteArray())).header("content-type", "application/json").build()).execute().use { it.body!!.string() }
        else { requestMethod = method; if (f.isNotEmpty()) { doOutput = true; setRequestProperty("content-type", "application/json"); outputStream.use { it.write(JSONObject(f.toMap()).toString().toByteArray()) } }; inputStream.bufferedReader().readText() }
    }
    private fun hubRows(c: String) = JSONObject(atHub("GET", "bootstrap")).getJSONObject("data").getJSONArray(c).let { a -> (0 until a.length()).map(a::getJSONObject) }
    private fun hubNames(c: String) = hubRows(c).map { it.optString("name").ifEmpty { it.optString("title").ifEmpty { it.optString("text") } } }.sorted()

    private suspend fun family(vararg names: String): List<Phone> = names.map { Phone(it) }.onEach { it.sync(first = true) }
    private suspend fun allBack(vararg p: Phone) {
        p.forEach { it.sync() }; p.forEach { it.sync() }
        for (x in p) { assertEquals(x.name, emptyList<String>(), x.conflicts().map { it.recordTitle + it.diffFieldsJson }); assertEquals(x.name, emptyList<String>(), x.pending().map { "${it.op} ${it.collection}:${it.recordId} ${it.payloadJson} ${it.lastError}" }) }
        for (c in listOf("inventory", "lists", "list_items", "tasks", "members", "waypoints")) p.forEach { assertEquals("${it.name} $c", hubNames(c), it.names(c)) }
    }

    @Test fun newThingsReachEveryPhoneAndTheHubOnce() = runBlocking {
        val (a, b, c) = family("A", "B", "C")
        val list = a.add("lists", "name" to "Go bag")
        a.add("list_items", "list_id" to list, "name" to "Torch")
        b.add("inventory", "name" to "Rice", "qty" to 5, "category" to "Food")
        b.meet(a); c.meet(a); b.meet(a)
        for (p in listOf(a, b, c)) {
            assertEquals(p.name, listOf("Go bag"), p.names("lists")); assertEquals(p.name, listOf("Rice"), p.names("inventory"))
            assertEquals(p.name, p.id("lists", "Go bag"), p.get("list_items", "Torch").getLong("list_id"))
        }
        // Something new under something of another phone, which the Hub does not know either.
        c.add("list_items", "list_id" to c.id("lists", "Go bag"), "name" to "Knife")
        c.meet(a); b.meet(a)
        assertEquals(listOf("Knife", "Torch"), b.names("list_items"))
        allBack(b, c, a)
        assertEquals(listOf("Go bag"), hubNames("lists")); assertEquals(listOf("Knife", "Torch"), hubNames("list_items")); assertEquals(listOf("Rice"), hubNames("inventory"))
        val id = hubRows("lists").single().getLong("id")
        hubRows("list_items").forEach { assertEquals(id, it.getLong("list_id")) }
    }

    @Test fun changesOfTheSameRecordAreJoined() = runBlocking {
        atHub("POST", "c/inventory", "name" to "Rice", "qty" to 5, "location" to "Cellar", "category" to "Food")
        val (a, b) = family("A", "B")
        a.edit("inventory", "Rice", "qty" to 3)
        b.edit("inventory", "Rice", "location" to "Attic")
        b.meet(a)
        for (p in listOf(a, b)) p.get("inventory", "Rice").let { assertEquals(p.name, 3, it.getInt("qty")); assertEquals(p.name, "Attic", it.getString("location")) }
        // The same field: the newer one counts, and the other is in the history.
        b.edit("inventory", "Rice", "qty" to 2); a.edit("inventory", "Rice", "qty" to 1)
        b.meet(a)
        for (p in listOf(a, b)) assertEquals(p.name, 1, p.get("inventory", "Rice").getInt("qty"))
        assertTrue(b.db.recordHistoryDao().getRecent().any { it.source == "nearby" && JSONObject(it.previousJson).optInt("qty") == 2 && JSONObject(it.afterJson).optInt("qty") == 1 })
        allBack(a, b)
        assertEquals(1, hubRows("inventory").single().getInt("qty")); assertEquals("Attic", hubRows("inventory").single().getString("location"))
    }

    @Test fun whatTheHubsUsersChangedAfterwardsStays() = runBlocking {
        atHub("POST", "c/inventory", "name" to "Rice", "qty" to 5, "category" to "Food")
        val (a, b, c) = family("A", "B", "C")
        a.edit("inventory", "Rice", "qty" to 3)
        a.add("inventory", "name" to "Salt", "qty" to 1, "category" to "Food")
        a.repo.savePlanSettings(JSONObject().put("household_name", "Ours"), sync = false)
        b.meet(a); c.meet(a)
        b.edit("inventory", "Salt", "location" to "Shelf")
        b.meet(a)
        a.sync()
        for (r in hubRows("inventory")) atHub("PATCH", "c/inventory/${r.getLong("id")}", "qty" to 77)
        atHub("PATCH", "settings", "household_name" to "The house")
        // B has what A brought; C an earlier version of the salt.
        allBack(b, c, a)
        assertEquals(listOf(77, 77), hubRows("inventory").map { it.getInt("qty") })
        assertEquals("Shelf", hubRows("inventory").first { it.getString("name") == "Salt" }.getString("location"))
        assertEquals("The house", JSONObject(atHub("GET", "bootstrap")).getJSONObject("settings").getString("household_name"))
    }

    @Test fun anEarlierVersionIsBroughtFirst() = runBlocking {
        val (a, b, c) = family("A", "B", "C")
        a.add("inventory", "name" to "Salt", "qty" to 1, "category" to "Food")
        b.meet(a); c.meet(a)
        b.edit("inventory", "Salt", "qty" to 2, "location" to "Shelf"); b.meet(a)
        c.sync()
        assertEquals(1, hubRows("inventory").single().getInt("qty"))
        atHub("PATCH", "c/inventory/${hubRows("inventory").single().getLong("id")}", "notes" to "Sea salt")
        allBack(a, b, c)
        hubRows("inventory").single().let { assertEquals(2, it.getInt("qty")); assertEquals("Shelf", it.getString("location")); assertEquals("Sea salt", it.getString("notes")) }
    }

    @Test fun aRecurringTaskIsDoneOnce() = runBlocking {
        atHub("POST", "c/tasks", "title" to "Test the generator", "interval_days" to 30, "due_date" to "2026-01-05")
        val (a, b) = family("A", "B")
        a.edit("tasks", "Test the generator", "done" to true)
        b.meet(a)
        assertTrue(b.get("tasks", "Test the generator").getBoolean("done"))
        a.sync()
        val due = hubRows("tasks").single().getString("due_date")
        assertFalse(due == "2026-01-05")
        allBack(b, a)
        hubRows("tasks").single().let { assertFalse(it.getBoolean("done")); assertEquals(due, it.getString("due_date")) }
    }

    @Test fun deletedThingsStayDeleted() = runBlocking {
        atHub("POST", "c/inventory", "name" to "Old", "qty" to 1, "category" to "Food"); atHub("POST", "c/inventory", "name" to "Wanted", "qty" to 1, "category" to "Food")
        val (a, b, c) = family("A", "B", "C")
        a.add("waypoints", "name" to "Wrong", "lat" to 1.0, "lon" to 2.0)
        b.meet(a); c.meet(a)
        b.delete("waypoints", "Wrong"); b.delete("inventory", "Old"); b.delete("inventory", "Wanted")
        a.edit("inventory", "Wanted", "qty" to 9)
        b.meet(a); c.meet(a); b.meet(a)
        for (p in listOf(a, b, c)) { assertEquals(p.name, emptyList<String>(), p.names("waypoints")); assertEquals(p.name, listOf("Wanted"), p.names("inventory")) }
        allBack(c, b, a)
        assertEquals(emptyList<String>(), hubNames("waypoints")); assertEquals(listOf("Wanted"), hubNames("inventory")); assertEquals(9, hubRows("inventory").single().getInt("qty"))
    }

    @Test fun aNewThingDeletedHereWhileAnotherPhoneBroughtItIsDeletedThere() = runBlocking {
        val (a, b) = family("A", "B")
        a.add("waypoints", "name" to "Wrong", "lat" to 1.0, "lon" to 2.0)
        b.meet(a)
        b.delete("waypoints", "Wrong")
        a.sync()
        assertEquals(listOf("Wrong"), hubNames("waypoints"))
        allBack(b, a)
        assertEquals(emptyList<String>(), hubNames("waypoints"))
    }

    @Test fun theNewerPlanOfTheHubGoesFromPhoneToPhone() = runBlocking {
        atHub("POST", "c/inventory", "name" to "Rice", "qty" to 5, "location" to "Cellar", "category" to "Food"); atHub("POST", "c/inventory", "name" to "Gone", "qty" to 1, "category" to "Food")
        val (a, b) = family("A", "B")
        atHub("PATCH", "c/inventory/${hubRows("inventory").first { it.getString("name") == "Rice" }.getLong("id")}", "location" to "Garage")
        atHub("DELETE", "c/inventory/${hubRows("inventory").first { it.getString("name") == "Gone" }.getLong("id")}")
        atHub("POST", "c/inventory", "name" to "New", "qty" to 1, "category" to "Food")
        a.edit("inventory", "Rice", "qty" to 4)
        b.sync()
        // Either may be the one with the older copy.
        b.meet(a)
        for (p in listOf(a, b)) { assertEquals(p.name, listOf("New", "Rice"), p.names("inventory")); p.get("inventory", "Rice").let { assertEquals("Garage", it.getString("location")); assertEquals(4, it.getInt("qty")) } }
        a.sync()
        a.meet(b)
        assertEquals("what A brought is no longer to be sent by B", 0, b.pending().size)
        allBack(a, b)
        assertEquals(4, hubRows("inventory").first { it.getString("name") == "Rice" }.getInt("qty"))
    }

    @Test fun whatOnlyAPhoneKeepsIsNotInTheWay() = runBlocking {
        atHub("POST", "c/inventory", "name" to "Rice", "qty" to 5, "category" to "Food")
        val (a, b) = family("A", "B")
        a.edit("inventory", "Rice", "barcode" to "123")
        a.sync(); assertEquals(0, a.pending().size)
        a.edit("inventory", "Rice", "barcode" to "124", "qty" to 4)
        b.edit("inventory", "Rice", "notes" to "Basmati")
        b.meet(a)
        for (p in listOf(a, b)) p.get("inventory", "Rice").let { assertEquals(p.name, 4, it.getInt("qty")); assertEquals(p.name, "Basmati", it.getString("notes")) }
        assertEquals("124", a.get("inventory", "Rice").getString("barcode")); assertFalse(b.get("inventory", "Rice").has("barcode"))
        allBack(b, a)
        assertEquals("124", a.get("inventory", "Rice").getString("barcode"))
    }

    @Test fun picturesGoAlong() = runBlocking {
        val (a, b) = family("A", "B")
        val photo = a.repo.photos.add(Bitmap.createBitmap(60, 40, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) })
        a.add("inventory", "name" to "Stove", "qty" to 1, "category" to "Food", "photo_id" to photo)
        val bytes = a.repo.photos.file(photo)!!.readBytes()
        b.meet(a)
        assertTrue(bytes.contentEquals(b.repo.photos.file(b.get("inventory", "Stove").getLong("photo_id"))!!.readBytes()))
        a.sync()
        allBack(b, a)
        val id = hubRows("inventory").single().getLong("photo_id")
        assertTrue(id > 0); assertEquals(id, b.get("inventory", "Stove").getLong("photo_id"))
    }

    @Test fun anAnswerThatGotLostMakesNoDouble() = runBlocking {
        val (a) = family("A")
        a.add("inventory", "name" to "Rice", "qty" to 5, "category" to "Food")
        val m = a.pending().single()
        URL("${hub.url}/api/c/inventory").openConnection().run { this as HttpURLConnection; requestMethod = "POST"; doOutput = true; setRequestProperty("content-type", "application/json"); setRequestProperty("x-batch", m.batchId); outputStream.use { it.write(m.payloadJson.toByteArray()) }; inputStream.readBytes() }
        a.edit("inventory", "Rice", "qty" to 6)
        allBack(a)
        assertEquals(6, hubRows("inventory").single().getInt("qty"))
    }

    /** Whatever phones do, in whatever order they meet and find the Hub: nothing twice, nothing lost, and all the same in the end. */
    @Test fun anyOrderEndsTheSame() = runBlocking {
        val from = System.getenv("READY_SEED")?.toInt() ?: 1
        for (seed in from until from + (System.getenv("READY_SEEDS")?.toInt() ?: 6)) {
            val r = Random(seed)
            val family = family("A", "B", "C")
            var n = 0
            val made = HashSet<String>(); val deleted = HashSet<String>()
            val steps = StringBuilder("seed $seed: ")
            repeat(45) {
                val p = family[r.nextInt(3)]
                val known = p.names("inventory").filter { it.startsWith("s$seed ") }
                when (r.nextInt(10)) {
                    0, 1, 2 -> { val x = "s$seed ${n++}"; made += x; p.add("inventory", "name" to x, "qty" to 1, "category" to "Food"); steps.append("${p.name}+$x ") }
                    3, 4, 5 -> known.randomOrNull(r)?.let { x -> val f = listOf("qty", "target_qty", "calories_per_unit").random(r); p.edit("inventory", x, f to r.nextInt(2, 99)); steps.append("${p.name}~$x.$f ") }
                    6 -> known.randomOrNull(r)?.let { x -> deleted += x; p.delete("inventory", x); steps.append("${p.name}-$x ") }
                    7, 8 -> { val o = family[r.nextInt(3)]; if (o !== p) { p.meet(o); steps.append("${p.name}>${o.name} ") } }
                    else -> { p.sync(); steps.append("${p.name}^ ") }
                }
            }
            // The user settles what is left to them.
            repeat(4) { family.forEach { p -> p.sync(); p.conflicts().forEach { c -> steps.append("${p.name}?${c.recordTitle}${c.diffFieldsJson} "); p.repo.resolveConflictUseHub(c.id) } } }
            val names = hubNames("inventory").filter { it.startsWith("s$seed ") }
            assertEquals("$steps", names.distinct(), names)
            assertEquals("$steps", emptySet<String>(), made - deleted - names.toSet())
            for (p in family) {
                assertEquals("$steps ${p.name}", 0, p.pending().size)
                assertEquals("$steps ${p.name}", names, p.names("inventory").filter { it.startsWith("s$seed ") })
                hubRows("inventory").forEach { h -> val o = p.get("inventory", h.getString("name")); for (f in listOf("qty", "target_qty", "calories_per_unit")) assertEquals("$steps ${p.name} $f $h ${p.about("inventory", h.getString("name"))}", h.opt(f)?.toString()?.toDoubleOrNull(), o.opt(f)?.toString()?.toDoubleOrNull()) }
            }
            // Those that met last before the Hub came have the same without it.
        }
    }

    /** Without the Hub, all agree once each met the one that stands in twice. */
    @Test fun phonesAgreeWithoutTheHub() = runBlocking {
        val from = System.getenv("READY_SEED")?.toInt() ?: 100
        for (i in 1..4) atHub("POST", "c/inventory", "name" to "h$i", "qty" to 1, "category" to "Food")
        for (seed in from until from + (System.getenv("READY_SEEDS")?.toInt() ?: 6)) {
            val r = Random(seed)
            val family = family("A", "B", "C"); val (a, b, c) = family
            val steps = StringBuilder("seed $seed: ")
            repeat(30) {
                val p = family[r.nextInt(3)]
                val x = p.names("inventory").randomOrNull(r)
                val what = r.nextInt(8)
                steps.append("${p.name}$what$x ")
                when (what) {
                    0, 1 -> p.add("inventory", "name" to "s$seed $it", "qty" to 1, "category" to "Food")
                    2, 3, 4 -> if (x != null) p.edit("inventory", x, listOf("qty", "target_qty", "calories_per_unit").random(r) to r.nextInt(2, 99))
                    5 -> if (x != null) p.delete("inventory", x)
                    else -> if (p !== a) p.meet(a)
                }
            }
            repeat(2) { b.meet(a); c.meet(a) }
            suspend fun plan(p: Phone) = p.rows("inventory").values.map { o -> listOf("name", "qty", "target_qty", "calories_per_unit").joinToString { o.opt(it)?.toString()?.replace(".0", "") ?: "null" } }.sorted()
            for (p in listOf(b, c)) if (plan(p) != plan(a)) {
                val names = ((plan(p) - plan(a).toSet()) + (plan(a) - plan(p).toSet())).map { it.substringBefore(",") }.distinct()
                throw AssertionError("$steps" + names.map { family.map { f -> f.about("inventory", it) } })
            }
        }
    }

    // ---------------- Over the network ----------------

    private fun over(p: Phone, state: kotlinx.coroutines.flow.MutableStateFlow<com.example.data.repository.StandInHelper> = kotlinx.coroutines.flow.MutableStateFlow(com.example.data.repository.StandInHelper())) =
        StandInPhones(app, scope, p.repo, p.standIn, prefs, { p.repo.messenger.nearby }, state, background = {}, announce = false)

    @Test fun phonesFindTheOneThatStandsInByItsAddress() = runBlocking {
        val (a, b, s) = family("A", "B", "Stranger")
        s.standIn.setKey("cd".repeat(32))
        hub.stop()
        a.add("inventory", "name" to "Rice", "qty" to 5, "category" to "Food")
        val host = over(a); val guest = over(b)
        host.start()
        while (host.state.value.port == 0) { assertEquals("", host.state.value.problem); delay(20) }
        guest.typed.value = "127.0.0.1:${host.state.value.port}"
        assertTrue(guest.helper.value.problem, guest.look())
        assertEquals(listOf("Rice"), b.names("inventory"))
        assertTrue(guest.helper.value.at > 0); assertEquals(1, host.state.value.guests.size)
        // A phone of another Hub, on the same network.
        val stranger = over(s).apply { typed.value = guest.typed.value }
        assertFalse(stranger.look()); assertTrue(stranger.helper.value.problem.isNotEmpty()); assertEquals(emptyList<String>(), s.names("inventory"))
        assertEquals("a stranger is nobody here", 1, host.state.value.guests.size)
        host.stop()
        while (host.state.value.on) delay(20)
        assertFalse(guest.look())
        assertNotNull(b.standIn.key())
        b.standIn.forget(); assertNull(b.standIn.key())
    }
}
