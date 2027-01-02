package com.example.data.repository

import com.example.data.remote.HubChatGone
import androidx.room.withTransaction
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.example.data.local.OnlineMap
import com.example.data.local.OnlineMaps
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.local.CachedSnapshotDao
import com.example.data.local.CustomizeSettings
import com.example.data.local.DocumentAttachmentDao
import com.example.data.local.HouseholdSettings
import com.example.data.local.KitTemplate
import com.example.data.local.PendingMutationDao
import com.example.data.local.ReadyAiDao
import com.example.data.local.ReadyRecordDao
import com.example.data.local.ReadySeedData
import com.example.data.local.RecordHistoryDao
import com.example.data.local.ScenarioTemplate
import com.example.data.local.SeedData
import com.example.data.local.ServerAuthMode
import com.example.data.local.ServerConfig
import com.example.data.local.SurvivalGuideDao
import com.example.data.local.SyncConflictDao
import com.example.data.local.ThemePreferences
import com.example.data.model.AiChatEntity
import com.example.data.local.PhonePosition
import com.example.data.model.HubAlerts
import com.example.data.model.PlaceAlerts
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.AiConflictMergeProposal
import com.example.data.model.AiImageAttachment
import com.example.data.model.AiMessageEntity
import com.example.data.model.AiToolChip
import com.example.data.model.CachedSnapshotEntity
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.HubAiStatus
import com.example.data.model.InventoryStatus
import com.example.data.model.LocalAiTestResult
import com.example.data.model.SyncConflictEntity
import com.example.data.model.MutationOp
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadinessSummary
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyCollections
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyCrisisLogEntry
import com.example.data.model.ReadyGoPlan
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyDocument
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyList
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRadioChannel
import com.example.data.model.ReadyRecordEntity
import com.example.data.model.ReadyReferenceCard
import com.example.data.model.ReadyScenario
import com.example.data.model.ReadyScenarioStep
import com.example.data.model.ReadyScenarioWithSteps
import com.example.data.model.ReadySkill
import com.example.data.model.ReadyTask
import com.example.data.model.ReadyVehicle
import com.example.data.model.ReadyWaypoint
import com.example.data.model.RecordHistoryEntity
import com.example.data.model.ServerDashboardCache
import com.example.data.model.SurvivalGuideEntity
import com.example.data.remote.AiTurnResult
import com.example.data.remote.ConnectionTestResult
import com.example.data.remote.HaAddonInfo
import com.example.data.remote.HaTokenResult
import com.example.data.remote.HomeAssistantAuthClient
import com.example.data.remote.LocalAiToolExecutor
import com.example.data.remote.ReadyAiService
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import com.example.mesh.unhex
import com.example.data.remote.withTranscript
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class SyncStatusState {
    LOCAL_ONLY,
    SYNCED,
    SYNCING,
    OFFLINE_QUEUED,
    CONFLICTS,
    ERROR
}

data class SyncStatusSnapshot(
    val state: SyncStatusState = SyncStatusState.LOCAL_ONLY,
    val isNetworkAvailable: Boolean = false,
    val pendingCount: Int = 0,
    val conflictCount: Int = 0,
    val lastSyncedAtMillis: Long = 0L,
    val message: String = "Offline local mode"
)

private data class LocalUndoAction(
    val collection: String,
    val recordId: Long,
    val previousEntity: ReadyRecordEntity?, // null means record was newly created
    /** What an update changed: only that is put back. */
    val fields: Set<String> = emptySet()
)

private const val AI_MODEL = "ai_model"

/** [fields] as they were in [before]: null for one that was not there. */
internal fun fieldsBefore(before: JSONObject, fields: Set<String>): JSONObject =
    JSONObject().apply { fields.forEach { put(it, before.opt(it) ?: JSONObject.NULL) } }

/** Free space kept when saving files, so the phone never fills up. */
internal const val SPACE_TO_LEAVE = 200L * 1024 * 1024

private const val AI_INSTRUCTIONS = "ai_instructions"

/** Longest custom instructions for the assistant; the Hub uses the same limit. */
const val AI_INSTRUCTIONS_MAX = 8000

/** Joins the Hub's and the phone's custom instructions so that neither is lost, without repeating one in the other. */
internal fun mergeAiInstructions(hub: String, phone: String): String = when {
    hub.contains(phone) -> hub
    phone.contains(hub) -> phone
    else -> "$hub\n\n$phone"
}

