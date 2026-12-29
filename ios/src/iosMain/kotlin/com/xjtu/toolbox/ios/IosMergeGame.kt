package com.xjtu.toolbox.ios

import io.github.dzhz.ui.page.AppPageScaffold
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.UIKitView
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.game.merge.MergeGameTopBar
import com.xjtu.toolbox.game.merge.clearMergeGameBestScore
import com.xjtu.toolbox.game.merge.rememberMergeGameFlow
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import kotlinx.cinterop.ObjCSignatureOverride
import platform.CoreGraphics.CGRectMake
import platform.Foundation.NSBundle
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSHTTPURLResponse
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorFileDoesNotExist
import platform.Foundation.NSURLRequest
import platform.UIKit.UIColor
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKURLSchemeHandlerProtocol
import platform.WebKit.WKURLSchemeTaskProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 与页面顶部渐变的起始色一致，标题栏和游戏连成一片。 */
private val TOP_LIGHT = Color(0xFFEAF1FF)
private val TOP_DARK = Color(0xFF0E141D)

private const val GAME_SCHEME = "xjtu-game"
private const val GAME_ENTRY = "$GAME_SCHEME://merge/index.html"
private const val GAME_BRIDGE = "xtbGame"

/**
 * 「合成西交大」：游戏是随包带的网页，在这里离线运行。
 * 记分、上榜的流程与安卓、桌面共用 [MergeGameSession]。
 */
@Composable
internal fun IosMergeGame(context: IosPageContext) {
    val dark = LocalIsDarkTheme.current
    val session = remember { MergeGameSession() }
    val game = remember { IosMergeGameView(session, dark) }
    val flow = rememberMergeGameFlow(session, context.back) { game.run("restartGame") }

    SideEffect { game.onCrash = context.back }
    // 菜单盖在上面时停住，不然球在菜单底下接着掉
    LaunchedEffect(flow.menuShown) { game.pause(flow.menuShown) }
    DisposableEffect(game) { onDispose { game.close() } }

    AppPageScaffold(
        topBar = { MergeGameTopBar(flow, if (dark) TOP_DARK else TOP_LIGHT) },
    ) { padding ->
        UIKitView(
            factory = { game.webView },
            modifier = Modifier.fillMaxSize().padding(padding),
            properties = iosWebInterop,
        )
        flow.Overlays()
    }
}

/** 游戏页的 WKWebView 与它的几个回调，全部在主线程。 */
private class IosMergeGameView(session: MergeGameSession, dark: Boolean) {
    var onCrash: () -> Unit = {}
    private var paused = false

    // WebKit 对 delegate 是弱引用，这里留着
    private val navigation = MergeGameNavigation(
        loaded = { pause(paused) },
        crashed = {
            showBriefMessage(IosStrings.current.gameStopped)
            onCrash()
        },
    )

    val webView: WKWebView = WKWebView(
        frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
        configuration = WKWebViewConfiguration().apply {
            // 最高分以 App 存的为准，网页自己的存储用完就丢
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
            setURLSchemeHandler(MergeGameFiles(), forURLScheme = GAME_SCHEME)
            userContentController.addUserScript(
                WKUserScript(bridgeScript(session.bestScore()), WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart, true),
            )
            userContentController.addScriptMessageHandler(MergeGameBridge(session), GAME_BRIDGE)
        },
    ).apply {
        scrollView.scrollEnabled = false
        scrollView.bounces = false
        // 加载那一下不白闪
        opaque = false
        backgroundColor = if (dark) {
            UIColor.colorWithRed(0x0E / 255.0, green = 0x14 / 255.0, blue = 0x1D / 255.0, alpha = 1.0)
        } else {
            UIColor.colorWithRed(0xEA / 255.0, green = 0xF1 / 255.0, blue = 1.0, alpha = 1.0)
        }
        navigationDelegate = navigation
        NSURL.URLWithString(if (dark) "$GAME_ENTRY?dark=1" else GAME_ENTRY)?.let { loadRequest(NSURLRequest.requestWithURL(it)) }
    }

