package com.xjtu.toolbox.agent.rive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.agent.PidaiBeat
import com.xjtu.toolbox.agent.PidaiRigInputs
import io.github.dzhz.ui.motion.LocalReducedEffects
import io.github.dzhz.ui.rive.RiveSink
import io.github.dzhz.ui.rive.RiveSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher

@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class LazyStillTest {
    private val clock = StandardTestDispatcher()

    private fun scene(content: @Composable () -> Unit): ImageComposeScene {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
        }
        return ImageComposeScene(64, 64, coroutineContext = clock) {
            CompositionLocalProvider(LocalLifecycleOwner provides owner, content = content)
        }
    }

    private fun ImageComposeScene.advance() {
        repeat(6) {
            Snapshot.sendApplyNotifications()
            clock.scheduler.advanceTimeBy(16)
            render(clock.scheduler.currentTime * 1_000_000L).close()
            clock.scheduler.runCurrent()
        }
    }

    @Test
    fun thumbnailRetriesCancelledPreviewAndSharesSuccessfulLoad() {
        var attempts = 0
        val preview = LazyStill {
            if (++attempts == 1) awaitCancellation()
            ImageBitmap(2, 2)
        }
        var loading by mutableStateOf(true)
        var thumbnail by mutableStateOf(false)
        val scene = scene {
            if (loading) preview(Modifier)
            if (thumbnail) preview(Modifier)
        }
        try {
            scene.advance()
            thumbnail = true
            scene.advance()
            assertEquals(1, attempts)
            loading = false
            scene.advance()
            assertEquals(2, attempts)
            loading = true
            scene.advance()
            assertEquals(2, attempts)
        } finally {
            scene.close()
        }
    }

    @Test
    fun failedOrEmptyLoadCanRetryOnRemount() {
        var attempts = 0
        val preview = LazyStill {
            when (++attempts) {
                1 -> error("load failed")
                2 -> null
                3 -> throw Throwable("failed JS fetch")
                else -> ImageBitmap(2, 2)
            }
        }
        var mount by mutableStateOf(0)
        val scene = scene { key(mount) { preview(Modifier) } }
        try {
            repeat(5) { mount = it; scene.advance() }
            assertEquals(4, attempts)
        } finally {
            scene.close()
        }
    }

    @Test
    fun reducedEffectsAfterReadinessShowsExactlyOnePreview() {
        var reduced by mutableStateOf(false)
        var ready by mutableStateOf(false)
        var previews = 0
        var finish: (() -> Unit)? = null
        val sink = object : RiveSink {
            override fun number(name: String, value: Float) = Unit
            override fun fire(name: String) = Unit
        }
        val source = RiveSource { binding, _, _, report, _ ->
            DisposableEffect(Unit) {
                finish = { report(binding.required, sink) }
                onDispose { finish = null }
            }
        }
        val rig = RivePidaiRigRenderer(source, still = {
            DisposableEffect(Unit) {
                previews++
                onDispose { previews-- }
            }
        })
        val inputs = PidaiRigInputs({ PidaiBeat.REST }, { null }, { null }, { 0 }, { 0 }, { 0f })
        val scene = scene {
            CompositionLocalProvider(LocalReducedEffects provides reduced) {
                Box(Modifier.fillMaxSize()) {
                    rig.Render(inputs, Modifier.matchParentSize(), onReady = { ready = true }, onFailed = { error("failed") })
                    if (!ready) rig.Still(Modifier.matchParentSize())
                }
            }
        }
        try {
            scene.advance()
            assertEquals(1, previews)
            assertNotNull(finish).invoke()
            scene.advance()
            assertEquals(0, previews)
            reduced = true
            scene.advance()
            assertEquals(1, previews)
            reduced = false
            scene.advance()
            assertEquals(1, previews)
            assertNotNull(finish).invoke()
            scene.advance()
            assertEquals(0, previews)
        } finally {
            scene.close()
        }
    }
}
