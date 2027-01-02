package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "fieldstead_prefs")

enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("System")
}

enum class ReadyAccent(
    val label: String,
    val darkPrimaryHex: Long,
    val darkOnPrimaryHex: Long,
    val darkContainerHex: Long,
    val lightPrimaryHex: Long,
    val lightOnPrimaryHex: Long,
    val lightContainerHex: Long
) {
    AMBER("Amber", 0xFFF5A524, 0xFF1A1203, 0xFF2E2210, 0xFFD97D06, 0xFFFFFFFF, 0xFFFAECDA),
    GREEN("Forest", 0xFF8FCF6A, 0xFF0E200B, 0xFF1E2D1A, 0xFF3F8F2A, 0xFFFFFFFF, 0xFFE5F2E2),
    BLUE("Cobalt", 0xFF6CB4E6, 0xFF081F30, 0xFF162835, 0xFF2F7FB8, 0xFFFFFFFF, 0xFFE4F0F8),
    CORAL("Ember", 0xFFF06A5C, 0xFFFFFFFF, 0xFF331B19, 0xFFD2402F, 0xFFFFFFFF, 0xFFFBE9E7),
    TEAL("Sage Teal", 0xFF38C9B6, 0xFF06211E, 0xFF142D2A, 0xFF0F766E, 0xFFFFFFFF, 0xFFE1F5F2),
    SLATE("Tactical Slate", 0xFFB5C2B7, 0xFF141916, 0xFF252D28, 0xFF475569, 0xFFFFFFFF, 0xFFE8EDF2)
}

enum class ReadyModule(val key: String, val label: String, val areaKeys: Set<String>) {
    SCENARIOS("scenarios", "Scenarios & crisis log", setOf("plans")),
    HOUSEHOLD("household", "Household & meds", emptySet()),
    COMMS("comms", "Comms & radio", setOf("comms")),
    DOCUMENTS("documents", "Documents", setOf("documents")),
    POWER("power", "Power & batteries", setOf("power")),
    CASH("cash", "Cash reserves", setOf("cash")),
    SHOPPING("shopping", "Shopping list", emptySet()),
    TASKS("tasks", "Tasks & maintenance", setOf("maintenance")),
    SKILLS("skills", "Skills", setOf("skills")),
    TOOLS("tools", "Field tools & guides", emptySet())
}

enum class AiMode(val label: String, val description: String) {
    AUTO("Auto (Hub, else Local)", "Uses Ready server AI when online and active, falls back to your local AI"),
    HUB("Ready Hub Server", "Uses the DeepSeek assistant hosted on your Ready server"),
    LOCAL("Local / Direct AI", "Connects directly to Ollama, LM Studio, DeepSeek, or any OpenAI-compatible endpoint")
}

enum class LocalAiPreset(
    val label: String,
    val defaultUrl: String,
    val defaultModel: String,
    val requiresApiKey: Boolean
) {
    OLLAMA(
        label = "Ollama (Local / LAN)",
        defaultUrl = "http://192.168.1.100:11434/v1",
        defaultModel = "llama3.2",
        requiresApiKey = false
    ),
    DEEPSEEK(
        label = "DeepSeek Direct API",
        defaultUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        requiresApiKey = true
    ),
    OPENAI_COMPAT(
        label = "OpenAI-Compatible",
        defaultUrl = "http://192.168.1.100:1234/v1",
        defaultModel = "local-model",
        requiresApiKey = false
    )
}

data class AiConfig(
    val mode: AiMode = AiMode.AUTO,
    val localPreset: LocalAiPreset = LocalAiPreset.OLLAMA,
    val localBaseUrl: String = "",
    val localModel: String = "",
    val localApiKey: String = "",
    val hubModel: String = "",
    /** Custom instructions; the same text as the Hub's "ai_instructions" setting once synced. */
    val customSystemPrompt: String = ""
) {
    val normalizedLocalUrl: String
        get() = localBaseUrl.trim().trimEnd('/')

    val isLocalConfigured: Boolean
        get() = normalizedLocalUrl.isNotEmpty() &&
            ServerConfig.isValidServerUrl(normalizedLocalUrl) &&
            localModel.trim().isNotEmpty()
}

data class HouseholdSettings(
    val householdName: String = "My Household",
    val location: String = "",
    val climate: String = "temperate",
    val targetDays: Int = 14,
    val waterPerPersonL: Double = 3.8,
    val kcalPerPerson: Int = 2000,
    val cashTarget: Double = 1000.0,
    val currency: String = "USD",
    val units: String = "metric",
    val expiryWarnDays: Int = 45
) {
    val isImperial: Boolean get() = units.equals("imperial", ignoreCase = true)
}

data class CustomizeSettings(
    val themeMode: ThemeMode = ThemeMode.DARK,
    val accent: ReadyAccent = ReadyAccent.AMBER,
    val compactMode: Boolean = false,
    val showAssistant: Boolean = true,
    val showDashKpis: Boolean = true,
    val showDashAreas: Boolean = true,
    val showDashScenarios: Boolean = true,
    val showDashAlerts: Boolean = true,
    val hiddenModules: Set<String> = emptySet()
) {
    fun isModuleVisible(module: ReadyModule): Boolean = module.key !in hiddenModules
    fun isModuleVisible(key: String): Boolean = key !in hiddenModules
    fun isAreaVisible(areaKey: String): Boolean {
        val mod = ReadyModule.entries.find { areaKey in it.areaKeys } ?: return true
        return isModuleVisible(mod)
    }
}

data class ReminderSettings(
    val enabled: Boolean = false,
    val notifyExpiringSupplies: Boolean = true,
    val notifyOverdueTasks: Boolean = true,
    val notifyGeneratorExercise: Boolean = true,
    val notifyMedications: Boolean = true,
    val notifyPowerStations: Boolean = true,
    val notifyKits: Boolean = true,
    val notifyWarranties: Boolean = true,
    val notifyVehicles: Boolean = true,
    val notifyLowStock: Boolean = false,
    /** Official weather alerts, asked from the Hub every 15 minutes or so. */
    val notifyHubAlerts: Boolean = true,
    /** Home sensors, asked along with them. */
    val notifySensorAlerts: Boolean = true,
    /** Stay connected to the Hub to get both at once (HubAlertService). */
    val instantAlerts: Boolean = false,
    /** Follow the official alerts of the place where the phone is, asked by the phone itself. Also shown when reminders are off. */
    val positionAlerts: Boolean = false,
    /** Hours between reminders about the plan. Alerts from the Hub do not wait for it. */
    val intervalHours: Int = 24
)

