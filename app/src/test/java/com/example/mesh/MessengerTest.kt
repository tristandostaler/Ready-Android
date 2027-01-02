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
import com.example.data.repository.RichMessages
import com.example.data.repository.SharedPlace
import com.example.data.repository.Route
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

    private inner class Phone(val name: String, val radio: FakeRadio?, val hubUrl: String? = null, route: Route = Route.AUTO, silence: Long = 1_800_000, key: String? = null) {
        val choices = MutableStateFlow(MessagingSettings(name, MessageIds.hash(name).repeat(2), if (radio != null) "tcp:radio:1" else "", "", route, route))
        @Volatile var reachable = true
        val readElsewhere = java.util.Collections.synchronizedList(mutableListOf<String>())
        val news = java.util.Collections.synchronizedList(mutableListOf<ChatMessage>())
        val store = MessageStore(context, folder.newFolder()).apply { key?.let { this["channel"] = it } }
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
            link = { radio!!.link() }, onNew = { _, _, m -> news += m }, onRead = { readElsewhere += it }, pieceEvery = 5, askAfter = 1500, relayAfter = 200L..700L, silence = silence, store = store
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
    fun whatWasMissedComesWhenARadioIsBack() = runBlocking {
        val ra = FakeRadio(air, "Alex", 1); val rb = FakeRadio(air, "Zoé", 2); val rc = FakeRadio(air, "Sam", 3)
        val key = "ab".repeat(16)
        val a = Phone("Alex", ra, silence = 3000, key = key).on(); val c = Phone("Sam", rc, silence = 3000, key = key).on(); val b = Phone("Zoé", rb, silence = 3000, key = key).on()
        until("know each other") { knows(a, "Zoé") && knows(b, "Alex") && knows(c, "Zoé") }
        rb.away = true
        for (i in 1..3) a.m.sendText(Chats.FAMILY, "News $i", Route.AUTO)
        val note = File(folder.root, "note.bin").apply { writeBytes(ByteArray(12_000).also { java.util.Random(4).nextBytes(it) }) }
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(note), Route.AUTO).getOrThrow()
        a.m.sendText(Chats.FAMILY, "Not for the others", Route.AUTO)
        a.m.sendText(Chats.person("Zoé"), "Only for you", Route.AUTO)
        b.m.sendText(Chats.FAMILY, "Where are you?", Route.AUTO)
        until("Sam has all", 30) { c.chat(Chats.FAMILY).count { (it.file?.have ?: 1) > 0 } == 5 }
        until("not confirmed", 40) { a.chat(Chats.person("Zoé")).single().mesh == Sent.FAILED }
        c.m.delete(c.chat(Chats.FAMILY).first { it.text == "News 2" })
        assertTrue(b.texts() == listOf("Where are you?"))

        // Nobody writes anything: the phones find out by themselves.
        rb.away = false
        until("caught up", 45) { b.chat(Chats.FAMILY).count { (it.file?.have ?: 1) > 0 } == 6 && "Where are you?" in a.texts() && "Where are you?" in c.texts() }
        until("to one person", 30) { b.texts(Chats.person("Alex")) == listOf("Only for you") && a.chat(Chats.person("Zoé")).single().mesh == Sent.CONFIRMED }
        delay(2000)
        assertEquals("once each, and not what was deleted", listOf(6, 6, 5), listOf(a, b, c).map { it.chat(Chats.FAMILY).size })
        assertEquals(listOf("Alex"), b.chat(Chats.FAMILY).filter { !it.mine }.map { it.from }.distinct())
    }

    @Test
    fun aRadioThatWasOffAsksWhenItConnects() = runBlocking {
        val a = Phone("Alex", FakeRadio(air, "Alex", 1), silence = 6000, key = "ab".repeat(16)).on()
        for (i in 1..40) a.m.sendText(Chats.FAMILY, "Message number $i", Route.AUTO)
        val hubOnly = a.store.add(ChatMessage(0, Chats.FAMILY, "ab".repeat(8), true, "Alex", System.currentTimeMillis() / 1000, "Hub only", null, Sent.CONFIRMED, Sent.NO, "HUB", false, ""), "Family")
        assertTrue(hubOnly != null)
        until("said") { a.chat(Chats.FAMILY).count { it.mesh == Sent.SENT } == 40 }
        val b = Phone("Zoé", FakeRadio(air, "Zoé", 2), silence = 6000, key = "ab".repeat(16)).on()
        until("all of it, though it does not fit in one list", 30) { b.texts().size == 40 }
        delay(1000)
        assertFalse("Hub only" in b.texts())
    }

    @Test
    fun offGridSettingsAndPresets() = runBlocking {
        val key = "ab".repeat(16)
        val ra = FakeRadio(air, "Alex", 1); val rb = FakeRadio(air, "Zoé", 2)
        val a = Phone("Alex", ra, key = key).on(); val b = Phone("Zoé", rb, key = key).on()
        // What they ask on the old frequency must not be answered on the new one: an answer is not given twice within minutes.
        delay(1000)
        val before = RadioTuning(910525, 62500, 7, 5, false)
        assertEquals(before, a.m.radio.value.tuning)
        val offGrid = RadioPresets.OFF_GRID.single { it.name.endsWith("918") }
        a.m.tune(offGrid.tuning).getOrThrow()
        assertEquals(listOf(offGrid.tuning, offGrid.tuning), listOf(ra.tuning, a.m.radio.value.tuning))
        // The way back is kept.
        assertEquals(listOf(before), a.store.radioPresets().map { it.tuning })
        a.m.sendText(Chats.FAMILY, "Anyone?", Route.AUTO)
        until("said") { a.chat(Chats.FAMILY).single().mesh == Sent.SENT }
        delay(300)
        assertTrue("other settings", b.texts().isEmpty())
        // Once the other radio follows, it also gets what it missed.
        b.m.tune(offGrid.tuning).getOrThrow()
        until("heard") { b.texts() == listOf("Anyone?") }

        val wrong = a.m.tune(before.copy(repeat = true)).exceptionOrNull()!!.message!!
        assertTrue(wrong, wrong.contains("433, 869.495, 918 MHz"))
        a.m.tune(before).getOrThrow()
        assertEquals("no longer repeats", before, ra.tuning)
        val old = Phone("Sam", FakeRadio(air, "Sam", 3, version = 8), key = key).on()
        assertTrue(old.m.tune(offGrid.tuning).exceptionOrNull()!!.message!!.contains("too old"))
        old.m.tune(offGrid.tuning.copy(repeat = false)).getOrThrow()

        a.m.saveRadioPreset(RadioPreset("Cabin", RadioTuning.read("869,618", "62.5", "8", "5", false)))
        assertEquals(869618L, a.store.radioPresets().single { it.name == "Cabin" }.tuning.freqKhz)
        // They move along to another phone.
        val other = MessageStore(context, folder.newFolder()).apply { import(a.store.export()) }
        assertEquals(a.store.radioPresets(), other.radioPresets())
        a.m.deleteRadioPreset("Cabin")
        assertTrue(a.store.radioPresets().none { it.name == "Cabin" })
        for (bad in listOf(listOf("91", "62.5", "7", "5"), listOf("910.525", "60", "7", "5"), listOf("910.525", "62.5", "13", "5"), listOf("910.525", "62.5", "7", "4"), listOf("x", "62.5", "7", "5"), listOf("910.5255", "62.5", "7", "5")))
            assertTrue("$bad", runCatching { RadioTuning.read(bad[0], bad[1], bad[2], bad[3], false) }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun rollCallIsRareWhenNothingIsNew() {
        var t = 1_000_000_000L
        val min = 60_000L
        val r = com.example.data.repository.RollCall(1L..1L, 30 * min) { t }
        fun count(minutes: Int, each: () -> Unit = {}): Int { var n = 0; repeat(minutes) { t += min; if (r.isDue(alone = true)) { n++; r.said() }; each() }; return n }
        assertFalse(r.isDue(true))
        r.connected()
        assertEquals("once at first", 1, count(5))
        assertTrue("seldom while alone", count(24 * 60) in 6..12)
        r.heard("Zoé")
        assertEquals("someone is back", 1, count(2))
        assertEquals("not while they are heard", 0, count(25) { r.heard("Zoé") })
        r.same("Zoé"); r.arrived(t - 3600 * 1000)
        assertEquals("and once more when old ones came", 1, count(20))
    }

    @Test
    fun aListOfMessagesFitsAndSaysFromWhen() {
        val all = (50 downTo 1).map { "%08x".format(it) to 1000L + it }
        val few = MeshFiles.read(MeshFiles.have("Zoé", 900, all.takeLast(3), 165)) as MeshFiles.Packet.Have
        assertEquals(listOf("Zoé", 900L, 3), listOf(few.name, few.since, few.ids.size))
        val many = MeshFiles.have("Zoé", 900, all, 165)
        assertTrue(many.size <= 165)
        val p = MeshFiles.read(many) as MeshFiles.Packet.Have
        assertEquals(all.first { it.first !in p.ids }.second, p.since)
        assertEquals(all.take(p.ids.size).map { it.first }, p.ids)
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

    @Test
    fun reactionsAndPlacesByRadio() = runBlocking {
        val key = "ab".repeat(16)
        val bob = FakeRadio(air, "Bob", 5)
        val ra = FakeRadio(air, "AlexLoRa", 1)
        ra.contacts[bob.key.hex()] = "Bob"; bob.contacts[ra.key.hex()] = "AlexLoRa"
        val a = Phone("Alex", ra, key = key).on(); val b = Phone("Zoé", FakeRadio(air, "ZoeNode", 2), key = key).on()
        until("both know each other's radio", 40) { knows(a, "Zoé") && knows(b, "Alex") }
        suspend fun reactions(p: Phone, chat: String = Chats.FAMILY) = p.m.conversation(chat).first().let { c -> c.messages.map { m -> m.text to c.reactions[m.id].orEmpty().map { "${it.from} ${it.emoji}" } } }

        a.m.sendText(Chats.FAMILY, "Join me here", Route.MESH, SharedPlace(45.5017, -73.5673, "ABCD"))
        until("the place") { b.texts().size == 1 }
        val got = b.chat(Chats.FAMILY).single()
        assertEquals("Join me here" to SharedPlace(45.5017, -73.5673, "ABCD"), RichMessages.splitPlace(got.text))
        b.m.markRead(Chats.FAMILY); a.m.markRead(Chats.FAMILY)
        b.m.react(got, "👍", Route.MESH)
        until("the reaction") { reactions(a).single().second == listOf("Zoé 👍") && reactions(b).single().second == listOf("Zoé 👍") }
        assertEquals("a reaction is about its message", got.uid, a.m.reactedTo(a.chat(Chats.FAMILY).last())!!.uid)
        a.store.chats().single { it.chat == Chats.FAMILY }.let { assertEquals("not unread, nor the last word", 0 to got.text, it.unread to it.last!!.text) }
        b.m.react(got, null, Route.MESH)
        until("taken back") { reactions(a).single().second.isEmpty() }

        // Another MeshCore app knows Alex by the name of the radio.
        a.m.setCompress(Chats.FAMILY, false)
        a.m.react(a.chat(Chats.FAMILY).first(), "🔥", Route.MESH)
        until("own reaction") { reactions(b).single().second == listOf("Alex 🔥") }
        val byRadioName = "r:${RichMessages.hash(got.time, "AlexLoRa", got.text)}:01"
        bob.channels[4] = "Family" to key.unhex()
        bob.handle(MeshProtocol.channelText(4, byRadioName, 1_790_000_100))
        until("from another app") { reactions(a).single().second.size == 2 && reactions(b).single().second.size == 2 }

        // To somebody with another app: the reaction is not compressed, and the place is alone in its message.
        val chat = Chats.radio(bob.key.hex())
        a.m.setCompress(chat, true)
        bob.handle(MeshProtocol.direct(ra.key, "hi Alex", 1_790_000_001, 0))
        until("hi") { a.texts(chat) == listOf("hi Alex") }
        a.m.react(a.chat(chat).single(), "👍", Route.MESH)
        a.m.sendText(chat, "Join me", Route.MESH, SharedPlace(45.5017, -73.5673, "ABCD"))
        until("all sent") { a.chat(chat).filter { it.mine }.let { it.size == 3 && it.all { m -> m.mesh == Sent.CONFIRMED } } }
        assertEquals(listOf("r:${RichMessages.hash(1_790_000_001, null, "hi Alex")}:00", "Join me", "m:45.501700,-73.567300|ABCD|poi"), a.texts(chat).drop(1))
        assertTrue(bob.textsHeard.contains(a.texts(chat)[1]))
        assertEquals(listOf("Alex 👍"), reactions(a, chat).first().second)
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
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(30_000).also { java.util.Random(1).nextBytes(it) }) }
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
        val said = air.said
        assertTrue(a.m.offerPosition(PositionFix(45.6, -73.5, 8.0, now + 1000), byHub = false))
        delay(200)
        assertEquals("not again so soon", said, air.said)
        delay(1100) // the air has seconds
        a.m.offerPosition(PositionFix(45.7, -73.5, 8.0, now + 1000), byHub = false, now = true)
        until("sent now") { b.m.positions.first().single().lat == 45.7 }
        a.m.stopPosition()
        a.m.stopTold()
        assertEquals("the radio has said it by then", null, a.store["pos_stop"])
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
        until("the notification") { a.news.isNotEmpty() }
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

    private fun Phone.unread(c: String = Chats.FAMILY) = store.chats().find { it.chat == c }?.unread ?: 0

    @Test
    fun readOnOneDeviceIsReadOnTheOthers() = runBlocking {
        val h = FakeHub().also { hub = it }
        val alex = Phone("Alex", null, h.url); val zoe = Phone("Zoé", null, h.url)
        // The same person as Zoé, with another phone.
        val tablet = Phone("Zoé", null, h.url).apply { choices.value = choices.value.copy(deviceId = "zoes-tablet") }
        suspend fun all() = listOf(alex, zoe, tablet).forEach { it.m.refresh().getOrThrow() }
        all()
        alex.m.sendText(Chats.FAMILY, "One", Route.AUTO)
        alex.m.sendText(Chats.person("Zoé"), "For you", Route.AUTO)
        until("on the Hub") { h.messages.size == 2 }
        all()
        assertEquals(listOf(1, 1), listOf(tablet.unread(), tablet.unread(Chats.person("Alex"))))
        assertEquals(2, tablet.news.size)

        zoe.m.markRead(Chats.FAMILY)
        until("told") { h.reads!!["zoé"]?.get("family") != null }
        tablet.m.refresh().getOrThrow()
        assertEquals("only that conversation", listOf(0, 1), listOf(tablet.unread(), tablet.unread(Chats.person("Alex"))))
        assertEquals(listOf(Chats.FAMILY), tablet.readElsewhere)

        // Read while the Hub is away, and something newer waits there: what is unread stays so.
        zoe.reachable = false
        zoe.m.markRead(Chats.person("Alex"))
        alex.m.sendText(Chats.person("Zoé"), "And this", Route.AUTO)
        until("on the Hub") { h.messages.size == 3 }
        delay(300)
        zoe.reachable = true
        zoe.m.refresh().getOrThrow()
        tablet.m.refresh().getOrThrow()
        assertEquals(listOf(1, 1), listOf(zoe.unread(Chats.person("Alex")), tablet.unread(Chats.person("Alex"))))

        // What was read elsewhere before it came is no news, and a new phone starts where the others are.
        alex.m.sendText(Chats.FAMILY, "Two", Route.AUTO)
        until("on the Hub") { h.messages.size == 4 }
        zoe.m.refresh().getOrThrow(); zoe.m.markRead(Chats.FAMILY)
        until("told again") { h.reads!!["zoé"]!!["family"] == h.messages.last().getLong("rev") }
        val before = tablet.news.size
        tablet.m.refresh().getOrThrow()
        assertEquals(before, tablet.news.size)
        val newPhone = Phone("Zoé", null, h.url).apply { choices.value = choices.value.copy(deviceId = "zoes-new-phone") }
        newPhone.m.refresh().getOrThrow()
        assertEquals(listOf(0, 1), listOf(newPhone.unread(), newPhone.unread(Chats.person("Alex"))))
        assertTrue(newPhone.news.isEmpty())
        assertTrue(zoe.m.concerns("{\"rev\":1,\"reader\":\"zoé\"}") && zoe.m.concerns("{\"rev\":1}") && !zoe.m.concerns("{\"rev\":1,\"reader\":\"alex\"}"))
    }

    @Test
    fun anOlderHubDoesNotKeepWhatWasRead() = runBlocking {
        val h = FakeHub().also { hub = it; it.reads = null }
        val alex = Phone("Alex", null, h.url); val zoe = Phone("Zoé", null, h.url)
        alex.m.refresh().getOrThrow(); zoe.m.refresh().getOrThrow()
        alex.m.sendText(Chats.FAMILY, "One", Route.AUTO)
        until("on the Hub") { h.messages.size == 1 }
        zoe.m.refresh().getOrThrow()
        assertEquals(1, zoe.unread())
        zoe.m.markRead(Chats.FAMILY)
        zoe.m.refresh().getOrThrow()
        assertEquals(0, zoe.unread())
        assertTrue(zoe.m.hubState.value.reachable)
    }

    @Test
    fun messagesOfAnOlderVersionKeepWhatWasRead() {
        val dir = folder.newFolder()
        val old = MessageStore(context, dir)
        for (i in 1..3) old.add(ChatMessage(0, Chats.FAMILY, "u$i", false, "Alex", 1_790_000_000L + i, "$i", null, Sent.CONFIRMED, Sent.NO, "", false, ""), "Family")
        old["rev"] = "500"
        old.close()
        android.database.sqlite.SQLiteDatabase.openDatabase(File(dir, "messages.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            it.execSQL("UPDATE chats SET read_id = 2")
            for (c in listOf("hub_rev", "seen", "bit", "via_bit", "bit_id", "packet", "via_packet")) it.execSQL("ALTER TABLE messages DROP COLUMN $c")
            it.execSQL("DROP TABLE bit_got"); it.version = 2
        }
        val new = MessageStore(context, dir)
        assertEquals(1, new.chats().single().unread)
        assertTrue("not known to be read", new.readUpTo().isEmpty())
        assertFalse(new.readOnHub(Chats.FAMILY, 499))
        assertTrue(new.readOnHub(Chats.FAMILY, 500))
        assertEquals(0, new.chats().single().unread)
        assertEquals(mapOf(Chats.FAMILY to 500L), new.readUpTo())
        new.close()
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
        // Another phone of the same person.
        val c = Phone(b.name, null, url).apply { choices.value = choices.value.copy(deviceId = "tablet-$tag") }
        c.m.refresh().getOrThrow()
        a.m.sendText(Chats.person(b.name), "seen $tag", Route.HUB)
        until("on both") { b.m.refresh(); c.m.refresh(); listOf(b, c).all { p -> p.texts(Chats.person(a.name)).contains("seen $tag") } }
        assertTrue(c.unread(Chats.person(a.name)) > 0)
        b.m.markRead(Chats.person(a.name))
        until("read on both") { c.m.refresh(); c.unread(Chats.person(a.name)) == 0 }
    }
}
