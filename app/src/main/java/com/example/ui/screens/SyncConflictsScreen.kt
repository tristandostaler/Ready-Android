package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.MergeType
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AiConflictMergeProposal
import com.example.data.model.SyncConflictEntity
import com.example.data.repository.ReadySyncConflictHelper
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import org.json.JSONObject

private enum class FieldMergeChoice { HUB, LOCAL, CUSTOM }

@Composable
fun SyncConflictsScreen(
    conflicts: List<SyncConflictEntity>,
    onBack: () -> Unit,
    onResolveUseHub: (Long) -> Unit,
    onResolveUseLocal: (Long) -> Unit,
    onResolveManualMerge: (conflictId: Long, mergedJson: String, deleteRecord: Boolean) -> Unit,
    onRequestAiMerge: (conflictId: Long, instruction: String, onResult: (Result<AiConflictMergeProposal>) -> Unit) -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColors = LocalFieldsteadStatusColors.current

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
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.testTag("conflicts_back_button")
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Sync Conflicts",
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = if (conflicts.isEmpty()) "Everything matches your Ready Hub"
                            else "${conflicts.size} conflict(s) need merge resolution",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (conflicts.isEmpty()) statusColors.ready else statusColors.critical
                        )
                    }
                    ReadyBadge(
                        text = "${conflicts.size}",
                        tone = if (conflicts.isEmpty()) ReadyTone.GREEN else ReadyTone.RED,
                        icon = if (conflicts.isEmpty()) Icons.Filled.CheckCircle else Icons.Filled.MergeType
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                if (conflicts.isEmpty()) {
                    item(key = "no_conflicts") {
                        ReadyCard(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(20.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.CheckCircle, ReadyTone.GREEN, size = 48.dp)
                                Text(
                                    text = "No Sync Conflicts",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Your local offline queue and Ready Hub are cleanly in sync. When offline edits collide with changes made on your Hub, they will appear here for Git-style manual or AI-assisted merging.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                } else {
                    item(key = "conflicts_explainer") {
                        ReadyCard(
                            elevatedSurface = true,
                            borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.MergeType, ReadyTone.RED)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "Hub is Source of Truth — Resolve Diverged Edits",
                                        style = MaterialTheme.typography.titleSmall
                                    )
                                    Text(
                                        text = "Pick Hub (Theirs), Keep Local (Ours), pick field-by-field like Git, or tell Ready AI how to merge them.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }

                    items(conflicts, key = { it.id }) { conflict ->
                        SyncConflictCard(
                            conflict = conflict,
                            onUseHub = { onResolveUseHub(conflict.id) },
                            onUseLocal = { onResolveUseLocal(conflict.id) },
                            onApplyManualMerge = { mergedJson, deleteRecord ->
                                onResolveManualMerge(conflict.id, mergedJson, deleteRecord)
                            },
                            onRequestAiMerge = { instruction, cb ->
                                onRequestAiMerge(conflict.id, instruction, cb)
                            }
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SyncConflictCard(
    conflict: SyncConflictEntity,
    onUseHub: () -> Unit,
    onUseLocal: () -> Unit,
    onApplyManualMerge: (mergedJson: String, deleteRecord: Boolean) -> Unit,
    onRequestAiMerge: (String, (Result<AiConflictMergeProposal>) -> Unit) -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val hubObj = remember(conflict.hubJson) {
        runCatching { JSONObject(conflict.hubJson) }.getOrNull() ?: JSONObject()
    }
    val localObj = remember(conflict.localJson) {
        runCatching { JSONObject(conflict.localJson) }.getOrNull() ?: JSONObject()
    }
    val baseObj = remember(conflict.baseJson) {
        runCatching { JSONObject(conflict.baseJson) }.getOrNull()
    }
    val diffFields = remember(conflict.diffFieldsJson, conflict.hubJson, conflict.localJson) {
        conflict.diffFields().ifEmpty {
            ReadySyncConflictHelper.computeDiffFields(hubObj, localObj)
        }
    }

    var expanded by remember(conflict.id) { mutableStateOf(true) }
    val fieldChoices = remember(conflict.id) {
        mutableStateMapOf<String, FieldMergeChoice>().apply {
            diffFields.forEach { put(it, FieldMergeChoice.HUB) }
        }
    }
    val customValues = remember(conflict.id) {
        mutableStateMapOf<String, String>()
    }

    var aiInstruction by remember(conflict.id) { mutableStateOf("") }
    var aiLoading by remember(conflict.id) { mutableStateOf(false) }
    var aiError by remember(conflict.id) { mutableStateOf<String?>(null) }
    var aiProposal by remember(conflict.id) { mutableStateOf<AiConflictMergeProposal?>(null) }

    fun buildManualMergedJson(): String {
        val base = if (!conflict.hubDeleted()) JSONObject(hubObj.toString()) else JSONObject(localObj.toString())
        diffFields.forEach { key ->
            when (fieldChoices[key] ?: FieldMergeChoice.HUB) {
                FieldMergeChoice.HUB -> {
                    if (hubObj.has(key)) base.put(key, hubObj.get(key)) else base.remove(key)
                }
                FieldMergeChoice.LOCAL -> {
                    if (localObj.has(key)) base.put(key, localObj.get(key)) else base.remove(key)
                }
                FieldMergeChoice.CUSTOM -> {
                    val raw = customValues[key].orEmpty().trim()
                    // Text stays text: a phone number or a postcode is not a figure.
                    val sides = listOf(localObj, hubObj).map { if (it.isNull(key)) null else it.opt(key) }
                    val known = sides.firstOrNull { it != null }
                    val parsed: Any = when {
                        raw.isEmpty() -> if (known is String && sides.none { it == null }) "" else JSONObject.NULL
                        known is String -> raw
                        known is org.json.JSONArray -> runCatching { org.json.JSONArray(raw) }.getOrNull() ?: raw
                        known is JSONObject -> runCatching { JSONObject(raw) }.getOrNull() ?: raw
                        raw.equals("true", true) -> true
                        raw.equals("false", true) -> false
                        raw.toLongOrNull() != null -> raw.toLong()
                        raw.toDoubleOrNull() != null -> raw.toDouble()
                        else -> raw
                    }
                    base.put(key, parsed)
                }
            }
        }
        return base.toString()
    }

    val conflictKindLabel = when {
        conflict.localDeleted() && !conflict.hubDeleted() -> "Local deleted vs Hub modified"
        !conflict.localDeleted() && conflict.hubDeleted() -> "Local modified vs Hub deleted"
        else -> "${diffFields.size} field(s) diverged"
    }

    ReadyCard(
        borderColor = statusColors.critical.copy(alpha = 0.45f),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("conflict_card_${conflict.id}")
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReadyBadge(text = conflict.collection, tone = ReadyTone.ACCENT)
                        ReadyBadge(text = conflictKindLabel, tone = ReadyTone.RED)
                    }
                    Spacer(modifier = Modifier.size(4.dp))
                    Text(
                        text = conflict.recordTitle.ifBlank { "${conflict.collection} #${conflict.recordId}" },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = "Toggle details",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // Field-by-field Git diff & manual picker
                    if (diffFields.isNotEmpty() && !conflict.localDeleted() && !conflict.hubDeleted()) {
                        Text(
                            text = "Field-by-field diff (pick Ours / Theirs / Custom)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        diffFields.forEach { key ->
                            val choice = fieldChoices[key] ?: FieldMergeChoice.HUB
                            val hubVal = ReadySyncConflictHelper.displayValue(hubObj.opt(key))
                            val localVal = ReadySyncConflictHelper.displayValue(localObj.opt(key))
                            val baseVal = baseObj?.let { ReadySyncConflictHelper.displayValue(it.opt(key)) }

                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Text(
                                        text = ReadySyncConflictHelper.friendlyFieldName(key),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    if (!baseVal.isNullOrBlank() && baseVal != "—") {
                                        Text(
                                            text = "Base: $baseVal",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (choice == FieldMergeChoice.HUB) statusColors.readyContainer.copy(alpha = 0.7f)
                                            else MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (choice == FieldMergeChoice.HUB) statusColors.ready else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { fieldChoices[key] = FieldMergeChoice.HUB }
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Hub (Theirs)", style = MaterialTheme.typography.labelSmall, color = statusColors.ready)
                                                Text(hubVal, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(8.dp),
                                            color = if (choice == FieldMergeChoice.LOCAL) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                                            else MaterialTheme.colorScheme.surface,
                                            border = BorderStroke(
                                                1.dp,
                                                if (choice == FieldMergeChoice.LOCAL) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                                            ),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { fieldChoices[key] = FieldMergeChoice.LOCAL }
                                        ) {
                                            Column(modifier = Modifier.padding(8.dp)) {
                                                Text("Local (Ours)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                                Text(localVal, style = MaterialTheme.typography.bodySmall)
                                            }
                                        }
                                    }

                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        FilterChip(
                                            selected = choice == FieldMergeChoice.HUB,
                                            onClick = { fieldChoices[key] = FieldMergeChoice.HUB },
                                            label = { Text("Use Hub") }
                                        )
                                        FilterChip(
                                            selected = choice == FieldMergeChoice.LOCAL,
                                            onClick = { fieldChoices[key] = FieldMergeChoice.LOCAL },
                                            label = { Text("Use Local") }
                                        )
                                        FilterChip(
                                            selected = choice == FieldMergeChoice.CUSTOM,
                                            onClick = {
                                                if (customValues[key].isNullOrBlank()) {
                                                    customValues[key] = listOf(localObj, hubObj).firstOrNull { !it.isNull(key) }?.optString(key).orEmpty()
                                                }
                                                fieldChoices[key] = FieldMergeChoice.CUSTOM
                                            },
                                            label = { Text("Custom") }
                                        )
                                    }

                                    if (choice == FieldMergeChoice.CUSTOM) {
                                        OutlinedTextField(
                                            value = customValues[key].orEmpty(),
                                            onValueChange = { customValues[key] = it },
                                            label = { Text("Merged ${ReadySyncConflictHelper.friendlyFieldName(key)}") },
                                            singleLine = false,
                                            maxLines = 3,
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                            }
                        }
                    } else {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = if (conflict.localDeleted()) {
                                        "You deleted this item offline, while Hub updated it."
                                    } else {
                                        "Hub deleted this item, while you edited it offline."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }

                    // Manual resolution buttons
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onUseHub,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("conflict_use_hub_${conflict.id}")
                        ) {
                            Icon(Icons.Filled.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Use Hub (Theirs)")
                        }
                        OutlinedButton(
                            onClick = onUseLocal,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.testTag("conflict_use_local_${conflict.id}")
                        ) {
                            Icon(Icons.Filled.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (conflict.localDeleted()) "Confirm Delete" else "Keep Local (Ours)")
                        }
                        if (!conflict.localDeleted() && !conflict.hubDeleted() && diffFields.isNotEmpty()) {
                            Button(
                                onClick = { onApplyManualMerge(buildManualMergedJson(), false) },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("conflict_apply_manual_${conflict.id}")
                            ) {
                                Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Apply Field Merge")
                            }
                        }
                    }

                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                    // AI-Assisted Merge Section
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                Icons.Filled.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = "Ask Ready AI to merge",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = aiInstruction,
                                onValueChange = { aiInstruction = it },
                                placeholder = {
                                    Text(
                                        "e.g. Keep Hub's expiry date, combine notes, sum quantities",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                },
                                maxLines = 3,
                                modifier = Modifier
                                    .weight(1f)
                                    .testTag("conflict_ai_input_${conflict.id}")
                            )
                            Button(
                                onClick = {
                                    aiLoading = true
                                    aiError = null
                                    aiProposal = null
                                    onRequestAiMerge(aiInstruction.trim()) { res ->
                                        aiLoading = false
                                        res.onSuccess { aiProposal = it }
                                            .onFailure { aiError = it.message ?: "AI merge failed" }
                                    }
                                },
                                enabled = !aiLoading,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("conflict_ai_merge_button_${conflict.id}")
                            ) {
                                if (aiLoading) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(16.dp),
                                        strokeWidth = 2.dp,
                                        color = MaterialTheme.colorScheme.onPrimary
                                    )
                                } else {
                                    Text("Merge")
                                }
                            }
                        }

                        aiError?.let { err ->
                            ReadyBadge(text = err, tone = ReadyTone.RED, icon = Icons.Filled.Warning)
                        }

                        aiProposal?.let { proposal ->
                            val previewObj = remember(proposal.mergedJson) {
                                runCatching { JSONObject(proposal.mergedJson) }.getOrNull()
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Text(
                                        text = "AI Merge Proposal",
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = proposal.explanation,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (proposal.deleteRecord) {
                                        ReadyBadge(text = "Proposed action: Delete record", tone = ReadyTone.RED)
                                    } else if (previewObj != null) {
                                        val keysToShow = diffFields.ifEmpty {
                                            previewObj.keys().asSequence().toList().take(8)
                                        }
                                        keysToShow.forEach { k ->
                                            if (previewObj.has(k)) {
                                                Text(
                                                    text = "• ${ReadySyncConflictHelper.friendlyFieldName(k)}: ${ReadySyncConflictHelper.displayValue(previewObj.opt(k))}",
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(
                                            onClick = {
                                                onApplyManualMerge(proposal.mergedJson, proposal.deleteRecord)
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary
                                            ),
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.testTag("conflict_apply_ai_${conflict.id}")
                                        ) {
                                            Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Apply AI Merge")
                                        }
                                        OutlinedButton(
                                            onClick = { aiProposal = null },
                                            shape = RoundedCornerShape(8.dp)
                                        ) {
                                            Text("Dismiss")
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
