package com.example.data.repository

import com.example.data.local.CustomizeSettings
import com.example.data.local.HouseholdSettings
import com.example.data.model.InventoryStatus
import com.example.data.model.ReadyAlertItem
import com.example.data.model.ReadyAreaMetric
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyDocument
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyNutrition
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRadioChannel
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ReadySkill
import com.example.data.model.ReadyTask
import com.example.data.model.ReadyVehicle
import com.example.data.model.ServerDashboardCache
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure local offline calculator reproducing Ready's Dashboard KPIs, area readiness breakdown,
 * alerts list, and household context snapshot for the local AI assistant.
 */
object ReadyReadinessCalculator {

    /**
     * What needs attention in the plan, worst kinds first: the dashboard's list, and what the reminders notify about.
     * Follows the household's expiry warning window and hidden modules.
     */
    fun planAlerts(
        settings: HouseholdSettings,
        customize: CustomizeSettings,
        inventory: List<ReadyInventoryItem>,
        lists: List<ReadyListWithItems>,
        tasks: List<ReadyTask>,
        medications: List<ReadyMedication>,
        powerStations: List<ReadyPowerStation>,
        generators: List<ReadyGenerator>,
        vehicles: List<ReadyVehicle>,
        equipmentDocs: List<com.example.data.model.ReadyEquipmentDoc>,
        tasksDueWithin: Long = 7L,
        crisisLog: List<com.example.data.model.ReadyCrisisLogEntry> = emptyList()
    ): List<ReadyAlertItem> {
        val warnDays = settings.expiryWarnDays.toLong().coerceAtLeast(1L)

        return buildList {
            inventory.filter { (it.daysUntilExpiration() ?: Long.MAX_VALUE) < 0L }.forEach {
                add(ReadyAlertItem("expired", "red", "${it.name} expired", "Expired ${it.expiryDate ?: ""} · ${it.category}", "supplies_expiring"))
            }
            if (customize.isModuleVisible("tasks")) {
                tasks.filter { it.isOverdue }.forEach {
                    add(ReadyAlertItem("overdue", "red", it.title, "Overdue task · due ${it.dueDate ?: ""}", "tasks"))
                }
            }
            if (customize.isModuleVisible("household")) {
                medications.filter { (it.daysSupplyLeft() ?: 999) <= 14 }.forEach {
                    val days = it.daysSupplyLeft() ?: 0
                    add(ReadyAlertItem("med", if (days <= 5) "red" else "yellow", "${it.name} running low", "~$days days remaining (${it.dose})", "household"))
                }
            }
            inventory.filter {
                val d = it.daysUntilExpiration()
                d != null && d in 0L..warnDays
            }.forEach {
                add(ReadyAlertItem("expiring", "yellow", "${it.name} expiring soon", "Expires ${it.expiryDate ?: ""} · ${it.category}", "supplies_expiring"))
            }
            if (customize.isModuleVisible("household")) {
                medications.forEach { m ->
                    val d = ReadyDateUtil.daysUntilIsoDate(m.expiryDate) ?: return@forEach
                    if (d < 0L) add(ReadyAlertItem("expired", "red", "${m.name} expired", "Medication expired ${m.expiryDate}", "household"))
                    else if (d <= warnDays) add(ReadyAlertItem("expiring", "yellow", "${m.name} expiring soon", "Medication expires ${m.expiryDate}", "household"))
                }
            }
            if (customize.isModuleVisible("tasks")) {
                tasks.filter { !it.done && it.dueDate != null }.forEach { t ->
                    val d = ReadyDateUtil.daysUntilIsoDate(t.dueDate) ?: return@forEach
                    if (d in 0L..tasksDueWithin) add(ReadyAlertItem("due", "yellow", t.title, "Task due ${t.dueDate}", "tasks"))
                }
            }
            // Kits not inspected in 6 months (new kits get two weeks' grace), as on the Hub.
            lists.map { it.list }.filter { it.kind == "kit" }.forEach { l ->
                val since = l.lastChecked?.let { ReadyDateUtil.daysSinceIsoDate(it) }
                val isNew = l.lastChecked == null && (if (l.createdAt == null) l.id < 0L else ReadyDateUtil.daysSinceIsoDate(l.createdAt) < 14L)
                if (!isNew && (since == null || since > 180L)) {
                    add(
                        ReadyAlertItem(
                            "kit_check", "yellow", "Inspect kit \"${l.name}\"",
                            if (l.lastChecked != null) "Last inspected ${l.lastChecked}" else "Never inspected",
                            "checklists"
                        )
                    )
                }
            }
            if (customize.isModuleVisible("power")) {
                powerStations.forEach { st ->
                    if (st.chargePct < 50) {
                        add(ReadyAlertItem("station_low", "yellow", "${st.name} at ${st.chargePct}%", "Charge it while you have power", "power"))
                    } else if (if (st.lastCharged != null) (st.daysSinceCharged() ?: 0L) >= st.rechargeEveryDays else st.createdAt != null && ReadyDateUtil.daysSinceIsoDate(st.createdAt) > 14L) {
                        add(ReadyAlertItem("station_charge", "yellow", "Top up ${st.name}", st.lastCharged?.let { "Last charged $it" } ?: "No charge date recorded", "power"))
                    }
                }
            }
            // Warranty ending within 30 days: per piece of equipment only the latest cover counts (as on the Hub).
            equipmentDocs.filter { it.warrantyUntil != null }
                .groupBy { d -> when { d.itemCollection != null && d.itemId != null -> "${d.itemCollection}:${d.itemId}"; d.manualId != null -> "m:${d.manualId}"; else -> "d:${d.id}" } }
                .values.mapNotNull { g -> g.maxByOrNull { it.warrantyUntil!! } }
                .filter { (it.warrantyDaysLeft() ?: -1L) in 0L..30L }
                .forEach { d -> add(ReadyAlertItem("warranty", "yellow", "Warranty ends ${d.warrantyUntil}", d.name, "manuals")) }
            inventory.filter { it.status() == InventoryStatus.LOW_STOCK }.take(6).forEach {
                add(ReadyAlertItem("low", "yellow", "${it.name} short", "${formatShortQty(it.qty)} / ${formatShortQty(it.targetQty ?: 0.0)} ${it.unit} · ${it.category}", "supplies_low"))
            }
            if (customize.isModuleVisible("power")) {
                generators.forEach { g ->
                    val runs = GeneratorRuns.of(g, tasks)
                    if (runs.isDue) {
                        add(
                            ReadyAlertItem(
                                type = "generator",
                                severity = if (runs.late) "red" else "yellow",
                                title = if (runs.last == null) "${g.name} never test-run" else "${g.name} due for a test run",
                                subtitle = (runs.last?.let { "Last run $it · " } ?: "") + "every ${runs.every} days",
                                route = "power"
                            )
                        )
                    }
                }
            }
            // Claims and other follow-ups, from 3 days before, as on the Hub.
            crisisLog.filter { !it.resolved && it.followUp != null }.sortedBy { it.followUp }.forEach { e ->
                val d = ReadyDateUtil.daysUntilIsoDate(e.followUp) ?: return@forEach
                if (d <= 3L) {
                    val what = e.text.replace(Regex("\\s+"), " ").trim()
                    add(ReadyAlertItem("claim", if (d <= 0L) "yellow" else "info", "Follow up ${e.followUp}", if (what.length > 80) what.take(79) + "…" else what, "recovery"))
                }
            }
            if (customize.isModuleVisible("vehicles")) {
                vehicles.forEach { v ->
                    if (v.fuelPct < 25) {
                        add(
                            ReadyAlertItem(
                                type = "vehicle_fuel",
                                severity = if (v.fuelPct <= 15) "red" else "yellow",
                                title = "${v.name} low fuel (${v.fuelPct}%)",
                                subtitle = v.estimatedRangeKm?.let { "~${it.roundToInt()} km remaining · top off tank" } ?: "Top off the tank",
                                route = "vehicles"
                            )
                        )
                    }
                    if (!v.hasKit) {
                        add(
                            ReadyAlertItem(
                                type = "vehicle_kit",
                                severity = "yellow",
                                title = "${v.name} missing trunk kit",
                                subtitle = "Pack car emergency kit (water, blanket, jumper cables)",
                                route = "vehicles"
                            )
                        )
                    }
                }
            }
        }
    }

