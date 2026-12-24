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

@Composable
fun DirectVideoPlayerScreen(request: VideoPlayRequest, onBack: () -> Unit) {
    val context = LocalContext.current
    val backend = remember(context) { AndroidVideoBackend(context) }
    PidaiHideOrb()
    MobileVideoPlayer(request, backend, onBack)
}

@OptIn(UnstableApi::class)
private class AndroidVideoBackend(private val context: Context) : MobileVideoBackend {
    override fun create(headers: Map<String, String>): VideoLane {
        val builder = ExoPlayer.Builder(context)
        if (headers.isNotEmpty()) {
            val factory = DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
            builder.setMediaSourceFactory(DefaultMediaSourceFactory(factory))
        }
        return Media3Lane(builder.build())
    }

    @Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (Boolean) -> Unit) {
        val activity = context as? Activity
        val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val orientation = if (wantsLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        DisposableEffect(activity) {
            val previous = activity?.requestedOrientation
            onDispose {
                if (activity != null && previous != null) activity.requestedOrientation = previous
            }
        }
        LaunchedEffect(activity, orientation) {
            activity?.requestedOrientation = orientation
        }

        val view = LocalView.current
        val window = activity?.window
        val bars = remember(window, view) { window?.let { WindowCompat.getInsetsController(it, view) } }
        LaunchedEffect(bars, showControls) {
            val controller = bars ?: return@LaunchedEffect
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (showControls) controller.show(WindowInsetsCompat.Type.systemBars())
            else controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        DisposableEffect(bars) {
            onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()) }
        }
        content(landscape)
    }
}

@OptIn(UnstableApi::class)
private class Media3Lane(private val player: ExoPlayer) : VideoLane {
    private var listener: Player.Listener? = null

    init {
        player.setAudioAttributes(PLAYBACK_AUDIO, false)
    }

    override val positionMs: Long get() = player.currentPosition
    override val durationMs: Long get() = player.duration

    override fun observe(listener: (VideoLaneEvent) -> Unit) {
        this.listener?.let(player::removeListener)
        val observer = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                        reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
                ) listener(VideoLaneEvent.FOCUS_LOSS)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                listener(when (playbackState) {
                    Player.STATE_BUFFERING -> VideoLaneEvent.BUFFERING
                    Player.STATE_READY -> VideoLaneEvent.READY
                    else -> VideoLaneEvent.IDLE
                })
            }

            override fun onPlayerError(error: PlaybackException) {
                listener(playbackEvent(error))
            }
        }
        this.listener = observer
        player.addListener(observer)
    }

    override fun prepare(url: String, mimeType: String?, positionMs: Long?) {
        val item = MediaItem.Builder().setUri(url).setMimeType(mimeType).build()
        if (positionMs == null) player.setMediaItem(item) else player.setMediaItem(item, positionMs)
        player.prepare()
    }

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

    override fun release() {
        listener?.let(player::removeListener)
        listener = null
        player.release()
    }

    @Composable
    override fun Surface(modifier: Modifier) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = this@Media3Lane.player
                }
            },
            modifier = modifier,
            onRelease = { it.player = null },
            update = { it.player = player },
        )
    }
}

private fun playbackEvent(error: PlaybackException): VideoLaneEvent = when (error.errorCode) {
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

private val PLAYBACK_AUDIO = AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()
