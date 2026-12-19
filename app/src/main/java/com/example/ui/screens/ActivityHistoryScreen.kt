package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.model.MutationOp
import com.example.data.model.RecordHistoryEntity
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun ActivityHistoryScreen(
    history: List<RecordHistoryEntity>,
    onBack: () -> Unit,
    onRevert: (Long) -> Unit,
    onClearHistory: () -> Unit,
    modifier: Modifier = Modifier
) {
    var confirmClear by remember { mutableStateOf(false) }
    val fmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.US) }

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
                    IconButton(onClick = onBack, modifier = Modifier.testTag("history_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                    Text(
                        text = "Activity & Undo History",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    if (history.isNotEmpty()) {
                        IconButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.testTag("history_clear_btn")
                        ) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = "Clear history")
                        }
                    }
                }
            }
        }
    ) { inner ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(inner),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (history.isEmpty()) {
                    item {
                        FieldEmptyState(
                            icon = Icons.Filled.History,
                            title = "No recent changes yet",
                            subtitle = "Edits, additions, and deletions across Ready are recorded here so you can undo any change in one tap."
                        )
                    }
                } else {
                    items(history, key = { it.id }) { entry ->
                        val (icon, tone, opLabel) = when (entry.op) {
                            MutationOp.CREATE -> Triple(Icons.Filled.AddCircleOutline, ReadyTone.GREEN, "ADDED")
                            MutationOp.DELETE -> Triple(Icons.Filled.RemoveCircleOutline, ReadyTone.RED, "DELETED")
                            else -> Triple(Icons.Filled.Edit, ReadyTone.YELLOW, "EDITED")
                        }
                        val colLabel = entry.collection.replace('_', ' ').replaceFirstChar { it.uppercase() }
                        ReadyCard(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("history_card_${entry.id}")
                        ) {
                            Row(
                                modifier = Modifier.padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                ReadyIconTile(icon, if (entry.reverted) ReadyTone.NEUTRAL else tone)
                                Spacer(Modifier.width(12.dp))
                                Column(
                                    modifier = Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ReadyBadge(opLabel, if (entry.reverted) ReadyTone.NEUTRAL else tone)
                                        ReadyBadge(colLabel, ReadyTone.NEUTRAL)
                                        if (entry.source != "manual") {
                                            ReadyBadge(entry.source.uppercase(), ReadyTone.BLUE)
                                        }
                                    }
                                    Text(entry.recordTitle, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = fmt.format(Date(entry.createdAtMillis)) +
                                            if (entry.reverted) " · Undone" else "",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (!entry.reverted) {
                                    OutlinedButton(
                                        onClick = { onRevert(entry.id) },
                                        modifier = Modifier.testTag("history_undo_${entry.id}")
                                    ) {
                                        Icon(Icons.AutoMirrored.Filled.Undo, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(4.dp))
                                        Text("Undo")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear activity history?") },
            text = { Text("This clears the undo log on this device. Your actual supplies, plans, and data are not affected.") },
            confirmButton = {
                Button(onClick = {
                    onClearHistory()
                    confirmClear = false
                }) { Text("Clear") }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) { Text("Cancel") }
            }
        )
    }
}
