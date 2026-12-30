package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.repository.ReadyNeeds
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyProgressBar
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyScoreColor
import com.example.ui.theme.LocalFieldsteadStatusColors
import org.json.JSONObject
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/*
 * "How long it lasts" on Power & batteries, and the editors of stations, generators and loads. The figures are
 * the Hub's (ReadyNeeds, from server/calc.mjs); the layout follows its Power page.
 */

internal val DUAL_FUELS = setOf("dual-fuel", "tri-fuel")

private fun fmtWh(wh: Double): String = when {
    wh >= 10_000 -> String.format(Locale.US, "%.1f kWh", wh / 1000)
    wh >= 1000 -> String.format(Locale.US, "%.2f kWh", wh / 1000)
    else -> "${wh.roundToInt()} Wh"
}

private fun fmtW(w: Double) = String.format(Locale.US, "%,d W", w.roundToInt())

private fun fmtFuel(liters: Double, imperial: Boolean): String =
    if (imperial) String.format(Locale.US, "%.1f gal", liters / ReadyNeeds.L_PER_GAL) else "${ReadyNeeds.plain(liters)} L"

private fun fmtDays(days: Double?): String = when {
    days == null -> "—"
    days.isInfinite() -> "∞"
    days >= 100 -> "100+"
    else -> ReadyNeeds.plain(days)
}

/** The cards of the "How long it lasts" tab. */
internal fun LazyListScope.powerPlanItems(
    stations: List<ReadyPowerStation>,
    generators: List<ReadyGenerator>,
    loads: List<ReadyPowerLoad>,
    inventory: List<ReadyInventoryItem>,
    stored: ReadyNeeds.StoredPower,
    days: Int,
    onDaysChange: (Int) -> Unit,
    settings: ReadyNeeds.PowerSettings,
    onSaveSettings: (JSONObject) -> Unit,
    isImperial: Boolean,
    onEditLoad: (ReadyPowerLoad) -> Unit,
    onShowStations: () -> Unit,
    onShowGenerators: () -> Unit
) {
    item(key = "plan_days") { DaysCard(days, onDaysChange) }
    item(key = "plan_stored") { StoredPowerCard(stations, loads, stored, days, settings, isImperial, onShowStations) }
    item(key = "plan_generator") {
        GeneratorCard(
            plan = remember(stored, generators, stations, loads, days) { ReadyNeeds.generatorPlan(stored, generators, stations, loads, days) },
            fuel = remember(stored, generators, inventory, days, settings) { ReadyNeeds.fuel(stored, generators, inventory, days, settings) },
            stored = stored, days = days, isImperial = isImperial, onShowGenerators = onShowGenerators
        )
    }
    item(key = "plan_loads") { WhatRunsOnWhatCard(loads, stored, onEditLoad) }
    item(key = "plan_settings") { PowerSettingsCard(settings, onSaveSettings) }
}

@Composable
private fun PlanCard(title: String, tag: String, content: @Composable ColumnScope.() -> Unit) {
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

@Composable
private fun ValueRow(label: String, value: String, strong: Boolean = false, dot: Color? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(dot))
            Spacer(Modifier.width(8.dp))
        }
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(
            value,
            style = if (strong) MaterialTheme.typography.titleLarge else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

@Composable
private fun DaysCard(days: Int, onDaysChange: (Int) -> Unit) {
    PlanCard("Calculate for", "power_plan_days") {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items((listOf(3, 7, 14, 30, 90) + days).distinct().sorted()) { d ->
                FilterChip(selected = days == d, onClick = { onDaysChange(d) }, label = { Text("$d days") })
            }
        }
    }
}

