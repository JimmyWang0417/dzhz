package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.campus.IosPublicHttp
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.termreport.MusicState
import com.xjtu.toolbox.termreport.ReportExport
import com.xjtu.toolbox.termreport.ReportWebContent
import com.xjtu.toolbox.termreport.ReportWebEvents
import com.xjtu.toolbox.termreport.ReportWebPage
import com.xjtu.toolbox.termreport.TermReportEnv
import com.xjtu.toolbox.termreport.TermReportHost
import io.github.dzhz.ui.rememberHaptics
import kotlin.coroutines.resume
import kotlinx.cinterop.cValuesOf
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryAmbient
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemDidPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.volume
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawLinearGradient
import platform.CoreGraphics.CGGradientCreateWithColorComponents
import platform.CoreGraphics.CGGradientRelease
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTimeMake
import platform.Foundation.NSFileManager
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.writeToFile
import platform.UIKit.NSFontAttributeName
import platform.UIKit.NSForegroundColorAttributeName
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIColor
import platform.UIKit.UIFont
import platform.UIKit.UIGraphicsBeginImageContextWithOptions
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetCurrentContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImage
import platform.UIKit.UIImagePNGRepresentation
import platform.UIKit.UIScrollViewContentInsetAdjustmentBehavior
import platform.UIKit.drawAtPoint
import platform.UIKit.sizeWithAttributes
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.WKWebsiteDataStore
import platform.darwin.NSObject
import com.xjtu.toolbox.ios.l10n.IosStrings

/** 手账页在 iOS 上的那几件事：网页、背景音乐、截图存相册。页面本身在 `:feature:termreport`。 */
internal class IosReportHost(override val env: TermReportEnv) : TermReportHost {
    /** 安装包里还没有单独的图标文件，二维码中间留空。 */
    override fun logoDataUri(): String? = null

    @Composable
    override fun Music(songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit) =
        IosReportMusic(songId, playing, onStateChange, onFailed)

    @Composable
    override fun Web(content: ReportWebContent, events: ReportWebEvents, modifier: Modifier) {
        val now by rememberUpdatedState(events)
        val haptics = rememberHaptics()
        val page = remember { IosReportPage(content.paper, events = { now }, haptic = haptics::success) }
        DisposableEffect(page) {
            now.onPage(page)
            onDispose { page.close() }
        }
        UIKitView(
            factory = { page.webView },
            modifier = modifier,
            update = { page.load(content) },
            properties = iosWebInterop,
        )
    }
}

private const val HAPTIC_BRIDGE = "dzHaptic"

/** 正在显示的手账。都在主线程上用。 */
private class IosReportPage(paper: Boolean, events: () -> ReportWebEvents, haptic: () -> Unit) : ReportWebPage {
    private var shown: String? = null

    // WebKit 对 delegate 是弱引用，这里留着
    private val navigation = ReportNavigation(
        loaded = { events().onLoaded(this) },
        gone = {
            events().onPage(null)
            events().onGone()
        },
    )

    val webView: WKWebView = WKWebView(
        frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
        configuration = WKWebViewConfiguration().apply {
            websiteDataStore = WKWebsiteDataStore.nonPersistentDataStore()
            userContentController.addUserScript(
                WKUserScript(
                    "window.DzHaptic={tick:function(){window.webkit.messageHandlers.$HAPTIC_BRIDGE.postMessage('');}};",
                    WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentStart,
                    true,
                ),
            )
            userContentController.addScriptMessageHandler(ReportHaptics(haptic), HAPTIC_BRIDGE)
        },
    ).apply {
        // 状态栏和底部的留白已经写进网页
        scrollView.contentInsetAdjustmentBehavior = UIScrollViewContentInsetAdjustmentBehavior.UIScrollViewContentInsetAdjustmentNever
        scrollView.bounces = false
        // 加载那一下不闪白
        opaque = false
        backgroundColor = if (paper) rgb(0xF6, 0xF0, 0xE4) else rgb(0x10, 0x14, 0x26)
        navigationDelegate = navigation
    }

    fun load(content: ReportWebContent) {
        if (shown == content.html) return
        shown = content.html
        webView.loadHTMLString(content.prepared(), baseURL = null)
    }

    fun close() {
        webView.stopLoading()
        webView.navigationDelegate = null
        webView.configuration.userContentController.removeAllScriptMessageHandlers()
    }

    /** 结果在网页里先转成 JSON 文字：系统给的数字、真假到 Kotlin 这边类型不一定。 */
    override fun eval(script: String, onResult: ((String?) -> Unit)?) {
        webView.evaluateJavaScript("JSON.stringify((0,eval)(${JsonPrimitive(script)}))") { value, _ ->
            onResult?.invoke(value as? String ?: "null")
        }
    }

