package com.example.mesh

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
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
        val two = start(linkTo(ApplicationProvider.getApplicationContext(), RadioAddress.network("127.0.0.1:${server.localPort}")!!))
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

    /** What Android would give for a plugged-in board. */
    private class FakePort(private val radio: FakeRadio) : UsbPort {
        private val out = java.util.concurrent.LinkedBlockingQueue<ByteArray>()
        // The cable cuts the bytes anywhere.
        private fun say(f: ByteArray) = synchronized(this) { (byteArrayOf('>'.code.toByte(), f.size.toByte(), 0) + f).toList().chunked(5).forEach { out.put(it.toByteArray()) } }
        init { radio.push = { say(it) }; out.put("boot: 1 > 0\r\nheap>>".toByteArray()) }
        @Volatile var silent = false
        override fun read() = out.take().takeIf { it.isNotEmpty() }
        override fun write(data: ByteArray) {
            assertEquals('<'.code, data[0].toInt())
            assertEquals(data.size - 3, (data[1].toInt() and 0xFF) or ((data[2].toInt() and 0xFF) shl 8))
            if (!silent) radio.handle(data.drop(3).toByteArray()).forEach(::say)
        }
        override fun close() { out.put(ByteArray(0)) }
    }

    @Test
    fun talksOverAUsbCable() = runBlocking {
        val air = FakeAir()
        val port = FakePort(FakeRadio(air, "Cable", 4))
        val on = start(UsbLink { port.also { Thread.sleep(1100) } })
        assertEquals("Cable", on.session.self.name)
        assertEquals(8, on.session.channels.size)
        // Also while a command waits for its answer.
        port.silent = true
        val asked = async(Dispatchers.Default) { runCatching { on.session.addPerson("ab".repeat(32), "Sam") }.exceptionOrNull()?.message }
        delay(200)
        port.close()
        assertEquals("The radio was unplugged", withTimeout(5000) { asked.await() })
        assertEquals("The radio was unplugged", withTimeout(5000) { on.ended.await() }.message)
    }

    @Test
    fun setsUpTheSerialChips() {
        fun said(chip: UsbChip) = mutableListOf<String>().also { l -> chip.setUp({ t, r, v, i, d -> l += "%02x %02x %04x %04x %s".format(t, r, v, i, d?.hex().orEmpty()).trim(); d?.size ?: 0 }, 0) }
        assertEquals(listOf("21 20 0000 0000 00c20100000008", "21 22 0003 0000"), said(UsbChip.CDC))
        assertEquals(listOf("41 00 0001 0000", "41 07 0300 0000", "41 13 0000 0000 " + "00".repeat(16), "41 1e 0000 0000 00c20100", "41 03 0800 0000"), said(UsbChip.CP210X))
        // 115200 baud is 0xCC83 and 0x08 for a CH340, as in Linux's driver.
        assertEquals(listOf("40 9a 1312 cc83", "40 9a 0f2c 0008"), said(UsbChip.CH34X).filter { " 1312 " in it || " 0f2c " in it }.distinct())
        assertTrue(runCatching { UsbChip.CDC.setUp({ _, _, _, _, _ -> -1 }, 0) }.exceptionOrNull() is IOException)
        assertEquals(listOf(UsbChip.CP210X, UsbChip.CH34X, UsbChip.CDC, UsbChip.CDC, null), listOf(UsbChip.of(0x10C4, 0xEA60, false), UsbChip.of(0x1A86, 0x7523, false), UsbChip.of(0x1A86, 0x55D4, true), UsbChip.of(0x303A, 0x1001, true), UsbChip.of(0x046D, 0xC077, false)))
        assertEquals("usb:10c4:ea60", RadioAddress.parse("usb:10c4:ea60").toString())
    }

    @Test
    fun findsRadiosOnTheWifi() = runBlocking {
        fun ip(s: String) = java.net.InetAddress.getByName(s).address
        val all = WifiRadios.neighbours(ip("192.168.1.20"), 24)
        assertEquals(listOf("192.168.1.1", "192.168.1.254", 253), listOf(all.first(), all.last(), all.size))
        assertFalse("192.168.1.20" in all)
        assertEquals(listOf("172.16.5.1", 253), WifiRadios.neighbours(ip("172.16.5.9"), 16).let { listOf(it.first(), it.size) })
        assertEquals(listOf("10.0.0.5"), WifiRadios.neighbours(ip("10.0.0.6"), 30))
        assertTrue(WifiRadios.near(ip("192.168.1.9"), ip("192.168.1.20"), 24))
        assertFalse(WifiRadios.near(ip("192.168.2.9"), ip("192.168.1.20"), 24))
        assertTrue(WifiRadios.near(ip("192.168.2.9"), ip("192.168.1.20"), 16))

        val server = FakeRadio(FakeAir(), "Roof", 6).serve()
        assertEquals("Roof", WifiRadios.nameOf(TcpLink { java.net.Socket("127.0.0.1", server.localPort) }))
        server.close()
        // Something else on that port.
        val web = java.net.ServerSocket(0)
        Thread { runCatching { web.accept().use { it.getOutputStream().write("HTTP/1.1 400 Bad Request\r\n\r\n<p>x</p>".toByteArray()) } } }.start()
        assertNull(WifiRadios.nameOf(TcpLink { java.net.Socket("127.0.0.1", web.localPort) }))
        web.close()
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