@Composable
private fun StoredPowerCard(
    stations: List<ReadyPowerStation>,
    loads: List<ReadyPowerLoad>,
    stored: ReadyNeeds.StoredPower,
    days: Int,
    settings: ReadyNeeds.PowerSettings,
    isImperial: Boolean,
    onShowStations: () -> Unit
) {
    val colors = LocalFieldsteadStatusColors.current
    var extra by rememberSaveable { mutableStateOf("") }
    val extraW = extra.toDoubleOrNull() ?: 0.0
    val sim = remember(stations, loads, days, settings, extraW) {
        if (extraW > 0) ReadyNeeds.storedPower(stations, loads, days, settings, extraW) else null
    }
    PlanCard("Stored power", "power_plan_stored") {
        if (stored.stations == 0) {
            Note("Add a power station or home battery to see how long it lasts.")
            TextButton(onClick = onShowStations) { Text("Go to stations") }
            return@PlanCard
        }
        if (stored.loads == 0) {
            Note("Add what you would run from it (set to Stored power) to see how many days it lasts.")
            return@PlanCard
        }
        // With a what-if, the card shows the simulated figures and compares them with today's setup.
        val st = sim ?: stored
        val shown = st.essentialDaysFull ?: st.daysFull
        val ratio = if (shown == null) 0.0 else (shown / days).coerceAtMost(1.0)
        ValueRow(
            if (st.essentialDaysFull != null) "Essentials last" else "Everything lasts",
            "${fmtDays(shown)} of $days days", strong = true
        )
        ReadyProgressBar(progress = ratio.toFloat(), color = readyScoreColor(ratio))
        if (st.essentialDaysFull != null) ValueRow("Everything, with optional loads", "${fmtDays(st.daysFull)} days")
        ValueRow("Everything, from today’s charge", "${fmtDays(st.daysNow)} days")
        if (st.generatorCharging > 0) {
            Note("Days above are without the generator. With generator recharging, it can keep going for all $days days as long as you have fuel.")
        }
        if (st.solarCoversEssential) {
            Note("Your panels recharge more than the essentials use on an average day. Cloudy days still drain it.", colors.ready)
        }

        val e = st.energy
        if (e.needWh > 0) {
            HorizontalDivider()
            ValueRow("Where the power comes from over $days days", fmtWh(e.needWh))
            val sources = listOf(
                Triple("Solar, used as it comes in", e.fromSolarWh, colors.warning),
                Triple("Stored charge (starting full)", e.fromStoredWh, colors.ready),
                Triple("Recharged from the generator (${fmtFuel(e.generatorFuelL, isImperial)} fuel)", e.fromGeneratorWh, colors.blue),
                Triple(if (st.generatorCharging > 0) "Not covered" else "Not covered (no station recharges from the generator)", e.unmetWh, colors.critical)
            ).filter { it.second > 0 }
            Row(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp))) {
                sources.forEach { (_, wh, color) -> Box(Modifier.weight((wh / e.needWh).toFloat().coerceAtLeast(0.001f)).fillMaxHeight().background(color)) }
            }
            sources.forEach { (label, wh, color) ->
                ValueRow(label, "${fmtWh(wh)} · ${(wh / e.needWh * 100).roundToInt()}%", dot = color)
            }
            if (st.generatorCharging > 0 && e.solarSavesL > 0) {
                Note("Solar saves about ${fmtFuel(e.solarSavesL, isImperial)} of generator fuel over $days days.", colors.ready)
            }
        }

        HorizontalDivider()
        ValueRow("Usable capacity", fmtWh(st.usableWh))
        ValueRow("Use per day (essentials / all)", "${fmtWh(st.essentialDailyWh)} / ${fmtWh(st.dailyWh)}")
        ValueRow("Solar back per day", fmtWh(st.solarWhPerDay))
        if (stations.none { it.solarPanelW > 0 } && stations.any { it.solarWatts > 0 }) {
            Note("Solar counts only the panels you own. Edit a station and fill in Panels (W).", colors.warning)
        }
        if (st.maxOutputW > 0 && st.allAtOnceW > st.maxOutputW) {
            Note("Everything at once draws ${fmtW(st.allAtOnceW)}, more than the ${fmtW(st.maxOutputW)} outlet limit. Stagger big loads.", colors.warning)
        }

        HorizontalDivider()
        NumberField("What if I add more panels? (W)", extra, tag = "power_extra_solar") { extra = it }
        if (sim == null) Note("Try extra panel watts to see the effect on days and fuel. Nothing is saved.")
        else {
            val base = stored.energy
            Note(
                "With ${fmtW(extraW)} more: solar ${fmtWh(base.fromSolarWh)} → ${fmtWh(e.fromSolarWh)}, " +
                    (if (st.generatorCharging > 0) "generator fuel ${fmtFuel(base.generatorFuelL, isImperial)} → ${fmtFuel(e.generatorFuelL, isImperial)} (saves ${fmtFuel(max(0.0, base.generatorFuelL - e.generatorFuelL), isImperial)})"
                    else "not covered ${fmtWh(base.unmetWh)} → ${fmtWh(e.unmetWh)}") +
                    ". Just a simulation: clear it to go back."
            )
        }
    }
}

