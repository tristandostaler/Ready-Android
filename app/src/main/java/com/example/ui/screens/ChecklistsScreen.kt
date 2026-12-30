package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.local.KitTemplate
import com.example.data.local.ReadyTemplates
import com.example.data.local.ScenarioTemplate
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyScenarioWithSteps
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.ReadyCard
import com.example.ui.components.StatusPillBadge
import com.example.ui.components.readyListKindIcon
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalFieldsteadStatusColors

private val ListKinds = listOf("kit", "checklist", "packing", "shopping", "other")
private val ScenarioCategories get() = com.example.data.model.ReadyChoices.current.values("scenario_category")
private val ScenarioStrategies = listOf("shelter-in-place", "evacuate", "either")

@Composable
fun ChecklistsScreen(
    lists: List<ReadyListWithItems>,
    scenarios: List<ReadyScenarioWithSteps>,
    onOpenList: (Long) -> Unit,
    onCreateList: (String, String, String, String) -> Unit,
    onApplyKitTemplate: (KitTemplate) -> Unit,
    onOpenScenario: (Long) -> Unit,
    onCreateScenario: (String, String, String, Int, String, String) -> Unit,
    onApplyScenarioTemplate: (ScenarioTemplate) -> Unit,
    kitTemplates: List<KitTemplate> = ReadyTemplates.KITS,
    scenarioTemplates: List<ScenarioTemplate> = ReadyTemplates.SCENARIOS,
    initialTab: Int = 0,
    onOpenRecovery: () -> Unit = {},
    /** The stay-or-go plan, under the scenarios. */
    stayOrGo: @Composable () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var selectedTab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    var showCreateListDialog by remember { mutableStateOf(false) }
    var showCreateScenarioDialog by remember { mutableStateOf(false) }
    var showKitTemplatesDialog by remember { mutableStateOf(false) }
    var showScenarioTemplatesDialog by remember { mutableStateOf(false) }

    val totalItems = lists.sumOf { it.totalCount }
    val checkedItems = lists.sumOf { it.checkedCount }
    val overallProgress = if (totalItems == 0) 0f else checkedItems.toFloat() / totalItems.toFloat()

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (selectedTab == 0) showCreateListDialog = true
                    else showCreateScenarioDialog = true
                },
                icon = { Icon(imageVector = Icons.Filled.Add, contentDescription = null) },
                text = { Text(if (selectedTab == 0) "New List / Kit" else "New Scenario") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("checklists_new_fab")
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
            ) {
                Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(
                        text = if (selectedTab == 0) "Lists & kits" else "Scenarios",
                        style = MaterialTheme.typography.headlineSmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "${lists.size} lists/kits • ${scenarios.size} emergency scenarios",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Tab(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        text = { Text("Lists & Kits (${lists.size})") },
                        modifier = Modifier.testTag("plans_tab_lists")
                    )
                    Tab(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        text = { Text("Scenarios (${scenarios.size})") },
                        modifier = Modifier.testTag("plans_tab_scenarios")
                    )
                }

                if (selectedTab == 0) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item {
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
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "OVERALL KIT COMPLETION",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.secondary
                                        )
                                        Text(
                                            text = "${(overallProgress * 100).toInt()}%",
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 15.sp,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { overallProgress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(8.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                        color = MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round
                                    )
                                }
                            }
                        }

                        item(key = "kit_templates_banner") {
                            OutlinedButton(
                                onClick = { showKitTemplatesDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("kit_templates_button")
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Add Starter Kit from Template (${kitTemplates.size})")
                            }
                        }

                        val tonight = kitTemplates.firstOrNull { it.id == "tonight" }
                        if (tonight != null && lists.none { it.list.name.startsWith("Tonight", true) }) item(key = "tonight") {
                            Surface(
                                onClick = { onApplyKitTemplate(tonight) },
                                modifier = Modifier.fillMaxWidth().testTag("tonight_card"),
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("🌙 Start tonight", style = MaterialTheme.typography.titleMedium)
                                    Text("Eight things that cost nothing and take one evening. Tap to add them as a checklist.", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }

                        if (lists.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    icon = Icons.Filled.Checklist,
                                    title = "No lists or kits yet",
                                    subtitle = "Create a go-bag, vehicle kit, or emergency checklist.",
                                    actionLabel = "New List / Kit",
                                    onAction = { showCreateListDialog = true }
                                )
                            }
                        } else {
                            items(lists, key = { it.list.id }) { bundle ->
                                ListOverviewCard(
                                    bundle = bundle,
                                    onClick = { onOpenList(bundle.list.id) }
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        item(key = "scenario_templates_banner") {
                            OutlinedButton(
                                onClick = { showScenarioTemplatesDialog = true },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("scenario_templates_button")
                            ) {
                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(8.dp))
                                Text("Add Scenario from Template (${scenarioTemplates.size})")
                            }
                        }

                        item(key = "recovery_button") {
                            OutlinedButton(onClick = onOpenRecovery, modifier = Modifier.fillMaxWidth().testTag("recovery_button")) {
                                Text("🧾 Recovery & claims")
                            }
                        }

                        if (scenarios.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    icon = Icons.Filled.Warning,
                                    title = "No scenarios configured",
                                    subtitle = "Plan for blackouts, storms, or evacuations with phased steps.",
                                    actionLabel = "New Scenario",
                                    onAction = { showCreateScenarioDialog = true }
                                )
                            }
                        } else {
                            item(key = "risk_matrix") {
                                ScenarioRiskMatrix(scenarios.map { it.scenario }, onOpenScenario)
                            }
                            // Highest risk (likelihood × impact) first, as on the web.
                            items(scenarios.sortedByDescending { it.scenario.risk }, key = { it.scenario.id }) { bundle ->
                                ScenarioOverviewCard(
                                    bundle = bundle,
                                    onClick = { onOpenScenario(bundle.scenario.id) }
                                )
                            }
                        }
                        item(key = "stay_or_go") { stayOrGo() }
                    }
                }
            }
        }
    }

    if (showKitTemplatesDialog) {
        AlertDialog(
            onDismissRequest = { showKitTemplatesDialog = false },
            title = { Text("Starter Kit Templates") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    kitTemplates.forEach { tpl ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    onApplyKitTemplate(tpl)
                                    showKitTemplatesDialog = false
                                }
                                .testTag("kit_tpl_${tpl.id}"),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(tpl.name, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${tpl.items.size} items",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    tpl.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showKitTemplatesDialog = false }) { Text("Close") }
            }
        )
    }

    if (showScenarioTemplatesDialog) {
        AlertDialog(
            onDismissRequest = { showScenarioTemplatesDialog = false },
            title = { Text("Emergency Scenario Templates") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    scenarioTemplates.forEach { tpl ->
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .clickable {
                                    onApplyScenarioTemplate(tpl)
                                    showScenarioTemplatesDialog = false
                                }
                                .testTag("scenario_tpl_${tpl.id}"),
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("${tpl.icon} ${tpl.title}", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "${tpl.steps.size} steps",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    tpl.summary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showScenarioTemplatesDialog = false }) { Text("Close") }
            }
        )
    }

    if (showCreateListDialog) {
        CreateListDialog(
            onDismiss = { showCreateListDialog = false },
            onCreate = { name, kind, desc, loc ->
                onCreateList(name, kind, desc, loc)
                showCreateListDialog = false
            }
        )
    }

    if (showCreateScenarioDialog) {
        CreateScenarioDialog(
            onDismiss = { showCreateScenarioDialog = false },
            onCreate = { name, cat, strat, days, desc, triggers ->
                onCreateScenario(name, cat, strat, days, desc, triggers)
                showCreateScenarioDialog = false
            }
        )
    }
}

