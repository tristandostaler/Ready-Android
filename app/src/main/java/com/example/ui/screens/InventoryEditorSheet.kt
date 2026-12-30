package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyInventoryItem
import java.util.concurrent.TimeUnit

private val QuickUnits = listOf("pcs", "cans", "L", "gal", "kg", "lb", "pack", "pouches", "jugs", "boxes")
private val QuickLocations = listOf("Bug-Out Bag", "Pantry", "Garage", "Vehicle Kit", "IFAK", "Basement")
private val PriorityOptions = listOf("critical", "high", "normal", "low")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryEditorSheet(
    initialItem: ReadyInventoryItem?,
    categories: List<String>,
    prefilledBarcode: String = "",
    onDismiss: () -> Unit,
    onSave: (ReadyInventoryItem, com.example.data.repository.PhotoChange?) -> Unit,
    onDelete: (Long) -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    /** What the household fills in for new supplies. */
    fun default(field: String) = com.example.data.model.ReadyChoices.current.default("inventory", field)?.toString()?.takeIf { it.isNotBlank() }
    var name by remember { mutableStateOf(initialItem?.name ?: "") }
    var category by remember { mutableStateOf(initialItem?.category ?: default("category") ?: categories.firstOrNull() ?: "Food") }
    var quantityText by remember { mutableStateOf(initialItem?.let { com.example.ui.components.numberText(it.qty) } ?: "1") }
    var targetText by remember { mutableStateOf(com.example.ui.components.numberText(initialItem?.targetQty)) }
    var unit by remember { mutableStateOf(initialItem?.unit ?: default("unit") ?: "pcs") }
    var location by remember { mutableStateOf(initialItem?.location ?: default("location").orEmpty()) }
    var priority by remember { mutableStateOf(initialItem?.priority ?: default("priority") ?: "normal") }
    var caloriesText by remember { mutableStateOf(com.example.ui.components.numberText(initialItem?.caloriesPerUnit)) }
    var volumeText by remember { mutableStateOf(com.example.ui.components.numberText(initialItem?.volumeL)) }
    var expiryDate by remember { mutableStateOf(initialItem?.expiryDate) }
    var barcode by remember { mutableStateOf(initialItem?.barcode?.ifBlank { prefilledBarcode } ?: prefilledBarcode) }
    var notes by remember { mutableStateOf(initialItem?.notes ?: "") }
    var batteryType by remember { mutableStateOf(if (initialItem == null) default("battery_type") else initialItem.batteryType) }
    var purchasedDate by remember { mutableStateOf(initialItem?.purchasedDate) }
    var costText by remember { mutableStateOf(initialItem?.costPerUnit?.let { if (it % 1.0 == 0.0) it.toLong().toString() else it.toString() } ?: "") }
    var showPurchasedPicker by remember { mutableStateOf(false) }
    var photo by remember { mutableStateOf<com.example.data.repository.PhotoChange?>(null) }
    var nameError by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showInlineScanner by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(
                    if (initialItem == null) R.string.inventory_add_item
                    else R.string.inventory_edit_item
                ),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface
            )

            OutlinedTextField(
                value = name,
                onValueChange = { name = it; nameError = false },
                label = { Text("Supply Name *") },
                placeholder = { Text("e.g., Bottled Water, MRE Pouches, Gauze") },
                isError = nameError,
                supportingText = if (nameError) ({ Text("Please enter a supply name") }) else null,
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("editor_supply_name_input")
            )

            com.example.ui.components.PhotoEditor(
                photoId = initialItem?.photoId,
                change = photo,
                onChange = { photo = it }
            )

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "CATEGORY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { cat ->
                        FilterChip(
                            selected = category.equals(cat, ignoreCase = true),
                            onClick = { category = cat },
                            label = { Text(cat) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedTextField(
                    value = quantityText,
                    onValueChange = { quantityText = com.example.ui.components.decimalInput(it) },
                    label = { Text("Qty on Hand") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("editor_supply_qty_input")
                )
                OutlinedTextField(
                    value = targetText,
                    onValueChange = { targetText = com.example.ui.components.decimalInput(it) },
                    label = { Text("Target Qty") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("editor_supply_target_input")
                )
            }

            if (com.example.data.model.ReadyChoices.current.countsAs(category) == "batteries" || category.equals("Batteries", true)) {
                Text("Battery type", style = MaterialTheme.typography.labelLarge)
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(com.example.data.model.ReadyChoices.current.values("battery_type")) { bt ->
                        FilterChip(
                            selected = batteryType == bt,
                            onClick = { batteryType = if (batteryType == bt) null else bt },
                            label = { Text(bt) }
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = costText,
                    onValueChange = { costText = com.example.ui.components.decimalInput(it) },
                    label = { Text("Cost / unit") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                OutlinedButton(onClick = { showPurchasedPicker = true }, modifier = Modifier.weight(1f)) {
                    Text(purchasedDate?.let { "Bought $it" } ?: "Purchase date")
                }
                if (purchasedDate != null) {
                    IconButton(onClick = { purchasedDate = null }) {
                        Icon(Icons.Filled.Delete, contentDescription = "Clear purchase date", modifier = Modifier.size(18.dp))
                    }
                }
            }

            // Optional Ready Nutrition / Volume Specs for Food, Water, Fuel
            // By what the category counts as: the household may have renamed it.
            val counts = com.example.data.model.ReadyChoices.current.countsAs(category)
            if (counts == "food" || counts == "water" || counts == "fuel") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    if (counts == "food") {
                        OutlinedTextField(
                            value = caloriesText,
                            onValueChange = { caloriesText = com.example.ui.components.decimalInput(it) },
                            label = { Text("kcal / unit") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (counts == "water" || counts == "fuel") {
                        OutlinedTextField(
                            value = volumeText,
                            onValueChange = { volumeText = com.example.ui.components.decimalInput(it) },
                            label = { Text("Liters / unit") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = unit,
                    onValueChange = { unit = it },
                    label = { Text("Unit") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(QuickUnits) { quickUnit ->
                        FilterChip(
                            selected = unit.equals(quickUnit, ignoreCase = true),
                            onClick = { unit = quickUnit },
                            label = { Text(quickUnit) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Storage Location") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(QuickLocations) { loc ->
                        FilterChip(
                            selected = location.equals(loc, ignoreCase = true),
                            onClick = { location = loc },
                            label = { Text(loc) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "PRIORITY",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(PriorityOptions) { p ->
                        FilterChip(
                            selected = priority.equals(p, ignoreCase = true),
                            onClick = { priority = p },
                            label = { Text(p.uppercase()) }
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "EXPIRATION DATE (YYYY-MM-DD)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = expiryDate ?: "No expiration",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    OutlinedButton(
                        onClick = { showDatePicker = true },
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.testTag("editor_pick_date_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.CalendarMonth,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pick Date")
                    }
                }

                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item {
                        FilterChip(
                            selected = expiryDate == null,
                            onClick = { expiryDate = null },
                            label = { Text("No Expiry") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = false,
                            onClick = { expiryDate = ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(90)) },
                            label = { Text("+3 Mo") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = false,
                            onClick = { expiryDate = ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(180)) },
                            label = { Text("+6 Mo") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = false,
                            onClick = { expiryDate = ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(365)) },
                            label = { Text("+1 Yr") }
                        )
                    }
                    item {
                        FilterChip(
                            selected = false,
                            onClick = { expiryDate = ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + TimeUnit.DAYS.toMillis(365 * 5L)) },
                            label = { Text("+5 Yr") }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = barcode,
                onValueChange = { barcode = it.take(64) },
                label = { Text("Barcode / UPC (optional)") },
                placeholder = { Text("Scan or enter product barcode") },
                singleLine = true,
                trailingIcon = {
                    IconButton(
                        onClick = { showInlineScanner = true },
                        modifier = Modifier.testTag("editor_scan_barcode_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.QrCodeScanner,
                            contentDescription = "Scan barcode"
                        )
                    }
                },
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes (optional)") },
                minLines = 2,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp, bottom = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (initialItem != null) {
                    OutlinedButton(
                        onClick = { onDelete(initialItem.id) },
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("editor_delete_supply_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.inventory_delete),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }

                Button(
                    onClick = {
                        val trimmedName = name.trim()
                        if (trimmedName.isEmpty()) {
                            nameError = true
                            return@Button
                        }
                        onSave(
                            ReadyInventoryItem(
                                id = initialItem?.id ?: 0L,
                                name = trimmedName,
                                category = category,
                                qty = quantityText.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0,
                                unit = unit.trim().ifEmpty { "pcs" },
                                targetQty = targetText.toDoubleOrNull()?.takeIf { it > 0.0 },
                                caloriesPerUnit = caloriesText.toDoubleOrNull()?.takeIf { it > 0.0 },
                                volumeL = volumeText.toDoubleOrNull()?.takeIf { it > 0.0 },
                                location = location.trim(),
                                expiryDate = expiryDate,
                                priority = priority,
                                notes = notes.trim(),
                                isDirty = true,
                                barcode = barcode.trim(),
                                batteryType = if (com.example.data.model.ReadyChoices.current.countsAs(category) == "batteries" || category.equals("Batteries", true)) batteryType else null,
                                purchasedDate = purchasedDate,
                                costPerUnit = costText.toDoubleOrNull()?.takeIf { it >= 0.0 }
                            ),
                            photo
                        )
                    },
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("editor_save_supply_button")
                ) {
                    Text(stringResource(R.string.inventory_save))
                }
            }
        }
    }

    if (showPurchasedPicker) {
        val purchasedState = rememberDatePickerState(
            initialSelectedDateMillis = ReadyDateUtil.pickerMillis(purchasedDate ?: ReadyDateUtil.todayIso())
        )
        DatePickerDialog(
            onDismissRequest = { showPurchasedPicker = false },
            confirmButton = {
                TextButton(onClick = {
                    purchasedState.selectedDateMillis?.let { purchasedDate = ReadyDateUtil.pickerDate(it) }
                    showPurchasedPicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showPurchasedPicker = false }) { Text("Cancel") } }
        ) {
            DatePicker(state = purchasedState)
        }
    }

    if (showDatePicker) {
        val initialMillis = ReadyDateUtil.pickerMillis(expiryDate)
            ?: (System.currentTimeMillis() + TimeUnit.DAYS.toMillis(365))
        val datePickerState = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        datePickerState.selectedDateMillis?.let {
                            expiryDate = ReadyDateUtil.pickerDate(it)
                        }
                        showDatePicker = false
                    }
                ) { Text("Set Date") }
            },
            dismissButton = {
                TextButton(onClick = { showDatePicker = false }) {
                    Text(stringResource(R.string.inventory_cancel))
                }
            }
        ) {
            DatePicker(state = datePickerState)
        }
    }

    if (showInlineScanner) {
        BarcodeScannerDialog(
            onDismiss = { showInlineScanner = false },
            onBarcodeScanned = { scanned ->
                barcode = scanned
                showInlineScanner = false
            }
        )
    }
}
