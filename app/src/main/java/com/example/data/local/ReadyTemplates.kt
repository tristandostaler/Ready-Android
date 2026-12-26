package com.example.data.local

import org.json.JSONArray
import org.json.JSONObject

data class ScenarioStepTemplate(
    val phase: String, // prepare, trigger, during, after (legacy: before, when)
    val title: String,
    val detail: String = "",
    val priority: String = ""
)

data class ScenarioTemplate(
    val id: String,
    val title: String,
    val icon: String,
    val severity: String, // high, medium, low
    val summary: String,
    val steps: List<ScenarioStepTemplate>,
    val category: String = "natural",
    val likelihood: Int = 3,
    val impact: Int = 0,
    val durationDays: Int = 3,
    val strategy: String = "either",
    val triggers: String = "",
    val waterDays: Int? = null
)

data class KitItemTemplate(
    val text: String,
    val qty: Double = 1.0,
    val unit: String = "pcs",
    val category: String = "General",
    val priority: String = "normal",
    val notes: String = ""
)

data class KitTemplate(
    val id: String,
    val name: String,
    val kind: String, // kit, go_bag, checklist
    val description: String,
    val items: List<KitItemTemplate>,
    val icon: String = ""
)

/** A recurring maintenance task or drill. */
data class TaskTemplate(val title: String, val category: String, val intervalDays: Int?, val priority: String = "normal")

object ReadyTemplates {
    /** The web app's starter content, so both apps offer the same templates. */
    val SCENARIOS: List<ScenarioTemplate> get() = ReadyHubTemplates.SCENARIOS
    val KITS: List<KitTemplate> get() = ReadyHubTemplates.KITS
    val DOCUMENTS: List<List<String>> get() = ReadyHubTemplates.DOCUMENTS
    val TASKS: List<TaskTemplate> get() = ReadyHubTemplates.TASKS

