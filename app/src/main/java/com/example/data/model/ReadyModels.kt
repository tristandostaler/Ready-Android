package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

object ReadyCollections {
    const val MEMBERS = "members"
    const val MEDICATIONS = "medications"
    const val SCENARIOS = "scenarios"
    const val SCENARIO_STEPS = "scenario_steps"
    const val INVENTORY = "inventory"
    const val LISTS = "lists"
    const val LIST_ITEMS = "list_items"
    const val DOCUMENTS = "documents"
    const val TASKS = "tasks"
    const val CONTACTS = "contacts"
    const val MEETING_POINTS = "meeting_points"
    const val RADIO_CHANNELS = "radio_channels"
    const val CASH_STASHES = "cash_stashes"
    const val REFERENCE_CARDS = "reference_cards"
    const val CRISIS_LOG = "crisis_log"
    const val SKILLS = "skills"
    const val POWER_STATIONS = "power_stations"
    const val GENERATORS = "generators"
    const val POWER_DEVICES = "power_devices"
    const val POWER_LOADS = "power_loads"
    const val VEHICLES = "vehicles"
    const val WAYPOINTS = "waypoints"
    const val ROUTES = "routes"
    const val MANUALS = "manuals"
    const val EQUIPMENT_DOCS = "equipment_docs"
    const val CUSTOM_TEMPLATES = "custom_templates"

    val ALL_SYNCED = listOf(
        MEMBERS, MEDICATIONS, SCENARIOS, SCENARIO_STEPS, INVENTORY,
        LISTS, LIST_ITEMS, DOCUMENTS, TASKS, CONTACTS, MEETING_POINTS,
        RADIO_CHANNELS, CASH_STASHES, REFERENCE_CARDS, CRISIS_LOG,
        SKILLS, POWER_STATIONS, GENERATORS, POWER_DEVICES, POWER_LOADS,
        VEHICLES, WAYPOINTS, ROUTES, MANUALS, EQUIPMENT_DOCS, CUSTOM_TEMPLATES
    )

    val DEFAULT_INVENTORY_CATEGORIES = listOf(
        "Water", "Food", "Medical", "Hygiene & Sanitation", "Batteries",
        "Power & Lighting", "Fuel", "Cooking", "Shelter & Warmth", "Tools",
        "Communication", "Security", "Clothing", "Pets", "Baby",
        "Documents & Money", "Barter", "Other"
    )
}

object MutationOp {
    const val CREATE = "CREATE"
    const val UPDATE = "UPDATE"
    const val DELETE = "DELETE"
}

@Entity(
    tableName = "ready_records",
    primaryKeys = ["collection", "recordId"],
    indices = [Index(value = ["collection"])]
)
data class ReadyRecordEntity(
    val collection: String,
    val recordId: Long,
    val payloadJson: String,
    val updatedAtMillis: Long = System.currentTimeMillis(),
    val isDirty: Boolean = false,
    val isDeleted: Boolean = false,
    val basePayloadJson: String = ""
)

@Entity(tableName = "pending_mutations")
data class PendingMutationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val collection: String,
    val recordId: Long,
    val op: String,
    val payloadJson: String,
    val batchId: String,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val retryCount: Int = 0,
    val lastError: String? = null
)

@Entity(
    tableName = "sync_conflicts",
    indices = [Index(value = ["collection", "recordId"], unique = true)]
)
data class SyncConflictEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val collection: String,
    val recordId: Long,
    val recordTitle: String,
    val mutationId: Long,
    val localOp: String, // UPDATE or DELETE
    val baseJson: String = "",
    val localJson: String = "",
    val hubJson: String = "", // empty if deleted on Hub
    val diffFieldsJson: String = "[]",
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    fun diffFields(): List<String> = runCatching {
        val arr = JSONArray(diffFieldsJson)
        (0 until arr.length()).mapNotNull { i -> arr.optString(i).takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList())

    fun hubDeleted(): Boolean = hubJson.isBlank()
    fun localDeleted(): Boolean = localOp == MutationOp.DELETE
}

