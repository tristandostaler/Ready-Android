package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.unit.dp
import com.example.data.local.ReadyTemplateCatalog
import com.example.data.local.TemplateEntry
import com.example.data.model.ChoiceGroup
import com.example.data.model.ReadyChoices
import com.example.data.model.ReadyCustomTemplate
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import org.json.JSONArray
import org.json.JSONObject

/**
 * The household's own dropdown values, defaults for new records, and which kit/scenario templates show —
 * the Hub's Customize page on the phone.
 */
@Composable
fun CustomizeDataScreen(
    choices: ReadyChoices,
    customTemplates: List<ReadyCustomTemplate>,
    isOnline: Boolean,
    hubConfigured: Boolean,
    onBack: () -> Unit,
    onEditChoices: (group: String, op: JSONObject, done: (String?) -> Unit) -> Unit,
    onSetDefault: (collection: String, field: String, value: Any?) -> Unit,
    onSetTemplateHidden: (TemplateEntry, Boolean) -> Unit,
    onDeleteCustomTemplate: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf<Pair<ChoiceGroup, String?>?>(null) } // value null = add
    var editingDefault by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val canEditChoices = hubConfigured && isOnline

    fun op(group: String, o: JSONObject) = onEditChoices(group, o) { err -> if (err != null) error = err }

    Column(modifier = modifier.fillMaxSize().statusBarsPadding()) {
        SubPageTopBar("Dropdowns, defaults & templates", onBack)
        TabRow(selectedTabIndex = tab) {
            Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Dropdowns") })
            Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Defaults") })
            Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Templates") })
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().widthIn(max = 840.dp),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tab) {
                0 -> {
                    item {
                        Text(
                            if (canEditChoices) "Edit the values your household picks from. Renaming or removing a value moves the records that use it."
                            else if (!hubConfigured) "Dropdown values are kept on your Ready Hub. Connect to a Hub (Settings → Server) to edit them."
                            else "You're offline. Dropdown values can be edited when the Hub is reachable.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(choices.groups.values.toList(), key = { it.key }) { g ->
                        ChoiceGroupCard(
                            group = g,
                            enabled = canEditChoices,
                            onAdd = { editing = g to null },
                            onEdit = { v -> editing = g to v },
                            onMove = { v, dir ->
                                val list = g.values.toMutableList()
                                val i = list.indexOf(v)
                                val j = i + dir
                                if (i >= 0 && j in list.indices) {
                                    list[i] = list[j].also { list[j] = list[i] }
                                    op(g.key, JSONObject().put("action", "reorder").put("values", JSONArray(list)))
                                }
                            },
                            onReset = { op(g.key, JSONObject().put("action", "reset")) }
                        )
                    }
                }
                1 -> {
                    item {
                        Text(
                            "Pre-filled values for new records, on this phone and on the Hub. Saved offline and synced.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    items(ReadyChoices.DEFAULTABLE, key = { "${it.first}.${it.second}" }) { d ->
                        val v = choices.default(d.first, d.second)
                        ReadyCard(modifier = Modifier.fillMaxWidth().clickable { editingDefault = d }) {
                            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(d.third, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Text(
                                    v?.toString() ?: "—",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = if (v != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
                else -> {
                    item {
                        Text(
                            "Hide templates you never use, or remove your own. Save a list or scenario as a template from its screen.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    listOf("list" to "Kit & list templates", "scenario" to "Scenario templates").forEach { (type, title) ->
                        item(key = "h_$type") { Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp)) }
                        items(ReadyTemplateCatalog.entries(customTemplates, type), key = { "${type}_${it.key}_${it.customId}" }) { e ->
                            TemplateRow(
                                entry = e,
                                onHidden = { onSetTemplateHidden(e, it) },
                                onDelete = e.customId?.let { id -> { onDeleteCustomTemplate(id) } }
                            )
                        }
                    }
                }
            }
        }
    }

    editing?.let { (g, value) ->
        ChoiceValueDialog(
            group = g,
            value = value,
            onDismiss = { editing = null },
            // The dialog stays when the Hub refuses: what was typed is not lost. One after the other, and no further after an error.
            onApply = { ops ->
                fun next(i: Int) {
                    if (i == ops.size) { if (editing == g to value) editing = null }
                    else onEditChoices(g.key, ops[i]) { err -> if (err != null) error = err else next(i + 1) }
                }
                next(0)
            }
        )
    }
    editingDefault?.let { d ->
        DefaultValueDialog(
            title = d.third,
            options = ReadyChoices.groupFor(d.first, d.second)?.let { choices.values(it) }
                ?: if (d.second == "priority") ReadyChoices.PRIORITIES else null,
            current = choices.default(d.first, d.second)?.toString().orEmpty(),
            onDismiss = { editingDefault = null },
            onSave = { onSetDefault(d.first, d.second, it.ifBlank { null }); editingDefault = null }
        )
    }
    error?.let { msg ->
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text("Not saved") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { error = null }) { Text("OK") } }
        )
    }
}

@Composable
private fun ChoiceGroupCard(
    group: ChoiceGroup,
    enabled: Boolean,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onMove: (String, Int) -> Unit,
    onReset: () -> Unit
) {
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(group.label, style = MaterialTheme.typography.titleMedium)
                    Text(group.desc, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (group.customized) ReadyBadge(text = "Customized", tone = ReadyTone.ACCENT)
            }
            group.values.forEachIndexed { i, v ->
                Row(
                    modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onEdit(v) },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        (group.icons?.get(v)?.let { "$it  " } ?: "") + v,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f).padding(vertical = 6.dp)
                    )
                    group.counts?.get(v)?.let { ReadyBadge(text = "counts as $it", tone = ReadyTone.BLUE) }
                    if (enabled) {
                        IconButton(onClick = { onMove(v, -1) }, enabled = i > 0, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.ArrowUpward, "Move up", modifier = Modifier.size(16.dp))
                        }
                        IconButton(onClick = { onMove(v, 1) }, enabled = i < group.values.lastIndex, modifier = Modifier.size(32.dp)) {
                            Icon(Icons.Filled.ArrowDownward, "Move down", modifier = Modifier.size(16.dp))
                        }
                    }
                }
                if (i < group.values.lastIndex) HorizontalDivider()
            }
            if (enabled) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = onAdd) {
                        Icon(Icons.Filled.Add, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Add value")
                    }
                    if (group.customized) TextButton(onClick = onReset) { Text("Reset to built-in") }
                }
            }
        }
    }
}

