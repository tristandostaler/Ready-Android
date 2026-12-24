package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.data.model.HubAlerts
import com.example.data.model.OfficialAlert
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors

/** Official weather alerts and Home Assistant sensors: what the Hub last said, readable away from home. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AlertsScreen(
    /** Null while loading. */
    alerts: HubAlerts?,
    /** The Hub's setting: "off", "us" or "ca". */
    source: String,
    hasHome: Boolean,
    hasHub: Boolean,
    checking: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onChooseSource: (String) -> Unit,
    onOpenRoute: (String) -> Unit
) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Scaffold(
        modifier = Modifier.fillMaxSize().readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Alerts", onBack) }
    ) { inner ->
        Box(modifier = Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (!hasHub) {
                    item(key = "no_hub") {
                        ReadyCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text("These alerts come from a Ready Hub", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "The Hub follows the National Weather Service or Environment Canada for your home, and the sensors you link from Home Assistant.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = muted
                                )
                                Button(onClick = { onOpenRoute("settings") }, shape = RoundedCornerShape(10.dp)) { Text("Connect a Hub") }
                            }
                        }
                    }
                    return@LazyColumn
                }
                if (alerts == null) return@LazyColumn

                item(key = "checked") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val now = System.currentTimeMillis()
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                if (alerts.fetchedAt == 0L) "Not received from your Hub yet" else "From your Hub ${HubAlerts.ageText(now - alerts.fetchedAt)} ago",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (alerts.fetchedAt != 0L && alerts.isOld(now)) {
                                Text(
                                    "Your Hub has been out of reach since. There may be newer alerts.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = LocalFieldsteadStatusColors.current.warning
                                )
                            }
                        }
                        OutlinedButton(onClick = onRefresh, enabled = !checking, shape = RoundedCornerShape(10.dp)) { Text("Check now") }
                    }
                    if (checking) LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                }

                item(key = "official_head") {
                    Text("Official alerts", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                }
                items(alerts.official) { OfficialAlertCard(it) }
                item(key = "official_state") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val checkedAt = alerts.officialAt?.let { " (checked ${HubAlerts.timeText(it)})" }.orEmpty()
                            val line = when {
                                source == "off" -> "Off. Choose the service that covers your home."
                                !hasHome -> "Set your home on the map first: alerts are for that place."
                                alerts.officialError.isNotBlank() -> alerts.officialError
                                alerts.officialAt == null -> "Waiting for the first answer."
                                alerts.official.isEmpty() -> "No alerts for your home$checkedAt."
                                else -> "From ${alerts.source}$checkedAt."
                            }
                            Text(line, style = MaterialTheme.typography.bodyMedium)
                            if (source != "off" && !hasHome) {
                                OutlinedButton(onClick = { onOpenRoute("maps") }, shape = RoundedCornerShape(10.dp)) { Text("Open the map") }
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("off" to "Off", "us" to "United States", "ca" to "Canada").forEach { (value, label) ->
                                    FilterChip(selected = source == value, enabled = !checking, onClick = { if (source != value) onChooseSource(value) }, label = { Text(label) })
                                }
                            }
                            Text(
                                "Your Hub sends your home location, rounded to about 1 km, to the National Weather Service or Environment Canada. This applies to the whole household.",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted
                            )
                        }
                    }
                }

                item(key = "sensors") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Home sensors", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                        alerts.sensors.forEach { a ->
                            ReadyCard(modifier = Modifier.fillMaxWidth(), borderColor = levelColor(a.level)) {
                                Text(a.text, modifier = Modifier.padding(14.dp), style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        ReadyCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (alerts.readings.isEmpty()) {
                                    Text(
                                        if (alerts.homeAssistant) "No sensors linked. In the Hub's Settings, under Home Assistant, link a freezer, tank, barometer or grid sensor."
                                        else "Your Hub is not linked to Home Assistant. You can link it in the Hub's Settings to follow a freezer, a tank, the air pressure or the power grid.",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = muted
                                    )
                                }
                                alerts.readings.forEach { r ->
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(r.label, style = MaterialTheme.typography.bodyMedium)
                                            r.readAt?.let { Text("Changed ${HubAlerts.timeText(it)}", style = MaterialTheme.typography.bodySmall, color = muted) }
                                        }
                                        Text(
                                            if (r.ok && r.value.isNotBlank()) r.value else "No reading",
                                            style = MaterialTheme.typography.titleSmall,
                                            color = if (r.ok) MaterialTheme.colorScheme.onSurface else muted
                                        )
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

@Composable
private fun levelColor(level: String): Color = when (level) {
    "danger" -> LocalFieldsteadStatusColors.current.critical
    "warn" -> LocalFieldsteadStatusColors.current.warning
    else -> MaterialTheme.colorScheme.outlineVariant
}

@Composable
private fun OfficialAlertCard(alert: OfficialAlert) {
    var open by rememberSaveable(alert.id) { mutableStateOf(false) }
    ReadyCard(modifier = Modifier.fillMaxWidth(), borderColor = levelColor(alert.level), onClick = { open = !open }) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(alert.event, style = MaterialTheme.typography.titleSmall)
            val where = listOfNotNull(alert.area.takeIf { it.isNotBlank() }, alert.endsAt?.let { "until ${HubAlerts.timeText(it)}" })
            if (where.isNotEmpty()) Text(where.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (open) {
                Text(alert.text.ifBlank { alert.headline }, style = MaterialTheme.typography.bodyMedium)
                if (alert.url.isNotBlank()) {
                    Text("Source: ${alert.url}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                TextButton(onClick = { open = true }, contentPadding = PaddingValues(0.dp)) { Text("Read it") }
            }
        }
    }
}
