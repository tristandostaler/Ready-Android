package com.example.data.repository

import com.example.data.model.ReadyCollections
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which fields of a record point at other records, as in the Hub's `server/schema.mjs`. A record gets another id when the Hub creates it, or when it comes from
 * another phone; everything that points at it then has to follow.
 */
object RecordLinks {
    private const val ITEM = "item_id"
    private const val ITEM_IN = "item_collection"
    private const val CARD = "card_contacts"

    /** Collection → field → where it points. */
    private val ONE: Map<String, Map<String, String>> = mapOf(
        ReadyCollections.LISTS to mapOf("scenario_id" to ReadyCollections.SCENARIOS),
        ReadyCollections.LIST_ITEMS to mapOf("list_id" to ReadyCollections.LISTS),
        ReadyCollections.SCENARIO_STEPS to mapOf("scenario_id" to ReadyCollections.SCENARIOS),
        ReadyCollections.CRISIS_LOG to mapOf("scenario_id" to ReadyCollections.SCENARIOS),
        ReadyCollections.MEDICATIONS to mapOf("member_id" to ReadyCollections.MEMBERS),
        ReadyCollections.POWER_STATIONS to mapOf("inventory_id" to ReadyCollections.INVENTORY),
        ReadyCollections.POWER_DEVICES to mapOf("inventory_id" to ReadyCollections.INVENTORY),
        ReadyCollections.GENERATORS to mapOf("inventory_id" to ReadyCollections.INVENTORY),
        ReadyCollections.EQUIPMENT_DOCS to mapOf("manual_id" to ReadyCollections.MANUALS),
        ReadyCollections.MEETING_POINTS to mapOf("waypoint_id" to ReadyCollections.WAYPOINTS)
    )
    /** These say themselves which collection they point into. */
    private val ANY = setOf(ReadyCollections.MANUALS, ReadyCollections.EQUIPMENT_DOCS)
    private val EQUIPMENT = listOf(ReadyCollections.INVENTORY, ReadyCollections.POWER_STATIONS, ReadyCollections.GENERATORS, ReadyCollections.POWER_DEVICES, ReadyCollections.VEHICLES)

    /** Plan settings that point at records. */
    val SETTINGS = mapOf(
        "go_primary_point" to ReadyCollections.MEETING_POINTS, "go_backup_point" to ReadyCollections.MEETING_POINTS,
        "radio_primary_channel" to ReadyCollections.RADIO_CHANNELS, "radio_backup_channel" to ReadyCollections.RADIO_CHANNELS,
        "card_contacts_all" to ReadyCollections.CONTACTS
    )

    /** Collections in an order in which nothing points at what comes after it. */
    val ORDER = listOf(
        ReadyCollections.SCENARIOS, ReadyCollections.SCENARIO_STEPS, ReadyCollections.LISTS, ReadyCollections.LIST_ITEMS, ReadyCollections.CONTACTS, ReadyCollections.MEMBERS,
        ReadyCollections.MEDICATIONS, ReadyCollections.INVENTORY, ReadyCollections.POWER_STATIONS, ReadyCollections.GENERATORS, ReadyCollections.POWER_DEVICES, ReadyCollections.VEHICLES,
        ReadyCollections.WAYPOINTS, ReadyCollections.MEETING_POINTS, ReadyCollections.MANUALS, ReadyCollections.EQUIPMENT_DOCS
    ).let { first -> first + ReadyCollections.ALL_SYNCED.filter { it !in first } }

    /** The fields of [collection] that hold links. */
    fun fields(collection: String): List<String> =
        ONE[collection].orEmpty().keys.toList() + (if (collection in ANY) listOf(ITEM_IN, ITEM) else emptyList()) + (if (collection == ReadyCollections.MEMBERS) listOf(CARD) else emptyList())

    /** Collections with links to [parent]. */
    fun children(parent: String): List<String> =
        (ONE.filterValues { parent in it.values }.keys + (if (parent in EQUIPMENT) ANY else emptySet()) + (if (parent == ReadyCollections.CONTACTS) setOf(ReadyCollections.MEMBERS) else emptySet())).toList()

    /** What the record points at. */
    fun of(collection: String, o: JSONObject): List<Pair<String, Long>> = buildList { map(collection, JSONObject(o.toString())) { parent, id -> add(parent to id); id } }

    /** The ids in a value that is a number, a list, or a list written as text. */
    fun ids(v: Any?): List<Long> = when (v) {
        is Number -> listOf(v.toLong())
        is JSONArray -> (0 until v.length()).mapNotNull { (v.opt(it) as? Number)?.toLong() ?: v.optString(it).toLongOrNull() }
        is String -> v.toLongOrNull()?.let(::listOf) ?: runCatching { ids(JSONArray(v)) }.getOrDefault(emptyList())
        else -> emptyList()
    }

    /** Gives every link in [o] the id that [to] says; null takes the link away. Whether anything changed. */
    fun map(collection: String, o: JSONObject, to: (parent: String, id: Long) -> Long?): Boolean {
        var changed = false
        ONE[collection]?.forEach { (field, parent) -> if (one(o, field, parent, to)) changed = true }
        if (collection in ANY) o.optString(ITEM_IN).takeIf { it in EQUIPMENT }?.let { parent ->
            if (one(o, ITEM, parent, to)) { changed = true; if (o.isNull(ITEM)) o.put(ITEM_IN, JSONObject.NULL) }
        }
        if (collection == ReadyCollections.MEMBERS && many(o, CARD, ReadyCollections.CONTACTS, to)) changed = true
        return changed
    }

    fun mapSettings(o: JSONObject, to: (parent: String, id: Long) -> Long?): Boolean =
        SETTINGS.map { (field, parent) -> if (field == "card_contacts_all") many(o, field, parent, to) else one(o, field, parent, to) }.any { it }

    private fun one(o: JSONObject, field: String, parent: String, to: (String, Long) -> Long?): Boolean {
        val id = o.optLong(field, 0L).takeIf { it != 0L } ?: return false
        val new = to(parent, id)
        if (new == id) return false
        o.put(field, new ?: JSONObject.NULL)
        return true
    }

    private fun many(o: JSONObject, field: String, parent: String, to: (String, Long) -> Long?): Boolean {
        val old = ids(o.opt(field).takeIf { it !is Number })
        if (old.isEmpty()) return false
        val new = old.mapNotNull { to(parent, it) }
        if (new == old) return false
        o.put(field, JSONArray(new).let { if (o.opt(field) is String) it.toString() else it })
        return true
    }
}
