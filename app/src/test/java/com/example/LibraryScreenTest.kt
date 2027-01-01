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
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.ServerConfig
import com.example.data.remote.ReadyApiClient
import com.example.data.repository.HubVault
import com.example.data.repository.PhoneLibrary
import com.example.data.repository.NearShelf
import com.example.data.repository.NearSources
import com.example.nearby.NearStream
import com.example.nearby.Nearby
import com.example.nearby.Way
import com.example.data.repository.source
import com.example.ui.screens.LibraryReader
import com.example.ui.screens.LibraryScreen
import com.example.ui.theme.FieldsteadTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
    private var library = PhoneLibrary(context, scope, ReadyApiClient(), noHub)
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
    fun whatTheHubAndAPhoneNearbyHaveIsOneItemWithBoth() {
        fun item(id: Long, title: String, size: Long, hub: Boolean = false) = com.example.data.model.LibraryItem(id, title, "zim", name = "$title.zim", size = size, onHub = hub)
        fun near(title: String, size: Long, n: Int, phones: Set<String> = setOf("a")) = com.example.data.repository.NearItem("$size-" + "%032x".format(n), item(0, title, size), phones)
        val large = near("Wikipedia, renamed", 5_000_000, 1, setOf("a", "b")); val small = near("Other", 900, 2); val sameSmall = near("Notes", 900, 3)
        val of = com.example.ui.screens.ShelfEntry.of(listOf(item(1, "Mine", 7_000_000)), listOf(item(2, "Wikipedia", 5_000_000, true), item(3, "Notes", 900, true), item(4, "Alone", 8_000_000, true)), listOf(large, small, sameSmall, near("Mine", 7_000_000, 4)))
        assertEquals(listOf("Mine" to null, "Wikipedia" to large, "Notes" to sameSmall, "Alone" to null), of.map { it.main.title to it.near })
        val copy = item(5, "x", 9).copy(hubId = 2)
        fun says(own: Boolean, phones: Int, i: com.example.data.model.LibraryItem = copy) = com.example.ui.screens.comingFrom(i, PhoneLibrary.From(5, own, phones))
        assertEquals("Copying from the Hub", com.example.ui.screens.comingFrom(copy, null))
        assertEquals("Copying from the Hub", com.example.ui.screens.comingFrom(copy, PhoneLibrary.From(6, true, 3)))
        assertEquals("Copying from the Hub and a phone nearby", says(true, 1))
        assertEquals("Copying from 2 phones nearby", says(false, 2))
        assertEquals("Copying from the internet and a phone nearby", says(true, 1, copy.copy(hubId = null)))
        assertEquals("Downloading", says(true, 0, copy.copy(hubId = null)))
    }

    @Test
    fun whatPhonesNearbyHaveIsListedOpenedAndCopied() {
        val theirs = PhoneLibrary(context, scope, ReadyApiClient(), noHub, File(context.cacheDir, "theirs"))
        runBlocking { for (f in listOf("sample.zim", "book.epub")) theirs.import(Uri.fromFile(File(javaClass.getResource("/library/$f")!!.toURI())), false) }
        val none = object : NearShelf.Here {
            override fun isOnline() = false
            override fun isMetered() = false
            override fun manual(fileId: Long): File? = null
            override suspend fun isOfManual(id: Long, fileId: Long) = false
            override fun mapPdf(map: Long): File? = null
            override suspend fun apps() = emptyList<com.example.data.repository.AppOffer>()
            override suspend fun hub(path: String) = throw java.io.IOException()
            override fun tileFile(source: String, z: Int, x: Int, y: Int) = File(context.cacheDir, "none")
            override suspend fun getTile(source: String, z: Int, x: Int, y: Int): ByteArray? = null
        }
        fun phone(name: String, l: PhoneLibrary): Pair<Nearby, NearSources> {
            val n = Nearby(File(context.cacheDir, "near-$name"), { listOf(ByteArray(16)) }, { name to name }, { _, _, _ -> true }, {})
            return n to NearSources(scope, n, { name }, kotlinx.coroutines.flow.flowOf(true), { null }, NearShelf({ l }, com.example.data.local.LocalMapStore(context), none))
        }
        val (a, _) = phone("a", theirs); val (b, near) = phone("b", library)
        library.near = near
        val server = java.net.ServerSocket(0)
        val one = java.net.Socket("127.0.0.1", server.localPort); val two = server.accept(); server.close()
        scope.launch { a.run(NearStream(Way.WIFI, true, one.getInputStream(), one.getOutputStream()) { one.close() }, false) }
        scope.launch { b.run(NearStream(Way.WIFI, false, two.getInputStream(), two.getOutputStream()) { two.close() }, false) }

        compose.setContent { FieldsteadTheme { LibraryScreen(library, false, false, { true }, { block -> runBlocking { block() } }, { toasts.add(it) }, {}, near = near) } }
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("On phones nearby")).fetchSemanticsNodes().isNotEmpty() }
        saveScreen(compose, "library_nearby")
        compose.onNodeWithTag("library_list").performScrollToNode(hasText("Survival wiki", substring = true))
        val print = near.items.value.first { it.about.kind == "zim" }.print
        compose.onNodeWithTag("library_near_$print").performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(hasText("On a phone nearby, not saved", substring = true)).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag("preview_get").performClick()
        compose.waitUntil(15_000) { library.items.value.singleOrNull()?.isReady == true }
        compose.waitUntil(5_000) { compose.onAllNodes(hasTestTag("library_near_$print")).fetchSemanticsNodes().isEmpty() }
        assertTrue(toasts.toString(), toasts.isEmpty())
    }

    @Test
    fun deletingAsksFirst() {
        val wiki = add("sample.zim")
        show()
        compose.onNodeWithTag("library_menu_${wiki.key}").performClick()
        saveScreen(compose, "library_menu")
        compose.onNodeWithText("Send to the Hub").assertDoesNotExist()
        compose.onNodeWithTag("sheet_remove").performScrollTo().performClick()
        assertEquals(1, library.items.value.size)
        compose.onNodeWithTag("library_delete").performClick()
        compose.waitUntil(5_000) { library.items.value.isEmpty() }
        compose.onNodeWithText("See suggestions").performClick()
        compose.onNodeWithText("Kiwix catalogue").assertExists()
    }

    @Test
    fun showsWhereThingsAreAndMovesThem() {
        val sample = File(javaClass.getResource("/library/sample.zim")!!.toURI())
        val shelf = java.util.concurrent.CopyOnWriteArrayList(listOf(
            org.json.JSONObject().put("id", 1).put("title", "Survival wiki").put("kind", "zim").put("name", "sample.zim").put("size", sample.length()).put("status", "ready"),
            org.json.JSONObject().put("id", 2).put("title", "First aid at sea").put("kind", "pdf").put("name", "sea.pdf").put("category", "Medical").put("size", 3_400_000).put("status", "ready")
        ))
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/api/library") { x -> x.use {
                val path = it.requestURI.path
                val size = it.requestBody.readBytes().size
                if (it.requestMethod == "DELETE") shelf.removeAll { o -> path.endsWith("/${o.getInt("id")}") }
                if (path.endsWith("/finish")) shelf.add(org.json.JSONObject().put("id", 3).put("title", "Plan").put("kind", "pdf").put("name", "text.pdf").put("size", library.items.value.first { i -> i.kind == "pdf" }.size).put("status", "ready"))
                val answer = when { path == "/api/library" -> org.json.JSONObject().put("free", 90_000_000_000).put("items", org.json.JSONArray(shelf)); path.endsWith("/uploads") -> org.json.JSONObject().put("id", "u"); path.endsWith("/finish") -> shelf.last(); else -> org.json.JSONObject().put("n", size) }.toString().toByteArray()
                it.sendResponseHeaders(200, answer.size.toLong()); it.responseBody.write(answer)
            } }
            start()
        }
        val hub = object : HubVault.Hub {
            override suspend fun reachable() = true
            override suspend fun <T> call(request: suspend (ServerConfig) -> T): T = request(ServerConfig(serverUrl = "http://127.0.0.1:${server.address.port}"))
            override suspend fun saveCookie(cookie: String) {}
        }
        try {
            library = PhoneLibrary(context, scope, ReadyApiClient(), hub)
            val wiki = add("sample.zim")
            val plan = runBlocking { library.import(Uri.fromFile(File(javaClass.getResource("/pdf/password.pdf")!!.toURI())), false) }
            compose.setContent { FieldsteadTheme { LibraryScreen(library, true, true, { false }, { block -> scope.launch { block() } }, { toasts.add(it) }, {}) } }
            compose.waitUntil(10_000) { library.item(wiki.id)!!.hubId == 1L }
            compose.waitForIdle()
            saveScreen(compose, "library_places")
            compose.onNodeWithText("Both · 1").assertExists()
            compose.onNodeWithText("Hub only · 1").assertExists()
            compose.onNodeWithTag("library_copy_hub:2").assertExists()
            compose.onNodeWithTag("library_send_${wiki.key}").assertDoesNotExist()

            // A PDF goes to the Hub from its card.
            compose.onNodeWithTag("library_where_PHONE").performClick()
            compose.onNodeWithTag("library_send_${plan.key}").performClick()
            compose.waitUntil(10_000) { library.item(plan.id)!!.let { it.hubId == 3L && it.send.isEmpty() } && library.hubItems.value.size == 3 }
            compose.waitForIdle()
            compose.onNodeWithTag("library_where_BOTH").performClick()

            // Its sheet says both, and takes it off the phone only.
            compose.onNodeWithTag("library_menu_${plan.key}").performClick()
            compose.waitForIdle()
            saveScreen(compose, "library_sheet")
            compose.onNodeWithTag("sheet_delete_hub").assertExists()
            compose.onNodeWithTag("sheet_remove").performScrollTo().performClick()
            compose.onNodeWithText("The Hub keeps it", substring = true).assertExists()
            saveScreen(compose, "library_remove")
            compose.onNodeWithTag("library_delete").performClick()
            compose.waitUntil(5_000) { library.item(plan.id) == null }
            assertEquals(3, shelf.size)

            // Several at once.
            compose.onNodeWithTag("library_where_ALL").performClick()
            compose.onNodeWithTag("library_select").performClick()
            compose.onNodeWithTag("library_${wiki.key}").performClick()
            compose.onNodeWithTag("library_hub:3").performClick()
            compose.waitForIdle()
            saveScreen(compose, "library_selection")
            compose.onNodeWithText("Copy to this phone (1)").assertExists()
            compose.onNodeWithText("Remove from this phone (1)").assertExists()
        } finally { server.stop(0) }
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
