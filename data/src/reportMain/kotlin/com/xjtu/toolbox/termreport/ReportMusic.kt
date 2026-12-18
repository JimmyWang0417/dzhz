package com.xjtu.toolbox.termreport

import androidx.compose.runtime.*
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

interface MusicOutput {
    fun prepare(url: String, ready: () -> Unit, failed: () -> Unit)
    fun output(play: Boolean, volume: Float)
    fun release()
}

// Match the entire authority before preserving the signed path/query byte for byte.
private val cdn = Regex("""https?://(?:[a-z0-9-]+\.)*music\.126\.net(?::443)?/[^?#]+\.mp3(?:\?[^#]*)?""", RegexOption.IGNORE_CASE)

internal suspend fun songLocation(id: Long, request: suspend (String) -> Pair<Int, String?>): String? {
    if (id != TERM_SONG_ID && id != YEAR_SONG_ID) return null
    val (code, url) = request("https://music.163.com/song/media/outer/url?id=$id.mp3")
    if (code !in listOf(301, 302, 303, 307, 308) || url == null ||
        url.any { it.isWhitespace() || it.isISOControl() || it == '\\' } || !cdn.matches(url)) return null
    return "https://" + url.substringAfter("://")
}

internal suspend fun playReportMusic(
    songId: Long,
    enabled: Flow<Boolean>,
    request: suspend (String) -> Pair<Int, String?>,
    create: () -> MusicOutput,
    state: (MusicState) -> Unit,
    failed: () -> Unit,
) {
    var current: MusicOutput? = null
    val error = MutableStateFlow(false)
    try {
        enabled.combine(error) { play, broken ->
            check(!broken)
            play
        }.distinctUntilChanged().collectLatest { play ->
            if (!play) {
                current?.output(false, 0f)
                state(MusicState.OFF)
                return@collectLatest
            }
            if (current == null) {
                state(MusicState.LOADING)
                val url = checkNotNull(withTimeoutOrNull(8_000) { songLocation(songId, request) })
                currentCoroutineContext().ensureActive()
                val candidate = create()
                val ready = CompletableDeferred<Unit>()
                var rejected = false
                try {
                    candidate.prepare(url, { ready.complete(Unit) }, {
                        rejected = true
                        if (current === candidate) error.value = true
                        else ready.completeExceptionally(IllegalStateException("Audio unavailable"))
                    })
                    checkNotNull(withTimeoutOrNull(15_000) { ready.await() })
                    currentCoroutineContext().ensureActive()
                    check(!rejected)
                    current = candidate
                } finally {
                    if (current !== candidate) candidate.release()
                }
            }
            val player = checkNotNull(current)
            player.output(true, 0f)
            state(MusicState.PLAYING)
            for (step in 1..20) {
                delay(70)
                player.output(true, 0.6f * step / 20)
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        currentCoroutineContext().ensureActive()
        failed()
    } finally {
        val last = current
        current = null
        last?.release()
        state(MusicState.OFF)
    }
}

@Composable
fun ReportMusic(
    songId: Long, playing: Boolean, onStateChange: (MusicState) -> Unit, onFailed: () -> Unit,
    request: suspend (String) -> Pair<Int, String?>, create: () -> MusicOutput,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val visible = LocalPageVisible.current
    val state by rememberUpdatedState(onStateChange)
    val failed by rememberUpdatedState(onFailed)
    val switchedOn by rememberUpdatedState(playing)
    var attempt by remember(songId) { mutableIntStateOf(0) }
    LaunchedEffect(songId, lifecycle, visible, attempt) {
        val enabled = lifecycle.currentStateFlow.combine(snapshotFlow { switchedOn && visible.value }) { stage, shown ->
            shown && stage.isAtLeast(Lifecycle.State.RESUMED)
        }
        playReportMusic(songId, enabled, request, create, { state(it) }, {
            failed()
            attempt++
        })
    }
}
