package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * What "Mark as read" remembers: the same while the alert's kind, level and wording are, whatever its figures. The Hub makes
 * the same keys (shared/alertread.mjs): change both, and keep the cases of both tests the same.
 */
fun alertReadKey(type: String, level: String, text: String): String =
    "$type:$level:${text.trim().replace(Regex("[-−\\d.,:]+"), "#")}".lowercase(Locale.ROOT)

/** A weather or emergency alert from the National Weather Service or Environment Canada, as the Hub passes it on. */
data class OfficialAlert(
    val id: String,
    val event: String,
    val headline: String,
    val area: String,
    /** "danger", "warn" or "info". */
    val level: String,
    val endsAt: Long?,
    val text: String,
    val url: String,
    /** When the Hub or the weather service was asked for it. */
    val askedAt: Long = 0L,
    /** Covers the household's home. */
    val home: Boolean = true,
    /** Covers the place where the phone is. */
    val here: Boolean = false
) {
    val placeText: String get() = when { home && here -> "Home and where you are"; here -> "Where you are"; else -> "Home" }

    /** The same while the alert is, whoever passed it on. */
    val key: String get() = "$level:$event:$area"

    /** What "Mark as read" remembers. A watch that becomes a warning is another alert. */
    val readKey: String get() = alertReadKey("official", level, event + if (area.isBlank()) "" else " · $area")
}

/** What a weather service told the phone itself about one place: home, or where the phone is. */
data class PlaceAlerts(
    /** The place asked about, as "lat,lon" rounded to about 1 km; for home the service comes first ("ca|46.81,-71.21"). */
    val key: String = "",
    val source: String = "",
    /** When a service last answered; null when none did yet. */
    val at: Long? = null,
    val error: String = "",
    /** When the phone was there. Null for home. */
    val fixAt: Long? = null,
    val items: List<OfficialAlert> = emptyList(),
    /** Alerts no longer shown, because the position is lost or a service does not answer. They may still be on: see [HubAlerts.stillOn]. */
    val held: List<OfficialAlert> = emptyList()
)

/** Something a Home Assistant sensor linked in the Hub reports: a warm freezer, falling pressure, no grid power. */
data class SensorAlert(val type: String, val level: String, val text: String) {
    /** The same while the situation is: its figures change. */
    val key: String get() = "$type:${text.replace(Regex("[-−\\d.,:]+"), "#")}"

    /** What "Mark as read" remembers. One that gets worse is unread again. */
    val readKey: String get() = alertReadKey(type, level, text)
}

data class SensorReading(val label: String, val kind: String, val value: String, val ok: Boolean, val readAt: Long?)

/**
 * The alerts only the Hub can give, as last fetched. They are kept so that they still show away from home, but not
 * past their time: see [current].
 */
