package com.example.data.repository

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** How messages and positions travel. */
enum class Route(val label: String) {
    /** The Hub and nearby phones; MeshCore when the Hub cannot be reached, or when someone with a radio has been away from it. */
    AUTO("Auto"), HUB("Hub"), MESH("MeshCore"), /** Phone to phone. */ NEARBY("Nearby"), /** Bitchat's Bluetooth mesh. Never for positions. */ BITCHAT("Bitchat"), /** Every way there is, except [PACKET]. */ BOTH("All"),
    /** A handheld radio with a packet modem. Everyone can read it, so only when it is chosen. Not for [canShare]: positions have a switch of their own. */
    PACKET("Handheld");

    /** Whether positions can go this way. A way that was chosen alone and is not there is not replaced by one that was not. Without a [hub], "Hub" means nothing. */
    fun canShare(hub: Boolean, radio: Boolean, near: Boolean) = when (this) { MESH -> radio; NEARBY -> near; BITCHAT, PACKET -> false; else -> hub || radio || near }

    companion object { fun of(s: String?) = entries.find { it.name == s } ?: AUTO }
}

/**
 * How a message is recognised when it arrives twice, by the Hub and by radio. Ported from the Hub's `shared/messages.mjs`: change both, and keep the cases
 * in both test files the same.
 */
object MessageIds {
    fun personKey(name: String) = Normalizer.normalize(name, Normalizer.Form.NFC).trim().replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)
    /** [content]: the text, or `file:` and the tag of the file. */
    fun uid(from: String, direct: Boolean, time: Long, content: String) = hash("${if (direct) "direct" else "family"}\n${personKey(from)}\n$time\n$content")
    fun hash(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).take(8).joinToString("") { "%02x".format(it) }
}

/** Where a conversation is: the family, a person (by name), someone only the radio knows, another channel of the radio, or strangers with Bitchat. */
object Chats {
    const val FAMILY = "family"
    fun person(name: String) = "p:" + MessageIds.personKey(name)
    fun radio(key: String) = "m:$key"
    fun channel(key: String) = "c:$key"
    /** What the conversations with other stations by call sign start with. Only a handheld radio reaches them. */
    const val APRS = "a:"
    /** Someone with Bitchat whom the user has not said who they are. [fingerprint]: of their key. */
    fun bitchat(fingerprint: String) = "b:$fingerprint"
    /** What everyone with Bitchat around can read. */
    const val PUBLIC = "b:all"
    /** Outside the family, for Bitchat only. */
    fun onBitchat(chat: String) = chat.startsWith("b:")
    /** Where a conversation is that is busy with strangers: nothing in it is announced. */
    fun crowd(chat: String) = chat.startsWith("c:") || chat == PUBLIC
    /** Whether the Hub can carry it. */
    fun onHub(chat: String) = chat == FAMILY || chat.startsWith("p:")
    /** Between two people only. */
    fun direct(chat: String) = chat != FAMILY && !crowd(chat)
}

/** A place in a message, `m:<lat>,<lon>|<label>|<flags>`, as MeshCore Open writes it. Ready marks a shared position with the flag `r1`, or `r0` when it must stay off the Hub. */
data class MeshPlace(val lat: Double, val lon: Double, val label: String, val position: Boolean, val forHub: Boolean, val acc: Double?) {
    companion object {
        private val FORM = Regex("m:(-?\\d{1,2}(?:\\.\\d+)?),(-?\\d{1,3}(?:\\.\\d+)?)(?:\\|([^|]*))?(?:\\|(.*))?")
        private val FLAG = Regex("r([01])(?:a(\\d{1,6}))?")

        fun parse(text: String): MeshPlace? {
            val m = FORM.matchEntire(text.trim()) ?: return null
            val lat = m.groupValues[1].toDouble(); val lon = m.groupValues[2].toDouble()
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
            val f = FLAG.matchEntire(m.groupValues[4])
            return MeshPlace(lat, lon, m.groupValues[3].trim(), f != null, f?.groupValues?.get(1) == "1", f?.groupValues?.get(2)?.toDoubleOrNull())
        }

        fun position(fix: PositionFix, name: String, forHub: Boolean) = String.format(Locale.US, "m:%.6f,%.6f|%s|r%d", fix.lat, fix.lon, name.replace('|', ' '), if (forHub) 1 else 0) +
            (fix.acc?.takeIf { it.isFinite() }?.let { "a${Math.round(it).coerceIn(0, 999_999)}" } ?: "")
    }
}

