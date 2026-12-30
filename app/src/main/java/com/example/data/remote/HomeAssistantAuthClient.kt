package com.example.data.remote

import android.net.Uri
import com.example.data.local.ServerAuthMode
import com.example.data.local.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class HaTokenResult(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMillis: Long
)

data class HaAddonInfo(
    val slug: String,
    val name: String,
    val version: String = "",
    val ingressEntry: String = "",
    val state: String = ""
)

/**
 * Handles Home Assistant OAuth2 (IndieAuth self-origin flow), Long-Lived Access Tokens,
 * official Home Assistant WebSocket API (`supervisor/api` + `get_panels`) with HTTP fallback,
 * add-on slug -> `/api/hassio_ingress/<token>` resolution, and `ingress_session` cookie lifecycle.
 */
class HomeAssistantAuthClient {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()

    private fun normalizeBase(haUrl: String): String {
        val origin = extractHaOrigin(haUrl)
        if (!ServerConfig.isValidServerUrl(origin)) {
            throw IOException("Invalid Home Assistant URL. Use http:// or https://.")
        }
        return origin
    }

    private fun sanitizeToken(token: String): String =
        token.replace(Regex("[\\r\\n]"), "").trim()

    companion object {
        const val CALLBACK_QUERY_KEY = "auth_callback"
        private val SLUG_REGEX = Regex("^[a-zA-Z0-9_-]+$")
        private val RESERVED_HA_TOP_PATHS = setOf(
            "api", "auth", "lovelace", "config", "developer-tools", "profile",
            "history", "logbook", "map", "media-browser", "energy", "calendar",
            "todo", "shopping-list", "hacs", "local", "static", "frontend_latest"
        )

        /**
         * Extracts the clean Home Assistant server origin (`scheme://host[:port]`) even if the user
         * pasted a full add-on URL such as `https://example.duckdns.org:8123/aeaf86a5_ready_planner`.
         */
        fun extractHaOrigin(rawUrl: String): String {
            val cleaned = rawUrl.trim().trimEnd('/')
            val parsed = cleaned.toHttpUrlOrNull() ?: return cleaned
            val defaultPort = (parsed.scheme.equals("https", true) && parsed.port == 443) ||
                (parsed.scheme.equals("http", true) && parsed.port == 80)
            val portPart = if (defaultPort) "" else ":${parsed.port}"
            return "${parsed.scheme.lowercase()}://${if (':' in parsed.host) "[${parsed.host}]" else parsed.host}$portPart"
        }

        /**
         * Extracts a Home Assistant add-on slug (e.g. `aeaf86a5_ready_planner`) from any format a user might paste:
         * - Full HA sidebar URL: `https://host:port/aeaf86a5_ready_planner`
         * - Full HA ingress URL: `https://host:port/hassio/ingress/aeaf86a5_ready_planner`
         * - Relative panel path: `/aeaf86a5_ready_planner`
         * - Relative hassio path: `/hassio/ingress/aeaf86a5_ready_planner` or `/hassio/addon/aeaf86a5_ready_planner/info`
         * - Bare slug: `aeaf86a5_ready_planner`
         *
         * Returns `null` if the input is already a resolved `/api/hassio_ingress/<token>` path or not a valid slug.
         */
        fun extractAddonSlugFromInput(raw: String): String? {
            val trimmed = raw.trim()
                .replace(Regex("[\\r\\n\\s]"), "")
                .substringBefore('?')
                .substringBefore('#')
                .trimEnd('/')
            if (trimmed.isEmpty() || trimmed.contains("..")) return null

            val pathOnly = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
                trimmed.toHttpUrlOrNull()?.encodedPath?.trimEnd('/').orEmpty()
            } else {
                trimmed
            }
            val normalizedPath = pathOnly.trim('/')
            if (normalizedPath.isEmpty()) return null
            if (normalizedPath.startsWith("api/hassio_ingress/", ignoreCase = true)) return null

            val segments = normalizedPath.split('/').filter { it.isNotBlank() }
            val candidate = when {
                segments.size == 1 -> segments[0]
                segments.size >= 3 && segments[0].equals("hassio", true) &&
                    (segments[1].equals("ingress", true) || segments[1].equals("addon", true)) -> segments[2]
                else -> return null
            }

            if (candidate.lowercase() in RESERVED_HA_TOP_PATHS) return null
            return candidate.takeIf { SLUG_REGEX.matches(it) }
        }