@Composable
private fun GeneratorCard(
    plan: ReadyNeeds.GeneratorPlan?,
    fuel: ReadyNeeds.FuelNeed,
    stored: ReadyNeeds.StoredPower,
    days: Int,
    isImperial: Boolean,
    onShowGenerators: () -> Unit
) {
    PlanCard("Generator & fuel", "power_plan_generator") {
        if (plan == null) {
            Note("Add your generator to check what it can run at once and get a charging plan.")
            TextButton(onClick = onShowGenerators) { Text("Go to generators") }
        }
        if (fuel.planned) {
            if (fuel.daysCovered != null) {
                ValueRow("Stored fuel lasts about", "${fmtDays(fuel.daysCovered)} of $days days", strong = true)
                val ratio = (fuel.daysCovered / days).coerceAtMost(1.0)
                ReadyProgressBar(progress = ratio.toFloat(), color = readyScoreColor(ratio))
                if (fuel.stationL > 0) {
                    ValueRow("Running appliances", fmtFuel(fuel.applianceL, isImperial))
                    ValueRow("Recharging stations (what solar can’t cover)", fmtFuel(fuel.stationL, isImperial))
                }
                ValueRow("Fuel for $days days", fmtFuel(fuel.needL, isImperial))
            } else {
                Note("No fuel needed yet: set loads to run from the generator, let a station recharge from it, or set the fuel burn under Solar & fuel settings.")
            }
            ValueRow("Stored fuel (from Supplies)", fmtFuel(fuel.haveL, isImperial))
        }
        if (stored.generatorLoads > 0) {
            ValueRow("${stored.generatorLoads} generator load${if (stored.generatorLoads == 1) "" else "s"}, per day", fmtWh(stored.generatorDailyWh))
            ValueRow("All at once", fmtW(stored.generatorAllAtOnceW))
        }
        if (plan != null) {
            HorizontalDivider()
            Text("Running and charging plan for ${plan.name}", style = MaterialTheme.typography.titleSmall)
            if (plan.runningW > 0) {
                ValueRow("Output (running / starting)", "${fmtW(plan.runningW)} / ${fmtW(plan.surgeW)}")
                ValueRow("Left for charging (at 80%)", fmtW(plan.spareW))
            }
            plan.tips.forEachIndexed { i, tip -> Note("${i + 1}. $tip") }
        }
        Note("Never run a generator indoors or in a garage: carbon monoxide kills.", LocalFieldsteadStatusColors.current.warning)
    }
}

@Composable
private fun WhatRunsOnWhatCard(loads: List<ReadyPowerLoad>, stored: ReadyNeeds.StoredPower, onEditLoad: (ReadyPowerLoad) -> Unit) {
    PlanCard("What runs on what", "power_plan_loads") {
        if (loads.isEmpty()) {
            Note("Add the fridge, router, lights, medical devices… and choose whether each runs from stored power or the generator.")
            return@PlanCard
        }
        val (gen, battery) = loads.partition { it.source.equals("generator", true) }
        listOf("battery" to battery, "generator" to gen).forEach { (source, group) ->
            if (group.isEmpty()) return@forEach
            LoadGroupHeader(source, group)
            group.forEach { l ->
                Row(
                    Modifier.fillMaxWidth().clickable { onEditLoad(l) }.padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text((if (l.quantity > 1) "${l.quantity} × " else "") + l.name, style = MaterialTheme.typography.bodyMedium)
                        if (l.id in stored.tooBig) {
                            Note("More than any station’s ${fmtW(stored.maxOutputW)} output", LocalFieldsteadStatusColors.current.critical)
                        }
                    }
                    if (!l.essential) {
                        ReadyBadge("optional", ReadyTone.NEUTRAL)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text("${fmtWh(l.whPerDay)}/day", style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Note("Tap a load to change what it runs from.")
    }
}

@Composable
internal fun LoadGroupHeader(source: String, loads: List<ReadyPowerLoad>) {
    val generator = source == "generator"
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (generator) Icons.Filled.LocalGasStation else Icons.Filled.BatteryChargingFull, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.width(6.dp))
        Text(if (generator) "On the generator" else "On stored power", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Note("${fmtWh(loads.sumOf { it.whPerDay })}/day")
    }
}

@Composable
internal fun LoadCard(load: ReadyPowerLoad, tooBigFor: Double?, onEdit: () -> Unit, onDelete: () -> Unit) {
    val tone = when (load.priority.lowercase()) {
        "critical" -> ReadyTone.RED
        "important" -> ReadyTone.YELLOW
        else -> ReadyTone.NEUTRAL
    }
    ReadyCard(onClick = onEdit, modifier = Modifier.fillMaxWidth().testTag("power_load_card_${load.id}")) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            ReadyIconTile(if (load.source.equals("generator", true)) Icons.Filled.LocalGasStation else Icons.Filled.BatteryChargingFull, tone)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(load.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f, fill = false))
                    ReadyBadge(load.priority.uppercase(), tone)
                }
                Note((if (load.quantity > 1) "${load.quantity} × " else "") + "${fmtW(load.watts)} × ${ReadyNeeds.plain(load.hoursPerDay)} h/day = ${fmtWh(load.whPerDay)}/day")
                if (tooBigFor != null) Note("More than any station’s ${fmtW(tooBigFor)} output", LocalFieldsteadStatusColors.current.critical)
                if (load.notes.isNotBlank()) Note(load.notes)
            }
            IconButton(onClick = onEdit, modifier = Modifier.testTag("power_load_edit_${load.id}")) {
                Icon(Icons.Filled.Edit, contentDescription = "Edit load", modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.Delete, contentDescription = "Delete load", modifier = Modifier.size(18.dp))
            }
        }
    }
}