/** "Share my position". [deviceId]: how the Hub tells this phone from the others. [forget]: turned off, but the Hub was not told yet. */
data class PositionSharing(
    val on: Boolean = false, val name: String = "", val deviceId: String = "", val forget: Boolean = false,
    /** Family sharing is off ([FamilySharing]): [on] is false whatever the user chose, which is [chosen]. */
    val paused: Boolean = false, val chosen: Boolean = on
)

/** The one switch for all that this phone shares with the family: what it covers, and whether it is off. What was chosen stays as it is meanwhile. */
data class FamilySharing(val off: Boolean = false, val position: Boolean = false, val radio: Boolean = false, val near: Boolean = false, val bitchat: Boolean = false, val handheld: Boolean = false) {
    /** Whether there is something to switch. */
    val any get() = off || position || radio || near || bitchat || handheld
}

/** Messages and the MeshCore radio. The name and the device are those of "Share my position". [radio]: a `RadioAddress`, empty without one. */
data class MessagingSettings(
    val name: String = "", val deviceId: String = "", val radio: String = "", val radioName: String = "",
    val messages: com.example.data.repository.Route = com.example.data.repository.Route.AUTO,
    val positions: com.example.data.repository.Route = com.example.data.repository.Route.AUTO,
    /** Messages from phone to phone, over Bluetooth and Wi-Fi Direct. */
    val nearBluetooth: Boolean = false, val nearWifi: Boolean = false,
    /** Whether phones of other families are used to pass on sealed messages, theirs and one's own. */
    val nearRelay: Boolean = false,
    /** Whether nearby phones of the family give each other maps and documents. */
    val nearFiles: Boolean = true,
    /** The Bluetooth mesh of the Bitchat apps, and the name that everyone there sees; empty for a made-up one. */
    val bitchat: Boolean = false, val bitName: String = "",
    /** A handheld radio with a packet modem: `ble:<address>`, empty without one, and its name. */
    val handheld: String = "", val handheldName: String = "",
    /** What this person's station is called on the air. Nothing is sent without it. */
    val callSign: String = "",
    /** Ask the repeaters for packets (digipeaters) to repeat what is sent. */
    val digipeat: Boolean = false,
    /** Whether the position goes by the handheld radio too, while it is shared. */
    val handheldPositions: Boolean = false,
    /** The handheld radio is on an FRS or GMRS channel, which has other rules ([com.example.packet.Frs]) and needs no amateur call sign. */
    val frs: Boolean = false,
    /** Family sharing is off ([FamilySharing]): there is no radio, no handheld, no Bitchat and no nearby phones here, whatever the user chose, which is in [chosen]. */
    val paused: Boolean = false, private val kept: MessagingSettings? = null
) {
    /** As the user set it up, also while family sharing is off. For showing and planning, never for connecting. */
    val chosen: MessagingSettings get() = kept ?: this
    val near get() = nearBluetooth || nearWifi
    val sharesFiles get() = near && nearFiles
    /** Strangers' phones only meet over Bluetooth: the Wi-Fi network is the family's. */
    val relays get() = nearRelay && nearBluetooth
    /** Whether the position goes out by the handheld radio every few minutes. */
    val packetPositions get() = handheldReady && !frs && handheldPositions
    /** Whether something can be sent by the handheld radio. */
    val handheldReady get() = handheld.isNotEmpty() && (frs || callSign.isNotEmpty())
    /** Whether this phone's user has said who they are. */
    val ready get() = name.isNotBlank() && deviceId.isNotBlank()
}

data class VaultLockSettings(
    val enabled: Boolean = false,
    val lockEntireApp: Boolean = false // false = protects Documents/Cash & Household/Medical; true = protects entire app
)

enum class ServerAuthMode(val label: String) {
    DIRECT("Direct URL"),
    HOME_ASSISTANT("Home Assistant App")
}

data class ServerConfig(
    val authMode: ServerAuthMode = ServerAuthMode.DIRECT,
    val serverUrl: String = "",
    val passcode: String = "",
    val sessionCookie: String = "",
    val customHeaderName: String = "",
    val customHeaderValue: String = "",
    val autoSyncOnReconnect: Boolean = true,
    val lastSyncedAtMillis: Long = 0L,
    val lastSyncError: String = "",
    // Home Assistant Ingress authentication
    val haUrl: String = "",
    val haAccessToken: String = "",
    val haRefreshToken: String = "",
    val haTokenExpiresAtMillis: Long = 0L,
    val haAddonSlug: String = "",
    val haAddonName: String = "",
    val haIngressPath: String = "",
    val haIngressSession: String = ""
) {
    val normalizedBaseUrl: String
        get() = serverUrl.trim().trimEnd('/')

    val normalizedHaUrl: String
        get() = haUrl.trim().trimEnd('/')

    val normalizedIngressPath: String
        get() = sanitizeIngressPath(haIngressPath)

    val effectiveBaseUrl: String
        get() = if (authMode == ServerAuthMode.HOME_ASSISTANT) {
            if (normalizedHaUrl.isNotEmpty() && normalizedIngressPath.isNotEmpty()) {
                "$normalizedHaUrl$normalizedIngressPath"
            } else {
                ""
            }
        } else {
            normalizedBaseUrl
        }

    val isConfigured: Boolean
        get() = if (authMode == ServerAuthMode.HOME_ASSISTANT) {
            isValidServerUrl(normalizedHaUrl) &&
                normalizedIngressPath.isNotEmpty() &&
                (haAccessToken.isNotBlank() || haRefreshToken.isNotBlank())
        } else {
            normalizedBaseUrl.isNotEmpty() && isValidServerUrl(normalizedBaseUrl)
        }

    val isPlainHttp: Boolean
        get() = effectiveBaseUrl.startsWith("http://", ignoreCase = true)

    val displayEndpoint: String
        get() = if (authMode == ServerAuthMode.HOME_ASSISTANT) {
            val addonLabel = haAddonName.ifBlank { haAddonSlug.ifBlank { "Ready Add-on" } }
            "HA Ingress · $addonLabel ($normalizedHaUrl)"
        } else {
            normalizedBaseUrl
        }

    fun buildCookieHeader(
        overrideReadySession: String = sessionCookie,
        overrideIngressSession: String = haIngressSession
    ): String {
        val parts = mutableListOf<String>()
        if (authMode == ServerAuthMode.HOME_ASSISTANT && overrideIngressSession.isNotBlank()) {
            val safe = sanitizeCookieValue(overrideIngressSession)
            if (safe.isNotEmpty()) parts.add("ingress_session=$safe")
        }
        if (overrideReadySession.isNotBlank()) {
            val safe = sanitizeCookieValue(overrideReadySession)
            if (safe.isNotEmpty()) parts.add("ready_session=$safe")
        }
        return parts.joinToString("; ")
    }

    companion object {
        fun isValidServerUrl(raw: String): Boolean {
            val trimmed = raw.trim().trimEnd('/')
            if (trimmed.isEmpty()) return false
            val parsed = trimmed.toHttpUrlOrNull() ?: return false
            return (parsed.scheme == "http" || parsed.scheme == "https") && parsed.host.isNotBlank()
        }

        fun sanitizeIngressPath(raw: String): String {
            val cleaned = raw.trim()
                .replace(Regex("[\\r\\n\\s]"), "")
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
            if (cleaned.isEmpty()) return ""
            if (cleaned.contains("..")) return ""
            // Allow pasting full HA ingress URL or relative path
            val pathOnly = if (cleaned.startsWith("http://", true) || cleaned.startsWith("https://", true)) {
                cleaned.toHttpUrlOrNull()?.encodedPath?.trimEnd('/').orEmpty()
            } else {
                if (cleaned.startsWith("/")) cleaned else "/$cleaned"
            }
            if (pathOnly.isEmpty() || pathOnly.contains("..")) return ""
            return pathOnly
        }

        private fun sanitizeCookieValue(raw: String): String =
            raw.replace(Regex("[\\r\\n;]"), "").trim()
    }
}