@Entity(tableName = "cached_snapshots")
data class CachedSnapshotEntity(
    @PrimaryKey val key: String,
    val payloadJson: String,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

// ---------------- Date & JSON Helpers ----------------

object ReadyDateUtil {
    fun todayIso(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date())
    }

    fun nowIsoUtc(): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
        return fmt.format(Date())
    }

    /** "2026-12-30 14:05", here and now, for a moment written as ISO date-time. What is not one is shown as it is. */
    fun localDateTime(iso: String): String =
        iso.takeIf { Regex("(Z|[+-]\\d{2}:?\\d{2})$").containsMatchIn(it.trim()) }?.let { HubAlerts.isoMillis(it) }?.let { SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(it)) } ?: iso.replace('T', ' ').take(16)

    fun millisToIsoDate(millis: Long): String {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        return fmt.format(Date(millis))
    }

    fun isoDateToMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return try {
            val clean = iso.trim().take(10)
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false }.parse(clean)?.time
        } catch (_: Exception) {
            null
        }
    }

    // Android's date picker speaks of days as their start in UTC, which is another day in many time zones.
    private fun utcDay() = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { isLenient = false; timeZone = java.util.TimeZone.getTimeZone("UTC") }
    fun pickerMillis(iso: String?): Long? = iso?.trim()?.take(10)?.let { runCatching { utcDay().parse(it)?.time }.getOrNull() }
    fun pickerDate(millis: Long): String = utcDay().format(Date(millis))

    fun daysUntilIsoDate(iso: String?, nowMillis: Long = System.currentTimeMillis()): Long? {
        val target = isoDateToMillis(iso) ?: return null
        val todayStart = isoDateToMillis(todayIso()) ?: nowMillis
        return wholeDays(target - todayStart)
    }

    fun daysSinceIsoDate(iso: String?, nowMillis: Long = System.currentTimeMillis()): Long {
        val start = isoDateToMillis(iso) ?: return 0L
        val todayStart = isoDateToMillis(todayIso()) ?: nowMillis
        return wholeDays(todayStart - start).coerceAtLeast(0L)
    }

    /** Whether something was typed that is not a date: the Hub would refuse the whole record. */
    fun isBadDate(text: String?): Boolean =
        !text.isNullOrBlank() && (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(text.trim()) || isoDateToMillis(text) == null)

    /** Days between two local midnights, which are an hour more or less than 24 h apart when the clocks changed in between. */
    private fun wholeDays(millis: Long): Long = Math.floorDiv(millis + TimeUnit.HOURS.toMillis(12), TimeUnit.DAYS.toMillis(1))
}

private fun JSONObject.str(key: String, default: String = ""): String =
    if (isNull(key)) default else optString(key, default)

private fun JSONObject.strOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").takeIf { it.isNotBlank() }

private fun JSONObject.dbl(key: String, default: Double = 0.0): Double =
    if (isNull(key)) default else optDouble(key, default).let { if (it.isNaN()) default else it }

private fun JSONObject.dblOrNull(key: String): Double? =
    if (isNull(key) || !has(key)) null else optDouble(key).takeIf { !it.isNaN() }

private fun JSONObject.lngOrNull(key: String): Long? =
    if (isNull(key) || !has(key)) null else optLong(key)

private fun JSONObject.boolVal(key: String, default: Boolean = false): Boolean {
    if (isNull(key) || !has(key)) return default
    val raw = opt(key)
    return when (raw) {
        is Boolean -> raw
        is Number -> raw.toInt() != 0
        is String -> raw.lowercase() in setOf("true", "1", "yes")
        else -> default
    }
}

// ---------------- Typed Domain Models ----------------