@Composable
private fun PowerSettingsCard(settings: ReadyNeeds.PowerSettings, onSave: (JSONObject) -> Unit) {
    var editing by remember { mutableStateOf(false) }
    PlanCard("Solar & fuel settings", "power_plan_settings") {
        ValueRow("Peak sun per day", "${num(settings.sunHours)} h")
        ValueRow("Fuel per kWh", "${num(settings.fuelLPerKwh)} L")
        ValueRow("Fuel burn × run time", "${num(settings.fuelLPerHour)} L/h × ${num(settings.generatorHoursPerDay)} h/day")
        Note("Fuel burn and run time are used only when no load is set to run from the generator.")
        TextButton(onClick = { editing = true }, modifier = Modifier.testTag("power_settings_edit")) { Text("Change") }
    }
    if (!editing) return
    var sun by remember { mutableStateOf(num(settings.sunHours)) }
    var perKwh by remember { mutableStateOf(num(settings.fuelLPerKwh)) }
    var perHour by remember { mutableStateOf(num(settings.fuelLPerHour)) }
    var hours by remember { mutableStateOf(num(settings.generatorHoursPerDay)) }
    EditorDialog("Solar & fuel settings", canSave = true, onDismiss = { editing = false }, onSave = {
        val d = ReadyNeeds.PowerSettings()
        onSave(
            JSONObject()
                .put("solar_sun_hours", (sun.toDoubleOrNull() ?: d.sunHours).coerceAtMost(24.0))
                .put("generator_l_per_kwh", perKwh.toDoubleOrNull() ?: d.fuelLPerKwh)
                .put("generator_l_per_hour", perHour.toDoubleOrNull() ?: d.fuelLPerHour)
                .put("generator_hours_per_day", (hours.toDoubleOrNull() ?: d.generatorHoursPerDay).coerceAtMost(24.0))
        )
        editing = false
    }) {
        NumberField("Peak sun hours per day", sun, tag = "power_sun_hours") { sun = it }
        Note("About 2 in a northern winter, 4 on average, 5–6 in a sunny summer. Panels give roughly 75% of their rating.")
        NumberField("Fuel per kWh (liters)", perKwh) { perKwh = it }
        Note("About 0.3–0.5 L/kWh for a small gasoline generator at moderate load.")
        NumberField("Fuel burn (liters per hour)", perHour) { perHour = it }
        NumberField("Run time per day (hours)", hours) { hours = it }
        Note("Typical 3–5 kW generator: 1–1.5 L/h at half load. Used only when no load runs from the generator.")
    }
}

// ---------------- Editors ----------------

/** A number as typed in a field: no thousands separator, no trailing ".0"; empty for null. */
private fun num(v: Double?): String = when {
    v == null -> ""
    v % 1.0 == 0.0 -> v.toLong().toString()
    else -> v.toString()
}

/** The number typed, or JSON null when the field is empty ("not known", as on the Hub). */
private fun jsonNum(text: String): Any = text.toDoubleOrNull() ?: JSONObject.NULL

@Composable
private fun NumberField(label: String, value: String, modifier: Modifier = Modifier.fillMaxWidth(), tag: String? = null, onChange: (String) -> Unit) =
    OutlinedTextField(
        value = value,
        onValueChange = { t -> onChange(t.replace(',', '.').filter { it.isDigit() || it == '.' }) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = if (tag != null) modifier.testTag(tag) else modifier
    )

@Composable
private fun NumberPair(a: String, av: String, onA: (String) -> Unit, b: String, bv: String, onB: (String) -> Unit) =
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        NumberField(a, av, Modifier.weight(1f), onChange = onA)
        NumberField(b, bv, Modifier.weight(1f), onChange = onB)
    }