class ThemePreferences(private val context: Context) {
    private val keyDarkMode = booleanPreferencesKey("tactical_dark_mode")
    private val keyThemeMode = stringPreferencesKey("ready_theme_mode")
    private val keyAccent = stringPreferencesKey("ready_accent")
    private val keyCompactMode = booleanPreferencesKey("ready_compact_mode")
    private val keyShowAssistant = booleanPreferencesKey("ready_show_assistant")
    private val keyShowDashKpis = booleanPreferencesKey("ready_show_dash_kpis")
    private val keyShowDashAreas = booleanPreferencesKey("ready_show_dash_areas")
    private val keyShowDashScenarios = booleanPreferencesKey("ready_show_dash_scenarios")
    private val keyShowDashAlerts = booleanPreferencesKey("ready_show_dash_alerts")
    private val keyHiddenModules = stringSetPreferencesKey("ready_hidden_modules")
    private val keyLargeReaderText = booleanPreferencesKey("large_reader_text")
    /** The map this phone opens on: "" = same as the Hub's default map, else a map source key ("osm", "esri-dark", "hub3", "local2", "pdf5"). */
    private val keyDefaultMap = stringPreferencesKey("ready_default_map")

    private val keyServerAuthMode = stringPreferencesKey("ready_server_auth_mode")
    private val keyServerUrl = stringPreferencesKey("ready_server_url")
    private val keyPasscode = stringPreferencesKey("ready_passcode")
    private val keySessionCookie = stringPreferencesKey("ready_session_cookie")
    private val keyCustomHeaderName = stringPreferencesKey("ready_custom_header_name")
    private val keyCustomHeaderValue = stringPreferencesKey("ready_custom_header_value")
    private val keyAutoSync = booleanPreferencesKey("ready_auto_sync")
    private val keyLastSyncedAt = longPreferencesKey("ready_last_synced_at")
    private val keyLastSyncError = stringPreferencesKey("ready_last_sync_error")

    // Home Assistant Ingress credentials
    private val keyHaUrl = stringPreferencesKey("ready_ha_url")
    private val keyHaAccessToken = stringPreferencesKey("ready_ha_access_token")
    private val keyHaRefreshToken = stringPreferencesKey("ready_ha_refresh_token")
    private val keyHaTokenExpiresAt = longPreferencesKey("ready_ha_token_expires_at")
    private val keyHaAddonSlug = stringPreferencesKey("ready_ha_addon_slug")
    private val keyHaAddonName = stringPreferencesKey("ready_ha_addon_name")
    private val keyHaIngressPath = stringPreferencesKey("ready_ha_ingress_path")
    private val keyHaIngressSession = stringPreferencesKey("ready_ha_ingress_session")

    // Household profile settings
    private val keyHouseholdName = stringPreferencesKey("ready_household_name")
    private val keyLocation = stringPreferencesKey("ready_household_location")
    private val keyClimate = stringPreferencesKey("ready_household_climate")
    private val keyTargetDays = intPreferencesKey("ready_target_days")
    private val keyWaterPerPersonL = doublePreferencesKey("ready_water_per_person_l")
    private val keyKcalPerPerson = intPreferencesKey("ready_kcal_per_person")
    private val keyCashTarget = doublePreferencesKey("ready_cash_target")
    private val keyCurrency = stringPreferencesKey("ready_currency")
    private val keyUnits = stringPreferencesKey("ready_units")
    private val keyExpiryWarnDays = intPreferencesKey("ready_expiry_warn_days")

    // AI assistant configuration (Local + Hub)
    private val keyAiMode = stringPreferencesKey("ready_ai_mode")
    private val keyAiLocalPreset = stringPreferencesKey("ready_ai_local_preset")
    private val keyAiLocalUrl = stringPreferencesKey("ready_ai_local_url")
    private val keyAiLocalModel = stringPreferencesKey("ready_ai_local_model")
    private val keyAiLocalApiKey = stringPreferencesKey("ready_ai_local_api_key")
    private val keyAiHubModel = stringPreferencesKey("ready_ai_hub_model")
    private val keyAiCustomPrompt = stringPreferencesKey("ready_ai_custom_prompt")
    private val keyAiCustomPromptHub = stringPreferencesKey("ready_ai_custom_prompt_hub")

