package com.xjtu.toolbox.agent.rive

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.xjtu.toolbox.agent.PidaiBeat
import com.xjtu.toolbox.agent.PidaiRigHost
import com.xjtu.toolbox.agent.PidaiRigInputs
import com.xjtu.toolbox.agent.bot.cast.Kitten
import com.xjtu.toolbox.agent.bot.cast.Sleepy
import com.xjtu.toolbox.agent.bot.cast.Whale
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.TimeSource

/** 随包带的本机运行时通过 compose-dzhz-ui:rive 加载，每只角色都能画到 Compose 场景里。 */
class DesktopRiveTest {

    private class ResumedOwner : LifecycleOwner {
        private val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun checkRendered(characterId: String, label: String) {
        var ready = false
        var failed = false
        installPidaiRive()
        val rig = PidaiRigHost.renderers.getValue(characterId)
        val inputs = PidaiRigInputs({ PidaiBeat.REST }, { null }, { null }, { 0 }, { 0 }, { 0f })
        val clock = StandardTestDispatcher()
        val owner = ResumedOwner()
        val scene = ImageComposeScene(144, 144, Density(1f), coroutineContext = clock) {
            androidx.compose.runtime.CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                rig.Render(inputs, Modifier.fillMaxSize(), onReady = { ready = true }, onFailed = { failed = true })
            }
        }
        try {
            val start = TimeSource.Monotonic.markNow()
            var after = 0
            while (after < 5 && start.elapsedNow().inWholeSeconds < 20) {
                Thread.sleep(16)
                clock.scheduler.advanceTimeBy(40)
                clock.scheduler.runCurrent()
                scene.render(System.nanoTime()).close()
                if (ready) after++
            }
            assertFalse(failed, "$label 报了失败")
            assertTrue(ready, "$label 一直没就绪")
            val pixels = checkNotNull(Bitmap.makeFromImage(scene.render(System.nanoTime())).readPixels())
            assertTrue((3 until pixels.size step 4).count { pixels[it] != 0.toByte() } > 2_000, "$label 界面上没画出来")
        } finally {
            scene.close()
        }
    }

    @Test
    fun `大肥鱼`() = checkRendered(Whale.id, "大肥鱼")

    @Test
    fun `橘猫`() = checkRendered(Kitten.id, "橘猫")

    @Test
    fun `早八人`() = checkRendered(Sleepy.id, "早八人")
}
