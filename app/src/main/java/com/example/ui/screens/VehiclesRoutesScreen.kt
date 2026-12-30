package com.example.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Place
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.local.ReadyCalc
import com.example.data.model.ReadyVehicle
import com.example.data.model.ReadyWaypoint
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyProgressBar
import com.example.ui.components.ReadyTone
import com.example.ui.components.SelectableColumn
import com.example.ui.components.copyOnLongPress
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors
import java.util.Locale
import kotlin.math.roundToInt

private val VEHICLE_FUEL_TYPES = listOf("gasoline", "diesel", "electric", "other")
// Same kinds as the server's waypoints schema, so they survive a Hub sync.
private val WAYPOINT_KINDS = listOf("water", "cache", "shelter", "medical", "fuel", "food", "hazard", "checkpoint", "other")

@Composable
fun VehiclesRoutesScreen(
    vehicles: List<ReadyVehicle>,
    waypoints: List<ReadyWaypoint>,
    onBack: () -> Unit,
    onSaveVehicle: (
        existingId: Long?,
        name: String,
        makeModel: String,
        fuelType: String,
        tankLiters: Double?,
        fuelPct: Int,
        rangeKm: Double?,
        rangeChanged: Boolean,
        hasKit: Boolean,
        lastService: String?,
        notes: String
    ) -> Unit,
    onUpdateVehicleFuel: (Long, Int) -> Unit,
    onDeleteVehicle: (Long) -> Unit,
    onSaveWaypoint: (
        existingId: Long?,
        name: String,
        kind: String,
        address: String,
        lat: Double?,
        lng: Double?,
        distanceKm: Double?,
        route: String,
        notes: String
    ) -> Unit,
    onDeleteWaypoint: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppMap = com.example.ui.screens.LocalOpenInAppMap.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var waypointFilter by rememberSaveable { mutableStateOf("all") }
    var showAdd by remember { mutableStateOf(false) }
    var editingVehicle by remember { mutableStateOf<ReadyVehicle?>(null) }
    var editingWaypoint by remember { mutableStateOf<ReadyWaypoint?>(null) }

    val filteredWaypoints = remember(waypoints, waypointFilter) {
        if (waypointFilter == "all") waypoints
        else waypoints.filter { it.kind.equals(waypointFilter, ignoreCase = true) }
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = {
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
                    IconButton(onClick = onBack, modifier = Modifier.testTag("vehicles_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "Vehicles & Routes",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 0) "Add Vehicle" else "Add Waypoint") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("vehicles_add_fab")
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
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surface) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Vehicles (${vehicles.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Waypoints (${waypoints.size})") })
                }

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (tab == 0) {
                        if (vehicles.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    icon = Icons.Filled.DirectionsCar,
                                    title = "No vehicles tracked yet",
                                    subtitle = "Keep fuel level, estimated range, trunk emergency kit status, and service dates ready for evacuation.",
                                    actionLabel = "Add Vehicle",
                                    onAction = { showAdd = true }
                                )
                            }
                        } else {
                            items(vehicles, key = { it.id }) { v ->
                                val tone = when {
                                    v.fuelPct >= 70 -> ReadyTone.GREEN
                                    v.fuelPct >= 40 -> ReadyTone.YELLOW
                                    else -> ReadyTone.RED
                                }
                                ReadyCard(
                                    onClick = { editingVehicle = v },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("vehicle_card_${v.id}")
                                ) {
                                    Column(
                                        modifier = Modifier.padding(16.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            ReadyIconTile(Icons.Filled.DirectionsCar, tone)
                                            Spacer(modifier = Modifier.width(12.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(v.name, style = MaterialTheme.typography.titleMedium)
                                                val sub = listOfNotNull(
                                                    v.makeModel.takeIf { it.isNotBlank() },
                                                    v.fuelType.replaceFirstChar { it.uppercase() },
                                                    if ((v.tankLiters ?: 0.0) > 0) "${v.tankLiters?.roundToInt()}L tank" else null
                                                ).joinToString(" · ")
                                                if (sub.isNotBlank()) {
                                                    Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            ReadyBadge("${v.fuelPct}%", tone)
                                            IconButton(
                                                onClick = { editingVehicle = v },
                                                modifier = Modifier.testTag("vehicle_edit_${v.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, contentDescription = "Edit vehicle", modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteVehicle(v.id) }) {
                                                Icon(Icons.Filled.Delete, contentDescription = "Delete vehicle", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            v.estimatedRangeKm?.let { ReadyBadge(text = "~${it.roundToInt()} km left", tone = tone) }
                                            ReadyBadge(
                                                text = if (v.hasKit) "Car kit stocked" else "No car kit",
                                                tone = if (v.hasKit) ReadyTone.GREEN else ReadyTone.YELLOW
                                            )
                                            if (!v.lastService.isNullOrBlank()) {
                                                ReadyBadge("Serviced ${v.lastService}", ReadyTone.NEUTRAL)
                                            }
                                        }
                                        ReadyProgressBar(
                                            progress = v.fuelPct / 100f,
                                            color = when (tone) {
                                                ReadyTone.GREEN -> LocalFieldsteadStatusColors.current.ready
                                                ReadyTone.YELLOW -> LocalFieldsteadStatusColors.current.warning
                                                else -> LocalFieldsteadStatusColors.current.critical
                                            },
                                            height = 6.dp
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                Icons.Filled.LocalGasStation,
                                                contentDescription = null,
                                                modifier = Modifier.size(16.dp),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            Spacer(Modifier.width(8.dp))
                                            var draftPct by remember(v.id, v.fuelPct) { mutableStateOf(v.fuelPct.toFloat()) }
                                            Slider(
                                                value = draftPct,
                                                onValueChange = { draftPct = it },
                                                // Saved once, when the finger is lifted.
                                                onValueChangeFinished = { if (draftPct.roundToInt() != v.fuelPct) onUpdateVehicleFuel(v.id, draftPct.roundToInt()) },
                                                valueRange = 0f..100f,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                        if (v.notes.isNotBlank()) {
                                            Text(v.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                item {
                                    FilterChip(
                                        selected = waypointFilter == "all",
                                        onClick = { waypointFilter = "all" },
                                        label = { Text("All (${waypoints.size})") }
                                    )
                                }
                                items(WAYPOINT_KINDS) { kind ->
                                    val count = waypoints.count { it.kind.equals(kind, ignoreCase = true) }
                                    FilterChip(
                                        selected = waypointFilter == kind,
                                        onClick = { waypointFilter = kind },
                                        label = { Text("${kind.replaceFirstChar { it.uppercase() }} ($count)") }
                                    )
                                }
                            }
                        }
                        if (filteredWaypoints.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    icon = Icons.Filled.Explore,
                                    title = "No waypoints saved",
                                    subtitle = "Store evacuation routes, water sources, fuel stops, shelters, and offline GPS coordinates.",
                                    actionLabel = "Add Waypoint",
                                    onAction = { showAdd = true }
                                )
                            }
                        } else {
                            items(filteredWaypoints, key = { it.id }) { wp ->
                                val tone = when (wp.kind.lowercase()) {
                                    "evac", "rally" -> ReadyTone.RED
                                    "water", "shelter" -> ReadyTone.BLUE
                                    "medical" -> ReadyTone.GREEN
                                    else -> ReadyTone.YELLOW
                                }
                                ReadyCard(
                                    onClick = { editingWaypoint = wp },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("waypoint_card_${wp.id}")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(14.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        ReadyIconTile(Icons.Filled.Place, tone)
                                        Spacer(modifier = Modifier.width(12.dp))
                                        SelectableColumn(Modifier.weight(1f), spacing = 4.dp) {
                                            DisableSelection {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    ReadyBadge(wp.kind.uppercase(), tone)
                                                    if (wp.distanceKm != null) {
                                                        ReadyBadge("${String.format(Locale.US, "%.1f", wp.distanceKm)} km", ReadyTone.NEUTRAL)
                                                    }
                                                }
                                            }
                                            Text(wp.name, style = MaterialTheme.typography.titleMedium)
                                            if (wp.address.isNotBlank()) {
                                                Text(wp.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (wp.lat != null && wp.lng != null) {
                                                val position = formatLatLon(wp.lat, wp.lng)
                                                Text(
                                                    text = "GPS: $position",
                                                    modifier = Modifier.copyOnLongPress(position),
                                                    fontFamily = JetBrainsMonoFontFamily,
                                                    fontWeight = FontWeight.Medium,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.primary
                                                )
                                            }
                                            if (wp.route.isNotBlank()) {
                                                Text("Route: ${wp.route}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                            }
                                            if (wp.notes.isNotBlank()) {
                                                Text(wp.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        if ((wp.lat != null && wp.lng != null) || wp.address.isNotBlank()) {
                                            IconButton(
                                                onClick = {
                                                    openInAppMap(
                                                        MapFocus(key = "wp${wp.id}", label = wp.name, lat = wp.lat, lon = wp.lng, address = wp.address)
                                                    )
                                                },
                                                modifier = Modifier.testTag("waypoint_open_maps_${wp.id}")
                                            ) {
                                                Icon(
                                                    imageVector = Icons.Filled.Map,
                                                    contentDescription = "Open ${wp.name} in maps",
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                        IconButton(
                                            onClick = { editingWaypoint = wp },
                                            modifier = Modifier.testTag("waypoint_edit_${wp.id}")
                                        ) {
                                            Icon(Icons.Filled.Edit, contentDescription = "Edit waypoint", modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteWaypoint(wp.id) }) {
                                            Icon(Icons.Filled.Delete, contentDescription = "Delete waypoint", modifier = Modifier.size(18.dp))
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

    // Vehicle Add / Edit Dialog
    if ((showAdd && tab == 0) || editingVehicle != null) {
        val target = editingVehicle
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var makeModel by remember(target?.id) { mutableStateOf(target?.makeModel ?: "") }
        var fuelType by remember(target?.id) { mutableStateOf(target?.fuelType ?: "gasoline") }
        var tankLiters by remember(target?.id) { mutableStateOf(com.example.ui.components.numberText(target?.tankLiters)) }
        var fuelPct by remember(target?.id) { mutableStateOf(target?.fuelPct?.toString() ?: "80") }
        var rangeKm by remember(target?.id) { mutableStateOf(target?.rangeKm?.roundToInt()?.toString() ?: "") }
        var hasKit by remember(target?.id) { mutableStateOf(target?.hasKit ?: true) }
        var lastService by remember(target?.id) { mutableStateOf(target?.lastService ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }

        AlertDialog(
            onDismissRequest = { showAdd = false; editingVehicle = null },
            title = { Text(if (target == null) "Add Vehicle" else "Edit Vehicle") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Vehicle Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = makeModel, onValueChange = { makeModel = it }, label = { Text("Make & Model (e.g. Subaru Outback)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(VEHICLE_FUEL_TYPES) { ft ->
                            FilterChip(selected = fuelType.equals(ft, true), onClick = { fuelType = ft }, label = { Text(ft.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = tankLiters,
                            onValueChange = { tankLiters = com.example.ui.components.decimalInput(it) },
                            label = { Text("Tank (L)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = fuelPct,
                            onValueChange = { fuelPct = it.filter { c -> c.isDigit() } },
                            label = { Text("Fuel %") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = rangeKm,
                            onValueChange = { rangeKm = com.example.ui.components.decimalInput(it) },
                            label = { Text("Full Range (km)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = lastService,
                            onValueChange = { lastService = it },
                            label = { Text("Last Service") },
                            placeholder = { Text("YYYY-MM-DD") },
                            isError = com.example.data.model.ReadyDateUtil.isBadDate(lastService),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Emergency kit in trunk")
                        Switch(checked = hasKit, onCheckedChange = { hasKit = it })
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (tires, hitch, spare cans)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && !com.example.data.model.ReadyDateUtil.isBadDate(lastService),
                    onClick = {
                        // Untouched figures keep what the plan has: the range shown is rounded, and worked out from the consumption.
                        val sameRange = target != null && rangeKm == (target.rangeKm?.roundToInt()?.toString() ?: "") && tankLiters == com.example.ui.components.numberText(target.tankLiters)
                        onSaveVehicle(
                            target?.id,
                            name,
                            makeModel,
                            fuelType,
                            tankLiters.toDoubleOrNull(),
                            (fuelPct.toIntOrNull() ?: 75).coerceIn(0, 100),
                            rangeKm.toDoubleOrNull(),
                            !sameRange,
                            hasKit,
                            lastService.ifBlank { null },
                            notes
                        )
                        showAdd = false
                        editingVehicle = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingVehicle = null }) { Text("Cancel") } }
        )
    }

    // Waypoint Add / Edit Dialog
    if ((showAdd && tab == 1) || editingWaypoint != null) {
        val context = LocalContext.current
        val target = editingWaypoint
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var kind by remember(target?.id) { mutableStateOf(target?.kind ?: "other") }
        var address by remember(target?.id) { mutableStateOf(target?.address ?: "") }
        var position by remember(target?.id) { mutableStateOf(if (target?.lat != null && target.lng != null) formatLatLon(target.lat, target.lng) else "") }
        val parsed = ReadyCalc.parsePosition(position)
        val positionError = position.isNotBlank() && parsed == null
        var distKm by remember(target?.id) { mutableStateOf(target?.distanceKm?.toString() ?: "") }
        var route by remember(target?.id) { mutableStateOf(target?.route ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        var gpsHint by remember { mutableStateOf("") }

        val gpsPermLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { res ->
            val ok = res[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                res[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            if (ok) {
                val loc = fetchLastKnownLocation(context)
                if (loc != null) {
                    position = formatLatLon(loc.latitude, loc.longitude)
                    gpsHint = "Captured GPS (±${loc.accuracy.roundToInt()}m)"
                } else {
                    gpsHint = "No cached GPS fix yet — open Field Tools → Sensors for live lock"
                }
            } else {
                gpsHint = "Location permission denied"
            }
        }

        AlertDialog(
            onDismissRequest = { showAdd = false; editingWaypoint = null },
            title = { Text(if (target == null) "Add Waypoint" else "Edit Waypoint") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Waypoint Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(WAYPOINT_KINDS) { k ->
                            FilterChip(selected = kind.equals(k, true), onClick = { kind = k }, label = { Text(k.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address / Landmark") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedButton(
                        onClick = {
                            if (hasLocationPermission(context)) {
                                val loc = fetchLastKnownLocation(context)
                                if (loc != null) {
                                    position = formatLatLon(loc.latitude, loc.longitude)
                                    gpsHint = "Captured GPS (±${loc.accuracy.roundToInt()}m)"
                                } else {
                                    gpsHint = "No cached GPS fix yet — open Field Tools → Sensors for live lock"
                                }
                            } else {
                                gpsPermLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION
                                    )
                                )
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("waypoint_use_gps_button")
                    ) {
                        Icon(Icons.Filled.GpsFixed, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Use Current GPS Coordinates")
                    }
                    if (gpsHint.isNotBlank()) {
                        Text(gpsHint, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    OutlinedTextField(
                        value = position,
                        onValueChange = { position = it },
                        label = { Text("Position: lat, lon, MGRS or UTM") },
                        isError = positionError,
                        supportingText = {
                            Text(
                                when {
                                    positionError -> "Not a position. Try 45.5017, -73.5673 · 42.36N 71.06W · 45°30'N 73°34'W · 18T XR 11 34"
                                    parsed != null -> "= ${formatLatLon(parsed.first, parsed.second)}"
                                    else -> "Required. To find an address, search for it on Offline maps"
                                }
                            )
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("waypoint_position")
                    )
                    OutlinedTextField(
                        value = distKm,
                        onValueChange = { distKm = com.example.ui.components.decimalInput(it) },
                        label = { Text("Distance from home (km)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(value = route, onValueChange = { route = it }, label = { Text("Route / Back-road notes") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Additional notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(
                    enabled = name.isNotBlank() && parsed != null,
                    onClick = {
                        onSaveWaypoint(
                            target?.id,
                            name,
                            kind,
                            address,
                            parsed?.first,
                            parsed?.second,
                            distKm.toDoubleOrNull(),
                            route,
                            notes
                        )
                        showAdd = false
                        editingWaypoint = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingWaypoint = null }) { Text("Cancel") } }
        )
    }
}
