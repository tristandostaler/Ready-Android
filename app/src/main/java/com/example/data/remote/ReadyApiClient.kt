package com.example.data.remote

import com.example.data.local.ServerConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    val isNetworkError: Boolean = false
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

class ReadyApiClient {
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
        batchId: String? = null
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
            )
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
            batchId = batchId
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
        settingsJson: String
    ) {
        try {
            executeAuthed(
                config = config,
                onNewCookie = onNewCookie,
                path = "/api/settings",
                method = "PATCH",
                bodyJson = settingsJson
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
