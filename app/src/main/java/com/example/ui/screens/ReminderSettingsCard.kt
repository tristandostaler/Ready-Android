package com.example.ui.screens

import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.data.local.ReminderSettings
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone

@Composable
private fun Toggle(title: String, detail: String?, on: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (!detail.isNullOrBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = on, onCheckedChange = onChange, modifier = Modifier.testTag("remind_$tag"))
    }
}

@Composable
private fun Heading(text: String) =
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/**
 * Settings → Reminders & notifications. [generatorRuns]: each generator's name and how often it is to be test-run.
 * [onEnable], [onTest] and [onTestAlert] see to Android's notification permission first.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReminderSettingsCard(
    settings: ReminderSettings,
    expiryWarnDays: Int,
    generatorRuns: List<Pair<String, String>>,
    hasHub: Boolean,
    onEnable: (Boolean) -> Unit,
    onSave: (ReminderSettings) -> Unit,
    onTest: () -> Unit,
    onTestAlert: () -> Unit = {}
) {
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("settings_reminders_card")) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ReadyIconTile(Icons.Filled.NotificationsActive, ReadyTone.ACCENT)
                Column(Modifier.weight(1f)) {
                    Text("Reminders & notifications", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "What needs attention in your plan, even offline, and weather, emergency and home sensor alerts.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(checked = settings.enabled, onCheckedChange = onEnable, modifier = Modifier.testTag("reminders_enable_switch"))
            }

            if (settings.enabled) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Heading("YOUR PLAN")
                Toggle("Expired & expiring supplies", "$expiryWarnDays days ahead", settings.notifyExpiringSupplies, "supplies") { onSave(settings.copy(notifyExpiringSupplies = it)) }
                Toggle("Supplies below target", null, settings.notifyLowStock, "low") { onSave(settings.copy(notifyLowStock = it)) }
                Toggle("Medications", "Running low, expired or expiring", settings.notifyMedications, "medications") { onSave(settings.copy(notifyMedications = it)) }
                Toggle("Tasks & drills", "Overdue, or due within 3 days", settings.notifyOverdueTasks, "tasks") { onSave(settings.copy(notifyOverdueTasks = it)) }
                Toggle(
                    "Generator test runs",
                    when (generatorRuns.size) {
                        0 -> "As often as your recurring task for it, or the generator itself, says"
                        1 -> generatorRuns[0].second
                        else -> generatorRuns.joinToString("\n") { "${it.first}: ${it.second}" }
                    },
                    settings.notifyGeneratorExercise, "generators"
                ) { onSave(settings.copy(notifyGeneratorExercise = it)) }
                Toggle("Power stations", "Low, or due for a top-up", settings.notifyPowerStations, "stations") { onSave(settings.copy(notifyPowerStations = it)) }
                Toggle("Kit inspections", "Not inspected for 6 months", settings.notifyKits, "kits") { onSave(settings.copy(notifyKits = it)) }
                Toggle("Warranties", "Ending within 30 days", settings.notifyWarranties, "warranties") { onSave(settings.copy(notifyWarranties = it)) }
                Toggle("Vehicle fuel", "Below 25%", settings.notifyVehicles, "vehicles") { onSave(settings.copy(notifyVehicles = it)) }
                Text("Remind me of these", style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(12 to "Every 12h", 24 to "Daily", 48 to "Every 2d", 168 to "Weekly").forEach { (hours, label) ->
                        FilterChip(selected = settings.intervalHours == hours, onClick = { onSave(settings.copy(intervalHours = hours)) }, label = { Text(label) })
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Heading("ALERTS")
                Text(
                    if (hasHub && settings.instantAlerts) "Notified as soon as your Hub knows, while the phone can reach it. Weather statements and alerts for where you are: about every 15 minutes."
                    else "Checked about every 15 minutes, whatever is chosen above." + if (hasHub) "" else " Home sensors need a Ready Hub (Settings → Server).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Toggle(
                    "Weather & emergency alerts",
                    "Warnings, watches, advisories and, more quietly, statements. " +
                        if (settings.positionAlerts) "For home and where you are. Choose on the Alerts page." else "For home. The Alerts page can add where you are.",
                    settings.notifyHubAlerts, "weather"
                ) { onSave(settings.copy(notifyHubAlerts = it)) }
                if (hasHub) {
                    Toggle("Home sensors", "Water leak, smoke, freezer, power outage…", settings.notifySensorAlerts, "sensors") { onSave(settings.copy(notifySensorAlerts = it)) }
                    if (settings.notifyHubAlerts || settings.notifySensorAlerts) {
                        Toggle(
                            "Instant alerts",
                            "Stays connected to your Hub (1.48 or later) to notify within seconds. Uses more battery, and Android shows a permanent notification, which you can hide.",
                            settings.instantAlerts, "instant"
                        ) { onSave(settings.copy(instantAlerts = it)) }
                    }
                }
                if (settings.notifyHubAlerts || (hasHub && settings.notifySensorAlerts)) {
                    BatteryNote()
                    OutlinedButton(onClick = onTestAlert, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag("alerts_test_button")) {
                        Text("Send a test alert")
                    }
                }
            }

            OutlinedButton(onClick = onTest, shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth().testTag("reminders_test_now_button")) {
                Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Check & send a test reminder now")
            }
        }
    }
}

/** Android can hold back the checks, and cut the connection, of an app it is saving battery on. */
@Composable
private fun BatteryNote() {
    val context = LocalContext.current
    val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    if (power == null || power.isIgnoringBatteryOptimizations(context.packageName)) return
    Column {
        Text(
            "Android can delay alerts while the phone sleeps. To avoid that, set Ready to \"Unrestricted\" or \"Not optimized\" in Android's battery settings.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        TextButton(onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }) { Text("Open battery settings") }
    }
}
