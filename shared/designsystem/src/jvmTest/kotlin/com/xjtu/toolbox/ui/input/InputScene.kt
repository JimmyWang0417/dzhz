@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class, InternalComposeUiApi::class)

package com.xjtu.toolbox.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher

/** 离屏场景 + 虚拟时钟：按真实输入路径送鼠标、触摸、按键事件。尺寸固定 400×800、密度 1。 */
internal class InputScene private constructor(
    private val scene: ImageComposeScene,
    private val clock: TestDispatcher,
) {
    private var now = 0L

    fun frame(ms: Long = 16) {
        clock.scheduler.advanceTimeBy(ms)
        now += ms
        scene.render(now * 1_000_000)
        clock.scheduler.runCurrent()
    }

    /** 看图用：给环境变量 `COUI_SCENE_DIR` 时存一张当前画面。 */
    fun shot(name: String) {
        val dir = System.getenv("COUI_SCENE_DIR") ?: return
        now += 16
        clock.scheduler.advanceTimeBy(16)
        scene.render(now * 1_000_000).use { java.io.File(dir, "$name.png").writeBytes(it.encodeToData()!!.bytes) }
    }

    /** 当前画面上一点的亮度，0 黑 1 白。 */
    fun luminance(x: Int, y: Int): Float {
        now += 16
        clock.scheduler.advanceTimeBy(16)
        return scene.render(now * 1_000_000).use { androidx.compose.ui.graphics.Color(org.jetbrains.skia.Bitmap.makeFromImage(it).getColor(x, y)).luminance() }
    }

    /** 走一帧，取回整张画面的像素（BGRA）。 */
    fun framePixels(): ByteArray {
        clock.scheduler.advanceTimeBy(16)
        now += 16
        val pixels = scene.render(now * 1_000_000).use { image -> org.jetbrains.skia.Bitmap.makeFromImage(image).use { checkNotNull(it.readPixels()) } }
        clock.scheduler.runCurrent()
        return pixels
    }

    fun advance(ms: Long) = repeat((ms / 16).toInt() + 1) { frame() }

    fun hover(at: Offset) {
        scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = now, type = PointerType.Mouse)
        advance(400)
    }

    fun click(at: Offset, button: PointerButton = PointerButton.Primary) {
        val held = PointerButtons(
            isPrimaryPressed = button == PointerButton.Primary,
            isSecondaryPressed = button == PointerButton.Secondary,
        )
        scene.sendPointerEvent(PointerEventType.Move, at, timeMillis = now, type = PointerType.Mouse)
        scene.sendPointerEvent(PointerEventType.Press, at, timeMillis = now, type = PointerType.Mouse, buttons = held, button = button)
        frame()
        scene.sendPointerEvent(PointerEventType.Release, at, timeMillis = now, type = PointerType.Mouse, buttons = PointerButtons(), button = button)
        advance(400)
    }

    fun rightClick(at: Offset) = click(at, PointerButton.Secondary)

    /** 按下后立刻拖走，中间不停留。 */
    fun drag(from: Offset, to: Offset, type: PointerType, button: PointerButton = PointerButton.Primary) {
        val held = PointerButtons(
            isPrimaryPressed = button == PointerButton.Primary,
            isSecondaryPressed = button == PointerButton.Secondary,
        )
        scene.sendPointerEvent(PointerEventType.Press, from, timeMillis = now, type = type, buttons = held, button = button)
        for (step in 1..10) {
            frame()
            scene.sendPointerEvent(PointerEventType.Move, from + (to - from) * (step / 10f), timeMillis = now, type = type, buttons = held)
        }
        scene.sendPointerEvent(PointerEventType.Release, to, timeMillis = now, type = type, buttons = PointerButtons(), button = button)
        advance(800)
    }

    /** 一根手指：按下、挪动、抬起分开送，中间可以停下来看状态。 */
    fun touchDown(at: Offset) = touch(PointerEventType.Press, at, pressed = true)
    fun touchMove(at: Offset) = touch(PointerEventType.Move, at, pressed = true)
    fun touchUp(at: Offset) = touch(PointerEventType.Release, at, pressed = false)

    private fun touch(event: PointerEventType, at: Offset, pressed: Boolean) {
        scene.sendPointerEvent(event, at, timeMillis = now, type = PointerType.Touch,
            buttons = PointerButtons(isPrimaryPressed = pressed), button = PointerButton.Primary)
        frame()
    }

    fun wheel(at: Offset, deltaY: Float, ctrl: Boolean) {
        scene.sendPointerEvent(
            PointerEventType.Scroll, at, scrollDelta = Offset(0f, deltaY), timeMillis = now, type = PointerType.Mouse,
            keyboardModifiers = PointerKeyboardModifiers(isCtrlPressed = ctrl),
        )
        advance(200)
    }

    fun press(key: Key, ctrl: Boolean = false) {
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyDown, isCtrlPressed = ctrl))
        frame()
        scene.sendKeyEvent(KeyEvent(key, KeyEventType.KeyUp, isCtrlPressed = ctrl))
        advance(800)
    }

    /** 文字或无障碍描述为 [label] 的节点中心；没有时为 null。 */
    fun find(label: String): Offset? {
        fun walk(node: SemanticsNode): SemanticsNode? {
            val texts = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
            val described = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            if (label in texts || label in described) return node
            return node.children.firstNotNullOfOrNull(::walk)
        }
        return scene.semanticsOwners.firstNotNullOfOrNull { walk(it.rootSemanticsNode) }?.boundsInRoot?.center
    }

    companion object {
        fun run(profile: InputProfile, content: @Composable () -> Unit, block: InputScene.() -> Unit) {
            val clock = StandardTestDispatcher()
            val scene = ImageComposeScene(400, 800, Density(1f), coroutineContext = clock) {
                XJTUToolBoxTheme(darkModeOverride = "light", inputProfile = profile, content = content)
            }
            try {
                InputScene(scene, clock).apply {
                    advance(100)
                    block()
                }
            } finally {
                scene.close()
            }
        }
    }
}
