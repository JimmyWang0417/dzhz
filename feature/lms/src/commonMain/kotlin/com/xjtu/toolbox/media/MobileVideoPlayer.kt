package com.xjtu.toolbox.media

import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.delay
import top.yukonga.miuix.kmp.basic.*
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 双画面漂移超过这个值才纠，避免每几秒都 seek 一次造成顿挫 */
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

/** 状态来自系统播放器，恢复、机位、音轨与控件由共享页面决定。 */
interface VideoLane {
    val positionMs: Long
    val durationMs: Long
    val retainsHiddenSurface: Boolean get() = false

    fun observe(listener: (VideoLaneEvent) -> Unit)
    fun prepare(url: String, mimeType: String?, positionMs: Long?)
    fun applyOutput(video: Boolean, audio: Boolean, volume: Float, focus: Boolean, play: Boolean)
    fun speed(value: Float)
    fun seekTo(positionMs: Long)
    fun release()

    @Composable
    fun Surface(modifier: Modifier)
}

enum class VideoLaneEvent {
    BUFFERING, READY, IDLE, FOCUS_LOSS, NETWORK, UNAVAILABLE, FORMAT, DECODER, FAILED,
}

interface MobileVideoBackend {
    fun create(headers: Map<String, String>): VideoLane

    @Composable
    fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (landscape: Boolean) -> Unit)
}

private const val SYNC_DRIFT_MS = 300L
private const val SYNC_INTERVAL_MS = 2500L

@Composable
fun MobileVideoPlayer(request: VideoPlayRequest, backend: MobileVideoBackend, onBack: () -> Unit) {
    com.xjtu.toolbox.ui.components.PidaiHideOrb()
    BackHandler(onBack = onBack)
    key(request, backend) { MobileVideoPlayerContent(request, backend, onBack) }
}

@Composable
private fun MobileVideoPlayerContent(request: VideoPlayRequest, backend: MobileVideoBackend, onBack: () -> Unit) {
    var showControls by remember { mutableStateOf(true) }
    var wantsLandscape by rememberSaveable { mutableStateOf(true) }
    backend.Fullscreen(showControls, wantsLandscape) { isLandscape ->
        val rotate = { wantsLandscape = !isLandscape }
        if (request.instructorUrl == null && request.encoderUrl == null) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("没有可用的视频流", color = Color(0xFFEF5350), fontSize = 15.sp)
                    Spacer(Modifier.height(12.dp))
                    com.xjtu.toolbox.ui.components.TextLink(text = "返回", onClick = onBack, color = Color.White)
                }
            }
        } else {
            MobileVideoLanes(request, backend, isLandscape, rotate, showControls, { showControls = it }, onBack)
        }
    }
}

