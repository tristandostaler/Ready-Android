package com.example.packet

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.MessageStore
import com.example.data.local.MessagingSettings
import com.example.data.local.Sent
import com.example.data.local.ServerConfig
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import com.example.data.repository.Chats
import com.example.data.repository.HandheldMessages
import com.example.data.repository.HubVault
import com.example.data.repository.MessageIds
import com.example.data.repository.Messenger
import com.example.data.repository.PositionFix
import com.example.data.repository.RadioState
import com.example.data.repository.Route
import com.example.data.repository.SharedPlace
import com.example.mesh.MeshLink
import com.example.mesh.unhex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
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
import java.io.File
import java.util.Collections

/** Messages and positions by handheld radios with a packet modem, which hear each other on [Air]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HandheldTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = Air()
    private val key = "ab".repeat(16)
    @After fun end() = scope.cancel()

    /** What every modem hears. */
    private class Air {
        val modems = Collections.synchronizedList(mutableListOf<Modem>())
        val said = Collections.synchronizedList(mutableListOf<Ax25Frame>())
        val times = Collections.synchronizedList(mutableListOf<Long>())
        @Volatile var loses: (n: Int, to: Modem) -> Boolean = { _, _ -> false }
        fun say(from: Modem?, frame: ByteArray) {
            times += System.nanoTime() / 1_000_000; said += Ax25Frame.read(frame)!!
            val n = said.size
            for (m in modems.toList()) if (m !== from && !loses(n, m)) m.hear(frame)
        }
    }

    /** As the apps on the radio: bytes in pieces of 20, and what was heard without a phone is kept. */
    private inner class Modem : MeshLink {
        override var frames = Channel<ByteArray>(Channel.UNLIMITED)
        private val reader = Kiss.Reader { kind, data ->
            if (kind == Kiss.DATA) { assertTrue("${data.size} bytes", data.size in 15..330); air.say(this, data) }
            else if (kind == Kiss.TX_DELAY) keying = data.single() * 10
            else if (data.toString(Charsets.US_ASCII) == "AGE") { kept.forEach { give(Kiss.HARDWARE, "AGE".toByteArray() + byteArrayOf(1, 0)); give(Kiss.DATA, it) }; kept.clear(); give(Kiss.HARDWARE, "END".toByteArray()) }
            else if (data.toString(Charsets.US_ASCII) == "TEL") give(Kiss.HARDWARE, "TEL".toByteArray() + byteArrayOf(0x1F, 0x40, 77, 0, 0, 0, 0, 0, 0))
        }
        val kept = mutableListOf<ByteArray>()
        @Volatile var open = false
        @Volatile var keying = 300
        private fun give(kind: Int, data: ByteArray) = Kiss.frame(kind, data).toList().chunked(20).forEach { frames.trySend(it.toByteArray()) }
        fun hear(frame: ByteArray) { assertTrue("${frame.size} bytes", frame.size <= 254); if (open) give(Kiss.DATA, frame) else kept += frame }
        override suspend fun open() { frames = Channel(Channel.UNLIMITED); open = true }
        override suspend fun send(frame: ByteArray) { assertTrue(frame.size <= 20); reader.feed(frame) }
        override fun close() { open = false; frames.close() }
    }

    private inner class Phone(val name: String, call: String, key: String = this@HandheldTest.key, positions: Boolean = false, frs: Boolean = false) {
        val modem = Modem().also { air.modems += it }
        val choices = MutableStateFlow(MessagingSettings(name, MessageIds.hash(name).repeat(2), handheld = "ble:$name", handheldName = "UV5RKISS", callSign = call, handheldPositions = positions, frs = frs))
        val store = MessageStore(context, folder.newFolder()).apply { this["channel"] = key }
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
            link = { error("no MeshCore radio") }, store = store, handheldLink = { modem },
            handheldPace = HandheldMessages.Pace(gap = 5, perByte = 0.0, confirm = 10L..60L, again = 300, listen = 80, spacing = 400)
        )
        suspend fun on() = apply { scope.launch { m.runHandheld(200) }; until("radio of $name") { m.handheldState.value.status == RadioState.Status.ON } }
        fun chat(c: String = Chats.FAMILY) = store.list(c, 100)
        fun texts(c: String = Chats.FAMILY) = chat(c).map { it.text }
    }
    private suspend fun until(what: String, seconds: Int = 15, test: suspend () -> Boolean) =
        assertTrue("$what did not happen in time", withTimeoutOrNull(seconds * 1000L) { while (!test()) delay(20); true } == true)

    @Test
    fun framesOfTheModem() {
        val data = byteArrayOf(1, 0xC0.toByte(), 2, 0xDB.toByte(), 3)
        assertEquals("c00001dbdc02dbdd03c0", Kiss.frame(0, data).joinToString("") { "%02x".format(it) })
        val got = mutableListOf<Pair<Int, ByteArray>>()
        val r = Kiss.Reader(10) { k, d -> got += k to d }
        r.feed(byteArrayOf(9, 9))
        Kiss.frame(0, data).forEach { r.feed(byteArrayOf(it)) }
        r.feed(Kiss.frame(0, ByteArray(50)) + Kiss.frame(6, "TEL".toByteArray()))
        assertEquals(listOf(9, 0, 6), got.map { it.first })
        assertArrayEquals(data, got[1].second)
    }

    @Test
    fun packetsAsOtherProgramsKnowThem() {
        // N0CALL-7 to APRS by WIDE1-1, worked out by hand from the AX.25 specification.
        val f = Ax25Frame("N0CALL-7", "APRS", listOf("WIDE1-1"), ">Hi".toByteArray())
        assertEquals("82a0a4a64040e09c6086829898" + "6eae92888a624063" + "03f03e4869", f.bytes().joinToString("") { "%02x".format(it) })
        val back = Ax25Frame.read(f.bytes())!!
        assertEquals(listOf("N0CALL-7", "APRS", "WIDE1-1", ">Hi"), listOf(back.from, back.to, back.path.single(), back.info.toString(Charsets.UTF_8)))
        // Repeated by someone: the mark of that does not change the name.
        assertEquals("WIDE1-1", Ax25Frame.read(f.bytes().also { it[20] = (it[20].toInt() or 0x80).toByte() })!!.path.single())
        for (bad in listOf(ByteArray(0), ByteArray(40), ByteArray(40) { -1 }, f.bytes().copyOf(15))) assertNull(Ax25Frame.read(bad))
        assertEquals(listOf("VA2ABC", "VA2ABC-7", "K1A", null, null, null, null, null), listOf(" va2abc ", "VA2ABC-7", "k1a-0", "VA2ABC-16", "ABCDEF", "VA2ABCD", "12", "").map(CallSign::of))
    }

    @Test
    fun aprsForms() {
        assertEquals(":VA2ABC-7 :On arrive à 17 h 1{0a", Aprs.message("VA2ABC-7", "On arrive à 17 h{1", "0a").toString(Charsets.UTF_8))
        fun read(s: String) = Aprs.readMessage(s.toByteArray())!!.let { listOf(it.to, it.text, it.id, it.ack, it.rejected) }
        assertEquals(listOf("VA2ABC-7", "Hello", "12", null, null), read(":VA2ABC-7 :Hello{12\r"))
        assertEquals(listOf("N0CALL", "Hello", null, null, null), read(":N0CALL   :Hello"))
        assertEquals(listOf("N0CALL", "Hello", "MM", "AA", null), read(":N0CALL   :Hello{MM}AA"))
        assertEquals(listOf("N0CALL", "", null, "0a", null), read(":N0CALL   :ack0a"))
        assertEquals(listOf("N0CALL", "", null, null, "7"), read(":N0CALL   :rej7"))
        assertNull(Aprs.readMessage("!4903.50N/07201.75W-".toByteArray()))
        // 49° 3.50' N, 72° 1.75' W, the example of the APRS specification.
        assertTrue(Aprs.position(49 + 3.5 / 60, -(72 + 1.75 / 60), "x").startsWith("=4903.50N/07201.75W["))
        for ((lat, lon) in listOf(45.501689 to -73.567256, -33.856784 to 151.215297, 0.0 to 0.0, 90.0 to -180.0, 59.9999999 to 9.9999999, -0.00001 to 0.00001)) {
            val (a, o, said) = Aprs.readPosition(Aprs.position(lat, lon, "Zoé {|"))!!
            assertEquals(lat, a, 2e-6); assertEquals(lon, o, 2e-6); assertEquals("Zoé {|", said)
        }
    }

    @Test
    fun onlyTheFamilysKeyIsTaken() {
        val text = "Écris-moi 💧 ".repeat(60)
        val parts = FamilyPacket.message(key, "Zoé | 100%", "Alex", 1790000000, text)
        assertTrue("${parts.size}", parts.size > 3 && parts.all { it.size <= FamilyPacket.MAX_INFO })
        val read = parts.map { FamilyPacket.read(listOf("cd".repeat(16), key), it) as FamilyPacket.Part }
        assertEquals(text, read.sortedBy { it.index }.fold(ByteArray(0)) { a, p -> a + p.text }.toString(Charsets.UTF_8))
        assertEquals(listOf("Zoé | 100%", "Alex", 1790000000L), read[1].let { listOf(it.from, it.to, it.time) })
        assertNull("another family", FamilyPacket.read(listOf("cd".repeat(16)), parts[0]))
        for (i in parts[0].indices) assertNull("changed at $i", FamilyPacket.read(listOf(key), parts[0].copyOf().also { it[i] = (it[i].toInt() xor 1).toByte() }))
        val p = FamilyPacket.read(listOf(key), FamilyPacket.position(key, FamilyPacket.Position(45.501689, -73.567256, 7.6, 1790000000, false, "Zoé Roy"))) as FamilyPacket.Position
        assertEquals(listOf("Zoé Roy", 8.0, 1790000000L, false), listOf(p.name, p.acc, p.time, p.forHub))
        val shown = FamilyPacket.position(key, FamilyPacket.Position(45.501689, -73.567256, null, 1790000000, true, "Zoé")).toString(Charsets.UTF_8)
        assertTrue(shown, shown.startsWith("=4530.10N/07334.03W[!w") && "!Zoé {R1" in shown)
        assertNull("moved", FamilyPacket.read(listOf(key), shown.replace("4530", "4630").toByteArray()))
        assertTrue(runCatching { FamilyPacket.message(key, "Zoé", null, 1790000000, "x".repeat(3000)) }.exceptionOrNull()!!.message!!.startsWith("Too long"))
    }

    @Test
    fun theFamilyAndOnePerson() = runBlocking {
        val a = Phone("Alex", "VA2AAA").on(); val b = Phone("Zoé", "VA2BBB").on(); val c = Phone("Sam", "VA2CCC").on(); val x = Phone("Stranger", "VA2XXX", "cd".repeat(16)).on()
        assertEquals(77, a.m.handheldState.first { it.battery != null }.battery)
        a.m.sendText(Chats.FAMILY, "At the cabin", Route.PACKET)
        until("heard") { b.texts() == listOf("At the cabin") && c.texts() == listOf("At the cabin") }
        until("confirmed") { a.chat().single().packet == Sent.CONFIRMED }
        b.chat().single().let { assertEquals(listOf("Alex", true, false, false), listOf(it.from, it.viaPacket, it.viaMesh, it.viaNear)); assertEquals(a.chat().single().uid, it.uid) }
        until("met") { b.m.people.first().any { it.name == "Alex" && it.call == "VA2AAA" } }

        b.m.sendText(Chats.person("Alex"), "Only for you", Route.PACKET, SharedPlace(45.5, -73.5, "Spring"))
        until("to one person") { a.chat(Chats.person("Zoé")).size == 1 && b.chat(Chats.person("Alex")).single().packet == Sent.CONFIRMED }
        b.m.react(b.chat().single(), "👍", Route.PACKET)
        until("reaction") { a.m.conversation(Chats.FAMILY).first().reactions.values.flatten().singleOrNull()?.emoji == "👍" }
        delay(500)
        assertEquals(listOf(0, 0), listOf(c.chat(Chats.person("Zoé")).size, c.chat(Chats.person("Alex")).size))
        assertTrue(x.store.chats().isEmpty())
        assertTrue("with Ready's name on it", air.said.all { it.to == FamilyPacket.TO && it.path.isEmpty() })

        val file = File(folder.root, "a.txt").apply { writeText("x") }
        assertTrue(a.m.sendFile(Chats.FAMILY, Uri.fromFile(file), Route.PACKET).exceptionOrNull()!!.message!!.contains("cannot carry files"))
    }

    @Test
    fun onlyWhatWasChosenGoesOnTheAir() = runBlocking {
        val a = Phone("Alex", "VA2AAA").on(); Phone("Zoé", "VA2BBB").on()
        for (r in Route.entries - Route.PACKET) a.m.sendText(Chats.FAMILY, "By $r", r)
        // Sharing is on, but not this way.
        assertFalse(a.m.offerHandheld(PositionFix(45.5, -73.5, 5.0, System.currentTimeMillis())))
        delay(600)
        assertTrue(air.said.isEmpty())
        // The same message by another way, and the other way around.
        val m = a.chat().first { it.route == "MESH" }
        a.m.sendBy(m, Route.PACKET).getOrThrow()
        until("sent") { a.store.byId(m.id)!!.packet == Sent.CONFIRMED }
        assertEquals(Sent.NO, a.store.byId(m.id)!!.mesh)
        a.choices.value = a.choices.value.copy(callSign = "")
        a.m.sendText(Chats.FAMILY, "Without a call sign", Route.PACKET)
        val n = air.said.size
        delay(500)
        assertEquals(n, air.said.size)
        a.m.sendBy(a.chat().last(), Route.MESH).getOrThrow()
        assertEquals(listOf(Sent.NO, Sent.WAITING), a.chat().last().let { listOf(it.packet, it.mesh) })
    }

    @Test
    fun whatIsLostGoesAgain() = runBlocking {
        val a = Phone("Alex", "VA2AAA").on(); val b = Phone("Zoé", "VA2BBB").on()
        air.loses = { n, _ -> n == 2 || n == 4 }
        val long = (1..90).joinToString(" ") { "word$it" }
        a.m.sendText(Chats.FAMILY, long, Route.PACKET)
        until("all of it") { b.texts() == listOf(long) && a.chat().single().packet == Sent.CONFIRMED }
        assertTrue("only what was missing: ${air.said.size}", air.said.size in 6..11)

        air.loses = { _, _ -> true }
        a.m.sendText(Chats.FAMILY, "Anyone?", Route.PACKET)
        until("given up") { a.chat().last().packet == Sent.FAILED }
        assertTrue(a.chat().last().error.startsWith("Nobody confirmed"))
        air.loses = { _, _ -> false }
        a.m.retry(a.chat().last())
        until("at last") { b.texts().last() == "Anyone?" && a.chat().last().packet == Sent.CONFIRMED }
        assertEquals(2, b.chat().size)
    }

    @Test
    fun aMessageHeardWithoutAPhoneIsConfirmedLater() = runBlocking {
        val a = Phone("Alex", "VA2AAA").on(); val b = Phone("Zoé", "VA2BBB")
        a.m.sendText(Chats.FAMILY, "Are you there?", Route.PACKET)
        until("given up") { a.chat().single().packet == Sent.FAILED }
        b.on()
        until("confirmed late") { b.texts() == listOf("Are you there?") && a.chat().single().packet == Sent.CONFIRMED }
    }

    @Test
    fun positionsAndTheirEnd() = runBlocking {
        val a = Phone("Alex", "VA2AAA", positions = true).on(); val b = Phone("Zoé", "VA2BBB").on()
        assertTrue(a.m.offerHandheld(PositionFix(45.501689, -73.567256, 7.0, System.currentTimeMillis())))
        until("on the map") { b.m.positions.first().singleOrNull()?.let { it.name == "Alex" && Math.abs(it.lat - 45.501689) < 1e-5 } == true }
        val n = air.said.size
        assertTrue(a.m.offerHandheld(PositionFix(45.502, -73.567256, 7.0, System.currentTimeMillis())))
        delay(300)
        assertEquals("not each time", n, air.said.size)
        // An old one, said again by someone who recorded it, moves nobody.
        val old = air.said.last()
        delay(1100)
        a.m.offerHandheld(PositionFix(45.6, -73.5, 7.0, System.currentTimeMillis()), now = true)
        until("moved") { b.m.positions.first().single().lat > 45.59 }
        air.say(null, old.bytes())
        delay(200)
        assertTrue(b.m.positions.first().single().lat > 45.59)
        a.m.stopPosition()
        a.m.stopTold()
        until("gone") { b.m.positions.first().isEmpty() }
        assertTrue(a.store["packet_stop"] != null || air.said.size > n)
    }

    @Test
    fun shortPacketsForFrs() {
        // 1200 bits a second: 250 ms to key, 50 to switch, and 20 zeros and flags at the end of an empty frame.
        assertEquals(300 + 37, Frs.millis(ByteArray(0)))
        // A zero goes in after each five ones: 16 ones are 19 bits.
        assertEquals(Math.ceil((44 + 19) / 1.2).toInt() + 300, Frs.millis(byteArrayOf(-1, -1)))
        for (text in listOf("On my way", "Écris-moi 💧 ".repeat(8), "?".repeat(150), "~".repeat(150), "word ".repeat(40))) {
            val parts = FamilyPacket.message(key, "Alexandra", "Zoé", 1790000000, text, short = true)
            assertEquals(parts.size, Frs.parts("Alexandra", "Zoé", text))
            assertTrue("$text: ${parts.map { Frs.millis(Frs.frame(it)) }}", parts.all { Frs.fits(it) })
            assertEquals(text, parts.map { FamilyPacket.read(listOf(key), it) as FamilyPacket.Part }.fold(ByteArray(0)) { a, p -> a + p.text }.toString(Charsets.UTF_8))
        }
        assertEquals(1, Frs.parts("Alex", null, "x".repeat(40)))
        assertNull(Frs.parts("Alex", null, "x".repeat(400)))
        assertNull(Frs.parts("A name that is much too long for a second of sound on the air", null, "x"))
        assertTrue(Frs.fits(FamilyPacket.position(key, FamilyPacket.Position(-45.501689, -173.567256, 12.0, 1790000000, true, "Alexandra Roy"))))
        assertNull("not a call sign", CallSign.of(Frs.FROM))
    }

    @Test
    fun onFrsEachPacketGoesOnceAndNothingByItself() = runBlocking {
        val a = Phone("Alex", "", positions = true, frs = true).on(); val b = Phone("Zoé", "VA2BBB", frs = true).on()
        until("short keying") { a.modem.keying == 250 }
        val long = (1..20).joinToString(" ") { "word$it" }
        a.m.sendText(Chats.FAMILY, long, Route.PACKET)
        until("all of it") { b.texts() == listOf(long) && a.chat().single().packet == Sent.ONCE }
        val n = air.said.size
        assertTrue("$n", n in 3..4)
        assertTrue(air.said.all { it.from == Frs.FROM && it.path.isEmpty() && Frs.fits(it.info) })
        assertTrue("${air.times}", air.times.zipWithNext { x, y -> y - x }.all { it >= 390 })
        // No position by itself, and an APRS message gets no answer.
        assertFalse(a.m.offerHandheld(PositionFix(45.5, -73.5, 5.0, System.currentTimeMillis())))
        air.say(null, Ax25Frame("N0CALL", "APDR16", emptyList(), ":VA2BBB   :Hello{5".toByteArray()).bytes())
        b.modem.close()
        until("connected again") { b.modem.open }
        a.modem.close()
        until("connected again") { a.modem.open }
        delay(900)
        assertEquals("nothing confirmed or repeated", n + 1, air.said.size)
        assertTrue(b.chat(Chats.APRS + "N0CALL").isEmpty())
        assertEquals(listOf("Alex"), b.m.people.first().filter { it.call == "" }.map { it.name })

        // The user can send it again; the others have it once.
        a.m.retry(a.chat().single())
        until("again") { air.said.size == 2 * n + 1 && a.chat().single().packet == Sent.ONCE }
        delay(100)
        assertEquals(1, b.chat().size)

        a.m.sendHandheldOnce(PositionFix(45.501689, -73.567256, 7.0, System.currentTimeMillis()))
        until("on the map") { b.m.positions.first().singleOrNull()?.name == "Alex" }
        a.m.stopPosition()
        until("gone") { b.m.positions.first().isEmpty() }
        val all = air.said.size
        delay(900)
        assertEquals("said once", all, air.said.size)
        a.m.sendText(Chats.APRS + "N0CALL", "Hi", Route.AUTO)
        until("refused") { a.chat(Chats.APRS + "N0CALL").single().packet == Sent.FAILED }
    }

    @Test
    fun fromAmateurRadioToFrsAndBack() = runBlocking {
        val a = Phone("Alex", "VA2AAA").on(); val b = Phone("Zoé", "VA2BBB").on()
        air.loses = { _, _ -> true }
        a.m.sendText(Chats.FAMILY, "Anyone?", Route.PACKET)
        until("sent") { a.chat().single().packet == Sent.SENT }
        for (p in listOf(a, b)) { p.choices.value = p.choices.value.copy(frs = true); p.m.handheldChanged() }
        until("given up there") { a.chat().single().packet == Sent.FAILED }
        val n = air.said.size
        air.loses = { _, _ -> false }
        delay(700)
        assertEquals("not on the other channel", n, air.said.size)
        a.m.sendText(Chats.FAMILY, "Here now", Route.PACKET)
        until("heard") { b.texts() == listOf("Here now") }
        for (p in listOf(a, b)) { p.choices.value = p.choices.value.copy(frs = false); p.m.handheldChanged() }
        until("usual keying") { a.modem.keying == 300 && b.modem.keying == 300 }
        a.m.sendText(Chats.FAMILY, "And back", Route.PACKET)
        until("confirmed") { a.chat().last().packet == Sent.CONFIRMED }
        assertEquals("VA2AAA", air.said.first { it.info.toString(Charsets.UTF_8).endsWith("And back") }.from)
        assertEquals(Sent.ONCE, a.chat()[1].packet)
        val other = MessageStore(context, folder.newFolder()).apply { import(a.store.export()) }
        assertEquals(Sent.ONCE, other.list(Chats.FAMILY, 10)[1].packet)
    }

    @Test
    fun stationsWithoutReady() = runBlocking {
        val a = Phone("Alex", "VA2AAA-7").on()
        val chat = Chats.APRS + "N0CALL"
        fun says(info: String) = air.say(null, Ax25Frame("N0CALL", "APDR16", listOf("WIDE1-1"), info.toByteArray()).bytes())
        says(":VA2AAA-7 :Hello there{5"); says(":VA2AAA-7 :Hello there{5"); says(":VA2AAA   :For another radio{6"); says("=4530.10N/07334.03W[on foot")
        until("heard") { a.texts(chat) == listOf("Hello there") }
        until("confirmed") { air.said.any { it.from == "VA2AAA-7" && it.info.toString(Charsets.UTF_8) == ":N0CALL   :ack5" } }
        assertTrue("nobody of the family", a.m.people.first().isEmpty() && a.m.positions.first().isEmpty())

        a.m.sendText(chat, "See you there", Route.AUTO, SharedPlace(45.5, -73.5, "Spring"))
        until("asked") { air.said.any { it.info.toString(Charsets.UTF_8).startsWith(":N0CALL   :See you there Spring 45.50000, -73.50000{") } }
        val id = air.said.last { it.from == "VA2AAA-7" }.info.toString(Charsets.UTF_8).substringAfter('{')
        says(":VA2AAA-7 :ack$id")
        until("they have it") { a.chat(chat).last().packet == Sent.CONFIRMED }
        a.m.sendText(chat, "word ".repeat(30), Route.AUTO)
        assertEquals(5, a.chat(chat).size)
        delay(300)
        assertEquals("not for the family", 0, a.chat().size)
    }

    @Test
    fun messagesOf191Stay() = staysAfterUpgrade(3)

    /** That version had Bitchat, and no handheld radios. */
    @Test
    fun messagesOf192Stay() = staysAfterUpgrade(4)

    private fun staysAfterUpgrade(version: Int) {
        val dir = folder.newFolder()
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(File(dir, "messages.db"), null).use { db ->
            db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, chat TEXT NOT NULL, uid TEXT NOT NULL, mine INTEGER NOT NULL, name TEXT NOT NULL, time INTEGER NOT NULL, text TEXT NOT NULL, file_name TEXT, file_mime TEXT, file_size INTEGER, file_tag TEXT, file_hub TEXT, have INTEGER NOT NULL DEFAULT 0, hub INTEGER NOT NULL, mesh INTEGER NOT NULL, route TEXT NOT NULL, via_mesh INTEGER NOT NULL, error TEXT NOT NULL DEFAULT '', near INTEGER NOT NULL DEFAULT 0, via_near INTEGER NOT NULL DEFAULT 0, near_id TEXT, hub_rev INTEGER NOT NULL DEFAULT 0, seen INTEGER NOT NULL DEFAULT 0, UNIQUE(chat, uid, mine))")
            db.execSQL("CREATE TABLE chats(chat TEXT PRIMARY KEY, title TEXT NOT NULL, read_id INTEGER NOT NULL DEFAULT 0, compress INTEGER NOT NULL DEFAULT 1)")
            db.execSQL("CREATE TABLE kv(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("INSERT INTO chats(chat, title) VALUES('family', 'Family')")
            db.execSQL("INSERT INTO messages(chat, uid, mine, name, time, text, hub, mesh, route, via_mesh) VALUES('family', 'abababababababab', 1, 'Alex', 1790000000, 'Before', 3, 0, 'AUTO', 0)")
            if (version == 4) {
                for (c in listOf("bit INTEGER NOT NULL DEFAULT 0", "via_bit INTEGER NOT NULL DEFAULT 0", "bit_id TEXT")) db.execSQL("ALTER TABLE messages ADD COLUMN $c")
                db.execSQL("CREATE TABLE bit_got(id INTEGER NOT NULL, fp TEXT NOT NULL, part INTEGER NOT NULL, PRIMARY KEY(id, fp, part))")
            }
            db.version = version
        }
        val s = MessageStore(context, dir)
        val m = s.list(Chats.FAMILY, 10).single()
        assertEquals(listOf("Before", Sent.CONFIRMED, Sent.NO, false, Sent.NO), listOf(m.text, m.hub, m.packet, m.viaPacket, m.bit))
        assertTrue(s.bitGot(m.id).isEmpty())
        s.setPacket(m.id, Sent.CONFIRMED)
        val other = MessageStore(context, folder.newFolder()).apply { import(s.export()) }
        assertEquals(Sent.CONFIRMED, other.list(Chats.FAMILY, 10).single().packet)
    }
}