data class HubAlerts(
    /** When the phone got them from the Hub; 0 when it never did. */
    val fetchedAt: Long = 0L,
    /** "National Weather Service"…; empty when official alerts are off. */
    val source: String = "",
    /** When the Hub last checked that service. */
    val officialAt: Long? = null,
    val officialError: String = "",
    val official: List<OfficialAlert> = emptyList(),
    /** Whether the Hub is linked to Home Assistant. */
    val homeAssistant: Boolean = false,
    val sensors: List<SensorAlert> = emptyList(),
    val readings: List<SensorReading> = emptyList(),
    /** The alerts of where the phone is, when it follows them. They are in [official] too. */
    val here: PlaceAlerts? = null,
    /** The [OfficialAlert.readKey] and [SensorAlert.readKey] marked as read, on this phone or anywhere else through the Hub. */
    val read: Set<String> = emptySet(),
    /** [official] is what the phone found for home long before the Hub said that it has not checked yet. */
    val homeStale: Boolean = false
) {
    fun isRead(a: OfficialAlert) = a.readKey in read
    fun isRead(a: SensorAlert) = a.readKey in read

    /** How many serious alerts are not marked as read. */
    val unread: Int get() = official.count { it.level != "info" && !isRead(it) } + sensors.count { it.level != "info" && !isRead(it) }

    /** The keys of [notifiable] that must stay quiet because they were read. */
    val readNotices: Set<String> get() = (official.filter { isRead(it) }.map { "official:${it.key}" } + sensors.filter { isRead(it) }.map { it.key }).toSet()

    /** Whether the Hub may know that this one was read. Not for an alert of only where the phone is: it would tell the Hub where that is. */
    fun isShared(readKey: String) = sensors.any { it.readKey == readKey } || official.any { it.home && it.readKey == readKey }

    /** What is still worth remembering of [read]: an alert that ended is news when it comes back. */
    fun stillOn(read: Set<String> = this.read, now: Long = System.currentTimeMillis()): Set<String> {
        val c = current(now)
        val held = copy(official = here?.held.orEmpty()).current(now).official
        val on = (c.official.map { it.readKey } + held.map { it.readKey } + c.sensors.map { it.readKey }).toSet()
        // A Hub that has just started has not asked the weather service yet.
        return read.filter { it in on || ((officialAt == null || homeStale) && it.startsWith("official:")) }.toSet()
    }

    /**
     * Adds what the phone asked by itself. [home] counts when it is newer than what the Hub says, for example away from
     * home; an alert that covers both places is there once.
     */
    fun withPlaces(home: PlaceAlerts?, here: PlaceAlerts?): HubAlerts {
        val base = if (home != null && (home.at ?: 0L) > (officialAt ?: 0L)) {
            copy(
                source = home.source, officialAt = home.at, officialError = home.error, official = home.items,
                homeStale = officialAt == null && fetchedAt - (home.at ?: 0L) > OLD_AFTER_MS
            )
        } else if (home != null && officialAt == null && officialError.isEmpty()) copy(officialError = home.error) else this
        if (here == null) return base
        val both = here.items.associateBy { it.key }
        val atHome = base.official.map { a -> both[a.key]?.let { a.copy(here = true, askedAt = maxOf(a.askedAt, it.askedAt)) } ?: a }
        val known = atHome.map { it.key }.toSet()
        return base.copy(here = here, official = atHome + here.items.filter { it.key !in known }.map { it.copy(home = false, here = true) })
    }

    /** What the dashboard says when there is no alert to show. [home]: official alerts are on for a home that is set. */
    fun quietText(home: Boolean, now: Long = System.currentTimeMillis()): String {
        if (!home && here == null) return "Weather and emergency alerts are off. Tap to set them up."
        val error = listOfNotNull(officialError.takeIf { home }, here?.error).firstOrNull { it.isNotEmpty() }
        if (error != null) return error
        val checked = listOfNotNull((officialAt ?: 0L).takeIf { home }, here?.let { it.at ?: 0L }).min()
        if (checked == 0L) return "Weather and emergency alerts: not checked yet."
        val where = when { home && here != null -> "for your home or where you are"; home -> "for your home"; else -> "where you are" }
        return "No weather or emergency alerts $where (checked ${ageText(now - checked)} ago)."
    }

    fun isOld(now: Long = System.currentTimeMillis()): Boolean = now - fetchedAt > OLD_AFTER_MS

    /** Without what has ended, or is too old to still mean anything. */
    fun current(now: Long = System.currentTimeMillis()): HubAlerts {
        val dayOld = now - fetchedAt > EXPIRE_AFTER_MS
        return copy(
            official = official.filter { if (it.endsAt != null) it.endsAt > now else now - it.askedAt <= EXPIRE_AFTER_MS },
            sensors = if (dayOld) emptyList() else sensors
        )
    }

    /** The dashboard's lines, worst first, and those marked as read last. */
    fun dashboardAlerts(now: Long = System.currentTimeMillis()): List<ReadyAlertItem> {
        val c = current(now)
        fun age(at: Long) = if (now - at > OLD_AFTER_MS) " · as of ${ageText(now - at)} ago" else ""
        val lines = c.official.map { a ->
            a.level to ReadyAlertItem(
                "official", severity(a.level), a.event + (if (a.area.isBlank()) "" else " · ${a.area}"),
                (if (here == null) "" else "${a.placeText} · ") + (a.endsAt?.let { "Official alert until ${timeText(it)}" } ?: "Official alert") + age(a.askedAt), "alerts", a.readKey, isRead(a)
            )
        } + c.sensors.map { s ->
            val title = s.text.substringBefore(": ")
            val rest = s.text.substringAfter(": ", "")
            s.level to ReadyAlertItem(s.type, severity(s.level), title, rest.ifBlank { "Home sensor" }.replaceFirstChar { it.uppercase() } + age(fetchedAt), "alerts", s.readKey, isRead(s))
        }
        return lines.sortedBy { LEVELS.indexOf(it.first) }.map { it.second }.sortedBy { it.read }
    }

    /** What deserves a notification, by a key that stays the same while the situation does (readings change, the alert does not). */
    fun notifiable(now: Long = System.currentTimeMillis(), weather: Boolean = true, sensors: Boolean = true): Map<String, String> {
        val c = current(now)
        return buildMap {
            // Statements ("info") too: they often announce a storm days ahead. They notify more quietly, see isNote.
            if (weather) c.official.forEach {
                put("official:${it.key}", it.event + (if (it.area.isBlank()) "" else " · ${it.area}") + (if (it.here && !it.home) " · where you are" else "") + (it.endsAt?.let { e -> " (until ${timeText(e)})" } ?: ""))
            }
            if (sensors) c.sensors.filter { it.level != "info" }.forEach { put(it.key, it.text) }
        }
    }

    companion object {
        /** Whether a key of [notifiable] is a weather statement: worth telling, not worth an alarm. */
        fun isNote(key: String): Boolean = key.startsWith("official:info:")

        private const val OLD_AFTER_MS = 30 * 60_000L
        private const val EXPIRE_AFTER_MS = 24 * 3_600_000L
        private val LEVELS = listOf("danger", "warn", "info")

        /** Alerts in the Hub's dashboard that come from its live sensors; the others the phone works out itself. */
        private val SENSOR_TYPES = setOf("ha", "grid-out", "grid-back", "pressure-drop", "ha-sensor", "ha-alarm", "ha-high", "ha-low")

        private fun severity(level: String) = when (level) { "danger" -> "red"; "info" -> "info"; else -> "yellow" }

        fun timeText(millis: Long): String = SimpleDateFormat("EEE d MMM HH:mm", Locale.getDefault()).format(java.util.Date(millis))

        fun ageText(millis: Long): String {
            val min = (millis / 60_000L).coerceAtLeast(0L)
            return when {
                min < 1 -> "less than a minute"
                min < 60 -> "$min min"
                min < 48 * 60 -> "${min / 60} h"
                else -> "${min / (24 * 60)} days"
            }
        }

        /** ISO times from the Hub ("…Z", with or without milliseconds) and from the weather services ("…-05:00"). */
        fun isoMillis(iso: String?): Long? {
            val m = Regex("""^(\d{4}-\d{2}-\d{2})T(\d{2}:\d{2})(?::(\d{2})(?:\.\d+)?)?(Z|[+-]\d{2}:?\d{2})?$""").find(iso?.trim().orEmpty()) ?: return null
            val (date, hm, sec, zone) = m.destructured
            val z = if (zone.isEmpty() || zone == "Z") "+0000" else zone.replace(":", "")
            return runCatching {
                SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                    .parse("${date}T$hm:${sec.ifEmpty { "00" }}$z")?.time
            }.getOrNull()
        }

        private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k, "").trim()
        private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

        /**
         * What the phone keeps of the Hub's three answers (/api/official-alerts, /api/dashboard, /api/ha). The address of
         * Home Assistant and its entity names are left out.
         */
        fun pack(official: JSONObject, dashboard: JSONObject, ha: JSONObject?): JSONObject = JSONObject().apply {
            put("official", JSONObject().apply {
                val source = official.text("source")
                put("source", if (source.isEmpty()) "" else official.optJSONObject("sources")?.text(source)?.ifEmpty { null } ?: source)
                put("at", official.text("at"))
                put("error", official.text("error"))
                put("items", official.optJSONArray("items") ?: JSONArray())
            })
            put("sensors", JSONArray(dashboard.optJSONArray("alerts").objects().filter { it.text("type") in SENSOR_TYPES }.map {
                JSONObject().put("type", it.text("type")).put("level", it.text("level")).put("text", it.text("text"))
            }))
            put("ha", ha?.optBoolean("available") == true)
            put("readings", JSONArray(ha?.optJSONArray("links").objects().mapNotNull { l ->
                val r = l.optJSONObject("reading") ?: return@mapNotNull null
                val number = r.optDouble("value", Double.NaN)
                val value = if (number.isNaN()) r.text("state") else com.example.data.repository.ReadyNeeds.plain(Math.round(number * 10) / 10.0)
                JSONObject()
                    .put("label", l.text("label").ifEmpty { r.text("name") }.ifEmpty { "Sensor" })
                    .put("kind", l.text("kind"))
                    .put("ok", r.optBoolean("ok"))
                    .put("value", listOf(value, r.text("unit")).filter { it.isNotEmpty() }.joinToString(" "))
                    .put("at", r.text("at"))
            }))
        }

        private fun officialItems(items: JSONArray?, askedAt: Long): List<OfficialAlert> = items.objects().map {
            OfficialAlert(
                id = it.text("id"),
                event = it.text("event").ifEmpty { "Alert" }.replaceFirstChar { c -> c.uppercase() },
                headline = it.text("headline"),
                area = it.text("area"),
                level = it.text("level").ifEmpty { "warn" },
                endsAt = isoMillis(it.text("ends")),
                text = it.text("text"),
                url = it.text("url"),
                askedAt = askedAt
            )
        }

        /** One place of what the phone asked by itself, as the repository keeps it. */
        fun parsePlace(j: JSONObject?): PlaceAlerts? {
            if (j == null) return null
            val at = j.optLong("at", 0L).takeIf { it > 0L }
            return PlaceAlerts(
                key = j.text("key"), source = j.text("source"), at = at, error = j.text("error"),
                fixAt = j.optLong("fixAt", 0L).takeIf { it > 0L }, items = officialItems(j.optJSONArray("items"), at ?: 0L),
                held = officialItems(j.optJSONArray("held"), j.optLong("heldAt", 0L))
            )
        }

        fun parse(json: String?, fetchedAt: Long): HubAlerts {
            val j = runCatching { JSONObject(json ?: return HubAlerts()) }.getOrNull() ?: return HubAlerts()
            val o = j.optJSONObject("official") ?: JSONObject()
            return HubAlerts(
                fetchedAt = fetchedAt,
                source = o.text("source"),
                officialAt = isoMillis(o.text("at")),
                officialError = o.text("error"),
                official = officialItems(o.optJSONArray("items"), fetchedAt),
                homeAssistant = j.optBoolean("ha"),
                sensors = j.optJSONArray("sensors").objects().map { SensorAlert(it.text("type"), it.text("level").ifEmpty { "warn" }, it.text("text")) },
                readings = j.optJSONArray("readings").objects().map {
                    SensorReading(it.text("label"), it.text("kind"), it.text("value"), it.optBoolean("ok"), isoMillis(it.text("at")))
                }
            )
        }
    }
}
