package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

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
    val url: String
)

/** Something a Home Assistant sensor linked in the Hub reports: a warm freezer, falling pressure, no grid power. */
data class SensorAlert(val type: String, val level: String, val text: String)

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
    val readings: List<SensorReading> = emptyList()
) {
    fun isOld(now: Long = System.currentTimeMillis()): Boolean = now - fetchedAt > OLD_AFTER_MS

    /** Without what has ended, or is too old to still mean anything. */
    fun current(now: Long = System.currentTimeMillis()): HubAlerts {
        val dayOld = now - fetchedAt > EXPIRE_AFTER_MS
        return copy(
            official = official.filter { if (it.endsAt != null) it.endsAt > now else !dayOld },
            sensors = if (dayOld) emptyList() else sensors
        )
    }

    /** The dashboard's lines, worst first. */
    fun dashboardAlerts(now: Long = System.currentTimeMillis()): List<ReadyAlertItem> {
        val c = current(now)
        val age = if (isOld(now)) " · as of ${ageText(now - fetchedAt)} ago" else ""
        val lines = c.official.map { a ->
            a.level to ReadyAlertItem(
                "official", severity(a.level), a.event + (if (a.area.isBlank()) "" else " · ${a.area}"),
                (a.endsAt?.let { "Official alert until ${timeText(it)}" } ?: "Official alert") + age, "alerts"
            )
        } + c.sensors.map { s ->
            val title = s.text.substringBefore(": ")
            val rest = s.text.substringAfter(": ", "")
            s.level to ReadyAlertItem(s.type, severity(s.level), title, rest.ifBlank { "Home sensor" }.replaceFirstChar { it.uppercase() } + age, "alerts")
        }
        return lines.sortedBy { LEVELS.indexOf(it.first) }.map { it.second }
    }

    /** What deserves a notification, by a key that stays the same while the situation does (readings change, the alert does not). */
    fun notifiable(now: Long = System.currentTimeMillis(), weather: Boolean = true, sensors: Boolean = true): Map<String, String> {
        val c = current(now)
        return buildMap {
            if (weather) c.official.filter { it.level != "info" }.forEach {
                put("official:${it.level}:${it.event}:${it.area}", it.event + (if (it.area.isBlank()) "" else " · ${it.area}") + (it.endsAt?.let { e -> " (until ${timeText(e)})" } ?: ""))
            }
            if (sensors) c.sensors.filter { it.level != "info" }.forEach { put("${it.type}:${it.text.replace(Regex("[-−\\d.,:]+"), "#")}", it.text) }
        }
    }

    companion object {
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

        fun parse(json: String?, fetchedAt: Long): HubAlerts {
            val j = runCatching { JSONObject(json ?: return HubAlerts()) }.getOrNull() ?: return HubAlerts()
            val o = j.optJSONObject("official") ?: JSONObject()
            return HubAlerts(
                fetchedAt = fetchedAt,
                source = o.text("source"),
                officialAt = isoMillis(o.text("at")),
                officialError = o.text("error"),
                official = o.optJSONArray("items").objects().map {
                    OfficialAlert(
                        id = it.text("id"),
                        event = it.text("event").ifEmpty { "Alert" }.replaceFirstChar { c -> c.uppercase() },
                        headline = it.text("headline"),
                        area = it.text("area"),
                        level = it.text("level").ifEmpty { "warn" },
                        endsAt = isoMillis(it.text("ends")),
                        text = it.text("text"),
                        url = it.text("url")
                    )
                },
                homeAssistant = j.optBoolean("ha"),
                sensors = j.optJSONArray("sensors").objects().map { SensorAlert(it.text("type"), it.text("level").ifEmpty { "warn" }, it.text("text")) },
                readings = j.optJSONArray("readings").objects().map {
                    SensorReading(it.text("label"), it.text("kind"), it.text("value"), it.optBoolean("ok"), isoMillis(it.text("at")))
                }
            )
        }
    }
}
