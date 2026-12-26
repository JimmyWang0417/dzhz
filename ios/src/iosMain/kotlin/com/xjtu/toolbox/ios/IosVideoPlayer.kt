@file:OptIn(ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.xjtu.toolbox.lms.lmsVideoRequestHeaders
import com.xjtu.toolbox.media.MobileVideoBackend
import com.xjtu.toolbox.media.MobileVideoPlayer
import com.xjtu.toolbox.media.VideoLane
import com.xjtu.toolbox.media.VideoLaneEvent
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.media.VideoPlayerHost
import kotlinx.cinterop.CValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation
import platform.AVFAudio.setActive
import platform.AVFoundation.AVFoundationErrorDomain
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVPlayer
import platform.AVFoundation.AVPlayerItem
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeErrorKey
import platform.AVFoundation.AVPlayerItemFailedToPlayToEndTimeNotification
import platform.AVFoundation.AVPlayerItemStatusFailed
import platform.AVFoundation.AVPlayerItemStatusReadyToPlay
import platform.AVFoundation.AVPlayerLayer
import platform.AVFoundation.AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.currentTime
import platform.AVFoundation.duration
import platform.AVFoundation.muted
import platform.AVFoundation.pause
import platform.AVFoundation.play
import platform.AVFoundation.rate
import platform.AVFoundation.replaceCurrentItemWithPlayerItem
import platform.AVFoundation.seekToTime
import platform.AVFoundation.timeControlStatus
import platform.AVFoundation.volume
import platform.CoreGraphics.CGRectMake
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeGetSeconds
import platform.CoreMedia.CMTimeMake
import platform.Foundation.NSError
import platform.Foundation.NSNotification
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.Foundation.NSURL
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSUnderlyingErrorKey
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIDevice
import platform.UIKit.UIInterfaceOrientationMaskAll
import platform.UIKit.UIInterfaceOrientationMaskLandscape
import platform.UIKit.UIInterfaceOrientationMaskPortrait
import platform.UIKit.UIUserInterfaceIdiomPad
import platform.UIKit.UIView
import platform.UIKit.UIWindowSceneGeometryPreferencesIOS
import platform.UIKit.setNeedsUpdateOfSupportedInterfaceOrientations

/** 本机回放的地址前缀，后面跟文件路径。与网址分开，免得网页给的地址能指到本机文件。 */
internal const val IOS_LOCAL_VIDEO = "ios-replay:"

/** 思源学堂的回放、直播和下载好的回放。[allowLocal] 决定哪些本机文件可以播。 */
@Stable
internal class IosVideoPlayer(
    private val ownsAccount: () -> Boolean,
    private val allowLocal: (String) -> Boolean = { false },
) : VideoPlayerHost {
    @Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        val backend = remember(request) { IosVideoBackend(request.isLive, ownsAccount, allowLocal) }
        // 盖住底栏和安全区，整屏黑底
        Dialog(
            onDismissRequest = onClose,
            properties = DialogProperties(
                dismissOnBackPress = true,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                usePlatformInsets = false,
                useSoftwareKeyboardInset = false,
                scrimColor = Color.Black,
            ),
        ) {
            MobileVideoPlayer(request, backend, onClose)
        }
    }
}

private class IosVideoBackend(
    private val live: Boolean,
    private val ownsAccount: () -> Boolean,
    private val allowLocal: (String) -> Boolean,
) : MobileVideoBackend {
    override fun create(headers: Map<String, String>): VideoLane = IosVideoLane(headers, live, ownsAccount, allowLocal)

    @Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (landscape: Boolean) -> Unit) {
        val size = LocalWindowInfo.current.containerSize
        LaunchedEffect(wantsLandscape) { IosOrientation.request(wantsLandscape) }
        DisposableEffect(Unit) { onDispose { IosOrientation.restore() } }
        content(size.width > size.height)
    }
}

/**
 * 屏幕方向。App 平时在 iPhone 上只有竖屏，看视频时才放开横屏。
 * AppDelegate 的 `application(_:supportedInterfaceOrientationsFor:)` 返回 [supported]；
 * 没接上的话系统会拒绝旋转，视频照样竖着播。
 */
object IosOrientation {
    private val pad: Boolean get() = UIDevice.currentDevice.userInterfaceIdiom == UIUserInterfaceIdiomPad
    private val usual: ULong get() = if (pad) UIInterfaceOrientationMaskAll else UIInterfaceOrientationMaskPortrait
    private var forced: ULong? = null

    val supported: ULong get() = forced ?: usual

    internal fun request(landscape: Boolean) = update(if (landscape) UIInterfaceOrientationMaskLandscape else UIInterfaceOrientationMaskPortrait)

    internal fun restore() {
        if (forced == null) return
        update(usual)
        forced = null
    }

    private fun update(mask: ULong) {
        forced = mask
        iosTopViewController()?.setNeedsUpdateOfSupportedInterfaceOrientations()
        iosKeyWindow?.windowScene?.requestGeometryUpdateWithPreferences(
            UIWindowSceneGeometryPreferencesIOS(interfaceOrientations = mask),
            errorHandler = null,
        )
    }
}