data class ReadyInventoryItem(
    val id: Long,
    val name: String,
    val category: String,
    val qty: Double,
    val unit: String,
    val targetQty: Double?,
    val caloriesPerUnit: Double?,
    val volumeL: Double?,
    val location: String,
    val expiryDate: String?,
    val priority: String,
    val notes: String,
    val isDirty: Boolean,
    val barcode: String = "",
    val batteryType: String? = null,
    val purchasedDate: String? = null,
    val costPerUnit: Double? = null,
    /** Set through the editor's photo only; see HubPhotos. */
    val photoId: Long? = null
) {
    /** Value of what is on hand (qty × cost per unit), when a cost is known. */
    val totalValue: Double? get() = costPerUnit?.let { it * qty }

    fun daysUntilExpiration(): Long? = ReadyDateUtil.daysUntilIsoDate(expiryDate)

    fun status(): InventoryStatus {
        val daysLeft = daysUntilExpiration()
        return when {
            daysLeft != null && daysLeft < 0L -> InventoryStatus.EXPIRED
            daysLeft != null && daysLeft <= expiryWarnDays -> InventoryStatus.EXPIRING_SOON
            targetQty != null && targetQty > 0.0 && qty < targetQty -> InventoryStatus.LOW_STOCK
            else -> InventoryStatus.STOCKED
        }
    }

    fun stockFraction(): Float {
        val tgt = targetQty
        if (tgt == null || tgt <= 0.0) return if (qty > 0.0) 1f else 0f
        return (qty / tgt).toFloat().coerceIn(0f, 1f)
    }

    fun formattedQty(): String =
        if (qty % 1.0 == 0.0) qty.toLong().toString() else String.format(Locale.US, "%.1f", qty)

    fun formattedTarget(): String? = targetQty?.let {
        if (it % 1.0 == 0.0) it.toLong().toString() else String.format(Locale.US, "%.1f", it)
    }

    fun toJsonObject(): JSONObject = JSONObject().apply {
        put("name", name)
        put("category", category)
        put("qty", qty)
        put("unit", unit.ifBlank { "pcs" })
        if (targetQty != null) put("target_qty", targetQty) else put("target_qty", JSONObject.NULL)
        if (caloriesPerUnit != null) put("calories_per_unit", caloriesPerUnit) else put("calories_per_unit", JSONObject.NULL)
        if (volumeL != null) put("volume_l", volumeL) else put("volume_l", JSONObject.NULL)
        put("location", location)
        if (!expiryDate.isNullOrBlank()) put("expiry_date", expiryDate) else put("expiry_date", JSONObject.NULL)
        put("priority", priority.ifBlank { "normal" })
        put("notes", notes)
        if (barcode.isNotBlank()) put("barcode", barcode.trim()) else put("barcode", "")
        put("battery_type", batteryType?.takeIf { it in ReadyChoices.current.values("battery_type") } ?: JSONObject.NULL)
        put("purchased_date", purchasedDate?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("cost_per_unit", costPerUnit ?: JSONObject.NULL)
    }

    companion object {
        /** How many days ahead a supply counts as expiring: the household's setting, kept here by the preferences. */
        @Volatile var expiryWarnDays: Int = 45

        val BATTERY_TYPES = listOf("AA", "AAA", "C", "D", "9V", "CR123A", "CR2032", "18650", "USB power bank", "Other")

        fun fromRecord(rec: ReadyRecordEntity): ReadyInventoryItem {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyInventoryItem(
                id = rec.recordId,
                name = j.str("name", "Unnamed Supply"),
                category = j.str("category", "Other"),
                qty = j.dbl("qty", 0.0),
                unit = j.str("unit", "pcs"),
                targetQty = j.dblOrNull("target_qty"),
                caloriesPerUnit = j.dblOrNull("calories_per_unit"),
                volumeL = j.dblOrNull("volume_l"),
                location = j.str("location", ""),
                expiryDate = j.strOrNull("expiry_date"),
                priority = j.str("priority", "normal"),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty,
                barcode = j.str("barcode", ""),
                batteryType = j.strOrNull("battery_type"),
                purchasedDate = j.strOrNull("purchased_date"),
                costPerUnit = j.dblOrNull("cost_per_unit"),
                photoId = j.lngOrNull("photo_id")
            )
        }
    }
}

data class ReadyList(
    val id: Long,
    val name: String,
    val kind: String,
    val icon: String,
    val description: String,
    val owner: String,
    val location: String,
    val lastChecked: String?,
    val isDirty: Boolean,
    val createdAt: String? = null,
    val scenarioId: Long? = null
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyList {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyList(
                id = rec.recordId,
                name = j.str("name", "Checklist"),
                kind = j.str("kind", "checklist"),
                icon = j.str("icon", "🎒"),
                description = j.str("description", ""),
                owner = j.str("owner", ""),
                location = j.str("location", ""),
                lastChecked = j.strOrNull("last_checked"),
                isDirty = rec.isDirty,
                createdAt = j.strOrNull("created_at"),
                scenarioId = j.lngOrNull("scenario_id")
            )
        }
    }
}