    fun pause(value: Boolean) {
        paused = value
        run(if (value) "pauseGame" else "resumeGame")
    }

    fun run(function: String) {
        webView.evaluateJavaScript("window.$function && window.$function();", completionHandler = null)
    }

    fun close() {
        webView.stopLoading()
        webView.navigationDelegate = null
        webView.configuration.userContentController.removeAllScriptMessageHandlers()
    }
}

/** 页面里的 `window.AndroidGameBridge`：最高分要同步返回，初值直接写进脚本，其余发给 App。 */
private fun bridgeScript(best: Int): String = """(function(){var best=$best;
function post(name,body){window.webkit.messageHandlers.$GAME_BRIDGE.postMessage(name+'\n'+body);}
window.AndroidGameBridge={
playSound:function(name,rate){post('sound',name+'\n'+(rate||1));},
submitScore:function(score){if(score>best)best=score;post('score',score);},
clearBestScore:function(){post('clear','');best=0;},
restoreBestScore:function(score){post('score',score);best=Math.max(best,score);return best;},
finishRun:function(score){post('finish',score);},
progress:function(score,over){post('progress',score+','+over);},
bestScore:function(){return best;}
};})();"""

private class MergeGameBridge(private val session: MergeGameSession) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) {
        val message = didReceiveScriptMessage.body as? String ?: return
        val body = message.substringAfter('\n', "")
        when (message.substringBefore('\n')) {
            "sound" -> session.playSound(body.substringBefore('\n'), body.substringAfter('\n', "1").toFloatOrNull() ?: 1f)
            "score" -> body.toIntOrNull()?.let(session::submitScore)
            "clear" -> clearMergeGameBestScore()
            "finish" -> body.toIntOrNull()?.let(session::finishRun)
            "progress" -> session.progress(body.substringBefore(',').toIntOrNull() ?: 0, body.substringAfter(',') == "true")
        }
    }
}

/** 只许加载游戏自己的文件，页面不联网。 */
private class MergeGameNavigation(
    private val loaded: () -> Unit,
    private val crashed: () -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) = decisionHandler(
        if (decidePolicyForNavigationAction.request.URL?.scheme == GAME_SCHEME) {
            WKNavigationActionPolicy.WKNavigationActionPolicyAllow
        } else {
            WKNavigationActionPolicy.WKNavigationActionPolicyCancel
        },
    )

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) = loaded()

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) = crashed()
}

/** 从安装包的 `games/merge/` 读文件（目录由 iosApp/project.yml 带进去）。 */
private class MergeGameFiles : NSObject(), WKURLSchemeHandlerProtocol {
    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, startURLSchemeTask: WKURLSchemeTaskProtocol) {
        val url = startURLSchemeTask.request.URL
        val name = url?.path?.removePrefix("/").orEmpty()
        val type = when (name.substringAfterLast('.')) {
            "html" -> "text/html; charset=utf-8"
            "js" -> "text/javascript; charset=utf-8"
            "webp" -> "image/webp"
            else -> null
        }
        val data = if (type == null || ".." in name) null else {
            NSFileManager.defaultManager.contentsAtPath("${NSBundle.mainBundle.resourcePath}/games/merge/$name")
        }
        if (url == null || data == null) {
            startURLSchemeTask.didFailWithError(NSError(NSURLErrorDomain, NSURLErrorFileDoesNotExist, null))
            return
        }
        val headers = mapOf<Any?, Any?>("Content-Type" to type, "Content-Length" to data.length.toString())
        startURLSchemeTask.didReceiveResponse(NSHTTPURLResponse(url, 200L, "HTTP/1.1", headers))
        startURLSchemeTask.didReceiveData(data)
        startURLSchemeTask.didFinish()
    }

    /** 文件都是当场读完的，没有要中途停的。 */
    @ObjCSignatureOverride
    override fun webView(webView: WKWebView, stopURLSchemeTask: WKURLSchemeTaskProtocol) = Unit
}