    /** Earlier Android-only starter content, kept for reference. */
    val LEGACY_SCENARIOS: List<ScenarioTemplate> = listOf(
        ScenarioTemplate(
            id = "power_outage_72h",
            title = "72-Hour Power Outage",
            icon = "⚡",
            severity = "high",
            summary = "Extended grid failure affecting heating, refrigeration, water pumps, and communications.",
            steps = listOf(
                ScenarioStepTemplate("before", "Top off portable power stations & power banks", "Keep stations above 80% and test solar panels quarterly."),
                ScenarioStepTemplate("before", "Freeze water jugs in freezer", "Acts as thermal mass to keep food safe up to 48 hours."),
                ScenarioStepTemplate("when", "Check breaker panel & utility outage map", "Confirm whether the outage is local or grid-wide."),
                ScenarioStepTemplate("when", "Unplug sensitive electronics & surge loads", "Prevent damage when grid power surges back on."),
                ScenarioStepTemplate("during", "Keep fridge & freezer doors closed", "Fridge stays cold ~4h; full freezer stays frozen ~48h."),
                ScenarioStepTemplate("during", "Run generator outdoors 6+ meters from openings", "Never operate fuel generators in garages or near windows; verify CO detector."),
                ScenarioStepTemplate("during", "Switch phones to low-power mode & tune NOAA radio", "Conserve battery for check-ins on scheduled times."),
                ScenarioStepTemplate("after", "Wait 5 minutes before reconnecting major appliances", "Inspect perishable food temperatures (>4°C for 2+ hours = discard).")
            )
        ),
        ScenarioTemplate(
            id = "winter_ice_storm",
            title = "Winter Ice Storm",
            icon = "❄️",
            severity = "high",
            summary = "Severe freezing rain, downed lines, impassable roads, and sub-zero indoor temperatures.",
            steps = listOf(
                ScenarioStepTemplate("before", "Insulate exposed pipes & locate water main shutoff", "Prevent burst pipes if indoor heat drops below freezing."),
                ScenarioStepTemplate("before", "Stage indoor-safe backup heat & extra blankets", "Check CO/smoke detector batteries before the storm hits."),
                ScenarioStepTemplate("when", "Fill bathtubs & jugs with backup water", "Useful for sanitation and drinking if municipal pressure fails."),
                ScenarioStepTemplate("during", "Consolidate household into one warm interior room", "Hang heavy blankets over windows and doorways to trap heat."),
                ScenarioStepTemplate("during", "Drip faucets on exterior walls if heat is lost", "Or shut off water main and drain lowest tap to prevent bursts."),
                ScenarioStepTemplate("during", "Dress in dry moisture-wicking layers & hats indoors", "Avoid sweating; keep sleeping bags insulated off cold floors."),
                ScenarioStepTemplate("after", "Watch for hanging tree limbs & downed power lines", "Clear furnace/dryer exhaust vents outside to avoid CO buildup.")
            )
        ),
        ScenarioTemplate(
            id = "wildfire_evac",
            title = "Wildfire Evacuation",
            icon = "🔥",
            severity = "high",
            summary = "Rapid evacuation under smoke or approaching fire front with limited warning.",
            steps = listOf(
                ScenarioStepTemplate("before", "Keep vehicles above half tank & backed into driveway", "Point nose toward exit with go-bags staged by the door."),
                ScenarioStepTemplate("before", "Map two independent evacuation routes", "Verify offline maps and waypoints in case highways gridlock."),
                ScenarioStepTemplate("when", "Load go-bags, pets, medications, and critical documents", "Put N95/P100 masks and eye protection within arm's reach."),
                ScenarioStepTemplate("when", "Close all windows, vents, and interior doors", "Move flammable patio items inside if time permits safely."),
                ScenarioStepTemplate("during", "Drive with headlights on & cabin air on recirculate", "Follow official evacuation corridors; check in with out-of-area contact."),
                ScenarioStepTemplate("after", "Do not re-enter until authorities clear the zone", "Watch for hot ash pits, weakened trees, and compromised utilities.")
            )
        ),
        ScenarioTemplate(
            id = "boil_water",
            title = "Boil-Water Advisory",
            icon = "💧",
            severity = "medium",
            summary = "Loss of municipal water pressure or contamination requiring water treatment.",
            steps = listOf(
                ScenarioStepTemplate("before", "Store 4L/person/day plus backup filter & unscented bleach", "Rotate stored water every 6–12 months."),
                ScenarioStepTemplate("when", "Stop using tap water for drinking, ice, or brushing teeth", "Turn off automatic refrigerator ice makers immediately."),
                ScenarioStepTemplate("during", "Bring water to a rolling boil for 1 full minute", "3 minutes if above 2,000m elevation; cool in clean covered containers."),
                ScenarioStepTemplate("during", "Disinfect clear water if boiling isn't possible", "2 drops unscented 5–8% bleach per liter; wait 30 minutes."),
                ScenarioStepTemplate("after", "Flush household cold taps for 5 minutes once lifted", "Replace water filter cartridges and discard old ice.")
            )
        ),
        ScenarioTemplate(
            id = "flood_severe_storm",
            title = "Flood & Severe Storm",
            icon = "🌧️",
            severity = "high",
            summary = "Flash flooding, high winds, basement seepage, and contaminated floodwater.",
            steps = listOf(
                ScenarioStepTemplate("before", "Clear gutters, storm drains, and test sump pump battery", "Elevate valuables and critical documents off basement floors."),
                ScenarioStepTemplate("when", "Move vehicles to higher ground & secure outdoor gear", "Monitor local river gauges and NOAA weather alerts."),
                ScenarioStepTemplate("during", "Never walk or drive through moving floodwater", "30 cm of moving water can sweep away most passenger vehicles."),
                ScenarioStepTemplate("during", "Shut off main breaker only if panel area is dry", "Move to highest interior level if water enters the home."),
                ScenarioStepTemplate("after", "Photograph damage before cleanup & disinfect surfaces", "Assume floodwater is sewage-contaminated; wear boots and gloves.")
            )
        ),
        ScenarioTemplate(
            id = "earthquake",
            title = "Earthquake Response",
            icon = "🌍",
            severity = "high",
            summary = "Sudden ground shaking followed by aftershocks and utility hazards.",
            steps = listOf(
                ScenarioStepTemplate("before", "Strap tall furniture & keep sturdy shoes by every bed", "Stage a gas shutoff wrench near the meter."),
                ScenarioStepTemplate("when", "Drop, Cover, and Hold On until shaking stops", "Stay away from glass, exterior walls, and unsecured shelving."),
                ScenarioStepTemplate("during", "Check household for injuries & smell for gas leaks", "Shut off gas ONLY if you smell gas or hear hissing; avoid open flames."),
                ScenarioStepTemplate("during", "Expect strong aftershocks & use SMS over voice calls", "Keep phone lines clear for emergency services."),
                ScenarioStepTemplate("after", "Inspect chimney, foundation, and water/sewer lines", "Check in at designated neighborhood meeting point if home is unsafe.")
            )
        )
    )

