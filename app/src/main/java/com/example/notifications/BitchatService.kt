package com.example.notifications

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.example.bitchat.BitBluetooth
import com.example.bitchat.BitPeer
import com.example.data.local.ThemePreferences
import com.example.data.repository.FieldsteadRepository
import com.example.nearby.NearSupport
import com.example.nearby.Way
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps this phone in Bitchat's Bluetooth mesh, also while the app is closed. Off until the user turns it on. */
class BitchatService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var running: Job? = null
    private var talking: Job? = null
    private val wakeLock by lazy {
        (getSystemService(Context.POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ready:bitchat").apply { setReferenceCounted(false) }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 10 and 11 count finding phones as using the location, which a service may only do when it says so.
        val location = Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.R && NearSupport.allowed(this, Way.BLUETOOTH)
        val type = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) 0 else ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or if (location) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        // Refused when Android does not allow a start now; opening the app starts it again.
        if (!BackgroundNotice.start(this, BackgroundNotice.Kind.BITCHAT, type, SEARCHING)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (running?.isActive != true) {
            val messenger = FieldsteadRepository.get(applicationContext).messenger
            val bitchat = messenger.bitchat
            // The phone may be asleep: keep it awake while something is on its way.
            bitchat.onBusy = { wakeLock.acquire(10_000L) }
            talking = scope.launch { bitchat.run() }
            running = scope.launch {
                launch { bitchat.mesh.peers.map(::text).distinctUntilChanged().collect { BackgroundNotice.update(this@BitchatService, BackgroundNotice.Kind.BITCHAT, it) } }
                // What the Hub has may be for someone out of its reach.
                launch { while (true) { messenger.refresh(); delay(120_000L) } }
                BitBluetooth(applicationContext, bitchat.mesh, bitchat::problem).run()
            }
        }
        return START_STICKY
    }

    private fun text(peers: List<BitPeer>): String {
        val family = peers.mapNotNull { it.family }.distinct()
        val others = peers.count { it.family == null }
        return if (peers.isEmpty()) SEARCHING else listOfNotNull(
            "In reach: ${family.joinToString()}".takeIf { family.isNotEmpty() }, (if (others == 1) "1 other phone" else "$others other phones").takeIf { others > 0 }
        ).joinToString(", ")
    }

    override fun onDestroy() {
        // Says goodbye while it is still connected.
        runBlocking { withTimeoutOrNull(500) { talking?.cancelAndJoin(); delay(150) } }
        scope.cancel()
        if (wakeLock.isHeld) wakeLock.release()
        BackgroundNotice.stop(this, BackgroundNotice.Kind.BITCHAT)
        super.onDestroy()
    }

    companion object {
        private const val SEARCHING = "Looking for phones with Bitchat"

        /** Starts or stops the service to match the settings. */
        suspend fun sync(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, BitchatService::class.java)
            val s = ThemePreferences(app).getMessaging()
            if (s.bitchat && s.ready) BackgroundNotice.launch(app, BackgroundNotice.Kind.BITCHAT, intent) else runCatching { app.stopService(intent) }
        }
    }
}