    fun compute(
        settings: HouseholdSettings,
        customize: CustomizeSettings = CustomizeSettings(),
        serverDash: ServerDashboardCache?,
        inventory: List<ReadyInventoryItem>,
        lists: List<ReadyListWithItems>,
        scenarios: List<ReadyScenarioWithSteps>,
        tasks: List<ReadyTask>,
        contacts: List<ReadyContact>,
        meetingPoints: List<ReadyMeetingPoint>,
        radioChannels: List<ReadyRadioChannel>,
        members: List<ReadyMember>,
        medications: List<ReadyMedication>,
        documents: List<ReadyDocument>,
        cashStashes: List<ReadyCashStash>,
        skills: List<ReadySkill>,
        powerDevices: List<ReadyPowerDevice>,
        powerStations: List<ReadyPowerStation>,
        generators: List<ReadyGenerator> = emptyList(),
        vehicles: List<ReadyVehicle> = emptyList(),
        equipmentDocs: List<com.example.data.model.ReadyEquipmentDoc> = emptyList(),
        powerLoads: List<com.example.data.model.ReadyPowerLoad> = emptyList(),
        powerSettings: ReadyNeeds.PowerSettings = ReadyNeeds.PowerSettings(),
        crisisLog: List<com.example.data.model.ReadyCrisisLogEntry> = emptyList(),
        /** How many of the 4 ways to stay in touch (PACE) are filled in. */
        paceCount: Int = 0,
        /** Changes made here have not reached the Hub yet, so its scores are those of before. */
        hubIsBehind: Boolean = false
    ): ReadyDashboardMetrics {
        val targetDays = settings.targetDays.coerceAtLeast(1)
        val petKinds = setOf("dog", "cat", "other_pet")
        val people = members.count { it.kind.lowercase() !in petKinds }.coerceAtLeast(1)
        val pets = members.count { it.kind.lowercase() in petKinds }

        // Per-member needs (age, weight, sex, activity, overrides; climate for water), as on the Hub.
        val memberNeeds = members.map { ReadyNutrition.need(it, settings.climate) }

        // Water: sum of member needs; with nobody entered yet, one adult at the household default.
        // Stock: fresh (not expired) water items, in liters from their volume per unit or a volume unit
        // (L, gal, mL); bottles or cases without a volume per unit count as 0, as on the Hub.
        val waterPerDayL = if (memberNeeds.isEmpty()) settings.waterPerPersonL else memberNeeds.sumOf { it.waterL }
        val waterNeedL = waterPerDayL * targetDays
        val waterHaveL = ReadyNeeds.waterOnHandL(inventory)
        val waterDaysCovered = if (waterPerDayL > 0.0) waterHaveL / waterPerDayL else 0.0
        val waterScore: Double? = if (members.isEmpty()) null else min(1.0, waterDaysCovered / targetDays)

        // Food: fresh items × kcal per unit (items without kcal are not counted, as on the Hub).
        val foodPerDayKcal = if (memberNeeds.isEmpty()) settings.kcalPerPerson.toDouble() else memberNeeds.sumOf { it.kcal.toDouble() }
        val foodHaveKcal = inventory
            .filter { !ReadyNeeds.isExpired(it) && com.example.data.model.ReadyChoices.current.countsAs(it.category) == "food" }
            .sumOf { item -> item.qty * (item.caloriesPerUnit ?: 0.0) }
        val foodDaysCovered = if (foodPerDayKcal > 0.0) foodHaveKcal / foodPerDayKcal else 0.0
        val foodScore: Double? = if (members.isEmpty()) null else min(1.0, foodDaysCovered / targetDays)

        // Plans (scenarios)
        val totalScenarioSteps = scenarios.sumOf { it.totalCount }
        val doneScenarioSteps = scenarios.sumOf { it.doneCount }
        val plansScore: Double? = when {
            totalScenarioSteps == 0 -> null
            else -> doneScenarioSteps.toDouble() / totalScenarioSteps.toDouble()
        }

        // Go-bags / Kits & Lists
        val kitLists = lists.filter { it.list.kind == "kit" || it.list.kind == "packing" }
        val totalKitItems = kitLists.sumOf { it.totalCount }
        val checkedKitItems = kitLists.sumOf { it.checkedCount }
        val kitsScore: Double? = if (totalKitItems == 0) null else checkedKitItems.toDouble() / totalKitItems.toDouble()

        // Documents
        // Same as the Hub: each document scores the checks that apply to it (weighted),
        // and the area is the priority-weighted mean (critical 3, high 2, normal 1, low 0.5).
        val docPriorityW = mapOf("critical" to 3.0, "high" to 2.0, "normal" to 1.0, "low" to 0.5)
        val scoredDocs = documents.mapNotNull { d -> d.score()?.let { it to (docPriorityW[d.priority.lowercase()] ?: 1.0) } }
        val docsScore: Double? = if (scoredDocs.isEmpty()) null else {
            scoredDocs.sumOf { it.first * it.second } / scoredDocs.sumOf { it.second }
        }

        // Comms
        val commsScore = 0.4 * min(1.0, contacts.size / 3.0) +
            (if (contacts.any { it.role == "out-of-area" }) 0.2 else 0.0) +
            0.2 * min(1.0, meetingPoints.size / 2.0) +
            0.2 * (paceCount / 4.0)

        // Power & Batteries: battery types covered for the target days, and how long the power stations
        // keep the essentials running (same as the Hub's readiness()).
        val powerArea = ReadyNeeds.powerArea(powerDevices, inventory, powerStations, powerLoads, targetDays, generators, powerSettings)
        val batteryNeeds = ReadyNeeds.batteries(powerDevices, inventory, targetDays)
        val powerReadyCount = batteryNeeds.count { it.have >= it.need }
        val powerTotalCount = batteryNeeds.size
        val batteryShortText = batteryNeeds.filter { it.short > 0 }.joinToString(", ") { "${it.short}×${it.type}" }
            .let { if (it.isEmpty()) "All covered" else "$it short" }
        val powerScore: Double? = powerArea.score

        // Cash
        val cashHave = ReadyNeeds.cashOnHand(cashStashes, settings.currency)
        val cashTarget = settings.cashTarget
        val cashScore: Double? = if (cashTarget <= 0.0) null else min(1.0, cashHave / cashTarget)

        // Maintenance tasks
        val openTasks = tasks.filter { !it.done }
        val overdueTasks = tasks.filter { it.isOverdue }
        val maintenanceScore: Double? = if (openTasks.isEmpty()) null else 1.0 - overdueTasks.size.toDouble() / openTasks.size

        // Skills
        val skillsScore: Double? = if (skills.isEmpty()) null else {
            skills.map { it.levelScore.toDouble() }.average()
        }

        // The Hub's own scores, while they are of the same plan. Only the Hub knows which documents have a copy in the vault.
        val serverAreaByKey = serverDash?.areas?.associateBy { it.key.lowercase() }.orEmpty().filterKeys { !hubIsBehind || it == "documents" }
        fun resolveScore(key: String, local: Double?): Double? =
            serverAreaByKey[key]?.scorePercent?.let { it / 100.0 } ?: local
        fun resolveDetail(key: String, local: String): String =
            serverAreaByKey[key]?.detail?.ifBlank { local } ?: local

        val allAreas = listOf(
            ReadyAreaMetric("water", "Water", resolveScore("water", waterScore), resolveDetail("water", if (members.isEmpty()) "Add household members" else "${"%.1f".format(waterDaysCovered)} of $targetDays days"), "supplies_water"),
            ReadyAreaMetric("food", "Food", resolveScore("food", foodScore), resolveDetail("food", if (members.isEmpty()) "Add household members" else "${"%.1f".format(foodDaysCovered)} of $targetDays days"), "supplies_food"),
            ReadyAreaMetric("plans", "Plans", resolveScore("plans", plansScore), resolveDetail("plans", if (totalScenarioSteps == 0) "Add a scenario plan" else "$doneScenarioSteps/$totalScenarioSteps prep steps done"), "scenarios"),
            ReadyAreaMetric("kits", "Go-bags", resolveScore("kits", kitsScore), resolveDetail("kits", if (totalKitItems == 0) "Build a go-bag" else "$checkedKitItems/$totalKitItems items packed"), "checklists"),
            ReadyAreaMetric("documents", "Documents", resolveScore("documents", docsScore), resolveDetail("documents", if (documents.isEmpty()) "Add documents to print" else "${documents.count { it.isComplete }}/${scoredDocs.size} complete"), "documents"),
            ReadyAreaMetric("comms", "Comms plan", resolveScore("comms", commsScore), resolveDetail("comms", "${contacts.size} contacts · ${meetingPoints.size} meeting points"), "comms"),
            ReadyAreaMetric("power", "Batteries", resolveScore("power", powerScore), resolveDetail("power", powerArea.detail), "power"),
            ReadyAreaMetric("cash", "Cash", resolveScore("cash", cashScore), resolveDetail("cash", "${cashHave.roundToInt()} / ${cashTarget.roundToInt()} ${settings.currency}"), "cash"),
            ReadyAreaMetric("maintenance", "Maintenance", resolveScore("maintenance", maintenanceScore), resolveDetail("maintenance", if (overdueTasks.isNotEmpty()) "${overdueTasks.size} overdue" else "${openTasks.size} open"), "tasks"),
            ReadyAreaMetric("skills", "Skills", resolveScore("skills", skillsScore), resolveDetail("skills", if (skills.isEmpty()) "Add household skills" else "${skills.count { it.atTarget }}/${skills.size} at target"), "skills")
        )
        val areas = allAreas.filter { customize.isAreaVisible(it.key) }

        // The Hub's weights (WEIGHTS in server/calc.mjs): water and food count most.
        val weights = mapOf(
            "water" to 2.0, "food" to 2.0, "plans" to 1.5, "kits" to 1.5,
            "documents" to 1.0, "comms" to 1.0, "power" to 1.0, "cash" to 1.0,
            "maintenance" to 0.5, "skills" to 0.5
        )
        var weightedSum = 0.0
        var totalWeight = 0.0
        areas.forEach { a ->
            val sc = a.score ?: return@forEach
            val w = weights[a.key] ?: 1.0
            weightedSum += sc * w
            totalWeight += w
        }
        val localOverall = if (totalWeight > 0.0) (weightedSum / totalWeight).coerceIn(0.0, 1.0) else 0.0
        val overall = if (customize.hiddenModules.isEmpty() && !hubIsBehind) {
            serverDash?.overallPercent?.let { it / 100.0 } ?: localOverall
        } else {
            localOverall
        }

        val alerts = planAlerts(settings, customize, inventory, lists, tasks, medications, powerStations, generators, vehicles, equipmentDocs, crisisLog = crisisLog)

        return ReadyDashboardMetrics(
            overallScore = overall,
            targetDays = targetDays,
            peopleCount = people,
            petsCount = pets,
            waterHaveL = waterHaveL,
            waterNeedL = waterNeedL,
            waterDaysCovered = waterDaysCovered,
            foodHaveKcal = foodHaveKcal,
            foodPerDayKcal = foodPerDayKcal,
            foodDaysCovered = foodDaysCovered,
            powerReadyCount = powerReadyCount,
            powerTotalCount = powerTotalCount,
            cashHave = cashHave,
            cashTarget = cashTarget,
            currency = settings.currency,
            areas = areas,
            alerts = alerts,
            powerScore = areas.firstOrNull { it.key == "power" }?.score ?: powerScore,
            batteryShortText = batteryShortText,
            shortfalls = ReadyNeeds.shortfalls(
                days = targetDays,
                imperial = settings.isImperial,
                inventory = inventory,
                members = members,
                medications = medications,
                waterPerDayL = memberNeeds.sumOf { it.waterL },
                kcalPerDay = memberNeeds.sumOf { it.kcal.toDouble() },
                batteries = batteryNeeds,
                fuel = ReadyNeeds.fuel(
                    ReadyNeeds.storedPower(powerStations, powerLoads, targetDays, powerSettings),
                    generators, inventory, targetDays, powerSettings
                ),
                cashTarget = cashTarget,
                cashHave = cashHave,
                currency = settings.currency
            )
        )
    }

