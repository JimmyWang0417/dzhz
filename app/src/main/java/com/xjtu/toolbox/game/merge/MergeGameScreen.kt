package com.xjtu.toolbox.game.merge

import io.github.dzhz.ui.page.AppPageScaffold
import android.annotation.SuppressLint
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.util.recoverFromRendererGone
import com.xjtu.toolbox.util.releaseSafely
import java.io.InputStream
import com.xjtu.toolbox.app.l10n.AppStrings

/** 页面顶部渐变的起始色，与 index.html 的 --bg-top 一致。 */
private const val MERGE_BG_TOP_LIGHT = 0xFFEAF1FFL
private const val MERGE_BG_TOP_DARK = 0xFF0E141DL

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
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun MergeGameScreen(onBack: () -> Unit) {
    val lifecycleOwner = LocalLifecycleOwner.current
    val webViewRef = remember { mutableStateOf<WebView?>(null) }
    val session = remember { MergeGameSession() }
    fun runJs(code: String) = webViewRef.value?.evaluateJavascript(code, null)
    val flow = rememberMergeGameFlow(session, onBack) { runJs(RESTART_JS) }

    // 页面不可见、或菜单盖在上面时暂停 JS 侧的物理循环，避免空跑耗电 / 球在菜单下面接着掉。
    LaunchedEffect(flow.menuShown) { runJs(if (flow.menuShown) PAUSE_JS else RESUME_JS) }
    val menuShown by rememberUpdatedState(flow.menuShown)
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_PAUSE -> runJs(PAUSE_JS)
                Lifecycle.Event.ON_RESUME -> if (!menuShown) runJs(RESUME_JS)
                else -> {}
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val dark = io.github.dzhz.ui.theme.LocalIsDarkTheme.current
    AppPageScaffold(
        topBar = {
            // 游戏画面是 WebView，录不进 COUI 的页面采样层：顶栏照原版钉死小标题的版式，
            // 按钮材质采的是这层不透明顶栏底色（没有页面采样源时也不会崩，见 GlassToolbarActionButton）。
            MergeGameTopBar(flow, androidx.compose.ui.graphics.Color(if (dark) MERGE_BG_TOP_DARK else MERGE_BG_TOP_LIGHT))
        }
    ) { padding ->
        // 深浅色经 URL 参数交给页面：WebView 的 prefers-color-scheme 不一定跟 App 主题走。
        // 底色和页面顶部渐变一致，加载那一下不白闪。
        AndroidView(
            factory = { ctx ->
                WebView(ctx).apply {
                    setBackgroundColor((if (dark) MERGE_BG_TOP_DARK else MERGE_BG_TOP_LIGHT).toInt())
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
                                com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.gameMergeCrashed)
                                onBack()
                            }
                    }

                    webViewRef.value = this
                    loadUrl(if (dark) "$ENTRY_URL?dark=1" else ENTRY_URL)
                }
            },
            onRelease = { view ->
                if (webViewRef.value === view) webViewRef.value = null
                view.releaseSafely(listOf("AndroidGameBridge"))
            },
            // 以前没套 padding，画面从屏幕顶端画起，上面一截压在顶栏底下
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        )
        flow.Overlays()
    }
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
