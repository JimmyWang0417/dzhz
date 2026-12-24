package com.xjtu.toolbox.game.merge

import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.xjtu.toolbox.util.recoverFromRendererGone
import com.xjtu.toolbox.util.releaseSafely
import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.game.MergeDisplay
import com.xjtu.toolbox.game.MobileMergeGame
import com.xjtu.toolbox.game.onMergeRendererLost
import java.io.InputStream

// 游戏本体资源的根目录，只有这个前缀下的文件允许被 WebView 加载。
private const val ASSET_ROOT = "games/merge/"
private const val ENTRY_URL = "file:///android_asset/${ASSET_ROOT}index.html"

private const val PAUSE_JS = "window.pauseGame && window.pauseGame();"
private const val RESUME_JS = "window.resumeGame && window.resumeGame();"
private const val RESTART_JS = "window.restartGame && window.restartGame();"

/**
 * 「合成西交大」小游戏的 WebView 壳。
 *
 * 游戏本体（HTML/JS/Matter.js）在 assets/games/merge/ 下，纯本地资源，全程不联网——
 * WebView 里唯一允许通过的请求就是 file:///android_asset/games/merge/ 前缀下的文件，
 * 其余一律在 shouldInterceptRequest 里拦掉。记分与上榜流程见 [MergeGameSession] / [MergeGameFlow]（桌面共用）。
 */
@Composable
fun MergeGameScreen(onBack: () -> Unit) = MobileMergeGame(onBack) { session, state, modifier ->
    AndroidMergeSurface(session, state, modifier, onBack)
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun AndroidMergeSurface(session: MergeGameSession, state: MergeDisplay, modifier: Modifier, onBack: () -> Unit) {
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(state.restart) {
        if (state.restart != 0) webViewRef.value?.evaluateJavascript(RESTART_JS, null)
    }
    LaunchedEffect(state.paused, state.restart) {
        webViewRef.value?.evaluateJavascript(if (state.paused) PAUSE_JS else RESUME_JS, null)
    }
    AndroidView(
        factory = { ctx ->
            WebView(ctx).apply {
                setBackgroundColor(state.background.toArgb())
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true // 本地最高分存在 localStorage 里
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                settings.setSupportZoom(false)
                settings.builtInZoomControls = false

                addJavascriptInterface(MergeGameBridge(session), "AndroidGameBridge")

                webViewClient = object : WebViewClient() {
                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?
                    ): WebResourceResponse? {
                        val url = request?.url?.toString().orEmpty()
                        if (!url.startsWith("file:///android_asset/$ASSET_ROOT")) {
                            // 非游戏目录下的一切请求（理论上不会有，因为页面没有外链）一律拦掉。
                            return blockedResponse()
                        }
                        return null // 交给 WebView 默认的 android_asset 加载逻辑
                    }

                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean =
                        view.recoverFromRendererGone {
                            webViewRef.value = null
                            onMergeRendererLost(onBack)
                        }
                }

                webViewRef.value = this
                loadUrl(if (state.dark) "$ENTRY_URL?dark=1" else ENTRY_URL)
            }
        },
        onRelease = { view ->
            if (webViewRef.value === view) webViewRef.value = null
            view.releaseSafely(listOf("AndroidGameBridge"))
        },
        modifier = modifier,
    )
}

/** 一个空的 404 响应，用来挡掉不在白名单里的请求。 */
private fun blockedResponse(): WebResourceResponse =
    WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), EmptyInputStream)

private object EmptyInputStream : InputStream() {
    override fun read(): Int = -1
}

/** `window.AndroidGameBridge`：方法跑在 WebView 的 JavaBridge 线程上，全部转给共享的 [MergeGameSession]。 */
private class MergeGameBridge(private val session: MergeGameSession) {
    @JavascriptInterface
    fun progress(score: Int, over: Boolean) = session.progress(score, over)

    @JavascriptInterface
    fun submitScore(score: Int) = session.submitScore(score)

    @JavascriptInterface
    fun bestScore(): Int = session.bestScore()

    @JavascriptInterface
    fun clearBestScore() = clearMergeGameBestScore()

    @JavascriptInterface
    fun restoreBestScore(score: Int): Int {
        session.submitScore(score)
        return session.bestScore()
    }

    @JavascriptInterface
    fun finishRun(score: Int) = session.finishRun(score)

    @JavascriptInterface
    fun playSound(name: String, rate: Float) = session.playSound(name, rate)
}
