package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.interop.ArkUIView
import androidx.compose.ui.napi.js
import androidx.compose.ui.platform.LocalWindowInfo
import com.xjtu.toolbox.lms.lmsVideoRequestHeaders
import com.xjtu.toolbox.media.MobileVideoBackend
import com.xjtu.toolbox.media.MobileVideoPlayer
import com.xjtu.toolbox.media.VideoLane
import com.xjtu.toolbox.media.VideoLaneEvent
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.media.VideoPlayerHost
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal class HarmonyVideoPlayer(
    allowLocalReplay: (String) -> Boolean = { false },
    ownsAccount: () -> Boolean,
) : VideoPlayerHost {
    private val ownsAccount = VideoAccess(ownsAccount, allowLocalReplay)

    @Composable
    override fun Play(request: VideoPlayRequest, onClose: () -> Unit) {
        val backend = remember(request.isLive) { HarmonyVideoBackend(request.isLive, ownsAccount) }
        MobileVideoPlayer(request, backend, onClose)
    }
}

private class VideoAccess(
    private val isCurrent: () -> Boolean,
    val allowLocalReplay: (String) -> Boolean,
) : () -> Boolean {
    override fun invoke() = isCurrent()
}

private class HarmonyVideoBackend(
    private val live: Boolean,
    private val ownsAccount: VideoAccess,
) : MobileVideoBackend {
    override fun create(headers: Map<String, String>) =
        HarmonyVideoLane(headers, live, ownsAccount, ownsAccount.allowLocalReplay)

    @Composable
    override fun Fullscreen(showControls: Boolean, wantsLandscape: Boolean, content: @Composable (Boolean) -> Unit) {
        val size = LocalWindowInfo.current.containerSize
        val landscape = size.width > size.height
        val token = remember { Host.newSignalId().toString() }
        LaunchedEffect(token, wantsLandscape, showControls) {
            if (ownsAccount()) Host.post("videoWindow", token, buildJsonObject {
                put("landscape", wantsLandscape)
                put("controls", showControls)
            }.toString())
        }
        DisposableEffect(token) {
            onDispose { Host.post("videoWindow", token, "restore") }
        }
        content(landscape)
    }
}

/** Time and state arrive from AVPlayer events. Reading the clock does not call ArkTS. */
internal class HarmonyVideoLane(
    private val headers: Map<String, String>,
    private val live: Boolean,
    private val ownsAccount: () -> Boolean,
    private val allowLocalReplay: (String) -> Boolean = { false },
    private val audioOnly: Boolean = false,
    private val loop: Boolean = false,
) : VideoLane {
    private val id = Host.newSignalId()
    private var revision = 0
    private var listener: ((VideoLaneEvent) -> Unit)? = null
    override var positionMs: Long = 0L
        private set
    override var durationMs: Long = 0L
        private set
    override val retainsHiddenSurface = true

    override fun observe(listener: (VideoLaneEvent) -> Unit) {
        this.listener = listener
        sessions[id] = this
    }

    override fun prepare(url: String, mimeType: String?, positionMs: Long?) {
        if (!ownsAccount()) return
        val local = url.takeIf { !live && it.startsWith(LOCAL_REPLAY_PREFIX) }?.removePrefix(LOCAL_REPLAY_PREFIX)
        val permittedSource = if (local != null) allowLocalReplay(local) else {
            val target = runCatching { Url(url) }.getOrNull()
            target != null && target.protocol == URLProtocol.HTTPS && target.host.isNotBlank() &&
                target.user == null && target.password == null && url.none { it.isISOControl() || it == '\\' }
        }
        if (!permittedSource) {
            listener?.invoke(VideoLaneEvent.UNAVAILABLE)
            return
        }
        this.positionMs = positionMs ?: 0L
        durationMs = 0
        revision++
        val permitted = if (local == null && !audioOnly) lmsVideoRequestHeaders(url) else emptyMap()
        post("videoPrepare") {
            put("revision", revision)
            put("url", if (local == null) url else "")
            local?.let { put("localReplay", it) }
            put("live", live)
            if (audioOnly) {
                put("audioOnly", true)
                put("loop", loop)
            }
            val mime = mimeType?.lowercase()
            put("hls", mime == "application/x-mpegurl" || mime == "application/vnd.apple.mpegurl")
            positionMs?.let { put("position", it) }
            put("headers", buildJsonObject {
                headers.forEach { (name, value) ->
                    if (permitted[name] == value) put(name, value)
                }
            })
        }
    }

    override fun applyOutput(video: Boolean, audio: Boolean, volume: Float, focus: Boolean, play: Boolean) {
        post("videoOutput") {
            put("volume", if (audio) volume else 0f)
            put("focus", focus)
            put("play", play)
        }
    }

    override fun speed(value: Float) {
        if (!live) post("videoSpeed") { put("speed", value) }
    }

    override fun seekTo(positionMs: Long) {
        if (!live) post("videoSeek") { put("position", positionMs.coerceAtLeast(0)) }
    }

    private fun post(op: String, message: JsonObjectBuilder.() -> Unit) {
        if (ownsAccount()) Host.post(op, id.toString(), buildJsonObject(message).toString())
    }

    override fun release() {
        sessions.remove(id)
        listener = null
        Host.post("videoRelease", id.toString())
    }

    @Composable
    override fun Surface(modifier: Modifier) {
        val parameters = remember(id) { js { "lane"(id) } }
        ArkUIView(
            name = "DzhzVideoSurface",
            modifier = modifier,
            parameter = parameters,
            background = Color.Transparent,
            interactive = false,
            stopPropagation = false,
        )
    }

    companion object {
        private val sessions = mutableMapOf<Int, HarmonyVideoLane>()

        fun detach() {
            sessions.clear()
        }

        fun receive(id: Int, event: Int, message: String) {
            val lane = sessions[id]?.takeIf { it.ownsAccount() } ?: return
            if (message.length > 80 || message.substringBefore(':').toIntOrNull() != lane.revision) return
            if (event == 30) {
                val clock = message.substringAfter(':')
                val time = clock.substringBefore(':').toLongOrNull() ?: return
                val duration = clock.substringAfter(':').toLongOrNull() ?: return
                lane.positionMs = time.coerceAtLeast(0)
                lane.durationMs = duration.coerceAtLeast(0)
                return
            }
            val changed = when (event) {
                31 -> VideoLaneEvent.BUFFERING
                32 -> VideoLaneEvent.READY
                33 -> VideoLaneEvent.IDLE
                34 -> VideoLaneEvent.FOCUS_LOSS
                35 -> VideoLaneEvent.NETWORK
                36 -> VideoLaneEvent.UNAVAILABLE
                37 -> VideoLaneEvent.FORMAT
                38 -> VideoLaneEvent.DECODER
                39 -> VideoLaneEvent.FAILED
                else -> return
            }
            lane.listener?.invoke(changed)
        }
    }
}
