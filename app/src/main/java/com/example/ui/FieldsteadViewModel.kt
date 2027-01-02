package com.example.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import android.content.Context
import com.example.data.local.AiConfig
import com.example.data.local.AiMode
import com.example.data.local.CustomizeSettings
import com.example.data.local.HouseholdSettings
import com.example.data.local.KitTemplate
import com.example.data.local.LocalAiPreset
import com.example.data.local.ReadyModule
import com.example.data.local.ReminderSettings
import com.example.data.local.ScenarioTemplate
import com.example.data.local.ServerConfig
import com.example.data.local.ThemePreferences
import com.example.data.local.VaultLockSettings
import com.example.notifications.ReadyReminderScheduler
import com.example.data.model.HubAlerts
import com.example.data.model.AiChatEntity
import com.example.data.model.AiConflictMergeProposal
import com.example.data.model.AiImageAttachment
import com.example.data.model.AiMessageEntity
import com.example.data.model.DocumentAttachmentEntity
import com.example.data.model.HubAiStatus
import com.example.data.model.LiveAssistantTurn
import com.example.data.model.LocalAiTestResult
import com.example.data.model.PendingMutationEntity
import com.example.data.model.ReadinessSummary
import com.example.data.model.SyncConflictEntity
import com.example.data.model.ReadyCashStash
import com.example.data.model.ReadyCollections
import com.example.data.model.SkillFields
import com.example.data.model.ReadyPlanSettings
import com.example.data.model.MemberExtras
import com.example.data.model.ReadyEnums
import com.example.data.model.DocumentExtras
import com.example.data.model.ReadyContact
import com.example.data.model.ReadyCrisisLogEntry
import com.example.data.model.ReadyDashboardMetrics
import com.example.data.model.ReadyDateUtil
import com.example.data.model.ReadyDocument
import com.example.data.model.ReadyGenerator
import com.example.data.model.ReadyInventoryItem
import com.example.data.model.ReadyListItem
import com.example.data.model.ReadyListWithItems
import com.example.data.model.ReadyMedication
import com.example.data.model.ReadyMeetingPoint
import com.example.data.model.ReadyMember
import com.example.data.model.ReadyPowerDevice
import com.example.data.model.ReadyPowerLoad
import com.example.data.model.ReadyPowerStation
import com.example.data.model.ReadyRadioChannel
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
import com.example.data.remote.ConnectionTestResult
import com.example.data.remote.HaAddonInfo
import com.example.data.remote.HaTokenResult
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.ReadyReadinessCalculator
import com.example.data.repository.SyncStatusSnapshot
import com.example.ui.screens.PhoneTransferState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import org.json.JSONObject

enum class InventoryQuickFilter(val label: String) {
    ALL("All"),
    ALERTS("Alerts"),
    LOW_STOCK("Low Stock"),
    EXPIRING("Expiring")
}

