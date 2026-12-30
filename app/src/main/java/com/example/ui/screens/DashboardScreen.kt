package com.example.ui.screens

import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import com.example.data.model.ReadyPlanSettings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Backpack
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Campaign
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.CustomizeSettings
import com.example.data.local.HouseholdSettings
import com.example.data.model.ReadyAlertItem
import com.example.data.model.ReadyAreaMetric
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.repository.SyncStatusSnapshot
import com.example.data.repository.SyncStatusState
import com.example.ui.InventoryQuickFilter
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyProgressBar
import com.example.ui.components.ReadyRingGauge
import com.example.ui.components.ReadyTone
import com.example.ui.components.readyAmbientBackground
import com.example.ui.components.readyScoreColor
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.SpaceGroteskFontFamily
import java.util.Calendar
import kotlin.math.roundToInt

@Composable
fun DashboardScreen(
    householdSettings: HouseholdSettings,
    customizeSettings: CustomizeSettings = CustomizeSettings(),
    metrics: ReadyDashboardMetrics,
    syncStatus: SyncStatusSnapshot,
    scenarios: List<ReadyScenarioWithSteps>,
    onAskAssistant: (String) -> Unit,
    onAddShortfallsToShopping: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onOpenSyncConflicts: () -> Unit = {},
    onSyncNow: () -> Unit,
    onNavigateRoute: (String) -> Unit,
    onNavigateSupplies: (InventoryQuickFilter, String?) -> Unit,
    onOpenScenario: (Long) -> Unit,
    planSettings: ReadyPlanSettings = ReadyPlanSettings(),
    /** What to say of official alerts when there is none. Null while loading. */
    quietAlertsText: String? = null,
    /** Marks an alert as read, by its readKey. */
    onReadAlert: (String) -> Unit = {},
    /** Conversations with something unread, the latest first. */
    unreadChats: List<com.example.data.local.ChatInfo> = emptyList(),
    /** Tells of a new version of the app. Null when there is none. */
    updateCard: (@Composable () -> Unit)? = null,
    onOpenChat: (String) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val statusColors = LocalFieldsteadStatusColors.current
    // Ticks once a minute so the crisis clock stays current.
    val nowMillis by produceState(System.currentTimeMillis()) {
        while (true) {
            kotlinx.coroutines.delay(60_000L)
            value = System.currentTimeMillis()
        }
    }
    val (liveAlerts, planAlerts) = metrics.alerts.partition { it.route == "alerts" }
    val activeScenarios = scenarios.filter { it.scenario.active }
    val sortedScenarios = scenarios.sortedByDescending { it.scenario.likelihood * it.scenario.impact }
    val cardSpacing = if (customizeSettings.compactMode) 10.dp else 16.dp
    val showShoppingBtn = customizeSettings.isModuleVisible("shopping")
    val showAssistantBtn = customizeSettings.showAssistant

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isWide = maxWidth >= 680.dp

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 1120.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(cardSpacing)
        ) {
            // 1. Active Crisis Mode Banner(s)
            if (activeScenarios.isNotEmpty()) {
                item(key = "crisis_banners") {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        activeScenarios.forEach { scBundle ->
                            ReadyCard(
                                borderColor = statusColors.critical,
                                containerColor = statusColors.criticalContainer,
                                cornerRadius = 16.dp,
                                onClick = { onOpenScenario(scBundle.scenario.id) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("crisis_banner_${scBundle.scenario.id}")
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(14.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    ReadyIconTile(Icons.Filled.NotificationsActive, ReadyTone.RED, size = 40.dp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = "Crisis mode: ${scBundle.scenario.name}",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Open the action plan — “When it hits” and “During” steps first.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(6.dp))
                                        val since = crisisElapsed(scBundle.scenario.activatedAt, nowMillis)
                                        val next = planSettings.nextCheckin(nowMillis)
                                        val clock = listOfNotNull(
                                            since?.let { "Started $it ago" },
                                            next?.let { (c, at) ->
                                                val mins = ((at - nowMillis) / 60_000L).coerceAtLeast(0L)
                                                val whenText = if (mins == 0L) "now" else if (mins < 60) "in $mins min" else "at " +
                                                    java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(at))
                                                "Radio check-in $whenText" + (c.channel.takeIf { it.isNotBlank() }?.let { " · $it" } ?: "")
                                            }
                                        )
                                        if (clock.isNotEmpty()) {
                                            Text(
                                                text = clock.joinToString(" · "),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = statusColors.critical,
                                                modifier = Modifier.testTag("dashboard_crisis_clock")
                                            )
                                            Spacer(modifier = Modifier.height(6.dp))
                                        }
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            ReadyBadge(
                                                text = "Water ${"%.1f".format(metrics.waterDaysCovered)}d",
                                                tone = ReadyTone.BLUE
                                            )
                                            ReadyBadge(
                                                text = "Food ${"%.1f".format(metrics.foodDaysCovered)}d",
                                                tone = ReadyTone.YELLOW
                                            )
                                        }
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = "Open scenario",
                                        tint = statusColors.critical
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 1b. Sync Conflicts Banner (Git-like merge resolver)
            if (syncStatus.conflictCount > 0) {
                item(key = "sync_conflicts_strip") {
                    ReadyCard(
                        borderColor = statusColors.critical,
                        containerColor = statusColors.criticalContainer.copy(alpha = 0.45f),
                        cornerRadius = 14.dp,
                        onClick = onOpenSyncConflicts,
                        modifier = Modifier.testTag("dashboard_conflicts_banner")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.NotificationsActive,
                                contentDescription = null,
                                tint = statusColors.critical,
                                modifier = Modifier.size(20.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${syncStatus.conflictCount} sync conflict(s) to resolve",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Hub & local edits diverged — merge manually or ask Ready AI.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = onOpenSyncConflicts) {
                                Text("Resolve", color = statusColors.critical)
                            }
                        }
                    }
                }
            }

            // Alerts: what is happening now. The rest of the list is about the plan, further down.
            if (customizeSettings.showDashAlerts && (liveAlerts.isNotEmpty() || quietAlertsText != null)) {
                item(key = "live_alerts") { LiveAlertsCard(liveAlerts, quietAlertsText.orEmpty(), onReadAlert) { onNavigateRoute("alerts") } }
            }

            if (unreadChats.isNotEmpty()) item(key = "unread_messages") { UnreadMessagesCard(unreadChats, onOpenChat) }

            if (updateCard != null) item(key = "app_update") { updateCard() }

            // 2. Offline / Queued Mutations Strip (only shown when queued changes or sync error)
            if (syncStatus.pendingCount > 0 || syncStatus.state == SyncStatusState.ERROR) {
                item(key = "offline_queue_strip") {
                    val isErr = syncStatus.state == SyncStatusState.ERROR
                    ReadyCard(
                        borderColor = if (isErr) statusColors.critical.copy(alpha = 0.6f) else statusColors.warning.copy(alpha = 0.6f),
                        containerColor = MaterialTheme.colorScheme.surface,
                        cornerRadius = 14.dp,
                        onClick = onOpenSyncSettings
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudUpload,
                                contentDescription = null,
                                tint = if (isErr) statusColors.critical else statusColors.warning,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (syncStatus.pendingCount > 0) {
                                        "${syncStatus.pendingCount} offline change(s) queued to sync"
                                    } else {
                                        "Ready server sync attention needed"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = syncStatus.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            if (syncStatus.isNetworkAvailable) {
                                TextButton(
                                    onClick = onSyncNow,
                                    modifier = Modifier.testTag("dashboard_sync_now_button")
                                ) {
                                    Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(15.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Sync")
                                }
                            }
                        }
                    }
                }
            }

            // 3. Exact Ready Hero Card (.card.hero)
            item(key = "hero_card") {
                val (verdictTitle, verdictSub) = readyVerdict(metrics.overallScore)
                val accentGlow = statusColors.accentSoft
                val peopleStr = "${metrics.peopleCount} ${if (metrics.peopleCount == 1) "person" else "people"}"
                val petsStr = if (metrics.petsCount > 0) " and ${metrics.petsCount} ${if (metrics.petsCount == 1) "pet" else "pets"}" else ""

                ReadyCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("dashboard_hero_card")
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .drawBehind {
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colors = listOf(accentGlow, Color.Transparent),
                                        center = Offset(0f, 0f),
                                        radius = size.maxDimension * 0.7f
                                    )
                                )
                            }
                            .padding(20.dp)
                    ) {
                        if (isWide) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(24.dp)
                            ) {
                                ReadyRingGauge(score = metrics.overallScore, size = 144.dp, strokeWidth = 12.dp)
                                HeroTextAndActions(
                                    greeting = "${timeGreeting()}, ${householdSettings.householdName}",
                                    title = verdictTitle,
                                    subtitle = "$verdictSub Goal: ${metrics.targetDays} days self-sufficient for $peopleStr$petsStr.",
                                    showAssistant = showAssistantBtn,
                                    showShortfalls = showShoppingBtn,
                                    onAskNext = {
                                        onAskAssistant("Review my preparedness plan and tell me the 5 most important things to do next. Be specific to my household.")
                                    },
                                    onAddShortfalls = onAddShortfallsToShopping,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                                ) {
                                    ReadyRingGauge(score = metrics.overallScore, size = 114.dp, strokeWidth = 10.dp)
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Text(
                                            text = "${timeGreeting()}, ${householdSettings.householdName}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = verdictTitle,
                                            style = MaterialTheme.typography.headlineMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Text(
                                            text = "Goal: ${metrics.targetDays} days for $peopleStr$petsStr.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Text(
                                    text = verdictSub,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (showAssistantBtn || showShoppingBtn) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        if (showAssistantBtn) {
                                            Button(
                                                onClick = {
                                                    onAskAssistant("Review my preparedness plan and tell me the 5 most important things to do next. Be specific to my household.")
                                                },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = MaterialTheme.colorScheme.primary,
                                                    contentColor = MaterialTheme.colorScheme.onPrimary
                                                ),
                                                shape = RoundedCornerShape(10.dp),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("dashboard_ask_next_button")
                                            ) {
                                                Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("What next?", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                        if (showShoppingBtn) {
                                            OutlinedButton(
                                                onClick = onAddShortfallsToShopping,
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .testTag("dashboard_shortfalls_button")
                                            ) {
                                                Icon(Icons.Filled.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(modifier = Modifier.width(6.dp))
                                                Text("Shortfalls", maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 4. Exact 4-Tile KPI Stat Grid (Water, Food, Batteries, Cash)
            if (customizeSettings.showDashKpis) {
                item(key = "kpi_grid") {
                    val waterRatio = (metrics.waterDaysCovered / metrics.targetDays.toDouble()).coerceIn(0.0, 1.0)
                    val foodRatio = (metrics.foodDaysCovered / metrics.targetDays.toDouble()).coerceIn(0.0, 1.0)
                    val powerRatio = (metrics.powerScore ?: 0.0).coerceIn(0.0, 1.0)
                    val cashRatio = if (metrics.cashTarget <= 0.0) 0.0 else (metrics.cashHave / metrics.cashTarget).coerceIn(0.0, 1.0)
                    val waterCaption = if (householdSettings.isImperial) {
                        "${"%.1f".format(metrics.waterHaveL / 3.785)} gal of ${"%.1f".format(metrics.waterNeedL / 3.785)} gal"
                    } else {
                        "${metrics.waterHaveL.roundToInt()} L of ${metrics.waterNeedL.roundToInt()} L"
                    }

                    val tiles = buildList {
                        add(
                            KpiTileSpec(
                                label = "Water",
                                icon = Icons.Filled.WaterDrop,
                                iconTint = statusColors.blue,
                                value = "%.1f".format(metrics.waterDaysCovered),
                                unit = "days",
                                progress = waterRatio.toFloat(),
                                barColor = readyScoreColor(waterRatio),
                                caption = waterCaption,
                                testTag = "kpi_water_card",
                                onClick = { onNavigateSupplies(InventoryQuickFilter.ALL, "Water") }
                            )
                        )
                        add(
                            KpiTileSpec(
                                label = "Food",
                                icon = Icons.Filled.Restaurant,
                                iconTint = statusColors.warning,
                                value = "%.1f".format(metrics.foodDaysCovered),
                                unit = "days",
                                progress = foodRatio.toFloat(),
                                barColor = readyScoreColor(foodRatio),
                                caption = "${metrics.foodPerDayKcal.roundToInt()} kcal/day",
                                testTag = "kpi_food_card",
                                onClick = { onNavigateSupplies(InventoryQuickFilter.ALL, "Food") }
                            )
                        )
                        if (customizeSettings.isModuleVisible("power")) {
                            add(
                                KpiTileSpec(
                                    label = "Batteries",
                                    icon = Icons.Filled.BatteryChargingFull,
                                    iconTint = statusColors.ready,
                                    value = if (metrics.powerTotalCount == 0) "—" else "${metrics.powerReadyCount}",
                                    unit = if (metrics.powerTotalCount == 0) "" else "/ ${metrics.powerTotalCount} types",
                                    progress = powerRatio.toFloat(),
                                    barColor = readyScoreColor(metrics.powerScore),
                                    caption = if (metrics.powerTotalCount == 0) "Add devices to track" else metrics.batteryShortText,
                                    testTag = "kpi_power_card",
                                    onClick = { onNavigateRoute("power") }
                                )
                            )
                        }
                        if (customizeSettings.isModuleVisible("cash")) {
                            add(
                                KpiTileSpec(
                                    label = "Cash",
                                    icon = Icons.Filled.Payments,
                                    iconTint = MaterialTheme.colorScheme.primary,
                                    value = formatMoneyShort(metrics.cashHave, metrics.currency),
                                    unit = "",
                                    progress = cashRatio.toFloat(),
                                    barColor = readyScoreColor(if (metrics.cashTarget > 0) cashRatio else null),
                                    caption = "Goal ${formatMoneyShort(metrics.cashTarget, metrics.currency)}",
                                    testTag = "kpi_cash_card",
                                    onClick = { onNavigateRoute("cash") }
                                )
                            )
                        }
                    }

                    if (isWide) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            tiles.forEach { t -> KpiStatCard(t, Modifier.weight(1f)) }
                        }
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            tiles.chunked(2).forEach { rowTiles ->
                                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    rowTiles.forEach { t -> KpiStatCard(t, Modifier.weight(1f)) }
                                    if (rowTiles.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }

            // 5. Readiness by Area Card (Exact Ready 10-area grid)
            if (customizeSettings.showDashAreas && metrics.areas.isNotEmpty()) {
                item(key = "areas_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Readiness by area",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Weighted to water & food",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }

                            val cols = if (isWide) 3 else 2
                            metrics.areas.chunked(cols).forEach { rowAreas ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowAreas.forEach { area ->
                                        AreaTileCard(
                                            area = area,
                                            onClick = {
                                                when (area.route) {
                                                    "supplies_water" -> onNavigateSupplies(InventoryQuickFilter.ALL, "Water")
                                                    "supplies_food" -> onNavigateSupplies(InventoryQuickFilter.ALL, "Food")
                                                    else -> onNavigateRoute(area.route)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    repeat(cols - rowAreas.size) {
                                        Spacer(modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // 6. Scenarios Card
            if (customizeSettings.showDashScenarios && customizeSettings.isModuleVisible("scenarios")) {
                item(key = "scenarios_card") {
                ReadyCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Scenarios",
                                style = MaterialTheme.typography.titleLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            TextButton(onClick = { onNavigateRoute("scenarios") }) {
                                Text("All")
                                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(16.dp))
                            }
                        }

                        if (sortedScenarios.isEmpty()) {
                            Text(
                                text = "No scenarios yet. Add one to plan step-by-step response drills.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            sortedScenarios.take(5).forEachIndexed { idx, bundle ->
                                val sc = bundle.scenario
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable { onOpenScenario(sc.id) }
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Text(text = sc.icon.ifBlank { "⚠️" }, fontSize = 22.sp)
                                    Column(modifier = Modifier.weight(1f)) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = sc.name,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.weight(1f, fill = false)
                                            )
                                            if (sc.active) {
                                                ReadyBadge("CRISIS", ReadyTone.RED)
                                            }
                                        }
                                        Spacer(modifier = Modifier.height(4.dp))
                                        ReadyProgressBar(
                                            progress = bundle.progress,
                                            color = readyScoreColor(bundle.progress.toDouble()),
                                            height = 4.dp
                                        )
                                    }
                                    Text(
                                        text = "${(bundle.progress * 100).roundToInt()}%",
                                        fontFamily = SpaceGroteskFontFamily,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = readyScoreColor(bundle.progress.toDouble())
                                    )
                                }
                                if (idx < sortedScenarios.take(5).lastIndex) {
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                }
                            }
                        }
                    }
                }
            }
            }

            // 7. Alerts & Attention Card
            if (customizeSettings.showDashAlerts) {
                item(key = "alerts_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Needs attention",
                                    style = MaterialTheme.typography.titleLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                if (planAlerts.isNotEmpty()) {
                                    ReadyBadge(
                                        text = "${planAlerts.size}",
                                        tone = if (planAlerts.any { it.severity == "red" }) ReadyTone.RED else ReadyTone.YELLOW
                                    )
                                }
                            }

                            if (planAlerts.isEmpty()) {
                                Text(
                                    text = "All tracked supplies, medications, and tasks look good right now.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = statusColors.ready
                                )
                            } else {
                                planAlerts.take(8).forEachIndexed { idx, alert ->
                                    val dotColor = when (alert.severity) {
                                        "red" -> statusColors.critical
                                        "info" -> MaterialTheme.colorScheme.onSurfaceVariant
                                        else -> statusColors.warning
                                    }
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable {
                                                when (alert.route) {
                                                    "supplies_expiring" -> onNavigateSupplies(InventoryQuickFilter.EXPIRING, null)
                                                    "supplies_low" -> onNavigateSupplies(InventoryQuickFilter.LOW_STOCK, null)
                                                    else -> onNavigateRoute(alert.route)
                                                }
                                            }
                                            .padding(horizontal = 6.dp, vertical = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(dotColor)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = alert.title,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = alert.subtitle,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (idx < planAlerts.take(8).lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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

/** Who wrote something that was not read yet, with the latest of each conversation. A tap opens it. */
@Composable
private fun UnreadMessagesCard(chats: List<com.example.data.local.ChatInfo>, onOpen: (String) -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("dashboard_messages"), borderColor = MaterialTheme.colorScheme.primary) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Forum, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text("Unread messages", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                ReadyBadge(text = "${chats.sumOf { it.unread }}", tone = ReadyTone.RED)
            }
            chats.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpen(c.chat) }.testTag("dashboard_chat_${c.chat}").padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val family = c.chat == com.example.data.repository.Chats.FAMILY
                    Column(Modifier.weight(1f)) {
                        Text(if (family) "Family" else c.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        c.last?.let { m ->
                            Text((if (m.mine) "You: " else if (family) "${m.from}: " else "") + com.example.notifications.MessageNotifier.line(m), style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (chats.size > 1) ReadyBadge(text = "${c.unread}", tone = ReadyTone.RED)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = muted, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Official weather and emergency alerts and home sensors, worst first; one quiet line when there are none, or all were read. */
@Composable
private fun LiveAlertsCard(all: List<ReadyAlertItem>, quietText: String, onRead: (String) -> Unit, onOpen: () -> Unit) {
    val colors = LocalFieldsteadStatusColors.current
    @Composable
    fun tint(severity: String?) = when (severity) {
        "red" -> colors.critical
        "yellow" -> colors.warning
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val (read, alerts) = all.partition { it.read }
    val readText = when (read.size) {
        0 -> null
        1 -> "Read, still on: ${read[0].title}"
        else -> "${read.size} read alerts are still on"
    }
    if (alerts.isEmpty()) {
        ReadyCard(modifier = Modifier.fillMaxWidth().testTag("dashboard_alerts"), cornerRadius = 14.dp, onClick = onOpen) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Filled.Campaign, contentDescription = null, tint = tint(null), modifier = Modifier.size(18.dp))
                Text(readText ?: quietText, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = tint(null), modifier = Modifier.size(18.dp))
            }
        }
        return
    }
    val worst = listOf("red", "yellow").firstOrNull { s -> alerts.any { it.severity == s } }
    ReadyCard(
        modifier = Modifier.fillMaxWidth().testTag("dashboard_alerts"),
        borderColor = if (worst == null) MaterialTheme.colorScheme.outlineVariant else tint(worst), onClick = onOpen
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Filled.Campaign, contentDescription = null, tint = tint(worst), modifier = Modifier.size(20.dp))
                Text("Alerts", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface)
                ReadyBadge(text = "${alerts.size}", tone = if (worst == "red") ReadyTone.RED else ReadyTone.YELLOW)
            }
            alerts.forEach { a ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(8.dp).clip(CircleShape).background(tint(a.severity)))
                    Column(Modifier.weight(1f)) {
                        Text(a.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(a.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    if (a.readKey.isNotEmpty()) IconButton(onClick = { onRead(a.readKey) }) {
                        Icon(Icons.Filled.Done, contentDescription = "Mark as read: ${a.title}", tint = tint(null), modifier = Modifier.size(20.dp))
                    }
                }
            }
            if (readText != null) Text(readText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HeroTextAndActions(
    greeting: String,
    title: String,
    subtitle: String,
    showAssistant: Boolean,
    showShortfalls: Boolean,
    onAskNext: () -> Unit,
    onAddShortfalls: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = greeting,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (showAssistant || showShortfalls) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (showAssistant) {
                    Button(
                        onClick = onAskNext,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        ),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.testTag("dashboard_ask_next_button")
                    ) {
                        Icon(Icons.Filled.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("What should I do next?")
                    }
                }
                if (showShortfalls) {
                    OutlinedButton(
                        onClick = onAddShortfalls,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.testTag("dashboard_shortfalls_button")
                    ) {
                        Icon(Icons.Filled.ShoppingCart, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Shortfalls → shopping")
                    }
                }
            }
        }
    }
}

private data class KpiTileSpec(
    val label: String,
    val icon: ImageVector,
    val iconTint: Color,
    val value: String,
    val unit: String,
    val progress: Float,
    val barColor: Color,
    val caption: String,
    val testTag: String,
    val onClick: () -> Unit
)

@Composable
private fun KpiStatCard(
    spec: KpiTileSpec,
    modifier: Modifier = Modifier
) {
    ReadyCard(
        onClick = spec.onClick,
        modifier = modifier.testTag(spec.testTag)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = spec.icon,
                    contentDescription = null,
                    tint = spec.iconTint,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = spec.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    text = spec.value,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 24.sp,
                    lineHeight = 26.sp,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (spec.unit.isNotBlank()) {
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = spec.unit,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }
            ReadyProgressBar(progress = spec.progress, color = spec.barColor, height = 5.dp)
            Text(
                text = spec.caption,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun AreaTileCard(
    area: ReadyAreaMetric,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val (icon, tone) = areaIconAndTone(area.key)
    val pctText = area.score?.let { "${(it * 100.0).roundToInt()}%" } ?: "—"
    val scoreColor = readyScoreColor(area.score)

    ReadyCard(
        elevatedSurface = true,
        cornerRadius = 14.dp,
        onClick = onClick,
        modifier = modifier.testTag("area_tile_${area.key}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ReadyIconTile(icon = icon, tone = tone, size = 30.dp, iconSize = 16.dp, cornerRadius = 8.dp)
                Text(
                    text = area.label,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = pctText,
                    fontFamily = SpaceGroteskFontFamily,
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = scoreColor
                )
            }
            ReadyProgressBar(
                progress = (area.score ?: 0.0).toFloat(),
                color = scoreColor,
                height = 5.dp
            )
            Text(
                text = area.detail,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

private fun areaIconAndTone(key: String): Pair<ImageVector, ReadyTone> = when (key) {
    "water" -> Icons.Filled.WaterDrop to ReadyTone.BLUE
    "food" -> Icons.Filled.Restaurant to ReadyTone.YELLOW
    "plans" -> Icons.Filled.Warning to ReadyTone.RED
    "kits" -> Icons.Filled.Backpack to ReadyTone.GREEN
    "documents" -> Icons.Filled.Description to ReadyTone.ACCENT
    "comms" -> Icons.Filled.Radio to ReadyTone.BLUE
    "power" -> Icons.Filled.BatteryChargingFull to ReadyTone.YELLOW
    "cash" -> Icons.Filled.Payments to ReadyTone.GREEN
    "maintenance" -> Icons.Filled.CalendarMonth to ReadyTone.ACCENT
    "skills" -> Icons.Filled.School to ReadyTone.BLUE
    else -> Icons.Filled.Warning to ReadyTone.NEUTRAL
}

private fun readyVerdict(score: Double): Pair<String, String> = when {
    score >= 0.80 -> "Solid shape" to "Core reserves and plans are in strong order. Keep rotating perishables and drilling scenarios."
    score >= 0.55 -> "Getting there" to "You have real foundations in place. Closing the top gaps below will push you into solid shape."
    score >= 0.25 -> "Good start" to "Focus on water, food calories, and one core go-bag first for the biggest jump in readiness."
    else -> "Let's build your plan" to "Start with drinking water, basic food, and your household contacts — everything works offline."
}

private fun timeGreeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    return when {
        hour < 12 -> "Good morning"
        hour < 18 -> "Good afternoon"
        else -> "Good evening"
    }
}

private fun formatMoneyShort(amount: Double, currency: String): String {
    val sym = when (currency.uppercase()) {
        "USD", "CAD", "AUD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        else -> "$currency "
    }
    return "$sym${amount.roundToInt()}"
}


/** "3 h 20 min" since a scenario's activated_at; null if unknown. */
private fun crisisElapsed(activatedAt: String?, now: Long): String? {
    if (activatedAt.isNullOrBlank()) return null
    val t = listOf("yyyy-MM-dd'T'HH:mm:ss.SSSX", "yyyy-MM-dd'T'HH:mm:ssX").firstNotNullOfOrNull { p ->
        runCatching { java.text.SimpleDateFormat(p, java.util.Locale.US).parse(activatedAt.trim())?.time }.getOrNull()
    } ?: return null
    val mins = ((now - t) / 60_000L).coerceAtLeast(0L)
    return when {
        mins < 60 -> "$mins min"
        mins < 48 * 60 -> "${mins / 60} h ${mins % 60} min"
        else -> "${mins / 1440} d ${(mins % 1440) / 60} h"
    }
}