    val LEGACY_KITS: List<KitTemplate> = listOf(
        KitTemplate(
            id = "go_bag_72h",
            name = "72-Hour Go-Bag",
            kind = "go_bag",
            description = "Grab-and-go backpack to sustain one person for 3 days during an evacuation.",
            items = listOf(
                KitItemTemplate("Drinking water (3L or pouches)", 3.0, "L", "Water"),
                KitItemTemplate("Compact water filter (Sawyer/LifeStraw)", 1.0, "pcs", "Water"),
                KitItemTemplate("High-calorie no-cook food bars (6,000 kcal)", 3.0, "days", "Food"),
                KitItemTemplate("Headlamp + spare lithium batteries", 1.0, "set", "Power & Lighting"),
                KitItemTemplate("20,000 mAh power bank + charging cables", 1.0, "set", "Power & Lighting"),
                KitItemTemplate("Compact first aid kit + personal meds (7 days)", 1.0, "kit", "Medical"),
                KitItemTemplate("Emergency bivy / mylar blanket + rain poncho", 1.0, "set", "Shelter & Warmth"),
                KitItemTemplate("Copies of IDs, insurance & small-bill cash", 1.0, "pouch", "Documents & Money"),
                KitItemTemplate("N95 masks + work gloves + whistle", 1.0, "set", "Tools"),
                KitItemTemplate("Multi-tool, lighter, duct tape & paracord", 1.0, "set", "Tools"),
                KitItemTemplate("Warm base layer, wool socks & sturdy shoes", 1.0, "set", "Clothing")
            )
        ),
        KitTemplate(
            id = "car_winter_kit",
            name = "Vehicle & Winter Emergency Kit",
            kind = "kit",
            description = "Trunk kit for breakdowns, traffic gridlock, or getting stranded in cold weather.",
            items = listOf(
                KitItemTemplate("Lithium jump starter + air compressor", 1.0, "pcs", "Tools"),
                KitItemTemplate("Folding snow shovel & traction mats", 1.0, "set", "Tools"),
                KitItemTemplate("Tow strap & reflective warning triangles", 1.0, "set", "Tools"),
                KitItemTemplate("Wool blanket / sleeping bag + hand warmers", 2.0, "pcs", "Shelter & Warmth"),
                KitItemTemplate("Bottled water (freeze-tolerant) & trail mix", 4.0, "L", "Water"),
                KitItemTemplate("High-visibility vest & LED road flares", 1.0, "set", "Security"),
                KitItemTemplate("Ice scraper, tow gloves & spare beanie", 1.0, "set", "Clothing"),
                KitItemTemplate("Paper road atlas & 12V USB car charger", 1.0, "set", "Communication"),
                KitItemTemplate("Vehicle first aid kit & seatbelt cutter/window breaker", 1.0, "kit", "Medical")
            )
        ),
        KitTemplate(
            id = "home_blackout_kit",
            name = "Home Blackout Kit",
            kind = "kit",
            description = "Dedicated bin for rapid access when grid power fails at night.",
            items = listOf(
                KitItemTemplate("LED lanterns (one per main room)", 3.0, "pcs", "Power & Lighting"),
                KitItemTemplate("NOAA hand-crank / battery weather radio", 1.0, "pcs", "Communication"),
                KitItemTemplate("AA / AAA / D spare batteries in organizer", 24.0, "pcs", "Batteries"),
                KitItemTemplate("Portable power station (charged >80%)", 1.0, "pcs", "Power & Lighting"),
                KitItemTemplate("Camp stove + spare butane/propane canisters", 1.0, "set", "Cooking"),
                KitItemTemplate("Manual can opener & disposable tableware", 1.0, "set", "Cooking"),
                KitItemTemplate("Battery-powered CO detector (spare)", 1.0, "pcs", "Security"),
                KitItemTemplate("Heavy-duty extension cords (12 AWG outdoor)", 2.0, "pcs", "Tools")
            )
        ),
        KitTemplate(
            id = "first_aid_trauma",
            name = "First Aid & Trauma Kit",
            kind = "kit",
            description = "Comprehensive household medical and bleeding-control loadout.",
            items = listOf(
                KitItemTemplate("CAT tourniquet (staged & labeled)", 1.0, "pcs", "Medical"),
                KitItemTemplate("Hemostatic gauze & Israeli pressure bandage", 2.0, "pcs", "Medical"),
                KitItemTemplate("Assorted sterile gauze pads & roller bandages", 1.0, "pack", "Medical"),
                KitItemTemplate("Nitrile gloves (non-latex) & trauma shears", 1.0, "set", "Medical"),
                KitItemTemplate("Antiseptic wipes, antibiotic ointment & burn gel", 1.0, "set", "Medical"),
                KitItemTemplate("Oral rehydration salts (electrolyte packets)", 12.0, "packs", "Medical"),
                KitItemTemplate("OTC meds: ibuprofen, acetaminophen, antihistamine, loperamide", 1.0, "set", "Medical"),
                KitItemTemplate("Digital thermometer, tweezers & medical tape", 1.0, "set", "Medical")
            )
        ),
        KitTemplate(
            id = "pet_evac_kit",
            name = "Pet Evacuation Kit",
            kind = "go_bag",
            description = "72-hour essentials for dogs or cats during a rapid evacuation.",
            items = listOf(
                KitItemTemplate("Dry/wet pet food (5 days) in waterproof bag", 5.0, "days", "Pets"),
                KitItemTemplate("Collapsible food & water bowls + extra water", 2.0, "pcs", "Pets"),
                KitItemTemplate("Spare leash, harness & sturdy carrier", 1.0, "set", "Pets"),
                KitItemTemplate("Vaccination records, microchip number & current photo", 1.0, "folder", "Documents & Money"),
                KitItemTemplate("Pet medications & pet first aid essentials", 1.0, "kit", "Medical"),
                KitItemTemplate("Waste bags, familiar blanket & comfort toy", 1.0, "set", "Pets")
            )
        )
    )
}


