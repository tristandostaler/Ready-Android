package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.InventoryStatus
import com.example.data.model.ReadyInventoryItem
import com.example.ui.InventoryQuickFilter
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.formatExpiryLabel
import com.example.ui.components.readyInventoryCategoryIcon
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors

@Composable
fun InventoryScreen(
    items: List<ReadyInventoryItem>,
    categories: List<String>,
    quickFilter: InventoryQuickFilter,
    onQuickFilterChange: (InventoryQuickFilter) -> Unit,
    onAdjustQuantity: (ReadyInventoryItem, Double) -> Unit,
    onSaveItem: (ReadyInventoryItem, com.example.data.repository.PhotoChange?) -> Unit,
    onDeleteItem: (Long) -> Unit,
    preselectedCategory: String? = null,
    onConsumePreselect: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedCategory by rememberSaveable { mutableStateOf("ALL") }
    var showEditorSheet by remember { mutableStateOf(false) }
    var editingItem by remember { mutableStateOf<ReadyInventoryItem?>(null) }
    var prefilledBarcode by remember { mutableStateOf("") }
    var showBarcodeScanner by remember { mutableStateOf(false) }
    var matchedScannedItem by remember { mutableStateOf<ReadyInventoryItem?>(null) }

    androidx.compose.runtime.LaunchedEffect(preselectedCategory) {
        if (!preselectedCategory.isNullOrBlank()) {
            selectedCategory = preselectedCategory
            searchQuery = ""
            onConsumePreselect()
        }
    }

    val filteredItems = remember(items, searchQuery, quickFilter, selectedCategory) {
        val query = searchQuery.trim().lowercase()
        items.filter { item ->
            val status = item.status()
            val matchesQuick = when (quickFilter) {
                InventoryQuickFilter.ALL -> true
                InventoryQuickFilter.ALERTS -> status != InventoryStatus.STOCKED
                InventoryQuickFilter.LOW_STOCK -> item.targetQty != null && item.qty < item.targetQty
                InventoryQuickFilter.EXPIRING -> status == InventoryStatus.EXPIRED || status == InventoryStatus.EXPIRING_SOON
            }
            val matchesCategory = selectedCategory == "ALL" || item.category.equals(selectedCategory, ignoreCase = true)
            val matchesSearch = query.isEmpty() ||
                item.name.lowercase().contains(query) ||
                item.location.lowercase().contains(query) ||
                item.notes.lowercase().contains(query) ||
                item.category.lowercase().contains(query) ||
                item.barcode.lowercase().contains(query)

            matchesQuick && matchesCategory && matchesSearch
        }.sortedWith(
            compareBy<ReadyInventoryItem> {
                when (it.status()) {
                    InventoryStatus.EXPIRED -> 0
                    InventoryStatus.EXPIRING_SOON -> 1
                    InventoryStatus.LOW_STOCK -> 2
                    InventoryStatus.STOCKED -> 3
                }
            }.thenBy { it.name.lowercase() }
        )
    }

    val alertCount = remember(items) {
        items.count { it.status() != InventoryStatus.STOCKED }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    editingItem = null
                    showEditorSheet = true
                },
                icon = { Icon(imageVector = Icons.Filled.Add, contentDescription = null) },
                text = { Text(stringResource(R.string.inventory_add_item)) },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("inventory_add_fab")
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding()),
            contentAlignment = Alignment.TopCenter
        ) {
            // Header, search and filters are list items so they scroll away with the supplies
            // instead of pinning a third of the screen.
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item(key = "inventory_header", contentType = "header") {
                    Column {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.inventory_title),
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onBackground
                                )
                                Text(
                                    text = "${items.size} tracked items • $alertCount requiring attention",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            OutlinedButton(
                                onClick = { showBarcodeScanner = true },
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                modifier = Modifier.testTag("inventory_scan_barcode_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.QrCodeScanner,
                                    contentDescription = "Scan barcode",
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Scan")
                            }
                        }

                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp)
                                .testTag("inventory_search_input"),
                            placeholder = {
                                Text(
                                    text = stringResource(R.string.inventory_search_placeholder),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            },
                            trailingIcon = {
                                if (searchQuery.isNotEmpty()) {
                                    IconButton(
                                        onClick = { searchQuery = "" },
                                        modifier = Modifier.testTag("inventory_clear_search_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Filled.Close,
                                            contentDescription = stringResource(R.string.cd_clear_search)
                                        )
                                    }
                                }
                            },
                            singleLine = true,
                            shape = MaterialTheme.shapes.medium,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                                focusedBorderColor = MaterialTheme.colorScheme.primary,
                                unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant
                            )
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(InventoryQuickFilter.entries) { filter ->
                                val label = if (filter == InventoryQuickFilter.ALERTS && alertCount > 0) {
                                    "${filter.label} ($alertCount)"
                                } else {
                                    filter.label
                                }
                                FilterChip(
                                    selected = quickFilter == filter,
                                    onClick = { onQuickFilterChange(filter) },
                                    label = { Text(label) },
                                    modifier = Modifier.testTag("inventory_quick_filter_${filter.name.lowercase()}"),
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                )
                            }
                        }

                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            item {
                                FilterChip(
                                    selected = selectedCategory == "ALL",
                                    onClick = { selectedCategory = "ALL" },
                                    label = { Text("All Categories") },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                )
                            }
                            items(categories) { category ->
                                FilterChip(
                                    selected = selectedCategory.equals(category, ignoreCase = true),
                                    onClick = { selectedCategory = category },
                                    label = { Text(category) },
                                    colors = FilterChipDefaults.filterChipColors(
                                        selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                                        selectedLabelColor = MaterialTheme.colorScheme.onSecondaryContainer
                                    )
                                )
                            }
                        }
                    }
                }
                if (filteredItems.isEmpty()) {
                    item(key = "inventory_empty", contentType = "empty") {
                        Box(modifier = Modifier.padding(16.dp)) {
                            FieldEmptyState(
                                icon = Icons.Filled.Inventory2,
                                title = stringResource(R.string.inventory_empty_title),
                                subtitle = stringResource(R.string.inventory_empty_subtitle),
                                actionLabel = "Reset Filters",
                                actionTestTag = "inventory_reset_filters_button",
                                onAction = {
                                    searchQuery = ""
                                    selectedCategory = "ALL"
                                    onQuickFilterChange(InventoryQuickFilter.ALL)
                                }
                            )
                        }
                    }
                } else {
                    items(filteredItems, key = { it.id }) { item ->
                        InventoryItemCard(
                            item = item,
                            onClick = {
                                editingItem = item
                                showEditorSheet = true
                            },
                            onDecrease = { onAdjustQuantity(item, -1.0) },
                            onIncrease = { onAdjustQuantity(item, 1.0) },
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                }
            }
        }
    }

    if (showEditorSheet) {
        InventoryEditorSheet(
            initialItem = editingItem,
            categories = categories,
            prefilledBarcode = prefilledBarcode,
            onDismiss = {
                showEditorSheet = false
                prefilledBarcode = ""
            },
            onSave = { updated, photo ->
                onSaveItem(updated, photo)
                showEditorSheet = false
                prefilledBarcode = ""
            },
            onDelete = { id ->
                onDeleteItem(id)
                showEditorSheet = false
                prefilledBarcode = ""
            }
        )
    }

    if (showBarcodeScanner) {
        BarcodeScannerDialog(
            onDismiss = { showBarcodeScanner = false },
            onBarcodeScanned = { scannedCode ->
                showBarcodeScanner = false
                val normalized = scannedCode.trim().trimStart('0')
                val match = items.firstOrNull { item ->
                    val b = item.barcode.trim()
                    b.isNotEmpty() && (b.equals(scannedCode.trim(), true) || b.trimStart('0').equals(normalized, true))
                }
                if (match != null) {
                    matchedScannedItem = match
                } else {
                    editingItem = null
                    prefilledBarcode = scannedCode.trim()
                    showEditorSheet = true
                }
            }
        )
    }

    matchedScannedItem?.let { found ->
        AlertDialog(
            onDismissRequest = { matchedScannedItem = null },
            title = { Text("Supply Found") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(found.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        text = "Current stock: ${found.formattedQty()} ${found.unit} · ${found.category}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        text = "Barcode: ${found.barcode}",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = JetBrainsMonoFontFamily,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            onAdjustQuantity(found, 5.0)
                            matchedScannedItem = null
                        }
                    ) { Text("+5") }
                    Button(
                        onClick = {
                            onAdjustQuantity(found, 1.0)
                            matchedScannedItem = null
                        },
                        modifier = Modifier.testTag("barcode_match_add_one")
                    ) { Text("+1 ${found.unit}") }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        editingItem = found
                        prefilledBarcode = ""
                        matchedScannedItem = null
                        showEditorSheet = true
                    }
                ) { Text("Edit Details") }
            }
        )
    }
}