@Composable
private fun ChoiceValueDialog(group: ChoiceGroup, value: String?, onDismiss: () -> Unit, onApply: (List<JSONObject>) -> Unit) {
    var text by remember { mutableStateOf(value.orEmpty()) }
    var icon by remember { mutableStateOf(value?.let { group.icons?.get(it) }.orEmpty()) }
    var counts by remember { mutableStateOf(value?.let { group.counts?.get(it) }.orEmpty()) }
    var removing by remember { mutableStateOf(false) }
    var moveTo by remember { mutableStateOf(group.values.firstOrNull { it != value }.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (value == null) "Add to ${group.label.lowercase()}" else if (removing) "Remove \"$value\"" else "Edit \"$value\"") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (removing) {
                    Text("Records that use \"$value\" move to:", style = MaterialTheme.typography.bodyMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(group.values.filter { it != value }) { v -> FilterChip(selected = moveTo == v, onClick = { moveTo = v }, label = { Text(v) }) }
                    }
                } else {
                    OutlinedTextField(value = text, onValueChange = { text = it.take(60) }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (group.icons != null) {
                        OutlinedTextField(value = icon, onValueChange = { icon = it.take(8) }, label = { Text("Icon (emoji, optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    }
                    if (group.counts != null) {
                        Text("Counts toward", style = MaterialTheme.typography.labelMedium)
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(listOf("") + ReadyChoices.COUNTS) { c ->
                                FilterChip(selected = counts == c, onClick = { counts = c }, label = { Text(c.ifBlank { "Nothing" }) })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    removing -> onApply(listOf(JSONObject().put("action", "remove").put("value", value).put("move_to", moveTo)))
                    value == null -> if (text.isNotBlank()) onApply(listOf(JSONObject().put("action", "add").put("value", text.trim()).apply {
                        if (group.icons != null) put("icon", icon)
                        if (group.counts != null) put("counts", counts)
                    }))
                    else -> {
                        val extras = JSONObject().put("action", "set").put("value", value).apply {
                            if (group.icons != null) put("icon", icon)
                            if (group.counts != null) put("counts", counts)
                        }
                        if (text.isNotBlank() && text.trim() != value) {
                            // Rename first, then apply icon / counts to the new name.
                            onApply(listOf(JSONObject().put("action", "rename").put("value", value).put("to", text.trim()), extras.put("value", text.trim())))
                        } else onApply(listOf(extras))
                    }
                }
            }) { Text(if (removing) "Remove" else "Save") }
        },
        dismissButton = {
            Row {
                if (value != null && !removing && group.values.size > 1) TextButton(onClick = { removing = true }) { Text("Remove…") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}

@Composable
private fun DefaultValueDialog(title: String, options: List<String>?, current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var v by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.verticalScroll(rememberScrollState())) {
                if (options != null) {
                    (listOf("") + options).forEach { o ->
                        Row(Modifier.fillMaxWidth().clickable { v = o }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            androidx.compose.material3.RadioButton(selected = v == o, onClick = { v = o })
                            Text(o.ifBlank { "No default" })
                        }
                    }
                } else {
                    OutlinedTextField(value = v, onValueChange = { v = it }, singleLine = true, label = { Text("Default (blank = none)") }, modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = { Button(onClick = { onSave(v.trim()) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun TemplateRow(entry: TemplateEntry, onHidden: (Boolean) -> Unit, onDelete: (() -> Unit)?) {
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("${entry.icon} ${entry.name}", style = MaterialTheme.typography.titleSmall)
                Text(
                    listOfNotNull(
                        entry.countLabel.takeIf { it.isNotBlank() },
                        when {
                            !entry.builtin -> "your template"
                            entry.customized -> "built-in, changed"
                            else -> "built-in"
                        }
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (onDelete != null) {
                TextButton(onClick = onDelete) { Text(if (entry.builtin) "Reset" else "Delete") }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Switch(checked = !entry.hidden, onCheckedChange = { onHidden(!it) })
                Text(if (entry.hidden) "Hidden" else "Shown", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
