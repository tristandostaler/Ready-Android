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
import com.example.data.repository.ReceiveState
import com.example.data.repository.SendState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Keeps the app and its Wi-Fi awake while [com.example.data.repository.NearbyShare] gives or gets something, also with the screen off. Runs only that long. */
class ShareService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy { (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:share").apply { setReferenceCounted(false) } }
    @Suppress("DEPRECATION") // its successor only counts while the screen is on
    private val wifiLock by lazy { (applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ready:share")?.apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.SHARE, type, "Connecting", stop = "Stop sharing nearby" to PendingIntent.getService(this, BackgroundNotice.ID, Intent(this, ShareService::class.java).setAction(STOP), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))) { stopSelf(); return START_NOT_STICKY }
        val share = FieldsteadRepository.get(applicationContext).nearbyShare
        if (intent?.action == STOP) { share.stopSending(); share.stopReceiving() }
        if (running?.isActive != true) running = scope.launch {
            launch { while (true) { wakeLock.acquire(120_000L); runCatching { wifiLock?.acquire() }; delay(60_000L) } }
            combine(share.sending, share.receiving, ::text).distinctUntilChanged().conflate().collect {
                BackgroundNotice.update(this@ShareService, BackgroundNotice.Kind.SHARE, it)
                delay(1_000)
            }
        }
        return START_NOT_STICKY
    }

    private fun text(s: SendState, r: ReceiveState): String = when {
        r is ReceiveState.Running -> "Receiving" + if (r.total > 0) " · ${r.got * 100 / r.total}%" else ""
        s is SendState.On -> s.guests.count { it.here }.let { if (it == 0) "Waiting for the other phone" else "Sending to ${s.guests.filter { g -> g.here }.joinToString { g -> g.name }}" }
        else -> "Connecting"
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        runCatching { wifiLock?.let { if (it.isHeld) it.release() } }
        BackgroundNotice.stop(this, BackgroundNotice.Kind.SHARE)
        super.onDestroy()
    }

    companion object {
        private const val STOP = "stop"

        fun set(context: Context, on: Boolean) {
            val intent = Intent(context, ShareService::class.java)
            // Always started from the app's page. Not startForegroundService: a share that fails at once would stop it before it could show its notification, which Android punishes.
            if (on) runCatching { context.startService(intent) } else runCatching { context.stopService(intent) }
        }
    }
}