class FieldsteadRepository(
    context: Context,
    /** Used to apply a Hub refresh in one transaction, so screens never see the half-replaced data. */
    private val database: com.example.data.local.FieldsteadDatabase,
    private val guideDao: SurvivalGuideDao,
    private val recordDao: ReadyRecordDao,
    private val mutationDao: PendingMutationDao,
    private val conflictDao: SyncConflictDao,
    private val snapshotDao: CachedSnapshotDao,
    private val aiDao: ReadyAiDao,
    private val historyDao: RecordHistoryDao,
    private val docAttachmentDao: DocumentAttachmentDao,
    private val themePreferences: ThemePreferences,
    private val apiClient: ReadyApiClient = ReadyApiClient(),
    private val aiService: ReadyAiService = ReadyAiService(),
    private val haAuthClient: HomeAssistantAuthClient = HomeAssistantAuthClient(),
    private val alertClient: com.example.data.remote.OfficialAlertClient = com.example.data.remote.OfficialAlertClient(),
    private val locate: suspend (Context) -> PhonePosition.Fix? = PhonePosition::current
) {
    companion object {
        /** The Hub numbers the maps of its library from here (`LIBRARY_MAPS` in its `server/maps.mjs`). */
        internal const val HUB_LIBRARY_MAPS = 1_000_000_000L
        private const val HUB_ALERTS = "hub_alerts"
        private const val PEOPLE = "people_positions"

        /** The lowest number given to a record made on this phone. */
        private const val OFFLINE_ID = "offline_id"

        /** What the phone asked the weather services itself: {"home": …, "here": …}, see HubAlerts.parsePlace. */
        private const val PLACE_ALERTS = "place_alerts"
        private const val PLACE_CHECK_MS = 10 * 60_000L

        /** How long the Hub's word on home is good enough. It asks every 10 minutes. */
        private const val HUB_ALERTS_GOOD_MS = 30 * 60_000L

        /** [hub] plus the fields of [local] that the Hub's copy lacks (fields only this device keeps). */
        internal fun withLocalOnlyFields(hub: JSONObject, local: JSONObject?): JSONObject {
            if (local == null) return hub
            val out = JSONObject(hub.toString())
            val keys = local.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (!out.has(k)) out.put(k, local.get(k))
            }
            return out
        }

        @Volatile private var shared: FieldsteadRepository? = null

        /** The app's one repository, shared by the screens and the background checks. */
        fun get(context: Context): FieldsteadRepository = shared ?: synchronized(this) {
            shared ?: com.example.data.local.FieldsteadDatabase.getInstance(context.applicationContext).let { db ->
                FieldsteadRepository(
                    context = context.applicationContext,
                    database = db,
                    guideDao = db.survivalGuideDao(),
                    recordDao = db.readyRecordDao(),
                    mutationDao = db.pendingMutationDao(),
                    conflictDao = db.syncConflictDao(),
                    snapshotDao = db.cachedSnapshotDao(),
                    aiDao = db.readyAiDao(),
                    historyDao = db.recordHistoryDao(),
                    docAttachmentDao = db.documentAttachmentDao(),
                    themePreferences = ThemePreferences(context.applicationContext)
                )
            }.also { shared = it }
        }
    }

    private val appContext = context.applicationContext
    private val repoScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val seedMutex = Mutex()
    private val syncMutex = Mutex()
    private var seeded = false
    /** The Hub's numbers of records made on this phone, by the number they had here: an open page or form may still hold that one. */
    private val numbers = MutableStateFlow<Map<Pair<String, Long>, Long>>(emptyMap())
    private fun numberNow(collection: String, id: Long): Long = if (id < 0L) numbers.value[collection to id] ?: id else id
    /** The lowest number given out since the app started, as the kept one goes away with the Hub's connection. */
    @Volatile private var lowestId = 0L
    private val localUndoBatches = java.util.concurrent.ConcurrentHashMap<String, List<LocalUndoAction>>()

    private val _isNetworkOnline = MutableStateFlow(checkCurrentNetwork())
    val isNetworkOnline: StateFlow<Boolean> = _isNetworkOnline.asStateFlow()

    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    private val _syncMessage = MutableStateFlow("")

    val serverConfig: Flow<ServerConfig> = themePreferences.serverConfig
    /** The Hub's model is a setting of the Hub, the same for everyone who uses it. */
    val aiConfig: Flow<AiConfig> = combine(themePreferences.aiConfig, observePlanSettings()) { c, s ->
        if (s.has(AI_MODEL)) c.copy(hubModel = s.optString(AI_MODEL)) else c
    }

    suspend fun saveHubModel(model: String) {
        val current = observePlanSettings().first()
        if (current.has(AI_MODEL) && model.isNotBlank() && current.optString(AI_MODEL) != model) savePlanSettings(JSONObject().put(AI_MODEL, model))
    }
    val householdSettings: Flow<HouseholdSettings> = themePreferences.householdSettings
    val customizeSettings: Flow<CustomizeSettings> = themePreferences.customizeSettings
    val pendingMutations: Flow<List<PendingMutationEntity>> = mutationDao.observeAll()
    val pendingMutationCount: Flow<Int> = mutationDao.observeCount()
    val syncConflicts: Flow<List<SyncConflictEntity>> = conflictDao.observeAll()
    val syncConflictCount: Flow<Int> = conflictDao.observeCount()
    val recordHistory: Flow<List<RecordHistoryEntity>> = historyDao.observeRecent()
    val documentAttachments: Flow<List<DocumentAttachmentEntity>> = docAttachmentDao.observeAll()
    val aiChats: Flow<List<AiChatEntity>> = aiDao.observeChats()

    fun observeAiMessages(chatId: Long): Flow<List<AiMessageEntity>> = aiDao.observeMessages(chatId)

    private val standInHelper = MutableStateFlow(StandInHelper())

    val syncStatus: Flow<SyncStatusSnapshot> = combine(
        serverConfig,
        isNetworkOnline,
        isSyncing,
        combine(pendingMutationCount, syncConflictCount, standInHelper) { p, c, h -> Triple(p, c, h.name.takeIf { h.at > 0 }) },
        _syncMessage
    ) { cfg, online, syncing, (pending, conflicts, helper), liveMsg ->
        val state = when {
            !cfg.isConfigured -> SyncStatusState.LOCAL_ONLY
            syncing -> SyncStatusState.SYNCING
            conflicts > 0 -> SyncStatusState.CONFLICTS
            !online -> SyncStatusState.OFFLINE_QUEUED
            cfg.lastSyncError.isNotBlank() && pending > 0 -> SyncStatusState.ERROR
            cfg.lastSyncError.isNotBlank() -> SyncStatusState.ERROR
            pending > 0 -> SyncStatusState.OFFLINE_QUEUED
            else -> SyncStatusState.SYNCED
        }
        val msg = when {
            liveMsg.isNotBlank() && syncing -> liveMsg
            !cfg.isConfigured -> "Offline local mode"
            syncing -> "Syncing with Ready server…"
            conflicts > 0 -> "$conflicts sync conflict(s) — tap to resolve"
            helper != null -> "Shared with $helper's phone, standing in for the Hub"
            !online && pending > 0 -> "Offline • $pending action(s) queued"
            !online -> "Offline • cached locally"
            cfg.lastSyncError.isNotBlank() -> cfg.lastSyncError
            pending > 0 -> "$pending action(s) pending sync"
            cfg.lastSyncedAtMillis > 0L -> "Synced with Ready server"
            else -> "Ready to sync"
        }
        SyncStatusSnapshot(
            state = state,
            isNetworkAvailable = online,
            pendingCount = pending,
            conflictCount = conflicts,
            lastSyncedAtMillis = cfg.lastSyncedAtMillis,
            message = msg
        )
    }

    init {
        registerConnectivityMonitor()
        // The app was ended while family sharing was being turned off.
        repoScope.launch { runCatching { themePreferences.finishPause() } }
    }

    private fun checkCurrentNetwork(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Whether there is a network, asked again when there was none before. Android can say so for a moment, to an app in the background or between two networks,
     * and does not always tell when that is over: without another look the app stayed offline until it was stopped.
     */
    private fun networkNow(): Boolean {
        if (!_isNetworkOnline.value && checkCurrentNetwork()) _isNetworkOnline.value = true
        return _isNetworkOnline.value
    }

    /** On mobile data, or on a connection with a limit: large downloads ask first. */
    fun isMetered(): Boolean = runCatching { (appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager).isActiveNetworkMetered }.getOrDefault(false)

    private fun registerConnectivityMonitor() {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching {
            cm.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val wasOffline = !_isNetworkOnline.value
                    _isNetworkOnline.value = true
                    if (wasOffline) {
                        repoScope.launch {
                            val cfg = themePreferences.getServerConfigSnapshot()
                            if (cfg.isConfigured && cfg.autoSyncOnReconnect) {
                                syncNow()
                            }
                        }
                    }
                }

                override fun onLost(network: Network) {
                    _isNetworkOnline.value = checkCurrentNetwork()
                }
            })
        }
    }

    // ---------------- Guides (Built-in Offline Library) ----------------

    val allGuides: Flow<List<SurvivalGuideEntity>> = guideDao.getAllGuides()

    fun getGuideById(guideId: String): Flow<SurvivalGuideEntity?> = guideDao.getGuideById(guideId)

    suspend fun toggleGuideBookmark(guideId: String, currentlyBookmarked: Boolean) {
        guideDao.updateBookmarked(guideId, !currentlyBookmarked)
    }

    suspend fun toggleGuideReviewed(guideId: String, currentlyReviewed: Boolean) {
        guideDao.updateReviewed(guideId, !currentlyReviewed)
    }

    // ---------------- Ready Collections (Offline Room Mirrors) ----------------

    val inventoryItems: Flow<List<ReadyInventoryItem>> =
        recordDao.observeCollection(ReadyCollections.INVENTORY)
            .map { rows -> rows.map(ReadyInventoryItem::fromRecord) }

    val listsWithItems: Flow<List<ReadyListWithItems>> = combine(
        recordDao.observeCollection(ReadyCollections.LISTS),
        recordDao.observeCollection(ReadyCollections.LIST_ITEMS)
    ) { lists, items ->
        val parsedItems = items.map(ReadyListItem::fromRecord).groupBy { it.listId }
        lists.map(ReadyList::fromRecord).map { list ->
            ReadyListWithItems(list = list, items = parsedItems[list.id].orEmpty())
        }
    }

    fun observeListWithItems(listId: Long): Flow<ReadyListWithItems?> =
        combine(listsWithItems, numbers) { all, _ -> all.find { it.list.id == numberNow(ReadyCollections.LISTS, listId) } ?: all.find { it.list.id == listId } }

    val scenariosWithSteps: Flow<List<ReadyScenarioWithSteps>> = combine(
        recordDao.observeCollection(ReadyCollections.SCENARIOS),
        recordDao.observeCollection(ReadyCollections.SCENARIO_STEPS)
    ) { scenarios, steps ->
        val parsedSteps = steps.map(ReadyScenarioStep::fromRecord).groupBy { it.scenarioId }
        scenarios.map(ReadyScenario::fromRecord).map { sc ->
            ReadyScenarioWithSteps(scenario = sc, steps = parsedSteps[sc.id].orEmpty())
        }
    }

    fun observeScenarioWithSteps(scenarioId: Long): Flow<ReadyScenarioWithSteps?> =
        combine(scenariosWithSteps, numbers) { all, _ -> all.find { it.scenario.id == numberNow(ReadyCollections.SCENARIOS, scenarioId) } ?: all.find { it.scenario.id == scenarioId } }

    val crisisLog: Flow<List<ReadyCrisisLogEntry>> =
        recordDao.observeCollection(ReadyCollections.CRISIS_LOG)
            .map { rows -> rows.map(ReadyCrisisLogEntry::fromRecord).sortedByDescending { it.at } }

    val tasks: Flow<List<ReadyTask>> =
        recordDao.observeCollection(ReadyCollections.TASKS)
            .map { rows -> rows.map(ReadyTask::fromRecord) }

    val referenceCards: Flow<List<ReadyReferenceCard>> =
        recordDao.observeCollection(ReadyCollections.REFERENCE_CARDS)
            .map { rows -> rows.map(ReadyReferenceCard::fromRecord) }

    val contacts: Flow<List<ReadyContact>> =
        recordDao.observeCollection(ReadyCollections.CONTACTS)
            .map { rows -> rows.map(ReadyContact::fromRecord).sortedByDescending { it.isIce } }

    val meetingPoints: Flow<List<ReadyMeetingPoint>> =
        recordDao.observeCollection(ReadyCollections.MEETING_POINTS)
            .map { rows -> rows.map(ReadyMeetingPoint::fromRecord) }

    val radioChannels: Flow<List<ReadyRadioChannel>> =
        recordDao.observeCollection(ReadyCollections.RADIO_CHANNELS)
            .map { rows -> rows.map(ReadyRadioChannel::fromRecord) }

    val members: Flow<List<ReadyMember>> =
        recordDao.observeCollection(ReadyCollections.MEMBERS)
            .map { rows -> rows.map(ReadyMember::fromRecord) }

    val medications: Flow<List<ReadyMedication>> =
        recordDao.observeCollection(ReadyCollections.MEDICATIONS)
            .map { rows -> rows.map(ReadyMedication::fromRecord) }

    val documents: Flow<List<ReadyDocument>> =
        recordDao.observeCollection(ReadyCollections.DOCUMENTS)
            .map { rows -> rows.map(ReadyDocument::fromRecord) }

    val cashStashes: Flow<List<ReadyCashStash>> =
        recordDao.observeCollection(ReadyCollections.CASH_STASHES)
            .map { rows -> rows.map(ReadyCashStash::fromRecord) }

    val skills: Flow<List<ReadySkill>> =
        recordDao.observeCollection(ReadyCollections.SKILLS)
            .map { rows -> rows.map(ReadySkill::fromEntity) }

    val powerDevices: Flow<List<ReadyPowerDevice>> =
        recordDao.observeCollection(ReadyCollections.POWER_DEVICES)
            .map { rows -> rows.map(ReadyPowerDevice::fromEntity) }

    val manuals: Flow<List<com.example.data.model.ReadyManual>> =
        recordDao.observeCollection(ReadyCollections.MANUALS)
            .map { rows -> rows.map(com.example.data.model.ReadyManual::fromRecord).sortedBy { it.name.lowercase() } }

    val equipmentDocs: Flow<List<com.example.data.model.ReadyEquipmentDoc>> =
        recordDao.observeCollection(ReadyCollections.EQUIPMENT_DOCS)
            .map { rows -> rows.map(com.example.data.model.ReadyEquipmentDoc::fromRecord).sortedBy { it.name.lowercase() } }

    val customTemplates: Flow<List<com.example.data.model.ReadyCustomTemplate>> =
        recordDao.observeCollection(ReadyCollections.CUSTOM_TEMPLATES)
            .map { rows -> rows.map(com.example.data.model.ReadyCustomTemplate::fromRecord) }

    val powerStations: Flow<List<ReadyPowerStation>> =
        recordDao.observeCollection(ReadyCollections.POWER_STATIONS)
            .map { rows -> rows.map(ReadyPowerStation::fromEntity) }

    val generators: Flow<List<ReadyGenerator>> =
        recordDao.observeCollection(ReadyCollections.GENERATORS)
            .map { rows -> rows.map(ReadyGenerator::fromRecord) }

    val powerLoads: Flow<List<ReadyPowerLoad>> =
        recordDao.observeCollection(ReadyCollections.POWER_LOADS)
            .map { rows -> rows.map(ReadyPowerLoad::fromRecord) }

    val vehicles: Flow<List<ReadyVehicle>> =
        recordDao.observeCollection(ReadyCollections.VEHICLES)
            .map { rows -> rows.map(ReadyVehicle::fromRecord) }

    val waypoints: Flow<List<ReadyWaypoint>> =
        recordDao.observeCollection(ReadyCollections.WAYPOINTS)
            .map { rows -> rows.map(ReadyWaypoint::fromRecord) }

    val routes: Flow<List<com.example.data.model.ReadyRoute>> =
        recordDao.observeCollection(ReadyCollections.ROUTES)
            .map { rows -> rows.map(com.example.data.model.ReadyRoute::fromRecord).sortedBy { it.name.lowercase() } }

    val cachedServerDashboard: Flow<ServerDashboardCache?> =
        snapshotDao.observeSnapshot("dashboard").map { snap ->
            ServerDashboardCache.parse(snap?.payloadJson)
        }

    private val alertsOfHub: Flow<HubAlerts> = snapshotDao.observeSnapshot(HUB_ALERTS)
        .map { HubAlerts.parse(it?.payloadJson, it?.updatedAtMillis ?: 0L) }

    /** Official alerts and Home Assistant sensors: as last heard from the Hub, with what the phone asked by itself. */
    val hubAlerts: Flow<HubAlerts> = combine(
        alertsOfHub, snapshotDao.observeSnapshot(PLACE_ALERTS), observePlanSettings(),
        themePreferences.reminderSettings.map { it.positionAlerts }, themePreferences.readAlerts
    ) { hub, places, plan, follow, read ->
        val j = runCatching { JSONObject(places?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
        val home = homeToWatch(ReadyPlanSettings.fromJson(plan))
        hub.withPlaces(
            home = HubAlerts.parsePlace(j.optJSONObject("home"))?.takeIf { it.key == home?.key },
            here = if (follow) HubAlerts.parsePlace(j.optJSONObject("here")) ?: PlaceAlerts() else null
        ).copy(read = read)
    }.distinctUntilChanged()

    /**
     * Marks an alert as read, or as unread: a read one stays listed, but no longer stands out or notifies. The Hub passes it on
     * to its browsers and to the other phones.
     */
    suspend fun setAlertRead(readKey: String, read: Boolean) {
        val tellHub = hubAlerts.first().isShared(readKey) && themePreferences.getServerConfigSnapshot().isConfigured
        themePreferences.setAlertRead(readKey, read, tellHub)
        clearReadNotification()
        if (!tellHub) return
        repoScope.launch {
            val told = runCatching { withHubSession(requireHub()) { sendAlertRead(it, readKey, read) } }.isSuccess
            // Weather alerts wait for the Hub. A sensor's does not: by then it could be about another leak.
            if (!told && !readKey.startsWith("official:")) themePreferences.forgetUnsentRead(readKey, read)
        }
    }

    private suspend fun sendAlertRead(cfg: ServerConfig, key: String, read: Boolean) {
        apiClient.postJson(cfg, saveCookie, "/api/alerts/read", JSONObject().put("key", key).put("read", read))
        themePreferences.forgetUnsentRead(key, read)
    }

    private suspend fun clearReadNotification() {
        val alerts = hubAlerts.first()
        if (alerts.read.isNotEmpty() && (alerts.notifiable().keys - alerts.readNotices).isEmpty()) com.example.notifications.ReadyReminderScheduler.clearHubAlerts(appContext)
    }

    private suspend fun forgetEndedReadAlerts() {
        val alerts = hubAlerts.first()
        val marked = alerts.read + themePreferences.unsentReads().keys
        val ended = marked - alerts.stillOn(marked)
        if (ended.isNotEmpty()) themePreferences.forgetReadAlerts(ended)
    }

    val inventoryCategories: Flow<List<String>> =
        combine(snapshotDao.observeSnapshot("meta"), snapshotDao.observeSnapshot("settings")) { meta, settings ->
            // The household's own categories (settings.choices) win; then the Hub's schema; then the built-in list.
            val own = runCatching { JSONObject(settings?.payloadJson ?: "{}") }.getOrNull()
                ?.let { com.example.data.model.ReadyChoices.fromSettings(it).groups["inventory_category"] }
                ?.takeIf { it.customized }?.values
            own ?: parseInventoryCategoriesFromMeta(meta?.payloadJson) ?: ReadyCollections.DEFAULT_INVENTORY_CATEGORIES
        }

    private fun parseInventoryCategoriesFromMeta(metaJson: String?): List<String>? {
        if (metaJson.isNullOrBlank()) return null
        return runCatching {
            val root = JSONObject(metaJson)
            val cols = root.optJSONObject("collections")
            val invFields = cols?.optJSONObject("inventory")?.optJSONObject("fields")
            val catValues = invFields?.optJSONObject("category")?.optJSONArray("values")
            if (catValues != null && catValues.length() > 0) {
                (0 until catValues.length()).mapNotNull { i ->
                    catValues.optString(i).takeIf { it.isNotBlank() }
                }
            } else null
        }.getOrNull()
    }

    val readinessSummary: Flow<ReadinessSummary> = combine(
        allGuides,
        inventoryItems,
        listsWithItems,
        cachedServerDashboard
    ) { guides, inventory, lists, serverDash ->
        val expiredCount = inventory.count { it.status() == InventoryStatus.EXPIRED }
        val expiringSoonCount = inventory.count { it.status() == InventoryStatus.EXPIRING_SOON }
        val lowStockCount = inventory.count { it.status() == InventoryStatus.LOW_STOCK }
        val stockedCount = inventory.count { it.status() == InventoryStatus.STOCKED }

        val inventoryHealth = if (inventory.isEmpty()) 0 else {
            ((stockedCount.toFloat() / inventory.size.toFloat()) * 100f).toInt()
        }

        val totalListItems = lists.sumOf { it.totalCount }
        val checkedListItems = lists.sumOf { it.checkedCount }
        val checklistPercent = if (totalListItems == 0) 0 else {
            ((checkedListItems.toFloat() / totalListItems.toFloat()) * 100f).toInt()
        }

        val reviewedGuides = guides.count { it.isReviewed }
        val guidePercent = if (guides.isEmpty()) 0 else {
            ((reviewedGuides.toFloat() / guides.size.toFloat()) * 100f).toInt()
        }

        val localOverall = (checklistPercent * 0.45f + inventoryHealth * 0.40f + guidePercent * 0.15f)
            .toInt()
            .coerceIn(0, 100)

        val waterUnits = inventory
            .filter { it.category.equals("Water", ignoreCase = true) }
            .sumOf { it.qty.toInt() }
        val foodCount = inventory
            .filter { it.category.equals("Food", ignoreCase = true) }
            .sumOf { it.qty.toInt() }

        ReadinessSummary(
            overallScorePercent = serverDash?.overallPercent ?: localOverall,
            checklistPercent = checklistPercent,
            inventoryHealthPercent = inventoryHealth,
            guidesReviewedCount = reviewedGuides,
            totalGuidesCount = guides.size,
            expiredCount = expiredCount,
            expiringSoonCount = expiringSoonCount,
            lowStockCount = lowStockCount,
            totalWaterUnits = waterUnits,
            totalFoodItems = foodCount,
            totalInventoryCount = inventory.size
        )
    }

    // ---------------- Seeding & Startup ----------------

    suspend fun ensureSeeded() {
        if (seeded) return
        seedMutex.withLock {
            if (seeded) return
            withContext(Dispatchers.IO) {
                if (guideDao.countGuides() == 0) {
                    guideDao.insertAll(SeedData.initialGuides())
                }
                val cfg = themePreferences.getServerConfigSnapshot()
                if (recordDao.countAll() == 0 && !cfg.isConfigured) {
                    recordDao.upsertAll(ReadySeedData.starterRecords())
                }
            }
            seeded = true
            // If a Ready server is already configured and we have internet, sync quietly in background
            val cfg = themePreferences.getServerConfigSnapshot()
            if (cfg.isConfigured && _isNetworkOnline.value) {
                repoScope.launch { syncNow() }
            }
        }
    }

    // ---------------- Offline-First Local Write + Outbox Queue ----------------

    /** A number for a new record. Never one that was used before: pages, the history and the Hub's answers may still mean the old record by it. */
    private suspend fun allocateOfflineId(): Long = database.withTransaction {
        val kept = snapshotDao.getSnapshot(OFFLINE_ID)?.payloadJson?.toLongOrNull() ?: 0L
        val id = minOf(minOf(kept, lowestId), minOf(recordDao.minRecordId() ?: 0L, historyDao.minRecordId() ?: 0L)) - 1L
        snapshotDao.upsert(CachedSnapshotEntity(OFFLINE_ID, id.toString()))
        lowestId = id
        id
    }

    private fun extractRecordTitle(collection: String, payload: JSONObject): String {
        val keys = listOf("name", "title", "text", "location", "note", "body", "category")
        for (k in keys) {
            val v = payload.optString(k, "").trim()
            if (v.isNotBlank()) return v.take(80)
        }
        return collection.replace('_', ' ').replaceFirstChar { it.uppercase() }
    }

    suspend fun createRecordOfflineFirst(
        collection: String,
        fields: JSONObject,
        recordHistory: Boolean = true,
        source: String = "manual",
        /** For a record of another phone: what the Hub is not told, and the record is kept as it is. The caller syncs. */
        phoneOnly: JSONObject? = null
    ): Long = withContext(Dispatchers.IO) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        val id = database.withTransaction { createHere(collection, JSONObject(fields.toString()), recordHistory, source, phoneOnly, connected) }
        if (connected && phoneOnly == null) triggerAutoSyncIfOnline()
        id
    }

    // The three ways of writing, each in one transaction: a sync that runs at the same time sees a change with its place in the queue, or neither.

    private suspend fun createHere(collection: String, fields: JSONObject, recordHistory: Boolean, source: String, phoneOnly: JSONObject?, connected: Boolean): Long {
        RecordLinks.map(collection, fields) { parent, id -> numberNow(parent, id) }
        val localId = allocateOfflineId()
        val stored = JSONObject(fields.toString()).apply { put("id", localId) }
        phoneOnly?.keys()?.forEach { stored.put(it, phoneOnly.get(it)) }
        // Household defaults for new records (settings.field_defaults) fill fields the form left out.
        if (phoneOnly == null) com.example.data.model.ReadyChoices.current.fieldDefaults.forEach { (key, v) ->
            val dot = key.indexOf('.')
            if (dot > 0 && key.substring(0, dot) == collection && v != null) {
                val f = key.substring(dot + 1)
                if (!stored.has(f) || stored.isNull(f) || stored.optString(f).isBlank()) { stored.put(f, v); fields.put(f, v) }
            }
        }
        val now = System.currentTimeMillis()
        // As the Hub does for its own: reminders of things never checked or never run count from here. The Hub sets its own date.
        if (stored.optString("created_at").isBlank() || stored.isNull("created_at")) stored.put("created_at", java.time.Instant.ofEpochMilli(now).toString())
        recordDao.upsert(
            ReadyRecordEntity(
                collection = collection,
                recordId = localId,
                payloadJson = stored.toString(),
                updatedAtMillis = now,
                isDirty = true,
                isDeleted = false
            )
        )
        if (recordHistory) {
            historyDao.insert(
                RecordHistoryEntity(
                    collection = collection,
                    recordId = localId,
                    recordTitle = extractRecordTitle(collection, stored),
                    op = MutationOp.CREATE,
                    source = source,
                    previousJson = "",
                    afterJson = stored.toString(),
                    createdAtMillis = now
                )
            )
        }
        if (connected) {
            mutationDao.insert(
                PendingMutationEntity(
                    collection = collection,
                    recordId = localId,
                    op = MutationOp.CREATE,
                    payloadJson = fields.toString(),
                    batchId = UUID.randomUUID().toString(),
                    createdAtMillis = now
                )
            )
        }
        return localId
    }

    suspend fun patchRecordOfflineFirst(
        collection: String,
        recordId: Long,
        changes: JSONObject,
        recordHistory: Boolean = true,
        source: String = "manual",
        /** False when the caller sees to it, or the Hub is known to be away. */
        sync: Boolean = true
    ) = withContext(Dispatchers.IO) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        val done = database.withTransaction { patchHere(collection, numberNow(collection, recordId), JSONObject(changes.toString()), recordHistory, source, connected) }
        if (done && connected && sync) triggerAutoSyncIfOnline()
    }

    private suspend fun patchHere(collection: String, recordId: Long, changes: JSONObject, recordHistory: Boolean, source: String, connected: Boolean): Boolean {
        val existing = recordDao.getByKey(collection, recordId) ?: return false
        RecordLinks.map(collection, changes) { parent, id -> numberNow(parent, id) }
        val previousJson = existing.payloadJson
        val merged = runCatching { JSONObject(existing.payloadJson) }.getOrDefault(JSONObject())
        val keys = changes.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            merged.put(k, changes.get(k))
        }
        if (collection == ReadyCollections.MEETING_POINTS) takeWaypointPlace(changes, merged)
        val now = System.currentTimeMillis()
        recordDao.upsert(
            existing.copy(
                payloadJson = merged.toString(),
                updatedAtMillis = now,
                isDirty = true
            )
        )
        if (recordHistory) {
            historyDao.insert(
                RecordHistoryEntity(
                    collection = collection,
                    recordId = recordId,
                    recordTitle = extractRecordTitle(collection, merged),
                    op = MutationOp.UPDATE,
                    source = source,
                    previousJson = previousJson,
                    afterJson = merged.toString(),
                    createdAtMillis = now
                )
            )
        }
        if (changes.has("lat") || changes.has("lon")) moveLinkedPlaces(collection, recordId, merged)

        if (connected) {
            val existingMutations = mutationDao.getForRecord(collection, recordId)
            val pendingCreate = existingMutations.firstOrNull { it.op == MutationOp.CREATE }
            val pendingUpdate = existingMutations.lastOrNull { it.op == MutationOp.UPDATE }

            when {
                // Fold patch directly into unsynced CREATE payload
                pendingCreate != null -> {
                    val createBody = runCatching { JSONObject(pendingCreate.payloadJson) }.getOrDefault(JSONObject())
                    val cKeys = changes.keys()
                    while (cKeys.hasNext()) {
                        val k = cKeys.next()
                        createBody.put(k, changes.get(k))
                    }
                    mutationDao.update(
                        pendingCreate.copy(payloadJson = createBody.toString(), lastError = null)
                    )
                }
                // Coalesce consecutive offline PATCHes on same record
                pendingUpdate != null -> {
                    val patchBody = runCatching { JSONObject(pendingUpdate.payloadJson) }.getOrDefault(JSONObject())
                    val pKeys = changes.keys()
                    while (pKeys.hasNext()) {
                        val k = pKeys.next()
                        patchBody.put(k, changes.get(k))
                    }
                    mutationDao.update(
                        pendingUpdate.copy(payloadJson = patchBody.toString(), lastError = null)
                    )
                }
                // Made before a Hub was set up: the first sync replaces it, so there is nothing the Hub could change.
                recordId < 0L -> { }
                else -> {
                    mutationDao.insert(
                        PendingMutationEntity(
                            collection = collection,
                            recordId = recordId,
                            op = MutationOp.UPDATE,
                            payloadJson = changes.toString(),
                            batchId = UUID.randomUUID().toString(),
                            createdAtMillis = now
                        )
                    )
                }
            }
        }
        return true
    }

    // A waypoint and the meeting points linked to it (waypoint_id) share coordinates. The Hub moves them together
    // (server/crud.mjs: linkPlace, followPlace); these do the same here, so the map is right at once and without a Hub.

    /** A meeting point newly linked to a waypoint, or left without coordinates, is where its waypoint is. */
    private suspend fun takeWaypointPlace(changes: JSONObject, merged: JSONObject) {
        val waypointId = merged.optLong("waypoint_id", 0L)
        if (waypointId == 0L || !(changes.has("waypoint_id") || merged.isNull("lat") || merged.isNull("lon"))) return
        val waypoint = recordDao.getByKey(ReadyCollections.WAYPOINTS, waypointId)?.takeIf { !it.isDeleted } ?: return
        val place = runCatching { JSONObject(waypoint.payloadJson) }.getOrNull() ?: return
        if (place.isNull("lat") || place.isNull("lon")) return
        merged.put("lat", place.get("lat")).put("lon", place.get("lon"))
    }

    /** After a waypoint or a linked meeting point moved: the others at that place move too. */
    private suspend fun moveLinkedPlaces(collection: String, recordId: Long, moved: JSONObject) {
        val waypointId = when (collection) {
            ReadyCollections.WAYPOINTS -> recordId
            ReadyCollections.MEETING_POINTS -> moved.optLong("waypoint_id", 0L)
            else -> 0L
        }
        if (waypointId == 0L || moved.isNull("lat") || moved.isNull("lon")) return
        val linked = listOfNotNull(recordDao.getByKey(ReadyCollections.WAYPOINTS, waypointId)) +
            recordDao.getAllForCollection(ReadyCollections.MEETING_POINTS)
                .filter { runCatching { JSONObject(it.payloadJson).optLong("waypoint_id", 0L) }.getOrDefault(0L) == waypointId }
        fun place(json: String): String? = runCatching {
            JSONObject(json).put("lat", moved.get("lat")).put("lon", moved.get("lon")).toString()
        }.getOrNull()
        linked.filter { !(it.collection == collection && it.recordId == recordId) && !it.isDeleted }.forEach { rec ->
            // Not queued: the Hub does the same when it gets the move. A move already queued for this record would
            // undo the new one there, so it takes the new place.
            recordDao.upsert(rec.copy(payloadJson = place(rec.payloadJson) ?: return@forEach))
            mutationDao.getForRecord(rec.collection, rec.recordId)
                .filter { m -> runCatching { JSONObject(m.payloadJson).has("lat") }.getOrDefault(false) }
                .forEach { m -> place(m.payloadJson)?.let { mutationDao.update(m.copy(payloadJson = it)) } }
        }
    }

    suspend fun deleteRecordOfflineFirst(
        collection: String,
        recordId: Long,
        recordHistory: Boolean = true,
        source: String = "manual",
        sync: Boolean = true
    ) = withContext(Dispatchers.IO) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        val queued = database.withTransaction { deleteHere(collection, numberNow(collection, recordId), recordHistory, source, connected) }
        if (sync && queued == true) triggerAutoSyncIfOnline()
        if (sync && queued == false) repoScope.launch { standIn.noteDeleted() }
    }

    /** Where the parts of a record are, and by which field. The Hub deletes them with it (`parent` in its schema). */
    private fun partLink(collection: String): Pair<String, String>? = when (collection) {
        ReadyCollections.LISTS -> ReadyCollections.LIST_ITEMS to "list_id"
        ReadyCollections.SCENARIOS -> ReadyCollections.SCENARIO_STEPS to "scenario_id"
        ReadyCollections.MEMBERS -> ReadyCollections.MEDICATIONS to "member_id"
        else -> null
    }

    /** What belongs to a list, a scenario or a member of the household, and goes with it. */
    private suspend fun partsOf(collection: String, id: Long): List<ReadyRecordEntity> {
        val (parts, link) = partLink(collection) ?: return emptyList()
        return recordDao.getAllForCollection(parts).filter { runCatching { JSONObject(it.payloadJson).optLong(link) }.getOrDefault(0L) == id }
    }

    /** Whether the Hub is to be told; null when there was nothing to delete. */
    private suspend fun deleteHere(collection: String, recordId: Long, recordHistory: Boolean, source: String, connected: Boolean): Boolean? {
        val existing = recordDao.getByKey(collection, recordId) ?: return null
        val parts = partsOf(collection, recordId)
        val previousObj = runCatching { JSONObject(existing.payloadJson) }.getOrDefault(JSONObject())
        val now = System.currentTimeMillis()
        if (recordHistory) {
            historyDao.insert(
                RecordHistoryEntity(
                    collection = collection,
                    recordId = recordId,
                    recordTitle = extractRecordTitle(collection, previousObj),
                    op = MutationOp.DELETE,
                    source = source,
                    previousJson = existing.payloadJson,
                    // Kept for undo.
                    afterJson = parts.filter { !it.isDeleted }.takeIf { it.isNotEmpty() }?.let { l ->
                        JSONObject().put("parts", JSONArray(l.map { p -> JSONObject(p.payloadJson).put("id", p.recordId) })).toString()
                    }.orEmpty(),
                    createdAtMillis = now
                )
            )
        }

        val gone = !connected || recordId < 0L
        parts.forEach { part ->
            if (part.recordId < 0L) standIn.deleting(part.collection, part.recordId)
            mutationDao.deleteForRecord(part.collection, part.recordId)
            if (gone || part.recordId < 0L) recordDao.deleteByKey(part.collection, part.recordId)
            else recordDao.upsert(part.copy(isDeleted = true, isDirty = true))
        }
        // Its scans stay as long as the deletion can be undone: see [dropDeletedScans].
        if (collection == ReadyCollections.DOCUMENTS && !recordHistory) dropScans(recordId)

        if (gone) {
            // Never synced to server: remove immediately & cancel pending mutations
            standIn.deleting(collection, recordId)
            recordDao.deleteByKey(collection, recordId)
            mutationDao.deleteForRecord(collection, recordId)
            return false
        }

        recordDao.upsert(existing.copy(isDeleted = true, isDirty = true, updatedAtMillis = now))
        // Cancel any pending updates for this record and enqueue DELETE
        mutationDao.deleteForRecord(collection, recordId)
        mutationDao.insert(
            PendingMutationEntity(
                collection = collection,
                recordId = recordId,
                op = MutationOp.DELETE,
                payloadJson = "{}",
                batchId = UUID.randomUUID().toString(),
                createdAtMillis = now
            )
        )
        return true
    }

    /** Brings back a deleted record as it was in [before], with what went with it. */
    private suspend fun restoreHere(collection: String, recordId: Long, before: JSONObject, parts: List<JSONObject>, connected: Boolean) {
        val now = System.currentTimeMillis()
        /** Back in its place, when the Hub does not know yet that it was deleted. */
        suspend fun inPlace(col: String, id: Long, json: JSONObject): Boolean {
            val rec = recordDao.getByKey(col, id)?.takeIf { it.isDeleted && connected } ?: return false
            mutationDao.deleteForRecord(col, id)
            val base = runCatching { JSONObject(rec.basePayloadJson) }.getOrNull()
            val change = Versions.diff(base ?: JSONObject(), json)
            recordDao.upsert(rec.copy(payloadJson = JSONObject(json.toString()).put("id", id).toString(), isDeleted = false, isDirty = base == null || change.length() > 0, updatedAtMillis = now))
            if (change.length() > 0) mutationDao.insert(PendingMutationEntity(collection = col, recordId = id, op = MutationOp.UPDATE, payloadJson = change.toString(), batchId = UUID.randomUUID().toString(), createdAtMillis = now))
            return true
        }
        suspend fun anew(col: String, id: Long, json: JSONObject): Long =
            createHere(col, JSONObject(json.toString()).apply { listOf("id", "created_at", "updated_at").forEach(::remove) }, false, "manual", null, connected)
                .also { new -> renumber(col, id, new) }

        val here = inPlace(collection, recordId, before)
        val id = if (here) recordId else anew(collection, recordId, before)
        val (partCol, link) = partLink(collection) ?: return
        parts.forEach { p ->
            val partId = p.optLong("id")
            p.put(link, id)
            if (!(here && inPlace(partCol, partId, p))) { recordDao.deleteByKey(partCol, partId); anew(partCol, partId, p) }
        }
    }

    suspend fun revertHistoryEntry(historyId: Long): Result<String> = withContext(Dispatchers.IO) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        val res = database.withTransaction { revertHere(historyId, connected) }
        if (res.isSuccess && connected) triggerAutoSyncIfOnline()
        res
    }

    private suspend fun revertHere(historyId: Long, connected: Boolean): Result<String> {
        val entry = historyDao.getById(historyId)
            ?: return Result.failure(IllegalArgumentException("History entry not found"))
        if (entry.reverted) return Result.failure(IllegalStateException("Already undone"))
        val id = numberNow(entry.collection, entry.recordId)
        val current = recordDao.getByKey(entry.collection, id)?.takeIf { !it.isDeleted }
        val before = runCatching { JSONObject(entry.previousJson) }.getOrNull()
        val done = when (entry.op) {
            MutationOp.CREATE -> {
                if (current == null) return Result.failure(IllegalStateException("${entry.recordTitle} is no longer there"))
                deleteHere(entry.collection, id, false, "manual", connected)
                "Removed ${entry.recordTitle}"
            }
            MutationOp.UPDATE -> {
                if (before == null) return Result.failure(IllegalStateException("Previous snapshot unavailable"))
                if (current == null) return Result.failure(IllegalStateException("${entry.recordTitle} is no longer there"))
                // Only what this change touched, as on the Hub: other fields may have been edited since.
                val after = runCatching { JSONObject(entry.afterJson) }.getOrNull()
                patchHere(entry.collection, id, if (after == null) before.apply { remove("id") } else Versions.diff(after, before), false, "manual", connected)
                "Restored previous version of ${entry.recordTitle}"
            }
            MutationOp.DELETE -> {
                if (before == null) return Result.failure(IllegalStateException("Deleted snapshot unavailable"))
                if (current != null) return Result.failure(IllegalStateException("${entry.recordTitle} is already back"))
                val parts = runCatching { JSONObject(entry.afterJson).getJSONArray("parts").let { a -> (0 until a.length()).map(a::getJSONObject) } }.getOrDefault(emptyList())
                restoreHere(entry.collection, id, before, parts, connected)
                "Restored ${entry.recordTitle}"
            }
            else -> return Result.failure(IllegalArgumentException("Unsupported operation ${entry.op}"))
        }
        historyDao.markReverted(historyId)
        return Result.success(done)
    }

    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        dropDeletedScans(0L)
        historyDao.clearAll()
    }

    private suspend fun dropScans(documentId: Long) {
        docAttachmentDao.getForDocument(documentId).forEach { deleteDocumentAttachmentFile(it) }
        docAttachmentDao.deleteForDocument(documentId)
    }

    /** Deletes the scans of documents deleted more than [ageMs] ago: after that, undoing the deletion brings back the document only. */
    internal suspend fun dropDeletedScans(ageMs: Long = DELETED_SCANS_MS) = withContext(Dispatchers.IO) {
        val before = System.currentTimeMillis() - ageMs
        historyDao.deleted(ReadyCollections.DOCUMENTS).filter { it.createdAtMillis <= before }.forEach { h ->
            val id = numberNow(h.collection, h.recordId)
            if (recordDao.getByKey(h.collection, id)?.isDeleted != false) dropScans(id)
        }
    }

    /** Adds to what is on hand now, so that quick taps add up. */
    suspend fun addToStock(itemId: Long, delta: Double) = withContext(Dispatchers.IO) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        val done = database.withTransaction {
            val id = numberNow(ReadyCollections.INVENTORY, itemId)
            val qty = recordDao.getByKey(ReadyCollections.INVENTORY, id)?.takeIf { !it.isDeleted }?.let { runCatching { JSONObject(it.payloadJson).optDouble("qty", 0.0) }.getOrNull() } ?: return@withTransaction false
            // Without the crumbs of adding tenths: 0.1 + 0.2.
            val next = java.math.BigDecimal((if (qty.isNaN()) 0.0 else qty) + delta).setScale(6, java.math.RoundingMode.HALF_UP).toDouble().coerceAtLeast(0.0)
            patchHere(ReadyCollections.INVENTORY, id, JSONObject().put("qty", next), true, "manual", connected)
        }
        if (done && connected) triggerAutoSyncIfOnline()
    }

    // ---------------- Built-In Scenario & Starter Kit Templates ----------------

    suspend fun applyScenarioTemplate(template: ScenarioTemplate): Long = withContext(Dispatchers.IO) {
        val impact = template.impact.takeIf { it in 1..5 } ?: when (template.severity.lowercase()) {
            "high" -> 5
            "medium" -> 3
            else -> 2
        }
        val scenarioId = createRecordOfflineFirst(
            collection = ReadyCollections.SCENARIOS,
            fields = JSONObject()
                .put("name", template.title)
                .put("icon", template.icon)
                .put("category", com.example.data.model.ReadyEnums.scenarioCategory(template.category))
                .put("description", template.summary)
                .put("likelihood", template.likelihood.coerceIn(1, 5))
                .put("impact", impact)
                .put("duration_days", template.durationDays)
                .apply { template.waterDays?.let { put("water_days", it) } }
                .put("strategy", com.example.data.model.ReadyEnums.scenarioStrategy(template.strategy))
                .apply { if (template.triggers.isNotBlank()) put("triggers", template.triggers) }
                .put("active", false),
            source = "template"
        )
        template.steps.forEachIndexed { idx, step ->
            val mappedPhase = when (step.phase.lowercase()) {
                "before", "prepare" -> "prepare"
                "when", "trigger" -> "trigger"
                "during" -> "during"
                "after" -> "after"
                else -> "prepare"
            }
            val stepText = if (step.detail.isNotBlank()) "${step.title} — ${step.detail}" else step.title
            val priority = step.priority.ifBlank {
                if (mappedPhase == "trigger" || mappedPhase == "during") "high" else "normal"
            }
            createRecordOfflineFirst(
                collection = ReadyCollections.SCENARIO_STEPS,
                fields = JSONObject()
                    .put("scenario_id", scenarioId)
                    .put("phase", mappedPhase)
                    .put("text", stepText)
                    .put("done", false)
                    .put("priority", priority)
                    .put("sort", idx),
                recordHistory = false,
                source = "template"
            )
        }
        scenarioId
    }

    suspend fun applyKitTemplate(template: KitTemplate): Long = withContext(Dispatchers.IO) {
        val listId = createRecordOfflineFirst(
            collection = ReadyCollections.LISTS,
            fields = JSONObject()
                .put("name", template.name)
                .put("kind", if (template.kind == "go_bag") "kit" else template.kind)
                .put("icon", template.icon.ifBlank { if (template.kind == "go_bag") "🎒" else "🧰" })
                .put("description", template.description),
            source = "template"
        )
        template.items.forEachIndexed { idx, item ->
            createRecordOfflineFirst(
                collection = ReadyCollections.LIST_ITEMS,
                fields = JSONObject()
                    .put("list_id", listId)
                    .put("name", item.text)
                    .put("qty", item.qty)
                    .apply { if (item.unit.isNotBlank()) put("unit", item.unit) }
                    .apply { if (item.category.isNotBlank()) put("category", item.category) }
                    .apply { if (item.notes.isNotBlank()) put("notes", item.notes) }
                    .put("checked", false)
                    .put("priority", item.priority.ifBlank { "normal" })
                    .put("sort", idx),
                recordHistory = false,
                source = "template"
            )
        }
        listId
    }

    /** Adds the web app's standard document checklist, skipping names already tracked. Returns how many were added. */
    suspend fun applyDocumentTemplates(): Int = withContext(Dispatchers.IO) {
        val existing = recordDao.getAllForCollection(ReadyCollections.DOCUMENTS)
            .filter { !it.isDeleted }
            .mapNotNull { runCatching { JSONObject(it.payloadJson).optString("name") }.getOrNull()?.trim()?.lowercase() }
            .toSet()
        var added = 0
        com.example.data.local.ReadyTemplates.DOCUMENTS.forEachIndexed { idx, d ->
            val (name, category, priority, why) = d
            if (name.trim().lowercase() in existing) return@forEachIndexed
            createRecordOfflineFirst(
                collection = ReadyCollections.DOCUMENTS,
                fields = JSONObject()
                    .put("name", name)
                    .put("category", category)
                    .put("priority", priority)
                    .put("why", why),
                recordHistory = false,
                source = "template"
            )
            added++
        }
        added
    }

    /** Copies a list and its items (unchecked), like "Duplicate" on the web Lists page. */
    suspend fun duplicateListOfflineFirst(listId: Long): Long? = withContext(Dispatchers.IO) {
        val src = recordDao.getByKey(ReadyCollections.LISTS, listId) ?: return@withContext null
        val srcJson = runCatching { JSONObject(src.payloadJson) }.getOrNull() ?: return@withContext null
        val copy = JSONObject()
        listOf("kind", "icon", "description", "owner", "location", "scenario_id", "sort").forEach { k ->
            if (srcJson.has(k) && !srcJson.isNull(k)) copy.put(k, srcJson.get(k))
        }
        copy.put("name", "${srcJson.optString("name", "List")} (copy)")
        val newId = createRecordOfflineFirst(ReadyCollections.LISTS, copy)
        recordDao.getAllForCollection(ReadyCollections.LIST_ITEMS)
            .filter { !it.isDeleted }
            .mapNotNull { rec -> runCatching { JSONObject(rec.payloadJson) }.getOrNull() }
            .filter { it.optLong("list_id", Long.MIN_VALUE) == listId }
            .forEach { item ->
                val itemCopy = JSONObject()
                listOf("name", "qty", "unit", "category", "priority", "notes", "sort").forEach { k ->
                    if (item.has(k) && !item.isNull(k)) itemCopy.put(k, item.get(k))
                }
                itemCopy.put("list_id", newId).put("checked", false)
                createRecordOfflineFirst(ReadyCollections.LIST_ITEMS, itemCopy, recordHistory = false)
            }
        newId
    }

    // ---------------- Offline Document Attachment Vault ----------------

    internal fun docVaultDir(): java.io.File =
        java.io.File(appContext.filesDir, "doc_vault").apply { if (!exists()) mkdirs() }

    fun getDocumentAttachmentFile(attachment: DocumentAttachmentEntity): java.io.File {
        val safeLeaf = java.io.File(attachment.localFileName).name.ifBlank { "attachment.bin" }
        return java.io.File(docVaultDir(), safeLeaf)
    }

    private fun deleteDocumentAttachmentFile(attachment: DocumentAttachmentEntity) {
        runCatching { getDocumentAttachmentFile(attachment).delete() }
    }

    suspend fun addDocumentAttachment(
        documentId: Long,
        displayName: String,
        mimeType: String,
        bytes: ByteArray
    ): Result<DocumentAttachmentEntity> = withContext(Dispatchers.IO) {
        if (bytes.isEmpty()) return@withContext Result.failure(IllegalArgumentException("Attachment file is empty"))
        if (bytes.size > 15 * 1024 * 1024) {
            return@withContext Result.failure(IllegalArgumentException("Attachment exceeds 15 MB offline vault limit"))
        }
        val safeDisplay = displayName.trim().ifBlank { "Document Attachment" }.take(120)
        val ext = when {
            mimeType.contains("pdf", ignoreCase = true) || safeDisplay.endsWith(".pdf", true) -> "pdf"
            mimeType.contains("png", ignoreCase = true) || safeDisplay.endsWith(".png", true) -> "png"
            mimeType.contains("webp", ignoreCase = true) || safeDisplay.endsWith(".webp", true) -> "webp"
            else -> "jpg"
        }
        val localFileName = "doc_${documentId}_${UUID.randomUUID().toString().take(8)}.$ext"
        val outFile = java.io.File(docVaultDir(), localFileName)
        runCatching {
            outFile.writeBytes(bytes)
            val entity = DocumentAttachmentEntity(
                documentId = documentId,
                displayName = safeDisplay,
                mimeType = mimeType.ifBlank { if (ext == "pdf") "application/pdf" else "image/jpeg" },
                localFileName = localFileName,
                sizeBytes = bytes.size.toLong(),
                createdAtMillis = System.currentTimeMillis()
            )
            val insertedId = docAttachmentDao.insert(entity)
            entity.copy(id = insertedId)
        }
    }

    suspend fun deleteDocumentAttachment(attachment: DocumentAttachmentEntity) = withContext(Dispatchers.IO) {
        deleteDocumentAttachmentFile(attachment)
        docAttachmentDao.deleteById(attachment.id)
    }

    suspend fun resetListChecksOfflineFirst(listId: Long) = withContext(Dispatchers.IO) {
        val children = recordDao.getAllForCollection(ReadyCollections.LIST_ITEMS)
            .filter { !it.isDeleted }
            .map(ReadyListItem::fromRecord)
            .filter { it.listId == listId && it.checked }
        children.forEach { item ->
            patchRecordOfflineFirst(
                ReadyCollections.LIST_ITEMS,
                item.id,
                JSONObject().put("checked", false)
            )
        }
    }

    // ---------------- Server Connection & Two-Way Sync Engine ----------------

    internal fun triggerAutoSyncIfOnline() {
        if (!networkNow()) return
        repoScope.launch {
            val cfg = themePreferences.getServerConfigSnapshot()
            if (cfg.isConfigured && cfg.autoSyncOnReconnect) {
                syncNow()
            }
        }
    }

    private val _hubAway = MutableStateFlow(false)
    /** The Hub did not answer when it was asked last. */
    val hubAway: StateFlow<Boolean> = _hubAway.asStateFlow()

    /** Asks the Hub whether it is there, and syncs when there is something to bring or get. */
    internal suspend fun reachHub(): Boolean {
        if (!networkNow() || !themePreferences.getServerConfigSnapshot().isConfigured) return false
        val rev = try {
            JSONObject(apiClient.getText(ensureFreshServerConfig(), saveCookie, "/api/changes")).optString("rev")
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { hubRev = ""; _hubAway.value = true; return false }
        _hubAway.value = false
        return rev == hubRev && mutationDao.getAllOrdered().isEmpty() || syncNow().isSuccess
    }

    /** The Hub's plan revision (GET /api/changes) this phone's copy is at; empty when unknown or the Hub is too old to say. */
    @Volatile private var hubRev = ""

    /**
     * While the app is on screen: syncs when the Hub's plan has changed, so edits made elsewhere show up by themselves.
     * Runs until cancelled. A Hub without /api/changes is synced with once, each time the app comes back on screen.
     */
    suspend fun followHub(checkEveryMillis: Long = 10_000L, retryAfterMillis: Long = 60_000L) {
        var first = true
        while (true) {
            val cfg = themePreferences.getServerConfigSnapshot()
            var ok = true
            val online = networkNow()
            if (cfg.isConfigured && cfg.autoSyncOnReconnect && online && !syncMutex.isLocked) {
                val rev = try {
                    val fresh = ensureFreshServerConfig()
                    JSONObject(apiClient.getText(fresh, { themePreferences.saveSessionCookie(it) }, "/api/changes")).optString("rev")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Not reachable (away from home): try again later. Any other answer is left to the sync to sort out.
                    if ((e as? ReadyApiException)?.isNetworkError == true) null else ""
                }
                // Whatever was changed meanwhile has to go up once it is back.
                if (rev == null) hubRev = ""
                _hubAway.value = rev == null
                ok = when {
                    rev == null -> false
                    rev.isEmpty() -> !first || syncNow().isSuccess
                    rev != hubRev -> syncNow().isSuccess
                    else -> true
                }
                if (rev != null) first = false
                // The plan revision does not change with alerts and sensors, so they need a look of their own.
                if (rev != null) forgetPosition()
                if (rev != null) messenger.refresh()
                if (rev != null && System.currentTimeMillis() - hubAlertsAskedAt >= 60_000L) refreshHubAlerts()
            }
            if (_isNetworkOnline.value && System.currentTimeMillis() - placesAskedAt >= PLACE_CHECK_MS) {
                placesAskedAt = System.currentTimeMillis()
                // On its own: finding the position can take a while.
                repoScope.launch { refreshPlaceAlerts() }
            }
            kotlinx.coroutines.delay(if (ok) checkEveryMillis else retryAfterMillis)
        }
    }

    /** The numbers of chats are those of one Hub: another one has other chats, or someone else's, under them. */
    private suspend fun forgetChatsOfOtherHub(before: ServerConfig) {
        if (themePreferences.getServerConfigSnapshot().effectiveBaseUrl != before.effectiveBaseUrl) aiDao.forgetHubChats()
    }

    suspend fun testAndSaveConnection(
        serverUrl: String,
        passcode: String,
        customHeaderName: String,
        customHeaderValue: String,
        autoSyncOnReconnect: Boolean
    ): ConnectionTestResult {
        val candidate = ServerConfig(
            serverUrl = serverUrl.trim().trimEnd('/'),
            passcode = passcode,
            customHeaderName = customHeaderName.trim(),
            customHeaderValue = customHeaderValue.trim(),
            autoSyncOnReconnect = autoSyncOnReconnect
        )
        val result = apiClient.testConnectionAndLogin(candidate)
        if (result.ok) {
            val before = themePreferences.getServerConfigSnapshot()
            themePreferences.saveServerConnection(
                serverUrl = candidate.serverUrl,
                passcode = candidate.passcode,
                customHeaderName = candidate.customHeaderName,
                customHeaderValue = candidate.customHeaderValue,
                autoSyncOnReconnect = candidate.autoSyncOnReconnect
            )
            if (!result.sessionCookie.isNullOrBlank()) {
                themePreferences.saveSessionCookie(result.sessionCookie)
            }
            forgetChatsOfOtherHub(before)
            // Hub is the source of truth on connect: replace all non-queued data with Hub data & flag conflicts
            syncNow(isInitialConnect = true)
        }
        return result
    }

    suspend fun saveConnectionWithoutTesting(
        serverUrl: String,
        passcode: String,
        customHeaderName: String,
        customHeaderValue: String,
        autoSyncOnReconnect: Boolean
    ) {
        val before = themePreferences.getServerConfigSnapshot()
        themePreferences.saveServerConnection(
            serverUrl = serverUrl,
            passcode = passcode,
            customHeaderName = customHeaderName,
            customHeaderValue = customHeaderValue,
            autoSyncOnReconnect = autoSyncOnReconnect
        )
        forgetChatsOfOtherHub(before)
    }

    // ---------------- Home Assistant Login & Ingress Connection ----------------

    private suspend fun isOtherHa(origin: String): Boolean =
        themePreferences.getServerConfigSnapshot().haUrl.let { it.isNotBlank() && HomeAssistantAuthClient.extractHaOrigin(it) != origin }

    suspend fun exchangeHaAuthCode(haUrl: String, code: String): Result<HaTokenResult> {
        val cleanOrigin = HomeAssistantAuthClient.extractHaOrigin(haUrl)
        val res = haAuthClient.exchangeAuthCode(cleanOrigin, code)
        res.onSuccess { tok ->
            // Another Home Assistant than the one in use: kept once connected, or the working connection would break.
            if (isOtherHa(cleanOrigin)) return@onSuccess
            themePreferences.saveHomeAssistantOAuthTokens(
                haUrl = cleanOrigin,
                accessToken = tok.accessToken,
                refreshToken = tok.refreshToken,
                expiresAtMillis = tok.expiresAtMillis
            )
        }
        return res
    }

    suspend fun discoverHaAddons(haUrl: String, accessToken: String): Result<List<HaAddonInfo>> {
        val cleanOrigin = HomeAssistantAuthClient.extractHaOrigin(haUrl)
        var token = accessToken.trim()
        val stored = themePreferences.getServerConfigSnapshot()
        val now = System.currentTimeMillis()
        val shouldRefresh = stored.haRefreshToken.isNotBlank() && !isOtherHa(cleanOrigin) && (
            token.isBlank() ||
                (stored.haAccessToken == token && stored.haTokenExpiresAtMillis > 0L && now >= stored.haTokenExpiresAtMillis - 60_000L)
            )
        if (shouldRefresh) {
            haAuthClient.refreshAccessToken(cleanOrigin, stored.haRefreshToken).onSuccess { refreshed ->
                token = refreshed.accessToken
                themePreferences.updateHomeAssistantTokens(
                    refreshed.accessToken,
                    refreshed.refreshToken,
                    refreshed.expiresAtMillis
                )
            }
        }
        return haAuthClient.discoverIngressAddons(cleanOrigin, token)
    }

    suspend fun testAndSaveHomeAssistantConnection(
        haUrl: String,
        accessToken: String,
        refreshToken: String,
        tokenExpiresAtMillis: Long,
        addonSlug: String,
        addonName: String,
        ingressPath: String,
        passcode: String,
        autoSyncOnReconnect: Boolean
    ): ConnectionTestResult {
        val rawOriginSource = haUrl.trim().ifBlank { ingressPath.trim() }
        val cleanHaUrl = HomeAssistantAuthClient.extractHaOrigin(rawOriginSource)
        if (!ServerConfig.isValidServerUrl(cleanHaUrl)) {
            return ConnectionTestResult(ok = false, message = "Enter a valid Home Assistant URL (http:// or https://)")
        }

        // Refresh access token if blank or expired
        var activeAccessToken = accessToken.trim()
        var activeRefreshToken = refreshToken.trim()
        var activeExpires = tokenExpiresAtMillis
        val now = System.currentTimeMillis()
        val needsRefresh = activeRefreshToken.isNotBlank() && (
            activeAccessToken.isBlank() ||
                (activeExpires > 0L && now >= activeExpires - 60_000L)
            )
        if (needsRefresh) {
            val refreshed = haAuthClient.refreshAccessToken(cleanHaUrl, activeRefreshToken)
            if (refreshed.isFailure && activeAccessToken.isBlank()) {
                return ConnectionTestResult(
                    ok = false,
                    message = refreshed.exceptionOrNull()?.message ?: "Home Assistant token expired — sign in again"
                )
            }
            refreshed.getOrNull()?.let {
                activeAccessToken = it.accessToken
                activeRefreshToken = it.refreshToken
                activeExpires = it.expiresAtMillis
                if (!isOtherHa(cleanHaUrl)) themePreferences.saveHomeAssistantOAuthTokens(
                    haUrl = cleanHaUrl,
                    accessToken = activeAccessToken,
                    refreshToken = activeRefreshToken,
                    expiresAtMillis = activeExpires
                )
            }
        }
        if (activeAccessToken.isBlank()) {
            return ConnectionTestResult(ok = false, message = "Sign in to Home Assistant or paste a Long-Lived Access Token first")
        }

        // Resolve add-on slug or full HA sidebar URL (e.g. https://host:8123/aeaf86a5_ready_planner)
        // into the real Supervisor Ingress entry path (/api/hassio_ingress/<token>).
        val extractedSlug = HomeAssistantAuthClient.extractAddonSlugFromInput(ingressPath)
            ?: HomeAssistantAuthClient.extractAddonSlugFromInput(haUrl)
        var resolvedSlug = addonSlug.trim().ifBlank { extractedSlug.orEmpty() }
        var resolvedName = addonName.trim()
        var resolvedPath = if (HomeAssistantAuthClient.isResolvedIngressEntry(ingressPath)) {
            ServerConfig.sanitizeIngressPath(ingressPath)
        } else {
            ""
        }

        if (resolvedPath.isEmpty() && resolvedSlug.isNotBlank()) {
            var resolveErr: String? = null
            haAuthClient.fetchAddonInfo(cleanHaUrl, activeAccessToken, resolvedSlug)
                .onSuccess { info ->
                    if (HomeAssistantAuthClient.isResolvedIngressEntry(info.ingressEntry)) {
                        resolvedPath = info.ingressEntry
                    }
                    if (info.slug.isNotBlank()) resolvedSlug = info.slug
                    if (resolvedName.isBlank() && info.name.isNotBlank()) resolvedName = info.name
                }
                .onFailure { err ->
                    resolveErr = err.message
                }

            if (resolvedPath.isEmpty()) {
                haAuthClient.discoverIngressAddons(cleanHaUrl, activeAccessToken).onSuccess { list ->
                    val matched = list.firstOrNull { it.slug.equals(resolvedSlug, ignoreCase = true) }
                        ?: list.firstOrNull {
                            it.slug.contains(resolvedSlug, ignoreCase = true) ||
                                resolvedSlug.contains(it.slug, ignoreCase = true)
                        }
                    if (matched != null && HomeAssistantAuthClient.isResolvedIngressEntry(matched.ingressEntry)) {
                        resolvedPath = matched.ingressEntry
                        resolvedSlug = matched.slug
                        if (resolvedName.isBlank()) resolvedName = matched.name
                    }
                }
            }

            if (resolvedPath.isEmpty()) {
                val detail = resolveErr?.takeIf { it.isNotBlank() }
                    ?: "make sure the Ready add-on is running and Ingress is enabled in Home Assistant"
                return ConnectionTestResult(
                    ok = false,
                    message = "Could not resolve Ingress token for add-on '$resolvedSlug' ($detail)"
                )
            }
        }

        if (resolvedPath.isEmpty()) {
            val fallbackPath = ServerConfig.sanitizeIngressPath(ingressPath)
            if (fallbackPath.isNotEmpty()) {
                resolvedPath = fallbackPath
            }
        }

        if (resolvedPath.isEmpty()) {
            return ConnectionTestResult(
                ok = false,
                message = "Select your Ready add-on or paste its Home Assistant URL / slug (e.g. aeaf86a5_ready_planner)"
            )
        }

        // Create HA Supervisor Ingress session cookie (via WebSocket supervisor/api first, HTTP fallback)
        val sessionRes = haAuthClient.createIngressSession(cleanHaUrl, activeAccessToken)
        val ingressSession = sessionRes.getOrElse { err ->
            return ConnectionTestResult(ok = false, message = err.message ?: "Failed to create HA Ingress session")
        }

        val candidate = ServerConfig(
            authMode = ServerAuthMode.HOME_ASSISTANT,
            haUrl = cleanHaUrl,
            haAccessToken = activeAccessToken,
            haRefreshToken = activeRefreshToken,
            haTokenExpiresAtMillis = activeExpires,
            haAddonSlug = resolvedSlug,
            haAddonName = resolvedName.ifBlank { resolvedSlug.ifBlank { "Ready Add-on" } },
            haIngressPath = resolvedPath,
            haIngressSession = ingressSession,
            passcode = passcode,
            autoSyncOnReconnect = autoSyncOnReconnect
        )

        val result = apiClient.testConnectionAndLogin(candidate)
        if (result.ok) {
            val before = themePreferences.getServerConfigSnapshot()
            themePreferences.saveHomeAssistantConnection(
                haUrl = candidate.haUrl,
                accessToken = candidate.haAccessToken,
                refreshToken = candidate.haRefreshToken,
                tokenExpiresAtMillis = candidate.haTokenExpiresAtMillis,
                addonSlug = candidate.haAddonSlug,
                addonName = candidate.haAddonName,
                ingressPath = candidate.haIngressPath,
                ingressSession = candidate.haIngressSession,
                passcode = candidate.passcode,
                autoSyncOnReconnect = candidate.autoSyncOnReconnect
            )
            if (!result.sessionCookie.isNullOrBlank()) {
                themePreferences.saveSessionCookie(result.sessionCookie)
            }
            forgetChatsOfOtherHub(before)
            syncNow(isInitialConnect = true)
            return result.copy(message = "Connected via Home Assistant Ingress (${candidate.haAddonName})")
        }
        return result
    }

    private suspend fun ensureFreshServerConfig(forceRefreshHa: Boolean = false): ServerConfig {
        val raw = themePreferences.getServerConfigSnapshot()
        if (raw.authMode != ServerAuthMode.HOME_ASSISTANT || !_isNetworkOnline.value) return raw
        return haAuthClient.ensureFreshConfig(
            config = raw,
            forceRefreshSession = forceRefreshHa,
            onTokensUpdated = { access, refresh, exp ->
                themePreferences.updateHomeAssistantTokens(access, refresh, exp)
            },
            onIngressSessionUpdated = { newSession ->
                themePreferences.saveHaIngressSession(newSession)
            },
            onIngressPathUpdated = { newPath ->
                themePreferences.saveHaIngressPath(newPath)
            }
        )
    }

    suspend fun disconnectServer() {
        withContext(Dispatchers.IO) {
            // Last chance to ask this Hub to forget where the phone is; it does by itself after a day.
            kotlinx.coroutines.withTimeoutOrNull(5000L) { stopPositionSharing() }
            themePreferences.stopPositionSharing()
            themePreferences.positionForgotten()
            messenger.forgetHub(tell = true)
            themePreferences.disconnectServer()
            mutationDao.clearAll()
            conflictDao.clearAll()
            snapshotDao.clearAll()
            library.forgetHub()
            aiDao.forgetHubChats()
            if (recordDao.countAll() == 0) {
                recordDao.upsertAll(ReadySeedData.starterRecords())
            }
        }
    }

    suspend fun discardPendingMutation(mutation: PendingMutationEntity) = withContext(Dispatchers.IO) {
        mutationDao.deleteById(mutation.id)
        conflictDao.deleteByRecord(mutation.collection, mutation.recordId)
        if (mutation.op == MutationOp.CREATE && mutation.recordId < 0L) {
            recordDao.deleteByKey(mutation.collection, mutation.recordId)
        } else {
            val rec = recordDao.getByKey(mutation.collection, mutation.recordId)
            if (rec != null) {
                val restoredJson = rec.basePayloadJson.ifBlank { rec.payloadJson }
                recordDao.upsert(rec.copy(payloadJson = restoredJson, isDirty = false, isDeleted = false))
            }
        }
    }

    // ---------------- Git-Like Sync Conflict Resolution ----------------

    suspend fun resolveConflictUseHub(conflictId: Long): Result<String> = withContext(Dispatchers.IO) {
        val conflict = conflictDao.getById(conflictId)
            ?: return@withContext Result.failure(IllegalArgumentException("Conflict not found"))
        mutationDao.deleteForRecord(conflict.collection, conflict.recordId)
        conflictDao.deleteById(conflictId)
        if (conflict.hubDeleted()) {
            dropParts(conflict.collection, conflict.recordId)
            recordDao.deleteByKey(conflict.collection, conflict.recordId)
            Result.success("Accepted Hub deletion for ${conflict.recordTitle}")
        } else {
            recordDao.upsert(
                ReadyRecordEntity(
                    collection = conflict.collection,
                    recordId = conflict.recordId,
                    payloadJson = conflict.hubJson,
                    basePayloadJson = conflict.hubJson,
                    updatedAtMillis = System.currentTimeMillis(),
                    isDirty = false,
                    isDeleted = false
                )
            )
            Result.success("Kept Hub version of ${conflict.recordTitle}")
        }
    }

    suspend fun resolveConflictUseLocal(conflictId: Long): Result<String> = withContext(Dispatchers.IO) {
        val conflict = conflictDao.getById(conflictId)
            ?: return@withContext Result.failure(IllegalArgumentException("Conflict not found"))
        // As it is here now: it may have been changed since the conflict was found.
        val mine = recordDao.getByKey(conflict.collection, conflict.recordId)
        if (mine?.isDeleted ?: conflict.localDeleted()) {
            return@withContext resolveConflictWithMergedJson(conflictId, "", deleteRecord = true)
        }
        resolveConflictWithMergedJson(conflictId, mine?.payloadJson ?: conflict.localJson, deleteRecord = false)
    }

    /** What was in a record that is gone on the Hub: gone there too. */
    private suspend fun dropParts(collection: String, recordId: Long) = partsOf(collection, recordId).forEach { p ->
        mutationDao.deleteForRecord(p.collection, p.recordId)
        conflictDao.deleteByRecord(p.collection, p.recordId)
        recordDao.deleteByKey(p.collection, p.recordId)
    }

    suspend fun resolveConflictWithMergedJson(
        conflictId: Long,
        mergedJson: String,
        deleteRecord: Boolean = false
    ): Result<String> = withContext(Dispatchers.IO) {
        val conflict = conflictDao.getById(conflictId)
            ?: return@withContext Result.failure(IllegalArgumentException("Conflict not found"))
        val now = System.currentTimeMillis()

        if (deleteRecord) {
            conflictDao.deleteById(conflictId)
            mutationDao.deleteForRecord(conflict.collection, conflict.recordId)
            if (conflict.hubDeleted()) {
                dropParts(conflict.collection, conflict.recordId)
                recordDao.deleteByKey(conflict.collection, conflict.recordId)
                return@withContext Result.success("Removed ${conflict.recordTitle}")
            }
            recordDao.upsert(
                ReadyRecordEntity(
                    collection = conflict.collection,
                    recordId = conflict.recordId,
                    payloadJson = conflict.hubJson.ifBlank { conflict.localJson },
                    basePayloadJson = conflict.hubJson,
                    updatedAtMillis = now,
                    isDirty = true,
                    isDeleted = true
                )
            )
            mutationDao.insert(
                PendingMutationEntity(
                    collection = conflict.collection,
                    recordId = conflict.recordId,
                    op = MutationOp.DELETE,
                    payloadJson = "{}",
                    batchId = UUID.randomUUID().toString(),
                    createdAtMillis = now
                )
            )
            triggerAutoSyncIfOnline()
            return@withContext Result.success("Queued deletion for ${conflict.recordTitle}")
        }

        val parsedMerged = runCatching { JSONObject(mergedJson) }.getOrNull()
            ?: return@withContext Result.failure(IllegalArgumentException("Merged data is not valid JSON"))

        conflictDao.deleteById(conflictId)
        mutationDao.deleteForRecord(conflict.collection, conflict.recordId)

        if (conflict.hubDeleted()) {
            // Hub deleted this record, but user wants to keep/re-create it locally
            val newLocalId = allocateOfflineId()
            parsedMerged.put("id", newLocalId)
            recordDao.deleteByKey(conflict.collection, conflict.recordId)
            recordDao.upsert(
                ReadyRecordEntity(
                    collection = conflict.collection,
                    recordId = newLocalId,
                    payloadJson = parsedMerged.toString(),
                    basePayloadJson = "",
                    updatedAtMillis = now,
                    isDirty = true,
                    isDeleted = false
                )
            )
            val createPayload = JSONObject(parsedMerged.toString()).apply { remove("id") }
            mutationDao.insert(
                PendingMutationEntity(
                    collection = conflict.collection,
                    recordId = newLocalId,
                    op = MutationOp.CREATE,
                    payloadJson = createPayload.toString(),
                    batchId = UUID.randomUUID().toString(),
                    createdAtMillis = now
                )
            )
            // The Hub deleted what was in it too: it goes back with it.
            database.withTransaction {
                val parts = partsOf(conflict.collection, conflict.recordId).filter { !it.isDeleted }
                renumber(conflict.collection, conflict.recordId, newLocalId)
                partLink(conflict.collection)?.let { (partCol, link) ->
                    for (part in parts) {
                        if (part.recordId < 0L) continue // its own creation is queued, and follows the new number
                        val json = runCatching { JSONObject(part.payloadJson) }.getOrNull() ?: continue
                        mutationDao.deleteForRecord(partCol, part.recordId)
                        conflictDao.deleteByRecord(partCol, part.recordId)
                        recordDao.deleteByKey(partCol, part.recordId)
                        listOf("id", "created_at", "updated_at").forEach(json::remove)
                        renumber(partCol, part.recordId, createHere(partCol, json.put(link, newLocalId), false, "manual", null, true))
                    }
                }
            }
        } else {
            // Rebase onto Hub's current version (like Git rebase) so the next sync fast-forwards cleanly
            parsedMerged.put("id", conflict.recordId)
            recordDao.upsert(
                ReadyRecordEntity(
                    collection = conflict.collection,
                    recordId = conflict.recordId,
                    payloadJson = parsedMerged.toString(),
                    basePayloadJson = conflict.hubJson,
                    updatedAtMillis = now,
                    isDirty = true,
                    isDeleted = false
                )
            )
            val patchPayload = JSONObject(parsedMerged.toString()).apply {
                remove("id")
                remove("created_at")
                remove("updated_at")
            }
            mutationDao.insert(
                PendingMutationEntity(
                    collection = conflict.collection,
                    recordId = conflict.recordId,
                    op = MutationOp.UPDATE,
                    payloadJson = patchPayload.toString(),
                    batchId = UUID.randomUUID().toString(),
                    createdAtMillis = now
                )
            )
        }

        triggerAutoSyncIfOnline()
        Result.success("Resolved ${conflict.recordTitle} & syncing with Hub")
    }

    suspend fun requestAiConflictMerge(
        conflictId: Long,
        instruction: String,
        hubStatus: HubAiStatus
    ): Result<AiConflictMergeProposal> {
        val conflict = withContext(Dispatchers.IO) { conflictDao.getById(conflictId) }
            ?: return Result.failure(IllegalArgumentException("Conflict not found"))
        val serverCfg = ensureFreshServerConfig()
        val aiCfg = themePreferences.getAiConfigSnapshot()
        val online = _isNetworkOnline.value

        val useHub = when (aiCfg.mode) {
            AiMode.HUB -> true
            AiMode.LOCAL -> false
            AiMode.AUTO -> serverCfg.isConfigured && online && (hubStatus.active || !aiCfg.isLocalConfigured)
        }

        if (useHub && (!serverCfg.isConfigured || !online)) {
            return Result.failure(IllegalStateException("Connect Ready Hub AI or configure Local AI in Settings first."))
        }
        if (!useHub && !aiCfg.isLocalConfigured) {
            return Result.failure(IllegalStateException("Configure Local AI or Ready Hub AI in Settings to use AI merge."))
        }

        return aiService.proposeConflictMerge(
            useHub = useHub,
            serverConfig = serverCfg,
            aiConfig = aiCfg,
            conflict = conflict,
            userInstruction = instruction
        )
    }

    suspend fun syncNow(isInitialConnect: Boolean = false): Result<String> = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            val cfg = themePreferences.getServerConfigSnapshot()
            if (!cfg.isConfigured) {
                return@withContext Result.failure(IllegalStateException("No Ready server configured"))
            }
            if (!networkNow()) {
                val pending = mutationDao.getAllOrdered().size
                return@withContext Result.failure(
                    ReadyApiException(
                        if (pending > 0) "Offline — $pending action(s) saved locally and will sync automatically"
                        else "Device is offline",
                        isNetworkError = true
                    )
                )
            }

            _isSyncing.value = true
            _syncMessage.value = if (isInitialConnect) "Connecting & pulling Hub data…" else "Checking Ready Hub…"
            var activeConfig = ensureFreshServerConfig()
            val onNewCookie: suspend (String) -> Unit = { newCookie ->
                themePreferences.saveSessionCookie(newCookie)
                activeConfig = activeConfig.copy(sessionCookie = newCookie)
            }

            try {
                // Plan settings edited offline (PACE, check-ins, emergency numbers…) go up first.
                runCatching { pushPendingPlanSettings(activeConfig, onNewCookie) }

                // Phase 1: Pull Hub's authoritative snapshot FIRST so we can detect 3-way conflicts before pushing
                val initialBootstrap = try {
                    apiClient.fetchBootstrap(activeConfig, onNewCookie)
                } catch (e: ReadyApiException) {
                    if ((e.statusCode == 401 || e.statusCode == 403) && activeConfig.authMode == ServerAuthMode.HOME_ASSISTANT) {
                        activeConfig = ensureFreshServerConfig(forceRefreshHa = true)
                        apiClient.fetchBootstrap(activeConfig, onNewCookie)
                    } else {
                        throw e
                    }
                }
                val initialDataObj = initialBootstrap.optJSONObject("data")
                val hubMap = mutableMapOf<Pair<String, Long>, JSONObject>()
                if (initialDataObj != null) {
                    val colKeys = initialDataObj.keys()
                    while (colKeys.hasNext()) {
                        val colName = colKeys.next()
                        val arr = initialDataObj.optJSONArray(colName) ?: continue
                        for (i in 0 until arr.length()) {
                            val row = arr.optJSONObject(i) ?: continue
                            val id = row.optLong("id", -1L)
                            if (id > 0L) hubMap[colName to id] = row
                        }
                    }
                }

                // The first sync with a Hub: the same photo ids are other pictures there.
                if (isInitialConnect) { photos.forgetHubCopies(); standIn.forget() }
                val onHub = HashMap<String, Boolean>()
                val arrived: suspend (String) -> Boolean = { b -> onHub[b] ?: arrived(activeConfig, onNewCookie, b).also { onHub[b] = it } }
                // Photos added on the phone go up before the records that show them, which then get the Hub's id for them.
                val hubKeepsPhotos = photos.upload(photoHub(activeConfig, onNewCookie), standIn::photoSent) { col, id, photoId ->
                    // An older Hub never had this photo, so it is not part of what both sides last agreed on: no conflict.
                    recordDao.getByKey(col, id)?.let { rec ->
                        val base = runCatching { JSONObject(rec.basePayloadJson) }.getOrNull()
                        if (base?.optLong("photo_id") == photoId) {
                            recordDao.upsert(rec.copy(basePayloadJson = base.apply { remove("photo_id") }.toString()))
                        }
                    }
                    patchRecordOfflineFirst(col, id, JSONObject().put("photo_id", photoId), recordHistory = false)
                }

                // Phase 2: Evaluate & push pending offline mutations (Git-like 3-way conflict check)
                _syncMessage.value = "Syncing offline queue…"
                val idRemap = mutableMapOf<Pair<String, Long>, Long>()
                val queue = mutationDao.getAllOrdered()
                val existingConflictKeys = conflictDao.getAll().map { it.collection to it.recordId }.toSet()
                var pushedCount = 0
                var newConflictCount = 0

                for (queued in queue) {
                    // As it is now: it may have been changed or taken back since the list was read.
                    val mutation = mutationDao.getById(queued.id) ?: continue
                    val resolvedRecordId = idRemap[mutation.collection to mutation.recordId] ?: mutation.recordId
                    var resolvedPayload = withSentParents(mutation.collection, resolvedRecordId, rewriteForeignKeys(mutation.collection, mutation.payloadJson, idRemap))

                    // Skip mutations already waiting for user conflict resolution
                    if ((mutation.collection to resolvedRecordId) in existingConflictKeys) {
                        continue
                    }

                    if (HubPhotos.hasUnsent(resolvedPayload)) {
                        if (hubKeepsPhotos) {
                            mutationDao.failed(mutation.id, "Its photo could not be sent yet")
                            continue
                        }
                        // An older Hub: the photo stays on the phone, the rest goes.
                        resolvedPayload = JSONObject(resolvedPayload).apply { remove("photo_id") }.toString()
                    }

                    try {
                        when (mutation.op) {
                            MutationOp.CREATE -> {
                                val created = try {
                                    apiClient.createRecord(
                                        config = activeConfig,
                                        onNewCookie = onNewCookie,
                                        collection = mutation.collection,
                                        payloadJson = resolvedPayload,
                                        batchId = mutation.batchId
                                    )
                                } catch (e: ReadyApiException) {
                                    if (e.statusCode != 410) throw e
                                    // Another phone brought it, or an answer got lost, and it was deleted on the Hub since.
                                    recordDao.deleteByKey(mutation.collection, mutation.recordId)
                                    mutationDao.deleteById(mutation.id)
                                    continue
                                }
                                val realId = created.optLong("id", 0L)
                                // The Hub had it already: another phone brought it, or the answer to this one got lost.
                                if (hubMap.containsKey(mutation.collection to realId)) {
                                    val kept = settleCreated(mutation, realId, created, activeConfig, onNewCookie, arrived)
                                    idRemap[mutation.collection to mutation.recordId] = realId
                                    if (kept) pushedCount++
                                    continue
                                }
                                if (realId > 0L) {
                                    idRemap[mutation.collection to mutation.recordId] = realId
                                    settleNew(mutation, realId, created)
                                    standIn.numbered(mutation.batchId, mutation.collection, realId)
                                }
                                pushedCount++
                            }

                            MutationOp.UPDATE -> {
                                if (resolvedRecordId <= 0L) {
                                    // Left by an older version of the app: the Hub never had this record, so it could never be sent.
                                    if (queue.none { it.op == MutationOp.CREATE && it.collection == mutation.collection && it.recordId == mutation.recordId }) mutationDao.deleteById(mutation.id)
                                    continue
                                }
                                val localRec = recordDao.getByKey(mutation.collection, resolvedRecordId)
                                val localObj = localRec?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
                                val baseObj = localRec?.basePayloadJson?.takeIf { it.isNotBlank() }
                                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                                // The Hub drops fields its schema doesn't know (generator last run, barcode…): compare and
                                // store its copy with this device's values for those, so they neither conflict nor vanish.
                                val hubRaw = hubMap[mutation.collection to resolvedRecordId]
                                val hubObj = hubRaw?.let { withLocalOnlyFields(it, localObj) }

                                val batch = standIn.batchOf(mutation)
                                var joined: JSONObject? = null
                                // Other phones have this change too, and one of them may have been here first.
                                if (standIn.isShared(mutation) && (hubRaw == null || baseObj == null || !ReadySyncConflictHelper.jsonObjectsEquivalent(withLocalOnlyFields(hubRaw, baseObj), baseObj))) {
                                    when (val v = standIn.verdict(mutation, hubRaw, arrived)) {
                                        StandIn.Verdict.TakeHub -> {
                                            if (hubObj == null) recordDao.deleteByKey(mutation.collection, resolvedRecordId)
                                            else settleAnswer(mutation, resolvedRecordId, hubRaw)
                                            mutationDao.deleteById(mutation.id)
                                            continue
                                        }
                                        is StandIn.Verdict.Joined -> { joined = v.json; resolvedPayload = Versions.diff(hubRaw!!, v.json).toString() }
                                        StandIn.Verdict.Unknown -> { }
                                    }
                                }

                                // Check 1: Hub deleted the record while we modified it locally -> CONFLICT
                                if (hubObj == null) {
                                    val diff = ReadySyncConflictHelper.computeDiffFields(localObj, null)
                                    conflictDao.upsert(
                                        SyncConflictEntity(
                                            collection = mutation.collection,
                                            recordId = resolvedRecordId,
                                            recordTitle = ReadySyncConflictHelper.extractTitle(mutation.collection, localObj),
                                            mutationId = mutation.id,
                                            localOp = MutationOp.UPDATE,
                                            baseJson = localRec?.basePayloadJson.orEmpty(),
                                            localJson = localRec?.payloadJson.orEmpty(),
                                            hubJson = "",
                                            diffFieldsJson = ReadySyncConflictHelper.encodeDiffFields(diff)
                                        )
                                    )
                                    newConflictCount++
                                    continue
                                }

                                // Check 2: Already identical to Hub -> auto-converge
                                if (localObj != null && ReadySyncConflictHelper.jsonObjectsEquivalent(localObj, hubObj)) {
                                    settleAnswer(mutation, resolvedRecordId, hubRaw)
                                    continue
                                }

                                // Check 3: Hub diverged from our BASE ancestor (or no base on first connect) -> CONFLICT!
                                val hubChangedSinceBase = baseObj == null ||
                                    !ReadySyncConflictHelper.jsonObjectsEquivalent(withLocalOnlyFields(hubRaw!!, baseObj), baseObj)
                                if (hubChangedSinceBase && joined == null) {
                                    val diff = ReadySyncConflictHelper.computeDiffFields(localObj, hubObj)
                                    if (diff.isNotEmpty()) {
                                        conflictDao.upsert(
                                            SyncConflictEntity(
                                                collection = mutation.collection,
                                                recordId = resolvedRecordId,
                                                recordTitle = ReadySyncConflictHelper.extractTitle(mutation.collection, hubObj),
                                                mutationId = mutation.id,
                                                localOp = MutationOp.UPDATE,
                                                baseJson = localRec?.basePayloadJson.orEmpty(),
                                                localJson = localRec?.payloadJson.orEmpty(),
                                                hubJson = hubObj.toString(),
                                                diffFieldsJson = ReadySyncConflictHelper.encodeDiffFields(diff)
                                            )
                                        )
                                        newConflictCount++
                                        continue
                                    }
                                }

                                // Fast-forward push!
                                val updated = apiClient.updateRecord(
                                    config = activeConfig,
                                    onNewCookie = onNewCookie,
                                    collection = mutation.collection,
                                    id = resolvedRecordId,
                                    changesJson = resolvedPayload,
                                    batchId = batch
                                )
                                settleAnswer(mutation, resolvedRecordId, updated)
                                standIn.delivered(batch, mutation.collection, resolvedRecordId)
                                pushedCount++
                            }

                            MutationOp.DELETE -> {
                                if (resolvedRecordId <= 0L) {
                                    recordDao.deleteByKey(mutation.collection, mutation.recordId)
                                    mutationDao.deleteById(mutation.id)
                                    continue
                                }
                                val localRec = recordDao.getByKey(mutation.collection, resolvedRecordId)
                                val baseObj = localRec?.basePayloadJson?.takeIf { it.isNotBlank() }
                                    ?.let { runCatching { JSONObject(it) }.getOrNull() }
                                val hubObj = hubMap[mutation.collection to resolvedRecordId]

                                // If Hub modified the record while we deleted it locally -> Modify/Delete CONFLICT
                                if (hubObj != null && (baseObj == null || !ReadySyncConflictHelper.jsonObjectsEquivalent(withLocalOnlyFields(hubObj, baseObj), baseObj))) {
                                    val diff = ReadySyncConflictHelper.computeDiffFields(null, hubObj)
                                    conflictDao.upsert(
                                        SyncConflictEntity(
                                            collection = mutation.collection,
                                            recordId = resolvedRecordId,
                                            recordTitle = ReadySyncConflictHelper.extractTitle(mutation.collection, hubObj),
                                            mutationId = mutation.id,
                                            localOp = MutationOp.DELETE,
                                            baseJson = localRec?.basePayloadJson.orEmpty(),
                                            localJson = localRec?.payloadJson.orEmpty(),
                                            hubJson = hubObj.toString(),
                                            diffFieldsJson = ReadySyncConflictHelper.encodeDiffFields(diff)
                                        )
                                    )
                                    newConflictCount++
                                    continue
                                }

                                if (hubObj != null) {
                                    try {
                                        apiClient.deleteRecord(
                                            config = activeConfig,
                                            onNewCookie = onNewCookie,
                                            collection = mutation.collection,
                                            id = resolvedRecordId,
                                            batchId = mutation.batchId
                                        )
                                        standIn.delivered(mutation.batchId, mutation.collection, resolvedRecordId)
                                    } catch (e: ReadyApiException) {
                                        if (e.statusCode != 404) throw e
                                    }
                                }
                                settleDeleted(mutation, resolvedRecordId)
                                pushedCount++
                            }
                        }
                    } catch (e: ReadyApiException) {
                        mutationDao.failed(mutation.id, e.message ?: "Sync failed")
                        if (e.isNetworkError || e.statusCode == 401) {
                            throw e
                        }
                    }
                }

                // Deleted on this phone while another one brought them to the Hub. Not when someone changed them since.
                for ((uid, versions) in standIn.dropped()) {
                    val col = versions.optString("c")
                    val id = runCatching { JSONArray(apiClient.getText(activeConfig, onNewCookie, "/api/history/$uid")) }.getOrNull()?.takeIf { it.length() == 1 }?.optJSONObject(0)?.optLong("record_id") ?: continue
                    val row = hubMap[col to id] ?: continue
                    if (row.optString("updated_at") != row.optString("created_at")) continue
                    runCatching { apiClient.deleteRecord(activeConfig, onNewCookie, col, id, UUID.randomUUID().toString()) }.onSuccess { pushedCount++ }
                }

                // Meeting points that were just created now have an id the Hub knows.
                runCatching { pushPendingPlanSettings(activeConfig, onNewCookie) }

                // Phase 3: Refresh latest Hub bootstrap (if we pushed anything) and make Hub the source of truth
                _syncMessage.value = "Updating from Ready Hub…"
                val finalBootstrap = if (pushedCount > 0) {
                    apiClient.fetchBootstrap(activeConfig, onNewCookie)
                } else {
                    initialBootstrap
                }
                val dataObj = finalBootstrap.optJSONObject("data")
                val settingsObj = finalBootstrap.optJSONObject("settings")
                val now = System.currentTimeMillis()

                if (settingsObj != null) {
                    database.withTransaction {
                        val stillPending = pendingPlanSettings()
                        stillPending.keys().forEach { k -> settingsObj.put(k, stillPending.get(k)) }
                        keepHubSettings(settingsObj)
                    }
                    adoptHubAiInstructions(settingsObj, activeConfig.effectiveBaseUrl)
                }

                // One transaction: Room tells observers only once it commits, so the dashboard goes straight from the old figures
                // to the new ones instead of flashing the emptied or half-filled database, and nothing the user changes meanwhile is lost.
                if (dataObj != null) database.withTransaction {
                    val protectedKeys = (
                        mutationDao.getAllOrdered().map { it.collection to it.recordId } +
                            conflictDao.getAll().map { it.collection to it.recordId }
                        ).toSet()

                    // The Hub drops fields its schema doesn't know (barcode, generator last run, vehicle make…).
                    // Remember them so the Hub copy doesn't erase what this device keeps on its own.
                    val localOnlyFields = HashMap<Pair<String, Long>, JSONObject>()
                    ReadyCollections.ALL_SYNCED.forEach { col ->
                        recordDao.getAllForCollection(col).forEach { rec ->
                            if (rec.recordId > 0L) {
                                runCatching { JSONObject(rec.payloadJson) }.getOrNull()?.let {
                                    localOnlyFields[col to rec.recordId] = it
                                }
                            }
                        }
                    }

                    // Fields brought over from another phone win: what is here is starter data, or the Hub's copy without them.
                    phoneFields(PhoneTransfer.FIELDS_IMPORTED).forEach { (key, fields) ->
                        val target = localOnlyFields.getOrPut(key) { JSONObject() }
                        fields.keys().forEach { target.put(it, fields.get(it)) }
                    }
                    // What the Hub turns out not to keep, for "Export phone data". Queued records are not compared this time.
                    val phoneFields = JSONObject()
                    fun keepPhoneField(col: String, id: Long, field: String, value: Any) {
                        val rows = phoneFields.optJSONObject(col) ?: JSONObject().also { phoneFields.put(col, it) }
                        (rows.optJSONObject("$id") ?: JSONObject().also { rows.put("$id", it) }).put(field, value)
                    }
                    phoneFields(PhoneTransfer.FIELDS).filterKeys { it in protectedKeys }.forEach { (key, fields) ->
                        fields.keys().forEach { keepPhoneField(key.first, key.second, it, fields.get(it)) }
                    }

                    // Hub is the source of truth: replace ALL non-queued local data (including starter seed data!)
                    // while keeping queued offline mutations & open conflicts intact.
                    // A list the Hub deleted while it was changed here waits for the user's answer, with what is in it.
                    val waiting = conflictDao.getAll().filter { it.hubDeleted() }.flatMap { partsOf(it.collection, it.recordId) }
                    recordDao.deleteAllClean()
                    // Also remove any stale non-queued dirty records (e.g., local edits made before connecting that aren't in the queue)
                    if (isInitialConnect) {
                        ReadyCollections.ALL_SYNCED.forEach { col ->
                            recordDao.getAllForCollection(col).forEach { rec ->
                                if ((rec.collection to rec.recordId) !in protectedKeys) {
                                    recordDao.deleteByKey(rec.collection, rec.recordId)
                                }
                            }
                        }
                    }

                    val keys = dataObj.keys()
                    while (keys.hasNext()) {
                        val colName = keys.next()
                        val arr: JSONArray = dataObj.optJSONArray(colName) ?: continue
                        val toUpsert = mutableListOf<ReadyRecordEntity>()
                        for (i in 0 until arr.length()) {
                            val row = arr.optJSONObject(i) ?: continue
                            val id = row.optLong("id", -1L)
                            if (id <= 0L) continue
                            if ((colName to id) in protectedKeys) continue
                            localOnlyFields[colName to id]?.let { old ->
                                val oldKeys = old.keys()
                                while (oldKeys.hasNext()) {
                                    val k = oldKeys.next()
                                    if (!row.has(k)) {
                                        row.put(k, old.get(k))
                                        keepPhoneField(colName, id, k, old.get(k))
                                    }
                                }
                            }
                            val rowStr = row.toString()
                            toUpsert.add(
                                ReadyRecordEntity(
                                    collection = colName,
                                    recordId = id,
                                    payloadJson = rowStr,
                                    basePayloadJson = rowStr,
                                    updatedAtMillis = now,
                                    isDirty = false,
                                    isDeleted = false
                                )
                            )
                        }
                        if (toUpsert.isNotEmpty()) {
                            recordDao.upsertAll(toUpsert)
                        }
                    }
                    waiting.forEach { if (recordDao.getByKey(it.collection, it.recordId) == null) recordDao.upsert(it) }
                    snapshotDao.upsert(CachedSnapshotEntity(PhoneTransfer.FIELDS, phoneFields.toString(), now))
                    snapshotDao.upsert(CachedSnapshotEntity(PhoneTransfer.FIELDS_IMPORTED, "{}", now))
                }
                if (dataObj != null) {
                    hubRev = finalBootstrap.optString("rev")
                    standIn.synced(finalBootstrap.optLong("at"))
                }
                // By this the phones of this Hub know each other when it is away. Older Hubs have none.
                runCatching { standIn.setKey(JSONObject(apiClient.getText(activeConfig, onNewCookie, "/api/standin")).optString("key")) }

                // Phase 4: Refresh cached /api/dashboard & /api/meta
                runCatching {
                    val dashRaw = apiClient.fetchDashboard(activeConfig, onNewCookie)
                    snapshotDao.upsert(CachedSnapshotEntity("dashboard", dashRaw, now))
                    fetchHubAlerts(activeConfig, dashboard = dashRaw)
                }
                runCatching {
                    val metaRaw = apiClient.fetchMeta(activeConfig, onNewCookie)
                    snapshotDao.upsert(CachedSnapshotEntity("meta", metaRaw, now))
                    standIn.fields(metaRaw)
                }

                val hubNow = activeConfig
                repoScope.launch { runCatching { photos.refresh(photoHub(hubNow, saveCookie)) } }

                val remaining = mutationDao.getAllOrdered().size
                val totalConflicts = conflictDao.getAll().size
                val summaryMsg = when {
                    totalConflicts > 0 -> "Synced from Hub · $totalConflicts conflict(s) need review"
                    isInitialConnect && pushedCount > 0 -> "Connected to Hub (source of truth) · pushed $pushedCount queued change(s)"
                    isInitialConnect -> "Connected — replaced local data with Ready Hub"
                    remaining > 0 -> "Synced ($pushedCount pushed, $remaining remaining)"
                    pushedCount > 0 -> "Synced $pushedCount offline change(s)"
                    else -> "Up to date with Ready Hub"
                }
                themePreferences.recordSyncResult(
                    successAtMillis = now,
                    errorMessage = if (remaining > 0 && totalConflicts == 0) "$remaining item(s) could not sync" else ""
                )
                Result.success(summaryMsg)
            } catch (e: Exception) {
                val msg = e.message ?: "Sync failed"
                themePreferences.recordSyncResult(successAtMillis = null, errorMessage = msg)
                Result.failure(e)
            } finally {
                _isSyncing.value = false
                _syncMessage.value = ""
            }
        }
    }

    // The Hub's answers. Each takes its time to come, and the user may have gone on changing the record meanwhile: that stays, on top of the answer, and goes with the next sync.

    /** What [now] sets that [sent] did not. */
    private fun setSince(sent: PendingMutationEntity, now: PendingMutationEntity): JSONObject {
        if (now.payloadJson == sent.payloadJson) return JSONObject()
        val before = runCatching { JSONObject(sent.payloadJson) }.getOrDefault(JSONObject())
        val after = runCatching { JSONObject(now.payloadJson) }.getOrDefault(JSONObject())
        return JSONObject().apply { after.keys().forEach { k -> if (!before.has(k) || before.get(k).toString() != after.get(k).toString()) put(k, after.get(k)) } }
    }

    private suspend fun keepAnswer(collection: String, id: Long, full: JSONObject, since: JSONObject) {
        val time = System.currentTimeMillis()
        val mine = JSONObject(full.toString()).apply { since.keys().forEach { put(it, since.get(it)) } }
        recordDao.upsert(ReadyRecordEntity(collection, id, mine.toString(), time, isDirty = since.length() > 0, basePayloadJson = full.toString()))
        // Another change than the one the Hub has, so with an id of its own.
        if (since.length() > 0) mutationDao.insert(PendingMutationEntity(collection = collection, recordId = id, op = MutationOp.UPDATE, payloadJson = since.toString(), batchId = UUID.randomUUID().toString(), createdAtMillis = time))
    }

    /** The Hub took the change [m], and says [hub]. */
    private suspend fun settleAnswer(m: PendingMutationEntity, id: Long, hub: JSONObject): Unit = database.withTransaction {
        val rec = recordDao.getByKey(m.collection, id)
        val full = withLocalOnlyFields(hub, rec?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() })
        val now = mutationDao.getById(m.id)
        if (now == null) {
            // Deleted meanwhile: that goes next, and the Hub's copy did not change by anyone else.
            if (rec != null && mutationDao.getForRecord(m.collection, id).isNotEmpty()) recordDao.upsert(rec.copy(basePayloadJson = full.toString()))
        } else {
            mutationDao.deleteById(m.id)
            keepAnswer(m.collection, id, full, setSince(m, now))
        }
    }

    /** The Hub made the new record of [m], number [id]. */
    private suspend fun settleNew(m: PendingMutationEntity, id: Long, hub: JSONObject) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        database.withTransaction {
            val rec = recordDao.getByKey(m.collection, m.recordId)
            val now = mutationDao.getById(m.id)
            if (now == null) {
                // The Hub was disconnected, or the record was deleted meanwhile, and the Hub has to hear of that.
                if (rec != null || !connected) return@withTransaction
                renumber(m.collection, m.recordId, id)
                recordDao.upsert(ReadyRecordEntity(m.collection, id, hub.toString(), isDirty = true, isDeleted = true, basePayloadJson = hub.toString()))
                mutationDao.insert(PendingMutationEntity(collection = m.collection, recordId = id, op = MutationOp.DELETE, payloadJson = "{}", batchId = UUID.randomUUID().toString()))
                return@withTransaction
            }
            val mine = runCatching { JSONObject(rec?.payloadJson ?: now.payloadJson) }.getOrNull()
            recordDao.deleteByKey(m.collection, m.recordId)
            mutationDao.deleteById(m.id)
            renumber(m.collection, m.recordId, id)
            keepAnswer(m.collection, id, withLocalOnlyFields(hub, mine), setSince(m, now).also { RecordLinks.map(m.collection, it) { p, i -> numberNow(p, i) } })
        }
    }

    /** The Hub deleted what [m] says. */
    private suspend fun settleDeleted(m: PendingMutationEntity, id: Long) {
        val connected = themePreferences.getServerConfigSnapshot().isConfigured
        database.withTransaction {
            val rec = recordDao.getByKey(m.collection, id)
            val parts = partsOf(m.collection, id)
            parts.filter { it.isDeleted }.forEach { recordDao.deleteByKey(it.collection, it.recordId) }
            if (mutationDao.getById(m.id) != null || rec == null || rec.isDeleted) {
                recordDao.deleteByKey(m.collection, id)
                mutationDao.deleteById(m.id)
            } else if (connected) {
                // Undone meanwhile: the Hub gets it again, as a new one.
                mutationDao.deleteForRecord(m.collection, id)
                recordDao.deleteByKey(m.collection, id)
                val back = parts.filter { !it.isDeleted }
                back.forEach { mutationDao.deleteForRecord(it.collection, it.recordId) }
                restoreHere(m.collection, id, JSONObject(rec.payloadJson), back.map { JSONObject(it.payloadJson).put("id", it.recordId) }, true)
            }
        }
    }

    /** The Hub has the new record of [m] already, as [hub]. What was changed here since goes on top. False when the user has to decide, at the next sync. */
    private suspend fun settleCreated(m: PendingMutationEntity, id: Long, hub: JSONObject, cfg: ServerConfig, onNewCookie: suspend (String) -> Unit, arrived: suspend (String) -> Boolean): Boolean {
        val rec = recordDao.getByKey(m.collection, m.recordId)
        val mine = rec?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
        val full = withLocalOnlyFields(hub, mine)
        val batch = standIn.batchOf(m)
        val joined = when {
            mine == null || Versions.same(mine, hub) -> null
            // Only this phone knows it: an answer got lost, and nobody touched it on the Hub.
            !standIn.isShared(m) -> if (hub.optString("updated_at") == hub.optString("created_at")) Versions.merge(hub, mine, hub, true).first else mine
            else -> when (val v = standIn.verdict(m, hub, arrived)) { StandIn.Verdict.TakeHub -> null; is StandIn.Verdict.Joined -> v.json; StandIn.Verdict.Unknown -> mine }
        }
        val sure = joined !== mine || joined == null
        val diff = joined?.let { Versions.diff(full, withLocalOnlyFields(it, full)) }?.takeIf { it.length() > 0 }
        val now = System.currentTimeMillis()
        if (diff == null || mutationDao.getById(m.id) == null) {
            settleNew(m, id, hub)
            standIn.numbered(m.batchId, m.collection, id)
            return true
        }
        val queued = database.withTransaction {
            // Changed again while the Hub was asked: that goes along.
            mutationDao.getById(m.id)?.let { now -> setSince(m, now).let { since -> since.keys().forEach { k -> joined.put(k, since.get(k)); diff.put(k, since.get(k)) } } }
            recordDao.deleteByKey(m.collection, m.recordId)
            renumber(m.collection, m.recordId, id)
            mutationDao.deleteById(m.id)
            recordDao.upsert(ReadyRecordEntity(m.collection, id, withLocalOnlyFields(joined, full).put("id", id).toString(), now, isDirty = true, basePayloadJson = if (sure) full.toString() else ""))
            val next = PendingMutationEntity(collection = m.collection, recordId = id, op = MutationOp.UPDATE, payloadJson = diff.toString(), batchId = batch.takeIf { it != m.batchId } ?: UUID.randomUUID().toString(), createdAtMillis = now)
            next.copy(id = mutationDao.insert(next))
        }
        standIn.numbered(m.batchId, m.collection, id)
        if (!sure) return false
        settleAnswer(queued, id, apiClient.updateRecord(cfg, onNewCookie, m.collection, id, diff.toString(), queued.batchId))
        standIn.delivered(queued.batchId, m.collection, id)
        return true
    }

    /** The Hub's settings, for the screens. */
    internal suspend fun keepHubSettings(settingsObj: JSONObject) {
        snapshotDao.upsert(CachedSnapshotEntity("settings", settingsObj.toString(), System.currentTimeMillis()))
        val cur = themePreferences.getHouseholdSettingsSnapshot()
        themePreferences.saveHouseholdSettings(
            HouseholdSettings(
                householdName = settingsObj.optString("household_name", cur.householdName).ifBlank { cur.householdName },
                location = settingsObj.optString("location", cur.location),
                climate = settingsObj.optString("climate", cur.climate).ifBlank { cur.climate },
                targetDays = settingsObj.optInt("target_days", cur.targetDays).coerceIn(1, 365),
                waterPerPersonL = settingsObj.optDouble("water_per_person_l", cur.waterPerPersonL).let { if (it.isNaN()) cur.waterPerPersonL else it }.coerceIn(1.0, 20.0),
                kcalPerPerson = settingsObj.optInt("kcal_per_person", cur.kcalPerPerson).coerceIn(800, 5000),
                cashTarget = settingsObj.optDouble("cash_target", cur.cashTarget).let { if (it.isNaN()) cur.cashTarget else it }.coerceAtLeast(0.0),
                currency = settingsObj.optString("currency", cur.currency).ifBlank { cur.currency },
                units = settingsObj.optString("units", cur.units).ifBlank { cur.units },
                expiryWarnDays = settingsObj.optInt("expiry_warn_days", cur.expiryWarnDays).coerceIn(7, 365)
            )
        )
    }

    /** Runs [block] while nothing is synced. */
    internal suspend fun <T> exclusively(block: suspend () -> T): T = syncMutex.withLock { withContext(Dispatchers.IO) { block() } }

    /** A record got the Hub's number: whatever points at it follows. */
    internal suspend fun renumber(collection: String, old: Long, new: Long) {
        if (old < 0L) numbers.update { it + ((collection to old) to new) }
        historyDao.renumber(collection, old, new)
        val children = RecordLinks.children(collection)
        historyDao.getRecent().filter { it.collection in children && ("$old" in it.previousJson || "$old" in it.afterJson) }.forEach { h ->
            fun moved(json: String) = runCatching { JSONObject(json) }.getOrNull()?.takeIf { j -> RecordLinks.map(h.collection, j) { p, i -> if (p == collection && i == old) new else i } }?.toString() ?: json
            historyDao.insert(h.copy(previousJson = moved(h.previousJson), afterJson = if (h.op == MutationOp.DELETE) h.afterJson else moved(h.afterJson)))
        }
        remapChildRecordsInRoom(collection, old, new)
        if (collection == ReadyCollections.DOCUMENTS) docAttachmentDao.moveToDocument(old, new)
    }

    /** A [PhoneTransfer] snapshot of fields the Hub does not keep, by record. */
    internal suspend fun phoneFields(key: String): Map<Pair<String, Long>, JSONObject> {
        val all = runCatching { JSONObject(snapshotDao.getSnapshot(key)?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
        return buildMap {
            all.keys().forEach { col ->
                val rows = all.optJSONObject(col) ?: return@forEach
                rows.keys().forEach { id -> put(col to (id.toLongOrNull() ?: return@forEach), rows.getJSONObject(id)) }
            }
        }
    }

    private fun rewriteForeignKeys(
        collection: String,
        payloadJson: String,
        idRemap: Map<Pair<String, Long>, Long>
    ): String {
        if (idRemap.isEmpty()) return payloadJson
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return payloadJson
        if (!RecordLinks.map(collection, obj) { parent, id -> idRemap[parent to id] ?: id }) return payloadJson
        return obj.toString()
    }

    /** Links of a queued record to one that an earlier, interrupted sync already created: its row on this phone has the Hub's id. */
    private suspend fun withSentParents(collection: String, recordId: Long, payloadJson: String): String {
        val obj = runCatching { JSONObject(payloadJson) }.getOrNull() ?: return payloadJson
        val fields = RecordLinks.fields(collection).filter { obj.has(it) }
        if (fields.isEmpty() || RecordLinks.of(collection, obj).none { it.second < 0 }) return payloadJson
        val row = recordDao.getByKey(collection, recordId)?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() } ?: return payloadJson
        if (RecordLinks.of(collection, row).map { it.first } != RecordLinks.of(collection, obj).map { it.first }) return payloadJson
        fields.forEach { if (row.has(it)) obj.put(it, row.get(it)) }
        return obj.toString()
    }

    private suspend fun remapChildRecordsInRoom(
        parentCollection: String,
        oldParentId: Long,
        newParentId: Long
    ) {
        remapPlanLinks(parentCollection, oldParentId, newParentId)
        RecordLinks.children(parentCollection).flatMap { recordDao.getAllForCollection(it) }.filter { "$oldParentId" in it.payloadJson }.forEach { child ->
            val j = runCatching { JSONObject(child.payloadJson) }.getOrNull() ?: return@forEach
            if (RecordLinks.map(child.collection, j) { parent, id -> if (parent == parentCollection && id == oldParentId) newParentId else id }) {
                recordDao.upsert(child.copy(payloadJson = j.toString()))
            }
        }
    }

    // ---------------- Shortfalls -> Shopping (Offline-First) ----------------

    /** Puts [shortfalls] on the shopping list, leaving out those already waiting there. Returns how many were added. */
    suspend fun addShortfallsToShoppingOfflineFirst(shortfalls: List<ReadyNeeds.Shortfall>): Int = withContext(Dispatchers.IO) {
        if (shortfalls.isEmpty()) return@withContext 0
        val allLists = recordDao.getAllForCollection(ReadyCollections.LISTS).filter { !it.isDeleted }.map(ReadyList::fromRecord)
        val shoppingListId = allLists.firstOrNull { it.kind.equals("shopping", ignoreCase = true) }?.id
            ?: createRecordOfflineFirst(
                ReadyCollections.LISTS,
                JSONObject().apply {
                    put("name", "Shopping list")
                    put("kind", "shopping")
                    put("icon", "🛒")
                }
            )
        val waiting = recordDao.getAllForCollection(ReadyCollections.LIST_ITEMS)
            .filter { !it.isDeleted }
            .map(ReadyListItem::fromRecord)
            .filter { it.listId == shoppingListId && !it.checked }
            .mapTo(HashSet()) { it.name.lowercase().trim() }
        shortfalls.count { short ->
            val isNew = waiting.add(short.name.lowercase().trim())
            if (isNew) {
                createRecordOfflineFirst(
                    ReadyCollections.LIST_ITEMS,
                    JSONObject().apply {
                        put("list_id", shoppingListId)
                        put("name", short.name)
                        put("qty", short.qty)
                        put("unit", short.unit)
                        put("category", short.category)
                        put("checked", false)
                        put("priority", if (com.example.data.model.ReadyChoices.current.countsAs(short.category) in setOf("water", "food")) "high" else "normal")
                        put("notes", short.reason)
                    }
                )
            }
            isNew
        }
    }

    // ---------------- Dual-Mode AI Assistant (Hub + Local) ----------------

    suspend fun fetchHubAiStatus(): HubAiStatus {
        val cfg = ensureFreshServerConfig()
        val first = aiService.fetchHubAiStatus(cfg)
        if (
            cfg.authMode == ServerAuthMode.HOME_ASSISTANT &&
            !first.active &&
            (first.error == "HTTP 401" || first.error == "HTTP 403")
        ) {
            val refreshedCfg = ensureFreshServerConfig(forceRefreshHa = true)
            return aiService.fetchHubAiStatus(refreshedCfg)
        }
        return first
    }

    suspend fun saveHubAiApiKey(apiKey: String): Result<HubAiStatus> {
        val cfg = ensureFreshServerConfig()
        return aiService.saveHubApiKey(cfg, apiKey)
    }

    suspend fun testLocalAiProvider(aiCfg: AiConfig): LocalAiTestResult =
        aiService.testLocalProvider(aiCfg)

    suspend fun deleteAiChat(chatId: Long) {
        withContext(Dispatchers.IO) {
            aiDao.deleteMessagesForChat(chatId)
            aiDao.deleteChat(chatId)
        }
    }

    suspend fun undoHubAiBatch(batchId: String): Result<Unit> {
        if (batchId.startsWith("local_")) {
            return undoLocalAiBatch(batchId)
        }
        val cfg = ensureFreshServerConfig()
        val res = aiService.undoHubBatch(cfg, batchId)
        if (res.isSuccess) {
            syncNow()
        }
        return res
    }

    private suspend fun undoLocalAiBatch(batchId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val actions = localUndoBatches[batchId]
            ?: return@withContext Result.failure(IllegalStateException("Undo history expired for this batch"))
        runCatching { actions.asReversed().forEach { action ->
            val act = action.copy(recordId = numberNow(action.collection, action.recordId))
            if (act.previousEntity == null) {
                deleteRecordOfflineFirst(act.collection, act.recordId)
            } else {
                val prevObj = runCatching { JSONObject(act.previousEntity.payloadJson) }.getOrNull()
                if (prevObj != null) {
                    val cur = recordDao.getByKey(act.collection, act.recordId)
                    if (cur == null || cur.isDeleted) {
                        // With what went with it, which the history has.
                        historyDao.getRecent().firstOrNull { it.op == MutationOp.DELETE && !it.reverted && it.collection == act.collection && it.recordId == act.recordId }
                            ?.let { revertHistoryEntry(it.id).getOrThrow() } ?: throw IllegalStateException("What was deleted can no longer be brought back")
                    } else if (act.fields.isNotEmpty()) {
                        patchRecordOfflineFirst(act.collection, act.recordId, fieldsBefore(prevObj, act.fields))
                    }
                }
            }
        }
        localUndoBatches.remove(batchId)
        Unit }
    }

    suspend fun prepareChatForMessage(
        existingChatId: Long?,
        userText: String,
        attachments: List<AiImageAttachment>,
        hubStatus: HubAiStatus
    ): Long = withContext(Dispatchers.IO) {
        val serverCfg = themePreferences.getServerConfigSnapshot()
        val aiCfg = themePreferences.getAiConfigSnapshot()
        val useHub = when (aiCfg.mode) {
            AiMode.HUB -> true
            AiMode.LOCAL -> false
            AiMode.AUTO -> serverCfg.isConfigured && _isNetworkOnline.value && (hubStatus.active || !aiCfg.isLocalConfigured)
        }
        val sourceTag = if (useHub) "hub" else "local"
        val now = System.currentTimeMillis()
        val titleSeed = userText.trim().ifBlank { "Photo analysis (${attachments.size})" }.take(48)
        val existingChat = existingChatId?.let { aiDao.getChat(it) }
        existingChat?.id ?: aiDao.insertChat(
            AiChatEntity(
                title = titleSeed,
                source = sourceTag,
                hubChatId = null,
                updatedAtMillis = now
            )
        )
    }

    suspend fun sendAssistantMessage(
        chatId: Long,
        userText: String,
        attachments: List<AiImageAttachment> = emptyList(),
        pageContext: String,
        currentMetrics: ReadyDashboardMetrics,
        hubStatus: HubAiStatus,
        replaceFromId: Long? = null,
        /** The answer was stopped or failed on the way: what there was of it is saved under this id. */
        onPartialSaved: (Long) -> Unit = {},
        onStreamUpdate: (sourceLabel: String, text: String, reasoning: String, tools: List<AiToolChip>) -> Unit
    ): Result<Pair<Long, AiTurnResult>> {
        val trimmed = userText.trim()
        if (trimmed.isEmpty() && attachments.isEmpty()) {
            return Result.failure(IllegalArgumentException("Message is empty"))
        }

        val serverCfg = ensureFreshServerConfig()
        val aiCfg = themePreferences.getAiConfigSnapshot()
        val online = _isNetworkOnline.value

        val useHub = when (aiCfg.mode) {
            AiMode.HUB -> true
            AiMode.LOCAL -> false
            AiMode.AUTO -> serverCfg.isConfigured && online && (hubStatus.active || !aiCfg.isLocalConfigured)
        }

        if (useHub && (!serverCfg.isConfigured || !online)) {
            return Result.failure(
                IllegalStateException(
                    if (!serverCfg.isConfigured) {
                        "Connect a Ready server or configure a Local AI provider in Settings & AI."
                    } else {
                        "You are offline — configure a Local LAN AI (e.g. Ollama) in Settings & AI, or reconnect to your Ready Hub."
                    }
                )
            )
        }
        if (!useHub && !aiCfg.isLocalConfigured) {
            return Result.failure(
                IllegalStateException("Configure a Local AI URL & model (or connect your Ready Hub) in Settings & AI.")
            )
        }

        val sourceLabel = if (useHub) "Ready Hub AI" else "Local AI (${aiCfg.localModel.ifBlank { aiCfg.localPreset.defaultModel }})"
        val now = System.currentTimeMillis()
        val existingChat = aiDao.getChat(chatId)
        val savedMessages = aiDao.getMessagesOnce(chatId)
        val replaced = savedMessages.firstOrNull { it.id == replaceFromId }
        val priorHistory = if (replaced == null) savedMessages else savedMessages.takeWhile { it.id != replaced.id }
        val displayUserText = trimmed.ifBlank { "Analyze attached photo(s)" }

        // Edit or retry: the Hub's copy first, so that nothing is lost on the phone when the Hub can't be reached.
        var hubChatId = existingChat?.hubChatId
        if (replaced != null) {
            if (hubChatId != null) {
                val canContinue = useHub && try {
                    aiService.rewindHubChat(serverCfg, hubChatId, priorHistory.filter { it.role == "user" }.map { it.content }, replaced.content)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    return Result.failure(e)
                }
                if (!canContinue) {
                    hubChatId = null
                    aiDao.updateHubChatId(chatId, null, now)
                }
            }
            aiDao.deleteMessagesFrom(chatId, replaced.id, replaced.createdAtMillis)
        }

        aiDao.insertMessage(
            AiMessageEntity(
                chatId = chatId,
                role = "user",
                content = displayUserText,
                attachmentsJson = AiImageAttachment.encodeList(attachments),
                createdAtMillis = now
            )
        )
        aiDao.updateChatMeta(
            chatId = chatId,
            title = existingChat?.title?.ifBlank { displayUserText.take(48) } ?: displayUserText.take(48),
            updatedAt = now
        )

        // Answered on the phone: the Hub's copy lacks it, so the next one there starts with the whole conversation.
        if (!useHub && hubChatId != null) aiDao.updateHubChatId(chatId, null, now)

        val localUndoLog = java.util.Collections.synchronizedList(mutableListOf<LocalUndoAction>())
        fun localBatch(): String? = if (localUndoLog.isEmpty()) null else "local_${UUID.randomUUID().toString().take(8)}".also { localUndoBatches[it] = localUndoLog.toList() }
        var soFar = AiTurnResult("", "", emptyList())
        val report = { txt: String, rsn: String, tools: List<AiToolChip> ->
            soFar = AiTurnResult(txt, rsn, tools)
            onStreamUpdate(sourceLabel, txt, rsn, tools)
        }

        return try {
            val turnResult = if (useHub) {
                suspend fun ask(hubChat: Long?) = aiService.streamHubChat(
                    config = serverCfg,
                    existingHubChatId = hubChat,
                    userText = if (hubChat == null) withTranscript(priorHistory, displayUserText) else displayUserText,
                    attachments = attachments,
                    pageContext = pageContext,
                    hubModel = aiCfg.hubModel,
                    onChatCreated = { aiDao.updateHubChatId(chatId, it, System.currentTimeMillis()) },
                    onUpdate = report
                )
                try {
                    ask(hubChatId)
                } catch (e: HubChatGone) {
                    // Deleted on the Hub: go on in a new one.
                    aiDao.updateHubChatId(chatId, null, now)
                    ask(null)
                }.also { res ->
                    if (res.changesCount > 0 || res.tools.isNotEmpty()) {
                        syncNow()
                    }
                }
            } else {
                val settings = themePreferences.getHouseholdSettingsSnapshot()
                val inv = recordDao.getAllForCollection(ReadyCollections.INVENTORY).filter { !it.isDeleted }.map(ReadyInventoryItem::fromRecord)
                val allLists = recordDao.getAllForCollection(ReadyCollections.LISTS).filter { !it.isDeleted }.map(ReadyList::fromRecord)
                val allListItems = recordDao.getAllForCollection(ReadyCollections.LIST_ITEMS).filter { !it.isDeleted }.map(ReadyListItem::fromRecord).groupBy { it.listId }
                val listBundles = allLists.map { ReadyListWithItems(it, allListItems[it.id].orEmpty()) }
                val allScenarios = recordDao.getAllForCollection(ReadyCollections.SCENARIOS).filter { !it.isDeleted }.map(ReadyScenario::fromRecord)
                val allSteps = recordDao.getAllForCollection(ReadyCollections.SCENARIO_STEPS).filter { !it.isDeleted }.map(ReadyScenarioStep::fromRecord).groupBy { it.scenarioId }
                val scBundles = allScenarios.map { ReadyScenarioWithSteps(it, allSteps[it.id].orEmpty()) }
                val allTasks = recordDao.getAllForCollection(ReadyCollections.TASKS).filter { !it.isDeleted }.map(ReadyTask::fromRecord)
                val allMeds = recordDao.getAllForCollection(ReadyCollections.MEDICATIONS).filter { !it.isDeleted }.map(ReadyMedication::fromRecord)
                val allGenerators = recordDao.getAllForCollection(ReadyCollections.GENERATORS).filter { !it.isDeleted }.map(ReadyGenerator::fromRecord)
                val allPowerLoads = recordDao.getAllForCollection(ReadyCollections.POWER_LOADS).filter { !it.isDeleted }.map(ReadyPowerLoad::fromRecord)
                val allVehicles = recordDao.getAllForCollection(ReadyCollections.VEHICLES).filter { !it.isDeleted }.map(ReadyVehicle::fromRecord)
                val allWaypoints = recordDao.getAllForCollection(ReadyCollections.WAYPOINTS).filter { !it.isDeleted }.map(ReadyWaypoint::fromRecord)

                val systemPrompt = ReadyReadinessCalculator.buildLocalAiSystemPrompt(
                    settings = settings,
                    metrics = currentMetrics,
                    inventory = inv,
                    lists = listBundles,
                    scenarios = scBundles,
                    tasks = allTasks,
                    medications = allMeds,
                    generators = allGenerators,
                    powerLoads = allPowerLoads,
                    vehicles = allVehicles,
                    waypoints = allWaypoints,
                    pageContext = pageContext,
                    customInstructions = aiCfg.customSystemPrompt
                )

                val allowedCollections = ReadyCollections.ALL_SYNCED.toSet()

                val executor = object : LocalAiToolExecutor {
                    override suspend fun executeTool(name: String, args: JSONObject): Pair<String, String> {
                        return when (name) {
                            "list_records" -> {
                                val col = args.optString("collection", "").trim()
                                if (col !in allowedCollections) {
                                    throw IllegalArgumentException("Unknown collection '$col'")
                                }
                                val q = args.optString("query", "").trim().lowercase()
                                val found = recordDao.getAllForCollection(col)
                                    .filter { !it.isDeleted }
                                    .filter { q.isEmpty() || it.payloadJson.lowercase().contains(q) }
                                val offset = args.optInt("offset", 0).coerceAtLeast(0)
                                val rows = found.drop(offset).take(40)
                                val more = found.size > offset + rows.size
                                val arr = JSONArray()
                                rows.forEach { rec ->
                                    val obj = runCatching { JSONObject(rec.payloadJson) }.getOrDefault(JSONObject())
                                    obj.put("id", rec.recordId)
                                    obj.remove("shape") // a map route's line: long, and of no use as text
                                    arr.put(obj)
                                }
                                "${if (rows.size < found.size) "${rows.size} of ${found.size}" else "${rows.size}"} $col" to JSONObject()
                                    .put("collection", col).put("total", found.size).put("count", rows.size).put("offset", offset)
                                    .apply { if (more) put("next_offset", offset + rows.size) }
                                    .put("records", arr).toString()
                            }

                            "create_record" -> {
                                val col = args.optString("collection", "").trim()
                                if (col !in allowedCollections) throw IllegalArgumentException("Unknown collection '$col'")
                                if (col == ReadyCollections.ROUTES) throw IllegalArgumentException("Routes are drawn by the user on the Offline map")
                                val fields = args.optJSONObject("fields")?.takeIf { it.length() > 0 } ?: throw IllegalArgumentException("'fields' is missing")
                                HubPhotos.stripFrom(fields)
                                val id = createRecordOfflineFirst(col, fields)
                                localUndoLog.add(LocalUndoAction(col, id, null))
                                val label = ReadySyncConflictHelper.extractTitle(col, fields)
                                "$col: $label" to JSONObject().put("ok", true).put("collection", col).put("id", id).toString()
                            }

                            "update_record" -> {
                                val col = args.optString("collection", "").trim()
                                if (col !in allowedCollections) throw IllegalArgumentException("Unknown collection '$col'")
                                val id = numberNow(col, args.optLong("id", 0L))
                                val prev = recordDao.getByKey(col, id)?.takeIf { !it.isDeleted }
                                    ?: throw IllegalArgumentException("Record #$id not found in $col")
                                val fields = args.optJSONObject("fields")?.takeIf { it.length() > 0 } ?: throw IllegalArgumentException("'fields' is missing")
                                HubPhotos.stripFrom(fields)
                                if (col == ReadyCollections.ROUTES) listOf("shape", "distance_km", "mode").forEach(fields::remove)
                                localUndoLog.add(LocalUndoAction(col, id, prev, fields.keys().asSequence().toSet()))
                                patchRecordOfflineFirst(col, id, fields)
                                val label = ReadySyncConflictHelper.extractTitle(col, runCatching { JSONObject(prev.payloadJson) }.getOrNull())
                                "Updated $label" to JSONObject().put("ok", true).put("collection", col).put("id", id).toString()
                            }

                            "delete_record" -> {
                                val col = args.optString("collection", "").trim()
                                if (col !in allowedCollections) throw IllegalArgumentException("Unknown collection '$col'")
                                val id = numberNow(col, args.optLong("id", 0L))
                                val prev = recordDao.getByKey(col, id)?.takeIf { !it.isDeleted }
                                    ?: throw IllegalArgumentException("Record #$id not found in $col")
                                localUndoLog.add(LocalUndoAction(col, id, prev))
                                deleteRecordOfflineFirst(col, id)
                                val label = ReadySyncConflictHelper.extractTitle(col, runCatching { JSONObject(prev.payloadJson) }.getOrNull())
                                "Deleted $label" to JSONObject().put("ok", true).put("collection", col).put("id", id).toString()
                            }

                            "update_household_settings" -> {
                                val cur = themePreferences.getHouseholdSettingsSnapshot()
                                val updated = HouseholdSettings(
                                    householdName = args.optString("household_name", cur.householdName).ifBlank { cur.householdName },
                                    location = if (args.has("location")) args.optString("location", cur.location) else cur.location,
                                    climate = args.optString("climate", cur.climate).ifBlank { cur.climate },
                                    targetDays = if (args.has("target_days")) args.optInt("target_days", cur.targetDays).coerceIn(1, 365) else cur.targetDays,
                                    waterPerPersonL = if (args.has("water_per_person_l")) args.optDouble("water_per_person_l", cur.waterPerPersonL).coerceIn(1.0, 20.0) else cur.waterPerPersonL,
                                    kcalPerPerson = if (args.has("kcal_per_person")) args.optInt("kcal_per_person", cur.kcalPerPerson).coerceIn(800, 5000) else cur.kcalPerPerson,
                                    cashTarget = if (args.has("cash_target")) args.optDouble("cash_target", cur.cashTarget).coerceAtLeast(0.0) else cur.cashTarget,
                                    currency = args.optString("currency", cur.currency).ifBlank { cur.currency },
                                    units = args.optString("units", cur.units).ifBlank { cur.units },
                                    expiryWarnDays = if (args.has("expiry_warn_days")) args.optInt("expiry_warn_days", cur.expiryWarnDays).coerceIn(7, 365) else cur.expiryWarnDays
                                )
                                saveHouseholdSettingsOfflineFirst(updated)
                                "Updated goals" to JSONObject().put("ok", true).put("target_days", updated.targetDays).toString()
                            }

                            "search_library" -> {
                                val q = args.optString("query", "").trim()
                                val res = library.forAssistant(q)
                                (if (q.isEmpty()) "Library" else "Library: $q") to res.toString()
                            }

                            "read_library" -> {
                                val res = library.readForAssistant(args.optLong("id"), args.optString("path", ""), args.optInt("page", 0), args.optInt("part", 1))
                                "Read ${res.optString("title")}" to res.toString()
                            }

                            "list_sync_conflicts" -> {
                                val conflicts = conflictDao.getAll()
                                val arr = JSONArray()
                                conflicts.forEach { c ->
                                    arr.put(
                                        JSONObject().apply {
                                            put("conflict_id", c.id)
                                            put("collection", c.collection)
                                            put("record_id", c.recordId)
                                            put("title", c.recordTitle)
                                            put("local_op", c.localOp)
                                            put("diff_fields", JSONArray(c.diffFields()))
                                            put("base", runCatching { JSONObject(c.baseJson) }.getOrNull() ?: JSONObject.NULL)
                                            put("local", runCatching { JSONObject(c.localJson) }.getOrNull() ?: JSONObject.NULL)
                                            put("hub", runCatching { JSONObject(c.hubJson) }.getOrNull() ?: JSONObject.NULL)
                                        }
                                    )
                                }
                                "${conflicts.size} conflicts" to JSONObject().put("count", conflicts.size).put("conflicts", arr).toString()
                            }

                            "resolve_sync_conflict" -> {
                                val cid = args.optLong("conflict_id", 0L)
                                val action = args.optString("action", "use_hub").lowercase()
                                val res = when (action) {
                                    "use_hub" -> resolveConflictUseHub(cid)
                                    "use_local" -> resolveConflictUseLocal(cid)
                                    "delete" -> resolveConflictWithMergedJson(cid, "", deleteRecord = true)
                                    "merge" -> {
                                        val c = conflictDao.getById(cid) ?: throw IllegalArgumentException("Conflict #$cid not found")
                                        val mergedBase = runCatching { JSONObject(c.hubJson.ifBlank { c.localJson }) }.getOrDefault(JSONObject())
                                        val patch = args.optJSONObject("merged_fields") ?: JSONObject()
                                        patch.keys().forEachRemaining { k -> mergedBase.put(k, patch.get(k)) }
                                        resolveConflictWithMergedJson(cid, mergedBase.toString(), deleteRecord = false)
                                    }
                                    else -> Result.failure(IllegalArgumentException("Unknown action '$action'"))
                                }
                                val msg = res.getOrThrow()
                                msg to JSONObject().put("ok", true).put("message", msg).toString()
                            }

                            "add_supply" -> {
                                val itemName = args.optString("name").trim().ifBlank { throw IllegalArgumentException("'name' is missing") }
                                val cat = args.optString("category", "Other").ifBlank { "Other" }
                                val qty = args.optDouble("qty", 1.0).coerceAtLeast(0.0)
                                val target = args.optDouble("target_qty", qty).coerceAtLeast(0.0)
                                val unit = args.optString("unit", "pcs").ifBlank { "pcs" }
                                val id = createRecordOfflineFirst(
                                    ReadyCollections.INVENTORY,
                                    JSONObject().apply {
                                        put("name", itemName)
                                        put("category", cat)
                                        put("qty", qty)
                                        put("target_qty", target)
                                        put("unit", unit)
                                        put("location", args.optString("location", ""))
                                        put("priority", args.optString("priority", "normal"))
                                    }
                                )
                                localUndoLog.add(LocalUndoAction(ReadyCollections.INVENTORY, id, null))
                                "$itemName ($qty $unit)" to JSONObject().put("ok", true).put("id", id).toString()
                            }

                            "create_task" -> {
                                val title = args.optString("title").trim().ifBlank { throw IllegalArgumentException("'title' is missing") }
                                val id = createRecordOfflineFirst(
                                    ReadyCollections.TASKS,
                                    JSONObject().apply {
                                        put("title", title)
                                        put("category", args.optString("category", "General"))
                                        val due = args.optString("due_date", "")
                                        if (due.isNotBlank()) put("due_date", due)
                                        put("done", false)
                                        put("priority", args.optString("priority", "normal"))
                                    }
                                )
                                localUndoLog.add(LocalUndoAction(ReadyCollections.TASKS, id, null))
                                title to JSONObject().put("ok", true).put("id", id).toString()
                            }

                            "add_list_item" -> {
                                val listId = numberNow(ReadyCollections.LISTS, args.optLong("list_id", 0L))
                                if (recordDao.getByKey(ReadyCollections.LISTS, listId)?.isDeleted != false) throw IllegalArgumentException("List #$listId not found")
                                val itemName = args.optString("name").trim().ifBlank { throw IllegalArgumentException("'name' is missing") }
                                val id = createRecordOfflineFirst(
                                    ReadyCollections.LIST_ITEMS,
                                    JSONObject().apply {
                                        put("list_id", listId)
                                        put("name", itemName)
                                        put("qty", 1)
                                        put("unit", "pcs")
                                        put("checked", false)
                                        put("priority", args.optString("priority", "normal"))
                                        put("notes", args.optString("notes", ""))
                                    }
                                )
                                localUndoLog.add(LocalUndoAction(ReadyCollections.LIST_ITEMS, id, null))
                                itemName to JSONObject().put("ok", true).put("id", id).toString()
                            }

                            "log_crisis_event" -> {
                                val kind = args.optString("kind", "note")
                                val text = args.optString("text", "").trim().ifBlank { throw IllegalArgumentException("'text' is missing") }
                                val id = createRecordOfflineFirst(
                                    ReadyCollections.CRISIS_LOG,
                                    JSONObject().apply {
                                        put("at", ReadyDateUtil.nowIsoUtc())
                                        put("kind", kind)
                                        put("text", text)
                                    }
                                )
                                localUndoLog.add(LocalUndoAction(ReadyCollections.CRISIS_LOG, id, null))
                                kind to JSONObject().put("ok", true).put("id", id).toString()
                            }

                            "apply_scenario_template" -> {
                                val query = args.optString("template_id", "").trim().lowercase()
                                val tpl = com.example.data.local.ReadyTemplates.SCENARIOS.firstOrNull {
                                    it.id.equals(query, true) || it.title.lowercase().contains(query)
                                } ?: throw IllegalArgumentException(
                                    "Unknown scenario template '$query'. Available: " +
                                        com.example.data.local.ReadyTemplates.SCENARIOS.joinToString { it.id }
                                )
                                val scId = applyScenarioTemplate(tpl)
                                localUndoLog.add(LocalUndoAction(ReadyCollections.SCENARIOS, scId, null))
                                tpl.title to JSONObject().put("ok", true).put("scenario_id", scId).put("title", tpl.title).put("steps", tpl.steps.size).toString()
                            }

                            "apply_kit_template" -> {
                                val query = args.optString("template_id", "").trim().lowercase()
                                val tpl = com.example.data.local.ReadyTemplates.KITS.firstOrNull {
                                    it.id.equals(query, true) || it.name.lowercase().contains(query)
                                } ?: throw IllegalArgumentException(
                                    "Unknown kit template '$query'. Available: " +
                                        com.example.data.local.ReadyTemplates.KITS.joinToString { it.id }
                                )
                                val listId = applyKitTemplate(tpl)
                                localUndoLog.add(LocalUndoAction(ReadyCollections.LISTS, listId, null))
                                tpl.name to JSONObject().put("ok", true).put("list_id", listId).put("name", tpl.name).put("items", tpl.items.size).toString()
                            }

                            else -> throw IllegalArgumentException("Unknown tool '$name'")
                        }
                    }
                }

                aiService.streamLocalChat(
                    aiConfig = aiCfg,
                    systemPrompt = systemPrompt,
                    history = priorHistory,
                    userText = displayUserText,
                    attachments = attachments,
                    toolExecutor = executor,
                    onUpdate = report
                ).let { it.copy(batchId = localBatch()) }
            }

            val savedId = aiDao.insertMessage(
                AiMessageEntity(
                    chatId = chatId,
                    role = "assistant",
                    content = turnResult.text,
                    reasoning = turnResult.reasoning,
                    toolsJson = AiToolChip.encodeList(turnResult.tools),
                    batchId = turnResult.batchId,
                    createdAtMillis = System.currentTimeMillis()
                )
            )
            aiDao.updateChatMeta(
                chatId = chatId,
                title = existingChat?.title?.ifBlank { displayUserText.take(48) } ?: displayUserText.take(48),
                updatedAt = System.currentTimeMillis()
            )
            Result.success(chatId to turnResult.copy(savedMessageId = savedId))
        } catch (e: Exception) {
            // What it wrote and did until then stays in the chat, with the way to undo it.
            withContext(kotlinx.coroutines.NonCancellable + Dispatchers.IO) {
                if ((soFar.text.isNotBlank() || soFar.tools.isNotEmpty()) && aiDao.getChat(chatId) != null) {
                    val id = aiDao.insertMessage(
                        AiMessageEntity(
                            chatId = chatId,
                            role = "assistant",
                            content = soFar.text.ifBlank { "Stopped before the answer was finished." },
                            reasoning = soFar.reasoning,
                            toolsJson = AiToolChip.encodeList(soFar.tools.map { if (it.status == "running") it.copy(status = "error", summary = "Stopped") else it }),
                            batchId = localBatch(),
                            createdAtMillis = now + 1 // right after its question, whatever was asked since
                        )
                    )
                    onPartialSaved(id)
                }
            }
            if (useHub && soFar.tools.isNotEmpty()) repoScope.launch { syncNow() }
            if (e is CancellationException) throw e
            Result.failure(e)
        }
    }

    // ---------------- Custom instructions for the assistant ----------------
    // The Hub's "ai_instructions" setting, with a copy on the phone for the local AI and for use without a Hub.

    /** False with a Hub older than 1.47, which refuses settings it doesn't know. */
    val hubKnowsAiInstructions: Flow<Boolean> = observePlanSettings().map { it.has(AI_INSTRUCTIONS) }

    suspend fun saveAiInstructions(text: String) {
        val clean = text.trim().take(AI_INSTRUCTIONS_MAX)
        themePreferences.saveAiInstructions(clean)
        if (hubKnowsAiInstructions.first()) savePlanSettings(JSONObject().put(AI_INSTRUCTIONS, clean))
    }

    /** After a sync: the Hub's text is the one in use, except that the first time the phone's own is added to it. */
    private suspend fun adoptHubAiInstructions(hubSettings: JSONObject, hub: String) {
        if (!hubSettings.has(AI_INSTRUCTIONS)) return
        val theirs = hubSettings.optString(AI_INSTRUCTIONS).trim()
        val joined = if (themePreferences.aiInstructionsHub() == hub) theirs
        else mergeAiInstructions(theirs, themePreferences.getAiConfigSnapshot().customSystemPrompt)
        themePreferences.saveAiInstructions(joined, hub)
        if (joined != theirs) savePlanSettings(JSONObject().put(AI_INSTRUCTIONS, joined))
    }

    // ---------------- Hub plan settings (PACE, check-ins, emergency numbers, shut-offs…) ----------------
    // The Hub's own settings keys, cached from the last bootstrap. Edits apply locally at once, are kept
    // in "settings_pending" until the Hub accepts them, and are re-applied over any Hub copy until then.

    fun observePlanSettings(): Flow<JSONObject> =
        snapshotDao.observeSnapshot("settings").map { snap ->
            runCatching { JSONObject(snap?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
        }

    internal suspend fun pendingPlanSettings(): JSONObject =
        runCatching { JSONObject(snapshotDao.getSnapshot("settings_pending")?.payloadJson ?: "{}") }.getOrDefault(JSONObject())

    internal suspend fun setPendingPlanSettings(o: JSONObject) = snapshotDao.upsert(CachedSnapshotEntity("settings_pending", o.toString(), System.currentTimeMillis()))

    suspend fun savePlanSettings(changes: JSONObject, sync: Boolean = true) = withContext(Dispatchers.IO) {
        database.withTransaction {
        val now = System.currentTimeMillis()
        val current = runCatching { JSONObject(snapshotDao.getSnapshot("settings")?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
        val pending = pendingPlanSettings()
        val keys = changes.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            current.put(k, changes.get(k))
            pending.put(k, changes.get(k))
        }
        snapshotDao.upsert(CachedSnapshotEntity("settings", current.toString(), now))
        snapshotDao.upsert(CachedSnapshotEntity("settings_pending", pending.toString(), now))
        }
        val cfg = themePreferences.getServerConfigSnapshot()
        if (sync && cfg.isConfigured && _isNetworkOnline.value) {
            repoScope.launch {
                runCatching { withHubSession(cfg) { pushPendingPlanSettings(it, saveCookie) } }
            }
        }
    }

    // ---------------- Where people are ----------------

    /** Everyone who shares their position on the Hub or over MeshCore, as last heard. */
    val people: Flow<List<PersonPosition>> by lazy {
        combine(snapshotDao.observeSnapshot(PEOPLE).map { PeoplePositions.parse(it?.payloadJson, it?.updatedAtMillis ?: 0L) }, messenger.positions) { hub, heard -> PeoplePositions.join(hub, heard) }
    }

    private val _peopleError = MutableStateFlow("")
    /** Why the positions could not be sent or read; empty when all is well. */
    val peopleError: StateFlow<String> = _peopleError.asStateFlow()

    /** One at a time: a position on its way must not reach the Hub after the request to forget it. */
    private val positionLock = Mutex()

    private suspend fun askPeople(path: String = "", method: String = "GET", body: JSONObject? = null): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cfg = themePreferences.getServerConfigSnapshot()
            if (!cfg.isConfigured || !_isNetworkOnline.value) throw ReadyApiException("Offline", isNetworkError = true)
            val asked = System.currentTimeMillis()
            val answer = withHubSession(cfg) { c ->
                apiClient.request(c, saveCookie, "/api/people$path", method, body = body?.toString()?.toRequestBody("application/json".toMediaType())) { it.body?.string().orEmpty() }
            }
            val now = System.currentTimeMillis()
            snapshotDao.upsert(CachedSnapshotEntity(PEOPLE, answer, now))
            // Not from an answer that is no list: it would mean that nobody shares any more.
            if (runCatching { JSONObject(answer).optJSONArray("people") }.getOrNull() != null) messenger.hubPeople(PeoplePositions.parse(answer, now), asked)
            _peopleError.value = ""
            Result.success(Unit)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            val api = e as? ReadyApiException
            _peopleError.value = when {
                api?.isNetworkError == true -> "Your Hub is out of reach. Positions are updated when it can be reached again."
                api?.statusCode == 404 -> "Update your Hub to version 1.62 or later to share positions."
                else -> e.message ?: "The Hub did not answer"
            }
            Result.failure(e)
        }
    }

    suspend fun refreshPeople(): Result<Unit> {
        forgetPosition()
        return askPeople()
    }

    /** Sends where this phone is, exactly as measured. Only while sharing is on. */
    suspend fun sendPosition(fix: PositionFix): Result<Unit> = positionLock.withLock {
        val s = themePreferences.getPositionSharing()
        if (!s.on) return@withLock Result.failure(IllegalStateException("Sharing is off"))
        lastFix = fix
        val route = themePreferences.getMessaging().positions
        val byHub = if (route == Route.MESH || route == Route.NEARBY || !themePreferences.getServerConfigSnapshot().isConfigured) null else hubPosition(s, fix)
        val byMesh = messenger.offerPosition(fix, byHub?.isSuccess == true)
        val byNear = withContext(Dispatchers.IO) { messenger.offerNearby(fix, byHub?.isSuccess == true) }
        val byHandheld = withContext(Dispatchers.IO) { messenger.offerHandheld(fix) }
        // The Hub is asked again soon after a failure, so that it decides when several are used.
        byHub ?: if (byMesh || byNear || byHandheld) Result.success(Unit) else Result.failure(java.io.IOException("The radio is not connected"))
    }

    /** Sends where this phone is over the radio at once, instead of when its turn comes. */
    suspend fun sendPositionNow(): Result<Unit> {
        val s = themePreferences.getPositionSharing()
        if (!s.on) return Result.failure(IllegalStateException("Sharing is off"))
        val at = lastFix?.takeIf { System.currentTimeMillis() - it.at < 10 * 60_000L } ?: return Result.failure(java.io.IOException("Your position is not known yet"))
        withContext(Dispatchers.IO) { messenger.offerNearby(at, byHub = false, now = true) }
        val byHandheld = withContext(Dispatchers.IO) { messenger.offerHandheld(at, now = true) }
        return if (messenger.offerPosition(at, byHub = false, now = true) || byHandheld) Result.success(Unit) else Result.failure(java.io.IOException("The radio is not connected"))
    }
    /** Once, by the handheld radio, because the user tapped for it; also while the position is not shared. */
    suspend fun sendPositionByHandheld(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val at = lastFix?.takeIf { System.currentTimeMillis() - it.at < 2 * 60_000L } ?: com.example.data.local.PhonePosition.current(appContext)?.takeIf { System.currentTimeMillis() - it.at < 10 * 60_000L }?.let { PositionFix(it.lat, it.lon, null, it.at) } ?: throw java.io.IOException("Your position is not known yet")
            messenger.sendHandheldOnce(at)
        }
    }
    @Volatile private var lastFix: PositionFix? = null

    private suspend fun hubPosition(s: com.example.data.local.PositionSharing, fix: PositionFix): Result<Unit> {
        fun JSONObject.opt(key: String, v: Double?) = apply { if (v != null && v.isFinite()) put(key, v) }
        return askPeople("/${s.deviceId}", "PUT", JSONObject().put("name", s.name).put("lat", fix.lat).put("lon", fix.lon)
            .put("age", (System.currentTimeMillis() - fix.at).coerceAtLeast(0) / 1000.0)
            .opt("acc", fix.acc).opt("alt", fix.alt).opt("speed", fix.speed).opt("heading", fix.heading))
    }

    suspend fun startPositionSharing(name: String) = themePreferences.startPositionSharing(name)

    suspend fun stopPositionSharing() {
        themePreferences.stopPositionSharing()
        tellPositionStopped()
        forgetPosition()
    }

    private suspend fun tellPositionStopped() {
        withContext(Dispatchers.IO) { messenger.stopPosition() }
        // Once more after a position that was being sent meanwhile.
        positionLock.withLock { withContext(Dispatchers.IO) { messenger.stopPosition() } }
    }

    /**
     * The one switch for the position, the radio, Bitchat and nearby phones. Off, nothing of them runs, but what was chosen stays, and [on] brings all of it back.
     * Goes on when the screen that asked is closed.
     */
    fun setFamilySharing(on: Boolean): Job = repoScope.launch {
        if (on) { themePreferences.resumeSharing(); messenger.kick(); return@launch }
        val shared = themePreferences.pauseSharing()
        com.example.notifications.PositionShareService.sync(appContext, onScreen = false)
        if (shared) {
            launch { forgetPosition() }
            // The radio and nearby phones stay a few seconds more, to tell the others.
            tellPositionStopped()
            messenger.stopTold()
        }
        themePreferences.finishPause()
        // Not left to the screen: it may be closed by now.
        com.example.notifications.MeshService.sync(appContext)
        com.example.notifications.NearbyService.sync(appContext)
        com.example.notifications.HandheldService.sync(appContext)
        com.example.notifications.BitchatService.sync(appContext)
    }

    /** Has the Hub forget this phone's position once sharing is off. Asked again by [followHub] until it is done. */
    private suspend fun forgetPosition() = positionLock.withLock {
        val s = themePreferences.getPositionSharing()
        if (!s.on && s.forget && askPeople("/${s.deviceId}", "DELETE").isSuccess) themePreferences.positionForgotten()
    }

    @Volatile private var hubAlertsAskedAt = 0L

    /** Asks the Hub for its alerts. [askService]: have the Hub ask the weather service again first. */
    suspend fun refreshHubAlerts(askService: Boolean = false): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val cfg = requireHub()
            Result.success(withHubSession(cfg) { fetchHubAlerts(it, askService) })
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Stays connected to the Hub and passes on its alerts whenever one starts or ends, until this phone has no Hub.
     * [onWake] and [onIdle] surround the moments that must not be cut short by a phone going to sleep.
     */
    suspend fun watchHubAlerts(
        onAlerts: suspend (HubAlerts) -> Unit, onWake: () -> Unit = {}, onIdle: () -> Unit = {}, retryMillis: Long = 5_000L
    ) {
        suspend fun look() {
            onWake()
            try {
                refreshHubAlerts().getOrThrow()
                onAlerts(hubAlerts.first())
            } finally {
                onIdle()
            }
        }
        var wait = retryMillis
        while (themePreferences.getServerConfigSnapshot().isConfigured) {
            val started = System.currentTimeMillis()
            var tooOld = false
            try {
                // Also when the stream says nothing, because a proxy holds it back.
                look()
                messenger.refresh()
                withHubSession(requireHub()) { cfg -> apiClient.listen(cfg, "/api/alerts/stream") { event, data -> if (event == "alerts") look() else if (event == "messages" && messenger.concerns(data)) { onWake(); try { messenger.refresh() } finally { onIdle() } } } }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                tooOld = (e as? ReadyApiException)?.statusCode == 404
            }
            wait = when {
                // A Hub from before the stream: ask every minute instead.
                tooOld -> 60_000L
                System.currentTimeMillis() - started > 60_000L -> retryMillis
                else -> (wait * 2).coerceAtMost(300_000L)
            }
            // Sooner when the network comes back, or when something else in the app reached the Hub.
            kotlinx.coroutines.withTimeoutOrNull(wait) {
                merge(_isNetworkOnline.drop(1).filter { it }.map { }, alertsOfHub.drop(1).filter { !tooOld }.map { }).first()
            }
        }
    }

    private suspend fun fetchHubAlerts(cfg: ServerConfig, askService: Boolean = false, dashboard: String? = null) {
        hubAlertsAskedAt = System.currentTimeMillis()
        // A Hub older than these alerts answers 404: it has none.
        suspend fun ifKnown(request: suspend () -> JSONObject): JSONObject? = try {
            request()
        } catch (e: ReadyApiException) {
            if (e.statusCode == 404) null else throw e
        }
        // Marked as read while the Hub was out of reach. A Hub older than 1.55 does not know of it: 404.
        for ((key, read) in themePreferences.unsentReads()) if (key.startsWith("official:")) ifKnown { sendAlertRead(cfg, key, read); JSONObject() }
        val official = ifKnown {
            if (askService) JSONObject(apiClient.postJson(cfg, saveCookie, "/api/official-alerts/refresh", JSONObject()))
            else JSONObject(apiClient.getText(cfg, saveCookie, "/api/official-alerts"))
        }
        val ha = ifKnown { JSONObject(apiClient.getText(cfg, saveCookie, "/api/ha")) }
        val dash = JSONObject(dashboard ?: apiClient.fetchDashboard(cfg, saveCookie))
        val packed = HubAlerts.pack(official ?: JSONObject(), dash, ha).toString()
        // First, so that one read elsewhere does not flash up here, or notify.
        official?.optJSONArray("read")?.let { keys ->
            val known = HubAlerts.parse(packed, System.currentTimeMillis())
            themePreferences.adoptHubReads(
                read = (0 until keys.length()).map { keys.optString(it) }.toSet(),
                known = (known.official.map { it.readKey } + known.sensors.map { it.readKey }).toSet()
            )
        }
        snapshotDao.upsert(CachedSnapshotEntity(HUB_ALERTS, packed, System.currentTimeMillis()))
        clearReadNotification()
        forgetEndedReadAlerts()
    }

    /** Chooses whose official alerts the Hub follows ("off", "us" or "ca"), and gets them if the Hub is within reach. */
    suspend fun setOfficialAlerts(source: String): Result<Unit> = withContext(Dispatchers.IO) {
        savePlanSettings(JSONObject().put("official_alerts", source))
        val hub = if (!themePreferences.getServerConfigSnapshot().isConfigured) Result.success(Unit)
        else runCatching { withHubSession(requireHub()) { pushPendingPlanSettings(it, saveCookie) } }
            .fold({ refreshHubAlerts(askService = source != "off") }, { Result.failure(it) })
        refreshPlaceAlerts()
        hub
    }

    private inner class HomeToWatch(val service: String, val lat: Double, val lon: Double) {
        val key = "$service|${placeKey(lat, lon)}"
    }

    private fun homeToWatch(plan: ReadyPlanSettings): HomeToWatch? {
        val service = plan.officialAlerts.takeIf { it in com.example.data.remote.OfficialAlertClient.LABELS } ?: return null
        return HomeToWatch(service, plan.homeLat ?: return null, plan.homeLon ?: return null)
    }

    @Volatile private var placesAskedAt = 0L
    private val placesMutex = Mutex()

    /**
     * Asks the weather services from the phone itself: about where it is, when it follows that, and about home when no Hub
     * has told lately. The position goes to those services only, rounded, never to the Hub. Returns whether one answered.
     */
    suspend fun refreshPlaceAlerts(): Boolean = withContext(Dispatchers.IO) {
        placesMutex.withLock {
            placesAskedAt = System.currentTimeMillis()
            val kept = runCatching { JSONObject(snapshotDao.getSnapshot(PLACE_ALERTS)?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
            val before = kept.toString()
            var answered = false

            /** What was known of where the phone was, for [PlaceAlerts.held]: what was read there is not news when it is known again. */
            fun JSONObject.hold(old: JSONObject?): JSONObject {
                val items = listOf("items", "held").flatMap { k -> old?.optJSONArray(k)?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }.orEmpty() }
                if (items.isEmpty()) return this
                return put("held", org.json.JSONArray(items.distinctBy { it.optString("id") })).put("heldAt", maxOf(old!!.optLong("at"), old.optLong("heldAt")))
            }

            /** Keeps the last alerts when the service does not answer: they may still be on. */
            fun ask(name: String, key: String, lat: Double, lon: Double, service: String?, near: Boolean, fixAt: Long = 0L) {
                val old = kept.optJSONObject(name)?.takeIf { near }
                val a = alertClient.alertsAt(lat, lon, service)
                val failed = a.error.isNotEmpty() && a.items.length() == 0
                if (!failed) answered = true
                kept.put(name, JSONObject().put("key", key).put("fixAt", fixAt).put("error", a.error)
                    .put("source", if (failed) old?.optString("source").orEmpty() else a.source)
                    .put("at", if (failed) old?.optLong("at") ?: 0L else System.currentTimeMillis())
                    .put("items", if (failed) old?.optJSONArray("items") ?: org.json.JSONArray() else a.items)
                    .apply { if (name == "here" && a.error.isNotEmpty()) hold(kept.optJSONObject(name)) })
            }

            val home = homeToWatch(ReadyPlanSettings.fromJson(observePlanSettings().first()))
            val hub = alertsOfHub.first()
            if (home == null) kept.remove("home")
            else if (System.currentTimeMillis() - minOf(hub.fetchedAt, hub.officialAt ?: 0L) > HUB_ALERTS_GOOD_MS) {
                ask("home", home.key, home.lat, home.lon, home.service, near = kept.optJSONObject("home")?.optString("key") == home.key)
            }

            if (!themePreferences.getReminderSettingsSnapshot().positionAlerts) kept.remove("here")
            else {
                val old = kept.optJSONObject("here")
                val was = old?.optString("key").orEmpty().split(",").mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 }
                // In the background Android may not tell: then the last place counts, for a day.
                val fix = locate(appContext) ?: was?.let { PhonePosition.Fix(it[0], it[1], old!!.optLong("fixAt")) }
                    ?.takeIf { System.currentTimeMillis() - it.at < 24 * 3_600_000L }
                if (fix == null) kept.put("here", JSONObject().put("error", "Your position is not known. Check that location is on and that Ready may use it.").hold(old))
                else ask(
                    "here", placeKey(fix.lat, fix.lon), fix.lat, fix.lon, null, fixAt = fix.at,
                    near = was != null && kotlin.math.abs(was[0] - fix.lat) < 0.2 && kotlin.math.abs(was[1] - fix.lon) < 0.2
                )
            }
            if (kept.toString() != before) snapshotDao.upsert(CachedSnapshotEntity(PLACE_ALERTS, kept.toString(), System.currentTimeMillis()))
            if (answered) forgetEndedReadAlerts()
            answered
        }
    }

    /** Turns the alerts of where the phone is on or off. Off also forgets where that was. */
    suspend fun setPositionAlerts(on: Boolean) {
        themePreferences.setPositionAlerts(on)
        refreshPlaceAlerts()
    }

    private fun placeKey(lat: Double, lon: Double) =
        "${com.example.data.remote.OfficialAlertClient.rounded(lat)},${com.example.data.remote.OfficialAlertClient.rounded(lon)}"

    /** Settings that point at records, such as the meeting points of the stay-or-go plan: gives them the id the Hub chose for one made on the phone. */
    private suspend fun remapPlanLinks(parent: String, oldId: Long, newId: Long) {
        if (parent !in RecordLinks.SETTINGS.values) return
        for (key in listOf("settings", "settings_pending")) {
            val j = runCatching { JSONObject(snapshotDao.getSnapshot(key)?.payloadJson ?: "{}") }.getOrDefault(JSONObject())
            if (RecordLinks.mapSettings(j) { p, id -> if (p == parent && id == oldId) newId else id }) snapshotDao.upsert(CachedSnapshotEntity(key, j.toString(), System.currentTimeMillis()))
        }
    }

    /** Whether the Hub has the change that went by the id [batch] on any phone. */
    private suspend fun arrived(cfg: ServerConfig, onNewCookie: suspend (String) -> Unit, batch: String): Boolean =
        try { JSONArray(apiClient.getText(cfg, onNewCookie, "/api/history/$batch")).length() > 0 } catch (e: ReadyApiException) { if (e.isNetworkError || e.statusCode == 401) throw e else false } catch (_: org.json.JSONException) { false }

    private suspend fun pushPendingPlanSettings(cfg: ServerConfig, onNewCookie: suspend (String) -> Unit) {
        val pending = pendingPlanSettings()
        // A meeting point, channel or contact the Hub does not have yet: sent once it does.
        RecordLinks.SETTINGS.keys.filter { k -> RecordLinks.ids(pending.opt(k)).any { it < 0L } }.forEach { pending.remove(it) }
        // Those that other phones have too go one by one, under the id they share: whoever comes later must not undo what the Hub's users changed since.
        for (k in pending.keys().asSequence().toList()) {
            val batch = standIn.settingBatch(k, pending.get(k)) ?: continue
            val v = pending.remove(k)
            if (!arrived(cfg, onNewCookie, batch)) apiClient.updateSettings(cfg, onNewCookie, JSONObject().put(k, v).toString(), batch)
            standIn.delivered(batch, "settings", 0)
            pendingPlanSettings().let { now -> if (now.opt(k)?.toString() == v?.toString()) { now.remove(k); setPendingPlanSettings(now) } }
        }
        if (pending.length() == 0) return
        try {
            apiClient.updateSettings(cfg, onNewCookie, pending.toString())
        } catch (e: ReadyApiException) {
            // A Hub older than 1.49 refuses everything because of the stay-or-go settings: they wait for its update.
            val had = ReadyGoPlan.KEYS.filter { pending.has(it) }
            if (e.statusCode != 400 || had.isEmpty()) throw e
            had.forEach { pending.remove(it) }
            if (pending.length() == 0) return
            apiClient.updateSettings(cfg, onNewCookie, pending.toString())
        }
        // Only clear what was sent; anything edited meanwhile stays queued.
        database.withTransaction {
            val after = pendingPlanSettings()
            pending.keys().forEach { k -> if (after.has(k) && after.get(k).toString() == pending.get(k).toString()) after.remove(k) }
            setPendingPlanSettings(after)
        }
    }

    // ---------------- Household Settings Sync & Backup / Import ----------------

    suspend fun saveHouseholdSettingsOfflineFirst(settings: HouseholdSettings) = withContext(Dispatchers.IO) {
        val before = forHub(themePreferences.getHouseholdSettingsSnapshot())
        themePreferences.saveHouseholdSettings(settings)
        if (!themePreferences.getServerConfigSnapshot().isConfigured) return@withContext
        // Only what changed: someone else may have changed the rest on the Hub. Kept until the Hub has it.
        val changes = Versions.diff(before, forHub(settings))
        if (changes.length() > 0) savePlanSettings(changes)
    }

    /** Those of the household's settings that the Hub has. It refuses all of them when it sees one it does not know, or a climate it does not know. */
    private fun forHub(settings: HouseholdSettings) = JSONObject()
        .put("household_name", settings.householdName.trim().ifBlank { "My Household" })
        .put("location", settings.location.trim())
        .put("climate", settings.climate.trim().lowercase().takeIf { it in setOf("temperate", "hot", "cold", "arid", "tropical") } ?: "temperate")
        .put("target_days", settings.targetDays.coerceIn(1, 365))
        .put("cash_target", settings.cashTarget.coerceAtLeast(0.0))
        .put("currency", settings.currency.trim().uppercase().ifBlank { "USD" })
        .put("units", if (settings.isImperial) "imperial" else "metric")

    /**
     * Exports all offline Ready collections and household/customize preferences as a portable JSON backup.
     * Deliberately excludes server passcodes, session cookies, and AI API keys.
     */
    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val settings = themePreferences.getHouseholdSettingsSnapshot()
        val customize = themePreferences.getCustomizeSettingsSnapshot()
        val dataObj = JSONObject()
        ReadyCollections.ALL_SYNCED.forEach { col ->
            val rows = recordDao.getAllForCollection(col).filter { !it.isDeleted }
            val arr = JSONArray()
            rows.forEach { rec ->
                val obj = runCatching { JSONObject(rec.payloadJson) }.getOrNull() ?: return@forEach
                obj.put("id", rec.recordId)
                arr.put(obj)
            }
            dataObj.put(col, arr)
        }
        val settingsObj = householdJson(settings).apply {
            put("theme_mode", customize.themeMode.name)
            put("accent", customize.accent.name)
            put("compact_mode", customize.compactMode)
            put("show_assistant", customize.showAssistant)
            put("hidden_modules", JSONArray(customize.hiddenModules.toList()))
        }
        JSONObject().apply {
            put("app", "Ready")
            put("exported_at", ReadyDateUtil.nowIsoUtc())
            put("settings", settingsObj)
            put("data", dataObj)
        }.toString(2)
    }

    internal fun householdJson(settings: HouseholdSettings) = JSONObject()
        .put("household_name", settings.householdName).put("location", settings.location).put("climate", settings.climate).put("target_days", settings.targetDays)
        .put("water_per_person_l", settings.waterPerPersonL).put("kcal_per_person", settings.kcalPerPerson).put("cash_target", settings.cashTarget)
        .put("currency", settings.currency).put("units", settings.units).put("expiry_warn_days", settings.expiryWarnDays)

    /** The household's figures, from a backup or another phone; what is not in [settingsObj] stays. */
    internal suspend fun adoptHousehold(settingsObj: JSONObject) {
        val cur = themePreferences.getHouseholdSettingsSnapshot()
        themePreferences.saveHouseholdSettings(
            HouseholdSettings(
                householdName = settingsObj.optString("household_name", cur.householdName).ifBlank { cur.householdName },
                location = settingsObj.optString("location", cur.location),
                climate = settingsObj.optString("climate", cur.climate).ifBlank { cur.climate },
                targetDays = settingsObj.optInt("target_days", cur.targetDays).coerceIn(1, 365),
                waterPerPersonL = settingsObj.optDouble("water_per_person_l", cur.waterPerPersonL).let { if (it.isNaN()) cur.waterPerPersonL else it }.coerceIn(1.0, 20.0),
                kcalPerPerson = settingsObj.optInt("kcal_per_person", cur.kcalPerPerson).coerceIn(800, 5000),
                cashTarget = settingsObj.optDouble("cash_target", cur.cashTarget).let { if (it.isNaN()) cur.cashTarget else it }.coerceAtLeast(0.0),
                currency = settingsObj.optString("currency", cur.currency).ifBlank { cur.currency },
                units = settingsObj.optString("units", cur.units).ifBlank { cur.units },
                expiryWarnDays = settingsObj.optInt("expiry_warn_days", cur.expiryWarnDays).coerceIn(7, 365)
            )
        )
    }

    suspend fun importBackupJson(rawJson: String): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val root = JSONObject(rawJson.trim())
            val dataObj = root.optJSONObject("data") ?: root
            val settingsObj = root.optJSONObject("settings")
            val now = System.currentTimeMillis()
            var importedCount = 0

            if (settingsObj != null) adoptHousehold(settingsObj)

            val allowed = ReadyCollections.ALL_SYNCED.toSet()
            val keys = dataObj.keys()
            while (keys.hasNext()) {
                val col = keys.next()
                if (col !in allowed) continue
                val arr = dataObj.optJSONArray(col) ?: continue
                val toUpsert = mutableListOf<ReadyRecordEntity>()
                for (i in 0 until arr.length()) {
                    val row = arr.optJSONObject(i) ?: continue
                    val id = row.optLong("id", -(now + importedCount + 1))
                    toUpsert.add(
                        ReadyRecordEntity(
                            collection = col,
                            recordId = id,
                            payloadJson = row.toString(),
                            updatedAtMillis = now,
                            isDirty = false,
                            isDeleted = false
                        )
                    )
                    importedCount++
                }
                if (toUpsert.isNotEmpty()) {
                    recordDao.upsertAll(toUpsert)
                }
            }
            Result.success(importedCount)
        } catch (e: Exception) {
            Result.failure(IllegalArgumentException("Invalid Ready backup JSON: ${e.message}"))
        }
    }

    suspend fun restoreStarterData() = withContext(Dispatchers.IO) {
        recordDao.upsertAll(ReadySeedData.starterRecords())
    }

    suspend fun clearAllLocalRecords() = withContext(Dispatchers.IO) {
        recordDao.deleteAll()
        mutationDao.clearAll()
        conflictDao.clearAll()
        snapshotDao.clearAll()
        photos.deleteAll()
    }

    // ---------------- Hub files: manuals, receipts & warranties ----------------

    internal fun hubFilesDir(): java.io.File =
        java.io.File(appContext.filesDir, "hub_files").apply { if (!exists()) mkdirs() }

    /** Photos of supplies and household members. */
    val photos: HubPhotos by lazy { HubPhotos(hubFilesDir(), database) }

    private fun photoHub(cfg: ServerConfig, onNewCookie: suspend (String) -> Unit) = object : HubPhotos.Hub {
        override suspend fun upload(jpeg: ByteArray): Long =
            withHubSession(cfg) { apiClient.uploadFile(it, onNewCookie, "/api/photos", jpeg, "image/jpeg", "photo.jpg") }.optLong("id")
        override suspend fun download(id: Long, dest: java.io.File) {
            withHubSession(cfg) { apiClient.downloadFile(it, onNewCookie, "/api/photos/$id", dest) }
        }
    }

    /** What phones share while the Hub is away. */
    internal val standIn: StandIn by lazy { StandIn(appContext, database, this) { themePreferences.getMessaging().name } }

    /** The phone that stands in for the Hub: this one, or another. */
    val standInPhones: StandInPhones by lazy { StandInPhones(appContext, repoScope, this, standIn, themePreferences, { messenger.nearby }, standInHelper) }

    /** What the manuals, receipts and warranties saved on this phone say, for the search. */
    val manualTexts: ManualTexts by lazy { ManualTexts(appContext, repoScope, hubFilesDir()) }

    /** Where a Hub file is kept for offline use (one copy per Hub file id). */
    fun hubFileCache(kind: String, fileId: Long, ext: String): java.io.File =
        java.io.File(hubFilesDir(), "${kind}_${fileId}.${ext.trimStart('.').ifBlank { "bin" }}")

    fun cachedHubFile(kind: String, fileId: Long?): java.io.File? {
        if (fileId == null) return null
        return hubFilesDir().listFiles()?.firstOrNull { it.name.startsWith("${kind}_${fileId}.") && !it.name.endsWith(".part") }
    }

    private suspend fun requireHub(): ServerConfig {
        val cfg = themePreferences.getServerConfigSnapshot()
        if (!cfg.isConfigured) throw IllegalStateException("Connect to your Ready Hub first (Settings → Server).")
        if (!_isNetworkOnline.value) throw IllegalStateException("You're offline. Files already saved on this device still open.")
        return cfg
    }

    private val haRenewLock = Mutex()
    @Volatile private var haRenewFailedAt = 0L

    /**
     * Runs a Hub request. Behind Home Assistant the saved session expires after a while without use and Home Assistant
     * then answers 401: get a new session and try once more. Requests refused together share one new session.
     */
    private suspend fun <T> withHubSession(cfg: ServerConfig, request: suspend (ServerConfig) -> T): T = try {
        request(cfg)
    } catch (e: ReadyApiException) {
        if (cfg.authMode != ServerAuthMode.HOME_ASSISTANT || (e.statusCode != 401 && e.statusCode != 403)) throw e
        // The Hub itself answered (a wrong vault password, say): the session is fine, and the Hub counts wrong tries.
        if (e.errorCode?.startsWith("VAULT_") == true) throw e
        val fresh = haRenewLock.withLock {
            val now = themePreferences.getServerConfigSnapshot()
            when {
                now.haIngressSession != cfg.haIngressSession -> now
                // Sign-in is refused or unreachable: don't ask again for every map tile on screen.
                System.currentTimeMillis() - haRenewFailedAt < 15_000L -> now
                else -> ensureFreshServerConfig(forceRefreshHa = true).also {
                    if (it.haIngressSession == cfg.haIngressSession) haRenewFailedAt = System.currentTimeMillis()
                }
            }
        }
        if (fresh.haIngressSession == cfg.haIngressSession) throw e
        request(fresh)
    }

    private val hubAccess = object : HubVault.Hub {
        override suspend fun reachable() = networkNow() && themePreferences.getServerConfigSnapshot().isConfigured
        override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = withHubSession(requireHub(), request)
        override suspend fun saveCookie(cookie: String) = themePreferences.saveSessionCookie(cookie)
    }

    /** The Hub's document vault: files opened with the vault password, and the copies kept on this phone. */
    val vault: HubVault by lazy { HubVault(appContext, repoScope, apiClient, hubAccess) }

    /** Messages with the family, by the Hub and by a MeshCore radio, and positions over the radio. */
    val messenger: Messenger by lazy {
        Messenger(
            appContext, repoScope, apiClient, hubAccess,
            object : Messenger.Choices {
                override val settings get() = themePreferences.messaging
                override suspend fun get() = themePreferences.getMessaging()
                override suspend fun hasHub() = themePreferences.getServerConfigSnapshot().isConfigured
                override suspend fun setRadio(address: String, name: String) = themePreferences.setRadio(address, name)
            },
            link = { a -> com.example.mesh.linkTo(appContext, a) },
            onNew = { chat, title, m -> com.example.notifications.MessageNotifier.show(appContext, chat, title, m, messenger) },
            onRead = { chat -> com.example.notifications.MessageNotifier.clear(appContext, chat) },
            handheldLink = { a -> com.example.packet.KissRadio.link(appContext, a) }
        ).also { m ->
            repoScope.launch { _isNetworkOnline.drop(1).filter { it }.collect { m.kick() } }
            repoScope.launch { nearSources }
        }
    }

    private val nearSourcesNow = lazy {
        NearSources(
            repoScope, messenger.nearby, { messenger.nearDevice }, themePreferences.messaging.map { it.sharesFiles }.distinctUntilChanged(), { standIn.key()?.unhex() },
            NearShelf({ library }, localMapStore, nearHere)
        ).also { near ->
            library.near = near
            library.isMetered = ::isMetered
            appUpdater.near = near
            // Someone came who may have a newer version of the app.
            repoScope.launch { near.around.map { a -> a.map { it.dev }.toSet() }.distinctUntilChanged().collectLatest { devs ->
                if (devs.isEmpty()) return@collectLatest
                delay(3_000)
                if (themePreferences.updateChecks.first() && appUpdater.lookNearby()) com.example.notifications.AppUpdateWorker.tell(appContext, appUpdater)
            } }
            // Someone came who may have what is waited for.
            repoScope.launch { near.around.collect { a -> if (a.isNotEmpty() && library.items.value.any { it.downloading }) library.start() } }
        }
    }
    /** Nearby phones as a source of maps and documents. */
    val nearSources: NearSources by nearSourcesNow
    /** Without starting what it needs: null until the messages are in use. */
    private fun nearIfAny(): NearSources? = if (nearSourcesNow.isInitialized()) nearSourcesNow.value.takeIf { it.around.value.isNotEmpty() } else null

    private val nearHere = object : NearShelf.Here {
        override fun isOnline() = networkNow()
        override fun isMetered() = this@FieldsteadRepository.isMetered()
        override fun manual(fileId: Long) = cachedHubFile("manual", fileId)
        override suspend fun isOfManual(id: Long, fileId: Long) =
            recordDao.getByKey(ReadyCollections.MANUALS, id)?.takeIf { !it.isDeleted }?.let { runCatching { JSONObject(it.payloadJson).optLong("file_id") }.getOrNull() } == fileId
        override fun mapPdf(map: Long) = savedMapPdf(map)
        override suspend fun apps() = appUpdater.offers()
        override suspend fun hub(path: String) = hubPieces(path)
        override fun tileFile(source: String, z: Int, x: Int, y: Int) = mapTileFile(source, z, x, y)
        override suspend fun getTile(source: String, z: Int, x: Int, y: Int) = savedTile(source, z, x, y, near = false)
    }

    private suspend fun hubPieces(path: String): Pieces = HubPieces.open(path.substringBefore('?').substringAfterLast('/'), path) { p, range, use ->
        withHubSession(requireHub()) { cfg -> apiClient.request(cfg, saveCookie, p, headers = mapOf("Range" to range, "Accept-Encoding" to "identity"), use = use) }
    }

    private suspend fun downloadHubFile(path: String, dest: java.io.File): String = requireHub().let { cfg -> withHubSession(cfg) { apiClient.downloadFile(it, saveCookie, path, dest) } }

    /**
     * A file of the Hub: from the Hub, from phones nearby that have it or can reach the Hub, or from all of them at once. [key] is its name in [NearSources].
     * Returns what the Hub said it is, empty when it did not come from there alone.
     */
    private suspend fun getHubFile(key: String, path: String, dest: java.io.File): String {
        suspend fun fromHub() = downloadHubFile(path, dest)
        val near = nearIfAny() ?: return fromHub()
        val part = java.io.File(dest.path + ".near.part")
        suspend fun fromPhones(hub: Boolean): Boolean = try {
            near.fetch(listOf(key), part, own = if (hub) ({ hubPieces(path) }) else null).also { if (it && !part.renameTo(dest)) { part.copyTo(dest, overwrite = true) } }
        } finally { part.delete() }
        if (!_isNetworkOnline.value) return if (fromPhones(false)) "" else fromHub()
        // A small one is here before the others have answered.
        val large = try { hubPieces(path).size > 3L * 1024 * 1024 } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
        if (large && try { fromPhones(true) } catch (_: java.io.IOException) { false }) return ""
        return try { fromHub() } catch (e: CancellationException) { throw e } catch (e: Exception) { if (fromPhones(false)) "" else throw e }
    }

    /** Books, guides and Kiwix archives: on this phone, and the way to the Hub's. */
    val library: PhoneLibrary by lazy {
        PhoneLibrary(appContext, repoScope, apiClient, hubAccess, schedule = { online -> com.example.notifications.LibraryWorker.enqueue(appContext, online) })
    }

    private val saveCookie: suspend (String) -> Unit = { c -> themePreferences.saveSessionCookie(c) }

    /** Stores a row the Hub returned (after an upload) so it shows at once, before the next sync. */
    private suspend fun storeHubRow(collection: String, row: JSONObject?) {
        if (row == null) return
        val id = row.optLong("id", -1L)
        if (id <= 0L) return
        recordDao.upsert(ReadyRecordEntity(collection, id, row.toString(), basePayloadJson = row.toString()))
    }

    private fun extFor(mime: String, fallbackName: String): String = when {
        mime.contains("pdf") -> "pdf"
        mime.contains("jpeg") || mime.contains("jpg") -> "jpg"
        mime.contains("png") -> "png"
        mime.contains("webp") -> "webp"
        mime.contains("gif") -> "gif"
        mime.contains("heic") -> "heic"
        mime.contains("html") -> "html"
        mime.contains("message/rfc822") -> "eml"
        mime.contains("text") -> "txt"
        else -> fallbackName.substringAfterLast('.', "bin").lowercase().take(5)
    }

    private val hubFileLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /** One download at a time per file, so opening a file that "save all" is fetching waits for it. */
    private suspend fun <T> withHubFileLock(kind: String, fileId: Long, block: suspend () -> T): T =
        hubFileLocks.getOrPut("$kind$fileId") { Mutex() }.withLock { block() }

    /** The Hub files on this phone, as "manual_12" or "doc_7" (kind and file id). */
    fun savedHubFiles(): Set<String> =
        hubFilesDir().list().orEmpty().filter { !it.endsWith(".part") }.map { it.substringBefore('.') }.toSet()

    data class HubFilesProgress(val done: Int, val total: Int, val name: String)
    data class HubFilesResult(val saved: Int, val failed: Int)

    /**
     * Saves every manual and receipt that is not on this phone yet. A file the Hub can't give is skipped and counted;
     * a lost connection stops, keeping what was saved, so running it again carries on from there.
     */
    suspend fun saveAllHubFiles(sizes: Map<Long, Long>, onProgress: (HubFilesProgress) -> Unit): Result<HubFilesResult> = withContext(Dispatchers.IO) {
        try {
            if (nearIfAny() == null) requireHub()
            val have = savedHubFiles()
            suspend fun rows(collection: String) = recordDao.getAllForCollection(collection).filter { !it.isDeleted }
            val todo = rows(ReadyCollections.MANUALS).map(com.example.data.model.ReadyManual::fromRecord)
                .mapNotNull { m -> m.fileId?.let { id -> Triple("manual_$id", m.name to id, suspend { openManualFile(m) }) } } +
                // Receipts are personal: only the Hub gives them.
                (if (_isNetworkOnline.value) rows(ReadyCollections.EQUIPMENT_DOCS) else emptyList()).map(com.example.data.model.ReadyEquipmentDoc::fromRecord)
                    .mapNotNull { d -> d.fileId?.let { id -> Triple("doc_$id", d.name to id, suspend { openEquipmentDocFile(d) }) } }
            val missing = todo.filter { it.first !in have }.distinctBy { it.first }
            var failed = 0
            try { missing.forEachIndexed { i, (_, file, save) ->
                currentCoroutineContext().ensureActive()
                onProgress(HubFilesProgress(i, missing.size, file.first))
                if ((sizes[file.second] ?: 0L) + SPACE_TO_LEAVE > hubFilesDir().usableSpace) {
                    throw IllegalStateException("Not enough free space on this phone for ${file.first}. Saved $i of ${missing.size} files.")
                }
                save().onFailure { e ->
                    if (e is CancellationException) throw e
                    val hubSaidNo = e is ReadyApiException && e.statusCode >= 400 && e.statusCode != 401 && e.statusCode != 403
                    // Without a connection, phones nearby may have the next one.
                    if (!hubSaidNo && (_isNetworkOnline.value || nearIfAny() == null)) throw e
                    failed++
                }
            } } finally { manualTexts.start() }
            Result.success(HubFilesResult(missing.size - failed, failed))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Returns the manual's PDF, downloading it from the Hub the first time. */
    suspend fun openManualFile(manual: com.example.data.model.ReadyManual): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            val fileId = manual.fileId ?: throw IllegalStateException("This manual has no PDF yet.")
            withHubFileLock("manual", fileId) {
                cachedHubFile("manual", fileId)?.let { return@withHubFileLock it }
                val dest = hubFileCache("manual", fileId, "pdf")
                getHubFile("manual:${manual.id}:$fileId", "/api/manuals/${manual.id}/file", dest)
                dest.also { manualTexts.start() }
            }
        }
    }

    suspend fun uploadManual(bytes: ByteArray, fileName: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            val res = withHubSession(cfg) { apiClient.uploadFile(it, saveCookie, "/api/manuals", bytes, "application/pdf", fileName) }
            val row = res.optJSONObject("manual")
            storeHubRow(ReadyCollections.MANUALS, row)
            row?.optLong("file_id", -1L)?.takeIf { it > 0 }?.let { fid ->
                hubFileCache("manual", fid, "pdf").writeBytes(bytes)
                manualTexts.start()
            }
            if (res.optBoolean("duplicate", false)) "This PDF is already in your manuals" else "Manual uploaded — the Hub is reading it"
        }
    }

    /** A page of a manual ([manualId]), or of a receipt or warranty ([docId]). [page] is 0 when what was found is in the record, not in its file. */
    data class ManualHit(val manualId: Long, val manualName: String, val page: Int, val snippet: String, val docId: Long? = null)

    /** [problem]: why the Hub's part is missing. [hubDocs]: the Hub looked in the receipts and warranties too, which it does since 1.50. */
    data class ManualSearch(val hits: List<ManualHit>, val problem: String? = null, val hubDocs: Boolean = false)

    /**
     * Searches the manuals, receipts and warranties saved on this phone, then adds what the Hub finds in those that are
     * only there. The first answer needs no connection. [manualId] keeps to one manual.
     */
    fun searchManuals(query: String, manualId: Long? = null): kotlinx.coroutines.flow.Flow<ManualSearch> = kotlinx.coroutines.flow.flow {
        suspend fun rows(collection: String) = recordDao.getAllForCollection(collection).filter { !it.isDeleted }
        val manuals = rows(ReadyCollections.MANUALS).map(com.example.data.model.ReadyManual::fromRecord).filter { manualId == null || it.id == manualId }
        val docs = if (manualId != null) emptyList() else rows(ReadyCollections.EQUIPMENT_DOCS).map(com.example.data.model.ReadyEquipmentDoc::fromRecord)
        val words = com.example.data.local.LibraryPages.words(query)
        if (words.isEmpty()) { emit(ManualSearch(emptyList())); return@flow }

        val good = ArrayList<ManualHit>()
        val loose = ArrayList<ManualHit>()
        for (d in docs) {
            // What was typed or read from a photo: a receipt is often a picture, with its text in the record.
            val text = listOf(d.name, d.kind, d.store, d.orderNumber, d.serialNumber, d.warrantyProvider, d.coverage, d.claimContact, d.details, d.notes).filter { it.isNotBlank() }.joinToString("\n")
            if (words.all { com.example.data.local.LibraryPages.stem(it) in text.lowercase() }) good.add(ManualHit(d.manualId ?: 0, d.name, 0, com.example.data.local.LibraryPages.excerpt(text, query), d.id))
        }
        val byFile = manuals.filter { it.fileId != null }.groupBy { "manual_${it.fileId}" }
        val docsByFile = docs.filter { it.fileId != null }.groupBy { "doc_${it.fileId}" }
        val only = if (manualId != null) manuals.firstOrNull()?.fileId?.let { "manual_$it" } else null
        if (manualId == null || only != null) for (h in manualTexts.search(query, only)) {
            val part = com.example.data.local.LibraryPages.excerpt(h.body, query)
            val to = if (h.loose) loose else good
            byFile[h.name]?.forEach { m -> to.add(ManualHit(m.id, m.name, h.page, part)) }
            docsByFile[h.name]?.forEach { d -> to.removeAll { it.docId == d.id && it.page == 0 }; to.add(ManualHit(d.manualId ?: 0, d.name, h.page, part, d.id)) }
        }
        emit(ManualSearch(good + loose))

        // Only the Hub knows what is in the files that are not here, or that this phone could not read.
        val elsewhere = manuals.filter { it.fileId != null && !manualTexts.searchable("manual_${it.fileId}") }.map { it.id }.toSet()
        val docsElsewhere = docs.filter { it.fileId != null && !manualTexts.searchable("doc_${it.fileId}") }.associateBy { it.id }
        if (elsewhere.isEmpty() && docsElsewhere.isEmpty() || !themePreferences.getServerConfigSnapshot().isConfigured || !_isNetworkOnline.value) return@flow
        var hubDocs = false
        val hub = try {
            val q = java.net.URLEncoder.encode(query, "UTF-8")
            val answer = withHubSession(requireHub()) { apiClient.getText(it, saveCookie, "/api/manuals/search?docs=1&q=$q&limit=40" + (manualId?.let { "&manual_id=$it" } ?: "")) }
            // A Hub before 1.50 answers with a list, of manuals only.
            hubDocs = answer.trimStart().startsWith("{")
            val arr = if (hubDocs) JSONObject(answer).getJSONArray("hits") else JSONArray(answer)
            val known = good.mapNotNull { h -> h.docId.takeIf { h.page == 0 } }.toSet()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { o ->
                val page = o.optInt("page", 1)
                if (o.has("doc_id")) docsElsewhere[o.optLong("doc_id")]?.takeIf { page > 0 || it.id !in known }?.let { ManualHit(it.manualId ?: 0, it.name, page, o.optString("snippet"), it.id) }
                else ManualHit(o.optLong("manual_id"), o.optString("manual"), page, o.optString("snippet")).takeIf { it.manualId in elsewhere }
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            emit(ManualSearch(good + loose, e.message ?: "The Hub could not be searched"))
            return@flow
        }
        // A receipt whose file has it is shown once, at the page.
        val inFiles = hub.mapNotNull { h -> h.docId.takeIf { h.page > 0 } }.toSet()
        emit(ManualSearch((good + hub).filter { it.page > 0 || it.docId !in inFiles } + loose, hubDocs = hubDocs))
    }.flowOn(Dispatchers.IO)

    data class HubFileInfo(val status: String, val size: Long)

    /** Hub reading status ("ready", "indexing", "no_text"…) and size of each manual's or receipt's file, keyed by file id. */
    suspend fun manualFileStatus(): Result<Map<Long, HubFileInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            val obj = JSONObject(withHubSession(cfg) { apiClient.getText(it, saveCookie, "/api/manuals/files") })
            val out = mutableMapOf<Long, HubFileInfo>()
            obj.keys().forEach { k ->
                val info = obj.optJSONObject(k) ?: return@forEach
                val status = if (info.optBoolean("missing")) "missing" else info.optString("status")
                k.toLongOrNull()?.let { out[it] = HubFileInfo(status, info.optLong("size", 0L)) }
            }
            out
        }
    }

    suspend fun reindexManual(manualId: Long): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            withHubSession(cfg) { apiClient.postJson(it, saveCookie, "/api/manuals/$manualId/reindex", JSONObject()) }
            Unit
        }
    }

    /** Returns the receipt / warranty file, downloading it the first time. */
    suspend fun openEquipmentDocFile(doc: com.example.data.model.ReadyEquipmentDoc): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            val fileId = doc.fileId ?: throw IllegalStateException("No file attached.")
            withHubFileLock("doc", fileId) {
                cachedHubFile("doc", fileId)?.let { return@withHubFileLock it }
                val tmp = hubFileCache("doc", fileId, "bin")
                val mime = downloadHubFile("/api/manuals/docs/${doc.id}/file?download=1", tmp) // personal: never from or for phones nearby
                // ?download=1 hides the real type; sniff it from the first bytes.
                val head = tmp.inputStream().use { ins -> ByteArray(12).also { ins.read(it) } }
                val ext = when {
                    head.size >= 4 && head[0] == '%'.code.toByte() && head[1] == 'P'.code.toByte() -> "pdf"
                    head[0] == 0xFF.toByte() && head[1] == 0xD8.toByte() -> "jpg"
                    head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte() -> "png"
                    head[0] == 'R'.code.toByte() && head[8] == 'W'.code.toByte() -> "webp"
                    head[0] == 'G'.code.toByte() && head[1] == 'I'.code.toByte() -> "gif"
                    else -> extFor(mime, "file.txt").let { if (it == "bin") "txt" else it }
                }
                val dest = hubFileCache("doc", fileId, ext)
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                dest.also { manualTexts.start() }
            }
        }
    }

    /** Uploads a receipt / warranty file; with [docId] it replaces that record's file, else it creates a record. */
    suspend fun uploadEquipmentDocFile(
        bytes: ByteArray,
        fileName: String,
        mimeType: String,
        docId: Long? = null,
        itemCollection: String? = null,
        itemId: Long? = null,
        manualId: Long? = null,
        kind: String? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            val params = buildList {
                docId?.let { add("doc_id=$it") }
                if (docId == null) {
                    itemCollection?.let { add("item_collection=$it") }
                    itemId?.let { add("item_id=$it") }
                    manualId?.let { add("manual_id=$it") }
                    (kind ?: if (fileName.contains("warrant", true)) "Warranty" else "Receipt")
                        .let { add("kind=" + java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20")) }
                }
            }.joinToString("&")
            val res = withHubSession(cfg) { apiClient.uploadFile(it, saveCookie, "/api/manuals/docs?$params", bytes, mimeType, fileName) }
            val row = res.optJSONObject("doc")
            storeHubRow(ReadyCollections.EQUIPMENT_DOCS, row)
            row?.optLong("file_id", -1L)?.takeIf { it > 0 }?.let { fid ->
                hubFilesDir().listFiles()?.filter { it.name.startsWith("doc_${fid}.") }?.forEach { it.delete() }
                hubFileCache("doc", fid, extFor(mimeType, fileName)).writeBytes(bytes)
                manualTexts.start()
            }
            Unit
        }
    }

    // ---------------- Custom templates ----------------

    /** Saves a list as a template of the household's own (custom_templates, type list). */
    suspend fun saveListAsTemplate(listId: Long): Long? = withContext(Dispatchers.IO) {
        val list = recordDao.getByKey(ReadyCollections.LISTS, listId)?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() } ?: return@withContext null
        val items = recordDao.getAllForCollection(ReadyCollections.LIST_ITEMS)
            .filter { !it.isDeleted }
            .mapNotNull { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
            .filter { it.optLong("list_id", Long.MIN_VALUE) == listId }
            .sortedBy { it.optDouble("sort", 0.0) }
        val arr = org.json.JSONArray()
        items.forEach { it0 ->
            arr.put(JSONObject().apply {
                put("name", it0.optString("name"))
                put("qty", it0.optDouble("qty", 1.0).takeIf { q -> !q.isNaN() } ?: 1.0)
                if (!it0.isNull("unit") && it0.optString("unit").isNotBlank()) put("unit", it0.optString("unit"))
                if (!it0.isNull("category") && it0.optString("category").isNotBlank()) put("category", it0.optString("category"))
                it0.optString("priority", "normal").takeIf { p -> p.isNotBlank() && p != "normal" }?.let { p -> put("priority", p) }
                if (!it0.isNull("notes") && it0.optString("notes").isNotBlank()) put("notes", it0.optString("notes"))
            })
        }
        val kind = list.optString("kind", "kit").let { if (it in listOf("kit", "checklist", "packing", "other")) it else "other" }
        createRecordOfflineFirst(
            ReadyCollections.CUSTOM_TEMPLATES,
            JSONObject()
                .put("type", "list")
                .put("name", list.optString("name", "Template"))
                .put("icon", list.optString("icon", "📋").ifBlank { "📋" })
                .put("description", if (list.isNull("description")) "" else list.optString("description"))
                .put("hidden", false)
                .put("data", JSONObject().put("kind", kind).put("items", arr))
        )
    }

    /** Saves a scenario and its steps as a template of the household's own (type scenario). */
    suspend fun saveScenarioAsTemplate(scenarioId: Long): Long? = withContext(Dispatchers.IO) {
        val sc = recordDao.getByKey(ReadyCollections.SCENARIOS, scenarioId)?.let { runCatching { JSONObject(it.payloadJson) }.getOrNull() } ?: return@withContext null
        val steps = JSONObject()
        listOf("prepare", "trigger", "during", "after").forEach { steps.put(it, org.json.JSONArray()) }
        recordDao.getAllForCollection(ReadyCollections.SCENARIO_STEPS)
            .filter { !it.isDeleted }
            .mapNotNull { runCatching { JSONObject(it.payloadJson) }.getOrNull() }
            .filter { it.optLong("scenario_id", Long.MIN_VALUE) == scenarioId }
            .sortedBy { it.optDouble("sort", 0.0) }
            .forEach { st ->
                val ph = st.optString("phase", "prepare").let { if (it in listOf("prepare", "trigger", "during", "after")) it else "prepare" }
                steps.getJSONArray(ph).put(JSONObject().put("text", st.optString("text")).put("priority", st.optString("priority", "normal")))
            }
        val data = JSONObject()
        listOf("category", "likelihood", "impact", "duration_days", "water_days", "strategy", "triggers").forEach { k ->
            if (sc.has(k) && !sc.isNull(k)) data.put(k, sc.get(k))
        }
        data.put("steps", steps)
        createRecordOfflineFirst(
            ReadyCollections.CUSTOM_TEMPLATES,
            JSONObject()
                .put("type", "scenario")
                .put("name", sc.optString("name", "Template"))
                .put("icon", sc.optString("icon", "⚠️").ifBlank { "⚠️" })
                .put("description", if (sc.isNull("description")) "" else sc.optString("description"))
                .put("hidden", false)
                .put("data", data)
        )
    }

    /** Hides or shows a template: built-in ones get (or reuse) a hiding row, own ones toggle `hidden`. */
    suspend fun setTemplateHidden(entry: com.example.data.local.TemplateEntry, hidden: Boolean) = withContext(Dispatchers.IO) {
        val cid = entry.customId
        if (cid != null) {
            patchRecordOfflineFirst(ReadyCollections.CUSTOM_TEMPLATES, cid, JSONObject().put("hidden", hidden))
        } else if (entry.builtin) {
            createRecordOfflineFirst(
                ReadyCollections.CUSTOM_TEMPLATES,
                JSONObject().put("type", entry.type).put("base_key", entry.key).put("name", entry.name)
                    .put("icon", entry.icon).put("hidden", hidden)
            )
        }
    }

    // ---------------- household choices & defaults ----------------

    /** Edits a choice group on the Hub (add/set/rename/remove/reorder/reset), then syncs so records and settings follow. */
    suspend fun editChoices(group: String, op: JSONObject): Result<JSONObject> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            val answer = withHubSession(cfg) { apiClient.postJson(it, saveCookie, "/api/choices/$group", op) }
            val res = runCatching { JSONObject(answer) }.getOrDefault(JSONObject())
            syncNow()
            res
        }
    }

    // ---------------- offline maps ----------------

    data class HubMap(
        val id: Long,
        val name: String,
        val kind: String,
        val format: String,
        val minZoom: Int,
        val maxZoom: Int,
        val bounds: DoubleArray?,
        val centerLat: Double?,
        val centerLon: Double?,
        val centerZoom: Int?,
        val attribution: String?,
        /** True for an MBTiles file kept on the phone rather than on the Hub. */
        val local: Boolean = false,
        /** A GeoPDF's georeference, when the Hub found one. */
        val georef: com.example.data.local.GeoRef? = null,
        /** The last zoom it has tiles for. A vector map is still drawn a few zooms past it, up to [maxZoom]. */
        val tileZoom: Int = maxZoom,
        /** True for a map in the library of this phone. */
        val library: Boolean = false,
        /** The Hub's library item this map is, when it is one. */
        val libraryId: Long? = null,
        /** What is in it (`Print.key`), for a map that only phones nearby have. */
        val near: String? = null,
        /** Of a map in the library of this phone that came from a phone nearby: what it was called there. */
        val was: String? = null
    ) {
        /** The tile source key the map screen and tile cache use. */
        val sourceKey: String get() = if (near != null) NEAR_MAP + near else if (library) "lib$id" else if (local) "local$id" else "hub$id"
        /** Its number among the Hub's maps, for one copied from the Hub's library to this phone. */
        val hubMapId: Long? get() = if (library) libraryId?.let { HUB_LIBRARY_MAPS + it } else null
        val isVector: Boolean get() = format == "pbf" || format == "mvt"
        val isRaster: Boolean get() = format in setOf("png", "jpg", "jpeg", "webp")
        val isPdf: Boolean get() = kind == "pdf" || format == "pdf"
    }

    internal fun parseHubMaps(raw: String?): List<HubMap> = runCatching {
        val arr = org.json.JSONArray(raw ?: "[]")
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val b = o.optJSONArray("bounds")?.takeIf { it.length() == 4 }?.let { a -> DoubleArray(4) { a.optDouble(it) } }
            val c = o.optJSONArray("center")
            val format = o.optString("format", "").lowercase()
            val last = o.optInt("maxzoom", 18)
            HubMap(
                id = o.optLong("id"),
                name = o.optString("name", "Map"),
                kind = o.optString("kind", ""),
                format = format,
                minZoom = o.optInt("minzoom", 0),
                maxZoom = shownZoom(format, last),
                tileZoom = last,
                libraryId = o.optLong("library_id").takeIf { it > 0 },
                bounds = b,
                centerLat = c?.optDouble(1)?.takeIf { !it.isNaN() },
                centerLon = c?.optDouble(0)?.takeIf { !it.isNaN() },
                centerZoom = c?.takeIf { it.length() > 2 }?.optInt(2),
                attribution = o.optString("attribution").takeIf { it.isNotBlank() && it != "null" },
                georef = com.example.data.local.GeoRef.parse(o.optJSONObject("georef"))
            ).also(::noteVector)
        }
    }.getOrDefault(emptyList())

    // ---- Vector maps: their tiles are drawn as pictures here, so the map screen treats them like any other ----

    private fun shownZoom(format: String, last: Int) = if (format == "pbf" || format == "mvt") last + com.example.data.local.VectorTilePainter.PAST else last
    /** The last zoom with tiles, of each vector map by its source key. */
    private val vectorZooms = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private fun noteVector(m: HubMap) { if (m.isVector) vectorZooms[m.sourceKey] = m.tileZoom }
    private val painter by lazy { com.example.data.local.VectorTilePainter() }
    private val painting = kotlinx.coroutines.sync.Semaphore(4)

    private val localMapStore by lazy { com.example.data.local.LocalMapStore(appContext) }
    val phoneTransfer by lazy { PhoneTransfer(appContext, database, themePreferences, localMapStore, library, messenger.store) }
    internal val shareContents by lazy { ShareContents(appContext, database, themePreferences, this, localMapStore) }
    /** Giving the app and anything in it to phones nearby, and getting it from them. */
    val nearbyShare by lazy { NearbyShare(appContext, repoScope, shareContents, themePreferences, messenger.nearby.wifiBusy) }

    /** New versions of the app itself. */
    val appUpdater by lazy { AppUpdater(appContext, repoScope) }

    /** Reads a file made by [PhoneTransfer], then gets the plan from the Hub if one is connected. */
    suspend fun importPhoneData(from: android.net.Uri, password: String, onProgress: (String, Float) -> Unit): PhoneTransferResult {
        ensureSeeded()
        val result = phoneTransfer.import(from, password, onProgress)
        refreshLocalMaps()
        triggerAutoSyncIfOnline()
        return result
    }

    private val _localMaps = MutableStateFlow<List<HubMap>>(emptyList())

    /** Maps on this phone, MBTiles files and maps of the library; they need no Hub and no internet. */
    val localMaps: StateFlow<List<HubMap>> by lazy {
        fun all(files: List<HubMap>, items: List<com.example.data.model.LibraryItem>) = files + items.mapNotNull { it.asMap() }
        kotlinx.coroutines.flow.combine(_localMaps, library.items, ::all).distinctUntilChanged()
            .stateIn(repoScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, all(_localMaps.value, library.items.value))
    }

    private fun com.example.data.model.LibraryItem.asMap(): HubMap? = map?.takeIf { isReady }?.let { m ->
        val b = m.bounds
        HubMap(
            id = id, name = title, kind = "zim", format = m.format, minZoom = m.minZoom, maxZoom = shownZoom(m.format, m.maxZoom), tileZoom = m.maxZoom, bounds = b.toDoubleArray(),
            centerLat = (b[1] + b[3]) / 2, centerLon = (b[0] + b[2]) / 2, centerZoom = null, attribution = m.attribution.ifEmpty { if (kind == "zim") "© OpenStreetMap contributors" else null }, local = true, library = true, libraryId = hubId, was = near.ifEmpty { null }?.let { NEAR_MAP + it }
        ).also(::noteVector)
    }

    /** Maps that phones nearby have and this one does not. Their tiles come one by one, as they are looked at. */
    val nearMaps: StateFlow<List<HubMap>> by lazy {
        nearSources.items.map { all -> all.mapNotNull { it.asMap() } }.stateIn(repoScope, kotlinx.coroutines.flow.SharingStarted.WhileSubscribed(5_000), emptyList())
    }

    private fun NearItem.asMap(): HubMap? = about.map?.let { m ->
        val b = m.bounds
        HubMap(
            id = print.hashCode().toLong(), name = about.title, kind = about.kind, format = m.format, minZoom = m.minZoom, maxZoom = shownZoom(m.format, m.maxZoom), tileZoom = m.maxZoom, bounds = b.toDoubleArray(),
            centerLat = (b[1] + b[3]) / 2, centerLon = (b[0] + b[2]) / 2, centerZoom = null, attribution = m.attribution.ifEmpty { if (about.kind == "zim") "© OpenStreetMap contributors" else null }, local = true, near = print
        ).also(::noteVector)
    }

    private fun com.example.data.local.LocalMap.asMap() = HubMap(
        id = id, name = name, kind = "mbtiles", format = format, minZoom = minZoom, maxZoom = shownZoom(format, maxZoom), tileZoom = maxZoom, bounds = bounds,
        centerLat = centerLat, centerLon = centerLon, centerZoom = centerZoom, attribution = attribution, local = true
    ).also(::noteVector)

    suspend fun refreshLocalMaps() = withContext(Dispatchers.IO) {
        _localMaps.value = localMapStore.list().map { it.asMap() }
    }

    suspend fun importLocalMap(uri: android.net.Uri, displayName: String?): Result<HubMap> = withContext(Dispatchers.IO) {
        runCatching { localMapStore.import(uri, displayName).asMap() }.also { refreshLocalMaps() }
    }

    suspend fun deleteLocalMap(id: Long) = withContext(Dispatchers.IO) {
        localMapStore.delete(id)
        refreshLocalMaps()
    }

    /** Maps on the Hub, cached so the list still shows offline. Those of its library that are also on this phone are left out. */
    val hubMaps: Flow<List<HubMap>> by lazy {
        kotlinx.coroutines.flow.combine(snapshotDao.observeSnapshot("hub_maps").map { parseHubMaps(it?.payloadJson) }, localMaps) { theirs, mine ->
            val copies = mine.mapNotNull { it.hubMapId }.toSet()
            theirs.filter { it.id !in copies }
        }
    }

    suspend fun refreshHubMaps(): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireHub()
            val raw = withHubSession(cfg) { apiClient.getText(it, saveCookie, "/api/maps") }
            parseHubMaps(raw) // validate before caching
            snapshotDao.upsert(CachedSnapshotEntity("hub_maps", raw, System.currentTimeMillis()))
        }
    }

    /** An address search match. */
    data class GeoHit(val name: String, val lat: Double, val lon: Double)

    private val geocodeLock = kotlinx.coroutines.sync.Mutex()
    private var lastNominatimAt = 0L

    /**
     * Up to 5 places matching an address, best first: through the Hub when one is connected (it asks
     * OpenStreetMap's Nominatim), else straight from Nominatim. Needs internet.
     */
    suspend fun geocode(query: String): Result<List<GeoHit>> = withContext(Dispatchers.IO) {
        runCatching {
            val q = query.replace(Regex("\\s+"), " ").trim().take(300)
            require(q.isNotEmpty()) { "Type an address to look up" }
            if (!_isNetworkOnline.value) throw IllegalStateException("Address search needs internet. Enter coordinates, or long-press the map, instead.")
            val cfg = themePreferences.getServerConfigSnapshot()
            val fromHub = if (cfg.isConfigured) runCatching {
                withHubSession(cfg) { apiClient.postJson(it, saveCookie, "/api/geocode", JSONObject().put("q", q)) }
            }.getOrNull()?.takeIf { it.trimStart().startsWith("[") } else null
            val raw = fromHub ?: geocodeLock.withLock {
                // Nominatim allows one request a second.
                val wait = 1100 - (System.currentTimeMillis() - lastNominatimAt)
                if (wait > 0) kotlinx.coroutines.delay(wait)
                lastNominatimAt = System.currentTimeMillis()
                apiClient.nominatimSearch(q, java.util.Locale.getDefault().toLanguageTag())
            } ?: throw IllegalStateException("The address search is not reachable right now. Enter coordinates, or long-press the map, instead.")
            parseGeoHits(raw, q)
        }
    }

    // ---- The Hub's copy of the online maps: what browsers saved ----

    private val hubTileLists = java.util.concurrent.ConcurrentHashMap<String, HubTiles>()
    private val _hubTiles = MutableStateFlow<Map<String, HubTiles.Status>>(emptyMap())
    /** What the Hub has of each online map, by its key. Known while the Hub is within reach. */
    val hubTiles: StateFlow<Map<String, HubTiles.Status>> = _hubTiles.asStateFlow()
    private val hubTilesLock = kotlinx.coroutines.sync.Mutex()
    /** After the Hub did not answer, how long the online maps go without asking it: each tile would wait for it. */
    private val HUB_TILES_PAUSE_MS = 60_000L
    @Volatile private var hubTilesPausedUntil = 0L

    private fun mapTileDir(source: String) = mapTileFile(source, 0, 0, 0).parentFile!!.parentFile!!.parentFile!!
    private fun countHubTiles() {
        _hubTiles.value = hubTileLists.mapValues { (key, t) -> HubTiles.Status(t.count, t.bytes, t.missingIn(mapTileDir(key)).size) }
    }

    /** Asks the Hub which tiles of the online maps it has. Versions before 1.71 have none. */
    suspend fun refreshHubTiles(): Unit = withContext(Dispatchers.IO) {
        hubTilesLock.withLock {
            val cfg = themePreferences.getServerConfigSnapshot()
            if (!cfg.isConfigured) hubTileLists.clear()
            else runCatching {
                val maps = org.json.JSONArray(withHubSession(cfg) { apiClient.getText(it, saveCookie, "/api/tiles") })
                hubTilesPausedUntil = 0
                for (i in 0 until maps.length()) {
                    val m = maps.getJSONObject(i)
                    val online = OnlineMaps.byHubKey(m.getString("id")) ?: continue
                    val rev = m.getLong("rev")
                    if (m.getInt("count") == 0) hubTileLists.remove(online.key)
                    else if (hubTileLists[online.key]?.rev != rev) {
                        val list = withHubSession(cfg) { apiClient.getBytes(it, saveCookie, "/api/tiles/${online.hubKey}/index") }
                        hubTileLists[online.key] = HubTiles(rev, m.getLong("bytes"), list)
                    }
                }
            }.onFailure { hubTileLists.clear() }
            countHubTiles()
        }
    }

    /** True when the Hub has this tile of an online map, so that it does not come from the map's service. */
    fun hubHasTile(source: String, z: Int, x: Int, y: Int): Boolean =
        System.currentTimeMillis() >= hubTilesPausedUntil && hubTileLists[source]?.savedAt(z, x, y) != null

    /** The Hub's copy of a tile, saved on the phone with its age. Empty when the map has no picture there, null when the Hub can't give it. */
    private suspend fun tileFromHub(map: OnlineMap, z: Int, x: Int, y: Int, to: java.io.File): ByteArray? {
        if (!hubHasTile(map.key, z, x, y)) return null
        val at = hubTileLists[map.key]?.savedAt(z, x, y) ?: return null
        val cfg = themePreferences.getServerConfigSnapshot()
        if (!cfg.isConfigured) return null
        return try {
            withHubSession(cfg) { apiClient.getBytes(it, saveCookie, "/api/tiles/${map.hubKey}/$z/$x/$y") }.also { HubTiles.save(to, it, at) }
        } catch (e: ReadyApiException) {
            if (e.statusCode != 404) hubTilesPausedUntil = System.currentTimeMillis() + HUB_TILES_PAUSE_MS
            null
        }
    }

    private val _nearTiles = MutableStateFlow<Map<String, TileList.Status>>(emptyMap())
    /** What phones nearby have saved of each online map, by its key, and this phone has not. */
    val nearTiles: StateFlow<Map<String, TileList.Status>> = _nearTiles.asStateFlow()

    /** What phones nearby have of an online map that is not here, and how large a tile is there. */
    private suspend fun missingFromPhones(near: NearSources, source: String): Pair<List<Tile>, Long> {
        val lists = near.lists(source)
        val count = lists.sumOf { it.tiles.size.toLong() }
        val missing = lists.flatMap { it.tiles }.distinct().filter { (z, x, y) -> !mapTileFile(source, z, x, y).exists() }
        return missing to (if (count == 0L) 0 else lists.sumOf { it.bytes } / count)
    }

    /** Asks the phones around what they have saved of the online maps. */
    suspend fun refreshNearTiles(): Unit = withContext(Dispatchers.IO) {
        val near = nearIfAny()
        _nearTiles.value = if (near == null) emptyMap() else OnlineMaps.ALL.mapNotNull { m ->
            val (missing, each) = missingFromPhones(near, m.key)
            val only = missing.count { (z, x, y) -> hubTileLists[m.key]?.savedAt(z, x, y) == null }
            if (missing.isEmpty()) null else m.key to TileList.Status(missing.size, missing.size * each, only, only * each)
        }.toMap()
    }

    /** [near]: how many of the [saved] tiles phones nearby gave. */
    data class CopiedTiles(val saved: Int, val near: Int)

    /**
     * Copies what the Hub and phones nearby have saved of an online map and this phone has not, from all of them at once. Nothing is asked of the map's service, by
     * the other phones neither. Fails when something is still missing because one of them went away; what came stays.
     */
    suspend fun copySavedTiles(source: String, onProgress: (done: Int, total: Int) -> Unit): CopiedTiles = withContext(Dispatchers.IO) {
        refreshHubTiles()
        val near = nearIfAny()
        val list = hubTileLists[source]
        if (list == null && near == null) throw IllegalStateException("The Hub and the phones nearby are out of reach, or have nothing saved of this map")
        fun isMissing(t: Tile) = !mapTileFile(source, t.first, t.second, t.third).exists()
        val onHub = list?.missingIn(mapTileDir(source)).orEmpty()
        val onPhones = near?.let { missingFromPhones(it, source).first }.orEmpty()
        val wanted = (onHub + onPhones).distinct()
        val fromPhones = java.util.concurrent.atomic.AtomicInteger()
        val fromHub = java.util.concurrent.atomic.AtomicInteger()
        fun tell() = onProgress(minOf(fromPhones.get() + fromHub.get(), wanted.size), wanted.size)
        try {
            val problem = kotlinx.coroutines.coroutineScope {
                if (near != null && onPhones.isNotEmpty()) launch {
                    for (part in onPhones.chunked(NEAR_TILES_AT_ONCE)) near.tiles(source, part.filter(::isMissing), far = false, many = true) { t, n ->
                        if (isMissing(t)) { HubTiles.save(mapTileFile(source, t.first, t.second, t.third), n.bytes, n.savedAt); fromPhones.incrementAndGet(); tell() }
                    }
                }
                // The Hub begins at the other end, so that they meet.
                try {
                    for (part in onHub.asReversed().chunked(HUB_TILES_AT_ONCE)) {
                        val need = part.filter(::isMissing)
                        if (need.isEmpty()) continue
                        fromHub.addAndGet(getHubTiles(source, need) { })
                        tell()
                    }
                    null
                } catch (e: CancellationException) { throw e } catch (e: Exception) { e }
            }
            val left = wanted.count(::isMissing)
            if (left > 0 && problem != null) throw problem
            if (left > 0 && onPhones.any(::isMissing)) throw IllegalStateException("A phone nearby went out of reach")
            CopiedTiles(wanted.size - left, minOf(fromPhones.get(), wanted.size - left))
        } finally {
            countHubTiles()
            repoScope.launch { refreshNearTiles() }
        }
    }
    private val NEAR_TILES_AT_ONCE = 3_000

    /** Gets tiles from the Hub, many in one request. Those it no longer has are skipped. */
    private suspend fun getHubTiles(source: String, wanted: List<Triple<Int, Int, Int>>, onProgress: (Int) -> Unit): Int {
        val map = OnlineMaps.byKey(source) ?: return 0
        var from = 0
        var saved = 0
        while (from < wanted.size) {
            val ask = wanted.subList(from, minOf(from + HUB_TILES_AT_ONCE, wanted.size))
            val body = JSONObject().put("tiles", org.json.JSONArray(ask.map { (z, x, y) -> org.json.JSONArray(listOf(z, x, y)) }))
            val bytes = withHubSession(requireHub()) { apiClient.postForBytes(it, saveCookie, "/api/tiles/${map.hubKey}/get", body) }
            val asked = ask.toSet()
            var last: Triple<Int, Int, Int>? = null
            HubTiles.unpack(bytes.inputStream(), mapTileDir(source)) { z, x, y, _ -> Triple(z, x, y).let { if (it in asked) { last = it; saved++ } } }
            // They come in the order asked, until the answer is full: what is after the last one is asked for again.
            from += last?.let { ask.indexOf(it) + 1 } ?: ask.size
            onProgress(from)
        }
        return saved
    }
    private val HUB_TILES_AT_ONCE = 300

    /** Tiles of online maps older than this are re-checked with their service when viewed online. */
    private val DELETED_SCANS_MS = 30L * 24 * 60 * 60 * 1000
    private val ONLINE_TILE_REFRESH_MS = 30L * 24 * 60 * 60 * 1000

    private fun mapTileFile(source: String, z: Int, x: Int, y: Int): java.io.File =
        // "osm-v2": earlier builds could save OpenStreetMap's "Access blocked" tiles under "osm"; never read them.
        // Of a map that another phone has, only for a while: the map itself can be saved.
        if (source.startsWith(NEAR_MAP)) java.io.File(appContext.cacheDir, "near_tiles/${source.removePrefix(NEAR_MAP)}/$z/$x/$y.tile")
        else java.io.File(appContext.filesDir, "map_tiles/${if (source == "osm") "osm-v2" else source}/$z/$x/$y.tile")

    /** Drops OpenStreetMap tiles saved by earlier builds, which may be "Access blocked" pictures. */
    private val staleOsmTilesCleared = java.util.concurrent.atomic.AtomicBoolean(false)
    private fun clearStaleOsmTiles() {
        if (staleOsmTilesCleared.compareAndSet(false, true)) {
            java.io.File(appContext.filesDir, "map_tiles/osm").deleteRecursively()
        }
    }

    /**
     * One map tile: from the phone's cache, else from the Hub ("hub<id>"), or for an online map (its key in [OnlineMaps])
     * from the Hub's copy or the map's service, when online, saved for offline use. Null when there is no tile (outside the map, or offline and not cached).
     * Always a picture: tiles of vector maps are drawn. "roads:<source>" draws only the roads of a vector map, for the route planner.
     */
    suspend fun mapTile(source: String, z: Int, x: Int, y: Int, fetch: Boolean = true): ByteArray? = withContext(Dispatchers.IO) {
        val roads = source.startsWith(ROADS)
        val key = source.removePrefix(ROADS)
        if (key.startsWith("hub") && vectorZooms.isEmpty()) parseHubMaps(snapshotDao.getSnapshot("hub_maps")?.payloadJson) // asked before the list was read
        val last = vectorZooms[key] ?: return@withContext savedTile(key, z, x, y, fetch)
        val up = (z - last).coerceAtLeast(0)
        val bytes = savedTile(key, z - up, x shr up, y shr up, fetch) ?: return@withContext null
        val part = (1 shl up) - 1
        painting.withPermit { painter.paint("$key/${z - up}/${x shr up}/${y shr up}", bytes, z, up, x and part, y and part, roads) }
    }

    /** A tile as the map has it, not drawn. [onRefused] is called when the service of an online map refuses it. */
    private suspend fun savedTile(source: String, z: Int, x: Int, y: Int, fetch: Boolean = true, near: Boolean = true, onRefused: () -> Unit = {}): ByteArray? = withContext(Dispatchers.IO) {
        // A map file on the phone: read the tile straight from it, no cache needed.
        if (source.startsWith("lib")) {
            return@withContext source.removePrefix("lib").toLongOrNull()?.let { runCatching { library.tile(it, z, x, y) }.getOrNull() }?.takeIf { it.isNotEmpty() }
        }
        if (source.startsWith("local")) {
            return@withContext source.removePrefix("local").toLongOrNull()?.let { localMapStore.tile(it, z, x, y) }?.takeIf { it.isNotEmpty() }
        }
        clearStaleOsmTiles()
        val online = OnlineMaps.byKey(source)
        val f = mapTileFile(source, z, x, y)
        if (f.exists()) {
            // Saved tiles show at once; old ones of online maps are re-checked in the background when online.
            if (fetch && online != null && _isNetworkOnline.value &&
                System.currentTimeMillis() - f.lastModified() > ONLINE_TILE_REFRESH_MS
            ) refreshOnlineTile(online, z, x, y, f)
            return@withContext f.readBytes().takeIf { it.isNotEmpty() }
        }
        if (!fetch) return@withContext null
        val phones = if (near) nearIfAny() else null
        val ownWay = _isNetworkOnline.value && !source.startsWith(NEAR_MAP)
        // Not ended when another way is faster: it is saved all the same.
        val own = if (!ownWay) null else (if (phones == null) this else repoScope).async(Dispatchers.IO) { tileFromAfar(source, online, z, x, y, f, onRefused) }
        if (phones == null) return@withContext own?.await()?.takeIf { it.isNotEmpty() }
        val first = own?.let { o -> kotlinx.coroutines.withTimeoutOrNull(NEAR_AFTER_MS) { o.await() } }
        if (first != null) return@withContext first.takeIf { it.isNotEmpty() }
        // The Hub or the internet is slow, or not there: also from phones nearby. Whoever is first.
        val theirs = async {
            // Their own way there is only of use when this phone has none.
            phones.tile(nearName(source), z, x, y, far = own == null || own.isCompleted)?.also { t -> runCatching { if (!f.exists()) HubTiles.save(f, t.bytes, t.savedAt) } }?.bytes
        }
        val bytes = if (own == null || own.isCompleted) theirs.await() else {
            val quick = kotlinx.coroutines.selects.select { own.onAwait { it }; theirs.onAwait { it } }
            quick ?: if (own.isCompleted) theirs.await() else own.await()
        }
        theirs.cancel()
        bytes?.takeIf { it.isNotEmpty() }
    }

    /** What phones call a map among themselves. */
    private fun nearName(source: String) = if (source.startsWith(NEAR_MAP)) "p:" + source.removePrefix(NEAR_MAP) else source
    /** How long the Hub or the internet has for a tile before phones nearby are asked too. */
    private val NEAR_AFTER_MS = 400L

    /** A tile from the Hub or the map's service, saved. Empty when the map has no picture there, null when it can't be had. */
    private suspend fun tileFromAfar(source: String, online: OnlineMap?, z: Int, x: Int, y: Int, f: java.io.File, onRefused: () -> Unit): ByteArray? {
        val bytes: ByteArray? = runCatching {
            if (online != null) tileFromHub(online, z, x, y, f)?.let { return it } ?: downloadOnlineTile(online, z, x, y, onRefused)
            else {
                val cfg = themePreferences.getServerConfigSnapshot()
                if (!cfg.isConfigured) null
                else withHubSession(cfg) { apiClient.getBytes(it, saveCookie, "/api/maps/${source.removePrefix("hub")}/tiles/$z/$x/$y") }
            }
        }.getOrNull()
        if (bytes != null) {
            // In one go: half a tile, when the phone is full, would stay as a hole in the map. An empty file remembers "no tile here".
            val part = java.io.File(f.path + "." + UUID.randomUUID() + ".part")
            runCatching {
                f.parentFile?.mkdirs()
                part.writeBytes(bytes)
                if (!part.renameTo(f)) part.delete()
            }.onFailure { part.delete() }
        }
        return bytes
    }

    /**
     * One tile from an online map's service, with the names drawn on it when they come separately. Empty when the map
     * has no picture there at that zoom, null when it could not be downloaded (all of it: never without its names).
     */
    private fun downloadOnlineTile(map: OnlineMap, z: Int, x: Int, y: Int, onRefused: () -> Unit = {}): ByteArray? {
        val tile = apiClient.getPublicTile(map.tileUrl(z, x, y), onRefused) ?: return null
        if (tile.isEmpty()) return tile.takeIf { map.hasGaps }
        val labels = map.labelsUrl(z, x, y)?.let { apiClient.getPublicTile(it, onRefused) ?: return null }
        return if (labels == null || labels.isEmpty()) tile else overlayTile(tile, labels)
    }

    private val tileRefreshing = java.util.Collections.synchronizedSet(HashSet<String>())
    private val tileRefreshLimit = kotlinx.coroutines.sync.Semaphore(2)

    /**
     * Re-checks one saved tile of an online map with its service and replaces it if the map changed there. The saved
     * copy stays (and keeps showing) if the check fails; a tile that did not change is not asked about again
     * for another refresh period, and one that could not be checked is tried again a day later.
     */
    private fun refreshOnlineTile(map: OnlineMap, z: Int, x: Int, y: Int, f: java.io.File) {
        val key = "${map.key}/$z/$x/$y"
        if (!tileRefreshing.add(key)) return
        repoScope.launch {
            try {
                tileRefreshLimit.withPermit {
                    // The Hub's copy, when it is newer and not old itself.
                    val hubAt = hubTileLists[map.key]?.savedAt(z, x, y) ?: 0L
                    if (hubAt > f.lastModified() && System.currentTimeMillis() - hubAt < ONLINE_TILE_REFRESH_MS && tileFromHub(map, z, x, y, f) != null) return@withPermit
                    // "Has it changed since" can only be asked about one file we do have; the others are downloaded again.
                    val (ok, bytes) = if (map.labelsUrl(z, x, y) == null && f.length() > 0) apiClient.refreshPublicTile(map.tileUrl(z, x, y), f.lastModified())
                        else downloadOnlineTile(map, z, x, y).let { new -> (new != null) to new?.takeIf { it.isNotEmpty() } }
                    if (ok && bytes != null) {
                        val tmp = java.io.File(f.parentFile, f.name + ".part")
                        tmp.writeBytes(bytes)
                        if (!tmp.renameTo(f)) { tmp.copyTo(f, overwrite = true); tmp.delete() }
                    } else if (ok) {
                        f.setLastModified(System.currentTimeMillis()) // unchanged: good for another period
                    } else {
                        // Could not check (blocked, error): try again in a day.
                        f.setLastModified(System.currentTimeMillis() - ONLINE_TILE_REFRESH_MS + 24L * 60 * 60 * 1000)
                    }
                }
            } finally {
                tileRefreshing.remove(key)
            }
        }
    }

    /** [saved]: how many tiles are on the phone. [refused]: stopped early, because the map service kept refusing. [near]: how many phones nearby gave. */
    data class SavedTiles(val saved: Int, val refused: Boolean, val near: Int = 0)

    /**
     * Saves tiles for offline use, [SAVE_DOWNLOADS] at a time. Stops when the map service refuses [OnlineMaps.REFUSALS_LIMIT] in a row.
     * [onProgress] gets how many were handled, whether or not they could be had. What the Hub has of an online map comes from there first;
     * no more than [OnlineMaps.AREA_TILE_LIMIT] come from the map's service.
     */
    suspend fun saveMapTiles(source: String, tiles: List<Triple<Int, Int, Int>>, onProgress: (Int) -> Unit): SavedTiles {
        val near = nearIfAny() ?: return saveMapTilesAlone(source, tiles, onProgress)
        val last = vectorZooms[source]
        // Of a vector map, one tile is drawn at several zooms.
        val real = if (last == null) tiles else tiles.map { (z, x, y) -> (z - last).coerceAtLeast(0).let { up -> Triple(z - up, x shr up, y shr up) } }.distinct()
        val online = _isNetworkOnline.value
        val had = java.util.concurrent.atomic.AtomicInteger()
        val gave = java.util.concurrent.atomic.AtomicInteger()
        fun tell() = onProgress((had.incrementAndGet() * (tiles.size.toLong()) / real.size).toInt())
        suspend fun fromPhones(which: List<Triple<Int, Int, Int>>, far: Boolean, most: Int) = withContext(Dispatchers.IO) {
            near.tiles(nearName(source), which, far, many = true, most = most) { (z, x, y), t ->
                val f = mapTileFile(source, z, x, y)
                if (!f.exists()) { HubTiles.save(f, t.bytes, t.savedAt); gave.incrementAndGet(); tell() }
            }
        }
        suspend fun missing() = withContext(Dispatchers.IO) { real.filter { (z, x, y) -> !mapTileFile(source, z, x, y).exists() } }
        val result = kotlinx.coroutines.coroutineScope {
            if (!online) {
                // Those that come through another phone's internet count like one's own.
                fromPhones(real, true, OnlineMaps.AREA_TILE_LIMIT)
                return@coroutineScope SavedTiles(0, false)
            }
            // Phones give what they have while the Hub and the map's service give the rest, from the other end of the list.
            val phones = launch { fromPhones(real, false, 0) }
            val r = saveMapTilesAlone(source, missing().asReversed()) { onProgress(maxOf(it, had.get())) }
            phones.join()
            if (!r.refused && missing().isNotEmpty()) fromPhones(missing(), true, OnlineMaps.AREA_TILE_LIMIT)
            r
        }
        withContext(Dispatchers.IO) { countHubTiles() }
        onProgress(tiles.size)
        return result.copy(saved = withContext(Dispatchers.IO) { tiles.count { (z, x, y) -> isMapTileCached(source, z, x, y) } }, near = gave.get())
    }

    /** From the Hub and the map's service. Those that came in between by another way are not asked for. */
    private suspend fun saveMapTilesAlone(source: String, tiles: List<Triple<Int, Int, Int>>, onProgress: (Int) -> Unit): SavedTiles {
        val onHub = tiles.filter { (z, x, y) -> hubHasTile(source, z, x, y) }
        if (onHub.isEmpty()) return saveTilesOneByOne(source, tiles, onProgress)
        withContext(Dispatchers.IO) {
            try { getHubTiles(source, onHub, onProgress) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { hubTilesPausedUntil = System.currentTimeMillis() + HUB_TILES_PAUSE_MS }
        }
        val rest = withContext(Dispatchers.IO) { tiles.filter { (z, x, y) -> !isMapTileCached(source, z, x, y) } }
        val had = tiles.size - rest.size
        val r = saveTilesOneByOne(source, rest.take(OnlineMaps.AREA_TILE_LIMIT)) { onProgress(had + it) }
        withContext(Dispatchers.IO) { countHubTiles() }
        return r.copy(saved = had + r.saved)
    }

    private suspend fun saveTilesOneByOne(source: String, tiles: List<Triple<Int, Int, Int>>, onProgress: (Int) -> Unit): SavedTiles {
        val refusals = java.util.concurrent.atomic.AtomicInteger()
        val refused = java.util.concurrent.atomic.AtomicBoolean()
        val next = java.util.concurrent.atomic.AtomicInteger()
        val done = java.util.concurrent.atomic.AtomicInteger()
        val saved = java.util.concurrent.atomic.AtomicInteger()
        kotlinx.coroutines.coroutineScope {
            repeat(minOf(SAVE_DOWNLOADS, tiles.size)) {
                launch {
                    while (!refused.get()) {
                        val (z, x, y) = tiles.getOrNull(next.getAndIncrement()) ?: break
                        // No picture can also mean the map has none there, which is saved too.
                        val have = savedTile(source, z, x, y, near = false, onRefused = { if (refusals.incrementAndGet() >= OnlineMaps.REFUSALS_LIMIT) refused.set(true) }) != null || withContext(Dispatchers.IO) { isMapTileCached(source, z, x, y) }
                        if (have) { saved.incrementAndGet(); refusals.set(0) }
                        onProgress(done.incrementAndGet())
                    }
                }
            }
        }
        return SavedTiles(saved.get(), refused.get())
    }

    /** Tiles downloaded at once when saving an area, as on the Hub (`SAVE_DOWNLOADS` in `streetMap.ts`). */
    private val SAVE_DOWNLOADS = 12

    /** True when this tile is already on the phone (saved, or known to be empty), so saving it again costs nothing. */
    fun isMapTileCached(source: String, z: Int, x: Int, y: Int): Boolean {
        val key = source.removePrefix(ROADS)
        val up = (z - (vectorZooms[key] ?: z)).coerceAtLeast(0)
        return key.startsWith("local") || key.startsWith("lib") || mapTileFile(key, z - up, x shr up, y shr up).exists()
    }

    fun mapTileCacheBytes(): Long =
        java.io.File(appContext.filesDir, "map_tiles").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun clearMapTileCache() {
        java.io.File(appContext.filesDir, "map_tiles").deleteRecursively()
        countHubTiles()
    }

    suspend fun openHubMapPdf(map: HubMap): Result<java.io.File> = withContext(Dispatchers.IO) {
        runCatching {
            savedMapPdf(map.id) ?: mapPdfFile(map.id).also { getHubFile("mappdf:${map.id}", "/api/maps/${map.id}/file", it) }
        }
    }

    private fun mapPdfFile(id: Long) = java.io.File(hubFilesDir(), "map_$id.pdf")
    private fun savedMapPdf(id: Long): java.io.File? =
        // One of the Hub's library that was copied to this phone.
        library.items.value.firstOrNull { it.hubMap == id && it.isReady && it.file.isNotEmpty() }?.let { library.fileOf(it) }?.takeIf { it.isFile } ?: mapPdfFile(id).takeIf { it.length() > 0 }
}