    private suspend fun result(script: String): String = suspendCancellableCoroutine { waiting ->
        eval(script) { if (waiting.isActive) waiting.resume(it?.trim('"').orEmpty()) }
    }

    override suspend fun shareCurrent(title: String) {
        eval("window.__setShareMode && window.__setShareMode(true)")
        val png = try {
            delay(120)
            capture()
        } finally {
            eval("window.__setShareMode && window.__setShareMode(false)")
        }
        if (png == null || !shareIosBytes("term-report.png", png.toByteArray())) showFailure(IosStrings.current.commonShareFailedRetry)
    }

    /** 逐页定格再截；一屏装不下的长页按屏分几张。做法与安卓相同。 */
    override suspend fun exportAll(album: String, onProgress: (Int, Int) -> Unit): ReportExport {
        val total = result("window.__slideCount ? window.__slideCount() : 0").toIntOrNull() ?: 0
        if (total <= 0) return ReportExport(0, emptyList()) {}
        if (!canAddPhotos()) {
            showBriefMessage(IosStrings.current.commonAllowPhotosSettings)
            return ReportExport(0, emptyList()) {}
        }
        val folder = exportFolder()
        val saved = mutableListOf<String>()
        val failed = mutableListOf<Int>()
        // 相邻两张至少重叠品牌条那么高，交界处的字不会被盖掉
        val cover = BRAND_HEIGHT.toInt() + 8
        eval("window.__setShareMode && window.__setShareMode(true)")
        try {
            for (page in 0 until total) {
                val parts = result("window.__slideParts ? window.__slideParts($page,$cover) : 1").toIntOrNull()?.coerceIn(1, 8) ?: 1
                var complete = true
                for (part in 0 until parts) {
                    result("window.__showSlidePart($page,$part,$cover)")
                    // 滚过去、重排、定格后的那一帧画出来再截
                    delay(320)
                    val png = capture()
                    if (png == null || !addToPhotos(png)) {
                        complete = false
                        continue
                    }
                    val path = "$folder/${page + 1}-${part + 1}.png"
                    if (png.writeToFile(path, atomically = true)) saved += path else complete = false
                }
                if (!complete) failed += page + 1
                onProgress(page + 1, total)
            }
        } finally {
            eval("window.__endExport && window.__endExport(); window.__setShareMode && window.__setShareMode(false)")
        }
        return ReportExport(saved.size, failed) {
            presentIos(UIActivityViewController(activityItems = saved.map { NSURL.fileURLWithPath(it) }, applicationActivities = null))
        }
    }

    private suspend fun capture() = suspendCancellableCoroutine<UIImage?> { waiting ->
        webView.takeSnapshotWithConfiguration(null) { image, _ -> if (waiting.isActive) waiting.resume(image) }
    }?.let(::branded)?.let { UIImagePNGRepresentation(it) }
}

/** 每次导出用同一个目录，先清掉上一次的。 */
private fun exportFolder(): String {
    val path = NSTemporaryDirectory().trimEnd('/') + "/term_report"
    val files = NSFileManager.defaultManager
    files.removeItemAtPath(path, null)
    files.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
    return path
}

/** 截图底部品牌条的高度，单位是点。 */
private const val BRAND_HEIGHT = 64.0

/** 在截图底部压一条渐暗的品牌条，尺寸不变。 */
private fun branded(image: UIImage): UIImage? {
    val (width, height) = image.size.useContents { this.width to this.height }
    if (width < 1.0 || height < 1.0) return null
    UIGraphicsBeginImageContextWithOptions(image.size, true, image.scale)
    return try {
        image.drawAtPoint(CGPointMake(0.0, 0.0))
        val space = CGColorSpaceCreateDeviceRGB()
        val shade = CGGradientCreateWithColorComponents(
            space,
            components = cValuesOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.6),
            locations = cValuesOf(0.0, 1.0),
            count = 2uL,
        )
        CGContextDrawLinearGradient(
            UIGraphicsGetCurrentContext(), shade, CGPointMake(0.0, height - BRAND_HEIGHT), CGPointMake(0.0, height), 0u,
        )
        CGGradientRelease(shade)
        CGColorSpaceRelease(space)
        val text = NSString.create(string = IosStrings.current.commonAppWatermark)
        val style = mapOf<Any?, Any?>(
            NSFontAttributeName to UIFont.boldSystemFontOfSize(13.0),
            NSForegroundColorAttributeName to UIColor.colorWithWhite(1.0, alpha = 0.9),
        )
        val (textWidth, textHeight) = text.sizeWithAttributes(style).useContents { this.width to this.height }
        text.drawAtPoint(CGPointMake((width - textWidth) / 2, height - 26.0 - textHeight / 2), withAttributes = style)
        UIGraphicsGetImageFromCurrentImageContext()
    } finally {
        UIGraphicsEndImageContext()
    }
}

