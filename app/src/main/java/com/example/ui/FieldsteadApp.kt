package com.example.ui

import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.example.R
import com.example.data.repository.GeneratorRuns
import com.example.data.local.CustomizeSettings
import com.example.data.local.EmergencyBinderPayload
import com.example.data.local.HouseholdSettings
import com.example.data.model.InventoryStatus
import com.example.data.model.ReadyDashboardMetrics
import com.example.ui.components.ReadyBadge
import com.example.ui.components.ReadyIconTile
import com.example.ui.components.readyAmbientBackground
import com.example.ui.components.ReadyTone
import com.example.ui.components.SyncStatusBadge
import com.example.ui.screens.ActivityHistoryScreen
import com.example.ui.screens.EquipmentOption
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.ManualsScreen
import com.example.ui.screens.CustomizeDataScreen
import com.example.ui.screens.AssistantScreen
import com.example.ui.screens.ChecklistDetailScreen
import com.example.ui.screens.ChecklistsScreen
import com.example.ui.screens.CommsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.DocumentsCashScreen
import com.example.ui.screens.FieldToolsScreen
import com.example.ui.screens.GlobalSearchScreen
import com.example.ui.screens.GuideDetailScreen
import com.example.ui.screens.HouseholdScreen
import com.example.ui.screens.HubScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.PowerScreen
import com.example.ui.screens.ScenarioDetailScreen
import com.example.ui.screens.ServerSettingsScreen
import com.example.ui.screens.ShoppingScreen
import com.example.ui.screens.SkillsScreen
import com.example.ui.screens.SyncConflictsScreen
import com.example.ui.screens.VaultScreen
import com.example.ui.screens.TasksScreen
import com.example.ui.screens.VehiclesRoutesScreen
import com.example.security.ReadyBiometricLock
import com.example.security.VaultLockGateScreen
import com.example.ui.screens.PhoneTransferDialogs
import com.example.ui.theme.LocalFieldsteadStatusColors
import com.example.ui.theme.ReadyAiGradientEnd
import com.example.ui.theme.ReadyAiGradientStart
import com.example.ui.theme.ReadyAiInk
import com.example.ui.theme.SpaceGroteskFontFamily
import com.example.widget.ReadyWidgetUpdater

const val ROUTE_DASHBOARD = "dashboard"
const val ROUTE_INVENTORY = "inventory"
const val ROUTE_CHECKLISTS = "checklists"
const val ROUTE_SCENARIOS = "scenarios"
const val ROUTE_MORE = "more"
const val ROUTE_ASSISTANT = "assistant"
const val ROUTE_GUIDE_DETAIL = "guide_detail/{guideId}"
const val ROUTE_CHECKLIST_DETAIL = "checklist_detail/{checklistId}"
const val ROUTE_SCENARIO_DETAIL = "scenario_detail/{scenarioId}"
const val ROUTE_SERVER_SETTINGS = "server_settings"
const val ROUTE_SYNC_CONFLICTS = "sync_conflicts"
const val ROUTE_TASKS = "tasks"
const val ROUTE_COMMS = "comms"
const val ROUTE_HOUSEHOLD = "household"
const val ROUTE_DOCS_CASH = "docs_cash"
const val ROUTE_POWER = "power"
const val ROUTE_VEHICLES_ROUTES = "vehicles_routes"
const val ROUTE_GLOBAL_SEARCH = "global_search"
const val ROUTE_ACTIVITY_HISTORY = "activity_history"
const val ROUTE_SKILLS = "skills"
const val ROUTE_SHOPPING = "shopping"
const val ROUTE_FIELD_TOOLS = "field_tools"
const val ROUTE_MANUALS = "manuals"
const val ROUTE_LIBRARY = "library"
const val ROUTE_SHARE = "share_nearby"
const val ROUTE_STAND_IN = "stand_in"
const val ROUTE_APP_UPDATE = "app_update"
const val ROUTE_VAULT = "vault"
const val ROUTE_ALERTS = "alerts"
const val ROUTE_MAPS = "maps"
const val ROUTE_MESSAGES = "messages"
const val ROUTE_RECOVERY = "recovery"
const val ROUTE_CUSTOMIZE_DATA = "customize_data"

private val PrimaryTabRoutes = setOf(
    ROUTE_DASHBOARD,
    ROUTE_INVENTORY,
    ROUTE_CHECKLISTS,
    ROUTE_SCENARIOS,
    ROUTE_MORE
)

