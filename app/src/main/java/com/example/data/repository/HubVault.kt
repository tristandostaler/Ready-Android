package com.example.data.repository

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import com.example.data.local.ServerConfig
import com.example.data.local.VaultFile
import com.example.data.local.VaultFiles
import com.example.data.remote.ReadyApiClient
import com.example.data.remote.ReadyApiException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.InputStream
import java.util.UUID

data class VaultTransfer(val name: String, val index: Int, val count: Int, val fraction: Float)

data class VaultState(
    val unlocked: Boolean = false,
    /** Unlocked on the Hub too: all files are listed. Otherwise only the copies on this phone are. */
    val withHub: Boolean = false,
    val files: List<VaultFile> = emptyList(),
    /** Copies on this phone; known without the password. */
    val savedCount: Int = 0,
    /** The copies on this phone were saved with an earlier vault password and stay closed. */
    val earlierPassword: Boolean = false,
    /** Copies can be saved (they can't before the earlier ones are dealt with, or on Android 7). */
    val canSave: Boolean = false,
    val transfer: VaultTransfer? = null
)

/**
 * The Hub's document vault on the phone. The vault password opens it: on the Hub, which hands out a short-lived token,
 * and here, for the copies kept on the phone ([VaultFiles]). Without the Hub the copies alone open. Token, key and file
 * names are only in memory, and are forgotten after [IDLE_MS] without use or [AWAY_MS] after leaving the app.
 */
