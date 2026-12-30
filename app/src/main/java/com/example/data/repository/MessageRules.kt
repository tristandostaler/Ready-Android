package com.example.data.repository

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale

/** How messages and positions travel. */
enum class Route(val label: String) {
    /** The Hub and nearby phones; MeshCore when the Hub cannot be reached, or when someone with a radio has been away from it. */
    AUTO("Auto"), HUB("Hub"), MESH("MeshCore"), /** Phone to phone. */ NEARBY("Nearby"), /** Every way there is. */ BOTH("All");

    /** Whether positions can go this way. A way that was chosen alone and is not there is not replaced by one that was not. Without a [hub], "Hub" means nothing. */
    fun canShare(hub: Boolean, radio: Boolean, near: Boolean) = when (this) { MESH -> radio; NEARBY -> near; else -> hub || radio || near }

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

/** Where a conversation is: the family, a person (by name), someone only the radio knows, or another channel of the radio. */
object Chats {
    const val FAMILY = "family"
    fun person(name: String) = "p:" + MessageIds.personKey(name)
    fun radio(key: String) = "m:$key"
    fun channel(key: String) = "c:$key"
    /** Whether the Hub can carry it. */
    fun onHub(chat: String) = chat == FAMILY || chat.startsWith("p:")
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
 * shared, so this is for texts and positions only, not for old ones, and not for many.
 */
internal class AirRelay(private val store: com.example.data.local.MessageStore, private val wait: LongRange) {
    /** [uid]: of a message; null for a position. */
    class Out(val uid: String?, val from: String, val text: String, val time: Long, val due: Long, val fix: PositionFix?)
    private val out = LinkedHashMap<String, Out>()
    private val places = HashMap<String, Pair<PositionFix, Long>>()
    private val times = ArrayDeque<Long>()

    @Synchronized fun message(uid: String, from: String, text: String, time: Long) {
        val now = System.currentTimeMillis()
        if (text.isNotBlank() && now / 1000 - time < FRESH_S) out[uid] = Out(uid, from, text, time, now + wait.random(), null)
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
    @Synchronized fun heard(uid: String) { out.remove(uid) }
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
        while (times.isNotEmpty() && now - times.first() > 3600_000L) times.removeFirst()
        val e = out.entries.firstOrNull { it.value.due <= now } ?: return null
        out.remove(e.key)
        return e.value.takeIf { times.size < PER_HOUR }
    }
    @Synchronized fun sent(o: Out) {
        val now = System.currentTimeMillis()
        times.addLast(now)
        if (o.fix != null) {
            val key = MessageIds.personKey(o.from)
            places["p:$key"] = o.fix to now
            // Kept, as the end may come after a restart.
            save("air_said", names("air_said") + key); save("air_stop", names("air_stop") - key)
        }
    }

    private fun names(k: String) = store[k]?.split("\n")?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()
    private fun save(k: String, v: Set<String>) { if (v != names(k)) store[k] = v.joinToString("\n").ifEmpty { null } }

    private companion object { const val FRESH_S = 6 * 3600L; const val PER_HOUR = 30 }
}
