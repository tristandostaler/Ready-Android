package com.example.data.repository

import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.FileProvider
import com.example.BuildConfig
import com.example.data.local.ThemePreferences
import com.example.mesh.hex
import com.example.nearby.JoinedWifi
import com.example.nearby.NearCrypto
import com.example.nearby.OwnWifi
import com.example.nearby.ShareClient
import com.example.nearby.ShareGuest
import com.example.nearby.ShareLink
import com.example.nearby.ShareNetwork
import com.example.nearby.ShareServer
import com.example.notifications.ShareService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

sealed interface SendState {
    data object Off : SendState
    data class Starting(val step: String) : SendState
    /** Others can get it now. [items]: how many things besides the app. */
    data class On(val link: ShareLink, val app: Boolean, val items: Int, val bytes: Long, val guests: List<ShareGuest> = emptyList(), val downloads: Long = 0) : SendState
    data class Failed(val message: String) : SendState
}

/** What the user chose to do with an offer. */
data class ReceiveChoice(val items: Set<Int>, val myOwn: Boolean, val removeExamples: Boolean)

sealed interface ReceiveState {
    data object Idle : ReceiveState
    data class Connecting(val step: String) : ReceiveState
    /** Android has to be told by hand: this version does not let an app join a network. */
    data class JoinWifi(val link: ShareLink) : ReceiveState
    data class Offer(val from: String, val app: String, val items: List<OfferedItem>, val examples: Int, val hub: Boolean, val myName: String) : ReceiveState
    data class Running(val step: String, val got: Long, val total: Long) : ReceiveState
    data class Done(val from: String, val result: ShareResult, val hub: Boolean) : ReceiveState
    /** [again]: whether trying again can go on from here. */
    data class Failed(val message: String, val again: Boolean) : ReceiveState
}

/**
 * Giving Ready itself, and anything in it, to phones nearby. This phone makes a Wi-Fi network (or uses the one both are on) and shows a code. A phone without Ready
 * opens the page of [ShareServer] and gets the app there; one that has it gets what was chosen. Nothing goes over the internet or through the Hub.
 *
 * It lives here and not on its page, so that a long transfer goes on when the page is left; [ShareService] keeps the app awake meanwhile.
 */
