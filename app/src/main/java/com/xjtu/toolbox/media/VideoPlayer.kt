package com.xjtu.toolbox.media

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import com.xjtu.toolbox.platform.BackHandler
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import com.xjtu.toolbox.ui.glass.coui.CouiProgressBar
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import kotlin.math.abs
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme


/** 双画面漂移超过这个值才纠，避免每几秒都 seek 一次造成顿挫 */
private const val SYNC_DRIFT_MS = 300L
private const val SYNC_INTERVAL_MS = 2500L

// ════════════════════════════════════════
//  显示模式
// ════════════════════════════════════════

/** 画面模式 */
enum class DisplayMode(val label: String) {
    SINGLE("单画面"),
    DUAL("双画面")
}

/** 单画面时 — 选哪个视频源 */
enum class VideoSource(val label: String) {
    INSTRUCTOR("教师直播"),
    ENCODER("电脑屏幕")
}

/** 音频选择 */
enum class AudioSource(val label: String) {
    INSTRUCTOR("教师音频"),
    ENCODER("电脑音频"),
    BOTH("双音轨"),
    MUTE("静音")
}

// ════════════════════════════════════════
//  入口 — 直接传入 URL（支持 HLS/MP4）
// ════════════════════════════════════════

/**
 * 通用视频播放器入口，直接传入教师/屏幕 URL。
 * 适用于 LMS 思源学堂直播（HLS m3u8）和录播。
 *
 * @param instructorUrl 教师画面 URL（可选）
 * @param encoderUrl    电脑屏幕 URL（可选）
 * @param title         视频标题
 * @param headers       额外请求头（如 Origin / Referer）
 * @param isLive        是否直播模式（隐藏进度条/快进快退）
 * @param startInDual   两路都在时是否直接双画面；单机位入口应保持 false
 * @param onBack        返回回调
 */
@OptIn(UnstableApi::class)
@Composable
fun DirectVideoPlayerScreen(
    request: VideoPlayRequest,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity

    // 横屏
    val prevOrientation = remember {
        activity?.requestedOrientation ?: ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    }
    LaunchedEffect(Unit) {
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
    DisposableEffect(Unit) {
        onDispose { activity?.requestedOrientation = prevOrientation }
    }

    BackHandler { onBack() }
    // 全屏播放：不放小岱悬浮球（球画在导航最外层，路由还是思源，不按路由藏不掉）
    com.xjtu.toolbox.agent.PidaiHideOrb()

    if (request.instructorUrl == null && request.encoderUrl == null) {
        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("没有可用的视频流", color = Color(0xFFEF5350), fontSize = 15.sp)
                Spacer(Modifier.height(12.dp))
                com.xjtu.toolbox.ui.components.TextLink(text = "返回", onClick = onBack, color = Color.White)
            }
        }
        return
    }

    DualVideoPlayer(request, onBack)
}

// ════════════════════════════════════════
//  双源视频播放器核心
// ════════════════════════════════════════

