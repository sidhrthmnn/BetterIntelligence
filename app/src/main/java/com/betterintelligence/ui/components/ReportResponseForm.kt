package com.betterintelligence.ui.components

import android.annotation.SuppressLint
import android.net.http.SslError
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal fun HttpUrl.allowsReportNavigation(url: String): Boolean {
    val target = url.toHttpUrlOrNull() ?: return false
    return target.isHttps && target.host == host && target.port == port &&
        target.encodedUsername.isEmpty() && target.encodedPassword.isEmpty()
}

/** Open only the developer's configured form. No prompt or answer is passed to it. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun ReportResponseForm(form: HttpUrl, close: () -> Unit) {
    var unavailable by remember(form) { mutableStateOf(false) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Report response", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onClick = close) { Text("Close") }
                }
                Text("Only the details you enter and submit go to the reporting service. Leave out private information.",
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(bottom = 12.dp))
                if (unavailable) {
                    Text("The report form could not open. Check your internet connection and try again.")
                    TextButton(onClick = { unavailable = false }) { Text("Try again") }
                } else AndroidView(
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.cacheMode = WebSettings.LOAD_NO_CACHE
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                    val allowed = form.allowsReportNavigation(request.url.toString())
                                    if (request.isForMainFrame && !allowed) unavailable = true
                                    return !allowed
                                }

                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                    if (!request.isForMainFrame || form.allowsReportNavigation(request.url.toString())) return null
                                    view.post { unavailable = true }
                                    return WebResourceResponse("text/plain", "UTF-8", "Blocked form redirect".byteInputStream())
                                }

                                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                    if (request.isForMainFrame) unavailable = true
                                }

                                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, error: WebResourceResponse) {
                                    if (request.isForMainFrame) unavailable = true
                                }

                                override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                                    handler.cancel()
                                    unavailable = true
                                }
                            }
                            loadUrl(form.toString())
                        }
                    },
                    onRelease = { view ->
                        view.stopLoading()
                        view.destroy()
                    }
                )
            }
        }
    }
}
