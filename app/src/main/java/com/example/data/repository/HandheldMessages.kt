package com.example.data.repository

import com.example.data.local.ChatMessage
import com.example.data.local.MessageStore
import com.example.data.local.MessagingSettings
import com.example.data.local.Sent
import com.example.mesh.MeshLink
import com.example.packet.Aprs
import com.example.packet.Ax25Frame
import com.example.packet.CallSign
import com.example.packet.FamilyPacket
import com.example.packet.Frs
import com.example.packet.Kiss
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.TreeSet

/** [heardAt]: when the radio last heard another station; 0 when it has not. [battery]: percent, from apps that tell it. */
data class HandheldState(val status: RadioState.Status = RadioState.Status.OFF, val error: String = "", val battery: Int? = null, val heardAt: Long = 0)

/**
 * Messages and positions by a handheld radio with a packet modem (`packet/`). The air is slow (1200 baud), shared and loses packets, so each message is confirmed by who got it, with the
 * parts that arrived, and what is missing goes again a few times. It is public too: only what the user sends this way goes out, nothing is passed on to it from elsewhere.
 * With people who do not have Ready, it exchanges ordinary APRS messages by call sign.
 * On FRS and GMRS channels ([MessagingSettings.frs]) the rules are others ([Frs]): each message goes out once, in short packets far apart, and nothing is said by itself.
 */
