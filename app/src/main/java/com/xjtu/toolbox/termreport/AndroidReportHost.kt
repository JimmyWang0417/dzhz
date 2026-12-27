package com.xjtu.toolbox.termreport

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.view.HapticFeedbackConstants
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.xjtu.toolbox.BuildConfig
import com.xjtu.toolbox.card.shareImage
import io.github.dzhz.ui.hapticsAllowed
import com.xjtu.toolbox.util.recoverFromRendererGone

/** 手账页在安卓上的那几件事：WebView、背景音乐、截图存相册。页面本身在 `:feature:termreport`。 */
@Composable
internal fun rememberAndroidReportHost(): TermReportHost {
    val context = LocalContext.current
    return remember(context) { AndroidReportHost(context) }
}

private class AndroidReportHost(private val context: Context) : TermReportHost {
    override val env = AndroidTermReportEnv(context)
    override val debugTools: Boolean get() = BuildConfig.DEBUG
    override fun logoDataUri(): String? = TermReportExport.logoDataUri(context)

    @Composable
    override fun Music(songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit) =
        BackgroundMusic(songId, playing, onStateChange, onFailed)

    @SuppressLint("SetJavaScriptEnabled")
    @Composable
    override fun Web(content: ReportWebContent, events: ReportWebEvents, modifier: Modifier) {
        val now by rememberUpdatedState(events)
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    // 缺省 WRAP_CONTENT 时页面视口高度为 0，`height:100%` 的滚动容器塌掉，整页空白
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    // 年度总结是米白纸面：底色跟着换，加载前不闪一下深色
                    setBackgroundColor(if (content.paper) 0xFFF6F0E4.toInt() else 0xFF101426.toInt())
                    settings.javaScriptEnabled = true
                    // 锁定网页文字缩放为 100%，避免系统超大字体把单页排版撑爆
                    settings.textZoom = 100
                    val page = AndroidReportPage(context, this)
                    // 报告里的链接（去 GitHub 点星）交给浏览器，不在报告里跳走
                    webViewClient = object : WebViewClient() {
                        // 不接这一条，渲染进程被系统回收时整个 App 会跟着退出
                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail?): Boolean {
                            now.onPage(null)
                            return view.recoverFromRendererGone(now.onGone)
                        }

                        override fun onPageFinished(view: WebView, url: String?) = now.onLoaded(page)

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            // 只放 https 出去（去 GitHub 点星）；别的协议一律不跳
                            if (request.url.scheme == "https") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                            }
                            return true
                        }
                    }
                    // 揭晓、盖章那一下的触感：网页里 DzHaptic.tick()
                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun tick() {
                            post { if (hapticsAllowed(context)) performHapticFeedback(HapticFeedbackConstants.CONFIRM) }
                        }
                    }, "DzHaptic")
                    now.onPage(page)
                }
            },
            update = {
                if (it.tag != content.html) {
                    it.tag = content.html
                    it.loadDataWithBaseURL(null, content.prepared(), "text/html", "utf-8", null)
                }
            },
            onRelease = { runCatching { it.destroy() } },
            modifier = modifier,
        )
    }
}

private class AndroidReportPage(private val context: Context, private val web: WebView) : ReportWebPage {
    override fun eval(script: String, onResult: ((String?) -> Unit)?) = web.evaluateJavascript(script, onResult)

    override suspend fun shareCurrent(title: String) =
        shareImage(context, TermReportExport.captureCurrent(context, web).asImageBitmap(), "term-report.png", title)

    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportExport {
        val result = TermReportExport.exportAll(context, web, album, onProgress)
        return ReportExport(result.saved.size, result.failedPages) { title -> TermReportExport.shareAll(context, result.saved, title) }
    }
}
