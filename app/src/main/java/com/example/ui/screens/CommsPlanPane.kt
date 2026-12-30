package com.example.ui.screens

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.ReadyCheckin
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyRadioChannel
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Comms "Plan" tab: PACE plan, family primary / backup radio channel, radio check-in schedule,
 * emergency numbers and utility shut-offs. All are Hub settings (synced, editable offline).
 */
fun LazyListScope.commsPlanItems(
    plan: ReadyPlanSettings,
    radioChannels: List<ReadyRadioChannel>,
    onSave: (JSONObject) -> Unit,
    onEditCheckin: (Int) -> Unit
) {
    item(key = "plan_pace") {
        PlanCard("PACE plan", "How you reach each other, in order. Printed in the binder.") {
            PlanTextField("P · Primary", plan.pacePrimary, "pace_primary", onSave)
            PlanTextField("A · Alternate", plan.paceAlternate, "pace_alternate", onSave)
            PlanTextField("C · Contingency", plan.paceContingency, "pace_contingency", onSave)
            PlanTextField("E · Emergency", plan.paceEmergency, "pace_emergency", onSave)
            PlanTextField("Comms notes", plan.commsNotes, "comms_notes", onSave, singleLine = false)
        }
    }

    item(key = "plan_channels") {
        PlanCard("Family channels", "Printed on the wallet cards.") {
            ChannelPicker("Primary", plan.radioPrimaryChannel, radioChannels) { id ->
                onSave(JSONObject().put("radio_primary_channel", id ?: JSONObject.NULL))
            }
            ChannelPicker("Backup", plan.radioBackupChannel, radioChannels) { id ->
                onSave(JSONObject().put("radio_backup_channel", id ?: JSONObject.NULL))
            }
            if (radioChannels.isEmpty()) {
                Text("Add channels on the Radio tab first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    item(key = "plan_checkins") {
        PlanCard("Radio check-ins", "When everyone turns the radio on to report in.") {
            val next = plan.nextCheckin()
            if (next != null) {
                Text(
                    "Next: ${SimpleDateFormat("EEE HH:mm", Locale.getDefault()).format(Date(next.second))}" +
                        (next.first.channel.takeIf { it.isNotBlank() }?.let { " on $it" } ?: ""),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            plan.checkins.forEachIndexed { i, c ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${c.label()} · ${c.durationMin} min", style = MaterialTheme.typography.bodyMedium)
                        val sub = listOf(c.channel, c.notes).filter { it.isNotBlank() }.joinToString(" · ")
                        if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onEditCheckin(i) }) { Text("Edit") }
                    IconButton(onClick = {
                        val updated = plan.checkins.toMutableList().apply { removeAt(i) }
                        onSave(JSONObject().put("checkins", ReadyPlanSettings.checkinsJson(updated)))
                    }) {
                        Icon(Icons.Filled.DeleteOutline, "Remove check-in", modifier = Modifier.size(20.dp))
                    }
                }
            }
            OutlinedButton(onClick = { onEditCheckin(-1) }, modifier = Modifier.testTag("plan_add_checkin")) { Text("Add check-in") }
        }
    }

    item(key = "plan_numbers") {
        PlanCard("Emergency numbers & shut-offs", "Printed on page one of the binder.") {
            PlanTextField("Emergency number", plan.emergencyNumber, "emergency_number", onSave)
            PlanTextField("Poison control", plan.poisonControl, "poison_control", onSave)
            PlanTextField("Utility outage line", plan.utilityOutageLine, "utility_outage_line", onSave)
            PlanTextField("Water main shut-off", plan.waterShutoff, "water_shutoff", onSave)
            PlanTextField("Gas shut-off", plan.gasShutoff, "gas_shutoff", onSave)
            PlanTextField("Electrical panel", plan.electricPanel, "electric_panel", onSave)
        }
    }
}

@Composable
private fun PlanCard(title: String, subtitle: String, content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** Text field that saves when you press Save (shown once the value differs from what's stored). */
@Composable
private fun PlanTextField(label: String, stored: String, key: String, onSave: (JSONObject) -> Unit, singleLine: Boolean = true) {
    var value by rememberSaveable(stored) { mutableStateOf(stored) }
    Column {
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            label = { Text(label) },
            singleLine = singleLine,
            minLines = if (singleLine) 1 else 2,
            modifier = Modifier.fillMaxWidth().testTag("plan_field_$key")
        )
        if (value != stored) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { onSave(JSONObject().put(key, value.trim())) }) { Text("Save") }
                TextButton(onClick = { value = stored }) { Text("Undo") }
            }
        }
    }
}

@Composable
private fun ChannelPicker(label: String, selected: Long?, channels: List<ReadyRadioChannel>, onPick: (Long?) -> Unit) {
    if (channels.isEmpty()) return
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        item { FilterChip(selected = selected == null, onClick = { onPick(null) }, label = { Text("None") }) }
        items(channels, key = { "${label}_${it.id}" }) { ch ->
            FilterChip(selected = selected == ch.id, onClick = { onPick(ch.id) }, label = { Text("${ch.name} · ${ch.mhz}") })
        }
    }
}

@Composable
fun CheckinEditorDialog(
    initial: ReadyCheckin?,
    channels: List<ReadyRadioChannel>,
    onDismiss: () -> Unit,
    onSave: (ReadyCheckin) -> Unit
) {
    val start = initial ?: ReadyCheckin(channel = channels.firstOrNull()?.name ?: "")
    var every by remember { mutableStateOf(start.every) }
    var hour by remember { mutableStateOf(start.hour.toString()) }
    var minute by remember { mutableStateOf(start.minute.toString()) }
    var duration by remember { mutableStateOf(start.durationMin.toString()) }
    var channel by remember { mutableStateOf(start.channel) }
    var notes by remember { mutableStateOf(start.notes) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) "Add check-in" else "Edit check-in") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = every == "day", onClick = { every = "day" }, label = { Text("Daily") })
                    FilterChip(selected = every == "hour", onClick = { every = "hour" }, label = { Text("Hourly") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (every == "day") {
                        OutlinedTextField(
                            value = hour, onValueChange = { hour = it.filter(Char::isDigit).take(2) }, label = { Text("Hour (0–23)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(
                        value = minute, onValueChange = { minute = it.filter(Char::isDigit).take(2) }, label = { Text("Minute") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = duration, onValueChange = { duration = it.filter(Char::isDigit).take(3) }, label = { Text("Minutes on") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true, modifier = Modifier.weight(1f)
                    )
                }
                if (channels.isNotEmpty()) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(channels, key = { "ci_${it.id}" }) { ch ->
                            FilterChip(selected = channel == ch.name, onClick = { channel = ch.name }, label = { Text(ch.name) })
                        }
                    }
                }
                OutlinedTextField(value = channel, onValueChange = { channel = it }, label = { Text("Channel") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("What to report") }, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = {
            Button(onClick = {
                onSave(
                    ReadyCheckin(
                        every = every,
                        hour = (hour.toIntOrNull() ?: 8).coerceIn(0, 23),
                        minute = (minute.toIntOrNull() ?: 0).coerceIn(0, 59),
                        durationMin = (duration.toIntOrNull() ?: 5).coerceIn(1, 120),
                        channel = channel.trim(),
                        notes = notes.trim()
                    )
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
