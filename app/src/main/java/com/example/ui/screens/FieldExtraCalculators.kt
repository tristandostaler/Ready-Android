package com.example.ui.screens

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CellTower
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.Umbrella
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.data.local.HouseholdSettings
import com.example.data.local.ReadyCalc
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyPlanSettings
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import com.example.ui.components.SelectableColumn
import com.example.ui.components.copyOnLongPress
import com.example.ui.theme.LocalFieldsteadStatusColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private fun f1(v: Double) = String.format(Locale.US, "%.1f", v)
private fun f0(v: Double) = String.format(Locale.US, "%,.0f", v)

@Composable
private fun NumField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, signed: Boolean = false) {
    OutlinedTextField(
        value = value,
        onValueChange = { s -> onChange(com.example.ui.components.decimalInput(s, signed).take(12)) },
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        singleLine = true,
        modifier = modifier
    )
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------------- Rationing ----------------

@Composable
internal fun RationingCalculatorCard(householdSettings: HouseholdSettings, metrics: ReadyDashboardMetrics?) {
    val statusColors = LocalFieldsteadStatusColors.current
    var haveKcal by rememberSaveable { mutableStateOf(metrics?.foodHaveKcal?.roundToInt()?.toString() ?: "100000") }
    var perDay by rememberSaveable {
        mutableStateOf(metrics?.foodPerDayKcal?.takeIf { it > 0 }?.roundToInt()?.toString() ?: householdSettings.kcalPerPerson.toString())
    }
    var haveWater by rememberSaveable { mutableStateOf(metrics?.waterHaveL?.roundToInt()?.toString() ?: "100") }
    var waterPerDay by rememberSaveable {
        mutableStateOf(
            metrics?.let { m -> if (m.targetDays > 0 && m.waterNeedL > 0) f1(m.waterNeedL / m.targetDays) else null }
                ?: f1(householdSettings.waterPerPersonL)
        )
    }
    var pct by rememberSaveable { mutableStateOf(75f) }
    val people = (metrics?.peopleCount ?: 1).coerceAtLeast(1)
    val r = ReadyCalc.ration(
        haveKcal.toDoubleOrNull() ?: 0.0, perDay.toDoubleOrNull() ?: 0.0, pct.toDouble(),
        haveWater.toDoubleOrNull() ?: 0.0, waterPerDay.toDoubleOrNull() ?: 0.0, people = people
    )
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_ration")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(Icons.Filled.Restaurant, ReadyTone.YELLOW, "Rationing", "How long food lasts on smaller portions (prefilled from your stock)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Food on hand (kcal)", haveKcal, { haveKcal = it }, Modifier.weight(1f))
                NumField("Normal kcal/day (all)", perDay, { perDay = it }, Modifier.weight(1f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Water on hand (L)", haveWater, { haveWater = it }, Modifier.weight(1f))
                NumField("Water L/day (all)", waterPerDay, { waterPerDay = it }, Modifier.weight(1f))
            }
            Text("Ration: ${pct.roundToInt()} % of normal calories", style = MaterialTheme.typography.labelLarge)
            Slider(value = pct, onValueChange = { pct = (it / 5).roundToInt() * 5f }, valueRange = 50f..100f, steps = 9)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox(
                    "FOOD LASTS", r.foodDays?.let { "${f1(it)} days" } ?: "—",
                    "${f0(r.kcalPerDay.toDouble())} kcal/day" + if (r.extraFoodDays > 0) " · +${f1(r.extraFoodDays)} days" else "",
                    statusColors.ready, Modifier.weight(1f)
                )
                MetricOutputBox("WATER LASTS", r.waterDays?.let { "${f1(it)} days" } ?: "—", "not rationed", statusColors.warning, Modifier.weight(1f))
            }
            r.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = statusColors.warning) }
            Hint("Ration food, never drinking water. Cut washing and cooking water first.")
        }
    }
}

// ---------------- Rainwater ----------------

