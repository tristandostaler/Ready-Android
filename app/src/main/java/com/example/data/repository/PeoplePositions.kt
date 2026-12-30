package com.example.data.repository

import org.json.JSONObject
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** A measured position: [acc] in metres when known, [at] by this phone's clock. */
data class PositionFix(
    val lat: Double, val lon: Double, val acc: Double?, val at: Long,
    val alt: Double? = null, val speed: Double? = null, val heading: Double? = null
)

/** Somebody who shares their position through the Hub, over MeshCore or by nearby phones. */
data class PersonPosition(val id: String, val name: String, val lat: Double, val lon: Double, val acc: Double?, val alt: Double?, val at: Long) {
    fun isStale(now: Long): Boolean = now - at > PeoplePositions.STALE_S * 1000L
    val initials: String get() = name.trim().split(Regex("\\s+")).take(2).joinToString("") { w -> w.take(w.offsetByCodePoints(0, min(1, w.codePointCount(0, w.length)))) }.uppercase()
}

/**
 * Sharing positions between the people who use the same Hub: which fix to keep, and when it is worth sending.
 * Ported from the Hub's `shared/peoplepositions.mjs`: change both, and keep both test files the same.
 */
object PeoplePositions {
    /** Older than this, a position is shown as where somebody was, not where they are. */
    const val STALE_S = 120L
    const val FORGET_S = 24 * 3600L
    private const val REPLACE_MS = 15_000L
    private const val SEND_MS = 3000L
    private const val STILL_MS = 30_000L

    fun metres(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = Math.PI / 180
        val h = sin((bLat - aLat) * r / 2).pow(2) + cos(aLat * r) * cos(bLat * r) * sin((bLon - aLon) * r / 2).pow(2)
        return 2 * 6371008.8 * asin(min(1.0, sqrt(h)))
    }

    /** Whether fix [b] replaces fix [a]: a rough one from Wi-Fi does not, while a precise GPS one is still recent. */
    fun replaces(a: PositionFix?, b: PositionFix): Boolean {
        if (a == null) return true
        if (b.at < a.at) return false
        return b.at - a.at >= REPLACE_MS || (b.acc ?: Double.POSITIVE_INFINITY) <= maxOf((a.acc ?: Double.POSITIVE_INFINITY) * 1.5, 10.0)
    }

    /** Whether [fix] is worth sending at [now], when [sent] was sent at [sentAt]. */
    fun worthSending(sent: PositionFix?, sentAt: Long, fix: PositionFix, now: Long): Boolean {
        if (sent == null) return true
        val waited = now - sentAt
        if (waited < SEND_MS) return false
        if (waited >= STILL_MS) return true
        return metres(sent.lat, sent.lon, fix.lat, fix.lon) >= 2 || (fix.acc ?: Double.POSITIVE_INFINITY) < (sent.acc ?: Double.POSITIVE_INFINITY) * 0.8
    }

    /** One list of who is where: for each person the latest of what the Hub knows and what the radio or nearby phones brought. */
    fun join(hub: List<PersonPosition>, heard: List<Messenger.HeardPosition>): List<PersonPosition> {
        val out = hub.toMutableList()
        for (h in heard) {
            val key = MessageIds.personKey(h.name)
            val same = out.filter { MessageIds.personKey(it.name) == key }.maxByOrNull { it.at }
            if (same == null) out += PersonPosition("mesh-${MessageIds.hash(key)}", h.name, h.lat, h.lon, h.acc, null, h.at)
            else if (h.at > same.at) out[out.indexOf(same)] = same.copy(lat = h.lat, lon = h.lon, acc = h.acc, alt = null, at = h.at)
        }
        return out
    }

    /** Reads the Hub's answer, received at [receivedAt]. It gives ages and not times: the clocks may not agree. */
    fun parse(json: String?, receivedAt: Long, now: Long = System.currentTimeMillis()): List<PersonPosition> = runCatching {
        val rows = JSONObject(json ?: "{}").optJSONArray("people") ?: return@runCatching emptyList()
        (0 until rows.length()).mapNotNull { i ->
            val p = rows.optJSONObject(i) ?: return@mapNotNull null
            fun num(key: String) = p.optDouble(key).takeIf { it.isFinite() }
            PersonPosition(
                id = p.optString("id"), name = p.optString("name"), lat = num("lat") ?: return@mapNotNull null, lon = num("lon") ?: return@mapNotNull null,
                acc = num("acc"), alt = num("alt"), at = receivedAt - ((num("age") ?: 0.0) * 1000).toLong()
            ).takeIf { it.id.isNotEmpty() && now - it.at < FORGET_S * 1000 }
        }
    }.getOrDefault(emptyList())
}
