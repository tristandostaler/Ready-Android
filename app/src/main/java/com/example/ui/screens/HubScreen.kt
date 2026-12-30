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
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.data.local.CustomizeSettings
import com.example.data.local.FamilySharing
import com.example.data.local.HouseholdSettings
import com.example.data.local.ServerConfig
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.ROUTE_SERVER_SETTINGS
import com.example.ui.ReadyMenuCounts
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.SyncStatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.components.readyAmbientBackground
import com.example.ui.readyMenuGroups

/**
 * Exact Ready `More.tsx` grouped navigation directory + live offline sync card.
 */
@Composable
fun HubScreen(
    householdSettings: HouseholdSettings,
    customizeSettings: CustomizeSettings = CustomizeSettings(),
    serverConfig: ServerConfig,
    syncStatus: SyncStatusSnapshot,
    menuCounts: ReadyMenuCounts,
    onSyncNow: () -> Unit,
    sharing: FamilySharing = FamilySharing(),
    onSharing: (Boolean) -> Unit = {},
    onOpen: (route: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val groups = readyMenuGroups(customizeSettings, menuCounts)
    val onOpenSettingsAi = { onOpen(ROUTE_SERVER_SETTINGS) }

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

            if (sharing.any) item(key = "more_family_sharing") { FamilySharingCard(sharing, onSharing) }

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
                                            .clickable { onOpen(row.route) }
                                            .padding(horizontal = 14.dp, vertical = 12.dp)
                                            .testTag("more_${row.route}"),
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
                                        if (row.alerts > 0) {
                                            ReadyBadge(text = "${row.alerts}", tone = ReadyTone.RED)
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
