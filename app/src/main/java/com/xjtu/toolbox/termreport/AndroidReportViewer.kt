package com.xjtu.toolbox.termreport

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import com.xjtu.toolbox.ui.hapticsAllowed
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.xjtu.toolbox.card.shareImage
import com.xjtu.toolbox.nav.AppRoute

@Composable
internal fun AndroidReportViewer(
    report: TermReportViewing,
    busy: Boolean,
    onRefresh: () -> Unit,
    onLoad: (AppRoute) -> Unit,
) {
    val context = LocalContext.current
    val platform = remember(context) { AndroidReportSurface(context) }
    SharedReportViewer(report, busy, onRefresh, onLoad, platform) { songId, playing, onStateChange, onFailed ->
        BackgroundMusic(songId, playing, onStateChange, onFailed)
    }
}

private class AndroidReportSurface(private val context: Context) : ReportViewerSurface {
    private var handle by mutableStateOf<WebView?>(null)
    private var sequence = 0
    override val isAttached get() = handle != null
    override var modern by mutableStateOf<Boolean?>(null)
        private set

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    override fun Mount(html: String, annual: Boolean, modifier: Modifier, onLoad: () -> Unit) {
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    setBackgroundColor(if (annual) 0xFFF6F0E4.toInt() else 0xFF101426.toInt())
                    settings.javaScriptEnabled = true
                    settings.textZoom = 100
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView, url: String?) {
                            val generation = sequence
                            view.evaluateJavascript(
                                "typeof window.__setPrivate==='function'&&typeof window.__slideParts==='function'",
                            ) {
                                if (handle === view && generation == sequence) modern = it == "true"
                            }
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (request.url.scheme == "https") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            }
                            return true
                        }
                    }
                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun tick() {
                            post { if (hapticsAllowed(context)) performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
                        }
                    }, "DzHaptic")
                    handle = this
                }
            },
            update = { view ->
                if (view.tag != html) {
                    view.tag = html
                    sequence++
                    modern = null
                    view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
                    onLoad()
                }
            },
            onRelease = { view ->
                if (handle === view) {
                    handle = null
                    modern = null
                    sequence++
                }
                view.destroy()
            },
            modifier = modifier,
        )
    }

    override fun openContents() {
        handle?.evaluateJavascript("window.__openToc && window.__openToc()", null)
    }

    override fun setPrivate(value: Boolean, result: (Boolean) -> Unit) {
        val view = handle ?: return
        val generation = sequence
        view.evaluateJavascript(
            "(window.__setPrivate&&(window.__setPrivate($value),document.body.classList.contains('private')===$value))===true",
        ) {
            if (handle === view && generation == sequence) result(it == "true")
        }
    }

    override suspend fun shareCurrent(title: String) {
        val view = handle ?: return
        val image = TermReportExport.captureCurrent(context, view)
        shareImage(context, image.asImageBitmap(), "term-report.png", title)
    }

    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportImageExport {
        val view = handle ?: return ReportImageExport(0, emptyList()) {}
        val exported = TermReportExport.exportAll(context, view, album, onProgress)
        return ReportImageExport(exported.saved.size, exported.failedPages) { title ->
            TermReportExport.shareAll(context, exported.saved, title)
        }
    }
}