@Composable
internal fun RainwaterCalculatorCard(householdSettings: HouseholdSettings, metrics: ReadyDashboardMetrics?) {
    val statusColors = LocalFieldsteadStatusColors.current
    val imperial = householdSettings.isImperial
    var area by rememberSaveable { mutableStateOf(if (imperial) "1000" else "100") }
    var rain by rememberSaveable { mutableStateOf(if (imperial) "1" else "25") }
    var eff by rememberSaveable { mutableStateOf(0.8) }
    val areaM2 = (area.toDoubleOrNull() ?: 0.0) * if (imperial) ReadyCalc.M_PER_FT * ReadyCalc.M_PER_FT else 1.0
    val rainMm = (rain.toDoubleOrNull() ?: 0.0) * if (imperial) 25.4 else 1.0
    val liters = ReadyCalc.rainwaterLiters(areaM2, rainMm, eff)
    val perDay = metrics?.let { m -> if (m.targetDays > 0) m.waterNeedL / m.targetDays else null }?.takeIf { it > 0 }
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_rain")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            CalculatorHeader(Icons.Filled.Umbrella, ReadyTone.BLUE, "Rainwater harvest", "Roof area × rainfall × runoff efficiency")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField(if (imperial) "Roof footprint (ft²)" else "Roof footprint (m²)", area, { area = it }, Modifier.weight(1f))
                NumField(if (imperial) "Rainfall (in)" else "Rainfall (mm)", rain, { rain = it }, Modifier.weight(1f))
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(listOf(0.9 to "Metal 0.9", 0.8 to "Tile/shingle 0.8", 0.6 to "Gravel 0.6")) { (v, l) ->
                    FilterChip(selected = eff == v, onClick = { eff = v }, label = { Text(l) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricOutputBox("COLLECTED", if (imperial) "${f0(liters / ReadyCalc.L_PER_GAL)} gal" else "${f0(liters)} L",
                    if (imperial) "${f0(liters)} L" else "${f0(liters / ReadyCalc.L_PER_GAL)} gal", statusColors.ready, Modifier.weight(1f))
                MetricOutputBox("HOUSEHOLD DAYS", perDay?.let { "${f1(liters / it)} days" } ?: "—",
                    perDay?.let { "at ${f1(it)} L/day" } ?: "add household members", statusColors.warning, Modifier.weight(1f))
            }
            Hint("Let the first few liters run off (first flush) and treat roof water before drinking it.")
        }
    }
}

// ---------------- Antenna ----------------

