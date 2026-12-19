package com.example.ui.screens

import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AssistChip
import com.example.data.model.ReadyMember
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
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
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.model.ReadyCrisisLogEntry
import com.example.data.model.ReadyScenario
import com.example.data.model.ReadyList
import com.example.data.model.ReadyScenarioStep
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ScenarioPhase
import com.example.ui.components.FieldEmptyState
import com.example.ui.components.StatusPillBadge
import com.example.ui.theme.LocalFieldsteadStatusColors
import kotlin.math.roundToInt

private val ScenarioPhases = ScenarioPhase.ORDERED
private val CrisisLogKinds = listOf("note", "checkin", "decision", "radio", "supplies", "medical", "damage")
// Same values as the Hub's scenarios schema (anything else makes the Hub reject the change).
private val ScenarioCategories = listOf("natural", "infrastructure", "health", "economic", "security", "personal")
private val ScenarioStrategies = listOf("shelter-in-place", "evacuate", "either")
private val ScenarioIcons = listOf("⚠️", "⚡", "❄️", "🔥", "🌊", "🌪️", "🌋", "🩺", "🚗", "📡")

@Composable
fun ScenarioDetailScreen(
    bundle: ReadyScenarioWithSteps?,
    crisisLog: List<ReadyCrisisLogEntry>,
    onBack: () -> Unit,
    onToggleActive: (ReadyScenario) -> Unit,
    onUpdateScenario: (Long, String, String, String, String, Int, Int, Int, String, String, String, Int?) -> Unit,
    onToggleStep: (ReadyScenarioStep) -> Unit,
    onAddStep: (Long, String, String, String) -> Unit,
    onUpdateStep: (Long, String, String, String, String) -> Unit,
    onDeleteStep: (Long) -> Unit,
    onDeleteScenario: (Long) -> Unit,
    onAddCrisisLog: (String, String, String, String, String) -> Unit,
    onUpdateCrisisLog: (Long, String, String, String, String, String) -> Unit,
    onDeleteCrisisLog: (Long) -> Unit,
    members: List<ReadyMember> = emptyList(),
    onCheckIn: (String) -> Unit = {},
    lists: List<ReadyList> = emptyList(),
    onLinkList: (Long, Long?) -> Unit = { _, _ -> },
    onOpenList: (Long) -> Unit = {},
    waterDaysCovered: Double? = null,
    onSaveAsTemplate: (Long) -> Unit = {},
    foodDaysCovered: Double? = null,
    modifier: Modifier = Modifier
) {
    if (bundle == null) {
        Box(
            modifier = modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
            contentAlignment = Alignment.Center
        ) {
            Text("Loading scenario…", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        return
    }

    val sc = bundle.scenario
    val colorScheme = MaterialTheme.colorScheme
    val statusColors = LocalFieldsteadStatusColors.current
    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var selectedPhase by rememberSaveable { mutableStateOf("ALL") }
    var showEditScenario by remember { mutableStateOf(false) }
    var showAddStep by remember { mutableStateOf(false) }
    var newStepInitialPhase by remember { mutableStateOf(ScenarioPhase.PREPARE) }
    var editingStep by remember { mutableStateOf<ReadyScenarioStep?>(null) }
    var collapsedPhases by rememberSaveable { mutableStateOf(setOf<String>()) }
    var showAddLog by remember { mutableStateOf(false) }
    var editingLog by remember { mutableStateOf<ReadyCrisisLogEntry?>(null) }
    var showDeleteConfirm by remember { mutableStateOf(false) }

    val groupedByPhase = remember(bundle.steps) {
        bundle.steps
            .groupBy { it.canonicalPhase }
            .mapValues { (_, list) -> list.sortedBy { it.done } }
    }

    val allPhaseKeys = remember(groupedByPhase) {
        val extras = groupedByPhase.keys
            .filter { it !in ScenarioPhases }
            .sorted()
        ScenarioPhases + extras
    }

    val visiblePhaseSections = remember(allPhaseKeys, groupedByPhase, selectedPhase) {
        val candidates = if (selectedPhase == "ALL") allPhaseKeys else listOf(selectedPhase)
        candidates.filter { key ->
            selectedPhase != "ALL" ||
                key == ScenarioPhase.PREPARE ||
                key == ScenarioPhase.TRIGGER ||
                !groupedByPhase[key].isNullOrEmpty()
        }
    }

    val readinessPercent = (bundle.progress * 100f).roundToInt()

    // Crisis-mode banner: first item of each tab's list so it scrolls away instead of pinning.
    val crisisBanner: @Composable () -> Unit = {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = if (sc.active) statusColors.criticalContainer else MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(1.dp, if (sc.active) statusColors.critical else MaterialTheme.colorScheme.outlineVariant)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(
                    imageVector = if (sc.active) Icons.Filled.NotificationsActive else Icons.Filled.Warning,
                    contentDescription = null,
                    tint = if (sc.active) statusColors.critical else MaterialTheme.colorScheme.primary
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = if (sc.active) "Crisis Mode ACTIVE" else "Crisis Mode Standby",
                        style = MaterialTheme.typography.titleSmall,
                        color = if (sc.active) statusColors.critical else MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "${sc.strategy.replace('_', ' ').replace('-', ' ').uppercase()} • ${sc.durationDays} days" + (if (sc.effectiveWaterDays < sc.durationDays) " (water ${sc.effectiveWaterDays})" else "") + " • Risk ${sc.likelihood}×${sc.impact}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = sc.active,
                    onCheckedChange = { onToggleActive(sc) },
                    modifier = Modifier.testTag("scenario_crisis_mode_switch")
                )
            }
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    if (selectedTab == 0) {
                        newStepInitialPhase = if (selectedPhase == "ALL") ScenarioPhase.PREPARE else selectedPhase
                        showAddStep = true
                    } else {
                        showAddLog = true
                    }
                },
                icon = { Icon(Icons.Filled.Add, null) },
                text = { Text(if (selectedTab == 0) "Add Step" else "Log Event") },
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.testTag("scenario_detail_add_fab")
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
                    IconButton(onClick = onBack, modifier = Modifier.testTag("scenario_detail_back_button")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.cd_back))
                    }
                    Text(
                        text = "${sc.icon} ${sc.name}",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = { showEditScenario = true },
                        modifier = Modifier.testTag("scenario_edit_button")
                    ) {
                        Icon(
                            Icons.Filled.Edit,
                            contentDescription = "Edit scenario",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    TextButton(onClick = { onSaveAsTemplate(sc.id) }) { Text("Save as template") }
                    IconButton(onClick = { showDeleteConfirm = true }) {
                        Icon(Icons.Filled.Delete, "Delete scenario", tint = MaterialTheme.colorScheme.error)
                    }
                }

                TabRow(
                    selectedTabIndex = selectedTab,
                    containerColor = MaterialTheme.colorScheme.background,
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Action Steps (${bundle.steps.size})") })
                    Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Crisis Log (${crisisLog.size})") })
                }

                if (selectedTab == 0) {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "crisis_banner", contentType = "banner") { crisisBanner() }
                        item(key = "phase_chips", contentType = "chips") {
                            LazyRow(
                                contentPadding = PaddingValues(vertical = 2.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                item {
                                    FilterChip(
                                        selected = selectedPhase == "ALL",
                                        onClick = { selectedPhase = "ALL" },
                                        label = { Text("All (${bundle.steps.size})") },
                                        modifier = Modifier.testTag("scenario_phase_chip_all")
                                    )
                                }
                                items(allPhaseKeys, key = { "chip_$it" }) { p ->
                                    val count = groupedByPhase[p].orEmpty().size
                                    val chipLabel = if (count > 0) "${ScenarioPhase.displayLabel(p)} ($count)" else ScenarioPhase.displayLabel(p)
                                    FilterChip(
                                        selected = selectedPhase == p,
                                        onClick = { selectedPhase = p },
                                        label = { Text(chipLabel) },
                                        modifier = Modifier.testTag("scenario_phase_chip_$p")
                                    )
                                }
                            }
                        }
                        if (waterDaysCovered != null || foodDaysCovered != null) {
                            item(key = "scenario_supply") {
                                ScenarioSupplyCard(sc, waterDaysCovered, foodDaysCovered)
                            }
                        }
                        item(key = "scenario_lists") {
                            ScenarioLinkedListsCard(
                                scenarioId = sc.id,
                                lists = lists,
                                onLink = onLinkList,
                                onOpen = onOpenList
                            )
                        }
                        // Do-now-only Readiness Progress Summary Card
                        item(key = "do_now_summary") {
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
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "Do now readiness",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            Text(
                                                text = if (bundle.doNowTotalCount == 0) {
                                                    "Add Do now steps to track readiness %"
                                                } else {
                                                    "${bundle.doNowDoneCount} of ${bundle.doNowTotalCount} do-now steps completed"
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        Text(
                                            text = "$readinessPercent%",
                                            style = MaterialTheme.typography.titleLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (bundle.progress >= 1f && bundle.doNowTotalCount > 0) statusColors.ready else MaterialTheme.colorScheme.primary
                                        )
                                    }
                                    LinearProgressIndicator(
                                        progress = { bundle.progress },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(7.dp)
                                            .clip(RoundedCornerShape(4.dp)),
                                        color = if (bundle.progress >= 1f && bundle.doNowTotalCount > 0) statusColors.ready else MaterialTheme.colorScheme.primary,
                                        trackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        strokeCap = StrokeCap.Round
                                    )
                                    if (bundle.otherStepsCount > 0) {
                                        Text(
                                            text = "${bundle.otherStepsCount} step(s) in When it hits / later sections are not counted in %",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                            }
                        }

                        if (sc.description.isNotBlank() || sc.notes.isNotBlank()) {
                            item(key = "scenario_desc") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.surfaceContainer,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (sc.description.isNotBlank()) {
                                            Text(sc.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                        }
                                        if (sc.notes.isNotBlank()) {
                                            Text("Notes: ${sc.notes}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }

                        if (sc.triggers.isNotBlank()) {
                            item(key = "scenario_triggers") {
                                Surface(
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = MaterialTheme.shapes.medium,
                                    color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                                ) {
                                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text("ACTION TRIGGERS", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text(sc.triggers, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                                    }
                                }
                            }
                        }

                        visiblePhaseSections.forEach { phaseKey ->
                            val sectionSteps = groupedByPhase[phaseKey].orEmpty()
                            val isDoNow = phaseKey == ScenarioPhase.PREPARE
                            val isCollapsed = phaseKey in collapsedPhases
                            val doneInSection = sectionSteps.count { it.done }

                            val (sectionIcon, accentColor, badgeBg) = when (phaseKey) {
                                ScenarioPhase.PREPARE -> Triple(
                                    Icons.Filled.CheckCircle,
                                    colorScheme.primary,
                                    colorScheme.primaryContainer
                                )
                                ScenarioPhase.TRIGGER -> Triple(
                                    Icons.Filled.Bolt,
                                    if (sc.active) statusColors.critical else statusColors.warning,
                                    if (sc.active) statusColors.criticalContainer else statusColors.warningContainer
                                )
                                ScenarioPhase.DURING -> Triple(
                                    Icons.Filled.Shield,
                                    colorScheme.secondary,
                                    colorScheme.secondaryContainer
                                )
                                ScenarioPhase.AFTER -> Triple(
                                    Icons.Filled.Restore,
                                    colorScheme.onSurfaceVariant,
                                    colorScheme.surfaceContainerHighest
                                )
                                else -> Triple(
                                    Icons.Filled.NotificationsActive,
                                    colorScheme.tertiary,
                                    colorScheme.tertiaryContainer
                                )
                            }

                            item(key = "header_$phaseKey") {
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(top = 6.dp)
                                        .clip(MaterialTheme.shapes.small)
                                        .clickable {
                                            collapsedPhases = if (isCollapsed) collapsedPhases - phaseKey else collapsedPhases + phaseKey
                                        }
                                        .testTag("scenario_section_header_$phaseKey"),
                                    shape = MaterialTheme.shapes.small,
                                    color = badgeBg.copy(alpha = 0.42f),
                                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.35f))
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 2.dp, top = 2.dp, bottom = 2.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Icon(
                                            imageVector = sectionIcon,
                                            contentDescription = null,
                                            tint = accentColor,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = ScenarioPhase.displayLabel(phaseKey),
                                                    style = MaterialTheme.typography.titleSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurface
                                                )
                                                StatusPillBadge(
                                                    text = if (isDoNow) "COUNTS IN %" else "NOT IN %",
                                                    contentColor = accentColor,
                                                    containerColor = badgeBg
                                                )
                                            }
                                            Text(
                                                text = when {
                                                    sectionSteps.isEmpty() -> "No steps yet"
                                                    isDoNow -> "$doneInSection/${sectionSteps.size} done"
                                                    else -> "$doneInSection/${sectionSteps.size} checked · reference playbook"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                newStepInitialPhase = phaseKey
                                                showAddStep = true
                                            },
                                            modifier = Modifier.testTag("scenario_section_add_$phaseKey")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Filled.Add,
                                                contentDescription = "Add ${ScenarioPhase.displayLabel(phaseKey)} step",
                                                tint = accentColor,
                                                modifier = Modifier.size(20.dp)
                                            )
                                        }
                                        Icon(
                                            imageVector = if (isCollapsed) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess,
                                            contentDescription = if (isCollapsed) "Expand section" else "Collapse section",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier
                                                .padding(end = 10.dp)
                                                .size(20.dp)
                                        )
                                    }
                                }
                            }

                            if (!isCollapsed) {
                                if (sectionSteps.isEmpty()) {
                                    item(key = "empty_$phaseKey") {
                                        Surface(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clip(MaterialTheme.shapes.medium)
                                                .clickable {
                                                    newStepInitialPhase = phaseKey
                                                    showAddStep = true
                                                },
                                            shape = MaterialTheme.shapes.medium,
                                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                                        ) {
                                            Text(
                                                text = if (isDoNow) {
                                                    "No Do now steps yet — tap to add one (counts toward readiness %)."
                                                } else {
                                                    "No ${ScenarioPhase.displayLabel(phaseKey)} steps yet — tap to add one (not counted in %)."
                                                },
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
                                            )
                                        }
                                    }
                                } else {
                                    items(sectionSteps, key = { it.id }) { step ->
                                        ScenarioStepRow(
                                            step = step,
                                            accentColor = accentColor,
                                            badgeBg = badgeBg,
                                            onToggle = { onToggleStep(step) },
                                            onEdit = { editingStep = step },
                                            onDelete = { onDeleteStep(step.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        item(key = "crisis_banner", contentType = "banner") { crisisBanner() }
                        if (members.isNotEmpty()) {
                            item(key = "checkins", contentType = "checkins") {
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        "Family check-in · tap who just checked in",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        items(members, key = { "checkin_${it.id}" }) { m ->
                                            val last = crisisLog
                                                .filter { it.kind == "checkin" && it.who.equals(m.name, ignoreCase = true) }
                                                .maxByOrNull { it.at }
                                            AssistChip(
                                                onClick = { onCheckIn(m.name) },
                                                label = { Text("${m.name} · ${last?.let { formatSince(it.at) } ?: "not yet"}") },
                                                leadingIcon = { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(16.dp)) },
                                                modifier = Modifier.testTag("checkin_${m.id}")
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (crisisLog.isEmpty()) {
                            item {
                                FieldEmptyState(
                                    icon = Icons.Filled.NotificationsActive,
                                    title = "Crisis log is empty",
                                    subtitle = "Record timestamped events, radio check-ins, or decisions offline. Everything syncs to Ready.",
                                    actionLabel = "Log Event",
                                    onAction = { showAddLog = true }
                                )
                            }
                        } else {
                            items(crisisLog, key = { it.id }) { entry ->
                                Surface(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable { editingLog = entry },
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
                                        Column(
                                            modifier = Modifier.weight(1f),
                                            verticalArrangement = Arrangement.spacedBy(4.dp)
                                        ) {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                StatusPillBadge(entry.kind.uppercase(), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.primaryContainer)
                                                Text(entry.at.take(16).replace("T", " "), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (entry.isDirty) {
                                                    StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                                                }
                                            }
                                            Text(entry.text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                            val meta = listOfNotNull(
                                                entry.who.takeIf { it.isNotBlank() }?.let { "Who: $it" },
                                                entry.place.takeIf { it.isNotBlank() }?.let { "Where: $it" },
                                                entry.channel.takeIf { it.isNotBlank() }?.let { "Ch: $it" }
                                            ).joinToString(" • ")
                                            if (meta.isNotBlank()) {
                                                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.secondary)
                                            }
                                        }
                                        IconButton(
                                            onClick = { editingLog = entry },
                                            modifier = Modifier.testTag("crisis_log_edit_${entry.id}")
                                        ) {
                                            Icon(Icons.Filled.Edit, "Edit log", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                                        }
                                        IconButton(onClick = { onDeleteCrisisLog(entry.id) }) {
                                            Icon(Icons.Filled.DeleteOutline, "Delete log", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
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

    // Edit Scenario Dialog
    if (showEditScenario) {
        var name by remember(sc.id) { mutableStateOf(sc.name) }
        var icon by remember(sc.id) { mutableStateOf(sc.icon) }
        var category by remember(sc.id) { mutableStateOf(sc.category) }
        var strategy by remember(sc.id) { mutableStateOf(sc.strategy) }
        var duration by remember(sc.id) { mutableStateOf(sc.durationDays.toString()) }
        var waterDaysText by remember(sc.id) { mutableStateOf(sc.waterDays?.toString() ?: "") }
        var likelihood by remember(sc.id) { mutableIntStateOf(sc.likelihood.coerceIn(1, 5)) }
        var impact by remember(sc.id) { mutableIntStateOf(sc.impact.coerceIn(1, 5)) }
        var triggers by remember(sc.id) { mutableStateOf(sc.triggers) }
        var description by remember(sc.id) { mutableStateOf(sc.description) }
        var notes by remember(sc.id) { mutableStateOf(sc.notes) }

        AlertDialog(
            onDismissRequest = { showEditScenario = false },
            title = { Text("Edit Scenario") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ScenarioIcons) { preset ->
                            FilterChip(selected = icon == preset, onClick = { icon = preset }, label = { Text(preset) })
                        }
                    }
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Scenario Name *") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ScenarioCategories) { c ->
                            FilterChip(selected = category.equals(c, true), onClick = { category = c }, label = { Text(c.replaceFirstChar { it.uppercase() }) })
                        }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(ScenarioStrategies) { s ->
                            FilterChip(selected = strategy.equals(s, true), onClick = { strategy = s }, label = { Text(s.replace('_', ' ').uppercase()) })
                        }
                    }
                    OutlinedTextField(
                        value = duration,
                        onValueChange = { duration = it.filter { c -> c.isDigit() } },
                        label = { Text("Expected duration (days)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = waterDaysText,
                        onValueChange = { waterDaysText = it.filter { c -> c.isDigit() } },
                        label = { Text("Days of stored water (optional)") },
                        supportingText = { Text("Leave empty to store water for the whole duration. Set fewer days if you will switch to a sustainable source.") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Likelihood: $likelihood / 5", style = MaterialTheme.typography.labelMedium)
                    Slider(value = likelihood.toFloat(), onValueChange = { likelihood = it.roundToInt() }, valueRange = 1f..5f, steps = 3)
                    Text("Impact: $impact / 5", style = MaterialTheme.typography.labelMedium)
                    Slider(value = impact.toFloat(), onValueChange = { impact = it.roundToInt() }, valueRange = 1f..5f, steps = 3)
                    OutlinedTextField(value = triggers, onValueChange = { triggers = it }, label = { Text("Action Triggers") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Description") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) {
                        onUpdateScenario(
                            sc.id,
                            name.trim(),
                            icon,
                            category,
                            strategy,
                            (duration.toIntOrNull() ?: sc.durationDays).coerceAtLeast(1),
                            likelihood,
                            impact,
                            description.trim(),
                            triggers.trim(),
                            notes.trim(),
                            waterDaysText.toIntOrNull()?.takeIf { it > 0 }
                        )
                        showEditScenario = false
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showEditScenario = false }) { Text("Cancel") } }
        )
    }

    // Add / Edit Step Dialog
    if (showAddStep || editingStep != null) {
        val target = editingStep
        val dialogPhaseOptions = remember(allPhaseKeys, target?.canonicalPhase) {
            val base = allPhaseKeys.toMutableList()
            val tPhase = target?.canonicalPhase
            if (!tPhase.isNullOrBlank() && tPhase !in base) base.add(tPhase)
            base
        }
        var text by remember(target?.id) { mutableStateOf(target?.text ?: "") }
        var phase by remember(target?.id, newStepInitialPhase) {
            mutableStateOf(target?.canonicalPhase ?: newStepInitialPhase)
        }
        var priority by remember(target?.id) { mutableStateOf(target?.priority ?: "high") }
        var assignee by remember(target?.id) { mutableStateOf(target?.assignee ?: "") }
        AlertDialog(
            onDismissRequest = { showAddStep = false; editingStep = null },
            title = { Text(if (target == null) "Add Action Step" else "Edit Action Step") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it },
                        label = { Text("Step instruction *") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("Section", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(dialogPhaseOptions) { p ->
                            FilterChip(
                                selected = ScenarioPhase.normalize(phase) == p,
                                onClick = { phase = p },
                                label = { Text(ScenarioPhase.displayLabel(p)) }
                            )
                        }
                    }
                    Text(
                        text = if (ScenarioPhase.countsTowardReadiness(phase)) {
                            "Counts toward the scenario readiness %."
                        } else {
                            "Playbook step — not counted toward readiness %."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ScenarioPhase.countsTowardReadiness(phase)) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    Text("Priority", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("critical", "high", "normal", "low")) { pr ->
                            FilterChip(selected = priority.equals(pr, true), onClick = { priority = pr }, label = { Text(pr.uppercase()) })
                        }
                    }
                    if (target != null) {
                        OutlinedTextField(
                            value = assignee,
                            onValueChange = { assignee = it },
                            label = { Text("Assignee (optional)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (text.isNotBlank()) {
                        if (target == null) {
                            onAddStep(sc.id, phase, text.trim(), priority)
                        } else {
                            onUpdateStep(target.id, phase, text.trim(), priority, assignee.trim())
                        }
                        showAddStep = false
                        editingStep = null
                    }
                }) { Text(if (target == null) "Add" else "Save") }
            },
            dismissButton = { TextButton(onClick = { showAddStep = false; editingStep = null }) { Text("Cancel") } }
        )
    }

    // Add / Edit Crisis Log Dialog
    if (showAddLog || editingLog != null) {
        val target = editingLog
        var kind by remember(target?.id) { mutableStateOf(target?.kind ?: "note") }
        var text by remember(target?.id) { mutableStateOf(target?.text ?: "") }
        var who by remember(target?.id) { mutableStateOf(target?.who ?: "") }
        var place by remember(target?.id) { mutableStateOf(target?.place ?: "") }
        var channel by remember(target?.id) { mutableStateOf(target?.channel ?: "") }
        AlertDialog(
            onDismissRequest = { showAddLog = false; editingLog = null },
            title = { Text(if (target == null) "Log Crisis Event" else "Edit Crisis Event") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CrisisLogKinds) { k ->
                            FilterChip(selected = kind.equals(k, true), onClick = { kind = k }, label = { Text(k.uppercase()) })
                        }
                    }
                    OutlinedTextField(value = text, onValueChange = { text = it }, label = { Text("What happened? *") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = who, onValueChange = { who = it }, label = { Text("Who (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = place, onValueChange = { place = it }, label = { Text("Location (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = channel, onValueChange = { channel = it }, label = { Text("Radio Channel (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (text.isNotBlank()) {
                        if (target == null) {
                            onAddCrisisLog(kind, text.trim(), who.trim(), place.trim(), channel.trim())
                        } else {
                            onUpdateCrisisLog(target.id, kind, text.trim(), who.trim(), place.trim(), channel.trim())
                        }
                        showAddLog = false
                        editingLog = null
                    }
                }) { Text(if (target == null) "Log Offline" else "Save") }
            },
            dismissButton = { TextButton(onClick = { showAddLog = false; editingLog = null }) { Text("Cancel") } }
        )
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete scenario?") },
            text = { Text("Remove \"${sc.name}\" and all of its steps?") },
            confirmButton = {
                Button(onClick = {
                    onDeleteScenario(sc.id)
                    showDeleteConfirm = false
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun ScenarioStepRow(
    step: ReadyScenarioStep,
    accentColor: androidx.compose.ui.graphics.Color,
    badgeBg: androidx.compose.ui.graphics.Color,
    onToggle: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.medium)
            .clickable(onClick = onToggle),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = step.done,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = if (step.isDoNow) statusColors.ready else accentColor
                )
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (step.priority.equals("critical", true) || step.priority.equals("high", true)) {
                        StatusPillBadge(
                            text = step.priority.uppercase(),
                            contentColor = if (step.priority.equals("critical", true)) statusColors.critical else statusColors.warning,
                            containerColor = if (step.priority.equals("critical", true)) statusColors.criticalContainer else statusColors.warningContainer
                        )
                    } else if (!step.isDoNow) {
                        StatusPillBadge(
                            text = step.phaseLabel.uppercase(),
                            contentColor = accentColor,
                            containerColor = badgeBg
                        )
                    }
                    if (step.isDirty) {
                        StatusPillBadge("QUEUED", statusColors.warning, statusColors.warningContainer)
                    }
                }
                Text(
                    text = step.text,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (step.done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                    textDecoration = if (step.done) TextDecoration.LineThrough else TextDecoration.None
                )
                if (step.assignee.isNotBlank()) {
                    Text(
                        text = "Assigned: ${step.assignee}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            IconButton(
                onClick = onEdit,
                modifier = Modifier.testTag("scenario_step_edit_${step.id}")
            ) {
                Icon(Icons.Filled.Edit, "Edit step", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Filled.DeleteOutline, "Delete step", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            }
        }
    }
}


/** "5 min ago" / "3 h ago" / "2 d ago" for an ISO date-time; blank if it can't be read. */
private fun formatSince(iso: String): String {
    // minSdk 24: no java.time without desugaring.
    val t = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX", "yyyy-MM-dd'T'HH:mmX").firstNotNullOfOrNull { pattern ->
        runCatching {
            java.text.SimpleDateFormat(pattern, java.util.Locale.US).apply { isLenient = false }.parse(iso.trim())?.time
        }.getOrNull()
    } ?: return "logged"
    val mins = ((System.currentTimeMillis() - t) / 60_000L).coerceAtLeast(0L)
    return when {
        mins < 1 -> "just now"
        mins < 60 -> "$mins min ago"
        mins < 48 * 60 -> "${mins / 60} h ago"
        else -> "${mins / 1440} d ago"
    }
}


@Composable
private fun ScenarioSupplyCard(sc: ReadyScenario, waterDaysCovered: Double?, foodDaysCovered: Double?) {
    val colors = LocalFieldsteadStatusColors.current
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(modifier = Modifier.padding(14.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOfNotNull(
                waterDaysCovered?.let { Triple("Water for this", it, sc.effectiveWaterDays) },
                foodDaysCovered?.let { Triple("Food for this", it, sc.durationDays.coerceAtLeast(1)) }
            ).forEach { (label, have, need) ->
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(
                        String.format(java.util.Locale.US, "%.1f / %d d", have, need),
                        style = MaterialTheme.typography.titleMedium,
                        color = if (have >= need) colors.ready else if (have >= need / 2.0) colors.warning else colors.critical
                    )
                    if (label.startsWith("Water") && sc.effectiveWaterDays < sc.durationDays) {
                        Text("Stored water only · sustainable source after", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScenarioLinkedListsCard(
    scenarioId: Long,
    lists: List<ReadyList>,
    onLink: (Long, Long?) -> Unit,
    onOpen: (Long) -> Unit
) {
    val linked = lists.filter { it.scenarioId == scenarioId }
    val others = lists.filter { it.scenarioId != scenarioId && !it.kind.equals("shopping", true) }
    var pickerOpen by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Kits & lists for this", style = MaterialTheme.typography.titleSmall)
            if (linked.isEmpty()) {
                Text("No lists linked yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            linked.forEach { l ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onOpen(l.id) }, modifier = Modifier.weight(1f)) {
                        Text("${l.icon} ${l.name}", modifier = Modifier.fillMaxWidth())
                    }
                    TextButton(onClick = { onLink(l.id, null) }) { Text("Unlink") }
                }
            }
            if (others.isNotEmpty()) {
                Box {
                    OutlinedButton(onClick = { pickerOpen = true }) { Text("Link a list…") }
                    DropdownMenu(expanded = pickerOpen, onDismissRequest = { pickerOpen = false }) {
                        others.forEach { l ->
                            DropdownMenuItem(
                                text = { Text("${l.icon} ${l.name}") },
                                onClick = { onLink(l.id, scenarioId); pickerOpen = false }
                            )
                        }
                    }
                }
            }
        }
    }
}
