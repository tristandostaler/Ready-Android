package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.example.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/** A version of the app on its releases page, or on a phone nearby: then [url] is empty. [sha256]: of the APK, as GitHub or that phone tells it. */
data class AppRelease(val version: String, val url: String, val size: Long, val sha256: String, val notes: String) {
    val isNear get() = url.isEmpty()
    /** Its name among phones ([NearSources]). */
    val key get() = "app:$version:$sha256"
    fun toJson(): JSONObject = JSONObject().put("version", version).put("url", url).put("size", size).put("sha256", sha256).put("notes", notes)

    companion object {
        fun fromJson(o: JSONObject) = AppRelease(o.getString("version"), o.getString("url"), o.getLong("size"), o.getString("sha256"), o.getString("notes"))

        /** Null when the release has nothing this phone could install. Only files below [downloads] count. */
        fun fromGitHub(o: JSONObject, downloads: String): AppRelease? {
            val version = o.optString("tag_name").removePrefix("v")
            if (!VERSION.matches(version)) return null
            val notes = o.optString("body")
            // Written by release-apk.yml when it had no signing key: such an APK cannot update an installed app.
            if ("**Test build:**" in notes) return null
            val assets = o.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.optJSONObject(it) }.filterNotNull().firstOrNull { it.optString("name").endsWith(".apk") } ?: return null
            val url = apk.optString("browser_download_url")
            val sha = apk.optString("digest").removePrefix("sha256:")
            val size = apk.optLong("size")
            if (!url.startsWith(downloads) || !SHA.matches(sha) || size !in 1..MAX_BYTES) return null
            return AppRelease(version, url, size, sha, notes.trim())
        }

        /** What a phone nearby offers; null when it makes no sense. */
        fun fromPhone(o: JSONObject): AppRelease? {
            val r = AppRelease(o.optString("version"), "", o.optLong("size"), o.optString("sha256"), o.optString("notes").take(MAX_NOTES).trim())
            return r.takeIf { VERSION.matches(it.version) && SHA.matches(it.sha256) && it.size in 1..MAX_BYTES }
        }
        fun isKey(key: String) = KEY.matches(key)

        /** Compares number by number: 1.100 is newer than 1.99. */
        fun isNewer(version: String, than: String): Boolean {
            if (!VERSION.matches(version) || !VERSION.matches(than)) return false
            val a = version.split('.').map { it.toInt() }
            val b = than.split('.').map { it.toInt() }
            for (i in 0 until maxOf(a.size, b.size)) (a.getOrElse(i) { 0 } compareTo b.getOrElse(i) { 0 }).let { if (it != 0) return it > 0 }
            return false
        }

        private val VERSION = Regex("""\d{1,6}(\.\d{1,6}){1,3}""")
        private val SHA = Regex("[0-9a-f]{64}")
        private val KEY = Regex("""app:\d{1,6}(\.\d{1,6}){1,3}:[0-9a-f]{64}""")
        const val MAX_NOTES = 5_000
        private const val MAX_BYTES = 300L * 1024 * 1024
    }
}

/** [available]: a version newer than this one. [got]: bytes here so far while [downloading]. [ready]: the whole file is here, checked. */
data class UpdateState(
    val available: AppRelease? = null,
    val checkedAt: Long = 0,
    val checking: Boolean = false,
    val downloading: Boolean = false,
    val got: Long = 0,
    val ready: Boolean = false,
    /** The user chose "Later" for this version: no card on the dashboard. */
    val hidden: Boolean = false,
    val error: String = ""
)

/** The app as this phone can give it to another one: from [file], or from the releases page when there is none. [signers]: hashes of its keys, empty when not known. */
class AppOffer(val release: AppRelease, val signers: Set<String>, val file: File?)

/**
 * Updates of the app itself, from its releases on GitHub or from a phone nearby that has a newer one ([near]). It only looks, downloads and checks the file: Android's own
 * installer asks the user, and refuses an APK signed with another key. Nothing about the user or the plan is sent.
 */