class FieldsteadViewModel(
    private val repository: FieldsteadRepository,
    private val themePreferences: ThemePreferences
) : ViewModel() {

    init {
        viewModelScope.launch {
            repository.ensureSeeded()
            refreshHubAiStatus()
            runCatching { repository.dropDeletedScans() }
        }
    }

    val isDarkMode: StateFlow<Boolean> = themePreferences.isDarkMode
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    val isLargeReaderText: StateFlow<Boolean> = themePreferences.isLargeReaderText
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), false)

    /** This phone's default map ("" = same as the Hub). Loaded eagerly so the map opens on it straight away. */
    val defaultMap: StateFlow<String> = themePreferences.defaultMap
        .stateIn(viewModelScope, SharingStarted.Eagerly, "")

    fun setDefaultMap(source: String) {
        viewModelScope.launch { themePreferences.setDefaultMap(source) }
    }

    val serverConfig: StateFlow<ServerConfig> = repository.serverConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ServerConfig())

    val aiConfig: StateFlow<AiConfig> = repository.aiConfig
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiConfig())

    val householdSettings: StateFlow<HouseholdSettings> = repository.householdSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), HouseholdSettings())

    val customizeSettings: StateFlow<CustomizeSettings> = repository.customizeSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), CustomizeSettings())

    val reminderSettings: StateFlow<ReminderSettings> = themePreferences.reminderSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ReminderSettings())

    val vaultLockSettings: StateFlow<VaultLockSettings> = themePreferences.vaultLockSettings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), VaultLockSettings())

    val syncStatus: StateFlow<SyncStatusSnapshot> = repository.syncStatus
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), SyncStatusSnapshot())

    val pendingMutations: StateFlow<List<PendingMutationEntity>> = repository.pendingMutations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val syncConflicts: StateFlow<List<SyncConflictEntity>> = repository.syncConflicts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cachedServerDashboard: StateFlow<ServerDashboardCache?> = repository.cachedServerDashboard
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    val inventoryCategories: StateFlow<List<String>> = repository.inventoryCategories
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5000),
            ReadyCollections.DEFAULT_INVENTORY_CATEGORIES
        )

    val guides: StateFlow<List<SurvivalGuideEntity>> = repository.allGuides
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val inventoryItems: StateFlow<List<ReadyInventoryItem>> = repository.inventoryItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val listsWithItems: StateFlow<List<ReadyListWithItems>> = repository.listsWithItems
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val scenariosWithSteps: StateFlow<List<ReadyScenarioWithSteps>> = repository.scenariosWithSteps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val crisisLog: StateFlow<List<ReadyCrisisLogEntry>> = repository.crisisLog
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val tasks: StateFlow<List<ReadyTask>> = repository.tasks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val referenceCards: StateFlow<List<ReadyReferenceCard>> = repository.referenceCards
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val contacts: StateFlow<List<ReadyContact>> = repository.contacts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val meetingPoints: StateFlow<List<ReadyMeetingPoint>> = repository.meetingPoints
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val radioChannels: StateFlow<List<ReadyRadioChannel>> = repository.radioChannels
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val members: StateFlow<List<ReadyMember>> = repository.members
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val medications: StateFlow<List<ReadyMedication>> = repository.medications
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val documents: StateFlow<List<ReadyDocument>> = repository.documents
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cashStashes: StateFlow<List<ReadyCashStash>> = repository.cashStashes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val skills: StateFlow<List<ReadySkill>> = repository.skills
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val powerDevices: StateFlow<List<ReadyPowerDevice>> = repository.powerDevices
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val isOnline: StateFlow<Boolean> = repository.isNetworkOnline

    val manuals: StateFlow<List<com.example.data.model.ReadyManual>> = repository.manuals
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val equipmentDocs: StateFlow<List<com.example.data.model.ReadyEquipmentDoc>> = repository.equipmentDocs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val customTemplates: StateFlow<List<com.example.data.model.ReadyCustomTemplate>> = repository.customTemplates
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _manualFileStatus = MutableStateFlow<Map<Long, FieldsteadRepository.HubFileInfo>>(emptyMap())
    val manualFileStatus: StateFlow<Map<Long, FieldsteadRepository.HubFileInfo>> = _manualFileStatus.asStateFlow()

    val powerStations: StateFlow<List<ReadyPowerStation>> = repository.powerStations
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val generators: StateFlow<List<ReadyGenerator>> = repository.generators
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val powerLoads: StateFlow<List<ReadyPowerLoad>> = repository.powerLoads
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val vehicles: StateFlow<List<ReadyVehicle>> = repository.vehicles
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val waypoints: StateFlow<List<ReadyWaypoint>> = repository.waypoints
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val routes: StateFlow<List<com.example.data.model.ReadyRoute>> = repository.routes
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val recordHistory: StateFlow<List<RecordHistoryEntity>> = repository.recordHistory
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val documentAttachments: StateFlow<List<DocumentAttachmentEntity>> = repository.documentAttachments
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val readinessSummary: StateFlow<ReadinessSummary> = repository.readinessSummary
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = ReadinessSummary(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        )

    private data class CoreGroupA(
        val settings: HouseholdSettings,
        val customize: CustomizeSettings,
        val serverDash: ServerDashboardCache?,
        val inventory: List<ReadyInventoryItem>,
        val lists: List<ReadyListWithItems>,
        val scenarios: List<ReadyScenarioWithSteps>,
        val plan: ReadyPlanSettings,
        val unsent: Boolean
    )

    private data class CoreGroupB(
        val tasks: List<ReadyTask>,
        val contacts: List<ReadyContact>,
        val meetingPoints: List<ReadyMeetingPoint>,
        val radioChannels: List<ReadyRadioChannel>,
        val members: List<ReadyMember>
    )

    private data class CoreGroupC(
        val medications: List<ReadyMedication>,
        val documents: List<ReadyDocument>,
        val cashStashes: List<ReadyCashStash>,
        val skills: List<ReadySkill>,
        val powerDevices: List<ReadyPowerDevice>,
        val powerStations: List<ReadyPowerStation>,
        val generators: List<ReadyGenerator>,
        val vehicles: List<ReadyVehicle>,
        val equipmentDocs: List<com.example.data.model.ReadyEquipmentDoc>,
        val powerLoads: List<ReadyPowerLoad>,
        val crisisLog: List<ReadyCrisisLogEntry>
    )

    /** The time, each minute: alerts from the Hub end or grow old while the screen stays open. */
    private val everyMinute: Flow<Long> = kotlinx.coroutines.flow.flow {
        while (true) {
            emit(System.currentTimeMillis())
            kotlinx.coroutines.delay(60_000L)
        }
    }

    val hubAlerts: StateFlow<HubAlerts?> = repository.hubAlerts.combine(everyMinute) { alerts, now -> alerts.current(now) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _checkingAlerts = MutableStateFlow(false)
    val checkingAlerts: StateFlow<Boolean> = _checkingAlerts.asStateFlow()

    /** From the Hub when there is one, and from the weather services for what the phone follows itself. */
    fun refreshHubAlerts() = askForAlerts {
        val hub = if (themePreferences.getServerConfigSnapshot().isConfigured) repository.refreshHubAlerts(askService = true) else Result.success(Unit)
        repository.refreshPlaceAlerts()
        hub
    }

    /** Follows the official alerts of the place where the phone is, or stops to. */
    fun setPositionAlerts(on: Boolean) = askForAlerts { repository.setPositionAlerts(on); Result.success(Unit) }

    fun setAlertRead(readKey: String, read: Boolean) {
        viewModelScope.launch { repository.setAlertRead(readKey, read) }
    }

    fun setOfficialAlerts(source: String) = askForAlerts { repository.setOfficialAlerts(source) }

    private fun askForAlerts(ask: suspend () -> Result<Unit>) {
        if (_checkingAlerts.value) return
        _checkingAlerts.value = true
        viewModelScope.launch {
            try {
                ask().onFailure { _syncToast.value = it.message ?: "Could not reach your Hub" }
            } finally {
                _checkingAlerts.value = false
            }
        }
    }

    /**
     * The dashboard's figures, or null until the phone's own copy of the plan has loaded.
     * Built from the repository's flows rather than the StateFlows above: those start with placeholders
     * (empty lists, default settings), which made the dashboard show 0% for a moment on launch.
     * The Hub's numbers (cachedServerDashboard) replace these once a sync stores them.
     */
    val readyMetrics: StateFlow<ReadyDashboardMetrics?> = combine(
        combine(
            combine(repository.householdSettings, repository.customizeSettings, repository.observePlanSettings()) { h, cu, p ->
                Triple(h, cu, ReadyPlanSettings.fromJson(p))
            },
            combine(repository.cachedServerDashboard, repository.pendingMutationCount) { d, n -> d to (n > 0) },
            repository.inventoryItems,
            repository.listsWithItems,
            repository.scenariosWithSteps
        ) { (h, cu, plan), (dash, unsent), inv, lst, sc ->
            CoreGroupA(h, cu, dash, inv, lst, sc, plan, unsent)
        },
        combine(repository.tasks, repository.contacts, repository.meetingPoints, repository.radioChannels, repository.members, ::CoreGroupB),
        combine(
            repository.medications,
            repository.documents,
            repository.cashStashes,
            repository.skills,
            combine(repository.powerDevices, repository.powerStations, repository.generators, repository.vehicles, combine(repository.equipmentDocs, repository.powerLoads, repository.crisisLog) { e, l, c -> Triple(e, l, c) }) { d, s, g, v, el ->
                listOf(d, s, g, v, el.first, el.second, el.third)
            }
        ) { meds, docs, cash, sk, powerAndVehicles ->
            @Suppress("UNCHECKED_CAST")
            CoreGroupC(
                medications = meds,
                documents = docs,
                cashStashes = cash,
                skills = sk,
                powerDevices = powerAndVehicles[0] as List<ReadyPowerDevice>,
                powerStations = powerAndVehicles[1] as List<ReadyPowerStation>,
                generators = powerAndVehicles[2] as List<ReadyGenerator>,
                vehicles = powerAndVehicles[3] as List<ReadyVehicle>,
                equipmentDocs = powerAndVehicles[4] as List<com.example.data.model.ReadyEquipmentDoc>,
                powerLoads = powerAndVehicles[5] as List<ReadyPowerLoad>,
                crisisLog = powerAndVehicles[6] as List<ReadyCrisisLogEntry>
            )
        }
    ) { a, b, c ->
        ReadyReadinessCalculator.compute(
            settings = a.settings,
            customize = a.customize,
            serverDash = a.serverDash,
            inventory = a.inventory,
            lists = a.lists,
            scenarios = a.scenarios,
            tasks = b.tasks,
            contacts = b.contacts,
            meetingPoints = b.meetingPoints,
            radioChannels = b.radioChannels,
            members = b.members,
            medications = c.medications,
            documents = c.documents,
            cashStashes = c.cashStashes,
            skills = c.skills,
            powerDevices = c.powerDevices,
            powerStations = c.powerStations,
            generators = c.generators,
            vehicles = c.vehicles,
            equipmentDocs = c.equipmentDocs,
            powerLoads = c.powerLoads,
            powerSettings = a.plan.power,
            crisisLog = c.crisisLog,
            paceCount = a.plan.run { listOf(pacePrimary, paceAlternate, paceContingency, paceEmergency) }.count { it.isNotBlank() },
            hubIsBehind = a.unsent
        )
    }.combine(repository.hubAlerts.combine(everyMinute) { alerts, now -> alerts.dashboardAlerts(now) }.distinctUntilChanged()) { metrics, hub ->
        val (notes, urgent) = hub.partition { it.severity == "info" || it.read }
        metrics.copy(alerts = urgent + metrics.alerts + notes)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = null
    )

    private val _inventoryQuickFilter = MutableStateFlow(InventoryQuickFilter.ALL)
    val inventoryQuickFilter: StateFlow<InventoryQuickFilter> = _inventoryQuickFilter.asStateFlow()

    private val _inventoryCategoryPreselect = MutableStateFlow<String?>(null)
    val inventoryCategoryPreselect: StateFlow<String?> = _inventoryCategoryPreselect.asStateFlow()

    private val _syncToast = MutableStateFlow<String?>(null)
    val syncToast: StateFlow<String?> = _syncToast.asStateFlow()

    // ---------------- AI Assistant State ----------------

    val aiChats: StateFlow<List<AiChatEntity>> = repository.aiChats
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeAiChatId = MutableStateFlow<Long?>(null)
    val activeAiChatId: StateFlow<Long?> = _activeAiChatId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val activeAiMessages: StateFlow<List<AiMessageEntity>> = _activeAiChatId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else repository.observeAiMessages(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _liveTurnsByChat = MutableStateFlow<Map<Long, LiveAssistantTurn>>(emptyMap())
    val liveTurnsByChat: StateFlow<Map<Long, LiveAssistantTurn>> = _liveTurnsByChat.asStateFlow()

    val liveAssistantTurn: StateFlow<LiveAssistantTurn?> = combine(_activeAiChatId, _liveTurnsByChat) { id, map ->
        id?.let { map[it] }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _hubAiStatus = MutableStateFlow(HubAiStatus())
    val hubAiStatus: StateFlow<HubAiStatus> = _hubAiStatus.asStateFlow()

    private val aiStreamJobs = mutableMapOf<Long, Job>()

    /** Chats whose answer finished while another one was open. */
    private val _unreadAiChats = MutableStateFlow<Set<Long>>(emptySet())
    val unreadAiChats: StateFlow<Set<Long>> = _unreadAiChats.asStateFlow()

    fun setInventoryCategoryPreselect(cat: String?) {
        _inventoryCategoryPreselect.value = cat
    }

    fun clearSyncToast() {
        _syncToast.value = null
    }

    fun setInventoryQuickFilter(filter: InventoryQuickFilter) {
        _inventoryQuickFilter.value = filter
    }

    fun toggleDarkMode() {
        viewModelScope.launch { themePreferences.setDarkMode(!isDarkMode.value) }
    }

    fun toggleLargeReaderText() {
        viewModelScope.launch { themePreferences.setLargeReaderText(!isLargeReaderText.value) }
    }

    // ---------------- Guides ----------------

    fun guideFlow(guideId: String): Flow<SurvivalGuideEntity?> = repository.getGuideById(guideId)

    fun toggleGuideBookmark(guide: SurvivalGuideEntity) {
        viewModelScope.launch { repository.toggleGuideBookmark(guide.id, guide.isBookmarked) }
    }

    fun toggleGuideReviewed(guide: SurvivalGuideEntity) {
        viewModelScope.launch { repository.toggleGuideReviewed(guide.id, guide.isReviewed) }
    }

    // ---------------- Reference Cards ----------------

    fun createReferenceCard(title: String, icon: String, body: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.REFERENCE_CARDS,
                JSONObject().apply {
                    put("title", title.trim())
                    put("icon", icon.ifBlank { "📘" })
                    put("body", body.trim())
                }
            )
        }
    }

    fun updateReferenceCard(id: Long, title: String, icon: String, body: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.REFERENCE_CARDS,
                id,
                JSONObject().apply {
                    put("title", title.trim())
                    put("icon", icon.ifBlank { "📘" })
                    put("body", body.trim())
                }
            )
        }
    }

    fun deleteReferenceCard(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.REFERENCE_CARDS, id) }
    }

    // ---------------- Supplies Inventory ----------------

    fun adjustInventoryQuantity(item: ReadyInventoryItem, delta: Double) {
        viewModelScope.launch {
            repository.addToStock(item.id, delta)
        }
    }

    val photos: com.example.data.repository.HubPhotos get() = repository.photos

    fun saveInventoryItem(item: ReadyInventoryItem, photo: com.example.data.repository.PhotoChange? = null) {
        viewModelScope.launch {
            val obj = item.toJsonObject()
            if (photo != null) obj.put("photo_id", photo.id ?: JSONObject.NULL)
            if (item.id == 0L) {
                repository.createRecordOfflineFirst(ReadyCollections.INVENTORY, obj)
            } else {
                repository.patchRecordOfflineFirst(ReadyCollections.INVENTORY, item.id, obj)
            }
        }
    }

    fun deleteInventoryItem(itemId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.INVENTORY, itemId) }
    }

    // ---------------- Lists & Kits ----------------

    fun listFlow(listId: Long): Flow<ReadyListWithItems?> = repository.observeListWithItems(listId)

    fun createList(
        name: String,
        kind: String,
        description: String,
        location: String,
        onCreated: (Long) -> Unit = {}
    ) {
        viewModelScope.launch {
            val icon = when (kind) {
                "kit" -> "🎒"
                "packing" -> "🧳"
                "shopping" -> "🛒"
                else -> "📋"
            }
            val id = repository.createRecordOfflineFirst(
                ReadyCollections.LISTS,
                JSONObject().apply {
                    put("name", name.trim())
                    put("kind", kind)
                    put("icon", icon)
                    put("description", description.trim())
                    put("location", location.trim())
                }
            )
            onCreated(id)
        }
    }

    fun updateList(id: Long, name: String, kind: String, description: String, location: String, owner: String = "") {
        viewModelScope.launch {
            fun iconOf(kind: String) = when (kind) {
                "kit" -> "🎒"
                "packing" -> "🧳"
                "shopping" -> "🛒"
                else -> "📋"
            }
            // An icon chosen on the Hub stays: only the usual one of a kind follows the kind.
            val old = listsWithItems.value.firstOrNull { it.list.id == id }?.list
            val icon = iconOf(kind).takeIf { old != null && old.kind != kind && (old.icon.isBlank() || old.icon == iconOf(old.kind)) }
            repository.patchRecordOfflineFirst(
                ReadyCollections.LISTS,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("kind", kind)
                    if (icon != null) put("icon", icon)
                    put("description", description.trim())
                    put("location", location.trim())
                    put("owner", owner.trim())
                }
            )
        }
    }

    fun deleteList(listId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.LISTS, listId) }
    }

    fun addListItem(listId: Long, name: String, notes: String, priority: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.LIST_ITEMS,
                JSONObject().apply {
                    put("list_id", listId)
                    put("name", name.trim())
                    put("qty", 1)
                    put("unit", "pcs")
                    put("checked", false)
                    put("priority", priority)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateListItem(id: Long, name: String, qty: Double, unit: String, notes: String, priority: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.LIST_ITEMS,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("qty", qty.coerceAtLeast(0.0))
                    put("unit", unit.trim())
                    put("notes", notes.trim())
                    put("priority", priority)
                }
            )
        }
    }

    fun toggleListItem(item: ReadyListItem) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.LIST_ITEMS,
                item.id,
                JSONObject().put("checked", !item.checked)
            )
        }
    }

    fun deleteListItem(itemId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.LIST_ITEMS, itemId) }
    }

    fun resetListChecks(listId: Long) {
        viewModelScope.launch { repository.resetListChecksOfflineFirst(listId) }
    }

    /** "Inspected today": stamps last_checked so kit-inspection reminders reset. */
    fun markListInspected(listId: Long) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.LISTS,
                listId,
                JSONObject().put("last_checked", ReadyDateUtil.todayIso())
            )
            _syncToast.value = "Marked as inspected today"
        }
    }

    fun duplicateList(listId: Long, onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val newId = repository.duplicateListOfflineFirst(listId)
            if (newId != null) {
                _syncToast.value = "List duplicated"
                onCreated(newId)
            }
        }
    }

    // ---------------- Scenarios & Crisis Log ----------------

    fun scenarioFlow(scenarioId: Long): Flow<ReadyScenarioWithSteps?> =
        repository.observeScenarioWithSteps(scenarioId)

    fun createScenario(
        name: String,
        category: String,
        strategy: String,
        durationDays: Int,
        description: String,
        triggers: String,
        onCreated: (Long) -> Unit = {}
    ) {
        viewModelScope.launch {
            val id = repository.createRecordOfflineFirst(
                ReadyCollections.SCENARIOS,
                JSONObject().apply {
                    put("name", name.trim())
                    put("icon", "⚠️")
                    put("category", ReadyEnums.scenarioCategory(category))
                    put("strategy", ReadyEnums.scenarioStrategy(strategy))
                    put("duration_days", durationDays.coerceAtLeast(1))
                    put("likelihood", 3)
                    put("impact", 3)
                    put("description", description.trim())
                    put("triggers", triggers.trim())
                    put("active", false)
                }
            )
            onCreated(id)
        }
    }

    fun toggleScenarioActive(scenario: ReadyScenario) {
        viewModelScope.launch {
            val next = !scenario.active
            val patch = JSONObject().apply {
                put("active", next)
                if (next) put("activated_at", ReadyDateUtil.nowIsoUtc())
            }
            repository.patchRecordOfflineFirst(ReadyCollections.SCENARIOS, scenario.id, patch)
        }
    }

    fun updateScenario(
        id: Long,
        name: String,
        icon: String,
        category: String,
        strategy: String,
        durationDays: Int,
        likelihood: Int,
        impact: Int,
        description: String,
        triggers: String,
        notes: String,
        waterDays: Int? = null
    ) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.SCENARIOS,
                id,
                JSONObject().apply {
                    put("water_days", waterDays?.takeIf { it > 0 } ?: JSONObject.NULL)
                    put("name", name.trim())
                    put("icon", icon.ifBlank { "⚠️" })
                    put("category", ReadyEnums.scenarioCategory(category))
                    put("strategy", ReadyEnums.scenarioStrategy(strategy))
                    put("duration_days", durationDays.coerceAtLeast(1))
                    put("likelihood", likelihood.coerceIn(1, 5))
                    put("impact", impact.coerceIn(1, 5))
                    put("description", description.trim())
                    put("triggers", triggers.trim())
                    put("notes", notes.trim())
                }
            )
        }
    }

    /** Links a list to a scenario (Hub `lists.scenario_id`), or unlinks it with null. */
    fun setListScenario(listId: Long, scenarioId: Long?) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.LISTS,
                listId,
                JSONObject().put("scenario_id", scenarioId ?: JSONObject.NULL)
            )
        }
    }

    fun deleteScenario(scenarioId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.SCENARIOS, scenarioId) }
    }

    fun addScenarioStep(scenarioId: Long, phase: String, text: String, priority: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.SCENARIO_STEPS,
                JSONObject().apply {
                    put("scenario_id", scenarioId)
                    put("phase", phase)
                    put("text", text.trim())
                    put("priority", priority)
                    put("done", false)
                }
            )
        }
    }

    fun updateScenarioStep(id: Long, phase: String, text: String, priority: String, assignee: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.SCENARIO_STEPS,
                id,
                JSONObject().apply {
                    put("phase", phase)
                    put("text", text.trim())
                    put("priority", priority)
                    put("assignee", assignee.trim())
                }
            )
        }
    }

    fun toggleScenarioStep(step: ReadyScenarioStep) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.SCENARIO_STEPS,
                step.id,
                JSONObject().put("done", !step.done)
            )
        }
    }

    fun deleteScenarioStep(stepId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.SCENARIO_STEPS, stepId) }
    }

    fun addCrisisLogEntry(kind: String, text: String, who: String, place: String, channel: String, scenarioId: Long? = null) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.CRISIS_LOG,
                JSONObject().apply {
                    put("at", ReadyDateUtil.nowIsoUtc())
                    if (scenarioId != null) put("scenario_id", scenarioId)
                    put("kind", kind)
                    put("text", text.trim())
                    if (who.isNotBlank()) put("who", who.trim())
                    if (place.isNotBlank()) put("place", place.trim())
                    if (channel.isNotBlank()) put("channel", channel.trim())
                }
            )
        }
    }

    /** Adds a log entry ([id] null) or changes one. */
    fun saveCrisisLogEntry(id: Long?, fields: JSONObject, scenarioId: Long? = null) {
        viewModelScope.launch {
            if (id != null) repository.patchRecordOfflineFirst(ReadyCollections.CRISIS_LOG, id, fields)
            else repository.createRecordOfflineFirst(
                ReadyCollections.CRISIS_LOG,
                fields.apply {
                    put("at", ReadyDateUtil.nowIsoUtc())
                    if (scenarioId != null) put("scenario_id", scenarioId)
                    // A new record has no fields to clear.
                    keys().asSequence().toList().filter { isNull(it) || opt(it) == "" }.forEach { remove(it) }
                }
            )
        }
    }

    fun deleteCrisisLogEntry(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.CRISIS_LOG, id) }
    }

    // ---------------- Tasks & Maintenance ----------------

    fun toggleTask(task: ReadyTask) {
        viewModelScope.launch {
            val nextDone = !task.done
            val interval = task.intervalDays ?: 0
            val patch = JSONObject().apply {
                if (nextDone && interval > 0) {
                    // Recurring: completing it reschedules instead of closing it (same as the server).
                    put("done", false)
                    put("last_done", ReadyDateUtil.todayIso())
                    put(
                        "due_date",
                        ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + interval * 86_400_000L)
                    )
                } else {
                    put("done", nextDone)
                    if (nextDone) put("last_done", ReadyDateUtil.todayIso())
                }
            }
            repository.patchRecordOfflineFirst(ReadyCollections.TASKS, task.id, patch)
        }
    }

    /** Adds the chosen suggested tasks, first due over the coming weeks (as on the Hub). */
    fun addSuggestedTasks(chosen: List<com.example.data.local.TaskTemplate>) {
        viewModelScope.launch {
            chosen.forEachIndexed { i, t ->
                val inDays = (7 + i * 3).coerceAtMost(t.intervalDays ?: Int.MAX_VALUE)
                repository.createRecordOfflineFirst(
                    ReadyCollections.TASKS,
                    JSONObject().put("title", t.title).put("category", t.category).put("priority", t.priority).put("done", false)
                        .put("due_date", ReadyDateUtil.millisToIsoDate(System.currentTimeMillis() + inDays * 86_400_000L))
                        .apply { t.intervalDays?.let { put("interval_days", it) } }
                )
            }
            _syncToast.value = "Added ${chosen.size} tasks"
        }
    }

    fun createTask(title: String, category: String, dueDate: String?, intervalDays: Int?, priority: String, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.TASKS,
                JSONObject().apply {
                    put("title", title.trim())
                    put("category", category.ifBlank { "General" })
                    if (!dueDate.isNullOrBlank()) put("due_date", dueDate.trim())
                    if (intervalDays != null && intervalDays > 0) put("interval_days", intervalDays)
                    put("done", false)
                    put("priority", priority)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateTask(id: Long, title: String, category: String, dueDate: String?, intervalDays: Int?, priority: String, notes: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.TASKS,
                id,
                JSONObject().apply {
                    put("title", title.trim())
                    put("category", category.ifBlank { "General" })
                    if (!dueDate.isNullOrBlank()) put("due_date", dueDate.trim()) else put("due_date", JSONObject.NULL)
                    if (intervalDays != null && intervalDays > 0) put("interval_days", intervalDays) else put("interval_days", JSONObject.NULL)
                    put("priority", priority)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deleteTask(taskId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.TASKS, taskId) }
    }

    // ---------------- Comms, Meeting Points, Radio ----------------

    fun createContact(name: String, role: String, relation: String, phone: String, altPhone: String, email: String, address: String, radio: String, isIce: Boolean, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.CONTACTS,
                JSONObject().apply {
                    put("name", name.trim())
                    put("role", ReadyEnums.contactRole(role))
                    put("relation", relation.trim())
                    put("phone", phone.trim())
                    put("alt_phone", altPhone.trim())
                    put("email", email.trim())
                    put("address", address.trim())
                    put("radio", radio.trim())
                    put("is_ice", isIce)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateContact(
        id: Long,
        name: String,
        role: String,
        relation: String,
        phone: String,
        altPhone: String,
        email: String,
        address: String,
        radio: String,
        isIce: Boolean,
        notes: String
    ) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.CONTACTS,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("role", ReadyEnums.contactRole(role.ifBlank { "family" }))
                    put("relation", relation.trim())
                    put("phone", phone.trim())
                    put("alt_phone", altPhone.trim())
                    put("email", email.trim())
                    put("address", address.trim())
                    put("radio", radio.trim())
                    put("is_ice", isIce)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deleteContact(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.CONTACTS, id) }
    }

    fun createMeetingPoint(name: String, kind: String, address: String, route: String, distanceKm: Double?, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.MEETING_POINTS,
                JSONObject().apply {
                    put("name", name.trim())
                    put("kind", ReadyEnums.meetingKind(kind))
                    put("address", address.trim())
                    put("route", route.trim())
                    if (distanceKm != null) put("distance_km", distanceKm)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateMeetingPoint(id: Long, name: String, kind: String, address: String, route: String, distanceKm: Double?, notes: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.MEETING_POINTS,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("kind", ReadyEnums.meetingKind(kind.ifBlank { "neighborhood" }))
                    put("address", address.trim())
                    put("route", route.trim())
                    if (distanceKm != null) put("distance_km", distanceKm) else put("distance_km", JSONObject.NULL)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deleteMeetingPoint(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.MEETING_POINTS, id) }
    }

    fun createRadioChannel(name: String, mhz: Double, service: String, purpose: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.RADIO_CHANNELS,
                JSONObject().apply {
                    put("name", name.trim())
                    put("mhz", mhz)
                    put("service", service)
                    put("mode", "FM")
                    put("purpose", purpose.trim())
                }
            )
        }
    }

    fun updateRadioChannel(
        id: Long,
        name: String,
        mhz: Double,
        service: String,
        mode: String,
        duplex: String,
        tone: Double?,
        purpose: String,
        notes: String
    ) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.RADIO_CHANNELS,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("mhz", mhz)
                    put("service", service.ifBlank { "GMRS" })
                    put("mode", mode.ifBlank { "FM" })
                    put("duplex", duplex.trim())
                    if (tone != null) put("tone", tone) else put("tone", JSONObject.NULL)
                    put("purpose", purpose.trim())
                    put("notes", notes.trim())
                }
            )
        }
    }

    /** Creates (id null) or patches a radio channel from an editor payload. */
    fun saveRadioChannel(id: Long?, payload: JSONObject) {
        viewModelScope.launch {
            if (id == null) repository.createRecordOfflineFirst(ReadyCollections.RADIO_CHANNELS, payload)
            else repository.patchRecordOfflineFirst(ReadyCollections.RADIO_CHANNELS, id, payload)
        }
    }

    /** Adds channels (CHIRP import or standard presets); with replace, removes the current plan first. */
    fun importRadioChannels(records: List<JSONObject>, replace: Boolean) {
        viewModelScope.launch {
            var removed = 0
            if (replace) {
                radioChannels.value.forEach { repository.deleteRecordOfflineFirst(ReadyCollections.RADIO_CHANNELS, it.id); removed++ }
            }
            records.forEach { repository.createRecordOfflineFirst(ReadyCollections.RADIO_CHANNELS, it) }
            postToast("Added ${records.size} channel${if (records.size == 1) "" else "s"}" + if (removed > 0) ", removed $removed" else "")
        }
    }

    fun deleteRadioChannel(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.RADIO_CHANNELS, id) }
    }

    // ---------------- Household & Meds ----------------

    fun createMember(name: String, kind: String, bloodType: String, allergies: String, medical: String, notes: String, extras: MemberExtras = MemberExtras()) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.MEMBERS,
                extras.toJson().apply {
                    put("name", name.trim())
                    put("notes", notes.trim())
                    put("kind", kind)
                    put("blood_type", bloodType.trim())
                    put("allergies", allergies.trim())
                    put("medical", medical.trim())
                }
            )
        }
    }

    fun updateMember(id: Long, name: String, kind: String, bloodType: String, allergies: String, medical: String, notes: String, extras: MemberExtras? = null) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.MEMBERS,
                id,
                (extras?.toJson() ?: JSONObject()).apply {
                    put("name", name.trim())
                    put("kind", kind)
                    put("blood_type", bloodType.trim())
                    put("allergies", allergies.trim())
                    put("medical", medical.trim())
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deleteMember(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.MEMBERS, id) }
    }

    fun createMedication(memberId: Long, name: String, dose: String, qty: Double, unit: String, perDay: Double, expiryDate: String?, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.MEDICATIONS,
                JSONObject().apply {
                    put("member_id", memberId)
                    put("name", name.trim())
                    put("dose", dose.trim())
                    put("qty", qty)
                    put("unit", unit.ifBlank { "tablets" })
                    put("per_day", perDay)
                    if (!expiryDate.isNullOrBlank()) put("expiry_date", expiryDate.trim())
                    put("notes", notes.trim())
                    put("counted_on", ReadyDateUtil.todayIso())
                }
            )
        }
    }

    fun updateMedication(
        id: Long,
        memberId: Long,
        name: String,
        dose: String,
        qty: Double,
        unit: String,
        perDay: Double,
        expiryDate: String?,
        notes: String
    ) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.MEDICATIONS,
                id,
                JSONObject().apply {
                    put("member_id", memberId)
                    put("name", name.trim())
                    put("dose", dose.trim())
                    put("unit", unit.ifBlank { "tablets" })
                    put("per_day", perDay.coerceAtLeast(0.0))
                    // [qty] is what is left today. A new count, or another dose from today on, restarts the countdown; editing other fields must not.
                    val previous = medications.value.firstOrNull { it.id == id }
                    if (previous == null || kotlin.math.abs(previous.estimatedLeftToday() - qty) > 1e-6 || previous.perDay != perDay.coerceAtLeast(0.0)) {
                        put("qty", qty.coerceAtLeast(0.0))
                        put("counted_on", ReadyDateUtil.todayIso())
                    }
                    if (!expiryDate.isNullOrBlank()) put("expiry_date", expiryDate.trim()) else put("expiry_date", JSONObject.NULL)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateMedicationQty(med: ReadyMedication, newQty: Double) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.MEDICATIONS,
                med.id,
                JSONObject().apply {
                    put("qty", newQty.coerceAtLeast(0.0))
                    put("counted_on", ReadyDateUtil.todayIso())
                }
            )
        }
    }

    fun deleteMedication(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.MEDICATIONS, id) }
    }

    // ---------------- Documents & Cash ----------------

    /** Like the web chips: tapping a skipped check marks it done and makes it count again. */
    fun toggleDocumentField(doc: ReadyDocument, field: String, currentValue: Boolean) {
        viewModelScope.launch {
            val patch = JSONObject()
            if (field in doc.notNeeded) {
                patch.put(field, true)
                patch.put("not_needed", org.json.JSONArray(ReadyDocument.CHECKS.filter { it in doc.notNeeded && it != field }))
            } else {
                patch.put(field, !currentValue)
            }
            repository.patchRecordOfflineFirst(ReadyCollections.DOCUMENTS, doc.id, patch)
        }
    }

    fun createDocument(name: String, category: String, priority: String, location: String, notes: String, extras: DocumentExtras = DocumentExtras()) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.DOCUMENTS,
                extras.putInto(JSONObject().apply {
                    put("name", name.trim())
                    put("category", ReadyEnums.documentCategory(category))
                    put("priority", priority)
                    put("location", location.trim())
                    put("notes", notes.trim())
                })
            )
        }
    }

    fun updateDocument(id: Long, name: String, category: String, priority: String, location: String, notes: String, extras: DocumentExtras? = null) {
        viewModelScope.launch {
            val body = JSONObject().apply {
                put("name", name.trim())
                put("category", ReadyEnums.documentCategory(category.ifBlank { "Identity" }))
                put("priority", priority.ifBlank { "normal" })
                put("location", location.trim())
                put("notes", notes.trim())
            }
            extras?.putInto(body)
            repository.patchRecordOfflineFirst(ReadyCollections.DOCUMENTS, id, body)
        }
    }

    fun deleteDocument(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.DOCUMENTS, id) }
    }

    fun createCashStash(location: String, amount: Double, currency: String, denominations: String, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.CASH_STASHES,
                JSONObject().apply {
                    put("location", location.trim())
                    put("amount", amount)
                    put("currency", currency.ifBlank { "USD" })
                    put("denominations", denominations.trim())
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updateCashStash(id: Long, location: String, amount: Double, currency: String, denominations: String, notes: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.CASH_STASHES,
                id,
                JSONObject().apply {
                    put("location", location.trim())
                    put("amount", amount.coerceAtLeast(0.0))
                    put("currency", currency.ifBlank { "USD" }.uppercase())
                    put("denominations", denominations.trim())
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deleteCashStash(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.CASH_STASHES, id) }
    }

    // ---------------- Sync & Server Connection ----------------

    /** Keeps up with the Hub while the app is on screen. */
    suspend fun followHub() = repository.followHub()

    fun syncNow() {
        viewModelScope.launch {
            val res = repository.syncNow()
            _syncToast.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Sync failed" }
            )
        }
    }

    fun testAndSaveServer(
        serverUrl: String,
        passcode: String,
        customHeaderName: String,
        customHeaderValue: String,
        autoSyncOnReconnect: Boolean,
        onResult: (ConnectionTestResult) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.testAndSaveConnection(
                serverUrl = serverUrl,
                passcode = passcode,
                customHeaderName = customHeaderName,
                customHeaderValue = customHeaderValue,
                autoSyncOnReconnect = autoSyncOnReconnect
            )
            if (res.ok) {
                refreshHubAiStatus()
            }
            onResult(res)
        }
    }

    fun saveServerOffline(
        serverUrl: String,
        passcode: String,
        customHeaderName: String,
        customHeaderValue: String,
        autoSyncOnReconnect: Boolean
    ) {
        viewModelScope.launch {
            repository.saveConnectionWithoutTesting(
                serverUrl = serverUrl,
                passcode = passcode,
                customHeaderName = customHeaderName,
                customHeaderValue = customHeaderValue,
                autoSyncOnReconnect = autoSyncOnReconnect
            )
            _syncToast.value = "Server settings saved (will sync when reachable)"
        }
    }

    fun exchangeHaAuthCode(
        haUrl: String,
        code: String,
        onResult: (Result<HaTokenResult>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.exchangeHaAuthCode(haUrl, code))
        }
    }

    fun discoverHaAddons(
        haUrl: String,
        accessToken: String,
        onResult: (Result<List<HaAddonInfo>>) -> Unit
    ) {
        viewModelScope.launch {
            onResult(repository.discoverHaAddons(haUrl, accessToken))
        }
    }

    fun testAndSaveHomeAssistantServer(
        haUrl: String,
        accessToken: String,
        refreshToken: String,
        tokenExpiresAtMillis: Long,
        addonSlug: String,
        addonName: String,
        ingressPath: String,
        passcode: String,
        autoSyncOnReconnect: Boolean,
        onResult: (ConnectionTestResult) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.testAndSaveHomeAssistantConnection(
                haUrl = haUrl,
                accessToken = accessToken,
                refreshToken = refreshToken,
                tokenExpiresAtMillis = tokenExpiresAtMillis,
                addonSlug = addonSlug,
                addonName = addonName,
                ingressPath = ingressPath,
                passcode = passcode,
                autoSyncOnReconnect = autoSyncOnReconnect
            )
            if (res.ok) {
                refreshHubAiStatus()
            }
            onResult(res)
        }
    }

    fun disconnectServer() {
        viewModelScope.launch {
            repository.disconnectServer()
            _hubAiStatus.value = HubAiStatus(hasChecked = true)
            _syncToast.value = "Disconnected — running in offline local mode"
        }
    }

    fun discardPendingMutation(mutation: PendingMutationEntity) {
        viewModelScope.launch {
            repository.discardPendingMutation(mutation)
        }
    }

    // ---------------- Git-Like Sync Conflict Resolution ----------------

    fun resolveConflictUseHub(conflictId: Long) {
        viewModelScope.launch {
            val res = repository.resolveConflictUseHub(conflictId)
            _syncToast.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Failed to apply Hub version" }
            )
        }
    }

    fun resolveConflictUseLocal(conflictId: Long) {
        viewModelScope.launch {
            val res = repository.resolveConflictUseLocal(conflictId)
            _syncToast.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Failed to keep Local version" }
            )
        }
    }

    fun resolveConflictManualMerge(conflictId: Long, mergedJson: String, deleteRecord: Boolean = false) {
        viewModelScope.launch {
            val res = repository.resolveConflictWithMergedJson(conflictId, mergedJson, deleteRecord)
            _syncToast.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Failed to apply merged version" }
            )
        }
    }

    fun requestAiConflictMerge(
        conflictId: Long,
        instruction: String,
        onResult: (Result<AiConflictMergeProposal>) -> Unit
    ) {
        viewModelScope.launch {
            val res = repository.requestAiConflictMerge(
                conflictId = conflictId,
                instruction = instruction,
                hubStatus = _hubAiStatus.value
            )
            onResult(res)
        }
    }

    // ---------------- Household Settings, Skills, Power, Shortfalls ----------------

    /** PACE plan, check-in schedule, emergency numbers, shut-offs… (Hub settings, kept offline-first). */
    /** Household dropdown values and field defaults from the synced settings; also published to ReadyChoices.current. */
    val choices: StateFlow<com.example.data.model.ReadyChoices> = repository.observePlanSettings()
        .map { com.example.data.model.ReadyChoices.fromSettings(it).also { c -> com.example.data.model.ReadyChoices.current = c } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, com.example.data.model.ReadyChoices.DEFAULT)

    /** Choice edits need the Hub (renames and removals move records there). Returns an error message, or null. */
    private val choicesMutex = kotlinx.coroutines.sync.Mutex()

    fun editChoices(group: String, op: JSONObject, done: (String?) -> Unit = {}) {
        viewModelScope.launch {
            val r = choicesMutex.withLock { repository.editChoices(group, op) }
            val err = r.exceptionOrNull()?.message
            if (err == null) postToast("Saved")
            done(err)
        }
    }

    /** Sets (or clears, with null/blank) a household default for new records; saved offline-first in settings. */
    fun setFieldDefault(collection: String, field: String, value: Any?) {
        val current = JSONObject()
        choices.value.fieldDefaults.forEach { (k, v) -> if (v != null) current.put(k, v) }
        val key = "$collection.$field"
        if (value == null || (value is String && value.isBlank())) current.remove(key) else current.put(key, value)
        savePlanSettings(JSONObject().put("field_defaults", current))
    }

    val planSettings: StateFlow<ReadyPlanSettings> = repository.observePlanSettings()
        .map { ReadyPlanSettings.fromJson(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ReadyPlanSettings())

    fun savePlanSettings(changes: JSONObject, toast: String? = "Saved") {
        viewModelScope.launch {
            repository.savePlanSettings(changes)
            if (toast != null) _syncToast.value = toast
        }
    }

    fun saveHouseholdSettings(settings: HouseholdSettings) {
        viewModelScope.launch {
            repository.saveHouseholdSettingsOfflineFirst(settings)
            _syncToast.value = "Household plan saved"
        }
    }

    fun saveCustomizeSettings(settings: CustomizeSettings) {
        viewModelScope.launch {
            themePreferences.saveCustomizeSettings(settings)
        }
    }

    fun toggleModuleVisibility(module: ReadyModule) {
        val cur = customizeSettings.value
        val next = if (module.key in cur.hiddenModules) cur.hiddenModules - module.key else cur.hiddenModules + module.key
        saveCustomizeSettings(cur.copy(hiddenModules = next))
    }

    fun exportBackupJson(onReady: (String) -> Unit) {
        viewModelScope.launch {
            onReady(repository.exportBackupJson())
        }
    }

    fun importBackupJson(rawJson: String) {
        viewModelScope.launch {
            val res = repository.importBackupJson(rawJson)
            _syncToast.value = res.fold(
                onSuccess = { count -> "Imported $count record(s) offline" },
                onFailure = { it.message ?: "Import failed" }
            )
        }
    }

    // ---------------- Phone data: export and import what the Hub does not have ----------------

    private val _phoneTransfer = MutableStateFlow<PhoneTransferState>(PhoneTransferState.Idle)
    val phoneTransfer: StateFlow<PhoneTransferState> = _phoneTransfer.asStateFlow()
    private var phoneTransferJob: Job? = null
    // Kept here while Android's file picker is open: the screen may be rebuilt, or locked, behind it.
    private var exportPassword: String? = null
    private var importFrom: android.net.Uri? = null

    fun askPhoneExport() {
        viewModelScope.launch {
            runCatching { repository.phoneTransfer.summary() }
                .onSuccess { _phoneTransfer.value = PhoneTransferState.AskExport(it) }
                .onFailure { _phoneTransfer.value = PhoneTransferState.Failed(true, it.message ?: "Could not read the phone's data.") }
        }
    }

    fun setPhoneExportPassword(password: String) {
        exportPassword = password
        _phoneTransfer.value = PhoneTransferState.Idle
    }

    /** [to] is null when no place was chosen. */
    fun exportPhoneData(to: android.net.Uri?) {
        val password = exportPassword
        exportPassword = null
        if (to == null) return
        if (password == null) {
            _phoneTransfer.value = PhoneTransferState.Failed(true, "Ready was restarted while you chose a place. Delete the empty file and export again.")
            return
        }
        runPhoneTransfer(export = true) { progress -> repository.phoneTransfer.export(to, password, progress) }
    }

    fun askPhoneImport(from: android.net.Uri?) {
        if (from == null) return
        importFrom = from
        _phoneTransfer.value = PhoneTransferState.AskImport
    }

    fun importPhoneData(password: String) {
        val from = importFrom ?: return
        runPhoneTransfer(export = false) { progress -> repository.importPhoneData(from, password, progress) }
    }

    fun cancelPhoneTransfer() {
        phoneTransferJob?.cancel()
    }

    fun closePhoneTransfer() {
        _phoneTransfer.value = PhoneTransferState.Idle
    }

    private fun runPhoneTransfer(
        export: Boolean,
        run: suspend ((String, Float) -> Unit) -> com.example.data.repository.PhoneTransferResult
    ) {
        if (phoneTransferJob?.isActive == true) return
        _phoneTransfer.value = PhoneTransferState.Running(export, if (export) "Saving" else "Importing", 0f)
        phoneTransferJob = viewModelScope.launch {
            _phoneTransfer.value = try {
                val result = run { step, progress ->
                    // Whole percents only: there can be tens of thousands of tiles.
                    val shown = (progress * 100).toInt() / 100f
                    val now = _phoneTransfer.value as? PhoneTransferState.Running
                    if (now == null || now.step != step || now.progress != shown) {
                        _phoneTransfer.value = PhoneTransferState.Running(export, step, shown)
                    }
                }
                PhoneTransferState.Done(
                    export, result, themePreferences.getServerConfigSnapshot().isConfigured,
                    themePreferences.getReminderSettingsSnapshot().enabled
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                _phoneTransfer.value = PhoneTransferState.Idle
                throw e
            } catch (e: Exception) {
                PhoneTransferState.Failed(export, (e.message ?: "Something went wrong.").trimEnd('.') + ".")
            }
        }
    }

    fun restoreStarterData() {
        viewModelScope.launch {
            repository.restoreStarterData()
            _syncToast.value = "Starter preparedness items restored"
        }
    }

    fun clearAllLocalData() {
        viewModelScope.launch {
            repository.clearAllLocalRecords()
            _syncToast.value = "Local records cleared"
        }
    }

    /** Adds what is missing for the goal to the shopping list: everything, or only [only]. */
    fun addShortfallsToShopping(only: com.example.data.repository.ReadyNeeds.Shortfall? = null, onComplete: (Int) -> Unit = {}) {
        viewModelScope.launch {
            val missing = only?.let(::listOf) ?: readyMetrics.filterNotNull().first().shortfalls
            val added = repository.addShortfallsToShoppingOfflineFirst(missing)
            _syncToast.value = when {
                only != null && added > 0 -> "${only.name} added to the shopping list"
                added > 0 -> "Added $added item${if (added == 1) "" else "s"} to the shopping list"
                missing.isEmpty() -> "Nothing is missing for your goal"
                else -> "Everything missing is already on the shopping list"
            }
            onComplete(added)
        }
    }

    fun saveSkill(existingId: Long?, fields: SkillFields) {
        if (fields.name.isBlank()) return
        viewModelScope.launch {
            if (existingId == null) {
                repository.createRecordOfflineFirst(ReadyCollections.SKILLS, fields.toJson())
            } else {
                repository.patchRecordOfflineFirst(ReadyCollections.SKILLS, existingId, fields.toJson())
            }
        }
    }

    /** Tap on a skill: one level up (wrapping 5 → 0) and practiced today. */
    fun cycleSkillLevel(skill: ReadySkill) {
        val next = (skill.levelNum + 1) % 6
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.SKILLS,
                skill.id,
                JSONObject().apply {
                    put("level", next)
                    put("last_practiced", ReadyDateUtil.todayIso())
                }
            )
        }
    }

    fun deleteSkill(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.SKILLS, id) }
    }

    fun createPowerDevice(name: String, batteryType: String, cells: Int, qty: Int, watts: Double?, notes: String) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.POWER_DEVICES,
                JSONObject().apply {
                    put("name", name.trim())
                    put("battery_type", batteryType.ifBlank { "AA" })
                    put("batteries_per_set", cells.coerceAtLeast(1))
                    put("quantity", qty.coerceAtLeast(1))
                    if (watts != null) put("watts", watts)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun updatePowerDevice(id: Long, name: String, batteryType: String, cells: Int, qty: Int, watts: Double?, notes: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.POWER_DEVICES,
                id,
                JSONObject().apply {
                    put("name", name.trim())
                    put("battery_type", batteryType.ifBlank { "AA" })
                    put("batteries_per_set", cells.coerceAtLeast(1))
                    put("quantity", qty.coerceAtLeast(1))
                    if (watts != null) put("watts", watts) else put("watts", JSONObject.NULL)
                    put("notes", notes.trim())
                }
            )
        }
    }

    fun deletePowerDevice(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.POWER_DEVICES, id) }
    }

    /** Creates or changes a power station, generator or load with the Hub's field names. */
    fun savePowerRecord(collection: String, id: Long?, fields: JSONObject) {
        viewModelScope.launch {
            if (id == null) repository.createRecordOfflineFirst(collection, fields)
            else repository.patchRecordOfflineFirst(collection, id, fields)
        }
    }

    fun updatePowerStationCharge(station: ReadyPowerStation, newPct: Int) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.POWER_STATIONS,
                station.id,
                JSONObject().apply {
                    put("charge_percent", newPct.coerceIn(0, 100))
                    if (newPct >= 100) put("last_charged", ReadyDateUtil.todayIso())
                }
            )
        }
    }

    fun deletePowerStation(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.POWER_STATIONS, id) }
    }

    // ---------------- AI Assistant Actions (Hub + Local) ----------------

    fun refreshHubAiStatus() {
        viewModelScope.launch {
            _hubAiStatus.update { it.copy(isChecking = true) }
            val fetched = repository.fetchHubAiStatus()
            _hubAiStatus.value = fetched.copy(isChecking = false, hasChecked = true)
        }
    }

    fun saveHubAiApiKey(apiKey: String) {
        viewModelScope.launch {
            val res = repository.saveHubAiApiKey(apiKey)
            res.onSuccess { status ->
                _hubAiStatus.value = status
                _syncToast.value = if (apiKey.isBlank()) "Hub API key removed" else "Hub AI API key saved"
            }.onFailure { err ->
                _syncToast.value = err.message ?: "Could not update Hub API key"
            }
        }
    }

    fun saveLocalAiConfig(
        mode: AiMode,
        preset: LocalAiPreset,
        baseUrl: String,
        model: String,
        apiKey: String,
        hubModel: String
    ) {
        viewModelScope.launch {
            themePreferences.saveAiConfig(mode, preset, baseUrl, model, apiKey, hubModel)
            repository.saveHubModel(hubModel)
            _syncToast.value = "AI settings saved"
        }
    }

    val hubKnowsAiInstructions: StateFlow<Boolean> = repository.hubKnowsAiInstructions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    fun saveAiInstructions(text: String) {
        viewModelScope.launch {
            repository.saveAiInstructions(text)
            _syncToast.value = "Custom instructions saved"
        }
    }

    fun testLocalAiProvider(
        preset: LocalAiPreset,
        baseUrl: String,
        model: String,
        apiKey: String,
        onResult: (LocalAiTestResult) -> Unit
    ) {
        viewModelScope.launch {
            val testCfg = AiConfig(
                mode = AiMode.LOCAL,
                localPreset = preset,
                localBaseUrl = baseUrl,
                localModel = model,
                localApiKey = apiKey
            )
            onResult(repository.testLocalAiProvider(testCfg))
        }
    }

    fun startNewAiChat() {
        // Keep any other chats streaming in the background while opening a fresh chat
        _activeAiChatId.value = null
    }

    fun selectAiChat(chatId: Long) {
        // Switching chats never cancels active background streams
        _activeAiChatId.value = chatId
        _unreadAiChats.update { it - chatId }
    }

    fun deleteAiChat(chatId: Long) {
        aiStreamJobs.remove(chatId)?.cancel()
        _liveTurnsByChat.update { it - chatId }
        _unreadAiChats.update { it - chatId }
        viewModelScope.launch {
            repository.deleteAiChat(chatId)
            if (_activeAiChatId.value == chatId) {
                _activeAiChatId.value = null
            }
        }
    }

    fun stopAiStream(chatId: Long? = _activeAiChatId.value) {
        val targetId = chatId ?: return
        aiStreamJobs.remove(targetId)?.cancel()
        _liveTurnsByChat.update { map ->
            val current = map[targetId]
            if (current == null || (current.text.isBlank() && current.reasoning.isBlank())) {
                map - targetId
            } else {
                map + (targetId to current.copy(isStreaming = false))
            }
        }
    }

    fun undoHubAiBatch(batchId: String) {
        viewModelScope.launch {
            val res = repository.undoHubAiBatch(batchId)
            _syncToast.value = res.fold(
                onSuccess = { "Undid AI changes" },
                onFailure = { it.message ?: "Could not undo changes" }
            )
        }
    }

    fun sendAiMessage(
        text: String,
        attachments: List<AiImageAttachment> = emptyList(),
        pageContext: String = "",
        replaceFromId: Long? = null
    ) {
        val clean = text.trim()
        if (clean.isEmpty() && attachments.isEmpty()) return
        val displayUserText = clean.ifBlank { "Analyze attached photo(s)" }
        val requestedChatId = _activeAiChatId.value

        viewModelScope.launch {
            val chatId = repository.prepareChatForMessage(
                existingChatId = requestedChatId,
                userText = displayUserText,
                attachments = attachments,
                hubStatus = _hubAiStatus.value
            )
            // Focus the chat we just sent to (unless user already switched away while preparing)
            if (_activeAiChatId.value == requestedChatId) {
                _activeAiChatId.value = chatId
            }

            // Cancel only an existing stream on THIS specific chat; other chats keep running concurrently
            aiStreamJobs.remove(chatId)?.cancel()

            val turn = LiveAssistantTurn(
                chatId = chatId,
                userText = displayUserText,
                attachments = attachments,
                isStreaming = true,
                replacesFromId = replaceFromId
            )
            _liveTurnsByChat.update { it + (chatId to turn) }

            val job = viewModelScope.launch {
                val thisTurn = coroutineContext.job
                var partial: Long? = null
                val result = repository.sendAssistantMessage(
                    chatId = chatId,
                    userText = displayUserText,
                    attachments = attachments,
                    pageContext = pageContext,
                    currentMetrics = readyMetrics.value ?: ReadyDashboardMetrics.EMPTY,
                    hubStatus = _hubAiStatus.value,
                    replaceFromId = replaceFromId,
                    onPartialSaved = { id ->
                        partial = id
                        // Stopped: the saved copy is shown instead. A new question asked meanwhile is not this one's to change.
                        if (!thisTurn.isActive) _liveTurnsByChat.update { map ->
                            val shown = map[chatId]
                            if (shown == null || shown.isStreaming || shown.savedMessageId != null) map else map + (chatId to shown.copy(savedMessageId = id))
                        }
                    },
                    onStreamUpdate = { sourceLabel, liveText, liveReason, tools ->
                        // A word that arrives after Stop must not bring the answer back
                        _liveTurnsByChat.update {
                            if (!thisTurn.isActive) it
                            else it + (chatId to turn.copy(text = liveText, reasoning = liveReason, tools = tools, sourceLabel = sourceLabel))
                        }
                    }
                )
                // Stopped, or replaced by a retry: the chat's live turn is no longer this one's to change
                ensureActive()
                aiStreamJobs.remove(chatId)
                result.onSuccess { (_, turnResult) ->
                    if (turnResult.hubChatId != null && !_hubAiStatus.value.active) {
                        _hubAiStatus.update {
                            it.copy(
                                reachable = true,
                                active = true,
                                error = "",
                                isChecking = false,
                                hasChecked = true
                            )
                        }
                        if (_hubAiStatus.value.models.isEmpty()) {
                            refreshHubAiStatus()
                        }
                    }
                    _liveTurnsByChat.update {
                        it + (chatId to turn.copy(text = turnResult.text, reasoning = turnResult.reasoning, tools = turnResult.tools, isStreaming = false, savedMessageId = turnResult.savedMessageId))
                    }
                    if (_activeAiChatId.value != chatId) _unreadAiChats.update { it + chatId }
                }.onFailure { err ->
                    _liveTurnsByChat.update {
                        it + (chatId to turn.copy(isStreaming = false, error = err.message ?: "Assistant request failed", partialMessageId = partial))
                    }
                }
            }
            aiStreamJobs[chatId] = job
        }
    }

    // ---------------- Generators, Power Loads, Vehicles & Waypoints CRUD ----------------

    fun markGeneratorExercised(gen: ReadyGenerator) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.GENERATORS,
                gen.id,
                JSONObject().put("last_run", ReadyDateUtil.todayIso())
            )
            _syncToast.value = "Logged exercise run for ${gen.name}"
        }
    }

    fun deleteGenerator(id: Long) {
        viewModelScope.launch {
            repository.deleteRecordOfflineFirst(ReadyCollections.GENERATORS, id)
        }
    }

    fun deletePowerLoad(id: Long) {
        viewModelScope.launch {
            repository.deleteRecordOfflineFirst(ReadyCollections.POWER_LOADS, id)
        }
    }

    fun saveVehicle(
        existingId: Long? = null,
        name: String,
        makeModel: String,
        fuelType: String,
        tankLiters: Double?,
        fuelPct: Int,
        rangeKm: Double?,
        rangeChanged: Boolean,
        hasKit: Boolean,
        lastService: String?,
        notes: String
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val body = JSONObject()
                .put("name", name.trim())
                .put("make_model", makeModel.trim())
                .put("fuel", fuelType.ifBlank { "gasoline" }.let { if (it in listOf("gasoline", "diesel", "electric", "other")) it else "other" })
                .put("tank_l", tankLiters?.coerceAtLeast(0.0) ?: JSONObject.NULL)
                .put("fuel_pct", fuelPct.coerceIn(0, 100))
                .put("has_kit", hasKit)
                .put("last_service", lastService?.trim()?.ifBlank { null } ?: JSONObject.NULL)
                .put("notes", notes.trim())
            if (rangeChanged) {
                body.put("range_km", rangeKm?.coerceAtLeast(0.0) ?: JSONObject.NULL)
                // The Hub keeps the consumption; the range of a full tank is worked out from it.
                if (rangeKm != null && rangeKm > 0.0 && tankLiters != null && tankLiters > 0.0) body.put("l_per_100km", tankLiters / rangeKm * 100.0)
                else if (rangeKm == null && tankLiters != null && existingId != null && repository.vehicles.first().any { it.id == existingId && it.rangeKm != null }) body.put("l_per_100km", JSONObject.NULL)
            }
            if (existingId == null) {
                repository.createRecordOfflineFirst(ReadyCollections.VEHICLES, body)
            } else {
                repository.patchRecordOfflineFirst(ReadyCollections.VEHICLES, existingId, body)
            }
        }
    }

    fun updateVehicleFuelPct(vehicleId: Long, fuelPct: Int) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.VEHICLES,
                vehicleId,
                JSONObject().put("fuel_pct", fuelPct.coerceIn(0, 100))
            )
        }
    }

    fun deleteVehicle(id: Long) {
        viewModelScope.launch {
            repository.deleteRecordOfflineFirst(ReadyCollections.VEHICLES, id)
        }
    }

    fun saveWaypoint(
        existingId: Long? = null,
        name: String,
        kind: String,
        address: String,
        lat: Double?,
        lng: Double?,
        distanceKm: Double?,
        route: String,
        notes: String
    ) {
        if (name.isBlank()) return
        viewModelScope.launch {
            val body = JSONObject()
                .put("name", name.trim())
                .put("kind", kind.ifBlank { "other" }.let { if (it in WAYPOINT_KINDS) it else "other" })
                .put("address", address.trim())
                .put("lat", lat ?: JSONObject.NULL)
                .put("lon", lng ?: JSONObject.NULL)
                .put("distance_km", distanceKm ?: JSONObject.NULL)
                .put("route", route.trim())
                .put("notes", notes.trim())
            if (existingId == null) {
                repository.createRecordOfflineFirst(ReadyCollections.WAYPOINTS, body)
            } else {
                repository.patchRecordOfflineFirst(ReadyCollections.WAYPOINTS, existingId, body)
            }
        }
    }

    /** Waypoint kinds the server accepts. */
    private val WAYPOINT_KINDS = setOf("water", "cache", "shelter", "medical", "fuel", "food", "hazard", "checkpoint", "other")

    fun deleteWaypoint(id: Long) {
        viewModelScope.launch {
            repository.deleteRecordOfflineFirst(ReadyCollections.WAYPOINTS, id)
        }
    }

    /** Saves a planned route; returns its id. */
    suspend fun saveRoute(existingId: Long?, name: String, walk: Boolean, route: com.example.data.local.MapRoute): Long {
        val km = Math.round(com.example.data.local.PictureRouter.length(route) / 10) / 100.0
        val body = JSONObject()
            .put("name", name.trim())
            .put("mode", if (walk) "walk" else "drive")
            .put("distance_km", km)
            .put("shape", com.example.data.local.PictureRouter.pack(route))
        // One deleted elsewhere meanwhile is saved again as a new route.
        if (existingId == null || repository.routes.first().none { it.id == existingId }) return repository.createRecordOfflineFirst(ReadyCollections.ROUTES, body)
        repository.patchRecordOfflineFirst(ReadyCollections.ROUTES, existingId, body)
        return existingId
    }

    fun editRoute(id: Long, name: String, notes: String) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(ReadyCollections.ROUTES, id, JSONObject().put("name", name.trim()).put("notes", notes.trim()))
        }
    }

    fun deleteRoute(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.ROUTES, id) }
    }

    // ---------------- Templates, Activity Undo & Offline Document Vault ----------------

    fun applyScenarioTemplate(template: ScenarioTemplate, onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.applyScenarioTemplate(template)
            _syncToast.value = "Added plan: ${template.title}"
            onCreated(id)
        }
    }

    fun applyDocumentTemplates() {
        viewModelScope.launch {
            val added = repository.applyDocumentTemplates()
            _syncToast.value = if (added == 0) "All standard documents are already listed" else "Added $added standard documents"
        }
    }

    fun applyKitTemplate(template: KitTemplate, onCreated: (Long) -> Unit = {}) {
        viewModelScope.launch {
            val id = repository.applyKitTemplate(template)
            _syncToast.value = "Added kit: ${template.name}"
            onCreated(id)
        }
    }

    fun revertHistoryEntry(historyId: Long) {
        viewModelScope.launch {
            val res = repository.revertHistoryEntry(historyId)
            _syncToast.value = res.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Could not undo change" }
            )
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            repository.clearHistory()
            _syncToast.value = "Cleared activity history"
        }
    }

    fun getDocumentAttachmentFile(attachment: DocumentAttachmentEntity): java.io.File =
        repository.getDocumentAttachmentFile(attachment)

    fun attachDocumentBytes(
        documentId: Long,
        displayName: String,
        mimeType: String,
        bytes: ByteArray
    ) {
        viewModelScope.launch {
            val res = repository.addDocumentAttachment(documentId, displayName, mimeType, bytes)
            _syncToast.value = res.fold(
                onSuccess = { "Attached ${it.displayName} offline" },
                onFailure = { it.message ?: "Could not attach file" }
            )
        }
    }

    fun deleteDocumentAttachment(attachment: DocumentAttachmentEntity) {
        viewModelScope.launch {
            repository.deleteDocumentAttachment(attachment)
            _syncToast.value = "Removed attachment ${attachment.displayName}"
        }
    }

    fun postToast(message: String) {
        _syncToast.value = message
    }

    fun saveReminderSettings(context: Context, settings: ReminderSettings) {
        viewModelScope.launch {
            themePreferences.saveReminderSettings(settings)
            ReadyReminderScheduler.syncSchedule(context.applicationContext, settings)
            _syncToast.value = if (settings.enabled) {
                "Notifications saved"
            } else {
                "Notifications are off"
            }
        }
    }

    fun runReminderCheckNow(context: Context) {
        viewModelScope.launch {
            val result = ReadyReminderScheduler.runCheckAndNotifyNow(
                context = context.applicationContext,
                forceSummaryWhenClear = true
            )
            _syncToast.value = "Checking for alerts…"
            val alerts = ReadyReminderScheduler.checkAlertsNow(context.applicationContext, themePreferences.getReminderSettingsSnapshot())
            _syncToast.value = "$result\n$alerts"
        }
    }

    fun saveVaultLockSettings(settings: VaultLockSettings) {
        viewModelScope.launch {
            themePreferences.saveVaultLockSettings(settings)
            _syncToast.value = if (settings.enabled) {
                if (settings.lockEntireApp) "Biometric lock enabled for entire Ready app"
                else "Biometric lock enabled for Documents, Cash & Medical Vault"
            } else {
                "Biometric vault lock disabled"
            }
        }
    }

    class Factory(
        private val repository: FieldsteadRepository,
        private val themePreferences: ThemePreferences
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FieldsteadViewModel(repository, themePreferences) as T
        }
    }

    // ---------------- Library ----------------

    val library get() = repository.library
    val nearbyShare = repository.nearbyShare
    val standInPhones = repository.standInPhones
    val appUpdater get() = repository.appUpdater
    /** Apart from the rest of its state, which changes many times a second during a download. */
    val updateWaiting = repository.appUpdater.state.map { it.available != null }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val updateChecks = themePreferences.updateChecks.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)
    fun setUpdateChecks(on: Boolean) { viewModelScope.launch { themePreferences.setUpdateChecks(on) } }
    val hubAway = kotlinx.coroutines.flow.combine(repository.hubAway, repository.isNetworkOnline) { away, online -> away || !online }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    /** What another phone shares, from a link that opened the app. */
    val shareLink = MutableStateFlow<com.example.nearby.ShareLink?>(null)
    fun isMetered() = repository.isMetered()

    /** Here rather than in the page, so that leaving it does not interrupt a copy. The result, or what went wrong, is shown. */
    fun libraryAction(block: suspend () -> String?) {
        viewModelScope.launch {
            try { block()?.let(::postToast) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { postToast(e.message ?: "That did not work") }
        }
    }

    // Downloads and indexing go on where they stopped, also when the connection comes back.
    init {
        viewModelScope.launch { isOnline.collect { library.start() } }
        repository.manualTexts.start() // files saved by versions that could not search them
    }

    // ---------------- Manuals, receipts & warranties ----------------

    suspend fun openManualFile(m: com.example.data.model.ReadyManual) = repository.openManualFile(m)
    suspend fun openEquipmentDocFile(d: com.example.data.model.ReadyEquipmentDoc) = repository.openEquipmentDocFile(d)
    fun searchManuals(q: String, manualId: Long?) = repository.searchManuals(q, manualId)
    val manualTexts get() = repository.manualTexts
    fun savedHubFiles(): Set<String> = repository.savedHubFiles()

    private val _hubFilesProgress = MutableStateFlow<FieldsteadRepository.HubFilesProgress?>(null)
    /** Set while "Save all" runs. */
    val hubFilesProgress: StateFlow<FieldsteadRepository.HubFilesProgress?> = _hubFilesProgress.asStateFlow()
    private var hubFilesJob: kotlinx.coroutines.Job? = null

    fun saveAllHubFiles() {
        if (hubFilesJob?.isActive == true) return
        hubFilesJob = viewModelScope.launch {
            try {
                val sizes = _manualFileStatus.value.mapValues { it.value.size }
                _syncToast.value = repository.saveAllHubFiles(sizes) { _hubFilesProgress.value = it }.fold(
                    { r -> "Saved ${r.saved} file${if (r.saved == 1) "" else "s"} for offline" + if (r.failed > 0) ". The Hub could not give ${r.failed}." else "" },
                    { it.message ?: "Could not save the files" }
                )
            } finally {
                _hubFilesProgress.value = null
            }
        }
    }

    fun cancelSaveAllHubFiles() { hubFilesJob?.cancel() }

    // ---------------- Document vault ----------------

    private val vault = repository.vault
    val vaultState: StateFlow<com.example.data.repository.VaultState> = vault.state
    private var vaultJob: kotlinx.coroutines.Job? = null

    init { viewModelScope.launch { vault.start() } }

    // In this scope rather than the screen's, so that turning the phone does not interrupt them.
    suspend fun unlockVault(password: String) = viewModelScope.async { vault.unlock(password) }.await()
    suspend fun carryOverVault(earlier: String) = viewModelScope.async { vault.carryOver(earlier) }.await()
    suspend fun openVaultFile(f: com.example.data.local.VaultFile): Result<java.io.File> {
        val job = viewModelScope.async { vault.open(f) }
        vaultJob = job
        return try { job.await() } catch (e: kotlinx.coroutines.CancellationException) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException("Cancelled"))
        }
    }

    fun lockVault() = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { vault.lock() }
    fun closeVaultFile() = vault.closeOpened()
    fun vaultAway() = vault.onAway()
    fun vaultBack() = vault.onBack()
    fun cancelVaultTransfer() { vaultJob?.cancel() }
    fun reloadVault() = vaultAction(null) { vault.reload() }
    fun dropEarlierVaultFiles() = vaultAction("Removed from this phone") { vault.dropEarlier() }
    fun forgetVaultFile(f: com.example.data.local.VaultFile) = vaultAction("Removed from this phone") { vault.forget(f) }
    fun keepVaultFiles(files: List<com.example.data.local.VaultFile>) = vaultAction("Saved on this phone") { vault.keep(files) }
    fun exportVaultFile(f: com.example.data.local.VaultFile, to: android.net.Uri) =
        vaultAction("Exported ${f.name}. That copy is not protected.") { vault.export(f, to) }

    private fun vaultAction(done: String?, action: suspend () -> Result<*>) {
        vaultJob = viewModelScope.launch {
            action().onSuccess { if (done != null) _syncToast.value = done }.onFailure { _syncToast.value = it.message ?: "Something went wrong" }
        }
    }

    fun refreshManualStatus() {
        viewModelScope.launch { repository.manualFileStatus().onSuccess { _manualFileStatus.value = it } }
    }

    fun uploadManual(bytes: ByteArray, fileName: String) {
        viewModelScope.launch {
            _syncToast.value = "Uploading $fileName…"
            _syncToast.value = repository.uploadManual(bytes, fileName).fold({ it }, { it.message ?: "Upload failed" })
            refreshManualStatus()
        }
    }

    fun uploadEquipmentDocFile(bytes: ByteArray, fileName: String, mime: String, docId: Long?, itemCollection: String?, itemId: Long?, manualId: Long?) {
        viewModelScope.launch {
            _syncToast.value = "Uploading $fileName…"
            _syncToast.value = repository.uploadEquipmentDocFile(bytes, fileName, mime, docId, itemCollection, itemId, manualId)
                .fold({ "File saved" }, { it.message ?: "Upload failed" })
        }
    }

    fun reindexManual(id: Long) {
        viewModelScope.launch {
            _syncToast.value = repository.reindexManual(id).fold({ "The Hub is reading the manual again" }, { it.message ?: "Failed" })
            refreshManualStatus()
        }
    }

    fun saveManualFields(id: Long, fields: JSONObject) {
        viewModelScope.launch { repository.patchRecordOfflineFirst(ReadyCollections.MANUALS, id, fields) }
    }

    fun deleteManual(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.MANUALS, id) }
    }

    fun saveEquipmentDoc(id: Long?, doc: com.example.data.model.ReadyEquipmentDoc) {
        if (doc.name.isBlank()) return
        viewModelScope.launch {
            if (id == null) repository.createRecordOfflineFirst(ReadyCollections.EQUIPMENT_DOCS, doc.toJson())
            else repository.patchRecordOfflineFirst(ReadyCollections.EQUIPMENT_DOCS, id, doc.toJson())
        }
    }

    fun deleteEquipmentDoc(id: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.EQUIPMENT_DOCS, id) }
    }

    // ---------------- Custom templates ----------------

    fun saveListAsTemplate(listId: Long) {
        viewModelScope.launch {
            _syncToast.value = if (repository.saveListAsTemplate(listId) != null) "Saved as a template" else "Could not save the template"
        }
    }

    fun saveScenarioAsTemplate(scenarioId: Long) {
        viewModelScope.launch {
            _syncToast.value = if (repository.saveScenarioAsTemplate(scenarioId) != null) "Saved as a template" else "Could not save the template"
        }
    }

    fun setTemplateHidden(entry: com.example.data.local.TemplateEntry, hidden: Boolean) {
        viewModelScope.launch { repository.setTemplateHidden(entry, hidden) }
    }

    /** Reset a changed built-in, or delete a template of your own. */
    fun deleteCustomTemplate(customId: Long) {
        viewModelScope.launch { repository.deleteRecordOfflineFirst(ReadyCollections.CUSTOM_TEMPLATES, customId) }
    }

    // ---------------- offline map ----------------

    val people: StateFlow<List<com.example.data.repository.PersonPosition>> = repository.people
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val peopleError: StateFlow<String> = repository.peopleError
    val positionSharing: StateFlow<com.example.data.local.PositionSharing> = themePreferences.positionSharing
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.local.PositionSharing())

    /** While the map is on screen: keeps everyone's position up to date. Runs until cancelled. */
    suspend fun followPeople() {
        while (true) {
            if (serverConfig.value.isConfigured) repository.refreshPeople()
            kotlinx.coroutines.delay(4000)
        }
    }

    fun startPositionSharing(name: String) {
        viewModelScope.launch { repository.startPositionSharing(name) }
    }

    /** The name others see, in messages and on the map. */
    fun setMyName(name: String) { viewModelScope.launch { messagesActions.setName(name) } }

    fun stopPositionSharing() {
        viewModelScope.launch { repository.stopPositionSharing() }
    }

    val familySharing: StateFlow<com.example.data.local.FamilySharing> = themePreferences.familySharing
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.local.FamilySharing())

    fun setFamilySharing(on: Boolean) { repository.setFamilySharing(on) }

    val messaging: StateFlow<com.example.data.local.MessagingSettings> = themePreferences.messaging
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), com.example.data.local.MessagingSettings())

    fun setPositionRoute(route: com.example.data.repository.Route) {
        viewModelScope.launch { themePreferences.setPositionRoute(route) }
    }

    fun setHandheldPositions(on: Boolean) {
        viewModelScope.launch { themePreferences.setHandheldPositions(on); if (!on) repository.messenger.stopHandheldPosition() }
    }

    fun sendPositionByHandheld() {
        viewModelScope.launch { repository.sendPositionByHandheld().onSuccess { postToast("Your position is on its way by handheld radio") }.onFailure { postToast(it.message ?: "Your position was not sent") } }
    }

    fun sendPositionNow() {
        viewModelScope.launch { repository.sendPositionNow().onSuccess { postToast("Your position is on its way by radio") }.onFailure { postToast(it.message ?: "Your position was not sent") } }
    }

    // ---------------- messages ----------------

    val messenger get() = repository.messenger
    /** Conversations with something unread, the latest first. Channels of strangers on the radio and the public chat of Bitchat do not count. */
    val unreadChats: StateFlow<List<com.example.data.local.ChatInfo>> = repository.messenger.chats
        .map { all -> all.filter { it.unread > 0 && !com.example.data.repository.Chats.crowd(it.chat) }.sortedByDescending { it.last?.time ?: 0L } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val messagesActions = com.example.ui.screens.MessagesActions(
        setName = { val old = themePreferences.getMessaging().name; themePreferences.setMessagingName(it); repository.messenger.renamed(old, it); repository.messenger.kick(); repository.messenger.refresh() },
        setRadio = { address, name -> themePreferences.setRadio(address, name); repository.messenger.kick() },
        setRoute = { themePreferences.setMessageRoute(it) },
        setHandheld = { address, name -> if (address.isEmpty()) repository.messenger.stopHandheldPosition(); themePreferences.setHandheld(address, name); repository.messenger.handheldChanged() },
        setCallSign = { themePreferences.setCallSign(it); repository.messenger.handheldChanged() },
        setDigipeat = { themePreferences.setDigipeat(it) },
        setHandheldPositions = { setHandheldPositions(it) },
        // Those who heard the position on the channel used until now are told first.
        setFrs = { if (it && themePreferences.getMessaging().packetPositions) repository.messenger.stopHandheldPosition(); themePreferences.setFrs(it); repository.messenger.handheldChanged() },
        sendPositionByHandheld = ::sendPositionByHandheld,
        setNearRelay = { themePreferences.setNearRelay(it) },
        setNearFiles = { themePreferences.setNearFiles(it) },
        setNearby = { bluetooth, wifi -> themePreferences.setNearby(bluetooth, wifi); repository.messenger.nearbyChanged() },
        setBitchat = { themePreferences.setBitchat(it); repository.messenger.bitchatChanged() },
        setBitName = { themePreferences.setBitName(it); repository.messenger.bitchat.wake() },
        onToast = ::postToast
    )

    val hubMaps: StateFlow<List<FieldsteadRepository.HubMap>> = repository.hubMaps
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Nearby phones as a source of maps and documents. */
    val nearSources get() = repository.nearSources
    /** Maps that only phones nearby have. */
    val nearMaps: StateFlow<List<FieldsteadRepository.HubMap>> get() = repository.nearMaps

    /** Copies a map or a book of a nearby phone to this one's library. */
    fun saveFromNear(print: String) {
        val item = nearSources.items.value.firstOrNull { it.print == print } ?: return postToast("The phone that has it is out of reach.")
        try { library.saveFromNear(item); postToast("Getting “${item.about.title}”. It will be in the Library.") } catch (e: Exception) { postToast(e.message ?: "That did not work") }
    }

    fun refreshHubMaps() {
        viewModelScope.launch { repository.refreshLocalMaps() }
        viewModelScope.launch { repository.refreshHubMaps() }
        viewModelScope.launch { repository.refreshHubTiles() }
    }

    /** What the Hub has of each online map: what was saved in browsers. */
    val hubTiles: StateFlow<Map<String, com.example.data.repository.HubTiles.Status>> = repository.hubTiles
    fun hubHasTile(source: String, z: Int, x: Int, y: Int): Boolean = repository.hubHasTile(source, z, x, y)

    /** What phones nearby have saved of each online map and this one has not. */
    val nearTiles: StateFlow<Map<String, com.example.data.repository.TileList.Status>> = repository.nearTiles
    fun refreshNearTiles() { viewModelScope.launch { repository.refreshNearTiles() } }

    /** Copies all that the Hub and phones nearby have saved of an online map to this phone. */
    fun copyHubTiles(source: String, onProgress: (Int, Int) -> Unit) {
        viewModelScope.launch {
            var total = 0
            runCatching { repository.copySavedTiles(source) { done, all -> total = all; onProgress(done, all) } }
                .onSuccess { (saved, near) -> postToast(if (saved == 0) "All that is saved of this map elsewhere is already on this phone" else "Copied $saved map tiles${fromPhones(saved, near)}. They work offline.") }
                .onFailure { postToast("${it.message ?: "The copy stopped"}. What came is kept: copy again to get the rest.") }
            onProgress(total, total)
        }
    }

    /** Where [saved] tiles came from, when phones nearby gave some. */
    private fun fromPhones(saved: Int, near: Int) = if (near == 0) "" else if (near >= saved) " from phones nearby" else ", $near of them from phones nearby"

    /** MBTiles files added on this phone. */
    val localMaps: StateFlow<List<FieldsteadRepository.HubMap>> = repository.localMaps

    /** Adds an .mbtiles file from the phone; calls back with the new map, or toasts why it could not be used. */
    fun importLocalMap(uri: android.net.Uri, displayName: String?, onAdded: (FieldsteadRepository.HubMap) -> Unit) {
        viewModelScope.launch {
            postToast("Adding map…")
            repository.importLocalMap(uri, displayName)
                .onSuccess { postToast("Added map \"${it.name}\""); onAdded(it) }
                .onFailure { postToast(it.message ?: "Could not add the map") }
        }
    }

    fun deleteLocalMap(id: Long) {
        viewModelScope.launch { repository.deleteLocalMap(id); postToast("Map removed from this phone") }
    }

    suspend fun mapTile(source: String, z: Int, x: Int, y: Int, fetch: Boolean = true): ByteArray? = repository.mapTile(source, z, x, y, fetch)

    fun mapTileCacheBytes(): Long = repository.mapTileCacheBytes()

    fun isMapTileCached(source: String, z: Int, x: Int, y: Int): Boolean = repository.isMapTileCached(source, z, x, y)

    /** Space used by saved online and Hub map tiles (browsed or saved on purpose). */
    suspend fun mapTileCacheSize(): Long = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repository.mapTileCacheBytes() }

    /** Deletes saved online and Hub map tiles; map files added on the phone are kept. */
    suspend fun clearMapTilesNow() {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { repository.clearMapTileCache() }
        postToast("Saved map tiles cleared")
    }

    fun clearMapTileCache() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { repository.clearMapTileCache(); postToast("Map cache cleared") }
    }

    /** Saves every tile of an area for offline use (capped; the map services forbid bulk downloads). */
    fun downloadMapArea(source: String, tiles: List<Triple<Int, Int, Int>>, onProgress: (Int, Int) -> Unit) {
        viewModelScope.launch {
            val (saved, refused, near) = repository.saveMapTiles(source, tiles) { done ->
                if (done % 10 == 0 || done == tiles.size) onProgress(done, tiles.size)
            }
            if (refused) onProgress(tiles.size, tiles.size) // stopped early: nothing more is coming
            val missing = tiles.size - saved
            postToast(
                if (refused && missing > 0) "Saved $saved map tiles, then stopped: the map service is refusing more for now. Wait a few hours, then save the area again to get the rest."
                else if (missing == 0) "Saved $saved map tiles for offline use${fromPhones(saved, near)}"
                else "Saved $saved map tiles; $missing could not be downloaded. Save the area again to retry them."
            )
        }
    }

    suspend fun openHubMapPdf(map: FieldsteadRepository.HubMap): Result<java.io.File> = repository.openHubMapPdf(map)

    fun createMeetingPointAt(name: String, kind: String, address: String, lat: Double, lon: Double) {
        viewModelScope.launch {
            repository.createRecordOfflineFirst(
                ReadyCollections.MEETING_POINTS,
                JSONObject().put("name", name.trim()).put("kind", ReadyEnums.meetingKind(kind))
                    .put("address", address.trim()).put("lat", lat).put("lon", lon)
            )
            postToast("Meeting point added")
        }
    }

    /** Edits a meeting point from the map: name, kind, address, notes and where it is (null = no location). */
    fun updateMeetingPointPlace(id: Long, name: String, kind: String, address: String, notes: String, lat: Double?, lon: Double?) {
        viewModelScope.launch {
            repository.patchRecordOfflineFirst(
                ReadyCollections.MEETING_POINTS,
                id,
                JSONObject().put("name", name.trim()).put("kind", ReadyEnums.meetingKind(kind.ifBlank { "neighborhood" }))
                    .put("address", address.trim()).put("notes", notes.trim())
                    .put("lat", lat ?: JSONObject.NULL).put("lon", lon ?: JSONObject.NULL)
            )
            postToast("Meeting point saved")
        }
    }

    suspend fun geocode(query: String) = repository.geocode(query)

    fun setHomeLocation(lat: Double, lon: Double) {
        savePlanSettings(JSONObject().put("home_lat", lat).put("home_lon", lon), toast = "Home location set")
    }
}
