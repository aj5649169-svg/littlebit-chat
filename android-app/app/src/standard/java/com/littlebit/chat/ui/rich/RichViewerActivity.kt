package com.littlebit.chat.ui.rich

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.OnBackPressedCallback
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * T410 (standard edition only): the dedicated in-app browser screen for website
 * and map cards.
 *
 * It is deliberately not a browser engine: one hardened [WebView], JavaScript
 * disabled, no JavaScript bridge, no file or content access, no cookies, no
 * mixed content, no popups, and every navigation re-validated as `https` with a
 * real host. The top bar closes the screen. The offline edition has no such
 * activity and therefore no WebView, no viewer code and no network permission.
 */
class RichViewerActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CookieManager.getInstance().setAcceptCookie(false)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (webView?.canGoBack() == true) webView?.goBack() else finish()
                }
            },
        )

        val mode = intent.getStringExtra(RichPreview.EXTRA_MODE) ?: RichPreview.MODE_LINK
        val title = intent.getStringExtra(RichPreview.EXTRA_LABEL).orEmpty()
        val url = when (mode) {
            RichPreview.MODE_MAP -> mapUrl(
                latitude = intent.getDoubleExtra(RichPreview.EXTRA_LAT, Double.NaN),
                longitude = intent.getDoubleExtra(RichPreview.EXTRA_LON, Double.NaN),
                zoom = intent.getIntExtra(RichPreview.EXTRA_ZOOM, 12),
            )
            else -> RichSpecParser.safeHttpsUrl(intent.getStringExtra(RichPreview.EXTRA_URL).orEmpty())
        }
        if (url == null) {
            finish()
            return
        }
        setContent {
            ViewerScreen(
                url = url,
                title = title.ifBlank { RichSpecParser.hostOf(url) },
                onClose = { finish() },
                onCreated = { webView = it },
            )
        }
    }

    override fun onDestroy() {
        webView?.let { view ->
            view.stopLoading()
            view.loadUrl("about:blank")
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            view.destroy()
        }
        webView = null
        super.onDestroy()
    }

    private var webView: WebView? = null

    /** OSM's embeddable view, so no map SDK or Play Services is added. */
    private fun mapUrl(latitude: Double, longitude: Double, zoom: Int): String? {
        if (!latitude.isFinite() || !longitude.isFinite()) return null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
        val span = 180.0 / (1 shl zoom.coerceIn(1, 19))
        val west = (longitude - span).coerceIn(-180.0, 180.0)
        val east = (longitude + span).coerceIn(-180.0, 180.0)
        val south = (latitude - span / 2).coerceIn(-85.0, 85.0)
        val north = (latitude + span / 2).coerceIn(-85.0, 85.0)
        return "https://www.openstreetmap.org/export/embed.html" +
            "?bbox=$west,$south,$east,$north&layer=mapnik&marker=$latitude,$longitude"
    }
}

@Composable
private fun ViewerScreen(url: String, title: String, onClose: () -> Unit, onCreated: (WebView) -> Unit) {
    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false),
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.surface)
                .statusBarsPadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "CLOSE",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 11.sp,
                    modifier = Modifier.clickable(onClick = onClose).padding(8.dp),
                )
            }
            HardenedWebView(url, onCreated, Modifier.fillMaxSize())
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun HardenedWebView(url: String, onCreated: (WebView) -> Unit, modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = false
                settings.domStorageEnabled = false
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.setSupportMultipleWindows(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                settings.mediaPlaybackRequiresUserGesture = true
                settings.blockNetworkImage = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        RichSpecParser.safeHttpsUrl(request.url.toString()) == null
                }
                loadUrl(url)
                onCreated(this)
            }
        },
        onRelease = { view ->
            view.stopLoading()
            view.destroy()
        },
    )
}
