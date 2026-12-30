package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.data.model.ReadyCrisisLogEntry
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyGoPlan
import com.example.data.model.ReadyMeetingPoint
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import org.json.JSONObject
import java.text.NumberFormat
import java.util.Locale

private val KIND_ICONS = mapOf("claim" to "🧾", "expense" to "💵", "damage" to "🏚️")
private val GROUPS = listOf(
    Triple("claim", "Claims", "Insurance, government or aid claims: number, who you spoke to, when to call back."),
    Triple("expense", "Expenses", "Lodging, meals, fuel, repairs, tools. Keep the receipts."),
    Triple("damage", "Damage", "What was damaged, with an estimate. Take photos before you clean up.")
)

internal fun recoveryNumber(n: Double): String =
    NumberFormat.getNumberInstance(Locale.getDefault()).apply { maximumFractionDigits = 2 }.format(n)

/** After it passes: damage, expenses and claims from the crisis log, with totals and follow-ups, and the recovery checklist. */
@Composable
fun RecoveryScreen(
    log: List<ReadyCrisisLogEntry>,
    currency: String,
    hasChecklist: Boolean,
    onBack: () -> Unit,
    onSave: (Long?, JSONObject) -> Unit,
    onDelete: (Long) -> Unit,
    onOpenChecklist: () -> Unit
) {
    val rows = remember(log) { log.filter { it.isRecovery } }
    var editing by remember { mutableStateOf<ReadyCrisisLogEntry?>(null) }
    var adding by remember { mutableStateOf<String?>(null) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val red = LocalFieldsteadStatusColors.current.critical
    fun money(f: (ReadyCrisisLogEntry) -> Boolean) = "${recoveryNumber(rows.filter(f).sumOf { it.amount ?: 0.0 })} $currency"
    val next = rows.filter { it.followUp != null && !it.resolved }.minByOrNull { it.followUp!! }
    fun due(e: ReadyCrisisLogEntry) = (ReadyDateUtil.daysUntilIsoDate(e.followUp) ?: 1L) <= 0L

    Scaffold(
        modifier = Modifier.fillMaxSize().readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Recovery & claims", onBack) }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 840.dp).testTag("recovery_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item(key = "head") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("What was damaged, what it cost, and who owes you an answer. Entries come from the crisis log.", style = MaterialTheme.typography.bodyMedium, color = muted)
                        Button(onClick = onOpenChecklist, modifier = Modifier.fillMaxWidth().testTag("recovery_checklist")) {
                            Text(if (hasChecklist) "Open the recovery checklist" else "Start the recovery checklist")
                        }
                    }
                }
                item(key = "totals") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            @Composable fun line(label: String, value: String, note: String? = null, color: Color = MaterialTheme.colorScheme.onSurface) = Row {
                                Column(Modifier.weight(1f)) {
                                    Text(label, style = MaterialTheme.typography.bodyMedium)
                                    if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = muted)
                                }
                                Text(value, style = MaterialTheme.typography.titleMedium, color = color)
                            }
                            line("Spent", money { it.kind == "expense" }, "${money { it.kind == "expense" && !it.resolved }} not reimbursed")
                            line("Damage estimate", money { it.kind == "damage" })
                            line("Claimed", money { it.kind == "claim" }, "${rows.count { it.kind == "claim" && !it.resolved }} open")
                            line("Next follow-up", next?.followUp ?: "—", next?.text ?: "Nothing to chase", if (next != null && due(next)) red else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
                items(GROUPS, key = { it.first }) { (kind, title, empty) ->
                    val mine = rows.filter { it.kind == kind || (kind == "claim" && it.kind !in ReadyCrisisLogEntry.RECOVERY_KINDS) }
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(vertical = 10.dp)) {
                            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { adding = kind }, modifier = Modifier.testTag("recovery_add_$kind")) { Text("Add") }
                            }
                            if (mine.isEmpty()) Text(empty, style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
                            mine.forEach { e ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { editing = e }.padding(end = 16.dp, top = 4.dp, bottom = 4.dp).testTag("recovery_entry_${e.id}"),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(checked = e.resolved, onCheckedChange = { onSave(e.id, JSONObject().put("resolved", it)) })
                                    Column(Modifier.weight(1f)) {
                                        Text("${KIND_ICONS[e.kind] ?: "•"} ${e.text}", style = MaterialTheme.typography.bodyMedium, color = if (e.resolved) muted else MaterialTheme.colorScheme.onSurface)
                                        val meta = listOfNotNull(ReadyDateUtil.localDateTime(e.at).take(10), e.who.ifBlank { null }, e.reference.ifBlank { null }?.let { "#$it" }).joinToString(" · ")
                                        Text(meta, style = MaterialTheme.typography.bodySmall, color = muted)
                                        if (e.followUp != null && !e.resolved) {
                                            Text("Follow up ${e.followUp}", style = MaterialTheme.typography.bodySmall, color = if (due(e)) red else muted)
                                        }
                                    }
                                    e.amount?.let { Text("${recoveryNumber(it)} $currency", style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (adding != null || editing != null) {
        val entry = editing
        CrisisLogDialog(
            entry = entry,
            initialKind = adding ?: "claim",
            currency = currency,
            onDismiss = { adding = null; editing = null },
            onSave = { onSave(entry?.id, it); adding = null; editing = null },
            onDelete = entry?.let { e -> { onDelete(e.id); editing = null } }
        )
    }
}

/** Adds or changes a crisis log entry. [onSave] gets the Hub's fields. */
@Composable
internal fun CrisisLogDialog(
    entry: ReadyCrisisLogEntry?,
    onDismiss: () -> Unit,
    onSave: (JSONObject) -> Unit,
    initialKind: String = "note",
    currency: String = "",
    onDelete: (() -> Unit)? = null
) {
    var kind by remember(entry?.id) { mutableStateOf(entry?.kind ?: initialKind) }
    var text by remember(entry?.id) { mutableStateOf(entry?.text ?: "") }
    var who by remember(entry?.id) { mutableStateOf(entry?.who ?: "") }
    var place by remember(entry?.id) { mutableStateOf(entry?.place ?: "") }
    var channel by remember(entry?.id) { mutableStateOf(entry?.channel ?: "") }
    var amount by remember(entry?.id) { mutableStateOf(entry?.amount?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var reference by remember(entry?.id) { mutableStateOf(entry?.reference ?: "") }
    var followUp by remember(entry?.id) { mutableStateOf(entry?.followUp ?: "") }
    var resolved by remember(entry?.id) { mutableStateOf(entry?.resolved ?: false) }
    val money = kind in ReadyCrisisLogEntry.RECOVERY_KINDS
    val badAmount = amount.isNotBlank() && amount.replace(',', '.').trim().toDoubleOrNull() == null
    val badDate = followUp.isNotBlank() && (!Regex("\\d{4}-\\d{2}-\\d{2}").matches(followUp.trim()) || ReadyDateUtil.daysUntilIsoDate(followUp.trim()) == null)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (entry == null) "New log entry" else "Edit log entry") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // The chosen kind first, so that it is always in sight.
                    items(ReadyCrisisLogEntry.KINDS.sortedByDescending { it == (entry?.kind ?: initialKind) }) { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.uppercase()) })
                    }
                }
                @Composable fun field(value: String, label: String, tag: String, error: Boolean = false, number: Boolean = false, onChange: (String) -> Unit) = OutlinedTextField(
                    value = value, onValueChange = onChange, label = { Text(label) }, singleLine = true, isError = error,
                    keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
                    modifier = Modifier.fillMaxWidth().testTag(tag)
                )
                OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("What happened? *") }, minLines = 2, modifier = Modifier.fillMaxWidth().testTag("log_text"))
                if (money) {
                    field(amount, if (currency.isBlank()) "Amount" else "Amount ($currency)", "log_amount", badAmount, number = true) { amount = it }
                    field(reference, "Claim, file or receipt number", "log_reference") { reference = it }
                }
                field(who, if (money) "Who you spoke to (optional)" else "Who (optional)", "log_who") { who = it }
                if (!money) {
                    field(place, "Location (optional)", "log_place") { place = it }
                    field(channel, "Radio channel (optional)", "log_channel") { channel = it }
                }
                field(followUp, "Follow up on (YYYY-MM-DD)", "log_follow_up", badDate) { followUp = it }
                if (money || followUp.isNotBlank()) {
                    Row(Modifier.clickable { resolved = !resolved }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = resolved, onCheckedChange = { resolved = it })
                        Text("Settled")
                    }
                }
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                enabled = text.isNotBlank() && !badAmount && !badDate,
                onClick = {
                    onSave(
                        JSONObject().put("kind", kind).put("text", text.trim()).put("who", who.trim()).put("place", place.trim()).put("channel", channel.trim())
                            // Only what was touched, so that a Hub from before these fields still takes the entry.
                            .apply {
                                val sum = amount.replace(',', '.').trim().toDoubleOrNull()
                                if (sum != entry?.amount) put("amount", sum ?: JSONObject.NULL)
                                if (reference.trim() != (entry?.reference ?: "")) put("reference", reference.trim())
                                if (followUp.trim() != (entry?.followUp ?: "")) put("follow_up", followUp.trim().ifBlank { null } ?: JSONObject.NULL)
                                if (resolved != (entry?.resolved ?: false)) put("resolved", resolved)
                            }
                    )
                },
                modifier = Modifier.testTag("log_save")
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

