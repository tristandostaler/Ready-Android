package com.example.mesh

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** The radio answered a command with an error. */
class MeshRefused(val code: Int) : IOException(
    when (code) {
        MeshProtocol.ERR_TABLE_FULL -> "The radio's memory is full. Remove contacts it no longer needs."
        1 -> "The radio's firmware is too old for this"
        2 -> "The radio does not know this contact"
        else -> "The radio refused ($code)"
    }
)

/**
 * One connection to a radio: asks who it is, keeps its contacts and channels, takes the messages it kept, and sends.
 * [run] lasts as long as the connection. Commands go out one at a time, each waiting for its answer.
 */
class MeshSession(private val link: MeshLink, private val now: () -> Long = System::currentTimeMillis, private val onMessage: suspend (MeshIncoming) -> Unit) {
    private val command = Mutex()
    private val replies = Channel<ByteArray>(Channel.UNLIMITED)
    private val confirmations = ConcurrentHashMap<String, CompletableDeferred<Unit>>()
    private val wakes = Channel<Unit>(Channel.CONFLATED)

    @Volatile lateinit var self: MeshSelf private set
    @Volatile lateinit var device: MeshDevice private set
    private val _contacts = MutableStateFlow<Map<String, MeshContact>>(emptyMap())
    val contacts: StateFlow<Map<String, MeshContact>> = _contacts
    private val _battery = MutableStateFlow<Int?>(null)
    /** Millivolts. */
    val battery: StateFlow<Int?> = _battery
    @Volatile var channels: List<MeshChannel> = emptyList(); private set

    /** Null until the radio has been asked: firmware too old for data gets text instead. */
    @Volatile var takesData = false; private set

    /** Connects and stays until the connection ends, which it always does with an exception. */
    suspend fun run(onReady: suspend () -> Unit): Nothing = coroutineScope {
        var lost = IOException("The connection to the radio was lost")
        try {
            link.open()
            val reader = launch {
                try {
                    for (f in link.frames) if (f.isNotEmpty()) route(f)
                } catch (e: IOException) {
                    lost = e
                }
                // Whoever waits for an answer learns why there is none.
                replies.close(lost)
            }
            device = MeshProtocol.readDevice(ask(MeshProtocol.deviceQuery(), MeshProtocol.DEVICE_INFO))
            takesData = device.version >= MeshProtocol.CHANNEL_DATA_VERSION
            self = MeshProtocol.readSelf(ask(MeshProtocol.appStart("Ready"), MeshProtocol.SELF_INFO))
            // A radio without a clock of its own starts in the past. It refuses to go back; that is fine.
            try { ask(MeshProtocol.setTime(now() / 1000), MeshProtocol.OK) } catch (_: MeshRefused) { }
            readContacts()
            channels = (0 until device.channels).mapNotNull { i ->
                try { MeshProtocol.readChannel(ask(MeshProtocol.getChannel(i), MeshProtocol.CHANNEL_INFO)) } catch (_: MeshRefused) { null }
            }
            readBattery()
            onReady()
            wakes.trySend(Unit)
            launch {
                try {
                    while (true) {
                        // Also without being told, in case the radio's word was lost; this notices a dead connection too.
                        withTimeoutOrNull(60_000) { wakes.receive() } ?: readBattery()
                        takeMessages()
                    }
                } catch (e: IOException) {
                    lost = e
                    link.close()
                }
            }
            reader.join()
            throw lost
        } finally {
            link.close()
            coroutineContext.cancelChildren()
        }
    }

    val tuning get() = RadioTuning(self.freqKhz, self.bandwidthHz, self.sf, self.cr, device.repeats)

    /** Changes how the radio sends; it keeps that. Throws with the reason when it cannot. */
    suspend fun tune(t: RadioTuning) {
        val repeats = device.version >= RadioPresets.REPEAT_VERSION
        if (t.repeat) {
            if (!repeats) throw IOException("This radio's firmware is too old to repeat for others. Update it with MeshCore's flasher.")
            val allowed = try {
                val r = ByteReader(ask(MeshProtocol.repeatFrequencies(), MeshProtocol.REPEAT_FREQUENCIES), 1)
                buildList { while (r.left >= 8) add(r.u32()..r.u32()) }
            } catch (_: MeshRefused) { emptyList() }
            if (allowed.isNotEmpty() && allowed.none { t.freqKhz in it }) throw IOException("This radio only repeats for others on " + allowed.joinToString { a -> t.copy(freqKhz = a.first).mhz + if (a.last > a.first) " to " + t.copy(freqKhz = a.last).mhz else "" } + " MHz.")
        }
        try { ask(MeshProtocol.setRadio(t, repeats), MeshProtocol.OK) } catch (e: MeshRefused) { throw IOException("The radio does not take these settings") }
        self = self.copy(freqKhz = t.freqKhz, bandwidthHz = t.bandwidthHz, sf = t.sf, cr = t.cr)
        device = device.copy(repeats = t.repeat)
    }

    private suspend fun readBattery() {
        try { _battery.value = ByteReader(ask(MeshProtocol.battery(), MeshProtocol.BATTERY), 1).u16() } catch (_: MeshRefused) { }
    }

    private suspend fun route(f: ByteArray) {
        val code = f[0].toInt() and 0xFF
        if (code < 0x80) { replies.trySend(f); return }
        when (code) {
            MeshProtocol.PUSH_WAITING -> wakes.trySend(Unit)
            MeshProtocol.PUSH_CONFIRMED -> if (f.size >= 5) confirmation(f.copyOfRange(1, 5).hex()).complete(Unit)
            MeshProtocol.PUSH_NEW_ADVERT -> runCatching { MeshProtocol.readContact(f) }.onSuccess { c -> _contacts.value += c.key to c }
        }
    }