@Composable
private fun TextFieldRow(label: String, value: String, tag: String? = null, error: Boolean = false, onChange: (String) -> Unit) =
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, isError = error,
        modifier = Modifier.fillMaxWidth().then(if (tag != null) Modifier.testTag(tag) else Modifier)
    )

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Choices(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Text(label, style = MaterialTheme.typography.labelMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (v, text) -> FilterChip(selected = selected == v, onClick = { onSelect(v) }, label = { Text(text) }) }
    }
}

@Composable
private fun <T> Presets(presets: List<T>, name: (T) -> String, onPick: (T) -> Unit) {
    Note("Pick a model to fill in typical values, then check them against the label on yours.")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(presets) { p -> SuggestionChip(onClick = { onPick(p) }, label = { Text(name(p)) }) }
    }
}

@Composable
private fun EditorDialog(title: String, canSave: Boolean, onDismiss: () -> Unit, onSave: () -> Unit, content: @Composable ColumnScope.() -> Unit) =
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp), content = content) },
        confirmButton = { Button(enabled = canSave, onClick = onSave, modifier = Modifier.testTag("power_editor_save")) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

@Composable
internal fun StationEditor(station: ReadyPowerStation?, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) {
    var name by remember { mutableStateOf(station?.name ?: "") }
    var model by remember { mutableStateOf(station?.model ?: "") }
    var capacity by remember { mutableStateOf(num(station?.capacityWh)) }
    var quantity by remember { mutableStateOf((station?.quantity ?: 1).toString()) }
    var output by remember { mutableStateOf(num(station?.maxWatts?.takeIf { it > 0 })) }
    var surge by remember { mutableStateOf(num(station?.surgeW)) }
    var usable by remember { mutableStateOf((station?.usablePercent ?: 85).toString()) }
    var charge by remember { mutableStateOf((station?.chargePct ?: 100).toString()) }
    var panels by remember { mutableStateOf(num(station?.solarPanelW?.takeIf { it > 0 })) }
    var solarInput by remember { mutableStateOf(num(station?.solarWatts?.takeIf { it > 0 })) }
    var fromGenerator by remember { mutableStateOf(station?.generatorCharging ?: false) }
    var acCharge by remember { mutableStateOf(num(station?.acChargeW)) }
    var chemistry by remember { mutableStateOf(station?.chemistry ?: "LiFePO4") }
    var location by remember { mutableStateOf(station?.location ?: "") }
    var notes by remember { mutableStateOf(station?.notes ?: "") }
    EditorDialog(
        if (station == null) "Add power station" else "Edit power station",
        canSave = name.isNotBlank() && (capacity.toDoubleOrNull() ?: 0.0) > 0,
        onDismiss = onDismiss,
        onSave = {
            onSave(
                JSONObject()
                    .put("name", name.trim())
                    .put("model", model.trim())
                    .put("capacity_wh", capacity.toDoubleOrNull() ?: 0.0)
                    .put("quantity", (quantity.toDoubleOrNull()?.toInt() ?: 1).coerceAtLeast(1))
                    .put("output_w", jsonNum(output))
                    .put("surge_w", jsonNum(surge))
                    .put("usable_percent", (usable.toDoubleOrNull()?.roundToInt() ?: 85).coerceIn(50, 100))
                    .put("charge_percent", (charge.toDoubleOrNull()?.roundToInt() ?: 100).coerceIn(0, 100))
                    .put("solar_panel_w", panels.toDoubleOrNull() ?: 0.0)
                    .put("solar_input_w", jsonNum(solarInput))
                    .put("generator_charging", fromGenerator)
                    .put("ac_charge_w", jsonNum(acCharge))
                    .put("chemistry", chemistry)
                    .put("location", location.trim())
                    .put("notes", notes.trim())
                    .apply { if (station == null) put("last_charged", ReadyDateUtil.todayIso()) }
            )
        }
    ) {
        if (station == null) Presets(STATION_PRESETS, { it.name }) { p ->
            name = p.name; model = p.name; capacity = num(p.capacityWh); output = num(p.outputW)
            surge = num(p.surgeW); solarInput = num(p.solarInputW); chemistry = "LiFePO4"
        }
        TextFieldRow("Name *", name, tag = "station_name") { name = it }
        TextFieldRow("Make and model", model) { model = it }
        NumberPair("Capacity (Wh) *", capacity, { capacity = it }, "How many", quantity) { quantity = it }
        NumberPair("Output (W)", output, { output = it }, "Surge (W)", surge) { surge = it }
        NumberPair("Charge now (%)", charge, { charge = it }, "Usable (%)", usable) { usable = it }
        Note("Usable: about 85% when running things from the AC outlets, 90–95% from USB/DC.")
        NumberPair("Panels (W)", panels, { panels = it }, "Max solar input (W)", solarInput) { solarInput = it }
        Note("Panels: total rated watts of the panels you would use with it. Leave empty if you have none.")
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recharge from the generator", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Switch(checked = fromGenerator, onCheckedChange = { fromGenerator = it }, modifier = Modifier.testTag("station_generator_charging"))
        }
        Note("What solar and its stored charge can’t cover is then counted as generator fuel.")
        NumberField("AC charging (W)", acCharge) { acCharge = it }
        Choices("Battery type", listOf("LiFePO4", "NMC", "lead-acid", "other").map { it to it }, chemistry) { chemistry = it }
        TextFieldRow("Location", location) { location = it }
        TextFieldRow("Notes", notes) { notes = it }
    }
}

