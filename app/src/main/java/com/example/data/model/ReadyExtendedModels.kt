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

private fun JSONObject.extBool(key: String, default: Boolean = false): Boolean {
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
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyGenerator {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyGenerator(
                id = rec.recordId,
                name = j.extStr("name", "Generator"),
                fuelType = j.extStr("fuel_type", "gasoline"),
                runningWatts = j.extDbl("running_watts", 0.0),
                startingWatts = j.extDbl("starting_watts", 0.0),
                tankLiters = j.extDbl("tank_liters", 0.0),
                runtimeHours = j.extDbl("runtime_hours", 0.0),
                lastRun = j.extStrOrNull("last_run"),
                oilChanged = j.extStrOrNull("oil_changed"),
                location = j.extStr("location", ""),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty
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
    val isDirty: Boolean
) {
    val whPerDay: Double get() = watts * hoursPerDay

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyPowerLoad {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyPowerLoad(
                id = rec.recordId,
                name = j.extStr("name", "Power Load"),
                watts = j.extDbl("watts", 0.0),
                hoursPerDay = j.extDbl("hours_per_day", 1.0),
                priority = j.extStr("priority", "important"),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyVehicle(
    val id: Long,
    val name: String,
    val makeModel: String,
    val fuelType: String,
    val tankLiters: Double,
    val fuelPct: Int,
    val rangeKm: Double,
    val hasKit: Boolean,
    val lastService: String?,
    val notes: String,
    val isDirty: Boolean
) {
    val estimatedRangeKm: Double get() = rangeKm * (fuelPct.coerceIn(0, 100) / 100.0)

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyVehicle {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyVehicle(
                id = rec.recordId,
                name = j.extStr("name", "Vehicle"),
                makeModel = j.extStr("make_model", ""),
                fuelType = j.extStr("fuel_type", "gasoline"),
                tankLiters = j.extDbl("tank_liters", 55.0),
                fuelPct = j.extInt("fuel_pct", 75).coerceIn(0, 100),
                rangeKm = j.extDbl("range_km", 550.0),
                hasKit = j.extBool("has_kit", false),
                lastService = j.extStrOrNull("last_service"),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty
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
                kind = j.extStr("kind", "evac"),
                address = j.extStr("address", ""),
                lat = j.extDblOrNull("lat"),
                lng = j.extDblOrNull("lng"),
                distanceKm = j.extDblOrNull("distance_km"),
                route = j.extStr("route", ""),
                notes = j.extStr("notes", ""),
                isDirty = rec.isDirty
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