class NearbyShare(
    private val context: Context, private val scope: CoroutineScope, private val contents: ShareContents, private val prefs: ThemePreferences,
    /** Set while the Wi-Fi is needed here. */
    private val wifiBusy: MutableStateFlow<Boolean>,
    private val background: (Boolean) -> Unit = { ShareService.set(context, it) },
    private val waits: List<Long> = listOf(1_000, 2_000, 4_000, 8_000, 15_000)
) {
    private val network = ShareNetwork(context)
    private val _sending = MutableStateFlow<SendState>(SendState.Off)
    val sending: StateFlow<SendState> = _sending
    private val _receiving = MutableStateFlow<ReceiveState>(ReceiveState.Idle)
    val receiving: StateFlow<ReceiveState> = _receiving
    private var sendJob: Job? = null
    private var receiveJob: Job? = null

    private fun inUse() {
        val on = sendJob?.isActive == true || receiveJob?.isActive == true
        wifiBusy.value = on
        background(on)
    }

    // ---------------- The app itself ----------------

    /** The installed app, as a file others can install. Null when this phone got it in parts, which do not work elsewhere. */
    private val apk: File? get() = context.applicationInfo.let { a -> a.sourceDir?.takeIf { a.splitSourceDirs.isNullOrEmpty() }?.let(::File)?.takeIf { it.isFile } }
    val apkBytes: Long get() = apk?.length() ?: 0
    private val apkName = "Ready-${BuildConfig.VERSION_NAME}.apk"

    /** Hands the app to Android's own share sheet: Quick Share, Bluetooth, a messenger. */
    suspend fun apkIntent(): Intent = withContext(Dispatchers.IO) {
        val from = apk ?: throw IOException(IN_PARTS)
        val to = File(File(context.cacheDir, "share").apply { mkdirs() }, apkName)
        if (to.length() != from.length()) { to.parentFile!!.listFiles()?.forEach { it.delete() }; from.copyTo(to, overwrite = true) }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", to)
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/vnd.android.package-archive").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                .apply { clipData = android.content.ClipData.newRawUri(apkName, uri) }, "Send the Ready app"
        )
    }

    // ---------------- Giving ----------------

    suspend fun list(): List<ShareItem> = contents.list()
    fun ownWifiProblem() = network.problem()

    /** Starts to share [items] and the app. [ownWifi]: over a network this phone makes; else over those it is on. */
    @Synchronized fun send(items: List<ShareItem>, ownWifi: Boolean) {
        if (sendJob?.isActive == true) return
        _sending.value = SendState.Starting("Getting things ready")
        sendJob = scope.launch(Dispatchers.IO) {
            val tmp = File(context.cacheDir, "share_out")
            var wifi: OwnWifi? = null
            var server: ShareServer? = null
            try {
                tmp.deleteRecursively(); tmp.mkdirs()
                val name = prefs.getMessaging().name.ifBlank { Build.MODEL ?: "A phone" }
                val (manifest, files) = contents.offer(items, name, BuildConfig.VERSION_NAME, tmp) { _sending.value = SendState.Starting("Getting ready: $it") }
                val lost = MutableStateFlow(false)
                val before = ShareNetwork.addresses()
                val hosts = if (ownWifi) {
                    network.problem().takeIf { it.isNotEmpty() }?.let { throw IOException(it) }
                    _sending.value = SendState.Starting("Making a Wi-Fi network")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) wifi = network.host { lost.value = true }
                    ShareNetwork.addressesAfter(before)
                } else before
                if (hosts.isEmpty()) throw IOException(if (ownWifi) "This phone's Wi-Fi network has no address. Try again." else "This phone is on no Wi-Fi. Connect both phones to the same one, or let this phone make its own.")
                val code = ShareLink.newCode()
                val app = apk
                val changes = MutableStateFlow(0)
                val s = ShareServer(app, apkName, page(name, app?.length() ?: 0, items.size), ShareLink.keyOf(code), manifest, files) { changes.update { it + 1 } }
                server = s
                val on = SendState.On(ShareLink(hosts, s.port, code, wifi?.ssid.orEmpty(), wifi?.password.orEmpty()), app != null, items.size, files.sumOf { it.size })
                _sending.value = on
                coroutineScope {
                    launch { while (true) { _sending.value = on.copy(guests = s.guests(), downloads = s.apkDownloads.get()); val seen = changes.value; delay(300); while (changes.value == seen) delay(300) } }
                    launch { lost.collect { if (it) throw IOException("Android ended this phone's Wi-Fi network. Start again.") } }
                    // Not left on by mistake.
                    while (isActive) { delay(30_000); if (!s.busy && System.nanoTime() - s.lastUse > IDLE_NS) throw IOException("Sharing stopped: nobody used it for half an hour.") }
                }
            } catch (e: CancellationException) { _sending.value = SendState.Off; throw e } catch (e: Exception) {
                _sending.value = SendState.Failed(e.message ?: "Sharing did not start.")
            } finally {
                runCatching { server?.close() }
                wifi?.close()
                tmp.deleteRecursively()
            }
        }.also { j -> j.invokeOnCompletion { inUse() } }
        inUse()
    }

    fun stopSending() { sendJob?.cancel() }
    fun closeSending() { if (sendJob?.isActive != true) _sending.value = SendState.Off }

    // ---------------- Getting ----------------

    private class Session(val link: ShareLink) {
        var joined: JoinedWifi? = null
        var client: ShareClient? = null
        var offer: ReceiveState.Offer? = null
        /** Items that are in the app already, after an interruption. */
        val finished = HashSet<Int>()
        var result = ShareResult()
        val dev = NearCrypto.random(8).hex()
        fun close() { client?.close(); client = null; joined?.close(); joined = null }
    }
    @Volatile private var session: Session? = null
    private var choice: ReceiveChoice? = null
    private val inbox = File(context.noBackupFilesDir, "share_in")
    /** What is left when Android ended the app in the middle. */
    private val cleaned = scope.launch(Dispatchers.IO) { inbox.deleteRecursively() }

    /** Connects to the phone with this link, and shows what it offers. */
    @Synchronized fun connect(link: ShareLink) {
        if (receiveJob?.isActive == true) return
        session?.close()
        choice = null
        val s = Session(link).also { session = it }
        receive {
            inbox.deleteRecursively()
            open(s)
            _receiving.value = s.offer!!
            // The connection is kept while the user chooses.
            awaitCancellation()
        }
    }

    private fun receive(block: suspend () -> Unit) {
        val before = receiveJob
        receiveJob = scope.launch(Dispatchers.IO) {
            cleaned.join()
            before?.join()
            try { block() } catch (e: CancellationException) { throw e } catch (e: NeedsWifi) { _receiving.value = ReceiveState.JoinWifi(e.link) } catch (e: Exception) {
                val s = session
                _receiving.value = ReceiveState.Failed(e.message ?: "That did not work.", again = s != null)
                s?.client?.close(); s?.client = null
            }
        }.also { j -> j.invokeOnCompletion { inUse() } }
        inUse()
    }

    private class NeedsWifi(val link: ShareLink) : IOException()

    private suspend fun open(s: Session) {
        if (s.client != null) return
        val link = s.link
        _receiving.value = ReceiveState.Connecting("Looking for the other phone")
        var socket = runInterruptible { network.reach(link, s.joined) }
        if (socket == null && link.ssid.isNotEmpty()) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) throw NeedsWifi(link)
            s.joined?.close(); s.joined = null
            _receiving.value = ReceiveState.Connecting("Joining the other phone's Wi-Fi. Say yes when Android asks.")
            s.joined = network.join(link.ssid, link.password) ?: throw IOException("This phone did not join the other phone's Wi-Fi. Keep the phones close together, and say yes when Android asks.")
            for (n in 0 until 5) { socket = runInterruptible { network.reach(link, s.joined) }; if (socket != null) break; delay(1_000) }
        }
        if (socket == null) throw IOException("The other phone does not answer. Is it still sharing, and are both phones on the same Wi-Fi?")
        val name = prefs.getMessaging().name.ifBlank { Build.MODEL ?: "A phone" }
        val c = try { runInterruptible { ShareClient(socket, link.key, name, s.dev) } } catch (e: Exception) {
            runCatching { socket.close() }
            if (e is CancellationException) throw e
            throw IOException(if (e is GeneralSecurityException || e is java.io.EOFException || e is java.net.SocketException) "The code does not fit. Scan the code that the other phone shows now." else e.message ?: "The other phone did not answer.")
        }
        s.client = c
        if (s.offer == null) s.offer = ReceiveState.Offer(
            c.manifest.optString("from").take(60).ifBlank { "Another phone" }, c.manifest.optString("app"), contents.read(c.manifest), contents.examples().size, contents.hasHub(), prefs.getMessaging().name
        )
    }

    /** Gets what was chosen from the offer, and adds it to this phone. */
    @Synchronized fun accept(what: ReceiveChoice) {
        val s = session ?: return
        val offer = s.offer ?: return
        choice = what
        receiveJob?.cancel()
        _receiving.value = ReceiveState.Running("Getting things ready", 0, 0)
        receive { run(s, offer, what) }
    }

    /** After a failure: goes on from where it stopped. */
    @Synchronized fun retry() {
        val s = session ?: return
        val c = choice
        if (c == null || s.offer == null) connect(s.link) else accept(c)
    }

    private fun fileOf(item: OfferedItem, name: String) = File(inbox, "${item.index}/${NearCrypto.mac(byteArrayOf(1), name.toByteArray()).copyOf(12).hex()}")

    private suspend fun run(s: Session, offer: ReceiveState.Offer, what: ReceiveChoice) {
        val chosen = offer.items.filter { it.index in what.items && it.index !in s.finished }
        val total = chosen.sumOf { it.bytes }
        var got = chosen.sumOf { i -> i.files.sumOf { (n, _) -> fileOf(i, n).length() } }
        val free = context.noBackupFilesDir.usableSpace
        // Photos and papers are copied once more on their way in.
        val need = total - got + chosen.filter { !it.big }.sumOf { it.bytes } + SPARE
        if (free in 1 until need) throw IOException("Not enough free space: this needs ${need / 1_000_000} MB, and ${free / 1_000_000} MB are free.")
        val missing = mutableListOf<String>()

        suspend fun fetch(item: OfferedItem): Boolean {
            for ((name, size) in item.files) {
                var tries = 0
                while (true) try {
                    if (s.client == null) { open(s); s.client!!.want(total, got) }
                    _receiving.value = ReceiveState.Running(item.title, got, total)
                    var shown = System.nanoTime()
                    runInterruptible {
                        s.client!!.get("${item.index}/$name", size, fileOf(item, name)) { n ->
                            got += n
                            tries = 0
                            if (Thread.interrupted()) throw InterruptedException()
                            if (System.nanoTime() - shown > 200_000_000) { shown = System.nanoTime(); _receiving.value = ReceiveState.Running(item.title, got, total) }
                        }
                    }
                    break
                } catch (e: CancellationException) { throw e } catch (e: ShareClient.NotGiven) {
                    missing += "${item.title}: ${e.message}"
                    return false
                } catch (e: Exception) {
                    s.client?.close(); s.client = null
                    if (e is NeedsWifi || context.noBackupFilesDir.usableSpace in 1 until SPARE / 4) throw e
                    if (tries >= waits.size) throw IOException("The connection to the other phone was lost. What is here already is kept: bring the phones close together and try again.")
                    _receiving.value = ReceiveState.Connecting("The connection was lost. Trying again")
                    delay(waits[tries++])
                }
            }
            return true
        }

        // The user may have taken long to choose: a connection that ended meanwhile is made again by the first fetch.
        try { runInterruptible { s.client?.want(total, got) } } catch (_: IOException) { s.client?.close(); s.client = null }
        val (big, small) = chosen.partition { it.big }
        val ready = small.filter { fetch(it) }
        if (ready.isNotEmpty()) {
            _receiving.value = ReceiveState.Running("Adding to this phone", got, total)
            // Not stopped halfway: all of the plan, or none of it.
            withContext(kotlinx.coroutines.NonCancellable) {
                if (what.removeExamples && ready.any { it.kind == ShareContents.RECORDS }) contents.removeExamples()
                s.result += contents.addRecords(ready, ::fileOf)
                for (i in ready) s.result += contents.add(i, offer.from, what.myOwn) { fileOf(i, it) }
                s.finished += ready.map { it.index }
                ready.forEach { File(inbox, "${it.index}").deleteRecursively() }
            }
        }
        for (i in big) {
            if (!fetch(i)) continue
            _receiving.value = ReceiveState.Running("Adding ${i.title}", got, total)
            withContext(kotlinx.coroutines.NonCancellable) {
                s.result += contents.add(i, offer.from, what.myOwn) { fileOf(i, it) }
                s.finished += i.index
                File(inbox, "${i.index}").deleteRecursively()
            }
        }
        runCatching { runInterruptible { s.client?.done() } }
        contents.afterwards()
        _receiving.value = ReceiveState.Done(offer.from, s.result.copy(problems = s.result.problems + missing), offer.hub)
        end()
    }

    private fun end() { session?.close(); session = null; choice = null; inbox.deleteRecursively() }

    @Synchronized fun stopReceiving() {
        val s = session
        val j = receiveJob
        session = null
        choice = null
        j?.cancel()
        _receiving.value = ReceiveState.Idle
        scope.launch(Dispatchers.IO) {
            // A read from the network ends when its connection does.
            s?.client?.close()
            j?.join()
            s?.close()
            if (session == null) inbox.deleteRecursively()
        }
    }

    companion object {
        const val IN_PARTS = "This phone got Ready in parts, which do not install elsewhere. Get the app file from Ready's page on GitHub instead."
        private const val IDLE_NS = 30 * 60 * 1_000_000_000L
        private const val SPARE = 100L * 1024 * 1024

        private fun html(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

        /** The page for phones without Ready. Works with no internet: nothing on it comes from elsewhere. */
        internal fun page(name: String, apkBytes: Long, items: Int): String = """<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>Get Ready</title><style>
body{font:17px/1.5 system-ui,sans-serif;margin:0;background:#14160f;color:#eceade}main{max-width:34rem;margin:0 auto;padding:1.5rem}h1{font-size:1.7rem;margin:.5rem 0}
a.b{display:block;text-align:center;background:#f5a524;color:#1a1405;padding:1rem;border-radius:.9rem;text-decoration:none;font-weight:700;margin:1rem 0}a.o{background:none;color:#f5a524;border:2px solid #f5a524}
li{margin:.5rem 0}small,.n{color:#b5b3a4}</style></head><body><main><h1>Ready</h1><p>${html(name)} is sharing Ready with you: an emergency planner that works without internet.</p>
${if (apkBytes > 0) """<a class="b" href="Ready-${BuildConfig.VERSION_NAME}.apk" download>1. Get the app (${apkBytes / 1_000_000} MB)</a>
<ol><li>If the browser warns about the file, choose <b>Download anyway</b> or <b>Keep</b>.</li><li>Open the file. If Android asks, allow this browser to install apps, then go back and tap <b>Install</b>.</li></ol>""" else "<p>${html(IN_PARTS)}</p>"}
${if (items > 0) """<p>${html(name)} also chose $items thing${if (items == 1) "" else "s"} from their app for you. With Ready installed:</p><a class="b o" id="o" href="#">2. Open in Ready</a>
<p class="n" id="m">Or open Ready, then More → Share nearby → Receive, and scan the same code again.</p>""" else ""}
<p><small>For Android 7 or later. If the download does not start, turn off mobile data for a moment, and stay on this Wi-Fi when Android says that it has no internet.</small></p></main>
<script>var o=document.getElementById("o");if(o){if(location.hash.length>1)o.href="${ShareLink.SCHEME}://"+location.host+"/"+location.hash;else o.style.display="none"}</script></body></html>"""
    }
}
