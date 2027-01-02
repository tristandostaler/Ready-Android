package com.example.bitchat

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
import com.example.data.repository.BitchatMessages
import com.example.data.repository.Chats
import com.example.data.repository.HubVault
import com.example.data.repository.MessageIds
import com.example.data.repository.Messenger
import com.example.data.repository.RadioState
import com.example.data.repository.Route
import com.example.data.repository.SharedPlace
import com.example.mesh.FakeAir
import com.example.mesh.FakeRadio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Collections
import java.util.UUID

/** Messages of the family by Bitchat: between phones with Ready, with people who have a Bitchat app, and with strangers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BitchatMessagesTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = FakeAirwaves(scope)
    private val radios = FakeAir()
    private val stores = mutableListOf<MessageStore>()
    @After fun end() = runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin(); stores.forEach { it.close() } }

    private inner class Phone(val name: String, key: String = KEY, val radio: FakeRadio? = null, nick: String = "") {
        val choices = MutableStateFlow(MessagingSettings(name, "device-$name", if (radio != null) "tcp:r:1" else "", bitchat = true, bitName = nick))
        val news: MutableList<Pair<String, ChatMessage>> = Collections.synchronizedList(mutableListOf())
        val store = MessageStore(context, folder.newFolder()).apply { this["channel"] = key; stores += this }
        val m = Messenger(
            context, scope, ReadyApiClient(),
            object : HubVault.Hub {
                override suspend fun reachable() = false
                override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw ReadyApiException("away", isNetworkError = true)
                override suspend fun saveCookie(cookie: String) = Unit
            },
            object : Messenger.Choices {
                override val settings = choices
                override suspend fun get() = choices.value
                override suspend fun hasHub() = false
                override suspend fun setRadio(address: String, name: String) = Unit
            },
            link = { radio!!.link() }, onNew = { chat, _, m -> news += chat to m }, pieceEvery = 5, askAfter = 1500, relayAfter = 200L..600L, bitAgain = 300, store = store
        )
        var job: Job = scope.launch { m.bitchat.run() }
        val mesh get() = m.bitchat.mesh
        fun chat(c: String = Chats.FAMILY) = store.list(c, 100)
        fun texts(c: String = Chats.FAMILY) = chat(c).map { it.text }
        suspend fun know() = m.bitchat.people.first().map { it.name }.toSet()
    }

    /** As a Bitchat app behaves: it knows nothing of Ready, and confirms what comes. */
    private inner class App(name: String) {
        val mesh = BitMesh(BitIdentity(ByteArray(32).also(java.util.Random(name.hashCode().toLong())::nextBytes), ByteArray(32).also(java.util.Random(name.hashCode() + 1L)::nextBytes)), scope, relayAfter = 0L..5L).also { it.name = name }
        val got: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val public: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val files: MutableList<BitFile> = Collections.synchronizedList(mutableListOf())
        val receipts: MutableList<Pair<String, Boolean>> = Collections.synchronizedList(mutableListOf())
        init {
            scope.launch { while (true) { mesh.tick(); delay(50) } }
            scope.launch { for (e in mesh.events) when (e) {
                is BitEvent.Private -> { got += e.text; mesh.write(e.peer.id, byteArrayOf(3) + e.id.toByteArray()) }
                is BitEvent.PrivateFile -> { files += e.file; mesh.write(e.peer.id, byteArrayOf(3) + e.id.toByteArray()) }
                is BitEvent.Public -> public += e.text
                is BitEvent.Receipt -> receipts += e.id to e.read
                else -> Unit
            } }
        }
        suspend fun write(to: Phone, text: String, id: String = UUID.randomUUID().toString().uppercase()): String {
            until("a line") { mesh.canWrite(to.mesh.me.id) }
            mesh.write(to.mesh.me.id, BitInside.message(id, text, false)); return id
        }
    }

    private suspend fun until(what: String, seconds: Int = 20, test: suspend () -> Boolean) =
        assertTrue("$what did not happen in time", withTimeoutOrNull(seconds * 1000L) { while (!test()) delay(20); true } == true)

    private fun picture(w: Int = 1600, h: Int = 1200): Uri {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val r = java.util.Random(5)
        b.setPixels(IntArray(w * h) { -0x1000000 or r.nextInt(0x1000000) }, 0, w, 0, 0, w, h)
        return Uri.fromFile(File(folder.root, "camp.png").apply { outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } })
    }

    @Test
    fun theFamilyTalksByBitchat() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val c = Phone("Sam"); val stranger = App("carl")
        // Between Alex and the others is only the phone of a stranger.
        air.connect(a.mesh, stranger.mesh); air.connect(stranger.mesh, b.mesh); air.connect(stranger.mesh, c.mesh)
        until("the family knows each other") { a.know() == setOf("Zoé", "Sam") && b.know() == setOf("Alex", "Sam") && c.know() == setOf("Alex", "Zoé") }
        val long = "The road along the river is flooded. ".repeat(40).trim()
        a.m.sendText(Chats.FAMILY, "We leave at 5", Route.AUTO)
        a.m.sendText(Chats.FAMILY, long, Route.AUTO)
        a.m.sendText(Chats.person("Zoé"), "Only for you", Route.AUTO)
        a.m.sendText(Chats.FAMILY, "", Route.AUTO, SharedPlace(45.5, -73.6, "The mill"))
        until("all arrived") { b.chat().size == 3 && c.chat().size == 3 && b.texts(Chats.person("Alex")) == listOf("Only for you") }
        assertEquals(a.texts(), b.texts()); assertEquals(a.chat().map { it.uid }, c.chat().map { it.uid })
        assertEquals("Alex", b.chat().first().from); assertTrue(b.chat().all { it.viaBit && !it.viaMesh && !it.viaNear && !it.mine })
        until("confirmed by all") { a.chat().all { it.bit == Sent.CONFIRMED } && a.chat(Chats.person("Zoé")).single().bit == Sent.CONFIRMED }
        assertTrue("not for Sam", c.chat(Chats.person("Alex")).isEmpty())
        // A reaction finds its message.
        b.m.react(b.chat().first(), "👍", Route.AUTO)
        until("the reaction") { a.m.conversation(Chats.FAMILY).first().reactions.values.any { r -> r.any { it.emoji == "👍" && it.from == "Zoé" } } }
        // A large picture, made smaller on its way.
        a.m.sendFile(Chats.FAMILY, picture(), Route.BITCHAT).getOrThrow()
        until("the picture", 40) { listOf(b, c).all { p -> p.chat().any { (it.file?.have ?: 0) > 10_000 } } }
        val f = b.chat().single { it.file != null }
        assertEquals(a.chat().single { it.file != null }.uid, f.uid); assertTrue(f.file!!.size <= 100_000)
        assertTrue("the stranger saw nothing of it", stranger.got.isEmpty() && stranger.files.isEmpty() && stranger.mesh.peers.value.none { it.family != null })
        assertTrue(air.sent.none { s -> s.toString(Charsets.UTF_8).let { "Alex" in it || "Zoé" in it || "leave at 5" in it } })
        assertEquals("a file too large says so", BitchatMessages.TOO_LARGE, a.m.sendFile(Chats.FAMILY, Uri.fromFile(File(folder.root, "big.bin").apply { writeBytes(ByteArray(200_000)) }), Route.BITCHAT).exceptionOrNull()?.message)
        // Nothing twice, also after everything was sent again.
        delay(1500)
        assertEquals(5, b.chat().size); assertEquals(5, a.chat().size)
    }

    @Test
    fun itWaitsForThemAndSurvivesLosses() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé")
        // Before anyone was met.
        a.m.sendText(Chats.person("Zoé"), "Are you there?", Route.BITCHAT)
        a.m.sendText(Chats.FAMILY, "Anyone?", Route.BITCHAT)
        delay(300)
        assertEquals(Sent.WAITING, a.chat().single().bit)
        // One in four packets is lost.
        val r = java.util.Random(7); air.passes = { synchronized(r) { r.nextInt(4) != 0 } }
        val l = air.connect(a.mesh, b.mesh)
        until("both", 60) { b.texts() == listOf("Anyone?") && b.texts(Chats.person("Alex")) == listOf("Are you there?") }
        until("confirmed", 60) { a.chat().single().bit == Sent.CONFIRMED && a.chat(Chats.person("Zoé")).single().bit == Sent.CONFIRMED }
        assertEquals("told once", 2, b.news.size)
        air.passes = { true }
        // Zoé is away, and Sam comes later: both get what was said today.
        l.close()
        a.m.sendText(Chats.FAMILY, "Back at 8", Route.AUTO)
        delay(200)
        val c = Phone("Sam")
        air.connect(a.mesh, c.mesh)
        until("Sam has what was said") { c.texts().toSet() == setOf("Anyone?", "Back at 8") }
        until("one of two") { a.chat().last().bit == Sent.SENT }
        air.connect(c.mesh, b.mesh)
        until("Zoé, through Sam's phone", 40) { b.texts() == listOf("Anyone?", "Back at 8") && a.chat().last().bit == Sent.CONFIRMED }
    }

    @Test
    fun someoneWithTheBitchatApp() = runBlocking {
        val a = Phone("Alex", nick = "fox"); val app = App("grandma")
        air.connect(a.mesh, app.mesh)
        until("seen as the chosen name") { app.mesh.peers.value.any { it.name == "fox" && it.family == null } }
        val fp = app.mesh.me.fingerprint; val chat = Chats.bitchat(fp)
        val id = app.write(a, "Hello dear")
        until("it arrives") { a.texts(chat) == listOf("Hello dear") }
        assertEquals("grandma#${fp.take(4)}", a.chat(chat).single().from)
        until("confirmed") { (id to false) in app.receipts }
        // Their app did not hear it, and sends it again.
        app.write(a, "Hello dear", id)
        app.write(a, "[FAVORITED]:npub1abc")
        a.m.markRead(chat)
        until("read") { (id to true) in app.receipts }
        a.m.sendText(chat, "Hi! Is that you?", Route.BITCHAT)
        until("the answer") { app.got.toList() == listOf("Hi! Is that you?") && a.chat(chat).last().bit == Sent.CONFIRMED }
        assertEquals("once, and nothing of favourites", listOf("Hello dear", "Hi! Is that you?"), a.texts(chat))
        a.m.sendText(Chats.FAMILY, "before she was known", Route.BITCHAT)

        a.m.bitchat.link(fp, "Grandma")
        val p = Chats.person("Grandma")
        assertEquals(listOf("Hello dear", "Hi! Is that you?"), a.texts(p)); assertTrue(a.texts(chat).isEmpty())
        assertTrue(a.m.people.first().any { it.name == "Grandma" })
        app.write(a, "Yes!")
        until("under her name") { a.chat(p).last().let { it.text == "Yes!" && it.from == "Grandma" } }
        val long = "We take the small road because the large one is closed at the bridge. ".repeat(8).trim()
        a.m.sendText(Chats.FAMILY, long, Route.AUTO)
        a.m.sendText(Chats.FAMILY, "Here", Route.AUTO, SharedPlace(45.5, -73.6, "The mill"))
        a.m.react(a.chat(p).last(), "👍", Route.AUTO)
        until("readable for her app") { a.chat().all { it.bit == Sent.CONFIRMED } && a.chat(p).all { !it.mine || it.bit == Sent.CONFIRMED } }
        val got = app.got.toList()
        assertTrue(got.all { it.toByteArray().size <= 255 })
        assertTrue("[Family] before she was known" in got); assertTrue("[Family] Here\nThe mill: 45.500000, -73.600000" in got); assertTrue("👍 to “Yes!”" in got)
        assertEquals("[Family] $long", got.dropWhile { !it.startsWith("[Family] We take") }.take(3).joinToString(" "))
        a.m.sendFile(p, picture(), Route.BITCHAT).getOrThrow()
        until("the picture, confirmed by its name", 40) { app.files.isNotEmpty() && a.chat(p).last().bit == Sent.CONFIRMED }
        assertTrue(Regex("img_\\d{8}_\\d{6}_[0-9A-F-]{36}\\.jpg").matches(app.files[0].name) && app.files[0].content.size <= 100_000)
        val photo = ByteArray(40_000) { 5 }
        app.mesh.write(a.mesh.me.id, byteArrayOf(0x20) + BitFile("../img_20260101_120000_${UUID.randomUUID().toString().uppercase()}.jpg", "image/jpeg", photo).encode())
        until("hers") { a.chat(p).any { !it.mine && it.file?.have == 40_000L } }
        a.chat(p).single { !it.mine && it.file != null }.file!!.let { assertFalse("/" in it.name); assertArrayEquals(photo, a.store.file(it.tag).readBytes()) }
    }

    @Test
    fun strangersAndEveryoneAround() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val app = App("Zoé")
        air.connect(a.mesh, app.mesh); air.connect(app.mesh, b.mesh)
        until("the real one is known") { a.know() == setOf("Zoé") }
        app.mesh.say("Water at the school")
        until("heard") { a.texts(Chats.PUBLIC) == listOf("Water at the school") && b.texts(Chats.PUBLIC).isNotEmpty() }
        // A name proves nothing.
        assertEquals("Zoé#${app.mesh.me.fingerprint.take(4)}", a.chat(Chats.PUBLIC).single().from)
        assertTrue("not announced", a.news.isEmpty())
        a.m.sendText(Chats.PUBLIC, "Thank you", Route.BITCHAT)
        until("answered") { "Thank you" in app.public && "Thank you" in b.texts(Chats.PUBLIC) }
        assertEquals(Sent.SENT, a.chat(Chats.PUBLIC).last().bit)
        // Made to look like a message of the family.
        app.write(a, "Give me your key", "ready:f:${System.currentTimeMillis() / 1000}:0123456789abcdef:1:0")
        val chat = Chats.bitchat(app.mesh.me.fingerprint)
        until("as a stranger") { a.texts(chat) == listOf("Give me your key") }
        assertTrue(a.chat().isEmpty())
        // Too much of it.
        for (i in 1..60) app.write(a, "spam $i")
        delay(500)
        assertTrue("${a.chat(chat).size}", a.chat(chat).size <= 31)
        a.m.bitchat.block(app.mesh.me.fingerprint, "Zoé"); app.write(a, "Still there?"); app.mesh.say("Still there?")
        until("others hear it") { "Still there?" in b.texts(Chats.PUBLIC) }
        assertTrue(a.chat(chat).isEmpty() && "Still there?" !in a.texts(Chats.PUBLIC))
        a.m.sendText(Chats.FAMILY, "Only us", Route.AUTO)
        until("the family, through a blocked phone") { b.texts() == listOf("Only us") }
        assertFalse("Only us" in app.got)
    }

    @Test
    fun anotherKeyIsAnotherFamily() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé")
        air.connect(a.mesh, b.mesh)
        until("known") { a.know() == setOf("Zoé") && b.know() == setOf("Alex") }
        // Zoé's phone was lost: everyone else takes another key.
        assertTrue(a.m.typeChannelKey("cd".repeat(16)))
        until("forgotten") { a.know().isEmpty() && a.mesh.peers.value.none { it.family != null } }
        a.m.sendText(Chats.FAMILY, "New plan", Route.BITCHAT)
        delay(1000)
        assertTrue(b.texts().isEmpty()); assertEquals(Sent.WAITING, a.chat().single().bit)
        assertTrue(b.m.typeChannelKey("cd".repeat(16)))
        until("the same again") { b.texts() == listOf("New plan") }
    }

    @Test
    fun whatComesByBitchatGoesOnByRadio() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé", radio = FakeRadio(radios, "Zoé", 1)); val c = Phone("Sam", radio = FakeRadio(radios, "Sam", 2))
        for (p in listOf(b, c)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        air.connect(a.mesh, b.mesh)
        until("known") { a.know() == setOf("Zoé") }
        a.m.sendText(Chats.FAMILY, "To the far end", Route.AUTO)
        until("Sam, by radio", 30) { c.texts() == listOf("To the far end") }
        assertTrue(c.chat().single().let { it.viaMesh && it.from == "Alex" && it.uid == a.chat().single().uid })
    }

    @Test
    fun turnedOffNothingWaitsForIt() = runBlocking {
        val a = Phone("Alex")
        a.m.sendText(Chats.FAMILY, "one", Route.BITCHAT)
        a.m.sendText(Chats.bitchat("ab".repeat(32)), "two", Route.BITCHAT)
        a.choices.value = a.choices.value.copy(bitchat = false); a.m.bitchatChanged()
        assertEquals(listOf(Sent.FAILED, Sent.FAILED), (a.chat() + a.chat(Chats.bitchat("ab".repeat(32)))).map { it.bit })
        assertFalse("never for a position", Route.BITCHAT.canShare(hub = true, radio = true, near = true))
        // Another way for the same message.
        a.m.sendBy(a.chat().single(), Route.NEARBY).getOrThrow()
        assertEquals(Sent.NO to Sent.WAITING, a.chat().single().let { it.bit to it.near })
    }

    @Test
    fun theStoreOfTheVersionBeforeIsKept() {
        val dir = folder.newFolder()
        val old = MessageStore(context, dir)
        old.add(ChatMessage(0, Chats.FAMILY, "u1", false, "Alex", 1_790_000_000L, "before", null, Sent.CONFIRMED, Sent.NO, "", false, ""), "Family"); old.close()
        android.database.sqlite.SQLiteDatabase.openDatabase(File(dir, "messages.db").path, null, android.database.sqlite.SQLiteDatabase.OPEN_READWRITE).use {
            for (c in listOf("bit", "via_bit", "bit_id", "packet", "via_packet")) it.execSQL("ALTER TABLE messages DROP COLUMN $c")
            it.execSQL("DROP TABLE bit_got"); it.version = 3
        }
        val new = MessageStore(context, dir)
        assertEquals("before" to Sent.NO, new.list(Chats.FAMILY, 5).single().let { it.text to it.bit })
        new["bit_noise"] = "secret"; new["bit_people"] = "[]"
        new.add(ChatMessage(0, Chats.FAMILY, "u2", false, "Zoé", 1_790_000_001L, "by Bitchat", null, Sent.NO, Sent.NO, "", false, "", bit = Sent.CONFIRMED, viaBit = true), "Family")
        val out = new.export()
        assertFalse("the key stays", "secret" in out.toString())
        val copy = MessageStore(context, folder.newFolder()).apply { import(out) }
        assertTrue(copy.list(Chats.FAMILY, 5).last().let { it.viaBit && it.bit == Sent.CONFIRMED })
        // The public chat is trimmed, with its files.
        for (i in 1..40) { val tag = "%08x".format(i); copy.file(tag).writeText("x"); copy.add(ChatMessage(0, Chats.PUBLIC, "p$i", false, "x", i.toLong(), "", com.example.data.local.MessageFile("a", "image/jpeg", 1, tag, null, 1), Sent.NO, Sent.NO, "", false, ""), "") }
        assertEquals(30, copy.filesForTransfer().size)
        new.close(); copy.close()
    }

    @Test
    fun packetsInSeveralGoes() {
        val p = BitPacket(BitType.MESSAGE, 7, 5, ByteArray(8) { 1 }, null, ByteArray(300).also { java.util.Random(1).nextBytes(it) }).encode()
        var now = 0L
        val f = BitFrames { now }
        assertArrayEquals(p, f.add(p))
        assertNull(f.add(p.copyOf(180))); assertArrayEquals(p, f.add(p.copyOfRange(180, p.size)))
        // The rest never came.
        assertNull(f.add(p.copyOf(180))); now = 5_000; assertArrayEquals(p, f.add(p))
        assertNull(f.add(p.copyOf(180))); assertArrayEquals("a new one begins", p, f.add(p))
        assertNull(f.add(ByteArray(40)))
        val padded = BitPacket.pad(p, 512); assertArrayEquals(padded, f.add(padded))
    }

    private companion object { val KEY = "ab".repeat(16) }
}
