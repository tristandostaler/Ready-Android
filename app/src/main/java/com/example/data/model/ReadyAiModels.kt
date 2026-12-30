package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject

// ---------------- AI Chat Persistence (Offline-First) ----------------

@Entity(tableName = "ai_chats")
data class AiChatEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val source: String = "local", // "local" or "hub"
    val hubChatId: Long? = null,
    val updatedAtMillis: Long = System.currentTimeMillis()
)

data class AiImageAttachment(
    val id: String,
    val name: String = "photo.jpg",
    val mimeType: String = "image/jpeg",
    val base64Data: String // raw base64 without data: prefix
) {
    val dataUrl: String get() = "data:$mimeType;base64,$base64Data"

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("mimeType", mimeType)
        put("base64Data", base64Data)
    }

    companion object {
        fun encodeList(list: List<AiImageAttachment>): String {
            val arr = JSONArray()
            list.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun decodeList(raw: String): List<AiImageAttachment> {
            if (raw.isBlank() || raw == "[]") return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val b64 = o.optString("base64Data", "")
                        if (b64.isNotBlank()) {
                            add(
                                AiImageAttachment(
                                    id = o.optString("id", "img_$i"),
                                    name = o.optString("name", "photo.jpg"),
                                    mimeType = o.optString("mimeType", "image/jpeg"),
                                    base64Data = b64
                                )
                            )
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

@Entity(
    tableName = "ai_messages",
    indices = [Index(value = ["chatId"])]
)
data class AiMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val chatId: Long,
    val role: String, // "user" or "assistant"
    val content: String,
    val reasoning: String = "",
    val toolsJson: String = "[]",
    val batchId: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val attachmentsJson: String = "[]"
) {
    fun parsedTools(): List<AiToolChip> {
        return try {
            val arr = JSONArray(toolsJson)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        AiToolChip(
                            id = o.optString("id", "t$i"),
                            label = o.optString("label", ""),
                            status = o.optString("status", "done"),
                            summary = o.optString("summary", "")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parsedAttachments(): List<AiImageAttachment> = AiImageAttachment.decodeList(attachmentsJson)
}

data class AiToolChip(
    val id: String,
    val label: String,
    val status: String = "done", // "running", "done", "error"
    val summary: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("label", label)
        put("status", status)
        put("summary", summary)
    }

    companion object {
        fun encodeList(tools: List<AiToolChip>): String {
            val arr = JSONArray()
            tools.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }
    }
}

data class HubAiStatus(
    val reachable: Boolean = false,
    val active: Boolean = false,
    val signedIn: Boolean = false,
    val userName: String = "",
    val apiKeySet: Boolean = false,
    val models: List<String> = emptyList(),
    val error: String = "",
    val isChecking: Boolean = false,
    val hasChecked: Boolean = false
) {
    /** True only when the hub responded cleanly and confirmed neither sign-in nor API key is configured. */
    val explicitlyNeedsConfig: Boolean
        get() = reachable && !active && error.isBlank()
}

data class LocalAiTestResult(
    val ok: Boolean,
    val message: String,
    val models: List<String> = emptyList()
)

data class LiveAssistantTurn(
    val chatId: Long = 0L,
    val userText: String = "",
    val attachments: List<AiImageAttachment> = emptyList(),
    val text: String = "",
    val reasoning: String = "",
    val tools: List<AiToolChip> = emptyList(),
    val sourceLabel: String = "",
    val isStreaming: Boolean = false,
    val error: String? = null,
    /** The user message being edited or retried: it and everything after it are replaced by this turn. */
    val replacesFromId: Long? = null,
    /** Set once the finished answer is saved: from then on the saved message is shown instead, as soon as it is loaded. */
    val savedMessageId: Long? = null,
    /** With an [error]: what there was of the answer, saved after the question. */
    val partialMessageId: Long? = null
)

data class AiConflictMergeProposal(
    val conflictId: Long,
    val mergedJson: String,
    val deleteRecord: Boolean = false,
    val explanation: String = ""
)

// ---------------- Additional Ready Domain Models ----------------

/**
 * A skill on the Hub's 0–5 scale (0 = none, 5 = expert) against a target level.
 * Older Android builds stored words ("learning", "confident"…); those are read and mapped.
 */
data class ReadySkill(
    val id: Long,
    val name: String,
    val category: String,
    val levelNum: Int,
    val lastPracticed: String?,
    val notes: String,
    val isDirty: Boolean = false,
    val targetLevel: Int = 3,
    val who: String = "",
    val resources: String = ""
) {
    /** Coarse bucket kept for search and older callers. */
    val level: String
        get() = when {
            levelNum >= 4 -> "can_teach"
            levelNum >= 3 -> "confident"
            levelNum >= 1 -> "learning"
            else -> "none"
        }

    val atTarget: Boolean get() = levelNum >= targetLevel

    /** Progress toward the target level, 0–1 (what the Hub's skills score averages). */
    val levelScore: Float
        get() = if (targetLevel <= 0) 1f else (levelNum.toFloat() / targetLevel).coerceIn(0f, 1f)

    val levelLabel: String get() = "${LEVEL_NAMES[levelNum.coerceIn(0, 5)]} · $levelNum/5"

    companion object {
        val LEVEL_NAMES = listOf("None", "Aware", "Beginner", "Competent", "Proficient", "Expert")

        private fun legacyLevel(word: String): Int = when (word.lowercase()) {
            "can_teach" -> 5
            "confident" -> 3
            "learning" -> 2
            else -> 0
        }

        fun fromEntity(e: ReadyRecordEntity): ReadySkill {
            val j = JSONObject(e.payloadJson)
            val rawLevel = j.opt("level")
            val levelNum = when (rawLevel) {
                is Number -> rawLevel.toInt()
                is String -> rawLevel.toIntOrNull() ?: legacyLevel(rawLevel)
                else -> 0
            }.coerceIn(0, 5)
            fun str(k: String) = if (!j.has(k) || j.isNull(k)) "" else j.optString(k, "")
            return ReadySkill(
                id = e.recordId,
                name = j.optString("name", "Skill"),
                category = str("category").ifBlank { "General" },
                levelNum = levelNum,
                lastPracticed = str("last_practiced").ifBlank { null },
                notes = str("notes"),
                isDirty = e.isDirty,
                targetLevel = (if (j.has("target_level") && !j.isNull("target_level")) j.optInt("target_level", 3) else 3).coerceIn(0, 5),
                who = str("who"),
                resources = str("resources")
            )
        }
    }
}

/** What the Skills editor saves. */
data class SkillFields(
    val name: String,
    val category: String,
    val level: Int,
    val targetLevel: Int,
    val who: String,
    val resources: String,
    val lastPracticed: String?,
    val notes: String
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name.trim())
        put("category", category.ifBlank { "General" })
        put("level", level.coerceIn(0, 5))
        put("target_level", targetLevel.coerceIn(0, 5))
        put("who", who.trim())
        put("resources", resources.trim())
        put("last_practiced", lastPracticed?.trim()?.ifBlank { null } ?: JSONObject.NULL)
        put("notes", notes.trim())
    }
}

data class ReadyPowerDevice(
    val id: Long,
    val name: String,
    val batteryType: String,
    val cellsPerDevice: Int,
    val deviceCount: Int,
    val watts: Double?,
    val notes: String,
    val isDirty: Boolean = false,
    val runtimeHours: Double = 10.0,
    val hoursPerDay: Double = 2.0,
    val rechargeable: Boolean = false
) {
    val totalCellsNeeded: Int get() = (cellsPerDevice * deviceCount).coerceAtLeast(0)

    /** Batteries needed for [days] of use, same formula as the server (sets used × cells per set). */
    fun batteriesFor(days: Int): Int {
        return com.example.data.repository.ReadyNeeds.deviceBatteries(this, days)
    }

    companion object {
        fun fromEntity(e: ReadyRecordEntity): ReadyPowerDevice {
            val j = JSONObject(e.payloadJson)
            return ReadyPowerDevice(
                id = e.recordId,
                name = j.optString("name", "Device"),
                batteryType = j.optString("battery_type", "AA"),
                cellsPerDevice = j.optInt("batteries_per_set", j.optInt("cells", j.optInt("battery_count", 2))).coerceAtLeast(0),
                deviceCount = j.optInt("quantity", j.optInt("qty", 1)).coerceAtLeast(1),
                watts = if (j.has("watts") && !j.isNull("watts")) j.optDouble("watts") else null,
                notes = j.optString("notes", "").let { if (it == "null") "" else it },
                isDirty = e.isDirty,
                runtimeHours = j.optDouble("runtime_hours", 10.0).let { if (it.isNaN()) 10.0 else it },
                hoursPerDay = j.optDouble("hours_per_day", 2.0).let { if (it.isNaN()) 2.0 else it },
                rechargeable = j.optBoolean("rechargeable", false)
            )
        }
    }
}

data class ReadyPowerStation(
    val id: Long,
    val name: String,
    val capacityWh: Double,
    val maxWatts: Double,
    val chargePct: Int,
    val solarWatts: Double,
    val location: String,
    val isDirty: Boolean = false,
    val model: String = "",
    val surgeW: Double? = null,
    val chemistry: String = "LiFePO4",
    val quantity: Int = 1,
    val usablePercent: Int = 85,
    val solarPanelW: Double = 0.0,
    val generatorCharging: Boolean = false,
    val acChargeW: Double? = null,
    val lastCharged: String? = null,
    val rechargeEveryDays: Int = 90,
    val notes: String = "",
    val createdAt: String? = null
) {
    /** Watt-hours available right now (all units, after inverter losses). */
    val usableWhNow: Double get() = capacityWh * quantity.coerceAtLeast(1) * usablePercent / 100.0 * chargePct / 100.0

    /** Solar energy it can take per day with the panels owned, capped by its solar input. */
    fun solarWhPerDay(sunHours: Double): Double {
        // As on the Hub: the panels owned, capped by the solar input of every unit together.
        val panels = if (solarPanelW > 0.0) solarPanelW else 0.0
        val cap = if (solarWatts > 0.0) solarWatts * quantity.coerceAtLeast(1) else panels
        return minOf(panels, cap) * sunHours * 0.75
    }

    fun daysSinceCharged(): Long? = lastCharged?.let { ReadyDateUtil.daysSinceIsoDate(it) }
    fun rechargeDue(): Boolean = (daysSinceCharged() ?: Long.MAX_VALUE) >= rechargeEveryDays || chargePct < 50

    companion object {
        fun fromEntity(e: ReadyRecordEntity): ReadyPowerStation {
            val j = JSONObject(e.payloadJson)
            return ReadyPowerStation(
                id = e.recordId,
                name = j.optString("name", "Power Station"),
                capacityWh = j.optDouble("capacity_wh", 500.0).coerceAtLeast(0.0),
                maxWatts = j.numOr("output_w", j.numOr("max_watts", 0.0)).coerceAtLeast(0.0),
                chargePct = (if (j.has("charge_percent") && !j.isNull("charge_percent")) j.optInt("charge_percent") else j.optInt("charge_pct", 80)).coerceIn(0, 100),
                solarWatts = j.numOr("solar_input_w", j.numOr("solar_watts", 0.0)).coerceAtLeast(0.0),
                location = j.optString("location", "").let { if (it == "null") "" else it },
                isDirty = e.isDirty,
                model = j.optString("model", "").let { if (it == "null") "" else it },
                surgeW = if (j.has("surge_w") && !j.isNull("surge_w")) j.optDouble("surge_w") else null,
                chemistry = j.optString("chemistry", "LiFePO4").let { if (it == "null" || it.isBlank()) "LiFePO4" else it },
                quantity = j.optInt("quantity", 1).coerceAtLeast(1),
                usablePercent = j.optInt("usable_percent", 85).coerceIn(50, 100),
                solarPanelW = j.numOr("solar_panel_w", 0.0).coerceAtLeast(0.0),
                generatorCharging = j.extBool("generator_charging", false),
                acChargeW = if (j.has("ac_charge_w") && !j.isNull("ac_charge_w")) j.optDouble("ac_charge_w") else null,
                lastCharged = j.optString("last_charged", "").takeIf { it.isNotBlank() && it != "null" },
                rechargeEveryDays = j.optInt("recharge_every_days", 90).coerceAtLeast(1),
                notes = j.optString("notes", "").let { if (it == "null") "" else it },
                createdAt = j.optString("created_at", "").takeIf { it.isNotBlank() && it != "null" }
            )
        }
    }
}

// ---------------- Offline-First Ready Dashboard Metrics ----------------

data class ReadyAreaMetric(
    val key: String,
    val label: String,
    val score: Double?, // 0.0..1.0 or null for n/a
    val detail: String,
    val route: String
)

data class ReadyAlertItem(
    val type: String, // "expired", "expiring", "low", "overdue", "med"
    val severity: String, // "red", "yellow", or "info" for the Hub's notes
    val title: String,
    val subtitle: String,
    val route: String,
    /** For alerts that can be marked as read: what to remember. */
    val readKey: String = "",
    val read: Boolean = false
)

data class ReadyDashboardMetrics(
    val overallScore: Double, // 0.0..1.0
    val targetDays: Int,
    val peopleCount: Int,
    val petsCount: Int,
    val waterHaveL: Double,
    val waterNeedL: Double,
    val waterDaysCovered: Double,
    val foodHaveKcal: Double,
    val foodPerDayKcal: Double,
    val foodDaysCovered: Double,
    val powerReadyCount: Int,
    val powerTotalCount: Int,
    val cashHave: Double,
    val cashTarget: Double,
    val currency: String,
    val areas: List<ReadyAreaMetric>,
    val alerts: List<ReadyAlertItem>,
    /** The Batteries area score (battery types and power stations), as on the Hub. */
    val powerScore: Double? = null,
    /** Battery shortfalls for the target days, e.g. "4×AA, 2×CR123A short"; "All covered" when none. */
    val batteryShortText: String = "",
    /** Everything still missing for the household's goal, as on the Hub. */
    val shortfalls: List<com.example.data.repository.ReadyNeeds.Shortfall> = emptyList()
) {
    val overallPercent: Int get() = (overallScore * 100.0).toInt().coerceIn(0, 100)

    companion object {
        /** Stand-in for screens that need figures before the plan has loaded; the dashboard waits instead. */
        val EMPTY = ReadyDashboardMetrics(
            overallScore = 0.0, targetDays = 14, peopleCount = 1, petsCount = 0,
            waterHaveL = 0.0, waterNeedL = 0.0, waterDaysCovered = 0.0,
            foodHaveKcal = 0.0, foodPerDayKcal = 0.0, foodDaysCovered = 0.0,
            powerReadyCount = 0, powerTotalCount = 0, cashHave = 0.0, cashTarget = 0.0,
            currency = "USD", areas = emptyList(), alerts = emptyList()
        )
    }
}


private fun JSONObject.numOr(key: String, default: Double): Double =
    if (!has(key) || isNull(key)) default else optDouble(key, default).let { if (it.isNaN()) default else it }