@OptIn(UnstableApi::class)
@Composable
private fun DualVideoPlayer(
    request: VideoPlayRequest,
    onBack: () -> Unit
) {
    val (title, instructorUrl, encoderUrl, isLive, headers, startInDual) = request
    val context = LocalContext.current
    val activity = context as? Activity
    val config = LocalConfiguration.current
    val isLandscape = config.orientation == Configuration.ORIENTATION_LANDSCAPE

    // 跟踪用户选择的 orientation（默认横屏），避免 config change 后被重置
    var userOrientation by rememberSaveable { mutableIntStateOf(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE) }
    DisposableEffect(userOrientation) {
        activity?.requestedOrientation = userOrientation
        onDispose {}
    }

    fun buildMediaItem(url: String, mimeType: String?): MediaItem =
        MediaItem.Builder().setUri(url).setMimeType(mimeType).build()

    // 构建带请求头的 DataSource.Factory
    val dataSourceFactory = remember(headers) {
        if (headers.isNotEmpty()) {
            val httpFactory = androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setDefaultRequestProperties(headers)
            httpFactory
        } else null
    }

    // 播放器实例：两路各一个。音频属性两路都设（媒体用途，系统音量键、勿扰规则按视频算），
    // 但音频焦点只交给正在出声的那一路管（见 applyLanes）：两路都去抢焦点会互相打断
    fun buildPlayer(url: String, mimeType: String?): ExoPlayer {
        val builder = ExoPlayer.Builder(context)
        if (dataSourceFactory != null) {
            builder.setMediaSourceFactory(androidx.media3.exoplayer.source.DefaultMediaSourceFactory(dataSourceFactory))
        }
        return builder.build().apply {
            setAudioAttributes(PLAYBACK_AUDIO, false)
            setMediaItem(buildMediaItem(url, mimeType))
            prepare()
        }
    }
    val instructorPlayer = remember { instructorUrl?.let { buildPlayer(it, request.instructorMimeType) } }
    val encoderPlayer = remember { encoderUrl?.let { buildPlayer(it, request.encoderMimeType) } }

    /** 手动重试回到主地址（备用地址只给自动切换用），主地址恢复了就能播回来。 */
    fun retry(player: ExoPlayer) {
        val primary = if (player === instructorPlayer) instructorUrl to request.instructorMimeType else encoderUrl to request.encoderMimeType
        primary.first?.let { player.setMediaItem(buildMediaItem(it, primary.second), player.currentPosition) }
        player.prepare()
    }

    val hasInstructor = instructorPlayer != null
    val hasEncoder = encoderPlayer != null
    val hasBoth = hasInstructor && hasEncoder

    // 状态
    var displayMode by remember {
        mutableStateOf(
            if (startInDual && instructorUrl != null && encoderUrl != null) DisplayMode.DUAL
            else DisplayMode.SINGLE
        )
    }
    var videoSource by remember {
        mutableStateOf(if (hasEncoder) VideoSource.ENCODER else VideoSource.INSTRUCTOR)
    }
    var audioSource by remember {
        mutableStateOf(if (hasEncoder) AudioSource.ENCODER else AudioSource.INSTRUCTOR)
    }
    var playbackSpeed by remember { mutableFloatStateOf(1.0f) }
    var isPlaying by remember { mutableStateOf(true) }
    var showControls by remember { mutableStateOf(true) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var bufferedPosition by remember { mutableLongStateOf(0L) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSourceMenu by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    var instructorBuffering by remember { mutableStateOf(instructorPlayer != null) }
    var encoderBuffering by remember { mutableStateOf(encoderPlayer != null) }
    var instructorError by remember { mutableStateOf<String?>(null) }
    var encoderError by remember { mutableStateOf<String?>(null) }

    // 主播放器（用于进度追踪）
    val primaryPlayer = when {
        displayMode == DisplayMode.DUAL -> encoderPlayer ?: instructorPlayer
        videoSource == VideoSource.INSTRUCTOR && hasInstructor -> instructorPlayer
        else -> encoderPlayer ?: instructorPlayer
    }

    val instructorVisible = displayMode == DisplayMode.DUAL ||
        (displayMode == DisplayMode.SINGLE && videoSource == VideoSource.INSTRUCTOR)
    val encoderVisible = displayMode == DisplayMode.DUAL ||
        (displayMode == DisplayMode.SINGLE && videoSource == VideoSource.ENCODER)

    fun syncPlayers() {
        val pos = primaryPlayer?.currentPosition ?: currentPosition
        instructorPlayer?.seekTo(pos)
        encoderPlayer?.seekTo(pos)
    }

    fun updateAudioVolumes() {
        val instrVol = when (audioSource) {
            AudioSource.INSTRUCTOR -> 1f
            AudioSource.ENCODER -> 0f
            AudioSource.BOTH -> 0.7f
            AudioSource.MUTE -> 0f
        }
        val encVol = when (audioSource) {
            AudioSource.INSTRUCTOR -> 0f
            AudioSource.ENCODER -> 1f
            AudioSource.BOTH -> 0.7f
            AudioSource.MUTE -> 0f
        }
        instructorPlayer?.volume = instrVol
        encoderPlayer?.volume = encVol
    }

    /**
     * 单画面时关掉隐藏路的视频解码；这一路如果也不是当前音源，整路暂停。
     * 切回双画面或切到这一路时再打开。音频仍由 [updateAudioVolumes] 管音量。
     */
    fun applyLane(player: ExoPlayer?, videoOn: Boolean, audioOn: Boolean) {
        if (player == null) return
        val next = player.trackSelectionParameters.buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !videoOn)
            .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, !audioOn)
            .build()
        if (next != player.trackSelectionParameters) {
            player.trackSelectionParameters = next
        }
        player.playWhenReady = isPlaying && (videoOn || audioOn)
    }

    fun applyLanes() {
        val instrAudio = audioSource == AudioSource.INSTRUCTOR || audioSource == AudioSource.BOTH
        val encAudio = audioSource == AudioSource.ENCODER || audioSource == AudioSource.BOTH
        applyLane(instructorPlayer, videoOn = instructorVisible, audioOn = instrAudio)
        applyLane(encoderPlayer, videoOn = encoderVisible, audioOn = encAudio)
        updateAudioVolumes()
        // 焦点、拔耳机暂停只由一路管：出声的那一路（两路都出声取屏幕那路，静音时取主画面那路）
        val focusLane = when {
            encAudio && encoderPlayer != null -> encoderPlayer
            instrAudio && instructorPlayer != null -> instructorPlayer
            else -> primaryPlayer
        }
        listOfNotNull(instructorPlayer, encoderPlayer).forEach { p ->
            val lead = p === focusLane
            p.setAudioAttributes(PLAYBACK_AUDIO, lead)
            p.setHandleAudioBecomingNoisy(lead)
        }
    }

    DisposableEffect(instructorPlayer, encoderPlayer) {
        fun bind(
            player: ExoPlayer,
            fallbackUrl: String?,
            onBuffering: (Boolean) -> Unit,
            onError: (String?) -> Unit,
        ): Player.Listener {
            val listener = object : Player.Listener {
                // 来电、别的 App 开始放音乐、拔耳机：管焦点的那一路被系统停下，整个播放器跟着停
                override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                    if (!playWhenReady && (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS ||
                            reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY)
                    ) {
                        isPlaying = false
                        showControls = true
                    }
                }

                override fun onPlaybackStateChanged(playbackState: Int) {
                    onBuffering(playbackState == Player.STATE_BUFFERING)
                    if (playbackState == Player.STATE_READY) onError(null)
                }
                override fun onPlayerError(error: PlaybackException) {
                    // 主地址不通时换备用地址从原位置再试一次，不报错；备用也不通才报错
                    val current = player.currentMediaItem?.localConfiguration?.uri?.toString()
                    if (fallbackUrl != null && current != fallbackUrl) {
                        player.setMediaItem(buildMediaItem(fallbackUrl, null), player.currentPosition)
                        player.prepare()
                        return
                    }
                    onError(friendlyPlaybackError(error))
                    onBuffering(false)
                }
            }
            player.addListener(listener)
            onBuffering(player.playbackState == Player.STATE_BUFFERING)
            return listener
        }
        val instrListener = instructorPlayer?.let { player ->
            bind(player, request.instructorFallbackUrl, { instructorBuffering = it }, { instructorError = it })
        }
        val encListener = encoderPlayer?.let { player ->
            bind(player, request.encoderFallbackUrl, { encoderBuffering = it }, { encoderError = it })
        }
        onDispose {
            instrListener?.let { instructorPlayer?.removeListener(it) }
            encListener?.let { encoderPlayer?.removeListener(it) }
            instructorPlayer?.release()
            encoderPlayer?.release()
        }
    }

    LaunchedEffect(displayMode, videoSource, audioSource, isPlaying) {
        applyLanes()
    }

    // 进后台（按 Home、锁屏、切走）暂停，回来时按原状态恢复；不然两路一直出声、一直拉流
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        var resumeOnStart = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_STOP -> {
                    resumeOnStart = isPlaying
                    isPlaying = false
                }
                androidx.lifecycle.Lifecycle.Event.ON_START -> if (resumeOnStart) {
                    resumeOnStart = false
                    isPlaying = true
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    // 播放期间不熄屏；暂停了就交还给系统
    com.xjtu.toolbox.platform.KeepScreenOn(isPlaying)

    LaunchedEffect(playbackSpeed) {
        val params = PlaybackParameters(playbackSpeed)
        instructorPlayer?.playbackParameters = params
        encoderPlayer?.playbackParameters = params
    }

    LaunchedEffect(primaryPlayer, isScrubbing, instructorVisible, encoderVisible, audioSource) {
        while (true) {
            if (!isScrubbing) {
                primaryPlayer?.let {
                    currentPosition = it.currentPosition
                    duration = it.duration.coerceAtLeast(0)
                }
            }
            // 两路一起跳，缓冲按慢的那路算；关掉的那路不下载，不算进来
            bufferedPosition = listOfNotNull(
                instructorPlayer?.takeIf { instructorVisible || audioSource != AudioSource.ENCODER },
                encoderPlayer?.takeIf { encoderVisible || audioSource != AudioSource.INSTRUCTOR },
            ).minOfOrNull { it.bufferedPosition } ?: 0L
            delay(250)
        }
    }

    // 双画面定期对钟：只纠正明显漂移的那一路，直播不对（时间轴不是同一套）
    LaunchedEffect(displayMode, isPlaying, isLive, isScrubbing) {
        if (isLive || displayMode != DisplayMode.DUAL || !hasBoth) return@LaunchedEffect
        while (true) {
            delay(SYNC_INTERVAL_MS)
            if (isScrubbing || !isPlaying) continue
            val a = instructorPlayer ?: continue
            val b = encoderPlayer ?: continue
            if (a.playbackState != Player.STATE_READY || b.playbackState != Player.STATE_READY) continue
            if (abs(a.currentPosition - b.currentPosition) < SYNC_DRIFT_MS) continue
            val target = (primaryPlayer ?: a).currentPosition
            if (abs(a.currentPosition - target) >= SYNC_DRIFT_MS) a.seekTo(target)
            if (abs(b.currentPosition - target) >= SYNC_DRIFT_MS) b.seekTo(target)
        }
    }

    LaunchedEffect(showControls, isPlaying, isScrubbing) {
        if (showControls && isPlaying && !isScrubbing) {
            delay(4000)
            showControls = false
        }
    }

    // 系统栏跟控制层一起收起、一起出来（同系统相册 / 视频播放器）；收起时从边缘一滑临时出来。退出播放器时恢复
    val view = androidx.compose.ui.platform.LocalView.current
    val window = (LocalContext.current as? Activity)?.window
    val bars = remember(window, view) { window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) } }
    LaunchedEffect(bars, showControls) {
        val c = bars ?: return@LaunchedEffect
        c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (showControls) c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
        else c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }
    DisposableEffect(bars) {
        onDispose { bars?.show(androidx.core.view.WindowInsetsCompat.Type.systemBars()) }
    }

    // ── UI ──────────────────────────────

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) {
                showControls = !showControls
                showSpeedMenu = false
                showSourceMenu = false
            }
    ) {
        // 视频画面区域
        when {
            displayMode == DisplayMode.DUAL && hasBoth -> {
                if (isLandscape) {
                    Row(Modifier.fillMaxSize()) {
                        VideoPanel(
                            instructorPlayer!!, "教师直播", Modifier.weight(1f).fillMaxHeight(),
                            buffering = instructorBuffering, error = instructorError,
                            onRetry = { instructorError = null; retry(instructorPlayer); applyLanes() },
                        )
                        Spacer(Modifier.width(2.dp))
                        VideoPanel(
                            encoderPlayer!!, "电脑屏幕", Modifier.weight(1f).fillMaxHeight(),
                            buffering = encoderBuffering, error = encoderError,
                            onRetry = { encoderError = null; retry(encoderPlayer); applyLanes() },
                        )
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        VideoPanel(
                            instructorPlayer!!, "教师直播", Modifier.weight(1f).fillMaxWidth(),
                            buffering = instructorBuffering, error = instructorError,
                            onRetry = { instructorError = null; retry(instructorPlayer); applyLanes() },
                        )
                        Spacer(Modifier.height(2.dp))
                        VideoPanel(
                            encoderPlayer!!, "电脑屏幕", Modifier.weight(1f).fillMaxWidth(),
                            buffering = encoderBuffering, error = encoderError,
                            onRetry = { encoderError = null; retry(encoderPlayer); applyLanes() },
                        )
                    }
                }
            }
            else -> {
                val showingInstructor = videoSource == VideoSource.INSTRUCTOR && hasInstructor
                val player = when {
                    showingInstructor -> instructorPlayer!!
                    hasEncoder -> encoderPlayer!!
                    hasInstructor -> instructorPlayer!!
                    else -> return@Box
                }
                val showingInstr = player === instructorPlayer
                VideoPanel(
                    player, null, Modifier.fillMaxSize(),
                    buffering = if (showingInstr) instructorBuffering else encoderBuffering,
                    error = if (showingInstr) instructorError else encoderError,
                    onRetry = {
                        if (showingInstr) instructorError = null else encoderError = null
                        retry(player)
                        applyLanes()
                    },
                )
            }
        }

        // 控制层
        AnimatedVisibility(
            visible = showControls,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) {
                // 顶部栏
                Row(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                    }
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        modifier = Modifier.weight(1f)
                    )
                    // 横竖屏切换
                    IconButton(onClick = {
                        userOrientation =
                            if (isLandscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    }) {
                        Icon(Icons.Default.ScreenRotation, contentDescription = "旋转屏幕", tint = Color.White)
                    }
                }

                // 中间：快退 / 播放暂停 / 快进
                Row(
                    modifier = Modifier.align(Alignment.Center),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(24.dp)
                ) {
                    if (!isLive) {
                        IconButton(onClick = {
                            val newPos = (currentPosition - 10_000).coerceAtLeast(0)
                            instructorPlayer?.seekTo(newPos)
                            encoderPlayer?.seekTo(newPos)
                            currentPosition = newPos
                        }) {
                            Icon(Icons.Default.Replay10, contentDescription = "快退10秒",
                                tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                    }

                    IconButton(
                        onClick = {
                            if (isPlaying) {
                                isPlaying = false
                            } else {
                                syncPlayers()
                                isPlaying = true
                            }
                            showControls = true
                        },
                        modifier = Modifier.size(56.dp)
                    ) {
                        Icon(
                            if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (isPlaying) "暂停" else "播放",
                            tint = Color.White,
                            modifier = Modifier.size(48.dp)
                        )
                    }

                    if (!isLive) {
                        IconButton(onClick = {
                            val newPos = (currentPosition + 10_000).coerceAtMost(duration)
                            instructorPlayer?.seekTo(newPos)
                            encoderPlayer?.seekTo(newPos)
                            currentPosition = newPos
                        }) {
                            Icon(Icons.Default.Forward10, contentDescription = "快进10秒",
                                tint = Color.White, modifier = Modifier.size(36.dp))
                        }
                    }
                }

                // 底部控制栏
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                ) {
                    if (!isLive) {
                        val fraction = if (isScrubbing) scrubFraction
                        else if (duration > 0) currentPosition.toFloat() / duration else 0f
                        CouiProgressBar(
                            progress = fraction.coerceIn(0f, 1f),
                            label = "播放进度",
                            valueText = "${formatTime(currentPosition)}，共 ${formatTime(duration)}",
                            bufferedProgress = if (duration > 0) (bufferedPosition.toFloat() / duration).coerceIn(0f, 1f) else null,
                            onPreview = { value ->
                                isScrubbing = value != null
                                if (value != null) {
                                    scrubFraction = value
                                    currentPosition = (value * duration).toLong()
                                }
                            },
                            onSeek = { value ->
                                val newPos = (value * duration).toLong()
                                instructorPlayer?.seekTo(newPos)
                                encoderPlayer?.seekTo(newPos)
                                currentPosition = newPos
                            },
                            // 播放器悬浮在视频画面上，主题色对比度不够，这里固定用白色
                            dark = true,
                            color = Color.White,
                            trackColor = Color.White.copy(alpha = 0.24f),
                            modifier = Modifier.fillMaxWidth().height(32.dp),
                        )
                    }

                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        if (isLive) {
                            // 直播模式显示 LIVE 标记
                            Box(
                                Modifier
                                    .background(Color(0xFFE53935), shape = androidx.compose.foundation.shape.RoundedCornerShape(4.dp))
                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                            ) {
                                Text("● LIVE", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            }
                        } else {
                            Text(
                                "${formatTime(currentPosition)} / ${formatTime(duration)}",
                                color = Color.White.copy(alpha = 0.9f),
                                fontSize = 12.sp
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        // 双画面切换
                        if (hasBoth) {
                            TextButton(
                                text = displayMode.label,
                                onClick = {
                                    displayMode = when (displayMode) {
                                        DisplayMode.SINGLE -> DisplayMode.DUAL
                                        DisplayMode.DUAL -> DisplayMode.SINGLE
                                    }
                                    syncPlayers()
                                    showSpeedMenu = false; showSourceMenu = false
                                },
                                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                                    color = Color.Transparent
                                )
                            )
                        }

                        // 倍速（非直播模式）
                        if (!isLive) {
                            TextButton(
                                text = "${playbackSpeed}x",
                                onClick = { showSpeedMenu = !showSpeedMenu; showSourceMenu = false },
                                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                                    color = Color.Transparent
                                )
                            )
                        }

                        // 源切换
                        if (hasBoth) {
                            TextButton(
                                text = "源",
                                onClick = { showSourceMenu = !showSourceMenu; showSpeedMenu = false },
                                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColors(
                                    color = Color.Transparent
                                )
                            )
                        }
                    }
                }

                // 弹出菜单
                if (showSpeedMenu) {
                    SpeedMenu(
                        currentSpeed = playbackSpeed,
                        onSpeedSelected = { playbackSpeed = it; showSpeedMenu = false },
                        onDismiss = { showSpeedMenu = false },
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(bottom = 80.dp, end = 16.dp)
                    )
                }
                if (showSourceMenu) {
                    SourceMenu(
                        displayMode = displayMode,
                        videoSource = videoSource,
                        audioSource = audioSource,
                        hasInstructor = hasInstructor,
                        hasEncoder = hasEncoder,
                        onVideoSourceChanged = { src ->
                            videoSource = src
                            syncPlayers()
                        },
                        onAudioSourceChanged = { audioSource = it },
                        onDismiss = { showSourceMenu = false },
                        modifier = Modifier.align(Alignment.BottomEnd)
                            .navigationBarsPadding()
                            .padding(bottom = 80.dp, end = 16.dp)
                    )
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  视频面板 (PlayerView 自动保持正确宽高比)
// ════════════════════════════════════════

@OptIn(UnstableApi::class)
@Composable
private fun VideoPanel(
    player: ExoPlayer,
    label: String?,
    modifier: Modifier = Modifier,
    buffering: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        AndroidView(
            factory = { ctx ->
                PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = player
                }
            },
            modifier = Modifier.fillMaxSize(),
            update = { view ->
                view.player = player
            }
        )
        if (label != null) {
            Text(
                label,
                color = Color.White.copy(alpha = 0.6f),
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.4f))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
        if (error != null) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(16.dp),
            ) {
                Text(error, color = Color(0xFFEF5350), fontSize = 14.sp)
                if (onRetry != null) {
                    Spacer(Modifier.height(10.dp))
                    com.xjtu.toolbox.ui.components.TextLink(text = "重试", onClick = onRetry, color = Color.White)
                }
            }
        } else if (buffering) {
            CircularProgressIndicator(
                size = 36.dp,
                strokeWidth = 3.dp,
                colors = ProgressIndicatorDefaults.progressIndicatorColors(
                    foregroundColor = Color.White
                ),
            )
        }
    }
}