/** A template as offered in the pickers, with where it came from (for the Customize page). */
data class TemplateEntry(
    val type: String, // "list" or "scenario"
    val key: String,
    val name: String,
    val icon: String,
    val description: String,
    val builtin: Boolean,
    val customized: Boolean,
    val hidden: Boolean,
    val customId: Long?,
    val scenario: ScenarioTemplate? = null,
    val kit: KitTemplate? = null
) {
    val countLabel: String get() = scenario?.let { "${it.steps.size} steps" } ?: kit?.let { "${it.items.size} items · ${it.kind}" } ?: ""
}

/**
 * Built-in templates combined with the household's `custom_templates`, the same way the Hub does:
 * a row with base_key and data replaces that built-in, base_key + hidden only hides it,
 * a row without base_key is a template of its own (key "custom:<id>").
 */
object ReadyTemplateCatalog {
    private val PHASES = listOf("prepare", "trigger", "during", "after")

    fun entries(customs: List<com.example.data.model.ReadyCustomTemplate>, type: String): List<TemplateEntry> {
        val mine = customs.filter { it.type == type }
        val out = mutableListOf<TemplateEntry>()
        if (type == "scenario") {
            ReadyTemplates.SCENARIOS.forEach { b ->
                val c = mine.firstOrNull { it.baseKey == b.id }
                val tpl = c?.data?.let { scenarioFromData(b.id, c.name, c.icon, c.description, it) } ?: b
                out += TemplateEntry("scenario", b.id, c?.name ?: b.title, c?.icon ?: b.icon, c?.description?.ifBlank { null } ?: b.summary,
                    builtin = true, customized = c?.data != null, hidden = c?.hidden == true, customId = c?.id, scenario = tpl)
            }
        } else {
            ReadyTemplates.KITS.forEach { b ->
                val c = mine.firstOrNull { it.baseKey == b.id }
                val tpl = c?.data?.let { kitFromData(b.id, c.name, c.icon, c.description, it) } ?: b
                out += TemplateEntry("list", b.id, c?.name ?: b.name, c?.icon ?: b.icon, c?.description?.ifBlank { null } ?: b.description,
                    builtin = true, customized = c?.data != null, hidden = c?.hidden == true, customId = c?.id, kit = tpl)
            }
        }
        mine.filter { it.baseKey.isNullOrBlank() }.forEach { c ->
            val key = "custom:${c.id}"
            val data = c.data ?: JSONObject()
            out += if (type == "scenario") {
                TemplateEntry("scenario", key, c.name, c.icon, c.description, builtin = false, customized = false, hidden = c.hidden,
                    customId = c.id, scenario = scenarioFromData(key, c.name, c.icon, c.description, data))
            } else {
                TemplateEntry("list", key, c.name, c.icon, c.description, builtin = false, customized = false, hidden = c.hidden,
                    customId = c.id, kit = kitFromData(key, c.name, c.icon, c.description, data))
            }
        }
        return out
    }

