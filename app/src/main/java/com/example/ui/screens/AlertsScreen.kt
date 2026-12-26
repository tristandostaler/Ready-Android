package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.example.data.local.PhonePosition
import com.example.data.model.HubAlerts
import com.example.data.model.OfficialAlert
import com.example.data.model.PlaceAlerts
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors

/** Official alerts for home and where the phone is, and Home Assistant sensors: the last answers, readable offline. */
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
    onOpenRoute: (String) -> Unit,
    /** Whether these alerts also notify. */
    notifies: Boolean = true,
    onFollowPosition: (Boolean) -> Unit = {},
    /** Marks an alert, by its readKey, as read or unread. */
    onRead: (String, Boolean) -> Unit = { _, _ -> }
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
                if (alerts == null) return@LazyColumn

                item(key = "checked") {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        val now = System.currentTimeMillis()
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                when {
                                    !hasHub -> "Asked from this phone"
                                    alerts.fetchedAt == 0L -> "Not received from your Hub yet"
                                    else -> "From your Hub ${HubAlerts.ageText(now - alerts.fetchedAt)} ago"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                            if (hasHub && alerts.fetchedAt != 0L && alerts.isOld(now)) {
                                Text(
                                    "Your Hub has been out of reach since. This phone asks about the weather itself, but home sensors may have changed.",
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
                items(alerts.official.sortedBy { alerts.isRead(it) }) { a -> OfficialAlertCard(a, showPlace = alerts.here != null, read = alerts.isRead(a)) { onRead(a.readKey, it) } }
                item(key = "official_state") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val checkedAt = alerts.officialAt?.let { " (checked ${HubAlerts.timeText(it)})" }.orEmpty()
                            val line = when {
                                source == "off" -> "Off. Choose the service that covers your home."
                                !hasHome -> "Set your home on the map first: alerts are for that place."
                                alerts.officialError.isNotBlank() -> alerts.officialError
                                alerts.officialAt == null -> "Waiting for the first answer."
                                alerts.official.none { it.home } -> "No alerts for your home$checkedAt."
                                else -> "From ${alerts.source}$checkedAt."
                            }
                            Text("Home", style = MaterialTheme.typography.titleSmall)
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
                                if (hasHub) "Your Hub sends your home location, rounded to about 1 km, to the National Weather Service or Environment Canada. This applies to the whole household. When the Hub is out of reach, this phone asks instead."
                                else "This phone sends your home location, rounded to about 1 km, to the National Weather Service or Environment Canada.",
                                style = MaterialTheme.typography.bodySmall,
                                color = muted
                            )
                        }
                    }
                }

                item(key = "here_state") { WhereYouAreCard(alerts.here, notifies, checking, onFollowPosition) { onOpenRoute("settings") } }

                item(key = "sensors") {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Home sensors", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
                        alerts.sensors.sortedBy { alerts.isRead(it) }.forEach { a ->
                            val read = alerts.isRead(a)
                            ReadyCard(modifier = Modifier.fillMaxWidth(), borderColor = levelColor(if (read) "read" else a.level)) {
                                Column(Modifier.padding(14.dp)) {
                                    Text(a.text, style = MaterialTheme.typography.bodyMedium, color = if (read) muted else MaterialTheme.colorScheme.onSurface)
                                    ReadButton(read) { onRead(a.readKey, it) }
                                }
                            }
                        }
                        ReadyCard(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                if (alerts.readings.isEmpty()) {
                                    Text(
                                        if (!hasHub) "A water leak, a warm freezer or a power cut: these come from Home Assistant through a Ready Hub (Settings → Server)."
                                        else if (alerts.homeAssistant) "No sensors linked. In the Hub's Settings, under Home Assistant, link a freezer, tank, barometer or grid sensor."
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

/** "Alerts where I am": its switch, what the services said, and what Android still has to allow. */
@Composable
private fun WhereYouAreCard(here: PlaceAlerts?, notifies: Boolean, checking: Boolean, onFollow: (Boolean) -> Unit, onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    var allowed by remember { mutableStateOf(PhonePosition.allowed(context)) }
    var always by remember { mutableStateOf(PhonePosition.allowedInBackground(context)) }
    var refused by rememberSaveable { mutableStateOf(false) }
    fun look() {
        allowed = PhonePosition.allowed(context)
        always = PhonePosition.allowedInBackground(context)
    }
    // It can also be changed in Android's settings.
    LifecycleResumeEffect(Unit) {
        look()
        onPauseOrDispose { }
    }
    val askPosition = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        look()
        refused = !allowed
        if (allowed) onFollow(true)
    }
    val askAlways = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        look()
        refused = !it
    }
    fun ask() = askPosition.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    val on = here != null

    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Where you are", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                Switch(
                    checked = on, enabled = !checking, modifier = Modifier.testTag("alerts_here_switch"),
                    onCheckedChange = { if (!it) onFollow(false) else if (allowed) onFollow(true) else ask() }
                )
            }
            if (here != null) {
                val now = System.currentTimeMillis()
                Text(
                    when {
                        !allowed -> "Ready may not use this phone's location."
                        here.error.isNotEmpty() -> here.error
                        here.at == null -> "Waiting for the first answer."
                        here.items.none { it.endsAt == null || it.endsAt > now } -> "No alerts where you are (checked ${HubAlerts.timeText(here.at)})."
                        else -> "From ${here.source} (checked ${HubAlerts.timeText(here.at)})."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                if (here.fixAt != null && now - here.fixAt > 60 * 60_000L) {
                    Text("For where you were ${HubAlerts.ageText(now - here.fixAt)} ago.", style = MaterialTheme.typography.bodySmall, color = LocalFieldsteadStatusColors.current.warning)
                }
                if (!allowed) OutlinedButton(onClick = { ask() }, shape = RoundedCornerShape(10.dp)) { Text("Allow location") }
                else if (!always) {
                    Text(
                        "Ready only sees where you are while it is open. To be alerted on the road, allow location \"all the time\". It then looks about every 15 minutes.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    OutlinedButton(
                        onClick = { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) askAlways.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION) },
                        shape = RoundedCornerShape(10.dp)
                    ) { Text("Allow all the time") }
                }
                if (!notifies) {
                    Text("Notifications are off: alerts only show here and on the dashboard.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onOpenSettings, shape = RoundedCornerShape(10.dp)) { Text("Turn on notifications") }
                }
            }
            if (refused && !always) {
                // After two refusals Android no longer asks.
                TextButton(onClick = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))) }
                }, contentPadding = PaddingValues(0.dp)) { Text("Change it in Android's settings") }
            }
            Text(
                "Follows you, in the United States and Canada. This phone sends its position, rounded to about 1 km, to the National Weather Service or Environment Canada, and never to your Hub. This applies to this phone only.",
                style = MaterialTheme.typography.bodySmall,
                color = muted
            )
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
private fun ReadButton(read: Boolean, onRead: (Boolean) -> Unit) =
    TextButton(onClick = { onRead(!read) }) { Text(if (read) "Mark as unread" else "Mark as read") }

@Composable
private fun OfficialAlertCard(alert: OfficialAlert, showPlace: Boolean, read: Boolean, onRead: (Boolean) -> Unit) {
    var open by rememberSaveable(alert.id, alert.key) { mutableStateOf(false) }
    ReadyCard(modifier = Modifier.fillMaxWidth(), borderColor = levelColor(if (read) "read" else alert.level), onClick = { open = !open }) {
        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(alert.event, style = MaterialTheme.typography.titleSmall, color = if (read) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            val where = listOfNotNull(alert.placeText.takeIf { showPlace }, alert.area.takeIf { it.isNotBlank() }, alert.endsAt?.let { "until ${HubAlerts.timeText(it)}" })
            if (where.isNotEmpty()) Text(where.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (open) {
                Text(alert.text.ifBlank { alert.headline }, style = MaterialTheme.typography.bodyMedium)
                if (alert.url.isNotBlank()) {
                    Text("Source: ${alert.url}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Row {
                if (!open) TextButton(onClick = { open = true }) { Text("Read it") }
                ReadButton(read, onRead)
            }
        }
    }
}