// ════════════════════════════════════════
//  倍速菜单
// ════════════════════════════════════════

@Composable
private fun SpeedMenu(
    currentSpeed: Float,
    onSpeedSelected: (Float) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val speeds = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 3.0f)

    Card(modifier = modifier.width(120.dp)) {
        Column(Modifier.padding(8.dp)) {
            Text("播放速度", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            speeds.forEach { speed ->
                val isSelected = speed == currentSpeed
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onSpeedSelected(speed) }
                        .background(
                            if (isSelected) MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)
                            else Color.Transparent
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Text(
                        "${speed}x",
                        fontSize = 14.sp,
                        color = if (isSelected) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.onSurface,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                    )
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  源切换菜单
// ════════════════════════════════════════

@Composable
private fun SourceMenu(
    displayMode: DisplayMode,
    videoSource: VideoSource,
    audioSource: AudioSource,
    hasInstructor: Boolean,
    hasEncoder: Boolean,
    onVideoSourceChanged: (VideoSource) -> Unit,
    onAudioSourceChanged: (AudioSource) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.width(180.dp)) {
        Column(Modifier.padding(8.dp)) {
            if (displayMode == DisplayMode.SINGLE) {
                Text("视频源", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                VideoSource.entries.forEach { src ->
                    val enabled = when (src) {
                        VideoSource.INSTRUCTOR -> hasInstructor
                        VideoSource.ENCODER -> hasEncoder
                    }
                    val isSelected = src == videoSource
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .then(if (enabled) Modifier.clickable { onVideoSourceChanged(src) } else Modifier)
                            .background(
                                if (isSelected) MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)
                                else Color.Transparent
                            )
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            src.label,
                            fontSize = 14.sp,
                            color = when {
                                !enabled -> Color.Gray.copy(alpha = 0.5f)
                                isSelected -> MiuixTheme.colorScheme.primary
                                else -> MiuixTheme.colorScheme.onSurface
                            }
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))
            }

            Text("音频源", fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            AudioSource.entries.forEach { src ->
                val enabled = when (src) {
                    AudioSource.INSTRUCTOR -> hasInstructor
                    AudioSource.ENCODER -> hasEncoder
                    AudioSource.BOTH -> hasInstructor && hasEncoder
                    AudioSource.MUTE -> true
                }
                val isSelected = src == audioSource
                Box(
                    Modifier
                        .fillMaxWidth()
                        .then(if (enabled) Modifier.clickable { onAudioSourceChanged(src) } else Modifier)
                        .background(
                            if (isSelected) MiuixTheme.colorScheme.primary.copy(alpha = 0.1f)
                            else Color.Transparent
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        src.label,
                        fontSize = 14.sp,
                        color = when {
                            !enabled -> Color.Gray.copy(alpha = 0.5f)
                            isSelected -> MiuixTheme.colorScheme.primary
                            else -> MiuixTheme.colorScheme.onSurface
                        }
                    )
                }
            }
        }
    }
}

// ════════════════════════════════════════
//  工具
// ════════════════════════════════════════

private fun friendlyPlaybackError(error: PlaybackException): String = when (error.errorCode) {
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
    PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT -> "网络中断，稍后重试"
    PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS,
    PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND -> "视频地址失效"
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED -> "视频格式无法解析"
    PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
    PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED -> "设备无法解码此视频"
    else -> "播放失败，可以先重试一次"
}

private fun formatTime(ms: Long): String {
    if (ms <= 0) return "00:00"
    val totalSeconds = ms / 1000
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) "%d:%02d:%02d".format(hours, minutes, seconds)
    else "%02d:%02d".format(minutes, seconds)
}

/** 回放的音频属性：媒体用途、电影类内容。 */
private val PLAYBACK_AUDIO: androidx.media3.common.AudioAttributes = androidx.media3.common.AudioAttributes.Builder()
    .setUsage(C.USAGE_MEDIA)
    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
    .build()