    // Offline reminders & Biometric vault lock
    private val keyRemindersEnabled = booleanPreferencesKey("ready_reminders_enabled")
    private val keyRemindExpiring = booleanPreferencesKey("ready_remind_expiring")
    private val keyRemindTasks = booleanPreferencesKey("ready_remind_tasks")
    private val keyRemindGenerators = booleanPreferencesKey("ready_remind_generators")
    private val keyRemindHubAlerts = booleanPreferencesKey("ready_remind_hub_alerts")
    private val keyRemindSensors = booleanPreferencesKey("ready_remind_sensors")
    private val keyRemindMedications = booleanPreferencesKey("ready_remind_medications")
    private val keyRemindPowerStations = booleanPreferencesKey("ready_remind_power_stations")
    private val keyRemindKits = booleanPreferencesKey("ready_remind_kits")
    private val keyRemindWarranties = booleanPreferencesKey("ready_remind_warranties")
    private val keyRemindVehicles = booleanPreferencesKey("ready_remind_vehicles")
    private val keyRemindLowStock = booleanPreferencesKey("ready_remind_low_stock")
    private val keyInstantAlerts = booleanPreferencesKey("ready_instant_alerts")
    private val keyPositionAlerts = booleanPreferencesKey("ready_position_alerts")
    private val keySharePosition = booleanPreferencesKey("ready_share_position")
    private val keyShareName = stringPreferencesKey("ready_share_name")
    private val keyShareDevice = stringPreferencesKey("ready_share_device")
    private val keyShareForget = booleanPreferencesKey("ready_share_forget")
    /** Family sharing: absent when on, [LEAVING] while the others are told that the position is no longer shared, then [OFF]. */
    private val keySharingOff = stringPreferencesKey("ready_family_sharing_off")
    private val keyRadio = stringPreferencesKey("ready_mesh_radio")
    private val keyRadioName = stringPreferencesKey("ready_mesh_radio_name")
    private val keyNearBluetooth = booleanPreferencesKey("ready_near_bluetooth")
    private val keyNearWifi = booleanPreferencesKey("ready_near_wifi")
    private val keyNearRelay = booleanPreferencesKey("ready_near_relay")
    private val keyNearFiles = booleanPreferencesKey("ready_near_files")
    private val keyHandheld = stringPreferencesKey("ready_handheld")
    private val keyHandheldName = stringPreferencesKey("ready_handheld_name")
    private val keyCallSign = stringPreferencesKey("ready_call_sign")
    private val keyDigipeat = booleanPreferencesKey("ready_handheld_digipeat")
    private val keyHandheldPositions = booleanPreferencesKey("ready_handheld_positions")
    private val keyHandheldFrs = booleanPreferencesKey("ready_handheld_frs")
    private val keyBitchat = booleanPreferencesKey("ready_bitchat")
    private val keyBitName = stringPreferencesKey("ready_bitchat_name")
    private val keyMessageRoute = stringPreferencesKey("ready_message_route")
    private val keyPositionRoute = stringPreferencesKey("ready_position_route")
    private val keyReadAlerts = stringSetPreferencesKey("ready_read_alerts")
    private val keyUnsentReads = stringSetPreferencesKey("ready_unsent_read_alerts")
    private val keyUpdateChecks = booleanPreferencesKey("ready_update_checks")
    private val keyRemindIntervalHours = intPreferencesKey("ready_remind_interval_hours")
    private val keyVaultLockEnabled = booleanPreferencesKey("ready_vault_lock_enabled")
    private val keyVaultLockFullApp = booleanPreferencesKey("ready_vault_lock_full_app")

    private companion object { const val LEAVING = "leaving"; const val OFF = "off" }

    // What "Export phone data" carries over: settings the Hub does not have. Logins, passcodes and API keys stay out.
    // Whether the position is shared and nearby phones and Bitchat are used stay out too: a new phone asks again, and is another device.
    private val phoneStrings = listOf(keyThemeMode, keyAccent, keyDefaultMap, keyAiMode, keyAiLocalPreset, keyAiLocalUrl, keyAiLocalModel, keyAiHubModel, keyShareName, keyCallSign, keyMessageRoute, keyPositionRoute)
    private val phoneFlags = listOf(
        keyDarkMode, keyCompactMode, keyShowAssistant, keyShowDashKpis, keyShowDashAreas, keyShowDashScenarios, keyShowDashAlerts,
        keyLargeReaderText, keyRemindersEnabled, keyRemindExpiring, keyRemindTasks, keyRemindGenerators, keyRemindHubAlerts,
        keyRemindSensors, keyRemindMedications, keyRemindPowerStations, keyRemindKits, keyRemindWarranties, keyRemindVehicles,
        keyRemindLowStock, keyInstantAlerts, keyPositionAlerts, keyUpdateChecks, keyHandheldFrs
    )
    private val phoneLocks = listOf(keyVaultLockEnabled, keyVaultLockFullApp)
    private val phoneInts = listOf(keyKcalPerPerson, keyExpiryWarnDays, keyRemindIntervalHours)

    suspend fun exportPhoneSettings(): JSONObject {
        val prefs = context.dataStore.data.first()
        return JSONObject().apply {
            (phoneStrings + phoneFlags + phoneLocks + phoneInts + keyWaterPerPersonL).forEach { k -> prefs[k]?.let { put(k.name, it) } }
            prefs[keyHiddenModules]?.let { put(keyHiddenModules.name, JSONArray(it.toList())) }
            // Once agreed with a Hub, the assistant's instructions come back from there.
            if (prefs[keyAiCustomPromptHub].isNullOrBlank()) prefs[keyAiCustomPrompt]?.let { put(keyAiCustomPrompt.name, it) }
        }
    }

    /** [from] without what is about its user: for the phone of someone else. That phone chooses by itself who it is and what it says about where it is. */
    fun forSomeoneElse(from: JSONObject): JSONObject = JSONObject(from.toString()).apply {
        (listOf(keyShareName, keyCallSign, keyHandheldFrs, keyMessageRoute, keyPositionRoute, keyPositionAlerts, keyInstantAlerts, keyRemindersEnabled, keyUpdateChecks) + phoneLocks).forEach { remove(it.name) }
    }

    /** [canLock]: false on a phone without a screen lock, where turning on the app lock would shut the user out. */
    suspend fun importPhoneSettings(from: JSONObject, canLock: Boolean) {
        context.dataStore.edit { prefs ->
            phoneStrings.forEach { if (from.has(it.name)) prefs[it] = from.getString(it.name) }
            (if (canLock) phoneFlags + phoneLocks else phoneFlags).forEach { if (from.has(it.name)) prefs[it] = from.getBoolean(it.name) }
            phoneInts.forEach { if (from.has(it.name)) prefs[it] = from.getInt(it.name) }
            if (from.has(keyWaterPerPersonL.name)) prefs[keyWaterPerPersonL] = from.getDouble(keyWaterPerPersonL.name)
            from.optJSONArray(keyHiddenModules.name)?.let { a -> prefs[keyHiddenModules] = (0 until a.length()).map { a.getString(it) }.toSet() }
            if (prefs[keyAiCustomPrompt].isNullOrBlank() && from.has(keyAiCustomPrompt.name)) prefs[keyAiCustomPrompt] = from.getString(keyAiCustomPrompt.name)
        }
    }

    val isDarkMode: Flow<Boolean> = context.dataStore.data.map { prefs ->
        val mode = prefs[keyThemeMode]?.let { raw -> ThemeMode.entries.find { it.name == raw } }
        when (mode) {
            ThemeMode.DARK -> true
            ThemeMode.LIGHT -> false
            else -> prefs[keyDarkMode] ?: true
        }
    }