/** Nearby phones have the air for themselves, so this only spares batteries. */
object NearRules {
    const val POSITION_MS = 5 * 60_000L
    const val MOVED_MS = 60_000L
    const val MOVED_M = 15.0

    fun worthSending(sent: PositionFix?, sentAt: Long, fix: PositionFix, now: Long): Boolean {
        if (sent == null) return true
        val waited = now - sentAt
        return waited < 0 || waited >= POSITION_MS || waited >= MOVED_MS && PeoplePositions.metres(sent.lat, sent.lon, fix.lat, fix.lon) >= MOVED_M
    }
}

object MeshRules {
    const val POSITION_MS = 10 * 60_000L
    const val MOVED_MS = 3 * 60_000L
    const val MOVED_M = 500.0
    /** Someone the Hub has not heard from for this long may be out of its reach. */
    const val AWAY_S = 30 * 60L
    private const val GONE_S = 14 * 86400L

    /** Everyone nearby shares the air: every 10 minutes, or 3 after moving more than 500 m. */
    fun worthSending(sent: PositionFix?, sentAt: Long, fix: PositionFix, now: Long): Boolean {
        if (sent == null) return true
        val waited = now - sentAt
        return waited >= POSITION_MS || waited >= MOVED_MS && PeoplePositions.metres(sent.lat, sent.lon, fix.lat, fix.lon) >= MOVED_M
    }

    /** [ago]: seconds since the Hub heard from each person, those with a radio only. Someone gone for weeks no longer counts. */
    fun someoneAway(ago: List<Long>) = ago.any { it in AWAY_S..GONE_S }

    /** Cuts [text] at spaces into parts of at most [max] bytes. */
    fun split(text: String, max: Int): List<String> {
        val out = mutableListOf<String>()
        var rest = text.trim()
        while (rest.toByteArray().size > max) {
            val fits = String(com.example.mesh.fitUtf8(rest, max))
            val at = fits.lastIndexOfAny(charArrayOf(' ', '\n')).takeIf { it > fits.length / 2 } ?: fits.length
            out += rest.substring(0, at).trim()
            rest = rest.substring(at).trim()
        }
        return (out + rest).filter { it.isNotEmpty() }
    }
}

/**
 * Takes what nearby phones brought to the radio. Several phones with a radio may have it: each waits a different moment, and stays silent when another was first. The air is
 * shared, so nothing old goes out, and nothing twice unless someone lacks it. Texts and positions fit in one packet each; everything else is a [Load], sent in pieces.
 */
internal class AirRelay(private val store: com.example.data.local.MessageStore, private val wait: LongRange) {
    /** [uid]: of a message; null for a position. */
    class Out(val uid: String?, val from: String, val text: String, val time: Long, val due: Long, val fix: PositionFix?, /** Someone lacks it: also when it was said before. */ val again: Boolean = false)
    private val out = LinkedHashMap<String, Out>()
    private val places = HashMap<String, Pair<PositionFix, Long>>()

    @Synchronized fun message(uid: String, from: String, text: String, time: Long, again: Boolean = false, after: Long = 0) {
        val now = System.currentTimeMillis()
        if (text.isNotBlank() && now / 1000 - time < FRESH_S) out[uid] = Out(uid, from, text, time, now + wait.random() + after, null, again)
    }
    @Synchronized fun position(p: Messenger.HeardPosition, forHub: Boolean) {
        val now = System.currentTimeMillis()
        val key = "p:" + MessageIds.personKey(p.name)
        val fix = PositionFix(p.lat, p.lon, p.acc, p.at)
        val last = places[key]
        // As if they had a radio themselves.
        if (now - p.at > MeshRules.POSITION_MS || last != null && !MeshRules.worthSending(last.first, last.second, fix, now)) return
        out[key] = Out(null, p.name, MeshPlace.position(fix, p.name, forHub), p.at / 1000, out[key]?.due ?: (now + wait.random()), fix)
    }
    @Synchronized fun heard(uid: String) { out.remove(uid); loads.remove(uid) }
    @Synchronized fun heard(p: Messenger.HeardPosition) {
        val key = "p:" + MessageIds.personKey(p.name)
        places[key] = PositionFix(p.lat, p.lon, p.acc, p.at) to System.currentTimeMillis()
        out.remove(key)
    }