@Composable
private fun ListOverviewCard(
    bundle: ReadyListWithItems,
    onClick: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val pct = (bundle.progress * 100).toInt()
    val isComplete = bundle.totalCount > 0 && bundle.checkedCount == bundle.totalCount

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("checklist_card_${bundle.list.id}"),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            1.dp,
            if (isComplete) statusColors.ready.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (isComplete) statusColors.readyContainer
                            else MaterialTheme.colorScheme.primaryContainer
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = readyListKindIcon(bundle.list.kind),
                        contentDescription = null,
                        tint = if (isComplete) statusColors.ready else MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = bundle.list.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = bundle.list.description.ifBlank {
                            listOf(bundle.list.kind.uppercase(), bundle.list.location)
                                .filter { it.isNotBlank() }
                                .joinToString(" • ")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    StatusPillBadge(
                        text = "$pct%",
                        contentColor = if (isComplete) statusColors.ready else MaterialTheme.colorScheme.primary,
                        containerColor = if (isComplete) statusColors.readyContainer else MaterialTheme.colorScheme.primaryContainer
                    )
                    if (bundle.hasPendingSync) {
                        StatusPillBadge(
                            text = "QUEUED",
                            contentColor = statusColors.warning,
                            containerColor = statusColors.warningContainer
                        )
                    }
                }
            }

            LinearProgressIndicator(
                progress = { bundle.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(7.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (isComplete) statusColors.ready else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "${bundle.checkedCount} / ${bundle.totalCount} items packed",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                if (bundle.criticalRemainingCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.Warning, null, tint = statusColors.warning, modifier = Modifier.size(14.dp))
                        Text(
                            text = "${bundle.criticalRemainingCount} critical left",
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColors.warning
                        )
                    }
                } else if (bundle.totalCount > 0) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Icon(Icons.Filled.CheckCircle, null, tint = statusColors.ready, modifier = Modifier.size(14.dp))
                        Text(
                            text = "CRITICALS READY",
                            style = MaterialTheme.typography.labelSmall,
                            color = statusColors.ready
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenarioOverviewCard(
    bundle: ReadyScenarioWithSteps,
    onClick: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val sc = bundle.scenario
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .clickable(onClick = onClick)
            .testTag("scenario_card_${sc.id}"),
        shape = MaterialTheme.shapes.large,
        color = if (sc.active) statusColors.criticalContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(
            width = if (sc.active) 1.5.dp else 1.dp,
            color = if (sc.active) statusColors.critical else MaterialTheme.colorScheme.outlineVariant
        )
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(text = sc.icon.ifBlank { "⚠️" }, fontSize = 24.sp)
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sc.name,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${sc.strategy.uppercase()} • ${sc.durationDays} DAYS • ${sc.category.uppercase()}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (sc.active) {
                    StatusPillBadge(
                        text = "CRISIS ACTIVE",
                        contentColor = statusColors.critical,
                        containerColor = statusColors.criticalContainer
                    )
                } else if (bundle.hasPendingSync) {
                    StatusPillBadge(
                        text = "QUEUED",
                        contentColor = statusColors.warning,
                        containerColor = statusColors.warningContainer
                    )
                }
            }

            if (sc.description.isNotBlank()) {
                Text(
                    text = sc.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            LinearProgressIndicator(
                progress = { bundle.progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(4.dp)),
                color = if (sc.active) statusColors.critical else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                strokeCap = StrokeCap.Round
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val summary = buildString {
                    append("${bundle.doNowDoneCount}/${bundle.doNowTotalCount} do-now")
                    if (bundle.otherStepsCount > 0) {
                        append(" · ${bundle.otherStepsCount} later")
                    }
                }
                Text(
                    text = summary,
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = "${(bundle.progress * 100).toInt()}%",
                    fontFamily = JetBrainsMonoFontFamily,
                    fontSize = 12.sp,
                    color = if (sc.active) statusColors.critical else MaterialTheme.colorScheme.primary
                )
            }
            if (sc.active) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(Icons.Filled.NotificationsActive, null, tint = statusColors.critical, modifier = Modifier.size(14.dp))
                    Text("OPEN PLAN & LOG", style = MaterialTheme.typography.labelSmall, color = statusColors.critical)
                }
            }
        }
    }
}