    fun visibleScenarios(customs: List<com.example.data.model.ReadyCustomTemplate>): List<ScenarioTemplate> =
        entries(customs, "scenario").filter { !it.hidden }.mapNotNull { it.scenario }

    fun visibleKits(customs: List<com.example.data.model.ReadyCustomTemplate>): List<KitTemplate> =
        entries(customs, "list").filter { !it.hidden }.mapNotNull { it.kit }

    fun scenarioFromData(key: String, name: String, icon: String, description: String, d: JSONObject): ScenarioTemplate {
        val stepsObj = d.optJSONObject("steps") ?: JSONObject()
        val steps = PHASES.flatMap { ph ->
            val arr = stepsObj.optJSONArray(ph) ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.opt(i)
                when (o) {
                    is JSONObject -> o.optString("text").takeIf { it.isNotBlank() }?.let { ScenarioStepTemplate(ph, it, priority = o.optString("priority", "normal")) }
                    is String -> o.takeIf { it.isNotBlank() }?.let { ScenarioStepTemplate(ph, it, priority = "normal") }
                    else -> null
                }
            }
        }
        val impact = d.optInt("impact", 3).coerceIn(1, 5)
        return ScenarioTemplate(
            id = key, title = name, icon = icon.ifBlank { "⚠️" },
            severity = if (impact >= 4) "high" else if (impact >= 3) "medium" else "low",
            summary = description, steps = steps,
            category = d.optString("category", "natural"),
            likelihood = d.optInt("likelihood", 3).coerceIn(1, 5),
            impact = impact,
            durationDays = d.optInt("duration_days", 3).coerceAtLeast(1),
            strategy = d.optString("strategy", "either"),
            triggers = if (d.isNull("triggers")) "" else d.optString("triggers", ""),
            waterDays = if (d.has("water_days") && !d.isNull("water_days")) d.optInt("water_days").takeIf { it > 0 } else null
        )
    }

    fun kitFromData(key: String, name: String, icon: String, description: String, d: JSONObject): KitTemplate {
        val arr = d.optJSONArray("items") ?: JSONArray()
        val items = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val n = o.optString("name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            KitItemTemplate(
                text = n,
                qty = o.optDouble("qty", 1.0).takeIf { !it.isNaN() } ?: 1.0,
                unit = if (o.isNull("unit")) "" else o.optString("unit", ""),
                category = if (o.isNull("category")) "" else o.optString("category", ""),
                priority = o.optString("priority", "normal").ifBlank { "normal" },
                notes = if (o.isNull("notes")) "" else o.optString("notes", "")
            )
        }
        return KitTemplate(id = key, name = name, kind = d.optString("kind", "kit"), description = description, items = items, icon = icon)
    }
}
