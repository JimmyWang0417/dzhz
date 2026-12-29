package com.xjtu.toolbox.agent.rive

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import com.xjtu.toolbox.agent.PidaiRigContract
import com.xjtu.toolbox.agent.PidaiRigDriver
import com.xjtu.toolbox.agent.PidaiRigInputs
import com.xjtu.toolbox.agent.PidaiRigRenderer
import com.xjtu.toolbox.agent.PidaiRigSink
import com.xjtu.toolbox.agent.rive.l10n.AgentRiveStrings
import io.github.dzhz.ui.page.LocalPageSettling
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlin.time.TimeSource

/** 契约里的 ViewModel 名。 */
internal const val VIEW_MODEL = "Pidai"

/** 一只打开了的角色：往里写属性、推进、画进一块像素。只在界面线程用。 */
internal interface RigPlayer : PidaiRigSink {
    /** 素材有没有 [PidaiRigContract.SIDE]。 */
    val sided: Boolean

    /** 推进 [seconds] 秒。返回 false 表示已经静止，再写属性之前画面不会变。 */
    fun advance(seconds: Float): Boolean

    fun draw(size: IntSize): ImageBitmap

    fun close()
}

/**
 * 桌面和网页的画法：运行时把角色画进一块像素，再当图片贴到 Compose 上。
 *
 * 不嵌原生视图或网页画布：小岱要被整只歪倒、压扁（`PidaiMotion.pose`），外面的视图跟不了图层变换，还会盖住弹窗。
 */
internal class PixelRigRenderer(
    private val open: suspend () -> RigPlayer,
    private val loadStill: suspend () -> ImageBitmap?,
) : PidaiRigRenderer {
    private var still by mutableStateOf<ImageBitmap?>(null)

    @Composable
    override fun Still(modifier: Modifier) {
        LaunchedEffect(this) { if (still == null) still = runCatching { loadStill() }.getOrNull() }
        val image = still
        if (image == null) Spacer(modifier) else Image(image, contentDescription = null, modifier = modifier)
    }

    @Composable
    override fun Render(inputs: PidaiRigInputs, modifier: Modifier, onReady: () -> Unit, onFailed: () -> Unit) {
        val ready by rememberUpdatedState(onReady)
        val fail by rememberUpdatedState(onFailed)
        // 页面盖住或正在转场时停下（与内置角色同一条规则）
        val visible by rememberUpdatedState(LocalPageVisible.current.value && !LocalPageSettling.current.value)
        var size by remember { mutableStateOf(IntSize.Zero) }
        // 每帧画在同一块像素上，对象没换也要重画
        var frame by remember(this) { mutableStateOf<ImageBitmap?>(null, neverEqualPolicy()) }
        LaunchedEffect(this) {
            var player: RigPlayer? = null
            try {
                player = open()
                play(player, inputs, visible = { visible }, size = { size }) {
                    if (frame == null) ready()
                    frame = it
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // 缺原生库是 Error，不是 Exception
                println(AgentRiveStrings.current.rigRenderFallback(e))
                fail()
            } finally {
                player?.close()
            }
        }
        Canvas(modifier.onSizeChanged { size = it }) {
            frame?.let { drawImage(it, dstSize = IntSize(this.size.width.toInt(), this.size.height.toInt())) }
        }
    }

    private suspend fun play(player: RigPlayer, inputs: PidaiRigInputs, visible: () -> Boolean, size: () -> IntSize, show: (ImageBitmap) -> Unit): Nothing {
        var written = false
        val driver = PidaiRigDriver(
            object : PidaiRigSink {
                override fun number(name: String, value: Float) = player.number(name, value).also { written = true }
                override fun fire(name: String) = player.fire(name).also { written = true }
            },
            player.sided,
        )
        var last = TimeSource.Monotonic.markNow()
        var drawn = IntSize.Zero
        var moving = true
        while (true) {
            if (!visible()) {
                snapshotFlow(visible).first { it }
                last = TimeSource.Monotonic.markNow()
            }
            val now = TimeSource.Monotonic.markNow()
            // 卡了很久再回来，不一口气补播
            val seconds = ((now - last).inWholeMicroseconds / 1e6f).coerceAtMost(0.1f)
            last = now
            val active = driver.step(seconds, inputs)
            val want = size()
            if (written || moving || want != drawn) {
                written = false
                moving = player.advance(seconds)
                if (want.width > 0 && want.height > 0) {
                    show(player.draw(want))
                    drawn = want
                }
            }
            // 静止时放慢轮询，不排界面帧；高刷新率的屏幕上最多画到约 60 帧
            if (active || moving) {
                do withFrameNanos { } while (last.elapsedNow().inWholeMilliseconds < MIN_FRAME_MS)
            } else {
                delay(33)
            }
        }
    }

    private companion object {
        const val MIN_FRAME_MS = 13
    }
}

/** 素材缺属性就抛出来，按加载失败处理。[has] 回答有没有这个名字、这个类型的属性。返回有没有可选的 `side`。 */
internal fun checkRig(has: (name: String, kind: PidaiRigContract.Kind) -> Boolean): Boolean {
    val missing = PidaiRigContract.properties.filterNot { (name, kind) -> has(name, kind) }.keys
    check(missing.isEmpty()) { AgentRiveStrings.current.rigMissingProperties(missing) }
    return has(PidaiRigContract.SIDE, PidaiRigContract.Kind.NUMBER)
}
