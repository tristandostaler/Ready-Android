package com.example.ui.screens

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Backpack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Science
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Thermostat
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin
import com.example.data.local.HouseholdSettings
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyPowerStation
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.SpaceGroteskFontFamily
import kotlin.math.pow
import kotlin.math.roundToInt

enum class FieldCalculatorFilter(val label: String) {
    ALL("All (15)"),
    WATER_FOOD("Water & Food"),
    RATION("Rationing"),
    RAIN("Rainwater"),
    BLEACH("Purification"),
    BATTERY_SOLAR("Battery & Solar"),
    GENERATOR("Generator"),
    PROPANE("Propane"),
    PACK_WEIGHT("Pack Weight"),
    WEATHER("Weather"),
    COORDS("Coordinates"),
    SUN_MOON("Sun & Moon"),
    ANTENNA("Antenna"),
    RANGE("Bug-out range"),
    MORSE_NATO("Morse & NATO"),
    UNITS("Units")
}

@Composable
fun OfflineCalculatorsPane(
    householdSettings: HouseholdSettings,
    metrics: ReadyDashboardMetrics?,
    powerStations: List<ReadyPowerStation>,
    selectedFilter: FieldCalculatorFilter,
    listState: LazyListState,
    modifier: Modifier = Modifier,
    planSettings: com.example.data.model.ReadyPlanSettings = com.example.data.model.ReadyPlanSettings(),
    meetingPoints: List<com.example.data.model.ReadyMeetingPoint> = emptyList(),
    vehicles: List<com.example.data.model.ReadyVehicle> = emptyList()
) {
    val showAll = selectedFilter == FieldCalculatorFilter.ALL

    Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp)
                .testTag("calculators_list"),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 36.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (showAll || selectedFilter == FieldCalculatorFilter.WATER_FOOD) {
                item(key = "calc_water_food") {
                    WaterAndCalorieCalculatorCard(
                        householdSettings = householdSettings,
                        metrics = metrics
                    )
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.RATION) {
                item(key = "calc_ration") { RationingCalculatorCard(householdSettings, metrics) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.RAIN) {
                item(key = "calc_rain") { RainwaterCalculatorCard(householdSettings, metrics) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.BLEACH) {
                item(key = "calc_bleach") {
                    WaterPurificationCalculatorCard(isImperial = householdSettings.isImperial)
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.BATTERY_SOLAR) {
                item(key = "calc_battery_solar") {
                    BatteryAndSolarCalculatorCard(powerStations = powerStations)
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.GENERATOR) {
                item(key = "calc_generator") {
                    GeneratorFuelCalculatorCard(
                        isImperial = householdSettings.isImperial,
                        targetDays = householdSettings.targetDays
                    )
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.PROPANE) {
                item(key = "calc_propane") {
                    PropaneHeatingCalculatorCard()
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.PACK_WEIGHT) {
                item(key = "calc_pack_weight") {
                    PackWeightCalculatorCard(isImperial = householdSettings.isImperial)
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.WEATHER) {
                item(key = "calc_weather") {
                    WindChillHeatIndexCalculatorCard(isImperial = householdSettings.isImperial)
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.COORDS) {
                item(key = "calc_coords") { CoordinatesCalculatorCard(planSettings, householdSettings.isImperial) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.SUN_MOON) {
                item(key = "calc_sun_moon") { SunMoonCalculatorCard(planSettings) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.ANTENNA) {
                item(key = "calc_antenna") { AntennaCalculatorCard(householdSettings.isImperial) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.RANGE) {
                item(key = "calc_range") { BugOutRangeCalculatorCard(householdSettings.isImperial, planSettings, meetingPoints, vehicles) }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.MORSE_NATO) {
                item(key = "calc_morse_nato") {
                    MorseAndNatoToolCard()
                }
            }
            if (showAll || selectedFilter == FieldCalculatorFilter.UNITS) {
                item(key = "calc_units") {
                    FieldUnitConverterCard()
                }
            }
        }
    }
}

@Composable
internal fun CalculatorHeader(
    icon: ImageVector,
    tone: ReadyTone,
    title: String,
    subtitle: String,
    badge: String? = null,
    badgeTone: ReadyTone = tone
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        ReadyIconTile(icon = icon, tone = tone, size = 38.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (badge != null) {
            ReadyBadge(text = badge, tone = badgeTone)
        }
    }
}

@Composable
internal fun MetricOutputBox(
    label: String,
    value: String,
    sub: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = modifier) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                text = value,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 20.sp,
                color = valueColor
            )
            if (sub.isNotBlank()) {
                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------- 1. Water & Calorie Planner ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaterAndCalorieCalculatorCard(
    householdSettings: HouseholdSettings,
    metrics: ReadyDashboardMetrics?
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val defaultPeople = (metrics?.peopleCount ?: 2).coerceAtLeast(1)
    val defaultPets = metrics?.petsCount ?: 0

    var people by rememberSaveable(defaultPeople) { mutableStateOf(defaultPeople.toString()) }
    var pets by rememberSaveable(defaultPets) { mutableStateOf(defaultPets.toString()) }
    var days by rememberSaveable(householdSettings.targetDays) { mutableStateOf(householdSettings.targetDays.toString()) }
    var climateMultiplier by rememberSaveable { mutableDoubleStateOf(1.0) }

    val p = (people.toIntOrNull() ?: 1).coerceAtLeast(1)
    val petCount = (pets.toIntOrNull() ?: 0).coerceAtLeast(0)
    val d = (days.toIntOrNull() ?: 1).coerceAtLeast(1)
    val waterPerDay = householdSettings.waterPerPersonL.coerceAtLeast(1.0) * climateMultiplier
    val kcalPerDay = householdSettings.kcalPerPerson.coerceAtLeast(1000)

    val dailyWaterL = p * waterPerDay + petCount * 0.5 * climateMultiplier
    val totalWaterL = dailyWaterL * d
    val totalWaterGal = totalWaterL / 3.78541
    val totalKcal = (p * d * kcalPerDay).toLong()

    val storedWaterL = metrics?.waterHaveL ?: 0.0
    val storedFoodKcal = metrics?.foodHaveKcal ?: 0.0
    val waterGapL = (totalWaterL - storedWaterL).coerceAtLeast(0.0)
    val foodGapKcal = (totalKcal - storedFoodKcal).coerceAtLeast(0.0)

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_water_food")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.WaterDrop,
                tone = ReadyTone.BLUE,
                title = "Water & Calorie Planner",
                subtitle = if (householdSettings.isImperial) {
                    "Baseline: ${"%.1f".format(householdSettings.waterPerPersonL / 3.78541)} gal & $kcalPerDay kcal / person / day"
                } else {
                    "Baseline: ${"%.1f".format(householdSettings.waterPerPersonL)} L & $kcalPerDay kcal / person / day"
                }
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = people,
                    onValueChange = { people = it.filter(Char::isDigit).take(3) },
                    label = { Text("People") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = pets,
                    onValueChange = { pets = it.filter(Char::isDigit).take(2) },
                    label = { Text("Pets") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = days,
                    onValueChange = { days = it.filter(Char::isDigit).take(4) },
                    label = { Text("Days") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(1.0 to "Normal (1.0×)", 1.5 to "Hot / Active (1.5×)", 2.0 to "Extreme (2.0×)").forEach { (mult, lbl) ->
                    FilterChip(
                        selected = climateMultiplier == mult,
                        onClick = { climateMultiplier = mult },
                        label = { Text(lbl) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "WATER NEEDED",
                    value = if (householdSettings.isImperial) "${"%.1f".format(totalWaterGal)} gal" else "${totalWaterL.roundToInt()} L",
                    sub = if (householdSettings.isImperial) "≈ ${totalWaterL.roundToInt()} L (${"%.1f".format(dailyWaterL / 3.78541)} gal/d)"
                    else "≈ ${"%.1f".format(totalWaterGal)} gal (${"%.1f".format(dailyWaterL)} L/d)",
                    valueColor = statusColors.blue,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "FOOD NEEDED",
                    value = "%,d".format(totalKcal),
                    sub = "total kcal (${"%,d".format(p * kcalPerDay)}/day)",
                    valueColor = statusColors.warning,
                    modifier = Modifier.weight(1f)
                )
            }

            if (metrics != null) {
                ReadyCard(elevatedSurface = true, cornerRadius = 10.dp, modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("VS. YOUR STORED INVENTORY", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            val waterText = if (waterGapL <= 0.1) "Water goal met"
                            else if (householdSettings.isImperial) "Need +${"%.1f".format(waterGapL / 3.78541)} gal water"
                            else "Need +${waterGapL.roundToInt()} L water"
                            val foodText = if (foodGapKcal <= 1.0) "Food goal met"
                            else "Need +${"%,d".format(foodGapKcal.roundToInt())} kcal"
                            Text("$waterText · $foodText", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                        ReadyBadge(
                            text = if (waterGapL <= 0.1 && foodGapKcal <= 1.0) "COVERED" else "GAP",
                            tone = if (waterGapL <= 0.1 && foodGapKcal <= 1.0) ReadyTone.GREEN else ReadyTone.YELLOW
                        )
                    }
                }
            }
        }
    }
}

// ---------------- 2. Water Purification (Bleach & Boiling) ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WaterPurificationCalculatorCard(isImperial: Boolean) {
    val statusColors = LocalFieldsteadStatusColors.current
    var volumeInput by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "5" else "20") }
    var useGallons by rememberSaveable(isImperial) { mutableStateOf(isImperial) }
    var isConcentrated by rememberSaveable { mutableStateOf(false) } // false = 5.25–6%, true = 7.5–8.25%
    var isCloudy by rememberSaveable { mutableStateOf(false) }
    var highAltitude by rememberSaveable { mutableStateOf(false) }

    val vol = (volumeInput.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val gallons = if (useGallons) vol else vol / 3.78541
    // CDC/EPA guidelines: 6% bleach = 8 drops/gal (0.4 mL/gal); 8.25% bleach = 6 drops/gal (0.3 mL/gal)
    val baseDropsPerGal = if (isConcentrated) 6.0 else 8.0
    val multiplier = if (isCloudy) 2.0 else 1.0
    val totalDrops = (gallons * baseDropsPerGal * multiplier)
    val totalMl = totalDrops * 0.05 // ~20 drops per mL
    val totalTsp = totalMl / 4.92892
    val waitMinutes = if (isCloudy) 60 else 30

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_bleach")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.Science,
                tone = ReadyTone.GREEN,
                title = "Water Purification (Bleach & Boil)",
                subtitle = "Unscented liquid chlorine bleach (no splash-less or color-safe additives)"
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = volumeInput,
                    onValueChange = { volumeInput = com.example.ui.components.decimalInput(it).take(6) },
                    label = { Text(if (useGallons) "Water (gal)" else "Water (L)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                FilterChip(selected = !useGallons, onClick = { useGallons = false }, label = { Text("L") })
                FilterChip(selected = useGallons, onClick = { useGallons = true }, label = { Text("gal") })
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val presets = if (useGallons) listOf("0.25" to "1 qt", "1" to "1 gal", "5" to "5 gal", "55" to "55 gal")
                else listOf("1" to "1 L", "4" to "4 L", "20" to "20 L", "200" to "200 L")
                items(presets) { (v, lbl) ->
                    FilterChip(selected = volumeInput == v, onClick = { volumeInput = v }, label = { Text(lbl) })
                }
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = !isConcentrated, onClick = { isConcentrated = false }, label = { Text("5.25–6% Regular") })
                FilterChip(selected = isConcentrated, onClick = { isConcentrated = true }, label = { Text("7.5–8.25% Conc.") })
                FilterChip(selected = !isCloudy, onClick = { isCloudy = false }, label = { Text("Clear water") })
                FilterChip(selected = isCloudy, onClick = { isCloudy = true }, label = { Text("Cloudy / Cold (2×)") })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "BLEACH DOSE",
                    value = if (totalDrops < 60) "${totalDrops.roundToInt()} drops" else "${"%.1f".format(totalMl)} mL",
                    sub = if (totalDrops < 60) "≈ ${"%.2f".format(totalMl)} mL (${"%.2f".format(totalTsp)} tsp)"
                    else "≈ ${"%.1f".format(totalTsp)} tsp (${totalDrops.roundToInt()} drops)",
                    valueColor = statusColors.ready,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "WAIT TIME",
                    value = "$waitMinutes min",
                    sub = "Stir well; confirm faint chlorine smell",
                    valueColor = statusColors.blue,
                    modifier = Modifier.weight(1f)
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Boiling Elevation Rule", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (highAltitude) "Above 2,000 m (6,500 ft): rolling boil for 3 full minutes."
                        else "Below 2,000 m (6,500 ft): rolling boil for 1 full minute.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FilterChip(
                    selected = highAltitude,
                    onClick = { highAltitude = !highAltitude },
                    label = { Text(if (highAltitude) "> 2000m (3m)" else "< 2000m (1m)") }
                )
            }
        }
    }
}

// ---------------- 3. Battery Runtime & Solar Recharge ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BatteryAndSolarCalculatorCard(powerStations: List<ReadyPowerStation>) {
    val statusColors = LocalFieldsteadStatusColors.current
    val firstStation = powerStations.firstOrNull()

    var batteryWh by rememberSaveable { mutableStateOf((firstStation?.capacityWh?.roundToInt() ?: 1024).toString()) }
    var loadWatts by rememberSaveable { mutableStateOf("65") }
    var solarWatts by rememberSaveable { mutableStateOf((firstStation?.solarWatts?.roundToInt() ?: 200).toString()) }
    var peakSunHours by rememberSaveable { mutableStateOf("4.0") }
    var isAcInverter by rememberSaveable { mutableStateOf(true) }

    val wh = (batteryWh.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val load = (loadWatts.toDoubleOrNull() ?: 1.0).coerceAtLeast(1.0)
    val solarW = (solarWatts.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val sunHrs = (peakSunHours.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)

    val eff = if (isAcInverter) 0.85 else 0.95
    val usableWh = wh * eff
    val runtimeHours = usableWh / load
    val dailySolarWh = solarW * sunHrs * 0.75 // 75% real-world panel + MPPT derating
    val rechargeSunHrs = if (solarW > 0.0) wh / (solarW * 0.75) else 0.0
    val dailyLoadWh = load * 24.0
    val selfSustaining = dailySolarWh >= dailyLoadWh && solarW > 0.0

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_battery_solar")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.BatteryChargingFull,
                tone = ReadyTone.GREEN,
                title = "Battery Runtime & Solar Recharge",
                subtitle = if (isAcInverter) "85% AC inverter · 75% real-world solar yield" else "95% DC output · 75% real-world solar yield",
                badge = if (solarW > 0) (if (selfSustaining) "NET +" else "NET −") else null,
                badgeTone = if (selfSustaining) ReadyTone.GREEN else ReadyTone.YELLOW
            )

            if (powerStations.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(powerStations, key = { it.id }) { st ->
                        FilterChip(
                            selected = batteryWh == st.capacityWh.roundToInt().toString(),
                            onClick = {
                                batteryWh = st.capacityWh.roundToInt().toString()
                                if (st.solarWatts > 0) solarWatts = st.solarWatts.roundToInt().toString()
                            },
                            label = { Text("${st.name} (${st.capacityWh.roundToInt()} Wh)") }
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = batteryWh,
                    onValueChange = { batteryWh = com.example.ui.components.decimalInput(it).take(7) },
                    label = { Text("Battery (Wh)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = loadWatts,
                    onValueChange = { loadWatts = com.example.ui.components.decimalInput(it).take(6) },
                    label = { Text("Load (W)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = solarWatts,
                    onValueChange = { solarWatts = com.example.ui.components.decimalInput(it).take(6) },
                    label = { Text("Solar Array (W)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = peakSunHours,
                    onValueChange = { peakSunHours = com.example.ui.components.decimalInput(it).take(4) },
                    label = { Text("Peak Sun (h/d)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(selected = isAcInverter, onClick = { isAcInverter = true }, label = { Text("AC Output (85%)") })
                FilterChip(selected = !isAcInverter, onClick = { isAcInverter = false }, label = { Text("DC 12V/USB (95%)") })
                listOf("2.0" to "Winter 2h", "4.0" to "Avg 4h", "6.0" to "Summer 6h").forEach { (h, lbl) ->
                    FilterChip(selected = peakSunHours == h, onClick = { peakSunHours = h }, label = { Text(lbl) })
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "EST. RUNTIME",
                    value = "${"%.1f".format(runtimeHours)} hrs",
                    sub = if (runtimeHours >= 24.0) "≈ ${"%.1f".format(runtimeHours / 24.0)} days continuous" else "${usableWh.roundToInt()} Wh usable",
                    valueColor = statusColors.ready,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "SOLAR HARVEST",
                    value = "${dailySolarWh.roundToInt()} Wh/d",
                    sub = if (solarW > 0) "0→100% in ${"%.1f".format(rechargeSunHrs)} sun hrs" else "Enter solar W above",
                    valueColor = statusColors.warning,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------- 4. Generator Fuel & Runtime ----------------

@Composable
private fun GeneratorFuelCalculatorCard(
    isImperial: Boolean,
    targetDays: Int
) {
    val statusColors = LocalFieldsteadStatusColors.current
    var tankSize by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "1.1" else "4.2") }
    var burnRate by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "0.18" else "0.68") }
    var hoursPerDay by rememberSaveable { mutableStateOf("6") }
    var storedFuel by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "10" else "40") }

    val unitLbl = if (isImperial) "gal" else "L"
    val tank = (tankSize.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val burn = (burnRate.toDoubleOrNull() ?: 0.01).coerceAtLeast(0.01)
    val hrsDay = (hoursPerDay.toDoubleOrNull() ?: 1.0).coerceAtLeast(0.5)
    val stored = (storedFuel.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)

    val hoursPerTank = tank / burn
    val fuelPerDay = burn * hrsDay
    val daysOnHand = if (fuelPerDay > 0) stored / fuelPerDay else 0.0
    val fuelForTarget = fuelPerDay * targetDays.coerceAtLeast(1)

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_generator")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.LocalGasStation,
                tone = ReadyTone.YELLOW,
                title = "Generator Fuel & Runtime",
                subtitle = "Run outdoors 20+ ft from windows/doors (CO hazard)"
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val presets = if (isImperial) {
                    listOf(
                        Triple("2000W Inv.", "1.1", "0.15"),
                        Triple("3500W Inv.", "2.2", "0.28"),
                        Triple("5500W Open", "5.0", "0.55"),
                        Triple("7500W Open", "6.6", "0.75")
                    )
                } else {
                    listOf(
                        Triple("2000W Inv.", "4.2", "0.57"),
                        Triple("3500W Inv.", "8.3", "1.06"),
                        Triple("5500W Open", "19.0", "2.08"),
                        Triple("7500W Open", "25.0", "2.84")
                    )
                }
                items(presets) { (name, t, b) ->
                    FilterChip(
                        selected = tankSize == t && burnRate == b,
                        onClick = { tankSize = t; burnRate = b },
                        label = { Text(name) }
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = tankSize,
                    onValueChange = { tankSize = com.example.ui.components.decimalInput(it).take(5) },
                    label = { Text("Tank ($unitLbl)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = burnRate,
                    onValueChange = { burnRate = com.example.ui.components.decimalInput(it).take(5) },
                    label = { Text("Burn ($unitLbl/h)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = hoursPerDay,
                    onValueChange = { hoursPerDay = com.example.ui.components.decimalInput(it).take(4) },
                    label = { Text("Run hrs / day") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = storedFuel,
                    onValueChange = { storedFuel = com.example.ui.components.decimalInput(it).take(6) },
                    label = { Text("Stored ($unitLbl)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "DAYS OF FUEL",
                    value = "${"%.1f".format(daysOnHand)} days",
                    sub = "${"%.1f".format(hoursPerTank)} hrs/tank · ${"%.1f".format(fuelPerDay)} $unitLbl/day",
                    valueColor = if (daysOnHand >= targetDays) statusColors.ready else statusColors.warning,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "${targetDays}D TARGET FUEL",
                    value = "${"%.1f".format(fuelForTarget)} $unitLbl",
                    sub = if (stored >= fuelForTarget) "Reserve target met" else "Short ${"%.1f".format(fuelForTarget - stored)} $unitLbl",
                    valueColor = statusColors.blue,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------- 5. Propane Heating & Cooking ----------------

@Composable
private fun PropaneHeatingCalculatorCard() {
    val statusColors = LocalFieldsteadStatusColors.current
    var tankLbs by rememberSaveable { mutableStateOf("20") }
    var tankCount by rememberSaveable { mutableStateOf("2") }
    var btuPerHour by rememberSaveable { mutableStateOf("9000") }
    var hoursPerDay by rememberSaveable { mutableStateOf("6") }

    val lbs = (tankLbs.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val count = (tankCount.toIntOrNull() ?: 1).coerceAtLeast(1)
    val btu = (btuPerHour.toDoubleOrNull() ?: 1000.0).coerceAtLeast(100.0)
    val hrsDay = (hoursPerDay.toDoubleOrNull() ?: 1.0).coerceAtLeast(0.5)

    // 1 lb liquid propane ≈ 21,548 BTU
    val totalBtu = lbs * count * 21548.0
    val totalHours = totalBtu / btu
    val totalDays = totalHours / hrsDay

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_propane")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.LocalFireDepartment,
                tone = ReadyTone.YELLOW,
                title = "Propane Heating & Cooking",
                subtitle = "21,548 BTU per lb propane · ventilate & keep CO detector active"
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("1" to "1 lb camp", "20" to "20 lb BBQ", "30" to "30 lb RV", "100" to "100 lb")) { (v, lbl) ->
                    FilterChip(selected = tankLbs == v, onClick = { tankLbs = v }, label = { Text(lbl) })
                }
            }

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(
                    listOf(
                        "4000" to "Heater Low (4k)",
                        "9000" to "Heater High (9k)",
                        "10000" to "Camp Stove (10k)",
                        "18000" to "Big Buddy (18k)"
                    )
                ) { (v, lbl) ->
                    FilterChip(selected = btuPerHour == v, onClick = { btuPerHour = v }, label = { Text(lbl) })
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = tankLbs,
                    onValueChange = { tankLbs = com.example.ui.components.decimalInput(it).take(5) },
                    label = { Text("Tank (lb)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = tankCount,
                    onValueChange = { tankCount = it.filter(Char::isDigit).take(3) },
                    label = { Text("Tanks") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(0.8f)
                )
                OutlinedTextField(
                    value = hoursPerDay,
                    onValueChange = { hoursPerDay = com.example.ui.components.decimalInput(it).take(4) },
                    label = { Text("Hrs/day") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(0.9f)
                )
            }

            OutlinedTextField(
                value = btuPerHour,
                onValueChange = { btuPerHour = it.filter(Char::isDigit).take(6) },
                label = { Text("Appliance output (BTU/hr)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "TOTAL BURN TIME",
                    value = "${"%.1f".format(totalHours)} hrs",
                    sub = "${"%.0f".format(totalBtu / 1000.0)}k BTU total",
                    valueColor = statusColors.warning,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "DAYS AT SCHEDULE",
                    value = "${"%.1f".format(totalDays)} days",
                    sub = "at ${"%.1f".format(hrsDay)} hrs/day",
                    valueColor = statusColors.ready,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------- 6. Bug-Out Bag / Pack Weight ----------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PackWeightCalculatorCard(isImperial: Boolean) {
    val statusColors = LocalFieldsteadStatusColors.current
    val unitLbl = if (isImperial) "lb" else "kg"

    var bodyWeight by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "175" else "80") }
    var baseGearWeight by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "22" else "10") }
    var waterLiters by rememberSaveable { mutableStateOf("3") }
    var targetPct by rememberSaveable { mutableIntStateOf(20) } // 15%, 20%, 25%

    val bw = (bodyWeight.toDoubleOrNull() ?: 1.0).coerceAtLeast(1.0)
    val base = (baseGearWeight.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val wLiters = (waterLiters.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
    val waterWeight = if (isImperial) wLiters * 2.20462 else wLiters // 1 L = 1 kg ≈ 2.205 lb
    val totalPack = base + waterWeight
    val maxRecommended = bw * (targetPct / 100.0)
    val actualPct = (totalPack / bw) * 100.0

    val (statusLabel, statusTone, statusColor) = when {
        actualPct <= targetPct -> Triple("OPTIMAL", ReadyTone.GREEN, statusColors.ready)
        actualPct <= targetPct + 5 -> Triple("HEAVY", ReadyTone.YELLOW, statusColors.warning)
        else -> Triple("OVERLOAD", ReadyTone.RED, statusColors.critical)
    }

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_pack_weight")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.Backpack,
                tone = statusTone,
                title = "Bug-Out Bag / Pack Weight",
                subtitle = "Keep pack under 20% of body weight (1 L water = 1 kg / 2.2 lb)",
                badge = statusLabel,
                badgeTone = statusTone
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = bodyWeight,
                    onValueChange = { bodyWeight = com.example.ui.components.decimalInput(it).take(5) },
                    label = { Text("Body ($unitLbl)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = baseGearWeight,
                    onValueChange = { baseGearWeight = com.example.ui.components.decimalInput(it).take(5) },
                    label = { Text("Gear ($unitLbl)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedTextField(
                    value = waterLiters,
                    onValueChange = { waterLiters = com.example.ui.components.decimalInput(it).take(4) },
                    label = { Text("Water (L)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(0.85f)
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(15 to "Fast / Light (15%)", 20 to "Standard (20%)", 25 to "Trained (25%)").forEach { (pct, lbl) ->
                    FilterChip(selected = targetPct == pct, onClick = { targetPct = pct }, label = { Text(lbl) })
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    label = "TOTAL PACK",
                    value = "${"%.1f".format(totalPack)} $unitLbl",
                    sub = "${"%.1f".format(actualPct)}% body weight (+${"%.1f".format(waterWeight)} $unitLbl water)",
                    valueColor = statusColor,
                    modifier = Modifier.weight(1f)
                )
                MetricOutputBox(
                    label = "SAFE LIMIT ($targetPct%)",
                    value = "${"%.1f".format(maxRecommended)} $unitLbl",
                    sub = if (totalPack <= maxRecommended) "${"%.1f".format(maxRecommended - totalPack)} $unitLbl spare"
                    else "Trim ${"%.1f".format(totalPack - maxRecommended)} $unitLbl",
                    valueColor = statusColors.blue,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ---------------- 7. Wind Chill & Heat Index ----------------

@Composable
private fun WindChillHeatIndexCalculatorCard(isImperial: Boolean) {
    val statusColors = LocalFieldsteadStatusColors.current
    var mode by rememberSaveable { mutableIntStateOf(0) } // 0 = Wind Chill, 1 = Heat Index
    var tempInput by rememberSaveable(mode, isImperial) {
        mutableStateOf(
            when {
                mode == 0 && isImperial -> "15"
                mode == 0 -> "-10"
                isImperial -> "95"
                else -> "35"
            }
        )
    }
    var windInput by rememberSaveable(isImperial) { mutableStateOf(if (isImperial) "20" else "30") }
    var humidityInput by rememberSaveable { mutableStateOf("65") }

    val tempVal = tempInput.toDoubleOrNull() ?: 0.0
    val tempF = if (isImperial) tempVal else tempVal * 9.0 / 5.0 + 32.0

    val feelsLikeF: Double
    val riskText: String
    val riskTone: ReadyTone
    val riskColor: Color

    if (mode == 0) {
        val windVal = (windInput.toDoubleOrNull() ?: 0.0).coerceAtLeast(0.0)
        val windMph = if (isImperial) windVal else windVal * 0.621371
        feelsLikeF = if (tempF <= 50.0 && windMph >= 3.0) {
            35.74 + 0.6215 * tempF - 35.75 * windMph.pow(0.16) + 0.4275 * tempF * windMph.pow(0.16)
        } else {
            tempF
        }
        val feelsC = (feelsLikeF - 32.0) * 5.0 / 9.0
        val triple = when {
            feelsC <= -40.0 -> Triple("Extreme: frostbite < 5 min", ReadyTone.RED, statusColors.critical)
            feelsC <= -28.0 -> Triple("High: frostbite in 10–30 min", ReadyTone.RED, statusColors.critical)
            feelsC <= -10.0 -> Triple("Moderate: cover exposed skin", ReadyTone.YELLOW, statusColors.warning)
            else -> Triple("Low frostbite risk", ReadyTone.GREEN, statusColors.ready)
        }
        riskText = triple.first; riskTone = triple.second; riskColor = triple.third
    } else {
        val rh = (humidityInput.toDoubleOrNull() ?: 50.0).coerceIn(0.0, 100.0)
        feelsLikeF = if (tempF >= 80.0 && rh >= 40.0) {
            -42.379 + 2.04901523 * tempF + 10.14333127 * rh -
                0.22475541 * tempF * rh - 0.00683783 * tempF * tempF -
                0.05481717 * rh * rh + 0.00122874 * tempF * tempF * rh +
                0.00085282 * tempF * rh * rh - 0.00000199 * tempF * tempF * rh * rh
        } else {
            tempF
        }
        val triple = when {
            feelsLikeF >= 125.0 -> Triple("Extreme Danger: heat stroke imminent", ReadyTone.RED, statusColors.critical)
            feelsLikeF >= 103.0 -> Triple("Danger: heat cramps / exhaustion likely", ReadyTone.RED, statusColors.critical)
            feelsLikeF >= 90.0 -> Triple("Extreme Caution: hydrate & shade", ReadyTone.YELLOW, statusColors.warning)
            feelsLikeF >= 80.0 -> Triple("Caution: fatigue with exposure", ReadyTone.YELLOW, statusColors.warning)
            else -> Triple("Low heat stress", ReadyTone.GREEN, statusColors.ready)
        }
        riskText = triple.first; riskTone = triple.second; riskColor = triple.third
    }

    val feelsDisplay = if (isImperial) "${"%.1f".format(feelsLikeF)} °F"
    else "${"%.1f".format((feelsLikeF - 32.0) * 5.0 / 9.0)} °C"

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_weather")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.Thermostat,
                tone = riskTone,
                title = "Wind Chill & Heat Index",
                subtitle = "NWS exposure risk for winter blackouts & summer heatwaves",
                badge = if (mode == 0) "COLD" else "HEAT",
                badgeTone = riskTone
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = mode == 0, onClick = { mode = 0 }, label = { Text("Wind Chill") })
                FilterChip(selected = mode == 1, onClick = { mode = 1 }, label = { Text("Heat Index") })
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = tempInput,
                    onValueChange = { tempInput = com.example.ui.components.decimalInput(it, signed = true).take(6) },
                    label = { Text(if (isImperial) "Temp (°F)" else "Temp (°C)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (mode == 0) {
                    OutlinedTextField(
                        value = windInput,
                        onValueChange = { windInput = com.example.ui.components.decimalInput(it).take(5) },
                        label = { Text(if (isImperial) "Wind (mph)" else "Wind (km/h)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    OutlinedTextField(
                        value = humidityInput,
                        onValueChange = { humidityInput = com.example.ui.components.decimalInput(it).take(5) },
                        label = { Text("Humidity (%)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
            }

            MetricOutputBox(
                label = if (mode == 0) "FEELS LIKE (WIND CHILL)" else "FEELS LIKE (HEAT INDEX)",
                value = feelsDisplay,
                sub = riskText,
                valueColor = riskColor,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---------------- 8. Morse Code & NATO Phonetic Tool ----------------

private val MORSE_MAP = mapOf(
    'A' to ".-", 'B' to "-...", 'C' to "-.-.", 'D' to "-..", 'E' to ".",
    'F' to "..-.", 'G' to "--.", 'H' to "....", 'I' to "..", 'J' to ".---",
    'K' to "-.-", 'L' to ".-..", 'M' to "--", 'N' to "-.", 'O' to "---",
    'P' to ".--.", 'Q' to "--.-", 'R' to ".-.", 'S' to "...", 'T' to "-",
    'U' to "..-", 'V' to "...-", 'W' to ".--", 'X' to "-..-", 'Y' to "-.--",
    'Z' to "--..",
    '0' to "-----", '1' to ".----", '2' to "..---", '3' to "...--", '4' to "....-",
    '5' to ".....", '6' to "-....", '7' to "--...", '8' to "---..", '9' to "----."
)

private val NATO_MAP = mapOf(
    'A' to "Alfa", 'B' to "Bravo", 'C' to "Charlie", 'D' to "Delta", 'E' to "Echo",
    'F' to "Foxtrot", 'G' to "Golf", 'H' to "Hotel", 'I' to "India", 'J' to "Juliett",
    'K' to "Kilo", 'L' to "Lima", 'M' to "Mike", 'N' to "November", 'O' to "Oscar",
    'P' to "Papa", 'Q' to "Quebec", 'R' to "Romeo", 'S' to "Sierra", 'T' to "Tango",
    'U' to "Uniform", 'V' to "Victor", 'W' to "Whiskey", 'X' to "X-ray", 'Y' to "Yankee",
    'Z' to "Zulu",
    '0' to "Zero", '1' to "One", '2' to "Two", '3' to "Three", '4' to "Four",
    '5' to "Five", '6' to "Six", '7' to "Seven", '8' to "Eight", '9' to "Niner"
)

private fun findFlashCameraId(context: Context): String? {
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return null
    return runCatching {
        cm.cameraIdList.firstOrNull { id ->
            val chars = cm.getCameraCharacteristics(id)
            chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
    }.getOrNull()
}

private fun setDeviceTorch(context: Context, cameraId: String?, enabled: Boolean) {
    if (cameraId == null) return
    val cm = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager ?: return
    runCatching { cm.setTorchMode(cameraId, enabled) }
}

private suspend fun playMorseTone(durationMs: Long) = withContext(Dispatchers.IO) {
    val sampleRate = 22050
    val numSamples = ((durationMs * sampleRate) / 1000L).toInt().coerceAtLeast(256)
    val buffer = ShortArray(numSamples)
    val freq = 750.0
    val fade = (sampleRate * 0.008).toInt().coerceAtMost(numSamples / 4)
    for (i in 0 until numSamples) {
        val env = when {
            i < fade -> i.toDouble() / fade
            i > numSamples - fade -> (numSamples - i).toDouble() / fade
            else -> 1.0
        }
        buffer[i] = (sin(2.0 * PI * i * freq / sampleRate) * Short.MAX_VALUE * 0.45 * env).toInt().toShort()
    }
    var track: AudioTrack? = null
    try {
        track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(numSamples * 2)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        track.write(buffer, 0, numSamples)
        track.play()
        delay(durationMs)
    } catch (_: Exception) {
        delay(durationMs)
    } finally {
        runCatching {
            track?.stop()
            track?.release()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MorseAndNatoToolCard() {
    val context = LocalContext.current
    val flashCameraId = remember(context) { findFlashCameraId(context) }

    var message by rememberSaveable { mutableStateOf("SOS") }
    var useTorch by rememberSaveable { mutableStateOf(flashCameraId != null) }
    var useScreenStrobe by rememberSaveable { mutableStateOf(true) }
    var useAudio by rememberSaveable { mutableStateOf(true) }
    var loopSignal by rememberSaveable { mutableStateOf(true) }
    var unitMs by rememberSaveable { mutableIntStateOf(140) }
    var isTransmitting by remember { mutableStateOf(false) }
    var signalLit by remember { mutableStateOf(false) }
    var activeSymbolLabel by remember { mutableStateOf("") }

    val morseOutput = remember(message) {
        message.uppercase().trim().split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString("   /   ") { word ->
            word.mapNotNull { ch -> MORSE_MAP[ch] }.joinToString(" ")
        }
    }

    val natoOutput = remember(message) {
        message.uppercase().trim().split(Regex("\\s+")).filter { it.isNotBlank() }.joinToString("  •  ") { word ->
            word.mapNotNull { ch -> NATO_MAP[ch] }.joinToString("-")
        }
    }

    DisposableEffect(flashCameraId) {
        onDispose {
            setDeviceTorch(context, flashCameraId, false)
        }
    }

    LaunchedEffect(isTransmitting, message, useTorch, useScreenStrobe, useAudio, loopSignal, unitMs) {
        if (!isTransmitting) {
            signalLit = false
            activeSymbolLabel = ""
            setDeviceTorch(context, flashCameraId, false)
            return@LaunchedEffect
        }
        val words = message.uppercase().trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) {
            isTransmitting = false
            return@LaunchedEffect
        }
        try {
            do {
                for ((wIdx, word) in words.withIndex()) {
                    for ((cIdx, ch) in word.withIndex()) {
                        val code = MORSE_MAP[ch] ?: continue
                        for ((sIdx, sym) in code.withIndex()) {
                            val dur = if (sym == '-') unitMs * 3L else unitMs.toLong()
                            activeSymbolLabel = "$ch ($sym)"
                            signalLit = true
                            if (useTorch) setDeviceTorch(context, flashCameraId, true)
                            if (useAudio) {
                                playMorseTone(dur)
                            } else {
                                delay(dur)
                            }
                            signalLit = false
                            if (useTorch) setDeviceTorch(context, flashCameraId, false)
                            if (sIdx < code.lastIndex) delay(unitMs.toLong())
                        }
                        if (cIdx < word.lastIndex) delay(unitMs * 3L)
                    }
                    if (wIdx < words.lastIndex) delay(unitMs * 7L)
                }
                if (loopSignal) delay(unitMs * 7L)
            } while (loopSignal && isTransmitting)
        } finally {
            signalLit = false
            activeSymbolLabel = ""
            setDeviceTorch(context, flashCameraId, false)
            isTransmitting = false
        }
    }

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_morse_nato")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.CellTower,
                tone = ReadyTone.ACCENT,
                title = "Morse Code & NATO Signaling",
                subtitle = "Flashlight, screen strobe & 750Hz audio tone · 100% offline",
                badge = if (isTransmitting) "TX $activeSymbolLabel" else null,
                badgeTone = ReadyTone.RED
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf("SOS", "HELP", "OK", "WATER", "MEDS", "ALL CLEAR")) { preset ->
                    FilterChip(selected = message.equals(preset, true), onClick = { message = preset }, label = { Text(preset) })
                }
            }

            OutlinedTextField(
                value = message,
                onValueChange = { message = it.take(48) },
                label = { Text("Message or Callsign") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            // Native Signaling Controls
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilterChip(
                    selected = useTorch && flashCameraId != null,
                    enabled = flashCameraId != null,
                    onClick = { useTorch = !useTorch },
                    leadingIcon = { Icon(Icons.Filled.FlashlightOn, null, modifier = Modifier.size(16.dp)) },
                    label = { Text(if (flashCameraId != null) "Flashlight" else "No Flash") }
                )
                FilterChip(
                    selected = useScreenStrobe,
                    onClick = { useScreenStrobe = !useScreenStrobe },
                    leadingIcon = { Icon(Icons.Filled.ScreenShare, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Screen Strobe") }
                )
                FilterChip(
                    selected = useAudio,
                    onClick = { useAudio = !useAudio },
                    leadingIcon = { Icon(Icons.Filled.VolumeUp, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Audio Tone") }
                )
                FilterChip(
                    selected = loopSignal,
                    onClick = { loopSignal = !loopSignal },
                    leadingIcon = { Icon(Icons.Filled.Repeat, null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Loop") }
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                listOf(220 to "Slow", 140 to "Standard", 85 to "Fast").forEach { (ms, lbl) ->
                    FilterChip(
                        selected = unitMs == ms,
                        onClick = { unitMs = ms },
                        label = { Text(lbl) }
                    )
                }
                Spacer(modifier = Modifier.weight(1f))
                Button(
                    onClick = { isTransmitting = !isTransmitting },
                    enabled = message.isNotBlank() && (useTorch || useScreenStrobe || useAudio),
                    colors = if (isTransmitting) {
                        ButtonDefaults.buttonColors(
                            containerColor = LocalFieldsteadStatusColors.current.critical,
                            contentColor = Color.White
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.testTag("morse_signal_toggle_button")
                ) {
                    Icon(
                        imageVector = if (isTransmitting) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(if (isTransmitting) "Stop" else "Signal")
                }
            }

            if (isTransmitting && useScreenStrobe) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = if (signalLit) Color.White else Color(0xFF111317),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(74.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (signalLit) "SIGNALING: $activeSymbolLabel" else "READY STROBE ACTIVE",
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            color = if (signalLit) Color.Black else Color(0xFF8B949E)
                        )
                    }
                }
            }

            ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MORSE CODE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = morseOutput.ifBlank { "Enter text above" },
                        fontFamily = JetBrainsMonoFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                        letterSpacing = 1.5.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("NATO PHONETIC", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        text = natoOutput.ifBlank { "—" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

// ---------------- 9. Offline Field Unit Converter ----------------

@Composable
private fun FieldUnitConverterCard() {
    var category by rememberSaveable { mutableIntStateOf(0) } // 0 Volume, 1 Weight, 2 Temp, 3 Distance, 4 Power
    var inputValue by rememberSaveable(category) {
        mutableStateOf(
            when (category) {
                0 -> "20"
                1 -> "10"
                2 -> "20"
                3 -> "10"
                else -> "10000"
            }
        )
    }
    var voltageInput by rememberSaveable { mutableStateOf("3.7") }

    val v = inputValue.toDoubleOrNull() ?: 0.0
    val rows: List<Pair<String, String>> = when (category) {
        0 -> listOf(
            "Liters → US Gallons" to "${"%.2f".format(v / 3.78541)} gal",
            "US Gallons → Liters" to "${"%.2f".format(v * 3.78541)} L",
            "Liters → Quarts / fl oz" to "${"%.1f".format(v * 1.05669)} qt · ${"%.0f".format(v * 33.814)} fl oz"
        )
        1 -> listOf(
            "Kilograms → Pounds" to "${"%.2f".format(v * 2.20462)} lb",
            "Pounds → Kilograms" to "${"%.2f".format(v / 2.20462)} kg",
            "Ounces → Grams" to "${"%.1f".format(v * 28.3495)} g"
        )
        2 -> listOf(
            "${"%.1f".format(v)} °C → Fahrenheit" to "${"%.1f".format(v * 9.0 / 5.0 + 32.0)} °F",
            "${"%.1f".format(v)} °F → Celsius" to "${"%.1f".format((v - 32.0) * 5.0 / 9.0)} °C"
        )
        3 -> listOf(
            "Kilometers → Miles" to "${"%.2f".format(v * 0.621371)} mi",
            "Miles → Kilometers" to "${"%.2f".format(v / 0.621371)} km",
            "Meters → Feet" to "${"%.1f".format(v * 3.28084)} ft"
        )
        else -> {
            val volts = (voltageInput.toDoubleOrNull() ?: 3.7).coerceAtLeast(0.1)
            val wh = (v * volts) / 1000.0
            val mahFromWh = (v * 1000.0) / volts
            listOf(
                "${"%.0f".format(v)} mAh @ ${"%.1f".format(volts)}V → Wh" to "${"%.1f".format(wh)} Wh",
                "${"%.0f".format(v)} Wh @ ${"%.1f".format(volts)}V → mAh" to "${"%,.0f".format(mahFromWh)} mAh",
                "${"%.0f".format(v)} W @ ${"%.1f".format(volts)}V → Amps" to "${"%.2f".format(v / volts)} A"
            )
        }
    }

    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_units")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(
                icon = Icons.Filled.SwapHoriz,
                tone = ReadyTone.BLUE,
                title = "Field Unit Converter",
                subtitle = "Instant offline conversions for water, gear, weather & batteries"
            )

            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(0 to "Volume", 1 to "Weight", 2 to "Temp", 3 to "Distance", 4 to "mAh / Wh")) { (idx, lbl) ->
                    FilterChip(selected = category == idx, onClick = { category = idx }, label = { Text(lbl) })
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = inputValue,
                    onValueChange = { inputValue = com.example.ui.components.decimalInput(it, signed = true).take(8) },
                    label = { Text("Value") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                if (category == 4) {
                    OutlinedTextField(
                        value = voltageInput,
                        onValueChange = { voltageInput = com.example.ui.components.decimalInput(it).take(5) },
                        label = { Text("Voltage (V)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.weight(0.75f)
                    )
                }
            }

            ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    rows.forEachIndexed { index, (label, result) ->
                        if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(
                                text = result,
                                fontFamily = SpaceGroteskFontFamily,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}
