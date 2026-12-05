package com.littlebit.chat.ui.rich

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView

/** Standard-only HTTPS preview. JavaScript is enabled only for the fixed OSM embed. */
class RichViewerActivity : ComponentActivity() {
    private var webView: WebView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mode = intent.getStringExtra(RichPreview.EXTRA_MODE)
        val map = mode == RichPreview.MODE_MAP
        val original = intent.getStringExtra(RichPreview.EXTRA_URL)?.let(RichSpecParser::safeHttpsUrl)
        val url = when (mode) {
            RichPreview.MODE_MAP -> RichMapTarget.embedUrl(
                intent.getDoubleExtra(RichPreview.EXTRA_LAT, Double.NaN),
                intent.getDoubleExtra(RichPreview.EXTRA_LON, Double.NaN),
                intent.getIntExtra(RichPreview.EXTRA_ZOOM, 12),
            )
            RichPreview.MODE_LINK -> original
            else -> null
        }
        if (url == null) {
            finish()
            return
        }
        val title = intent.getStringExtra(RichPreview.EXTRA_LABEL).orEmpty().take(120)
            .ifBlank { RichSpecParser.hostOf(url) }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val view = webView
                if (view != null && view.canGoBack()) view.goBack() else finish()
            }
        })

        setContent {
            var error by remember { mutableStateOf<String?>(null) }
            var attempt by remember { mutableIntStateOf(0) }
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                        Row(
                            Modifier.padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(title, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { copyLink(original ?: url) }) { Text("Copy link") }
                            TextButton(onClick = { finish() }) { Text("Close") }
                        }
                        val failure = error
                        if (failure == null) {
                            key(attempt) {
                                AndroidView(
                                    modifier = Modifier.weight(1f).fillMaxSize(),
                                    factory = { context ->
                                        val view = WebView(context)
                                        view.settings.setAllowFileAccess(false)
                                        view.settings.setAllowContentAccess(false)
                                        configure(view, map) { error = it }
                                        webView = view
                                        view.loadUrl(url)
                                        view
                                    },
                                    onRelease = { view ->
                                        if (webView === view) webView = null
                                        view.stopLoading()
                                        view.destroy()
                                    },
                                )
                            }
                        } else {
                            Text(failure, Modifier.padding(16.dp))
                            TextButton(onClick = { attempt++; error = null }) { Text("Retry") }
                        }
                    }
                }
            }
        }
    }

    private fun copyLink(url: String) {
        getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Link", url))
    }

    private fun configure(view: WebView, map: Boolean, onFailure: (String) -> Unit) {
        val settings = view.settings
        settings.domStorageEnabled = false
        settings.setSupportMultipleWindows(false)
        settings.javaScriptCanOpenWindowsAutomatically = false
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        settings.mediaPlaybackRequiresUserGesture = true
        settings.safeBrowsingEnabled = true
        // The app constructs the only script-capable target. The navigation and
        // resource callbacks below confine it to the official embed and tile hosts.
        settings.javaScriptEnabled = map
        CookieManager.getInstance().setAcceptCookie(false)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        view.webViewClient = object : WebViewClient() {
            private fun admitsPage(url: String): Boolean =
                if (map) RichMapTarget.isEmbed(url) else RichSpecParser.safeHttpsUrl(url) != null

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !request.isForMainFrame || !admitsPage(request.url.toString())

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val target = request.url.toString()
                val admitted = when {
                    request.isForMainFrame -> admitsPage(target)
                    map -> RichMapTarget.permitsResource(target)
                    else -> RichSpecParser.safeHttpsUrl(target) != null
                }
                return if (admitted) null else WebResourceResponse(
                    "text/plain", "UTF-8", 403, "Blocked", emptyMap(), null,
                )
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                if (!admitsPage(url)) {
                    view.stopLoading()
                    onFailure("This page tried to open an unsupported address.")
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) onFailure("The page could not be loaded.")
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame) onFailure("The page returned HTTP ${response.statusCode}.")
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                onFailure("The preview closed unexpectedly.")
                return true
            }
        }
    }
}
