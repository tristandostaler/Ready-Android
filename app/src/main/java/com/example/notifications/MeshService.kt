package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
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
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.RadioState
import com.example.mesh.UsbRadios
import com.example.ui.ROUTE_MESSAGES
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the connection to the MeshCore radio, also while the app is closed: messages arrive and wait their turn to be sent. Runs only when a radio was chosen. */
class MeshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:mesh").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Refused when Android does not allow a start now; opening the app starts it again.
        if (runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Connecting…"), type) }.isFailure) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running?.isActive != true) running = scope.launch {
            val messenger = FieldsteadRepository.get(applicationContext).messenger
            // The phone may be asleep: keep it awake while something is on its way.
            messenger.onBusy = { wakeLock.acquire(15_000L) }
            val shown = launch {
                messenger.radio.map { text(it) }.distinctUntilChanged().collect { t ->
                    runCatching { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(t)) }
                }
            }
            val hub = launch { while (true) { messenger.refresh(); delay(120_000L) } }
            // Plugged in again: no need to wait for the next try.
            val plugs = launch { UsbRadios.follow(applicationContext).drop(1).collect { if (it.isNotEmpty()) messenger.reconnectNow() } }
            messenger.runRadio()
            // The radio was removed.
            shown.cancel(); hub.cancel(); plugs.cancel()
            stopSelf()
        } else FieldsteadRepository.get(applicationContext).messenger.reconnectNow()
        return START_STICKY
    }

    private fun text(r: RadioState) = when (r.status) {
        RadioState.Status.ON -> "Connected to ${r.name}"
        RadioState.Status.LOST -> "Not connected. ${r.error}"
        else -> "Connecting…"
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "MeshCore radio connection", NotificationManager.IMPORTANCE_MIN).apply {
                    description = "Shown while Ready stays connected to your radio. You can hide it; messages have their own category."
                    setShowBadge(false)
                }
            )
        }
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, ROUTE_MESSAGES)
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("MeshCore radio")
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ready_mesh_connection"
        private const val NOTIFICATION_ID = 4106

        /** Starts or stops the service to match whether a radio was chosen. */
        suspend fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, MeshService::class.java)
            val radio = ThemePreferences(app).getMessaging().radio
            UsbRadios.openWhenPlugged(app, radio.startsWith("usb:"))
            if (radio.isNotEmpty()) runCatching { ContextCompat.startForegroundService(app, intent) }
            else runCatching { app.stopService(intent) }
        }
    }
}
