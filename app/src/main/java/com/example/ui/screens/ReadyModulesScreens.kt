package com.example.ui.screens

import com.example.ui.components.rememberFilePicker
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.ScrollableTabRow
import org.json.JSONObject
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.ReadyNutrition
import com.example.data.model.MemberExtras
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.RadioButton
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.EmergencyBinderPayload
import com.example.data.local.ReadyExportHelper
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyDocument
import com.example.data.model.DocumentExtras
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyRadioChannel
import com.example.data.model.ReadyTask
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.SelectableColumn
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.rememberTakePhoto
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

// ---------------- 1. Tasks & Maintenance Screen ----------------

@Composable
fun TasksScreen(
    tasks: List<ReadyTask>,
    onBack: () -> Unit,
    onToggleTask: (ReadyTask) -> Unit,
    onCreateTask: (String, String, String?, Int?, String, String) -> Unit,
    onUpdateTask: (Long, String, String, String?, Int?, String, String) -> Unit,
    onDeleteTask: (Long) -> Unit,
    onAddSuggested: (List<com.example.data.local.TaskTemplate>) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val suggested = remember(tasks) { com.example.data.local.ReadyTemplates.TASKS.filter { t -> tasks.none { it.title.equals(t.title, true) } } }
    var showSuggested by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<ReadyTask?>(null) }
    val statusColors = LocalFieldsteadStatusColors.current
    val sorted = remember(tasks) {
        tasks.sortedWith(
            compareBy<ReadyTask> { it.done }
                .thenByDescending { it.isOverdue }
                .thenBy { it.dueDate ?: "9999" }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text("New Task") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("tasks_add_fab")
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
                ModuleTopBar("Tasks & Maintenance", onBack)
                if (suggested.isNotEmpty()) {
                    TextButton(onClick = { showSuggested = true }, modifier = Modifier.padding(horizontal = 8.dp).testTag("tasks_suggested")) {
                        Text("Suggested tasks & drills (${suggested.size})")
                    }
                }
                if (sorted.isEmpty()) {
                    Box(modifier = Modifier.padding(16.dp)) {
                        FieldEmptyState(
                            Icons.Filled.TaskAlt,
                            "No tasks yet",
                            "Track water rotation, generator tests, and kit audits.",
                            actionLabel = "New Task",
                            onAction = { showAdd = true }
                        )
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(sorted, key = { it.id }) { task ->
                            Surface(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(MaterialTheme.shapes.medium)
                                    .clickable { editingTask = task }
                                    .testTag("task_card_${task.id}"),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(
                                    1.dp,
                                    if (task.isOverdue) statusColors.critical else MaterialTheme.colorScheme.outlineVariant
                                )
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Checkbox(
                                        checked = task.done,
                                        onCheckedChange = { onToggleTask(task) },
                                        colors = CheckboxDefaults.colors(checkedColor = statusColors.ready)
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(3.dp)
                                    ) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            StatusPillBadge(
                                                task.category.uppercase(),
                                                MaterialTheme.colorScheme.secondary,
                                                MaterialTheme.colorScheme.secondaryContainer
                                            )
                                            if (task.priority.equals("critical", true) || task.priority.equals("high", true)) {
                                                StatusPillBadge(
                                                    task.priority.uppercase(),
                                                    if (task.priority.equals("critical", true)) statusColors.critical else statusColors.warning,
                                                    if (task.priority.equals("critical", true)) statusColors.criticalContainer else statusColors.warningContainer
                                                )
                                            }
                                            if (task.isOverdue) {
                                                StatusPillBadge("OVERDUE", statusColors.critical, statusColors.criticalContainer)
                                            }
                                            if (task.isDirty) {
                                                StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                            }
                                        }
                                        Text(
                                            text = task.title,
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (task.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                                            textDecoration = if (task.done) TextDecoration.LineThrough else TextDecoration.None
                                        )
                                        val meta = listOfNotNull(
                                            task.dueDate?.let { "Due: $it" },
                                            task.intervalDays?.let { "Every ${it}d" }
                                        ).joinToString(" • ")
                                        if (meta.isNotBlank()) {
                                            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (task.notes.isNotBlank()) {
                                            Text(task.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    IconButton(
                                        onClick = { editingTask = task },
                                        modifier = Modifier.testTag("task_edit_${task.id}")
                                    ) {
                                        Icon(
                                            Icons.Filled.Edit,
                                            contentDescription = "Edit task",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = { onDeleteTask(task.id) },
                                        modifier = Modifier.testTag("task_delete_${task.id}")
                                    ) {
                                        Icon(
                                            Icons.Filled.DeleteOutline,
                                            contentDescription = "Delete task",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showSuggested) {
        var chosen by remember { mutableStateOf(emptySet<String>()) }
        AlertDialog(
            onDismissRequest = { showSuggested = false },
            title = { Text("Suggested tasks & drills") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(suggested, key = { it.title }) { t ->
                        fun flip() { chosen = if (t.title in chosen) chosen - t.title else chosen + t.title }
                        Row(Modifier.fillMaxWidth().clickable { flip() }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = t.title in chosen, onCheckedChange = { flip() })
                            Column {
                                Text(t.title, style = MaterialTheme.typography.bodyMedium)
                                Text("${t.category} · every ${t.intervalDays} days", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = chosen.isNotEmpty(), onClick = { onAddSuggested(suggested.filter { it.title in chosen }); showSuggested = false }) { Text("Add ${chosen.size}") }
            },
            dismissButton = { TextButton(onClick = { showSuggested = false }) { Text("Cancel") } }
        )
    }

    if (showAdd || editingTask != null) {
        val target = editingTask
        var title by remember(target?.id) { mutableStateOf(target?.title ?: "") }
        var category by remember(target?.id) { mutableStateOf(target?.category ?: (com.example.data.model.ReadyChoices.current.default("tasks", "category")?.toString() ?: "General")) }
        var dueDate by remember(target?.id) { mutableStateOf(target?.dueDate ?: "") }
        var interval by remember(target?.id) { mutableStateOf(target?.intervalDays?.toString() ?: if (target == null) "90" else "") }
        var priority by remember(target?.id) { mutableStateOf(target?.priority ?: "normal") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingTask = null },
            title = { Text(if (target == null) "New Maintenance Task" else "Edit Task") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text("Task *") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = category,
                        onValueChange = { category = it },
                        label = { Text("Category") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = dueDate,
                            onValueChange = { dueDate = it },
                            label = { Text("Due (YYYY-MM-DD)") },
                            isError = ReadyDateUtil.isBadDate(dueDate),
                            placeholder = { Text("2026-12-31") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = interval,
                            onValueChange = { interval = it.filter { c -> c.isDigit() } },
                            label = { Text("Repeat (days)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(0.8f)
                        )
                    }
                    Text("Priority", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("critical", "high", "normal", "low")) { p ->
                            FilterChip(
                                selected = priority.equals(p, true),
                                onClick = { priority = p },
                                label = { Text(p.replaceFirstChar { it.uppercase() }) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = notes,
                        onValueChange = { notes = it },
                        label = { Text("Notes") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(enabled = title.isNotBlank() && !ReadyDateUtil.isBadDate(dueDate), onClick = {
                    if (title.isNotBlank()) {
                        val due = dueDate.trim().ifBlank { null }
                        val iv = interval.toIntOrNull()
                        if (target == null) {
                            onCreateTask(title.trim(), category.trim(), due, iv, priority, notes.trim())
                        } else {
                            onUpdateTask(target.id, title.trim(), category.trim(), due, iv, priority, notes.trim())
                        }
                        showAdd = false
                        editingTask = null
                    }
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAdd = false; editingTask = null }) { Text("Cancel") }
            }
        )
    }
}

// ---------------- 2. Comms, Contacts & Radio Screen ----------------

@Composable
fun CommsScreen(
    contacts: List<ReadyContact>,
    meetingPoints: List<ReadyMeetingPoint>,
    radioChannels: List<ReadyRadioChannel>,
    onBack: () -> Unit,
    onCreateContact: (String, String, String, String, String, String, String, String, Boolean, String) -> Unit,
    onUpdateContact: (Long, String, String, String, String, String, String, String, String, Boolean, String) -> Unit,
    onDeleteContact: (Long) -> Unit,
    onCreateMeetingPoint: (String, String, String, String, Double?, String) -> Unit,
    onUpdateMeetingPoint: (Long, String, String, String, String, Double?, String) -> Unit,
    onDeleteMeetingPoint: (Long) -> Unit,
    onCreateRadioChannel: (String, Double, String, String) -> Unit,
    onUpdateRadioChannel: (Long, String, Double, String, String, String, Double?, String, String) -> Unit,
    onDeleteRadioChannel: (Long) -> Unit,
    planSettings: ReadyPlanSettings = ReadyPlanSettings(),
    onSavePlanSettings: (JSONObject) -> Unit = {},
    onSaveRadioChannel: ((Long?, JSONObject) -> Unit)? = null,
    onImportRadioChannels: (List<JSONObject>, Boolean) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val openInAppMap = com.example.ui.screens.LocalOpenInAppMap.current
    var pendingChirp by remember { mutableStateOf<List<JSONObject>?>(null) }
    var chirpError by remember { mutableStateOf<String?>(null) }
    var showPresets by remember { mutableStateOf(false) }
    var showContactExport by remember { mutableStateOf(false) }
    val chirpOpenLauncher = rememberFilePicker(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                val parsed = com.example.data.local.ReadyChirp.parse(text)
                require(parsed.isNotEmpty()) { "No channels found in that file" }
                parsed
            }.onSuccess { pendingChirp = it }.onFailure { chirpError = it.message ?: "Could not read that file" }
        }
    }
    var editingCheckinIndex by remember { mutableStateOf<Int?>(null) }
    val statusColors = LocalFieldsteadStatusColors.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var editingContact by remember { mutableStateOf<ReadyContact?>(null) }
    var editingPoint by remember { mutableStateOf<ReadyMeetingPoint?>(null) }
    var editingChannel by remember { mutableStateOf<ReadyRadioChannel?>(null) }

    val chirpSaveLauncher = rememberFilePicker(
        contract = ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        if (uri != null) {
            runCatching {
                val csv = ReadyExportHelper.buildChirpCsv(radioChannels)
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(csv.toByteArray(Charsets.UTF_8))
                }
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            if (tab != 3) ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(when (tab) { 0 -> "Add Contact"; 1 -> "Add Rally Point"; else -> "Add Channel" }) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("comms_add_fab")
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
                ModuleTopBar("Comms & Radio", onBack)
                ScrollableTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background, edgePadding = 8.dp) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Contacts (${contacts.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Rally (${meetingPoints.size})") })
                    Tab(selected = tab == 2, onClick = { tab = 2 }, text = { Text("Radio (${radioChannels.size})") })
                    Tab(selected = tab == 3, onClick = { tab = 3 }, text = { Text("Plan") }, modifier = Modifier.testTag("comms_tab_plan"))
                }

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tab == 3) {
                        commsPlanItems(
                            plan = planSettings,
                            radioChannels = radioChannels,
                            onSave = onSavePlanSettings,
                            onEditCheckin = { editingCheckinIndex = it }
                        )
                    } else when (tab) {
                        0 -> {
                            if (contacts.isNotEmpty()) {
                                item(key = "contacts_export_bar") {
                                    OutlinedButton(
                                        onClick = { showContactExport = true },
                                        modifier = Modifier.fillMaxWidth().testTag("contacts_export_button")
                                    ) {
                                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text("Export contacts (vCard, CSV, text…)")
                                    }
                                }
                            }
                            if (contacts.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        Icons.Filled.Radio,
                                        "No emergency contacts",
                                        "Store ICE & out-of-area relay contacts offline.",
                                        actionLabel = "Add Contact",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(contacts, key = { it.id }) { c ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable { editingContact = c }
                                            .testTag("contact_card_${c.id}"),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(
                                            1.dp,
                                            if (c.isIce) statusColors.critical.copy(alpha = 0.5f) else MaterialTheme.colorScheme.outlineVariant
                                        )
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    if (c.isIce) StatusPillBadge("ICE", statusColors.critical, statusColors.criticalContainer)
                                                    StatusPillBadge(c.role.uppercase(), MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer)
                                                    if (c.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                                }
                                                Text(
                                                    text = if (c.relation.isNotBlank()) "${c.name} (${c.relation})" else c.name,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                if (c.phone.isNotBlank()) {
                                                    Text(c.phone, fontFamily = JetBrainsMonoFontFamily, fontSize = 13.sp, color = MaterialTheme.colorScheme.primary)
                                                }
                                                if (c.altPhone.isNotBlank()) {
                                                    Text("Alt: ${c.altPhone}", fontFamily = JetBrainsMonoFontFamily, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                if (c.radio.isNotBlank()) {
                                                    Text("Radio: ${c.radio}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                                }
                                                if (c.address.isNotBlank()) {
                                                    Text(c.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                if (c.notes.isNotBlank()) {
                                                    Text(c.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            if (c.phone.isNotBlank()) {
                                                IconButton(onClick = {
                                                    val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(c.phone)}"))
                                                    runCatching { context.startActivity(dialIntent) }
                                                }) {
                                                    Icon(Icons.Filled.Call, "Dial contact", tint = statusColors.ready, modifier = Modifier.size(20.dp))
                                                }
                                            }
                                            IconButton(
                                                onClick = { editingContact = c },
                                                modifier = Modifier.testTag("contact_edit_${c.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, "Edit contact", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteContact(c.id) }) {
                                                Icon(Icons.Filled.DeleteOutline, "Delete contact", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            if (meetingPoints.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        Icons.Filled.Radio,
                                        "No meeting points",
                                        "Save neighborhood and out-of-area rally points offline.",
                                        actionLabel = "Add Rally Point",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(meetingPoints, key = { it.id }) { mp ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable { editingPoint = mp }
                                            .testTag("rally_card_${mp.id}"),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            SelectableColumn(Modifier.weight(1f), spacing = 4.dp) {
                                                DisableSelection {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        StatusPillBadge(mp.kind.uppercase(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                                        if (mp.distanceKm != null) {
                                                            StatusPillBadge("${String.format(Locale.US, "%.1f", mp.distanceKm)} KM", MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer)
                                                        }
                                                        if (mp.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                                    }
                                                }
                                                Text(mp.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                                if (mp.address.isNotBlank()) Text(mp.address, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (mp.route.isNotBlank()) Text("Route: ${mp.route}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                                if (mp.notes.isNotBlank()) Text(mp.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (mp.lat != null && mp.lon != null || mp.address.isNotBlank()) {
                                                IconButton(
                                                    onClick = {
                                                        openInAppMap(
                                                            com.example.ui.screens.MapFocus(
                                                                key = "mp${mp.id}", label = mp.name,
                                                                lat = mp.lat, lon = mp.lon, address = mp.address
                                                            )
                                                        )
                                                    },
                                                    modifier = Modifier.testTag("rally_open_maps_${mp.id}")
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Filled.Map,
                                                        contentDescription = "Open ${mp.name} in maps",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(18.dp)
                                                    )
                                                }
                                            }
                                            IconButton(
                                                onClick = { editingPoint = mp },
                                                modifier = Modifier.testTag("rally_edit_${mp.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, "Edit meeting point", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteMeetingPoint(mp.id) }) {
                                                Icon(Icons.Filled.DeleteOutline, "Delete meeting point", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        else -> {
                            item(key = "chirp_tools_bar") {
                                Row(
                                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(onClick = { showPresets = true }, modifier = Modifier.testTag("radio_presets_button")) {
                                        Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Standard channels")
                                    }
                                    OutlinedButton(
                                        onClick = { chirpOpenLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) },
                                        modifier = Modifier.testTag("radio_import_chirp_button")
                                    ) {
                                        Icon(Icons.Filled.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Import CHIRP CSV")
                                    }
                                }
                            }
                            if (radioChannels.isNotEmpty()) {
                                item(key = "chirp_export_bar") {
                                    Surface(
                                        modifier = Modifier.fillMaxWidth(),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(horizontal = 12.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    "CHIRP Radio Export",
                                                    style = MaterialTheme.typography.titleSmall,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                Text(
                                                    "Export ${radioChannels.size} channel(s) as CHIRP CSV",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    chirpSaveLauncher.launch("ready_chirp_${ReadyDateUtil.todayIso()}.csv")
                                                },
                                                modifier = Modifier.testTag("export_chirp_csv_button")
                                            ) {
                                                Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text("Save CSV")
                                            }
                                            IconButton(
                                                onClick = {
                                                    val csv = ReadyExportHelper.buildChirpCsv(radioChannels)
                                                    val send = Intent(Intent.ACTION_SEND).apply {
                                                        type = "text/csv"
                                                        putExtra(Intent.EXTRA_SUBJECT, "Ready CHIRP Channels (${ReadyDateUtil.todayIso()})")
                                                        putExtra(Intent.EXTRA_TEXT, csv)
                                                    }
                                                    runCatching { context.startActivity(Intent.createChooser(send, "Share CHIRP CSV")) }
                                                },
                                                modifier = Modifier.testTag("share_chirp_csv_button")
                                            ) {
                                                Icon(Icons.Filled.Share, contentDescription = "Share CHIRP CSV", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                }
                            }
                            if (radioChannels.isEmpty()) {
                                item {
                                    FieldEmptyState(
                                        Icons.Filled.Radio,
                                        "No radio channels",
                                        "Keep FRS, GMRS, NOAA, and ham frequencies offline.",
                                        actionLabel = "Add Channel",
                                        onAction = { showAdd = true }
                                    )
                                }
                            } else {
                                items(radioChannels, key = { it.id }) { ch ->
                                    Surface(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(MaterialTheme.shapes.medium)
                                            .clickable { editingChannel = ch }
                                            .testTag("radio_card_${ch.id}"),
                                        shape = MaterialTheme.shapes.medium,
                                        color = MaterialTheme.colorScheme.surfaceContainer,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(12.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Column(
                                                modifier = Modifier.weight(1f),
                                                verticalArrangement = Arrangement.spacedBy(4.dp)
                                            ) {
                                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    StatusPillBadge(ch.service.uppercase(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                                    StatusPillBadge(ch.mode, MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer)
                                                    if (ch.tone != null) {
                                                        StatusPillBadge("PL ${ch.tone}", MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.tertiaryContainer)
                                                    }
                                                    if (ch.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                                }
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(ch.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                                    Text(
                                                        text = String.format(Locale.US, "%.4f MHz", ch.mhz) + if (ch.duplex.isNotBlank()) " (${ch.duplex})" else "",
                                                        fontFamily = JetBrainsMonoFontFamily,
                                                        fontWeight = FontWeight.Bold,
                                                        fontSize = 14.sp,
                                                        color = MaterialTheme.colorScheme.primary
                                                    )
                                                }
                                                if (ch.purpose.isNotBlank()) Text(ch.purpose, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (ch.notes.isNotBlank()) Text(ch.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            IconButton(
                                                onClick = { editingChannel = ch },
                                                modifier = Modifier.testTag("radio_edit_${ch.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, "Edit radio channel", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteRadioChannel(ch.id) }) {
                                                Icon(Icons.Filled.DeleteOutline, "Delete radio channel", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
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

    // Contact Add / Edit Dialog
    if ((showAdd && tab == 0) || editingContact != null) {
        val target = editingContact
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var role by remember(target?.id) { mutableStateOf(target?.role ?: (com.example.data.model.ReadyChoices.current.default("contacts", "role")?.toString() ?: "family")) }
        var relation by remember(target?.id) { mutableStateOf(target?.relation ?: "") }
        var phone by remember(target?.id) { mutableStateOf(target?.phone ?: "") }
        var altPhone by remember(target?.id) { mutableStateOf(target?.altPhone ?: "") }
        var email by remember(target?.id) { mutableStateOf(target?.email ?: "") }
        var address by remember(target?.id) { mutableStateOf(target?.address ?: "") }
        var radio by remember(target?.id) { mutableStateOf(target?.radio ?: "") }
        var isIce by remember(target?.id) { mutableStateOf(target?.isIce ?: false) }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingContact = null },
            title = { Text(if (target == null) "Add Emergency Contact" else "Edit Contact") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(com.example.data.model.ReadyChoices.current.values("contact_role")) { r ->
                            FilterChip(selected = role.equals(r, true), onClick = { role = r }, label = { Text(r.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(value = relation, onValueChange = { relation = it }, label = { Text("Relation") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = phone, onValueChange = { phone = it }, label = { Text("Phone") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = altPhone, onValueChange = { altPhone = it }, label = { Text("Alternate Phone") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = email, onValueChange = { email = it }, label = { Text("Email") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = radio, onValueChange = { radio = it }, label = { Text("Radio / Call Sign") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("ICE (In Case of Emergency)")
                        Switch(checked = isIce, onCheckedChange = { isIce = it })
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        if (target == null) {
                            onCreateContact(name, role, relation, phone, altPhone, email, address, radio, isIce, notes)
                        } else {
                            onUpdateContact(target.id, name, role, relation, phone, altPhone, email, address, radio, isIce, notes)
                        }
                        showAdd = false
                        editingContact = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingContact = null }) { Text("Cancel") } }
        )
    }

    // Meeting Point Add / Edit Dialog
    if ((showAdd && tab == 1) || editingPoint != null) {
        val target = editingPoint
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var kind by remember(target?.id) { mutableStateOf(target?.kind ?: (com.example.data.model.ReadyChoices.current.default("meeting_points", "kind")?.toString() ?: "neighborhood")) }
        var address by remember(target?.id) { mutableStateOf(target?.address ?: "") }
        var route by remember(target?.id) { mutableStateOf(target?.route ?: "") }
        var distKm by remember(target?.id) { mutableStateOf(target?.distanceKm?.toString() ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingPoint = null },
            title = { Text(if (target == null) "Add Meeting Point" else "Edit Meeting Point") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(com.example.data.model.ReadyChoices.current.values("meeting_point_kind")) { k ->
                            FilterChip(selected = kind.equals(k, true), onClick = { kind = k }, label = { Text(k.replace('_', ' ')) })
                        }
                    }
                    OutlinedTextField(value = address, onValueChange = { address = it }, label = { Text("Address / Coordinates") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = route, onValueChange = { route = it }, label = { Text("Primary & Alternate Route") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = distKm,
                        onValueChange = { distKm = com.example.ui.components.decimalInput(it) },
                        label = { Text("Distance (km, optional)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        if (target == null) {
                            onCreateMeetingPoint(name, kind, address, route, distKm.toDoubleOrNull(), notes)
                        } else {
                            onUpdateMeetingPoint(target.id, name, kind, address, route, distKm.toDoubleOrNull(), notes)
                        }
                        showAdd = false
                        editingPoint = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingPoint = null }) { Text("Cancel") } }
        )
    }

    // Radio Channel Add / Edit Dialog
    if ((showAdd && tab == 2) || editingChannel != null) {
        val target = editingChannel
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var mhz by remember(target?.id) { mutableStateOf(target?.mhz?.toString() ?: "462.6125") }
        var service by remember(target?.id) { mutableStateOf(target?.service ?: "GMRS") }
        var mode by remember(target?.id) { mutableStateOf(target?.mode ?: "FM") }
        var duplex by remember(target?.id) { mutableStateOf(target?.duplex?.takeIf { it in com.example.data.local.ReadyChirp.DUPLEX } ?: "") }
        var offset by remember(target?.id) { mutableStateOf(target?.offsetMhz?.takeIf { it != 0.0 }?.toString() ?: "") }
        var toneMode by remember(target?.id) { mutableStateOf(target?.toneMode?.takeIf { it in com.example.data.local.ReadyChirp.TONE_MODES } ?: if (target?.tone != null) "Tone" else "") }
        var dtcs by remember(target?.id) { mutableStateOf(target?.dtcs?.toString() ?: "") }
        var tone by remember(target?.id) { mutableStateOf(target?.tone?.toString() ?: "") }
        var purpose by remember(target?.id) { mutableStateOf(target?.purpose ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingChannel = null },
            title = { Text(if (target == null) "Add Radio Channel" else "Edit Radio Channel") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Short Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        value = mhz,
                        onValueChange = { mhz = com.example.ui.components.decimalInput(it) },
                        label = { Text("Frequency (MHz) *") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("GMRS", "FRS", "NOAA", "Amateur", "MURS", "CB", "Marine", "Scanner", "Other")) { s ->
                            FilterChip(selected = service.equals(s, true), onClick = { service = s }, label = { Text(s) })
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("FM", "NFM", "AM", "USB", "LSB", "CW", "DIG")) { m ->
                            FilterChip(selected = mode.equals(m, true), onClick = { mode = m }, label = { Text(m) })
                        }
                    }
                    Text("Duplex (repeater offset)", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("" to "Simplex", "+" to "+", "-" to "−", "split" to "Split", "off" to "RX only")) { (v, l) ->
                            FilterChip(selected = duplex == v, onClick = { duplex = v }, label = { Text(l) })
                        }
                    }
                    if (duplex == "+" || duplex == "-" || duplex == "split") {
                        OutlinedTextField(
                            value = offset,
                            onValueChange = { offset = com.example.ui.components.decimalInput(it) },
                            label = { Text(if (duplex == "split") "Transmit frequency (MHz)" else "Offset (MHz)") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Text("Tone squelch", style = MaterialTheme.typography.labelMedium)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("" to "None", "Tone" to "Tone (TX)", "TSQL" to "TSQL", "DTCS" to "DCS")) { (v, l) ->
                            FilterChip(selected = toneMode == v, onClick = { toneMode = v }, label = { Text(l) })
                        }
                    }
                    if (toneMode == "Tone" || toneMode == "TSQL") {
                        OutlinedTextField(
                            value = tone,
                            onValueChange = { tone = com.example.ui.components.decimalInput(it) },
                            label = { Text("CTCSS tone (Hz), e.g. 141.3") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (toneMode == "DTCS") {
                        OutlinedTextField(
                            value = dtcs,
                            onValueChange = { dtcs = it.filter { c -> c.isDigit() } },
                            label = { Text("DCS code, e.g. 023") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(value = purpose, onValueChange = { purpose = it }, label = { Text("Purpose") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    val freq = mhz.toDoubleOrNull()
                    if (name.isNotBlank() && freq != null) {
                        if (onSaveRadioChannel != null) {
                            onSaveRadioChannel(target?.id, JSONObject().apply {
                                put("name", name.trim())
                                put("mhz", freq)
                                put("service", service.ifBlank { "Other" })
                                put("mode", mode.ifBlank { "FM" })
                                put("duplex", duplex)
                                put("offset_mhz", if (duplex == "+" || duplex == "-" || duplex == "split") offset.toDoubleOrNull() ?: 0.0 else 0.0)
                                put("tone_mode", toneMode)
                                put("tone", if (toneMode == "Tone" || toneMode == "TSQL") tone.toDoubleOrNull() ?: JSONObject.NULL else JSONObject.NULL)
                                put("dtcs", if (toneMode == "DTCS") dtcs.toIntOrNull() ?: JSONObject.NULL else JSONObject.NULL)
                                put("purpose", purpose.trim())
                                put("notes", notes.trim())
                            })
                        } else if (target == null) {
                            onCreateRadioChannel(name, freq, service, purpose)
                        } else {
                            onUpdateRadioChannel(target.id, name, freq, service, mode, duplex, tone.toDoubleOrNull(), purpose, notes)
                        }
                        showAdd = false
                        editingChannel = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingChannel = null }) { Text("Cancel") } }
        )
    }

    pendingChirp?.let { recs ->
        AlertDialog(
            onDismissRequest = { pendingChirp = null },
            title = { Text("Import ${recs.size} channel${if (recs.size == 1) "" else "s"}") },
            text = {
                Text(
                    if (radioChannels.isEmpty()) "Add the channels from this CHIRP file to your plan?"
                    else "Add them to your ${radioChannels.size} current channels, or replace the whole channel plan?"
                )
            },
            confirmButton = {
                Button(onClick = { onImportRadioChannels(recs, false); pendingChirp = null }) { Text("Add") }
            },
            dismissButton = {
                Row {
                    if (radioChannels.isNotEmpty()) {
                        TextButton(onClick = { onImportRadioChannels(recs, true); pendingChirp = null }) { Text("Replace all") }
                    }
                    TextButton(onClick = { pendingChirp = null }) { Text("Cancel") }
                }
            }
        )
    }
    chirpError?.let { msg ->
        AlertDialog(
            onDismissRequest = { chirpError = null },
            title = { Text("Import failed") },
            text = { Text(msg) },
            confirmButton = { TextButton(onClick = { chirpError = null }) { Text("OK") } }
        )
    }
    if (showPresets) {
        RadioPresetPickerDialog(
            onDismiss = { showPresets = false },
            onAdd = { picked -> onImportRadioChannels(picked.map { it.toJson() }, false); showPresets = false }
        )
    }
    if (showContactExport) {
        ContactExportDialog(contacts = contacts, onDismiss = { showContactExport = false })
    }

    editingCheckinIndex?.let { idx ->
        CheckinEditorDialog(
            initial = planSettings.checkins.getOrNull(idx),
            channels = radioChannels,
            onDismiss = { editingCheckinIndex = null },
            onSave = { c ->
                val updated = planSettings.checkins.toMutableList()
                if (idx in updated.indices) updated[idx] = c else updated.add(c)
                onSavePlanSettings(JSONObject().put("checkins", ReadyPlanSettings.checkinsJson(updated)))
                editingCheckinIndex = null
            }
        )
    }
}

// ---------------- 3. Household & Medications Screen ----------------

@Composable
fun HouseholdScreen(
    members: List<ReadyMember>,
    medications: List<ReadyMedication>,
    onBack: () -> Unit,
    onCreateMember: (String, String, String, String, String, String, MemberExtras) -> Unit,
    onUpdateMember: (Long, String, String, String, String, String, String, MemberExtras?) -> Unit,
    onDeleteMember: (Long) -> Unit,
    onCreateMedication: (Long, String, String, Double, String, Double, String?, String) -> Unit,
    onUpdateMedication: (Long, Long, String, String, Double, String, Double, String?, String) -> Unit,
    onUpdateMedQty: (ReadyMedication, Double) -> Unit,
    onDeleteMedication: (Long) -> Unit,
    climate: String = "temperate",
    onOpenVault: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val statusColors = LocalFieldsteadStatusColors.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var editingMember by remember { mutableStateOf<ReadyMember?>(null) }
    var editingMed by remember { mutableStateOf<ReadyMedication?>(null) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 0) "Add Member" else "Add Medication") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("household_add_fab")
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
                ModuleTopBar("Household & Meds", onBack)
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Members (${members.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Medications (${medications.size})") })
                }

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tab == 0) {
                        if (members.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    Icons.Filled.Groups,
                                    "No household members",
                                    "Add people and pets with medical needs and allergies.",
                                    actionLabel = "Add Member",
                                    onAction = { showAdd = true }
                                )
                            }
                        } else {
                            items(members, key = { it.id }) { m ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { editingMember = m }
                                        .testTag("member_card_${m.id}"),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        if (m.photoId != null) {
                                            com.example.ui.components.RecordPhoto(
                                                m.photoId, "Photo of ${m.name}",
                                                Modifier.padding(end = 12.dp).size(56.dp).clip(CircleShape)
                                            ) {
                                                Icon(Icons.Filled.Person, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                StatusPillBadge(m.kind.uppercase(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                                if (m.bloodType.isNotBlank()) StatusPillBadge("BLOOD ${m.bloodType}", statusColors.critical, statusColors.criticalContainer)
                                                if (m.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                            }
                                            Text(m.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                            val need = ReadyNutrition.need(m, climate)
                                            Text(
                                                text = listOfNotNull(
                                                    ReadyNutrition.ageLabel(need.ageMonths),
                                                    m.weightKg?.let { "${"%.0f".format(it)} kg" },
                                                    "${need.kcal} kcal/day" + when (need.kcalBasis) {
                                                        ReadyNutrition.Basis.OVERRIDE -> " (set)"
                                                        ReadyNutrition.Basis.FORMULA -> ""
                                                        ReadyNutrition.Basis.DEFAULT -> " (default — add weight)"
                                                    },
                                                    "${"%.1f".format(need.waterL)} L water/day"
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.testTag("member_needs_${m.id}")
                                            )
                                            if (m.allergies.isNotBlank()) Text("Allergies: ${m.allergies}", style = MaterialTheme.typography.bodySmall, color = statusColors.warning)
                                            if (m.medical.isNotBlank()) Text("Medical: ${m.medical}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            if (m.notes.isNotBlank()) Text(m.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        IconButton(
                                            onClick = { editingMember = m },
                                            modifier = Modifier.testTag("member_edit_${m.id}")
                                        ) {
                                            Icon(Icons.Filled.Edit, "Edit member", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteMember(m.id) }) {
                                            Icon(Icons.Filled.DeleteOutline, "Delete member", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (medications.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    Icons.Filled.Groups,
                                    "No tracked medications",
                                    "Track prescriptions with automatic daily supply countdowns.",
                                    actionLabel = "Add Medication",
                                    onAction = { showAdd = true }
                                )
                            }
                        } else {
                            items(medications, key = { it.id }) { med ->
                                val memberName = members.find { it.id == med.memberId }?.name ?: "Member #${med.memberId}"
                                val left = med.estimatedLeftToday()
                                val daysLeft = med.daysSupplyLeft()
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { editingMed = med }
                                        .testTag("med_card_${med.id}"),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                StatusPillBadge(memberName.uppercase(), MaterialTheme.colorScheme.secondary, MaterialTheme.colorScheme.secondaryContainer)
                                                if (daysLeft != null) {
                                                    val low = daysLeft < 14
                                                    StatusPillBadge(
                                                        "${daysLeft}D SUPPLY",
                                                        if (low) statusColors.critical else statusColors.ready,
                                                        if (low) statusColors.criticalContainer else statusColors.readyContainer
                                                    )
                                                }
                                                if (med.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                            }
                                            Text(med.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                            Text(
                                                text = "~${left.toInt()} ${med.unit} left • ${med.dose.ifBlank { "${med.perDay}/day" }}" +
                                                    if (!med.expiryDate.isNullOrBlank()) " • Exp ${med.expiryDate}" else "",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                            if (med.notes.isNotBlank()) {
                                                Text(med.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        TextButton(onClick = { onUpdateMedQty(med, med.estimatedLeftToday() + 30.0) }) { Text("+30") }
                                        IconButton(
                                            onClick = { editingMed = med },
                                            modifier = Modifier.testTag("med_edit_${med.id}")
                                        ) {
                                            Icon(Icons.Filled.Edit, "Edit medication", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteMedication(med.id) }) {
                                            Icon(Icons.Filled.DeleteOutline, "Delete medication", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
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

    // Member Add / Edit Dialog
    if ((showAdd && tab == 0) || editingMember != null) {
        val target = editingMember
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var kind by remember(target?.id) { mutableStateOf(target?.kind ?: "adult") }
        var blood by remember(target?.id) { mutableStateOf(target?.bloodType ?: "") }
        var allergies by remember(target?.id) { mutableStateOf(target?.allergies ?: "") }
        var medical by remember(target?.id) { mutableStateOf(target?.medical ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        var birthDate by remember(target?.id) { mutableStateOf(target?.birthDate ?: "") }
        var sex by remember(target?.id) { mutableStateOf(target?.sex ?: "") }
        var weight by remember(target?.id) { mutableStateOf(com.example.ui.components.numberText(target?.weightKg)) }
        var activity by remember(target?.id) { mutableStateOf(target?.activity ?: "moderate") }
        var kcalOverride by remember(target?.id) { mutableStateOf(target?.caloriesPerDay?.toString() ?: "") }
        var waterOverride by remember(target?.id) { mutableStateOf(target?.waterLPerDay?.toString() ?: "") }
        var photo by remember(target?.id) { mutableStateOf<com.example.data.repository.PhotoChange?>(null) }
        val isPet = kind in ReadyNutrition.PET_KINDS
        AlertDialog(
            onDismissRequest = { showAdd = false; editingMember = null },
            title = { Text(if (target == null) "Add Household Member" else "Edit Member") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    com.example.ui.components.PhotoEditor(photoId = target?.photoId, change = photo, onChange = { photo = it })
                    if (target?.hasVaultPhoto == true && target.photoId == null) {
                        Text(
                            if (photo?.id == null) "This person's photo is in the document vault, behind the vault password."
                            else "This replaces the photo in the vault. Anyone who can open Ready will see it.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (photo?.id == null) TextButton(onClick = { editingMember = null; onOpenVault() }) { Text("Open the vault") }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("adult", "senior", "teen", "child", "infant", "dog", "cat", "other_pet")) { k ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.replace('_', ' ')) })
                        }
                    }
                    Text(
                        "Food & water needs",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = birthDate,
                        onValueChange = { birthDate = it },
                        label = { Text("Birth date (YYYY-MM-DD)") },
                        isError = ReadyDateUtil.isBadDate(birthDate),
                        supportingText = { Text(if (isPet) "An estimate is fine" else "Age and life stage come from it") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!isPet) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("" to "Not set", "female" to "Female", "male" to "Male").forEach { (v, label) ->
                                FilterChip(selected = sex == v, onClick = { sex = v }, label = { Text(label) })
                            }
                        }
                    }
                    OutlinedTextField(
                        value = weight,
                        onValueChange = { weight = com.example.ui.components.decimalInput(it) },
                        label = { Text("Weight (kg)") },
                        supportingText = { Text("Daily calories are calculated from it") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ReadyNutrition.ACTIVITY_LEVELS.forEach { a ->
                            FilterChip(selected = activity == a, onClick = { activity = a }, label = { Text("$a activity") })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = kcalOverride,
                            onValueChange = { kcalOverride = it.filter { c -> c.isDigit() } },
                            label = { Text("kcal/day override") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        OutlinedTextField(
                            value = waterOverride,
                            onValueChange = { waterOverride = com.example.ui.components.decimalInput(it) },
                            label = { Text("Water L/day override") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OutlinedTextField(value = blood, onValueChange = { blood = it }, label = { Text("Blood Type") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = allergies, onValueChange = { allergies = it }, label = { Text("Allergies") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = medical, onValueChange = { medical = it }, label = { Text("Medical Notes") }, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("General Notes") }, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(enabled = name.isNotBlank() && !ReadyDateUtil.isBadDate(birthDate), onClick = {
                    if (name.isNotBlank()) {
                        val extras = MemberExtras(
                            birthDate = birthDate.trim().ifBlank { null },
                            sex = if (isPet) "" else sex,
                            weightKg = weight.toDoubleOrNull(),
                            activity = activity,
                            caloriesPerDay = kcalOverride.toIntOrNull(),
                            waterLPerDay = waterOverride.toDoubleOrNull(),
                            photo = photo
                        )
                        if (target == null) {
                            onCreateMember(name, kind, blood, allergies, medical, notes, extras)
                        } else {
                            onUpdateMember(target.id, name, kind, blood, allergies, medical, notes, extras)
                        }
                        showAdd = false
                        editingMember = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingMember = null }) { Text("Cancel") } }
        )
    }

    // Medication Add / Edit Dialog
    if ((showAdd && tab == 1) || editingMed != null) {
        val target = editingMed
        var selectedMemberId by remember(target?.id) { mutableStateOf(target?.memberId ?: members.firstOrNull()?.id ?: 0L) }
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var dose by remember(target?.id) { mutableStateOf(target?.dose ?: "") }
        var qty by remember(target?.id) { mutableStateOf(target?.let { com.example.ui.components.numberText(it.estimatedLeftToday()) } ?: "30") }
        var unit by remember(target?.id) { mutableStateOf(target?.unit ?: "tablets") }
        var perDay by remember(target?.id) { mutableStateOf(target?.let { com.example.ui.components.numberText(it.perDay) } ?: "1") }
        var expiry by remember(target?.id) { mutableStateOf(target?.expiryDate ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingMed = null },
            title = { Text(if (target == null) "Add Medication" else "Edit Medication") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (members.isEmpty() && target == null) {
                        Text("Add a household member first before logging prescriptions.", color = MaterialTheme.colorScheme.error)
                    } else {
                        if (members.isNotEmpty()) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                items(members) { m ->
                                    FilterChip(selected = selectedMemberId == m.id, onClick = { selectedMemberId = m.id }, label = { Text(m.name) })
                                }
                            }
                        }
                        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Medication Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = dose, onValueChange = { dose = it }, label = { Text("Dose / Schedule") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = qty,
                                onValueChange = { qty = com.example.ui.components.decimalInput(it) },
                                label = { Text("Left today") },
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
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = perDay,
                                onValueChange = { perDay = com.example.ui.components.decimalInput(it) },
                                label = { Text("Units/day") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f)
                            )
                            OutlinedTextField(
                                value = expiry,
                                onValueChange = { expiry = it },
                                label = { Text("Expiry (YYYY-MM-DD)") },
                                isError = ReadyDateUtil.isBadDate(expiry),
                                singleLine = true,
                                modifier = Modifier.weight(1.2f)
                            )
                        }
                        OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = (members.isNotEmpty() || target != null) && name.isNotBlank() && !ReadyDateUtil.isBadDate(expiry),
                    onClick = {
                        if (target == null) {
                            onCreateMedication(selectedMemberId, name, dose, qty.toDoubleOrNull() ?: 0.0, unit.ifBlank { "tablets" }, perDay.toDoubleOrNull() ?: 0.0, expiry.trim().ifBlank { null }, notes)
                        } else {
                            onUpdateMedication(target.id, selectedMemberId, name, dose, qty.toDoubleOrNull() ?: 0.0, unit.ifBlank { "tablets" }, perDay.toDoubleOrNull() ?: 0.0, expiry.trim().ifBlank { null }, notes)
                        }
                        showAdd = false
                        editingMed = null
                    }
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingMed = null }) { Text("Cancel") } }
        )
    }
}

// ---------------- 4. Documents & Cash Screen ----------------

@Composable
fun DocumentsCashScreen(
    documents: List<ReadyDocument>,
    cashStashes: List<ReadyCashStash>,
    attachments: List<DocumentAttachmentEntity>,
    binderPayload: EmergencyBinderPayload,
    householdCurrency: String,
    resolveAttachmentFile: (DocumentAttachmentEntity) -> File,
    onAttachDocumentBytes: (Long, String, String, ByteArray) -> Unit,
    onDeleteAttachment: (DocumentAttachmentEntity) -> Unit,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
    onToggleDocField: (ReadyDocument, String, Boolean) -> Unit,
    onCreateDocument: (String, String, String, String, String, DocumentExtras) -> Unit,
    onUpdateDocument: (Long, String, String, String, String, String, DocumentExtras?) -> Unit,
    onDeleteDocument: (Long) -> Unit,
    onCreateCash: (String, Double, String, String, String) -> Unit,
    onUpdateCash: (Long, String, Double, String, String, String) -> Unit,
    onDeleteCash: (Long) -> Unit,
    onAddStandardDocuments: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val statusColors = LocalFieldsteadStatusColors.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var showAdd by remember { mutableStateOf(false) }
    var editingDoc by remember { mutableStateOf<ReadyDocument?>(null) }
    var editingCash by remember { mutableStateOf<ReadyCashStash?>(null) }
    var attachTargetDocId by rememberSaveable { mutableStateOf<Long?>(null) }
    var viewingAttachment by remember { mutableStateOf<DocumentAttachmentEntity?>(null) }

    val attachmentsByDoc = remember(attachments) { attachments.groupBy { it.documentId } }

    fun readUriAttachment(docId: Long, uri: Uri) {
        runCatching {
            val cr = context.contentResolver
            val mime = cr.getType(uri) ?: "application/octet-stream"
            var name = "Document_${ReadyDateUtil.todayIso()}"
            cr.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { name = it }
                }
            }
            val bytes = cr.openInputStream(uri)?.use { it.readBytes() } ?: ByteArray(0)
            if (bytes.isNotEmpty()) {
                onAttachDocumentBytes(docId, name, mime, bytes)
            } else {
                onToast("Could not read selected file")
            }
        }.onFailure {
            onToast("Failed to attach file: ${it.message}")
        }
    }

    val takePhoto = rememberTakePhoto(onMessage = onToast) { bitmap ->
        val docId = attachTargetDocId
        if (docId != null) {
            val out = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 88, out)
            onAttachDocumentBytes(docId, "Scan_${ReadyDateUtil.todayIso()}.jpg", "image/jpeg", out.toByteArray())
        }
    }

    val photoPickerLauncher = rememberFilePicker(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        val docId = attachTargetDocId
        if (uri != null && docId != null) readUriAttachment(docId, uri)
        else if (uri != null) onToast("Could not attach the file. Try again.")
    }

    val filePickerLauncher = rememberFilePicker(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        val docId = attachTargetDocId
        if (uri != null && docId != null) readUriAttachment(docId, uri)
        else if (uri != null) onToast("Could not attach the file. Try again.")
    }

    val binderSaveLauncher = rememberFilePicker(
        contract = ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.openOutputStream(uri)?.use { out ->
                    ReadyExportHelper.writeEmergencyBinderPdf(binderPayload, out)
                }
                onToast("Saved Emergency Binder PDF")
            }.onFailure {
                onToast("Could not save PDF: ${it.message}")
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showAdd = true },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (tab == 0) "Add Document" else "Add Cash Stash") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("docs_cash_add_fab")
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
                ModuleTopBar("Documents & Cash", onBack)
                TabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.background) {
                    Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text("Documents (${documents.size})") })
                    Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text("Cash (${cashStashes.size})") })
                }

                LazyColumn(
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (tab == 0) {
                        item(key = "emergency_binder_card") {
                            Surface(
                                modifier = Modifier.fillMaxWidth(),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Icon(Icons.Filled.PictureAsPdf, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text("Emergency Binder PDF", style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                "Offline printable packet with ICE contacts, rally points, radio plan, meds, plans & documents.",
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                ReadyExportHelper.printEmergencyBinder(context, binderPayload)
                                            },
                                            modifier = Modifier.testTag("print_emergency_binder_btn")
                                        ) {
                                            Icon(Icons.Filled.Print, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Print / PDF")
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                binderSaveLauncher.launch("Ready_Emergency_Binder_${ReadyDateUtil.todayIso()}.pdf")
                                            },
                                            modifier = Modifier.testTag("save_emergency_binder_btn")
                                        ) {
                                            Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("Save PDF")
                                        }
                                    }
                                }
                            }
                        }

                        if (documents.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    Icons.Filled.Description,
                                    "No documents tracked",
                                    "Start from the standard checklist (passports, insurance, medication list, maps…) or add your own.",
                                    actionLabel = "Add standard checklist",
                                    onAction = onAddStandardDocuments
                                )
                            }
                        } else {
                            item(key = "docs_standard") {
                                TextButton(onClick = onAddStandardDocuments) {
                                    Text("Add missing standard documents")
                                }
                            }
                            items(documents, key = { it.id }) { doc ->
                                val docFiles = attachmentsByDoc[doc.id].orEmpty()
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { editingDoc = doc }
                                        .testTag("doc_card_${doc.id}"),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(
                                        modifier = Modifier.padding(14.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(doc.name, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                                Text(
                                                    "${doc.category} • ${doc.priority.replaceFirstChar { it.uppercase() }} • ${doc.location.ifBlank { "No location" }}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                                if (doc.why.isNotBlank()) {
                                                    Text(doc.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                                if (doc.notes.isNotBlank()) {
                                                    Text(doc.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            if (doc.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                            IconButton(
                                                onClick = { editingDoc = doc },
                                                modifier = Modifier.testTag("doc_edit_${doc.id}")
                                            ) {
                                                Icon(Icons.Filled.Edit, "Edit document", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                            }
                                            IconButton(onClick = { onDeleteDocument(doc.id) }) {
                                                Icon(Icons.Filled.DeleteOutline, "Delete document", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                            }
                                        }
                                        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            items(ReadyDocument.CHECKS) { check ->
                                                val skipped = check in doc.notNeeded
                                                FilterChip(
                                                    selected = !skipped && doc.isDone(check),
                                                    onClick = { onToggleDocField(doc, check, doc.isDone(check)) },
                                                    label = {
                                                        Text(
                                                            ReadyDocument.CHECK_LABELS.getValue(check) + if (skipped) " (n/a)" else "",
                                                            color = if (skipped) MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f) else Color.Unspecified
                                                        )
                                                    }
                                                )
                                            }
                                        }
                                        val docMeta = listOfNotNull(
                                            doc.copies.takeIf { it > 0 && "printed" !in doc.notNeeded }?.let { "$it copies" },
                                            doc.lastReviewed?.let { "Reviewed $it" }
                                        ).joinToString(" · ")
                                        if (docMeta.isNotBlank()) {
                                            Text(docMeta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        // Offline Attachment Vault Row
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            items(docFiles, key = { it.id }) { att ->
                                                val isPdf = att.mimeType.contains("pdf", true) || att.localFileName.endsWith(".pdf", true)
                                                AssistChip(
                                                    onClick = { viewingAttachment = att },
                                                    leadingIcon = {
                                                        Icon(
                                                            imageVector = if (isPdf) Icons.Filled.PictureAsPdf else Icons.Filled.Image,
                                                            contentDescription = null,
                                                            modifier = Modifier.size(16.dp)
                                                        )
                                                    },
                                                    label = { Text(att.displayName.take(22)) },
                                                    modifier = Modifier.testTag("doc_att_${att.id}")
                                                )
                                            }
                                            item {
                                                AssistChip(
                                                    onClick = {
                                                        attachTargetDocId = doc.id
                                                        takePhoto()
                                                    },
                                                    leadingIcon = { Icon(Icons.Filled.CameraAlt, null, modifier = Modifier.size(16.dp)) },
                                                    label = { Text("Scan") },
                                                    modifier = Modifier.testTag("doc_scan_${doc.id}")
                                                )
                                            }
                                            item {
                                                AssistChip(
                                                    onClick = {
                                                        attachTargetDocId = doc.id
                                                        photoPickerLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                                    },
                                                    leadingIcon = { Icon(Icons.Filled.Image, null, modifier = Modifier.size(16.dp)) },
                                                    label = { Text("Photo") },
                                                    modifier = Modifier.testTag("doc_photo_${doc.id}")
                                                )
                                            }
                                            item {
                                                AssistChip(
                                                    onClick = {
                                                        attachTargetDocId = doc.id
                                                        filePickerLauncher.launch(arrayOf("application/pdf", "image/*"))
                                                    },
                                                    leadingIcon = { Icon(Icons.Filled.AttachFile, null, modifier = Modifier.size(16.dp)) },
                                                    label = { Text("PDF/File") },
                                                    modifier = Modifier.testTag("doc_file_${doc.id}")
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        if (cashStashes.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    Icons.Filled.Description,
                                    "No cash reserves logged",
                                    "Record small-bill cash reserves and stash locations.",
                                    actionLabel = "Add Cash Stash",
                                    onAction = { showAdd = true }
                                )
                            }
                        } else {
                            items(cashStashes, key = { it.id }) { stash ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { editingCash = stash }
                                        .testTag("cash_card_${stash.id}"),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                Text(stash.location, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                                                if (stash.isDirty) StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                            }
                                            Text(
                                                text = "${String.format(Locale.US, "%.0f", stash.amount)} ${stash.currency}",
                                                fontFamily = JetBrainsMonoFontFamily,
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 18.sp,
                                                color = statusColors.ready
                                            )
                                            if (stash.denominations.isNotBlank()) {
                                                Text(stash.denominations, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (stash.notes.isNotBlank()) {
                                                Text(stash.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        IconButton(
                                            onClick = { editingCash = stash },
                                            modifier = Modifier.testTag("cash_edit_${stash.id}")
                                        ) {
                                            Icon(Icons.Filled.Edit, "Edit cash stash", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteCash(stash.id) }) {
                                            Icon(Icons.Filled.DeleteOutline, "Delete cash stash", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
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

    viewingAttachment?.let { att ->
        DocumentAttachmentViewerDialog(
            attachment = att,
            file = resolveAttachmentFile(att),
            onDismiss = { viewingAttachment = null },
            onDelete = {
                onDeleteAttachment(att)
                viewingAttachment = null
            }
        )
    }

    // Document Add / Edit Dialog
    if ((showAdd && tab == 0) || editingDoc != null) {
        val target = editingDoc
        var name by remember(target?.id) { mutableStateOf(target?.name ?: "") }
        var category by remember(target?.id) { mutableStateOf(target?.category ?: (com.example.data.model.ReadyChoices.current.default("documents", "category")?.toString() ?: "Identity")) }
        var priority by remember(target?.id) { mutableStateOf(target?.priority ?: (com.example.data.model.ReadyChoices.current.default("documents", "priority")?.toString() ?: "high")) }
        var location by remember(target?.id) { mutableStateOf(target?.location ?: (com.example.data.model.ReadyChoices.current.default("documents", "location")?.toString() ?: "")) }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        var why by remember(target?.id) { mutableStateOf(target?.why ?: "") }
        var copies by remember(target?.id) { mutableStateOf((target?.copies ?: 0).toString()) }
        var notNeeded by remember(target?.id) { mutableStateOf(target?.notNeeded ?: setOf("in_safe")) }
        var lastReviewed by remember(target?.id) { mutableStateOf(target?.lastReviewed) }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingDoc = null },
            title = { Text(if (target == null) "Add Document" else "Edit Document") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Document Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(com.example.data.model.ReadyChoices.current.values("document_category")) { c ->
                            FilterChip(selected = category.equals(c, true), onClick = { category = c }, label = { Text(c) })
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("critical", "high", "normal", "low")) { p ->
                            FilterChip(selected = priority.equals(p, true), onClick = { priority = p }, label = { Text(p.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    OutlinedTextField(value = why, onValueChange = { why = it }, label = { Text("Why you need it") }, modifier = Modifier.fillMaxWidth())
                    Text("Checks that apply", style = MaterialTheme.typography.labelLarge)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ReadyDocument.CHECKS) { check ->
                            FilterChip(
                                selected = check !in notNeeded,
                                onClick = { notNeeded = if (check in notNeeded) notNeeded - check else notNeeded + check },
                                label = { Text(ReadyDocument.CHECK_LABELS.getValue(check)) }
                            )
                        }
                    }
                    Text(
                        "Turn off what you will not do for this document. Checks that are off do not count against your score.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if ("printed" !in notNeeded) {
                        OutlinedTextField(value = copies, onValueChange = { copies = it.filter { c -> c.isDigit() } }, label = { Text("Printed copies") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth())
                    }
                    OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Storage Location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(lastReviewed?.let { "Reviewed $it" } ?: "Never reviewed", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        TextButton(onClick = { lastReviewed = ReadyDateUtil.todayIso() }) { Text("Reviewed today") }
                    }
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        val extras = DocumentExtras(why, copies.toIntOrNull() ?: 0, notNeeded, lastReviewed)
                        if (target == null) {
                            onCreateDocument(name, category, priority, location, notes, extras)
                        } else {
                            onUpdateDocument(target.id, name, category, priority, location, notes, extras)
                        }
                        showAdd = false
                        editingDoc = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingDoc = null }) { Text("Cancel") } }
        )
    }

    // Cash Stash Add / Edit Dialog
    if ((showAdd && tab == 1) || editingCash != null) {
        val target = editingCash
        var location by remember(target?.id) { mutableStateOf(target?.location ?: "") }
        var amount by remember(target?.id) { mutableStateOf(target?.amount?.toString() ?: "200") }
        var currency by remember(target?.id) { mutableStateOf(target?.currency?.ifBlank { householdCurrency } ?: householdCurrency) }
        var denominations by remember(target?.id) { mutableStateOf(target?.denominations ?: "") }
        var notes by remember(target?.id) { mutableStateOf(target?.notes ?: "") }
        AlertDialog(
            onDismissRequest = { showAdd = false; editingCash = null },
            title = { Text(if (target == null) "Add Cash Stash" else "Edit Cash Stash") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(value = location, onValueChange = { location = it }, label = { Text("Location *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = amount,
                            onValueChange = { amount = com.example.ui.components.decimalInput(it) },
                            label = { Text("Amount *") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1.3f)
                        )
                        OutlinedTextField(
                            value = currency,
                            onValueChange = { currency = it.uppercase() },
                            label = { Text("Currency") },
                            singleLine = true,
                            modifier = Modifier.weight(0.7f)
                        )
                    }
                    if (currency.isNotBlank() && currency != householdCurrency) {
                        Text(
                            "Only cash in $householdCurrency, your household's currency, counts toward the goal.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedTextField(value = denominations, onValueChange = { denominations = it }, label = { Text("Denominations (small bills)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (location.isNotBlank()) {
                        if (target == null) {
                            onCreateCash(location, amount.toDoubleOrNull() ?: 0.0, currency, denominations, notes)
                        } else {
                            onUpdateCash(target.id, location, amount.toDoubleOrNull() ?: 0.0, currency, denominations, notes)
                        }
                        showAdd = false
                        editingCash = null
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false; editingCash = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ModuleTopBar(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
        }
        Text(text = title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground)
    }
}


@Composable
private fun RadioPresetPickerDialog(onDismiss: () -> Unit, onAdd: (List<com.example.data.local.RadioPreset>) -> Unit) {
    val all = com.example.data.local.RadioPreset.ALL
    val groups = com.example.data.local.RadioPreset.GROUPS
    var group by remember { mutableStateOf(groups.first()) }
    var selected by remember { mutableStateOf(setOf<Int>()) }
    val list = all.withIndex().filter { it.value.group == group }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add standard channels") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(groups) { g -> FilterChip(selected = g == group, onClick = { group = g }, label = { Text(g) }) }
                }
                TextButton(onClick = { selected = selected + list.map { it.index } }) { Text("Select all $group") }
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    items(list, key = { it.index }) { (i, c) ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selected = if (i in selected) selected - i else selected + i }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = i in selected, onCheckedChange = { selected = if (it) selected + i else selected - i })
                            Column(Modifier.weight(1f)) {
                                Text("${c.group} ${c.channel}", style = MaterialTheme.typography.titleSmall)
                                if (c.note.isNotBlank()) Text(c.note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(String.format(Locale.US, "%.4f", c.mhz), fontFamily = JetBrainsMonoFontFamily, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text(
                    "US frequencies and rules. FRS needs no license; GMRS needs an FCC license that covers your family; amateur frequencies need a ham license; NOAA weather is receive only. Other countries differ.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            Button(enabled = selected.isNotEmpty(), onClick = { onAdd(selected.sorted().map { all[it] }) }) { Text("Add ${selected.size}") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun ContactExportDialog(contacts: List<ReadyContact>, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val formats = com.example.data.local.ReadyContactExport.FORMATS
    var format by remember { mutableStateOf(formats.first()) }
    var iceOnly by remember { mutableStateOf(false) }
    val rows = if (iceOnly) contacts.filter { it.isIce } else contacts
    fun content() = com.example.data.local.ReadyContactExport.build(format, rows)
    val saveLauncher = rememberFilePicker(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        if (uri != null) {
            runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(content().toByteArray(Charsets.UTF_8)) } }
            onDismiss()
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export contacts") },
        text = {
            Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                formats.forEach { f ->
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { format = f }.padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = f == format, onClick = { format = f })
                        Text(f.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
                    Switch(checked = iceOnly, onCheckedChange = { iceOnly = it })
                    Spacer(Modifier.width(8.dp))
                    Text("Only ICE contacts", style = MaterialTheme.typography.bodyMedium)
                }
                Text(
                    "${rows.size} contact${if (rows.size == 1) "" else "s"} will be exported.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        },
        confirmButton = {
            Button(enabled = rows.isNotEmpty(), onClick = {
                saveLauncher.launch(com.example.data.local.ReadyContactExport.fileName(format, ReadyDateUtil.todayIso()))
            }) { Text("Save file") }
        },
        dismissButton = {
            Row {
                TextButton(enabled = rows.isNotEmpty(), onClick = {
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, "Ready contacts")
                        putExtra(Intent.EXTRA_TEXT, content())
                    }
                    runCatching { context.startActivity(Intent.createChooser(send, "Share contacts")) }
                }) { Text("Share") }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
