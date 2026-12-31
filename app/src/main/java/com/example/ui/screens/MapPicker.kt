package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One map in the picker. */
internal data class MapChoice(
    val key: String,
    val name: String,
    val detail: String,
    /** A PDF with no position data opens in the page viewer, so it can't be the map shown by default. */
    val canBeDefault: Boolean = true,
    val onSelect: () -> Unit,
    /** Deletes the map; only for map files kept on this phone. */
    val onRemove: (() -> Unit)? = null,
    /** Copies it, or what the Hub has of it, to this phone; null when there is nothing to copy. */
    val onCopy: (() -> Unit)? = null
)

/** The map's only header: back, and the name of the map shown, which opens the picker. Slim, to leave room for the map. */
@Composable
internal fun MapTopBar(mapName: String, onBack: () -> Unit, onPickMap: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("subpage_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clickable(onClickLabel = "Choose a map", role = Role.Button, onClick = onPickMap)
                    .padding(horizontal = 4.dp)
                    .testTag("map_picker_button"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    mapName,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Icon(Icons.Filled.ArrowDropDown, contentDescription = null)
            }
        }
    }
}

/** Everything about which map is shown: pick, add or remove one, choose the default, and see or clear saved tiles. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MapPickerSheet(
    maps: List<MapChoice>,
    selectedKey: String,
    defaultKey: String,
    /** True when this phone has its own default instead of the Hub's. */
    hasOwnDefault: Boolean,
    /** Size of the saved tiles, null while it is being measured. */
    savedSize: String?,
    canClear: Boolean,
    onSetDefault: (key: String) -> Unit,
    onUseHubDefault: () -> Unit,
    onAddFile: () -> Unit,
    onClearSaved: () -> Unit,
    onDismiss: () -> Unit
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("map_picker_sheet")) {
            item {
                Text("Maps", style = MaterialTheme.typography.titleLarge)
                Text("★ marks the map that opens by default on this phone. Tap another star to change it.", style = MaterialTheme.typography.bodySmall, color = muted)
                if (hasOwnDefault) TextButton(onClick = onUseHubDefault) { Text("Use the same default as the Hub") }
                Spacer(Modifier.height(4.dp))
            }
            items(maps, key = { it.key }) { m ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 52.dp)
                            .selectable(selected = m.key == selectedKey, role = Role.RadioButton, onClick = m.onSelect)
                            .testTag("map_choice_${m.key}"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = m.key == selectedKey, onClick = null, modifier = Modifier.padding(end = 12.dp))
                        Column {
                            Text(m.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(m.detail, style = MaterialTheme.typography.bodySmall, color = muted)
                        }
                    }
                    m.onCopy?.let { copy ->
                        IconButton(onClick = copy, modifier = Modifier.testTag("map_copy_${m.key}")) { Icon(Icons.Filled.Download, "Copy ${m.name} to this phone") }
                    }
                    m.onRemove?.let { remove ->
                        IconButton(onClick = remove) { Icon(Icons.Filled.Delete, "Remove ${m.name}") }
                    }
                    if (m.canBeDefault) {
                        val isDefault = m.key == defaultKey
                        IconButton(onClick = { if (!isDefault) onSetDefault(m.key) }) {
                            Icon(
                                if (isDefault) Icons.Filled.Star else Icons.Filled.StarBorder,
                                if (isDefault) "${m.name} opens by default" else "Open ${m.name} by default",
                                tint = if (isDefault) MaterialTheme.colorScheme.primary else muted
                            )
                        }
                    }
                }
            }
            item {
                TextButton(onClick = onAddFile) {
                    Icon(Icons.Filled.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text("Add map file")
                }
                Text("Maps downloaded in the Library are listed here too.", style = MaterialTheme.typography.bodySmall, color = muted)
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Saved for offline: ${savedSize ?: "…"}", style = MaterialTheme.typography.bodyLarge)
                        Text("Areas of online and Hub maps you view are kept, and online ones refreshed monthly when online.", style = MaterialTheme.typography.bodySmall, color = muted)
                    }
                    TextButton(enabled = canClear, onClick = onClearSaved) { Text("Clear") }
                }
                Text(
                    "Long-press the map to add a place, tap a place for details.",
                    style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(top = 8.dp)
                )
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}
