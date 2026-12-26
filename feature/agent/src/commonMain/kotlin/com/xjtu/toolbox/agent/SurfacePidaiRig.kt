package com.xjtu.toolbox.agent

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Whale
import com.xjtu.toolbox.platform.decodeImageFull
import com.xjtu.toolbox.ui.components.LocalPageSettling
import com.xjtu.toolbox.ui.components.LocalPageVisible
import kotlinx.coroutines.delay
import kotlin.time.TimeSource

private const val DEFAULT_VIEW_MODEL = "Pidai"

/** Host-provided native texture surface for rendering Rive assets without coupling shared code to any SDK. */
interface NativeRiveSurface {
    suspend fun loadStillBytes(path: String): ByteArray?

    @Composable
    fun Surface(
        assetPath: String,
        viewModelName: String,
        playing: Boolean,
        modifier: Modifier,
        onReady: (schema: Map<String, PidaiRigContract.Kind?>, sink: PidaiRigSink) -> Unit,
        onFailed: () -> Unit,
    )
}

/** Shared [PidaiRigRenderer] driven by a host-supplied [NativeRiveSurface]. */
class SurfacePidaiRigRenderer(
    private val assetPath: String,
    private val stillPath: String,
    private val surface: NativeRiveSurface,
    private val viewModelName: String = DEFAULT_VIEW_MODEL,
) : PidaiRigRenderer {
    private var cachedStill: ImageBitmap? = null
    private var stillAttempted = false

    @Composable
    override fun Still(modifier: Modifier) {
        var bitmap by remember(stillPath) { mutableStateOf(cachedStill) }
        LaunchedEffect(stillPath) {
            if (stillAttempted || bitmap != null) return@LaunchedEffect
            stillAttempted = true
            val decoded = surface.loadStillBytes(stillPath)?.let(::decodeImageFull)
            if (decoded != null) {
                cachedStill = decoded
                bitmap = decoded
            }
        }
        bitmap?.let { Image(it, contentDescription = null, modifier = modifier) }
    }

    @Composable
    override fun Render(
        inputs: PidaiRigInputs,
        modifier: Modifier,
        onReady: () -> Unit,
        onFailed: () -> Unit,
    ) {
        val ready by rememberUpdatedState(onReady)
        val fail by rememberUpdatedState(onFailed)
        val visible = LocalPageVisible.current.value && !LocalPageSettling.current.value
        var driver by remember(assetPath) { mutableStateOf<PidaiRigDriver?>(null) }
        var failed by remember(assetPath) { mutableStateOf(false) }

        LaunchedEffect(driver, visible) {
            val activeDriver = driver ?: return@LaunchedEffect
            if (!visible || failed) return@LaunchedEffect
            val clock = TimeSource.Monotonic
            var last = clock.markNow()
            while (true) {
                val now = clock.markNow()
                val dt = ((now - last).inWholeNanoseconds / 1e9f).coerceIn(0f, 0.1f)
                last = now
                val active = activeDriver.step(dt, inputs)
                if (active) withFrameNanos { } else delay(33)
            }
        }

        if (failed) return
        surface.Surface(
            assetPath = assetPath,
            viewModelName = viewModelName,
            playing = visible,
            modifier = modifier,
            onReady = { schema, sink ->
                if (failed) return@Surface
                val missing = PidaiRigContract.missing(schema)
                if (missing.isNotEmpty()) {
                    failed = true
                    fail()
                    return@Surface
                }
                val sided = schema[PidaiRigContract.SIDE] == PidaiRigContract.Kind.NUMBER
                val next = PidaiRigDriver(sink, sided)
                driver = next
                ready()
                next.repaint()
            },
            onFailed = {
                if (!failed) {
                    failed = true
                    fail()
                }
            },
        )
    }
}

/** Register the built-in rigged characters using a host-supplied [NativeRiveSurface]. */
fun installSurfacePidaiRigs(surface: NativeRiveSurface) {
    PidaiRigHost.renderers = mapOf(
        Whale.id to SurfacePidaiRigRenderer("rive/pidai_whale.riv", "rive/pidai_whale.webp", surface),
        Kitten.id to SurfacePidaiRigRenderer("rive/pidai_cat.riv", "rive/pidai_cat.webp", surface),
    )
}