    /** They stopped sharing: whoever heard the position from this phone's radio is told. */
    @Synchronized fun stop(name: String) {
        val key = MessageIds.personKey(name)
        out.remove("p:$key"); places.remove("p:$key")
        if (key in names("air_said")) { save("air_said", names("air_said") - key); save("air_stop", names("air_stop") + key) }
    }
    @Synchronized fun stopped(): String? = names("air_stop").firstOrNull()?.also { save("air_stop", names("air_stop") - it) }

    /** What is due now. It is not offered again. */
    @Synchronized fun next(): Out? {
        val now = System.currentTimeMillis()
        val e = out.entries.firstOrNull { it.value.due <= now } ?: return null
        out.remove(e.key)
        return e.value
    }
    @Synchronized fun sent(o: Out) {
        val now = System.currentTimeMillis()
        if (o.fix != null) {
            val key = MessageIds.personKey(o.from)
            places["p:$key"] = o.fix to now
            // Kept, as the end may come after a restart.
            save("air_said", names("air_said") + key); save("air_stop", names("air_stop") - key)
        }
    }

    // ---------------- in pieces ----------------

    enum class Kind { /** A file, or a long text, of the family. */ FILE, /** For one person, sealed. */ BOX, /** That a [BOX] arrived. */ GOT, /** The key that others need to write to a phone. */ HELLO }
    /**
     * [key]: the message's uid, or the parcel's id. [piece]: the id its pieces carry. [from]: who wrote it. [phone]: of whom it is; [to]: the phones it is for.
     * [message]: where a [Kind.FILE] is in the store.
     */
    class Load(val kind: Kind, val key: String, val piece: String, val size: Int, val time: Long, val from: String, val phone: String = "", val to: Set<String> = emptySet(), val message: Long = 0, val again: Boolean = false) {
        var due = 0L
    }
    private val loads = LinkedHashMap<String, Load>()

    @Synchronized fun load(l: Load) {
        if (!fresh(l) || l.key in loads || l.kind != Kind.HELLO && !l.again && l.piece in names("air_done")) return
        loads[l.key] = l.apply { due = System.currentTimeMillis() + wait.random() }
    }
    private fun fresh(l: Load) = System.currentTimeMillis() / 1000 - l.time < if (l.kind == Kind.HELLO) com.example.nearby.Parcel.KEEP_S else FRESH_S

    /** Another radio is sending it. Should it stop halfway, this one takes over. */
    @Synchronized fun hearing(piece: String, last: Boolean) {
        val l = loads.values.find { it.piece == piece } ?: return
        if (last) drop(l) else l.due = maxOf(l.due, System.currentTimeMillis() + 2 * wait.last)
    }
    /** The smallest one that is due. It stays until [drop]. */
    @Synchronized fun dueLoad(): Load? {
        val now = System.currentTimeMillis()
        loads.values.removeAll { !fresh(it) }
        return loads.values.filter { it.due <= now }.minByOrNull { it.size }
    }
    @Synchronized fun later(l: Load, ms: Long) { l.due = System.currentTimeMillis() + ms }
    @Synchronized fun drop(l: Load) { loads.remove(l.key) }
    @Synchronized fun sent(l: Load) { drop(l); if (l.kind == Kind.HELLO) saidHello(l.phone, l.from) else done(l.piece) }
    /** It was on the air: not again, also after a restart. */
    @Synchronized fun done(piece: String) { loads.values.removeAll { it.piece == piece }; save("air_done", (names("air_done") - piece + piece).toList().takeLast(200).toSet()) }
    /** Milliseconds until something may be due. */
    @Synchronized fun wait(most: Long): Long = ((out.values.map { it.due } + loads.values.map { it.due }).filter { it > System.currentTimeMillis() }.minOrNull() ?: Long.MAX_VALUE).let { (it - System.currentTimeMillis()).coerceIn(20, most) }