class AppUpdater(
    private val context: Context,
    private val scope: CoroutineScope,
    val current: String = BuildConfig.VERSION_NAME,
    private val latestUrl: String = "https://api.github.com/repos/$REPO/releases/latest",
    private val downloads: String = "https://github.com/$REPO/releases/download/",
    /** The file this app was installed from. */
    private val installed: () -> File? = { context.applicationInfo.let { a -> a.sourceDir?.takeIf { a.splitSourceDirs.isNullOrEmpty() }?.let(::File)?.takeIf { it.isFile } } },
    /** Why a downloaded file cannot be installed over this app, or null. */
    private val problemWith: (File) -> String? = { problemWith(context, it) }
) {
    @Volatile var near: NearSources? = null
    /** The newest that phones around have now, when it is newer than this app. */
    @Volatile private var offered: AppRelease? = null
    private val saved = context.getSharedPreferences("ready_app_update", Context.MODE_PRIVATE)
    private val dir = File(context.cacheDir, "update")
    private val client by lazy { OkHttpClient.Builder().connectTimeout(30, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build() }
    private val looking = Mutex()
    private var job: Job? = null
    @Volatile private var call: Call? = null

    private val _state = MutableStateFlow(remembered())
    val state: StateFlow<UpdateState> = _state.asStateFlow()

    private fun fileOf(r: AppRelease) = File(dir, "Ready-${r.version}-${r.sha256.take(12)}.apk")

    /** Only a complete, checked file has this name. */
    private fun isHere(r: AppRelease) = fileOf(r).length() == r.size

    /** What the last look found. After an update there is nothing left of it, nor of the file. */
    private fun remembered(): UpdateState {
        val r = saved.getString("latest", null)?.let { runCatching { AppRelease.fromJson(JSONObject(it)) }.getOrNull() }?.takeIf { AppRelease.isNewer(it.version, current) }
        if (r == null) dir.listFiles()?.forEach { it.delete() }
        return UpdateState(available = r, checkedAt = saved.getLong("checked", 0), ready = r != null && isHere(r), hidden = r != null && saved.getString("hidden", "") == r.version)
    }

    fun isDue(now: Long = System.currentTimeMillis()) = now - _state.value.checkedAt !in 0 until EVERY_MS

    // ---- Phones nearby ----

    private val mySigners by lazy { signersOf(context) }
    private val own by lazy { installed()?.let { f -> AppOffer(AppRelease(current, "", f.length(), sha256(f), ""), mySigners, f) } }

    /** What this phone can give to others: itself, and a newer version that it has or knows of. */
    suspend fun offers(): List<AppOffer> = withContext(Dispatchers.IO) {
        val new = _state.value.available
        listOfNotNull(own, new?.let { r -> fileOf(r).takeIf { isHere(r) }?.let { AppOffer(r, mySigners, it) } ?: r.takeIf { !it.isNear }?.let { AppOffer(it, emptySet(), null) } })
    }

    /** Asks phones nearby whether one has a newer version. True when there is one. */
    suspend fun lookNearby(): Boolean = looking.withLock { askPhones() }

    private suspend fun askPhones(): Boolean {
        offered = near?.apps()?.filter { (r, signers) -> AppRelease.isNewer(r.version, current) && (signers.isEmpty() || mySigners.isEmpty() || signers.any { it in mySigners }) }
            ?.map { it.first }?.reduceOrNull { a, b -> if (AppRelease.isNewer(b.version, a.version)) b else a }
        val r = offered ?: return false
        _state.value.available.let { a -> if (a == null || AppRelease.isNewer(r.version, a.version) || a.isNear && a.version == r.version) keep(r) }
        return true
    }

    private fun keep(newer: AppRelease?) {
        // A download under way goes on with the version it began with; the next look offers the newer one.
        if (_state.value.downloading) return
        saved.edit().apply { if (newer == null) remove("latest") else putString("latest", newer.toJson().toString()) }.apply()
        _state.update { it.copy(available = newer, ready = newer != null && isHere(newer), hidden = newer != null && saved.getString("hidden", "") == newer.version) }
    }

    /** Asks GitHub, and phones nearby, for the newest version. False when nobody answered; what was known stays. */
    suspend fun check(): Boolean = looking.withLock {
        _state.update { it.copy(checking = true, error = "") }
        val fromPhone = askPhones()
        try {
            val found = withContext(Dispatchers.IO) { AppRelease.fromGitHub(latest(), downloads) }
            val newer = found?.takeIf { AppRelease.isNewer(it.version, current) }
            val now = System.currentTimeMillis()
            saved.edit().putLong("checked", now).apply()
            _state.update { it.copy(checkedAt = now) }
            keep(offered?.takeIf { newer == null || AppRelease.isNewer(it.version, newer.version) } ?: newer)
            true
        } catch (e: IOException) {
            if (!fromPhone) _state.update { it.copy(error = "Could not look for updates: ${reason(e)}") }
            fromPhone
        } finally {
            _state.update { it.copy(checking = false) }
        }
    }

    private fun latest(): JSONObject {
        val request = Request.Builder().url(latestUrl).header("User-Agent", AGENT).header("Accept", "application/vnd.github+json").build()
        return client.newCall(request).execute().use { r ->
            if (!r.isSuccessful) throw Refused("GitHub answered ${r.code}")
            try { JSONObject(r.body?.string().orEmpty()) } catch (e: JSONException) { throw Refused("GitHub sent an unreadable answer") }
        }
    }

    /** Gets the file, in the background. One that was cut off goes on where it stopped. */
    @Synchronized fun download() {
        val r = _state.value.available ?: return
        // One that has just failed may still be ending: the new one waits for it.
        if (job?.isActive == true && _state.value.downloading || _state.value.ready) return
        _state.update { it.copy(downloading = true, got = 0, error = "") }
        val before = job
        job = scope.launch(Dispatchers.IO) {
            try {
                // One that was just stopped may still be writing to the same file.
                before?.join()
                _state.update { it.copy(downloading = true, error = "") }
                fetch(r)
                _state.update { it.copy(downloading = false, ready = true) }
            } catch (e: Exception) {
                val stopped = e is CancellationException || job?.isCancelled == true
                _state.update { it.copy(downloading = false, error = if (stopped) "" else "Could not get the update: ${reason(e)}") }
                if (e is CancellationException) throw e
            } finally { call = null }
        }
    }

    @Synchronized fun cancel() { job?.cancel(); call?.cancel() }

    private suspend fun fetch(r: AppRelease) {
        val to = fileOf(r)
        val part = File(dir, "${to.name}.part")
        dir.mkdirs()
        dir.listFiles()?.forEach { if (it != part) it.delete() }
        if (part.length() > r.size) part.delete()
        if (part.length() < r.size) fromPhones(r, part)
        if (part.length() < r.size) {
            if (r.isNear) throw Refused("the phone that has it is out of reach. Try again when it is near, or with internet.")
            val from = part.length()
            val request = Request.Builder().url(r.url).header("User-Agent", AGENT).header("Accept-Encoding", "identity").apply { if (from > 0) header("Range", "bytes=$from-") }.build()
            val asked = client.newCall(request).also { call = it }
            kotlin.coroutines.coroutineContext.ensureActive()
            asked.execute().use { answer ->
                if (!answer.isSuccessful) throw Refused("GitHub answered ${answer.code}")
                val goesOn = answer.code == 206
                var got = if (goesOn) from else 0
                _state.update { it.copy(got = got) }
                FileOutputStream(part, goesOn).use { out ->
                    val input = answer.body?.byteStream() ?: throw IOException("empty answer")
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        kotlin.coroutines.coroutineContext.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        got += n
                        if (got > r.size) break
                        out.write(buffer, 0, n)
                        _state.update { it.copy(got = got) }
                    }
                    if (got > r.size) { part.delete(); throw Refused(DAMAGED) }
                }
            }
            if (part.length() < r.size) throw IOException("the connection was cut")
        }
        if (sha256(part) != r.sha256) { part.delete(); throw Refused(DAMAGED) }
        problemWith(part)?.let { part.delete(); throw Refused(it) }
        if (!part.renameTo(to)) throw Refused("the file could not be saved")
    }

    /** Gets it, or the rest of it, from phones that have the same file, and from GitHub beside them. What is still missing afterwards comes from GitHub alone. */
    private suspend fun fromPhones(r: AppRelease, part: File) {
        val near = near?.takeIf { it.around.value.isNotEmpty() } ?: return
        try {
            near.fetch(listOf(r.key), part, own = if (r.isNear) null else ({ WebPieces.open(client, r.url) }), known = r.size, onBytes = { got -> _state.update { it.copy(got = got) } })
        } catch (e: IOException) { if (e is Refused) throw e }
    }

    /** Opens Android's installer on the downloaded file. Null when the file is gone, e.g. because Android cleared the cache. */
    fun installIntent(): Intent? {
        val r = _state.value.available ?: return null
        if (!isHere(r)) { _state.update { it.copy(ready = false) }; return null }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", fileOf(r))
        return Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /** "Later" on the dashboard: quiet until there is a still newer version. */
    fun hide() {
        val r = _state.value.available ?: return
        saved.edit().putString("hidden", r.version).apply()
        _state.update { it.copy(hidden = true) }
    }

    /** The version to notify of: each only once. */
    fun toNotify(): AppRelease? = _state.value.takeIf { !it.hidden }?.available?.takeIf { saved.getString("notified", "") != it.version }
    fun notified(r: AppRelease) = saved.edit().putString("notified", r.version).apply()

    /** An answer that can be shown as it is; other failures are about the connection. */
    private class Refused(message: String) : IOException(message)

    private fun reason(e: Exception) = if (e is Refused) e.message.orEmpty() else "no connection to GitHub or a phone that has it, or it was cut. Try again."

    companion object {
        private const val REPO = "tristandostaler/Ready-Android"
        const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"
        private const val AGENT = "Ready-Android"
        private const val DAMAGED = "the file arrived damaged. Try again."
        const val EVERY_MS = 24 * 60 * 60 * 1000L

        private fun sha256(f: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            f.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) { val n = input.read(buffer); if (n < 0) break; digest.update(buffer, 0, n) }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        /** Android's installer refuses these too, but does not say why. */
        private fun problemWith(context: Context, apk: File): String? {
            val pm = context.packageManager
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val new = pm.getPackageArchiveInfo(apk.path, flags) ?: return "Android cannot read the file."
            val old = pm.getPackageInfo(context.packageName, flags)
            if (new.packageName != old.packageName) return "the file is another app."
            if (PackageInfoCompat.getLongVersionCode(new) <= PackageInfoCompat.getLongVersionCode(old)) return "the file is not newer than this app."
            val (a, b) = signers(new) to signers(old)
            // Some versions of Android do not tell the signers of a file. The installer checks them anyway.
            if (a.isNotEmpty() && b.isNotEmpty() && a.intersect(b).isEmpty()) {
                return "it is signed with another key than this app, so Android cannot install it over this one. Back up your data before you uninstall anything."
            }
            return null
        }

        private fun signersOf(context: Context): Set<String> = runCatching {
            @Suppress("DEPRECATION")
            val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            signers(context.packageManager.getPackageInfo(context.packageName, flags)).map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
        }.getOrDefault(emptySet())

        @Suppress("DEPRECATION")
        private fun signers(p: PackageInfo): Set<String> {
            val all = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                p.signingInfo?.let { if (it.hasMultipleSigners()) it.apkContentsSigners else it.signingCertificateHistory }
            } else p.signatures
            return all.orEmpty().map { it.toCharsString() }.toSet()
        }
    }
}
