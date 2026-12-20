package com.example.ui.screens

import com.example.data.model.SkillFields
import com.example.data.local.ReadyBuiltInReference
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ElectricalServices
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SolarPower
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.HouseholdSettings
import com.example.data.model.GuideCategory
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyReferenceCard
import com.example.data.model.ReadySkill
import com.example.data.model.SurvivalGuideEntity
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.OfflineReadyBadge
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyProgressBar
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun SubPageTopBar(title: String, onBack: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("subpage_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

// ---------------- 1. Power & Batteries Screen ----------------

private fun fmtHours(h: Double): String =
    if (h % 1.0 == 0.0) h.toInt().toString() else String.format(java.util.Locale.US, "%.1f", h)

/** Batteries needed per type for the chosen days against stock tagged with that type, as on the Hub's Power page. */
@Composable
private fun BatteryNeedsCard(
    needs: List<com.example.data.repository.ReadyNeeds.BatteryNeed>,
    days: Int,
    onDaysChange: (Int) -> Unit
) {
    val status = LocalFieldsteadStatusColors.current
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Batteries needed", style = MaterialTheme.typography.titleMedium)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(3, 7, 14, 30, 90).let { if (days in it) it else (it + days).sorted() }) { d ->
                    FilterChip(selected = days == d, onClick = { onDaysChange(d) }, label = { Text("$d days") })
                }
            }
            if (needs.isEmpty()) {
                Text(
                    "Add devices to see how many batteries you need.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                needs.forEach { b ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ReadyBadge(b.type, ReadyTone.NEUTRAL)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                "Need ${b.need} · have ${b.have}",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            if (b.short > 0) {
                                Text("${b.short} short", style = MaterialTheme.typography.labelMedium, color = status.critical)
                            } else {
                                Text("covered", style = MaterialTheme.typography.labelMedium, color = status.ready)
                            }
                        }
                        ReadyProgressBar(
                            progress = b.coverage.toFloat(),
                            color = when {
                                b.coverage >= 1.0 -> status.ready
                                b.coverage >= 0.5 -> status.warning
                                else -> status.critical
                            }
                        )
                    }
                }
                Text(
                    "Stock counts Supplies in a batteries category with this battery type set (expired stock is left out).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
fun PowerScreen(
    powerStations: List<ReadyPowerStation>,
    generators: List<ReadyGenerator>,
    powerLoads: List<ReadyPowerLoad>,
    powerDevices: List<ReadyPowerDevice>,
    onBack: () -> Unit,
    onCreateStation: (String, Double, Double, Int, Double, String) -> Unit,
    onUpdateStation: (Long, String, Double, Double, Int, Double, String) -> Unit,
    onUpdateStationCharge: (ReadyPowerStation, Int) -> Unit,
    onDeleteStation: (Long) -> Unit,
    onSaveGenerator: (Long?, String, String, Double, Double, Double, Double, String?, String?, String, String) -> Unit,
    onExerciseGenerator: (ReadyGenerator) -> Unit,
    onDeleteGenerator: (Long) -> Unit,
    onSavePowerLoad: (Long?, String, Double, Double, String, String, Int, String) -> Unit,
    onDeletePowerLoad: (Long) -> Unit,
    onCreateDevice: (String, String, Int, Int, String) -> Unit,
    onUpdateDevice: (Long, String, String, Int, Int, Double?, String) -> Unit,
    onDeleteDevice: (Long) -> Unit,
    inventory: List<com.example.data.model.ReadyInventoryItem> = emptyList(),
    targetDays: Int = 14,
    modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Days to work out battery needs for (the Hub's "Calculate for" on the Power page).
    var batteryDays by rememberSaveable(targetDays) { mutableIntStateOf(targetDays.coerceAtLeast(1)) }
    val batteryNeeds = remember(powerDevices, inventory, batteryDays) {
        com.example.data.repository.ReadyNeeds.batteries(powerDevices, inventory, batteryDays)
    }
    var showAdd by remember { mutableStateOf(false) }
    var editingStation by remember { mutableStateOf<ReadyPowerStation?>(null) }
    var editingGenerator by remember { mutableStateOf<ReadyGenerator?>(null) }
    var editingLoad by remember { mutableStateOf<ReadyPowerLoad?>(null) }
    var editingDevice by remember { mutableStateOf<ReadyPowerDevice?>(null) }

    // Same rules as the web Power page: only battery-sourced loads drain stored power,
    // and stored power is what is usable now (units × usable % × charge).
    val batteryLoads = remember(powerLoads) { powerLoads.filter { !it.source.equals("generator", true) } }
    val totalLoadWhPerDay = remember(batteryLoads) { batteryLoads.sumOf { it.whPerDay } }
    val criticalLoadWhPerDay = remember(batteryLoads) { batteryLoads.filter { it.essential }.sumOf { it.whPerDay } }
    val totalStoredWh = remember(powerStations) { powerStations.sumOf { it.usableWhNow } }
    val solarWhPerDay = remember(powerStations) { powerStations.sumOf { it.solarWhPerDay(4.0) } }
    val generatorLoadW = remember(powerLoads) {
        powerLoads.filter { it.source.equals("generator", true) }.sumOf { it.watts * it.quantity.coerceAtLeast(1) }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Power & batteries", onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = {
                    Text(
                        when (tab) {
                            0 -> "Add Station"
                            1 -> "Add Generator"
                            2 -> "Add Load"
                            else -> "Add Device"
                        }
                    )
                },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("power_add_fab")
            )
        }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
            ) {
                ScrollableTabRow(
                    selectedTabIndex = tab,
                    containerColor = MaterialTheme.colorScheme.surface,
                    edgePadding = 12.dp
                ) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Stations (${powerStations.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Generators (${generators.size})") })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Loads (${powerLoads.size})") })
                    Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Batteries (${powerDevices.size})") })
                }
                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    when (tab) {
                        0 -> {
                            if (powerStations.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        icon = Icons.Filled.SolarPower,
                                        title = "No power stations yet",
                                        subtitle = "Track portable LiFePO4 battery banks, charge level, and solar panel wattage.",
                                        actionLabel = "Add Station",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(powerStations, key = { it.id }) { st ->
                                    val tone = when {
                                        st.chargePct >= 75 -> ReadyTone.GREEN
                                        st.chargePct >= 40 -> ReadyTone.YELLOW
                                        else -> ReadyTone.RED
                                    }
                                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                ReadyIconTile(Icons.Filled.BatteryChargingFull, tone)
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(st.name, style = MaterialTheme.typography.titleMedium)
                                                    Text(
                                                        "${st.capacityWh.roundToInt()} Wh · ${st.maxWatts.roundToInt()} W max" +
                                                            if (st.solarWatts > 0) " · ${st.solarWatts.roundToInt()} W solar" else "",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    if (st.location.isNotBlank()) {
                                                        Text(st.location, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                                ReadyBadge("${st.chargePct}%", tone)
                                                IconButton(
                                                    onClick = { editingStation = st },
                                                    modifier = Modifier.testTag("station_edit_${st.id}")
                                                ) {
                                                    Icon(Icons.Filled.Edit, contentDescription = "Edit station", modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(onClick = { onDeleteStation(st.id) }) {
                                                    Icon(Icons.Filled.Delete, contentDescription = "Delete station", modifier = Modifier.size(18.dp))
                                                }
                                            }
                                            ReadyProgressBar(
                                                progress = st.chargePct / 100f,
                                                color = when (tone) {
                                                    ReadyTone.GREEN -> LocalFieldsteadStatusColors.current.ready
                                                    ReadyTone.YELLOW -> LocalFieldsteadStatusColors.current.warning
                                                    else -> LocalFieldsteadStatusColors.current.critical
                                                },
                                                height = 6.dp
                                            )
                                            var draftPct by remember(st.id, st.chargePct) { mutableStateOf(st.chargePct.toFloat()) }
                                            Slider(
                                                value = draftPct,
                                                onValueChange = { draftPct = it },
                                                onValueChangeFinished = {
                                                    val pct = draftPct.roundToInt()
                                                    if (pct != st.chargePct) onUpdateStationCharge(st, pct)
                                                },
                                                valueRange = 0f..100f
                                            )
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                val since = st.daysSinceCharged()
                                                ReadyBadge(
                                                    text = when {
                                                        since == null -> "Never logged a full charge"
                                                        since == 0L -> "Charged today"
                                                        else -> "Charged $since d ago"
                                                    },
                                                    tone = if (st.rechargeDue()) ReadyTone.YELLOW else ReadyTone.GREEN
                                                )
                                                Text(
                                                    "${st.usableWhNow.roundToInt()} Wh usable",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                Spacer(Modifier.weight(1f))
                                                if (st.chargePct < 100 || since != 0L) {
                                                    OutlinedButton(onClick = { onUpdateStationCharge(st, 100) }) {
                                                        Text("Fully charged")
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            if (generators.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        icon = Icons.Filled.LocalGasStation,
                                        title = "No generators logged",
                                        subtitle = "Track inverter or dual-fuel generators, running/surge watts, fuel tank capacity, and exercise runs.",
                                        actionLabel = "Add Generator",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(generators, key = { it.id }) { gen ->
                                    ReadyCard(
                                        onClick = { editingGenerator = gen },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("generator_card_${gen.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(16.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Row(verticalAlignment = Alignment.CenterVertically) {
                                                ReadyIconTile(Icons.Filled.LocalGasStation, ReadyTone.YELLOW)
                                                Spacer(modifier = Modifier.width(10.dp))
                                                Column(modifier = Modifier.weight(1f)) {
                                                    Text(gen.name, style = MaterialTheme.typography.titleMedium)
                                                    Text(
                                                        "${gen.runningWatts.roundToInt()} W run / ${gen.startingWatts.roundToInt()} W peak · ${gen.fuelType}",
                                                        style = MaterialTheme.typography.bodySmall,
                                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                                    )
                                                    val meta = listOfNotNull(
                                                        gen.tankLiters.takeIf { it > 0 }?.let { "${String.format(java.util.Locale.US, "%.1f", it)}L tank" },
                                                        gen.runtimeHours.takeIf { it > 0 }?.let { "${String.format(java.util.Locale.US, "%.1f", it)}h runtime" },
                                                        gen.location.takeIf { it.isNotBlank() }
                                                    ).joinToString(" · ")
                                                    if (meta.isNotBlank()) {
                                                        Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                    }
                                                }
                                                IconButton(
                                                    onClick = { editingGenerator = gen },
                                                    modifier = Modifier.testTag("generator_edit_${gen.id}")
                                                ) {
                                                    Icon(Icons.Filled.Edit, contentDescription = "Edit generator", modifier = Modifier.size(18.dp))
                                                }
                                                IconButton(onClick = { onDeleteGenerator(gen.id) }) {
                                                    Icon(Icons.Filled.Delete, contentDescription = "Delete generator", modifier = Modifier.size(18.dp))
                                                }
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                ReadyBadge(
                                                    text = gen.lastRun?.let { "Last run $it" } ?: "Never exercised",
                                                    tone = if (gen.lastRun != null) ReadyTone.GREEN else ReadyTone.YELLOW
                                                )
                                                if (!gen.oilChanged.isNullOrBlank()) {
                                                    ReadyBadge("Oil ${gen.oilChanged}", ReadyTone.NEUTRAL)
                                                }
                                                Spacer(Modifier.weight(1f))
                                                OutlinedButton(
                                                    onClick = { onExerciseGenerator(gen) },
                                                    modifier = Modifier.testTag("generator_exercise_${gen.id}")
                                                ) {
                                                    Icon(Icons.Filled.PlayArrow, null, modifier = Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text("Log Run")
                                                }
                                            }
                                            if (gen.notes.isNotBlank()) {
                                                Text(gen.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        2 -> {
                            item {
                                ReadyCard(modifier = Modifier.fillMaxWidth()) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text("Daily Power Budget", style = MaterialTheme.typography.titleSmall)
                                        Text(
                                            text = "On batteries: ${totalLoadWhPerDay.roundToInt()} Wh/day · Essentials: ${criticalLoadWhPerDay.roundToInt()} Wh/day",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        if (totalStoredWh > 0 && totalLoadWhPerDay > 0) {
                                            val days = totalStoredWh / totalLoadWhPerDay
                                            val critDays = if (criticalLoadWhPerDay > 0) totalStoredWh / criticalLoadWhPerDay else days
                                            Text(
                                                text = String.format(
                                                    java.util.Locale.US,
                                                    "Usable %.0f Wh covers %.1f days all loads (%.1f days essentials only)",
                                                    totalStoredWh, days, critDays
                                                ),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                        if (solarWhPerDay > 0) {
                                            val net = solarWhPerDay - criticalLoadWhPerDay
                                            Text(
                                                text = "Solar adds ~${solarWhPerDay.roundToInt()} Wh/day (4 sun-hours)" +
                                                    if (net >= 0) " — enough for essentials indefinitely" else " — essentials still use ${(-net).roundToInt()} Wh/day from storage",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (generatorLoadW > 0) {
                                            val maxGen = generators.maxOfOrNull { it.runningWatts } ?: 0.0
                                            Text(
                                                text = "Generator loads: ${generatorLoadW.roundToInt()} W at once" +
                                                    when {
                                                        generators.isEmpty() -> " — no generator listed"
                                                        generatorLoadW > maxGen -> " — over the largest generator's ${maxGen.roundToInt()} W running rating"
                                                        else -> ""
                                                    },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = if (generators.isEmpty() || generatorLoadW > maxGen) LocalFieldsteadStatusColors.current.critical
                                                else MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                            if (powerLoads.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        icon = Icons.Filled.ElectricalServices,
                                        title = "No power loads listed",
                                        subtitle = "List appliances (fridge, CPAP, router, lights) with watts & daily hours to calculate battery autonomy.",
                                        actionLabel = "Add Load",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(powerLoads, key = { it.id }) { load ->
                                    val tone = when (load.priority.lowercase()) {
                                        "critical" -> ReadyTone.RED
                                        "important" -> ReadyTone.YELLOW
                                        else -> ReadyTone.NEUTRAL
                                    }
                                    ReadyCard(
                                        onClick = { editingLoad = load },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("power_load_card_${load.id}")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            ReadyIconTile(Icons.Filled.Bolt, tone)
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(load.name, style = MaterialTheme.typography.titleSmall)
                                                    ReadyBadge(load.priority.uppercase(), tone)
                                                }
                                                Text(
                                                    (if (load.quantity > 1) "${load.quantity} × " else "") + "${load.watts.roundToInt()} W × ${String.format(java.util.Locale.US, "%.1f", load.hoursPerDay)} h/day = ${load.whPerDay.roundToInt()} Wh/day" + if (load.source == "generator") " · generator" else "",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (load.notes.isNotBlank()) {
                                                    Text(load.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            IconButton(
                                                onClick = { editingLoad = load },
                                                modifier = Modifier.testTag("power_load_edit_${load.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, contentDescription = "Edit load", modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeletePowerLoad(load.id) }) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete load", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            if (powerDevices.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        icon = Icons.Filled.BatteryChargingFull,
                                        title = "No battery devices logged",
                                        subtitle = "Track flashlights, radios, and headlamps so Ready knows your AA/AAA/CR123 needs.",
                                        actionLabel = "Add Device",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                item(key = "battery_needs") {
                                    BatteryNeedsCard(
                                        needs = batteryNeeds,
                                        days = batteryDays,
                                        onDaysChange = { batteryDays = it }
                                    )
                                }
                                items(powerDevices, key = { it.id }) { dev ->
                                    ReadyCard(
                                        onClick = { editingDevice = dev },
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(14.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            ReadyIconTile(Icons.Filled.BatteryChargingFull, ReadyTone.YELLOW)
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(dev.name, style = MaterialTheme.typography.titleSmall)
                                                Text(
                                                    "${dev.batteriesFor(batteryDays)}× ${dev.batteryType} for $batteryDays days · " +
                                                        "${if (dev.deviceCount > 1) "${dev.deviceCount} devices × " else ""}${dev.cellsPerDevice} per set · " +
                                                        "${fmtHours(dev.runtimeHours)} h/set · ${fmtHours(dev.hoursPerDay)} h/day" +
                                                        (if (dev.rechargeable) " · rechargeable" else ""),
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (dev.notes.isNotBlank()) {
                                                    Text(dev.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            IconButton(
                                                onClick = { editingDevice = dev },
                                                modifier = Modifier.testTag("device_edit_${dev.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, contentDescription = "Edit device", modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteDevice(dev.id) }) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete device", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Power Station Add / Edit Dialog
    if ((showAdd && tab == 0) || editingStation != null) {
        val target = editingStation
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var wh by remember(target?.id) { mutableStateOf(target?.capacityWh?.roundToInt()?.toString() ?: "1024") }
        var watts by remember(target?.id) { mutableStateOf(target?.maxWatts?.roundToInt()?.toString() ?: "1200") }
        var charge by remember(target?.id) { mutableStateOf(target?.chargePct?.toString() ?: "90") }
        var solar by remember(target?.id) { mutableStateOf(target?.solarWatts?.roundToInt()?.toString() ?: "200") }
        var loc by remember(target?.id) { mutableStateOf(target?.location ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingStation = null },
            title = { Text(if (target == null) "Add Power Station" else "Edit Power Station") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name (e.g. EcoFlow Delta)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = wh, onValueChange = { wh = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Wh") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = watts, onValueChange = { watts = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Max W") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = charge, onValueChange = { charge = it.filter { c -> c.isDigit() } }, label = { Text("Charge %") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = solar, onValueChange = { solar = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Solar W") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = loc, onValueChange = { loc = it }, label = { Text("Location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            val cap = wh.toDoubleOrNull() ?: 500.0
                            val maxW = watts.toDoubleOrNull() ?: 600.0
                            val pct = (charge.toIntOrNull() ?: 80).coerceIn(0, 100)
                            val sol = solar.toDoubleOrNull() ?: 0.0
                            if (target == null) {
                                onCreateStation(name, cap, maxW, pct, sol, loc)
                            } else {
                                onUpdateStation(target.id, name, cap, maxW, pct, sol, loc)
                            }
                            showAdd = false
                            editingStation = null
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingStation = null }) { Text("Cancel") } }
        )
    }

    // Generator Add / Edit Dialog
    if ((showAdd && tab == 1) || editingGenerator != null) {
        val target = editingGenerator
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var fuelType by remember(target?.id) { mutableStateOf(target?.fuelType ?: "dual-fuel") }
        var runningWatts by remember(target?.id) { mutableStateOf(target?.runningWatts?.roundToInt()?.toString() ?: "2000") }
        var startingWatts by remember(target?.id) { mutableStateOf(target?.startingWatts?.roundToInt()?.toString() ?: "2500") }
        var tankLiters by remember(target?.id) { mutableStateOf(target?.tankLiters?.toString() ?: "4.5") }
        var runtimeHours by remember(target?.id) { mutableStateOf(target?.runtimeHours?.toString() ?: "8") }
        var lastRun by remember(target?.id) { mutableStateOf(target?.lastRun ?: "") }
        var oilChanged by remember(target?.id) { mutableStateOf(target?.oilChanged ?: "") }
        var location by remember(target?.id) { mutableStateOf(target?.location ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }

        AlertDialog(
            onDismissRequest = { showAdd = false; editingGenerator = null },
            title = { Text(if (target == null) "Add Generator" else "Edit Generator") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name (e.g. Honda EU2200i) *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ReadyGenerator.FUELS) { f ->
                            FilterChip(selected = fuelType.equals(f, true), onClick = { fuelType = f }, label = { Text(f) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = runningWatts, onValueChange = { runningWatts = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Run W") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = startingWatts, onValueChange = { startingWatts = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Peak W") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = tankLiters, onValueChange = { tankLiters = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Tank (L)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = runtimeHours, onValueChange = { runtimeHours = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Runtime (h)") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = lastRun, onValueChange = { lastRun = it }, label = { Text("Last Run") }, placeholder = { Text("YYYY-MM-DD") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(value = oilChanged, onValueChange = { oilChanged = it }, label = { Text("Oil Changed") }, placeholder = { Text("YYYY-MM-DD") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Storage Location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (spark plug, oil grade, cords)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onSaveGenerator(
                            target?.id,
                            name,
                            fuelType,
                            runningWatts.toDoubleOrNull() ?: 0.0,
                            startingWatts.toDoubleOrNull() ?: 0.0,
                            tankLiters.toDoubleOrNull() ?: 0.0,
                            runtimeHours.toDoubleOrNull() ?: 0.0,
                            lastRun.ifBlank { null },
                            oilChanged.ifBlank { null },
                            location,
                            notes
                        )
                        showAdd = false
                        editingGenerator = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingGenerator = null }) { Text("Cancel") } }
        )
    }

    // Power Load Add / Edit Dialog
    if ((showAdd && tab == 2) || editingLoad != null) {
        val target = editingLoad
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var watts by remember(target?.id) { mutableStateOf(target?.watts?.roundToInt()?.toString() ?: "60") }
        var hoursPerDay by remember(target?.id) { mutableStateOf(target?.hoursPerDay?.toString() ?: "6") }
        var priority by remember(target?.id) { mutableStateOf(target?.priority ?: "critical") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        var quantity by remember(target?.id) { mutableStateOf((target?.quantity ?: 1).toString()) }
        var source by remember(target?.id) { mutableStateOf(target?.source ?: "battery") }

        AlertDialog(
            onDismissRequest = { showAdd = false; editingLoad = null },
            title = { Text(if (target == null) "Add Power Load" else "Edit Power Load") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Appliance / Load (e.g. Fridge, CPAP) *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = watts, onValueChange = { watts = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Watts") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = hoursPerDay, onValueChange = { hoursPerDay = it.filter { c -> c.isDigit() || c == '.' } }, label = { Text("Hours/day") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("critical", "important", "optional")) { p ->
                            FilterChip(selected = priority.equals(p, true), onClick = { priority = p }, label = { Text(p.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    Text(
                        if (priority == "optional") "Nice to have — left out of the essentials runtime" else "Essential — counted in the essentials runtime",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(value = quantity, onValueChange = { quantity = it.filter { c -> c.isDigit() } }, label = { Text("Quantity") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Runs from", style = MaterialTheme.typography.labelMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("battery" to "Stored power", "generator" to "Generator").forEach { (v, label) ->
                            FilterChip(selected = source == v, onClick = { source = v }, label = { Text(label) })
                        }
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank(),
                    onClick = {
                        onSavePowerLoad(
                            target?.id,
                            name,
                            watts.toDoubleOrNull() ?: 0.0,
                            hoursPerDay.toDoubleOrNull() ?: 1.0,
                            priority,
                            notes,
                            quantity.toIntOrNull()?.coerceAtLeast(1) ?: 1,
                            source
                        )
                        showAdd = false
                        editingLoad = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingLoad = null }) { Text("Cancel") } }
        )
    }

    // Battery Device Add / Edit Dialog
    if ((showAdd && tab == 3) || editingDevice != null) {
        val target = editingDevice
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var batType by remember(target?.id) { mutableStateOf(target?.batteryType ?: "AA") }
        var cells by remember(target?.id) { mutableStateOf(target?.cellsPerDevice?.toString() ?: "2") }
        var qty by remember(target?.id) { mutableStateOf(target?.deviceCount?.toString() ?: "1") }
        var watts by remember(target?.id) { mutableStateOf(target?.watts?.toString() ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingDevice = null },
            title = { Text(if (target == null) "Add Battery Device" else "Edit Battery Device") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Device (e.g. Headlamp)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = batType, onValueChange = { batType = it }, label = { Text("Battery type (AA, AAA, 18650, D)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = cells, onValueChange = { cells = it.filter { c -> c.isDigit() } }, label = { Text("Cells each") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                        OutlinedTextField(value = qty, onValueChange = { qty = it.filter { c -> c.isDigit() } }, label = { Text("Qty") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(
                        value = watts,
                        onValueChange = { watts = it.filter { c -> c.isDigit() || c == '.' } },
                        label = { Text("Draw Watts (optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (name.isNotBlank()) {
                            if (target == null) {
                                onCreateDevice(name, batType, cells.toIntOrNull() ?: 2, qty.toIntOrNull() ?: 1, notes)
                            } else {
                                onUpdateDevice(target.id, name, batType, cells.toIntOrNull() ?: 2, qty.toIntOrNull() ?: 1, watts.toDoubleOrNull(), notes)
                            }
                            showAdd = false
                            editingDevice = null
                        }
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingDevice = null }) { Text("Cancel") } }
        )
    }
}

// ---------------- 2. Skills Screen ----------------

@Composable
fun SkillsScreen(
    skills: List<ReadySkill>,
    onBack: () -> Unit,
    onCycleLevel: (ReadySkill) -> Unit,
    onSaveSkill: (Long?, SkillFields) -> Unit,
    onDeleteSkill: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var showAdd by remember { mutableStateOf(false) }
    var editingSkill by remember { mutableStateOf<ReadySkill?>(null) }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Skills", onBack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("Add Skill") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("skills_add_fab")
            )
        }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (skills.isEmpty()) {
                    item {
                        FieldEmptyState(
                            icon = Icons.Filled.School,
                            title = "No preparedness skills yet",
                            subtitle = "Track CPR, water purification, radio operation, utility shutoffs, and generator use. Tap any skill to update proficiency.",
                            actionLabel = "Add Skill",
                            onAction = { showAdd = true }
                        )
                    }
                } else {
                    items(skills, key = { it.id }) { sk ->
                        val tone = when {
                            sk.atTarget -> ReadyTone.GREEN
                            sk.levelNum > 0 -> ReadyTone.YELLOW
                            else -> ReadyTone.NEUTRAL
                        }
                        ReadyCard(
                            onClick = { onCycleLevel(sk) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.School, tone)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(sk.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        listOfNotNull(
                                            sk.category,
                                            sk.who.takeIf { it.isNotBlank() },
                                            if (sk.atTarget) "at target" else "target ${sk.targetLevel}/5",
                                            sk.lastPracticed?.let { "practiced $it" }
                                        ).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (sk.notes.isNotBlank()) {
                                        Text(sk.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    if (sk.resources.isNotBlank()) {
                                        Text("Resources: ${sk.resources}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                ReadyBadge(sk.levelLabel, tone)
                                IconButton(
                                    onClick = { editingSkill = sk },
                                    modifier = Modifier.testTag("skill_edit_${sk.id}")
                                ) {
                                    Icon(Icons.Filled.Edit, contentDescription = "Edit skill", modifier = Modifier.size(18.dp))
                                }
                                IconButton(onClick = { onDeleteSkill(sk.id) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Delete skill", modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd || editingSkill != null) {
        val target = editingSkill
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var cat by remember(target?.id) { mutableStateOf(target?.category ?: "First Aid") }
        var level by remember(target?.id) { mutableStateOf(target?.levelNum ?: 0) }
        var targetLevel by remember(target?.id) { mutableStateOf(target?.targetLevel ?: 3) }
        var who by remember(target?.id) { mutableStateOf(target?.who ?: "") }
        var resources by remember(target?.id) { mutableStateOf(target?.resources ?: "") }
        var lastPracticed by remember(target?.id) { mutableStateOf(target?.lastPracticed ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingSkill = null },
            title = { Text(if (target == null) "Add Skill" else "Edit Skill") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Skill (e.g. Stop the Bleed / Gas shutoff)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = cat, onValueChange = { cat = it }, label = { Text("Category") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Text("Level: ${ReadySkill.LEVEL_NAMES[level]}", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items((0..5).toList()) { lv ->
                            FilterChip(selected = level == lv, onClick = { level = lv }, label = { Text("$lv") })
                        }
                    }
                    Text("Target: ${ReadySkill.LEVEL_NAMES[targetLevel]}", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items((0..5).toList()) { lv ->
                            FilterChip(selected = targetLevel == lv, onClick = { targetLevel = lv }, label = { Text("$lv") })
                        }
                    }
                    OutlinedTextField(value = who, onValueChange = { who = it }, label = { Text("Who has it") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = resources, onValueChange = { resources = it }, label = { Text("Courses, books, videos") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = lastPracticed,
                        onValueChange = { lastPracticed = it },
                        label = { Text("Last practiced (YYYY-MM-DD)") },
                        placeholder = { Text("2026-12-15") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onSaveSkill(
                            target?.id,
                            SkillFields(name, cat, level, targetLevel, who, resources, lastPracticed.trim().ifBlank { null }, notes)
                        )
                        showAdd = false
                        editingSkill = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingSkill = null }) { Text("Cancel") } }
        )
    }
}

// ---------------- 3. Shopping Screen ----------------

@Composable
fun ShoppingScreen(
    shoppingLists: List<ReadyListWithItems>,
    onBack: () -> Unit,
    onAddShortfalls: () -> Unit,
    onToggleItem: (ReadyListItem) -> Unit,
    onUpdateItem: (Long, String, Double, String, String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onAddItem: (Long, String, String, String) -> Unit,
    onCreateShoppingList: () -> Unit,
    modifier: Modifier = Modifier
) {
    var quickItem by rememberSaveable { mutableStateOf("") }
    var editingItem by remember { mutableStateOf<ReadyListItem?>(null) }
    val primaryList = shoppingLists.firstOrNull()
    var confirmClear by remember { mutableStateOf(false) }
    val boughtToClear = shoppingLists.flatMap { it.items }.filter { it.checked }
    if (confirmClear && boughtToClear.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Remove ${boughtToClear.size} bought items?") },
            text = { Text("Remember to update quantities in Supplies.") },
            confirmButton = {
                TextButton(onClick = {
                    boughtToClear.forEach { onDeleteItem(it.id) }
                    confirmClear = false
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } }
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Shopping", onBack) }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            ReadyIconTile(Icons.Filled.ShoppingCart, ReadyTone.ACCENT)
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Fill from supply shortfalls", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Adds any inventory items below target quantity (works offline).",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Button(
                                onClick = onAddShortfalls,
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                ),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Add")
                            }
                        }
                    }
                }

                if (primaryList == null) {
                    item {
                        FieldEmptyState(
                            icon = Icons.Filled.ShoppingCart,
                            title = "No shopping list yet",
                            subtitle = "Create a preparedness shopping list or pull shortfalls directly from Supplies.",
                            actionLabel = "Create Shopping List",
                            onAction = onCreateShoppingList
                        )
                    }
                } else {
                    item {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = quickItem,
                                onValueChange = { quickItem = it },
                                placeholder = { Text("Quick-add item to buy…") },
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            Button(
                                onClick = {
                                    if (quickItem.isNotBlank()) {
                                        onAddItem(primaryList.list.id, quickItem, "", "normal")
                                        quickItem = ""
                                    }
                                },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Add") }
                        }
                    }

                    val allItems = shoppingLists.flatMap { it.items }.sortedBy { it.checked }
                    val boughtItems = allItems.filter { it.checked }
                    if (boughtItems.isNotEmpty()) {
                        item(key = "clear_bought") {
                            OutlinedButton(
                                onClick = { confirmClear = true },
                                shape = RoundedCornerShape(10.dp)
                            ) { Text("Clear ${boughtItems.size} bought") }
                        }
                    }
                    if (allItems.isEmpty()) {
                        item {
                            Text(
                                text = "Shopping list is empty.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 12.dp)
                            )
                        }
                    } else {
                        items(allItems, key = { it.id }) { item ->
                            ReadyCard(
                                onClick = { onToggleItem(item) },
                                cornerRadius = 12.dp,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = if (item.checked) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                                        contentDescription = null,
                                        tint = if (item.checked) LocalFieldsteadStatusColors.current.ready else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        val qtyLabel = if (item.qty != 1.0 || item.unit.isNotBlank()) {
                                            val q = if (item.qty % 1.0 == 0.0) item.qty.toLong().toString() else item.qty.toString()
                                            " ($q ${item.unit})".trimEnd()
                                        } else ""
                                        Text(
                                            text = item.name + qtyLabel,
                                            style = MaterialTheme.typography.titleSmall,
                                            textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None,
                                            color = if (item.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                                        )
                                        if (item.notes.isNotBlank()) {
                                            Text(item.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    IconButton(
                                        onClick = { editingItem = item },
                                        modifier = Modifier.testTag("shopping_edit_${item.id}")
                                    ) {
                                        Icon(Icons.Filled.Edit, contentDescription = "Edit item", modifier = Modifier.size(18.dp))
                                    }
                                    IconButton(onClick = { onDeleteItem(item.id) }) {
                                        Icon(Icons.Filled.Delete, contentDescription = "Remove", modifier = Modifier.size(18.dp))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    editingItem?.let { item ->
        var name by remember(item.id) { mutableStateOf(item.name) }
        var qty by remember(item.id) { mutableStateOf(if (item.qty % 1.0 == 0.0) item.qty.toLong().toString() else item.qty.toString()) }
        var unit by remember(item.id) { mutableStateOf(item.unit) }
        var priority by remember(item.id) { mutableStateOf(item.priority) }
        var notes by remember(item.id) { mutableStateOf(item.notes) }
        AlertDialog(
            onDismissRequest = { editingItem = null },
            title = { Text("Edit Shopping Item") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Item *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = qty,
                            onValueChange = { qty = it.filter { c -> c.isDigit() || c == '.' } },
                            label = { Text("Qty") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = unit,
                            onValueChange = { unit = it },
                            label = { Text("Unit") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("critical", "high", "normal", "low")) { p ->
                            FilterChip(selected = priority.equals(p, true), onClick = { priority = p }, label = { Text(p.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onUpdateItem(item.id, name, qty.toDoubleOrNull() ?: 1.0, unit, notes, priority)
                        editingItem = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingItem = null }) { Text("Cancel") } }
        )
    }
}

// ---------------- 4. Field Tools, Calculators & Offline Guides ----------------

@Composable
fun FieldToolsScreen(
    guides: List<SurvivalGuideEntity>,
    referenceCards: List<ReadyReferenceCard>,
    householdSettings: HouseholdSettings = HouseholdSettings(),
    metrics: ReadyDashboardMetrics? = null,
    powerStations: List<ReadyPowerStation> = emptyList(),
    waypoints: List<com.example.data.model.ReadyWaypoint> = emptyList(),
    onQuickSaveWaypoint: (name: String, kind: String, lat: Double, lng: Double, notes: String) -> Unit = { _, _, _, _, _ -> },
    onBack: () -> Unit,
    onOpenGuide: (String) -> Unit,
    onToggleBookmark: (SurvivalGuideEntity) -> Unit,
    onCreateReferenceCard: (String, String, String) -> Unit,
    onUpdateReferenceCard: (Long, String, String, String) -> Unit,
    onDeleteReferenceCard: (Long) -> Unit,
    modifier: Modifier = Modifier,
    planSettings: com.example.data.model.ReadyPlanSettings = com.example.data.model.ReadyPlanSettings(),
    meetingPoints: List<com.example.data.model.ReadyMeetingPoint> = emptyList(),
    vehicles: List<com.example.data.model.ReadyVehicle> = emptyList()
) {
    var selectedTab by rememberSaveable { mutableIntStateOf(0) } // 0 = Manuals, 1 = Cards, 2 = Calculators, 3 = Sensors
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedGuideFilter by rememberSaveable { mutableStateOf(GUIDE_FILTER_ALL) }
    var selectedCalcFilterName by rememberSaveable { mutableStateOf(FieldCalculatorFilter.ALL.name) }
    val selectedCalcFilter = remember(selectedCalcFilterName) {
        FieldCalculatorFilter.entries.firstOrNull { it.name == selectedCalcFilterName } ?: FieldCalculatorFilter.ALL
    }

    var showAddCardDialog by remember { mutableStateOf(false) }
    var editingCard by remember { mutableStateOf<ReadyReferenceCard?>(null) }

    val manualsListState = rememberLazyListState()
    val cardsListState = rememberLazyListState()
    val calculatorsListState = rememberLazyListState()
    val sensorsListState = rememberLazyListState()

    val filteredGuides = remember(guides, searchQuery, selectedGuideFilter) {
        val query = searchQuery.trim().lowercase()
        guides.filter { guide ->
            val matchesCategory = when (selectedGuideFilter) {
                GUIDE_FILTER_ALL -> true
                GUIDE_FILTER_SAVED -> guide.isBookmarked
                else -> guide.category == selectedGuideFilter
            }
            val matchesSearch = query.isEmpty() ||
                guide.title.lowercase().contains(query) ||
                guide.subtitle.lowercase().contains(query) ||
                guide.keyRulesEncoded.lowercase().contains(query) ||
                guide.stepsEncoded.lowercase().contains(query) ||
                guide.quickRefEncoded.lowercase().contains(query)
            matchesCategory && matchesSearch
        }
    }

    val filteredBuiltInCards = remember(searchQuery) {
        val query = searchQuery.trim().lowercase()
        ReadyBuiltInReference.CARDS.filter { card ->
            query.isEmpty() || card.title.lowercase().contains(query) || card.body.lowercase().contains(query)
        }
    }

    val filteredCards = remember(referenceCards, searchQuery) {
        val query = searchQuery.trim().lowercase()
        referenceCards.filter { card ->
            query.isEmpty() ||
                card.title.lowercase().contains(query) ||
                card.body.lowercase().contains(query)
        }
    }

    // Smoothly collapses the top controls (tabs + search + filter chips) on scroll down
    // and glides them back into view on scroll up or top-bar tap.
    var maxHeaderHeightPx by remember { mutableFloatStateOf(0f) }
    var headerOffsetPx by remember { mutableFloatStateOf(0f) }
    val coroutineScope = rememberCoroutineScope()
    var expandJob by remember { mutableStateOf<Job?>(null) }

    fun expandHeaderSmoothly() {
        expandJob?.cancel()
        expandJob = coroutineScope.launch {
            animate(
                initialValue = headerOffsetPx,
                targetValue = 0f,
                animationSpec = spring(stiffness = Spring.StiffnessMediumLow)
            ) { value, _ ->
                headerOffsetPx = value
            }
        }
    }

    LaunchedEffect(selectedTab) {
        expandHeaderSmoothly()
    }

    val activeListState = when (selectedTab) {
        0 -> manualsListState
        1 -> cardsListState
        2 -> calculatorsListState
        else -> sensorsListState
    }

    val nestedScrollConnection = remember(activeListState) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val dy = available.y
                if (dy == 0f || maxHeaderHeightPx <= 1f) return Offset.Zero

                if (dy < 0f) {
                    val canScrollDown = activeListState.canScrollForward ||
                        activeListState.firstVisibleItemIndex > 0 ||
                        activeListState.firstVisibleItemScrollOffset > 0
                    if (!canScrollDown && headerOffsetPx >= 0f) return Offset.Zero
                }

                expandJob?.cancel()
                val newOffset = (headerOffsetPx + dy).coerceIn(-maxHeaderHeightPx, 0f)
                val consumedY = newOffset - headerOffsetPx
                headerOffsetPx = newOffset
                return Offset(0f, consumedY)
            }
        }
    }

    val collapseFraction = if (maxHeaderHeightPx > 1f) {
        (-headerOffsetPx / maxHeaderHeightPx).coerceIn(0f, 1f)
    } else {
        0f
    }
    val isHeaderCollapsed = collapseFraction > 0.35f

    val compactSubtitle = when (selectedTab) {
        0 -> {
            val filterLabel = when (selectedGuideFilter) {
                GUIDE_FILTER_ALL -> "All"
                GUIDE_FILTER_SAVED -> "Saved"
                else -> GuideCategory.entries.firstOrNull { it.name == selectedGuideFilter }?.label ?: "Filtered"
            }
            if (searchQuery.isNotBlank()) "Manuals · \"${searchQuery.trim()}\" (${filteredGuides.size})"
            else "Field Manuals · $filterLabel (${filteredGuides.size})"
        }
        1 -> if (searchQuery.isNotBlank()) "Cards · \"${searchQuery.trim()}\" (${filteredBuiltInCards.size + filteredCards.size})"
        else "Reference cards (${filteredBuiltInCards.size + filteredCards.size})"
        2 -> "Calculators · ${selectedCalcFilter.label}"
        else -> "Compass & Offline GPS"
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = {
            FieldToolsTopBar(
                isCollapsed = isHeaderCollapsed,
                compactSubtitle = compactSubtitle,
                isCalculatorsTab = selectedTab == 2,
                onBack = onBack,
                onExpandHeader = { expandHeaderSmoothly() }
            )
        },
        floatingActionButton = {
            if (selectedTab == 1) {
                ExtendedFloatingActionButton(
                    onClick = { showAddCardDialog = true },
                    icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                    text = { Text("Add Card") },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.testTag("reference_card_add_fab")
                )
            }
        }
    ) { inner ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner)
                .nestedScroll(nestedScrollConnection)
        ) {
            // Collapsible Top Section: smoothly reduces in height to 0dp as the user scrolls
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clipToBounds()
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val naturalHeight = placeable.height
                        if (maxHeaderHeightPx != naturalHeight.toFloat()) {
                            maxHeaderHeightPx = naturalHeight.toFloat()
                            if (headerOffsetPx < -naturalHeight.toFloat()) {
                                headerOffsetPx = -naturalHeight.toFloat()
                            }
                        }
                        val clamped = headerOffsetPx.coerceIn(-naturalHeight.toFloat(), 0f)
                        val visibleHeight = (naturalHeight + clamped.roundToInt()).coerceIn(0, naturalHeight)
                        layout(placeable.width, visibleHeight) {
                            placeable.placeRelative(0, clamped.roundToInt())
                        }
                    }
                    .graphicsLayer { alpha = (1f - collapseFraction * 0.35f).coerceIn(0f, 1f) }
            ) {
                Surface(
                    color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .widthIn(max = 840.dp)
                            .align(Alignment.TopCenter)
                    ) {
                        ScrollableTabRow(
                            selectedTabIndex = selectedTab,
                            edgePadding = 8.dp,
                            containerColor = Color.Transparent,
                            contentColor = MaterialTheme.colorScheme.primary
                        ) {
                            Tab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = {
                                    Text(
                                        text = "Manuals (${guides.size})",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("guides_tab_manuals")
                            )
                            Tab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = {
                                    Text(
                                        text = "Cards (${referenceCards.size})",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("guides_tab_reference_cards")
                            )
                            Tab(
                                selected = selectedTab == 2,
                                onClick = { selectedTab = 2 },
                                text = {
                                    Text(
                                        text = "Calculators",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("guides_tab_calculators")
                            )
                            Tab(
                                selected = selectedTab == 3,
                                onClick = { selectedTab = 3 },
                                text = {
                                    Text(
                                        text = "Compass & GPS",
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                },
                                modifier = Modifier.testTag("guides_tab_sensors")
                            )
                        }

                        if (selectedTab == 0 || selectedTab == 1) {
                            Spacer(modifier = Modifier.height(8.dp))
                            GuidesSearchField(
                                searchQuery = searchQuery,
                                onSearchQueryChange = { searchQuery = it },
                                placeholderText = if (selectedTab == 0) {
                                    "Search offline manuals, steps, dosages…"
                                } else {
                                    "Search household reference cards…"
                                },
                                modifier = Modifier.padding(horizontal = 16.dp)
                            )
                            if (selectedTab == 0) {
                                Spacer(modifier = Modifier.height(6.dp))
                                GuidesCategoryFilterRow(
                                    guides = guides,
                                    selectedFilter = selectedGuideFilter,
                                    onSelectFilter = { selectedGuideFilter = it }
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        } else if (selectedTab == 2) {
                            Spacer(modifier = Modifier.height(6.dp))
                            LazyRow(
                                modifier = Modifier.fillMaxWidth(),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(FieldCalculatorFilter.entries) { filter ->
                                    FilterChip(
                                        selected = selectedCalcFilter == filter,
                                        onClick = { selectedCalcFilterName = filter.name },
                                        label = { Text(filter.label) },
                                        modifier = Modifier.testTag("calc_filter_${filter.name.lowercase()}"),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                            selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                        }

                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    }
                }
            }

            // Scrollable Content Area — gets ~90% of viewport once header collapses
            when (selectedTab) {
                0 -> GuidesManualsList(
                    guides = filteredGuides,
                    listState = manualsListState,
                    onOpenGuide = onOpenGuide,
                    onToggleBookmark = onToggleBookmark,
                    onResetFilters = {
                        searchQuery = ""
                        selectedGuideFilter = GUIDE_FILTER_ALL
                    },
                    modifier = Modifier.weight(1f)
                )
                1 -> ReferenceCardsList(
                    cards = filteredCards,
                    builtInCards = filteredBuiltInCards,
                    listState = cardsListState,
                    onEdit = { editingCard = it },
                    onDelete = onDeleteReferenceCard,
                    onAddCard = { showAddCardDialog = true },
                    modifier = Modifier.weight(1f)
                )
                2 -> OfflineCalculatorsPane(
                    householdSettings = householdSettings,
                    metrics = metrics,
                    powerStations = powerStations,
                    selectedFilter = selectedCalcFilter,
                    listState = calculatorsListState,
                    modifier = Modifier.weight(1f),
                    planSettings = planSettings,
                    meetingPoints = meetingPoints,
                    vehicles = vehicles
                )
                else -> OfflineFieldSensorsPane(
                    waypoints = waypoints,
                    householdSettings = householdSettings,
                    listState = sensorsListState,
                    onQuickSaveWaypoint = onQuickSaveWaypoint,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }

    if (showAddCardDialog || editingCard != null) {
        val target = editingCard
        ReferenceCardEditorDialog(
            initial = target,
            onDismiss = { showAddCardDialog = false; editingCard = null },
            onSave = { title, icon, body ->
                if (target == null) {
                    onCreateReferenceCard(title, icon, body)
                } else {
                    onUpdateReferenceCard(target.id, title, icon, body)
                }
                showAddCardDialog = false
                editingCard = null
            }
        )
    }
}

@Composable
private fun FieldToolsTopBar(
    isCollapsed: Boolean,
    compactSubtitle: String,
    isCalculatorsTab: Boolean,
    onBack: () -> Unit,
    onExpandHeader: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("subpage_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = isCollapsed, onClick = onExpandHeader)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Text(
                    text = "Field tools & guides",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                AnimatedVisibility(visible = isCollapsed) {
                    Text(
                        text = compactSubtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            AnimatedContent(
                targetState = isCollapsed,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "field_tools_topbar_action"
            ) { collapsed ->
                if (collapsed) {
                    IconButton(
                        onClick = onExpandHeader,
                        modifier = Modifier.testTag("field_tools_expand_header")
                    ) {
                        Icon(
                            imageVector = if (isCalculatorsTab) Icons.Filled.Tune else Icons.Filled.Search,
                            contentDescription = "Show tabs and filters",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                } else {
                    OfflineReadyBadge()
                }
            }
        }
    }
}
