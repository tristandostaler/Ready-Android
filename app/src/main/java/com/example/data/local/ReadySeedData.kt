package com.example.data.local

import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyRecordEntity
import org.json.JSONObject
import java.util.concurrent.TimeUnit

object ReadySeedData {
    private fun isoDaysFromNow(days: Long): String =
        ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(days))

    private fun rec(collection: String, id: Long, obj: JSONObject): ReadyRecordEntity {
        obj.put("id", id)
        return ReadyRecordEntity(
            collection = collection,
            recordId = id,
            payloadJson = obj.toString(),
            isDirty = false,
            isDeleted = false
        )
    }

    /**
     * Local offline starter records matching shtf-planner's exact JSON schema.
     * Replaced cleanly by GET /api/bootstrap once the user connects their Ready server.
     */
    fun starterRecords(): List<ReadyRecordEntity> = buildList {
        // Supplies (inventory)
        add(rec(ReadyCollections.INVENTORY, 1, JSONObject().apply {
            put("name", "Potable Water Jugs (5-Gal)")
            put("category", "Water")
            put("qty", 4)
            put("unit", "jugs")
            put("target_qty", 6)
            put("volume_l", 18.9)
            put("location", "Garage Rack A")
            put("expiry_date", isoDaysFromNow(120))
            put("priority", "critical")
            put("notes", "Rotate every 6 months; treated with unscented bleach")
        }))
        add(rec(ReadyCollections.INVENTORY, 2, JSONObject().apply {
            put("name", "Sawyer Squeeze Water Filter")
            put("category", "Water")
            put("qty", 2)
            put("unit", "pcs")
            put("target_qty", 2)
            put("location", "Bug-Out Bag")
            put("priority", "critical")
            put("notes", "0.1 micron hollow fiber; include backflush syringe")
        }))
        add(rec(ReadyCollections.INVENTORY, 3, JSONObject().apply {
            put("name", "Freeze-Dried Meal Pouches")
            put("category", "Food")
            put("qty", 18)
            put("unit", "pouches")
            put("target_qty", 24)
            put("calories_per_unit", 650)
            put("location", "Pantry Shelf B")
            put("expiry_date", isoDaysFromNow(365 * 8L))
            put("priority", "high")
            put("notes", "Assorted entrees")
        }))
        add(rec(ReadyCollections.INVENTORY, 4, JSONObject().apply {
            put("name", "Canned Black Beans & Chili")
            put("category", "Food")
            put("qty", 14)
            put("unit", "cans")
            put("target_qty", 16)
            put("calories_per_unit", 420)
            put("location", "Pantry Shelf A")
            put("expiry_date", isoDaysFromNow(28))
            put("priority", "normal")
            put("notes", "FIFO rotation due soon")
        }))
        add(rec(ReadyCollections.INVENTORY, 5, JSONObject().apply {
            put("name", "Emergency Calorie Bars (3600 kcal)")
            put("category", "Food")
            put("qty", 3)
            put("unit", "pack")
            put("target_qty", 4)
            put("calories_per_unit", 3600)
            put("location", "Vehicle Kit")
            put("expiry_date", isoDaysFromNow(-6))
            put("priority", "high")
            put("notes", "Past printed date—replace on next supply run")
        }))
        add(rec(ReadyCollections.INVENTORY, 6, JSONObject().apply {
            put("name", "CAT Gen-7 Tourniquets")
            put("category", "Medical")
            put("qty", 2)
            put("unit", "pcs")
            put("target_qty", 2)
            put("location", "IFAK Trauma Pouch")
            put("priority", "critical")
            put("notes", "Pre-staged out of wrapper")
        }))
        add(rec(ReadyCollections.INVENTORY, 7, JSONObject().apply {
            put("name", "AA Lithium Batteries")
            put("category", "Batteries")
            put("qty", 16)
            put("unit", "pcs")
            put("target_qty", 24)
            put("battery_type", "AA")
            put("location", "Utility Drawer")
            put("expiry_date", isoDaysFromNow(365 * 5L))
            put("priority", "high")
            put("notes", "Cold-weather rated for headlamps & NOAA radio")
        }))
        add(rec(ReadyCollections.INVENTORY, 8, JSONObject().apply {
            put("name", "Hand-Crank NOAA / AM-FM Radio")
            put("category", "Communication")
            put("qty", 1)
            put("unit", "pcs")
            put("target_qty", 1)
            put("location", "Bug-Out Bag")
            put("priority", "critical")
            put("notes", "Tested quarterly")
        }))

        // Lists & Kits
        add(rec(ReadyCollections.LISTS, 1, JSONObject().apply {
            put("name", "72-Hour Bug-Out Bag")
            put("kind", "kit")
            put("icon", "🎒")
            put("description", "Grab-and-go pack for rapid evacuation on foot or by vehicle.")
            put("location", "Front Hall Closet")
        }))
        add(rec(ReadyCollections.LISTS, 2, JSONObject().apply {
            put("name", "Home Shelter-in-Place (14-Day)")
            put("kind", "checklist")
            put("icon", "🏠")
            put("description", "Core provisions to stay self-reliant during prolonged grid outages.")
            put("location", "Home")
        }))
        add(rec(ReadyCollections.LISTS, 3, JSONObject().apply {
            put("name", "Trauma & IFAK Pouch")
            put("kind", "kit")
            put("icon", "🩺")
            put("description", "Bleeding control and emergency field trauma supplies.")
            put("location", "Go-Bag Outer Pocket")
        }))

        // List Items
        val starterItems = listOf(
            Triple(1L, "Water (3L) + Hollow-Fiber Filter", Pair("critical", true)),
            Triple(1L, "72-Hour No-Cook Rations (6,000 kcal)", Pair("critical", true)),
            Triple(1L, "Ripstop Tarp + Mylar Thermal Blanket", Pair("critical", true)),
            Triple(1L, "3 Fire Ignition Methods (Lighter, Matches, Ferro)", Pair("critical", true)),
            Triple(1L, "Personal Prescriptions (7-Day Supply)", Pair("critical", false)),
            Triple(1L, "Headlamp + Spare Lithium Batteries", Pair("high", true)),
            Triple(1L, "Copies of IDs & $200 Small Bills", Pair("critical", false)),
            Triple(1L, "Waterproof Paper Maps & Compass", Pair("normal", false)),
            Triple(2L, "14-Day Potable Water Reserve", Pair("critical", false)),
            Triple(2L, "Gas & Water Main Shutoff Wrench", Pair("critical", true)),
            Triple(2L, "Battery Carbon Monoxide Detectors", Pair("critical", true)),
            Triple(2L, "Twin-Bucket Emergency Sanitation Kit", Pair("high", true)),
            Triple(3L, "CAT Gen-7 Tourniquet", Pair("critical", true)),
            Triple(3L, "Hemostatic Z-Fold Gauze", Pair("critical", true)),
            Triple(3L, "Twin-Pack Vented Chest Seals", Pair("critical", false)),
            Triple(3L, "Trauma Shears & Nitrile Gloves", Pair("high", true))
        )
        starterItems.forEachIndexed { idx, (listId, name, prioChecked) ->
            add(rec(ReadyCollections.LIST_ITEMS, (idx + 1).toLong(), JSONObject().apply {
                put("list_id", listId)
                put("name", name)
                put("qty", 1)
                put("unit", "pcs")
                put("checked", prioChecked.second)
                put("priority", prioChecked.first)
                put("notes", "")
            }))
        }

        // Scenarios
        add(rec(ReadyCollections.SCENARIOS, 1, JSONObject().apply {
            put("name", "Extended Grid Blackout")
            put("icon", "⚡")
            put("category", "infrastructure")
            put("description", "Multi-day electrical grid failure during winter or severe storm.")
            put("likelihood", 4)
            put("impact", 4)
            put("duration_days", 7)
            put("strategy", "shelter-in-place")
            put("triggers", "Utility outage > 2 hours or sub-freezing forecast during storm.")
            put("active", false)
        }))
        add(rec(ReadyCollections.SCENARIOS, 2, JSONObject().apply {
            put("name", "Wildfire / Rapid Evacuation")
            put("icon", "🔥")
            put("category", "natural")
            put("description", "Fast-moving regional hazard requiring 15-minute vehicle departure.")
            put("likelihood", 3)
            put("impact", 5)
            put("duration_days", 3)
            put("strategy", "evacuate")
            put("triggers", "Level 2 'Set' warning, heavy smoke plume, or highway closure nearby.")
            put("active", false)
        }))

        // Scenario Steps
        val steps = listOf(
            Triple(1L, "prepare", Triple("Keep lithium power banks charged to 80%+", "high", true)),
            Triple(1L, "prepare", Triple("Tag electrical panel and water shutoff valves", "critical", true)),
            Triple(1L, "trigger", Triple("Unplug sensitive electronics against surge", "critical", false)),
            Triple(1L, "trigger", Triple("Fill bathtub bladders and pitchers before pressure drops", "critical", false)),
            Triple(1L, "during", Triple("Monitor NOAA radio every 3 hours on 3-3-3 schedule", "high", false)),
            Triple(1L, "after", Triple("Inspect freezer temperature before consuming thawed food", "normal", false)),
            Triple(2L, "prepare", Triple("Keep vehicle fuel tank above half year-round", "critical", true)),
            Triple(2L, "trigger", Triple("Back vehicle into driveway and load 5 P's", "critical", false)),
            Triple(2L, "during", Triple("Wear N95 respirators and follow secondary route if jammed", "critical", false))
        )
        steps.forEachIndexed { idx, (scenarioId, phase, detail) ->
            add(rec(ReadyCollections.SCENARIO_STEPS, (idx + 1).toLong(), JSONObject().apply {
                put("scenario_id", scenarioId)
                put("phase", phase)
                put("text", detail.first)
                put("priority", detail.second)
                put("done", detail.third)
            }))
        }

        // Tasks & Maintenance
        add(rec(ReadyCollections.TASKS, 1, JSONObject().apply {
            put("title", "Rotate stored 5-gallon water jugs")
            put("category", "Water")
            put("due_date", isoDaysFromNow(14))
            put("interval_days", 180)
            put("done", false)
            put("priority", "critical")
            put("notes", "Rinse and treat with 8 drops unscented 6% bleach per gallon")
        }))
        add(rec(ReadyCollections.TASKS, 2, JSONObject().apply {
            put("title", "Top up portable power stations to 80%")
            put("category", "Power")
            put("due_date", isoDaysFromNow(-3))
            put("interval_days", 90)
            put("done", false)
            put("priority", "high")
            put("notes", "Test solar panel cable connection")
        }))
        add(rec(ReadyCollections.TASKS, 3, JSONObject().apply {
            put("title", "Test NOAA crank radio & FRS check-in")
            put("category", "Comms")
            put("due_date", isoDaysFromNow(30))
            put("interval_days", 90)
            put("done", true)
            put("priority", "normal")
        }))

        // Household Reference Cards
        add(rec(ReadyCollections.REFERENCE_CARDS, 1, JSONObject().apply {
            put("title", "Home Main Shutoff Locations")
            put("icon", "🔧")
            put("body", "**Water Main:** Basement north wall, red gate valve.\n**Gas Meter:** Exterior west side—quarter-turn perpendicular to pipe only if you smell gas.\n**Electrical Panel:** Garage left wall, main 200A breaker at top.")
        }))

        // Comms: Contacts, Meeting Points, Radio Channels
        add(rec(ReadyCollections.CONTACTS, 1, JSONObject().apply {
            put("name", "Out-of-Area Family Relay")
            put("role", "out-of-area")
            put("relation", "Emergency Relay")
            put("phone", "555-0199")
            put("radio", "GMRS Ch. 3")
            put("is_ice", true)
            put("notes", "Primary check-in contact if local cell lines are congested")
        }))
        add(rec(ReadyCollections.MEETING_POINTS, 1, JSONObject().apply {
            put("name", "Neighborhood Elementary Field")
            put("kind", "neighborhood")
            put("address", "0.4 km East on Oak St")
            put("route", "Walk east on Oak St; avoid bridge if flooded.")
            put("distance_km", 0.4)
        }))
        add(rec(ReadyCollections.RADIO_CHANNELS, 1, JSONObject().apply {
            put("name", "FAM-CH3")
            put("mhz", 462.6125)
            put("mode", "FM")
            put("service", "GMRS")
            put("purpose", "3-3-3 family check-in channel")
        }))
        add(rec(ReadyCollections.RADIO_CHANNELS, 2, JSONObject().apply {
            put("name", "NOAA-WX1")
            put("mhz", 162.400)
            put("duplex", "off")
            put("mode", "FM")
            put("service", "NOAA")
            put("purpose", "Regional weather & emergency alerts")
        }))

        // Documents & Cash
        add(rec(ReadyCollections.DOCUMENTS, 1, JSONObject().apply {
            put("name", "Passports & Government IDs")
            put("category", "Identity")
            put("priority", "critical")
            put("printed", true)
            put("in_go_bag", true)
            put("digital_backup", true)
            put("in_safe", true)
            put("location", "Fireproof Safe")
        }))
        add(rec(ReadyCollections.DOCUMENTS, 2, JSONObject().apply {
            put("name", "Home & Auto Insurance Policies")
            put("category", "Property & Insurance")
            put("priority", "high")
            put("printed", true)
            put("in_go_bag", false)
            put("digital_backup", true)
            put("in_safe", false)
            put("location", "Office Binder")
        }))
        add(rec(ReadyCollections.CASH_STASHES, 1, JSONObject().apply {
            put("location", "Go-Bag Waterproof Pouch")
            put("amount", 200)
            put("currency", "USD")
            put("denominations", "20x$1, 12x$5, 6x$10, 3x$20")
        }))
    }
}