@Composable
internal fun GeneratorEditor(generator: ReadyGenerator?, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) {
    var name by remember { mutableStateOf(generator?.name ?: "") }
    var model by remember { mutableStateOf(generator?.model ?: "") }
    var kind by remember { mutableStateOf(generator?.kind ?: "inverter") }
    var fuel by remember { mutableStateOf(generator?.fuelType ?: "gasoline") }
    var runsOn by remember { mutableStateOf(generator?.runsOn ?: "gasoline") }
    var running by remember { mutableStateOf(num(generator?.runningWatts?.takeIf { it > 0 })) }
    var surge by remember { mutableStateOf(num(generator?.startingWatts?.takeIf { it > 0 })) }
    var runningPropane by remember { mutableStateOf(num(generator?.runningWattsPropane)) }
    var surgePropane by remember { mutableStateOf(num(generator?.surgeWattsPropane)) }
    var tank by remember { mutableStateOf(num(generator?.tankLiters?.takeIf { it > 0 })) }
    var runtime by remember { mutableStateOf(num(generator?.runtimeHours?.takeIf { it > 0 })) }
    var lastRun by remember { mutableStateOf(generator?.lastRun ?: "") }
    var runEvery by remember { mutableStateOf(generator?.runEveryDays?.toString() ?: "") }
    var oilChanged by remember { mutableStateOf(generator?.oilChanged ?: "") }
    var location by remember { mutableStateOf(generator?.location ?: "") }
    var notes by remember { mutableStateOf(generator?.notes ?: "") }
    val dual = fuel in DUAL_FUELS
    EditorDialog(
        if (generator == null) "Add generator" else "Edit generator",
        canSave = name.isNotBlank() && !ReadyDateUtil.isBadDate(lastRun) && !ReadyDateUtil.isBadDate(oilChanged),
        onDismiss = onDismiss,
        onSave = {
            // With a single fuel it runs on that one, and the propane rating of a propane unit is its only rating.
            val propaneOnly = fuel == "propane"
            onSave(
                JSONObject()
                    .put("name", name.trim())
                    .put("model", model.trim())
                    .put("kind", kind)
                    .put("fuel", fuel)
                    .put("runs_on", if (dual) runsOn else fuel)
                    .put("running_w", jsonNum(running))
                    .put("surge_w", jsonNum(surge))
                    .put("running_w_propane", jsonNum(if (propaneOnly) running else runningPropane))
                    .put("surge_w_propane", jsonNum(if (propaneOnly) surge else surgePropane))
                    .put("tank_liters", tank.toDoubleOrNull() ?: 0.0)
                    .put("runtime_hours", runtime.toDoubleOrNull() ?: 0.0)
                    .put("last_run", lastRun.trim().ifBlank { null } ?: JSONObject.NULL)
                    .put("run_every_days", runEvery.trim().toIntOrNull()?.coerceAtLeast(0) ?: JSONObject.NULL)
                    .put("oil_changed", oilChanged.trim().ifBlank { null } ?: JSONObject.NULL)
                    .put("location", location.trim())
                    .put("notes", notes.trim())
            )
        }
    ) {
        if (generator == null) Presets(GENERATOR_PRESETS, { it.name }) { p ->
            name = p.name; model = p.name; kind = p.kind; fuel = p.fuel; runsOn = "gasoline"
            running = num(p.runningW); surge = num(p.surgeW)
            runningPropane = num(p.runningWPropane); surgePropane = num(p.surgeWPropane)
        }
        TextFieldRow("Name *", name, tag = "generator_name") { name = it }
        TextFieldRow("Make and model", model) { model = it }
        Choices("Type", listOf("inverter" to "Inverter", "conventional" to "Conventional"), kind) { kind = it }
        Choices("Fuel it takes", ReadyGenerator.FUELS.map { it to it }, fuel) { fuel = it }
        if (dual) {
            val fuels = listOf("gasoline", "propane") + if (fuel == "tri-fuel") listOf("natural gas") else emptyList()
            Choices("Fuel you will run it on", fuels.map { it to it }, runsOn) { runsOn = it }
        }
        NumberPair("Running (W)", running, { running = it }, "Starting (W)", surge) { surge = it }
        if (dual) {
            NumberPair("On propane: running", runningPropane, { runningPropane = it }, "On propane: starting", surgePropane) { surgePropane = it }
            Note("Leave the propane ratings empty to use 90% of the gasoline ones.")
        }
        NumberPair("Tank (L)", tank, { tank = it }, "Hours per tank", runtime) { runtime = it }
        TextFieldRow("Last run (YYYY-MM-DD)", lastRun, error = ReadyDateUtil.isBadDate(lastRun)) { lastRun = it }
        TextFieldRow("Test run every (days)", runEvery, tag = "generator_run_every") { runEvery = it }
        Note("Leave empty to follow your recurring task for it, or every 30 days without one. 0 = no reminders.")
        TextFieldRow("Oil changed (YYYY-MM-DD)", oilChanged, error = ReadyDateUtil.isBadDate(oilChanged)) { oilChanged = it }
        TextFieldRow("Storage location", location) { location = it }
        TextFieldRow("Notes (spark plug, oil grade, cords)", notes) { notes = it }
    }
}

