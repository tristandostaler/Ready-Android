package com.example.notifications

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.StandInState
import com.example.ui.ROUTE_STAND_IN
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the app and its Wi-Fi awake while this phone stands in for the Hub, also with the screen off. Runs only from the user's tap until it is stopped. */
class StandInService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy { (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:standin").apply { setReferenceCounted(false) } }
    @Suppress("DEPRECATION") // its successor only counts while the screen is on
    private val wifiLock by lazy { (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ready:standin")?.apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        if (runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification("Waiting for your family's phones"), type) }.isFailure) { stopSelf(); return START_NOT_STICKY }
        val phones = FieldsteadRepository.get(applicationContext).standInPhones
        if (intent?.action == STOP) phones.stop()
        if (running?.isActive != true) running = scope.launch {
            launch { while (true) { wakeLock.acquire(120_000L); runCatching { wifiLock?.acquire() }; delay(60_000L) } }
            phones.state.map(::text).distinctUntilChanged().collect { (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).notify(NOTIFICATION_ID, notification(it)) }
        }
        return START_NOT_STICKY
    }

    private fun text(s: StandInState): String = when {
        s.hubBack -> "The Hub is back. You can stop this."
        s.guests.isEmpty() -> "Waiting for your family's phones"
        else -> "Used by ${s.guests.keys.joinToString()}"
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        super.onDestroy()
    }

    private fun notification(text: String): Notification {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Stand-in Hub", NotificationManager.IMPORTANCE_LOW).apply { description = "Shown while this phone stands in for your Hub."; setShowBadge(false) }
        )
        val open = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(ReadyReminderScheduler.EXTRA_START_ROUTE, ROUTE_STAND_IN)
        }
        val immutable = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return NotificationCompat.Builder(this, CHANNEL_ID).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("Standing in for the Hub").setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW).setOngoing(true).setOnlyAlertOnce(true)
            .setContentIntent(PendingIntent.getActivity(this, NOTIFICATION_ID, open, immutable))
            .addAction(0, "Stop", PendingIntent.getService(this, NOTIFICATION_ID, Intent(this, StandInService::class.java).setAction(STOP), immutable))
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "ready_stand_in"
        private const val NOTIFICATION_ID = 4109
        private const val STOP = "stop"

        fun set(context: Context, on: Boolean) {
            val intent = Intent(context, StandInService::class.java)
            // Always started from the app's page, as in ShareService.
            if (on) runCatching { context.startService(intent) } else runCatching { context.stopService(intent) }
        }
    }
}