internal class HandheldMessages(
    private val store: MessageStore, private val prefs: Messenger.Choices,
    /** The family's keys, the one in use first. */
    private val keys: () -> List<String>,
    private val link: (address: String) -> MeshLink, private val titleOf: (chat: String) -> String,
    private val keep: suspend (chat: String, title: String, from: String, text: String, time: Long) -> Unit,
    /** Someone is there, or with null no longer says where, since [at] in milliseconds. */
    private val place: suspend (name: String, p: Messenger.HeardPosition?, forHub: Boolean, at: Long) -> Unit,
    private val pace: Pace = Pace()
) {
    /** In milliseconds. */
    class Pace(
        /** To key the radio, and for the others to hear that it ended. */
        val gap: Long = 1500, val perByte: Double = 8000.0 / 1200 * 1.05,
        /** Several may confirm: each waits a different moment. */
        val confirm: LongRange = 500L..3500L,
        /** Without a confirmation, it goes again after this, and each time later. */
        val again: Long = 15_000,
        /** After a message, the others get a chance to answer. */
        val listen: Long = 6000,
        /** Between two packets on FRS and GMRS. */
        val spacing: Long = Frs.SPACING
    ) {
        fun airtime(bytes: Int) = gap + (bytes * perByte).toLong()
    }

    private val _state = MutableStateFlow(HandheldState())
    val state: StateFlow<HandheldState> = _state
    val on get() = _state.value.status == RadioState.Status.ON
    /** Called when there is something to do, so that a phone that sleeps can finish it. */
    @Volatile var onBusy: () -> Unit = {}

    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val reconnect = Channel<Unit>(Channel.CONFLATED)
    fun kick() { wake.trySend(Unit) }
    fun reconnectNow() { reconnect.trySend(Unit) }

    /** Stays connected to the chosen radio, for as long as there is one. */
    suspend fun run(retryMillis: Long = 5000L) = withContext(Dispatchers.IO) {
        var wait = retryMillis
        try {
            while (true) {
                val address = prefs.get().handheld.removePrefix("ble:").ifEmpty { null } ?: break
                _state.value = HandheldState(RadioState.Status.CONNECTING, _state.value.error)
                val started = now()
                val error = try { stay(address); "" } catch (e: CancellationException) { throw e } catch (e: SecurityException) {
                    "Android does not let Ready use Bluetooth. Allow \"Nearby devices\"."
                } catch (e: Exception) { e.message ?: "The connection was lost" }
                _state.value = HandheldState(RadioState.Status.LOST, error)
                wait = if (now() - started > 60_000) retryMillis else (wait * 2).coerceAtMost(120_000)
                withTimeoutOrNull(wait) { reconnect.receive() }?.let { wait = retryMillis }
            }
        } finally { _state.value = HandheldState() }
    }

    private suspend fun stay(address: String) {
        val l = link(address)
        try {
            l.open()
            // Its app says when it heard what it kept while no phone was there, and how its battery is. Other apps pass over this.
            for (what in listOf("AGE", "TEL")) write(l, Kiss.frame(Kiss.HARDWARE, what.toByteArray()))
            _state.value = HandheldState(RadioState.Status.ON)
            // Whether these arrived is not known any more.
            for (m in store.packetsOut()) if (m.packet == Sent.SENT && !outs.containsKey(m.id)) { if (prefs.get().frs) store.setPacket(m.id, Sent.FAILED, UNCONFIRMED) else store.setPacket(m.id, Sent.WAITING) }
            coroutineScope {
                launch {
                    val whole = ArrayDeque<Pair<Int, ByteArray>>()
                    val reader = Kiss.Reader { kind, data -> whole += kind to data }
                    for (b in l.frames) { reader.feed(b); while (whole.isNotEmpty()) whole.removeFirst().let { (kind, data) -> heard(kind, data) } }
                    throw IOException("The connection was lost")
                }
                launch { send(l) }
            }
        } finally { l.close() }
    }

    private suspend fun write(l: MeshLink, bytes: ByteArray) { for (i in bytes.indices step com.example.packet.KissRadio.PIECE) l.send(bytes.copyOfRange(i, minOf(i + com.example.packet.KissRadio.PIECE, bytes.size))) }
    private fun now() = System.currentTimeMillis()

    // ---------------- out ----------------

    private class Out(val m: ChatMessage, val parts: List<ByteArray>, /** What a confirmation names. */ val id: String) {
        val all get() = parts.indices.toList()
        val left = TreeSet(parts.indices.toList())
        /** What a receiver last said to lack. */
        var lacking = all
        var at = 0L
        var tries = 1
        /** Someone has all of it, so it only goes on for those who lack some. */
        var done = 0L
    }
    private class Answer(val due: Long, val info: () -> ByteArray?)
    private val lock = Any()
    private val outs = java.util.concurrent.ConcurrentHashMap<Long, Out>()
    private val answers = LinkedHashMap<String, Answer>()
    @Volatile private var quietUntil = 0L

    /** The rules of FRS and GMRS hold; null before the first look at the settings. */
    @Volatile private var frs: Boolean? = null

    private suspend fun send(l: MeshLink) {
        var delaySet = false
        while (true) {
            val s = prefs.get()
            if (frs != s.frs) { delaySet = false; if (frs != null) changeRules(s.frs); frs = s.frs }
            if (!delaySet) {
                if (s.frs) { store[DELAY] = "1"; write(l, Kiss.frame(Kiss.TX_DELAY, byteArrayOf(Frs.TX_DELAY.toByte()))) }
                else if (store[DELAY] != null) { write(l, Kiss.frame(Kiss.TX_DELAY, byteArrayOf(Frs.TX_DELAY_USUAL.toByte()))); store[DELAY] = null }
                delaySet = true
            }
            val call = if (s.frs) Frs.FROM else CallSign.of(s.callSign)
            val info = if (call == null) null else if (s.frs) nextOnce() else next()
            if (info == null) {
                withTimeoutOrNull(if (s.frs) pauseOnce() else pause()) { wake.receive() }
                continue
            }
            // Too long for the rules, such as a position with a very long name.
            if (s.frs && !Frs.fits(info.first)) { info.second(); continue }
            onBusy()
            val frame = if (s.frs) Frs.frame(info.first) else Ax25Frame(call!!, FamilyPacket.TO, if (s.digipeat) listOf("WIDE1-1", "WIDE2-1") else emptyList(), info.first).bytes()
            if (s.frs) store[SAID_AT] = "${now()}"
            write(l, Kiss.frame(Kiss.DATA, frame))
            info.second()
            delay(pace.airtime(frame.size))
        }
    }

    /** The radio is used on other channels now: what was under way does not go on there. */
    private fun changeRules(frs: Boolean) {
        synchronized(lock) { answers.clear(); outs.clear() }
        quietUntil = 0
        if (frs) for (m in store.packetsOut()) if (m.packet == Sent.SENT) store.setPacket(m.id, Sent.FAILED, UNCONFIRMED)
    }

    /** When the next packet may go out on FRS and GMRS, also after Ready was closed in between. */
    private fun freeIn(): Long = store[SAID_AT]?.toLongOrNull()?.let { (it + pace.spacing - now()).coerceIn(0, pace.spacing) } ?: 0

    /** As [next], on FRS and GMRS: only what the user sent, each packet once. */
    private fun nextOnce(): Pair<ByteArray, () -> Unit>? {
        load()
        if (freeIn() > 0) return null
        store[STOP]?.split("\n")?.let { (name, left) ->
            if (left == "2") return FamilyPacket.stopped(keys()[0], now() / 1000, name) to { store[STOP] = null }
            store[STOP] = null
        }
        positionDue?.let { p -> return FamilyPacket.position(keys()[0], p) to { if (positionDue === p) positionDue = null; store[SHARED] = "1" } }
        for (o in outs.values.sortedWith(compareBy({ it.m.time }, { it.m.id }))) {
            val part = o.left.firstOrNull()
            // Deleted, another way was chosen, or someone has it.
            if (part == null || store.byId(o.m.id)?.packet != Sent.WAITING) { outs.remove(o.m.id); continue }
            return o.parts[part] to {
                o.left.remove(part)
                if (o.left.isEmpty()) { outs.remove(o.m.id); if (store.byId(o.m.id)?.packet == Sent.WAITING) store.setPacket(o.m.id, Sent.ONCE) }
            }
        }
        return null
    }
    private fun pauseOnce() = if (outs.isNotEmpty() || positionDue != null || store[STOP] != null) freeIn().coerceIn(20, 30_000) else 30_000

    /** What goes out now, and what to do once it did. */
    private suspend fun next(): Pair<ByteArray, () -> Unit>? {
        val s = prefs.get()
        val t = now()
        synchronized(lock) { answers.entries.firstOrNull { it.value.due <= t }?.also { answers.remove(it.key) } }?.let { (_, a) -> a.info()?.let { return it to {} } }
        store[STOP]?.split("\n")?.let { (name, left) ->
            if (left == "2" || t >= stopAgain) return FamilyPacket.stopped(keys()[0], t / 1000, name) to { stopAgain = now() + pace.again; store[STOP] = if (left == "2") "$name\n1" else null }
        }
        positionDue?.let { p ->
            return FamilyPacket.position(keys()[0], p) to { if (positionDue === p) positionDue = null; store[SHARED] = "1" }
        }
        load()
        if (t < quietUntil) return null
        for (o in outs.values.sortedWith(compareBy({ it.m.time }, { it.m.id }))) {
            val state = store.byId(o.m.id)?.packet
            // Deleted, or another way was chosen.
            if (state == null || state == Sent.NO || state == Sent.FAILED || o.done != 0L && t - o.done > KEEP_MS) { outs.remove(o.m.id); continue }
            if (t < o.at) continue
            val (part, last) = synchronized(lock) {
                if (o.left.isEmpty() && o.done == 0L && ++o.tries <= TRIES) o.left.addAll(o.lacking)
                o.left.firstOrNull() to (o.left.size == 1)
            }
            if (part == null) {
                if (o.done == 0L) { outs.remove(o.m.id); store.setPacket(o.m.id, Sent.FAILED, UNCONFIRMED) }
                continue
            }
            return o.parts[part] to {
                synchronized(lock) { o.left.remove(part) }
                if (last) {
                    o.at = now() + pace.again * o.tries + pace.confirm.random()
                    quietUntil = now() + pace.airtime(o.parts[part].size) + pace.listen
                    if (store.byId(o.m.id)?.packet == Sent.WAITING) store.setPacket(o.m.id, Sent.SENT)
                }
            }
        }
        return null
    }
    private fun pause(): Long {
        val t = now()
        val due = synchronized(lock) { answers.values.map { it.due } } + outs.values.filter { it.left.isNotEmpty() || it.done == 0L }.map { maxOf(it.at, quietUntil) } + if (store[STOP] != null) listOf(stopAgain) else emptyList()
        return ((due.minOrNull() ?: Long.MAX_VALUE).coerceAtMost(t + 30_000) - t).coerceAtLeast(20)
    }

    private fun load() {
        for (m in store.packetsOut()) {
            if (m.packet != Sent.WAITING || outs.containsKey(m.id)) continue
            if (now() / 1000 - m.time > DAY_S) { store.setPacket(m.id, Sent.FAILED, "The radio was not connected for a day."); continue }
            try {
                if (m.file != null) throw IOException(NO_FILES)
                if (frs == true && m.chat.startsWith(Chats.APRS)) throw IOException(NO_STATIONS)
                outs[m.id] = if (m.chat.startsWith(Chats.APRS)) newNumber().let { n -> Out(m, listOf(Aprs.message(m.chat.removePrefix(Chats.APRS), m.text, n)), n) }
                else Out(m, packets(m), idOf(m.from, m.time))
            } catch (e: IOException) { store.setPacket(m.id, Sent.FAILED, e.message.orEmpty()) }
        }
    }
    private fun packets(m: ChatMessage) = FamilyPacket.message(keys()[0], m.from, if (m.chat == Chats.FAMILY) null else titleOf(m.chat), m.time, m.text, short = frs == true)
    /** Of a message, known from any of its parts. */
    private fun idOf(from: String, time: Long) = MessageIds.hash("${MessageIds.personKey(from)}\n$time")
    private fun newNumber() = (((store["packet_number"]?.toIntOrNull() ?: 0) + 1) % 1296).let { n -> store["packet_number"] = "$n"; n.toString(36).padStart(2, '0') }

    private fun answer(id: String, wait: Long, info: () -> ByteArray?) { synchronized(lock) { answers[id] = Answer(now() + wait, info) }; kick() }

    // ---------------- in ----------------

    private class In(val parts: Array<ByteArray?>, var at: Long) { val mask get() = parts.foldIndexed(0) { i, n, p -> if (p == null) n else n or (1 shl i) }; val full get() = (1 shl parts.size) - 1 }
    private val arriving = LinkedHashMap<String, In>()
    /** Seconds since the next packet was heard: the radio kept it while no phone was there. */
    private var age = 0L

    private suspend fun heard(kind: Int, data: ByteArray) {
        if (kind == Kiss.HARDWARE) {
            fun u16(i: Int) = ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            when (data.copyOf(3).toString(Charsets.US_ASCII)) {
                "AGE" -> if (data.size >= 5) age = u16(3).toLong()
                "TEL" -> if (data.size >= 6) _state.value = _state.value.copy(battery = (data[5].toInt() and 0xFF).coerceAtMost(100))
            }
            return
        }
        if (kind != Kiss.DATA) return
        val ago = age; age = 0
        val f = Ax25Frame.read(data) ?: return
        val s = prefs.get()
        val call = CallSign.of(s.callSign)
        // A digipeater repeats what this phone said.
        if (f.from == call) return
        _state.value = _state.value.copy(heardAt = now() - ago * 1000)
        if (!s.ready) return
        onBusy()
        when (val p = FamilyPacket.read(keys(), f.info)) {
            is FamilyPacket.Part -> part(p, s, f.from)
            is FamilyPacket.Got -> { met(p.by, f.from); got(p) }
            is FamilyPacket.Stopped -> place(p.name, null, true, p.time * 1000)
            is FamilyPacket.Position -> { met(p.name, f.from); place(p.name, Messenger.HeardPosition(p.name, p.lat, p.lon, p.acc, minOf(p.time * 1000, now())), p.forHub, Long.MAX_VALUE) }
            null -> if (call != null && !s.frs) aprs(f, call, ago)
        }
    }

    private suspend fun part(p: FamilyPacket.Part, s: MessagingSettings, call: String) {
        val me = s.name
        val mine = MessageIds.personKey(p.from) == MessageIds.personKey(me)
        if (p.to != null && !mine && MessageIds.personKey(p.to) != MessageIds.personKey(me)) return
        if (!mine) met(p.from, call)
        val id = idOf(p.from, p.time)
        val m = synchronized(lock) {
            arriving.values.removeAll { now() - it.at > KEEP_MS }
            while (arriving.size > 30) arriving.remove(arriving.keys.first())
            arriving.getOrPut(id) { In(arrayOfNulls(p.total), now()) }
        }
        if (m.parts.size != p.total) return
        val before = m.mask == m.full
        m.parts[p.index] = p.text; m.at = now()
        val whole = m.mask == m.full
        if (whole && !before) keep(
            if (p.to == null) Chats.FAMILY else Chats.person(if (mine) p.to else p.from), if (p.to == null) "Family" else if (mine) p.to else p.from, p.from,
            ByteArrayOutputStream().apply { m.parts.forEach { write(it!!) } }.toString("UTF-8"), p.time
        )
        // Another phone of the same person is not who it was for.
        if (mine || s.frs) return
        // Not while the rest is still coming.
        val rest = if (whole) 0 else p.total - 1 - p.index
        answer(id, rest * pace.airtime(FamilyPacket.MAX_INFO + 30) + pace.confirm.random()) { FamilyPacket.got(keys()[0], id, m.mask, me) }
    }

    private fun got(p: FamilyPacket.Got) {
        // Someone else said the same: once is enough for the family.
        synchronized(lock) { arriving[p.uid]?.let { m -> if (p.parts == m.full && m.mask == m.full) answers.remove(p.uid) } }
        val o = outs.values.find { it.id == p.uid }
        val m = o?.m ?: store.packetsOut(failed = true).find { !it.chat.startsWith(Chats.APRS) && idOf(it.from, it.time) == p.uid } ?: return
        if (m.chat != Chats.FAMILY && Chats.person(p.by) != m.chat) return
        // It was confirmed after all, when this phone had given up.
        if (o == null) { if (p.parts == (1 shl packets(m).size) - 1) store.setPacket(m.id, Sent.CONFIRMED); return }
        val missing = o.all.filter { p.parts shr it and 1 == 0 }
        synchronized(lock) {
            if (missing.isEmpty()) { if (o.done == 0L) { o.done = now(); o.left.clear() } }
            // On FRS and GMRS nothing goes out again by itself.
            else if (frs != true && o.tries < TRIES) { o.tries++; if (o.left.size == o.parts.size) o.left.clear(); o.left.addAll(missing); o.lacking = missing; o.at = now() + pace.confirm.first }
        }
        if (missing.isEmpty()) { quietUntil = 0; store.setPacket(m.id, Sent.CONFIRMED) }
        kick()
    }

    /** Messages by call sign that came lately: each comes several times, from repeaters and when a confirmation was lost. */
    private val said = LinkedHashMap<String, Long>()
    private suspend fun aprs(f: Ax25Frame, call: String, ago: Long) {
        val m = Aprs.readMessage(f.info) ?: return
        if (m.to != call) return
        val chat = Chats.APRS + f.from
        for (o in outs.values) if (o.m.chat == chat) {
            if (m.ack.equals(o.id, ignoreCase = true)) { o.done = 1; outs.remove(o.m.id); quietUntil = 0; store.setPacket(o.m.id, Sent.CONFIRMED) }
            else if (m.rejected.equals(o.id, ignoreCase = true)) { outs.remove(o.m.id); store.setPacket(o.m.id, Sent.FAILED, "${f.from} did not take it.") }
        }
        if (m.text.isEmpty()) return
        val t = now()
        said.values.removeAll { t - it > SAID_MS }
        val what = "${f.from}\n${m.id.orEmpty()}\n${m.text}"
        val before = said[what]
        if (m.id != null) answer(what, pace.confirm.first) { Aprs.ack(f.from, m.id) }
        if (before == null || m.id == null && t - before > 30_000) { said[what] = t; keep(chat, f.from, f.from, m.text, t / 1000 - ago) }
    }

    // ---------------- who is who ----------------

    private fun known(): List<Triple<String, String, Long>> = runCatching {
        val a = JSONArray(store["packet_people"] ?: "[]")
        (0 until a.length()).map { i -> a.getJSONObject(i).let { Triple(it.getString("name"), it.getString("call"), it.getLong("day")) } }
    }.getOrDefault(emptyList())
    /** Names and call signs (empty when unknown) of the family's people whom the radio heard within weeks. */
    fun people(): List<Pair<String, String>> = known().map { it.first to it.second }
    @Synchronized private fun met(name: String, call: String) {
        if (name.isBlank()) return
        val day = now() / 86_400_000
        val all = known()
        // On FRS and GMRS nobody tells a call sign.
        val sign = CallSign.of(call) ?: all.find { MessageIds.personKey(it.first) == MessageIds.personKey(name) }?.second.orEmpty()
        val new = all.filter { MessageIds.personKey(it.first) != MessageIds.personKey(name) && day - it.third < 30 } + Triple(name, sign, day)
        if (new.toSet() != all.toSet()) store["packet_people"] = JSONArray(new.map { JSONObject().put("name", it.first).put("call", it.second).put("day", it.third) }).toString()
    }

    // ---------------- positions ----------------

    @Volatile private var positionDue: FamilyPacket.Position? = null
    @Volatile private var positionSent: PositionFix? = null
    @Volatile private var stopAgain = 0L
    private val _positionAt = MutableStateFlow(0L)
    /** When this phone's position last went to the radio; 0 when it has not. */
    val positionAt: StateFlow<Long> = _positionAt

    /** Sends where this phone is, if it is time to. True when it is on its way. */
    fun offerPosition(fix: PositionFix, name: String, forHub: Boolean, atOnce: Boolean): Boolean {
        if (!on) return false
        val t = now()
        if (!atOnce && !MeshRules.worthSending(positionSent, _positionAt.value, fix, t)) return true
        if (store[STOP] != null) store[STOP] = null
        positionSent = fix; _positionAt.value = t
        positionDue = FamilyPacket.Position(fix.lat, fix.lon, fix.acc?.takeIf { it.isFinite() }, fix.at / 1000, forHub, name)
        kick()
        return true
    }

    /** Those who heard it are told that [name] no longer shares it, twice, as one may be lost. */
    fun stopPosition(name: String) {
        positionDue = null; positionSent = null; _positionAt.value = 0
        if (store[SHARED] == null) return
        store[SHARED] = null; store[STOP] = "$name\n2"
        kick()
    }
    /** Whether the radio still has to say it. */
    val stopWaits get() = on && store[STOP]?.endsWith("\n2") == true

    companion object {
        const val NO_FILES = "A handheld radio cannot carry files and pictures. Choose another way."
        private const val UNCONFIRMED = "Nobody confirmed it. They may be out of range or on another frequency. With SOFT TNC, press 0 on the radio so that the phone may transmit."
        private const val TRIES = 4
        private const val KEEP_MS = 5 * 60_000L
        private const val SAID_MS = 30 * 60_000L
        private const val DAY_S = 86_400L
        private const val STOP = "packet_stop"
        private const val NO_STATIONS = "Messages to a call sign are for amateur radio, and the handheld radio is set to FRS / GMRS."
        /** When the last packet went out on FRS or GMRS. */
        private const val SAID_AT = "packet_said_at"
        /** The modem was told to key the radio for a shorter time. */
        private const val DELAY = "packet_delay"
        private const val SHARED = "packet_shared"
    }
}
