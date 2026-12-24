package com.example.data.repository

import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyChoices
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Supply needs against stock, ported from the Hub's server/calc.mjs (computeNeeds, storedPower,
 * generatorPlan, readiness) so the phone shows the same water, battery, stored-power and fuel numbers offline.
 */
object ReadyNeeds {
    const val L_PER_GAL = 3.78541

    /** Real-world solar output: panel rating × peak sun hours × this (heat, angle, dust, charge losses). */
    const val SOLAR_DERATE = 0.75

    /** Expired stock does not count toward what is on hand (same as the Hub). */
    fun isExpired(item: ReadyInventoryItem): Boolean = (item.daysUntilExpiration() ?: 0L) < 0L

    /**
     * Liters in an inventory row: qty × volume per unit when set, else the unit itself when it is a volume
     * (L, gal, mL). Anything else (bottles, cases, pcs) without a volume per unit counts as 0, as on the Hub.
     */
    fun itemLiters(item: ReadyInventoryItem): Double {
        val qty = item.qty
        item.volumeL?.takeIf { it > 0.0 }?.let { return qty * it }
        return when (item.unit.trim().lowercase()) {
            "l", "liter", "liters", "litre", "litres" -> qty
            "gal", "gallon", "gallons" -> qty * L_PER_GAL
            "ml" -> qty / 1000.0
            else -> 0.0
        }
    }

    /** Liters of fresh (not expired) stock in categories that count as water. */
    fun waterOnHandL(inventory: List<ReadyInventoryItem>): Double =
        inventory.filter { !isExpired(it) && ReadyChoices.current.countsAs(it.category) == "water" }.sumOf { itemLiters(it) }

    /** Water items that hold some quantity but no volume the calculation can use (unit is not L/gal/mL and no volume per unit). */
    fun waterUncounted(inventory: List<ReadyInventoryItem>): List<ReadyInventoryItem> =
        inventory.filter { !isExpired(it) && it.qty > 0.0 && ReadyChoices.current.countsAs(it.category) == "water" && itemLiters(it) <= 0.0 }

    data class BatteryNeed(val type: String, val need: Int, val have: Int) {
        val short: Int get() = max(0, need - have)
        val coverage: Double get() = if (need > 0) min(1.0, have.toDouble() / need) else 1.0
    }

    /** Batteries one device needs for [days] (sets used × batteries per set × how many devices), as on the Hub. */
    fun deviceBatteries(d: ReadyPowerDevice, days: Int): Int {
        val sets = if (d.rechargeable) 1 else ceil((d.hoursPerDay.coerceAtLeast(0.0) * days) / max(0.1, d.runtimeHours.takeIf { it > 0.0 } ?: 1.0)).toInt()
        return max(1, sets) * (d.cellsPerDevice.takeIf { it > 0 } ?: 1) * d.deviceCount.coerceAtLeast(1)
    }

    /** Batteries needed per type for [days] against fresh stock tagged with that battery type. */
    fun batteries(devices: List<ReadyPowerDevice>, inventory: List<ReadyInventoryItem>, days: Int): List<BatteryNeed> {
        val need = LinkedHashMap<String, Int>()
        devices.filter { it.batteryType.isNotBlank() }.forEach { d ->
            need[d.batteryType] = (need[d.batteryType] ?: 0) + deviceBatteries(d, days)
        }
        val have = LinkedHashMap<String, Double>()
        inventory.filter { !isExpired(it) && ReadyChoices.current.countsAs(it.category) == "batteries" }.forEach { item ->
            val type = item.batteryType?.takeIf { it.isNotBlank() } ?: return@forEach
            have[type] = (have[type] ?: 0.0) + item.qty
        }
        return (need.keys + have.keys).toSortedSet().map { t ->
            BatteryNeed(t, need[t] ?: 0, (have[t] ?: 0.0).toInt())
        }
    }

    /** Hub settings behind the power figures, with the Hub's defaults. */
    data class PowerSettings(
        /** Peak sun hours per day. */
        val sunHours: Double = 4.0,
        /** Liters of fuel per kWh taken from the generator. */
        val fuelLPerKwh: Double = 0.5,
        /** Burn rate and run time: size the fuel only when no appliance is set to run from the generator. */
        val fuelLPerHour: Double = 0.0,
        val generatorHoursPerDay: Double = 6.0
    )

    /** Where the energy for every battery load, every day of the period, comes from (pooled across stations). */
    data class PowerEnergy(
        val needWh: Double,
        val fromSolarWh: Double,
        val fromStoredWh: Double,
        val fromGeneratorWh: Double,
        val unmetWh: Double,
        val generatorFuelL: Double,
        /** Fuel the panels save compared with recharging everything from the generator. */
        val solarSavesL: Double
    )