/** What makes the household leave, decided in advance. Kept in the Hub's settings and printed in the binder. */
@Composable
fun StayOrGoCard(go: ReadyGoPlan, points: List<ReadyMeetingPoint>, onSave: (JSONObject) -> Unit, onOpenComms: () -> Unit) {
    var editing by remember { mutableStateOf(false) }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("stay_or_go")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Stay or go", style = MaterialTheme.typography.titleMedium)
            Text(
                "Decide now, calmly, what makes you leave. Staying is usually right unless home is unsafe or officials tell you to go; then leave early.",
                style = MaterialTheme.typography.bodySmall, color = muted
            )
            go.rows(points).filter { it.first != "Route last driven" }.forEach { (label, value) ->
                if (value.isNotBlank()) Column {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = muted)
                    Text(value, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Text(go.routeDriven?.let { "Route last driven $it" } ?: "Route not driven yet. Drive it once, without a phone.", style = MaterialTheme.typography.bodySmall, color = muted)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { editing = true }, modifier = Modifier.testTag("stay_or_go_edit")) { Text("Edit") }
                OutlinedButton(onClick = { onSave(JSONObject().put("go_route_driven", ReadyDateUtil.todayIso())) }) { Text("Driven today") }
            }
        }
    }
    if (!editing) return

    var trigger by remember { mutableStateOf(go.trigger) }
    var room by remember { mutableStateOf(go.shelterRoom) }
    var decider by remember { mutableStateOf(go.decider) }
    var phrase by remember { mutableStateOf(go.phrase) }
    var primary by remember { mutableStateOf(go.primaryPoint) }
    var backup by remember { mutableStateOf(go.backupPoint) }
    AlertDialog(
        onDismissRequest = { editing = false },
        title = { Text("Stay or go") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                @Composable fun field(value: String, label: String, hint: String, tag: String, onChange: (String) -> Unit) = OutlinedTextField(
                    value = value, onValueChange = onChange, label = { Text(label) }, supportingText = { Text(hint) }, modifier = Modifier.fillMaxWidth().testTag(tag)
                )
                field(trigger, "We leave when", "Something you can see or hear: evacuation order, water at the curb, no heat for 12 hours.", "go_trigger") { trigger = it }
                field(room, "Otherwise we stay in", "Inside, few windows; lowest floor for storms.", "go_room") { room = it }
                field(decider, "Who decides", "When you cannot all talk.", "go_decider") { decider = it }
                field(phrase, "Phrase for \"leave now\"", "Also asked of anyone who comes to pick up a child.", "go_phrase") { phrase = it }
                if (points.isEmpty()) {
                    Text("Add meeting points first to choose where you go.", style = MaterialTheme.typography.bodySmall, color = muted)
                    TextButton(onClick = { editing = false; onOpenComms() }) { Text("Open Comms & radio") }
                } else {
                    PointPicker("We go to", primary, points) { primary = it }
                    PointPicker("If that is out of reach", backup, points) { backup = it }
                    Text(
                        if (primary != null && primary == backup) "This is the same place: choose one in another direction." else "Choose the second in another direction, by another road.",
                        style = MaterialTheme.typography.bodySmall, color = muted
                    )
                }
            }
        },
        confirmButton = {
            Button(modifier = Modifier.testTag("go_save"), onClick = {
                val changes = JSONObject()
                fun put(k: String, new: Any?, old: Any?) { if (new != old) changes.put(k, new ?: JSONObject.NULL) }
                put("go_trigger", trigger.trim(), go.trigger)
                put("shelter_room", room.trim(), go.shelterRoom)
                put("go_decider", decider.trim(), go.decider)
                put("go_phrase", phrase.trim(), go.phrase)
                put("go_primary_point", primary, go.primaryPoint)
                put("go_backup_point", backup, go.backupPoint)
                if (changes.length() > 0) onSave(changes)
                editing = false
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = { editing = false }) { Text("Cancel") } }
    )
}

@Composable
private fun PointPicker(label: String, value: Long?, points: List<ReadyMeetingPoint>, onPick: (Long?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(points.firstOrNull { it.id == value }?.name ?: "Not chosen") }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DropdownMenuItem(text = { Text("Not chosen") }, onClick = { onPick(null); open = false })
                points.forEach { p -> DropdownMenuItem(text = { Text(p.name) }, onClick = { onPick(p.id); open = false }) }
            }
        }
    }
}