@Composable
internal fun AntennaCalculatorCard(isImperial: Boolean) {
    var mhz by rememberSaveable { mutableStateOf("146.52") }
    var type by rememberSaveable { mutableStateOf("dipole") }
    var vf by rememberSaveable { mutableStateOf("0.95") }
    val result = runCatching { ReadyCalc.antenna(mhz.toDouble(), type, vf = vf.toDoubleOrNull() ?: 0.95) }
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_antenna")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CalculatorHeader(Icons.Filled.CellTower, ReadyTone.ACCENT, "Antenna builder", "Element lengths for home-built antennas (cut ~3 % long, trim for SWR)")
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ReadyCalc.ANTENNA_TYPES.entries.toList()) { (k, l) -> FilterChip(selected = type == k, onClick = { type = k }, label = { Text(l) }) }
            }
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                items(ReadyCalc.ANTENNA_PRESETS) { (l, f) ->
                    FilterChip(selected = mhz.toDoubleOrNull() == f, onClick = { mhz = f.toString() }, label = { Text(l) })
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Frequency (MHz)", mhz, { mhz = it }, Modifier.weight(1f))
                if (type == "j_pole") NumField("Stub velocity factor", vf, { vf = it }, Modifier.weight(1f))
            }
            result.onSuccess { a ->
                Text("Wavelength ${String.format(Locale.US, "%.3f", a.wavelengthM)} m", style = MaterialTheme.typography.labelLarge)
                a.parts.forEach { p ->
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium)
                            if (p.note.isNotBlank()) Hint(p.note)
                        }
                        val main = if (isImperial) String.format(Locale.US, "%.2f in", p.meters / 0.0254) else String.format(Locale.US, "%.1f cm", p.meters * 100)
                        val alt = if (isImperial) String.format(Locale.US, "%.1f cm", p.meters * 100) else String.format(Locale.US, "%.2f in", p.meters / 0.0254)
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                            Text(main, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                            Hint(alt)
                        }
                    }
                }
                a.notes.forEach { Hint("• $it") }
                ReadyCalc.ANTENNA_SAFETY.forEach { Hint("⚠ $it") }
            }.onFailure { Text(it.message ?: "Enter a frequency", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

// ---------------- Coordinates ----------------

@SuppressLint("MissingPermission")
private fun lastKnownFix(context: Context): Pair<Double, Double>? {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null
    val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    return lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
        .maxByOrNull { it.time }?.let { it.latitude to it.longitude }
}

@Composable
internal fun CoordinatesCalculatorCard(planSettings: ReadyPlanSettings, isImperial: Boolean) {
    val context = LocalContext.current
    val home = if (planSettings.homeLat != null && planSettings.homeLon != null) planSettings.homeLat to planSettings.homeLon else null
    var input by rememberSaveable { mutableStateOf(home?.let { String.format(Locale.US, "%.6f, %.6f", it.first, it.second) } ?: "") }
    var target by rememberSaveable { mutableStateOf("") }
    var bearing by rememberSaveable { mutableStateOf("") }
    var decl by rememberSaveable { mutableStateOf(planSettings.magneticDeclination?.toString() ?: "") }
    var gpsNote by remember { mutableStateOf<String?>(null) }

    // Accepts lat/lon in any common form, an MGRS reference or UTM.
    fun parseAny(text: String): Pair<Double, Double> =
        ReadyCalc.parsePosition(text)
            ?: if (Regex("^\\s*\\d{1,2}[C-HJ-NP-X]\\s*[A-HJ-NP-Z]", RegexOption.IGNORE_CASE).containsMatchIn(text)) ReadyCalc.fromMgrs(text) else ReadyCalc.parseLatLon(text)

    val point = runCatching { parseAny(input) }
    val other = if (target.isBlank()) null else runCatching { parseAny(target) }
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_coords")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CalculatorHeader(Icons.Filled.Explore, ReadyTone.GREEN, "Coordinates & bearings", "Lat/lon ↔ UTM ↔ MGRS, distance and compass bearing")
            OutlinedTextField(
                value = input, onValueChange = { input = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Position: 45.5017, -73.5673 · 45°30'N 73°34'W · MGRS · UTM") }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val fix = lastKnownFix(context)
                    if (fix != null) { input = String.format(Locale.US, "%.6f, %.6f", fix.first, fix.second); gpsNote = null }
                    else gpsNote = "No recent GPS fix (allow location in the Sensors tab first)."
                }) { Text("Use GPS") }
                if (home != null) OutlinedButton(onClick = { input = String.format(Locale.US, "%.6f, %.6f", home.first, home.second) }) { Text("Home") }
            }
            gpsNote?.let { Hint(it) }
            point.onSuccess { (lat, lon) ->
                val utm = runCatching { ReadyCalc.toUtm(lat, lon).toString() }
                val mgrs = runCatching { ReadyCalc.toMgrs(lat, lon) }.getOrNull()
                val decimal = formatLatLon(lat, lon)
                SelectableColumn(spacing = 10.dp) {
                    Text("Decimal: $decimal", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.copyOnLongPress(decimal))
                    Text("UTM: ${utm.getOrElse { it.message ?: "—" }}", style = MaterialTheme.typography.bodyMedium, modifier = utm.getOrNull()?.let { Modifier.copyOnLongPress(it) } ?: Modifier)
                    Text("MGRS: ${mgrs ?: "—"}", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = mgrs?.let { Modifier.copyOnLongPress(it) } ?: Modifier)
                }
            }.onFailure { if (input.isNotBlank()) Text(it.message ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            OutlinedTextField(
                value = target, onValueChange = { target = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                label = { Text("Distance & bearing to (lat, lon, MGRS or UTM)") }
            )
            val p = point.getOrNull()
            other?.onSuccess { (lat2, lon2) ->
                if (p != null) {
                    val (km, brg) = ReadyCalc.distanceBearing(p.first, p.second, lat2, lon2)
                    val d = decl.toDoubleOrNull()
                    val dist = if (isImperial) "${String.format(Locale.US, "%.2f", km / 1.609344)} mi" else "${String.format(Locale.US, "%.2f", km)} km"
                    Text(
                        "$dist · bearing ${f1(brg)}° true" + (d?.let { " · ${f1(ReadyCalc.magneticFromTrue(brg, it))}° magnetic" } ?: ""),
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary
                    )
                }
            }?.onFailure { Text(it.message ?: "", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Bearing (°)", bearing, { bearing = it }, Modifier.weight(1f))
                NumField("Declination (° E+, W−)", decl, { decl = it }, Modifier.weight(1f), signed = true)
            }
            val b = bearing.toDoubleOrNull()
            val d = decl.toDoubleOrNull()
            if (b != null && d != null) {
                Text("True ${f1(b)}° → magnetic ${f1(ReadyCalc.magneticFromTrue(b, d))}° · magnetic ${f1(b)}° → true ${f1(ReadyCalc.trueFromMagnetic(b, d))}°",
                    style = MaterialTheme.typography.bodyMedium)
            }
            Hint("Declination is printed on topographic maps (14°W = −14). Magnetic = true − declination.")
        }
    }
}

// ---------------- Sun & moon ----------------

@Composable
internal fun SunMoonCalculatorCard(planSettings: ReadyPlanSettings) {
    val context = LocalContext.current
    val home = if (planSettings.homeLat != null && planSettings.homeLon != null) planSettings.homeLat to planSettings.homeLon else null
    var pos by rememberSaveable { mutableStateOf(home?.let { String.format(Locale.US, "%.4f, %.4f", it.first, it.second) } ?: "") }
    var dayOffset by rememberSaveable { mutableStateOf(0) }
    val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, dayOffset) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dateFmt = remember { SimpleDateFormat("EEE d MMM yyyy", Locale.getDefault()) }
    fun t(ms: Long?) = ms?.let { timeFmt.format(Date(it)) } ?: "—"
    val moon = ReadyCalc.moonPhase(cal.timeInMillis)
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_sun")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CalculatorHeader(Icons.Filled.NightsStay, ReadyTone.ACCENT, "Sun & moon", "Daylight for planning travel and work, moonlight for night moves")
            OutlinedTextField(value = pos, onValueChange = { pos = it }, singleLine = true, modifier = Modifier.fillMaxWidth(), label = { Text("Location (lat, lon)") })
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { lastKnownFix(context)?.let { pos = String.format(Locale.US, "%.4f, %.4f", it.first, it.second) } }) { Text("Use GPS") }
                OutlinedButton(onClick = { dayOffset -= 1 }) { Text("◀") }
                OutlinedButton(onClick = { dayOffset = 0 }) { Text("Today") }
                OutlinedButton(onClick = { dayOffset += 1 }) { Text("▶") }
            }
            Text(dateFmt.format(cal.time), style = MaterialTheme.typography.labelLarge)
            val ll = runCatching { ReadyCalc.parseLatLon(pos) }.getOrNull()
            if (ll != null) {
                val s = ReadyCalc.sunTimes(ll.first, ll.second, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    MetricOutputBox("SUNRISE", t(s.sunrise), "first light ${t(s.civilDawn)}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                    MetricOutputBox("SUNSET", t(s.sunset), "last light ${t(s.civilDusk)}", MaterialTheme.colorScheme.primary, Modifier.weight(1f))
                }
                Text(
                    when (s.polar) { "up" -> "Sun stays up all day"; "down" -> "Sun stays below the horizon"; else -> "${f1(s.daylightHours)} h of daylight · solar noon ${t(s.solarNoon)}" },
                    style = MaterialTheme.typography.bodyMedium
                )
            } else Hint("Enter a location or set your home coordinates in the plan.")
            MetricOutputBox(
                "MOON", moon.phase, "${moon.illuminationPct} % lit · full in ${f1(moon.daysToFull)} d · new in ${f1(moon.daysToNew)} d",
                MaterialTheme.colorScheme.secondary, Modifier.fillMaxWidth()
            )
            Hint("Times are in this phone's time zone. Civil twilight: enough light to work outside without a lamp.")
        }
    }
}

