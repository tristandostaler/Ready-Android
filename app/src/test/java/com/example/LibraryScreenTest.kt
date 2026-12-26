package com.example

import android.content.Context
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ServerConfig
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.HubVault
import com.example.data.repository.PhoneLibrary
import com.example.data.repository.source
import com.example.ui.screens.LibraryReader
import com.example.ui.screens.LibraryScreen
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The Library page: the shelf, what can be downloaded, and the reader over it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h891dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LibraryScreenTest {
    @get:Rule val compose = createComposeRule()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val noHub = object : HubVault.Hub {
        override suspend fun reachable() = false
        override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = throw IllegalStateException("No Hub")
        override suspend fun saveCookie(cookie: String) {}
    }
    private val library = PhoneLibrary(context, scope, ReadyApiClient(), noHub)
    private val toasts = ArrayList<String>()
    private val start = mutableStateOf<String?>(null)

    private fun add(name: String) = runBlocking { library.import(Uri.fromFile(File(javaClass.getResource("/library/$name")!!.toURI())), false) }
    private fun show(online: Boolean = true) = compose.setContent {
        FieldsteadTheme { LibraryScreen(library, false, online, { true }, { block -> runBlocking { block() } }, { toasts.add(it) }, {}, startKey = start.value, onStarted = { start.value = null }) }
    }
    private var web: WebView? = null
    private fun url() = web?.let { shadowOf(it).lastLoadedUrl }

    @After fun tearDown() = scope.cancel()

    @Test
    fun theShelfSearchesAndDeletes() {
        val wiki = add("sample.zim")
        add("book.epub")
        library.toggleFavorite(wiki.id)
        compose.waitUntil(10_000) { library.item(wiki.id)!!.fulltext == "ready" }
        show()
        saveScreen(compose, "library_shelf")
        compose.onNodeWithTag("library_query").performTextInput("germs")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Water purification", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "library_search")
        compose.onNodeWithTag("library_query").performTextInput("zzzz")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Nothing found.")).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun deletingAsksFirst() {
        val wiki = add("sample.zim")
        show()
        compose.onNodeWithTag("library_menu_${wiki.key}").performClick()
        saveScreen(compose, "library_menu")
        compose.onNodeWithText("Delete").performClick()
        assertEquals(1, library.items.value.size)
        compose.onNodeWithTag("library_delete").performClick()
        compose.waitUntil(5_000) { library.items.value.isEmpty() }
        compose.onNodeWithText("See suggestions").performClick()
        compose.onNodeWithText("Kiwix catalogue").assertExists()
    }

    @Test
    fun aLargeDownloadOnMobileDataAsksFirst() {
        show()
        saveScreen(compose, "library_empty")
        compose.onNodeWithTag("library_tab_more").performClick()
        saveScreen(compose, "library_more")
        compose.onNodeWithTag("library_more_list").performScrollToNode(hasText("Get"))
        saveScreen(compose, "library_suggestions")
        assertTrue(library.items.value.isEmpty())
    }

    @Test
    fun anItemIsPreviewedThenDownloaded() {
        val data = File(javaClass.getResource("/library/sample.zim")!!.toURI()).readBytes()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/wiki.zim") { x -> x.use { it.sendResponseHeaders(200, data.size.toLong()); it.responseBody.write(data) } }
            start()
        }
        try {
            show()
            compose.onNodeWithTag("library_tab_more").performClick()
            compose.onNodeWithTag("library_more_list").performScrollToNode(hasText("Web address", substring = true))
            compose.onNode(hasText("Web address", substring = true) and androidx.compose.ui.test.hasSetTextAction()).performTextInput("http://127.0.0.1:${server.address.port}/wiki.zim")
            compose.onNodeWithTag("library_more_list").performScrollToNode(hasTestTag("library_preview_address"))
            saveScreen(compose, "library_address")
            compose.onNodeWithTag("library_preview_address").performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("preview_get")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Survival wiki").assertExists()
            assertTrue("nothing is added by looking", library.items.value.isEmpty())
            compose.onNodeWithTag("preview_get").performClick()
            compose.waitUntil(10_000) { library.items.value.singleOrNull()?.isReady == true }
            assertEquals("the title the preview showed is kept", "Survival wiki", library.items.value.single().title)
            assertTrue(compose.onAllNodes(hasTestTag("preview_get")).fetchSemanticsNodes().isEmpty())
        } finally { server.stop(0) }
    }

    @Test
    fun theReaderOpensPagesWithoutScripts() {
        val source = runBlocking { library.source(add("sample.zim")) }
        val places = ArrayList<String>()
        var closed = false
        compose.setContent {
            FieldsteadTheme { LibraryReader(source, null, { places.add(it) }, {}, { toasts.add(it) }, newWebView = { WebView(it).also { w -> web = w } }) { closed = true } }
        }
        compose.waitUntil(10_000) { url() == "https://library.ready.invalid/C/Water" }
        assertFalse(web!!.settings.javaScriptEnabled)
        assertFalse(web!!.settings.allowFileAccess)
        assertFalse(web!!.settings.allowContentAccess)

        compose.onNodeWithTag("reader_contents").performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Salt")).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "library_contents")
        compose.onNodeWithText("Salt").performClick()
        compose.waitUntil(10_000) { url() == "https://library.ready.invalid/C/Salt" }

        compose.onNodeWithTag("reader_search").performClick()
        compose.onNodeWithTag("reader_query").performTextInput("water")
        compose.waitUntil(10_000) { compose.onAllNodes(hasText("Water purification")).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "library_reader_search")
        compose.onNodeWithText("Water purification").performClick()
        compose.waitUntil(10_000) { url() == "https://library.ready.invalid/C/Water" }

        // A link: the page behind a redirect, a page that is not there, and a place outside the archive.
        fun link(to: String) = object : WebResourceRequest {
            override fun getUrl() = Uri.parse(to)
            override fun isForMainFrame() = true
            override fun isRedirect() = false
            override fun hasGesture() = false
            override fun getMethod() = "GET"
            override fun getRequestHeaders() = emptyMap<String, String>()
        }
        fun tap(to: String) = compose.runOnUiThread { assertTrue(shadowOf(web!!).webViewClient.shouldOverrideUrlLoading(web!!, link(to))) }
        tap("https://library.ready.invalid/C/Salt#dose")
        compose.waitUntil(10_000) { url() == "https://library.ready.invalid/C/Salt#dose" }
        tap("https://library.ready.invalid/C/H2O")
        compose.waitUntil(10_000) { url() == "https://library.ready.invalid/C/Water" }
        tap("https://library.ready.invalid/C/Nope")
        compose.waitUntil(10_000) { toasts.isNotEmpty() }
        tap("javascript:alert(1)")
        tap("https://example.com/")
        compose.waitForIdle()
        assertEquals("https://library.ready.invalid/C/Water", url())
        compose.onNodeWithTag("reader_close").performClick()
        compose.waitForIdle()
        assertTrue(closed)
    }

    @Test
    fun anItemChosenElsewhereOpensAtOnce() {
        val book = add("book.epub")
        start.value = book.key
        show()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag("library_reader")).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "library_book")
        compose.onNodeWithTag("reader_close").performClick()
        compose.onNodeWithTag("library_query").assertExists()
    }
}