/** Before a source key: draw only the roads. */
internal const val ROADS = "roads:"

/** Hub answers ({name, lat, lon}) and Nominatim answers ({display_name, lat, lon} as text) alike. */
internal fun parseGeoHits(raw: String, query: String): List<FieldsteadRepository.GeoHit> {
    val arr = runCatching { org.json.JSONArray(raw) }.getOrNull() ?: throw IllegalStateException("The address search gave an unreadable answer")
    return (0 until arr.length()).mapNotNull { i ->
        val o = arr.optJSONObject(i) ?: return@mapNotNull null
        val lat = o.optString("lat").toDoubleOrNull() ?: return@mapNotNull null
        val lon = o.optString("lon").toDoubleOrNull() ?: return@mapNotNull null
        if (kotlin.math.abs(lat) > 90 || kotlin.math.abs(lon) > 180) return@mapNotNull null
        val name = o.optString("display_name").ifBlank { o.optString("name") }.ifBlank { query }
        FieldsteadRepository.GeoHit(name, lat, lon)
    }
}

/** A map tile with see-through names drawn over it. Null when either is not a picture. */
internal fun overlayTile(below: ByteArray, above: ByteArray): ByteArray? {
    val opts = android.graphics.BitmapFactory.Options().apply { inMutable = true }
    val base = android.graphics.BitmapFactory.decodeByteArray(below, 0, below.size, opts) ?: return null
    val names = android.graphics.BitmapFactory.decodeByteArray(above, 0, above.size) ?: return null
    val out = if (base.isMutable && base.config == android.graphics.Bitmap.Config.ARGB_8888) base else base.copy(android.graphics.Bitmap.Config.ARGB_8888, true)
    android.graphics.Canvas(out).drawBitmap(names, null, android.graphics.Rect(0, 0, out.width, out.height), android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG))
    return java.io.ByteArrayOutputStream().also { out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray()
}
