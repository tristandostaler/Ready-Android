package com.example.ui.screens

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.PhoneDataFile
import com.example.data.repository.PhoneDataSummary
import com.example.data.repository.PhoneTransferResult
import com.example.ui.theme.LocalFieldsteadStatusColors

/** Where an export or import of phone data stands. */
sealed interface PhoneTransferState {
    data object Idle : PhoneTransferState
    /** Asking for the password of a new file. */
    data class AskExport(val summary: PhoneDataSummary) : PhoneTransferState
    /** Asking for the password of the file that was picked. */
    data object AskImport : PhoneTransferState
    data class Running(val export: Boolean, val step: String, val progress: Float) : PhoneTransferState
    data class Done(val export: Boolean, val result: PhoneTransferResult, val hubConnected: Boolean, val remindersOn: Boolean) : PhoneTransferState
    data class Failed(val export: Boolean, val message: String) : PhoneTransferState
}

private fun PhoneTransferResult.contents() = contents(maps, tiles, attachments, chats, library, bytes)

private fun contents(maps: Int, tiles: Int, attachments: Int, chats: Int, library: Int, bytes: Long): String {
    fun n(count: Int, one: String, many: String = one + "s") = "$count ${if (count == 1) one else many}"
    return listOf(n(maps, "map file"), n(tiles, "saved map tile"), n(attachments, "attachment"), n(library, "library file"), n(chats, "assistant chat")).joinToString(", ") +
        " (${sizeLabel(bytes)})"
}

/** The buttons in Settings → Data & Offline Backup. */
@Composable
fun PhoneTransferSection(onExport: () -> Unit, onImport: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Phone data", style = MaterialTheme.typography.titleSmall)
        Text(
            "Move to another phone or reinstall without losing what the Hub does not have: map files, saved map tiles, attachments, " +
                "assistant chats, change history and app settings, in one password-protected file. Your plan is not in it: it comes back from the Hub.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onExport, modifier = Modifier.weight(1f).testTag("phone_data_export")) { Text("Export") }
            OutlinedButton(onClick = onImport, modifier = Modifier.weight(1f).testTag("phone_data_import")) { Text("Import") }
        }
    }
}

@Composable
fun PhoneTransferDialogs(
    state: PhoneTransferState,
    onExport: (password: String) -> Unit,
    onImport: (password: String) -> Unit,
    onSync: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    when (state) {
        PhoneTransferState.Idle -> Unit

        is PhoneTransferState.AskExport -> {
            val s = state.summary
            var password by remember { mutableStateOf("") }
            var again by remember { mutableStateOf("") }
            var accepted by remember { mutableStateOf(false) }
            val warning = when {
                !s.hubConnected -> "No Hub is connected, and your plan is not in this file. Save it with Encrypted Backup too, or you will lose it when you uninstall."
                s.unsynced > 0 -> "${s.unsynced} change${if (s.unsynced == 1) " has" else "s have"} not reached the Hub and will not be in this file. Sync first, and resolve any conflicts."
                else -> null
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Export phone data") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(contents(s.maps, s.tiles, s.attachments, s.chats, s.library, s.bytes), style = MaterialTheme.typography.bodyMedium)
                        if (warning != null) {
                            Text(warning, style = MaterialTheme.typography.bodySmall, color = LocalFieldsteadStatusColors.current.critical)
                            if (s.hubConnected) TextButton(onClick = { onDismiss(); onSync() }) { Text("Sync now") }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = accepted, onCheckedChange = { accepted = it }, modifier = Modifier.testTag("phone_data_accept"))
                                Text("Export anyway", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        PasswordField(password, "Password (at least ${PhoneDataFile.MIN_PASSWORD} characters)", "phone_data_password") { password = it }
                        PasswordField(again, "Same password again", "phone_data_password_again") { again = it }
                        if (again.isNotEmpty() && again != password) {
                            Text("The passwords are different.", style = MaterialTheme.typography.bodySmall, color = LocalFieldsteadStatusColors.current.critical)
                        }
                        Text(
                            "Without this password the file cannot be opened. Logins, passcodes and API keys are not in the file: sign in again on the other install.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(
                        enabled = password.length >= PhoneDataFile.MIN_PASSWORD && password == again && (warning == null || accepted),
                        onClick = { onExport(password) },
                        modifier = Modifier.testTag("phone_data_export_confirm")
                    ) { Text("Choose where to save") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
            )
        }

        PhoneTransferState.AskImport -> {
            var password by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("Import phone data") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Adds the file's maps, attachments and chats to this phone, and uses its app settings. Nothing here is deleted.",
                            style = MaterialTheme.typography.bodySmall
                        )
                        PasswordField(password, "Password of the file", "phone_data_password") { password = it }
                    }
                },
                confirmButton = {
                    Button(enabled = password.isNotEmpty(), onClick = { onImport(password) }, modifier = Modifier.testTag("phone_data_import_confirm")) { Text("Import") }
                },
                dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
            )
        }

        is PhoneTransferState.Running -> {
            // Android stops apps in the background: keep this one on screen until the copy is finished.
            val view = LocalView.current
            DisposableEffect(view) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
            AlertDialog(
                onDismissRequest = {},
                title = { Text(if (state.export) "Exporting phone data" else "Importing phone data") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("${state.step}… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
                        Text("Keep Ready open until it is done.", style = MaterialTheme.typography.bodySmall)
                    }
                },
                confirmButton = { TextButton(onClick = onCancel) { Text("Cancel") } }
            )
        }

        is PhoneTransferState.Done -> {
            if (!state.export && state.remindersOn && Build.VERSION.SDK_INT >= 33) {
                // A new install has not asked yet, and reminders stay silent without it.
                val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
                LaunchedEffect(Unit) { runCatching { ask.launch(Manifest.permission.POST_NOTIFICATIONS) } }
            }
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text(if (state.export) "Phone data saved" else "Phone data imported") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(state.result.contents(), style = MaterialTheme.typography.bodyMedium)
                        if (state.result.skipped.isNotEmpty()) {
                            Text("Left out: ${state.result.skipped.joinToString(", ")}.", style = MaterialTheme.typography.bodySmall, color = LocalFieldsteadStatusColors.current.critical)
                        }
                        Text(
                            when {
                                state.export -> "The file was read back and opens with your password. Before you uninstall Ready, make sure the file is outside the app, for example in Downloads, and copy it to a computer too."
                                state.hubConnected -> "Your plan is syncing with the Hub."
                                else -> "Now connect to your Hub in Settings to get your plan back."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                },
                confirmButton = { Button(onClick = onDismiss) { Text("OK") } }
            )
        }

        is PhoneTransferState.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(if (state.export) "Export failed" else "Import failed") },
            text = { Text(state.message + if (state.export) " Nothing on this phone was changed." else " You can import the file again.") },
            confirmButton = { Button(onClick = onDismiss) { Text("OK") } }
        )
    }
}

@Composable
private fun PasswordField(value: String, label: String, tag: String, onChange: (String) -> Unit) {
    var show by remember { mutableStateOf(false) }
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Hide" else "Show") } },
        modifier = Modifier.fillMaxWidth().testTag(tag)
    )
}
