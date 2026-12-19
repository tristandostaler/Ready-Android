package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.remote.HomeAssistantAuthClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Clears saved Home Assistant WebView cookies and web storage (called on explicit Disconnect
 * or when the user chooses "Switch account" inside the sign-in dialog).
 */
fun clearHomeAssistantWebLoginSession() {
    runCatching {
        val cm = CookieManager.getInstance()
        cm.removeAllCookies(null)
        cm.flush()
        WebStorage.getInstance().deleteAllData()
    }
}

/**
 * Sandboxed full-screen WebView dialog for signing in to a user's Home Assistant instance
 * (supports username/password, "Keep me logged in", and MFA/2FA) using HA's same-origin OAuth2 flow.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HomeAssistantLoginDialog(
    haBaseUrl: String,
    onAuthCode: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val cleanOrigin = remember(haBaseUrl) { HomeAssistantAuthClient.extractHaOrigin(haBaseUrl) }
    val authorizeUrl = remember(cleanOrigin) { HomeAssistantAuthClient.buildAuthorizeUrl(cleanOrigin) }
    val hostLabel = remember(cleanOrigin) {
        cleanOrigin.toHttpUrlOrNull()?.host ?: cleanOrigin
    }
    var progress by remember { mutableIntStateOf(0) }
    var authCaptured by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    if (authorizeUrl == null) {
        onDismiss()
        return
    }

    // Flush cookies to persistent storage when closing so HA's "Keep me logged in" checkbox works
    DisposableEffect(Unit) {
        onDispose {
            runCatching {
                CookieManager.getInstance().flush()
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Surface(
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 8.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("ha_login_close_button")
                        ) {
                            Icon(Icons.Filled.Close, contentDescription = "Cancel Home Assistant login")
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Sign in to Home Assistant",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = hostLabel,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(
                            onClick = {
                                clearHomeAssistantWebLoginSession()
                                authCaptured = false
                                webViewRef?.loadUrl(authorizeUrl)
                            },
                            modifier = Modifier.testTag("ha_login_switch_account_button")
                        ) {
                            Text("Switch account")
                        }
                    }
                }

                if (progress in 1..99) {
                    LinearProgressIndicator(
                        progress = { progress / 100f },
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                AndroidView(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .testTag("ha_login_webview"),
                    factory = { context ->
                        WebView(context).apply {
                            webViewRef = this
                            val cm = CookieManager.getInstance()
                            cm.setAcceptCookie(true)
                            cm.setAcceptThirdPartyCookies(this, true)

                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.setSupportMultipleWindows(false)
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.cacheMode = WebSettings.LOAD_DEFAULT

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    progress = newProgress
                                }
                            }

                            webViewClient = object : WebViewClient() {
                                private fun handleCandidateUrl(candidate: String): Boolean {
                                    // Block non-HTTP(S) schemes (javascript:, file:, intent:, etc.)
                                    val lower = candidate.lowercase()
                                    if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                                        return true
                                    }
                                    val code = HomeAssistantAuthClient.extractAuthCodeIfCallback(cleanOrigin, candidate)
                                    if (!code.isNullOrBlank()) {
                                        if (!authCaptured) {
                                            authCaptured = true
                                            runCatching { CookieManager.getInstance().flush() }
                                            stopLoading()
                                            onAuthCode(code)
                                        }
                                        return true
                                    }
                                    return false
                                }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val url = request?.url?.toString() ?: return false
                                    return handleCandidateUrl(url)
                                }

                                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                    super.onPageStarted(view, url, favicon)
                                    if (!url.isNullOrBlank()) {
                                        handleCandidateUrl(url)
                                    }
                                }
                            }

                            loadUrl(authorizeUrl)
                        }
                    },
                    onRelease = { webView ->
                        webViewRef = null
                        runCatching { CookieManager.getInstance().flush() }
                        webView.stopLoading()
                        webView.destroy()
                    }
                )
            }
        }
    }
}