    data class StoredPower(
        val stations: Int,
        /** Stations set to recharge from the generator. */
        val generatorCharging: Int,
        val energy: PowerEnergy,
        /** Loads that run from stored power. */
        val loads: Int,
        val generatorLoads: Int,
        val generatorDailyWh: Double,
        val generatorAllAtOnceW: Double,
        val usableWh: Double,
        val nowWh: Double,
        val dailyWh: Double,
        val essentialDailyWh: Double,
        val solarWhPerDay: Double,
        // Days are null when there is nothing to run, and +Infinity when solar keeps up.
        val daysFull: Double?,
        val daysNow: Double?,
        val essentialDaysFull: Double?,
        val solarCovers: Boolean,
        val solarCoversEssential: Boolean,
        val maxOutputW: Double,
        val allAtOnceW: Double,
        /** Ids of battery loads that no station can run. */
        val tooBig: Set<Long>
    )

    /** Rounds as the Hub does (JavaScript's Math.round), so both show the same figures. */
    private fun round(x: Double, decimals: Int = 1): Double {
        val f = 10.0.pow(decimals)
        return floor(x * f + 0.5) / f
    }

    private fun isGenerator(l: ReadyPowerLoad) = l.source.equals("generator", true)
    private fun dailyWh(rows: List<ReadyPowerLoad>) = rows.sumOf { it.watts * min(24.0, it.hoursPerDay) * it.quantity.coerceAtLeast(1) }
    private fun atOnceW(rows: List<ReadyPowerLoad>) = rows.sumOf { it.watts * it.quantity.coerceAtLeast(1) }

    /** Power stations against what runs from them for [days]. [extraSolarW]: "what if I add more panels", never saved. */
    fun storedPower(
        stations: List<ReadyPowerStation>,
        loads: List<ReadyPowerLoad>,
        days: Int,
        settings: PowerSettings = PowerSettings(),
        extraSolarW: Double = 0.0
    ): StoredPower {
        val (genLoads, battery) = loads.partition(::isGenerator)
        val sun = settings.sunHours.coerceAtLeast(0.0)
        val lPerKwh = settings.fuelLPerKwh.coerceAtLeast(0.0)
        var usable = 0.0
        var now = 0.0
        var solar = 0.0
        for (s in stations) {
            val wh = s.capacityWh * s.quantity.coerceAtLeast(1) * s.usablePercent / 100.0
            usable += wh
            now += wh * s.chargePct / 100.0
            solar += s.solarWhPerDay(sun)
        }
        if (stations.isNotEmpty()) solar += extraSolarW.coerceAtLeast(0.0) * sun * SOLAR_DERATE
        val maxOutput = stations.maxOfOrNull { it.maxWatts } ?: 0.0
        val charging = stations.count { it.generatorCharging }
        val daily = dailyWh(battery)
        val essential = dailyWh(battery.filter { it.essential })
        fun lasts(wh: Double, use: Double): Double? {
            if (use <= 0.0) return null
            val net = use - solar
            return if (net <= 0.0) Double.POSITIVE_INFINITY else round(wh / net)
        }
        // Solar is used as it comes in (never more than the day's use), the stored charge covers the rest, then
        // the generator recharges the stations that allow it; anything left is not covered.
        val need = daily * days
        val fromSolar = min(daily, solar) * days
        val fromStored = min(need - fromSolar, usable)
        val rest = max(0.0, need - fromSolar - fromStored)
        val fromGenerator = if (charging > 0) rest else 0.0
        val withoutSolar = if (charging > 0) max(0.0, need - usable) else 0.0
        return StoredPower(
            stations = stations.size,
            generatorCharging = charging,
            energy = PowerEnergy(
                needWh = round(need, 0),
                fromSolarWh = round(fromSolar, 0),
                fromStoredWh = round(fromStored, 0),
                fromGeneratorWh = round(fromGenerator, 0),
                unmetWh = round(rest - fromGenerator, 0),
                generatorFuelL = round(fromGenerator / 1000 * lPerKwh),
                solarSavesL = round((withoutSolar - fromGenerator) / 1000 * lPerKwh)
            ),
            loads = battery.size,
            generatorLoads = genLoads.size,
            generatorDailyWh = round(dailyWh(genLoads), 0),
            generatorAllAtOnceW = round(atOnceW(genLoads), 0),
            usableWh = round(usable, 0),
            nowWh = round(now, 0),
            dailyWh = round(daily, 0),
            essentialDailyWh = round(essential, 0),
            solarWhPerDay = round(solar, 0),
            daysFull = lasts(usable, daily),
            daysNow = lasts(now, daily),
            essentialDaysFull = lasts(usable, essential),
            solarCovers = daily > 0 && solar >= daily,
            solarCoversEssential = essential > 0 && solar >= essential,
            maxOutputW = maxOutput,
            allAtOnceW = round(atOnceW(battery), 0),
            tooBig = if (maxOutput > 0) battery.filter { it.watts > maxOutput }.map { it.id }.toSet() else emptySet()
        )
    }

