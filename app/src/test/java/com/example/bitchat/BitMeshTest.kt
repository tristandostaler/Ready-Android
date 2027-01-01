package com.example.bitchat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CopyOnWriteArrayList

/** Connects phones without Bluetooth. Used by other tests too. */
internal class FakeAirwaves(private val scope: CoroutineScope) {
    /** Everything that went over the air. */
    val sent = CopyOnWriteArrayList<ByteArray>()
    /** False: this packet is lost. */
    @Volatile var passes: (ByteArray) -> Boolean = { true }
    inner class End(private val mine: BitMesh) : BitLink {
        lateinit var other: End
        val inbox = Channel<ByteArray>(Channel.UNLIMITED)
        override val room = 514
        override fun send(packet: ByteArray, bulk: Boolean) { sent += packet; if (passes(packet)) other.inbox.trySend(packet) }
        override fun close() { mine.detach(this); other.mine.detach(other) }
        fun run() = scope.launch { for (b in inbox) mine.received(this@End, b) }
    }
    fun connect(a: BitMesh, b: BitMesh): BitLink {
        val x = End(a); val y = End(b); x.other = y; y.other = x
        x.run(); y.run(); a.attach(x); b.attach(y)
        return x
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BitMeshTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val air = FakeAirwaves(scope)
    @After fun end() = scope.cancel()

    private inner class Phone(n: Int, name: String, val key: String? = null, real: String = name) {
        val me = BitIdentity(ByteArray(32) { (n * 5 + 3).toByte() }, ByteArray(32) { (n + 90).toByte() })
        var ahead = 0L
        val mesh = BitMesh(me, scope, clock = { System.currentTimeMillis() + ahead }, relayAfter = 0L..5L).also { m -> m.name = name; key?.let { k -> m.setFamily(BitFamily.mark(k, me.noise, real)) { noise, mark -> BitFamily.name(k, noise, mark) } } }
        val events = CopyOnWriteArrayList<BitEvent>()
        init { scope.launch { for (e in mesh.events) events += e }; scope.launch { while (true) { mesh.tick(); delay(50) } } }
        fun sees(p: Phone) = mesh.peers.value.find { it.id == p.me.id }
        suspend fun write(to: Phone, inside: ByteArray) { until("a line") { mesh.canWrite(to.me.id) }; assertTrue(mesh.write(to.me.id, inside)) }
        inline fun <reified T> got() = events.filterIsInstance<T>()
    }
    private suspend fun until(what: String, test: () -> Boolean) = assertTrue("$what did not happen in time", withTimeoutOrNull(15_000) { while (!test()) delay(10); true } == true)

    @Test fun messagesThroughPhonesInBetween() = runBlocking {
        val a = Phone(1, "alex"); val b = Phone(2, "bo"); val c = Phone(3, "cleo"); val d = Phone(4, "dan")
        air.connect(a.mesh, b.mesh); air.connect(b.mesh, c.mesh); air.connect(c.mesh, d.mesh)
        until("everyone knows everyone") { listOf(a, b, c, d).let { all -> all.all { x -> all.all { it === x || x.sees(it) != null } } } }
        assertTrue(a.sees(b)!!.direct); assertFalse(a.sees(d)!!.direct); assertEquals("dan", a.sees(d)!!.name)
        a.write(d, BitInside.message("m1", "Meet at the old mill", false))
        until("the message") { d.got<BitEvent.Private>().isNotEmpty() }
        d.got<BitEvent.Private>().single().let { assertEquals("m1" to "Meet at the old mill", it.id to it.text); assertEquals("alex", it.peer.name) }
        d.write(a, byteArrayOf(BitInside.DELIVERED.toByte()) + "m1".toByteArray())
        until("the confirmation") { a.got<BitEvent.Receipt>().any { it.id == "m1" && !it.read } }
        assertTrue("those in between get nothing", b.got<BitEvent.Private>().isEmpty() && c.got<BitEvent.Private>().isEmpty())
        assertTrue("nobody can read it on the way", air.sent.none { "old mill" in it.toString(Charsets.ISO_8859_1) })

        assertTrue(a.mesh.say("Hello everyone"))
        until("all hear it") { listOf(b, c, d).all { p -> p.got<BitEvent.Public>().map { it.text } == listOf("Hello everyone") } }
        val photo = ByteArray(90_000).also { java.util.Random(3).nextBytes(it) }
        until("files") { a.mesh.takesFiles(d.me.id) }
        a.write(d, byteArrayOf(BitInside.FILE.toByte()) + BitFile("img_20260101_120000_0A0B0C0D-0000-4000-8000-000000000000.jpg", "image/jpeg", photo).encode())
        until("the picture") { d.got<BitEvent.PrivateFile>().isNotEmpty() }
        d.got<BitEvent.PrivateFile>().single().let { assertArrayEquals(photo, it.file.content); assertTrue(it.id.startsWith("media-")) }
        assertTrue(a.mesh.sayFile(BitFile("map.png", "image/png", photo)))
        until("all have the picture") { listOf(b, c, d).all { it.got<BitEvent.PublicFile>().singleOrNull()?.file?.content.contentEquals(photo) } }
        // It ends by itself: nothing goes round and round.
        delay(300); val n = air.sent.size; delay(300)
        assertTrue("quiet again", air.sent.size - n < 60)
        a.mesh.leave()
        until("a is gone") { listOf(b, c, d).none { it.sees(a) != null } }
    }

    /** Who fills a gap can be faster than who passes a packet on: it must still reach everyone. */
    @Test fun everyoneIsKnownHoweverItCame() = runBlocking {
        repeat(40) { r ->
            val all = List(4) { Phone(20 + r % 20 * 4 + it, "n$it") }
            for (i in 0..2) air.connect(all[i].mesh, all[i + 1].mesh)
            until("round $r") { all.all { x -> all.all { it === x || x.sees(it) != null } } }
            all.forEach { it.mesh.leave() }
        }
    }

    @Test fun whoComesLaterHearsWhatWasSaid() = runBlocking {
        val a = Phone(1, "alex"); val b = Phone(2, "bo"); val c = Phone(3, "cleo")
        val ab = air.connect(a.mesh, b.mesh)
        until("a and b") { a.sees(b)?.direct == true && b.sees(a)?.direct == true }
        a.mesh.say("The bridge is closed")
        until("b hears") { b.got<BitEvent.Public>().isNotEmpty() }
        ab.close()
        air.connect(b.mesh, c.mesh)
        until("c hears it from b") { c.got<BitEvent.Public>().map { it.text to it.peer.name } == listOf("The bridge is closed" to "alex") }
    }

    @Test fun aPhoneThatStartedAgainIsGreetedAgain() = runBlocking {
        val a = Phone(1, "alex"); val b = Phone(2, "bo")
        val l = air.connect(a.mesh, b.mesh)
        until("a and b") { a.sees(b) != null && b.sees(a) != null }
        a.write(b, BitInside.message("1", "one", false))
        until("one") { b.got<BitEvent.Private>().size == 1 }
        l.close()
        val again = Phone(2, "bo")
        air.connect(a.mesh, again.mesh)
        until("again") { again.sees(a) != null && a.sees(again)?.direct == true }
        // The first one cannot be read, and makes a new line.
        a.mesh.write(b.me.id, BitInside.message("2", "two", false))
        until("two") { a.mesh.write(b.me.id, BitInside.message("2", "two", false)); Thread.sleep(50); again.got<BitEvent.Private>().any { it.text == "two" } }
    }

    @Test fun bothGreetAtOnceAndPacketsAreLost() = runBlocking {
        repeat(5) { round ->
            val a = Phone(10 + 2 * round, "a"); val b = Phone(11 + 2 * round, "b")
            air.connect(a.mesh, b.mesh)
            until("a and b") { a.sees(b) != null && b.sees(a) != null }
            a.mesh.canWrite(b.me.id); b.mesh.canWrite(a.me.id)
            until("one line") { a.mesh.canWrite(b.me.id) && b.mesh.canWrite(a.me.id) }
            until("b hears") { a.mesh.write(b.me.id, BitInside.message("x", "hi", false)); Thread.sleep(20); b.got<BitEvent.Private>().isNotEmpty() }
            until("a hears") { b.mesh.write(a.me.id, BitInside.message("y", "hi", false)); Thread.sleep(20); a.got<BitEvent.Private>().isNotEmpty() }
        }
    }

    @Test fun theFamilyIsKnownAndNobodyPassesForIt() = runBlocking {
        val key = "ab".repeat(16)
        val a = Phone(1, "anon1", key, "Alex"); val b = Phone(2, "anon2", key, "Zoé"); val c = Phone(3, "Zoé")
        air.connect(a.mesh, b.mesh); air.connect(a.mesh, c.mesh)
        until("all") { a.sees(b) != null && a.sees(c) != null && c.sees(b) != null && b.sees(a) != null && c.sees(a) != null }
        assertEquals("Zoé", a.sees(b)!!.family); assertEquals("Alex", b.sees(a)!!.family); assertEquals(null, a.sees(c)!!.family); assertEquals(null, c.sees(a)!!.family)
        assertTrue("the real name is not in the air", air.sent.none { "Alex" in it.toString(Charsets.UTF_8) })

        // Someone with the family's mark copied into what they announce.
        val thief = BitIdentity(ByteArray(32) { 77 }, ByteArray(32) { 78 })
        val got = Channel<ByteArray>(Channel.UNLIMITED)
        val link = object : BitLink { override val room = 514; override fun send(packet: ByteArray, bulk: Boolean) { got.trySend(packet) }; override fun close() = Unit }
        a.mesh.attach(link)
        fun say(p: BitPacket) = a.mesh.received(link, p.encode())
        val now = System.currentTimeMillis()
        say(thief.sign(BitPacket(BitType.ANNOUNCE, 7, now, thief.idBytes, null, Announcement("x", thief.noise, thief.signing, mark = b.mesh.mark).encode())))
        assertEquals(null, a.mesh.peers.value.find { it.id == thief.id }!!.family)
        // In someone else's name, with one's own signature, or none.
        say(thief.sign(BitPacket(BitType.ANNOUNCE, 7, now + 1, b.me.idBytes, null, Announcement("y", b.me.noise, thief.signing).encode())))
        say(thief.sign(BitPacket(BitType.MESSAGE, 7, now + 2, b.me.idBytes, null, "I am Zoé".toByteArray())))
        say(BitPacket(BitType.MESSAGE, 7, now + 3, b.me.idBytes, null, "I am Zoé".toByteArray()))
        say(thief.sign(BitPacket(BitType.LEAVE, 7, now + 4, b.me.idBytes, null, ByteArray(0))))
        say(thief.sign(BitPacket(BitType.MESSAGE, 7, now - 7 * 3_600_000, thief.idBytes, null, "old".toByteArray())))
        for (junk in 0 until 300) a.mesh.received(link, ByteArray(junk).also { java.util.Random(junk.toLong()).nextBytes(it); if (junk > 1) { it[0] = 1; it[1] = (junk % 48).toByte() } })
        delay(200)
        assertEquals("anon2", a.sees(b)!!.name)
        assertTrue(a.got<BitEvent.Public>().isEmpty())
        a.write(b, BitInside.message("1", "still works", false))
        until("b") { b.got<BitEvent.Private>().any { it.text == "still works" } }
    }

    @Test fun whoIsSilentIsGone() = runBlocking {
        val a = Phone(1, "alex"); val b = Phone(2, "bo")
        val l = air.connect(a.mesh, b.mesh)
        until("a and b") { a.sees(b) != null }
        l.close()
        assertFalse(a.sees(b)!!.direct)
        a.ahead = 200_000
        until("gone") { a.sees(b) == null }
    }
}