        fun isResolvedIngressEntry(path: String): Boolean {
            val clean = ServerConfig.sanitizeIngressPath(path)
            return clean.startsWith("/api/hassio_ingress/", ignoreCase = true) &&
                clean.length > "/api/hassio_ingress/".length
        }

        /**
         * Builds the Home Assistant OAuth2 authorize URL using the HA server's own origin as client_id.
         * Works on local LAN, Tailscale, DuckDNS, custom domains, and Nabu Casa with zero external website required.
         */
        fun buildAuthorizeUrl(haBaseUrl: String): String? {
            val clean = extractHaOrigin(haBaseUrl)
            if (!ServerConfig.isValidServerUrl(clean)) return null
            val clientId = "$clean/"
            val redirectUri = "$clean/?$CALLBACK_QUERY_KEY=1"
            return "$clean/auth/authorize?client_id=${Uri.encode(clientId)}&redirect_uri=${Uri.encode(redirectUri)}"
        }

        /**
         * Verifies that a WebView navigation URL is the expected same-origin OAuth callback
         * and extracts the authorization `code`.
         */
        fun extractAuthCodeIfCallback(haBaseUrl: String, candidateUrl: String): String? {
            val expected = extractHaOrigin(haBaseUrl).toHttpUrlOrNull() ?: return null
            val actual = candidateUrl.toHttpUrlOrNull() ?: return null
            if (!expected.scheme.equals(actual.scheme, ignoreCase = true)) return null
            if (!expected.host.equals(actual.host, ignoreCase = true)) return null
            if (expected.port != actual.port) return null
            if (actual.queryParameter(CALLBACK_QUERY_KEY) != "1") return null
            return actual.queryParameter("code")?.takeIf { it.isNotBlank() }
        }
    }

    // ---------------- Home Assistant WebSocket API (`supervisor/api` & `get_panels`) ----------------

    private fun buildWebSocketUrl(originBase: String): String {
        val wsScheme = if (originBase.startsWith("https://", ignoreCase = true)) "wss://" else "ws://"
        val rest = originBase.substringAfter("://")
        return "$wsScheme$rest/api/websocket"
    }

    private data class WsCommandOutcome(
        val success: Boolean,
        val result: Any?,
        val errorCode: String,
        val errorMessage: String
    )

    /**
     * Runs one or more Home Assistant WebSocket API commands in a single authenticated connection.
     * Modern Home Assistant Core routes Supervisor add-on info, Ingress panels, and Ingress sessions
     * through WebSocket `supervisor/api` (rather than direct HTTP `/api/hassio/...`).
     */
    private suspend fun executeWsCommands(
        originBase: String,
        accessToken: String,
        commands: List<JSONObject>
    ): Result<Map<Int, WsCommandOutcome>> = withContext(Dispatchers.IO) {
        if (commands.isEmpty()) return@withContext Result.success(emptyMap())
        val cleanToken = sanitizeToken(accessToken)
        if (cleanToken.isEmpty()) {
            return@withContext Result.failure(IOException("Home Assistant access token is required"))
        }

        runCatching {
            withTimeout(15_000L) {
                suspendCancellableCoroutine<Map<Int, WsCommandOutcome>> { cont ->
                    val finished = AtomicBoolean(false)
                    val results = mutableMapOf<Int, WsCommandOutcome>()
                    val wsUrl = buildWebSocketUrl(originBase)
                    val request = Request.Builder().url(wsUrl).build()

                    val ws = client.newWebSocket(request, object : WebSocketListener() {
                        override fun onMessage(webSocket: WebSocket, text: String) {
                            if (finished.get()) return
                            val msg = runCatching { JSONObject(text) }.getOrNull() ?: return
                            when (msg.optString("type")) {
                                "auth_required" -> {
                                    val authPayload = JSONObject()
                                        .put("type", "auth")
                                        .put("access_token", cleanToken)
                                        .toString()
                                    webSocket.send(authPayload)
                                }

                                "auth_invalid" -> {
                                    if (finished.compareAndSet(false, true)) {
                                        val err = msg.optString("message", "Home Assistant authentication failed — please sign in again.")
                                        webSocket.close(1000, "auth_invalid")
                                        cont.resumeWithException(IOException(err))
                                    }
                                }

                                "auth_ok" -> {
                                    commands.forEachIndexed { idx, cmd ->
                                        val payload = JSONObject(cmd.toString()).put("id", idx + 1)
                                        webSocket.send(payload.toString())
                                    }
                                }

                                "result" -> {
                                    val id = msg.optInt("id", -1)
                                    if (id in 1..commands.size) {
                                        val ok = msg.optBoolean("success", false)
                                        val errObj = msg.optJSONObject("error")
                                        results[id] = WsCommandOutcome(
                                            success = ok,
                                            result = if (msg.isNull("result")) null else msg.opt("result"),
                                            errorCode = errObj?.optString("code", "").orEmpty(),
                                            errorMessage = errObj?.optString("message", "").orEmpty()
                                        )
                                        if (results.size >= commands.size && finished.compareAndSet(false, true)) {
                                            webSocket.close(1000, "done")
                                            cont.resume(results.toMap())
                                        }
                                    }
                                }
                            }
                        }

                        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                            if (finished.compareAndSet(false, true)) {
                                val codePart = response?.code?.let { " (HTTP $it)" }.orEmpty()
                                cont.resumeWithException(
                                    IOException("Home Assistant WebSocket connection failed$codePart: ${t.message ?: "network error"}", t)
                                )
                            }
                        }

                        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                            if (finished.compareAndSet(false, true)) {
                                if (results.size >= commands.size) {
                                    cont.resume(results.toMap())
                                } else {
                                    cont.resumeWithException(IOException("Home Assistant WebSocket closed unexpectedly ($code)"))
                                }
                            }
                        }
                    })

                    cont.invokeOnCancellation {
                        if (finished.compareAndSet(false, true)) {
                            runCatching { ws.cancel() }
                        }
                    }
                }
            }
        }
    }

    private fun supervisorApiCommand(
        endpoint: String,
        method: String = "get",
        data: JSONObject? = null
    ): JSONObject = JSONObject().apply {
        put("type", "supervisor/api")
        put("endpoint", endpoint)
        put("method", method.lowercase())
        if (data != null) {
            put("data", data)
        }
    }

    private fun unwrapSupervisorJson(raw: Any?): JSONObject? {
        val obj = raw as? JSONObject ?: return null
        return obj.optJSONObject("data") ?: obj
    }

    // ---------------- OAuth2 Token Exchange & Refresh ----------------

    suspend fun exchangeAuthCode(haUrl: String, code: String): Result<HaTokenResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(haUrl)
                val cleanCode = code.trim()
                if (cleanCode.isEmpty()) throw IOException("Authorization code is empty")

                val form = FormBody.Builder()
                    .add("grant_type", "authorization_code")
                    .add("code", cleanCode)
                    .add("client_id", "$base/")
                    .build()

                val req = Request.Builder()
                    .url("$base/auth/token")
                    .post(form)
                    .header("Accept", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val errDesc = runCatching {
                            val o = JSONObject(raw)
                            o.optString("error_description").ifBlank { o.optString("error") }
                        }.getOrNull().orEmpty()
                        throw IOException(errDesc.ifBlank { "Home Assistant login failed (HTTP ${resp.code})" })
                    }
                    val obj = JSONObject(raw)
                    val access = obj.optString("access_token", "").trim()
                    val refresh = obj.optString("refresh_token", "").trim()
                    val expiresInSec = obj.optLong("expires_in", 1800L).coerceAtLeast(60L)
                    if (access.isEmpty()) throw IOException("Home Assistant did not return an access token")
                    HaTokenResult(
                        accessToken = access,
                        refreshToken = refresh,
                        expiresAtMillis = System.currentTimeMillis() + expiresInSec * 1000L
                    )
                }
            }
        }

    suspend fun refreshAccessToken(haUrl: String, refreshToken: String): Result<HaTokenResult> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(haUrl)
                val cleanRefresh = sanitizeToken(refreshToken)
                if (cleanRefresh.isEmpty()) throw IOException("Missing Home Assistant refresh token")

                val form = FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", cleanRefresh)
                    .add("client_id", "$base/")
                    .build()

                val req = Request.Builder()
                    .url("$base/auth/token")
                    .post(form)
                    .header("Accept", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        throw IOException("Home Assistant token refresh failed (HTTP ${resp.code}). Please sign in again.")
                    }
                    val obj = JSONObject(raw)
                    val access = obj.optString("access_token", "").trim()
                    val expiresInSec = obj.optLong("expires_in", 1800L).coerceAtLeast(60L)
                    if (access.isEmpty()) throw IOException("Empty refreshed access token")
                    HaTokenResult(
                        accessToken = access,
                        refreshToken = cleanRefresh,
                        expiresAtMillis = System.currentTimeMillis() + expiresInSec * 1000L
                    )
                }
            }
        }

    // ---------------- Ingress Session Lifecycle (WebSocket first, HTTP fallback) ----------------

    suspend fun createIngressSession(haUrl: String, accessToken: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(haUrl)
                val cleanToken = sanitizeToken(accessToken)
                if (cleanToken.isEmpty()) throw IOException("Home Assistant access token is required")

                // 1. Primary path: Home Assistant WebSocket API (`supervisor/api` -> POST /ingress/session)
                var wsError: String? = null
                val wsRes = executeWsCommands(
                    originBase = base,
                    accessToken = cleanToken,
                    commands = listOf(supervisorApiCommand("/ingress/session", method = "post"))
                )
                wsRes.onSuccess { map ->
                    val outcome = map[1]
                    if (outcome != null && outcome.success) {
                        val session = unwrapSupervisorJson(outcome.result)?.optString("session", "").orEmpty().trim()
                        if (session.isNotEmpty()) {
                            return@runCatching session
                        }
                    } else if (outcome != null && outcome.errorMessage.isNotBlank()) {
                        wsError = outcome.errorMessage
                    }
                }.onFailure { err ->
                    wsError = err.message
                }

                // 2. Legacy HTTP fallback (`/api/hassio/ingress/session`)
                val req = Request.Builder()
                    .url("$base/api/hassio/ingress/session")
                    .post("{}".toRequestBody(jsonMediaType))
                    .header("Authorization", "Bearer $cleanToken")
                    .header("Accept", "application/json")
                    .build()

                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val hint = wsError?.takeIf { it.isNotBlank() } ?: when (resp.code) {
                            401 -> "Home Assistant token unauthorized — sign in again or check your token"
                            403 -> "Home Assistant denied Ingress session (check Supervisor permissions)"
                            404 -> "Supervisor Ingress API not found — ensure Home Assistant OS / Supervised is running"
                            else -> "Could not create HA Ingress session (HTTP ${resp.code})"
                        }
                        throw IOException(hint)
                    }
                    val obj = JSONObject(raw)
                    val session = obj.optJSONObject("data")?.optString("session", "")
                        ?: obj.optString("session", "")
                    if (session.isBlank()) {
                        throw IOException("Home Assistant returned an empty Ingress session")
                    }
                    session.trim()
                }
            }
        }

    suspend fun validateIngressSession(haUrl: String, accessToken: String, session: String): Boolean =
        withContext(Dispatchers.IO) {
            if (session.isBlank() || accessToken.isBlank()) return@withContext false
            val base = runCatching { normalizeBase(haUrl) }.getOrNull() ?: return@withContext false
            val cleanToken = sanitizeToken(accessToken)
            val cleanSession = session.trim()

            // 1. Primary path: WebSocket `supervisor/api` -> POST /ingress/validate_session
            val wsOk = executeWsCommands(
                originBase = base,
                accessToken = cleanToken,
                commands = listOf(
                    supervisorApiCommand(
                        endpoint = "/ingress/validate_session",
                        method = "post",
                        data = JSONObject().put("session", cleanSession)
                    )
                )
            ).getOrNull()?.get(1)?.success
            if (wsOk == true) return@withContext true

            // 2. HTTP fallback
            runCatching {
                val body = JSONObject().put("session", cleanSession).toString()
                val req = Request.Builder()
                    .url("$base/api/hassio/ingress/validate_session")
                    .post(body.toRequestBody(jsonMediaType))
                    .header("Authorization", "Bearer $cleanToken")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp -> resp.isSuccessful }
            }.getOrDefault(false)
        }

    // ---------------- Add-on Info & Auto-Discovery (WebSocket first, HTTP fallback) ----------------

    suspend fun fetchAddonInfo(haUrl: String, accessToken: String, slug: String): Result<HaAddonInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(haUrl)
                val cleanSlug = slug.trim()
                if (!SLUG_REGEX.matches(cleanSlug)) {
                    throw IOException("Invalid add-on slug '$cleanSlug'")
                }
                val cleanToken = sanitizeToken(accessToken)
                if (cleanToken.isEmpty()) throw IOException("Home Assistant access token is required")

                // 1. Primary path: WebSocket `supervisor/api` -> GET /addons/<slug>/info
                var wsError: String? = null
                val wsRes = executeWsCommands(
                    originBase = base,
                    accessToken = cleanToken,
                    commands = listOf(supervisorApiCommand("/addons/$cleanSlug/info", method = "get"))
                )
                wsRes.onSuccess { map ->
                    val outcome = map[1]
                    if (outcome != null && outcome.success) {
                        val data = unwrapSupervisorJson(outcome.result)
                        if (data != null) {
                            return@runCatching parseAddonInfoObject(data, cleanSlug)
                        }
                    } else if (outcome != null && outcome.errorMessage.isNotBlank()) {
                        wsError = outcome.errorMessage
                    }
                }.onFailure { err ->
                    wsError = err.message
                }

                // 2. Legacy HTTP fallback
                val req = Request.Builder()
                    .url("$base/api/hassio/addons/$cleanSlug/info")
                    .get()
                    .header("Authorization", "Bearer $cleanToken")
                    .header("Accept", "application/json")
                    .build()
                client.newCall(req).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val detail = wsError?.takeIf { it.isNotBlank() }
                            ?: "Could not load add-on '$cleanSlug' (HTTP ${resp.code})"
                        throw IOException(detail)
                    }
                    val data = JSONObject(raw).optJSONObject("data")
                        ?: throw IOException("Unexpected Supervisor response")
                    parseAddonInfoObject(data, cleanSlug)
                }
            }
        }

    private fun parseAddonInfoObject(data: JSONObject, fallbackSlug: String): HaAddonInfo {
        val rawEntry = data.optString("ingress_entry", "")
            .ifBlank { data.optString("ingress_url", "") }
        val entry = ServerConfig.sanitizeIngressPath(rawEntry)
        return HaAddonInfo(
            slug = data.optString("slug", fallbackSlug).ifBlank { fallbackSlug },
            name = data.optString("name", fallbackSlug).ifBlank { fallbackSlug },
            version = data.optString("version", ""),
            ingressEntry = entry,
            state = data.optString("state", "")
        )
    }

    /**
     * Discovers installed Home Assistant Ingress add-ons using the official WebSocket API:
     * 1) `supervisor/api` `/addons` (full add-on list for admins)
     * 2) `supervisor/api` `/ingress/panels` (Ingress add-on panels — works for non-admins too)
     * 3) `get_panels` (sidebar panels including `hassio` add-on slugs)
     * Then resolves the real `/api/hassio_ingress/<token>` `ingress_entry` for each candidate via `/addons/<slug>/info`.
     */
    suspend fun discoverIngressAddons(haUrl: String, accessToken: String): Result<List<HaAddonInfo>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val base = normalizeBase(haUrl)
                val cleanToken = sanitizeToken(accessToken)
                if (cleanToken.isEmpty()) throw IOException("Sign in to Home Assistant first")

                val mergedBySlug = linkedMapOf<String, HaAddonInfo>()
                var wsFirstError: String? = null

                // Step 1: Query HA WebSocket API with all three discovery commands in one round-trip
                val discoveryWs = executeWsCommands(
                    originBase = base,
                    accessToken = cleanToken,
                    commands = listOf(
                        supervisorApiCommand("/addons", method = "get"),
                        supervisorApiCommand("/ingress/panels", method = "get"),
                        JSONObject().put("type", "get_panels")
                    )
                )

                discoveryWs.onSuccess { map ->
                    // 1a. Parse `/addons`
                    val addonsOutcome = map[1]
                    if (addonsOutcome != null && addonsOutcome.success) {
                        val data = unwrapSupervisorJson(addonsOutcome.result)
                        val addonsArr = data?.optJSONArray("addons")
                        if (addonsArr != null) {
                            for (i in 0 until addonsArr.length()) {
                                val o = addonsArr.optJSONObject(i) ?: continue
                                val slug = o.optString("slug", "").trim()
                                val name = o.optString("name", slug).trim()
                                val installed = o.optBoolean("installed", true)
                                if (slug.isEmpty() || !installed) continue
                                val entry = ServerConfig.sanitizeIngressPath(
                                    o.optString("ingress_entry", "").ifBlank { o.optString("ingress_url", "") }
                                )
                                val hasIngress = o.optBoolean("ingress", entry.isNotEmpty())
                                if (hasIngress || isLikelyReadyAddon(slug, name)) {
                                    mergedBySlug[slug] = HaAddonInfo(
                                        slug = slug,
                                        name = name.ifBlank { slug },
                                        version = o.optString("version", ""),
                                        ingressEntry = entry,
                                        state = o.optString("state", "")
                                    )
                                }
                            }
                        }
                    } else if (addonsOutcome != null && addonsOutcome.errorMessage.isNotBlank()) {
                        wsFirstError = addonsOutcome.errorMessage
                    }

                    // 1b. Parse `/ingress/panels` (returns {"panels": {"<slug>": {"title": "...", ...}}})
                    val panelsOutcome = map[2]
                    if (panelsOutcome != null && panelsOutcome.success) {
                        val data = unwrapSupervisorJson(panelsOutcome.result)
                        val panelsObj = data?.optJSONObject("panels") ?: data
                        panelsObj?.keys()?.forEach { slug ->
                            if (!SLUG_REGEX.matches(slug)) return@forEach
                            val p = panelsObj.optJSONObject(slug) ?: return@forEach
                            val title = p.optString("title", slug).trim().ifBlank { slug }
                            val existing = mergedBySlug[slug]
                            if (existing == null) {
                                mergedBySlug[slug] = HaAddonInfo(
                                    slug = slug,
                                    name = title,
                                    state = "started"
                                )
                            } else if (existing.name == existing.slug && title != slug) {
                                mergedBySlug[slug] = existing.copy(name = title)
                            }
                        }
                    }

                    // 1c. Parse `get_panels` (sidebar panels where component_name == "hassio" and config.ingress != null)
                    val haPanelsOutcome = map[3]
                    if (haPanelsOutcome != null && haPanelsOutcome.success) {
                        val panelsObj = haPanelsOutcome.result as? JSONObject
                        panelsObj?.keys()?.forEach { urlPath ->
                            val p = panelsObj.optJSONObject(urlPath) ?: return@forEach
                            val comp = p.optString("component_name", "")
                            val cfg = p.optJSONObject("config")
                            val ingressSlug = cfg?.optString("ingress", "")?.trim().orEmpty()
                            val slug = when {
                                ingressSlug.isNotBlank() && SLUG_REGEX.matches(ingressSlug) -> ingressSlug
                                comp.equals("hassio", true) && SLUG_REGEX.matches(urlPath) && urlPath != "hassio" -> urlPath
                                else -> ""
                            }
                            if (slug.isEmpty()) return@forEach
                            val title = p.optString("title", slug).trim().ifBlank { slug }
                            if (!mergedBySlug.containsKey(slug)) {
                                mergedBySlug[slug] = HaAddonInfo(
                                    slug = slug,
                                    name = title,
                                    state = "started"
                                )
                            }
                        }
                    }
                }.onFailure { err ->
                    wsFirstError = err.message
                }

                // Step 2: Legacy HTTP fallback if WebSocket found nothing
                if (mergedBySlug.isEmpty()) {
                    val req = Request.Builder()
                        .url("$base/api/hassio/addons")
                        .get()
                        .header("Authorization", "Bearer $cleanToken")
                        .header("Accept", "application/json")
                        .build()

                    runCatching {
                        client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val raw = resp.body?.string().orEmpty()
                                val addonsArr = JSONObject(raw).optJSONObject("data")?.optJSONArray("addons")
                                if (addonsArr != null) {
                                    for (i in 0 until addonsArr.length()) {
                                        val o = addonsArr.optJSONObject(i) ?: continue
                                        val slug = o.optString("slug", "").trim()
                                        val name = o.optString("name", slug).trim()
                                        val installed = o.optBoolean("installed", true)
                                        if (slug.isEmpty() || !installed) continue
                                        val entry = ServerConfig.sanitizeIngressPath(
                                            o.optString("ingress_entry", "").ifBlank { o.optString("ingress_url", "") }
                                        )
                                        val hasIngress = o.optBoolean("ingress", entry.isNotEmpty())
                                        if (hasIngress || isLikelyReadyAddon(slug, name)) {
                                            mergedBySlug[slug] = HaAddonInfo(
                                                slug = slug,
                                                name = name.ifBlank { slug },
                                                version = o.optString("version", ""),
                                                ingressEntry = entry,
                                                state = o.optString("state", "")
                                            )
                                        }
                                    }
                                }
                            } else if (wsFirstError.isNullOrBlank()) {
                                wsFirstError = when (resp.code) {
                                    401 -> "Unauthorized — sign in again or verify your HA token"
                                    403 -> "Admin access is needed to list all add-ons — paste your Ready add-on URL or slug below"
                                    404 -> "Supervisor API not available on this Home Assistant instance"
                                    else -> "Could not list Home Assistant add-ons (HTTP ${resp.code})"
                                }
                            }
                        }
                    }
                }

                if (mergedBySlug.isEmpty() && !wsFirstError.isNullOrBlank()) {
                    throw IOException(wsFirstError)
                }

                // Sort Ready / SHTF / Prep add-ons to the very top
                val sorted = mergedBySlug.values.sortedWith(
                    compareByDescending<HaAddonInfo> { isLikelyReadyAddon(it.slug, it.name) }
                        .thenByDescending { it.state.equals("started", true) }
                        .thenBy { it.name.lowercase() }
                ).take(12)

                // Step 3: Resolve missing `ingress_entry` (`/api/hassio_ingress/<token>`) in one batched WebSocket call
                val needingInfo = sorted.filter { !isResolvedIngressEntry(it.ingressEntry) }
                val resolvedBySlug = mutableMapOf<String, HaAddonInfo>()
                if (needingInfo.isNotEmpty()) {
                    val infoCmds = needingInfo.map { addon ->
                        supervisorApiCommand("/addons/${addon.slug}/info", method = "get")
                    }
                    executeWsCommands(base, cleanToken, infoCmds).onSuccess { map ->
                        needingInfo.forEachIndexed { idx, addon ->
                            val outcome = map[idx + 1]
                            if (outcome != null && outcome.success) {
                                val data = unwrapSupervisorJson(outcome.result)
                                if (data != null) {
                                    resolvedBySlug[addon.slug] = parseAddonInfoObject(data, addon.slug)
                                }
                            }
                        }
                    }
                }

                sorted.map { addon ->
                    val resolved = resolvedBySlug[addon.slug]
                    when {
                        resolved != null -> resolved.copy(name = resolved.name.ifBlank { addon.name })
                        isResolvedIngressEntry(addon.ingressEntry) -> addon
                        else -> fetchAddonInfo(base, cleanToken, addon.slug).getOrDefault(addon)
                    }
                }
            }
        }

    private fun isLikelyReadyAddon(slug: String, name: String): Boolean {
        val combined = "$slug $name".lowercase()
        return combined.contains("ready") || combined.contains("shtf") || combined.contains("prep")
    }

    /**
     * Ensures that if the current connection uses Home Assistant Ingress, its OAuth access token,
     * resolved Ingress entry path (if an add-on slug is known), and Supervisor `ingress_session`
     * cookie are fresh before sending a Hub API or AI request.
     */
    suspend fun ensureFreshConfig(
        config: ServerConfig,
        forceRefreshSession: Boolean = false,
        onTokensUpdated: suspend (accessToken: String, refreshToken: String, expiresAtMillis: Long) -> Unit,
        onIngressSessionUpdated: suspend (String) -> Unit,
        onIngressPathUpdated: suspend (String) -> Unit = {}
    ): ServerConfig {
        if (config.authMode != ServerAuthMode.HOME_ASSISTANT) return config
        val origin = extractHaOrigin(config.normalizedHaUrl)
        if (!ServerConfig.isValidServerUrl(origin)) return config

        var active = if (origin != config.haUrl) config.copy(haUrl = origin) else config
        val now = System.currentTimeMillis()
        val tokenNeedsRefresh = active.haRefreshToken.isNotBlank() && (
            active.haAccessToken.isBlank() ||
                (active.haTokenExpiresAtMillis > 0L && now >= active.haTokenExpiresAtMillis - 60_000L) ||
                forceRefreshSession
            )

        if (tokenNeedsRefresh) {
            refreshAccessToken(origin, active.haRefreshToken).onSuccess { refreshed ->
                onTokensUpdated(refreshed.accessToken, refreshed.refreshToken, refreshed.expiresAtMillis)
                active = active.copy(
                    haAccessToken = refreshed.accessToken,
                    haRefreshToken = refreshed.refreshToken,
                    haTokenExpiresAtMillis = refreshed.expiresAtMillis
                )
            }
        }

        if (active.haAccessToken.isBlank()) return active

        // Self-heal ingress_entry path if only a slug was saved or if token rotated on add-on reinstall
        val slugToResolve = active.haAddonSlug.ifBlank {
            extractAddonSlugFromInput(active.haIngressPath).orEmpty()
        }
        if (slugToResolve.isNotBlank() && (!isResolvedIngressEntry(active.haIngressPath) || forceRefreshSession)) {
            fetchAddonInfo(origin, active.haAccessToken, slugToResolve).onSuccess { info ->
                if (isResolvedIngressEntry(info.ingressEntry) && info.ingressEntry != active.haIngressPath) {
                    onIngressPathUpdated(info.ingressEntry)
                    active = active.copy(haIngressPath = info.ingressEntry)
                }
            }
        }

        val needNewSession = forceRefreshSession ||
            active.haIngressSession.isBlank() ||
            !validateIngressSession(origin, active.haAccessToken, active.haIngressSession)

        if (needNewSession) {
            createIngressSession(origin, active.haAccessToken).onSuccess { newSession ->
                onIngressSessionUpdated(newSession)
                active = active.copy(haIngressSession = newSession)
            }
        }

        return active
    }
}