class HubVault(
    context: Context,
    private val scope: CoroutineScope,
    private val api: ReadyApiClient,
    private val hub: Hub,
    /** Not in Android's own backups. */
    private val store: VaultFiles = VaultFiles(File(context.noBackupFilesDir, "vault"))
) {
    interface Hub {
        suspend fun reachable(): Boolean
        suspend fun <T> call(request: suspend (ServerConfig) -> T): T
        suspend fun saveCookie(cookie: String)
    }

    private class Session(val token: String?, @Volatile var key: String?, @Volatile var password: String?)

    private val resolver = context.contentResolver
    private val openedDir = File(context.cacheDir, "vault_open")
    private val saveCookie: suspend (String) -> Unit = { hub.saveCookie(it) }
    private val unlocking = Mutex()
    private val transferring = Mutex()
    @Volatile private var session: Session? = null
    private var idle: Job? = null
    private var away: Job? = null
    private var leftAt = 0L

    private val _state = MutableStateFlow(VaultState())
    val state: StateFlow<VaultState> = _state.asStateFlow()

    /** Counts the copies, and clears any file that was open when the app was last stopped. */
    suspend fun start() = withContext(Dispatchers.IO) {
        closeOpened()
        _state.update { it.copy(savedCount = store.count()) }
    }

    suspend fun unlock(password: String): Result<Unit> = attempt {
        unlocking.withLock {
            val token = try {
                if (hub.reachable()) {
                    JSONObject(hub.call { api.postJson(it, saveCookie, "/api/vault/unlock", JSONObject().put("password", password)) }).getString("token")
                } else null
            } catch (e: ReadyApiException) {
                // A Hub that can't answer, or was set up anew, must not keep the copies on this phone closed.
                val refused = e.errorCode == "VAULT_PASSWORD" || e.errorCode == "VAULT_THROTTLED"
                if (refused || store.count() == 0) {
                    throw if (e.errorCode == "VAULT_NOT_SET_UP") IllegalStateException("The Hub's vault is not set up yet. Set it up in the Hub's web app, under Document vault.") else e
                }
                null
            }
            val saved = store.count()
            // Before Android 8 the phone can't protect copies with a password; the Hub's files still open.
            var key = runCatching { store.unlock(password) }.getOrNull()
            if (token == null) {
                if (saved == 0) throw IllegalStateException("The vault opens through your Hub, and it can't be reached now. No vault files are saved on this phone.")
                if (key == null) throw IllegalStateException("Wrong password. The files saved on this phone open with the vault password they were saved with.")
            }
            val earlier = key == null && saved > 0
            if (key == null && !earlier) key = runCatching { store.protect(password) }.getOrNull()
            val s = Session(token, key, password.takeIf { earlier })
            session = s
            try {
                refresh(s)
            } catch (e: Throwable) {
                lock()
                throw e
            }
        }
        touch()
    }

    fun lock() {
        val token = session?.token
        session = null
        idle?.cancel()
        away?.cancel()
        closeOpened()
        _state.value = VaultState(savedCount = store.count())
        if (token != null) scope.launch {
            runCatching { if (hub.reachable()) hub.call { api.postJson(it, saveCookie, "/api/vault/lock", JSONObject(), header(token)) } }
        }
    }

    /** The app left the screen: lock soon, but leave time to look something up elsewhere or pick a folder. */
    fun onAway() {
        if (session == null) return
        leftAt = SystemClock.elapsedRealtime()
        away?.cancel()
        away = scope.launch { delay(AWAY_MS); lockWhenDone() }
    }

    fun onBack() {
        away?.cancel()
        // The timer does not run while Android has the app frozen.
        if (session != null && leftAt > 0 && SystemClock.elapsedRealtime() - leftAt > AWAY_MS && !transferring.isLocked) lock()
        leftAt = 0
    }

    private fun touch() {
        idle?.cancel()
        idle = scope.launch { delay(IDLE_MS); lockWhenDone() }
    }

    private suspend fun lockWhenDone() {
        while (transferring.isLocked) delay(1000)
        lock()
    }

    suspend fun reload(): Result<Unit> = attempt { refresh(current()); touch() }

    private suspend fun refresh(s: Session) {
        val copies = s.key?.let(store::list).orEmpty().associateBy { it.key }
        val listed = s.token?.let { token ->
            val rows = JSONArray(asking(s) { hub.call { api.getText(it, saveCookie, "/api/vault/files", header(token)) } })
            (0 until rows.length()).map { VaultFile.fromJson(rows.getJSONObject(it)) }
        }
        val files = if (listed == null) copies.values.toList() else {
            val keys = listed.map { it.key }.toSet()
            listed.map { f -> f.copy(saved = f.key in copies, outdated = copies[f.key]?.let { it.updatedAt != f.updatedAt } ?: false) } +
                copies.values.filter { it.key !in keys }.map { it.copy(onHub = false) }
        }
        publish(s) {
            it.copy(
                unlocked = true, withHub = s.token != null, files = files.sortedBy { f -> f.name.lowercase() },
                savedCount = store.count(), earlierPassword = s.password != null, canSave = s.key != null && s.token != null
            )
        }
    }

    /** Copies the files to this phone, encrypted. Those already here and up to date are left alone. */
    suspend fun keep(files: List<VaultFile>): Result<Int> = attempt {
        val s = current()
        val key = s.key ?: throw IllegalStateException("Files can't be saved on this phone right now.")
        val todo = files.filter { it.onHub && (!it.saved || it.outdated) }
        transfer {
            try {
                todo.forEachIndexed { i, f ->
                    needSpace(f)
                    fromHub(s, f) { input ->
                        var done = 0L
                        store.save(key, f, input) { n -> done += n; progress(s, VaultTransfer(f.name, i, todo.size, fraction(done, f))) }
                    }
                }
            } finally {
                publish(s) { it.copy(transfer = null) }
                if (session === s) relist(s, key)
            }
        }
        todo.size
    }

    /** Removes the copy from this phone. The Hub's file is not touched. */
    suspend fun forget(f: VaultFile): Result<Unit> = attempt {
        val s = current()
        val key = s.key ?: throw IllegalStateException("The files saved on this phone are locked.")
        store.remove(key, f)
        relist(s, key)
    }

    /** Which files are saved may have changed; what the Hub lists has not. */
    private fun relist(s: Session, key: String) {
        val copies = store.list(key).associateBy { it.key }
        publish(s) { st ->
            st.copy(
                files = st.files.filter { it.onHub && st.withHub || it.key in copies }
                    .map { f -> f.copy(saved = f.key in copies, outdated = f.onHub && copies[f.key]?.let { it.updatedAt != f.updatedAt } ?: false) },
                savedCount = store.count()
            )
        }
    }

    /** After the vault password was changed: opens the copies with [earlier] and protects them with the current one. */
    suspend fun carryOver(earlier: String): Result<Unit> = attempt {
        val s = current()
        val now = s.password ?: return@attempt
        val key = store.unlock(earlier) ?: throw IllegalStateException("That is not the password these files were saved with.")
        store.protect(now, key)
        s.key = key
        s.password = null
        refresh(s)
    }

    /** Gives up the copies saved with an earlier password. */
    suspend fun dropEarlier(): Result<Unit> = attempt {
        val s = current()
        val now = s.password ?: return@attempt
        store.removeAll()
        s.key = store.protect(now)
        s.password = null
        refresh(s)
    }

    /** A readable copy in the app's cache, for the viewer. It is deleted by [closeOpened], when the viewer closes or the vault locks. */
    suspend fun open(f: VaultFile): Result<File> = attempt {
        val s = current()
        needSpace(f)
        val dir = File(openedDir, UUID.randomUUID().toString()).apply { mkdirs() }
        val file = File(dir, "file.${extension(f)}")
        try {
            transfer { copyTo(s, f, file.outputStream()) }
            if (session !== s) throw CancellationException("Locked")
            file
        } catch (e: Throwable) {
            dir.deleteRecursively()
            throw e
        }
    }

    /** Saves a readable, unprotected copy where the user chose. */
    suspend fun export(f: VaultFile, to: Uri): Result<Unit> = attempt {
        try {
            val s = current()
            transfer { copyTo(s, f, resolver.openOutputStream(to, "w") ?: throw IllegalStateException("Could not write to that place")) }
        } catch (e: Throwable) {
            runCatching { android.provider.DocumentsContract.deleteDocument(resolver, to) }
            throw e
        }
    }

    fun closeOpened() {
        openedDir.deleteRecursively()
    }

    private suspend fun copyTo(s: Session, f: VaultFile, out: java.io.OutputStream) {
        val caller = currentCoroutineContext()
        var done = 0L
        try {
            out.use { o ->
                val copy: (InputStream) -> Unit = { input ->
                    val b = ByteArray(1 shl 16)
                    while (true) {
                        caller.ensureActive()
                        val n = input.read(b)
                        if (n < 0) break
                        o.write(b, 0, n)
                        done += n
                        progress(s, VaultTransfer(f.name, 0, 1, fraction(done, f)))
                    }
                }
                val key = s.key
                // An outdated copy still opens when the Hub can't be asked.
                if (f.saved && key != null && (!f.outdated || s.token == null)) store.open(key, f, copy) else fromHub(s, f, copy)
            }
            if (done != f.size) throw IllegalStateException("${f.name} did not arrive complete. Try again.")
        } finally {
            publish(s) { it.copy(transfer = null) }
        }
    }

    private suspend fun fromHub(s: Session, f: VaultFile, use: (InputStream) -> Unit) {
        val token = s.token ?: throw IllegalStateException("${f.name} is not saved on this phone.")
        asking(s) { hub.call { api.download(it, saveCookie, "/api/vault/files/${f.id}", header(token), use) } }
    }

    /** The Hub forgets its token after ten minutes without requests, or when it restarts: then lock here too. */
    private suspend fun <T> asking(s: Session, request: suspend () -> T): T = try {
        request()
    } catch (e: ReadyApiException) {
        if (e.errorCode == "VAULT_LOCKED") {
            if (session === s) lock()
            throw IllegalStateException("The vault locked itself. Enter the password again.")
        }
        throw e
    }

    private suspend fun <T> transfer(block: suspend () -> T): T = transferring.withLock { block() }.also { touch() }

    private fun current(): Session = session ?: throw IllegalStateException("The vault is locked. Enter the password again.")

    /** A session that was locked meanwhile must not bring its files back on screen. */
    @Synchronized
    private fun publish(s: Session, change: (VaultState) -> VaultState) {
        _state.update { if (session === s) change(it) else it }
    }

    private fun progress(s: Session, t: VaultTransfer) {
        if (session !== s) throw CancellationException("Locked")
        val shown = _state.value.transfer
        if (shown == null || shown.index != t.index || t.fraction - shown.fraction >= 0.01f) publish(s) { it.copy(transfer = t) }
    }

    private fun fraction(done: Long, f: VaultFile) = (done.toFloat() / f.size.coerceAtLeast(1)).coerceIn(0f, 1f)

    private fun needSpace(f: VaultFile) {
        if (f.size + SPACE_TO_LEAVE > openedDir.apply { mkdirs() }.usableSpace) throw IllegalStateException("Not enough free space on this phone for ${f.name}.")
    }

    private fun header(token: String) = mapOf("x-vault-token" to token)

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            Result.failure(IllegalStateException("The vault was locked."))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    companion object {
        const val IDLE_MS = 10 * 60 * 1000L
        const val AWAY_MS = 60 * 1000L

        private val VIEWABLE = setOf("pdf", "jpg", "jpeg", "png", "webp", "gif", "heic", "txt", "md", "csv", "json", "html", "eml")

        internal fun extension(f: VaultFile): String {
            val fromMime = when (f.mime.substringBefore(';').lowercase()) {
                "application/pdf" -> "pdf"
                "image/jpeg", "image/jpg" -> "jpg"
                "image/png" -> "png"
                "image/webp" -> "webp"
                "image/gif" -> "gif"
                "image/heic", "image/heif" -> "heic"
                "text/html" -> "html"
                "text/plain" -> "txt"
                "message/rfc822" -> "eml"
                else -> null
            }
            return fromMime ?: f.name.substringAfterLast('.', "").lowercase().takeIf { it.matches(Regex("[a-z0-9]{1,5}")) } ?: "bin"
        }

        /** The app can show it; anything else can only be saved elsewhere and opened in another app. */
        fun canShow(f: VaultFile): Boolean = extension(f).let { it in VIEWABLE && (it in setOf("pdf", "jpg", "jpeg", "png", "webp", "gif", "heic") || f.size < 5_000_000) }
    }
}
