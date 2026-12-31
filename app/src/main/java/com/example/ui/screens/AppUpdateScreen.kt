package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.repository.AppUpdater
import com.example.notifications.ReadyReminderScheduler
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

/** More → App update: looks for a new version of the app, downloads it and hands it to Android's installer. */
@Composable
fun AppUpdateScreen(updater: AppUpdater, daily: Boolean, onDaily: (Boolean) -> Unit, onToast: (String) -> Unit, onBack: () -> Unit) {
    val state by updater.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // Tapped "Download and install": the installer opens by itself once the file is here and this page is on screen.
    var install by rememberSaveable { mutableStateOf(false) }

    fun openInstaller() {
        val intent = updater.installIntent()
        when {
            intent == null -> onToast("The file is no longer on the phone. Download it again.")
            runCatching { context.startActivity(intent) }.isFailure -> onToast("Android could not open its installer")
        }
    }
    LaunchedEffect(Unit) { if (updater.isDue()) updater.check() else updater.lookNearby() }
    LaunchedEffect(install, state.ready) { if (install && state.ready) { install = false; openInstaller() } }

    Column(Modifier.fillMaxSize().readyAmbientBackground()) {
        SubPageTopBar("App update", onBack)
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val new = state.available
            Part {
                Text(
                    if (new != null) "Ready ${new.version} is available" else if (state.checkedAt > 0) "Ready is up to date" else "Ready ${updater.current}",
                    style = MaterialTheme.typography.titleLarge, modifier = Modifier.testTag("update_title")
                )
                Muted(
                    "This phone has version ${updater.current}." +
                        if (state.checkedAt > 0) " Last checked ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.checkedAt))}." else ""
                )
                if (new != null) {
                    if (new.isNear) Muted("A phone near you has it. No internet needed, but keep the phones close until it is here.")
                    if (new.notes.isNotBlank()) {
                        Text("What's new", style = MaterialTheme.typography.titleSmall)
                        Text(new.notes.lines().joinToString("\n") { if (it.startsWith("- ")) "• " + it.drop(2) else it }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("update_notes"))
                    }
                    when {
                        state.downloading -> {
                            LinearProgressIndicator(progress = { (state.got.toFloat() / new.size).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            Muted("${state.got / 1_000_000} of ${new.size / 1_000_000} MB")
                            OutlinedButton({ install = false; updater.cancel() }, Modifier.fillMaxWidth().testTag("update_cancel")) { Text("Stop") }
                        }
                        state.ready -> Button({ openInstaller() }, Modifier.fillMaxWidth().testTag("update_install")) { Text("Install") }
                        else -> Button({ install = true; updater.download() }, Modifier.fillMaxWidth().testTag("update_download")) { Text("Download and install (${new.size / 1_000_000} MB)") }
                    }
                    Muted("Android asks you to confirm. The first time, it also asks you to allow Ready to install apps. Your plan and settings stay, and Ready closes while it is updated.")
                }
                if (state.error.isNotEmpty()) Text(state.error, style = MaterialTheme.typography.bodyMedium, color = LocalFieldsteadStatusColors.current.critical, modifier = Modifier.testTag("update_error"))
                if (!state.downloading) {
                    OutlinedButton({ scope.launch { updater.check() } }, Modifier.fillMaxWidth().testTag("update_check"), enabled = !state.checking) { Text(if (state.checking) "Checking…" else "Check now") }
                }
            }
            Part {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Tell me about new versions", style = MaterialTheme.typography.bodyLarge)
                        Muted("Checks GitHub once a day, and your family's phones when they are near (with nearby phones on), and notifies you once for each version. Nothing about you or your plan is sent.")
                    }
                    Switch(checked = daily, onCheckedChange = onDaily, modifier = Modifier.testTag("update_daily"))
                }
                if (daily) AllowNotifications()
            }
            TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, AppUpdater.RELEASES_PAGE.toUri())) } }) { Text("Open the download page in a browser") }
        }
    }
}

/** Without Android's permission the notification cannot be shown; the dashboard still tells. */
@Composable
private fun AllowNotifications() {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(ReadyReminderScheduler.hasNotificationPermission(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }
    if (allowed || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    Muted("Android does not let Ready notify you yet. Until then, only the dashboard shows new versions.")
    OutlinedButton({ ask.launch(Manifest.permission.POST_NOTIFICATIONS) }, Modifier.fillMaxWidth().testTag("update_allow_notifications")) { Text("Allow notifications") }
}

/** On the dashboard while a new version waits. */
@Composable
fun AppUpdateCard(version: String, onOpen: () -> Unit, onLater: () -> Unit) {
    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("dashboard_update"), onClick = onOpen) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(Icons.Filled.SystemUpdate, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text("Ready $version is available", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            TextButton(onLater, Modifier.testTag("dashboard_update_later")) { Text("Later") }
            TextButton(onOpen, Modifier.testTag("dashboard_update_open")) { Text("Update") }
        }
    }
}

@Composable
private fun Muted(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Part(content: @Composable () -> Unit) = ReadyCard(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}