@Composable
private fun MobileVideoLanes(
    request: VideoPlayRequest,
    backend: MobileVideoBackend,
    isLandscape: Boolean,
    rotate: () -> Unit,
    showControls: Boolean,
    setControls: (Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val (title, instructorUrl, encoderUrl, isLive, headers, startInDual) = request
    val instructorPlayer = remember { instructorUrl?.let { backend.create(headers) } }
    val encoderPlayer = remember { encoderUrl?.let { backend.create(headers) } }
    val hasInstructor = instructorPlayer != null
    val hasEncoder = encoderPlayer != null
    val hasBoth = hasInstructor && hasEncoder
    val instructorSurface = remember(instructorPlayer) {
        movableContentOf<Modifier> { modifier -> instructorPlayer?.Surface(modifier) }
    }
    val encoderSurface = remember(encoderPlayer) {
        movableContentOf<Modifier> { modifier -> encoderPlayer?.Surface(modifier) }
    }

    var displayMode by remember { mutableStateOf(if (startInDual && hasBoth) DisplayMode.DUAL else DisplayMode.SINGLE) }
    var videoSource by remember { mutableStateOf(if (hasEncoder) VideoSource.ENCODER else VideoSource.INSTRUCTOR) }
    var audioSource by remember { mutableStateOf(if (hasEncoder) AudioSource.ENCODER else AudioSource.INSTRUCTOR) }
    var playbackSpeed by remember { mutableFloatStateOf(1f) }
    var isPlaying by remember { mutableStateOf(true) }
    var currentPosition by remember { mutableLongStateOf(0L) }
    var duration by remember { mutableLongStateOf(0L) }
    var showSpeedMenu by remember { mutableStateOf(false) }
    var showSourceMenu by remember { mutableStateOf(false) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }
    val instructorStatus = remember { if (instructorPlayer != null) LaneStatus(request.instructorFallbackUrl) else null }
    val encoderStatus = remember { if (encoderPlayer != null) LaneStatus(request.encoderFallbackUrl) else null }
    val instructorBuffering = instructorStatus?.buffering == true
    val encoderBuffering = encoderStatus?.buffering == true
    val instructorError = instructorStatus?.error
    val encoderError = encoderStatus?.error

    val primaryPlayer = when {
        displayMode == DisplayMode.DUAL -> encoderPlayer ?: instructorPlayer
        videoSource == VideoSource.INSTRUCTOR && hasInstructor -> instructorPlayer
        else -> encoderPlayer ?: instructorPlayer
    }

    fun syncPlayers() {
        val position = primaryPlayer?.positionMs ?: currentPosition
        instructorPlayer?.seekTo(position)
        encoderPlayer?.seekTo(position)
    }

    fun retry(player: VideoLane) {
        if (player === instructorPlayer && instructorUrl != null) {
            instructorStatus?.prepare(player, instructorUrl, request.instructorMimeType, player.positionMs)
        } else if (player === encoderPlayer && encoderUrl != null) {
            encoderStatus?.prepare(player, encoderUrl, request.encoderMimeType, player.positionMs)
        }
    }

    DisposableEffect(instructorPlayer, encoderPlayer) {
        fun bind(player: VideoLane, status: LaneStatus) {
            player.observe { event ->
                if (event == VideoLaneEvent.FOCUS_LOSS) {
                    isPlaying = false
                    setControls(true)
                } else {
                    status.update(player, event)
                }
            }
        }
        if (instructorPlayer != null && instructorStatus != null) {
            bind(instructorPlayer, instructorStatus)
            instructorStatus.prepare(instructorPlayer, checkNotNull(instructorUrl), request.instructorMimeType, null)
        }
        if (encoderPlayer != null && encoderStatus != null) {
            bind(encoderPlayer, encoderStatus)
            encoderStatus.prepare(encoderPlayer, checkNotNull(encoderUrl), request.encoderMimeType, null)
        }
        onDispose {
            instructorPlayer?.release()
            encoderPlayer?.release()
        }
    }

    LaunchedEffect(displayMode, videoSource, audioSource, isPlaying) {
        val instructorVisible = displayMode == DisplayMode.DUAL || videoSource == VideoSource.INSTRUCTOR
        val encoderVisible = displayMode == DisplayMode.DUAL || videoSource == VideoSource.ENCODER
        val instructorAudio = audioSource == AudioSource.INSTRUCTOR || audioSource == AudioSource.BOTH
        val encoderAudio = audioSource == AudioSource.ENCODER || audioSource == AudioSource.BOTH
        val focus = when {
            encoderAudio && encoderPlayer != null -> encoderPlayer
            instructorAudio && instructorPlayer != null -> instructorPlayer
            else -> primaryPlayer
        }
        val volume = if (audioSource == AudioSource.BOTH) 0.7f else 1f
        instructorPlayer?.applyOutput(instructorVisible, instructorAudio, if (instructorAudio) volume else 0f,
            focus === instructorPlayer, isPlaying && (instructorVisible || instructorAudio))
        encoderPlayer?.applyOutput(encoderVisible, encoderAudio, if (encoderAudio) volume else 0f,
            focus === encoderPlayer, isPlaying && (encoderVisible || encoderAudio))
    }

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
    com.xjtu.toolbox.platform.KeepScreenOn(isPlaying)

    LaunchedEffect(playbackSpeed) {
        instructorPlayer?.speed(playbackSpeed)
        encoderPlayer?.speed(playbackSpeed)
    }

    LaunchedEffect(primaryPlayer, isScrubbing) {
        while (true) {
            if (!isScrubbing && primaryPlayer != null) {
                currentPosition = primaryPlayer.positionMs
                duration = primaryPlayer.durationMs.coerceAtLeast(0)
            }
            delay(250)
        }
    }

    LaunchedEffect(displayMode, isPlaying, isLive, isScrubbing) {
        if (isLive || displayMode != DisplayMode.DUAL || instructorPlayer == null || encoderPlayer == null) return@LaunchedEffect
        while (true) {
            delay(SYNC_INTERVAL_MS)
            if (isScrubbing || !isPlaying || instructorStatus?.ready != true || encoderStatus?.ready != true) continue
            val target = (primaryPlayer ?: instructorPlayer).positionMs
            if (abs(instructorPlayer.positionMs - target) >= SYNC_DRIFT_MS) instructorPlayer.seekTo(target)
            if (abs(encoderPlayer.positionMs - target) >= SYNC_DRIFT_MS) encoderPlayer.seekTo(target)
        }
    }

    LaunchedEffect(showControls, isPlaying) {
        if (showControls && isPlaying) {
            delay(4000)
            setControls(false)
        }
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .clickable(
                indication = null,
                interactionSource = remember { MutableInteractionSource() }
            ) {
                setControls(!showControls)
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
                            instructorSurface, "教师直播", Modifier.weight(1f).fillMaxHeight(),
                            buffering = instructorBuffering, error = instructorError,
                            onRetry = { retry(checkNotNull(instructorPlayer)) },
                        )
                        Spacer(Modifier.width(2.dp))
                        VideoPanel(
                            encoderSurface, "电脑屏幕", Modifier.weight(1f).fillMaxHeight(),
                            buffering = encoderBuffering, error = encoderError,
                            onRetry = { retry(checkNotNull(encoderPlayer)) },
                        )
                    }
                } else {
                    Column(Modifier.fillMaxSize()) {
                        VideoPanel(
                            instructorSurface, "教师直播", Modifier.weight(1f).fillMaxWidth(),
                            buffering = instructorBuffering, error = instructorError,
                            onRetry = { retry(checkNotNull(instructorPlayer)) },
                        )
                        Spacer(Modifier.height(2.dp))
                        VideoPanel(
                            encoderSurface, "电脑屏幕", Modifier.weight(1f).fillMaxWidth(),
                            buffering = encoderBuffering, error = encoderError,
                            onRetry = { retry(checkNotNull(encoderPlayer)) },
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
                    if (showingInstr) instructorSurface else encoderSurface, null, Modifier.fillMaxSize(),
                    buffering = if (showingInstr) instructorBuffering else encoderBuffering,
                    error = if (showingInstr) instructorError else encoderError,
                    onRetry = { retry(player) },
                )
                // Media backends that need a surface even for the other audio track keep its original slot.
                val hidden = Modifier.size(1.dp).alpha(0f)
                if (showingInstr && encoderPlayer?.retainsHiddenSurface == true) encoderSurface(hidden)
                if (!showingInstr && instructorPlayer?.retainsHiddenSurface == true) instructorSurface(hidden)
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
                    IconButton(onClick = rotate) {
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
                            setControls(true)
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
                        Slider(
                            value = fraction.coerceIn(0f, 1f),
                            onValueChange = { value ->
                                isScrubbing = true
                                scrubFraction = value
                                currentPosition = (value * duration).toLong()
                            },
                            onValueChangeFinished = {
                                val newPos = (scrubFraction * duration).toLong()
                                instructorPlayer?.seekTo(newPos)
                                encoderPlayer?.seekTo(newPos)
                                currentPosition = newPos
                                isScrubbing = false
                            },
                            // 播放器悬浮在视频画面上，主题色对比度不够，这里固定用白色
                            colors = SliderDefaults.sliderColors(
                                foregroundColor = Color.White,
                                thumbColor = Color.White,
                                backgroundColor = Color.White.copy(alpha = 0.32f),
                            ),
                            modifier = Modifier.fillMaxWidth(),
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
                                    showSpeedMenu = false
                                    showSourceMenu = false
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
                        onSpeedSelected = {
                            playbackSpeed = it
                            showSpeedMenu = false
                        },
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
//  视频面板（平台渲染端维持视频宽高比）
// ════════════════════════════════════════

@Composable
private fun VideoPanel(
    surface: @Composable (Modifier) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    buffering: Boolean = false,
    error: String? = null,
    onRetry: (() -> Unit)? = null,
) {
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        surface(Modifier.fillMaxSize())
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

internal class LaneStatus(private val fallback: String?) {
    var ready by mutableStateOf(false)
        private set
    var buffering by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var url: String? = null

    fun prepare(player: VideoLane, url: String, mimeType: String?, positionMs: Long?) {
        this.url = url
        error = null
        ready = false
        buffering = true
        player.prepare(url, mimeType, positionMs)
    }

    fun update(player: VideoLane, event: VideoLaneEvent) {
        when (event) {
            VideoLaneEvent.BUFFERING -> {
                ready = false
                buffering = true
            }
            VideoLaneEvent.READY -> {
                ready = true
                buffering = false
                error = null
            }
            VideoLaneEvent.IDLE -> {
                ready = false
                buffering = false
            }
            VideoLaneEvent.FOCUS_LOSS -> Unit
            else -> {
                if (fallback != null && fallback != url) {
                    prepare(player, fallback, null, player.positionMs)
                } else {
                    ready = false
                    buffering = false
                    error = friendlyPlaybackError(event)
                }
            }
        }
    }
}

private fun friendlyPlaybackError(event: VideoLaneEvent): String = when (event) {
    VideoLaneEvent.NETWORK -> "网络中断，稍后重试"
    VideoLaneEvent.UNAVAILABLE -> "视频地址失效"
    VideoLaneEvent.FORMAT -> "视频格式无法解析"
    VideoLaneEvent.DECODER -> "设备无法解码此视频"
    else -> "播放失败，可以先重试一次"
}

private fun formatTime(ms: Long): String {
    val totalSeconds = ms.coerceAtLeast(0) / 1000
    val hours = totalSeconds / 3600
    val minutes = ((totalSeconds % 3600) / 60).toString().padStart(2, '0')
    val seconds = (totalSeconds % 60).toString().padStart(2, '0')
    return if (hours > 0) "$hours:$minutes:$seconds" else "$minutes:$seconds"
}