data class ReadyListItem(
    val id: Long,
    val listId: Long,
    val name: String,
    val qty: Double,
    val unit: String,
    val category: String,
    val checked: Boolean,
    val priority: String,
    val notes: String,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyListItem {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyListItem(
                id = rec.recordId,
                listId = j.lngOrNull("list_id") ?: 0L,
                name = j.str("name", "Item"),
                qty = j.dbl("qty", 1.0),
                unit = j.str("unit", ""),
                category = j.str("category", ""),
                checked = j.boolVal("checked", false),
                priority = j.str("priority", "normal"),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyListWithItems(
    val list: ReadyList,
    val items: List<ReadyListItem>
) {
    val totalCount: Int get() = items.size
    val checkedCount: Int get() = items.count { it.checked }
    val criticalRemainingCount: Int get() = items.count { !it.checked && it.priority.equals("critical", true) }
    val progress: Float get() = if (items.isEmpty()) 0f else checkedCount.toFloat() / items.size.toFloat()
    val hasPendingSync: Boolean get() = list.isDirty || items.any { it.isDirty }
}

data class ReadyScenario(
    val id: Long,
    val name: String,
    val icon: String,
    val category: String,
    val description: String,
    val likelihood: Int,
    val impact: Int,
    val durationDays: Int,
    val strategy: String,
    val triggers: String,
    val notes: String,
    val active: Boolean,
    val activatedAt: String?,
    val isDirty: Boolean,
    /** Days of stored water to plan for; null = the whole duration (Hub `water_days`). */
    val waterDays: Int? = null
) {
    /** Same as the Hub: water_days capped at the duration, else the duration. */
    val effectiveWaterDays: Int get() {
        val dur = durationDays.coerceAtLeast(1)
        return waterDays?.takeIf { it > 0 }?.let { minOf(it, dur) } ?: dur
    }
    val risk: Int get() = likelihood * impact

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyScenario {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyScenario(
                id = rec.recordId,
                name = j.str("name", "Scenario"),
                icon = j.str("icon", "⚠️"),
                category = j.str("category", "natural"),
                description = j.str("description", ""),
                likelihood = j.optInt("likelihood", 3),
                impact = j.optInt("impact", 3),
                durationDays = j.optInt("duration_days", 3),
                strategy = j.str("strategy", "either"),
                triggers = j.str("triggers", ""),
                notes = j.str("notes", ""),
                active = j.boolVal("active", false),
                activatedAt = j.strOrNull("activated_at"),
                waterDays = if (j.has("water_days") && !j.isNull("water_days")) j.optInt("water_days").takeIf { it > 0 } else null,
                isDirty = rec.isDirty
            )
        }
    }
}

object ScenarioPhase {
    const val PREPARE = "prepare"
    const val TRIGGER = "trigger"
    const val DURING = "during"
    const val AFTER = "after"

    val ORDERED = listOf(PREPARE, TRIGGER, DURING, AFTER)

    fun normalize(raw: String): String {
        val clean = raw.trim().lowercase().replace('-', '_').replace(' ', '_')
        return when (clean) {
            "", "prepare", "before", "now", "do_now", "prep", "pre", "ready", "ready_now" -> PREPARE
            "trigger", "when", "when_it_hits", "hit", "hits", "alert", "immediate", "warning", "on_trigger" -> TRIGGER
            "during", "active", "response", "respond", "ongoing", "in_progress", "while_active" -> DURING
            "after", "recovery", "recover", "followup", "follow_up", "post", "cleanup" -> AFTER
            else -> clean
        }
    }

    fun countsTowardReadiness(raw: String): Boolean = normalize(raw) == PREPARE

    fun displayLabel(raw: String): String = when (val norm = normalize(raw)) {
        PREPARE -> "Do now"
        TRIGGER -> "When it hits"
        DURING -> "During"
        AFTER -> "After"
        else -> norm.split('_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part -> part.replaceFirstChar { it.uppercase() } }
            .ifBlank { "Other" }
    }

    fun sortOrder(raw: String): Int {
        val idx = ORDERED.indexOf(normalize(raw))
        return if (idx >= 0) idx else ORDERED.size
    }
}

data class ReadyScenarioStep(
    val id: Long,
    val scenarioId: Long,
    val phase: String,
    val text: String,
    val done: Boolean,
    val priority: String,
    val assignee: String,
    val isDirty: Boolean
) {
    val canonicalPhase: String get() = ScenarioPhase.normalize(phase)
    val isDoNow: Boolean get() = ScenarioPhase.countsTowardReadiness(phase)
    val phaseLabel: String get() = ScenarioPhase.displayLabel(phase)

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyScenarioStep {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyScenarioStep(
                id = rec.recordId,
                scenarioId = j.lngOrNull("scenario_id") ?: 0L,
                phase = j.str("phase", ScenarioPhase.PREPARE),
                text = j.str("text", ""),
                done = j.boolVal("done", false),
                priority = j.str("priority", "normal"),
                assignee = j.str("assignee", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyScenarioWithSteps(
    val scenario: ReadyScenario,
    val steps: List<ReadyScenarioStep>
) {
    val doNowSteps: List<ReadyScenarioStep> get() = steps.filter { it.isDoNow }
    val doNowTotalCount: Int get() = doNowSteps.size
    val doNowDoneCount: Int get() = doNowSteps.count { it.done }
    val otherStepsCount: Int get() = steps.size - doNowTotalCount

    /** Only "Do now" (prepare) steps count toward scenario readiness percentage. */
    val totalCount: Int get() = doNowTotalCount
    val doneCount: Int get() = doNowDoneCount
    val progress: Float get() = if (doNowSteps.isEmpty()) 0f else doNowDoneCount.toFloat() / doNowTotalCount.toFloat()
    val hasPendingSync: Boolean get() = scenario.isDirty || steps.any { it.isDirty }
}

data class ReadyCrisisLogEntry(
    val id: Long,
    val at: String,
    val kind: String,
    val text: String,
    val who: String,
    val place: String,
    val channel: String,
    val isDirty: Boolean,
    val scenarioId: Long? = null,
    /** Claimed, spent, or the estimated cost of the damage. */
    val amount: Double? = null,
    /** Claim, file or receipt number. */
    val reference: String = "",
    /** When to call back, or the deadline. */
    val followUp: String? = null,
    val resolved: Boolean = false
) {
    /** What the Recovery & claims page follows. */
    val isRecovery: Boolean get() = kind in RECOVERY_KINDS || followUp != null

    companion object {
        /** The Hub's kinds, in its order. */
        val KINDS = listOf("note", "decision", "checkin", "radio", "supplies", "medical", "damage", "claim", "expense", "other")
        val RECOVERY_KINDS = listOf("claim", "expense", "damage")

        fun fromRecord(rec: ReadyRecordEntity): ReadyCrisisLogEntry {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyCrisisLogEntry(
                id = rec.recordId,
                at = j.str("at", ""),
                kind = j.str("kind", "note"),
                text = j.str("text", ""),
                who = j.str("who", ""),
                place = j.str("place", ""),
                channel = j.str("channel", ""),
                isDirty = rec.isDirty,
                scenarioId = j.lngOrNull("scenario_id"),
                amount = if (j.isNull("amount")) null else j.optDouble("amount").takeIf { !it.isNaN() },
                reference = j.str("reference", ""),
                followUp = j.str("follow_up", "").ifBlank { null },
                resolved = j.optBoolean("resolved", false)
            )
        }
    }
}

data class ReadyTask(
    val id: Long,
    val title: String,
    val category: String,
    val dueDate: String?,
    val intervalDays: Int?,
    val done: Boolean,
    val lastDone: String?,
    val priority: String,
    val notes: String,
    val isDirty: Boolean
) {
    val isOverdue: Boolean
        get() {
            if (done || dueDate.isNullOrBlank()) return false
            val days = ReadyDateUtil.daysUntilIsoDate(dueDate) ?: return false
            return days < 0L
        }

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyTask {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyTask(
                id = rec.recordId,
                title = j.str("title", "Task"),
                category = j.str("category", "General"),
                dueDate = j.strOrNull("due_date"),
                intervalDays = if (j.isNull("interval_days") || !j.has("interval_days")) null else j.optInt("interval_days"),
                done = j.boolVal("done", false),
                lastDone = j.strOrNull("last_done"),
                priority = j.str("priority", "normal"),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyReferenceCard(
    val id: Long,
    val title: String,
    val icon: String,
    val body: String,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyReferenceCard {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyReferenceCard(
                id = rec.recordId,
                title = j.str("title", "Reference Card"),
                icon = j.str("icon", "📘"),
                body = j.str("body", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyContact(
    val id: Long,
    val name: String,
    val role: String,
    val relation: String,
    val phone: String,
    val altPhone: String,
    val email: String,
    val address: String,
    val radio: String,
    val isIce: Boolean,
    val notes: String,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyContact {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyContact(
                id = rec.recordId,
                name = j.str("name", "Contact"),
                role = j.str("role", "family"),
                relation = j.str("relation", ""),
                phone = j.str("phone", ""),
                altPhone = j.str("alt_phone", ""),
                email = j.str("email", ""),
                address = j.str("address", ""),
                radio = j.str("radio", ""),
                isIce = j.boolVal("is_ice", false),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyMeetingPoint(
    val id: Long,
    val name: String,
    val kind: String,
    val address: String,
    val route: String,
    val distanceKm: Double?,
    val notes: String,
    val isDirty: Boolean,
    val lat: Double? = null,
    val lon: Double? = null,
    val waypointId: Long? = null
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyMeetingPoint {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyMeetingPoint(
                id = rec.recordId,
                name = j.str("name", "Meeting Point"),
                kind = j.str("kind", "neighborhood"),
                address = j.str("address", ""),
                route = j.str("route", ""),
                distanceKm = j.dblOrNull("distance_km"),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty,
                lat = j.dblOrNull("lat"),
                lon = j.dblOrNull("lon"),
                waypointId = j.dblOrNull("waypoint_id")?.toLong()
            )
        }
    }
}

data class ReadyRadioChannel(
    val id: Long,
    val name: String,
    val mhz: Double,
    val duplex: String,
    val toneMode: String,
    val tone: Double?,
    val mode: String,
    val service: String,
    val purpose: String,
    val notes: String,
    val isDirty: Boolean,
    val offsetMhz: Double = 0.0,
    val dtcs: Int? = null
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyRadioChannel {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyRadioChannel(
                id = rec.recordId,
                name = j.str("name", "Channel"),
                mhz = j.dbl("mhz", 0.0),
                duplex = j.str("duplex", ""),
                toneMode = j.str("tone_mode", ""),
                tone = j.dblOrNull("tone"),
                mode = j.str("mode", "FM"),
                service = j.str("service", "Other"),
                purpose = j.str("purpose", ""),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty,
                offsetMhz = j.dbl("offset_mhz", 0.0),
                dtcs = j.dblOrNull("dtcs")?.toInt()
            )
        }
    }
}

data class ReadyMember(
    val id: Long,
    val name: String,
    val kind: String,
    val bloodType: String,
    val medical: String,
    val allergies: String,
    val notes: String,
    val isDirty: Boolean,
    val birthDate: String? = null,
    val age: Int? = null,
    /** "female", "male" or "" (average of both). */
    val sex: String = "",
    val weightKg: Double? = null,
    val activity: String = "moderate",
    val caloriesPerDay: Int? = null,
    val waterLPerDay: Double? = null,
    /** Contact ids printed on this person's wallet card. */
    val cardContacts: List<Long> = emptyList(),
    val photoId: Long? = null,
    /** The photo is in the Hub's vault instead and needs the vault password. */
    val hasVaultPhoto: Boolean = false
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyMember {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyMember(
                id = rec.recordId,
                name = j.str("name", "Member"),
                kind = j.str("kind", "adult"),
                bloodType = j.str("blood_type", ""),
                medical = j.str("medical", ""),
                allergies = j.str("allergies", ""),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty,
                birthDate = j.strOrNull("birth_date"),
                age = j.lngOrNull("age")?.toInt(),
                sex = j.str("sex", ""),
                weightKg = j.dblOrNull("weight_kg"),
                activity = j.str("activity", "moderate").ifBlank { "moderate" },
                caloriesPerDay = j.lngOrNull("calories_per_day")?.toInt()?.takeIf { it > 0 },
                waterLPerDay = j.dblOrNull("water_l_per_day")?.takeIf { it > 0.0 },
                cardContacts = runCatching {
                    val raw = j.opt("card_contacts")
                    val arr = when (raw) {
                        is JSONArray -> raw
                        is String -> if (raw.isBlank()) JSONArray() else JSONArray(raw)
                        else -> JSONArray()
                    }
                    (0 until arr.length()).map { arr.getLong(it) }
                }.getOrDefault(emptyList()),
                photoId = j.lngOrNull("photo_id"),
                hasVaultPhoto = j.lngOrNull("photo_vault_id") != null
            )
        }
    }
}

data class ReadyMedication(
    val id: Long,
    val memberId: Long,
    val name: String,
    val dose: String,
    val qty: Double,
    val unit: String,
    val perDay: Double,
    val countedOn: String?,
    val expiryDate: String?,
    val notes: String,
    val isDirty: Boolean
) {
    fun estimatedLeftToday(): Double {
        if (perDay <= 0.0 || countedOn.isNullOrBlank()) return qty
        val elapsed = ReadyDateUtil.daysSinceIsoDate(countedOn)
        return (qty - perDay * elapsed).coerceAtLeast(0.0)
    }

    fun daysSupplyLeft(): Int? {
        if (perDay <= 0.0) return null
        return (estimatedLeftToday() / perDay).toInt()
    }

    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyMedication {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyMedication(
                id = rec.recordId,
                memberId = j.lngOrNull("member_id") ?: 0L,
                name = j.str("name", "Medication"),
                dose = j.str("dose", ""),
                qty = j.dbl("qty", 0.0),
                unit = j.str("unit", "tablets"),
                perDay = j.dbl("per_day", 0.0),
                countedOn = j.strOrNull("counted_on"),
                expiryDate = j.strOrNull("expiry_date"),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

/** Document fields beyond name/category/priority/location/notes, as the Hub stores them. */
data class DocumentExtras(
    val why: String = "",
    val copies: Int = 0,
    val notNeeded: Set<String> = setOf("in_safe"),
    val lastReviewed: String? = null
) {
    fun putInto(j: JSONObject): JSONObject = j.apply {
        put("why", why.trim())
        put("copies", copies.coerceAtLeast(0))
        put("not_needed", org.json.JSONArray(ReadyDocument.CHECKS.filter { it in notNeeded }))
        put("last_reviewed", lastReviewed?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
    }
}

data class ReadyDocument(
    val id: Long,
    val name: String,
    val category: String,
    val priority: String,
    val printed: Boolean,
    val inGoBag: Boolean,
    val digitalBackup: Boolean,
    val inSafe: Boolean,
    val location: String,
    val notes: String,
    val isDirty: Boolean,
    val why: String = "",
    val copies: Int = 0,
    /** Checks that don't apply to this document (Hub `not_needed`). Not set on the Hub = only the safe is skipped. */
    val notNeeded: Set<String> = setOf("in_safe"),
    val lastReviewed: String? = null
) {
    val extras: DocumentExtras get() = DocumentExtras(why, copies, notNeeded, lastReviewed)

    /** Hub scoring (calc.mjs): weighted share of the applicable checks that are done; null when none apply. */
    fun score(): Double? {
        val applicable = applicableChecks
        if (applicable.isEmpty()) return null
        val total = applicable.sumOf { CHECK_WEIGHTS.getValue(it) }
        return applicable.filter { isDone(it) }.sumOf { CHECK_WEIGHTS.getValue(it) } / total
    }
    val isComplete: Boolean get() = applicableChecks.isNotEmpty() && applicableChecks.all { isDone(it) }

    /** The checks that count for this document, in display order. */
    val applicableChecks: List<String> get() = CHECKS.filter { it !in notNeeded }
    fun isDone(check: String): Boolean = when (check) {
        "printed" -> printed
        "in_go_bag" -> inGoBag
        "digital_backup" -> digitalBackup
        "in_safe" -> inSafe
        else -> false
    }

    companion object {
        val CHECKS = listOf("printed", "in_go_bag", "digital_backup", "in_safe")
        val CHECK_WEIGHTS = mapOf("printed" to 0.5, "in_safe" to 0.5, "in_go_bag" to 0.25, "digital_backup" to 0.25)
        val CHECK_LABELS = mapOf("printed" to "Printed", "in_go_bag" to "Go-bag", "digital_backup" to "Digital", "in_safe" to "Safe")

        fun fromRecord(rec: ReadyRecordEntity): ReadyDocument {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyDocument(
                id = rec.recordId,
                name = j.str("name", "Document"),
                category = j.str("category", "Identity"),
                priority = j.str("priority", "normal"),
                printed = j.boolVal("printed", false),
                inGoBag = j.boolVal("in_go_bag", false),
                digitalBackup = j.boolVal("digital_backup", false),
                inSafe = j.boolVal("in_safe", false),
                location = j.str("location", ""),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty,
                why = j.str("why", ""),
                copies = j.optInt("copies", 0),
                notNeeded = parseNotNeeded(j),
                lastReviewed = j.str("last_reviewed", "").ifBlank { null }
            )
        }

        private fun parseNotNeeded(j: JSONObject): Set<String> {
            if (!j.has("not_needed") || j.isNull("not_needed")) return setOf("in_safe")
            val raw = j.opt("not_needed")
            val arr = when (raw) {
                is org.json.JSONArray -> raw
                is String -> runCatching { org.json.JSONArray(raw) }.getOrNull()
                else -> null
            } ?: return setOf("in_safe")
            return (0 until arr.length()).map { arr.optString(it) }.filter { it in CHECKS }.toSet()
        }
    }
}

data class ReadyCashStash(
    val id: Long,
    val location: String,
    val amount: Double,
    val currency: String,
    val denominations: String,
    val notes: String,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyCashStash {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyCashStash(
                id = rec.recordId,
                location = j.str("location", "Cash Stash"),
                amount = j.dbl("amount", 0.0),
                currency = j.str("currency", ""),
                denominations = j.str("denominations", ""),
                notes = j.str("notes", ""),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ServerAreaReadiness(
    val key: String,
    val label: String,
    val scorePercent: Int?,
    val detail: String
)

data class ServerAlert(
    val severity: String,
    val title: String,
    val detail: String
)

data class ServerDashboardCache(
    val overallPercent: Int?,
    val areas: List<ServerAreaReadiness>,
    val alerts: List<ServerAlert>
) {
    companion object {
        fun parse(jsonStr: String?): ServerDashboardCache? {
            if (jsonStr.isNullOrBlank()) return null
            return runCatching {
                val root = JSONObject(jsonStr)
                val readiness = root.optJSONObject("readiness")
                val overall = if (readiness != null && !readiness.isNull("overall")) {
                    val raw = readiness.optDouble("overall", Double.NaN)
                    if (!raw.isNaN()) {
                        if (raw <= 1.0) (raw * 100.0).roundToInt() else raw.roundToInt()
                    } else null
                } else null

                val areasObj = readiness?.optJSONObject("areas")
                val areaLabels = mapOf(
                    "water" to "Water",
                    "food" to "Food",
                    "power" to "Power",
                    "cash" to "Cash",
                    "documents" to "Documents",
                    "kits" to "Kits",
                    "plans" to "Plans",
                    "comms" to "Comms",
                    "maintenance" to "Tasks",
                    "skills" to "Skills"
                )
                val areas = mutableListOf<ServerAreaReadiness>()
                if (areasObj != null) {
                    val keys = areasObj.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val item = areasObj.optJSONObject(k) ?: continue
                        val sc = if (item.isNull("score")) null else {
                            val d = item.optDouble("score", Double.NaN)
                            if (d.isNaN()) null else (d * 100.0).roundToInt().coerceIn(0, 100)
                        }
                        areas.add(
                            ServerAreaReadiness(
                                key = k,
                                label = areaLabels[k] ?: k.replaceFirstChar { it.uppercase() },
                                scorePercent = sc,
                                detail = item.optString("detail", "")
                            )
                        )
                    }
                }

                val alertsArr: JSONArray? = root.optJSONArray("alerts")
                val alerts = mutableListOf<ServerAlert>()
                if (alertsArr != null) {
                    for (i in 0 until alertsArr.length()) {
                        val a = alertsArr.optJSONObject(i) ?: continue
                        alerts.add(
                            ServerAlert(
                                severity = a.optString("severity", a.optString("level", "warn")),
                                title = a.optString("title", a.optString("text", "")),
                                detail = a.optString("detail", "")
                            )
                        )
                    }
                }
                ServerDashboardCache(overall, areas, alerts)
            }.getOrNull()
        }
    }
}
