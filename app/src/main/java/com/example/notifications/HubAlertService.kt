package com.example.notifications

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * "Instant alerts": stays connected to the Hub, which says when a weather or sensor alert starts, so that a water leak
 * does not wait for [HubAlertWorker]'s next look. Android asks for a permanent notification in exchange.
 */
class HubAlertService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var watching: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:hub-alert").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        // Refused when Android restarts the service at a moment it does not allow one; the 15-minute look goes on.
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.ALERTS, type, "Watching for alerts from your Hub")) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (watching?.isActive != true) watching = scope.launch {
            val prefs = ThemePreferences(applicationContext)
            val repository = FieldsteadRepository.get(applicationContext)
            if (!wanted(prefs.getReminderSettingsSnapshot())) {
                stopSelf()
                return@launch
            }
            repository.watchHubAlerts(
                // The phone may be asleep: keep it awake just long enough to fetch and show the alert.
                onWake = { wakeLock.acquire(30_000L) },
                onAlerts = { alerts ->
                    val s = prefs.getReminderSettingsSnapshot()
                    ReadyReminderScheduler.notifyHubAlerts(applicationContext, alerts.notifiable(weather = s.notifyHubAlerts, sensors = s.notifySensorAlerts), read = alerts.readNotices)
                },
                onIdle = { if (wakeLock.isHeld) wakeLock.release() }
            )
            // The Hub was disconnected from this phone.
            stopSelf()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.ALERTS)
        super.onDestroy()
    }

    companion object {
        fun wanted(s: ReminderSettings): Boolean = s.enabled && s.instantAlerts && (s.notifyHubAlerts || s.notifySensorAlerts)

        /** Starts or stops the service to match the settings. Android may refuse a start while the app is in the background. */
        suspend fun sync(context: Context, settings: ReminderSettings) {
            val app = context.applicationContext
            val intent = Intent(app, HubAlertService::class.java)
            if (wanted(settings) && ThemePreferences(app).getServerConfigSnapshot().isConfigured) {
                BackgroundNotice.launch(app, BackgroundNotice.Kind.ALERTS, intent)
            } else {
                runCatching { app.stopService(intent) }
            }
        }
    }
}

/** Picks instant alerts, position sharing, the radio and nearby phones up again after a restart of the phone or an update of the app. */
class HubAlertRestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try {
                HubAlertService.sync(context, ThemePreferences(context.applicationContext).getReminderSettingsSnapshot())
                runCatching { ReadyReminderScheduler.scheduleHubAlerts(context) }
                runCatching { AppUpdateWorker.clearIfDone(context, FieldsteadRepository.get(context).appUpdater) }
                PositionShareService.sync(context, onScreen = false)
                MeshService.sync(context)
                NearbyService.sync(context)
                HandheldService.sync(context)
                BitchatService.sync(context)
            } finally {
                pending.finish()
            }
        }
    }
}
