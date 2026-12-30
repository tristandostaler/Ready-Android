package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONObject

private fun JSONObject.extStr(key: String, default: String = ""): String =
    if (isNull(key)) default else optString(key, default)

private fun JSONObject.extStrOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

private fun JSONObject.extDbl(key: String, default: Double = 0.0): Double =
    if (isNull(key)) default else optDouble(key, default).let { if (it.isNaN()) default else it }

private fun JSONObject.extDblOrNull(key: String): Double? =
    if (isNull(key) || !has(key)) null else optDouble(key).takeIf { !it.isNaN() }

private fun JSONObject.extInt(key: String, default: Int = 0): Int =
    if (isNull(key) || !has(key)) default else optInt(key, default)

internal fun JSONObject.extBool(key: String, default: Boolean = false): Boolean {
    if (isNull(key) || !has(key)) return default
    return when (val raw = opt(key)) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> raw.lowercase() in setOf("true", "1", "yes")
        else -> default
    }
}

data class ReadyGenerator(
    val id: Long,
    val name: String,
    val fuelType: String,
    val runningWatts: Double,
    val startingWatts: Double,
    val tankLiters: Double,
    val runtimeHours: Double,
    val lastRun: String?,
    val oilChanged: String?,
    val location: String,
    val notes: String,
    val isDirty: Boolean,
    // Server (shtf-planner) fields
    val model: String = "",
    val kind: String = "inverter",
    val runsOn: String = "gasoline",
    val runningWattsPropane: Double? = null,
    val surgeWattsPropane: Double? = null,
    val inventoryId: Long? = null,
    /** Days between test runs; 0 = no reminders, null = see [com.example.data.repository.GeneratorRuns]. */
    val runEveryDays: Int? = null,
    val createdAt: String? = null
) {
    companion object {
        /** Server fuel enum: gasoline, dual-fuel, tri-fuel, propane, diesel. */
        val FUELS = listOf("gasoline", "dual-fuel", "tri-fuel", "propane", "diesel")

        fun fromRecord(rec: ReadyRecordEntity): ReadyGenerator {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyGenerator(
                id = rec.recordId,
                name = j.extStr("name", "Generator"),
                fuelType = j.extStrOrNull("fuel") ?: j.extStr("fuel_type", "gasoline"),
                runningWatts = j.extDblOrNull("running_w") ?: j.extDbl("running_watts", 0.0),
                startingWatts = j.extDblOrNull("surge_w") ?: j.extDbl("starting_watts", 0.0),
                tankLiters = j.extDbl("tank_liters", 0.0),
                runtimeHours = j.extDbl("runtime_hours", 0.0),
                lastRun = j.extStrOrNull("last_run"),
                oilChanged = j.extStrOrNull("oil_changed"),
                location = j.extStr("location", ""),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty,
                model = j.extStr("model", ""),
                kind = j.extStr("kind", "inverter"),
                runsOn = j.extStr("runs_on", "gasoline"),
                runningWattsPropane = j.extDblOrNull("running_w_propane"),
                surgeWattsPropane = j.extDblOrNull("surge_w_propane"),
                inventoryId = if (j.isNull("inventory_id") || !j.has("inventory_id")) null else j.optLong("inventory_id"),
                runEveryDays = if (j.isNull("run_every_days") || !j.has("run_every_days")) null else j.optInt("run_every_days"),
                createdAt = j.extStrOrNull("created_at")
            )
        }
    }
}

data class ReadyPowerLoad(
    val id: Long,
    val name: String,
    val watts: Double,
    val hoursPerDay: Double,
    val priority: String,
    val notes: String,
    val isDirty: Boolean,
    val quantity: Int = 1,
    /** "battery" (stored power) or "generator" (counts toward fuel), as on the server. */
    val source: String = "battery",
    val essential: Boolean = priority != "optional"
) {
    val whPerDay: Double get() = watts * hoursPerDay * quantity.coerceAtLeast(1)

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyPowerLoad {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyPowerLoad(
                id = rec.recordId,
                name = j.extStr("name", "Power Load"),
                watts = j.extDbl("watts", 0.0),
                hoursPerDay = j.extDbl("hours_per_day", 1.0),
                // The server keeps "essential" (bool); "priority" is the older Android-only key.
                priority = when {
                    j.has("essential") && !j.isNull("essential") -> if (j.extBool("essential", true)) "critical" else "optional"
                    else -> j.extStr("priority", "important")
                },
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty,
                quantity = j.extInt("quantity", 1).coerceAtLeast(1),
                source = j.extStr("source", "battery").ifBlank { "battery" },
                essential = if (j.has("essential") && !j.isNull("essential")) j.extBool("essential", true)
                    else j.extStr("priority", "important") != "optional"
            )
        }
    }
}

