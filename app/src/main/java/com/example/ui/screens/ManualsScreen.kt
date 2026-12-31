package com.example.ui.screens

import com.example.ui.components.rememberFilePicker
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.example.data.model.ReadyDateUtil
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.example.data.model.EQUIPMENT_COLLECTIONS
import com.example.data.model.EquipmentGroup
import com.example.data.model.ReadyEquipmentDoc
import com.example.data.model.ReadyManual
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ManualTexts
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/** One piece of equipment a manual or receipt can be linked to ("inventory:12" → "Honda EU2200i"). */
data class EquipmentOption(val collection: String, val id: Long, val label: String) {
    val key: String get() = "$collection:$id"
}

private val COLLECTION_LABELS = mapOf(
    "inventory" to "Supplies",
    "power_stations" to "Power station",
    "generators" to "Generator",
    "power_devices" to "Battery device",
    "vehicles" to "Vehicle"
)

/** Same grouping as the web (lib/equipment.ts): by linked item, else by manual, else "Not linked". */
private fun buildGroups(
    manuals: List<ReadyManual>,
    docs: List<ReadyEquipmentDoc>,
    equipment: List<EquipmentOption>
): List<EquipmentGroup> {
    val names = equipment.associate { it.key to it }
    val manualById = manuals.associateBy { it.id }
    fun manualKey(m: ReadyManual) = if (m.itemCollection != null && m.itemId != null) "${m.itemCollection}:${m.itemId}" else "manual:${m.id}"
    fun docKey(d: ReadyEquipmentDoc): String = when {
        d.itemCollection != null && d.itemId != null -> "${d.itemCollection}:${d.itemId}"
        d.manualId != null -> manualById[d.manualId]?.let { manualKey(it) } ?: "none"
        else -> "none"
    }
    val keys = (manuals.map(::manualKey) + docs.map(::docKey)).distinct()
    return keys.map { key ->
        val ms = manuals.filter { manualKey(it) == key }
        val ds = docs.filter { docKey(it) == key }
        val (title, subtitle) = when {
            key == "none" -> "Not linked to equipment" to ""
            key.startsWith("manual:") -> (ms.firstOrNull()?.let { listOf(it.brand, it.model).filter(String::isNotBlank).joinToString(" ").ifBlank { it.name } } ?: "Manual") to "Manual only"
            else -> {
                val opt = names[key]
                (opt?.label ?: "Removed item") to (COLLECTION_LABELS[key.substringBefore(':')] ?: "")
            }
        }
        EquipmentGroup(key, title, subtitle, ms, ds)
    }.sortedWith(compareBy<EquipmentGroup> { it.key == "none" }.thenBy { it.title.lowercase() })
}

private suspend fun readPicked(context: Context, uri: Uri): Triple<ByteArray, String, String>? = withContext(Dispatchers.IO) { runCatching {
    val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    } ?: "file"
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@runCatching null
    Triple(bytes, name, mime)
}.getOrNull() }

/** Snippets come back with matches wrapped in **…**. */
internal fun boldStars(text: String): AnnotatedString = buildAnnotatedString {
    val parts = text.split("**")
    parts.forEachIndexed { i, p -> if (i % 2 == 1) withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(p) } else append(p) }
}