    data class FuelNeed(
        val needL: Double,
        val haveL: Double,
        /** There is something to plan fuel for. */
        val planned: Boolean,
        /** Sized from the appliances set to run from the generator, not from burn rate and run time. */
        val byLoads: Boolean,
        val applianceL: Double,
        val stationL: Double,
        /** How many days the stored fuel lasts at the period's average use; null when no fuel is needed. */
        val daysCovered: Double?
    )

    fun fuel(
        stored: StoredPower,
        generators: List<ReadyGenerator>,
        inventory: List<ReadyInventoryItem>,
        days: Int,
        settings: PowerSettings = PowerSettings()
    ): FuelNeed {
        val byLoads = stored.generatorLoads > 0
        val appliance = if (byLoads) stored.generatorDailyWh / 1000 * settings.fuelLPerKwh.coerceAtLeast(0.0) * days
        else settings.fuelLPerHour * settings.generatorHoursPerDay * days
        val need = appliance + stored.energy.generatorFuelL
        val have = inventory.filter { !isExpired(it) && ReadyChoices.current.countsAs(it.category) == "fuel" }.sumOf { itemLiters(it) }
        return FuelNeed(
            needL = round(need),
            haveL = round(have),
            planned = byLoads || settings.fuelLPerHour > 0 || stored.generatorCharging > 0 || generators.isNotEmpty(),
            byLoads = byLoads,
            applianceL = round(appliance),
            stationL = round(stored.energy.generatorFuelL),
            daysCovered = if (need > 0) round(have / (need / days.coerceAtLeast(1))) else null
        )
    }

    data class GeneratorPlan(
        val name: String,
        val runningW: Double,
        val surgeW: Double,
        val applianceW: Double,
        /** Output left for charging, keeping the generator at 80% of its rating. */
        val spareW: Double,
        val rechargeHours: Double?,
        val tips: List<String>
    )

