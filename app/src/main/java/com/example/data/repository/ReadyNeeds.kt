package com.example.data.repository

import com.example.data.model.ReadyChoices
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Supply needs against stock, ported from the Hub's server/calc.mjs (computeNeeds, storedPower,
 * readiness) so the phone shows the same water, battery and stored-power numbers offline.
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

    data class StoredPower(
        val stations: Int,
        val usableWh: Double,
        val dailyWh: Double,
        val essentialDailyWh: Double,
        val solarWhPerDay: Double,
        /** Days the stations last from full on the essentials (or everything, when none are marked); null = nothing to run, +Inf = solar keeps up. */
        val essentialDaysFull: Double?
    )

    fun storedPower(stations: List<ReadyPowerStation>, loads: List<ReadyPowerLoad>, sunHours: Double = 4.0): StoredPower {
        val battery = loads.filter { !it.source.equals("generator", true) }
        var usable = 0.0
        var solar = 0.0
        for (s in stations) {
            val q = s.quantity.coerceAtLeast(1)
            usable += s.capacityWh * q * s.usablePercent / 100.0
            val panel = s.solarPanelW.coerceAtLeast(0.0)
            val cap = if (s.solarWatts > 0.0) s.solarWatts * q else panel
            solar += min(panel, cap) * sunHours * SOLAR_DERATE
        }
        fun daily(rows: List<ReadyPowerLoad>) = rows.sumOf { it.watts * min(24.0, it.hoursPerDay) * it.quantity.coerceAtLeast(1) }
        val dailyWh = daily(battery)
        val essentialWh = daily(battery.filter { it.essential })
        fun lasts(wh: Double, use: Double): Double? {
            if (use <= 0.0) return null
            val net = use - solar
            return if (net <= 0.0) Double.POSITIVE_INFINITY else wh / net
        }
        val days = lasts(usable, essentialWh) ?: lasts(usable, dailyWh)
        return StoredPower(stations.size, usable, dailyWh, essentialWh, solar, days)
    }

    data class PowerArea(val score: Double?, val detail: String)

    /** The Batteries (power) readiness area: mean of battery-type coverage and how many target days the stations last. */
    fun powerArea(
        devices: List<ReadyPowerDevice>,
        inventory: List<ReadyInventoryItem>,
        stations: List<ReadyPowerStation>,
        loads: List<ReadyPowerLoad>,
        targetDays: Int
    ): PowerArea {
        val parts = mutableListOf<Pair<Double, String>>()
        val bt = batteries(devices, inventory, targetDays).filter { it.need > 0 }
        if (bt.isNotEmpty()) {
            parts += bt.sumOf { it.coverage } / bt.size to "${bt.count { it.have >= it.need }}/${bt.size} battery types covered"
        }
        val st = storedPower(stations, loads)
        val d = st.essentialDaysFull
        if (st.stations > 0 && d != null) {
            parts += if (d.isInfinite()) 1.0 to "power stations kept up by solar"
            else min(1.0, d / targetDays) to "power stations last ${"%.1f".format(min(d, 999.0))} of $targetDays days"
        }
        if (parts.isEmpty()) {
            return PowerArea(null, if (st.stations > 0) "Add what you would run from your power station" else "Add your battery devices")
        }
        return PowerArea(parts.sumOf { it.first } / parts.size, parts.joinToString(" · ") { it.second })
    }
}