@Composable
fun ManualsScreen(
    manuals: List<ReadyManual>,
    docs: List<ReadyEquipmentDoc>,
    equipment: List<EquipmentOption>,
    isOnline: Boolean,
    hubConnected: Boolean,
    /** Phones nearby that can give manuals this one does not have. */
    phonesNear: Boolean = false,
    currency: String,
    fileStatus: Map<Long, FieldsteadRepository.HubFileInfo>,
    openManual: suspend (ReadyManual) -> Result<File>,
    openDoc: suspend (ReadyEquipmentDoc) -> Result<File>,
    searchManuals: (String, Long?) -> Flow<FieldsteadRepository.ManualSearch>,
    /** What this phone could read of its saved files, by "manual_12" or "doc_7", and how many are still to be read. */
    phoneTexts: Map<String, ManualTexts.State>,
    reading: Int,
    savedFiles: () -> Set<String>,
    saving: FieldsteadRepository.HubFilesProgress?,
    onSaveAll: () -> Unit,
    onCancelSaveAll: () -> Unit,
    onUploadManual: (ByteArray, String) -> Unit,
    onUploadDocFile: (ByteArray, String, String, Long?, String?, Long?, Long?) -> Unit,
    onSaveManual: (Long, JSONObject) -> Unit,
    onDeleteManual: (Long) -> Unit,
    onSaveDoc: (Long?, ReadyEquipmentDoc) -> Unit,
    onDeleteDoc: (Long) -> Unit,
    onReindexManual: (Long) -> Unit,
    onRefreshStatus: () -> Unit,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<FieldsteadRepository.ManualHit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var hubDocs by remember { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var viewing by remember { mutableStateOf<Triple<String, File, Int>?>(null) }
    var detailManual by remember { mutableStateOf<ReadyManual?>(null) }
    var editingDoc by remember { mutableStateOf<ReadyEquipmentDoc?>(null) }
    // Kept while the file is chosen, also when Android closes the app behind the picker: the receipt, or the group of a new one.
    var docUploadTarget by rememberSaveable { mutableStateOf<Long?>(null) }
    var newDocFor by rememberSaveable { mutableStateOf<String?>(null) }

    LaunchedEffect(hubConnected, isOnline) { if (hubConnected && isOnline) onRefreshStatus() }

    // Asked again when the phone has read more files, or the Hub comes back.
    LaunchedEffect(query, reading == 0, hubConnected && isOnline) {
        val q = query.trim()
        problem = null
        hubDocs = false
        if (q.length < 2) { hits = emptyList(); searching = false; return@LaunchedEffect }
        searching = true
        kotlinx.coroutines.delay(300)
        searchManuals(q, null).collect { hits = it.hits; problem = it.problem; hubDocs = it.hubDocs }
        searching = false
    }

    fun open(title: String, page: Int, block: suspend () -> Result<File>) {
        scope.launch {
            block().onSuccess { viewing = Triple(title, it, page) }.onFailure { onToast(it.message ?: "Could not open the file") }
        }
    }

    val manualPicker = rememberFilePicker(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        scope.launch {
            uris.forEach { uri -> readPicked(context, uri)?.let { (bytes, name, _) -> onUploadManual(bytes, name) } ?: onToast("Could not read the file") }
        }
    }
    val docPicker = rememberFilePicker(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberFilePicker
        val target = docUploadTarget
        val group = newDocFor
        scope.launch {
            val picked = readPicked(context, uri)
            if (picked == null) onToast("Could not read the file")
            else if (target != null) {
                onUploadDocFile(picked.first, picked.second, picked.third, target, null, null, null)
            } else {
                val coll = group?.takeIf { it.contains(':') && !it.startsWith("manual:") }?.substringBefore(':')
                val itemId = group?.takeIf { coll != null }?.substringAfter(':')?.toLongOrNull()
                val manualId = group?.takeIf { it.startsWith("manual:") }?.substringAfter(':')?.toLongOrNull()
                onUploadDocFile(picked.first, picked.second, picked.third, null, coll, itemId, manualId)
            }
        }
        docUploadTarget = null
        newDocFor = null
    }

    val groups = remember(manuals, docs, equipment) { buildGroups(manuals, docs, equipment) }
    val canUseHub = hubConnected && isOnline
    val saved = remember(manuals, docs, saving, viewing, fileStatus) { savedFiles() }
    // Every file by its name on this phone, except those the Hub has lost.
    val hubFiles = remember(manuals, docs, fileStatus) {
        (manuals.mapNotNull { m -> m.fileId?.let { "manual_$it" to it } } + docs.mapNotNull { d -> d.fileId?.let { "doc_$it" to it } })
            .distinct().filter { fileStatus[it.second]?.status != "missing" }
    }
    val unsaved = hubFiles.filter { it.first !in saved }
    // Phones nearby give manuals, never receipts.
    val savable = if (canUseHub) unsaved else if (hubConnected && phonesNear) unsaved.filter { it.first.startsWith("manual_") } else emptyList()
    KeepScreenOn(saving != null)

    Scaffold(
        modifier = modifier.fillMaxSize().readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Manuals & receipts", onBack) }
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!hubConnected) {
                            Text(
                                "Manuals and receipt files live on your Ready Hub. Connect to it to upload and download them. The ones saved on this phone can be read and searched offline.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else if (!isOnline) {
                            Text("Offline: the files saved on this phone can be read and searched." + if (phonesNear) " Open another manual to get it from a phone nearby." else "", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { manualPicker.launch(arrayOf("application/pdf")) }, enabled = canUseHub) {
                                Icon(Icons.Filled.UploadFile, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Upload PDF")
                            }
                            OutlinedButton(onClick = { editingDoc = ReadyEquipmentDoc.empty() }) {
                                Icon(Icons.Filled.ReceiptLong, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)); Text("Add receipt")
                            }
                        }
                        if (saving != null) {
                            Text("Saving ${saving.done + 1} of ${saving.total}: ${saving.name}", style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { saving.done.toFloat() / saving.total.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = onCancelSaveAll) { Text("Cancel") }
                        } else if (savable.isNotEmpty()) {
                            val size = savable.sumOf { fileStatus[it.second]?.size ?: 0L }
                            OutlinedButton(onClick = onSaveAll, modifier = Modifier.testTag("manuals_save_all")) {
                                Icon(Icons.Filled.Download, null, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp))
                                Text("Save all for offline (${savable.size}${if (size > 0) " · ${fileSize(size)}" else ""})")
                            }
                        } else if (hubFiles.isNotEmpty()) {
                            Text(
                                if (unsaved.isEmpty()) "All manuals and receipts are saved on this phone."
                                else "${unsaved.size} of ${hubFiles.size} files are not saved on this phone.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            leadingIcon = { Icon(Icons.Filled.Search, null) },
                            placeholder = { Text("Search inside manuals and receipts…") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().testTag("manuals_query")
                        )
                        if (reading > 0) Text("Making $reading saved file${if (reading == 1) "" else "s"} searchable…", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (query.trim().length >= 2) {
                    if (searching) item(key = "searching") { Text("Searching…", style = MaterialTheme.typography.bodySmall) }
                    else if (hits.isEmpty()) item(key = "nohits") { Text("No matches.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    // What the search could not look into.
                    val unseenManuals = if (canUseHub && problem == null) 0 else manuals.count { it.fileId != null && "manual_${it.fileId}" !in saved }
                    val unseenDocs = if (hubDocs) 0 else docs.count { it.fileId != null && "doc_${it.fileId}" !in saved }
                    if (!searching && unseenManuals + unseenDocs > 0) item(key = "unseen") {
                        val what = listOfNotNull(
                            if (unseenManuals > 0) "$unseenManuals manual${if (unseenManuals == 1) "" else "s"}" else null,
                            if (unseenDocs > 0) "$unseenDocs receipt${if (unseenDocs == 1) "" else "s"} or warrant${if (unseenDocs == 1) "y" else "ies"}" else null
                        ).joinToString(" and ")
                        Text("Not searched, because not saved on this phone: $what." + (problem?.let { " The Hub did not answer: $it" } ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    items(hits, key = { "hit_${it.manualId}_${it.docId}_${it.page}" }) { hit ->
                        ReadyCard(
                            onClick = {
                                val d = hit.docId?.let { id -> docs.firstOrNull { it.id == id } }
                                if (d != null) { if (hit.page > 0) open(d.name, hit.page) { openDoc(d) } else editingDoc = d }
                                else if (hit.docId == null) manuals.firstOrNull { it.id == hit.manualId }?.let { m -> open(m.name, hit.page) { openManual(m) } }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text((if (hit.docId != null) "🧾 " else "") + hit.manualName + if (hit.page > 0) " · page ${hit.page}" else "", style = MaterialTheme.typography.titleSmall)
                                Text(boldStars(hit.snippet), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
                if (groups.isEmpty()) {
                    item(key = "empty") {
                        Text(
                            "No manuals or receipts yet. Upload a PDF manual, or add a receipt or warranty for your generator, power station or other gear.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                items(groups, key = { it.key }) { g ->
                    val open = g.key in expanded
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth().clickable { expanded = if (open) expanded - g.key else expanded + g.key }
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(g.title, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        listOf(g.subtitle, "${g.manuals.size} manual${if (g.manuals.size == 1) "" else "s"}", "${g.docs.size} receipt/warranty")
                                            .filter { it.isNotBlank() }.joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                g.bestWarranty?.let { d -> WarrantyBadge(d) }
                                Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                            }
                            if (open) {
                                g.manuals.forEach { m ->
                                    HorizontalDivider()
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { detailManual = m }) {
                                        Icon(Icons.Filled.MenuBook, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(m.name, style = MaterialTheme.typography.bodyMedium)
                                            val st = manualStatus(m, fileStatus, phoneTexts)
                                            Text(
                                                listOfNotNull(
                                                    if (m.fileId == null) "No PDF" else if ("manual_${m.fileId}" in saved) "Saved offline" else "On the Hub",
                                                    when (st) { "indexing", "pending" -> "Hub is reading it"; "no_text" -> "Scan (not searchable)"; "locked" -> "Has a password (not searchable)"; "error" -> "Couldn't read"; "missing" -> "File missing"; else -> null }
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (m.fileId != null) TextButton(onClick = { open(m.name, 1) { openManual(m) } }) { Text("Open") }
                                    }
                                }
                                g.docs.forEach { d ->
                                    HorizontalDivider()
                                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { editingDoc = d }) {
                                        Icon(Icons.Filled.ReceiptLong, null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(d.name, style = MaterialTheme.typography.bodyMedium)
                                            Text(
                                                listOfNotNull(
                                                    d.kind, d.purchaseDate, d.store.ifBlank { null },
                                                    d.price?.let { String.format(java.util.Locale.US, "%.2f %s", it, currency) },
                                                    d.warrantyLabel(),
                                                    if ("doc_${d.fileId}" in saved) "Saved offline" else null
                                                ).joinToString(" · "),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        if (d.fileId != null) TextButton(onClick = { open(d.name, 1) { openDoc(d) } }) { Text("Open") }
                                    }
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    TextButton(onClick = {
                                        val base = ReadyEquipmentDoc.empty()
                                        val coll = g.key.takeIf { it.contains(':') && !it.startsWith("manual:") }?.substringBefore(':')
                                        editingDoc = base.copy(
                                            itemCollection = coll,
                                            itemId = if (coll != null) g.key.substringAfter(':').toLongOrNull() else null,
                                            manualId = if (g.key.startsWith("manual:")) g.key.substringAfter(':').toLongOrNull() else null
                                        )
                                    }) { Text("+ Receipt / warranty") }
                                    if (canUseHub && g.key != "none") {
                                        TextButton(onClick = { newDocFor = g.key; docUploadTarget = null; docPicker.launch(arrayOf("application/pdf", "image/*", "message/rfc822", "text/*")) }) { Text("Upload file") }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    viewing?.let { (title, file, page) ->
        HubFileViewerDialog(title = title, file = file, initialPage = page, onDismiss = { viewing = null })
    }

    detailManual?.let { m ->
        ManualDetailDialog(
            manual = manuals.firstOrNull { it.id == m.id } ?: m,
            docs = docs.filter { it.manualId == m.id || (m.itemCollection != null && it.itemCollection == m.itemCollection && it.itemId == m.itemId) },
            equipment = equipment,
            canUseHub = canUseHub,
            searchable = phoneTexts["manual_${m.fileId}"]?.status == "ready",
            status = manualStatus(m, fileStatus, phoneTexts),
            searchManuals = searchManuals,
            onOpenPage = { page -> open(m.name, page) { openManual(m) } },
            onSave = { fields -> onSaveManual(m.id, fields) },
            onDelete = { onDeleteManual(m.id); detailManual = null },
            onReindex = { onReindexManual(m.id) },
            onDismiss = { detailManual = null }
        )
    }

    editingDoc?.let { d ->
        EquipmentDocDialog(
            doc = d,
            equipment = equipment,
            manuals = manuals,
            canUseHub = canUseHub,
            onSave = { updated -> onSaveDoc(d.id.takeIf { it != 0L }, updated); editingDoc = null },
            onDelete = if (d.id != 0L) ({ onDeleteDoc(d.id); editingDoc = null }) else null,
            onAttachFile = if (d.id > 0 && canUseHub) ({
                docUploadTarget = d.id; newDocFor = null
                docPicker.launch(arrayOf("application/pdf", "image/*", "message/rfc822", "text/*"))
            }) else null,
            onDismiss = { editingDoc = null }
        )
    }
}

/** What to say about a manual's text: this phone's own reading comes first, then the Hub's. */
private fun manualStatus(m: ReadyManual, hub: Map<Long, FieldsteadRepository.HubFileInfo>, phone: Map<String, ManualTexts.State>): String? {
    val id = m.fileId ?: return null
    val there = hub[id]?.status
    return when (phone["manual_$id"]?.status) {
        "ready" -> there.takeIf { it == "missing" }
        "scan" -> there ?: "no_text"
        "locked" -> there ?: "locked"
        else -> there
    }
}

@Composable
private fun WarrantyBadge(d: ReadyEquipmentDoc) {
    val days = d.warrantyDaysLeft() ?: return
    ReadyBadge(
        text = if (days < 0) "Warranty ended" else if (days <= 30) "Ends in $days d" else "Under warranty",
        tone = if (days < 0) ReadyTone.NEUTRAL else if (days <= 30) ReadyTone.YELLOW else ReadyTone.GREEN
    )
}

@Composable
private fun EquipmentPicker(
    equipment: List<EquipmentOption>,
    selected: Pair<String?, Long?>,
    onSelect: (String?, Long?) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val label = equipment.firstOrNull { it.collection == selected.first && it.id == selected.second }
        ?.let { "${COLLECTION_LABELS[it.collection]}: ${it.label}" } ?: "Not linked to equipment"
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text("Not linked") }, onClick = { onSelect(null, null); open = false })
            EQUIPMENT_COLLECTIONS.forEach { coll ->
                equipment.filter { it.collection == coll }.forEach { opt ->
                    DropdownMenuItem(
                        text = { Text("${COLLECTION_LABELS[coll]}: ${opt.label}") },
                        onClick = { onSelect(opt.collection, opt.id); open = false }
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualDetailDialog(
    manual: ReadyManual,
    docs: List<ReadyEquipmentDoc>,
    equipment: List<EquipmentOption>,
    canUseHub: Boolean,
    /** Its text is on this phone. */
    searchable: Boolean,
    status: String?,
    searchManuals: (String, Long?) -> Flow<FieldsteadRepository.ManualSearch>,
    onOpenPage: (Int) -> Unit,
    onSave: (JSONObject) -> Unit,
    onDelete: () -> Unit,
    onReindex: () -> Unit,
    onDismiss: () -> Unit
) {
    var editing by remember(manual.id) { mutableStateOf(false) }
    var name by remember(manual.id) { mutableStateOf(manual.name) }
    var brand by remember(manual.id) { mutableStateOf(manual.brand) }
    var model by remember(manual.id) { mutableStateOf(manual.model) }
    var sourceUrl by remember(manual.id) { mutableStateOf(manual.sourceUrl) }
    var summary by remember(manual.id) { mutableStateOf(manual.summary) }
    var notes by remember(manual.id) { mutableStateOf(manual.notes) }
    var link by remember(manual.id) { mutableStateOf(manual.itemCollection to manual.itemId) }
    var q by remember(manual.id) { mutableStateOf("") }
    var hits by remember(manual.id) { mutableStateOf<List<FieldsteadRepository.ManualHit>>(emptyList()) }
    var confirmDelete by remember { mutableStateOf(false) }

    LaunchedEffect(q) {
        if (q.trim().length < 2) { hits = emptyList(); return@LaunchedEffect }
        kotlinx.coroutines.delay(300)
        searchManuals(q.trim(), manual.id).collect { hits = it.hits }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(manual.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (editing) {
                    OutlinedTextField(name, { name = it }, label = { Text("Name") }, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(brand, { brand = it }, label = { Text("Brand") }, modifier = Modifier.weight(1f))
                        OutlinedTextField(model, { model = it }, label = { Text("Model") }, modifier = Modifier.weight(1f))
                    }
                    EquipmentPicker(equipment, link) { c, i -> link = c to i }
                    OutlinedTextField(sourceUrl, { sourceUrl = it }, label = { Text("Source link") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(summary, { summary = it }, label = { Text("Summary (Markdown)") }, minLines = 3, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                } else {
                    val meta = listOf(manual.brand, manual.model).filter { it.isNotBlank() }.joinToString(" ")
                    if (meta.isNotBlank()) Text(meta, style = MaterialTheme.typography.bodyMedium)
                    when (status) {
                        "indexing", "pending" -> Text("The Hub is still reading this manual.", style = MaterialTheme.typography.bodySmall)
                        "no_text" -> Text("This PDF is a scan: it can be read but not searched.", style = MaterialTheme.typography.bodySmall)
                        "locked" -> Text("This PDF has a password: its text can't be searched.", style = MaterialTheme.typography.bodySmall)
                        "error" -> Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("The Hub couldn't read this PDF.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            if (canUseHub) TextButton(onClick = onReindex) { Text("Try again") }
                        }
                        "missing" -> Text("The PDF file is missing on the Hub.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                    if (manual.fileId != null) Button(onClick = { onOpenPage(1) }) { Text("Open PDF") }
                    if (manual.fileId != null && (canUseHub || searchable)) {
                        OutlinedTextField(q, { q = it }, label = { Text("Search this manual") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        hits.forEach { h ->
                            Text(
                                buildAnnotatedString { append("p. ${h.page}  "); append(boldStars(h.snippet)) },
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable { onOpenPage(h.page) }.padding(vertical = 4.dp)
                            )
                        }
                    }
                    if (manual.toc.isNotEmpty()) {
                        Text("Contents", style = MaterialTheme.typography.titleSmall)
                        manual.toc.forEach { e ->
                            Text(
                                "${e.title}  ·  p. ${e.page}",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.fillMaxWidth().clickable { onOpenPage(e.page) }.padding(start = ((e.level - 1) * 12).dp, top = 3.dp, bottom = 3.dp)
                            )
                        }
                    }
                    if (manual.summary.isNotBlank()) {
                        Text("Summary", style = MaterialTheme.typography.titleSmall)
                        Text(markdownLite(manual.summary), style = MaterialTheme.typography.bodySmall)
                    }
                    if (docs.isNotEmpty()) {
                        Text("Receipts & warranties", style = MaterialTheme.typography.titleSmall)
                        docs.forEach { d -> Text("${d.name}${d.warrantyLabel()?.let { " · $it" } ?: ""}", style = MaterialTheme.typography.bodySmall) }
                    }
                    if (manual.sourceUrl.isNotBlank()) Text("Source: ${manual.sourceUrl}", style = MaterialTheme.typography.bodySmall)
                    if (manual.notes.isNotBlank()) Text(manual.notes, style = MaterialTheme.typography.bodySmall)
                    if (confirmDelete) {
                        Text("Delete this manual? The PDF is removed from the Hub after a day.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Row { TextButton(onClick = onDelete) { Text("Delete") }; TextButton(onClick = { confirmDelete = false }) { Text("Keep") } }
                    }
                }
            }
        },
        confirmButton = {
            if (editing) {
                Button(onClick = {
                    onSave(JSONObject().apply {
                        put("name", name.trim().ifBlank { manual.name })
                        put("brand", brand.trim()); put("model", model.trim())
                        put("item_collection", link.first ?: JSONObject.NULL)
                        put("item_id", link.second ?: JSONObject.NULL)
                        put("source_url", sourceUrl.trim()); put("summary", summary.trim()); put("notes", notes.trim())
                    })
                    editing = false
                }) { Text("Save") }
            } else {
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        },
        dismissButton = {
            if (editing) TextButton(onClick = { editing = false }) { Text("Cancel") }
            else Row {
                TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
                TextButton(onClick = { editing = true }) { Text("Edit") }
            }
        }
    )
}

@Composable
private fun EquipmentDocDialog(
    doc: ReadyEquipmentDoc,
    equipment: List<EquipmentOption>,
    manuals: List<ReadyManual>,
    canUseHub: Boolean,
    onSave: (ReadyEquipmentDoc) -> Unit,
    onDelete: (() -> Unit)?,
    onAttachFile: (() -> Unit)?,
    onDismiss: () -> Unit
) {
    var d by remember(doc.id) { mutableStateOf(doc) }
    var priceText by remember(doc.id) { mutableStateOf(doc.price?.toString() ?: "") }
    var manualMenu by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (doc.id != 0L) "Receipt / warranty" else "Add receipt / warranty") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(d.name, { d = d.copy(name = it) }, label = { Text("Name *") }, modifier = Modifier.fillMaxWidth())
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ReadyEquipmentDoc.KINDS) { k -> FilterChip(selected = d.kind == k, onClick = { d = d.copy(kind = k) }, label = { Text(k) }) }
                }
                EquipmentPicker(equipment, d.itemCollection to d.itemId) { c, i -> d = d.copy(itemCollection = c, itemId = i) }
                if (manuals.isNotEmpty()) {
                    Box {
                        OutlinedButton(onClick = { manualMenu = true }, modifier = Modifier.fillMaxWidth()) {
                            Text(manuals.firstOrNull { it.id == d.manualId }?.let { "Manual: ${it.name}" } ?: "Link a manual (optional)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        DropdownMenu(expanded = manualMenu, onDismissRequest = { manualMenu = false }) {
                            DropdownMenuItem(text = { Text("None") }, onClick = { d = d.copy(manualId = null); manualMenu = false })
                            manuals.forEach { m -> DropdownMenuItem(text = { Text(m.name) }, onClick = { d = d.copy(manualId = m.id); manualMenu = false }) }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(d.purchaseDate ?: "", { d = d.copy(purchaseDate = it.ifBlank { null }) }, label = { Text("Bought (YYYY-MM-DD)") }, isError = ReadyDateUtil.isBadDate(d.purchaseDate), singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(priceText, { priceText = com.example.ui.components.decimalInput(it) }, label = { Text("Price") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                }
                OutlinedTextField(d.store, { d = d.copy(store = it) }, label = { Text("Store") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(d.orderNumber, { d = d.copy(orderNumber = it) }, label = { Text("Order #") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(d.serialNumber, { d = d.copy(serialNumber = it) }, label = { Text("Serial #") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(d.warrantyUntil ?: "", { d = d.copy(warrantyUntil = it.ifBlank { null }) }, label = { Text("Warranty until (YYYY-MM-DD)") }, isError = ReadyDateUtil.isBadDate(d.warrantyUntil), singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.warrantyProvider, { d = d.copy(warrantyProvider = it) }, label = { Text("Warranty provider") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.claimContact, { d = d.copy(claimContact = it) }, label = { Text("How to claim") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.coverage, { d = d.copy(coverage = it) }, label = { Text("Coverage") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.details, { d = d.copy(details = it) }, label = { Text("Details (pasted text)") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(d.notes, { d = d.copy(notes = it) }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (doc.id > 0) {
                    Text(if (doc.fileId != null) "A file is attached." else "No file attached.", style = MaterialTheme.typography.bodySmall)
                    onAttachFile?.let { TextButton(onClick = it) { Text(if (doc.fileId != null) "Replace file" else "Attach file") } }
                    if (onAttachFile == null && !canUseHub) Text("Connect to the Hub to attach a file.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = d.name.isNotBlank() && !ReadyDateUtil.isBadDate(d.purchaseDate) && !ReadyDateUtil.isBadDate(d.warrantyUntil),
                onClick = { onSave(d.copy(price = priceText.toDoubleOrNull(), purchaseDate = d.purchaseDate?.trim(), warrantyUntil = d.warrantyUntil?.trim())) }
            ) { Text("Save") }
        },
        dismissButton = {
            Row {
                onDelete?.let { TextButton(onClick = it) { Text("Delete") } }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