@Composable
fun FieldsteadApp(
    viewModel: FieldsteadViewModel,
    pendingRoute: String? = null,
    onConsumePendingRoute: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navController = rememberNavController()
    LaunchedEffect(lifecycleOwner, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { launch { viewModel.standInPhones.follow() }; viewModel.followHub() }
    }
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = backStackEntry?.destination?.route?.substringBefore('?') ?: ROUTE_DASHBOARD
    val snackbarHostState = remember { SnackbarHostState() }

    val isLargeReaderText by viewModel.isLargeReaderText.collectAsStateWithLifecycle()
    val customizeSettings by viewModel.customizeSettings.collectAsStateWithLifecycle()
    val householdSettings by viewModel.householdSettings.collectAsStateWithLifecycle()
    // A place another screen asked the offline map to show ("Open map" on a waypoint or meeting point).
    var mapFocus by remember { mutableStateOf<com.example.ui.screens.MapFocus?>(null) }
    // A place on its way from the map to a new message, and whether the map was opened from a message to choose one.
    var placeToSend by remember { mutableStateOf<com.example.data.repository.SharedPlace?>(null) }
    var choosingPlace by rememberSaveable { mutableStateOf(false) }
    val reminderSettings by viewModel.reminderSettings.collectAsStateWithLifecycle()
    val vaultLockSettings by viewModel.vaultLockSettings.collectAsStateWithLifecycle()
    val aiConfig by viewModel.aiConfig.collectAsStateWithLifecycle()
    val hubAiStatus by viewModel.hubAiStatus.collectAsStateWithLifecycle()
    val serverConfig by viewModel.serverConfig.collectAsStateWithLifecycle()
    val syncStatus by viewModel.syncStatus.collectAsStateWithLifecycle()
    val pendingMutations by viewModel.pendingMutations.collectAsStateWithLifecycle()
    val syncConflicts by viewModel.syncConflicts.collectAsStateWithLifecycle()
    // Null until the plan has loaded from the phone's database, so the dashboard never shows placeholder zeros.
    val loadedMetrics by viewModel.readyMetrics.collectAsStateWithLifecycle()
    val metrics = loadedMetrics ?: ReadyDashboardMetrics.EMPTY
    val unreadChats by viewModel.unreadChats.collectAsStateWithLifecycle()
    val hubAlerts by viewModel.hubAlerts.collectAsStateWithLifecycle()
    val customTemplates by viewModel.customTemplates.collectAsStateWithLifecycle()
    val guides by viewModel.guides.collectAsStateWithLifecycle()
    val referenceCards by viewModel.referenceCards.collectAsStateWithLifecycle()
    val inventoryItems by viewModel.inventoryItems.collectAsStateWithLifecycle()
    val inventoryCategories by viewModel.inventoryCategories.collectAsStateWithLifecycle()
    val lists by viewModel.listsWithItems.collectAsStateWithLifecycle()
    val scenarios by viewModel.scenariosWithSteps.collectAsStateWithLifecycle()
    val crisisLog by viewModel.crisisLog.collectAsStateWithLifecycle()
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val meetingPoints by viewModel.meetingPoints.collectAsStateWithLifecycle()
    val radioChannels by viewModel.radioChannels.collectAsStateWithLifecycle()
    val members by viewModel.members.collectAsStateWithLifecycle()
    val planSettings by viewModel.planSettings.collectAsStateWithLifecycle()
    val medications by viewModel.medications.collectAsStateWithLifecycle()
    val documents by viewModel.documents.collectAsStateWithLifecycle()
    val cashStashes by viewModel.cashStashes.collectAsStateWithLifecycle()
    val skills by viewModel.skills.collectAsStateWithLifecycle()
    val powerDevices by viewModel.powerDevices.collectAsStateWithLifecycle()
    val powerStations by viewModel.powerStations.collectAsStateWithLifecycle()
    val generators by viewModel.generators.collectAsStateWithLifecycle()
    val powerLoads by viewModel.powerLoads.collectAsStateWithLifecycle()
    val vehicles by viewModel.vehicles.collectAsStateWithLifecycle()
    val waypoints by viewModel.waypoints.collectAsStateWithLifecycle()
    val recordHistory by viewModel.recordHistory.collectAsStateWithLifecycle()
    val documentAttachments by viewModel.documentAttachments.collectAsStateWithLifecycle()
    val quickFilter by viewModel.inventoryQuickFilter.collectAsStateWithLifecycle()
    val categoryPreselect by viewModel.inventoryCategoryPreselect.collectAsStateWithLifecycle()
    val aiChats by viewModel.aiChats.collectAsStateWithLifecycle()
    val activeAiChatId by viewModel.activeAiChatId.collectAsStateWithLifecycle()
    val unreadAiChats by viewModel.unreadAiChats.collectAsStateWithLifecycle()
    val hubKnowsAiInstructions by viewModel.hubKnowsAiInstructions.collectAsStateWithLifecycle()
    val activeAiMessages by viewModel.activeAiMessages.collectAsStateWithLifecycle()
    val liveAssistantTurn by viewModel.liveAssistantTurn.collectAsStateWithLifecycle()
    val liveTurnsByChat by viewModel.liveTurnsByChat.collectAsStateWithLifecycle()
    val syncToast by viewModel.syncToast.collectAsStateWithLifecycle()

    val binderPayload = remember(
        householdSettings, contacts, meetingPoints, radioChannels, members, medications,
        scenarios, documents, cashStashes, powerStations, generators, vehicles, waypoints, planSettings, crisisLog
    ) {
        EmergencyBinderPayload(
            household = householdSettings,
            contacts = contacts,
            meetingPoints = meetingPoints,
            radioChannels = radioChannels,
            members = members,
            medications = medications,
            scenarios = scenarios,
            documents = documents,
            cashStashes = cashStashes,
            powerStations = powerStations,
            generators = generators,
            vehicles = vehicles,
            waypoints = waypoints,
            plan = planSettings,
            crisisLog = crisisLog
        )
    }

    var pendingAssistantPrompt by remember { mutableStateOf<String?>(null) }
    var libraryKey by remember { mutableStateOf<String?>(null) }
    var isVaultUnlocked by remember { mutableStateOf(false) }
    // The Hub's vault has its own lock, so opening it needs no other check. This one is for returning while it is still open.
    var hubVaultChecked by remember { mutableStateOf(false) }

    // Auto-relock sensitive vault whenever app moves to background
    DisposableEffect(lifecycleOwner, vaultLockSettings.enabled) {
        var awayForPhoto = false
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) viewModel.vaultAway()
            if (event == Lifecycle.Event.ON_START) viewModel.vaultBack()
            val left = event == Lifecycle.Event.ON_STOP && !com.example.ui.components.PhotoTrip.isOn()
            // Back from the camera, but after too long.
            val backLate = event == Lifecycle.Event.ON_START && awayForPhoto && !com.example.ui.components.PhotoTrip.isOn()
            awayForPhoto = event == Lifecycle.Event.ON_STOP && !left
            if ((left || backLate) && vaultLockSettings.enabled) {
                isVaultUnlocked = false
                hubVaultChecked = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Keep Home Screen Readiness Widget updated automatically
    LaunchedEffect(loadedMetrics, householdSettings.householdName, scenarios) {
        val m = loadedMetrics ?: return@LaunchedEffect
        val activeSc = scenarios.firstOrNull { it.scenario.active }?.scenario
        ReadyWidgetUpdater.updateFromMetrics(
            context = context,
            householdName = householdSettings.householdName,
            metrics = m,
            activeScenarioName = activeSc?.name,
            activeScenarioId = activeSc?.id
        )
    }

    // Handle deep-link navigation from Home Screen Widget or Offline Reminders
    // Only once the app is unlocked: until then there are no pages to go to.
    val appLocked = vaultLockSettings.enabled && vaultLockSettings.lockEntireApp && !isVaultUnlocked
    LaunchedEffect(pendingRoute, appLocked) {
        val target = pendingRoute
        if (!target.isNullOrBlank() && !appLocked) {
            // Any app can start this one, with any route.
            runCatching { navController.navigate(target) { launchSingleTop = true } }
            onConsumePendingRoute()
        }
    }

    LaunchedEffect(syncToast) {
        val msg = syncToast
        if (!msg.isNullOrBlank()) {
            snackbarHostState.showSnackbar(msg, duration = if (msg.length > 60) androidx.compose.material3.SnackbarDuration.Long else androidx.compose.material3.SnackbarDuration.Short)
            viewModel.clearSyncToast()
        }
    }

    // Registered before the lock screen below: the app locks while Android's file picker is open.
    val phoneExportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { viewModel.exportPhoneData(it) }
    var vaultExport by remember { mutableStateOf<com.example.data.local.VaultFile?>(null) }
    val vaultExportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri ->
        vaultExport?.let { f -> if (uri != null) viewModel.exportVaultFile(f, uri) }
        vaultExport = null
    }
    val phoneImportPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { viewModel.askPhoneImport(it) }

    if (appLocked) {
        VaultLockGateScreen(
            title = "Ready is Locked",
            subtitle = "Authenticate with biometrics or your device PIN to open your preparedness plans.",
            onUnlocked = { isVaultUnlocked = true }
        )
        return
    }

    /** Does something the vault lock protects, after a check when it is closed. A phone that lost its screen lock can't check. */
    fun afterUnlock(title: String, subtitle: String, action: () -> Unit) {
        val activity = ReadyBiometricLock.findFragmentActivity(context)
        if (vaultLockSettings.enabled && !isVaultUnlocked && activity != null && ReadyBiometricLock.isDeviceAuthenticationAvailable(context)) {
            ReadyBiometricLock.promptUnlock(activity, title, subtitle, onSuccess = action, onError = { viewModel.postToast(it) })
        } else action()
    }

    val phoneTransfer by viewModel.phoneTransfer.collectAsStateWithLifecycle()
    PhoneTransferDialogs(
        state = phoneTransfer,
        onExport = { password ->
            viewModel.setPhoneExportPassword(password)
            phoneExportPicker.launch("ready_phone_${com.example.data.model.ReadyDateUtil.todayIso()}.ready-phone")
        },
        onImport = viewModel::importPhoneData,
        onSync = viewModel::syncNow,
        onCancel = viewModel::cancelPhoneTransfer,
        onDismiss = viewModel::closePhoneTransfer
    )

    /**
     * Opens one of the main pages above the dashboard. A main page left directly keeps its state for the next visit.
     * Pages opened on top of it are not kept: restoring them would show the last of them instead of the page asked for.
     */
    fun navigateTopLevel(route: String) {
        val start = navController.graph.findStartDestination()
        if (route == ROUTE_DASHBOARD) {
            navController.popBackStack(start.id, inclusive = false)
            return
        }
        val keepState = currentRoute in PrimaryTabRoutes &&
            navController.previousBackStackEntry?.destination?.id == start.id
        navController.navigate(route) {
            popUpTo(start.id) { saveState = keepState }
            launchSingleTop = true
            restoreState = true
        }
    }

    fun openAssistant(prompt: String? = null) {
        if (!prompt.isNullOrBlank()) {
            pendingAssistantPrompt = prompt
        }
        if (currentRoute != ROUTE_ASSISTANT) {
            navController.navigate(ROUTE_ASSISTANT) {
                launchSingleTop = true
            }
        }
    }

    /** Opens a page picked in the menu: the More page on a phone, the sidebar on a tablet. */
    fun openFromMenu(route: String) {
        when (route) {
            ROUTE_ASSISTANT -> openAssistant()
            ROUTE_DASHBOARD, ROUTE_INVENTORY, ROUTE_CHECKLISTS -> navigateTopLevel(route)
            else -> navController.navigate(route) { launchSingleTop = true }
        }
    }

    fun openSyncStatus() {
        val route = if (syncStatus.conflictCount > 0) ROUTE_SYNC_CONFLICTS else ROUTE_SERVER_SETTINGS
        navController.navigate(route) { launchSingleTop = true }
    }

    fun navigateByAreaRoute(routeKey: String) {
        when (routeKey) {
            "dashboard" -> navigateTopLevel(ROUTE_DASHBOARD)
            "supplies" -> navigateTopLevel(ROUTE_INVENTORY)
            "supplies_water", "supplies_food", "supplies_low", "supplies_expiring" -> {
                viewModel.setInventoryQuickFilter(
                    when (routeKey) {
                        "supplies_low" -> InventoryQuickFilter.LOW_STOCK
                        "supplies_expiring" -> InventoryQuickFilter.EXPIRING
                        else -> InventoryQuickFilter.ALL
                    }
                )
                viewModel.setInventoryCategoryPreselect(
                    when (routeKey) { "supplies_water" -> "water"; "supplies_food" -> "food"; else -> null }?.let { com.example.data.model.ReadyChoices.current.categoryFor(it) } ?: "ALL"
                )
                navigateTopLevel(ROUTE_INVENTORY)
            }
            "checklists" -> navigateTopLevel(ROUTE_CHECKLISTS)
            "scenarios" -> navController.navigate(ROUTE_SCENARIOS) { launchSingleTop = true }
            "documents", "cash" -> navController.navigate(ROUTE_DOCS_CASH) { launchSingleTop = true }
            "comms" -> navController.navigate(ROUTE_COMMS) { launchSingleTop = true }
            "power" -> navController.navigate(ROUTE_POWER) { launchSingleTop = true }
            "vehicles" -> navController.navigate(ROUTE_VEHICLES_ROUTES) { launchSingleTop = true }
            "tasks" -> navController.navigate(ROUTE_TASKS) { launchSingleTop = true }
            "skills" -> navController.navigate(ROUTE_SKILLS) { launchSingleTop = true }
            "household" -> navController.navigate(ROUTE_HOUSEHOLD) { launchSingleTop = true }
            "shopping" -> navController.navigate(ROUTE_SHOPPING) { launchSingleTop = true }
            "tools" -> navController.navigate(ROUTE_FIELD_TOOLS) { launchSingleTop = true }
            "manuals" -> navController.navigate(ROUTE_MANUALS) { launchSingleTop = true }
            "library" -> navController.navigate(ROUTE_LIBRARY) { launchSingleTop = true }
            "recovery" -> navController.navigate(ROUTE_RECOVERY) { launchSingleTop = true }
            "vault" -> navController.navigate(ROUTE_VAULT) { launchSingleTop = true }
            "maps" -> navController.navigate(ROUTE_MAPS) { launchSingleTop = true }
            "alerts" -> navController.navigate(ROUTE_ALERTS) { launchSingleTop = true }
            "settings" -> navController.navigate(ROUTE_SERVER_SETTINGS) { launchSingleTop = true }
            else -> navigateTopLevel(ROUTE_DASHBOARD)
        }
    }

    val isPrimaryChrome = currentRoute in PrimaryTabRoutes
    val topBarTitle = when (currentRoute) {
        ROUTE_DASHBOARD -> "Ready"
        ROUTE_INVENTORY -> "Supplies"
        ROUTE_CHECKLISTS -> "Lists & kits"
        ROUTE_SCENARIOS -> "Scenarios"
        ROUTE_MORE -> "More"
        else -> "Ready"
    }

    val menuCounts = ReadyMenuCounts(
        scenarios = scenarios.size,
        members = members.size,
        medications = medications.size,
        contacts = contacts.size,
        radioChannels = radioChannels.size,
        vehicles = vehicles.size,
        waypoints = waypoints.size,
        expiredSupplies = inventoryItems.count { it.status() == InventoryStatus.EXPIRED },
        documents = documents.size,
        cashStashes = cashStashes.size,
        alerts = hubAlerts?.unread ?: 0,
        power = powerStations.size + generators.size + powerLoads.size + powerDevices.size,
        openTasks = tasks.count { !it.done },
        overdueTasks = tasks.count { it.isOverdue },
        skills = skills.size,
        history = recordHistory.size,
        messages = unreadChats.sumOf { it.unread },
        updates = if (viewModel.updateWaiting.collectAsStateWithLifecycle().value) 1 else 0
    )

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val useSidebar = maxWidth >= 700.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                if (isPrimaryChrome && !useSidebar) {
                    ReadyMobileTopBar(
                        title = topBarTitle,
                        syncStatus = syncStatus,
                        showAssistant = customizeSettings.showAssistant,
                        onOpenSearch = {
                            navController.navigate(ROUTE_GLOBAL_SEARCH) { launchSingleTop = true }
                        },
                        onOpenSyncSettings = ::openSyncStatus,
                        onOpenAssistant = { openAssistant() }
                    )
                }
            },
            bottomBar = {
                if (isPrimaryChrome && !useSidebar) {
                    ReadyMobileBottomTabBar(
                        currentRoute = currentRoute,
                        showAssistant = customizeSettings.showAssistant,
                        alerts = menuCounts.alerts,
                        messages = menuCounts.messages,
                        onSelectHome = { navigateTopLevel(ROUTE_DASHBOARD) },
                        onSelectSupplies = { navigateTopLevel(ROUTE_INVENTORY) },
                        onOpenAssistant = { openAssistant() },
                        onSelectLists = { navigateTopLevel(ROUTE_CHECKLISTS) },
                        onSelectMore = { navigateTopLevel(ROUTE_MORE) }
                    )
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useSidebar) {
                    ReadyDesktopSidebar(
                        householdSettings = householdSettings,
                        customizeSettings = customizeSettings,
                        currentRoute = currentRoute,
                        menuCounts = menuCounts,
                        syncStatus = syncStatus,
                        onNavigate = ::openFromMenu,
                        onOpenSyncStatus = ::openSyncStatus
                    )
                }

                Box(modifier = Modifier.weight(1f)) {
                    androidx.compose.runtime.CompositionLocalProvider(
                        com.example.ui.screens.LocalOpenInAppMap provides { focus ->
                            mapFocus = focus
                            navController.navigate(ROUTE_MAPS) { launchSingleTop = true }
                        },
                        com.example.ui.components.LocalHubPhotos provides viewModel.photos
                    ) {
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_DASHBOARD
                    ) {
                        composable(ROUTE_DASHBOARD) {
                            val dashboardMetrics = loadedMetrics
                            if (dashboardMetrics == null) {
                                // A blank background for the moment the local plan takes to load, instead of 0% figures.
                                Box(Modifier.fillMaxSize().readyAmbientBackground())
                                return@composable
                            }
                            val update by viewModel.appUpdater.state.collectAsStateWithLifecycle()
                            DashboardScreen(
                                planSettings = planSettings,
                                quietAlertsText = hubAlerts?.quietText(home = planSettings.officialAlerts != "off" && planSettings.homeLat != null && planSettings.homeLon != null),
                                onReadAlert = { viewModel.setAlertRead(it, true) },
                                updateCard = update.available?.takeIf { !update.hidden }?.let {
                                    { com.example.ui.screens.AppUpdateCard(it.version, { navController.navigate(ROUTE_APP_UPDATE) { launchSingleTop = true } }, viewModel.appUpdater::hide) }
                                },
                                unreadChats = unreadChats,
                                onOpenChat = { chat -> navController.navigate("$ROUTE_MESSAGES?chat=${android.net.Uri.encode(chat)}") { launchSingleTop = true } },
                                householdSettings = householdSettings,
                                customizeSettings = customizeSettings,
                                metrics = dashboardMetrics,
                                syncStatus = syncStatus,
                                scenarios = scenarios,
                                onAskAssistant = { prompt -> openAssistant(prompt) },
                                onAddShortfallsToShopping = {
                                    viewModel.addShortfallsToShopping { added ->
                                        if (added > 0) navController.navigate(ROUTE_SHOPPING)
                                    }
                                },
                                onOpenSyncSettings = { navController.navigate(ROUTE_SERVER_SETTINGS) },
                                onOpenSyncConflicts = { navController.navigate(ROUTE_SYNC_CONFLICTS) { launchSingleTop = true } },
                                onSyncNow = viewModel::syncNow,
                                onNavigateRoute = ::navigateByAreaRoute,
                                onNavigateSupplies = { filter, cat ->
                                    viewModel.setInventoryQuickFilter(filter)
                                    viewModel.setInventoryCategoryPreselect(cat ?: "ALL")
                                    navigateTopLevel(ROUTE_INVENTORY)
                                },
                                onOpenScenario = { scenarioId ->
                                    navController.navigate("scenario_detail/$scenarioId")
                                }
                            )
                        }

                        composable(ROUTE_INVENTORY) {
                            InventoryScreen(
                                items = inventoryItems,
                                categories = inventoryCategories,
                                quickFilter = quickFilter,
                                onQuickFilterChange = viewModel::setInventoryQuickFilter,
                                onAdjustQuantity = viewModel::adjustInventoryQuantity,
                                onSaveItem = viewModel::saveInventoryItem,
                                onDeleteItem = viewModel::deleteInventoryItem,
                                preselectedCategory = categoryPreselect,
                                onConsumePreselect = { viewModel.setInventoryCategoryPreselect(null) }
                            )
                        }

                        composable(ROUTE_CHECKLISTS) {
                            ChecklistsScreen(
                                lists = lists,
                                scenarios = scenarios,
                                onOpenList = { listId ->
                                    navController.navigate("checklist_detail/$listId")
                                },
                                onCreateList = { name, kind, desc, location ->
                                    viewModel.createList(name, kind, desc, location) { newId ->
                                        navController.navigate("checklist_detail/$newId")
                                    }
                                },
                                onApplyKitTemplate = { tpl ->
                                    viewModel.applyKitTemplate(tpl) { newId ->
                                        navController.navigate("checklist_detail/$newId")
                                    }
                                },
                                onOpenScenario = { scenarioId ->
                                    navController.navigate("scenario_detail/$scenarioId")
                                },
                                onCreateScenario = { name, category, strategy, days, desc, triggers ->
                                    viewModel.createScenario(name, category, strategy, days, desc, triggers) { newId ->
                                        navController.navigate("scenario_detail/$newId")
                                    }
                                },
                                onApplyScenarioTemplate = { tpl ->
                                    viewModel.applyScenarioTemplate(tpl) { newId ->
                                        navController.navigate("scenario_detail/$newId")
                                    }
                                },
                                onOpenRecovery = { navController.navigate(ROUTE_RECOVERY) { launchSingleTop = true } },
                                stayOrGo = { com.example.ui.screens.StayOrGoCard(planSettings.go, meetingPoints, onSave = { viewModel.savePlanSettings(it) }, onOpenComms = { navController.navigate(ROUTE_COMMS) { launchSingleTop = true } }) },
                                initialTab = 0,
                                kitTemplates = com.example.data.local.ReadyTemplateCatalog.visibleKits(customTemplates),
                                scenarioTemplates = com.example.data.local.ReadyTemplateCatalog.visibleScenarios(customTemplates)
                            )
                        }

                        composable(ROUTE_SCENARIOS) {
                            ChecklistsScreen(
                                lists = lists,
                                scenarios = scenarios,
                                onOpenList = { listId ->
                                    navController.navigate("checklist_detail/$listId")
                                },
                                onCreateList = { name, kind, desc, location ->
                                    viewModel.createList(name, kind, desc, location) { newId ->
                                        navController.navigate("checklist_detail/$newId")
                                    }
                                },
                                onApplyKitTemplate = { tpl ->
                                    viewModel.applyKitTemplate(tpl) { newId ->
                                        navController.navigate("checklist_detail/$newId")
                                    }
                                },
                                onOpenScenario = { scenarioId ->
                                    navController.navigate("scenario_detail/$scenarioId")
                                },
                                onCreateScenario = { name, category, strategy, days, desc, triggers ->
                                    viewModel.createScenario(name, category, strategy, days, desc, triggers) { newId ->
                                        navController.navigate("scenario_detail/$newId")
                                    }
                                },
                                onApplyScenarioTemplate = { tpl ->
                                    viewModel.applyScenarioTemplate(tpl) { newId ->
                                        navController.navigate("scenario_detail/$newId")
                                    }
                                },
                                kitTemplates = com.example.data.local.ReadyTemplateCatalog.visibleKits(customTemplates),
                                scenarioTemplates = com.example.data.local.ReadyTemplateCatalog.visibleScenarios(customTemplates),
                                onOpenRecovery = { navController.navigate(ROUTE_RECOVERY) { launchSingleTop = true } },
                                stayOrGo = { com.example.ui.screens.StayOrGoCard(planSettings.go, meetingPoints, onSave = { viewModel.savePlanSettings(it) }, onOpenComms = { navController.navigate(ROUTE_COMMS) { launchSingleTop = true } }) },
                                initialTab = 1
                            )
                        }

                        composable(ROUTE_MORE) {
                            HubScreen(
                                householdSettings = householdSettings,
                                customizeSettings = customizeSettings,
                                serverConfig = serverConfig,
                                syncStatus = syncStatus,
                                menuCounts = menuCounts,
                                onSyncNow = viewModel::syncNow,
                                sharing = viewModel.familySharing.collectAsStateWithLifecycle().value,
                                onSharing = viewModel::setFamilySharing,
                                onOpen = ::openFromMenu
                            )
                        }

                        composable(ROUTE_ASSISTANT) {
                            LaunchedEffect(
                                serverConfig.isConfigured,
                                serverConfig.effectiveBaseUrl,
                                syncStatus.isNetworkAvailable
                            ) {
                                if (serverConfig.isConfigured && syncStatus.isNetworkAvailable && !hubAiStatus.active && !hubAiStatus.isChecking) {
                                    viewModel.refreshHubAiStatus()
                                }
                            }
                            AssistantScreen(
                                aiConfig = aiConfig,
                                serverConfig = serverConfig,
                                hubAiStatus = hubAiStatus,
                                syncStatus = syncStatus,
                                chats = aiChats,
                                activeChatId = activeAiChatId,
                                messages = activeAiMessages,
                                liveTurn = liveAssistantTurn,
                                liveTurnsByChat = liveTurnsByChat,
                                unreadChats = unreadAiChats,
                                initialPrompt = pendingAssistantPrompt,
                                onConsumeInitialPrompt = { pendingAssistantPrompt = null },
                                onBack = { navController.popBackStack() },
                                onOpenSettings = { navController.navigate(ROUTE_SERVER_SETTINGS) },
                                onOpenConflicts = { navController.navigate(ROUTE_SYNC_CONFLICTS) { launchSingleTop = true } },
                                onSendMessage = { msg, attachments -> viewModel.sendAiMessage(msg, attachments, currentRoute) },
                                onReplaceMessage = { id, msg, attachments -> viewModel.sendAiMessage(msg, attachments, currentRoute, replaceFromId = id) },
                                onStopStream = viewModel::stopAiStream,
                                onNewChat = viewModel::startNewAiChat,
                                onSelectChat = viewModel::selectAiChat,
                                onDeleteChat = viewModel::deleteAiChat,
                                onUndoBatch = viewModel::undoHubAiBatch
                            )
                        }

                        composable(
                            route = ROUTE_GUIDE_DETAIL,
                            arguments = listOf(navArgument("guideId") { type = NavType.StringType })
                        ) { entry ->
                            val guideId = entry.arguments?.getString("guideId").orEmpty()
                            val guide by viewModel.guideFlow(guideId)
                                .collectAsStateWithLifecycle(initialValue = guides.find { it.id == guideId })
                            GuideDetailScreen(
                                guide = guide,
                                isLargeText = isLargeReaderText,
                                onBack = { navController.popBackStack() },
                                onToggleLargeText = viewModel::toggleLargeReaderText,
                                onToggleBookmark = viewModel::toggleGuideBookmark,
                                onToggleReviewed = viewModel::toggleGuideReviewed
                            )
                        }

                        composable(
                            route = ROUTE_CHECKLIST_DETAIL,
                            arguments = listOf(navArgument("checklistId") { type = NavType.LongType })
                        ) { entry ->
                            val checklistId = entry.arguments?.getLong("checklistId") ?: -1L
                            val listBundle by viewModel.listFlow(checklistId)
                                .collectAsStateWithLifecycle(initialValue = lists.find { it.list.id == checklistId })
                            ChecklistDetailScreen(
                                bundle = listBundle,
                                onBack = { navController.popBackStack() },
                                onUpdateChecklist = viewModel::updateList,
                                onToggleItem = viewModel::toggleListItem,
                                onAddItem = viewModel::addListItem,
                                onUpdateItem = viewModel::updateListItem,
                                onDeleteItem = viewModel::deleteListItem,
                                onResetChecklist = viewModel::resetListChecks,
                                onDeleteChecklist = viewModel::deleteList,
                                onMarkInspected = viewModel::markListInspected,
                                onSaveAsTemplate = viewModel::saveListAsTemplate,
                                onDuplicate = { id ->
                                    viewModel.duplicateList(id) { newId ->
                                        navController.navigate("checklist_detail/$newId")
                                    }
                                }
                            )
                        }

                        composable(
                            route = ROUTE_SCENARIO_DETAIL,
                            arguments = listOf(navArgument("scenarioId") { type = NavType.LongType })
                        ) { entry ->
                            val scenarioId = entry.arguments?.getLong("scenarioId") ?: -1L
                            val scenarioBundle by viewModel.scenarioFlow(scenarioId)
                                .collectAsStateWithLifecycle(initialValue = scenarios.find { it.scenario.id == scenarioId })
                            ScenarioDetailScreen(
                                bundle = scenarioBundle,
                                // This scenario's entries plus older ones that were never tied to a scenario (as on the web).
                                crisisLog = crisisLog.filter { it.scenarioId == null || it.scenarioId == (scenarioBundle?.scenario?.id ?: scenarioId) },
                                onBack = { navController.popBackStack() },
                                onToggleActive = viewModel::toggleScenarioActive,
                                onUpdateScenario = viewModel::updateScenario,
                                onToggleStep = viewModel::toggleScenarioStep,
                                onAddStep = viewModel::addScenarioStep,
                                onUpdateStep = viewModel::updateScenarioStep,
                                onDeleteStep = viewModel::deleteScenarioStep,
                                onDeleteScenario = viewModel::deleteScenario,
                                onSaveCrisisLog = { id, fields -> viewModel.saveCrisisLogEntry(id, fields, scenarioId) },
                                onDeleteCrisisLog = viewModel::deleteCrisisLogEntry,
                                members = members,
                                onCheckIn = { name ->
                                    viewModel.addCrisisLogEntry("checkin", "$name checked in", name, "", "", scenarioId)
                                },
                                lists = lists.map { it.list },
                                onLinkList = viewModel::setListScenario,
                                onOpenList = { id -> navController.navigate("checklist_detail/$id") },
                                waterDaysCovered = metrics.waterDaysCovered,
                                onSaveAsTemplate = viewModel::saveScenarioAsTemplate,
                                foodDaysCovered = metrics.foodDaysCovered
                            )
                        }

                        composable(ROUTE_SERVER_SETTINGS) {
                            ServerSettingsScreen(
                                isLargeReaderText = isLargeReaderText,
                                customizeSettings = customizeSettings,
                                householdSettings = householdSettings,
                                reminderSettings = reminderSettings,
                                generatorRuns = generators.map { it.name to GeneratorRuns.of(it, tasks).text },
                                vaultLockSettings = vaultLockSettings,
                                aiConfig = aiConfig,
                                hubAiStatus = hubAiStatus,
                                serverConfig = serverConfig,
                                syncStatus = syncStatus,
                                pendingMutations = pendingMutations,
                                conflictCount = syncConflicts.size,
                                onBack = { navController.popBackStack() },
                                onOpenSyncConflicts = { navController.navigate(ROUTE_SYNC_CONFLICTS) { launchSingleTop = true } },
                                onToggleLargeReaderText = viewModel::toggleLargeReaderText,
                                onSaveCustomizeSettings = viewModel::saveCustomizeSettings,
                                onToggleModuleVisibility = viewModel::toggleModuleVisibility,
                                onSaveHouseholdSettings = viewModel::saveHouseholdSettings,
                                onSaveReminderSettings = { s -> viewModel.saveReminderSettings(context, s) },
                                onTestRemindersNow = { viewModel.runReminderCheckNow(context) },
                                onSaveVaultLockSettings = { s ->
                                    if (s.enabled) viewModel.saveVaultLockSettings(s)
                                    else afterUnlock("Turn off Vault Lock", "Documents, cash and medical records will open without a check") {
                                        isVaultUnlocked = true
                                        viewModel.saveVaultLockSettings(s)
                                    }
                                },
                                onLockVaultNow = {
                                    isVaultUnlocked = false
                                    viewModel.lockVault()
                                    viewModel.postToast("Vault locked")
                                },
                                onRefreshHubAiStatus = viewModel::refreshHubAiStatus,
                                onSaveHubAiApiKey = viewModel::saveHubAiApiKey,
                                onSaveAiConfig = viewModel::saveLocalAiConfig,
                                hubKnowsAiInstructions = hubKnowsAiInstructions,
                                onSaveAiInstructions = viewModel::saveAiInstructions,
                                onTestLocalAi = viewModel::testLocalAiProvider,
                                onTestAndSave = viewModel::testAndSaveServer,
                                onSaveOffline = viewModel::saveServerOffline,
                                onExchangeHaAuthCode = viewModel::exchangeHaAuthCode,
                                onDiscoverHaAddons = viewModel::discoverHaAddons,
                                onTestAndSaveHomeAssistant = viewModel::testAndSaveHomeAssistantServer,
                                onSyncNow = viewModel::syncNow,
                                onDisconnect = viewModel::disconnectServer,
                                onDiscardMutation = viewModel::discardPendingMutation,
                                onExportBackup = viewModel::exportBackupJson,
                                beforeBackup = { go -> afterUnlock("Unlock to export", "The file includes your documents, cash and medical records", go) },
                                onImportBackup = viewModel::importBackupJson,
                                onRestoreStarterData = viewModel::restoreStarterData,
                                onClearAllLocalData = viewModel::clearAllLocalData,
                                onExportPhoneData = {
                                    afterUnlock("Unlock to export", "The file includes your document attachments") { viewModel.askPhoneExport() }
                                },
                                onImportPhoneData = { phoneImportPicker.launch(arrayOf("*/*")) }
                            )
                        }

                        composable(ROUTE_SYNC_CONFLICTS) {
                            SyncConflictsScreen(
                                conflicts = syncConflicts,
                                onBack = { navController.popBackStack() },
                                onResolveUseHub = viewModel::resolveConflictUseHub,
                                onResolveUseLocal = viewModel::resolveConflictUseLocal,
                                onResolveManualMerge = viewModel::resolveConflictManualMerge,
                                onRequestAiMerge = viewModel::requestAiConflictMerge
                            )
                        }

                        composable(ROUTE_RECOVERY) {
                            com.example.ui.screens.RecoveryScreen(
                                log = crisisLog,
                                currency = householdSettings.currency,
                                hasChecklist = lists.any { it.list.name.startsWith("Recovery after", true) },
                                onBack = { navController.popBackStack() },
                                onSave = { id, fields -> viewModel.saveCrisisLogEntry(id, fields, scenarios.firstOrNull { it.scenario.active }?.scenario?.id) },
                                onDelete = viewModel::deleteCrisisLogEntry,
                                onOpenChecklist = {
                                    val mine = lists.firstOrNull { it.list.name.startsWith("Recovery after", true) }
                                    if (mine != null) navController.navigate("checklist_detail/${mine.list.id}")
                                    else com.example.data.local.ReadyTemplates.KITS.firstOrNull { it.id == "recovery" }?.let { tpl ->
                                        viewModel.applyKitTemplate(tpl) { id -> navController.navigate("checklist_detail/$id") }
                                    }
                                }
                            )
                        }

                        composable(ROUTE_TASKS) {
                            TasksScreen(
                                tasks = tasks,
                                onBack = { navController.popBackStack() },
                                onToggleTask = viewModel::toggleTask,
                                onCreateTask = viewModel::createTask,
                                onUpdateTask = viewModel::updateTask,
                                onDeleteTask = viewModel::deleteTask,
                                onAddSuggested = viewModel::addSuggestedTasks
                            )
                        }

                        composable(ROUTE_COMMS) {
                            CommsScreen(
                                contacts = contacts,
                                meetingPoints = meetingPoints,
                                radioChannels = radioChannels,
                                onBack = { navController.popBackStack() },
                                onCreateContact = viewModel::createContact,
                                onUpdateContact = viewModel::updateContact,
                                onDeleteContact = viewModel::deleteContact,
                                onCreateMeetingPoint = viewModel::createMeetingPoint,
                                onUpdateMeetingPoint = viewModel::updateMeetingPoint,
                                onDeleteMeetingPoint = viewModel::deleteMeetingPoint,
                                onCreateRadioChannel = viewModel::createRadioChannel,
                                onUpdateRadioChannel = viewModel::updateRadioChannel,
                                onDeleteRadioChannel = viewModel::deleteRadioChannel,
                                planSettings = planSettings,
                                onSavePlanSettings = { viewModel.savePlanSettings(it) },
                                onSaveRadioChannel = viewModel::saveRadioChannel,
                                onImportRadioChannels = viewModel::importRadioChannels
                            )
                        }

                        composable(ROUTE_HOUSEHOLD) {
                            if (vaultLockSettings.enabled && !isVaultUnlocked) {
                                VaultLockGateScreen(
                                    title = "Household & Medical Vault",
                                    subtitle = "Unlock with biometrics or device PIN to view member profiles and medications.",
                                    onUnlocked = { isVaultUnlocked = true },
                                    onBack = { navController.popBackStack() }
                                )
                            } else {
                                HouseholdScreen(
                                    members = members,
                                    medications = medications,
                                    onBack = { navController.popBackStack() },
                                    onCreateMember = viewModel::createMember,
                                    onUpdateMember = viewModel::updateMember,
                                    onDeleteMember = viewModel::deleteMember,
                                    onCreateMedication = viewModel::createMedication,
                                    onUpdateMedication = viewModel::updateMedication,
                                    onUpdateMedQty = viewModel::updateMedicationQty,
                                    onDeleteMedication = viewModel::deleteMedication,
                                    climate = householdSettings.climate,
                                    onOpenVault = { navController.navigate(ROUTE_VAULT) { launchSingleTop = true } }
                                )
                            }
                        }

                        composable(ROUTE_DOCS_CASH) {
                            if (vaultLockSettings.enabled && !isVaultUnlocked) {
                                VaultLockGateScreen(
                                    title = "Documents & Cash Vault",
                                    subtitle = "Unlock with biometrics or device PIN to view scanned IDs, PDFs, and cash reserves.",
                                    onUnlocked = { isVaultUnlocked = true },
                                    onBack = { navController.popBackStack() }
                                )
                            } else {
                                DocumentsCashScreen(
                                    documents = documents,
                                    cashStashes = cashStashes,
                                    attachments = documentAttachments,
                                    binderPayload = binderPayload,
                                    householdCurrency = householdSettings.currency,
                                    resolveAttachmentFile = viewModel::getDocumentAttachmentFile,
                                    onAttachDocumentBytes = viewModel::attachDocumentBytes,
                                    onDeleteAttachment = viewModel::deleteDocumentAttachment,
                                    onToast = viewModel::postToast,
                                    onBack = { navController.popBackStack() },
                                    onToggleDocField = viewModel::toggleDocumentField,
                                    onCreateDocument = viewModel::createDocument,
                                    onAddStandardDocuments = viewModel::applyDocumentTemplates,
                                    onUpdateDocument = viewModel::updateDocument,
                                    onDeleteDocument = viewModel::deleteDocument,
                                    onCreateCash = viewModel::createCashStash,
                                    onUpdateCash = viewModel::updateCashStash,
                                    onDeleteCash = viewModel::deleteCashStash
                                )
                            }
                        }

                        composable(ROUTE_VAULT) {
                            val vault by viewModel.vaultState.collectAsStateWithLifecycle()
                            if (vaultLockSettings.enabled && vault.unlocked && !isVaultUnlocked && !hubVaultChecked) {
                                VaultLockGateScreen(
                                    title = "Document vault",
                                    subtitle = "Authenticate to return to the vault.",
                                    onUnlocked = { isVaultUnlocked = true },
                                    onBack = { navController.popBackStack() }
                                )
                            } else {
                                VaultScreen(
                                    state = vault,
                                    documentNames = remember(documents) { documents.associate { it.id to it.name } },
                                    hubConnected = serverConfig.isConfigured,
                                    onUnlock = { password -> hubVaultChecked = true; viewModel.unlockVault(password) },
                                    onLock = { viewModel.lockVault() },
                                    onReload = viewModel::reloadVault,
                                    onKeep = viewModel::keepVaultFiles,
                                    onCancelKeep = viewModel::cancelVaultTransfer,
                                    onForget = viewModel::forgetVaultFile,
                                    onOpen = viewModel::openVaultFile,
                                    onCloseFile = viewModel::closeVaultFile,
                                    onExport = { f -> vaultExport = f; vaultExportPicker.launch(f.name) },
                                    onCarryOver = viewModel::carryOverVault,
                                    onDropEarlier = viewModel::dropEarlierVaultFiles,
                                    onToast = viewModel::postToast,
                                    onBack = { navController.popBackStack() }
                                )
                            }
                        }

                        composable(ROUTE_POWER) {
                            PowerScreen(
                                powerStations = powerStations,
                                generators = generators,
                                powerLoads = powerLoads,
                                powerDevices = powerDevices,
                                tasks = tasks,
                                onBack = { navController.popBackStack() },
                                onSaveRecord = viewModel::savePowerRecord,
                                onUpdateStationCharge = viewModel::updatePowerStationCharge,
                                onDeleteStation = viewModel::deletePowerStation,
                                onExerciseGenerator = viewModel::markGeneratorExercised,
                                onDeleteGenerator = viewModel::deleteGenerator,
                                onDeletePowerLoad = viewModel::deletePowerLoad,
                                onCreateDevice = viewModel::createPowerDevice,
                                onUpdateDevice = viewModel::updatePowerDevice,
                                onDeleteDevice = viewModel::deletePowerDevice,
                                inventory = inventoryItems,
                                targetDays = householdSettings.targetDays,
                                powerSettings = planSettings.power,
                                onSaveSettings = { viewModel.savePlanSettings(it) },
                                isImperial = householdSettings.isImperial
                            )
                        }

                        composable(ROUTE_VEHICLES_ROUTES) {
                            VehiclesRoutesScreen(
                                vehicles = vehicles,
                                waypoints = waypoints,
                                onBack = { navController.popBackStack() },
                                onSaveVehicle = viewModel::saveVehicle,
                                onUpdateVehicleFuel = viewModel::updateVehicleFuelPct,
                                onDeleteVehicle = viewModel::deleteVehicle,
                                onSaveWaypoint = viewModel::saveWaypoint,
                                onDeleteWaypoint = viewModel::deleteWaypoint
                            )
                        }

                        composable(ROUTE_GLOBAL_SEARCH) {
                            val books by viewModel.library.items.collectAsStateWithLifecycle()
                            val hubBooks by viewModel.library.hubItems.collectAsStateWithLifecycle()
                            val closed = vaultLockSettings.enabled && !isVaultUnlocked
                            GlobalSearchScreen(
                                library = remember(books, hubBooks) { books.filter { it.isReady } + hubBooks.filter { it.isReady && viewModel.library.copyOf(it) == null } },
                                onOpenLibrary = { key -> libraryKey = key; navController.navigate(ROUTE_LIBRARY) },
                                inventory = inventoryItems,
                                lists = lists,
                                scenarios = scenarios,
                                tasks = tasks,
                                contacts = contacts,
                                meetingPoints = meetingPoints,
                                radioChannels = radioChannels,
                                members = if (closed) emptyList() else members,
                                medications = if (closed) emptyList() else medications,
                                documents = if (closed) emptyList() else documents,
                                cashStashes = if (closed) emptyList() else cashStashes,
                                vaultClosed = closed,
                                powerStations = powerStations,
                                generators = generators,
                                powerLoads = powerLoads,
                                powerDevices = powerDevices,
                                vehicles = vehicles,
                                waypoints = waypoints,
                                skills = skills,
                                referenceCards = referenceCards,
                                guides = guides,
                                onBack = { navController.popBackStack() },
                                onOpenSupplies = { navigateTopLevel(ROUTE_INVENTORY) },
                                onOpenList = { id -> navController.navigate("checklist_detail/$id") },
                                onOpenScenario = { id -> navController.navigate("scenario_detail/$id") },
                                onOpenTasks = { navController.navigate(ROUTE_TASKS) },
                                onOpenComms = { navController.navigate(ROUTE_COMMS) },
                                onOpenHousehold = { navController.navigate(ROUTE_HOUSEHOLD) },
                                onOpenDocsCash = { navController.navigate(ROUTE_DOCS_CASH) },
                                onOpenPower = { navController.navigate(ROUTE_POWER) },
                                onOpenVehicles = { navController.navigate(ROUTE_VEHICLES_ROUTES) },
                                onOpenSkills = { navController.navigate(ROUTE_SKILLS) },
                                onOpenGuide = { id -> navController.navigate("guide_detail/$id") },
                                onOpenGuidesTab = { navController.navigate(ROUTE_FIELD_TOOLS) }
                            )
                        }

                        composable(ROUTE_ACTIVITY_HISTORY) {
                            ActivityHistoryScreen(
                                history = recordHistory,
                                onBack = { navController.popBackStack() },
                                onRevert = viewModel::revertHistoryEntry,
                                onClearHistory = viewModel::clearHistory
                            )
                        }

                        composable(ROUTE_SKILLS) {
                            SkillsScreen(
                                skills = skills,
                                onBack = { navController.popBackStack() },
                                onCycleLevel = viewModel::cycleSkillLevel,
                                onSaveSkill = viewModel::saveSkill,
                                onDeleteSkill = viewModel::deleteSkill
                            )
                        }

                        composable(ROUTE_ALERTS) {
                            val checking by viewModel.checkingAlerts.collectAsStateWithLifecycle()
                            com.example.ui.screens.AlertsScreen(
                                alerts = hubAlerts,
                                source = planSettings.officialAlerts,
                                hasHome = planSettings.homeLat != null && planSettings.homeLon != null,
                                hasHub = serverConfig.isConfigured,
                                checking = checking,
                                onBack = { navController.popBackStack() },
                                onRefresh = viewModel::refreshHubAlerts,
                                onChooseSource = viewModel::setOfficialAlerts,
                                notifies = reminderSettings.enabled && reminderSettings.notifyHubAlerts,
                                onFollowPosition = viewModel::setPositionAlerts,
                                onRead = viewModel::setAlertRead,
                                onOpenRoute = ::navigateByAreaRoute
                            )
                        }

                        composable(ROUTE_SHOPPING) {
                            ShoppingScreen(
                                shoppingLists = lists.filter { it.list.kind.equals("shopping", ignoreCase = true) },
                                onBack = { navController.popBackStack() },
                                shortfalls = metrics.shortfalls,
                                onAddShortfall = { viewModel.addShortfallsToShopping(it) },
                                onOpenRoute = ::navigateByAreaRoute,
                                onToggleItem = viewModel::toggleListItem,
                                onUpdateItem = viewModel::updateListItem,
                                onDeleteItem = viewModel::deleteListItem,
                                onAddItem = viewModel::addListItem,
                                onCreateShoppingList = {
                                    viewModel.createList("Preparedness Shopping", "shopping", "Restock & shortfalls", "")
                                }
                            )
                        }

                        composable("$ROUTE_MESSAGES?chat={chat}", arguments = listOf(androidx.navigation.navArgument("chat") { nullable = true; defaultValue = null })) { entry ->
                            val memberNames by viewModel.members.collectAsStateWithLifecycle()
                            com.example.ui.screens.MessagesScreen(
                                messenger = viewModel.messenger,
                                hubConfigured = serverConfig.isConfigured,
                                names = memberNames.filter { it.kind !in listOf("dog", "cat", "other_pet") }.map { it.name },
                                actions = viewModel.messagesActions,
                                sharing = viewModel.familySharing.collectAsStateWithLifecycle().value,
                                onSharing = viewModel::setFamilySharing,
                                startChat = entry.arguments?.getString("chat"),
                                places = remember(waypoints, meetingPoints, planSettings) { com.example.ui.screens.placesToSend(waypoints, meetingPoints, planSettings) },
                                toSend = placeToSend,
                                onTaken = { placeToSend = null },
                                onChooseOnMap = { choosingPlace = true; navController.navigate(ROUTE_MAPS) { launchSingleTop = true } },
                                onSaveWaypoint = { p -> viewModel.saveWaypoint(existingId = null, name = p.label, kind = "other", address = "", lat = p.lat, lng = p.lon, distanceKm = null, route = "", notes = ""); viewModel.postToast("Waypoint added") },
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(ROUTE_MAPS) {
                            val hubMaps by viewModel.hubMaps.collectAsStateWithLifecycle()
                            val localMaps by viewModel.localMaps.collectAsStateWithLifecycle()
                            val nearMaps by viewModel.nearMaps.collectAsStateWithLifecycle()
                            val phones by viewModel.nearSources.around.collectAsStateWithLifecycle()
                            val hubTiles by viewModel.hubTiles.collectAsStateWithLifecycle()
                            val nearTiles by viewModel.nearTiles.collectAsStateWithLifecycle()
                            // The Hub's list first: what it has too is not counted twice.
                            LaunchedEffect(phones, hubTiles) { viewModel.refreshNearTiles() }
                            val online by viewModel.isOnline.collectAsStateWithLifecycle()
                            val defaultMap by viewModel.defaultMap.collectAsStateWithLifecycle()
                            val routes by viewModel.routes.collectAsStateWithLifecycle()
                            val people by viewModel.people.collectAsStateWithLifecycle()
                            val sharing by viewModel.positionSharing.collectAsStateWithLifecycle()
                            val messaging by viewModel.messaging.collectAsStateWithLifecycle()
                            val radioSentAt by viewModel.messenger.positionSentAt.collectAsStateWithLifecycle()
                            val nearSentAt by viewModel.messenger.nearPositionAt.collectAsStateWithLifecycle()
                            val handheldSentAt by viewModel.messenger.handheldPositionAt.collectAsStateWithLifecycle()
                            val peopleError by viewModel.peopleError.collectAsStateWithLifecycle()
                            val memberNames by viewModel.members.collectAsStateWithLifecycle()
                            val mapLifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current
                            LaunchedEffect(mapLifecycle) { mapLifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { viewModel.followPeople() } }
                            DisposableEffect(Unit) { onDispose { if (navController.currentDestination?.route != ROUTE_MAPS) choosingPlace = false } }
                            com.example.ui.screens.OfflineMapScreen(
                                choosing = choosingPlace,
                                onSend = { p ->
                                    placeToSend = p
                                    if (choosingPlace) navController.popBackStack() else navController.navigate(ROUTE_MESSAGES) { launchSingleTop = true }
                                },
                                people = people,
                                sharing = com.example.ui.screens.SharingState(
                                    hub = serverConfig.isConfigured, saved = sharing, error = peopleError,
                                    names = memberNames.filter { it.kind !in listOf("dog", "cat", "other_pet") }.map { it.name },
                                    onStart = viewModel::startPositionSharing, onRename = viewModel::setMyName, onStop = viewModel::stopPositionSharing,
                                    radio = messaging.chosen.radio.isNotEmpty(), route = messaging.positions, onRoute = viewModel::setPositionRoute, onSendNow = viewModel::sendPositionNow, radioSentAt = radioSentAt,
                                    near = messaging.chosen.near, nearSentAt = nearSentAt, onResume = { viewModel.setFamilySharing(true) },
                                    handheld = messaging.chosen.handheldReady, frs = messaging.chosen.frs, onHandheldOnce = viewModel::sendPositionByHandheld, byHandheld = messaging.chosen.packetPositions, onHandheld = viewModel::setHandheldPositions, handheldSentAt = handheldSentAt
                                ),
                                defaultMapPref = defaultMap,
                                onSetDefaultMap = { key, label ->
                                    viewModel.setDefaultMap(key)
                                    viewModel.postToast(if (key.isEmpty()) "This phone opens the Hub's default map" else "$label opens by default on this phone")
                                },
                                routes = routes,
                                imperial = householdSettings.isImperial,
                                onSaveRoute = viewModel::saveRoute,
                                onEditRoute = viewModel::editRoute,
                                onDeleteRoute = viewModel::deleteRoute,
                                focus = mapFocus,
                                onFocusShown = { mapFocus = null },
                                planSettings = planSettings,
                                meetingPoints = meetingPoints,
                                waypoints = waypoints,
                                hubMaps = hubMaps,
                                localMaps = remember(localMaps, nearMaps) { localMaps + nearMaps },
                                near = remember(phones, nearTiles) { com.example.ui.screens.NearOnMap(phones.map { it.dev }.toSet(), nearTiles, viewModel::saveFromNear) },
                                onImportLocalMap = viewModel::importLocalMap,
                                onDeleteLocalMap = viewModel::deleteLocalMap,
                                isTileCached = viewModel::isMapTileCached,
                                tileCacheSize = { viewModel.mapTileCacheSize() },
                                onClearTileCache = { viewModel.clearMapTilesNow() },
                                isOnline = online,
                                onBack = { navController.popBackStack() },
                                onRefreshHubMaps = viewModel::refreshHubMaps,
                                loadSavedTile = { src, z, x, y -> viewModel.mapTile(src, z, x, y, fetch = false) },
                                loadTile = { src, z, x, y -> viewModel.mapTile(src, z, x, y) },
                                onDownloadArea = viewModel::downloadMapArea,
                                hubTiles = hubTiles,
                                hubHasTile = viewModel::hubHasTile,
                                onCopyHubTiles = viewModel::copyHubTiles,
                                onOpenPdfMap = { viewModel.openHubMapPdf(it) },
                                onAddWaypoint = { name, kind, address, lat, lon ->
                                    viewModel.saveWaypoint(existingId = null, name = name, kind = kind, address = address, lat = lat, lng = lon, distanceKm = null, route = "", notes = "")
                                    viewModel.postToast("Waypoint added")
                                },
                                onAddMeetingPoint = viewModel::createMeetingPointAt,
                                onSaveWaypoint = { w ->
                                    viewModel.saveWaypoint(existingId = w.id, name = w.name, kind = w.kind, address = w.address, lat = w.lat, lng = w.lng, distanceKm = w.distanceKm, route = w.route, notes = w.notes)
                                    viewModel.postToast("Waypoint saved")
                                },
                                onSaveMeetingPoint = viewModel::updateMeetingPointPlace,
                                onDeleteWaypoint = viewModel::deleteWaypoint,
                                onDeleteMeetingPoint = viewModel::deleteMeetingPoint,
                                geocode = { viewModel.geocode(it) },
                                onSetHome = viewModel::setHomeLocation,
                                onToast = viewModel::postToast
                            )
                        }

                        composable(ROUTE_CUSTOMIZE_DATA) {
                            val choices by viewModel.choices.collectAsStateWithLifecycle()
                            val online by viewModel.isOnline.collectAsStateWithLifecycle()
                            CustomizeDataScreen(
                                choices = choices,
                                customTemplates = customTemplates,
                                isOnline = online,
                                hubConfigured = serverConfig.isConfigured,
                                onBack = { navController.popBackStack() },
                                onEditChoices = { g, op, done -> viewModel.editChoices(g, op, done) },
                                onSetDefault = viewModel::setFieldDefault,
                                onSetTemplateHidden = viewModel::setTemplateHidden,
                                onDeleteCustomTemplate = viewModel::deleteCustomTemplate
                            )
                        }

                        composable(ROUTE_STAND_IN) {
                            val server by viewModel.serverConfig.collectAsStateWithLifecycle()
                            val away by viewModel.hubAway.collectAsStateWithLifecycle()
                            com.example.ui.screens.StandInScreen(viewModel.standInPhones, server.isConfigured, away, onBack = { navController.popBackStack() })
                        }
                        composable(ROUTE_APP_UPDATE) {
                            val daily by viewModel.updateChecks.collectAsStateWithLifecycle()
                            com.example.ui.screens.AppUpdateScreen(viewModel.appUpdater, daily, viewModel::setUpdateChecks, viewModel::postToast, onBack = { navController.popBackStack() })
                        }
                        composable(ROUTE_SHARE) {
                            com.example.ui.screens.ShareScreen(share = viewModel.nearbyShare, link = viewModel.shareLink, onToast = viewModel::postToast, onBack = { navController.popBackStack() })
                        }

                        composable(ROUTE_LIBRARY) {
                            val online by viewModel.isOnline.collectAsStateWithLifecycle()
                            val hubMaps by viewModel.hubMaps.collectAsStateWithLifecycle()
                            LibraryScreen(
                                library = viewModel.library,
                                near = viewModel.nearSources,
                                hubConnected = serverConfig.isConfigured,
                                isOnline = online,
                                onMobileData = viewModel::isMetered,
                                act = viewModel::libraryAction,
                                onToast = viewModel::postToast,
                                onBack = { navController.popBackStack() },
                                startKey = libraryKey,
                                onStarted = { libraryKey = null },
                                onOpenNearMap = { n ->
                                    mapFocus = com.example.ui.screens.MapFocus(label = n.about.title, source = n.mapKey)
                                    navController.navigate(ROUTE_MAPS) { launchSingleTop = true }
                                },
                                onOpenMap = { item, place ->
                                    val key = item.mapKey
                                    // A PDF is a map only on the Hub's list of maps; without it, it opens as a document.
                                    val can = key != null && (item.kind != "pdf" || hubMaps.any { it.isPdf && it.georef != null && it.id == item.hubMap })
                                    if (can) {
                                        mapFocus = com.example.ui.screens.MapFocus(label = place?.title ?: item.title, lat = place?.at?.first, lon = place?.at?.second, source = key)
                                        navController.navigate(ROUTE_MAPS) { launchSingleTop = true }
                                    }
                                    can
                                }
                            )
                        }

                        composable(ROUTE_MANUALS) {
                            val manuals by viewModel.manuals.collectAsStateWithLifecycle()
                            val equipmentDocs by viewModel.equipmentDocs.collectAsStateWithLifecycle()
                            val fileStatus by viewModel.manualFileStatus.collectAsStateWithLifecycle()
                            val online by viewModel.isOnline.collectAsStateWithLifecycle()
                            val phones by viewModel.nearSources.around.collectAsStateWithLifecycle()
                            val saving by viewModel.hubFilesProgress.collectAsStateWithLifecycle()
                            val phoneTexts by viewModel.manualTexts.states.collectAsStateWithLifecycle()
                            val reading by viewModel.manualTexts.left.collectAsStateWithLifecycle()
                            val equipment = remember(inventoryItems, powerStations, generators, powerDevices, vehicles) {
                                inventoryItems.map { EquipmentOption("inventory", it.id, it.name) } +
                                    powerStations.map { EquipmentOption("power_stations", it.id, it.name) } +
                                    generators.map { EquipmentOption("generators", it.id, it.name) } +
                                    powerDevices.map { EquipmentOption("power_devices", it.id, it.name) } +
                                    vehicles.map { EquipmentOption("vehicles", it.id, it.name) }
                            }
                            ManualsScreen(
                                manuals = manuals,
                                docs = equipmentDocs,
                                equipment = equipment,
                                isOnline = online,
                                hubConnected = serverConfig.isConfigured,
                                phonesNear = phones.isNotEmpty(),
                                currency = householdSettings.currency,
                                fileStatus = fileStatus,
                                openManual = { viewModel.openManualFile(it) },
                                openDoc = { viewModel.openEquipmentDocFile(it) },
                                searchManuals = viewModel::searchManuals,
                                phoneTexts = phoneTexts,
                                reading = reading,
                                savedFiles = viewModel::savedHubFiles,
                                saving = saving,
                                onSaveAll = viewModel::saveAllHubFiles,
                                onCancelSaveAll = viewModel::cancelSaveAllHubFiles,
                                onUploadManual = viewModel::uploadManual,
                                onUploadDocFile = viewModel::uploadEquipmentDocFile,
                                onSaveManual = viewModel::saveManualFields,
                                onDeleteManual = viewModel::deleteManual,
                                onSaveDoc = viewModel::saveEquipmentDoc,
                                onDeleteDoc = viewModel::deleteEquipmentDoc,
                                onReindexManual = viewModel::reindexManual,
                                onRefreshStatus = viewModel::refreshManualStatus,
                                onToast = viewModel::postToast,
                                onBack = { navController.popBackStack() }
                            )
                        }

                        composable(ROUTE_FIELD_TOOLS) {
                            FieldToolsScreen(
                                planSettings = planSettings,
                                meetingPoints = meetingPoints,
                                vehicles = vehicles,
                                guides = guides,
                                referenceCards = referenceCards,
                                householdSettings = householdSettings,
                                metrics = metrics,
                                powerStations = powerStations,
                                waypoints = waypoints,
                                onQuickSaveWaypoint = { name, kind, lat, lng, notes ->
                                    viewModel.saveWaypoint(
                                        existingId = null,
                                        name = name,
                                        kind = kind,
                                        address = "",
                                        lat = lat,
                                        lng = lng,
                                        distanceKm = null,
                                        route = "",
                                        notes = notes
                                    )
                                    viewModel.postToast("Saved GPS waypoint: $name")
                                },
                                onBack = { navController.popBackStack() },
                                onOpenGuide = { guideId -> navController.navigate("guide_detail/$guideId") },
                                onToggleBookmark = viewModel::toggleGuideBookmark,
                                onCreateReferenceCard = viewModel::createReferenceCard,
                                onUpdateReferenceCard = viewModel::updateReferenceCard,
                                onDeleteReferenceCard = viewModel::deleteReferenceCard
                            )
                        }
                    }
                    }
                }
            }
        }
    }
}

