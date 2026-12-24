package com.example.ui.screens

import android.Manifest
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EnhancedEncryption
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.repository.AI_INSTRUCTIONS_MAX
import com.example.data.local.CustomizeSettings
import com.example.data.local.HouseholdSettings
import com.example.data.local.LocalAiPreset
import com.example.data.local.ReadyAccent
import com.example.data.local.ReadyModule
import com.example.data.local.ReminderSettings
import com.example.data.local.ServerAuthMode
import com.example.data.local.ServerConfig
import com.example.data.local.ThemeMode
import com.example.data.local.VaultLockSettings
import com.example.notifications.ReadyReminderScheduler
import com.example.data.local.PhoneDataFile
import com.example.security.ReadyBackupCrypto
import com.example.security.ReadyBiometricLock
import com.example.data.model.HubAiStatus
import com.example.data.model.LocalAiTestResult
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadyDateUtil
import com.example.data.remote.ConnectionTestResult
import com.example.data.remote.HaAddonInfo
import com.example.data.remote.HaTokenResult
import com.example.data.remote.HomeAssistantAuthClient
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyCard
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.ReadyTone
import com.example.ui.components.SyncStatusBadge
import com.example.ui.components.formatTimeShort
import com.example.ui.components.readyAmbientBackground
import com.example.ui.theme.LocalFieldsteadStatusColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private val ClimateZones = listOf("temperate", "cold", "hot_dry", "tropical", "coastal", "mountain")
private val GoalDayPresets = listOf(3, 7, 14, 30, 90)
private val CurrencyPresets = listOf("USD", "CAD", "EUR", "GBP", "AUD")