    private fun confirmation(ack: String): CompletableDeferred<Unit> {
        confirmations[ack]?.let { return it }
        val mine = CompletableDeferred<Unit>()
        return confirmations.putIfAbsent(ack, mine) ?: mine
    }

    private suspend fun reply(timeout: Long = 8000): ByteArray =
        withTimeoutOrNull(timeout) { replies.receive() } ?: throw IOException("The radio does not answer")

    /** Forgets a late answer to something that timed out. Throws why, once the connection has ended. */
    private fun dropLate() {
        while (true) { val r = replies.tryReceive(); if (r.isClosed) throw r.exceptionOrNull() ?: IOException("The connection to the radio was lost"); if (!r.isSuccess) return }
    }

    /** Sends a command and gives its answer, which starts with one of [codes]. */
    private suspend fun ask(frame: ByteArray, vararg codes: Int): ByteArray = command.withLock {
        require(frame.size <= MeshProtocol.MAX_FRAME) { "Too long for the radio" }
        dropLate()
        link.send(frame)
        val end = now() + 8000
        while (now() <= end) {
            val r = reply()
            val code = r[0].toInt() and 0xFF
            if (code in codes) return r
            if (code == MeshProtocol.ERR) throw MeshRefused(r.getOrElse(1) { 0 }.toInt() and 0xFF)
        }
        throw IOException("The radio does not answer")
    }

    private suspend fun readContacts() = command.withLock {
        dropLate()
        link.send(MeshProtocol.contacts())
        val found = LinkedHashMap<String, MeshContact>()
        while (true) {
            val r = reply()
            when (r[0].toInt()) {
                MeshProtocol.CONTACT -> runCatching { MeshProtocol.readContact(r) }.onSuccess { found[it.key] = it }
                MeshProtocol.CONTACTS_END -> break
                MeshProtocol.ERR -> throw MeshRefused(r.getOrElse(1) { 0 }.toInt())
            }
        }
        _contacts.value = found
    }

    private suspend fun takeMessages() {
        while (true) {
            val r = ask(MeshProtocol.nextMessage(), MeshProtocol.NO_MORE_MESSAGES, *MeshProtocol.MESSAGES.toIntArray())
            if (r[0].toInt() == MeshProtocol.NO_MORE_MESSAGES) return
            // One that cannot be read must not stop the others.
            val m = runCatching { MeshProtocol.readMessage(r) }.getOrNull() ?: continue
            try { onMessage(m) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("ReadyMesh", "A message could not be kept: ${e.javaClass.simpleName}") }
        }
    }

    /** Announces this radio, so that others can write to it. */
    suspend fun advertise() { ask(MeshProtocol.advert(flood = true), MeshProtocol.OK) }

    /** Makes sure that the radio can write to and hear from [key]. */
    suspend fun addPerson(key: String, name: String) {
        if (key in _contacts.value || key == self.key) return
        ask(MeshProtocol.addContact(key.unhex(), name), MeshProtocol.OK)
        _contacts.value += key to MeshContact(key, name, MeshProtocol.TYPE_PERSON, null, 0)
    }

    /**
     * The radio's slot for a channel, written into a free one when it is not there. [old]: the key this channel had before; its slot is taken over.
     */
    suspend fun channel(name: String, key: ByteArray, old: ByteArray? = null): Int {
        channels.find { it.key.contentEquals(key) }?.let { return it.index }
        val slot = channels.find { old != null && it.key.contentEquals(old) } ?: channels.find { it.index > 0 && it.isFree }
            ?: throw IOException("All of the radio's channels are in use. Free one with the MeshCore app.")
        ask(MeshProtocol.setChannel(slot.index, name, key), MeshProtocol.OK)
        channels = channels.map { if (it.index == slot.index) MeshChannel(slot.index, name, key) else it }
        return slot.index
    }

    suspend fun sendChannelText(index: Int, text: String, time: Long) { ask(MeshProtocol.channelText(index, text, time), MeshProtocol.OK) }

    /** Throws [MeshRefused] when the firmware cannot; [takesData] is then false. */
    suspend fun sendChannelData(index: Int, type: Int, data: ByteArray) {
        try {
            ask(MeshProtocol.channelData(index, type, data), MeshProtocol.OK)
        } catch (e: MeshRefused) {
            if (e.code == 1) takesData = false
            throw e
        }
    }

    /**
     * Sends a direct message until the other radio confirms it: three times by the known route, then once through everyone. The time stays the
     * same, so the other side sees one message. False when nobody confirmed.
     */
    suspend fun sendDirect(key: String, text: String, time: Long, onSent: suspend () -> Unit = {}): Boolean {
        val bytes = key.unhex()
        var acks = listOf<String>()
        try {
            for (attempt in 0..3) {
                if (attempt == 3) runCatching { ask(MeshProtocol.resetPath(bytes), MeshProtocol.OK) }
                val r = ByteReader(ask(MeshProtocol.direct(bytes, text, time, attempt), MeshProtocol.SENT), 1)
                r.u8()
                acks = acks + r.bytes(4).hex()
                val wait = (r.u32() * 6 / 5 + 1000).coerceIn(3000, 60_000)
                if (attempt == 0) onSent()
                // A late confirmation of an earlier try counts as well.
                val done = withTimeoutOrNull(wait) {
                    kotlinx.coroutines.selects.select { acks.forEach { a -> confirmation(a).onAwait { } } }
                }
                if (done != null) return true
            }
            return false
        } finally {
            acks.forEach(confirmations::remove)
        }
    }
}