/**
 * Exact Ready mobile `.topbar` — Ready shield mark + screen title + Sync status pill + Sparkles AI button.
 */
@Composable
private fun ReadyMobileTopBar(
    title: String,
    syncStatus: com.example.data.repository.SyncStatusSnapshot,
    showAssistant: Boolean = true,
    onOpenSearch: () -> Unit,
    onOpenSyncSettings: () -> Unit,
    onOpenAssistant: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Image(
                painter = painterResource(R.drawable.ic_ready_mark),
                contentDescription = "Ready logo",
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
            )
            Text(
                text = title,
                fontFamily = SpaceGroteskFontFamily,
                fontWeight = FontWeight.Bold,
                fontSize = 18.sp,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(
                onClick = onOpenSearch,
                modifier = Modifier.testTag("topbar_search_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = "Global search",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
            SyncStatusBadge(syncStatus = syncStatus, onClick = onOpenSyncSettings)
            if (showAssistant) {
                IconButton(
                    onClick = onOpenAssistant,
                    modifier = Modifier.testTag("topbar_assistant_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = "Open Ready Assistant",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(21.dp)
                    )
                }
            }
        }
    }
}

/**
 * Exact Ready mobile `.tabbar` — 5 slots: Home | Supplies | [✨ Assistant bubble] | Lists | More.
 */
@Composable
private fun ReadyMobileBottomTabBar(
    currentRoute: String,
    showAssistant: Boolean = true,
    /** What waits on pages behind More: they put a dot on it. */
    alerts: Int = 0,
    messages: Int = 0,
    onSelectHome: () -> Unit,
    onSelectSupplies: () -> Unit,
    onOpenAssistant: () -> Unit,
    onSelectLists: () -> Unit,
    onSelectMore: () -> Unit
) {
    val moreActive = currentRoute !in setOf(ROUTE_DASHBOARD, ROUTE_INVENTORY, ROUTE_CHECKLISTS)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ReadyTabSlot(
                label = "Home",
                icon = if (currentRoute == ROUTE_DASHBOARD) Icons.Filled.Dashboard else Icons.Outlined.Dashboard,
                selected = currentRoute == ROUTE_DASHBOARD,
                onClick = onSelectHome,
                testTag = "nav_tab_dashboard",
                modifier = Modifier.weight(1f)
            )
            ReadyTabSlot(
                label = "Supplies",
                icon = if (currentRoute == ROUTE_INVENTORY) Icons.Filled.Inventory2 else Icons.Outlined.Inventory2,
                selected = currentRoute == ROUTE_INVENTORY,
                onClick = onSelectSupplies,
                testTag = "nav_tab_inventory",
                modifier = Modifier.weight(1f)
            )
            if (showAssistant) {
                // Center Ready AI Bubble Tab (.tabbar .ai-tab .bubble)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(onClick = onOpenAssistant)
                        .padding(vertical = 4.dp)
                        .testTag("nav_tab_assistant"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .width(44.dp)
                            .height(30.dp)
                            .clip(RoundedCornerShape(99.dp))
                            .background(
                                Brush.linearGradient(listOf(ReadyAiGradientStart, ReadyAiGradientEnd))
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.AutoAwesome,
                            contentDescription = "Ready Assistant",
                            tint = ReadyAiInk,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Text(
                        text = "Assistant",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
            ReadyTabSlot(
                label = "Lists",
                icon = if (currentRoute == ROUTE_CHECKLISTS) Icons.Filled.Checklist else Icons.Outlined.Checklist,
                selected = currentRoute == ROUTE_CHECKLISTS,
                onClick = onSelectLists,
                testTag = "nav_tab_checklists",
                modifier = Modifier.weight(1f)
            )
            ReadyTabSlot(
                label = "More",
                icon = Icons.Filled.Menu,
                selected = moreActive,
                onClick = onSelectMore,
                testTag = "nav_tab_hub",
                modifier = Modifier.weight(1f),
                waiting = listOfNotNull(
                    if (messages > 0) "$messages unread message${if (messages == 1) "" else "s"}" else null,
                    if (alerts > 0) "$alerts alert${if (alerts == 1) "" else "s"}" else null
                ).joinToString()
            )
        }
    }
}

@Composable
private fun ReadyTabSlot(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    /** What a dot on the icon stands for; empty for none. */
    waiting: String = ""
) {
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 5.dp)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Box {
            Icon(
                imageVector = icon,
                contentDescription = if (waiting.isEmpty()) label else "$label: $waiting",
                tint = color,
                modifier = Modifier.size(21.dp)
            )
            if (waiting.isNotEmpty()) Box(
                Modifier.align(Alignment.TopEnd).offset(x = 5.dp, y = (-2).dp).size(9.dp).clip(CircleShape).background(LocalFieldsteadStatusColors.current.critical).testTag("${testTag}_dot")
            )
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = color,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

/**
 * Exact Ready desktop `.sidebar` (252dp wide) on tablets/foldables >= 700dp. Same menu as the phone's
 * More page ([readyMenuGroups]); the assistant has its own button at the bottom instead of a row.
 */
@Composable
internal fun ReadyDesktopSidebar(
    householdSettings: HouseholdSettings,
    customizeSettings: CustomizeSettings = CustomizeSettings(),
    currentRoute: String,
    menuCounts: ReadyMenuCounts,
    syncStatus: com.example.data.repository.SyncStatusSnapshot,
    onNavigate: (String) -> Unit,
    onOpenSyncStatus: () -> Unit
) {
    val statusColors = LocalFieldsteadStatusColors.current
    val navGroups = readyMenuGroups(customizeSettings, menuCounts)

    Surface(
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .width(248.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 14.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onNavigate(ROUTE_DASHBOARD) }
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_ready_mark),
                    contentDescription = "Ready",
                    modifier = Modifier
                        .size(34.dp)
                        .clip(RoundedCornerShape(9.dp))
                )
                Column {
                    Text(
                        text = "Ready",
                        fontFamily = SpaceGroteskFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 19.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = householdSettings.householdName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            SyncStatusBadge(
                syncStatus = syncStatus,
                onClick = onOpenSyncStatus,
                modifier = Modifier.padding(start = 8.dp, top = 4.dp)
            )

            LazyColumn(
                modifier = Modifier.weight(1f).testTag("sidebar_menu"),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                navGroups.forEach { (group, items) ->
                    item(key = "sg_$group") {
                        Text(
                            text = group.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 4.dp)
                        )
                    }
                    items.filter { it.route != ROUTE_ASSISTANT }.forEach { link ->
                        item(key = "sl_${link.route}") {
                            val active = currentRoute == link.route
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (active) statusColors.accentSoft else Color.Transparent)
                                    .selectable(selected = active) { onNavigate(link.route) }
                                    .testTag("sidebar_${link.route}")
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                ReadyIconTile(
                                    icon = link.icon,
                                    tone = link.tone,
                                    size = 28.dp,
                                    iconSize = 16.dp,
                                    cornerRadius = 8.dp
                                )
                                Text(
                                    text = link.label,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                    color = if (active) MaterialTheme.colorScheme.onSurface else statusColors.textSecondary,
                                    modifier = Modifier.weight(1f)
                                )
                                if (link.alerts > 0) {
                                    ReadyBadge("${link.alerts}", ReadyTone.RED)
                                }
                            }
                        }
                    }
                }
            }

            if (customizeSettings.showAssistant) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, modifier = Modifier.padding(vertical = 10.dp))

                Button(
                    onClick = { onNavigate(ROUTE_ASSISTANT) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer,
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    shape = RoundedCornerShape(10.dp),
                    contentPadding = PaddingValues(vertical = 10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Filled.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Assistant")
                }
            }
        }
    }
}