    val customizeSettings: Flow<CustomizeSettings> = context.dataStore.data.map { prefs ->
        val legacyDark = prefs[keyDarkMode] ?: true
        val mode = prefs[keyThemeMode]?.let { raw -> ThemeMode.entries.find { it.name == raw } }
            ?: if (legacyDark) ThemeMode.DARK else ThemeMode.LIGHT
        val accent = prefs[keyAccent]?.let { raw -> ReadyAccent.entries.find { it.name == raw } }
            ?: ReadyAccent.AMBER
        CustomizeSettings(
            themeMode = mode,
            accent = accent,
            compactMode = prefs[keyCompactMode] ?: false,
            showAssistant = prefs[keyShowAssistant] ?: true,
            showDashKpis = prefs[keyShowDashKpis] ?: true,
            showDashAreas = prefs[keyShowDashAreas] ?: true,
            showDashScenarios = prefs[keyShowDashScenarios] ?: true,
            showDashAlerts = prefs[keyShowDashAlerts] ?: true,
            hiddenModules = prefs[keyHiddenModules] ?: emptySet()
        )
    }

    val isLargeReaderText: Flow<Boolean> = context.dataStore.data.map { prefs ->
        prefs[keyLargeReaderText] ?: false
    }

    val householdSettings: Flow<HouseholdSettings> = context.dataStore.data.map { prefs ->
        HouseholdSettings(
            householdName = prefs[keyHouseholdName]?.ifBlank { "My Household" } ?: "My Household",
            location = prefs[keyLocation] ?: "",
            climate = prefs[keyClimate]?.ifBlank { "temperate" } ?: "temperate",
            targetDays = (prefs[keyTargetDays] ?: 14).coerceIn(1, 365),
            waterPerPersonL = (prefs[keyWaterPerPersonL] ?: 3.8).coerceIn(1.0, 20.0),
            kcalPerPerson = (prefs[keyKcalPerPerson] ?: 2000).coerceIn(800, 5000),
            cashTarget = (prefs[keyCashTarget] ?: 1000.0).coerceAtLeast(0.0),
            currency = prefs[keyCurrency]?.ifBlank { "USD" } ?: "USD",
            units = prefs[keyUnits]?.ifBlank { "metric" } ?: "metric",
            expiryWarnDays = (prefs[keyExpiryWarnDays] ?: 45).coerceIn(7, 365)
        ).also { com.example.data.model.ReadyInventoryItem.expiryWarnDays = it.expiryWarnDays }
    }

    val aiConfig: Flow<AiConfig> = context.dataStore.data.map { prefs ->
        val mode = prefs[keyAiMode]?.let { raw ->
            AiMode.entries.find { it.name == raw }
        } ?: AiMode.AUTO
        val preset = prefs[keyAiLocalPreset]?.let { raw ->
            LocalAiPreset.entries.find { it.name == raw }
        } ?: LocalAiPreset.OLLAMA
        AiConfig(
            mode = mode,
            localPreset = preset,
            localBaseUrl = prefs[keyAiLocalUrl] ?: "",
            localModel = prefs[keyAiLocalModel] ?: "",
            localApiKey = prefs[keyAiLocalApiKey] ?: "",
            hubModel = prefs[keyAiHubModel] ?: "",
            customSystemPrompt = prefs[keyAiCustomPrompt] ?: ""
        )
    }

    val serverConfig: Flow<ServerConfig> = context.dataStore.data.map { prefs ->
        val authMode = prefs[keyServerAuthMode]?.let { raw ->
            ServerAuthMode.entries.find { it.name == raw }
        } ?: ServerAuthMode.DIRECT
        ServerConfig(
            authMode = authMode,
            serverUrl = prefs[keyServerUrl] ?: "",
            passcode = prefs[keyPasscode] ?: "",
            sessionCookie = prefs[keySessionCookie] ?: "",
            customHeaderName = prefs[keyCustomHeaderName] ?: "",
            customHeaderValue = prefs[keyCustomHeaderValue] ?: "",
            autoSyncOnReconnect = prefs[keyAutoSync] ?: true,
            lastSyncedAtMillis = prefs[keyLastSyncedAt] ?: 0L,
            lastSyncError = prefs[keyLastSyncError] ?: "",
            haUrl = prefs[keyHaUrl] ?: "",
            haAccessToken = prefs[keyHaAccessToken] ?: "",
            haRefreshToken = prefs[keyHaRefreshToken] ?: "",
            haTokenExpiresAtMillis = prefs[keyHaTokenExpiresAt] ?: 0L,
            haAddonSlug = prefs[keyHaAddonSlug] ?: "",
            haAddonName = prefs[keyHaAddonName] ?: "",
            haIngressPath = prefs[keyHaIngressPath] ?: "",
            haIngressSession = prefs[keyHaIngressSession] ?: ""
        )
    }

    val reminderSettings: Flow<ReminderSettings> = context.dataStore.data.map { prefs ->
        ReminderSettings(
            enabled = prefs[keyRemindersEnabled] ?: false,
            notifyExpiringSupplies = prefs[keyRemindExpiring] ?: true,
            notifyOverdueTasks = prefs[keyRemindTasks] ?: true,
            notifyGeneratorExercise = prefs[keyRemindGenerators] ?: true,
            notifyMedications = prefs[keyRemindMedications] ?: true,
            notifyPowerStations = prefs[keyRemindPowerStations] ?: true,
            notifyKits = prefs[keyRemindKits] ?: true,
            notifyWarranties = prefs[keyRemindWarranties] ?: true,
            notifyVehicles = prefs[keyRemindVehicles] ?: true,
            notifyLowStock = prefs[keyRemindLowStock] ?: false,
            notifyHubAlerts = prefs[keyRemindHubAlerts] ?: true,
            // One switch covered both before.
            notifySensorAlerts = prefs[keyRemindSensors] ?: prefs[keyRemindHubAlerts] ?: true,
            instantAlerts = prefs[keyInstantAlerts] ?: false,
            positionAlerts = prefs[keyPositionAlerts] ?: false,
            intervalHours = (prefs[keyRemindIntervalHours] ?: 24).coerceIn(6, 168)
        )
    }

    val vaultLockSettings: Flow<VaultLockSettings> = context.dataStore.data.map { prefs ->
        VaultLockSettings(
            enabled = prefs[keyVaultLockEnabled] ?: false,
            lockEntireApp = prefs[keyVaultLockFullApp] ?: false
        )
    }