@Composable
private fun InventoryItemCard(
    item: ReadyInventoryItem,
    onClick: () -> Unit,
    onDecrease: () -> Unit,
    onIncrease: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val status = item.status()
    val daysLeft = item.daysUntilExpiration()

    val (statusFg, statusBg) = when (status) {
        InventoryStatus.EXPIRED -> statusColors.critical to statusColors.criticalContainer
        InventoryStatus.EXPIRING_SOON -> statusColors.warning to statusColors.warningContainer
        InventoryStatus.LOW_STOCK -> MaterialTheme.colorScheme.primary to MaterialTheme.colorScheme.primaryContainer
        InventoryStatus.STOCKED -> statusColors.ready to statusColors.readyContainer
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .testTag("inventory_card_${item.id}"),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = 1.dp,
            color = if (status == InventoryStatus.EXPIRED) {
                statusColors.critical.copy(alpha = 0.55f)
            } else {
                MaterialTheme.colorScheme.outlineVariant
            }
        )
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    com.example.ui.components.RecordPhoto(item.photoId, "Photo of ${item.name}", Modifier.fillMaxSize()) {
                        Icon(
                            imageVector = readyInventoryCategoryIcon(item.category),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = item.category,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        if (item.location.isNotBlank()) {
                            Icon(
                                imageVector = Icons.Filled.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = item.location,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusPillBadge(text = status.label, contentColor = statusFg, containerColor = statusBg)
                    if (item.isDirty) {
                        StatusPillBadge(
                            text = "QUEUED",
                            contentColor = statusColors.warning,
                            containerColor = statusColors.warningContainer
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Schedule,
                            contentDescription = null,
                            tint = if (status == InventoryStatus.EXPIRED || status == InventoryStatus.EXPIRING_SOON) {
                                statusFg
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = formatExpiryLabel(daysLeft),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (status == InventoryStatus.EXPIRED || status == InventoryStatus.EXPIRING_SOON) {
                                statusFg
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }

                    LinearProgressIndicator(
                        progress = { item.stockFraction() },
                        modifier = Modifier
                            .fillMaxWidth(0.92f)
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = if (item.targetQty != null && item.qty < item.targetQty) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            statusColors.ready
                        },
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        strokeCap = StrokeCap.Round
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    IconButton(
                        onClick = onDecrease,
                        enabled = item.qty > 0.0,
                        modifier = Modifier.testTag("inventory_dec_${item.id}")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Remove,
                                contentDescription = stringResource(R.string.inventory_decrease_qty),
                                tint = if (item.qty > 0.0) MaterialTheme.colorScheme.onSurface else Color.Gray,
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(18.dp)
                            )
                        }
                    }

                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val qtyDisplay = item.formattedTarget()?.let { "${item.formattedQty()}/$it" }
                            ?: item.formattedQty()
                        Text(
                            text = qtyDisplay,
                            fontFamily = JetBrainsMonoFontFamily,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = item.unit,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    IconButton(
                        onClick = onIncrease,
                        modifier = Modifier.testTag("inventory_inc_${item.id}")
                    ) {
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Add,
                                contentDescription = stringResource(R.string.inventory_increase_qty),
                                tint = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier
                                    .padding(6.dp)
                                    .size(18.dp)
                            )
                        }
                    }
                }
            }

            if (item.notes.isNotBlank()) {
                Text(
                    text = item.notes,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
