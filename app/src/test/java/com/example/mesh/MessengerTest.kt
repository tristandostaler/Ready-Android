package com.example.mesh

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ChatMessage
import com.example.data.local.MessageStore
import com.example.data.local.MessagingSettings
import com.example.data.local.Sent
import com.example.data.local.ServerConfig
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import com.example.data.repository.Chats
import com.example.data.repository.HubVault
import com.example.data.repository.MeshPlace
import com.example.data.repository.MeshRules
import com.example.data.repository.MessageIds
import com.example.data.repository.Messenger
import com.example.data.repository.PeoplePositions
import com.example.data.repository.PersonPosition
import com.example.data.repository.PositionFix
import com.example.data.repository.RadioState
import com.example.data.repository.Route
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress

/** Messages and positions between phones: by the Hub, by radio, and when one of them fails. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MessengerTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = FakeAir()
    @After fun end() { scope.cancel(); hub?.server?.stop(0) }
    private var hub: FakeHub? = null

    /** The Hub's `server/messages.mjs`, as far as phones need it. */
    private class FakeHub {
        val devices = LinkedHashMap<String, JSONObject>()
        val messages = mutableListOf<JSONObject>()
        val files = HashMap<String, Pair<JSONObject, ByteArray>>()
        val people = LinkedHashMap<String, JSONObject>()
        val key = "11".repeat(16)
        /** Seconds since each person was heard from. */
        val ago = HashMap<String, Long>()
        private var rev = 0L
        val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/api") { x ->
                val body = x.requestBody.readBytes()
                val (code, answer) = synchronized(this@FakeHub) { runCatching { answer(x.requestMethod, x.requestURI.path.removePrefix("/api"), x.requestURI.query.orEmpty(), body) }.getOrElse { 500 to "{}".toByteArray() } }
                x.sendResponseHeaders(code, answer.size.toLong().let { if (it == 0L) -1 else it })
                x.responseBody.use { it.write(answer) }
            }
            start()
        }
        val url = "http://127.0.0.1:${server.address.port}"

        private fun who() = JSONArray(devices.values.map { d -> JSONObject().put("name", d.getString("name")).put("ago", ago[d.getString("name")] ?: 0).put("radio", d.optString("mesh_key").ifEmpty { JSONObject.NULL }).put("radio_name", d.optString("mesh_name").ifEmpty { JSONObject.NULL }) })
        private fun channel() = JSONObject().put("name", "Family").put("key", key)
        private fun answer(method: String, path: String, query: String, body: ByteArray): Pair<Int, ByteArray> {
            fun ok(o: JSONObject) = 200 to o.toString().toByteArray()
            return when {
                path.startsWith("/people/") -> { val id = path.substringAfterLast('/'); if (method == "PUT") people[id] = JSONObject(String(body)) else people.remove(id); ok(JSONObject()) }
                path.startsWith("/messages/devices/") -> { val id = path.substringAfterLast('/'); if (method == "PUT") devices[id] = JSONObject(String(body)) else devices.remove(id); ok(JSONObject().put("people", who()).put("channel", channel())) }
                path == "/messages/files" -> { val id = "%032x".format(files.size + 1); val f = JSONObject().put("id", id).put("name", query.substringAfter("name=")).put("mime", "image/jpeg").put("size", body.size); files[id] = f to body; ok(f) }
                path.startsWith("/messages/files/") -> 200 to files.getValue(path.substringAfterLast('/')).second
                method == "POST" -> {
                    val b = JSONObject(String(body))
                    val d = devices[b.getString("device")] ?: return 409 to "{}".toByteArray()
                    val from = b.optString("from").ifEmpty { d.getString("name") }
                    val to = b.optString("to").ifEmpty { null }
                    val f = b.optString("file").ifEmpty { null }?.let { files.getValue(it).first }
                    val uid = MessageIds.uid(from, to != null, b.getLong("time"), if (f != null) "file:${b.getString("file_tag")}" else b.getString("text"))
                    val old = messages.find { it.getString("uid") == uid }
                    if (old == null || f != null && f.getInt("size") > old.getJSONObject("file").getInt("size")) {
                        messages.remove(old)
                        messages += JSONObject().put("rev", ++rev).put("uid", uid).put("from", from).put("to", to ?: JSONObject.NULL).put("time", b.getLong("time")).put("text", b.optString("text")).put("via", b.optString("via", "hub"))
                            .put("file", f?.let { JSONObject(it.toString()).put("tag", b.getString("file_tag")) } ?: JSONObject.NULL)
                    }
                    ok(JSONObject())
                }
                else -> {
                    val q = query.split('&').associate { it.substringBefore('=') to it.substringAfter('=') }
                    val me = MessageIds.personKey((devices[q["device"]] ?: return 409 to "{}".toByteArray()).getString("name"))
                    val mine = messages.filter { it.getLong("rev") > q.getValue("after").toLong() && (it.isNull("to") || MessageIds.personKey(it.getString("to")) == me || MessageIds.personKey(it.getString("from")) == me) }
                    ok(JSONObject().put("rev", rev).put("more", false).put("messages", JSONArray(mine)).put("people", who()).put("channel", channel()))
                }
            }
        }
    }

    private inner class Phone(val name: String, val radio: FakeRadio?, val hubUrl: String? = null, route: Route = Route.AUTO) {
        val choices = MutableStateFlow(MessagingSettings(name, MessageIds.hash(name).repeat(2), if (radio != null) "tcp:radio:1" else "", "", route, route))
        @Volatile var reachable = true
        val news = java.util.Collections.synchronizedList(mutableListOf<ChatMessage>())
        val store = MessageStore(context, folder.newFolder())
        val m = Messenger(
            context, scope, ReadyApiClient(),
            object : HubVault.Hub {
                override suspend fun reachable() = reachable
                override suspend fun <T> call(request: suspend (ServerConfig) -> T): T { if (!reachable) throw ReadyApiException("away", isNetworkError = true); return request(ServerConfig(serverUrl = hubUrl!!)) }
                override suspend fun saveCookie(cookie: String) = Unit
            },
            object : Messenger.Choices {
                override val settings = choices
                override suspend fun get() = choices.value
                override suspend fun hasHub() = hubUrl != null
                override suspend fun setRadio(address: String, name: String) { choices.value = choices.value.copy(radio = address, radioName = name) }
            },
            link = { radio!!.link() }, onNew = { _, _, m -> news += m }, pieceEvery = 5, askAfter = 1500, store = store
        )
        suspend fun on() = apply { scope.launch { m.runRadio(200) }; until("radio of $name") { m.radio.value.status == RadioState.Status.ON } }
        fun chat(c: String) = store.list(c, 100)
        fun texts(c: String = Chats.FAMILY) = chat(c).map { it.text }
    }

    private suspend fun until(what: String, seconds: Int = 15, test: suspend () -> Boolean) {
        assertTrue("$what did not happen in time", withTimeoutOrNull(seconds * 1000L) { while (!test()) delay(20); true } == true)
    }
    private fun knows(p: Phone, name: String) = p.store["people"].orEmpty().let { JSONArray(it.ifEmpty { "[]" }) }.let { a -> (0 until a.length()).any { a.getJSONObject(it).let { o -> o.getString("name") == name && o.optString("radio").isNotEmpty() } } }

    @Test
    fun theSameMessageHasTheSameIdAsOnTheHub() {
        // The same cases as in the Hub's test/messages.test.mjs.
        assertEquals("a671ce3665afbdce", MessageIds.uid("Zoé Roy", false, 1790000000, "On arrive à 17 h 💧"))
        assertEquals("a671ce3665afbdce", MessageIds.uid("  zoe\u0301  ROY ", false, 1790000000, "On arrive à 17 h 💧"))
        assertEquals("fdb83e0e0a49670a", MessageIds.uid("Alex", true, 1790000000, "file:0a0b0c0d"))
    }

    @Test
    fun rules() {
        val a = PositionFix(45.5, -73.5, 4.0, 0)
        val far = a.copy(lat = 45.51)
        assertTrue(MeshRules.worthSending(null, 0, a, 0))
        assertFalse("too soon", MeshRules.worthSending(a, 0, far, 2 * 60_000))
        assertTrue("moved a kilometre", MeshRules.worthSending(a, 0, far, 3 * 60_000))
        assertFalse("stayed", MeshRules.worthSending(a, 0, a, 9 * 60_000))
        assertTrue(MeshRules.worthSending(a, 0, a, 10 * 60_000))
        assertFalse(MeshRules.someoneAway(listOf(60, 20 * 86400)))
        assertTrue(MeshRules.someoneAway(listOf(60, 3600)))

        val text = MeshPlace.position(PositionFix(45.5017123, -73.5673124, 12.4, 0), "Zoé|R", forHub = false)
        assertEquals("m:45.501712,-73.567312|Zoé R|r0a12", text)
        assertEquals(MeshPlace(45.501712, -73.567312, "Zoé R", true, false, 12.0), MeshPlace.parse(text))
        assertFalse("a place someone shares is a message", MeshPlace.parse("m:45.5,-73.5|Camp|poi")!!.position)
        assertNull(MeshPlace.parse("m:95.5,-73.5|Camp|"))
        assertEquals(listOf("one two", "three"), MeshRules.split("one two three", 8))
        assertEquals("ééééé", MeshRules.split("ééééé", 5).joinToString(""))

        val hub = listOf(PersonPosition("d1", "Sam", 1.0, 1.0, null, null, 100))
        val heard = listOf(Messenger.HeardPosition("sam", 2.0, 2.0, 5.0, 200), Messenger.HeardPosition("Zoé", 3.0, 3.0, null, 50))
        assertEquals(listOf("d1" to 2.0, "mesh-${MessageIds.hash("zoé")}" to 3.0), PeoplePositions.join(hub, heard).map { it.id to it.lat })
        assertEquals(1.0, PeoplePositions.join(hub, listOf(heard[0].copy(at = 50))).single().lat, 0.0)
    }

    @Test
    fun aFamilyWithoutAHub() = runBlocking {
        val a = Phone("Alex", FakeRadio(air, "AlexLoRa", 1))
        val b = Phone("Zoé", FakeRadio(air, "ZoeNode", 2))
        a.store["channel"] = "ab".repeat(16)
        assertTrue(b.m.typeChannelKey("ABAB ".repeat(8)))
        assertFalse(b.m.typeChannelKey("nonsense"))
        a.on(); b.on()
        until("both know each other's radio", 40) { knows(a, "Zoé") && knows(b, "Alex") }

        a.m.sendText(Chats.FAMILY, "On my way, ready at 5?", Route.AUTO)
        until("family message") { b.texts() == listOf("On my way, ready at 5?") }
        val got = b.chat(Chats.FAMILY).single()
        assertEquals(listOf("Alex", true, a.chat(Chats.FAMILY).single().uid), listOf(got.from, got.viaMesh, got.uid))
        until("sent") { a.chat(Chats.FAMILY).single().mesh == Sent.SENT }

        // To one person, both ways, until confirmed. Compressed on the air.
        a.m.sendText(Chats.person("Zoé"), "Just for you", Route.AUTO)
        until("direct") { b.texts(Chats.person("Alex")) == listOf("Just for you") }
        until("confirmed") { a.chat(Chats.person("Zoé")).single().mesh == Sent.CONFIRMED }
        assertEquals(1, b.store.chats().find { it.chat == Chats.person("Alex") }!!.unread)
        b.m.markRead(Chats.person("Alex"))
        assertEquals(0, b.store.chats().find { it.chat == Chats.person("Alex") }!!.unread)

        // Too long for one message.
        val long = "Take the north road, the bridge is closed. Bring water, the radio and the blue bag. ".repeat(12).trim()
        a.m.sendText(Chats.FAMILY, long, Route.MESH)
        b.m.sendText(Chats.person("Alex"), long, Route.MESH)
        until("long texts") { long in b.texts() && long in a.texts(Chats.person("Zoé")) }
        // Uncompressed: any MeshCore app can read it, and here the radio's name tells who it is.
        a.m.setCompress(Chats.FAMILY, false)
        a.m.sendText(Chats.FAMILY, "plain words", Route.MESH)
        until("plain") { b.chat(Chats.FAMILY).any { it.text == "plain words" && it.from == "Alex" } }
        assertTrue(b.radio!!.textsHeard.contains("AlexLoRa: plain words"))
        assertEquals("each message once", 3, b.chat(Chats.FAMILY).size)
    }

    private fun picture(): Uri {
        val bmp = Bitmap.createBitmap(1200, 900, Bitmap.Config.ARGB_8888)
        for (y in 0 until 900) for (x in 0 until 1200) bmp.setPixel(x, y, -0x1000000 or ((x * 255 / 1200) shl 16) or ((y * 255 / 900) shl 8) or ((x xor y) and 0x3F))
        return Uri.fromFile(File(folder.root, "photo.png").apply { outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } })
    }

    @Test
    fun picturesGoThroughTheAirSmallAndSurviveLosses() = runBlocking {
        val a = Phone("Alex", FakeRadio(air, "Alex", 1))
        val b = Phone("Zoé", FakeRadio(air, "Zoé", 2))
        a.store["channel"] = "ab".repeat(16); b.store["channel"] = "ab".repeat(16)
        a.on(); b.on()
        until("both know each other's radio", 40) { knows(a, "Zoé") && knows(b, "Alex") }
        a.m.sendFile(Chats.FAMILY, picture(), Route.MESH).getOrThrow()
        until("on its way") { a.m.progress.value.isNotEmpty() }
        air.lose = 3
        until("picture in the family", 40) { b.chat(Chats.FAMILY).any { (it.file?.have ?: 0) > 0 } }
        val f = b.chat(Chats.FAMILY).single().file!!
        assertTrue("small: ${f.size}", f.size in 200..8000)
        assertEquals("image/webp", f.mime)
        assertEquals(a.chat(Chats.FAMILY).single().uid, b.chat(Chats.FAMILY).single().uid)
        assertArrayEquals(a.store.smallFile(f.tag).readBytes(), b.store.file(f.tag).readBytes())

        val note = File(folder.root, "list.txt").apply { writeText("water, bread, batteries\n".repeat(40)) }
        a.m.sendFile(Chats.person("Zoé"), Uri.fromFile(note), Route.MESH).getOrThrow()
        until("file to one person", 40) { b.chat(Chats.person("Alex")).any { it.file?.name == "list.txt" } }
        assertEquals(note.readText(), b.store.file(b.chat(Chats.person("Alex")).single().file!!.tag).readText())
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(20_000).also { java.util.Random(1).nextBytes(it) }) }
        assertTrue(a.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.MESH).exceptionOrNull()!!.message!!.contains("Too large"))
    }

    @Test
    fun theHubAndTheRadioTakeOverFromEachOther() = runBlocking {
        val h = FakeHub().also { hub = it }
        val a = Phone("Alex", FakeRadio(air, "Alex", 1), h.url)
        val b = Phone("Zoé", FakeRadio(air, "Zoé", 2), h.url)
        val web = Phone("Mum", null, h.url)
        for (p in listOf(a, b, web)) { if (p.radio != null) p.on(); p.m.refresh().getOrThrow() }
        until("the Hub's key") { a.store["channel"] == h.key && b.store["channel"] == h.key }
        until("radios told") { h.devices.values.count { it.optString("mesh_key").isNotEmpty() } == 2 }
        until("in both radios") { listOf(a, b).all { p -> p.radio!!.channels.any { it.second.hex() == h.key } } }
        listOf(a, b, web).forEach { it.m.refresh() }
        delay(300)

        // Everyone is near the Hub: the air stays quiet.
        val before = air.packets
        a.m.sendText(Chats.FAMILY, "Dinner?", Route.AUTO)
        until("on the Hub") { h.messages.size == 1 }
        delay(300)
        assertEquals(before, air.packets)
        b.m.refresh(); web.m.refresh()
        assertEquals(listOf("Dinner?"), b.texts()); assertEquals(listOf("Dinner?"), web.texts())
        assertEquals("the first look is not news, the next is", 1, web.news.size)

        // Alex cannot reach the Hub: by radio to Zoé, whose phone tells the Hub, so Mum reads it too. Then Alex is back, and nobody has it twice.
        a.reachable = false
        a.m.sendText(Chats.FAMILY, "Internet is down here", Route.AUTO)
        until("by radio") { b.chat(Chats.FAMILY).any { it.text == "Internet is down here" && it.viaMesh } }
        until("passed on") { h.messages.size == 2 }
        web.m.refresh()
        assertEquals(listOf("Alex"), web.chat(Chats.FAMILY).filter { it.text == "Internet is down here" }.map { it.from })
        assertEquals(Sent.WAITING, a.chat(Chats.FAMILY).last().hub)
        a.reachable = true
        a.m.refresh()
        until("known to the Hub") { a.chat(Chats.FAMILY).last().hub == Sent.CONFIRMED }
        listOf(a, b, web).forEach { it.m.refresh(); assertEquals(2, it.chat(Chats.FAMILY).size) }
        assertEquals(2, h.messages.size)

        // Zoé has not been near the Hub for an hour: her radio gets it as well, Mum's messages to one person do not travel by radio.
        h.ago["Zoé"] = 3600
        a.m.refresh()
        a.m.sendText(Chats.person("Zoé"), "Where are you?", Route.AUTO)
        until("both ways") { b.texts(Chats.person("Alex")) == listOf("Where are you?") && h.messages.size == 3 }
        b.m.refresh()
        assertEquals("one message", 1, b.chat(Chats.person("Alex")).size)
        web.m.refresh()
        assertEquals("nobody else reads it", 0, web.chat(Chats.person("Alex")).size)

        // A picture by both: the small one first, then the Hub's.
        a.m.sendFile(Chats.FAMILY, picture(), Route.BOTH).getOrThrow()
        until("small copy", 40) { b.chat(Chats.FAMILY).any { (it.file?.have ?: 0) in 1..8000 } }
        until("full copy", 20) { b.m.refresh(); b.chat(Chats.FAMILY).mapNotNull { it.file }.singleOrNull()?.let { it.have > 8000 && it.have == it.size } == true }

        // Only by the Hub, only by radio.
        val quiet = air.packets
        a.m.sendText(Chats.FAMILY, "hub only", Route.HUB)
        until("hub only") { h.messages.any { it.optString("text") == "hub only" } }
        delay(200)
        assertEquals(quiet, air.packets)
        a.m.sendText(Chats.FAMILY, "radio only", Route.MESH)
        until("radio only") { "radio only" in b.texts() }
        assertEquals(Sent.NO, a.chat(Chats.FAMILY).last().hub)

        // The Hub was reset and no longer knows the phone.
        h.devices.clear()
        a.m.sendText(Chats.FAMILY, "again", Route.HUB)
        until("registered again") { h.messages.any { it.optString("text") == "again" } }
    }

    @Test
    fun positionsByRadio() = runBlocking {
        val h = FakeHub().also { hub = it }
        val a = Phone("Alex", FakeRadio(air, "Alex", 1), route = Route.MESH)
        val b = Phone("Zoé", FakeRadio(air, "Zoé", 2), h.url)
        a.store["channel"] = h.key
        b.m.refresh().getOrThrow()
        a.on(); b.on()
        delay(500) // they have said who they are
        val now = System.currentTimeMillis()
        assertTrue(a.m.offerPosition(PositionFix(45.5017123, -73.5673124, 8.0, now), byHub = false))
        until("heard") { b.m.positions.first().isNotEmpty() }
        val p = b.m.positions.first().single()
        assertEquals(listOf("Alex", 45.501712, -73.567312, 8.0), listOf(p.name, p.lat, p.lon, p.acc))
        assertTrue("$p", now - p.at < 5000)
        assertEquals("a position is not a message", 0, b.chat(Chats.FAMILY).size)
        until("on the Hub") { h.people.size == 1 }
        assertEquals("Alex", h.people.values.single().getString("name"))
        val said = air.packets
        assertTrue(a.m.offerPosition(PositionFix(45.6, -73.5, 8.0, now + 1000), byHub = false))
        delay(200)
        assertEquals("not again so soon", said, air.packets)
        delay(1100) // the air has seconds
        a.m.offerPosition(PositionFix(45.7, -73.5, 8.0, now + 1000), byHub = false, now = true)
        until("sent now") { b.m.positions.first().single().lat == 45.7 }
        a.m.stopPosition()
        until("gone") { b.m.positions.first().isEmpty() && h.people.isEmpty() }
        // With a Hub, whoever chose only the radio stays off the Hub; in reach of the Hub, Auto leaves the air alone.
        b.choices.value = b.choices.value.copy(positions = Route.MESH)
        assertTrue(b.m.offerPosition(PositionFix(1.0, 2.0, null, now), byHub = false))
        until("other way") { a.m.positions.first().isNotEmpty() }
        b.choices.value = b.choices.value.copy(positions = Route.AUTO)
        assertTrue("Alex has never been near the Hub", b.m.offerPosition(PositionFix(1.0, 2.0, null, now), byHub = true))
        h.devices["alex-phone"] = JSONObject().put("name", "Alex")
        b.m.refresh().getOrThrow()
        assertFalse(b.m.offerPosition(PositionFix(1.0, 2.0, null, now), byHub = true))
    }

    @Test
    fun othersAndTheirChannels() = runBlocking {
        val r = FakeRadio(air, "Alex", 1)
        val other = FakeRadio(air, "Bob", 5)
        r.channels[1] = "Hikers" to ByteArray(16) { 7 }
        r.contacts[other.key.hex()] = "Bob"; other.contacts[r.key.hex()] = "Alex"
        other.channels[3] = "Hikers" to ByteArray(16) { 7 }
        val a = Phone("Alex", r).on()
        val hikers = Chats.channel(ByteArray(16) { 7 }.hex())
        val bob = Chats.radio(other.key.hex())
        fun ask(f: ByteArray) = other.handle(f)
        ask(MeshProtocol.channelText(3, "anyone on the trail?", 1_790_000_000))
        ask(MeshProtocol.direct(r.key, "hi Alex", 1_790_000_001, 0))
        until("both arrive") { a.texts(hikers) == listOf("anyone on the trail?") && a.texts(bob) == listOf("hi Alex") }
        assertEquals("busy channels do not notify", listOf("hi Alex"), a.news.map { it.text })
        a.m.sendText(bob, "word ".repeat(60), Route.AUTO)
        until("in parts") { a.chat(bob).filter { it.mine }.let { it.size == 3 && it.all { m -> m.mesh == Sent.CONFIRMED } } }
        assertEquals("the radio's own channels are left alone", "Hikers", r.channels[1].first)

        // Bob turns out to be family: one conversation.
        a.store["people"] = null
        other.channels[4] = "Family" to a.m.channelKey().unhex()
        ask(MeshProtocol.channelData(4, MeshAppData.READY, MeshFiles.hello("Bobby", other.key.hex(), "Bob")))
        until("merged") { a.chat(Chats.person("Bobby")).size == 4 && a.chat(bob).isEmpty() }

        // A radio without a free channel still works for the rest.
        val full = FakeRadio(air, "Full", 9).apply { for (i in 1..7) channels[i] = "c$i" to ByteArray(16) { i.toByte() } }
        val c = Phone("Cleo", full).on()
        assertTrue(c.m.radio.value.error.contains("channels are in use"))
        c.m.sendText(Chats.FAMILY, "hello", Route.MESH)
        until("says so") { c.chat(Chats.FAMILY).single().mesh == Sent.FAILED }
    }

    @Test
    fun oldFirmwareGetsText() = runBlocking {
        val a = Phone("Alex", FakeRadio(air, "Alex's radio", 1, version = 8))
        val b = Phone("Zoé", FakeRadio(air, "Zoé", 2))
        a.store["channel"] = "ab".repeat(16); b.store["channel"] = "ab".repeat(16)
        a.on(); b.on()
        a.m.sendText(Chats.FAMILY, "Long live old radios", Route.MESH)
        until("as text") { b.chat(Chats.FAMILY).any { it.text == "Long live old radios" && it.from == "Alex" } }
        a.m.sendFile(Chats.FAMILY, picture(), Route.MESH).getOrThrow()
        until("picture as text", 40) { b.chat(Chats.FAMILY).any { it.file != null } }
    }

    @Test
    fun messagesMoveToAnotherPhoneWithoutTheKey() = runBlocking {
        val a = Phone("Alex", null)
        a.store["channel"] = "cd".repeat(16)
        a.m.sendText(Chats.FAMILY, "kept", Route.MESH)
        val o = a.store.export()
        assertFalse(o.toString().contains("cdcdcd"))
        val b = MessageStore(context, folder.newFolder())
        b.import(JSONObject(o.toString())); b.import(JSONObject(o.toString()))
        assertEquals(listOf("kept"), b.list(Chats.FAMILY, 10).map { it.text })
        assertNotEquals("nothing is sent twice by the new phone", Sent.WAITING, b.list(Chats.FAMILY, 10).single().mesh)
        assertEquals(0, b.chats().single().unread)
    }

    /** With a real Hub: `READY_HUB=http://127.0.0.1:8787`, one with a throwaway DATA_DIR and no passcode. */
    @Test
    fun withARealHub() = runBlocking {
        val url = System.getenv("READY_HUB").orEmpty()
        assumeTrue(url.isNotEmpty())
        val tag = java.util.UUID.randomUUID().toString().take(6)
        val a = Phone("Alex$tag", FakeRadio(air, "Alex", 1), url)
        val b = Phone("Zoé$tag", FakeRadio(air, "Zoé", 2), url)
        a.on(); b.on(); a.m.refresh().getOrThrow(); b.m.refresh().getOrThrow()
        until("one key") { a.store["channel"] == b.store["channel"] && a.m.channelFromHub }
        until("in the radios") { a.radio!!.channels.any { it.second.hex() == a.store["channel"] } && b.radio!!.channels.any { it.second.hex() == a.store["channel"] } }
        a.reachable = false
        a.m.sendText(Chats.FAMILY, "by radio $tag à 17 h", Route.AUTO)
        until("relayed") { b.chat(Chats.FAMILY).any { it.text == "by radio $tag à 17 h" && it.hub == Sent.CONFIRMED } }
        a.reachable = true
        a.m.refresh()
        a.m.sendFile(Chats.person(b.name), picture(), Route.BOTH).getOrThrow()
        until("picture", 40) { b.m.refresh(); b.chat(Chats.person(a.name)).singleOrNull()?.file?.let { it.have > 8000 && it.have == it.size } == true }
        until("all known to the Hub") { a.store.waitingForHub().isEmpty() }
        a.m.refresh(); b.m.refresh()
        assertEquals(1, b.chat(Chats.FAMILY).count { it.text.contains(tag) })
        assertEquals(1, a.chat(Chats.FAMILY).count { it.text.contains(tag) })
        a.m.offerPosition(PositionFix(10.0, 20.0, 5.0, System.currentTimeMillis()), byHub = false, now = true)
        until("position on the Hub") { ReadyApiClient().getText(ServerConfig(serverUrl = url), {}, "/api/people").contains("Alex$tag") }
    }
}
