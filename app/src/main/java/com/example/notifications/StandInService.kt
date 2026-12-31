package com.example.notifications

import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.StandInState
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
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.STAND_IN, type, "Waiting for your family's phones", stop = "Stop standing in" to PendingIntent.getService(this, BackgroundNotice.ID, Intent(this, StandInService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))) { stopSelf(); return START_NOT_STICKY }
        val phones = FieldsteadRepository.get(applicationContext).standInPhones
        if (intent?.action == STOP) phones.stop()
        if (running?.isActive != true) running = scope.launch {
            launch { while (true) { wakeLock.acquire(120_000L); runCatching { wifiLock?.acquire() }; delay(60_000L) } }
            phones.state.map(::text).distinctUntilChanged().collect { BackgroundNotice.update(this@StandInService, BackgroundNotice.Kind.STAND_IN, it) }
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
        BackgroundNotice.stop(this, BackgroundNotice.Kind.STAND_IN)
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"

        fun set(context: Context, on: Boolean) {
            val intent = Intent(context, StandInService::class.java)
            // Always started from the app's page, as in ShareService.
            if (on) runCatching { context.startService(intent) } else runCatching { context.stopService(intent) }
        }
    }
}