    suspend fun getServerConfigSnapshot(): ServerConfig = serverConfig.first()
    suspend fun getAiConfigSnapshot(): AiConfig = aiConfig.first()
    suspend fun getHouseholdSettingsSnapshot(): HouseholdSettings = householdSettings.first()
    suspend fun getCustomizeSettingsSnapshot(): CustomizeSettings = customizeSettings.first()
    /** Look for a new version of the app every day, and notify of it. */
    val updateChecks: Flow<Boolean> = context.dataStore.data.map { it[keyUpdateChecks] ?: true }
    suspend fun setUpdateChecks(on: Boolean) { context.dataStore.edit { it[keyUpdateChecks] = on } }

    suspend fun getReminderSettingsSnapshot(): ReminderSettings = reminderSettings.first()
    suspend fun getVaultLockSettingsSnapshot(): VaultLockSettings = vaultLockSettings.first()

    suspend fun saveReminderSettings(settings: ReminderSettings) {
        context.dataStore.edit { prefs ->
            prefs[keyRemindersEnabled] = settings.enabled
            prefs[keyRemindExpiring] = settings.notifyExpiringSupplies
            prefs[keyRemindTasks] = settings.notifyOverdueTasks
            prefs[keyRemindGenerators] = settings.notifyGeneratorExercise
            prefs[keyRemindMedications] = settings.notifyMedications
            prefs[keyRemindPowerStations] = settings.notifyPowerStations
            prefs[keyRemindKits] = settings.notifyKits
            prefs[keyRemindWarranties] = settings.notifyWarranties
            prefs[keyRemindVehicles] = settings.notifyVehicles
            prefs[keyRemindLowStock] = settings.notifyLowStock
            prefs[keyRemindHubAlerts] = settings.notifyHubAlerts
            prefs[keyRemindSensors] = settings.notifySensorAlerts
            prefs[keyInstantAlerts] = settings.instantAlerts
            prefs[keyPositionAlerts] = settings.positionAlerts
            prefs[keyRemindIntervalHours] = settings.intervalHours.coerceIn(6, 168)
        }
    }

    /** Alerts marked as read, see HubAlerts.read. Not in the phone's export: they last as long as the alert. */
    val readAlerts: Flow<Set<String>> = context.dataStore.data.map { it[keyReadAlerts] ?: emptySet() }

    /** Marks the Hub has not been told of yet, by key: read or unread. */
    suspend fun unsentReads(): Map<String, Boolean> = context.dataStore.data.first()[keyUnsentReads].orEmpty().associate { it.drop(1) to (it[0] == '+') }

    /** [tellHub]: keeps it in [unsentReads] until [forgetUnsentRead]. */
    suspend fun setAlertRead(key: String, read: Boolean, tellHub: Boolean) {
        context.dataStore.edit {
            it[keyReadAlerts] = if (read) it[keyReadAlerts].orEmpty() + key else it[keyReadAlerts].orEmpty() - key
            if (tellHub) it[keyUnsentReads] = it[keyUnsentReads].orEmpty() - "+$key" - "-$key" + (if (read) "+$key" else "-$key")
        }
    }

    suspend fun forgetUnsentRead(key: String, read: Boolean) {
        context.dataStore.edit { it[keyUnsentReads] = it[keyUnsentReads].orEmpty() - (if (read) "+$key" else "-$key") }
    }

    /** Takes over what the Hub says is [read] of the alerts it knows ([known]). What it was not told yet wins. */
    suspend fun adoptHubReads(read: Set<String>, known: Set<String>) {
        context.dataStore.edit {
            val unsent = it[keyUnsentReads].orEmpty()
            it[keyReadAlerts] = it[keyReadAlerts].orEmpty() - (known - read) + read + unsent.filter { u -> u[0] == '+' }.map { u -> u.drop(1) } - unsent.filter { u -> u[0] == '-' }.map { u -> u.drop(1) }.toSet()
        }
    }

    suspend fun forgetReadAlerts(ended: Set<String>) {
        context.dataStore.edit {
            it[keyReadAlerts] = it[keyReadAlerts].orEmpty() - ended
            it[keyUnsentReads] = it[keyUnsentReads].orEmpty().filter { u -> u.drop(1) !in ended }.toSet()
        }
    }

    val positionSharing: Flow<PositionSharing> = context.dataStore.data.map {
        val chosen = it[keySharePosition] ?: false
        val paused = it[keySharingOff] != null
        PositionSharing(chosen && !paused, it[keyShareName].orEmpty(), it[keyShareDevice].orEmpty(), it[keyShareForget] ?: false, paused, chosen)
    }

    val familySharing: Flow<FamilySharing> = context.dataStore.data.map {
        FamilySharing(it[keySharingOff] != null, it[keySharePosition] == true, !it[keyRadio].isNullOrEmpty(), it[keyNearBluetooth] == true || it[keyNearWifi] == true, it[keyBitchat] == true, !it[keyHandheld].isNullOrEmpty())
    }

    /** Family sharing off: the position at once, the radio, Bitchat and nearby phones with [finishPause]. Nothing that was chosen changes. True when the position was shared. */
    suspend fun pauseSharing(): Boolean {
        var shared = false
        context.dataStore.edit {
            if (it[keySharingOff] != null) return@edit
            it[keySharingOff] = LEAVING
            shared = it[keySharePosition] == true
            if (shared) it[keyShareForget] = true
        }
        return shared
    }

    /** Not when it was turned on again meanwhile. */
    suspend fun finishPause() {
        context.dataStore.edit { if (it[keySharingOff] == LEAVING) it[keySharingOff] = OFF }
    }

    suspend fun resumeSharing() {
        context.dataStore.edit {
            it.remove(keySharingOff)
            if (it[keySharePosition] == true) it[keyShareForget] = false
        }
    }

    suspend fun getPositionSharing(): PositionSharing = positionSharing.first()

    suspend fun startPositionSharing(name: String) {
        context.dataStore.edit {
            it[keySharePosition] = true
            it[keyShareName] = name.trim().take(60)
            if (it[keyShareDevice].isNullOrEmpty()) it[keyShareDevice] = java.util.UUID.randomUUID().toString()
            it[keyShareForget] = false
        }
    }

    suspend fun stopPositionSharing() {
        context.dataStore.edit {
            if (it[keySharePosition] == true) it[keyShareForget] = true
            it[keySharePosition] = false
        }
    }

    suspend fun positionForgotten() {
        context.dataStore.edit { it[keyShareForget] = false }
    }

