package com.example.mesh

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MeshSessionTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun end() = scope.cancel()

    private class On(val session: MeshSession, val got: Channel<MeshIncoming>, val ended: CompletableDeferred<Throwable>)

    private suspend fun start(link: MeshLink): On {
        val got = Channel<MeshIncoming>(Channel.UNLIMITED)
        val ready = CompletableDeferred<Unit>()
        val ended = CompletableDeferred<Throwable>()
        val s = MeshSession(link) { got.send(it) }
        scope.launch { try { s.run { ready.complete(Unit) } } catch (e: Throwable) { ended.complete(e); ready.completeExceptionally(e) } }
        withTimeout(10_000) { ready.await() }
        return On(s, got, ended)
    }

    @Test
    fun connectsAndSendsToAChannelAndToAPerson() = runBlocking {
        val air = FakeAir()
        val a = FakeRadio(air, "Alex", 1)
        val b = FakeRadio(air, "Sam 🚒", 2)
        val server = b.serve()
        val one = start(a.link())
        // The other one over the network, to test that way too.
        val two = start(TcpLink(RadioAddress.network("127.0.0.1:${server.localPort}")!!))
        assertEquals("Alex", one.session.self.name)
        assertEquals("Test board", one.session.device.model)
        assertEquals(4010, two.session.battery.value)

        val family = ByteArray(16) { 42 }
        assertEquals("not over the public channel", 1, one.session.channel("Family", family))
        assertEquals(1, two.session.channel("Family", family))
        one.session.sendChannelText(1, "hello: all", 1000)
        withTimeout(5000) { two.got.receive() as MeshIncoming.Channel }.let { assertEquals(listOf("Alex", "hello: all", 1000L, 1), listOf(it.sender, it.text, it.time, it.index)) }
        one.session.sendChannelData(1, MeshAppData.MCO, MeshAppData.envelope("Alex", MeshAppData.MCMP3, byteArrayOf(1, 2)))
        withTimeout(5000) { two.got.receive() as MeshIncoming.Data }.let { assertArrayEquals(byteArrayOf(1, 2), MeshAppData.open(it.data).body) }

        one.session.addPerson(b.key.hex(), "Sam")
        two.session.addPerson(a.key.hex(), "Alex")
        a.loseConfirmations = 1
        assertTrue(one.session.sendDirect(b.key.hex(), "lunch?", 2000))
        repeat(2) { assertEquals("lunch?", (withTimeout(5000) { two.got.receive() } as MeshIncoming.Direct).text) }

        // A new key takes the place of the old one.
        assertEquals(1, one.session.channel("Family", ByteArray(16) { 43 }, old = family))
        assertEquals(7, a.channels.count { it.first.isEmpty() } + 1)
        server.close()
    }

    @Test
    fun saysWhenARadioIsGoneOrTooOld() = runBlocking {
        val link = FakeRadio(FakeAir(), "Old", 3, version = 8).link()
        val on = start(link)
        assertFalse(on.session.takesData)
        link.close()
        assertTrue(withTimeout(5000) { on.ended.await() } is IOException)
        assertNull(RadioAddress.network("not an address"))
        assertEquals("tcp:radio.local:5000", RadioAddress.network(" radio.local ").toString())
    }

    @Test
    fun filesSurviveLostPieces() {
        val mcmp = Mcmp.get(ApplicationProvider.getApplicationContext<Context>())
        val picture = ByteArray(5000) { (it * 31 + it / 7).toByte() }
        for (room in listOf(MeshProtocol.MAX_CHANNEL_DATA, MeshFiles.TEXT_ROOM)) {
            val pieces = MeshFiles.cut(mcmp, MeshFile("0a0b0c0d", 77, "Zoé", "carte d'été.webp", "image/webp", picture), room)
            assertTrue(pieces.all { it.size <= room && MeshFiles.text(it.copyOf(minOf(it.size, MeshFiles.TEXT_ROOM))).length <= MeshProtocol.MAX_TEXT })
            val reader = MeshFileReader { mcmp }
            fun give(b: ByteArray) = reader.add("x", MeshFiles.read(b) as MeshFiles.Packet.Piece, 0)
            pieces.forEachIndexed { i, p -> if (i != 0 && i != 3) assertNull(give(p)) }
            assertEquals("too early to ask", 0, reader.toAsk(1000, 20_000).size)
            val asked = MeshFiles.read(reader.toAsk(30_000, 20_000).single().second) as MeshFiles.Packet.Missing
            assertEquals(listOf(0, 3), asked.indexes)
            give(pieces[3])
            val f = give(pieces[0])!!
            assertArrayEquals(picture, f.content)
            assertEquals(listOf("carte d'été.webp", "Zoé", 77L), listOf(f.name, f.sender, f.time))
            assertNull("a repeat is not a second file", give(pieces[0]))
        }
        val note = "Meet at the community centre at noon. ".repeat(20).toByteArray()
        assertTrue(MeshFiles.pack(mcmp, "text/plain", note).second.size < note.size / 5)
    }
}
