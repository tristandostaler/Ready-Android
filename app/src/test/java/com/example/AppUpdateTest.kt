package com.example

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.AppRelease
import com.example.data.repository.AppUpdater
import com.example.notifications.AppUpdateWorker
import com.example.ui.screens.AppUpdateScreen
import com.example.ui.theme.FieldsteadTheme
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

/** New versions of the app: finding, telling, downloading and handing them to Android's installer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w400dp-h900dp")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppUpdateTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val apk = ByteArray(3_000_000) { (it * 31 % 251).toByte() }
    private val dir = File(context.cacheDir, "update")
    private val ranges = CopyOnWriteArrayList<String>()
    /** How the server behaves. */
    @Volatile private var version = "1.78"
    @Volatile private var notes = "- Something new (1.78)\n"
    @Volatile private var sha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }
    @Volatile private var status = 200
    @Volatile private var cutAt = 0
    private lateinit var server: HttpServer
    private val base get() = "http://127.0.0.1:${server.address.port}"

    @Before fun setUp() {
        context.getSharedPreferences("ready_app_update", Context.MODE_PRIVATE).edit().clear().commit()
        dir.deleteRecursively()
        // It remembers the folders of the test before, and each test has its own.
        androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply { isAccessible = true }.let { (it.get(null) as MutableMap<*, *>).clear() }
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/latest") { x ->
                val body = release().toString().toByteArray()
                x.sendResponseHeaders(status, body.size.toLong())
                x.responseBody.use { it.write(body) }
            }
            createContext("/files/") { x ->
                val range = x.requestHeaders.getFirst("Range")
                ranges += range.orEmpty()
                val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
                runCatching {
                    x.sendResponseHeaders(if (from > 0) 206 else 200, (apk.size - from).toLong())
                    val to = if (cutAt > 0) cutAt else apk.size
                    cutAt = 0
                    x.responseBody.write(apk, from, to - from)
                    x.responseBody.flush()
                }
                x.close()
            }
            start()
        }
    }

    @After fun tearDown() { scope.cancel(); server.stop(0) }

    private fun release(url: String = "$base/files/Ready.apk") = JSONObject().put("tag_name", "v$version").put("body", notes).put(
        "assets", JSONArray().put(JSONObject().put("name", "Ready-v$version.apk").put("size", apk.size).put("digest", "sha256:$sha").put("browser_download_url", url))
    )

    private fun updater(current: String = "1.77", problem: String? = null) = AppUpdater(context, scope, current, "$base/latest", "$base/files/") { problem }

    private fun AppUpdater.get() = runBlocking {
        download()
        withTimeout(20_000) { state.first { !it.downloading } }
    }

    @Test fun `versions are compared number by number`() {
        assertTrue(AppRelease.isNewer("1.100", "1.99"))
        assertTrue(AppRelease.isNewer("2.0", "1.99"))
        assertTrue(AppRelease.isNewer("1.78.1", "1.78"))
        assertFalse(AppRelease.isNewer("1.78", "1.78"))
        assertFalse(AppRelease.isNewer("1.9", "1.78"))
        assertFalse(AppRelease.isNewer("nightly", "1.78"))
    }

    @Test fun `only a release that can be installed counts`() {
        val prefix = "$base/files/"
        assertEquals("1.78", AppRelease.fromGitHub(release(), prefix)?.version)
        assertNull("a file from elsewhere", AppRelease.fromGitHub(release("https://example.com/Ready.apk"), prefix))
        assertNull("no file", AppRelease.fromGitHub(release().put("assets", JSONArray()), prefix))
        notes = "- New\n\n> **Test build:** signed with a throwaway key."
        assertNull("signed with another key", AppRelease.fromGitHub(release(), prefix))
        notes = ""; sha = ""
        assertNull("no checksum", AppRelease.fromGitHub(release(), prefix))
    }

    @Test fun `a new version is found, remembered, and forgotten once installed`() = runBlocking {
        val u = updater()
        assertTrue(u.isDue())
        assertTrue(u.check())
        assertEquals("1.78", u.state.value.available?.version)
        assertFalse(u.isDue())
        assertTrue(u.get().ready)
        assertTrue("also after the app was closed", updater().state.value.ready)
        assertNull(updater(current = "1.78").state.value.available)
        assertEquals("the file goes too", 0, dir.listFiles()?.size ?: 0)
    }

    @Test fun `without an answer, what was known stays`() = runBlocking {
        val u = updater()
        u.check()
        status = 403
        assertFalse(u.check())
        assertEquals("1.78", u.state.value.available?.version)
        assertTrue(u.state.value.error, u.state.value.error.contains("403"))
    }

    @Test fun `a download that was cut goes on where it stopped`() = runBlocking {
        val u = updater()
        u.check()
        cutAt = 1_000_000
        val cut = u.get()
        assertFalse(cut.ready)
        assertTrue(cut.error.isNotEmpty())
        val part = dir.listFiles()!!.single().length()
        assertTrue("$part", part in 1..1_000_000)
        assertTrue(u.get().ready)
        assertEquals(listOf("", "bytes=$part-"), ranges.toList())
        assertArrayEquals(apk, dir.listFiles()!!.single().readBytes())
        val intent = u.installIntent()!!
        assertEquals("application/vnd.android.package-archive", intent.type)
        assertArrayEquals(apk, context.contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes() })
    }

    @Test fun `a damaged or foreign file is never offered to install`() = runBlocking {
        val good = sha
        sha = "0".repeat(64)
        val u = updater()
        u.check()
        assertFalse(u.get().ready)
        assertEquals(0, dir.listFiles()!!.size)
        sha = good
        val other = updater(problem = "it is signed with another key")
        other.check()
        val s = other.get()
        assertFalse(s.ready)
        assertTrue(s.error, s.error.contains("another key"))
        assertNull(other.installIntent())
    }

    @Test fun `each version is told once, and not after Later`() = runBlocking {
        val nm = shadowOf(context.getSystemService(NotificationManager::class.java))
        val u = updater()
        u.check()
        shadowOf(context).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertFalse(AppUpdateWorker.tell(context, u))
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        assertTrue("told once it is allowed", AppUpdateWorker.tell(context, u))
        assertNotNull(nm.getNotification(AppUpdateWorker.NOTIFICATION_ID))
        assertFalse(AppUpdateWorker.tell(context, updater()))
        version = "1.79"
        u.check()
        assertTrue(AppUpdateWorker.tell(context, u))
        version = "1.80"
        u.check()
        u.hide()
        assertFalse(AppUpdateWorker.tell(context, u))
        AppUpdateWorker.clearIfDone(context, updater(current = "1.80"))
        assertNull(nm.getNotification(AppUpdateWorker.NOTIFICATION_ID))
    }

    @Test fun `the card on the dashboard opens the page or waits`() {
        var opened = 0
        var later = 0
        compose.setContent { FieldsteadTheme { com.example.ui.screens.AppUpdateCard("1.78", { opened++ }, { later++ }) } }
        saveScreen(compose, "app_update_card")
        compose.onNodeWithTag("dashboard_update_open").performClick()
        compose.onNodeWithTag("dashboard_update_later").performClick()
        assertEquals(1 to 1, opened to later)
    }

    @Test fun `one tap downloads it and opens the installer`() {
        val u = updater()
        compose.setContent { FieldsteadTheme { AppUpdateScreen(u, daily = true, onDaily = {}, onToast = {}, onBack = {}) } }
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("update_download")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Ready 1.78 is available").assertIsDisplayed()
        compose.onNodeWithText("• Something new (1.78)").assertIsDisplayed()
        saveScreen(compose, "app_update")
        compose.onNodeWithTag("update_download").performScrollTo().performClick()
        compose.waitUntil(20_000) { compose.onAllNodes(hasTestTag("update_install")).fetchSemanticsNodes().isNotEmpty() }
        compose.waitForIdle()
        val started = shadowOf(compose.activity).nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals("content", started.data?.scheme)
        saveScreen(compose, "app_update_ready")
    }
}