    val messaging: Flow<MessagingSettings> = context.dataStore.data.map {
        val all = MessagingSettings(
            it[keyShareName].orEmpty(), it[keyShareDevice].orEmpty(), it[keyRadio].orEmpty(), it[keyRadioName].orEmpty(),
            com.example.data.repository.Route.of(it[keyMessageRoute]), com.example.data.repository.Route.of(it[keyPositionRoute]),
            it[keyNearBluetooth] == true, it[keyNearWifi] == true, it[keyNearRelay] == true, it[keyNearFiles] != false, it[keyBitchat] == true, it[keyBitName].orEmpty(), 
            it[keyHandheld].orEmpty(), it[keyHandheldName].orEmpty(), it[keyCallSign].orEmpty(), it[keyDigipeat] == true, it[keyHandheldPositions] == true, it[keyHandheldFrs] == true, paused = it[keySharingOff] != null
        )
        if (it[keySharingOff] == OFF) all.copy(radio = "", radioName = "", nearBluetooth = false, nearWifi = false, nearRelay = false, bitchat = false, handheld = "", handheldName = "", kept = all) else all
    }

    suspend fun getMessaging(): MessagingSettings = messaging.first()

    suspend fun setMessagingName(name: String) {
        context.dataStore.edit {
            it[keyShareName] = name.trim().replace(Regex("\\s+"), " ").take(60)
            if (it[keyShareDevice].isNullOrEmpty()) it[keyShareDevice] = java.util.UUID.randomUUID().toString()
        }
    }

    /** Empty: no radio. */
    suspend fun setRadio(address: String, name: String) {
        context.dataStore.edit { it[keyRadio] = address; it[keyRadioName] = name }
    }

    /** Empty: none. Another one starts without the position, which is only sent that way when the user says so. */
    suspend fun setHandheld(address: String, name: String) {
        context.dataStore.edit { it[keyHandheld] = address; it[keyHandheldName] = name; it[keyHandheldPositions] = false }
    }
    suspend fun setCallSign(call: String) { context.dataStore.edit { it[keyCallSign] = call } }
    suspend fun setDigipeat(on: Boolean) { context.dataStore.edit { it[keyDigipeat] = on } }
    suspend fun setFrs(on: Boolean) { context.dataStore.edit { it[keyHandheldFrs] = on; if (on) it[keyHandheldPositions] = false } }
    suspend fun setHandheldPositions(on: Boolean) { context.dataStore.edit { it[keyHandheldPositions] = on } }

    suspend fun setNearRelay(on: Boolean) { context.dataStore.edit { it[keyNearRelay] = on } }
    suspend fun setNearFiles(on: Boolean) { context.dataStore.edit { it[keyNearFiles] = on } }
    suspend fun setNearby(bluetooth: Boolean, wifi: Boolean) { context.dataStore.edit { it[keyNearBluetooth] = bluetooth; it[keyNearWifi] = wifi } }

    suspend fun setBitchat(on: Boolean) { context.dataStore.edit { it[keyBitchat] = on } }
    suspend fun setBitName(name: String) { context.dataStore.edit { it[keyBitName] = com.example.bitchat.Announcement.cleanName(name) } }

    suspend fun setMessageRoute(route: com.example.data.repository.Route) { context.dataStore.edit { it[keyMessageRoute] = route.name } }
    suspend fun setPositionRoute(route: com.example.data.repository.Route) { context.dataStore.edit { it[keyPositionRoute] = route.name } }

    suspend fun setPositionAlerts(on: Boolean) {
        context.dataStore.edit { it[keyPositionAlerts] = on }
    }

    suspend fun saveVaultLockSettings(settings: VaultLockSettings) {
        context.dataStore.edit { prefs ->
            prefs[keyVaultLockEnabled] = settings.enabled
            prefs[keyVaultLockFullApp] = settings.lockEntireApp
        }
    }

    suspend fun setDarkMode(enabled: Boolean) {
        context.dataStore.edit {
            it[keyDarkMode] = enabled
            it[keyThemeMode] = if (enabled) ThemeMode.DARK.name else ThemeMode.LIGHT.name
        }
    }

    suspend fun saveCustomizeSettings(settings: CustomizeSettings) {
        context.dataStore.edit { prefs ->
            prefs[keyThemeMode] = settings.themeMode.name
            if (settings.themeMode != ThemeMode.SYSTEM) {
                prefs[keyDarkMode] = settings.themeMode == ThemeMode.DARK
            }
            prefs[keyAccent] = settings.accent.name
            prefs[keyCompactMode] = settings.compactMode
            prefs[keyShowAssistant] = settings.showAssistant
            prefs[keyShowDashKpis] = settings.showDashKpis
            prefs[keyShowDashAreas] = settings.showDashAreas
            prefs[keyShowDashScenarios] = settings.showDashScenarios
            prefs[keyShowDashAlerts] = settings.showDashAlerts
            prefs[keyHiddenModules] = settings.hiddenModules
        }
    }

    val defaultMap: Flow<String> = context.dataStore.data.map { prefs -> prefs[keyDefaultMap] ?: "" }

    suspend fun setDefaultMap(source: String) {
        context.dataStore.edit { it[keyDefaultMap] = source }
    }

    suspend fun setLargeReaderText(enabled: Boolean) {
        context.dataStore.edit { it[keyLargeReaderText] = enabled }
    }

    suspend fun saveHouseholdSettings(settings: HouseholdSettings) {
        context.dataStore.edit { prefs ->
            prefs[keyHouseholdName] = settings.householdName.trim().ifBlank { "My Household" }
            prefs[keyLocation] = settings.location.trim()
            prefs[keyClimate] = settings.climate.trim().ifBlank { "temperate" }
            prefs[keyTargetDays] = settings.targetDays.coerceIn(1, 365)
            prefs[keyWaterPerPersonL] = settings.waterPerPersonL.coerceIn(1.0, 20.0)
            prefs[keyKcalPerPerson] = settings.kcalPerPerson.coerceIn(800, 5000)
            prefs[keyCashTarget] = settings.cashTarget.coerceAtLeast(0.0)
            prefs[keyCurrency] = settings.currency.trim().uppercase().ifBlank { "USD" }
            prefs[keyUnits] = if (settings.units.equals("imperial", true)) "imperial" else "metric"
            prefs[keyExpiryWarnDays] = settings.expiryWarnDays.coerceIn(7, 365)
        }
    }

