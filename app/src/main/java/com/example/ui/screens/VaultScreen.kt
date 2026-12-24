package com.example.ui.screens

import android.view.WindowManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.data.local.VaultFile
import com.example.data.remote.ReadyApiException
import com.example.data.repository.HubVault
import com.example.data.repository.VaultState
import com.example.security.BiometricVaultPassword
import com.example.security.ReadyBiometricLock
import com.example.security.VaultPasswordKeeper
import com.example.ui.components.ReadyCard
import com.example.ui.components.readyAmbientBackground
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import java.io.File

/** "340 MB", for people. */
internal fun fileSize(bytes: Long): String = when {
    bytes < 1024 * 1024 -> "${(bytes / 1024).coerceAtLeast(1)} KB"
    bytes < 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0)
    else -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0)
}

/** Keeps the screen on while files are being saved: Android may stop the app soon after it turns off. */
@Composable
internal fun KeepScreenOn(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, on) {
        if (on) view.keepScreenOn = true
        onDispose { if (on) view.keepScreenOn = false }
    }
}

/** The Hub's document vault. */
@Composable
fun VaultScreen(
    state: VaultState,
    documentNames: Map<Long, String>,
    hubConnected: Boolean,
    onUnlock: suspend (String) -> Result<Unit>,
    onLock: () -> Unit,
    onReload: () -> Unit,
    onKeep: (List<VaultFile>) -> Unit,
    onCancelKeep: () -> Unit,
    onForget: (VaultFile) -> Unit,
    onOpen: suspend (VaultFile) -> Result<File>,
    onCloseFile: () -> Unit,
    /** Asks where to save it. That picker belongs to the caller: the app may lock this page while it is open. */
    onExport: (VaultFile) -> Unit,
    onCarryOver: suspend (String) -> Result<Unit>,
    onDropEarlier: () -> Unit,
    onToast: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    passwordKeeper: VaultPasswordKeeper = LocalContext.current.let { remember(it) { BiometricVaultPassword(it) } }
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var passwordKept by remember(passwordKeeper) { mutableStateOf(passwordKeeper.hasPassword()) }
    // Once, when the page opens; not after pressing Lock or cancelling.
    var askAtOnce by remember { mutableStateOf(passwordKept && !state.unlocked) }

    // In this page's scope: the unlock card is gone as soon as the vault opens.
    suspend fun unlockAndKeep(password: String, keep: Boolean): Result<Unit> = scope.async {
        onUnlock(password).onSuccess {
            if (keep) {
                passwordKeeper.save(password).onSuccess { if (it != null) onToast("Next time, unlock with your fingerprint or face") }
                    .onFailure { onToast(it.message ?: "The password was not saved") }
                passwordKept = passwordKeeper.hasPassword()
            }
        }
    }.await()

    suspend fun unlockWithBiometrics(): Result<Unit> = scope.async {
        val password = passwordKeeper.read().getOrElse {
            passwordKept = passwordKeeper.hasPassword()
            return@async Result.failure(it)
        } ?: return@async Result.success(Unit)
        val opened = onUnlock(password)
        // Changed on the Hub. Don't send the old one again: a few wrong tries block the vault for a while.
        if ((opened.exceptionOrNull() as? ReadyApiException)?.errorCode == "VAULT_PASSWORD") {
            passwordKeeper.forget()
            passwordKept = false
            Result.failure(IllegalStateException("The vault password has changed. Enter the new one."))
        } else opened
    }.await()

    fun forgetPassword() {
        passwordKeeper.forget()
        passwordKept = false
        onToast("Saved password erased")
    }
    var viewing by remember { mutableStateOf<Pair<VaultFile, File>?>(null) }
    var forgetting by remember { mutableStateOf<VaultFile?>(null) }
    var query by rememberSaveable { mutableStateOf("") }

    // No screenshots, and nothing readable in the list of recent apps.
    DisposableEffect(Unit) {
        val window = ReadyBiometricLock.findFragmentActivity(context)?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    LaunchedEffect(state.unlocked) { if (!state.unlocked) { viewing = null; forgetting = null; query = "" } }
    KeepScreenOn(state.transfer != null)

    Scaffold(
        modifier = modifier.fillMaxSize().readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = { SubPageTopBar("Document vault", onBack) }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().widthIn(max = 840.dp).testTag("vault_list"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 32.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (!state.unlocked) {
                    item(key = "unlock") { 
                        UnlockCard(
                            savedCount = state.savedCount, hubConnected = hubConnected, passwordKept = passwordKept,
                            canKeep = remember { passwordKeeper.available() },
                            askAtOnce = askAtOnce, onAsked = { askAtOnce = false },
                            onUnlock = ::unlockAndKeep, onBiometrics = ::unlockWithBiometrics, onForgetPassword = ::forgetPassword
                        )
                    }
                    return@LazyColumn
                }
                val busy = state.transfer != null
                val toKeep = state.files.filter { it.onHub && (!it.saved || it.outdated) }
                item(key = "actions") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Note(
                            if (state.withHub) "Files you keep on this phone open without the Hub, with the same vault password. To add files, use the Hub's web app."
                            else "The Hub can't be reached: these are the files saved on this phone. Lock and unlock again when it is back to see the others."
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = onLock, modifier = Modifier.testTag("vault_lock")) { Text("Lock") }
                            if (state.withHub) OutlinedButton(onClick = onReload, enabled = !busy) { Text("Refresh") }
                        }
                        if (passwordKept) TextButton(onClick = ::forgetPassword) { Text("Stop unlocking with biometrics") }
                        if (state.canSave && toKeep.isNotEmpty() && !busy) {
                            OutlinedButton(onClick = { onKeep(toKeep) }, modifier = Modifier.testTag("vault_keep_all")) {
                                Text("Keep all on this phone (${toKeep.size} · ${fileSize(toKeep.sumOf { it.size })})")
                            }
                        }
                        state.transfer?.let { t ->
                            Text(if (t.count > 1) "${t.index + 1} of ${t.count}: ${t.name}" else t.name, style = MaterialTheme.typography.bodySmall)
                            LinearProgressIndicator(progress = { t.fraction }, modifier = Modifier.fillMaxWidth())
                            TextButton(onClick = onCancelKeep) { Text("Cancel") }
                        }
                    }
                }
                if (state.earlierPassword) item(key = "earlier") { EarlierPasswordCard(state.savedCount, onCarryOver, onDropEarlier) }
                if (state.files.size > 5) item(key = "search") {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        leadingIcon = { Icon(Icons.Filled.Search, null) }, placeholder = { Text("Search file and document names") }
                    )
                }
                if (state.files.isEmpty()) item(key = "empty") { Note("The vault is empty.") }
                fun documents(f: VaultFile) = f.documentIds.mapNotNull(documentNames::get)
                val q = query.trim()
                items(state.files.filter { f -> q.isEmpty() || (documents(f) + f.name + f.path).any { it.contains(q, ignoreCase = true) } }, key = { it.key }) { f ->
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(f.name, style = MaterialTheme.typography.titleSmall)
                            Note(
                                listOfNotNull(
                                    fileSize(f.size),
                                    documents(f).joinToString(", ").ifBlank { null },
                                    when {
                                        !f.onHub -> "Only on this phone, no longer on the Hub"
                                        f.outdated -> "On this phone, but the Hub has a newer version"
                                        f.saved -> "On this phone"
                                        else -> null
                                    }
                                ).joinToString(" · ")
                            )
                            Row {
                                if (HubVault.canShow(f)) TextButton(
                                    enabled = !busy,
                                    onClick = {
                                        scope.launch { onOpen(f).onSuccess { viewing = f to it }.onFailure { onToast(it.message ?: "Could not open the file") } }
                                    }
                                ) { Text("Open") }
                                if (state.canSave && f.onHub && (!f.saved || f.outdated)) {
                                    TextButton(enabled = !busy, onClick = { onKeep(listOf(f)) }) { Text(if (f.outdated) "Update" else "Keep on phone") }
                                }
                                if (f.saved) TextButton(enabled = !busy, onClick = { forgetting = f }) { Text("Remove") }
                                TextButton(enabled = !busy, onClick = { onExport(f) }) { Text("Export") }
                            }
                        }
                    }
                }
            }
        }
    }

    viewing?.takeIf { state.unlocked }?.let { (f, file) ->
        // Also when leaving the page in any other way.
        DisposableEffect(file) { onDispose { onCloseFile() } }
        HubFileViewerDialog(title = f.name, file = file, onDismiss = { viewing = null })
    }

    forgetting?.let { f ->
        AlertDialog(
            onDismissRequest = { forgetting = null },
            title = { Text("Remove from this phone?") },
            text = {
                Text(
                    if (f.onHub) "${f.name} stays in the Hub's vault, but won't open here without the Hub."
                    else "${f.name} is no longer on the Hub. This may be the last copy, and removing it can't be undone."
                )
            },
            confirmButton = { TextButton(onClick = { onForget(f); forgetting = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { forgetting = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun PasswordRow(label: String, button: String, tag: String, options: @Composable () -> Unit = {}, onSubmit: suspend (String) -> Result<Unit>) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    fun submit() {
        if (password.isEmpty() || working) return
        working = true
        error = null
        scope.launch {
            onSubmit(password).onSuccess { password = "" }.onFailure { error = it.message ?: "Could not open the vault" }
            working = false
        }
    }
    OutlinedTextField(
        value = password, onValueChange = { password = it }, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
        modifier = Modifier.fillMaxWidth().testTag("${tag}_password")
    )
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
    options()
    Button(onClick = { submit() }, enabled = password.isNotEmpty() && !working, modifier = Modifier.testTag("${tag}_submit")) {
        Text(if (working) "Opening…" else button)
    }
}

@Composable
private fun UnlockCard(
    savedCount: Int,
    hubConnected: Boolean,
    passwordKept: Boolean,
    canKeep: Boolean,
    askAtOnce: Boolean,
    onAsked: () -> Unit,
    onUnlock: suspend (String, Boolean) -> Result<Unit>,
    onBiometrics: suspend () -> Result<Unit>,
    onForgetPassword: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var keep by rememberSaveable { mutableStateOf(false) }
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    fun ask() {
        if (asking) return
        asking = true
        problem = null
        scope.launch {
            onBiometrics().onFailure { problem = it.message ?: "Could not open the vault" }
            asking = false
        }
    }
    LaunchedEffect(Unit) {
        if (askAtOnce && (savedCount > 0 || hubConnected)) {
            onAsked()
            ask()
        }
    }
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The vault is locked", style = MaterialTheme.typography.titleMedium)
            Note(
                when {
                    savedCount > 0 -> "$savedCount file${if (savedCount == 1) "" else "s"} on this phone, readable without the Hub."
                    hubConnected -> "Needs your Hub the first time. Then you can keep files on this phone, encrypted, for when there is no internet."
                    else -> "The vault is on your Ready Hub. Connect to it in Settings first."
                }
            )
            if (savedCount == 0 && !hubConnected) return@Column
            if (passwordKept) {
                Button(
                    enabled = !asking,
                    onClick = ::ask,
                    modifier = Modifier.testTag("vault_biometrics")
                ) {
                    Icon(Icons.Filled.Fingerprint, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (asking) "Opening…" else "Unlock with fingerprint or face")
                }
                TextButton(onClick = onForgetPassword, enabled = !asking) { Text("Erase the saved password") }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            PasswordRow(
                "Vault password", "Unlock", "vault",
                options = {
                    if (canKeep && !passwordKept) Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(keep, role = Role.Checkbox) { keep = it }.testTag("vault_keep_password")
                    ) {
                        Checkbox(checked = keep, onCheckedChange = null, modifier = Modifier.padding(8.dp))
                        Column {
                            Text("Next time, use my fingerprint or face", style = MaterialTheme.typography.bodyMedium)
                            Note("Any fingerprint or face set up on this phone will open the vault. Remember the password: you still need it on another phone, or after adding a fingerprint or face.")
                        }
                    }
                }
            ) { onUnlock(it, keep && canKeep && !passwordKept) }
        }
    }
}

@Composable
private fun EarlierPasswordCard(savedCount: Int, onCarryOver: suspend (String) -> Result<Unit>, onDrop: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    ReadyCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("The vault password has changed", style = MaterialTheme.typography.titleMedium)
            Note("$savedCount file${if (savedCount == 1) "" else "s"} on this phone still need${if (savedCount == 1) "s" else ""} the earlier password. Enter it once to move them to the new one, or remove them.")
            PasswordRow("Earlier vault password", "Move to the new password", "vault_earlier", onSubmit = onCarryOver)
            TextButton(onClick = { confirm = true }) { Text("Remove them from this phone") }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Remove the saved files?") },
        text = { Text("Files still in the Hub's vault can be saved again. Any that are no longer there are lost.") },
        confirmButton = { TextButton(onClick = { confirm = false; onDrop() }) { Text("Remove") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } }
    )
}