@Composable
private fun CreateListDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var location by remember { mutableStateOf("") }
    var selectedKind by remember { mutableStateOf("kit") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New List or Kit") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; showError = false },
                    label = { Text("Name *") },
                    placeholder = { Text("e.g., Pet Evacuation Kit") },
                    isError = showError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("create_checklist_title_input")
                )
                OutlinedTextField(
                    value = location,
                    onValueChange = { location = it },
                    label = { Text("Storage Location") },
                    placeholder = { Text("e.g., Trunk, Closet") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ListKinds) { kind ->
                        FilterChip(
                            selected = selectedKind == kind,
                            onClick = { selectedKind = kind },
                            label = { Text(kind.uppercase()) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.trim().isEmpty()) showError = true
                    else onCreate(name.trim(), selectedKind, description.trim(), location.trim())
                },
                modifier = Modifier.testTag("create_checklist_confirm_button")
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.inventory_cancel)) }
        }
    )
}

@Composable
private fun CreateScenarioDialog(
    onDismiss: () -> Unit,
    onCreate: (String, String, String, Int, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(com.example.data.model.ReadyChoices.current.default("scenarios", "category")?.toString() ?: ScenarioCategories.firstOrNull() ?: "natural") }
    var strategy by remember { mutableStateOf("either") }
    var daysText by remember { mutableStateOf("3") }
    var description by remember { mutableStateOf("") }
    var triggers by remember { mutableStateOf("") }
    var showError by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New Emergency Scenario") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; showError = false },
                    label = { Text("Scenario Name *") },
                    placeholder = { Text("e.g., Ice Storm Blackout") },
                    isError = showError,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = daysText,
                    onValueChange = { daysText = it.filter { ch -> ch.isDigit() } },
                    label = { Text("Target Self-Sufficiency (Days)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ScenarioStrategies) { s ->
                        FilterChip(
                            selected = strategy == s,
                            onClick = { strategy = s },
                            label = { Text(s) }
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(ScenarioCategories) { c ->
                        FilterChip(
                            selected = category == c,
                            onClick = { category = c },
                            label = { Text(c) }
                        )
                    }
                }
                OutlinedTextField(
                    value = triggers,
                    onValueChange = { triggers = it },
                    label = { Text("Action Triggers") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = { Text("Description") },
                    maxLines = 2,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (name.trim().isEmpty()) showError = true
                    else onCreate(name.trim(), category, strategy, daysText.toIntOrNull() ?: 3, description.trim(), triggers.trim())
                }
            ) { Text("Create") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}


/** Likelihood × impact grid: top-right = plan for this first. Same colour bands as the web (≥15 red, ≥8 yellow). */
@Composable
private fun ScenarioRiskMatrix(scenarios: List<com.example.data.model.ReadyScenario>, onOpen: (Long) -> Unit) {
    val colors = com.example.ui.theme.LocalFieldsteadStatusColors.current
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Risk matrix", style = MaterialTheme.typography.titleSmall)
            Text("Top-right = plan for this first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            for (imp in 5 downTo 1) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("$imp", style = MaterialTheme.typography.labelSmall, modifier = Modifier.width(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (lik in 1..5) {
                        val r = lik * imp
                        val tint = when {
                            r >= 15 -> colors.critical
                            r >= 8 -> colors.warning
                            else -> colors.ready
                        }.copy(alpha = 0.14f)
                        val here = scenarios.filter { it.likelihood == lik && it.impact == imp }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(40.dp)
                                .background(tint, RoundedCornerShape(6.dp)),
                            contentAlignment = Alignment.Center
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                here.take(3).forEach { sc ->
                                    Text(
                                        sc.icon,
                                        modifier = Modifier.clickable { onOpen(sc.id) },
                                        style = MaterialTheme.typography.bodyMedium
                                    )
                                }
                                if (here.size > 3) Text("+${here.size - 3}", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Spacer(Modifier.width(18.dp))
                for (lik in 1..5) {
                    Text("$lik", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                }
            }
            Text("↑ Impact · Likelihood →", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
