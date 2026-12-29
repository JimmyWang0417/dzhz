package com.xjtu.toolbox.media

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.lms.l10n.LmsStrings
import io.github.dzhz.ui.controls.FloatingTool
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.media.VideoChoice
import io.github.dzhz.ui.media.VideoControls
import io.github.dzhz.ui.media.VideoControlsState
import io.github.dzhz.ui.media.VideoPane
import io.github.dzhz.ui.media.rememberVideoControls
import io.github.dzhz.ui.platform.BackHandler
import kotlin.math.abs
import kotlinx.coroutines.delay

// ════════════════════════════════════════
//  显示模式
// ════════════════════════════════════════

/** 画面模式 */
enum class DisplayMode {
    SINGLE,
    DUAL;

    val label: String
        get() {
            val s = LmsStrings.of(AppLocale.current)
            return when (this) {
                SINGLE -> s.videoDisplaySingle
                DUAL -> s.videoDisplayDual
            }
        }
}

/** 单画面时 — 选哪个视频源 */
enum class VideoSource {
    INSTRUCTOR,
    ENCODER;

    val label: String
        get() {
            val s = LmsStrings.of(AppLocale.current)
            return when (this) {
                INSTRUCTOR -> s.videoSourceInstructor
                ENCODER -> s.videoSourceEncoder
            }
        }
}

/** 音频选择 */
enum class AudioSource {
    INSTRUCTOR,
    ENCODER,
    BOTH,
    MUTE;

    val label: String
        get() {
            val s = LmsStrings.of(AppLocale.current)
            return when (this) {
                INSTRUCTOR -> s.videoAudioInstructor
                ENCODER -> s.videoAudioEncoder
                BOTH -> s.videoAudioBoth
                MUTE -> s.videoAudioMute
            }
        }
}

/** 状态来自系统播放器，恢复、机位、音轨与控件由共享页面决定。 */
interface VideoLane {
    val positionMs: Long
    val durationMs: Long

    /** 缓冲到哪；平台报不出来就是 null，进度条上不画。 */
    val bufferedMs: Long? get() = null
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

/** 双画面漂移超过这个值才纠，避免每几秒都 seek 一次造成顿挫 */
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
    val controls = rememberVideoControls()
    var wantsLandscape by rememberSaveable { mutableStateOf(true) }
    // 系统栏跟控制层一起收起、一起出来
    backend.Fullscreen(controls.shown, wantsLandscape) { isLandscape ->
        if (request.instructorUrl == null && request.encoderUrl == null) {
            VideoControls(
                controls, request.title, playing = false, onPlay = {}, position = 0L, duration = 0L, onSeek = {},
                modifier = Modifier.fillMaxSize(), live = request.isLive, playable = false, onBack = onBack,
            ) {
                VideoPane(Modifier.fillMaxSize(), error = LmsStrings.current.videoNoStream) {}
            }
        } else {
            MobileVideoLanes(request, backend, controls, isLandscape, { wantsLandscape = !isLandscape }, onBack)
        }
    }
}