    /**
     * What the first generator can run at once on the fuel it will use, and a plan for charging the stations
     * set to recharge from it (the Hub's generatorPlan, with the same sentences). Null without a generator.
     */
    fun generatorPlan(
        stored: StoredPower,
        generators: List<ReadyGenerator>,
        stations: List<ReadyPowerStation>,
        loads: List<ReadyPowerLoad>,
        days: Int
    ): GeneratorPlan? {
        val g = generators.firstOrNull() ?: return null
        val genLoads = loads.filter(::isGenerator)
        val applianceW = atOnceW(genLoads)
        fun chargeW(s: ReadyPowerStation) = (s.acChargeW ?: 0.0) * s.quantity.coerceAtLeast(1)
        val propane = g.runsOn == "propane"
        val gasW = g.runningWatts
        val propaneW = g.runningWattsPropane?.takeIf { it > 0 } ?: (gasW * 0.9)
        val runningW = if (propane) propaneW else gasW
        val surgeW = if (propane) g.surgeWattsPropane?.takeIf { it > 0 } ?: (g.startingWatts * 0.9) else g.startingWatts
        // Keep long runs at or below 80% of the rating.
        val comfortW = runningW * 0.8
        val spareW = max(0.0, comfortW - applianceW)
        // Charge the emptiest first; between equals, the one that charges fastest.
        val order = stations.filter { it.generatorCharging }
            .sortedWith(compareBy<ReadyPowerStation> { it.chargePct }.thenByDescending { chargeW(it) })
        val knownChargeW = order.sumOf { chargeW(it) }
        val chargeRateW = if (order.isEmpty()) 0.0
        else min(if (knownChargeW > 0) knownChargeW else spareW, if (applianceW > 0) spareW else comfortW)
        val rechargeWhPerDay = stored.energy.fromGeneratorWh / days.coerceAtLeast(1)
        val rechargeHours = if (rechargeWhPerDay > 0 && chargeRateW > 0) round(rechargeWhPerDay / chargeRateW) else null

        fun w(v: Double) = String.format(Locale.US, "%,d W", round(v, 0).toLong())
        val tips = buildList {
            if (runningW <= 0) {
                add("Add your generator’s running watts to check what it can power at once.")
                return@buildList
            }
            if ((propane || g.fuelType == "dual-fuel" || g.fuelType == "tri-fuel") && g.fuelType != "propane" && gasW > 0) {
                add(
                    if (propane) "On propane it gives about ${w(propaneW)} instead of ${w(gasW)} on gasoline. Propane keeps for years without stabilizer."
                    else "If gasoline runs out, switch to propane: about ${w(propaneW)} instead of ${w(gasW)}. Propane keeps for years; gasoline needs stabilizer and rotation every 6–12 months."
                )
            }
            genLoads.filter { it.watts > runningW }.forEach { add("${it.name} (${w(it.watts)}) is more than the ${w(runningW)} it can run.") }
            if (applianceW > comfortW) add("Your generator appliances together draw ${w(applianceW)}, more than 80% of ${w(runningW)}. Stagger them, biggest first, and start motors (pump, fridge) one at a time.")
            if (order.isNotEmpty()) {
                val total = applianceW + knownChargeW
                if (knownChargeW > 0 && total <= comfortW) {
                    add("Everything fits at once (${w(total)} of ${w(runningW)}): run the appliances and charge the stations together so it runs fewer hours.")
                } else if (spareW > 0) {
                    val names = order.joinToString(", then ") { it.name + if (it.chargePct < 100) " (${it.chargePct}%)" else "" }
                    add((if (applianceW > 0) "With the appliances running, about ${w(spareW)} is left for charging. " else "") + "Charge one station at a time: $names.")
                    order.filter { chargeW(it) > spareW }.forEach {
                        add("Lower ${it.name}’s AC charging to about ${w(spareW)} in its app or settings, or charge it while the appliances are off.")
                    }
                } else {
                    add("Charge the stations while the generator appliances are off: there is no spare output while they run.")
                }
                if (order.any { chargeW(it) <= 0 }) add("Add each station’s AC charging watts to plan charging time more precisely.")
                if (rechargeHours != null && rechargeHours > 0) add("Recharging the stations takes about ${plain(rechargeHours)} h of generator time a day.")
            }
            add(
                if (g.kind == "inverter") "Use eco mode while charging to save fuel; turn it off before starting a motor such as a pump or fridge."
                else "A conventional generator burns nearly as much fuel at light load: group loads so it runs fewer hours near half to three-quarter load. Check that your power stations accept its power, and use a surge protector."
            )
        }
        return GeneratorPlan(g.name, round(runningW, 0), round(surgeW, 0), applianceW, round(spareW, 0), rechargeHours, tips)
    }

    /** A number with at most one decimal, without a trailing ".0". */
    fun plain(v: Double): String =
        if (v % 1.0 == 0.0) String.format(Locale.US, "%,d", v.toLong()) else String.format(Locale.US, "%,.1f", v)

    data class PowerArea(val score: Double?, val detail: String)

    /** The Batteries (power) readiness area: mean of battery-type coverage and how many target days the stations last. */
    fun powerArea(
        devices: List<ReadyPowerDevice>,
        inventory: List<ReadyInventoryItem>,
        stations: List<ReadyPowerStation>,
        loads: List<ReadyPowerLoad>,
        targetDays: Int,
        generators: List<ReadyGenerator> = emptyList(),
        settings: PowerSettings = PowerSettings()
    ): PowerArea {
        val parts = mutableListOf<Pair<Double, String>>()
        val bt = batteries(devices, inventory, targetDays).filter { it.need > 0 }
        if (bt.isNotEmpty()) {
            parts += bt.sumOf { it.coverage } / bt.size to "${bt.count { it.have >= it.need }}/${bt.size} battery types covered"
        }
        val st = storedPower(stations, loads, targetDays, settings)
        var d = st.essentialDaysFull ?: st.daysFull
        if (st.stations > 0 && d != null) {
            val recharged = !d.isInfinite() && st.generatorCharging > 0
            if (recharged) {
                // Stations that recharge from the generator last longer by the fuel left after its appliances.
                val f = fuel(st, generators, inventory, targetDays, settings)
                val spareL = max(0.0, f.haveL - f.applianceL)
                val net = (st.essentialDailyWh.takeIf { it > 0 } ?: st.dailyWh) - st.solarWhPerDay
                d = if (net > 0 && settings.fuelLPerKwh > 0) round(d + spareL / settings.fuelLPerKwh * 1000 / net) else Double.POSITIVE_INFINITY
            }
            parts += if (d.isInfinite()) 1.0 to "power stations kept up by solar" + (if (recharged) " and the generator" else "")
            else min(1.0, d / targetDays) to "power stations last ${plain(min(d, 999.0))} of $targetDays days" + (if (recharged) " with generator recharging" else "")
        }
        if (parts.isEmpty()) {
            return PowerArea(null, if (st.stations > 0) "Add what you would run from your power station" else "Add your battery devices")
        }
        return PowerArea(parts.sumOf { it.first } / parts.size, parts.joinToString(" · ") { it.second })
    }

