package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/** One radio check-in slot, same shape as the Hub's `settings.checkins`. */
data class ReadyCheckin(
    val every: String = "day", // "hour" or "day"
    val hour: Int = 8,
    val minute: Int = 0,
    val durationMin: Int = 5,
    val channel: String = "",
    val notes: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("every", every)
        put("minute", minute.coerceIn(0, 59))
        if (every == "day") put("hour", hour.coerceIn(0, 23))
        put("duration_min", durationMin.coerceIn(1, 120))
        put("channel", channel)
        put("notes", notes)
    }

    fun label(): String = if (every == "hour") "Every hour at :%02d".format(minute) else "Daily at %02d:%02d".format(hour, minute)

    /** Next start time at or after [now] (millis). */
    fun nextAt(now: Long = System.currentTimeMillis()): Long {
        val c = Calendar.getInstance().apply { timeInMillis = now; set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }
        c.set(Calendar.MINUTE, minute)
        if (every == "hour") {
            if (c.timeInMillis < now - durationMin * 60_000L) c.add(Calendar.HOUR_OF_DAY, 1)
        } else {
            c.set(Calendar.HOUR_OF_DAY, hour)
            if (c.timeInMillis < now - durationMin * 60_000L) c.add(Calendar.DAY_OF_MONTH, 1)
        }
        return c.timeInMillis
    }

    companion object {
        fun fromJson(o: JSONObject) = ReadyCheckin(
            every = if (o.optString("every") == "hour") "hour" else "day",
            hour = o.optInt("hour", 8),
            minute = o.optInt("minute", 0),
            durationMin = o.optInt("duration_min", 5),
            channel = o.optString("channel", "").let { if (it == "null") "" else it },
            notes = o.optString("notes", "").let { if (it == "null") "" else it }
        )
    }
}

/** The Hub settings that belong to the plan itself rather than to this phone. */
data class ReadyPlanSettings(
    val pacePrimary: String = "Cell phone call / SMS",
    val paceAlternate: String = "Messaging apps / email",
    val paceContingency: String = "Out-of-area contact relays messages",
    val paceEmergency: String = "GMRS/FRS radio · note at home · meet at rally point",
    val commsNotes: String = "",
    val emergencyNumber: String = "911 / 112",
    val poisonControl: String = "",
    val utilityOutageLine: String = "",
    val waterShutoff: String = "",
    val gasShutoff: String = "",
    val electricPanel: String = "",
    val homeLat: Double? = null,
    val homeLon: Double? = null,
    val magneticDeclination: Double? = null,
    val radioPrimaryChannel: Long? = null,
    val radioBackupChannel: Long? = null,
    val checkins: List<ReadyCheckin> = emptyList(),
    /** Contact ids printed first on every member's wallet card. */
    val cardContactsAll: List<Long> = emptyList(),
    /** Whose official alerts the Hub follows: "off", "us" or "ca". */
    val officialAlerts: String = "off",
    /** The Hub's default map: "" = automatic, "online", or a Hub map id (as text). */
    val defaultMap: String = "",
    /** Sun hours and generator fuel use, for the figures on Power & batteries. */
    val power: com.example.data.repository.ReadyNeeds.PowerSettings = com.example.data.repository.ReadyNeeds.PowerSettings()
) {
    /** The next check-in across the schedule, with its start time. */
    fun nextCheckin(now: Long = System.currentTimeMillis()): Pair<ReadyCheckin, Long>? =
        checkins.map { it to it.nextAt(now) }.minByOrNull { it.second }

    companion object {
        fun fromJson(j: JSONObject): ReadyPlanSettings {
            fun s(k: String, d: String) = if (!j.has(k) || j.isNull(k)) d else j.optString(k, d)
            fun dOrNull(k: String) = if (!j.has(k) || j.isNull(k)) null else j.optDouble(k).takeIf { !it.isNaN() }
            fun lOrNull(k: String) = if (!j.has(k) || j.isNull(k)) null else j.optLong(k).takeIf { it > 0 }
            val d = ReadyPlanSettings()
            val checkins = runCatching {
                val raw = j.opt("checkins")
                val arr = when (raw) {
                    is JSONArray -> raw
                    is String -> JSONArray(raw)
                    else -> JSONArray()
                }
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(ReadyCheckin::fromJson) }
            }.getOrDefault(emptyList())
            return ReadyPlanSettings(
                pacePrimary = s("pace_primary", d.pacePrimary),
                paceAlternate = s("pace_alternate", d.paceAlternate),
                paceContingency = s("pace_contingency", d.paceContingency),
                paceEmergency = s("pace_emergency", d.paceEmergency),
                commsNotes = s("comms_notes", ""),
                emergencyNumber = s("emergency_number", d.emergencyNumber),
                poisonControl = s("poison_control", ""),
                utilityOutageLine = s("utility_outage_line", ""),
                waterShutoff = s("water_shutoff", ""),
                gasShutoff = s("gas_shutoff", ""),
                electricPanel = s("electric_panel", ""),
                homeLat = dOrNull("home_lat"),
                homeLon = dOrNull("home_lon"),
                magneticDeclination = dOrNull("magnetic_declination"),
                radioPrimaryChannel = lOrNull("radio_primary_channel"),
                radioBackupChannel = lOrNull("radio_backup_channel"),
                checkins = checkins,
                cardContactsAll = runCatching {
                    val arr = j.optJSONArray("card_contacts_all") ?: org.json.JSONArray()
                    (0 until arr.length()).mapNotNull { arr.optLong(it).takeIf { v -> v > 0 } }
                }.getOrDefault(emptyList()),
                officialAlerts = s("official_alerts", "off"),
                defaultMap = s("default_map", ""),
                power = d.power.copy(
                    sunHours = dOrNull("solar_sun_hours") ?: d.power.sunHours,
                    fuelLPerKwh = dOrNull("generator_l_per_kwh") ?: d.power.fuelLPerKwh,
                    fuelLPerHour = dOrNull("generator_l_per_hour") ?: d.power.fuelLPerHour,
                    generatorHoursPerDay = dOrNull("generator_hours_per_day") ?: d.power.generatorHoursPerDay
                )
            )
        }

        fun checkinsJson(list: List<ReadyCheckin>): JSONArray = JSONArray().apply { list.forEach { put(it.toJson()) } }
    }
}
