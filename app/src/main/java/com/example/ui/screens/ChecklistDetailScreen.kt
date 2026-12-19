package com.example.ui.screens

import com.example.data.model.ReadyDateUtil
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FactCheck
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ReadyList
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors

private enum class ChecklistItemFilter(val label: String) {
    ALL("All"),
    REMAINING("Remaining"),
    CRITICAL("Critical"),
    PACKED("Packed")
}

private val ReadyPriorities = listOf("critical", "high", "normal", "low")
private val ReadyListKinds = listOf("kit", "checklist", "packing", "shopping")

@Composable
fun ChecklistDetailScreen(
    bundle: ReadyListWithItems?,
    onBack: () -> Unit,
    onUpdateChecklist: (Long, String, String, String, String, String) -> Unit,
    onToggleItem: (ReadyListItem) -> Unit,
    onAddItem: (Long, String, String, String) -> Unit,
    onUpdateItem: (Long, String, Double, String, String, String) -> Unit,
    onDeleteItem: (Long) -> Unit,
    onResetChecklist: (Long) -> Unit,
    onDeleteChecklist: (Long) -> Unit,
    onMarkInspected: (Long) -> Unit = {},
    onSaveAsTemplate: (Long) -> Unit = {},
    onDuplicate: (Long) -> Unit = {},
    modifier: Modifier = Modifier
) {
    if (bundle == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "Loading list…",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        return
    }

    var selectedFilter by rememberSaveable { mutableStateOf(ChecklistItemFilter.ALL) }
    var showAddItemDialog by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ReadyListItem?>(null) }
    var showEditListDialog by remember { mutableStateOf(false) }
    var showResetConfirm by remember { mutableStateOf(false) }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var showMoreMenu by remember { mutableStateOf(false) }

    val statusColors = LocalFieldsteadStatusColors.current

    val displayedItems = remember(bundle.items, selectedFilter) {
        bundle.items.filter { item ->
            when (selectedFilter) {
                ChecklistItemFilter.ALL -> true
                ChecklistItemFilter.REMAINING -> !item.checked
                ChecklistItemFilter.CRITICAL -> item.priority.equals("critical", true)
                ChecklistItemFilter.PACKED -> item.checked
            }
        }.sortedWith(
            compareBy<ReadyListItem> { it.checked }
                .thenBy {
                    when (it.priority.lowercase()) {
                        "critical" -> 0
                        "high" -> 1
                        "normal" -> 2
                        else -> 3
                    }
                }
                .thenBy { it.name.lowercase() }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAddItemDialog = true },
                icon = { Icon(imageVector = Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.checklist_add_item)) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("checklist_add_item_fab")
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp)
                    .statusBarsPadding()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("checklist_detail_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = MaterialTheme.colorScheme.onBackground
                        )
                    }

                    Text(
                        text = bundle.list.name,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = { showEditListDialog = true },
                        modifier = Modifier.testTag("checklist_edit_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Edit,
                            contentDescription = "Edit list details",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    IconButton(
                        onClick = { showResetConfirm = true },
                        modifier = Modifier.testTag("checklist_reset_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.RestartAlt,
                            contentDescription = stringResource(R.string.checklist_reset),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.testTag("checklist_delete_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = stringResource(R.string.checklist_delete),
                            tint = MaterialTheme.colorScheme.error
                        )
                    }

                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier.testTag("checklist_more_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = "More actions",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        DropdownMenu(expanded = showMoreMenu, onDismissRequest = { showMoreMenu = false }) {
                            DropdownMenuItem(
                                text = { Text("Inspected today") },
                                leadingIcon = { Icon(Icons.Filled.FactCheck, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onMarkInspected(bundle.list.id)
                                },
                                modifier = Modifier.testTag("checklist_inspected_today")
                            )
                            DropdownMenuItem(
                                text = { Text("Duplicate") },
                                leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                                onClick = {
                                    showMoreMenu = false
                                    onDuplicate(bundle.list.id)
                                },
                                modifier = Modifier.testTag("checklist_duplicate")
                            )
                            if (!bundle.list.kind.equals("shopping", true)) {
                                DropdownMenuItem(
                                    text = { Text("Save as template") },
                                    leadingIcon = { Icon(Icons.Filled.ContentCopy, contentDescription = null) },
                                    onClick = {
                                        showMoreMenu = false
                                        onSaveAsTemplate(bundle.list.id)
                                    }
                                )
                            }
                        }
                    }
                }

                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 0.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    // Summary and filters scroll with the items so the list gets the whole screen.
                    item(key = "checklist_header", contentType = "header") {
                        Column(modifier = Modifier.padding(bottom = 2.dp)) {
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    val meta = listOfNotNull(
                                        bundle.list.kind.takeIf { it.isNotBlank() }?.replaceFirstChar { it.uppercase() },
                                        bundle.list.location.takeIf { it.isNotBlank() },
                                        bundle.list.owner.takeIf { it.isNotBlank() }?.let { "Owner: $it" }
                                    ).joinToString(" • ")
                                    if (meta.isNotBlank()) {
                                        Text(
                                            text = meta,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    if (bundle.list.kind == "kit") {
                            val lastChecked = bundle.list.lastChecked
                            val daysAgo = lastChecked?.let { ReadyDateUtil.daysSinceIsoDate(it) }
                            val (label, overdue) = when {
                                daysAgo == null -> "Never inspected" to true
                                daysAgo == 0L -> "Inspected today" to false
                                daysAgo == 1L -> "Inspected yesterday" to false
                                else -> "Inspected $daysAgo days ago" to (daysAgo > 180L)
                            }
                            Text(
                                text = if (overdue) "$label · due for an inspection" else label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (overdue) statusColors.warning else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("checklist_inspection_badge")
                            )
                        }
                        if (bundle.list.description.isNotBlank()) {
                                        Text(
                                            text = bundle.list.description,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${bundle.checkedCount} / ${bundle.totalCount} PACKED",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "${(bundle.progress * 100).toInt()}%",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 16.sp,
                                            color = if (bundle.progress >= 1f) statusColors.ready else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { bundle.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                        color = if (bundle.progress >= 1f) statusColors.ready else MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round
                                    )
                                }
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            LazyRow(
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                items(ChecklistItemFilter.entries) { filter ->
                                    FilterChip(
                                        selected = selectedFilter == filter,
                                        onClick = { selectedFilter = filter },
                                        label = { Text(filter.label) },
                                        modifier = Modifier.testTag("checklist_filter_${filter.name.lowercase()}")
                                    )
                                }
                            }
                        }
                    }
                    if (displayedItems.isEmpty()) {
                        item(key = "checklist_empty", contentType = "empty") {
                            Box(modifier = Modifier.padding(16.dp)) {
                                FieldEmptyState(
                                    icon = Icons.Filled.Checklist,
                                    title = stringResource(R.string.checklist_empty_title),
                                    subtitle = stringResource(R.string.checklist_empty_subtitle),
                                    actionLabel = if (selectedFilter != ChecklistItemFilter.ALL) "Show All" else null,
                                    onAction = if (selectedFilter != ChecklistItemFilter.ALL) {
                                        { selectedFilter = ChecklistItemFilter.ALL }
                                    } else null
                                )
                            }
                        }
                    } else {
                        // Like the web list page: when items carry categories, show them in groups
                        // (in order of first appearance, uncategorized last), with a done/total count per group.
                        val groups = displayedItems.groupBy { it.category.trim() }
                        val grouped = groups.size > 1 || groups.keys.any { it.isNotEmpty() }
                        val orderedKeys = groups.keys.sortedBy { if (it.isEmpty()) 1 else 0 }
                        orderedKeys.forEach { cat ->
                            val groupItems = groups[cat].orEmpty()
                            if (grouped) {
                                item(key = "cat_header_$cat", contentType = "cat_header") {
                                    val all = bundle.items.filter { it.category.trim() == cat }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 20.dp, end = 20.dp, top = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            cat.ifEmpty { "Other" },
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            "${all.count { it.checked }}/${all.size}",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                            items(groupItems, key = { it.id }) { item ->
                                Box(modifier = Modifier.padding(horizontal = 16.dp)) {
                                    ReadyListItemRow(
                                        item = item,
                                        onToggle = { onToggleItem(item) },
                                        onEdit = { editingItem = item },
                                        onDelete = { onDeleteItem(item.id) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditListDialog) {
        EditChecklistDialog(
            list = bundle.list,
            onDismiss = { showEditListDialog = false },
            onSave = { name, kind, description, location, owner ->
                onUpdateChecklist(bundle.list.id, name, kind, description, location, owner)
                showEditListDialog = false
            }
        )
    }

    if (showAddItemDialog || editingItem != null) {
        val target = editingItem
        ListItemEditorDialog(
            initial = target,
            onDismiss = { showAddItemDialog = false; editingItem = null },
            onSave = { title, qty, unit, note, priority ->
                if (target == null) {
                    onAddItem(bundle.list.id, title, note, priority)
                } else {
                    onUpdateItem(target.id, title, qty, unit, note, priority)
                }
                showAddItemDialog = false
                editingItem = null
            }
        )
    }

    if (showResetConfirm) {
        AlertDialog(
            onDismissRequest = { showResetConfirm = false },
            title = { Text("Reset all checks?") },
            text = { Text("Uncheck every item in \"${bundle.list.name}\" to run a fresh audit.") },
            confirmButton = {
                Button(
                    onClick = {
                        onResetChecklist(bundle.list.id)
                        showResetConfirm = false
                    }
                ) { Text("Reset") }
            },
            dismissButton = {
                TextButton(onClick = { showResetConfirm = false }) { Text(stringResource(R.string.inventory_cancel)) }
            }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete list?") },
            text = { Text("Permanently remove \"${bundle.list.name}\" and all of its items?") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteChecklist(bundle.list.id)
                        showDeleteConfirm = false
                        onBack()
                    }
                ) { Text(stringResource(R.string.inventory_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text(stringResource(R.string.inventory_cancel)) }
            }
        )
    }
}

@Composable
private fun ReadyListItemRow(
    item: ReadyListItem,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val (prioFg, prioBg) = when (item.priority.lowercase()) {
        "critical" -> statusColors.critical to statusColors.criticalContainer
        "high" -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.secondary to MaterialTheme.colorScheme.secondaryContainer
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle)
            .testTag("checklist_item_${item.id}"),
        shape = MaterialTheme.shapes.medium,
        color = if (item.checked) MaterialTheme.colorScheme.surfaceContainerLow else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (item.checked) MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = item.checked,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = statusColors.ready,
                    uncheckedColor = MaterialTheme.colorScheme.outline
                )
            )

            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    StatusPillBadge(text = item.priority.uppercase(), contentColor = prioFg, containerColor = prioBg)
                    if (item.qty != 1.0 || item.unit.isNotBlank()) {
                        val q = if (item.qty % 1.0 == 0.0) item.qty.toLong().toString() else item.qty.toString()
                        StatusPillBadge(
                            text = "$q ${item.unit}".trim().uppercase(),
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest
                        )
                    }
                    if (item.isDirty) {
                        StatusPillBadge(
                            text = "QUEUED",
                            contentColor = statusColors.warning,
                            containerColor = statusColors.warningContainer
                        )
                    }
                }
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (item.checked) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (item.checked) TextDecoration.LineThrough else TextDecoration.None
                )
                if (item.notes.isNotBlank()) {
                    Text(
                        text = item.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            IconButton(
                onClick = onEdit,
                modifier = Modifier.testTag("checklist_item_edit_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.Edit,
                    contentDescription = "Edit item",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }

            IconButton(
                onClick = onDelete,
                modifier = Modifier.testTag("checklist_item_delete_${item.id}")
            ) {
                Icon(
                    imageVector = Icons.Filled.DeleteOutline,
                    contentDescription = "Remove item",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun EditChecklistDialog(
    list: ReadyList,
    onDismiss: () -> Unit,
    onSave: (String, String, String, String, String) -> Unit
) {
    var name by remember(list.id) { mutableStateOf(list.name) }
    var kind by remember(list.id) { mutableStateOf(list.kind) }
    var location by remember(list.id) { mutableStateOf(list.location) }
    var owner by remember(list.id) { mutableStateOf(list.owner) }
    var description by remember(list.id) { mutableStateOf(list.description) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Edit List / Kit") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("List Name *") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ReadyListKinds) { k ->
                        FilterChip(
                            selected = kind.equals(k, true),
                            onClick = { kind = k },
                            label = { Text(k.replaceFirstChar { it.uppercase() }) }
                        )
                    }
                }
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Storage Location") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = owner,
                    onValueChange = { owner = it },
                    label = { Text("Owner / Assigned To") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = {
                if (name.isNotBlank()) onSave(name.trim(), kind, description.trim(), location.trim(), owner.trim())
            }) { Text("Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.inventory_cancel)) }
        }
    )
}

@Composable
private fun ListItemEditorDialog(
    initial: ReadyListItem?,
    onDismiss: () -> Unit,
    onSave: (String, Double, String, String, String) -> Unit
) {
    var title by remember(initial?.id) { mutableStateOf(initial?.name ?: "") }
    var qty by remember(initial?.id) {
        val q = initial?.qty ?: 1.0
        mutableStateOf(if (q % 1.0 == 0.0) q.toLong().toString() else q.toString())
    }
    var unit by remember(initial?.id) { mutableStateOf(initial?.unit ?: "pcs") }
    var note by remember(initial?.id) { mutableStateOf(initial?.notes ?: "") }
    var priority by remember(initial?.id) { mutableStateOf(initial?.priority ?: "critical") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (initial == null) stringResource(R.string.checklist_add_item) else "Edit List Item") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it; showError = false },
                    label = { Text("Item or Task *") },
                    placeholder = { Text("e.g., Spare eyeglasses & case") },
                    isError = showError,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("add_checklist_item_title_input")
                )
                if (initial != null) {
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
                }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it },
                    label = { Text("Notes / Spec (optional)") },
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ReadyPriorities) { prio ->
                        FilterChip(
                            selected = priority.equals(prio, true),
                            onClick = { priority = prio },
                            label = { Text(prio.uppercase()) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (title.trim().isEmpty()) showError = true
                    else onSave(title.trim(), qty.toDoubleOrNull() ?: 1.0, unit.trim(), note.trim(), priority)
                },
                modifier = Modifier.testTag("add_checklist_item_confirm_button")
            ) { Text(if (initial == null) "Add" else "Save") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.inventory_cancel)) }
        }
    )
}