    suspend fun saveAiConfig(
        mode: AiMode,
        localPreset: LocalAiPreset,
        localBaseUrl: String,
        localModel: String,
        localApiKey: String,
        hubModel: String
    ) {
        context.dataStore.edit { prefs ->
            prefs[keyAiMode] = mode.name
            prefs[keyAiLocalPreset] = localPreset.name
            prefs[keyAiLocalUrl] = localBaseUrl.trim().trimEnd('/')
            prefs[keyAiLocalModel] = localModel.trim()
            prefs[keyAiLocalApiKey] = localApiKey.trim()
            prefs[keyAiHubModel] = hubModel.trim()
        }
    }

    /** [hub] is the address of the Hub this text was last agreed with; null leaves it as it is. */
    suspend fun saveAiInstructions(text: String, hub: String? = null) {
        context.dataStore.edit { prefs ->
            prefs[keyAiCustomPrompt] = text.trim()
            if (hub != null) prefs[keyAiCustomPromptHub] = hub
        }
    }

    suspend fun aiInstructionsHub(): String = context.dataStore.data.first()[keyAiCustomPromptHub].orEmpty()

    suspend fun clearLocalAiCredentials() {
        context.dataStore.edit { prefs ->
            prefs[keyAiLocalUrl] = ""
            prefs[keyAiLocalModel] = ""
            prefs[keyAiLocalApiKey] = ""
        }
    }

    suspend fun saveServerConnection(
        serverUrl: String,
        passcode: String,
        customHeaderName: String,
        customHeaderValue: String,
        autoSyncOnReconnect: Boolean
    ) {
        context.dataStore.edit { prefs ->
            val cleanUrl = serverUrl.trim().trimEnd('/')
            val oldUrl = prefs[keyServerUrl] ?: ""
            val oldPass = prefs[keyPasscode] ?: ""
            prefs[keyServerAuthMode] = ServerAuthMode.DIRECT.name
            prefs[keyServerUrl] = cleanUrl
            prefs[keyPasscode] = passcode
            prefs[keyCustomHeaderName] = customHeaderName.trim()
            prefs[keyCustomHeaderValue] = customHeaderValue.trim()
            prefs[keyAutoSync] = autoSyncOnReconnect
            if (oldUrl != cleanUrl || oldPass != passcode) {
                prefs[keySessionCookie] = ""
            }
        }
    }

    suspend fun saveHomeAssistantConnection(
        haUrl: String,
        accessToken: String,
        refreshToken: String,
        tokenExpiresAtMillis: Long,
        addonSlug: String,
        addonName: String,
        ingressPath: String,
        ingressSession: String,
        passcode: String,
        autoSyncOnReconnect: Boolean
    ) {
        context.dataStore.edit { prefs ->
            val cleanHaUrl = haUrl.trim().trimEnd('/')
            val cleanIngressPath = ServerConfig.sanitizeIngressPath(ingressPath)
            val oldHaUrl = prefs[keyHaUrl] ?: ""
            val oldIngress = prefs[keyHaIngressPath] ?: ""
            prefs[keyServerAuthMode] = ServerAuthMode.HOME_ASSISTANT.name
            prefs[keyHaUrl] = cleanHaUrl
            prefs[keyHaAccessToken] = accessToken.trim()
            prefs[keyHaRefreshToken] = refreshToken.trim()
            prefs[keyHaTokenExpiresAt] = tokenExpiresAtMillis
            prefs[keyHaAddonSlug] = addonSlug.trim()
            prefs[keyHaAddonName] = addonName.trim()
            prefs[keyHaIngressPath] = cleanIngressPath
            prefs[keyHaIngressSession] = ingressSession.trim()
            prefs[keyPasscode] = passcode
            prefs[keyAutoSync] = autoSyncOnReconnect
            if (oldHaUrl != cleanHaUrl || oldIngress != cleanIngressPath) {
                prefs[keySessionCookie] = ""
            }
        }
    }

    suspend fun saveHomeAssistantOAuthTokens(
        haUrl: String,
        accessToken: String,
        refreshToken: String,
        expiresAtMillis: Long
    ) {
        context.dataStore.edit { prefs ->
            val cleanHaUrl = haUrl.trim().trimEnd('/')
            if (cleanHaUrl.isNotEmpty()) {
                prefs[keyHaUrl] = cleanHaUrl
            }
            prefs[keyHaAccessToken] = accessToken.trim()
            if (refreshToken.isNotBlank()) {
                prefs[keyHaRefreshToken] = refreshToken.trim()
            }
            prefs[keyHaTokenExpiresAt] = expiresAtMillis
        }
    }

    suspend fun updateHomeAssistantTokens(
        accessToken: String,
        refreshToken: String,
        expiresAtMillis: Long
    ) {
        context.dataStore.edit { prefs ->
            prefs[keyHaAccessToken] = accessToken.trim()
            if (refreshToken.isNotBlank()) {
                prefs[keyHaRefreshToken] = refreshToken.trim()
            }
            prefs[keyHaTokenExpiresAt] = expiresAtMillis
        }
    }

    suspend fun saveHaIngressPath(ingressPath: String) {
        val clean = ServerConfig.sanitizeIngressPath(ingressPath)
        if (clean.isNotEmpty()) {
            context.dataStore.edit { it[keyHaIngressPath] = clean }
        }
    }

    suspend fun saveHaIngressSession(ingressSession: String) {
        context.dataStore.edit { it[keyHaIngressSession] = ingressSession.trim() }
    }

    suspend fun saveSessionCookie(cookie: String) {
        context.dataStore.edit { it[keySessionCookie] = cookie }
    }

    suspend fun recordSyncResult(successAtMillis: Long?, errorMessage: String) {
        context.dataStore.edit { prefs ->
            if (successAtMillis != null) {
                prefs[keyLastSyncedAt] = successAtMillis
            }
            prefs[keyLastSyncError] = errorMessage
        }
    }

    suspend fun disconnectServer() {
        context.dataStore.edit { prefs ->
            prefs[keyServerAuthMode] = ServerAuthMode.DIRECT.name
            prefs[keyServerUrl] = ""
            prefs[keyPasscode] = ""
            prefs[keySessionCookie] = ""
            prefs[keyCustomHeaderName] = ""
            prefs[keyCustomHeaderValue] = ""
            prefs[keyLastSyncedAt] = 0L
            prefs[keyLastSyncError] = ""
            prefs[keyHaUrl] = ""
            prefs[keyHaAccessToken] = ""
            prefs[keyHaRefreshToken] = ""
            prefs[keyHaTokenExpiresAt] = 0L
            prefs[keyHaAddonSlug] = ""
            prefs[keyHaAddonName] = ""
            prefs[keyHaIngressPath] = ""
            prefs[keyHaIngressSession] = ""
            prefs.remove(keyUnsentReads)
        }
    }
}