@Composable
private fun MobileVideoLanes(
    request: VideoPlayRequest,
    backend: MobileVideoBackend,
    controls: VideoControlsState,
    isLandscape: Boolean,
    rotate: () -> Unit,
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
    var buffered by remember { mutableStateOf<Long?>(null) }
    val instructorStatus = remember { if (instructorPlayer != null) LaneStatus(request.instructorFallbackUrl) else null }
    val encoderStatus = remember { if (encoderPlayer != null) LaneStatus(request.encoderFallbackUrl) else null }

    val primaryPlayer = when {
        displayMode == DisplayMode.DUAL -> encoderPlayer ?: instructorPlayer
        videoSource == VideoSource.INSTRUCTOR && hasInstructor -> instructorPlayer
        else -> encoderPlayer ?: instructorPlayer
    }

    val instructorVisible = displayMode == DisplayMode.DUAL || videoSource == VideoSource.INSTRUCTOR
    val encoderVisible = displayMode == DisplayMode.DUAL || videoSource == VideoSource.ENCODER
    val instructorAudio = audioSource == AudioSource.INSTRUCTOR || audioSource == AudioSource.BOTH
    val encoderAudio = audioSource == AudioSource.ENCODER || audioSource == AudioSource.BOTH

    fun seekBoth(position: Long) {
        instructorPlayer?.seekTo(position)
        encoderPlayer?.seekTo(position)
        // 马上改，不等播放器回报，不然进度条会往回跳一下
        currentPosition = position
    }

    /** 两路都跳到正在看的那一路的位置。 */
    fun syncPlayers() = seekBoth(primaryPlayer?.positionMs ?: currentPosition)

    /** 藏着又不出声的那一路停掉；声音焦点只交给一路管（出声的那路，两路都出声取屏幕那路，静音时取主画面那路）。 */
    fun applyLanes() {
        val focus = when {
            encoderAudio && encoderPlayer != null -> encoderPlayer
            instructorAudio && instructorPlayer != null -> instructorPlayer
            else -> primaryPlayer
        }
        val volume = if (audioSource == AudioSource.BOTH) 0.7f else 1f
        fun drive(player: VideoLane?, visible: Boolean, audio: Boolean) {
            player?.applyOutput(visible, audio, if (audio) volume else 0f, player === focus, isPlaying && (visible || audio))
        }
        // 先让一路放开焦点，另一路再去要，免得把自己人当成被抢走
        if (focus === instructorPlayer) {
            drive(encoderPlayer, encoderVisible, encoderAudio)
            drive(instructorPlayer, instructorVisible, instructorAudio)
        } else {
            drive(instructorPlayer, instructorVisible, instructorAudio)
            drive(encoderPlayer, encoderVisible, encoderAudio)
        }
    }

    /** 手动重试回到主地址（备用地址只给自动切换用），主地址恢复了就能播回来。 */
    fun retry(player: VideoLane) {
        if (player === instructorPlayer && instructorUrl != null) {
            instructorStatus?.prepare(player, instructorUrl, request.instructorMimeType, player.positionMs)
        } else if (player === encoderPlayer && encoderUrl != null) {
            encoderStatus?.prepare(player, encoderUrl, request.encoderMimeType, player.positionMs)
        }
        applyLanes()
    }

    DisposableEffect(instructorPlayer, encoderPlayer) {
        fun bind(player: VideoLane, status: LaneStatus) {
            player.observe { event ->
                if (event == VideoLaneEvent.FOCUS_LOSS) {
                    // 来电、别的应用开始放音乐、拔耳机：整个播放器跟着停
                    isPlaying = false
                    controls.show()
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
        applyLanes()
    }

    // 进后台（回桌面、锁屏、切走）暂停，回来时按原状态恢复；不然两路一直出声、一直拉流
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
    io.github.dzhz.ui.platform.KeepScreenOn(isPlaying)

    LaunchedEffect(playbackSpeed) {
        instructorPlayer?.speed(playbackSpeed)
        encoderPlayer?.speed(playbackSpeed)
    }

    LaunchedEffect(primaryPlayer, instructorVisible, encoderVisible, audioSource) {
        while (true) {
            if (!controls.scrubbing && primaryPlayer != null) {
                currentPosition = primaryPlayer.positionMs
                duration = primaryPlayer.durationMs.coerceAtLeast(0)
            }
            // 两路一起跳，缓冲按慢的那路算；关掉的那路不下载，不算进来
            buffered = listOfNotNull(
                instructorPlayer?.takeIf { instructorVisible || instructorAudio }?.bufferedMs,
                encoderPlayer?.takeIf { encoderVisible || encoderAudio }?.bufferedMs,
            ).minOrNull()
            delay(250)
        }
    }

    // 双画面定期对钟：只纠正明显漂移的那一路，直播不对（时间轴不是同一套）
    LaunchedEffect(displayMode, isPlaying, isLive) {
        if (isLive || displayMode != DisplayMode.DUAL || instructorPlayer == null || encoderPlayer == null) return@LaunchedEffect
        while (true) {
            delay(SYNC_INTERVAL_MS)
            if (controls.scrubbing || !isPlaying || instructorStatus?.ready != true || encoderStatus?.ready != true) continue
            val target = (primaryPlayer ?: instructorPlayer).positionMs
            if (abs(instructorPlayer.positionMs - target) >= SYNC_DRIFT_MS) instructorPlayer.seekTo(target)
            if (abs(encoderPlayer.positionMs - target) >= SYNC_DRIFT_MS) encoderPlayer.seekTo(target)
        }
    }

    val strings = LmsStrings.current
    // 只有一路时没得选；双画面时两路都看得见，不列视频源。换完把两路对齐到换之前正在看的位置
    val choices: List<VideoChoice> = if (!hasBoth) emptyList() else buildList {
        add(VideoChoice(strings.videoChoiceDisplay, DisplayMode.entries.map { it.label }, displayMode.ordinal) { at ->
            if (at != displayMode.ordinal) {
                displayMode = DisplayMode.entries[at]
                syncPlayers()
            }
        })
        if (displayMode == DisplayMode.SINGLE) add(VideoChoice(strings.videoChoiceVideo, VideoSource.entries.map { it.label }, videoSource.ordinal) { at ->
            if (at != videoSource.ordinal) {
                videoSource = VideoSource.entries[at]
                syncPlayers()
            }
        })
        add(VideoChoice(strings.videoChoiceAudio, AudioSource.entries.map { it.label }, audioSource.ordinal) { at ->
            if (at != audioSource.ordinal) {
                audioSource = AudioSource.entries[at]
                // 刚才藏着又没出声的那路是停着的，不对齐会从老地方接着响；直播两路时间轴不同，不对
                if (!isLive && audioSource != AudioSource.MUTE) syncPlayers()
            }
        })
    }

    val dual = displayMode == DisplayMode.DUAL && hasBoth
    val showsInstructor = hasInstructor && (videoSource == VideoSource.INSTRUCTOR || !hasEncoder)
    // 双画面坏了一路，另一路还能接着放，两路都坏才算放不了
    val playable = when {
        dual -> instructorStatus?.error == null || encoderStatus?.error == null
        showsInstructor -> instructorStatus?.error == null
        else -> encoderStatus?.error == null
    }

    @Composable
    fun Pane(instructor: Boolean, modifier: Modifier, label: String = "") {
        val status = if (instructor) instructorStatus else encoderStatus
        VideoPane(
            modifier, label, buffering = status?.buffering == true, error = status?.error,
            onRetry = { (if (instructor) instructorPlayer else encoderPlayer)?.let { retry(it) } },
        ) {
            if (instructor) instructorSurface(Modifier.fillMaxSize()) else encoderSurface(Modifier.fillMaxSize())
        }
    }

    VideoControls(
        controls, title, isPlaying,
        onPlay = { play ->
            // 暂停久了两路可能差开，先对齐再放
            if (play) syncPlayers()
            isPlaying = play
        },
        position = currentPosition, duration = duration, onSeek = { seekBoth(it) }, modifier = Modifier.fillMaxSize(),
        buffered = buffered, live = isLive, playable = playable, speed = playbackSpeed, onSpeed = { playbackSpeed = it },
        choices = choices, tools = listOf(FloatingTool(SoftIcons.Rotate.outline, strings.videoRotateScreen, onClick = rotate)), onBack = onBack,
    ) {
        when {
            dual && isLandscape -> Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
                Pane(true, Modifier.weight(1f).fillMaxHeight(), VideoSource.INSTRUCTOR.label)
                Pane(false, Modifier.weight(1f).fillMaxHeight(), VideoSource.ENCODER.label)
            }
            dual -> Column(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
                Pane(true, Modifier.weight(1f).fillMaxWidth(), VideoSource.INSTRUCTOR.label)
                Pane(false, Modifier.weight(1f).fillMaxWidth(), VideoSource.ENCODER.label)
            }
            else -> {
                Pane(showsInstructor, Modifier.fillMaxSize())
                // Media backends that need a surface even for the other audio track keep its original slot.
                val hidden = Modifier.size(1.dp).alpha(0f)
                if (showsInstructor && encoderPlayer?.retainsHiddenSurface == true) encoderSurface(hidden)
                if (!showsInstructor && instructorPlayer?.retainsHiddenSurface == true) instructorSurface(hidden)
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

private fun friendlyPlaybackError(event: VideoLaneEvent): String {
    val s = LmsStrings.of(AppLocale.current)
    return when (event) {
        VideoLaneEvent.NETWORK -> s.videoErrNetwork
        VideoLaneEvent.UNAVAILABLE -> s.videoErrUnavailable
        VideoLaneEvent.FORMAT -> s.videoErrFormat
        VideoLaneEvent.DECODER -> s.videoErrDecoder
        else -> s.videoErrGeneric
    }
}