@Composable
internal fun LoadEditor(load: ReadyPowerLoad?, onDismiss: () -> Unit, onSave: (JSONObject) -> Unit) {
    var name by remember { mutableStateOf(load?.name ?: "") }
    var watts by remember { mutableStateOf(num(load?.watts)) }
    var hours by remember { mutableStateOf(num(load?.hoursPerDay ?: 4.0)) }
    var quantity by remember { mutableStateOf((load?.quantity ?: 1).toString()) }
    var source by remember { mutableStateOf(if (load?.source.equals("generator", true)) "generator" else "battery") }
    var priority by remember { mutableStateOf(load?.priority?.lowercase() ?: "critical") }
    var notes by remember { mutableStateOf(load?.notes ?: "") }
    EditorDialog(
        if (load == null) "Add load" else "Edit load",
        canSave = name.isNotBlank() && watts.toDoubleOrNull() != null,
        onDismiss = onDismiss,
        onSave = {
            onSave(
                JSONObject()
                    .put("name", name.trim())
                    .put("watts", watts.toDoubleOrNull() ?: 0.0)
                    .put("hours_per_day", (hours.toDoubleOrNull() ?: 4.0).coerceIn(0.0, 24.0))
                    .put("quantity", (quantity.toDoubleOrNull()?.toInt() ?: 1).coerceAtLeast(1))
                    .put("source", source)
                    .put("priority", priority)
                    .put("essential", priority != "optional")
                    .put("notes", notes.trim())
            )
        }
    ) {
        if (load == null) Presets(APPLIANCE_PRESETS, { "${it.name} · ${num(it.watts)} W" }) { p ->
            name = p.name; watts = num(p.watts); hours = num(p.hoursPerDay)
            source = p.source; priority = if (p.essential) "critical" else "optional"
        }
        TextFieldRow("Appliance *", name, tag = "load_name") { name = it }
        Choices("Runs from", listOf("battery" to "Stored power", "generator" to "Generator"), source) { source = it }
        NumberPair("Watts *", watts, { watts = it }, "Hours per day", hours) { hours = it }
        Note("Fridge or freezer: use about a third of the label’s watts and 24 h.")
        NumberField("How many", quantity) { quantity = it }
        Choices("Priority", listOf("critical", "important", "optional").map { it to it.replaceFirstChar(Char::uppercase) }, priority) { priority = it }
        Note(if (priority == "optional") "Nice to have: left out of how long the essentials last." else "Essential: counted in how long the essentials last.")
        TextFieldRow("Notes", notes) { notes = it }
    }
}