    /** Money in the household's currency; other currencies are not converted, so they do not count (as on the Hub). */
    fun cashOnHand(stashes: List<ReadyCashStash>, currency: String): Double =
        stashes.filter { it.currency.isBlank() || it.currency == currency }.sumOf { it.amount }

    /** One thing to buy or refill. [route] is where it is fixed in the app. */
    data class Shortfall(
        val name: String,
        val qty: Double,
        val unit: String,
        val category: String,
        val reason: String,
        val route: String
    ) {
        val amount: String get() = (plain(qty) + " " + unit).trim()
    }

    /**
     * Everything missing for the household's goal, ported from shortfalls() in the Hub's server/calc.mjs:
     * supplies below target or expired, medications, water, food, batteries, generator fuel and cash, in that order.
     * [waterPerDayL] and [kcalPerDay] are 0 until someone is in the household.
     */
    fun shortfalls(
        days: Int,
        imperial: Boolean,
        inventory: List<ReadyInventoryItem>,
        members: List<ReadyMember>,
        medications: List<ReadyMedication>,
        waterPerDayL: Double,
        kcalPerDay: Double,
        batteries: List<BatteryNeed>,
        fuel: FuelNeed,
        cashTarget: Double,
        cashHave: Double,
        currency: String
    ): List<Shortfall> = buildList {
        fun volume(liters: Double) = ceil(if (imperial) liters / L_PER_GAL else liters)
        val volumeUnit = if (imperial) "gal" else "L"
        inventory.forEach { i ->
            val target = i.targetQty
            if (target != null && target > i.qty) {
                add(Shortfall(i.name, round(target - i.qty, 2), i.unit, i.category, "Below target", "supplies_low"))
            }
            if (i.qty > 0 && isExpired(i)) {
                add(Shortfall("${i.name} (replace expired)", i.qty, i.unit, i.category, "Expired ${i.expiryDate}", "supplies_expiring"))
            }
        }
        members.forEach { m ->
            medications.filter { it.memberId == m.id && it.perDay > 0 }.forEach { x ->
                val left = max(0.0, round(x.qty - x.perDay * (x.countedOn?.let { ReadyDateUtil.daysSinceIsoDate(it) } ?: 0L), 2))
                val short = ceil(x.perDay * days - left)
                if (short > 0) add(Shortfall("${x.name} (${m.name})", short, x.unit, "Medical", "$days-day supply", "household"))
            }
        }
        val water = round(waterPerDayL * days) - round(waterOnHandL(inventory))
        if (water > 0.5) add(Shortfall("Drinking water", volume(water), volumeUnit, "Water", "$days-day goal", "supplies_water"))
        val kcalHave = inventory.filter { !isExpired(it) && ReadyChoices.current.countsAs(it.category) == "food" }
            .sumOf { it.qty * (it.caloriesPerUnit ?: 0.0) }
        val food = round(kcalPerDay * days, 0) - round(kcalHave, 0)
        if (food > 500) {
            val householdDays = ceil(food / kcalPerDay).toInt()
            add(Shortfall("Shelf-stable food", ceil(food / 1000) * 1000, "kcal", "Food", "$days-day goal (~$householdDays household-days)", "supplies_food"))
        }
        batteries.filter { it.short > 0 }.forEach {
            add(Shortfall("${it.type} batteries", it.short.toDouble(), "pcs", "Batteries", "$days-day device runtime", "power"))
        }
        val fuelShort = fuel.needL - fuel.haveL
        if (fuel.planned && fuelShort > 0.5) {
            add(Shortfall("Generator fuel (stabilized)", volume(fuelShort), volumeUnit, "Fuel", "$days-day generator use", "power"))
        }
        val cash = max(0.0, cashTarget) - cashHave
        if (cash > 0) add(Shortfall("Emergency cash (small bills)", cash, currency, "Documents & Money", "Cash goal", "cash"))
    }
}