/** 静音键不该把课堂回放也静掉，所以用播放类的音频会话；全部播完再还给别的 App。 */
private object IosVideoAudio {
    private var lanes = 0

    fun acquire() {
        lanes++
    }

    fun activate() {
        val session = AVAudioSession.sharedInstance()
        session.setCategory(AVAudioSessionCategoryPlayback, mode = AVAudioSessionModeMoviePlayback, options = 0uL, error = null)
        session.setActive(true, error = null)
    }

    fun release() {
        if (--lanes > 0) return
        lanes = 0
        AVAudioSession.sharedInstance()
            .setActive(false, withOptions = AVAudioSessionSetActiveOptionNotifyOthersOnDeactivation, error = null)
    }
}

private const val POLL_MS = 200L

/** 一路画面。都在主线程上用。 */
private class IosVideoLane(
    private val headers: Map<String, String>,
    private val live: Boolean,
    private val ownsAccount: () -> Boolean,
    private val allowLocal: (String) -> Boolean,
) : VideoLane {
    private val player = AVPlayer()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val observers = mutableListOf<Any>()
    private var listener: ((VideoLaneEvent) -> Unit)? = null
    private var item: AVPlayerItem? = null
    private var reported: VideoLaneEvent? = null
    private var playing = false
    private var speed = 1f

    /** 没准备好或播放失败时播放器报的位置不准，用它：要从哪里开始，播起来之后跟着走。 */
    private var startAt = 0L

    /** 播到一半断了。这时系统仍可能说「准备好了」，要等重新 [prepare] 才算恢复。 */
    private var broken = false

    init {
        IosVideoAudio.acquire()
    }

    private val ready: Boolean get() = item?.status == AVPlayerItemStatusReadyToPlay

    override val positionMs: Long
        get() = if (ready) player.currentTime().milliseconds() else startAt

    override val durationMs: Long
        get() = item?.takeIf { ready && !live }?.duration?.milliseconds() ?: 0L

    override fun observe(listener: (VideoLaneEvent) -> Unit) {
        this.listener = listener
        // 来电、别的 App 抢走声音，或者拔了耳机：暂停
        listen(AVAudioSessionInterruptionNotification) { note ->
            if (note.number(AVAudioSessionInterruptionTypeKey) == AVAudioSessionInterruptionTypeBegan) loseFocus()
        }
        listen(AVAudioSessionRouteChangeNotification) { note ->
            if (note.number(AVAudioSessionRouteChangeReasonKey) == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) loseFocus()
        }
        // 播放中途断网时，系统可能只发这条通知，状态并不变成失败
        listen(AVPlayerItemFailedToPlayToEndTimeNotification) { note ->
            val current = item
            if (current != null && !broken && note?.`object` == current) {
                broken = true
                val failure = videoFailure(note?.userInfo?.get(AVPlayerItemFailedToPlayToEndTimeErrorKey) as? NSError)
                reported = failure
                listener?.invoke(failure)
            }
        }
        scope.launch {
            while (true) {
                report()
                delay(POLL_MS)
            }
        }
    }

    private fun listen(name: String?, block: (NSNotification?) -> Unit) {
        observers += NSNotificationCenter.defaultCenter.addObserverForName(name, `object` = null, queue = NSOperationQueue.mainQueue, usingBlock = block)
    }

    /** 系统放进字典的数字到 Kotlin 这边可能是好几种类型，按文本读最省事。 */
    private fun NSNotification?.number(key: String?): ULong? = this?.userInfo?.get(key)?.toString()?.toULongOrNull()

    private fun loseFocus() {
        if (playing) listener?.invoke(VideoLaneEvent.FOCUS_LOSS)
    }

    /** 状态没变就不重复报。 */
    private fun report() {
        val current = item?.takeUnless { broken } ?: return
        if (ready && !live) player.currentTime().milliseconds().let { if (it > 0) startAt = it }
        val event = when (current.status) {
            AVPlayerItemStatusFailed -> videoFailure(current.error)
            AVPlayerItemStatusReadyToPlay ->
                if (player.timeControlStatus == AVPlayerTimeControlStatusWaitingToPlayAtSpecifiedRate) VideoLaneEvent.BUFFERING
                else VideoLaneEvent.READY
            else -> VideoLaneEvent.BUFFERING
        }
        if (event == reported) return
        reported = event
        listener?.invoke(event)
    }

    override fun prepare(url: String, mimeType: String?, positionMs: Long?) {
        startAt = positionMs?.coerceAtLeast(0) ?: 0L
        reported = null
        broken = false
        val asset = if (ownsAccount()) assetOf(url) else null
        if (asset == null) {
            item = null
            player.replaceCurrentItemWithPlayerItem(null)
            listener?.invoke(VideoLaneEvent.UNAVAILABLE)
            return
        }
        val next = AVPlayerItem(asset = asset)
        item = next
        player.replaceCurrentItemWithPlayerItem(next)
        if (!live && startAt > 0) seek(startAt)
        if (playing) resume()
    }

    private fun assetOf(url: String): AVURLAsset? {
        if (url.startsWith(IOS_LOCAL_VIDEO)) {
            val path = url.removePrefix(IOS_LOCAL_VIDEO)
            return if (!live && allowLocal(path)) AVURLAsset(uRL = NSURL.fileURLWithPath(path), options = null) else null
        }
        if (!url.startsWith("https://", ignoreCase = true) || url.any { it.isISOControl() || it == '\\' }) return null
        val target = NSURL.URLWithString(url)?.takeIf { !it.host.isNullOrBlank() && it.user == null && it.password == null } ?: return null
        // 学堂的来源头只给校内地址，外站不带
        val allowed = lmsVideoRequestHeaders(url)
        val sent = headers.filter { (name, value) -> allowed[name] == value }
        return AVURLAsset(uRL = target, options = if (sent.isEmpty()) null else mapOf<Any?, Any?>("AVURLAssetHTTPHeaderFieldsKey" to sent))
    }

    override fun applyOutput(video: Boolean, audio: Boolean, volume: Float, focus: Boolean, play: Boolean) {
        player.muted = !audio
        player.volume = volume
        if (focus && play) IosVideoAudio.activate()
        if (play == playing) return
        playing = play
        if (!play) {
            player.pause()
            return
        }
        // 放完之后再点播放，从头开始
        if (!live && durationMs > 0 && positionMs >= durationMs - 500) seek(0L)
        resume()
    }

    private fun resume() {
        if (live || speed == 1f) player.play() else player.rate = speed
    }

    override fun speed(value: Float) {
        speed = value
        if (playing && !live) player.rate = value
    }

    override fun seekTo(positionMs: Long) {
        if (live) return
        val target = positionMs.coerceAtLeast(0)
        startAt = target
        seek(target)
    }

    /** 默认的误差有好几秒，双画面会对不齐，这里压到 0.1 秒。 */
    private fun seek(positionMs: Long) {
        val tolerance = CMTimeMake(100, 1000)
        player.seekToTime(CMTimeMake(positionMs, 1000), toleranceBefore = tolerance, toleranceAfter = tolerance)
    }

    override fun release() {
        scope.cancel()
        listener = null
        observers.forEach { NSNotificationCenter.defaultCenter.removeObserver(it) }
        observers.clear()
        playing = false
        player.pause()
        player.replaceCurrentItemWithPlayerItem(null)
        item = null
        IosVideoAudio.release()
    }

    @Composable
    override fun Surface(modifier: Modifier) {
        UIKitView(
            factory = { IosVideoView(player) },
            modifier = modifier,
            onRelease = { it.detach() },
            // 触摸都交给 Compose：点画面显示、隐藏控件
            properties = UIKitInteropProperties(interactionMode = null, isNativeAccessibilityEnabled = false),
        )
    }
}

