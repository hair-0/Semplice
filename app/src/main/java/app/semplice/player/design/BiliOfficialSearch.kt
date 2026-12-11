package app.semplice.player.design

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import app.semplice.player.R
import app.semplice.player.plugins.biliOfficialNavigation
import app.semplice.player.plugins.biliSharedLink
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun BiliOfficialSearch(start: String, close: () -> Unit, select: (String) -> Unit, external: () -> Unit) {
    BackHandler(onBack = close)
    TopLine(stringResource(R.string.bili_official_search), close) {
        TextButton(external) { ScriptText(stringResource(R.string.bili_open_original)) }
    }
    val selected by rememberUpdatedState(select)
    AndroidView(modifier = Modifier.fillMaxSize(), factory = { context ->
        WebView(context).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            webViewClient = object : WebViewClient() {
                private var finished = false
                private fun selectVideo(url: String): Boolean {
                    val link = biliSharedLink(url)?.takeIf { it.host != "b23.tv" } ?: return false
                    if (!finished) {
                        finished = true
                        selected(link.toString())
                    }
                    return true
                }

                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    if (!request.isForMainFrame) return false
                    val address = request.url
                    if (address.scheme == "bilibili" && address.host == "video") {
                        val id = address.getQueryParameter("bvid") ?: address.pathSegments.singleOrNull()
                        if (id != null && id.matches(Regex("BV[A-Za-z0-9]{10}"))) {
                            val part = address.getQueryParameter("p")?.toIntOrNull()?.takeIf { it > 0 }
                            selectVideo(app.semplice.player.plugins.bilibiliPage(id, part).toString())
                        }
                        return true
                    }
                    val url = address.toString().toHttpUrlOrNull() ?: return true
                    return !biliOfficialNavigation(url) || selectVideo(url.toString())
                }

                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    val address = url.toHttpUrlOrNull()
                    if (address == null || !biliOfficialNavigation(address) || selectVideo(url)) view.stopLoading()
                }

                // The site's single-page navigation can update browser history without loading a document.
                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    if (url != null) selectVideo(url)
                }
            }
            if (start.toHttpUrlOrNull()?.let(::biliOfficialNavigation) == true) loadUrl(start)
        }
    }, onRelease = { view ->
        view.stopLoading()
        view.webViewClient = WebViewClient()
        view.destroy()
    })
}
