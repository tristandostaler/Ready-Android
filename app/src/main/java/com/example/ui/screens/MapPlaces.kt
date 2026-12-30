package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.GpsFixed
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.local.ReadyCalc
import com.example.data.repository.FieldsteadRepository
import kotlinx.coroutines.launch
import java.util.Locale

/** One place in the map's list: home ("home"), a meeting point ("mp<id>") or a waypoint ("wp<id>"). */
internal data class MapPlace(
    val key: String,
    val name: String,
    val glyph: String,
    val kindLabel: String,
    val kind: String,
    val address: String,
    val notes: String,
    val lat: Double?,
    val lon: Double?
) {
    val hasLocation get() = lat != null && lon != null
    val isHome get() = key == "home"
}

/** Pin labels that are not addresses, so they are not offered as one. */
internal const val ENTERED_POSITION = "Position you entered"
internal const val GPS_POSITION = "My GPS position"

internal fun formatLatLon(lat: Double, lon: Double) = String.format(Locale.US, "%.6f, %.6f", lat, lon)

/** Address search results, shared by the places sheet and the edit dialog. */
@Composable
private fun SearchResults(
    searching: Boolean,
    error: String?,
    hits: List<FieldsteadRepository.GeoHit>,
    pickLabel: String,
    onPick: (FieldsteadRepository.GeoHit) -> Unit
) {
    if (searching) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
        Text("Searching…", style = MaterialTheme.typography.bodySmall)
    }
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    hits.forEach { h ->
        Row(
            Modifier.fillMaxWidth().clickable { onPick(h) }.padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(h.name, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(formatLatLon(h.lat, h.lon), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text(pickLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Runs an address search and keeps its state; typed positions (lat/lon, MGRS, UTM) never leave the phone. */
private class AddressSearch(private val geocode: suspend (String) -> Result<List<FieldsteadRepository.GeoHit>>) {
    var searching by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var hits by mutableStateOf<List<FieldsteadRepository.GeoHit>>(emptyList())

    suspend fun run(query: String) {
        searching = true; error = null; hits = emptyList()
        geocode(query)
            .onSuccess { hits = it; if (it.isEmpty()) error = "No place found for \"${query.trim()}\". Try adding the town, or enter coordinates." }
            .onFailure { error = it.message ?: "The address search failed" }
        searching = false
    }

    fun clear() { searching = false; error = null; hits = emptyList() }
}

/**
 * The map's places: find an address or a position (lat/lon, MGRS or UTM), drop a pin at the GPS position, and
 * go to, edit or locate each saved place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapPlacesSheet(
    places: List<MapPlace>,
    from: Pair<Double, Double>?,
    fromLabel: String,
    gps: Pair<Double, Double>?,
    isOnline: Boolean,
    geocode: suspend (String) -> Result<List<FieldsteadRepository.GeoHit>>,
    onGoTo: (MapPlace) -> Unit,
    onEdit: (MapPlace) -> Unit,
    onDropPin: (lat: Double, lon: Double, label: String?) -> Unit,
    onSetLocation: (MapPlace, lat: Double, lon: Double) -> Unit,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val search = remember { AddressSearch(geocode) }
    var query by remember { mutableStateOf("") }
    // A saved place with no position, being placed from its address.
    var locating by remember { mutableStateOf<MapPlace?>(null) }

    fun submit() {
        val q = query.trim()
        if (q.isEmpty()) return
        val pos = ReadyCalc.parsePosition(q)
        val target = locating
        when {
            pos != null && target != null -> onSetLocation(target, pos.first, pos.second)
            pos != null -> onDropPin(pos.first, pos.second, ENTERED_POSITION)
            ReadyCalc.looksLikePosition(q) -> { search.clear(); search.error = ReadyCalc.POSITION_HELP }
            else -> scope.launch { search.run(q) }
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("map_places_sheet"),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            item {
                Text("Places", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(6.dp))
                locating?.let { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Placing ${p.glyph} ${p.name}: search its address or type its position", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { locating = null; search.clear() }) { Text("Cancel") }
                    }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it; search.error = null },
                    singleLine = true,
                    label = { Text("Coordinates or address") },
                    placeholder = { Text("45.5017, -73.5673") },
                    trailingIcon = { IconButton(onClick = { submit() }, enabled = query.isNotBlank() && !search.searching) { Icon(Icons.Filled.Search, "Search") } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                    modifier = Modifier.fillMaxWidth().testTag("map_places_search")
                )
                // How the position was understood, so a mistake shows before it is used.
                val read = ReadyCalc.parsePosition(query)
                if (search.error == null && !search.searching && search.hits.isEmpty()) Text(
                    when {
                        read != null -> "= ${formatLatLon(read.first, read.second)}"
                        !isOnline && query.isNotBlank() -> "Offline: addresses can't be looked up, but coordinates work."
                        else -> "42.36N 71.06W, 45°30'N 73°34'W, MGRS and UTM work too, also offline."
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SearchResults(search.searching, search.error, search.hits, if (locating != null) "Use" else "Show") { h ->
                    val target = locating
                    if (target != null) onSetLocation(target, h.lat, h.lon) else onDropPin(h.lat, h.lon, h.name)
                }
                if (gps != null && locating == null) {
                    TextButton(onClick = { onDropPin(gps.first, gps.second, GPS_POSITION) }) {
                        Icon(Icons.Filled.GpsFixed, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Drop a pin at my GPS position")
                    }
                } else if (gps != null) {
                    val target = locating!!
                    TextButton(onClick = { onSetLocation(target, gps.first, gps.second) }) {
                        Icon(Icons.Filled.GpsFixed, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Use my GPS position")
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                if (places.isEmpty()) Text(
                    "No places yet. Long-press the map, or search above, then add a waypoint or meeting point.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            items(places, key = { it.key }) { p ->
                val sub = when {
                    p.hasLocation && from != null -> {
                        val (km, brg) = ReadyCalc.distanceBearing(from.first, from.second, p.lat!!, p.lon!!)
                        String.format(Locale.US, "%s · %.1f km %s · %.0f°", p.kindLabel, km, fromLabel, brg)
                    }
                    p.hasLocation -> p.kindLabel
                    p.address.isNotBlank() -> "${p.kindLabel} · not on the map · tap to find \"${p.address}\""
                    else -> "${p.kindLabel} · not on the map · tap to set its position"
                }
                Row(
                    Modifier.fillMaxWidth().clickable {
                        when {
                            p.hasLocation -> onGoTo(p)
                            p.address.isNotBlank() -> { locating = p; query = p.address; scope.launch { search.run(p.address) } }
                            else -> { locating = p; query = ""; search.clear() }
                        }
                    }.padding(vertical = 6.dp).testTag("map_place_${p.key}"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(p.glyph, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(end = 10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(sub, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                            color = if (p.hasLocation) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary)
                    }
                    IconButton(onClick = { onEdit(p) }) { Icon(Icons.Filled.Edit, "Edit ${p.name}") }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** Edits a place: name, kind, address, notes and position (typed, from GPS, or from its address). */
@Composable
internal fun MapPlaceEditDialog(
    place: MapPlace,
    kinds: List<Pair<String, String>>, // kind to glyph
    gps: Pair<Double, Double>?,
    isOnline: Boolean,
    geocode: suspend (String) -> Result<List<FieldsteadRepository.GeoHit>>,
    onSave: (name: String, kind: String, address: String, notes: String, lat: Double?, lon: Double?) -> Unit,
    onDelete: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    val scope = rememberCoroutineScope()
    val search = remember { AddressSearch(geocode) }
    var name by remember { mutableStateOf(place.name) }
    var kind by remember { mutableStateOf(place.kind) }
    var address by remember { mutableStateOf(place.address) }
    var notes by remember { mutableStateOf(place.notes) }
    var position by remember { mutableStateOf(if (place.hasLocation) formatLatLon(place.lat!!, place.lon!!) else "") }
    val parsed = ReadyCalc.parsePosition(position)
    val positionError = position.isNotBlank() && parsed == null
    // A waypoint is a place on the map: the Hub refuses one without a position. A meeting point can do without.
    val needsPosition = place.isHome || place.key.startsWith("wp")
    val canSave = !positionError && (if (place.isHome) parsed != null else name.isNotBlank() && (parsed != null || !needsPosition))

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (place.isHome) "Home location" else "Edit ${place.kindLabel.lowercase()}") },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!place.isHome) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                    // Start scrolled to the place's kind, so the selected chip is in view.
                    val chips = rememberLazyListState(initialFirstVisibleItemIndex = kinds.indexOfFirst { it.first == place.kind }.coerceAtLeast(0))
                    LazyRow(state = chips, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(kinds) { (k, glyph) -> FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text("$glyph $k".trim()) }) }
                    }
                    OutlinedTextField(
                        value = address, onValueChange = { address = it; search.clear() }, label = { Text("Address") },
                        modifier = Modifier.fillMaxWidth(),
                        trailingIcon = {
                            IconButton(enabled = address.isNotBlank() && isOnline && !search.searching, onClick = { scope.launch { search.run(address) } }) {
                                Icon(Icons.Filled.Search, "Find this address on the map")
                            }
                        },
                        supportingText = { Text(if (isOnline) "🔍 finds its position on the map" else "Offline: enter the position below instead") }
                    )
                    SearchResults(search.searching, search.error, search.hits, "Use") { h -> position = formatLatLon(h.lat, h.lon); search.clear() }
                }
                OutlinedTextField(
                    value = position, onValueChange = { position = it },
                    singleLine = true,
                    label = { Text("Position: lat, lon, MGRS or UTM") },
                    isError = positionError,
                    supportingText = {
                        Text(
                            when {
                                positionError -> "Not a position. Try 45.5017, -73.5673 · 42.36N 71.06W · 45°30'N 73°34'W · 18T XR 11 34"
                                parsed != null -> "= ${formatLatLon(parsed.first, parsed.second)}" + runCatching { " · MGRS " + ReadyCalc.toMgrs(parsed.first, parsed.second) }.getOrDefault("")
                                needsPosition -> "Required"
                                else -> "Empty = not shown on the map"
                            }
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                if (gps != null) OutlinedButton(onClick = { position = formatLatLon(gps.first, gps.second) }) {
                    Icon(Icons.Filled.GpsFixed, null, Modifier.size(18.dp)); Spacer(Modifier.size(6.dp)); Text("Use my GPS position")
                }
                if (!place.isHome) OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete this ${place.kindLabel.lowercase()}", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(enabled = canSave, onClick = { onSave(name, kind, address, notes, parsed?.first, parsed?.second) }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