    // Every phone says its key daily to those nearby; by radio, every three days is enough.
    private fun times(k: String) = names(k).associate { it.substringBefore(' ') to it.substringAfter(' ') }
    private fun saveTimes(k: String, v: Map<String, String>, keepMs: Long) = save(k, v.filterValues { System.currentTimeMillis() - (it.substringBefore(' ').toLongOrNull() ?: 0) < keepMs }.map { "${it.key} ${it.value}" }.toSet())
    @Synchronized fun saidHello(phone: String, name: String) = saveTimes("air_hello", times("air_hello") + (phone to "${System.currentTimeMillis()} ${name.hashCode()}"), HELLO_MS)
    @Synchronized fun helloSaid(phone: String, name: String) = times("air_hello")[phone]?.split(" ")?.let { System.currentTimeMillis() - it[0].toLong() < HELLO_MS && it[1] == "${name.hashCode()}" } == true
    /** Someone new listens, who missed what was said before. Not what was said just now, or two new phones would never stop greeting. */
    @Synchronized fun newcomer() = saveTimes("air_hello", times("air_hello"), 2 * wait.last)
    /** By radio came something for these phones: their confirmations go back the same way. */
    @Synchronized fun boxFor(phones: Set<String>) = saveTimes("air_boxes", times("air_boxes") + phones.map { it to "${System.currentTimeMillis()}" }, FRESH_S * 1000)
    @Synchronized fun hadBox(phones: Collection<String>) = times("air_boxes").let { t -> phones.any { p -> t[p]?.let { System.currentTimeMillis() - it.toLong() < FRESH_S * 1000 } == true } }

    private fun names(k: String) = store[k]?.split("\n")?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    private fun save(k: String, v: Set<String>) { if (v != names(k)) store[k] = v.joinToString("\n").ifEmpty { null } }

    companion object { const val FRESH_S = 86400L; private const val HELLO_MS = 3 * 86400_000L }
}

/**
 * When to say which messages this phone has, so that others send what it missed: after its radio connects, when someone is heard again after [silence], and now and then while
 * nobody is heard, as only that finds out that somebody is back. Whoever hears a list that says the same as theirs keeps silent. Times in milliseconds.
 */
internal class RollCall(private val wait: LongRange, private val silence: Long, private val now: () -> Long = System::currentTimeMillis) {
    private var due = 0L
    private var asked = 0L
    private var heard = 0L
    private var quiet = silence
    private val people = HashMap<String, Long>()

    @Synchronized fun connected() { heard = now(); quiet = silence; due = now() + wait.random() }
    @Synchronized fun heard(name: String) {
        val t = now()
        val before = people.put(MessageIds.personKey(name), t) ?: 0
        heard = t; quiet = silence
        if (t - before >= silence && t - asked >= silence / 3 && due == 0L) due = t + wait.random()
    }
    /** [name] has something that this phone has not. */
    @Synchronized fun lacking() { if (due == 0L) due = maxOf(now() + wait.random(), asked + silence / 3) }
    /** Someone just said what this phone would say. The longer nothing is new, the rarer it is said. */
    @Synchronized fun same(name: String) {
        val t = now()
        if (t - heard >= quiet / 2) quiet = minOf(quiet * 2, silence * 6)
        people[MessageIds.personKey(name)] = t; heard = t; due = 0
    }
    /** A message of [time] came. One from before this phone asked may not have been the only one: it asks again once no more come. */
    @Synchronized fun arrived(time: Long) { if (asked > 0 && time < asked) due = now() + silence / 6 }
    /** [alone]: whether silence may mean that someone is out of range. */
    @Synchronized fun isDue(alone: Boolean): Boolean { val t = now(); return due in 1..t || alone && heard > 0 && t - maxOf(heard, asked) >= quiet }
    @Synchronized fun said() { val t = now(); if (t - maxOf(heard, asked) >= quiet) quiet = minOf(quiet * 2, silence * 6); asked = t; due = 0 }
    @Synchronized fun wait(most: Long) = if (due == 0L) most else (due - now()).coerceIn(20, most)
}
