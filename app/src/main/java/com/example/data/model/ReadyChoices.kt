package com.example.data.model

import org.json.JSONObject

/**
 * Household-editable dropdown values ("choices" setting) and defaults for new records ("field_defaults"),
 * mirrored from the Hub's server/choices.mjs. Read from the synced settings so forms, validation and the
 * readiness math use the household's own values.
 */
data class ChoiceGroup(
    val key: String,
    val label: String,
    val desc: String,
    val values: List<String>,
    val builtin: List<String>,
    val icons: Map<String, String>? = null,
    val counts: Map<String, String>? = null,
    val customized: Boolean = false
)

data class ReadyChoices(
    val groups: Map<String, ChoiceGroup>,
    val fieldDefaults: Map<String, Any?> = emptyMap()
) {
    fun values(group: String): List<String> = groups[group]?.values ?: BUILTIN[group].orEmpty()

    /** What a supply category counts toward: water, food, fuel, batteries or null. */
    fun countsAs(category: String): String? {
        val counts = groups["inventory_category"]?.counts ?: BUILTIN_COUNTS
        return counts[category] ?: counts.entries.firstOrNull { it.key.equals(category, ignoreCase = true) }?.value
    }

    /** The household's category that counts as [counts]: "Water" may have another name. */
    fun categoryFor(counts: String): String? =
        (groups["inventory_category"]?.counts ?: BUILTIN_COUNTS).entries.firstOrNull { it.value == counts }?.key

    fun icon(group: String, value: String): String? = groups[group]?.icons?.get(value)

    /** Default for collection.field, if the household set one. */
    fun default(collection: String, field: String): Any? = fieldDefaults["$collection.$field"]

    companion object {
        val COUNTS = listOf("water", "food", "fuel", "batteries")

        val BUILTIN: Map<String, List<String>> = mapOf(
            "inventory_category" to ReadyCollections.DEFAULT_INVENTORY_CATEGORIES,
            "battery_type" to listOf("AA", "AAA", "C", "D", "9V", "CR123A", "CR2032", "18650", "USB power bank", "Other"),
            "document_category" to listOf("Identity", "Financial", "Medical", "Property & Insurance", "Legal", "Contacts", "Maps & Routes", "Reference & Manuals", "Family & Pets"),
            "scenario_category" to listOf("natural", "infrastructure", "health", "economic", "security", "personal"),
            "contact_role" to listOf("family", "out-of-area", "neighbor", "friend", "medical", "utility", "emergency-service", "work", "school", "other"),
            "meeting_point_kind" to listOf("home", "neighborhood", "town", "out-of-area", "evacuation-destination")
        )

        val LABELS: Map<String, Pair<String, String>> = linkedMapOf(
            "inventory_category" to ("Supply categories" to "Categories on the Supplies page. \"Counts as\" decides which readiness totals a category feeds."),
            "battery_type" to ("Battery types" to "Used by supplies and battery-powered devices to match stock against need."),
            "document_category" to ("Document categories" to "Groups on the Documents page and in the print binder."),
            "scenario_category" to ("Scenario categories" to "Kinds of emergency on the Scenarios page."),
            "contact_role" to ("Contact roles" to "Roles on the Comms & contacts page."),
            "meeting_point_kind" to ("Meeting point kinds" to "Kinds of rally point and destination.")
        )

        private val BUILTIN_ICONS: Map<String, Map<String, String>> = mapOf(
            "inventory_category" to mapOf(
                "Water" to "💧", "Food" to "🥫", "Medical" to "🩹", "Hygiene & Sanitation" to "🧼", "Batteries" to "🔋", "Power & Lighting" to "🔦",
                "Fuel" to "⛽", "Cooking" to "🔥", "Shelter & Warmth" to "⛺", "Tools" to "🛠️", "Communication" to "📻", "Security" to "🛡️",
                "Clothing" to "🧥", "Pets" to "🐾", "Baby" to "🍼", "Documents & Money" to "💵", "Barter" to "🤝", "Other" to "📦"
            ),
            "document_category" to mapOf(
                "Identity" to "🪪", "Financial" to "🏦", "Medical" to "⚕️", "Property & Insurance" to "🏠", "Legal" to "⚖️",
                "Contacts" to "📇", "Maps & Routes" to "🗺️", "Reference & Manuals" to "📘", "Family & Pets" to "👪"
            )
        )
        val BUILTIN_COUNTS = mapOf("Water" to "water", "Food" to "food", "Baby" to "food", "Fuel" to "fuel", "Batteries" to "batteries")

        /** Fields that can carry a household default, with a short label (collection.field). */
        val DEFAULTABLE: List<Triple<String, String, String>> = listOf(
            Triple("inventory", "category", "Supplies · category"),
            Triple("inventory", "unit", "Supplies · unit"),
            Triple("inventory", "location", "Supplies · storage location"),
            Triple("inventory", "battery_type", "Supplies · battery type"),
            Triple("documents", "category", "Documents · category"),
            Triple("documents", "location", "Documents · where it is kept"),
            Triple("contacts", "role", "Contacts · role"),
            Triple("meeting_points", "kind", "Meeting points · kind"),
            Triple("scenarios", "category", "Scenarios · category"),
            Triple("inventory", "priority", "Supplies · priority"),
            Triple("documents", "priority", "Documents · priority"),
            Triple("tasks", "category", "Tasks · category")
        )

        val PRIORITIES = listOf("critical", "high", "normal", "low")

        /** Which choice group drives a defaultable field's values, if any. */
        fun groupFor(collection: String, field: String): String? = when ("$collection.$field") {
            "inventory.category" -> "inventory_category"
            "inventory.battery_type" -> "battery_type"
            "documents.category" -> "document_category"
            "contacts.role" -> "contact_role"
            "meeting_points.kind" -> "meeting_point_kind"
            "scenarios.category" -> "scenario_category"
            else -> null
        }

        val DEFAULT = fromSettings(JSONObject())

        /** The values in effect right now (updated whenever settings sync). Read by validation helpers. */
        @Volatile
        var current: ReadyChoices = DEFAULT

        fun fromSettings(settings: JSONObject): ReadyChoices {
            val stored = settings.optJSONObject("choices") ?: JSONObject()
            val groups = LABELS.map { (key, label) ->
                val own = stored.optJSONObject(key) ?: JSONObject()
                val ownValues = own.optJSONArray("values")?.let { a -> (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } } }
                val builtin = BUILTIN[key].orEmpty()
                val values = if (!ownValues.isNullOrEmpty()) ownValues else builtin
                val icons = if (key in BUILTIN_ICONS) {
                    BUILTIN_ICONS[key].orEmpty() + jsonMap(own.optJSONObject("icons"))
                } else null
                val counts = if (key == "inventory_category") {
                    own.optJSONObject("counts")?.let { jsonMap(it) } ?: BUILTIN_COUNTS
                } else null
                key to ChoiceGroup(key, label.first, label.second, values, builtin, icons, counts, customized = !ownValues.isNullOrEmpty())
            }.toMap()
            val defaults = mutableMapOf<String, Any?>()
            settings.optJSONObject("field_defaults")?.let { d ->
                d.keys().forEach { k -> defaults[k] = d.opt(k)?.takeIf { it != JSONObject.NULL } }
            }
            return ReadyChoices(groups, defaults)
        }

        private fun jsonMap(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val out = mutableMapOf<String, String>()
            o.keys().forEach { k -> o.optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it } }
            return out
        }
    }
}