/**
 * Full Ready Customize, Settings, AI, Hub Sync & Offline Backup screen.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ServerSettingsScreen(
    isLargeReaderText: Boolean,
    customizeSettings: CustomizeSettings,
    householdSettings: HouseholdSettings,
    reminderSettings: ReminderSettings = ReminderSettings(),
    vaultLockSettings: VaultLockSettings = VaultLockSettings(),
    aiConfig: AiConfig,
    hubAiStatus: HubAiStatus,
    serverConfig: ServerConfig,
    syncStatus: SyncStatusSnapshot,
    pendingMutations: List<PendingMutationEntity>,
    conflictCount: Int = 0,
    onBack: () -> Unit,
    onOpenSyncConflicts: () -> Unit = {},
    onToggleLargeReaderText: () -> Unit,
    onSaveCustomizeSettings: (CustomizeSettings) -> Unit,
    onToggleModuleVisibility: (ReadyModule) -> Unit,
    onSaveHouseholdSettings: (HouseholdSettings) -> Unit,
    onSaveReminderSettings: (ReminderSettings) -> Unit = {},
    onTestRemindersNow: () -> Unit = {},
    onSaveVaultLockSettings: (VaultLockSettings) -> Unit = {},
    onLockVaultNow: () -> Unit = {},
    onRefreshHubAiStatus: () -> Unit,
    onSaveHubAiApiKey: (String) -> Unit,
    onSaveAiConfig: (AiMode, LocalAiPreset, String, String, String, String) -> Unit,
    hubKnowsAiInstructions: Boolean,
    onSaveAiInstructions: (String) -> Unit,
    onTestLocalAi: (LocalAiPreset, String, String, String, (LocalAiTestResult) -> Unit) -> Unit,
    onTestAndSave: (String, String, String, String, Boolean, (ConnectionTestResult) -> Unit) -> Unit,
    onSaveOffline: (String, String, String, String, Boolean) -> Unit,
    onExchangeHaAuthCode: (String, String, (Result<HaTokenResult>) -> Unit) -> Unit = { _, _, _ -> },
    onDiscoverHaAddons: (String, String, (Result<List<HaAddonInfo>>) -> Unit) -> Unit = { _, _, _ -> },
    onTestAndSaveHomeAssistant: (String, String, String, Long, String, String, String, String, Boolean, (ConnectionTestResult) -> Unit) -> Unit = { _, _, _, _, _, _, _, _, _, _ -> },
    onSyncNow: () -> Unit,
    onDisconnect: () -> Unit,
    onDiscardMutation: (PendingMutationEntity) -> Unit,
    onExportBackup: ((String) -> Unit) -> Unit,
    onImportBackup: (String) -> Unit,
    onRestoreStarterData: () -> Unit,
    onClearAllLocalData: () -> Unit,
    onExportPhoneData: () -> Unit = {},
    onImportPhoneData: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val statusColors = LocalFieldsteadStatusColors.current

    // Household form state
    var householdName by remember { mutableStateOf(householdSettings.householdName) }
    var location by remember { mutableStateOf(householdSettings.location) }
    var climate by remember { mutableStateOf(householdSettings.climate) }
    var targetDaysText by remember { mutableStateOf(householdSettings.targetDays.toString()) }
    var waterPerPersonText by remember { mutableStateOf(householdSettings.waterPerPersonL.toString()) }
    var kcalPerPersonText by remember { mutableStateOf(householdSettings.kcalPerPerson.toString()) }
    var expiryWarnText by remember { mutableStateOf(householdSettings.expiryWarnDays.toString()) }
    var cashTargetText by remember { mutableStateOf(householdSettings.cashTarget.roundToInt().toString()) }
    var currency by remember { mutableStateOf(householdSettings.currency) }
    var units by remember { mutableStateOf(householdSettings.units) }

    // AI config state
    var aiMode by remember { mutableStateOf(aiConfig.mode) }
    var localPreset by remember { mutableStateOf(aiConfig.localPreset) }
    var localBaseUrl by remember { mutableStateOf(aiConfig.localBaseUrl.ifBlank { aiConfig.localPreset.defaultUrl }) }
    var localModel by remember { mutableStateOf(aiConfig.localModel.ifBlank { aiConfig.localPreset.defaultModel }) }
    var localApiKey by remember { mutableStateOf(aiConfig.localApiKey) }
    var hubModel by remember { mutableStateOf(aiConfig.hubModel) }
    var customSystemPrompt by remember { mutableStateOf(aiConfig.customSystemPrompt) }
    var showLocalApiKey by remember { mutableStateOf(false) }
    var testingLocalAi by remember { mutableStateOf(false) }
    var localAiResult by remember { mutableStateOf<LocalAiTestResult?>(null) }

    var hubApiKeyInput by remember { mutableStateOf("") }
    var showHubApiKey by remember { mutableStateOf(false) }

    // Server config state
    var serverAuthMode by remember { mutableStateOf(serverConfig.authMode) }
    var url by remember { mutableStateOf(serverConfig.serverUrl) }
    var passcode by remember { mutableStateOf(serverConfig.passcode) }
    var showPasscode by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(serverConfig.customHeaderName.isNotBlank()) }
    var headerName by remember { mutableStateOf(serverConfig.customHeaderName) }
    var headerValue by remember { mutableStateOf(serverConfig.customHeaderValue) }
    var autoSync by remember { mutableStateOf(serverConfig.autoSyncOnReconnect) }
    var testingServer by remember { mutableStateOf(false) }
    var serverTestResult by remember { mutableStateOf<ConnectionTestResult?>(null) }

    // Home Assistant Ingress state
    var haUrl by remember { mutableStateOf(serverConfig.haUrl) }
    var haAccessToken by remember { mutableStateOf(serverConfig.haAccessToken) }
    var haRefreshToken by remember { mutableStateOf(serverConfig.haRefreshToken) }
    var haTokenExpiresAt by remember { mutableStateOf(serverConfig.haTokenExpiresAtMillis) }
    var haManualToken by remember {
        mutableStateOf(if (serverConfig.haRefreshToken.isBlank()) serverConfig.haAccessToken else "")
    }
    var haAddonSlug by remember { mutableStateOf(serverConfig.haAddonSlug) }
    var haAddonName by remember { mutableStateOf(serverConfig.haAddonName) }
    var haIngressPath by remember { mutableStateOf(serverConfig.haIngressPath) }
    var showHaLoginDialog by remember { mutableStateOf(false) }
    var showHaManualToken by remember { mutableStateOf(false) }
    var showHaTokenText by remember { mutableStateOf(false) }
    var haBusyMessage by remember { mutableStateOf<String?>(null) }
    var haStatusError by remember { mutableStateOf<String?>(null) }
    var haDiscoveredAddons by remember { mutableStateOf<List<HaAddonInfo>>(emptyList()) }

    // Backup & encryption dialogs state
    val scope = rememberCoroutineScope()
    var showPasteImportDialog by remember { mutableStateOf(false) }
    var pendingFileExportText by remember { mutableStateOf<String?>(null) }
    var showEncryptExportDialog by remember { mutableStateOf(false) }
    var encryptPassphrase by remember { mutableStateOf("") }
    var encryptPassphraseConfirm by remember { mutableStateOf("") }
    var showEncryptPassphraseText by remember { mutableStateOf(false) }
    var encryptError by remember { mutableStateOf<String?>(null) }
    var encryptBusy by remember { mutableStateOf(false) }

    var pendingEncryptedImport by remember { mutableStateOf<String?>(null) }
    var decryptPassphrase by remember { mutableStateOf("") }
    var showDecryptPassphraseText by remember { mutableStateOf(false) }
    var decryptError by remember { mutableStateOf<String?>(null) }
    var decryptBusy by remember { mutableStateOf(false) }

    val notificationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            onSaveReminderSettings(reminderSettings.copy(enabled = true))
        }
    }
    val deviceLockAvailable = remember(context) { ReadyBiometricLock.isDeviceAuthenticationAvailable(context) }
    var pasteJsonText by remember { mutableStateOf("") }
    var showRestoreConfirm by remember { mutableStateOf(false) }
    var showClearConfirm by remember { mutableStateOf(false) }

    fun handleIncomingBackupText(raw: String) {
        if (ReadyBackupCrypto.isEncryptedBackup(raw)) {
            pendingEncryptedImport = raw
            decryptPassphrase = ""
            decryptError = null
            decryptBusy = false
        } else {
            onImportBackup(raw)
        }
    }

    val savePlainBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val payload = pendingFileExportText
        pendingFileExportText = null
        if (uri != null && !payload.isNullOrBlank()) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
                        true
                    }.getOrDefault(false)
                }
                Toast.makeText(
                    context,
                    if (ok) "Backup saved to file" else "Could not write backup file",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val saveEncryptedBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        val payload = pendingFileExportText
        pendingFileExportText = null
        if (uri != null && !payload.isNullOrBlank()) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(payload) }
                        true
                    }.getOrDefault(false)
                }
                Toast.makeText(
                    context,
                    if (ok) "Encrypted backup saved (.ready-enc)" else "Could not write encrypted backup",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    val openBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val isPhoneData = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { input -> PhoneDataFile.isPhoneDataFile(ByteArray(8).also { input.read(it) }) }
                    }.getOrNull() == true
                }
                if (isPhoneData) {
                    Toast.makeText(context, "This is a phone data file: use Import under Phone data", Toast.LENGTH_LONG).show()
                    return@launch
                }
                val raw = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }
                if (!raw.isNullOrBlank()) {
                    handleIncomingBackupText(raw)
                }
            }
        }
    }

    LaunchedEffect(householdSettings) {
        householdName = householdSettings.householdName
        location = householdSettings.location
        climate = householdSettings.climate
        targetDaysText = householdSettings.targetDays.toString()
        waterPerPersonText = householdSettings.waterPerPersonL.toString()
        kcalPerPersonText = householdSettings.kcalPerPerson.toString()
        expiryWarnText = householdSettings.expiryWarnDays.toString()
        cashTargetText = householdSettings.cashTarget.roundToInt().toString()
        currency = householdSettings.currency
        units = householdSettings.units
    }

    // Apart from the rest: these also change when the Hub's copy arrives, which must not reset the other fields
    LaunchedEffect(aiConfig.customSystemPrompt) { customSystemPrompt = aiConfig.customSystemPrompt }

    LaunchedEffect(aiConfig.copy(customSystemPrompt = "")) {
        aiMode = aiConfig.mode
        localPreset = aiConfig.localPreset
        if (aiConfig.localBaseUrl.isNotBlank()) localBaseUrl = aiConfig.localBaseUrl
        if (aiConfig.localModel.isNotBlank()) localModel = aiConfig.localModel
        localApiKey = aiConfig.localApiKey
        hubModel = aiConfig.hubModel
    }

    LaunchedEffect(serverConfig.serverUrl, serverConfig.haUrl, serverConfig.authMode, serverConfig.haAccessToken, serverConfig.haRefreshToken) {
        if (serverConfig.isConfigured) {
            serverAuthMode = serverConfig.authMode
        }
        if (url.isBlank() && serverConfig.serverUrl.isNotBlank()) {
            url = serverConfig.serverUrl
            passcode = serverConfig.passcode
            headerName = serverConfig.customHeaderName
            headerValue = serverConfig.customHeaderValue
            autoSync = serverConfig.autoSyncOnReconnect
        }
        if (haUrl.isBlank() && serverConfig.haUrl.isNotBlank()) {
            haUrl = serverConfig.haUrl
            haAddonSlug = serverConfig.haAddonSlug
            haAddonName = serverConfig.haAddonName
            haIngressPath = serverConfig.haIngressPath
            passcode = serverConfig.passcode
            autoSync = serverConfig.autoSyncOnReconnect
        }
        if (haAccessToken.isBlank() && serverConfig.haAccessToken.isNotBlank()) {
            haAccessToken = serverConfig.haAccessToken
            haRefreshToken = serverConfig.haRefreshToken
            haTokenExpiresAt = serverConfig.haTokenExpiresAtMillis
            if (serverConfig.haRefreshToken.isBlank() && haManualToken.isBlank()) {
                haManualToken = serverConfig.haAccessToken
            }
        }
    }

    val urlIsValid = ServerConfig.isValidServerUrl(url)
    val urlIsHttp = url.trim().startsWith("http://", ignoreCase = true)
    val haUrlIsValid = ServerConfig.isValidServerUrl(haUrl)
    val haUrlIsHttp = haUrl.trim().startsWith("http://", ignoreCase = true)
    val haHasAuth = haAccessToken.isNotBlank() || haRefreshToken.isNotBlank()

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .readyAmbientBackground(),
        containerColor = Color.Transparent,
        topBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("server_settings_back")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.cd_back))
                    }
                    Text(
                        text = "Customize & Settings",
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f)
                    )
                    SyncStatusBadge(syncStatus = syncStatus, onClick = onSyncNow)
                    Spacer(modifier = Modifier.width(6.dp))
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            LazyColumn(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 840.dp),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 36.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // ==================== 1. Appearance & Customize ====================
                item(key = "appearance_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.Palette, ReadyTone.ACCENT)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Appearance & Display", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Theme mode, accent color, layout density & assistant shortcuts",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Text("Theme", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ThemeMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = customizeSettings.themeMode == mode,
                                        onClick = { onSaveCustomizeSettings(customizeSettings.copy(themeMode = mode)) },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.testTag("theme_mode_${mode.name.lowercase()}")
                                    )
                                }
                            }

                            Text("Accent palette", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                ReadyAccent.entries.forEach { acc ->
                                    FilterChip(
                                        selected = customizeSettings.accent == acc,
                                        onClick = { onSaveCustomizeSettings(customizeSettings.copy(accent = acc)) },
                                        leadingIcon = {
                                            Box(
                                                modifier = Modifier
                                                    .size(12.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(acc.darkPrimaryHex))
                                            )
                                        },
                                        label = { Text(acc.label) },
                                        modifier = Modifier.testTag("accent_${acc.name.lowercase()}")
                                    )
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            CustomizeToggleRow(
                                title = "Compact spacing",
                                subtitle = "Tighter card spacing to show more items on screen",
                                checked = customizeSettings.compactMode,
                                testTag = "customize_compact_switch",
                                onCheckedChange = { onSaveCustomizeSettings(customizeSettings.copy(compactMode = it)) }
                            )
                            CustomizeToggleRow(
                                title = "Large guide reader text",
                                subtitle = "Increase text size when reading offline survival manuals",
                                checked = isLargeReaderText,
                                testTag = "customize_large_text_switch",
                                onCheckedChange = { onToggleLargeReaderText() }
                            )
                            CustomizeToggleRow(
                                title = "Show Ready AI Assistant",
                                subtitle = "Show assistant tab, header icon, and “What next?” button",
                                checked = customizeSettings.showAssistant,
                                testTag = "customize_show_assistant_switch",
                                onCheckedChange = { onSaveCustomizeSettings(customizeSettings.copy(showAssistant = it)) }
                            )
                        }
                    }
                }

                // ==================== 2. Customize Modules & Dashboard ====================
                item(key = "modules_customize_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.Tune, ReadyTone.BLUE)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Customize Modules & Dashboard", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Turn off modules you don't use; hidden modules won't lower your readiness score.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Text("Dashboard sections", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(
                                    selected = customizeSettings.showDashKpis,
                                    onClick = { onSaveCustomizeSettings(customizeSettings.copy(showDashKpis = !customizeSettings.showDashKpis)) },
                                    label = { Text("KPI Tiles") }
                                )
                                FilterChip(
                                    selected = customizeSettings.showDashAreas,
                                    onClick = { onSaveCustomizeSettings(customizeSettings.copy(showDashAreas = !customizeSettings.showDashAreas)) },
                                    label = { Text("Readiness Areas") }
                                )
                                FilterChip(
                                    selected = customizeSettings.showDashScenarios,
                                    onClick = { onSaveCustomizeSettings(customizeSettings.copy(showDashScenarios = !customizeSettings.showDashScenarios)) },
                                    label = { Text("Scenarios") }
                                )
                                FilterChip(
                                    selected = customizeSettings.showDashAlerts,
                                    onClick = { onSaveCustomizeSettings(customizeSettings.copy(showDashAlerts = !customizeSettings.showDashAlerts)) },
                                    label = { Text("Alerts") }
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Text("Active modules", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            ReadyModule.entries.forEach { mod ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(mod.label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                                    Switch(
                                        checked = customizeSettings.isModuleVisible(mod),
                                        onCheckedChange = { onToggleModuleVisibility(mod) },
                                        modifier = Modifier.testTag("module_toggle_${mod.key}")
                                    )
                                }
                            }
                        }
                    }
                }

                // ==================== 3. Household & Readiness Plan ====================
                item(key = "household_plan_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.Home, ReadyTone.GREEN)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Household & Readiness Goals", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Target days, water/food baselines, units, location & expiry warnings",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            OutlinedTextField(
                                value = householdName,
                                onValueChange = { householdName = it },
                                label = { Text("Household name") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = location,
                                onValueChange = { location = it },
                                label = { Text("Region / Location (optional)") },
                                placeholder = { Text("e.g., Pacific Northwest, Quebec, Midwest") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Text("Climate zone", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                ClimateZones.forEach { zone ->
                                    FilterChip(
                                        selected = climate.equals(zone, true),
                                        onClick = { climate = zone },
                                        label = { Text(zone.replace('_', ' ').replaceFirstChar { it.uppercase() }) }
                                    )
                                }
                            }

                            Text("Units", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !units.equals("imperial", true),
                                    onClick = { units = "metric" },
                                    label = { Text("Metric (L / km)") },
                                    modifier = Modifier.testTag("units_metric_chip")
                                )
                                FilterChip(
                                    selected = units.equals("imperial", true),
                                    onClick = { units = "imperial" },
                                    label = { Text("Imperial (gal / mi)") },
                                    modifier = Modifier.testTag("units_imperial_chip")
                                )
                            }

                            Text("Target self-sufficiency (days)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                GoalDayPresets.forEach { d ->
                                    FilterChip(
                                        selected = targetDaysText == d.toString(),
                                        onClick = { targetDaysText = d.toString() },
                                        label = { Text("${d}d") }
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = targetDaysText,
                                    onValueChange = { targetDaysText = it.filter { c -> c.isDigit() } },
                                    label = { Text("Goal days") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = expiryWarnText,
                                    onValueChange = { expiryWarnText = it.filter { c -> c.isDigit() } },
                                    label = { Text("Expiry warn (d)") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = waterPerPersonText,
                                    onValueChange = { waterPerPersonText = it.filter { c -> c.isDigit() || c == '.' } },
                                    label = { Text("Water L/p/day") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedTextField(
                                    value = kcalPerPersonText,
                                    onValueChange = { kcalPerPersonText = it.filter { c -> c.isDigit() } },
                                    label = { Text("Food kcal/p/day") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                            }

                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                CurrencyPresets.forEach { cur ->
                                    FilterChip(
                                        selected = currency.equals(cur, true),
                                        onClick = { currency = cur },
                                        label = { Text(cur) }
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = cashTargetText,
                                    onValueChange = { cashTargetText = it.filter { c -> c.isDigit() } },
                                    label = { Text("Cash goal") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.weight(1.3f)
                                )
                                OutlinedTextField(
                                    value = currency,
                                    onValueChange = { currency = it.uppercase() },
                                    label = { Text("Currency") },
                                    singleLine = true,
                                    modifier = Modifier.weight(0.7f)
                                )
                            }

                            Button(
                                onClick = {
                                    onSaveHouseholdSettings(
                                        HouseholdSettings(
                                            householdName = householdName.trim().ifBlank { "My Household" },
                                            location = location.trim(),
                                            climate = climate.ifBlank { "temperate" },
                                            targetDays = (targetDaysText.toIntOrNull() ?: 14).coerceIn(1, 3650),
                                            waterPerPersonL = (waterPerPersonText.toDoubleOrNull() ?: 3.8).coerceIn(1.0, 30.0),
                                            kcalPerPerson = (kcalPerPersonText.toIntOrNull() ?: 2000).coerceIn(1000, 6000),
                                            cashTarget = (cashTargetText.toDoubleOrNull() ?: 1000.0).coerceAtLeast(0.0),
                                            currency = currency.trim().ifBlank { "USD" }.uppercase(),
                                            units = units,
                                            expiryWarnDays = (expiryWarnText.toIntOrNull() ?: 45).coerceIn(7, 365)
                                        )
                                    )
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("save_household_plan_button")
                            ) {
                                Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save plan")
                            }
                        }
                    }
                }

                // ==================== 4. AI Assistant (Local & Ready Hub) ====================
                item(key = "ai_config_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.AutoAwesome, ReadyTone.ACCENT)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Ready AI Assistant", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Run AI locally (Ollama / LM Studio / DeepSeek) or via your Ready Hub server.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Text("AI routing mode", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                AiMode.entries.forEach { m ->
                                    FilterChip(
                                        selected = aiMode == m,
                                        onClick = { aiMode = m },
                                        label = { Text(m.label) },
                                        modifier = Modifier.testTag("ai_mode_${m.name.lowercase()}")
                                    )
                                }
                            }
                            Text(
                                text = aiMode.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            // ---- Custom instructions (Hub and local AI) ----
                            OutlinedTextField(
                                value = customSystemPrompt,
                                onValueChange = { customSystemPrompt = it.take(AI_INSTRUCTIONS_MAX) },
                                label = { Text("Custom instructions (optional)") },
                                placeholder = { Text("e.g., We live off-grid with a wood stove and a well pump. Answer in French. Keep it short.") },
                                supportingText = {
                                    Text(
                                        when {
                                            !serverConfig.isConfigured -> "Added to every chat. Leave out passwords and account numbers."
                                            hubKnowsAiInstructions -> "Added to every chat, and shared with your Ready Hub. Leave out passwords and account numbers."
                                            else -> "Used by the local AI only: chats through your Hub need Ready Hub 1.47 or later."
                                        }
                                    )
                                },
                                minLines = 3,
                                maxLines = 8,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_custom_prompt_input")
                            )
                            OutlinedButton(
                                onClick = { onSaveAiInstructions(customSystemPrompt) },
                                enabled = customSystemPrompt.trim() != aiConfig.customSystemPrompt,
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .align(Alignment.End)
                                    .testTag("ai_save_instructions_button")
                            ) { Text("Save instructions") }

                            // ---- Hub AI Section ----
                            ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("Ready Hub Server AI", style = MaterialTheme.typography.titleSmall)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            ReadyBadge(
                                                text = when {
                                                    !serverConfig.isConfigured -> "No hub"
                                                    hubAiStatus.active -> "Connected"
                                                    hubAiStatus.isChecking -> "Checking…"
                                                    hubAiStatus.explicitlyNeedsConfig -> "Key needed"
                                                    hubAiStatus.reachable -> "Check hub"
                                                    else -> "Offline"
                                                },
                                                tone = if (hubAiStatus.active) ReadyTone.GREEN else ReadyTone.NEUTRAL
                                            )
                                            IconButton(onClick = onRefreshHubAiStatus) {
                                                Icon(Icons.Filled.Refresh, contentDescription = "Refresh Hub AI status", modifier = Modifier.size(18.dp))
                                            }
                                        }
                                    }
                                    if (hubAiStatus.active) {
                                        Text(
                                            text = if (hubAiStatus.signedIn) {
                                                "Signed in on Hub as ${hubAiStatus.userName.ifBlank { "DeepSeek account" }}"
                                            } else {
                                                "Using DeepSeek API key configured on Ready Hub"
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = statusColors.ready
                                        )
                                        if (hubAiStatus.models.isNotEmpty()) {
                                            Text("Hub model", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                hubAiStatus.models.forEach { m ->
                                                    FilterChip(
                                                        selected = (hubModel.ifBlank { hubAiStatus.models.firstOrNull().orEmpty() }) == m,
                                                        onClick = { hubModel = m },
                                                        label = { Text(m) }
                                                    )
                                                }
                                            }
                                        }
                                    } else {
                                        Text(
                                            text = if (serverConfig.isConfigured) {
                                                "Sign in to DeepSeek on your Ready web UI or save a Hub DeepSeek API key below."
                                            } else {
                                                "Connect a Ready server below to use Hub AI, or configure a Local AI provider right here."
                                            },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    if (serverConfig.isConfigured) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedTextField(
                                                value = hubApiKeyInput,
                                                onValueChange = { hubApiKeyInput = it },
                                                label = { Text("Hub DeepSeek API key (optional)") },
                                                singleLine = true,
                                                visualTransformation = if (showHubApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                                                trailingIcon = {
                                                    IconButton(onClick = { showHubApiKey = !showHubApiKey }) {
                                                        Icon(if (showHubApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle key")
                                                    }
                                                },
                                                modifier = Modifier.weight(1f)
                                            )
                                            OutlinedButton(
                                                onClick = {
                                                    onSaveHubAiApiKey(hubApiKeyInput)
                                                    hubApiKeyInput = ""
                                                },
                                                enabled = hubApiKeyInput.isNotBlank()
                                            ) { Text("Set") }
                                        }
                                    }
                                }
                            }

                            // ---- Local / Direct AI Section ----
                            ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Text("Local / Direct AI Provider", style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        "Works offline on your local LAN with Ollama or LM Studio, or directly with DeepSeek / any OpenAI-compatible API.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        LocalAiPreset.entries.forEach { preset ->
                                            FilterChip(
                                                selected = localPreset == preset,
                                                onClick = {
                                                    localPreset = preset
                                                    localBaseUrl = preset.defaultUrl
                                                    localModel = preset.defaultModel
                                                },
                                                label = { Text(preset.label) }
                                            )
                                        }
                                    }

                                    OutlinedTextField(
                                        value = localBaseUrl,
                                        onValueChange = { localBaseUrl = it },
                                        label = { Text("Base URL (OpenAI /v1 endpoint)") },
                                        placeholder = { Text(localPreset.defaultUrl) },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ai_local_url_input")
                                    )

                                    OutlinedTextField(
                                        value = localModel,
                                        onValueChange = { localModel = it },
                                        label = { Text("Model name") },
                                        placeholder = { Text(localPreset.defaultModel) },
                                        singleLine = true,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ai_local_model_input")
                                    )

                                    OutlinedTextField(
                                        value = localApiKey,
                                        onValueChange = { localApiKey = it },
                                        label = { Text(if (localPreset.requiresApiKey) "API Key" else "API Key (optional for Ollama/LM Studio)") },
                                        singleLine = true,
                                        visualTransformation = if (showLocalApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showLocalApiKey = !showLocalApiKey }) {
                                                Icon(if (showLocalApiKey) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle API key")
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ai_local_key_input")
                                    )

                                    localAiResult?.let { res ->
                                        ReadyBadge(
                                            text = res.message,
                                            tone = if (res.ok) ReadyTone.GREEN else ReadyTone.RED
                                        )
                                        if (res.models.isNotEmpty()) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                res.models.take(8).forEach { m ->
                                                    FilterChip(
                                                        selected = localModel == m,
                                                        onClick = { localModel = m },
                                                        label = { Text(m) }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        OutlinedButton(
                                            onClick = {
                                                testingLocalAi = true
                                                localAiResult = null
                                                onTestLocalAi(localPreset, localBaseUrl, localModel, localApiKey) { res ->
                                                    testingLocalAi = false
                                                    localAiResult = res
                                                    if (res.ok && res.models.isNotEmpty() && localModel.isBlank()) {
                                                        localModel = res.models.first()
                                                    }
                                                }
                                            },
                                            enabled = !testingLocalAi && ServerConfig.isValidServerUrl(localBaseUrl),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            if (testingLocalAi) {
                                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                            } else {
                                                Text("Test & Models")
                                            }
                                        }
                                        Button(
                                            onClick = {
                                                onSaveAiConfig(aiMode, localPreset, localBaseUrl, localModel, localApiKey, hubModel)
                                            },
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = MaterialTheme.colorScheme.primary,
                                                contentColor = MaterialTheme.colorScheme.onPrimary
                                            ),
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .testTag("ai_save_config_button")
                                        ) {
                                            Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text("Save AI")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // ==================== 5. Self-Hosted Ready Server Hub & Offline Sync ====================
                item(key = "server_hub_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(
                                    icon = if (serverConfig.isConfigured) Icons.Filled.CloudDone else Icons.Filled.CloudOff,
                                    tone = if (serverConfig.isConfigured) ReadyTone.GREEN else ReadyTone.NEUTRAL
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Ready Server Hub Sync", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        text = if (serverConfig.isConfigured) {
                                            val synced = if (syncStatus.lastSyncedAtMillis > 0L) " · Last synced ${formatTimeShort(syncStatus.lastSyncedAtMillis)}" else ""
                                            "${serverConfig.displayEndpoint}$synced"
                                        } else {
                                            "Optional: Ready Hub is the source of truth on first connect (replaces unqueued local data, preserves your offline queue, and flags conflicts)."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            if (conflictCount > 0) {
                                ReadyCard(
                                    borderColor = statusColors.critical,
                                    containerColor = statusColors.criticalContainer.copy(alpha = 0.4f),
                                    cornerRadius = 12.dp,
                                    onClick = onOpenSyncConflicts,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("settings_open_conflicts_card")
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(Icons.Filled.Warning, contentDescription = null, tint = statusColors.critical)
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = "$conflictCount sync conflict(s) detected",
                                                style = MaterialTheme.typography.titleSmall
                                            )
                                            Text(
                                                text = "Open the Git-style resolver to merge manually or with Ready AI.",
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

                            Text("Connection method", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                ServerAuthMode.entries.forEach { mode ->
                                    FilterChip(
                                        selected = serverAuthMode == mode,
                                        onClick = {
                                            serverAuthMode = mode
                                            serverTestResult = null
                                            haStatusError = null
                                        },
                                        label = { Text(mode.label) },
                                        modifier = Modifier.testTag("server_mode_${mode.name.lowercase()}")
                                    )
                                }
                            }

                            if (serverAuthMode == ServerAuthMode.DIRECT) {
                                OutlinedTextField(
                                    value = url,
                                    onValueChange = { url = it; serverTestResult = null },
                                    label = { Text("Server Base URL") },
                                    placeholder = { Text("https://ready.yourdomain.com or http://192.168.1.50:8787") },
                                    singleLine = true,
                                    isError = url.isNotBlank() && !urlIsValid,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("server_url_input")
                                )

                                if (urlIsHttp) {
                                    ReadyBadge(
                                        text = "Plain HTTP — best for private LAN, Tailscale, or WireGuard",
                                        tone = ReadyTone.YELLOW,
                                        icon = Icons.Filled.Warning
                                    )
                                }

                                OutlinedTextField(
                                    value = passcode,
                                    onValueChange = { passcode = it },
                                    label = { Text("Server Passcode (APP_PASSCODE, optional)") },
                                    singleLine = true,
                                    visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPasscode = !showPasscode }) {
                                            Icon(if (showPasscode) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle passcode")
                                        }
                                    },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("server_passcode_input")
                                )

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showAdvanced = !showAdvanced }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text("Reverse-proxy header (optional)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Icon(if (showAdvanced) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, contentDescription = null)
                                }
                                if (showAdvanced) {
                                    OutlinedTextField(
                                        value = headerName,
                                        onValueChange = { headerName = it },
                                        label = { Text("Header Name") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    OutlinedTextField(
                                        value = headerValue,
                                        onValueChange = { headerValue = it },
                                        label = { Text("Header Value") },
                                        singleLine = true,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }

                                CustomizeToggleRow(
                                    title = "Auto-sync when back online",
                                    subtitle = "Automatically replays queued offline edits.",
                                    checked = autoSync,
                                    testTag = "server_autosync_switch",
                                    onCheckedChange = { autoSync = it }
                                )

                                serverTestResult?.let { res ->
                                    ReadyBadge(
                                        text = res.message,
                                        tone = if (res.ok) ReadyTone.GREEN else ReadyTone.RED,
                                        icon = if (res.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            testingServer = true
                                            serverTestResult = null
                                            onTestAndSave(url, passcode, headerName, headerValue, autoSync) { res ->
                                                testingServer = false
                                                serverTestResult = res
                                                if (res.ok) onRefreshHubAiStatus()
                                            }
                                        },
                                        enabled = urlIsValid && !testingServer,
                                        colors = ButtonDefaults.buttonColors(
                                            containerColor = MaterialTheme.colorScheme.primary,
                                            contentColor = MaterialTheme.colorScheme.onPrimary
                                        ),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("server_test_connect_button")
                                    ) {
                                        if (testingServer) {
                                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                        } else {
                                            Text("Test & Connect")
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = { onSaveOffline(url, passcode, headerName, headerValue, autoSync) },
                                        enabled = urlIsValid,
                                        shape = RoundedCornerShape(10.dp)
                                    ) { Text("Save Offline") }
                                }
                            } else {
                                // ---- Home Assistant App (Ingress) Mode ----
                                Text(
                                    text = "Sign in to your Home Assistant server (including MFA) to access Ready through Supervisor Ingress — no extra exposed ports required.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )

                                OutlinedTextField(
                                    value = haUrl,
                                    onValueChange = { rawInput ->
                                        val maybeSlug = HomeAssistantAuthClient.extractAddonSlugFromInput(rawInput)
                                        if (maybeSlug != null &&
                                            (rawInput.trim().startsWith("http://", true) || rawInput.trim().startsWith("https://", true))
                                        ) {
                                            haUrl = HomeAssistantAuthClient.extractHaOrigin(rawInput)
                                            if (haAddonSlug.isBlank()) haAddonSlug = maybeSlug
                                            if (haIngressPath.isBlank()) haIngressPath = maybeSlug
                                        } else {
                                            haUrl = rawInput
                                        }
                                        serverTestResult = null
                                        haStatusError = null
                                    },
                                    label = { Text("Home Assistant URL") },
                                    placeholder = { Text("https://ha.yourdomain.com:8123 or http://homeassistant.local:8123") },
                                    singleLine = true,
                                    isError = haUrl.isNotBlank() && !haUrlIsValid,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ha_url_input")
                                )

                                if (haUrlIsHttp) {
                                    ReadyBadge(
                                        text = "Plain HTTP — best for private LAN, Tailscale, or WireGuard",
                                        tone = ReadyTone.YELLOW,
                                        icon = Icons.Filled.Warning
                                    )
                                }

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Button(
                                        onClick = {
                                            haStatusError = null
                                            serverTestResult = null
                                            showHaLoginDialog = true
                                        },
                                        enabled = haUrlIsValid && haBusyMessage == null,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("ha_sign_in_button")
                                    ) {
                                        Icon(Icons.Filled.Home, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (haHasAuth) "Re-sign in with HA" else "Sign in with Home Assistant")
                                    }
                                }

                                if (haHasAuth) {
                                    ReadyBadge(
                                        text = if (haRefreshToken.isNotBlank()) {
                                            "Signed in via Home Assistant OAuth (auto-refreshes)"
                                        } else {
                                            "Using Home Assistant Access Token"
                                        },
                                        tone = ReadyTone.GREEN,
                                        icon = Icons.Filled.CheckCircle
                                    )
                                }

                                // Optional Long-Lived Access Token fallback
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { showHaManualToken = !showHaManualToken }
                                        .padding(vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        "Or use a Long-Lived Access Token",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Icon(
                                        if (showHaManualToken) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = null
                                    )
                                }

                                if (showHaManualToken) {
                                    OutlinedTextField(
                                        value = haManualToken,
                                        onValueChange = {
                                            haManualToken = it
                                            haAccessToken = it.trim()
                                            haRefreshToken = ""
                                            haTokenExpiresAt = 0L
                                            haStatusError = null
                                        },
                                        label = { Text("HA Long-Lived Access Token (optional)") },
                                        placeholder = { Text("Created in HA Profile → Security") },
                                        supportingText = {
                                            if (haRefreshToken.isNotBlank()) {
                                                Text("Already signed in via Home Assistant OAuth — only paste here if you prefer a manual token.")
                                            }
                                        },
                                        singleLine = true,
                                        visualTransformation = if (showHaTokenText) VisualTransformation.None else PasswordVisualTransformation(),
                                        trailingIcon = {
                                            IconButton(onClick = { showHaTokenText = !showHaTokenText }) {
                                                Icon(
                                                    if (showHaTokenText) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                                    contentDescription = "Toggle HA token"
                                                )
                                            }
                                        },
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ha_long_lived_token_input")
                                    )
                                }

                                if (haHasAuth && haUrlIsValid) {
                                    OutlinedButton(
                                        onClick = {
                                            haBusyMessage = "Finding Ready add-on…"
                                            haStatusError = null
                                            onDiscoverHaAddons(haUrl, haAccessToken) { res ->
                                                haBusyMessage = null
                                                res.onSuccess { list ->
                                                    haDiscoveredAddons = list
                                                    if (list.isEmpty()) {
                                                        haStatusError = "No Ingress add-ons returned — paste your Ready add-on URL or slug (e.g. aeaf86a5_ready_planner) below."
                                                    } else if (haIngressPath.isBlank() || !HomeAssistantAuthClient.isResolvedIngressEntry(haIngressPath)) {
                                                        val best = list.first()
                                                        haAddonSlug = best.slug
                                                        haAddonName = best.name
                                                        haIngressPath = best.ingressEntry.ifBlank { best.slug }
                                                    }
                                                }.onFailure { err ->
                                                    haStatusError = err.message ?: "Could not list add-ons — paste your Ready add-on URL or slug below."
                                                }
                                            }
                                        },
                                        enabled = haBusyMessage == null && (haAccessToken.isNotBlank() || haRefreshToken.isNotBlank()),
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("ha_discover_addons_button")
                                    ) {
                                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(if (haDiscoveredAddons.isEmpty()) "Auto-detect Ready Add-on" else "Refresh Add-ons")
                                    }
                                }

                                haBusyMessage?.let { busy ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                        Text(busy, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                                    }
                                }

                                haStatusError?.let { err ->
                                    ReadyBadge(text = err, tone = ReadyTone.YELLOW, icon = Icons.Filled.Warning)
                                }

                                if (haDiscoveredAddons.isNotEmpty()) {
                                    Text("Select Home Assistant Add-on", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        haDiscoveredAddons.forEach { addon ->
                                            val selected = haAddonSlug == addon.slug ||
                                                (addon.ingressEntry.isNotBlank() && haIngressPath == addon.ingressEntry)
                                            val chipLabel = if (addon.name.equals(addon.slug, true)) {
                                                addon.name
                                            } else {
                                                "${addon.name} (${addon.slug})"
                                            }
                                            FilterChip(
                                                selected = selected,
                                                onClick = {
                                                    haAddonSlug = addon.slug
                                                    haAddonName = addon.name
                                                    haIngressPath = addon.ingressEntry.ifBlank { addon.slug }
                                                    serverTestResult = null
                                                },
                                                label = { Text(chipLabel) }
                                            )
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = haIngressPath,
                                    onValueChange = { rawInput ->
                                        haIngressPath = rawInput
                                        val maybeSlug = HomeAssistantAuthClient.extractAddonSlugFromInput(rawInput)
                                        if (maybeSlug != null) {
                                            haAddonSlug = maybeSlug
                                        } else if (HomeAssistantAuthClient.isResolvedIngressEntry(rawInput)) {
                                            // Keep existing slug if matched
                                        } else if (rawInput.isBlank()) {
                                            haAddonSlug = ""
                                        }
                                        if (haUrl.isBlank() &&
                                            (rawInput.trim().startsWith("http://", true) || rawInput.trim().startsWith("https://", true))
                                        ) {
                                            haUrl = HomeAssistantAuthClient.extractHaOrigin(rawInput)
                                        }
                                        serverTestResult = null
                                    },
                                    label = { Text("Ready Add-on URL, Slug, or Ingress Path") },
                                    placeholder = { Text("aeaf86a5_ready_planner or https://.../aeaf86a5_ready_planner") },
                                    supportingText = {
                                        Text("Auto-detected after sign-in, or paste the Ready URL from your Home Assistant browser bar — Ready resolves the Ingress token automatically.")
                                    },
                                    singleLine = true,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ha_ingress_path_input")
                                )

                                OutlinedTextField(
                                    value = passcode,
                                    onValueChange = { passcode = it },
                                    label = { Text("Ready Passcode (only if enabled inside add-on)") },
                                    singleLine = true,
                                    visualTransformation = if (showPasscode) VisualTransformation.None else PasswordVisualTransformation(),
                                    trailingIcon = {
                                        IconButton(onClick = { showPasscode = !showPasscode }) {
                                            Icon(if (showPasscode) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, contentDescription = "Toggle passcode")
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                CustomizeToggleRow(
                                    title = "Auto-sync when back online",
                                    subtitle = "Automatically refreshes HA Ingress session & replays offline edits.",
                                    checked = autoSync,
                                    testTag = "ha_autosync_switch",
                                    onCheckedChange = { autoSync = it }
                                )

                                serverTestResult?.let { res ->
                                    ReadyBadge(
                                        text = res.message,
                                        tone = if (res.ok) ReadyTone.GREEN else ReadyTone.RED,
                                        icon = if (res.ok) Icons.Filled.CheckCircle else Icons.Filled.Warning
                                    )
                                }

                                Button(
                                    onClick = {
                                        testingServer = true
                                        serverTestResult = null
                                        onTestAndSaveHomeAssistant(
                                            haUrl,
                                            haAccessToken,
                                            haRefreshToken,
                                            haTokenExpiresAt,
                                            haAddonSlug,
                                            haAddonName,
                                            haIngressPath,
                                            passcode,
                                            autoSync
                                        ) { res ->
                                            testingServer = false
                                            serverTestResult = res
                                            if (res.ok) onRefreshHubAiStatus()
                                        }
                                    },
                                    enabled = haUrlIsValid && haHasAuth && (haIngressPath.isNotBlank() || haAddonSlug.isNotBlank()) && !testingServer,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary
                                    ),
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("ha_test_connect_button")
                                ) {
                                    if (testingServer) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    } else {
                                        Text("Test & Connect via Home Assistant")
                                    }
                                }
                            }

                            if (serverConfig.isConfigured) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = onSyncNow,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier
                                            .weight(1f)
                                            .testTag("server_sync_now_button")
                                    ) {
                                        Icon(Icons.Filled.Sync, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Sync Now")
                                    }
                                    TextButton(
                                        onClick = {
                                            clearHomeAssistantWebLoginSession()
                                            onDisconnect()
                                            url = ""
                                            passcode = ""
                                            haUrl = ""
                                            haAccessToken = ""
                                            haRefreshToken = ""
                                            haTokenExpiresAt = 0L
                                            haManualToken = ""
                                            haAddonSlug = ""
                                            haAddonName = ""
                                            haIngressPath = ""
                                            haDiscoveredAddons = emptyList()
                                            serverTestResult = null
                                            haStatusError = null
                                        },
                                        modifier = Modifier.testTag("server_disconnect_button")
                                    ) {
                                        Icon(Icons.Filled.LinkOff, contentDescription = null, tint = statusColors.critical, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Disconnect", color = statusColors.critical)
                                    }
                                }
                            }
                        }
                    }
                }

                // ==================== 5B. Offline Reminders & Notifications ====================
                item(key = "offline_reminders_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("settings_reminders_card")) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.NotificationsActive, ReadyTone.ACCENT)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Offline Preparedness Reminders", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Notifications for expiring supplies, overdue tasks and monthly generator runs, without a server. With a Hub, also weather and home sensor alerts.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = reminderSettings.enabled,
                                    onCheckedChange = { enable ->
                                        if (enable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                            !ReadyReminderScheduler.hasNotificationPermission(context)
                                        ) {
                                            notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                        } else {
                                            onSaveReminderSettings(reminderSettings.copy(enabled = enable))
                                        }
                                    },
                                    modifier = Modifier.testTag("reminders_enable_switch")
                                )
                            }

                            if (reminderSettings.enabled) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Expiring & expired supplies", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = reminderSettings.notifyExpiringSupplies,
                                        onCheckedChange = { onSaveReminderSettings(reminderSettings.copy(notifyExpiringSupplies = it)) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Overdue tasks & drills", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = reminderSettings.notifyOverdueTasks,
                                        onCheckedChange = { onSaveReminderSettings(reminderSettings.copy(notifyOverdueTasks = it)) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Monthly generator test run (30d)", style = MaterialTheme.typography.bodyMedium)
                                    Switch(
                                        checked = reminderSettings.notifyGeneratorExercise,
                                        onCheckedChange = { onSaveReminderSettings(reminderSettings.copy(notifyGeneratorExercise = it)) }
                                    )
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("Weather & home sensor alerts", style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Asked from your Hub about every 15 minutes, while the phone can reach it.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Switch(
                                        checked = reminderSettings.notifyHubAlerts,
                                        onCheckedChange = { onSaveReminderSettings(reminderSettings.copy(notifyHubAlerts = it)) }
                                    )
                                }

                                Text(
                                    text = "CHECK FREQUENCY",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    listOf(12 to "Every 12h", 24 to "Daily", 48 to "Every 2d", 168 to "Weekly").forEach { (hrs, lbl) ->
                                        FilterChip(
                                            selected = reminderSettings.intervalHours == hrs,
                                            onClick = { onSaveReminderSettings(reminderSettings.copy(intervalHours = hrs)) },
                                            label = { Text(lbl) }
                                        )
                                    }
                                }
                            }

                            OutlinedButton(
                                onClick = {
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        !ReadyReminderScheduler.hasNotificationPermission(context)
                                    ) {
                                        notificationPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    } else {
                                        onTestRemindersNow()
                                    }
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("reminders_test_now_button")
                            ) {
                                Icon(Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Check & Send Test Reminder Now")
                            }
                        }
                    }
                }

                // ==================== 5C. Biometric / PIN Vault Lock ====================
                item(key = "vault_lock_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth().testTag("settings_vault_lock_card")) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.Fingerprint, ReadyTone.BLUE)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Biometric / PIN Vault Lock", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        if (deviceLockAvailable) {
                                            "Require fingerprint, face, or device PIN when opening sensitive records."
                                        } else {
                                            "Set a screen lock PIN or biometric in Android Settings to enable Vault Lock."
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = vaultLockSettings.enabled,
                                    enabled = deviceLockAvailable || vaultLockSettings.enabled,
                                    onCheckedChange = { enable ->
                                        onSaveVaultLockSettings(vaultLockSettings.copy(enabled = enable))
                                    },
                                    modifier = Modifier.testTag("vault_lock_enable_switch")
                                )
                            }

                            if (vaultLockSettings.enabled) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    FilterChip(
                                        selected = !vaultLockSettings.lockEntireApp,
                                        onClick = { onSaveVaultLockSettings(vaultLockSettings.copy(lockEntireApp = false)) },
                                        label = { Text("Documents, Cash & Medical only") }
                                    )
                                    FilterChip(
                                        selected = vaultLockSettings.lockEntireApp,
                                        onClick = { onSaveVaultLockSettings(vaultLockSettings.copy(lockEntireApp = true)) },
                                        label = { Text("Entire Ready app") }
                                    )
                                }
                                OutlinedButton(
                                    onClick = onLockVaultNow,
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("vault_lock_now_button")
                                ) {
                                    Icon(Icons.Filled.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Lock Vault Now")
                                }
                            }
                        }
                    }
                }

                // ==================== 6. Offline Data & Backup ====================
                item(key = "data_backup_card") {
                    ReadyCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(Icons.Filled.Storage, ReadyTone.YELLOW)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Data & Offline Backup", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Save plain JSON or password-encrypted (.ready-enc, AES-256-GCM) offline backups. API keys & passcodes are never exported.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = {
                                        onExportBackup { json ->
                                            pendingFileExportText = json
                                            savePlainBackupLauncher.launch("ready_backup_${ReadyDateUtil.todayIso()}.json")
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_save_file_button")
                                ) {
                                    Icon(Icons.Filled.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save JSON File")
                                }
                                OutlinedButton(
                                    onClick = {
                                        onExportBackup { json ->
                                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                type = "application/json"
                                                putExtra(Intent.EXTRA_SUBJECT, "Ready Backup — ${householdSettings.householdName}")
                                                putExtra(Intent.EXTRA_TEXT, json)
                                            }
                                            runCatching {
                                                context.startActivity(Intent.createChooser(shareIntent, "Share Ready Backup JSON"))
                                            }
                                        }
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_export_button")
                                ) {
                                    Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Share JSON")
                                }
                            }

                            Button(
                                onClick = {
                                    encryptPassphrase = ""
                                    encryptPassphraseConfirm = ""
                                    encryptError = null
                                    encryptBusy = false
                                    showEncryptExportDialog = true
                                },
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("backup_encrypted_export_button")
                            ) {
                                Icon(Icons.Filled.EnhancedEncryption, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Encrypted Backup (.ready-enc)")
                            }

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        openBackupLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain", "*/*"))
                                    },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_import_file_button")
                                ) {
                                    Icon(Icons.Filled.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Import File")
                                }
                                OutlinedButton(
                                    onClick = { showPasteImportDialog = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_import_paste_button")
                                ) {
                                    Icon(Icons.Filled.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Paste Backup")
                                }
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            PhoneTransferSection(onExport = onExportPhoneData, onImport = onImportPhoneData)

                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { showRestoreConfirm = true },
                                    shape = RoundedCornerShape(10.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_restore_starter_button")
                                ) {
                                    Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Starter Data")
                                }
                                TextButton(
                                    onClick = { showClearConfirm = true },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("backup_clear_local_button")
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = null, tint = statusColors.critical, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Clear Local Data", color = statusColors.critical)
                                }
                            }
                        }
                    }
                }

                // ==================== 7. Offline Sync Outbox Queue ====================
                item(key = "queue_header") {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Pending Offline Outbox", style = MaterialTheme.typography.titleMedium)
                        ReadyBadge(
                            text = "${pendingMutations.size} queued",
                            tone = if (pendingMutations.isEmpty()) ReadyTone.GREEN else ReadyTone.YELLOW
                        )
                    }
                }

                if (pendingMutations.isEmpty()) {
                    item(key = "queue_empty") {
                        ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "All local actions are saved. Any edits made while offline will appear here and replay automatically once connected.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(14.dp)
                            )
                        }
                    }
                } else {
                    items(pendingMutations, key = { it.id }) { m ->
                        ReadyCard(elevatedSurface = true, cornerRadius = 12.dp, modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("${m.op} · ${m.collection} (#${m.recordId})", style = MaterialTheme.typography.titleSmall)
                                    if (!m.lastError.isNullOrBlank()) {
                                        Text(m.lastError, style = MaterialTheme.typography.bodySmall, color = statusColors.critical)
                                    }
                                }
                                IconButton(onClick = { onDiscardMutation(m) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "Discard queued action", tint = statusColors.critical, modifier = Modifier.size(18.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHaLoginDialog) {
        HomeAssistantLoginDialog(
            haBaseUrl = haUrl,
            onAuthCode = { code ->
                showHaLoginDialog = false
                haBusyMessage = "Completing Home Assistant sign-in…"
                haStatusError = null
                val cleanOrigin = HomeAssistantAuthClient.extractHaOrigin(haUrl)
                haUrl = cleanOrigin
                onExchangeHaAuthCode(cleanOrigin, code) { tokenRes ->
                    tokenRes.onSuccess { tok ->
                        haAccessToken = tok.accessToken
                        haRefreshToken = tok.refreshToken
                        haTokenExpiresAt = tok.expiresAtMillis
                        haManualToken = ""
                        haBusyMessage = "Finding Ready add-on…"
                        onDiscoverHaAddons(cleanOrigin, tok.accessToken) { addonsRes ->
                            haBusyMessage = null
                            addonsRes.onSuccess { list ->
                                haDiscoveredAddons = list
                                if (list.isNotEmpty()) {
                                    val best = list.first()
                                    haAddonSlug = best.slug
                                    haAddonName = best.name
                                    haIngressPath = best.ingressEntry.ifBlank { best.slug }
                                } else {
                                    haStatusError = "Signed in! Paste your Ready add-on URL or slug (e.g. aeaf86a5_ready_planner) below."
                                }
                            }.onFailure { err ->
                                haStatusError = err.message ?: "Signed in — paste your Ready add-on URL or slug below."
                            }
                        }
                    }.onFailure { err ->
                        haBusyMessage = null
                        haStatusError = err.message ?: "Home Assistant sign-in failed"
                    }
                }
            },
            onDismiss = { showHaLoginDialog = false }
        )
    }

    if (showEncryptExportDialog) {
        AlertDialog(
            onDismissRequest = { if (!encryptBusy) showEncryptExportDialog = false },
            title = { Text("Create Encrypted Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "Encrypts your backup with AES-256-GCM (PBKDF2-SHA256). Ready never stores this passphrase — keep it somewhere safe.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = encryptPassphrase,
                        onValueChange = {
                            encryptPassphrase = it
                            encryptError = null
                        },
                        label = { Text("Passphrase (min 6 chars)") },
                        singleLine = true,
                        visualTransformation = if (showEncryptPassphraseText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showEncryptPassphraseText = !showEncryptPassphraseText }) {
                                Icon(
                                    imageVector = if (showEncryptPassphraseText) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showEncryptPassphraseText) "Hide passphrase" else "Show passphrase"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_encrypt_passphrase_input")
                    )
                    OutlinedTextField(
                        value = encryptPassphraseConfirm,
                        onValueChange = {
                            encryptPassphraseConfirm = it
                            encryptError = null
                        },
                        label = { Text("Confirm Passphrase") },
                        singleLine = true,
                        visualTransformation = if (showEncryptPassphraseText) VisualTransformation.None else PasswordVisualTransformation(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_encrypt_confirm_input")
                    )
                    if (!encryptError.isNullOrBlank()) {
                        Text(
                            encryptError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColors.critical
                        )
                    }
                    if (encryptBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Encrypting backup…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = !encryptBusy,
                        onClick = {
                            when {
                                encryptPassphrase.length < 6 -> encryptError = "Passphrase must be at least 6 characters."
                                encryptPassphrase != encryptPassphraseConfirm -> encryptError = "Passphrases do not match."
                                else -> {
                                    encryptBusy = true
                                    val pw = encryptPassphrase
                                    onExportBackup { plainJson ->
                                        scope.launch {
                                            val res = withContext(Dispatchers.Default) {
                                                runCatching { ReadyBackupCrypto.encryptBackup(plainJson, pw) }
                                            }
                                            encryptBusy = false
                                            res.onSuccess { encrypted ->
                                                encryptPassphrase = ""
                                                encryptPassphraseConfirm = ""
                                                showEncryptExportDialog = false
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_SUBJECT, "Ready Encrypted Backup — ${householdSettings.householdName}")
                                                    putExtra(Intent.EXTRA_TEXT, encrypted)
                                                }
                                                runCatching {
                                                    context.startActivity(Intent.createChooser(shareIntent, "Share Encrypted Ready Backup"))
                                                }
                                            }.onFailure { err ->
                                                encryptError = err.message ?: "Encryption failed"
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    ) { Text("Share") }
                    Button(
                        enabled = !encryptBusy,
                        onClick = {
                            when {
                                encryptPassphrase.length < 6 -> encryptError = "Passphrase must be at least 6 characters."
                                encryptPassphrase != encryptPassphraseConfirm -> encryptError = "Passphrases do not match."
                                else -> {
                                    encryptBusy = true
                                    val pw = encryptPassphrase
                                    onExportBackup { plainJson ->
                                        scope.launch {
                                            val res = withContext(Dispatchers.Default) {
                                                runCatching { ReadyBackupCrypto.encryptBackup(plainJson, pw) }
                                            }
                                            encryptBusy = false
                                            res.onSuccess { encrypted ->
                                                encryptPassphrase = ""
                                                encryptPassphraseConfirm = ""
                                                showEncryptExportDialog = false
                                                pendingFileExportText = encrypted
                                                saveEncryptedBackupLauncher.launch("ready_backup_${ReadyDateUtil.todayIso()}.ready-enc")
                                            }.onFailure { err ->
                                                encryptError = err.message ?: "Encryption failed"
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.testTag("backup_encrypt_save_confirm")
                    ) { Text("Save File") }
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !encryptBusy,
                    onClick = { showEncryptExportDialog = false }
                ) { Text("Cancel") }
            }
        )
    }

    val encryptedPayload = pendingEncryptedImport
    if (encryptedPayload != null) {
        AlertDialog(
            onDismissRequest = {
                if (!decryptBusy) {
                    pendingEncryptedImport = null
                    decryptPassphrase = ""
                    decryptError = null
                }
            },
            title = { Text("Decrypt Ready Backup") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "This backup is encrypted with AES-256-GCM. Enter the passphrase used when exporting it.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = decryptPassphrase,
                        onValueChange = {
                            decryptPassphrase = it
                            decryptError = null
                        },
                        label = { Text("Backup Passphrase") },
                        singleLine = true,
                        visualTransformation = if (showDecryptPassphraseText) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showDecryptPassphraseText = !showDecryptPassphraseText }) {
                                Icon(
                                    imageVector = if (showDecryptPassphraseText) Icons.Filled.VisibilityOff else Icons.Filled.Visibility,
                                    contentDescription = if (showDecryptPassphraseText) "Hide passphrase" else "Show passphrase"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("backup_decrypt_passphrase_input")
                    )
                    if (!decryptError.isNullOrBlank()) {
                        Text(
                            decryptError!!,
                            style = MaterialTheme.typography.bodySmall,
                            color = statusColors.critical
                        )
                    }
                    if (decryptBusy) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                            Text("Decrypting…", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = !decryptBusy && decryptPassphrase.isNotEmpty(),
                    onClick = {
                        decryptBusy = true
                        val pw = decryptPassphrase
                        scope.launch {
                            val res = withContext(Dispatchers.Default) {
                                ReadyBackupCrypto.decryptBackup(encryptedPayload, pw)
                            }
                            decryptBusy = false
                            res.onSuccess { plainJson ->
                                pendingEncryptedImport = null
                                decryptPassphrase = ""
                                decryptError = null
                                onImportBackup(plainJson)
                            }.onFailure { err ->
                                decryptError = err.message ?: "Wrong passphrase or corrupted backup."
                            }
                        }
                    },
                    modifier = Modifier.testTag("backup_decrypt_confirm")
                ) { Text("Decrypt & Import") }
            },
            dismissButton = {
                TextButton(
                    enabled = !decryptBusy,
                    onClick = {
                        pendingEncryptedImport = null
                        decryptPassphrase = ""
                        decryptError = null
                    }
                ) { Text("Cancel") }
            }
        )
    }

    if (showPasteImportDialog) {
        AlertDialog(
            onDismissRequest = { showPasteImportDialog = false },
            title = { Text("Import Ready Backup") },
            text = {
                OutlinedTextField(
                    value = pasteJsonText,
                    onValueChange = { pasteJsonText = it },
                    label = { Text("Paste exported JSON or .ready-enc text") },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                Button(
                    enabled = pasteJsonText.isNotBlank(),
                    onClick = {
                        val pasted = pasteJsonText
                        pasteJsonText = ""
                        showPasteImportDialog = false
                        handleIncomingBackupText(pasted)
                    }
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showPasteImportDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showRestoreConfirm) {
        AlertDialog(
            onDismissRequest = { showRestoreConfirm = false },
            title = { Text("Restore starter preparedness items?") },
            text = { Text("Re-adds any missing starter supplies, checklists, and scenarios without deleting your existing items.") },
            confirmButton = {
                Button(onClick = {
                    onRestoreStarterData()
                    showRestoreConfirm = false
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { showRestoreConfirm = false }) { Text("Cancel") }
            }
        )
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text("Clear all local Ready data?") },
            text = { Text("Removes all locally stored supplies, lists, scenarios, contacts, and logs on this device. Export a JSON backup first if you want a copy.") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = statusColors.critical,
                        contentColor = Color.White
                    ),
                    onClick = {
                        onClearAllLocalData()
                        showClearConfirm = false
                    }
                ) { Text("Clear All") }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CustomizeToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    testTag: String,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurface)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag(testTag)
        )
    }
}
