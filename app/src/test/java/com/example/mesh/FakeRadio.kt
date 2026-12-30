package com.example.mesh

import kotlinx.coroutines.channels.Channel
import java.io.IOException
import java.net.ServerSocket
import java.net.Socket

/** Radios that hear each other, answering as companion firmware does. One [FakeRadio] is one node; it can also be reached over TCP. */
class FakeAir {
    val nodes = mutableListOf<FakeRadio>()
    /** Lose this many of the next packets on the air. */
    @Volatile var lose = 0
    @Volatile var packets = 0
    /** Those with something someone said or where they are; not what phones tell each other by themselves (hello, keys, what they have). */
    @Volatile var said = 0
    fun heard(): Boolean { packets++; return if (lose > 0) { lose--; false } else true }
}

class FakeRadio(private val air: FakeAir, var name: String, seed: Int, private val version: Int = 11) {
    val key = ByteArray(32) { (seed * 7 + it).toByte() }
    /** Out of range of everyone. */
    @Volatile var away = false
    @Volatile var tuning = RadioTuning(910525, 62500, 7, 5, false)
    val contacts = LinkedHashMap<String, String>()
    val channels = Array(8) { "" to ByteArray(16) }
    private val waiting = ArrayDeque<ByteArray>()
    @Volatile var push: ((ByteArray) -> Unit)? = null
    /** The first direct messages that get no confirmation back. */
    @Volatile var loseConfirmations = 0
    val textsHeard = mutableListOf<String>()

    init { air.nodes += this; channels[0] = "Public" to ByteArray(16) { 9 } }

    private fun deliver(frame: ByteArray) { synchronized(waiting) { waiting += frame }; push?.invoke(byteArrayOf(0x83.toByte())) }
    private fun contact(code: Int, k: String, n: String) = ByteWriter().u8(code).bytes(k.unhex()).u8(1).u8(0).u8(0xFF).bytes(ByteArray(64)).fixed(n, 32).u32(1).u32(0).u32(0).u32(1).done()