// ---------------- Bug-out range ----------------

@Composable
internal fun BugOutRangeCalculatorCard(
    isImperial: Boolean,
    planSettings: ReadyPlanSettings,
    meetingPoints: List<ReadyMeetingPoint>,
    vehicles: List<com.example.data.model.ReadyVehicle>
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val first = vehicles.firstOrNull()
    var tank by rememberSaveable { mutableStateOf(first?.tankLiters?.takeIf { it > 0 }?.toString() ?: if (first == null) "60" else "") }
    var pct by rememberSaveable { mutableStateOf(first?.fuelPct?.toString() ?: "75") }
    var cons by rememberSaveable { mutableStateOf(first?.fullConsumption?.let(::f1) ?: "9") }
    var extra by rememberSaveable { mutableStateOf(first?.extraL?.toString() ?: "0") }
    val r = ReadyCalc.vehicleRange(tank.toDoubleOrNull() ?: 0.0, pct.toDoubleOrNull() ?: 0.0, cons.toDoubleOrNull() ?: 0.0, extra.toDoubleOrNull() ?: 0.0)
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("calc_card_range")) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            CalculatorHeader(Icons.Filled.DirectionsCar, ReadyTone.RED, "Bug-out range", "Tank + cans, keeping a 10 % reserve, against your meeting points")
            if (vehicles.isNotEmpty()) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(vehicles) { v ->
                        FilterChip(selected = false, onClick = {
                            // What the plan does not say stays empty, rather than keeping another vehicle's.
                            tank = v.tankLiters?.toString() ?: ""; pct = v.fuelPct.toString()
                            cons = v.fullConsumption?.let(::f1) ?: ""; extra = v.extraL.toString()
                        }, label = { Text(v.name) })
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("Tank (L)", tank, { tank = it }, Modifier.weight(1f))
                NumField("Fill %", pct, { pct = it }, Modifier.weight(0.8f))
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                NumField("L/100 km loaded", cons, { cons = it }, Modifier.weight(1f))
                NumField("Cans (L)", extra, { extra = it }, Modifier.weight(0.8f))
            }
            if (r != null) {
                MetricOutputBox("RANGE", if (isImperial) "${r.miles} mi" else "${r.km} km", "${f1(r.liters)} L of fuel", statusColors.ready, Modifier.fillMaxWidth())
                val home = if (planSettings.homeLat != null && planSettings.homeLon != null) planSettings.homeLat to planSettings.homeLon else null
                meetingPoints.forEach { mp ->
                    val km = mp.distanceKm ?: if (home != null && mp.lat != null && mp.lon != null)
                        ReadyCalc.distanceBearing(home.first, home.second, mp.lat, mp.lon).first * 1.3 else null
                    if (km != null) {
                        val ok = r.km >= km
                        Text(
                            "${if (ok) "✓" else "✗"} ${mp.name}: ${if (isImperial) "${(km / 1.609344).roundToInt()} mi" else "${km.roundToInt()} km"}" +
                                if (mp.distanceKm == null) " (est. by road)" else "",
                            color = if (ok) statusColors.ready else statusColors.critical,
                            style = MaterialTheme.typography.bodyMedium
                        )
                    }
                }
            }
            Hint("Road distance is estimated as 1.3 × the straight line when a meeting point has coordinates but no distance.")
        }
    }
}
