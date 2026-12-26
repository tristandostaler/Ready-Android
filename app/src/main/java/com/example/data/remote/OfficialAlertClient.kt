package com.example.data.remote

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Asks the National Weather Service and Environment Canada for the alerts of a place, without a Hub. The answers are read
 * as the Hub reads them (server/official-alerts.mjs), into the same items: change both. Only coordinates rounded to
 * about 1 km are sent.
 */
class OfficialAlertClient(
    private val usBase: String = "https://api.weather.gov",
    private val caBase: String = "https://api.weather.gc.ca"
) {
    /** [items] are shaped like the Hub's. [error]: why a service did not answer; the others' items are still there. */
    data class Answer(val source: String, val items: JSONArray, val error: String = "")

    private val client by lazy { OkHttpClient.Builder().callTimeout(30, TimeUnit.SECONDS).build() }

    /** Alerts for a place, from [service] ("us" or "ca") or, when null, from whichever covers it. Blocking. */
    fun alertsAt(lat: Double, lon: Double, service: String? = null, now: Long = System.currentTimeMillis()): Answer {
        val la = rounded(lat)
        val lo = rounded(lon)
        val asked = if (service != null) listOf(service) else servicesFor(la, lo)
        val items = JSONArray()
        val sources = mutableListOf<String>()
        var error = ""
        for (s in asked) {
            try {
                val found = if (s == "us") fromUs(la, lo, now) else fromCanada(la, lo, now)
                if (found == null) continue
                sources += LABELS.getValue(s)
                found.forEach { items.put(it) }
            } catch (e: IOException) {
                error = "Could not get alerts from ${LABELS.getValue(s)}: ${e.message ?: "no answer"}"
            }
        }
        if (sources.isEmpty() && error.isEmpty()) error = NOT_COVERED
        return Answer(sources.joinToString(" and "), items, error)
    }

    /** Null when the service says that the place is not one of its own. */
    private fun fromUs(lat: Double, lon: Double, now: Long): List<JSONObject>? =
        getJson("$usBase/alerts/active?point=${num(lat)},${num(lon)}", outside = setOf(400, 404))?.let { parseNws(it, now) }

    private fun fromCanada(lat: Double, lon: Double, now: Long): List<JSONObject>? {
        val box = listOf(lon - 0.01, lat - 0.01, lon + 0.01, lat + 0.01).joinToString(",") { num(it) }
        return getJson("$caBase/collections/weather-alerts/items?f=json&limit=100&bbox=$box")?.let { parseEccc(it, lat, lon, now) }
    }

    private fun getJson(url: String, outside: Set<Int> = emptySet()): JSONObject? {
        val req = Request.Builder().url(url)
            .header("User-Agent", PUBLIC_TILE_USER_AGENT)
            .header("Accept", "application/geo+json, application/json")
            .build()
        return client.newCall(req).execute().use { r ->
            if (r.code in outside) return null
            if (!r.isSuccessful) throw IOException("it answered ${r.code}")
            try {
                JSONObject(r.body?.string().orEmpty())
            } catch (e: JSONException) {
                throw IOException("it sent an unreadable answer")
            }
        }
    }

    companion object {
        const val NOT_COVERED = "No alert service covers this place: only the United States and Canada."
        val LABELS = mapOf("us" to "US National Weather Service", "ca" to "Environment Canada")

        fun rounded(v: Double): Double = Math.round(v * 100) / 100.0
        private fun num(v: Double) = String.format(Locale.US, "%.2f", v)

        private class Box(val south: Double, val north: Double, val west: Double, val east: Double) {
            fun has(lat: Double, lon: Double) = lat in south..north && lon in west..east
        }

        // Rough on purpose: near the border both are asked, and each only answers for its own side.
        private val US = listOf(
            Box(24.0, 49.6, -125.5, -66.0), Box(51.0, 72.0, -180.0, -129.5), Box(51.0, 54.0, 172.0, 180.0), Box(18.0, 23.0, -161.0, -154.0),
            Box(17.0, 19.0, -68.5, -64.0), Box(13.0, 21.0, 144.0, 146.5), Box(-15.0, -11.0, -171.5, -168.0)
        )
        private val CANADA = Box(41.5, 84.0, -141.5, -52.0)

        fun servicesFor(lat: Double, lon: Double): List<String> = buildList {
            if (CANADA.has(lat, lon)) add("ca")
            if (US.any { it.has(lat, lon) }) add("us")
        }

        private fun JSONObject.text(k: String) = if (isNull(k)) "" else optString(k, "").trim()
        private fun JSONObject.first(vararg keys: String) = keys.firstNotNullOfOrNull { k -> text(k).ifEmpty { null } }.orEmpty()
        private fun JSONObject.features(): List<JSONObject> = optJSONArray("features")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty()
        private fun over(end: String, now: Long) = com.example.data.model.HubAlerts.isoMillis(end)?.let { it <= now } ?: false

        fun parseNws(json: JSONObject, now: Long): List<JSONObject> = json.features().mapNotNull { it.optJSONObject("properties") }.filter {
            it.text("status") != "Test" && it.text("messageType") != "Cancel" && !over(it.first("ends", "expires"), now)
        }.map { p ->
            JSONObject()
                .put("id", p.first("id", "@id").ifEmpty { "${p.text("event")}-${p.text("sent")}" })
                .put("event", p.text("event").ifEmpty { "Alert" })
                .put("headline", p.text("headline"))
                .put("area", p.text("areaDesc"))
                .put("level", when (p.text("severity")) {
                    "Extreme", "Severe" -> "danger"
                    "Moderate" -> "warn"
                    // "info" notifies quietly. Advisories do as watches do, even those rated minor.
                    else -> if (p.text("event").endsWith(" advisory", ignoreCase = true)) "warn" else "info"
                })
                .put("ends", p.first("ends", "expires"))
                .put("text", listOf(p.text("description"), p.text("instruction")).filter { it.isNotEmpty() }.joinToString("\n\n").take(4000))
                .put("url", "https://www.weather.gov/")
        }

        fun parseEccc(json: JSONObject, lat: Double, lon: Double, now: Long): List<JSONObject> = json.features().mapNotNull { f ->
            val p = f.optJSONObject("properties") ?: return@mapNotNull null
            if (p.text("status_en").equals("ended", ignoreCase = true) || over(p.first("expiration_datetime", "event_end_datetime"), now)) return@mapNotNull null
            if (!covers(f.optJSONObject("geometry"), lat, lon)) return@mapNotNull null
            val type = p.text("alert_type").lowercase(Locale.ROOT)
            // Some short names repeat the type: "Blowing snow (advisory)".
            val short = p.text("alert_short_name_en").replace(Regex("\\s*\\([^)]*\\)$"), "")
            "${p.text("alert_code")}|${p.text("alert_name_en")}" to JSONObject()
                .put("id", "${p.text("alert_code")}-${p.text("feature_id")}-${p.text("publication_datetime")}")
                .put("event", if (short.isNotEmpty()) "$short $type".trim() else p.text("alert_name_en").ifEmpty { "Alert" })
                .put("headline", p.text("alert_name_en"))
                .put("area", p.text("feature_name_en"))
                .put("level", when (type) { "warning" -> "danger"; "watch", "advisory" -> "warn"; else -> "info" })
                .put("ends", p.first("event_end_datetime", "expiration_datetime"))
                .put("text", p.text("alert_text_en").take(4000))
                .put("url", "https://weather.gc.ca/warnings/index_e.html")
        }.distinctBy { it.first }.map { it.second }

        /** Whether a GeoJSON Polygon or MultiPolygon holds the point. Without one, the service matched the area itself. */
        fun covers(geometry: JSONObject?, lat: Double, lon: Double): Boolean {
            val c = geometry?.optJSONArray("coordinates") ?: return true
            fun inRing(ring: JSONArray): Boolean {
                var inside = false
                var j = ring.length() - 1
                for (i in 0 until ring.length()) {
                    val a = ring.getJSONArray(i)
                    val b = ring.getJSONArray(j)
                    val (xi, yi) = a.getDouble(0) to a.getDouble(1)
                    val (xj, yj) = b.getDouble(0) to b.getDouble(1)
                    if ((yi > lat) != (yj > lat) && lon < (xj - xi) * (lat - yi) / (yj - yi) + xi) inside = !inside
                    j = i
                }
                return inside
            }
            fun inPolygon(rings: JSONArray) = rings.length() > 0 && inRing(rings.getJSONArray(0)) && (1 until rings.length()).none { inRing(rings.getJSONArray(it)) }
            return when (geometry.optString("type")) {
                "Polygon" -> inPolygon(c)
                "MultiPolygon" -> (0 until c.length()).any { inPolygon(c.getJSONArray(it)) }
                else -> true
            }
        }
    }
}
