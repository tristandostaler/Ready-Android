package com.example.data.remote

import com.example.data.local.ServerConfig
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.Headers.Companion.toHeaders
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

class ReadyApiException(
    message: String,
    val statusCode: Int = 0,
    val errorCode: String? = null,
    val isNetworkError: Boolean = false,
    /** Where a redirect leads. They are not followed: behind a proxy one may be its sign-in page. */
    val location: String? = null
) : IOException(message)

data class SessionStatus(
    val required: Boolean,
    val authed: Boolean
)

data class ConnectionTestResult(
    val ok: Boolean,
    val message: String,
    val sessionCookie: String? = null
)

class ReadyApiClient(
    /** For tests: where to ask for a public map tile instead. */
    private val publicTileAddress: (String) -> String = { it }
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val collectionRegex = Regex("^[a-z0-9_]+$")

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun validateConfig(config: ServerConfig): String {
        val base = config.effectiveBaseUrl
        if (!ServerConfig.isValidServerUrl(base)) {
            throw ReadyApiException("Invalid server URL. Use http:// or https://.")
        }
        return base
    }

    private fun validateCollection(collection: String) {
        if (!collectionRegex.matches(collection)) {
            throw ReadyApiException("Invalid collection name")
        }
    }

    private fun buildRequest(
        baseUrl: String,
        path: String,
        method: String,
        bodyJson: String? = null,
        cookieHeader: String = "",
        customHeaderName: String = "",
        customHeaderValue: String = "",
        batchId: String? = null
    ): Request {
        val builder = Request.Builder()
            .url("$baseUrl$path")
            .header("Accept", "application/json")

        if (cookieHeader.isNotBlank()) {
            builder.header("Cookie", cookieHeader)
        }
        if (customHeaderName.isNotBlank() && customHeaderValue.isNotBlank()) {
            // Prevent header injection via newlines
            val safeName = customHeaderName.replace(Regex("[\\r\\n]"), "").trim()
            val safeValue = customHeaderValue.replace(Regex("[\\r\\n]"), "").trim()
            if (safeName.isNotEmpty() && safeValue.isNotEmpty()) {
                builder.header(safeName, safeValue)
            }
        }
        if (!batchId.isNullOrBlank()) {
            builder.header("x-batch", batchId)
        }

        val reqBody = bodyJson?.toRequestBody(jsonMediaType)
        when (method) {
            "GET" -> builder.get()
            "POST" -> builder.post(reqBody ?: "{}".toRequestBody(jsonMediaType))
            "PATCH" -> builder.patch(reqBody ?: "{}".toRequestBody(jsonMediaType))
            "DELETE" -> if (reqBody != null) builder.delete(reqBody) else builder.delete()
            else -> builder.method(method, reqBody)
        }
        return builder.build()
    }

    private fun extractSessionCookie(headers: okhttp3.Headers): String? {
        for (raw in headers.values("Set-Cookie")) {
            val firstPart = raw.substringBefore(';').trim()
            if (firstPart.startsWith("ready_session=")) {
                return firstPart.substringAfter("ready_session=").trim()
            }
        }
        return null
    }

    suspend fun testConnectionAndLogin(config: ServerConfig): ConnectionTestResult =
        withContext(Dispatchers.IO) {
            try {
                val base = validateConfig(config)
                // 1. Check /api/health
                val healthReq = buildRequest(
                    baseUrl = base,
                    path = "/api/health",
                    method = "GET",
                    cookieHeader = config.buildCookieHeader(),
                    customHeaderName = config.customHeaderName,
                    customHeaderValue = config.customHeaderValue
                )
                client.newCall(healthReq).execute().use { resp ->
                    val healthBody = resp.body?.string().orEmpty().trim()
                    if (!resp.isSuccessful) {
                        val hint = if (resp.code == 401 || resp.code == 403) {
                            "Access denied (HTTP ${resp.code}) — check Home Assistant Ingress session or credentials"
                        } else {
                            "Server responded with HTTP ${resp.code} on /api/health"
                        }
                        return@withContext ConnectionTestResult(ok = false, message = hint)
                    }
                    val looksLikeJson = healthBody.startsWith("{") &&
                        runCatching { JSONObject(healthBody) }.isSuccess
                    if (!looksLikeJson) {
                        return@withContext ConnectionTestResult(
                            ok = false,
                            message = "Received HTML instead of the Ready API — make sure the Ready add-on is running and using its resolved Ingress path."
                        )
                    }
                }

                // 2. Check /api/session
                val sessionReq = buildRequest(
                    baseUrl = base,
                    path = "/api/session",
                    method = "GET",
                    cookieHeader = config.buildCookieHeader(),
                    customHeaderName = config.customHeaderName,
                    customHeaderValue = config.customHeaderValue
                )
                var required = false
                var authed = true
                client.newCall(sessionReq).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    if (resp.isSuccessful && text.isNotBlank()) {
                        val obj = runCatching { JSONObject(text) }.getOrNull()
                        required = obj?.optBoolean("required", false) ?: false
                        authed = obj?.optBoolean("authed", false) ?: false
                    }
                }

                if (!required || authed) {
                    return@withContext ConnectionTestResult(
                        ok = true,
                        message = if (required) "Connected & authenticated" else "Connected (no passcode required)",
                        sessionCookie = config.sessionCookie
                    )
                }

                if (config.passcode.isBlank()) {
                    return@withContext ConnectionTestResult(
                        ok = false,
                        message = "This Ready server requires a passcode"
                    )
                }

                // 3. Authenticate with POST /api/session
                val cookie = login(config)
                ConnectionTestResult(
                    ok = true,
                    message = "Connected & passcode verified",
                    sessionCookie = cookie
                )
            } catch (e: ReadyApiException) {
                ConnectionTestResult(ok = false, message = e.message ?: "Connection failed")
            } catch (e: IOException) {
                ConnectionTestResult(ok = false, message = "Unreachable: ${e.message ?: "network error"}")
            } catch (e: Exception) {
                ConnectionTestResult(ok = false, message = e.message ?: "Unexpected error")
            }
        }

    suspend fun login(config: ServerConfig): String = withContext(Dispatchers.IO) {
        val base = validateConfig(config)
        val payload = JSONObject().put("passcode", config.passcode).toString()
        val req = buildRequest(
            baseUrl = base,
            path = "/api/session",
            method = "POST",
            bodyJson = payload,
            cookieHeader = config.buildCookieHeader(overrideReadySession = ""),
            customHeaderName = config.customHeaderName,
            customHeaderValue = config.customHeaderValue
        )
        try {
            client.newCall(req).execute().use { resp ->
                val text = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val errMsg = runCatching { JSONObject(text).optString("error") }
                        .getOrNull()
                        .takeIf { !it.isNullOrBlank() }
                        ?: "Authentication failed (HTTP ${resp.code})"
                    throw ReadyApiException(errMsg, statusCode = resp.code, errorCode = "PASSCODE")
                }
                extractSessionCookie(resp.headers)
                    ?: throw ReadyApiException("Server did not return a session cookie", statusCode = resp.code)
            }
        } catch (e: ReadyApiException) {
            throw e
        } catch (e: IOException) {
            throw ReadyApiException("Network error: ${e.message}", isNetworkError = true)
        }
    }

    private suspend fun executeAuthed(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        path: String,
        method: String,
        bodyJson: String? = null,
        batchId: String? = null,
        once: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val base = validateConfig(config)
        var activeCookie = config.sessionCookie

        suspend fun attempt(): Pair<Int, String> {
            val req = buildRequest(
                baseUrl = base,
                path = path,
                method = method,
                bodyJson = bodyJson,
                cookieHeader = config.buildCookieHeader(overrideReadySession = activeCookie),
                customHeaderName = config.customHeaderName,
                customHeaderValue = config.customHeaderValue,
                batchId = batchId
            ).let { if (once) it.newBuilder().header("x-create-once", "1").build() else it }
            try {
                client.newCall(req).execute().use { resp ->
                    val text = resp.body?.string().orEmpty()
                    val maybeCookie = extractSessionCookie(resp.headers)
                    if (!maybeCookie.isNullOrBlank()) {
                        activeCookie = maybeCookie
                        onNewCookie(maybeCookie)
                    }
                    return resp.code to text
                }
            } catch (e: IOException) {
                throw ReadyApiException("Offline or server unreachable", isNetworkError = true)
            }
        }

        var (code, text) = attempt()
        if (code == 401 && config.passcode.isNotBlank()) {
            val errCode = runCatching { JSONObject(text).optString("code") }.getOrNull()
            if (errCode == "PASSCODE" || errCode.isNullOrBlank()) {
                activeCookie = login(config)
                onNewCookie(activeCookie)
                val retry = attempt()
                code = retry.first
                text = retry.second
            }
        }

        if (code !in 200..299) {
            val parsed = runCatching { JSONObject(text) }.getOrNull()
            val msg = parsed?.optString("error")?.takeIf { it.isNotBlank() } ?: "Server error (HTTP $code)"
            val errCode = parsed?.optString("code")?.takeIf { it.isNotBlank() }
            throw ReadyApiException(msg, statusCode = code, errorCode = errCode)
        }
        text
    }

    // ---------------- Files and other Hub routes (manuals, receipts, maps, exports) ----------------

    private val fileClient: OkHttpClient by lazy {
        client.newBuilder()
            .readTimeout(180, TimeUnit.SECONDS)
            .writeTimeout(180, TimeUnit.SECONDS)
            .build()
    }

    /** Runs [makeRequest] with the session cookie, signing in again once on a passcode 401. */
    private suspend fun <T : Any> executeRaw(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        makeRequest: (base: String, cookieHeader: String) -> Request,
        handle: (okhttp3.Response) -> T
    ): T = withContext(Dispatchers.IO) {
        val base = validateConfig(config)
        var activeCookie = config.sessionCookie
        var retried = false
        while (true) {
            val req = makeRequest(base, config.buildCookieHeader(overrideReadySession = activeCookie)).let { r ->
                val b = r.newBuilder()
                if (config.customHeaderName.isNotBlank() && config.customHeaderValue.isNotBlank()) {
                    val n = config.customHeaderName.replace(Regex("[\\r\\n]"), "").trim()
                    val v = config.customHeaderValue.replace(Regex("[\\r\\n]"), "").trim()
                    if (n.isNotEmpty() && v.isNotEmpty()) b.header(n, v)
                }
                b.build()
            }
            val resp = try {
                fileClient.newCall(req).execute()
            } catch (e: IOException) {
                throw ReadyApiException("Offline or server unreachable", isNetworkError = true)
            }
            resp.use { r ->
                extractSessionCookie(r.headers)?.takeIf { it.isNotBlank() }?.let {
                    activeCookie = it
                    onNewCookie(it)
                }
                if (r.code !in 200..299) {
                    val text = r.body?.string().orEmpty()
                    val parsed = runCatching { JSONObject(text) }.getOrNull()
                    // Other 401s, like a wrong vault password, must not be sent again: the Hub counts them.
                    val passcodeAsked = parsed?.optString("code").orEmpty().let { it.isBlank() || it == "PASSCODE" }
                    if (r.code == 401 && passcodeAsked && !retried && config.passcode.isNotBlank()) {
                        retried = true
                        activeCookie = login(config)
                        onNewCookie(activeCookie)
                        return@use null
                    }
                    val msg = parsed?.optString("error")?.takeIf { it.isNotBlank() } ?: "Server error (HTTP ${r.code})"
                    throw ReadyApiException(msg, statusCode = r.code, errorCode = parsed?.optString("code"), location = r.header("Location"))
                }
                handle(r)
            }?.let { return@withContext it }
        }
        @Suppress("UNREACHABLE_CODE")
        error("unreachable")
    }

    /** GET any Hub path and return the body text. */
    suspend fun getText(
        config: ServerConfig, onNewCookie: suspend (String) -> Unit, path: String, headers: Map<String, String> = emptyMap()
    ): String =
        executeRaw(config, onNewCookie, { base, cookie ->
            Request.Builder().url("$base$path").headers(headers.toHeaders()).header("Cookie", cookie).get().build()
        }) { it.body?.string().orEmpty() }

    /** The Hub speaks at least every 55 seconds; twice that without a word means that the connection is dead. */
    private val streamClient: OkHttpClient by lazy { client.newBuilder().readTimeout(130, TimeUnit.SECONDS).build() }

    /** Follows a Hub event stream until it ends, fails or the caller is cancelled. Needs a session that works already. */
    suspend fun listen(config: ServerConfig, path: String, onEvent: suspend (event: String, data: String) -> Unit) = coroutineScope {
        val base = validateConfig(config)
        val call = streamClient.newCall(
            buildRequest(
                base, path, "GET",
                cookieHeader = config.buildCookieHeader(overrideReadySession = config.sessionCookie),
                customHeaderName = config.customHeaderName, customHeaderValue = config.customHeaderValue
            ).newBuilder().header("Accept", "text/event-stream").build()
        )
        // Reading blocks, so cancelling has to cut the connection.
        val cutter = launch(start = CoroutineStart.UNDISPATCHED) { try { awaitCancellation() } finally { call.cancel() } }
        try {
            withContext(Dispatchers.IO) {
                call.execute().use { resp ->
                    if (!resp.isSuccessful) throw ReadyApiException("Server error (HTTP ${resp.code})", statusCode = resp.code)
                    val source = resp.body?.source() ?: return@use
                    var event = "message"
                    var data = ""
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        when {
                            line.isEmpty() -> {
                                if (data.isNotEmpty()) onEvent(event, data)
                                event = "message"; data = ""
                            }
                            line.startsWith("event:") -> event = line.substring(6).trim()
                            line.startsWith("data:") -> data += line.substring(5).trim()
                        }
                    }
                }
            }
        } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw ReadyApiException("Offline or server unreachable", isNetworkError = true)
        } finally {
            cutter.cancel()
        }
    }

    /** POST JSON to any Hub path and return the body text. */
    suspend fun postJson(
        config: ServerConfig, onNewCookie: suspend (String) -> Unit, path: String, body: JSONObject, headers: Map<String, String> = emptyMap()
    ): String =
        executeRaw(config, onNewCookie, { base, cookie ->
            Request.Builder().url("$base$path").headers(headers.toHeaders()).header("Cookie", cookie).header("Accept", "application/json")
                .post(body.toString().toRequestBody(jsonMediaType)).build()
        }) { it.body?.string().orEmpty() }

    /** POST JSON to any Hub path and return the bytes it answers with. */
    suspend fun postForBytes(config: ServerConfig, onNewCookie: suspend (String) -> Unit, path: String, body: JSONObject): ByteArray =
        executeRaw(config, onNewCookie, { base, cookie ->
            Request.Builder().url("$base$path").header("Cookie", cookie).post(body.toString().toRequestBody(jsonMediaType)).build()
        }) { it.body?.bytes() ?: ByteArray(0) }

    /** Uploads raw file bytes the way the web app does (body = file, `x-file-name` header). */
    suspend fun uploadFile(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        path: String,
        bytes: ByteArray,
        mimeType: String,
        fileName: String
    ): JSONObject = executeRaw(config, onNewCookie, { base, cookie ->
        Request.Builder().url("$base$path").header("Cookie", cookie).header("Accept", "application/json")
            .header("x-file-name", java.net.URLEncoder.encode(fileName, "UTF-8").replace("+", "%20"))
            .post(bytes.toRequestBody(mimeType.ifBlank { "application/octet-stream" }.toMediaType()))
            .build()
    }) { JSONObject(it.body?.string().orEmpty().ifBlank { "{}" }) }

    /** GET raw bytes from the Hub; an empty array for 204 No Content (e.g. a map tile outside the map). */
    suspend fun getBytes(config: ServerConfig, onNewCookie: suspend (String) -> Unit, path: String): ByteArray =
        executeRaw(config, onNewCookie, { base, cookie ->
            Request.Builder().url("$base$path").header("Cookie", cookie).get().build()
        }) { r -> if (r.code == 204) ByteArray(0) else r.body?.bytes() ?: ByteArray(0) }

    /**
     * One tile from a public tile server. OpenStreetMap's servers need a User-Agent that names the app and
     * links to it; without that they answer 200 with an "Access blocked" picture and an x-blocked header,
     * which must never be shown or cached. Null when it could not be had; empty when the server says there is no
     * such tile (404). [onRefused] is called when the server answered but does not give it: too many requests, blocked, or in trouble.
     */
    fun getPublicTile(url: String, onRefused: () -> Unit = {}): ByteArray? {
        val req = Request.Builder().url(publicTileAddress(url))
            .header("User-Agent", PUBLIC_TILE_USER_AGENT)
            .header("Referer", PUBLIC_TILE_REFERER)
            .get().build()
        return try {
            fileClient.newCall(req).execute().use { r ->
                when {
                    r.code == 404 -> ByteArray(0)
                    r.isSuccessful && r.header("x-blocked") == null -> r.body?.bytes()?.takeIf { it.isNotEmpty() }
                    else -> { onRefused(); null }
                }
            }
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Address search with OpenStreetMap's Nominatim, for when no Hub is connected. Only called when the user
     * searches (their usage policy: identify the app, at most one request a second, no autocomplete).
     */
    fun nominatimSearch(query: String, language: String?): String? {
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&limit=5&q=" +
            java.net.URLEncoder.encode(query, "UTF-8").replace("+", "%20")
        val req = Request.Builder().url(url)
            .header("User-Agent", PUBLIC_TILE_USER_AGENT)
            .header("Accept", "application/json")
            .apply { if (!language.isNullOrBlank()) header("Accept-Language", language) }
            .get().build()
        return try {
            fileClient.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        } catch (e: IOException) {
            null
        }
    }

    /**
     * Re-checks a public tile saved at `savedAt` (ms): asks the server whether it changed since then.
     * Returns (true, bytes) when it changed, (true, null) when it did not (304), and (false, null) on failure
     * or a blocked reply, so the saved copy is kept.
     */
    fun refreshPublicTile(url: String, savedAt: Long): Pair<Boolean, ByteArray?> {
        val since = java.text.SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
            .apply { timeZone = java.util.TimeZone.getTimeZone("GMT") }.format(java.util.Date(savedAt))
        val req = Request.Builder().url(url)
            .header("User-Agent", PUBLIC_TILE_USER_AGENT)
            .header("Referer", PUBLIC_TILE_REFERER)
            .header("If-Modified-Since", since)
            .get().build()
        return try {
            fileClient.newCall(req).execute().use { r ->
                when {
                    r.code == 304 -> true to null
                    r.isSuccessful && r.header("x-blocked") == null ->
                        r.body?.bytes()?.takeIf { it.isNotEmpty() }?.let { true to it } ?: (false to null)
                    else -> false to null
                }
            }
        } catch (e: IOException) {
            false to null
        }
    }

    /**
     * Streams a Hub file to [use]; returns the Content-Type. Cancelling the coroutine stops it at the next read, and a
     * connection lost on the way is a network error like any other.
     */
    suspend fun download(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        path: String,
        headers: Map<String, String> = emptyMap(),
        use: (java.io.InputStream) -> Unit
    ): String {
        val caller = currentCoroutineContext()
        return executeRaw(config, onNewCookie, { base, cookie ->
            Request.Builder().url("$base$path").headers(headers.toHeaders()).header("Cookie", cookie).get().build()
        }) { r ->
            val body = r.body ?: throw ReadyApiException("Empty file from the Hub")
            use(object : java.io.FilterInputStream(body.byteStream()) {
                override fun read(): Int = checked { super.read() }
                override fun read(b: ByteArray, off: Int, len: Int): Int = checked { `in`.read(b, off, len) }
                private inline fun checked(read: () -> Int): Int {
                    caller.ensureActive()
                    return try {
                        read()
                    } catch (e: IOException) {
                        throw ReadyApiException("The connection was lost during the download. Try again.", isNetworkError = true)
                    }
                }
            })
            r.header("Content-Type").orEmpty()
        }
    }

    /** Any request to the Hub whose answer [use] reads itself: parts of files, pages of the library, pieces of an upload. */
    suspend fun <T : Any> request(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        path: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        body: okhttp3.RequestBody? = null,
        use: (okhttp3.Response) -> T
    ): T = executeRaw(config, onNewCookie, { base, cookie ->
        Request.Builder().url("$base$path").headers(headers.toHeaders()).header("Cookie", cookie).method(method, body).build()
    }) { r ->
        try { use(r) } catch (e: java.net.ProtocolException) { throw ReadyApiException("The connection was lost. Try again.", isNetworkError = true) }
    }

    /** Downloads a Hub file to [dest] (written atomically). Returns the Content-Type. */
    suspend fun downloadFile(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        path: String,
        dest: java.io.File
    ): String {
        val tmp = java.io.File(dest.parentFile, dest.name + ".part")
        dest.parentFile?.mkdirs()
        try {
            return download(config, onNewCookie, path) { input -> tmp.outputStream().use { input.copyTo(it) } }.also {
                if (!tmp.renameTo(dest)) tmp.copyTo(dest, overwrite = true)
            }
        } finally {
            tmp.delete()
        }
    }

    suspend fun fetchBootstrap(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit
    ): JSONObject {
        val raw = executeAuthed(config, onNewCookie, "/api/bootstrap", "GET")
        return JSONObject(raw)
    }

    suspend fun fetchDashboard(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit
    ): String = executeAuthed(config, onNewCookie, "/api/dashboard", "GET")

    suspend fun fetchMeta(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit
    ): String = executeAuthed(config, onNewCookie, "/api/meta", "GET")

    suspend fun createRecord(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        collection: String,
        payloadJson: String,
        batchId: String
    ): JSONObject {
        validateCollection(collection)
        val raw = executeAuthed(
            config = config,
            onNewCookie = onNewCookie,
            path = "/api/c/$collection",
            method = "POST",
            bodyJson = payloadJson,
            batchId = batchId,
            // The same new record can come more than once: from another phone that shared it, or again after an answer that got lost.
            once = true
        )
        return JSONObject(raw)
    }

    suspend fun updateRecord(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        collection: String,
        id: Long,
        changesJson: String,
        batchId: String
    ): JSONObject {
        validateCollection(collection)
        val raw = executeAuthed(
            config = config,
            onNewCookie = onNewCookie,
            path = "/api/c/$collection/$id",
            method = "PATCH",
            bodyJson = changesJson,
            batchId = batchId
        )
        return JSONObject(raw)
    }

    suspend fun deleteRecord(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        collection: String,
        id: Long,
        batchId: String
    ) {
        validateCollection(collection)
        executeAuthed(
            config = config,
            onNewCookie = onNewCookie,
            path = "/api/c/$collection/$id",
            method = "DELETE",
            batchId = batchId
        )
    }

    suspend fun updateSettings(
        config: ServerConfig,
        onNewCookie: suspend (String) -> Unit,
        settingsJson: String,
        batchId: String? = null
    ) {
        try {
            executeAuthed(
                config = config,
                onNewCookie = onNewCookie,
                path = "/api/settings",
                method = "PATCH",
                bodyJson = settingsJson,
                batchId = batchId
            )
        } catch (e: ReadyApiException) {
            if (e.statusCode == 404 || e.statusCode == 405) {
                executeAuthed(
                    config = config,
                    onNewCookie = onNewCookie,
                    path = "/api/settings",
                    method = "PUT",
                    bodyJson = settingsJson
                )
            } else {
                throw e
            }
        }
    }
}

/** Identifies the app to public tile servers, as OpenStreetMap's tile usage policy requires. */
internal const val PUBLIC_TILE_REFERER = "https://github.com/tristandostaler/Ready-Android"
internal const val PUBLIC_TILE_USER_AGENT = "Ready-Android/7.0 (+$PUBLIC_TILE_REFERER)"
