package com.xjtu.toolbox.agent.rive

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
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
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigDriver
import com.xjtu.toolbox.agent.PidaiRigInputs
import com.xjtu.toolbox.agent.PidaiRigRenderer
import com.xjtu.toolbox.agent.PidaiRigSink
import io.github.dzhz.ui.rive.RiveAnimation
import io.github.dzhz.ui.rive.RiveBinding
import io.github.dzhz.ui.rive.RiveProperty
import io.github.dzhz.ui.rive.RiveSession
import io.github.dzhz.ui.rive.RiveSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.TimeSource

/** Shared Rive binding matching [PidaiRigContract]. */
val PIDAI_RIVE_BINDING = RiveBinding(
    viewModelName = "Pidai",
    required = PidaiRigContract.properties.mapValues { (_, kind) -> kind.toRiveProperty() },
    optional = mapOf(PidaiRigContract.SIDE to RiveProperty.NUMBER),
)

private fun PidaiRigContract.Kind.toRiveProperty(): RiveProperty = when (this) {
    PidaiRigContract.Kind.NUMBER -> RiveProperty.NUMBER
    PidaiRigContract.Kind.TRIGGER -> RiveProperty.TRIGGER
}

/** Lazy static preview image loader shared by Desktop, Web, and HarmonyOS. */
class LazyStill(private val load: suspend () -> ImageBitmap?) {
    private var cached by mutableStateOf<ImageBitmap?>(null)
    private val loading = Mutex()

    @Composable
    operator fun invoke(modifier: Modifier) {
        LaunchedEffect(this) {
            // Animation readiness can remove the loading preview while a thumbnail still needs it.
            loading.withLock {
                if (cached != null) return@withLock
                try {
                    cached = load()
                } catch (failure: Throwable) {
                    // Wasm's JsException is not necessarily an Exception. Keep cancellation and fatal errors visible.
                    if (failure is CancellationException || failure is Error) throw failure
                }
            }
        }
        val image = cached
        if (image == null) Spacer(modifier) else Image(image, contentDescription = null, modifier = modifier)
    }
}

/**
 * Shared [PidaiRigRenderer] backed by `compose-dzhz-ui`'s [RiveAnimation] and [RiveSession].
 */
class RivePidaiRigRenderer(
    private val source: RiveSource,
    private val still: @Composable (Modifier) -> Unit,
) : PidaiRigRenderer {
    constructor(
        source: RiveSource,
        loadStill: suspend () -> ImageBitmap?,
    ) : this(source = source, still = LazyStill(loadStill).let { lazy -> { modifier -> lazy(modifier) } })

    @Composable
    override fun Still(modifier: Modifier) = still(modifier)

    @Composable
    override fun Render(
        inputs: PidaiRigInputs,
        modifier: Modifier,
        onReady: () -> Unit,
        onFailed: () -> Unit,
    ) {
        val ready by rememberUpdatedState(onReady)
        val fail by rememberUpdatedState(onFailed)
        val currentInputs by rememberUpdatedState(inputs)
        var session by remember(source) { mutableStateOf<RiveSession?>(null) }
        val activeSession = session
        val driver = remember(activeSession) {
            activeSession?.let { current ->
                PidaiRigDriver(
                    sink = object : PidaiRigSink {
                        override fun number(name: String, value: Float) = current.number(name, value)
                        override fun fire(name: String) = current.fire(name)
                    },
                    sided = PidaiRigContract.SIDE in current.properties,
                )
            }
        }
        val isPlaying = activeSession?.isPlaying == true
        LaunchedEffect(driver, isPlaying) {
            val current = driver ?: return@LaunchedEffect
            if (!isPlaying) return@LaunchedEffect
            var last = TimeSource.Monotonic.markNow()
            while (true) {
                val now = TimeSource.Monotonic.markNow()
                val dt = ((now - last).inWholeMicroseconds / 1e6f).coerceAtMost(0.1f)
                last = now
                val active = current.step(dt, currentInputs)
                if (active) withFrameNanos { } else delay(33)
            }
        }
        RiveAnimation(
            source = source,
            binding = PIDAI_RIVE_BINDING,
            modifier = modifier,
            onReady = { next ->
                session = next
                ready()
            },
            onFailed = {
                session = null
                fail()
            },
            // BloubBotIcon supplies the first preview. Once ready, it no longer does so
            // when reduced motion replaces the player or the player is being remounted.
            fallback = { if (session != null) Still(Modifier) },
        )
    }
}
