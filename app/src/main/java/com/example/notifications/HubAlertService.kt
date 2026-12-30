package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.local.ReminderSettings
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.ui.ROUTE_ALERTS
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
        if (runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), type) }.isFailure) {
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
        super.onDestroy()
    }

    private fun notification(): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Instant alerts connection", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while Ready stays connected to your Hub. You can hide it; the alerts themselves have their own category."
                    setShowBadge(false)
                }
            )
        }
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, ROUTE_ALERTS)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Watching for alerts from your Hub")
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ready_hub_alert_connection"
        private const val NOTIFICATION_ID = 4104

        fun wanted(s: ReminderSettings): Boolean = s.enabled && s.instantAlerts && (s.notifyHubAlerts || s.notifySensorAlerts)

        /** Starts or stops the service to match the settings. Android may refuse a start while the app is in the background. */
        suspend fun sync(context: Context, settings: ReminderSettings) {
            val app = context.applicationContext
            val intent = Intent(app, HubAlertService::class.java)
            if (wanted(settings) && ThemePreferences(app).getServerConfigSnapshot().isConfigured) {
                runCatching { ContextCompat.startForegroundService(app, intent) }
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
            } finally {
                pending.finish()
            }
        }
    }
}
