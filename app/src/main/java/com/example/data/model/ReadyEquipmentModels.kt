package com.example.data.model

import org.json.JSONArray
import org.json.JSONObject

/** Collections a manual or receipt can belong to (Hub EQUIPMENT_COLLECTIONS). */
val EQUIPMENT_COLLECTIONS = listOf("inventory", "power_stations", "generators", "power_devices", "vehicles")

private fun JSONObject.s(key: String): String = if (has(key) && !isNull(key)) optString(key, "") else ""
private fun JSONObject.sOrNull(key: String): String? = s(key).ifBlank { null }
private fun JSONObject.lOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key, -1L).takeIf { it > 0L } else null
/** A link to a record, which has a negative number until the Hub has it. */
private fun JSONObject.linkOrNull(key: String): Long? =
    if (has(key) && !isNull(key)) optLong(key, 0L).takeIf { it != 0L } else null
private fun JSONObject.dOrNull(key: String): Double? =
    if (has(key) && !isNull(key)) optDouble(key).takeIf { !it.isNaN() } else null

/**
 * The file of a manual or receipt that came from another phone and is not on the Hub: a negative number, like that of a photo not sent yet. A field of its own,
 * because `file_id` belongs to the Hub, whose answer would erase it.
 */
const val PHONE_FILE_ID = "phone_file_id"

data class ManualTocEntry(val title: String, val page: Int, val level: Int)

data class ReadyManual(
    val id: Long,
    val name: String,
    val brand: String,
    val model: String,
    val itemCollection: String?,
    val itemId: Long?,
    val sourceUrl: String,
    val summary: String,
    val toc: List<ManualTocEntry>,
    val notes: String,
    val fileId: Long?,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyManual {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            val tocRaw = j.opt("toc")
            val tocArr = when (tocRaw) {
                is JSONArray -> tocRaw
                is String -> runCatching { JSONArray(tocRaw) }.getOrNull()
                else -> null
            }
            val toc = tocArr?.let { arr ->
                (0 until arr.length()).mapNotNull { i ->
                    arr.optJSONObject(i)?.let {
                        ManualTocEntry(it.optString("title"), it.optInt("page", 1), it.optInt("level", 1).coerceIn(1, 3))
                    }
                }
            }.orEmpty()
            return ReadyManual(
                id = rec.recordId,
                name = j.s("name").ifBlank { "Manual" },
                brand = j.s("brand"),
                model = j.s("model"),
                itemCollection = j.sOrNull("item_collection"),
                itemId = j.linkOrNull("item_id"),
                sourceUrl = j.s("source_url"),
                summary = j.s("summary"),
                toc = toc,
                notes = j.s("notes"),
                fileId = j.lOrNull("file_id") ?: j.lOrNull(PHONE_FILE_ID),
                isDirty = rec.isDirty
            )
        }
    }
}

data class ReadyEquipmentDoc(
    val id: Long,
    val name: String,
    val kind: String,
    val itemCollection: String?,
    val itemId: Long?,
    val manualId: Long?,
    val purchaseDate: String?,
    val store: String,
    val price: Double?,
    val orderNumber: String,
    val serialNumber: String,
    val warrantyProvider: String,
    val warrantyUntil: String?,
    val coverage: String,
    val claimContact: String,
    val details: String,
    val notes: String,
    val fileId: Long?,
    val isDirty: Boolean
) {
    fun warrantyDaysLeft(): Long? = ReadyDateUtil.daysUntilIsoDate(warrantyUntil)

    /** Same wording and thresholds as the web badge. */
    fun warrantyLabel(): String? {
        val until = warrantyUntil ?: return null
        val days = warrantyDaysLeft() ?: return null
        return when {
            days < 0 -> "Warranty ended $until"
            days <= 30 -> "Warranty ends in $days d"
            else -> "Under warranty until $until"
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name.trim())
        put("kind", if (kind in KINDS) kind else "Receipt")
        put("item_collection", itemCollection?.takeIf { it in EQUIPMENT_COLLECTIONS } ?: JSONObject.NULL)
        put("item_id", itemId ?: JSONObject.NULL)
        put("manual_id", manualId ?: JSONObject.NULL)
        put("purchase_date", purchaseDate?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("store", store.trim())
        put("price", price ?: JSONObject.NULL)
        put("order_number", orderNumber.trim())
        put("serial_number", serialNumber.trim())
        put("warranty_provider", warrantyProvider.trim())
        put("warranty_until", warrantyUntil?.takeIf { it.isNotBlank() } ?: JSONObject.NULL)
        put("coverage", coverage.trim())
        put("claim_contact", claimContact.trim())
        put("details", details.trim())
        put("notes", notes.trim())
    }

    companion object {
        val KINDS = listOf("Receipt", "Warranty", "Extended warranty", "Registration", "Other")

        fun empty(): ReadyEquipmentDoc = ReadyEquipmentDoc(
            0L, "", "Receipt", null, null, null, null, "", null, "", "", "", null, "", "", "", "", null, false
        )

        fun fromRecord(rec: ReadyRecordEntity): ReadyEquipmentDoc {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            return ReadyEquipmentDoc(
                id = rec.recordId,
                name = j.s("name").ifBlank { "Document" },
                kind = j.s("kind").ifBlank { "Receipt" },
                itemCollection = j.sOrNull("item_collection"),
                itemId = j.linkOrNull("item_id"),
                manualId = j.linkOrNull("manual_id"),
                purchaseDate = j.sOrNull("purchase_date"),
                store = j.s("store"),
                price = j.dOrNull("price"),
                orderNumber = j.s("order_number"),
                serialNumber = j.s("serial_number"),
                warrantyProvider = j.s("warranty_provider"),
                warrantyUntil = j.sOrNull("warranty_until"),
                coverage = j.s("coverage"),
                claimContact = j.s("claim_contact"),
                details = j.s("details"),
                notes = j.s("notes"),
                fileId = j.lOrNull("file_id") ?: j.lOrNull(PHONE_FILE_ID),
                isDirty = rec.isDirty
            )
        }
    }
}

/** A household template (Hub `custom_templates`): replaces, hides or adds to the built-in ones. */
data class ReadyCustomTemplate(
    val id: Long,
    val type: String,
    val baseKey: String?,
    val name: String,
    val icon: String,
    val description: String,
    val hidden: Boolean,
    val data: JSONObject?,
    val isDirty: Boolean
) {
    companion object {
        fun fromRecord(rec: ReadyRecordEntity): ReadyCustomTemplate {
            val j = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
            val raw = j.opt("data")
            val data = when (raw) {
                is JSONObject -> raw
                is String -> runCatching { JSONObject(raw) }.getOrNull()
                else -> null
            }
            return ReadyCustomTemplate(
                id = rec.recordId,
                type = j.s("type").ifBlank { "list" },
                baseKey = j.sOrNull("base_key"),
                name = j.s("name").ifBlank { "Template" },
                icon = j.s("icon").ifBlank { "📋" },
                description = j.s("description"),
                hidden = j.optBoolean("hidden", false) || j.optInt("hidden", 0) == 1,
                data = data,
                isDirty = rec.isDirty
            )
        }
    }
}

/** One equipment group on the Manuals page: the item plus its manuals and receipts. */
data class EquipmentGroup(
    val key: String,
    val title: String,
    val subtitle: String,
    val manuals: List<ReadyManual>,
    val docs: List<ReadyEquipmentDoc>
) {
    /** Badge of the doc with the latest warranty date, as on the web. */
    val bestWarranty: ReadyEquipmentDoc? get() = docs.filter { it.warrantyUntil != null }.maxByOrNull { it.warrantyUntil!! }
}
