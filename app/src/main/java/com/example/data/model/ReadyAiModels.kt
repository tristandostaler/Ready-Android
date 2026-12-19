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
    val error: String? = null
)

data class AiConflictMergeProposal(
    val conflictId: Long,
    val mergedJson: String,
    val deleteRecord: Boolean = false,
    val explanation: String = ""
)

// ---------------- Additional Ready Domain Models ----------------

data class ReadySkill(
    val id: Long,
    val name: String,
    val category: String,
    val level: String, // "none", "learning", "confident", "can_teach"
    val lastPracticed: String?,
    val notes: String,
    val isDirty: Boolean = false
) {
    val levelScore: Float
        get() = when (level.lowercase()) {
            "can_teach" -> 1.0f
            "confident" -> 0.85f
            "learning" -> 0.45f
            else -> 0.1f
        }

    val levelLabel: String
        get() = when (level.lowercase()) {
            "can_teach" -> "Can teach"
            "confident" -> "Confident"
            "learning" -> "Learning"
            else -> "Not started"
        }

    companion object {
        fun fromEntity(e: ReadyRecordEntity): ReadySkill {
            val j = JSONObject(e.payloadJson)
            return ReadySkill(
                id = e.recordId,
                name = j.optString("name", "Skill"),
                category = j.optString("category", "General"),
                level = j.optString("level", "learning"),
                lastPracticed = j.optString("last_practiced", "").ifBlank { null },
                notes = j.optString("notes", ""),
                isDirty = e.isDirty
            )
        }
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
    val isDirty: Boolean = false
) {
    val totalCellsNeeded: Int get() = (cellsPerDevice * deviceCount).coerceAtLeast(0)

    companion object {
        fun fromEntity(e: ReadyRecordEntity): ReadyPowerDevice {
            val j = JSONObject(e.payloadJson)
            return ReadyPowerDevice(
                id = e.recordId,
                name = j.optString("name", "Device"),
                batteryType = j.optString("battery_type", "AA"),
                cellsPerDevice = j.optInt("cells", j.optInt("battery_count", 2)).coerceAtLeast(0),
                deviceCount = j.optInt("qty", 1).coerceAtLeast(1),
                watts = if (j.has("watts") && !j.isNull("watts")) j.optDouble("watts") else null,
                notes = j.optString("notes", ""),
                isDirty = e.isDirty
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
    val isDirty: Boolean = false
) {
    companion object {
        fun fromEntity(e: ReadyRecordEntity): ReadyPowerStation {
            val j = JSONObject(e.payloadJson)
            return ReadyPowerStation(
                id = e.recordId,
                name = j.optString("name", "Power Station"),
                capacityWh = j.optDouble("capacity_wh", 500.0).coerceAtLeast(0.0),
                maxWatts = j.optDouble("max_watts", 600.0).coerceAtLeast(0.0),
                chargePct = j.optInt("charge_pct", 80).coerceIn(0, 100),
                solarWatts = j.optDouble("solar_watts", 0.0).coerceAtLeast(0.0),
                location = j.optString("location", ""),
                isDirty = e.isDirty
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
    val severity: String, // "red", "yellow"
    val title: String,
    val subtitle: String,
    val route: String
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
    val alerts: List<ReadyAlertItem>
) {
    val overallPercent: Int get() = (overallScore * 100.0).toInt().coerceIn(0, 100)
}