// ---------------- Presets: the Hub's client/src/lib/powerStations.ts. Approximate manufacturer specs. ----------------

private class StationPreset(val name: String, val capacityWh: Double, val outputW: Double, val surgeW: Double?, val solarInputW: Double)

private val STATION_PRESETS = listOf(
    StationPreset("EcoFlow RIVER 2", 256.0, 300.0, 600.0, 110.0),
    StationPreset("EcoFlow RIVER 2 Max", 512.0, 500.0, 1000.0, 220.0),
    StationPreset("EcoFlow RIVER 2 Pro", 768.0, 800.0, 1600.0, 220.0),
    StationPreset("EcoFlow DELTA 2", 1024.0, 1800.0, 2700.0, 500.0),
    StationPreset("EcoFlow DELTA 2 Max", 2048.0, 2400.0, 4800.0, 1000.0),
    StationPreset("EcoFlow DELTA Pro", 3600.0, 3600.0, 7200.0, 1600.0),
    StationPreset("EcoFlow DELTA Pro 3", 4096.0, 4000.0, null, 2600.0),
    StationPreset("EcoFlow DELTA Pro Ultra (1 battery)", 6144.0, 7200.0, 10800.0, 5600.0),
    StationPreset("Jackery Explorer 1000 v2", 1070.0, 1500.0, 3000.0, 400.0),
    StationPreset("Bluetti AC180", 1152.0, 1800.0, 2700.0, 500.0),
    StationPreset("Anker SOLIX C1000", 1056.0, 1800.0, 2400.0, 600.0)
)

private class GeneratorPreset(
    val name: String, val kind: String, val fuel: String, val runningW: Double, val surgeW: Double,
    val runningWPropane: Double? = null, val surgeWPropane: Double? = null
)

private val GENERATOR_PRESETS = listOf(
    GeneratorPreset("Firman WH3300iE", "inverter", "dual-fuel", 3000.0, 3300.0, 2700.0, 2970.0),
    GeneratorPreset("Honda EU2200i", "inverter", "gasoline", 1800.0, 2200.0),
    GeneratorPreset("Honda EU3200i", "inverter", "gasoline", 2800.0, 3200.0),
    GeneratorPreset("Champion 3400 Dual Fuel Inverter", "inverter", "dual-fuel", 3100.0, 3400.0, 2790.0, 3060.0),
    GeneratorPreset("Westinghouse iGen4500DF", "inverter", "dual-fuel", 3700.0, 4500.0, 3400.0, 4050.0),
    GeneratorPreset("Westinghouse WGen7500DF", "conventional", "dual-fuel", 7500.0, 9500.0, 6750.0, 8550.0),
    GeneratorPreset("Predator 3500 Super Quiet Inverter", "inverter", "gasoline", 3000.0, 3500.0)
)

private class AppliancePreset(val name: String, val watts: Double, val hoursPerDay: Double, val essential: Boolean, val source: String)

private val APPLIANCE_PRESETS = listOf(
    AppliancePreset("Refrigerator", 60.0, 24.0, true, "battery"),
    AppliancePreset("Chest freezer", 35.0, 24.0, false, "battery"),
    AppliancePreset("Wi-Fi router + modem", 15.0, 24.0, true, "battery"),
    AppliancePreset("Phone charging", 10.0, 2.0, true, "battery"),
    AppliancePreset("LED lights", 10.0, 5.0, true, "battery"),
    AppliancePreset("Laptop", 50.0, 3.0, false, "battery"),
    AppliancePreset("CPAP (no humidifier)", 40.0, 8.0, true, "battery"),
    AppliancePreset("Box fan", 50.0, 6.0, false, "battery"),
    AppliancePreset("TV", 80.0, 3.0, false, "battery"),
    AppliancePreset("Microwave", 1100.0, 0.3, false, "generator"),
    AppliancePreset("Coffee maker", 900.0, 0.3, false, "generator"),
    AppliancePreset("Window A/C", 1000.0, 6.0, false, "generator"),
    AppliancePreset("Space heater", 1500.0, 4.0, false, "generator"),
    AppliancePreset("Well pump", 750.0, 1.0, true, "generator"),
    AppliancePreset("Sump pump", 800.0, 2.0, true, "generator"),
    AppliancePreset("Furnace blower", 600.0, 8.0, true, "generator"),
    AppliancePreset("Electric range burner", 1500.0, 1.0, false, "generator")
)
