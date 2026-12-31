package com.example.nearby

import android.content.Context
import android.database.sqlite.SQLiteDatabase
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
import com.example.data.repository.MessageIds
import com.example.data.repository.Messenger
import com.example.data.repository.NearRules
import com.example.data.repository.PersonPosition
import com.example.data.repository.PositionFix
import com.example.data.repository.RadioState
import com.example.data.repository.Route
import com.example.mesh.FakeAir
import com.example.mesh.FakeHub
import com.example.mesh.FakeRadio
import com.example.mesh.unhex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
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
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket

/** Messages from phone to phone, over connections as Bluetooth and Wi-Fi Direct give them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class NearbyTest {
    @get:Rule val folder = TemporaryFolder()
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var hub: FakeHub? = null
    @After fun end() { scope.cancel(); hub?.server?.stop(0) }

    private inner class Phone(val name: String, val hubUrl: String? = null, key: String = KEY, near: Boolean = true, val radio: FakeRadio? = null, relay: Boolean = false) {
        val choices = MutableStateFlow(MessagingSettings(name, "device-$name", if (radio != null) "tcp:r:1" else "", nearBluetooth = near, nearRelay = relay))
        @Volatile var reachable = true
        val news = java.util.Collections.synchronizedList(mutableListOf<ChatMessage>())
        val store = MessageStore(context, folder.newFolder()).apply { this["channel"] = key }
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
                override suspend fun setRadio(address: String, name: String) = Unit
            },
            link = { radio!!.link() }, onNew = { _, _, m -> news += m }, pieceEvery = 5, askAfter = 1500, relayAfter = 300L..900L, store = store
        )
        fun chat(c: String = Chats.FAMILY) = store.list(c, 100)
        fun texts(c: String = Chats.FAMILY) = chat(c).map { it.text }
    }

    /** A connection; [slow]: milliseconds for each write. Closing it is going out of reach. */
    private fun meet(a: Phone, b: Phone, way: Way = Way.BLUETOOTH, slow: Long = 0, open: Boolean = false): () -> Unit {
        val server = ServerSocket(0)
        val one = Socket("127.0.0.1", server.localPort); val two = server.accept(); server.close()
        fun out(s: Socket): OutputStream = if (slow == 0L) s.getOutputStream() else object : FilterOutputStream(s.getOutputStream()) { override fun write(b: ByteArray) { Thread.sleep(slow); out.write(b) } }
        scope.launch { a.m.nearby.run(NearStream(way, true, one.getInputStream(), out(one)) { one.close() }, open) }
        scope.launch { b.m.nearby.run(NearStream(way, false, two.getInputStream(), out(two)) { two.close() }, open) }
        return { one.close(); two.close() }
    }

    private suspend fun until(what: String, seconds: Int = 15, test: suspend () -> Boolean) =
        assertTrue("$what did not happen in time", withTimeoutOrNull(seconds * 1000L) { while (!test()) delay(20); true } == true)

    @Test
    fun aMessageCrossesTheFamilyAndIsCarried() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val c = Phone("Sam")
        // Written with nobody around.
        a.m.sendText(Chats.FAMILY, "Meet at the bridge", Route.AUTO)
        delay(200)
        assertEquals(listOf(Sent.WAITING, Sent.NO, Sent.NO), a.chat().single().let { listOf(it.near, it.mesh, it.hub) })
        val ab = meet(a, b)
        until("to the next phone") { b.texts() == listOf("Meet at the bridge") }
        until("taken") { a.chat().single().near == Sent.SENT }
        assertEquals(listOf("Alex", true, false, a.chat().single().uid), b.chat().single().let { listOf(it.from, it.viaNear, it.viaMesh, it.uid) })
        until("in reach") { a.m.nearby.peers.value == listOf(NearPeer(b.store["near_dev"]!!, "Zoé", Way.BLUETOOTH)) }
        ab()
        until("out of reach") { a.m.nearby.peers.value.isEmpty() && b.m.nearby.peers.value.isEmpty() }

        // Zoé walks over to Sam, who never meets Alex.
        val bc = meet(b, c)
        until("carried") { c.texts() == listOf("Meet at the bridge") }
        assertEquals("Alex", c.chat().single().from)
        until("Sam knows Alex's phone") { "Alex" in c.m.people.first().map { it.name } }
        // To Alex only: Zoé's phone carries it there, and the confirmation back.
        val alex = Chats.person("Alex")
        c.m.sendText(alex, "Only for you", Route.NEARBY)
        until("handed over") { c.chat(alex).single().near == Sent.SENT }
        bc()
        meet(b, a)
        until("to one person") { a.texts(Chats.person("Sam")) == listOf("Only for you") }
        assertEquals("Zoé's phone cannot read it", listOf("Meet at the bridge"), b.store.chats().flatMap { b.texts(it.chat) })
        assertNotEquals(Sent.CONFIRMED, c.chat(alex).single().near)
        until("confirmation with Zoé") { b.m.nearby.parcels.list().size == a.m.nearby.parcels.list().size }
        meet(c, b)
        until("confirmed") { c.chat(alex).single().near == Sent.CONFIRMED }
        // All three in a chain: at once, and once only.
        b.m.sendText(Chats.FAMILY, "All here?", Route.AUTO)
        a.m.sendText(Chats.FAMILY, "Yes", Route.AUTO)
        until("everywhere") { listOf(a, b, c).all { it.texts().toSet() == setOf("Meet at the bridge", "All here?", "Yes") } }
        assertEquals(listOf(3, 3, 3), listOf(a, b, c).map { it.chat().size })
        assertEquals(2, a.news.size)
    }

    /** How phones talk to the one that stands in for the Hub, when there is no network. */
    @Test
    fun aPhoneOfTheFamilyAnswersAnother() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val x = Phone("Stranger", key = KEY.reversed())
        val big = ByteArray(700_000).also { java.util.Random(4).nextBytes(it) }
        b.m.nearby.onCall = { dev, ask -> if (dev == a.store["near_dev"]) ask + big else null }
        assertNull("not in reach", a.m.nearby.call("nobody", big, 500))
        val leave = meet(a, b)
        until("in reach") { a.m.nearby.peers.value.isNotEmpty() && b.m.nearby.peers.value.isNotEmpty() }
        val dev = b.store["near_dev"]!!
        assertArrayEquals(big + big, a.m.nearby.call(dev, big, 10_000))
        val many = List(4) { n -> scope.async { a.m.nearby.call(dev, byteArrayOf(n.toByte()), 10_000)!![0] } }.map { it.await().toInt() }
        assertEquals("each its own answer", listOf(0, 1, 2, 3), many)
        // One that does not stand in has nothing to say.
        assertNull(b.m.nearby.call(a.store["near_dev"]!!, big, 5_000))
        leave()
        until("apart") { a.m.nearby.peers.value.isEmpty() }
        assertNull(a.m.nearby.call(dev, big, 500))
        // Another family is relayed for, but gets no answer.
        val r = Phone("Relay", relay = true); val o = Phone("Other", key = KEY.reversed(), relay = true)
        r.m.nearby.onCall = { _, _ -> big }
        meet(r, o, open = true); meet(x, r)
        delay(500)
        assertNull(o.m.nearby.call(r.store["near_dev"].orEmpty(), byteArrayOf(1), 500)); assertNull(x.m.nearby.call(r.store["near_dev"].orEmpty(), byteArrayOf(1), 500))
    }

    @Test
    fun aTextOvertakesAPictureAndAPictureGoesOnWhereItStopped() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé")
        val big = File(folder.root, "map.pdf").apply { writeBytes(ByteArray(600_000).also { java.util.Random(1).nextBytes(it) }) }
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.NEARBY).getOrThrow()
        until("packed") { a.chat().single().nearId != null }
        val id = a.chat().single().nearId!!
        val leave = meet(a, b, slow = 30)
        until("part of it") { b.m.nearby.parcels.arrived(id) > 100_000 }
        a.m.sendText(Chats.FAMILY, "Map is coming", Route.NEARBY)
        until("text") { "Map is coming" in b.texts() }
        assertEquals("the file is still on its way", 1, b.chat().size)
        leave()
        until("apart") { b.m.nearby.peers.value.isEmpty() }
        val had = b.m.nearby.parcels.arrived(id)
        assertTrue(had in 100_000..599_999)
        meet(a, b, Way.WIFI)
        until("the file") { b.chat().size == 2 }
        val f = b.chat().first { it.file != null }.file!!
        assertEquals("map.pdf", f.name)
        assertArrayEquals(big.readBytes(), b.store.file(f.tag).readBytes())
        until("taken") { a.chat().all { it.near == Sent.SENT } }
    }

    @Test
    fun nearbyPhonesAndRadiosAreOneMesh() = runBlocking {
        val air = FakeAir()
        // No Hub at all. Alex and Kim have no radio; Zoé and Mum do, near Alex; Sam's radio is far away, with Kim next to it.
        val a = Phone("Alex"); val k = Phone("Kim")
        val b = Phone("Zoé", radio = FakeRadio(air, "Zoé", 1)); val m = Phone("Mum", radio = FakeRadio(air, "Mum", 2)); val c = Phone("Sam", radio = FakeRadio(air, "Sam", 3))
        for (p in listOf(b, m, c)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        delay(500)
        meet(a, b); meet(b, m); meet(c, k)
        a.m.sendText(Chats.FAMILY, "Meet at the bridge", Route.AUTO)
        until("over the hill and to the last phone", 30) { k.texts() == listOf("Meet at the bridge") }
        assertEquals(listOf("Alex", a.chat().single().uid), k.chat().single().let { listOf(it.from, it.uid) })
        assertTrue(c.chat().single().viaMesh && k.chat().single().viaNear)
        k.m.sendText(Chats.FAMILY, "Coming", Route.AUTO)
        until("and back", 30) { "Coming" in a.texts() }
        delay(1200)
        assertEquals("once each", List(5) { 2 }, listOf(a, b, m, c, k).map { it.chat().size })

        val fix = PositionFix(45.5, -73.5, 8.0, System.currentTimeMillis())
        a.m.offerNearby(fix, byHub = false)
        until("position", 30) { k.where("Alex")?.lat == 45.5 }
        a.m.stopPosition()
        until("stopped", 30) { listOf(b, m, c, k).all { it.where("Alex") == null } }
        // Only by nearby phones means not by radio either.
        a.choices.value = a.choices.value.copy(positions = Route.NEARBY)
        a.m.offerNearby(fix.copy(at = System.currentTimeMillis() + 2000), byHub = false, now = true)
        until("near") { m.where("Alex") != null }
        delay(1500)
        assertNull(c.where("Alex"))
    }

    @Test
    fun filesAndDirectMessagesCrossByRadioToo() = runBlocking {
        val air = FakeAir()
        // Alex and Kim have no radio. Zoé and Mum have one near Alex, Sam has one next to Kim.
        val a = Phone("Alex"); val k = Phone("Kim")
        val b = Phone("Zoé", radio = FakeRadio(air, "Zoé", 1)); val m = Phone("Mum", radio = FakeRadio(air, "Mum", 2)); val c = Phone("Sam", radio = FakeRadio(air, "Sam", 3))
        meet(a, b); meet(b, m); meet(c, k)
        for (p in listOf(b, m, c)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        val alex = Chats.person("Alex"); val kim = Chats.person("Kim")
        until("keys", 40) { "Kim" in a.m.people.first().map { it.name } && "Alex" in k.m.people.first().map { it.name } }

        // To one person, and the confirmation back.
        a.m.sendText(kim, "Only for you", Route.AUTO)
        until("to Kim", 40) { k.texts(alex) == listOf("Only for you") }
        until("confirmed", 40) { a.chat(kim).single().near == Sent.CONFIRMED }
        k.m.sendText(alex, "Thanks", Route.AUTO)
        until("back", 40) { "Thanks" in a.texts(kim) }
        // Someone with a radio to someone without.
        b.m.sendText(kim, "From Zoé", Route.AUTO)
        until("from a radio", 40) { k.texts(Chats.person("Zoé")) == listOf("From Zoé") }
        until("confirmed to a radio", 40) { b.chat(kim).single().let { it.near == Sent.CONFIRMED && it.mesh == Sent.NO } }
        assertTrue("nobody on the way can read them", listOf(m, c).all { p -> p.store.chats().none { it.last != null } })

        // A file for everyone, though packets get lost; as its writer's, once each.
        val note = File(folder.root, "note.bin").apply { writeBytes(ByteArray(2000).also { java.util.Random(4).nextBytes(it) }) }
        air.lose = 3
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(note), Route.AUTO).getOrThrow()
        until("on the air", 40) { m.chat().size == 1 && b.chat().size == 1 }
        until("file", 60) { k.chat().singleOrNull()?.file?.have == 2000L }
        assertArrayEquals(note.readBytes(), k.store.file(k.chat().single().file!!.tag).readBytes())
        assertEquals(listOf("Alex", a.chat().single().uid), k.chat().single().let { listOf(it.from, it.uid) })
        // A long text, too.
        val long = (1..120).joinToString(" ") { "word${it * 7919 % 1000}" }
        a.m.sendText(Chats.FAMILY, long, Route.AUTO)
        until("long text", 60) { long in k.texts() }
        // What is too large stays with the phones nearby, and so does what was meant for them alone.
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(30_000).also { java.util.Random(5).nextBytes(it) }) }
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.AUTO).getOrThrow()
        a.m.sendText(kim, "By phone only", Route.NEARBY)
        until("nearby", 30) { m.chat().size == 3 && m.m.nearby.parcels.list().size == a.m.nearby.parcels.list().size }
        assertEquals("some were lost", 0, air.lose)
        delay(2500)
        assertEquals(listOf(3, 3, 3, 2, 2), listOf(a, b, m, c, k).map { it.chat().size })
        assertFalse("By phone only" in k.texts(alex))
        assertEquals("quiet once all is said", air.packets, air.packets.also { delay(1500) })
    }

    @Test @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    fun aPictureForOnePersonCrossesByRadioAsASmallCopy() = runBlocking {
        val air = FakeAir()
        val a = Phone("Alex")
        // Sam's phone has a radio but does not look for phones nearby.
        val b = Phone("Zoé", radio = FakeRadio(air, "Zoé", 1)); val c = Phone("Sam", near = false, radio = FakeRadio(air, "Sam", 3))
        meet(a, b)
        for (p in listOf(b, c)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        val sam = Chats.person("Sam"); val alex = Chats.person("Alex")
        until("keys", 40) { "Sam" in a.m.people.first().map { it.name } && "Alex" in c.m.people.first().map { it.name } }
        val r = java.util.Random(1)
        val picture = android.graphics.Bitmap.createBitmap(IntArray(300 * 300) { r.nextInt() or (0xFF shl 24) }, 300, 300, android.graphics.Bitmap.Config.ARGB_8888)
        val bytes = java.io.ByteArrayOutputStream().also { picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray() 
        val source = File(folder.root, "photo.png").apply { writeBytes(bytes) }
        a.m.sendFile(sam, Uri.fromFile(source), Route.AUTO).getOrThrow()
        until("the picture", 60) { (c.chat(alex).singleOrNull()?.file?.have ?: 0) > 0 }
        assertTrue("small", c.chat(alex).single().file!!.have < 8000 && a.chat(sam).single().file!!.have > 8000)
        until("confirmed", 40) { a.chat(sam).single().near == Sent.CONFIRMED }
        assertTrue(b.store.chats().none { it.last != null })
        // And an answer, by the same way.
        c.m.sendText(alex, "Nice", Route.AUTO)
        until("answer", 40) { "Nice" in a.texts(sam) }
    }

    @Test
    fun aSealedMessageWithLostPacketsIsAskedForAgain() = runBlocking {
        val reader = com.example.mesh.MeshFileReader { null }
        val bytes = ByteArray(700).also { java.util.Random(6).nextBytes(it) }
        val id = Parcel.id(bytes).take(8)
        val pieces = com.example.mesh.MeshFiles.cutParcel(id, bytes, 165).map { com.example.mesh.MeshFiles.read(it) as com.example.mesh.MeshFiles.Packet.Piece }
        assertTrue(pieces.size == 5 && pieces.all { it.parcel })
        for (p in pieces) if (p.index != 2) assertNull(reader.addParcel(p, 0) { true })
        assertTrue("not a file on its way", reader.progress().isEmpty())
        val (from, request) = reader.toAsk(1000, 500).single()
        assertEquals(com.example.mesh.MeshFileReader.PARCELS, from)
        assertEquals(listOf(2), (com.example.mesh.MeshFiles.read(request) as com.example.mesh.MeshFiles.Packet.Missing).indexes)
        assertArrayEquals(bytes, reader.addParcel(pieces[2], 1100) { Parcel.id(it).startsWith(id) })
        assertNull("once", reader.addParcel(pieces[2], 1200) { true })
    }

    @Test
    fun otherFamiliesCarryWhatTheyCannotRead() = runBlocking {
        val theirs = "cd".repeat(16)
        val a = Phone("Alex", relay = true); val b = Phone("Zoé", relay = true)
        val x = Phone("Mallory", key = theirs, relay = true); val y = Phone("Trent", key = theirs, relay = true); val z = Phone("Other", key = "ef".repeat(16), relay = true)
        val shy = Phone("Shy", key = theirs)
        until("on") { listOf(a, b, x, y, z).all { it.m.nearby.relay } }
        for (p in listOf(a, b, x, y, z, shy)) p.m.nearby.newTag()
        a.m.sendText(Chats.FAMILY, "Meet at the bridge", Route.AUTO)
        a.m.offerNearby(PositionFix(45.5, -73.5, 8.0, System.currentTimeMillis()), byHub = false)
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(300_000).also { java.util.Random(3).nextBytes(it) }) }
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.NEARBY).getOrThrow()
        until("packed") { a.chat().all { it.nearId != null } }
        // Alex to a stranger, who walks to another, who meets Zoé.
        val ax = meet(a, x, open = true)
        until("with a stranger") { x.m.nearby.others.list().size == a.m.nearby.parcels.list().size - 1 }
        assertEquals("a stranger is no one of the family", listOf(0, 1), listOf(a.m.nearby.peers.value.size, a.m.nearby.strangers.value))
        assertTrue("sealed", x.m.nearby.others.list().all { Parcel.open(listOf(theirs.unhex()), x.m.nearby.others.file(it.id).readBytes()) == null })
        assertTrue(x.texts().isEmpty() && x.m.positions.first().isEmpty() && "Alex" !in x.m.people.first().map { it.name })
        assertTrue("nobody it is for has it yet", a.chat().all { it.near == Sent.WAITING })
        ax()
        until("apart") { x.m.nearby.strangers.value == 0 }
        // Within that family it goes on as well, and by a third one.
        meet(x, y); val yz = meet(y, z, open = true)
        until("two farther") { x.m.nearby.others.list().all { z.m.nearby.others[it.id] != null || z.m.nearby.parcels[it.id] != null } }
        yz()
        val zb = meet(z, b, open = true)
        until("arrived") { b.texts() == listOf("Meet at the bridge") && b.where("Alex")?.lat == 45.5 }
        assertEquals("Alex", b.chat().single().from)
        // And back, to Alex alone.
        until("Zoé knows Alex's phone") { "Alex" in b.m.people.first().map { it.name } }
        b.m.sendText(Chats.person("Alex"), "On my way", Route.NEARBY)
        meet(z, a, open = true)
        until("answered") { a.texts(Chats.person("Zoé")) == listOf("On my way") }
        until("confirmed") { b.chat(Chats.person("Alex")).single().near == Sent.CONFIRMED }
        zb()

        // Who does not take part is not connected, and turning it off leaves nothing.
        meet(shy, a, open = true)
        delay(500)
        assertTrue(shy.m.nearby.strangers.value == 0 && shy.m.nearby.others.list().isEmpty())
        x.choices.value = x.choices.value.copy(nearRelay = false)
        until("off") { x.m.nearby.others.list().isEmpty() && x.m.nearby.strangers.value == 0 }
    }

    @Test
    fun aStrangerWhoGivesNothingDoesNotKeepTheFamilyFromIt() = runBlocking {
        val a = Phone("Alex", relay = true); val b = Phone("Zoé", relay = true)
        until("on") { a.m.nearby.relay && b.m.nearby.relay }
        for (p in listOf(a, b)) p.m.nearby.newTag()
        a.m.sendText(Chats.FAMILY, "hello", Route.AUTO)
        until("packed") { a.chat().single().nearId != null }
        val o = a.m.nearby.parcels[a.chat().single().nearId!!]!!
        val server = ServerSocket(0)
        val s = Socket("127.0.0.1", server.localPort); val e = server.accept(); server.close()
        scope.launch { b.m.nearby.run(NearStream(Way.BLUETOOTH, false, s.getInputStream(), s.getOutputStream()) { s.close() }, open = true) }
        val evil = SecureStream.open(NearStream(Way.BLUETOOTH, true, e.getInputStream(), e.getOutputStream()) { e.close() }, "Ready, phones of any family".toByteArray())
        fun frame(kind: Int, fill: java.io.DataOutputStream.() -> Unit) = java.io.ByteArrayOutputStream().also { java.io.DataOutputStream(it).run { writeByte(kind); fill() } }.toByteArray()
        evil.send(frame(1) { writeUTF("00".repeat(6)); writeUTF(""); writeUTF("00".repeat(6)) })
        // It offers what the family has, junk of the wrong size and a path, and sends none of it.
        evil.send(frame(9) { writeShort(3); for ((id, size) in listOf(o.id to o.size, "ab".repeat(16) to 9_000_000, "../../messages.db" to 100)) { writeUTF(id); writeInt(size); writeInt(o.created.toInt()) } })
        val asked = mutableListOf<String>()
        while (asked.isEmpty()) java.io.DataInputStream(evil.receive().inputStream()).run { if (readByte().toInt() == 3) asked += readUTF() }
        assertEquals(listOf(o.id), asked)
        meet(a, b)
        until("from the family all the same") { b.texts() == listOf("hello") }
        e.close()
        // Room for others is limited, and apart from the family's.
        assertTrue(b.m.nearby.others.fits(Offer(o.id, 256 * 1024, o.created)) && !b.m.nearby.others.fits(Offer(o.id, 256 * 1024 + 1, o.created)))
        assertFalse(b.m.nearby.others.fits(Offer(o.id, 100, o.created - 3 * 86400)) || b.m.nearby.others.fits(Offer(o.id, 100, o.created + 7200)))
    }

    @Test
    fun strangersGetNothing() = runBlocking {
        val a = Phone("Alex"); val x = Phone("Mallory", key = "cd".repeat(16))
        a.m.sendText(Chats.FAMILY, "secret", Route.AUTO)
        meet(a, x)
        delay(1500)
        assertTrue(a.m.nearby.peers.value.isEmpty() && x.m.nearby.peers.value.isEmpty() && x.texts().isEmpty())
        assertEquals(Sent.WAITING, a.chat().single().near)
        // Its own words sent back do not make it talk either.
        val server = ServerSocket(0)
        val s = Socket("127.0.0.1", server.localPort); val echo = server.accept()
        Thread { runCatching { echo.getInputStream().copyTo(echo.getOutputStream()) } }.start()
        a.m.nearby.run(NearStream(Way.WIFI, true, s.getInputStream(), s.getOutputStream()) { s.close() })
        assertTrue(a.m.nearby.peers.value.isEmpty())
        echo.close(); server.close()
        // With the family's key, typed later, it all comes.
        x.m.typeChannelKey(KEY)
        meet(a, x)
        until("with the key") { x.texts() == listOf("secret") }

        assertNotEquals(NearWifi.network(KEY.unhex()), NearWifi.network("cd".repeat(16).unhex()))
        assertTrue(NearWifi.network(KEY.unhex()).let { (n, p) -> Regex("DIRECT-[0-9a-f]{2}-Ready-[0-9a-f]{6}").matches(n) && p.length == 32 })
        val tag = a.m.nearby.newTag()
        assertEquals(a.m.nearby.mark(tag), Phone("Zoé").m.nearby.mark(tag))
        val advert = NearAdvert.parse(NearAdvert(0x85, tag, a.m.nearby.mark(tag)).bytes())!!
        assertEquals(listOf(0x85, tag, a.m.nearby.mark(tag)), listOf(advert.psm, advert.tag, advert.mark))
        assertNull(NearAdvert.parse(ByteArray(3)))
    }

    @Test
    fun theHubAndTheRadioWorkAlongWithNearbyPhones() = runBlocking {
        val h = FakeHub().also { hub = it }
        val key = h.key
        val a = Phone("Alex", h.url, key); val b = Phone("Zoé", h.url, key); val web = Phone("Mum", h.url, key, near = false)
        for (p in listOf(a, b, web)) p.m.refresh().getOrThrow()
        b.reachable = false
        meet(a, b)
        until("in reach") { a.m.nearby.peers.value.size == 1 }
        // Mum writes on the Hub, which Zoé cannot reach: Alex's phone brings it. Zoé's answer goes back the same way.
        web.m.sendText(Chats.FAMILY, "Where are you?", Route.AUTO)
        until("on the Hub") { h.messages.size == 1 }
        a.m.refresh()
        until("brought to Zoé") { b.texts() == listOf("Where are you?") }
        b.m.sendText(Chats.FAMILY, "With Alex", Route.AUTO)
        until("brought to the Hub") { h.messages.size == 2 }
        web.m.refresh()
        assertEquals("With Alex" to "Zoé", web.chat().last().let { it.text to it.from })
        b.reachable = true
        b.m.refresh(); a.m.refresh()
        until("the Hub knows") { b.chat().all { it.hub == Sent.CONFIRMED } }
        assertEquals(listOf(2, 2, 2, 2), listOf(a, b, web).map { it.chat().size } + h.messages.size)
        // Only by the Hub.
        val before = a.m.nearby.parcels.list().size
        a.m.sendText(Chats.FAMILY, "Hub only", Route.HUB)
        until("sent") { h.messages.size == 3 }
        delay(200)
        assertEquals(before, a.m.nearby.parcels.list().size)

        // Without a Hub, with a radio: a file too large for the radio goes by nearby phones and is not a failure.
        val r = Phone("Sam", null, key, radio = FakeRadio(FakeAir(), "Sam", 7))
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(30_000).also { java.util.Random(2).nextBytes(it) }) }
        r.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.AUTO).getOrThrow()
        r.m.sendText(Chats.FAMILY, "hi", Route.AUTO)
        assertEquals(listOf(Sent.NO to Sent.WAITING, Sent.WAITING to Sent.WAITING), r.chat().map { it.mesh to it.near })
        // Turned off: nothing waits for it.
        r.choices.value = r.choices.value.copy(nearBluetooth = false)
        r.m.nearbyChanged()
        assertEquals(listOf(Sent.FAILED, Sent.NO), r.chat().map { it.near })
    }

    /** Chosen after it was sent: what waits is taken back, what is out stays, and it is one message everywhere. */
    @Test
    fun aSentMessageCanGoAnotherWay() = runBlocking {
        val h = FakeHub().also { hub = it }
        val air = FakeAir()
        val a = Phone("Alex", h.url, h.key, radio = FakeRadio(air, "Alex", 1)); val b = Phone("Zoé", key = h.key); val c = Phone("Sam", key = h.key, near = false, radio = FakeRadio(air, "Sam", 2))
        fun Phone.last(chat: String = Chats.FAMILY) = chat(chat).last()
        fun Phone.ways(chat: String = Chats.FAMILY) = last(chat).let { listOf(it.hub, it.mesh, it.near) }

        // Nobody is near: by the Hub instead. Who comes later does not get it from this phone.
        a.m.sendText(Chats.FAMILY, "Meet at the bridge", Route.NEARBY)
        until("packed") { a.last().nearId != null }
        val parcel = a.last().nearId!!
        a.m.sendBy(a.last(), Route.HUB).getOrThrow()
        until("on the Hub") { a.ways() == listOf(Sent.CONFIRMED, Sent.NO, Sent.NO) }
        assertNull(a.m.nearby.parcels[parcel])
        val ab = meet(a, b)
        until("in reach") { b.m.nearby.peers.value.isNotEmpty() }
        delay(500)
        assertEquals(emptyList<String>(), b.texts())
        // By nearby phones after all, beside the Hub.
        a.m.sendBy(a.last(), Route.NEARBY).getOrThrow()
        until("near") { b.texts() == listOf("Meet at the bridge") && a.ways() == listOf(Sent.CONFIRMED, Sent.NO, Sent.SENT) }
        assertEquals(a.last().uid, b.last().uid)
        // It is out: another way does not take it back.
        a.m.sendBy(a.last(), Route.MESH).getOrThrow()
        assertEquals(listOf(Sent.CONFIRMED, Sent.WAITING, Sent.SENT), a.ways())
        ab()

        // The radio is not there yet: what waits for it goes by the Hub, and is never on the air.
        a.m.sendText(Chats.FAMILY, "Bring water", Route.MESH)
        a.m.sendBy(a.last(), Route.HUB).getOrThrow()
        for (p in listOf(a, c)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        until("by radio") { c.texts() == listOf("Meet at the bridge") }
        until("both on the Hub") { h.messages.size == 2 }
        delay(1000)
        assertEquals(listOf("Meet at the bridge"), c.texts())
        assertEquals(1, b.chat().size)

        // To one person whose phone nobody met: by radio.
        val sam = Chats.person("Sam")
        until("Sam's radio") { a.store["people"].orEmpty().contains("Sam") }
        a.m.sendText(sam, "Only for you", Route.NEARBY)
        delay(200)
        assertEquals(listOf(Sent.NO, Sent.NO, Sent.WAITING), a.ways(sam))
        a.m.sendBy(a.last(sam), Route.MESH).getOrThrow()
        until("to Sam") { c.texts(Chats.person("Alex")) == listOf("Only for you") && a.ways(sam) == listOf(Sent.NO, Sent.CONFIRMED, Sent.NO) }

        // Too large for the radio: said at once, and it stays as it was.
        val big = File(folder.root, "big.bin").apply { writeBytes(ByteArray(30_000).also { java.util.Random(3).nextBytes(it) }) }
        a.m.sendFile(Chats.FAMILY, Uri.fromFile(big), Route.NEARBY).getOrThrow()
        assertTrue(a.m.sendBy(a.last(), Route.MESH).isFailure)
        assertEquals(listOf(Sent.NO, Sent.NO, Sent.WAITING), a.ways())
        assertEquals(Route.NEARBY.name, a.last().route)
    }

    private suspend fun Phone.where(name: String) = m.positions.first().find { it.name == name }

    @Test
    fun positionsCrossTheFamilyAndOnlyTheLastIsCarried() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val c = Phone("Sam"); val off = Phone("Mum", near = false)
        val now = System.currentTimeMillis()
        val fix = PositionFix(45.5017123, -73.5673124, 8.0, now)
        assertFalse("turned off", off.m.offerNearby(fix, byHub = false))
        // With nobody around: the first who comes gets it.
        assertTrue(a.m.offerNearby(fix, byHub = false))
        val ab = meet(a, b)
        until("to the next phone") { b.where("Alex") != null }
        assertEquals(Messenger.HeardPosition("Alex", 45.5017123, -73.5673124, 8.0, now / 1000 * 1000), b.where("Alex"))
        assertTrue("not one's own", a.m.positions.first().isEmpty())
        ab()
        until("apart") { b.m.nearby.peers.value.isEmpty() }
        val bc = meet(b, c)
        until("carried") { c.where("Alex")?.lat == 45.5017123 }
        // Too soon for another, unless asked for. It takes the place of the one before, on every phone.
        until("quiet") { listOf(b, c).map { it.m.nearby.parcels.list().size }.distinct().size == 1 }
        val carried = b.m.nearby.parcels.list().size
        meet(a, b)
        a.m.offerNearby(fix.copy(lat = 45.6), byHub = false)
        a.m.offerNearby(fix.copy(lat = 45.7, at = now + 1000), byHub = false, now = true)
        until("newer") { b.where("Alex")?.lat == 45.7 && c.where("Alex")?.lat == 45.7 }
        until("one parcel each") { listOf(a, b, c).all { it.m.nearby.parcels.list().size == carried } }
        // Sam goes away with it. Alex stops, and Sam hears of it later.
        bc()
        until("apart again") { c.m.nearby.peers.value.isEmpty() }
        a.m.stopPosition()
        until("gone") { b.where("Alex") == null }
        assertEquals(45.7, c.where("Alex")!!.lat, 0.0)
        meet(c, b)
        until("gone for Sam too") { c.where("Alex") == null }
        delay(300)
        assertNull("the old one does not come back", b.where("Alex"))
        assertEquals(0L, a.m.nearPositionAt.value)
        // Shared again, then not by this way any more.
        a.m.offerNearby(fix.copy(lat = 45.8, at = now + 5000), byHub = false)
        until("again") { c.where("Alex")?.lat == 45.8 }
        a.choices.value = a.choices.value.copy(positions = Route.MESH)
        assertFalse(a.m.offerNearby(fix.copy(lat = 45.9), byHub = false, now = true))
        assertEquals(carried - 1, a.m.nearby.parcels.list().size)
    }

    @Test
    fun aPositionReachesTheHubThroughAnotherPhoneUnlessItMustNot() = runBlocking {
        val h = FakeHub().also { hub = it }
        val a = Phone("Alex", h.url, h.key); val b = Phone("Zoé", h.url, h.key)
        b.m.refresh().getOrThrow()
        a.reachable = false
        meet(a, b)
        val id = "mesh-${MessageIds.hash("alex")}"
        val fix = PositionFix(45.5, -73.5, null, System.currentTimeMillis())
        a.m.offerNearby(fix, byHub = false)
        until("on the Hub") { h.people[id]?.getDouble("lat") == 45.5 }
        // The Hub has it already.
        a.m.offerNearby(fix.copy(lat = 45.6, at = fix.at + 1000), byHub = true, now = true)
        until("newer") { b.where("Alex")?.lat == 45.6 }
        // By nearby phones only.
        a.choices.value = a.choices.value.copy(positions = Route.NEARBY)
        a.m.offerNearby(fix.copy(lat = 45.7, at = fix.at + 2000), byHub = false, now = true)
        until("newest") { b.where("Alex")?.lat == 45.7 }
        delay(300)
        assertEquals(45.5, h.people[id]!!.getDouble("lat"), 0.0)
        assertFalse("not by radio either", a.m.offerPosition(fix, byHub = false, now = true))
        a.choices.value = a.choices.value.copy(positions = Route.HUB)
        assertFalse(a.m.offerNearby(fix, byHub = false, now = true))
        a.m.stopPosition()
        until("gone from the Hub") { id !in h.people }
    }

    @Test
    fun positionsFromTheHubAndTheRadioArePassedOn() = runBlocking {
        fun person(name: String, lat: Double, at: Long) = PersonPosition("device-$name", name, lat, -73.5, 5.0, null, at)
        val air = FakeAir()
        // Zoé and Kim reach the Hub, Sam has a radio, and Alex only nearby phones.
        val a = Phone("Alex"); val b = Phone("Zoé", "http://127.0.0.1:1"); val k = Phone("Kim", "http://127.0.0.1:1")
        val r = Phone("Sam", radio = FakeRadio(air, "Sam", 1)); val far = Phone("Dad", radio = FakeRadio(air, "Dad", 2), near = false)
        listOf(b, k).forEach { it.reachable = false }
        val now = System.currentTimeMillis() / 1000 * 1000
        fun words(p: Phone) = p.m.nearby.parcels.list().count { o -> Parcel.open(listOf(KEY.unhex()), p.m.nearby.parcels.file(o.id).readBytes()) is NearBody.Position }
        b.m.hubPeople(listOf(person("Mum", 45.1, now - 90_000), person("Zoé", 45.0, now), person("Alex", 45.0, now)), now)
        assertEquals("Mum and Alex, not Zoé's own", 2, words(b))
        meet(a, b); meet(b, k)
        until("from the Hub") { a.where("Mum")?.lat == 45.1 && k.where("Mum") != null }
        assertTrue("not one's own", a.m.positions.first().none { it.name == "Alex" })
        // Both pass on the same: one parcel, and none for a step.
        k.m.hubPeople(listOf(person("Mum", 45.1, now - 89_000)), now - 1)
        delay(200)
        assertEquals(1, k.m.positions.first().count { it.name == "Mum" })
        assertEquals(2, words(k))
        k.m.hubPeople(listOf(person("Mum", 45.2, now - 1000)), now - 1)
        until("moved") { a.where("Mum")?.lat == 45.2 }
        assertEquals(2, words(a))

        // An answer from before it came says nothing; a later one without them ends it everywhere.
        b.m.hubPeople(emptyList(), now - 60_000)
        delay(200)
        assertEquals(45.2, a.where("Mum")!!.lat, 0.0)
        b.m.hubPeople(emptyList(), System.currentTimeMillis() + 1)
        until("gone") { listOf(a, b, k).all { it.where("Mum") == null } }
        // A slower phone does not bring them back.
        k.m.hubPeople(listOf(person("Mum", 45.2, now - 1000)), now)
        delay(300)
        assertNull(a.where("Mum"))

        // By radio, kept off the Hub or not, and the end of it.
        for (p in listOf(r, far)) { scope.launch { p.m.runRadio(200) }; until("radio") { p.m.radio.value.status == RadioState.Status.ON } }
        delay(500)
        meet(a, r)
        assertTrue(far.m.offerPosition(PositionFix(46.0, -73.5, 8.0, now), byHub = false, now = true))
        until("from the radio") { a.where("Dad")?.lat == 46.0 && b.where("Dad")?.lat == 46.0 }
        // Ended by the radio, not by the Hub, which never had it.
        b.m.hubPeople(emptyList(), System.currentTimeMillis() + 1)
        delay(200)
        assertEquals(46.0, a.where("Dad")!!.lat, 0.0)
        far.m.stopPosition()
        until("stopped") { listOf(a, b, k, r).all { it.where("Dad") == null } }
    }

    @Test
    fun whoStopsIsForgottenAlsoWhereOthersPassedItOn() = runBlocking {
        val a = Phone("Alex"); val b = Phone("Zoé"); val c = Phone("Sam")
        val now = System.currentTimeMillis()
        a.choices.value = a.choices.value.copy(positions = Route.HUB)
        b.m.hubPeople(listOf(PersonPosition("device-Alex", "Alex", 45.0, -73.5, null, null, now - 5000)), now)
        meet(b, c)
        until("passed on") { c.where("Alex") != null }
        a.m.stopPosition()
        meet(a, b)
        until("stopped") { c.where("Alex") == null }
        // The Hub has not heard of it yet.
        b.m.hubPeople(listOf(PersonPosition("device-Alex", "Alex", 45.0, -73.5, null, null, now - 5000)), System.currentTimeMillis())
        delay(300)
        assertNull(c.where("Alex"))
    }

    @Test
    fun positionRules() {
        val at = PositionFix(45.5, -73.5, 4.0, 0)
        val near = at.copy(lat = 45.50005); val far = at.copy(lat = 45.501)
        assertTrue(NearRules.worthSending(null, 0, at, 0))
        assertFalse("too soon", NearRules.worthSending(at, 0, far, 59_000))
        assertTrue("walked", NearRules.worthSending(at, 0, far, 60_000))
        assertFalse("GPS wobble", NearRules.worthSending(at, 0, near, 4 * 60_000))
        assertTrue(NearRules.worthSending(at, 0, at, 5 * 60_000))
        assertTrue(Route.AUTO.canShare(hub = false, radio = false, near = true) && Route.HUB.canShare(hub = false, radio = true, near = false))
        assertFalse("never by a way that was not chosen", Route.NEARBY.canShare(hub = true, radio = true, near = false) || Route.MESH.canShare(hub = true, radio = false, near = true))
        val p = Parcel.pack(KEY.unhex(), 5, NearBody.Position("d", "Zoé", true, NearBody.Spot(1.5, -2.5, null, 7)))
        (Parcel.open(listOf(KEY.unhex()), p) as NearBody.Position).let { assertEquals(listOf("d", "Zoé", true, 1.5, -2.5, null, 7L), listOf(it.dev, it.name, it.forHub, it.spot!!.lat, it.spot!!.lon, it.spot!!.acc, it.spot!!.time)) }
    }

    @Test
    fun parcels() {
        val key = KEY.unhex()
        val now = System.currentTimeMillis() / 1000
        val m = NearBody.Message("Zoé", now, "Où es-tu ? 💧", null)
        assertArrayEquals("the same on every phone", Parcel.pack(key, now, m), Parcel.pack(key, now, m))
        val p = Parcel.pack(key, now, m)
        assertEquals("Où es-tu ? 💧", (Parcel.open(listOf("cd".repeat(16).unhex(), key), p) as NearBody.Message).text)
        assertNull(Parcel.open(listOf("cd".repeat(16).unhex()), p))
        assertNull("changed on the way", Parcel.open(listOf(key), p.copyOf().also { it[4] = (it[4] + 1).toByte() }))

        val store = ParcelStore(folder.newFolder(), maxBytes = 1000)
        val old = Parcel.pack(key, now - 8 * 86400, m)
        assertFalse("too old", store.wants(Offer(Parcel.id(old), old.size, now - 8 * 86400)))
        assertFalse("not a name for a file", store.wants(Offer("../../messages.db", 100, now)))
        assertFalse("too large", store.wants(Offer("ab".repeat(16), Parcel.MAX + 1, now)))
        val ids = (1..20).map { store.add(Parcel.pack(key, now - 100 + it, m)) }
        assertTrue(store.list().sumOf { it.size } <= 1000 && store[ids.last()] != null && store[ids.first()] == null)
        assertFalse("dropped for room, not taken again", store.wants(Offer(ids.first(), 100, now - 99)))
    }

    @Test
    fun messagesFromTheVersionBeforeAreKept() {
        val dir = folder.newFolder()
        SQLiteDatabase.openOrCreateDatabase(File(dir, "messages.db"), null).use { db ->
            db.execSQL("CREATE TABLE messages(id INTEGER PRIMARY KEY AUTOINCREMENT, chat TEXT NOT NULL, uid TEXT NOT NULL, mine INTEGER NOT NULL, name TEXT NOT NULL, time INTEGER NOT NULL, text TEXT NOT NULL, file_name TEXT, file_mime TEXT, file_size INTEGER, file_tag TEXT, file_hub TEXT, have INTEGER NOT NULL DEFAULT 0, hub INTEGER NOT NULL, mesh INTEGER NOT NULL, route TEXT NOT NULL, via_mesh INTEGER NOT NULL, error TEXT NOT NULL DEFAULT '', UNIQUE(chat, uid, mine))")
            db.execSQL("CREATE TABLE chats(chat TEXT PRIMARY KEY, title TEXT NOT NULL, read_id INTEGER NOT NULL DEFAULT 0, compress INTEGER NOT NULL DEFAULT 1)")
            db.execSQL("CREATE TABLE kv(key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.execSQL("INSERT INTO messages(chat, uid, mine, name, time, text, hub, mesh, route, via_mesh) VALUES ('family', '${MessageIds.hash("x")}', 0, 'Zoé', 1790000000, 'before', 3, 0, '', 0)")
            db.version = 1
        }
        val store = MessageStore(context, dir)
        assertEquals(listOf("before" to Sent.NO), store.list(Chats.FAMILY, 10).map { it.text to it.near })
        val copy = MessageStore(context, folder.newFolder()).apply { import(store.export()) }
        assertEquals("before", copy.list(Chats.FAMILY, 10).single().text)
    }

    private companion object { val KEY = "ab".repeat(16) }
}
