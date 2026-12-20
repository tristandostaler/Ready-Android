package com.example.ui.screens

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Calculate
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.School
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.CustomizeSettings
import com.example.data.local.HouseholdSettings
import com.example.data.local.ServerConfig
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.SyncStatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.components.readyAmbientBackground

private data class MoreNavRow(
    val label: String,
    val subtitle: String?,
    val icon: ImageVector,
    val tone: ReadyTone,
    val badgeText: String? = null,
    val badgeTone: ReadyTone = ReadyTone.RED,
    val testTag: String,
    val onClick: () -> Unit
)

/**
 * Exact Ready `More.tsx` grouped navigation directory + live offline sync card.
 */
@Composable
fun HubScreen(
    householdSettings: HouseholdSettings,
    customizeSettings: CustomizeSettings = CustomizeSettings(),
    serverConfig: ServerConfig,
    syncStatus: SyncStatusSnapshot,
    scenarioCount: Int,
    openTaskCount: Int,
    overdueTaskCount: Int,
    expiredSupplyCount: Int,
    contactCount: Int,
    radioCount: Int,
    memberCount: Int,
    medicationCount: Int,
    documentCount: Int,
    cashCount: Int,
    skillCount: Int,
    powerCount: Int,
    vehicleCount: Int = 0,
    waypointCount: Int = 0,
    historyCount: Int = 0,
    onSyncNow: () -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenSupplies: () -> Unit,
    onOpenLists: () -> Unit,
    onOpenScenarios: () -> Unit,
    onOpenHousehold: () -> Unit,
    onOpenComms: () -> Unit,
    onOpenVehicles: () -> Unit,
    onOpenDocuments: () -> Unit,
    onOpenPower: () -> Unit,
    onOpenCash: () -> Unit,
    onOpenShopping: () -> Unit,
    onOpenTasks: () -> Unit,
    onOpenSkills: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenFieldTools: () -> Unit,
    onOpenManuals: () -> Unit = {},
    onOpenMaps: () -> Unit = {},
    onOpenCustomizeData: () -> Unit = {},
    onOpenAssistant: () -> Unit,
    onOpenSettingsAi: () -> Unit,
    modifier: Modifier = Modifier
) {
    val groups = listOf(
        "Overview" to listOf(
            MoreNavRow("Dashboard", null, Icons.Filled.Dashboard, ReadyTone.ACCENT, testTag = "more_dashboard", onClick = onOpenDashboard),
            MoreNavRow("Global search", "Search supplies, plans, meds, radio & guides", Icons.Filled.Search, ReadyTone.BLUE, testTag = "more_global_search", onClick = onOpenGlobalSearch)
        ),
        "Plan" to buildList {
            if (customizeSettings.isModuleVisible("scenarios")) {
                add(MoreNavRow("Scenarios", "$scenarioCount plans", Icons.Filled.Warning, ReadyTone.RED, testTag = "more_scenarios", onClick = onOpenScenarios))
            }
            if (customizeSettings.isModuleVisible("household")) {
                add(MoreNavRow("Household", "$memberCount members · $medicationCount meds", Icons.Filled.Groups, ReadyTone.BLUE, testTag = "hub_household_card", onClick = onOpenHousehold))
            }
            if (customizeSettings.isModuleVisible("comms")) {
                add(MoreNavRow("Comms & radio", "$contactCount contacts · $radioCount channels", Icons.Filled.Radio, ReadyTone.BLUE, testTag = "hub_comms_card", onClick = onOpenComms))
            }
            add(MoreNavRow("Offline maps", "Home, meeting points, waypoints & offline maps", Icons.Filled.Map, ReadyTone.GREEN, testTag = "more_maps", onClick = onOpenMaps))
            add(MoreNavRow("Vehicles & routes", "$vehicleCount vehicles · $waypointCount waypoints", Icons.Filled.DirectionsCar, ReadyTone.GREEN, testTag = "more_vehicles_routes", onClick = onOpenVehicles))
        },
        "Stock" to buildList {
            add(
                MoreNavRow(
                    label = "Supplies",
                    subtitle = null,
                    icon = Icons.Filled.Inventory2,
                    tone = ReadyTone.ACCENT,
                    badgeText = if (expiredSupplyCount > 0) "$expiredSupplyCount" else null,
                    testTag = "more_supplies",
                    onClick = onOpenSupplies
                )
            )
            add(MoreNavRow("Lists & kits", "Go-bags & checklists", Icons.Filled.Checklist, ReadyTone.GREEN, testTag = "more_lists", onClick = onOpenLists))
            if (customizeSettings.isModuleVisible("documents")) {
                add(MoreNavRow("Documents & Binder PDF", "$documentCount tracked · offline vault", Icons.Filled.Description, ReadyTone.ACCENT, testTag = "hub_docs_cash_card", onClick = onOpenDocuments))
            }
            add(MoreNavRow("Manuals & warranties", "Equipment manuals, receipts & warranties", Icons.Filled.MenuBook, ReadyTone.BLUE, testTag = "more_manuals", onClick = onOpenManuals))
            if (customizeSettings.isModuleVisible("power")) {
                add(MoreNavRow("Power & batteries", "$powerCount tracked · generators & loads", Icons.Filled.BatteryChargingFull, ReadyTone.YELLOW, testTag = "more_power", onClick = onOpenPower))
            }
            if (customizeSettings.isModuleVisible("cash")) {
                add(MoreNavRow("Cash", "$cashCount stashes", Icons.Filled.Payments, ReadyTone.GREEN, testTag = "more_cash", onClick = onOpenCash))
            }
            if (customizeSettings.isModuleVisible("shopping")) {
                add(MoreNavRow("Shopping", "Shortfalls & restock list", Icons.Filled.ShoppingCart, ReadyTone.ACCENT, testTag = "more_shopping", onClick = onOpenShopping))
            }
        },
        "Maintain" to buildList {
            if (customizeSettings.isModuleVisible("tasks")) {
                add(
                    MoreNavRow(
                        label = "Tasks",
                        subtitle = "$openTaskCount open",
                        icon = Icons.Filled.CalendarMonth,
                        tone = ReadyTone.ACCENT,
                        badgeText = if (overdueTaskCount > 0) "$overdueTaskCount" else null,
                        testTag = "hub_tasks_card",
                        onClick = onOpenTasks
                    )
                )
            }
            if (customizeSettings.isModuleVisible("skills")) {
                add(MoreNavRow("Skills", "$skillCount logged", Icons.Filled.School, ReadyTone.BLUE, testTag = "more_skills", onClick = onOpenSkills))
            }
        },
        "Tools" to buildList {
            if (customizeSettings.isModuleVisible("tools")) {
                add(MoreNavRow("Field tools & guides", "Offline manuals, cards & calculators", Icons.Filled.Calculate, ReadyTone.GREEN, testTag = "more_tools", onClick = onOpenFieldTools))
            }
            add(MoreNavRow("Dropdowns, defaults & templates", "Customize the choices the household uses", Icons.Filled.Tune, ReadyTone.NEUTRAL, testTag = "more_customize_data", onClick = onOpenCustomizeData))
            add(MoreNavRow("Activity & undo history", "$historyCount recent changes", Icons.Filled.History, ReadyTone.NEUTRAL, testTag = "more_activity_history", onClick = onOpenHistory))
            if (customizeSettings.showAssistant) {
                add(MoreNavRow("Ready Assistant", "Hub DeepSeek or Local AI", Icons.Filled.AutoAwesome, ReadyTone.ACCENT, testTag = "more_assistant", onClick = onOpenAssistant))
            }
            add(MoreNavRow("Customize & Settings", "Theme, modules, backup, server sync & AI", Icons.Filled.Settings, ReadyTone.NEUTRAL, testTag = "hub_server_settings_card", onClick = onOpenSettingsAi))
        }
    ).filter { it.second.isNotEmpty() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 840.dp),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item(key = "more_household_sync") {
                ReadyCard(
                    onClick = onOpenSettingsAi,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = householdSettings.householdName,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = if (serverConfig.isConfigured) {
                                        val syncedAt = if (syncStatus.lastSyncedAtMillis > 0L) {
                                            " · Synced ${formatTimeShort(syncStatus.lastSyncedAtMillis)}"
                                        } else ""
                                        "${serverConfig.displayEndpoint}$syncedAt"
                                    } else {
                                        "Standalone offline mode — tap to connect Ready Hub or AI"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            SyncStatusBadge(syncStatus = syncStatus, onClick = onOpenSettingsAi)
                        }
                        if (serverConfig.isConfigured) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End
                            ) {
                                TextButton(
                                    onClick = onSyncNow,
                                    modifier = Modifier.testTag("hub_sync_now_button")
                                ) {
                                    Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Sync now")
                                }
                            }
                        }
                    }
                }
            }

            groups.forEach { (groupTitle, rows) ->
                item(key = "group_$groupTitle") {
                    Column {
                        Text(
                            text = groupTitle.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            letterSpacing = 1.0.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 4.dp, bottom = 8.dp)
                        )
                        ReadyCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                rows.forEachIndexed { idx, row ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable(onClick = row.onClick)
                                            .padding(horizontal = 14.dp, vertical = 12.dp)
                                            .testTag(row.testTag),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                                    ) {
                                        ReadyIconTile(
                                            icon = row.icon,
                                            tone = row.tone,
                                            size = 34.dp,
                                            iconSize = 17.dp,
                                            cornerRadius = 9.dp
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = row.label,
                                                style = MaterialTheme.typography.titleSmall,
                                                color = MaterialTheme.colorScheme.onSurface
                                            )
                                            if (!row.subtitle.isNullOrBlank()) {
                                                Text(
                                                    text = row.subtitle,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                                )
                                            }
                                        }
                                        if (row.badgeText != null) {
                                            ReadyBadge(text = row.badgeText, tone = row.badgeTone)
                                        }
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    if (idx < rows.lastIndex) {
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
