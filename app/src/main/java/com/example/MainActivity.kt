package com.example

import android.content.Intent
import android.graphics.Color
import android.hardware.usb.UsbManager
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.notifications.AppUpdateWorker
import com.example.notifications.HubAlertService
import com.example.notifications.HandheldService
import com.example.notifications.MeshService
import com.example.notifications.BitchatService
import com.example.notifications.NearbyService
import com.example.notifications.MessageNotifier
import com.example.notifications.PositionShareService
import com.example.notifications.ReadyReminderScheduler
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import com.example.nearby.ShareLink
import com.example.ui.FieldsteadApp
import com.example.ui.FieldsteadViewModel
import com.example.ui.ROUTE_SHARE
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.launch

class MainActivity : FragmentActivity() {
    private val pendingRouteState = mutableStateOf<String?>(null)
    private val shareLinkState = mutableStateOf<ShareLink?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReadyReminderScheduler.ensureChannel(applicationContext)
        ReadyReminderScheduler.ensureAlertChannels(applicationContext)
        MessageNotifier.ensureChannel(applicationContext)
        AppUpdateWorker.ensureChannel(applicationContext)
        extractRoute(intent)

        val themePreferences = ThemePreferences(applicationContext)
        val repository = FieldsteadRepository.get(applicationContext)
        lifecycleScope.launch {
            // The look every 15 minutes, for messages and alerts.
            combine(themePreferences.reminderSettings, themePreferences.serverConfig.map { it.isConfigured }, themePreferences.messaging.map { it.ready }) { s, hub, ready -> Triple(s, hub, ready) }
                .distinctUntilChanged().collect { runCatching { ReadyReminderScheduler.scheduleHubAlerts(applicationContext) } }
        }
        lifecycleScope.launch {
            // Instant alerts start and stop with their settings, and with the Hub this phone is connected to.
            combine(themePreferences.reminderSettings, themePreferences.serverConfig.map { it.isConfigured }) { s, hub -> s to hub }
                .distinctUntilChanged().collect { (s, _) -> HubAlertService.sync(applicationContext, s) }
        }
        lifecycleScope.launch {
            // Also each time the app comes back on screen: Android may have ended it.
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(themePreferences.positionSharing.map { it.on }, themePreferences.serverConfig.map { it.isConfigured }, themePreferences.messaging.map { listOf(it.radio, it.positions, it.near, it.packetPositions) }) { on, hub, mesh -> Triple(on, hub, mesh) }
                    .distinctUntilChanged().collect { PositionShareService.sync(applicationContext, onScreen = true) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                themePreferences.messaging.map { it.radio }.distinctUntilChanged().collect { MeshService.sync(applicationContext) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                themePreferences.messaging.map { it.handheld }.distinctUntilChanged().collect { HandheldService.sync(applicationContext) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                themePreferences.messaging.map { it.near && it.ready }.distinctUntilChanged().collect { NearbyService.sync(applicationContext) }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                themePreferences.messaging.map { it.bitchat && it.ready }.distinctUntilChanged().collect { BitchatService.sync(applicationContext) }
            }
        }
        lifecycleScope.launch {
            runCatching { AppUpdateWorker.clearIfDone(applicationContext, repository.appUpdater) }
            themePreferences.updateChecks.distinctUntilChanged().collect { on -> runCatching { AppUpdateWorker.schedule(applicationContext, on) } }
        }
        val factory = FieldsteadViewModel.Factory(repository, themePreferences)

        setContent {
            val viewModel: FieldsteadViewModel = viewModel(factory = factory)
            val customizeSettings by viewModel.customizeSettings.collectAsStateWithLifecycle()
            val pendingRoute by pendingRouteState
            LaunchedEffect(shareLinkState.value) { shareLinkState.value?.let { viewModel.shareLink.value = it; shareLinkState.value = null } }
            val systemDark = androidx.compose.foundation.isSystemInDarkTheme()
            val isDarkMode = when (customizeSettings.themeMode) {
                com.example.data.local.ThemeMode.DARK -> true
                com.example.data.local.ThemeMode.LIGHT -> false
                com.example.data.local.ThemeMode.SYSTEM -> systemDark
            }

            LaunchedEffect(isDarkMode) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDarkMode) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDarkMode) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
            }

            FieldsteadTheme(darkTheme = isDarkMode, accent = customizeSettings.accent) {
                FieldsteadApp(
                    viewModel = viewModel,
                    pendingRoute = pendingRoute,
                    onConsumePendingRoute = { pendingRouteState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractRoute(intent)
        // The radio was plugged in while Ready runs; with this, Android also lets Ready use it.
        if (intent.action == UsbManager.ACTION_USB_DEVICE_ATTACHED) lifecycleScope.launch { MeshService.sync(applicationContext) }
    }

    private fun extractRoute(intent: Intent?) {
        // From the page of a phone that shares. It only fills in the Share nearby page: the user decides there.
        if (intent?.action == Intent.ACTION_VIEW) {
            val link = ShareLink.of(intent.data) ?: return
            // Not again when Android rebuilds the screen.
            intent.data = null
            shareLinkState.value = link
            pendingRouteState.value = ROUTE_SHARE
            return
        }
        val route = intent?.getStringExtra(ReadyReminderScheduler.EXTRA_START_ROUTE)?.trim()
        if (!route.isNullOrBlank()) {
            // Not again when Android rebuilds the screen.
            intent?.removeExtra(ReadyReminderScheduler.EXTRA_START_ROUTE)
            pendingRouteState.value = route
        }
    }
}