data class ReadyVehicle(
    val id: Long,
    val name: String,
    val makeModel: String,
    val fuelType: String,
    /** Null when the plan does not say. */
    val tankLiters: Double?,
    val fuelPct: Int,
    /** With a full tank; null when the plan does not say. */
    val rangeKm: Double?,
    val hasKit: Boolean,
    val lastService: String?,
    val notes: String,
    val isDirty: Boolean,
    val lPer100km: Double? = null,
    val extraL: Double = 0.0,
    val seats: Int = 5
) {
    /** Range on the current tank plus fuel carried in cans; null when the plan does not say enough. */
    val estimatedRangeKm: Double? get() {
        val per100 = lPer100km
        return if (per100 != null && per100 > 0.0 && tankLiters != null) {
            (tankLiters * fuelPct.coerceIn(0, 100) / 100.0 + extraL) / per100 * 100.0
        } else {
            rangeKm?.let { it * (fuelPct.coerceIn(0, 100) / 100.0) }
        }
    }

    /** Liters for 100 km, given or from the range of a full tank. */
    val fullConsumption: Double? get() = lPer100km?.takeIf { it > 0.0 }
        ?: tankLiters?.takeIf { it > 0.0 }?.let { t -> rangeKm?.takeIf { it > 0.0 }?.let { t / it * 100.0 } }

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyVehicle {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyVehicle(
                id = rec.recordId,
                name = j.extStr("name", "Vehicle"),
                makeModel = j.extStr("make_model", ""),
                fuelType = j.extStrOrNull("fuel") ?: j.extStr("fuel_type", "gasoline"),
                tankLiters = j.extDblOrNull("tank_l") ?: j.extDblOrNull("tank_liters"),
                fuelPct = j.extInt("fuel_pct", 75).coerceIn(0, 100),
                rangeKm = run {
                    // Server stores consumption (l_per_100km); full-tank range is derived from it.
                    val tank = j.extDblOrNull("tank_l") ?: j.extDblOrNull("tank_liters")
                    val per100 = j.extDblOrNull("l_per_100km")
                    if (per100 != null && per100 > 0.0 && tank != null) tank / per100 * 100.0 else j.extDblOrNull("range_km")
                },
                hasKit = j.extBool("has_kit", false),
                lastService = j.extStrOrNull("last_service"),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty,
                lPer100km = j.extDblOrNull("l_per_100km"),
                extraL = j.extDbl("extra_l", 0.0),
                seats = j.extInt("seats", 5)
            )
        }
    }
}

data class ReadyWaypoint(
    val id: Long,
    val name: String,
    val kind: String,
    val address: String,
    val lat: Double?,
    val lng: Double?,
    val distanceKm: Double?,
    val route: String,
    val notes: String,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyWaypoint {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyWaypoint(
                id = rec.recordId,
                name = j.extStr("name", "Waypoint"),
                kind = j.extStr("kind", "other"),
                address = j.extStr("address", ""),
                lat = j.extDblOrNull("lat"),
                lng = j.extDblOrNull("lon") ?: j.extDblOrNull("lng"),
                distanceKm = j.extDblOrNull("distance_km"),
                route = j.extStr("route", ""),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

/** A route planned on the map. [route] is null when its line can't be read. */
data class ReadyRoute(
    val id: Long,
    val name: String,
    val walk: Boolean,
    val distanceKm: Double?,
    val notes: String,
    val route: com.example.data.local.MapRoute?
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyRoute {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyRoute(
                id = rec.recordId,
                name = j.extStr("name", "Route"),
                walk = j.extStr("mode", "drive") == "walk",
                distanceKm = j.extDblOrNull("distance_km"),
                notes = j.extStr("notes", ""),
                route = com.example.data.local.PictureRouter.unpack(j.optJSONObject("shape"))
            )
        }
    }
}

@Entity(
    tableName = "record_history",
    indices = [Index(value = ["createdAtMillis"])]
)
data class RecordHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val collection: String,
    val recordId: Long,
    val recordTitle: String,
    val op: String, // CREATE, UPDATE, DELETE
    val source: String = "manual", // manual, ai, template
    val previousJson: String = "",
    val afterJson: String = "",
    val createdAtMillis: Long = System.currentTimeMillis(),
    val reverted: Boolean = false
)

@Entity(
    tableName = "document_attachments",
    indices = [Index(value = ["documentId"])]
)
data class DocumentAttachmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val documentId: Long,
    val displayName: String,
    val mimeType: String,
    val localFileName: String,
    val sizeBytes: Long = 0L,
    val createdAtMillis: Long = System.currentTimeMillis()
)