    fun handle(f: ByteArray): List<ByteArray> {
        val r = ByteReader(f)
        val ok = listOf(byteArrayOf(0))
        fun err(c: Int) = listOf(byteArrayOf(1, c.toByte()))
        when (r.u8()) {
            22 -> return listOf(ByteWriter().u8(13).u8(version).u8(50).u8(8).u32(0).bytes(ByteArray(12)).fixed("Test board", 40).fixed("v1.11", 20).apply { if (version >= 9) u8(if (tuning.repeat) 1 else 0) }.done())
            60 -> return listOf(ByteWriter().u8(26).apply { for (k in listOf(433000L, 869495L, 918000L)) { u32(k); u32(k) } }.done())
            11 -> {
                val t = RadioTuning(r.u32(), r.u32(), r.u8(), r.u8(), r.left > 0 && r.u8() != 0)
                if (t.repeat && t.freqKhz !in listOf(433000L, 869495L, 918000L)) return err(6)
                tuning = t
                return ok
            }
            1 -> return listOf(ByteWriter().u8(5).u8(1).u8(20).u8(22).bytes(key).u32(0).u32(0).u32(0).u32(tuning.freqKhz).u32(tuning.bandwidthHz).u8(tuning.sf).u8(tuning.cr).bytes(name.toByteArray()).done())
            6, 13, 7 -> return ok
            4 -> return listOf(ByteWriter().u8(2).u32(contacts.size.toLong()).done()) + contacts.map { contact(3, it.key, it.value) } + listOf(ByteWriter().u8(4).u32(0).done())
            20 -> return listOf(ByteWriter().u8(12).u16(4010).done())
            9 -> { val k = r.bytes(32).hex(); r.bytes(3 + 64); contacts[k] = r.fixed(32); return ok }
            31 -> { val i = r.u8(); return if (i >= 8) err(2) else listOf(ByteWriter().u8(18).u8(i).fixed(channels[i].first, 32).bytes(channels[i].second).done()) }
            32 -> { val i = r.u8(); channels[i] = r.fixed(32) to r.bytes(16); return ok }
            10 -> return listOf(synchronized(waiting) { waiting.removeFirstOrNull() } ?: byteArrayOf(10))
            3 -> {
                r.u8(); val i = r.u8(); val time = r.u32(); val text = "$name: " + r.rest().toString(Charsets.UTF_8)
                require(text.toByteArray().size <= MeshProtocol.MAX_TEXT) { "firmware would cut this" }
                if (air.heard()) others { n, at -> n.textsHeard += text; n.deliver(ByteWriter().u8(17).u8(20).u16(0).u8(at).u8(0).u8(0).u32(time).bytes(text.toByteArray()).done()) }(channels[i].second)
                return ok
            }
            62 -> {
                if (version < 11) return err(1)
                val i = r.u8(); r.u8(); val type = r.u16(); val data = r.rest()
                require(data.size <= MeshProtocol.MAX_CHANNEL_DATA)
                if (type != MeshAppData.READY) air.said++
                if (air.heard()) others { n, at -> n.deliver(ByteWriter().u8(27).u8(20).u16(0).u8(at).u8(0).u16(type).u8(data.size).bytes(data).done()) }(channels[i].second)
                return ok
            }
            2 -> {
                r.u8(); val attempt = r.u8(); val time = r.u32(); val to = r.bytes(6).hex(); val text = r.rest().toString(Charsets.UTF_8).trimEnd('\u0000')
                require(text.toByteArray().size <= MeshProtocol.MAX_TEXT)
                if (contacts.keys.none { it.startsWith(to) }) return err(2)
                val ack = ByteWriter().u32(time * 4 + attempt).done()
                val n = air.nodes.find { it.key.hex().startsWith(to) }
                // Like firmware: only from someone it knows.
                if (n != null && !away && !n.away && key.hex() in n.contacts && air.heard()) {
                    n.textsHeard += text
                    n.deliver(ByteWriter().u8(16).u8(20).u16(0).bytes(key.copyOf(6)).u8(0xFF).u8(0).u32(time).bytes(text.toByteArray()).done())
                    if (loseConfirmations > 0) loseConfirmations-- else push?.invoke(ByteWriter().u8(0x82).bytes(ack).u32(120).done())
                }
                return listOf(ByteWriter().u8(6).u8(1).bytes(ack).u32(100).done())
            }
        }
        return err(1)
    }

    private fun others(to: (FakeRadio, Int) -> Unit): (ByteArray) -> Unit = { k ->
        air.nodes.filter { it !== this && !away && !it.away && it.tuning.copy(repeat = false) == tuning.copy(repeat = false) }.forEach { n -> n.channels.indexOfFirst { it.second.contentEquals(k) }.takeIf { it >= 0 }?.let { to(n, it) } }
    }

    fun link(): MeshLink = object : MeshLink {
        override val frames = Channel<ByteArray>(Channel.UNLIMITED)
        override suspend fun open() { push = { frames.trySend(it) } }
        override suspend fun send(frame: ByteArray) { handle(frame).forEach { frames.trySend(it) } }
        override fun close() { push = null; frames.close(IOException("closed")) }
    }

    /** The same radio over the network. */
    fun serve(): ServerSocket = ServerSocket(0).also { server ->
        Thread {
            while (!server.isClosed) {
                val s: Socket = try { server.accept() } catch (_: IOException) { return@Thread }
                val out = s.getOutputStream()
                fun say(f: ByteArray) = synchronized(out) { out.write(byteArrayOf('>'.code.toByte(), f.size.toByte(), (f.size shr 8).toByte()) + f); out.flush() }
                push = { runCatching { say(it) } }
                val input = java.io.DataInputStream(s.getInputStream())
                runCatching {
                    while (true) {
                        check(input.readUnsignedByte() == '<'.code)
                        val n = input.readUnsignedByte() or (input.readUnsignedByte() shl 8)
                        handle(ByteArray(n).also(input::readFully)).forEach(::say)
                    }
                }
            }
        }.apply { isDaemon = true }.start()
    }
}