private class IosVideoView(player: AVPlayer) : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    private val picture = AVPlayerLayer()

    init {
        picture.player = player
        picture.videoGravity = AVLayerVideoGravityResizeAspect
        backgroundColor = UIColor.blackColor
        layer.addSublayer(picture)
    }

    /** 图层不会自己跟着视图变大小；关掉隐式动画，转屏时画面不会慢半拍。 */
    override fun layoutSubviews() {
        super.layoutSubviews()
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        picture.frame = bounds
        CATransaction.commit()
    }

    fun detach() {
        picture.player = null
    }
}

/** 直播没有总时长，系统给的是「不定」，换算出来不是数，按 0 处理。 */
private fun CValue<CMTime>.milliseconds(): Long {
    val seconds = CMTimeGetSeconds(this)
    return if (seconds.isNaN() || seconds.isInfinite()) 0L else (seconds * 1000).toLong().coerceAtLeast(0L)
}

/** 系统的错误码归到公共层那几类；外层常是笼统的「未知错误」，真正原因在里面一层。 */
private fun videoFailure(error: NSError?): VideoLaneEvent {
    if (error == null) return VideoLaneEvent.FAILED
    val known = when (error.domain) {
        NSURLErrorDomain -> when (error.code) {
            // 超时、找不到主机、连不上、连接断开、没有网络
            -1001L, -1003L, -1004L, -1005L, -1006L, -1009L -> VideoLaneEvent.NETWORK
            // 响应不对、文件不存在、没有权限
            -1008L, -1011L, -1100L, -1102L -> VideoLaneEvent.UNAVAILABLE
            else -> null
        }
        "CoreMediaErrorDomain" -> when (error.code) {
            // HTTP 403 / 404
            -12660L, -12938L, -12937L -> VideoLaneEvent.UNAVAILABLE
            else -> null
        }
        AVFoundationErrorDomain -> when (error.code) {
            // 格式不认识、文件损坏
            -11828L, -11829L -> VideoLaneEvent.FORMAT
            // 解码失败、没有解码器
            -11821L, -11833L -> VideoLaneEvent.DECODER
            // 服务器配置不对、没有权限
            -11850L, -11835L -> VideoLaneEvent.UNAVAILABLE
            else -> null
        }
        else -> null
    }
    if (known != null) return known
    val inner = error.userInfo[NSUnderlyingErrorKey] as? NSError ?: return VideoLaneEvent.FAILED
    return videoFailure(inner)
}
