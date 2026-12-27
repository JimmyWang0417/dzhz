package com.xjtu.toolbox.media

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.xjtu.toolbox.agent.PidaiHideOrb

/** 视频播放在 Android 侧的填法 —— `:feature:lms` 的 [VideoPlayerHost] 实现。页面在 [MobileVideoPlayer]，这里只有播放器内核和全屏。 */
object AndroidVideoPlayerHost : VideoPlayerHost {

    @Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        // 全屏播放：不放小岱悬浮球（球画在导航最外层，路由还是思源，不按路由藏不掉）
        PidaiHideOrb()
        MobileVideoPlayer(request, AndroidVideoBackend(LocalContext.current.applicationContext), onClose)
    }
}

/** 按 [app] 比较相等：每次重组新建的都算同一个，播放器不会跟着重来。 */
private data class AndroidVideoBackend(private val app: Context) : MobileVideoBackend {
    override fun create(headers: Map<String, String>): VideoLane = AndroidVideoLane(app, headers)

    @Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (landscape: Boolean) -> Unit) {
        val activity = LocalContext.current as? Activity
        val previous = remember { activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
        LaunchedEffect(activity, wantsLandscape) {
            activity?.requestedOrientation =
                if (wantsLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
        DisposableEffect(Unit) { onDispose { activity?.requestedOrientation = previous } }

        // 系统栏收起时从边缘一滑临时出来（同系统相册 / 视频播放器）。退出播放器时恢复
        val view = LocalView.current
        val window = activity?.window
        val bars = remember(window, view) { window?.let { WindowCompat.getInsetsController(it, view) } }
        LaunchedEffect(bars, showControls) {
            if (bars == null) return@LaunchedEffect
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showControls) bars.show(WindowInsetsCompat.Type.systemBars()) else bars.hide(WindowInsetsCompat.Type.systemBars())
        }
        DisposableEffect(bars) { onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) } }

        content(LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }
}

/** 一路画面。都在主线程上用。 */
@OptIn(UnstableApi::class)
private class AndroidVideoLane(context: Context, headers: Map<String, String>) : VideoLane {
    // 音频属性两路都设（媒体用途，系统音量键、勿扰规则按视频算），但音频焦点只交给 applyOutput 指定的那一路：两路都去抢会互相打断
    private val player: ExoPlayer = ExoPlayer.Builder(context).apply {
        if (headers.isNotEmpty()) setMediaSourceFactory(DefaultMediaSourceFactory(DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)))
    }.build().apply { setAudioAttributes(PLAYBACK_AUDIO, false) }

    override val positionMs: Long get() = player.currentPosition
    override val durationMs: Long get() = player.duration
    override val bufferedMs: Long get() = player.bufferedPosition

    override fun observe(listener: (VideoLaneEvent) -> Unit) {
        player.addListener(object : Player.Listener {
            // 来电、别的 App 开始放音乐、拔耳机：管焦点的那一路被系统停下
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
                ) {
                    listener(VideoLaneEvent.FOCUS_LOSS)
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) = listener(
                when (playbackState) {
                    Player.STATE_BUFFERING -> VideoLaneEvent.BUFFERING
                    Player.STATE_READY -> VideoLaneEvent.READY
                    // 没在加载，或者放完了
                    else -> VideoLaneEvent.IDLE
                },
            )

            override fun onPlayerError(error: PlaybackException) = listener(videoFailure(error))
        })
    }

    override fun prepare(url: String, mimeType: String?, positionMs: Long?) {
        val item = MediaItem.Builder().setUri(url).setMimeType(mimeType).build()
        // 头一次不给位置：直播要从最新处开始
        if (positionMs == null) player.setMediaItem(item) else player.setMediaItem(item, positionMs)
        player.prepare()
    }

    /** 藏着的那路关掉视频解码，不出声的关掉音频，两样都关就整路停下。 */
    override fun applyOutput(video: Boolean, audio: Boolean, volume: Float, focus: Boolean, play: Boolean) {
        val next = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !video)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !audio)
            .build()
        if (next != player.trackSelectionParameters) player.trackSelectionParameters = next
        player.playWhenReady = play
        player.volume = volume
        player.setAudioAttributes(PLAYBACK_AUDIO, focus)
        player.setHandleAudioBecomingNoisy(focus)
    }

    override fun speed(value: Float) {
        player.playbackParameters = PlaybackParameters(value)
    }

    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)

    override fun release() = player.release()

    /** PlayerView 自己保持画面的宽高比。 */
    @Composable
    override fun Surface(modifier: Modifier) {
        AndroidView(
            factory = { context ->
                PlayerView(context).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = this@AndroidVideoLane.player
                }
            },
            modifier = modifier,
            onRelease = { it.player = null },
        )
    }
}

private fun videoFailure(error: PlaybackException): VideoLaneEvent = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> VideoLaneEvent.NETWORK
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> VideoLaneEvent.UNAVAILABLE
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> VideoLaneEvent.FORMAT
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> VideoLaneEvent.DECODER
    else -> VideoLaneEvent.FAILED
}

/** 回放的音频属性：媒体用途、电影类内容。 */
private val PLAYBACK_AUDIO: AudioAttributes = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()
