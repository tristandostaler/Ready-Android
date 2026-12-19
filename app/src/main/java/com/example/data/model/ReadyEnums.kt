package com.example.data.model

/**
 * Allowed values of the Hub's enum fields. The Hub rejects a whole record when one
 * of these fields holds anything else, so every write maps older Android values first.
 */
object ReadyEnums {
    private fun pick(value: String, builtin: List<String>, legacy: Map<String, String>, fallback: String, group: String? = null): String {
        // The household may have edited this dropdown on the Hub: validate against its values.
        val allowed = group?.let { ReadyChoices.current.values(it) }?.takeIf { it.isNotEmpty() } ?: builtin
        val v = value.trim()
        if (v in allowed) return v
        legacy[v.lowercase()]?.takeIf { it in allowed }?.let { return it }
        return allowed.firstOrNull { it.equals(v, ignoreCase = true) } ?: fallback
    }

    val SCENARIO_CATEGORIES = listOf("natural", "infrastructure", "health", "economic", "security", "personal")
    fun scenarioCategory(v: String) = pick(v, SCENARIO_CATEGORIES,
        mapOf("weather" to "natural", "civil" to "security", "other" to "personal"), ReadyChoices.current.values("scenario_category").firstOrNull() ?: "natural", "scenario_category")

    val SCENARIO_STRATEGIES = listOf("shelter-in-place", "evacuate", "either")
    fun scenarioStrategy(v: String) = pick(v, SCENARIO_STRATEGIES,
        mapOf("bug_in" to "shelter-in-place", "bug-in" to "shelter-in-place", "bug_out" to "evacuate", "bug-out" to "evacuate"), "either")

    val CONTACT_ROLES = listOf("family", "out-of-area", "neighbor", "friend", "medical", "utility", "emergency-service", "work", "school", "other")
    fun contactRole(v: String) = pick(v, CONTACT_ROLES,
        mapOf("emergency" to "emergency-service", "relay" to "out-of-area", "out_of_area" to "out-of-area"), ReadyChoices.current.values("contact_role").let { v -> v.firstOrNull { it == "other" } ?: v.lastOrNull() } ?: "other", "contact_role")

    val MEETING_KINDS = listOf("home", "neighborhood", "town", "out-of-area", "evacuation-destination")
    fun meetingKind(v: String) = pick(v, MEETING_KINDS,
        mapOf("city" to "town", "out_of_area" to "out-of-area", "shelter" to "evacuation-destination"), ReadyChoices.current.values("meeting_point_kind").let { v -> v.firstOrNull { it == "neighborhood" } ?: v.firstOrNull() } ?: "neighborhood", "meeting_point_kind")

    val DOCUMENT_CATEGORIES = listOf("Identity", "Financial", "Medical", "Property & Insurance", "Legal", "Contacts", "Maps & Routes", "Reference & Manuals", "Family & Pets")
    fun documentCategory(v: String) = pick(v, DOCUMENT_CATEGORIES,
        mapOf("insurance" to "Property & Insurance", "property" to "Property & Insurance", "other" to "Reference & Manuals"), ReadyChoices.current.values("document_category").firstOrNull() ?: "Identity", "document_category")
}