    fun buildLocalAiSystemPrompt(
        settings: HouseholdSettings,
        metrics: ReadyDashboardMetrics,
        inventory: List<ReadyInventoryItem>,
        lists: List<ReadyListWithItems>,
        scenarios: List<ReadyScenarioWithSteps>,
        tasks: List<ReadyTask>,
        medications: List<ReadyMedication>,
        generators: List<com.example.data.model.ReadyGenerator> = emptyList(),
        powerLoads: List<com.example.data.model.ReadyPowerLoad> = emptyList(),
        vehicles: List<com.example.data.model.ReadyVehicle> = emptyList(),
        waypoints: List<com.example.data.model.ReadyWaypoint> = emptyList(),
        pageContext: String,
        customInstructions: String = ""
    ): String {
        val sb = StringBuilder()
        sb.appendLine("You are Ready, a calm, practical emergency preparedness assistant built into the user's offline-first Ready Android app.")
        sb.appendLine("Give specific, actionable, safety-conscious guidance tailored to this household. Be concise and structured.")
        sb.appendLine("You have full-app tools to inspect (list_records), create (create_record), edit (update_record), and delete (delete_record) ANY Ready record across ALL 22 collections (inventory, lists, list_items, scenarios, scenario_steps, tasks, contacts, meeting_points, radio_channels, members, medications, documents, cash_stashes, reference_cards, crisis_log, skills, power_stations, power_devices, generators, power_loads, vehicles, waypoints), apply built-in templates (apply_scenario_template, apply_kit_template), update household goals (update_household_settings), and inspect/resolve sync conflicts (list_sync_conflicts, resolve_sync_conflict).")
        sb.appendLine("Before modifying or deleting existing records, call list_records first if you need their exact numeric id. When the user sends a photo, inspect it and offer or apply relevant inventory/plan updates.")
        sb.appendLine("Today is ${ReadyDateUtil.todayIso()}. Preferred units: ${settings.units}.")
        sb.appendLine("After an emergency, log insurance or aid claims, expenses and damage in crisis_log (kind claim, expense or damage, with amount, reference and follow_up YYYY-MM-DD); the Recovery & claims page totals them.")
        if (settings.location.isNotBlank()) {
            sb.appendLine("Location / Region: ${settings.location} (climate: ${settings.climate}).")
        }
        if (customInstructions.isNotBlank()) {
            sb.appendLine("Household custom instructions: ${customInstructions.trim()}")
        }
        if (pageContext.isNotBlank()) {
            sb.appendLine("User is currently viewing: $pageContext.")
        }
        sb.appendLine()
        sb.appendLine("Household snapshot:")
        sb.appendLine("- Name: ${settings.householdName}; target: ${metrics.targetDays} days self-sufficiency; ${metrics.peopleCount} people, ${metrics.petsCount} pets.")
        sb.appendLine("- Overall readiness: ${metrics.overallPercent}%.")
        sb.appendLine("- Water: ${"%.1f".format(metrics.waterHaveL)} L (${"%.1f".format(metrics.waterDaysCovered)} days of ${metrics.targetDays}d goal at ${"%.1f".format(metrics.waterNeedL / metrics.targetDays.coerceAtLeast(1))} L/day for the household).")
        sb.appendLine("- Food: ${metrics.foodHaveKcal.roundToInt()} kcal (${"%.1f".format(metrics.foodDaysCovered)} days at ${metrics.foodPerDayKcal.roundToInt()} kcal/day for the household).")
        sb.appendLine("- Cash: ${metrics.cashHave.roundToInt()} / ${metrics.cashTarget.roundToInt()} ${metrics.currency}.")
        sb.appendLine("- Areas: " + metrics.areas.joinToString(", ") { a ->
            "${a.label} ${a.score?.let { "${(it * 100).roundToInt()}%" } ?: "n/a"}"
        })

        val activeScenarios = scenarios.filter { it.scenario.active }
        if (activeScenarios.isNotEmpty()) {
            sb.appendLine("- ACTIVE CRISIS MODE: " + activeScenarios.joinToString(", ") { it.scenario.name })
        }
        if (metrics.alerts.isNotEmpty()) {
            sb.appendLine("- Top alerts: " + metrics.alerts.take(8).joinToString("; ") { "${it.title} (${it.subtitle})" })
        }
        if (lists.isNotEmpty()) {
            sb.appendLine("- Lists (id: name [kind] checked/total): " + lists.take(10).joinToString("; ") {
                "#${it.list.id}: ${it.list.name} [${it.list.kind}] ${it.checkedCount}/${it.totalCount}"
            })
        }
        if (inventory.isNotEmpty()) {
            sb.appendLine("- Inventory highlights: " + inventory.take(15).joinToString("; ") {
                val tgt = it.targetQty?.let { t -> "/${formatShortQty(t)}" } ?: ""
                "${it.name} (${formatShortQty(it.qty)}$tgt ${it.unit}, ${it.category})"
            })
        }
        if (tasks.any { !it.done }) {
            sb.appendLine("- Open tasks: " + tasks.filter { !it.done }.take(8).joinToString("; ") {
                "${it.title}${it.dueDate?.let { d -> " due $d" } ?: ""}"
            })
        }
        if (medications.isNotEmpty()) {
            sb.appendLine("- Medications: " + medications.take(6).joinToString("; ") {
                "${it.name} (${it.dose}, ~${it.daysSupplyLeft() ?: "?"}d left)"
            })
        }
        if (generators.isNotEmpty()) {
            sb.appendLine("- Generators: " + generators.take(6).joinToString("; ") {
                "#${it.id} ${it.name} (${it.runningWatts.roundToInt()}W ${it.fuelType}, last run ${it.lastRun ?: "never"})"
            })
        }
        if (powerLoads.isNotEmpty()) {
            val totalWh = powerLoads.sumOf { it.whPerDay }.roundToInt()
            sb.appendLine("- Power loads (${totalWh} Wh/day total): " + powerLoads.take(8).joinToString("; ") {
                "${it.name} (${it.watts.roundToInt()}W × ${it.hoursPerDay}h, ${it.priority})"
            })
        }
        if (vehicles.isNotEmpty()) {
            sb.appendLine("- Vehicles: " + vehicles.take(6).joinToString("; ") {
                "#${it.id} ${it.name} (${it.fuelPct}% fuel${it.estimatedRangeKm?.let { km -> ", ~${km.roundToInt()} km left" } ?: ""}, kit=${if (it.hasKit) "yes" else "no"})"
            })
        }
        if (waypoints.isNotEmpty()) {
            sb.appendLine("- Waypoints: " + waypoints.take(8).joinToString("; ") {
                val coords = if (it.lat != null && it.lng != null) " [${"%.4f".format(it.lat)}, ${"%.4f".format(it.lng)}]" else ""
                "#${it.id} ${it.name} (${it.kind}$coords)"
            })
        }
        return sb.toString()
    }

    private fun formatShortQty(v: Double): String =
        if (v % 1.0 == 0.0) v.toInt().toString() else "%.1f".format(v)
}
