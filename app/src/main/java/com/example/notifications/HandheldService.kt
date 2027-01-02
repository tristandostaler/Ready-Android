package com.example.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.data.repository.HandheldState
import com.example.data.repository.RadioState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps the connection to the packet modem of a handheld radio, also while the app is closed. Runs only when one was chosen. */
class HandheldService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:handheld").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0
        // Refused when Android does not allow a start now; opening the app starts it again.
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.HANDHELD, type, "Connecting…")) {
            stopSelf()
            return START_NOT_STICKY
        }
        val messenger = FieldsteadRepository.get(applicationContext).messenger
        if (running?.isActive != true) running = scope.launch {
            val shown = launch { messenger.handheldState.map(::text).distinctUntilChanged().collect { BackgroundNotice.update(this@HandheldService, BackgroundNotice.Kind.HANDHELD, it) } }
            val hub = launch { while (true) { messenger.refresh(); delay(120_000L) } }
            // A message takes seconds on the air, and its confirmation comes some seconds later.
            messenger.runHandheld(onBusy = { wakeLock.acquire(25_000L) })
            shown.cancel(); hub.cancel()
            stopSelf()
        } else messenger.reconnectHandheld()
        return START_STICKY
    }

    private fun text(s: HandheldState) = when (s.status) {
        RadioState.Status.ON -> "Connected"
        RadioState.Status.LOST -> "Not connected. ${s.error}"
        else -> "Connecting…"
    }

    override fun onDestroy() {
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.HANDHELD)
        super.onDestroy()
    }

    companion object {
        /** Starts or stops the service to match whether a handheld radio was chosen. */
        suspend fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, HandheldService::class.java)
            if (ThemePreferences(app).getMessaging().handheld.isNotEmpty()) BackgroundNotice.launch(app, BackgroundNotice.Kind.HANDHELD, intent)
            else runCatching { app.stopService(intent) }
        }
    }
}