private fun rgb(red: Int, green: Int, blue: Int): UIColor =
    UIColor.colorWithRed(red / 255.0, green = green / 255.0, blue = blue / 255.0, alpha = 1.0)

private class ReportHaptics(private val tick: () -> Unit) : NSObject(), WKScriptMessageHandlerProtocol {
    override fun userContentController(
        userContentController: WKUserContentController,
        didReceiveScriptMessage: WKScriptMessage,
    ) = tick()
}

/** 手账自己不联网；里面的 https 链接（去 GitHub 点星）交给 Safari，别的一律不跳。 */
private class ReportNavigation(
    private val loaded: () -> Unit,
    private val gone: () -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val url = decidePolicyForNavigationAction.request.URL
        if (url?.scheme == "about") {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        if (url?.scheme == "https") url.absoluteString?.let(::openInSafari)
    }

    override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) = loaded()

    override fun webViewWebContentProcessDidTerminate(webView: WKWebView) = gone()
}

private const val MAX_VOLUME = 0.6f
private const val PREPARE_TIMEOUT_MS = 20_000L

/** 看手账时循环放的背景音乐。跟着静音开关走，退到后台就停。 */
@Composable
private fun IosReportMusic(songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit) {
    val report by rememberUpdatedState(onStateChange)
    val fail by rememberUpdatedState(onFailed)
    val player = remember { IosReportPlayer() }
    var ready by remember { mutableStateOf(false) }
    val stage by LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val foreground = stage.isAtLeast(Lifecycle.State.RESUMED)

    DisposableEffect(player) {
        onDispose {
            player.close()
            report(MusicState.OFF)
        }
    }
    LaunchedEffect(player, playing) {
        if (!playing || ready) return@LaunchedEffect
        report(MusicState.LOADING)
        if (withTimeoutOrNull(PREPARE_TIMEOUT_MS) { player.prepare(songId) } == true) {
            ready = true
        } else {
            report(MusicState.OFF)
            fail()
        }
    }
    LaunchedEffect(player, ready, playing, foreground) {
        if (!playing) report(MusicState.OFF)
        if (!ready) return@LaunchedEffect
        if (!playing || !foreground) {
            player.pause()
            return@LaunchedEffect
        }
        report(MusicState.PLAYING)
        player.play()
        for (step in 1..20) {
            delay(70)
            player.volume(MAX_VOLUME * step / 20)
        }
    }
}

private class IosReportPlayer {
    private val player = AVPlayer()
    private var observer: Any? = null

    /** 准备好返回 true；取不到地址、放不了返回 false。 */
    suspend fun prepare(songId: Long): Boolean {
        val url = NSURL.URLWithString(songUrl(songId) ?: return false) ?: return false
        val item = AVPlayerItem(uRL = url)
        forgetObserver()
        observer = NSNotificationCenter.defaultCenter.addObserverForName(
            AVPlayerItemDidPlayToEndTimeNotification,
            `object` = item,
            queue = NSOperationQueue.mainQueue,
        ) {
            player.seekToTime(CMTimeMake(0, 1))
            player.play()
        }
        player.replaceCurrentItemWithPlayerItem(item)
        while (item.status != AVPlayerItemStatusReadyToPlay) {
            if (item.status == AVPlayerItemStatusFailed) return false
            delay(100)
        }
        return true
    }

    /**
     * 网易云的外链会跳到带临时签名的地址，只能播放时现取。给的是 http，换成 https 一样能取。
     * 下架或变成会员歌曲时跳到别处，返回 null。
     */
    private suspend fun songUrl(songId: Long): String? = try {
        IosPublicHttp.redirectOf("https://music.163.com/song/media/outer/url?id=$songId.mp3")
            ?.takeIf { "music.126.net" in it && ".mp3" in it }
            ?.replaceFirst("http://", "https://")
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    fun play() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryAmbient, error = null)
        session.setActive(true, error = null)
        player.volume = 0f
        player.play()
    }

    fun volume(value: Float) {
        player.volume = value
    }

    fun pause() = player.pause()

    fun close() {
        forgetObserver()
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        AVAudioSession.sharedInstance()
            .setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
    }

    private fun forgetObserver() {
        observer?.let { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observer = null
    }
}
