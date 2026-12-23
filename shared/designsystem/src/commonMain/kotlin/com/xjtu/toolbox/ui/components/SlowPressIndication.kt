package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.interaction.HoverInteraction
import com.xjtu.toolbox.ui.input.InputProfile
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.invalidateDraw
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.interfaces.HoldDownInteraction

/**
 * 全局按压反馈（替掉 miuix 默认那条很急的弹簧）：缓缓压灰，松手慢慢退掉。
 * 通过 `LocalIndication` 提供，列表行、卡片这些 miuix 组件都走它。
 * 手指按下和 miuix 的「按住」（`holdDownState`，比如下拉菜单开着时那一行）都算压着。
 *
 * 指针档（[InputProfile.Pointer]）按下、松开都快得多——鼠标点一下不到 100ms，照触屏的节奏点完还要灰半秒；
 * 另外指针停在上面时有一层更淡的底色。触屏档不看悬停。
 */
class SlowPressIndication(
    private val tint: Color,
    private val profile: InputProfile = InputProfile.Touch,
) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode =
        Node(interactionSource, tint, profile.isPointer)

    override fun equals(other: Any?): Boolean =
        other is SlowPressIndication && other.tint == tint && other.profile == profile

    override fun hashCode(): Int = 31 * tint.hashCode() + profile.hashCode()

    private class Node(
        private val source: InteractionSource,
        private val tint: Color,
        private val pointer: Boolean,
    ) : Modifier.Node(), DrawModifierNode {
        private val press = Animatable(0f)
        private var running: Job? = null
        private val hover = Animatable(0f)
        private var hoverRunning: Job? = null

        override fun onAttach() {
            coroutineScope.launch {
                var active = 0
                var hovering = 0
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press, is HoldDownInteraction.HoldDown -> active++
                        is PressInteraction.Release, is PressInteraction.Cancel, is HoldDownInteraction.Release ->
                            active = (active - 1).coerceAtLeast(0)
                        is HoverInteraction.Enter, is HoverInteraction.Exit -> {
                            if (pointer) {
                                hovering = (hovering + if (interaction is HoverInteraction.Enter) 1 else -1).coerceAtLeast(0)
                                val target = if (hovering > 0) 1f else 0f
                                hoverRunning?.cancel()
                                hoverRunning = launch { hover.animateTo(target, tween(HOVER_MS)) { invalidateDraw() } }
                            }
                            return@collect
                        }
                        else -> return@collect
                    }
                    val down = active > 0
                    running?.cancel()
                    running = launch {
                        if (down) {
                            press.animateTo(1f, tween(if (pointer) PressTiming.POINTER_IN_MS else PressTiming.TOUCH_IN_MS, easing = LinearOutSlowInEasing)) { invalidateDraw() }
                        } else {
                            // 轻点也要看得见：至少压到一半再退
                            if (press.value < 0.5f) press.animateTo(0.5f, tween(if (pointer) PressTiming.POINTER_IN_MS else 90)) { invalidateDraw() }
                            press.animateTo(0f, tween(if (pointer) PressTiming.POINTER_OUT_MS else PressTiming.TOUCH_OUT_MS, easing = FastOutSlowInEasing)) { invalidateDraw() }
                        }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            // 按下盖过悬停，两层不相加
            val a = maxOf(PRESS_ALPHA * press.value, HOVER_ALPHA * hover.value)
            if (a > 0f) drawRect(tint.copy(alpha = a))
        }
    }

    private companion object {
        const val PRESS_ALPHA = 0.08f
        const val HOVER_ALPHA = 0.04f
        const val HOVER_MS = 80
    }
}

/** 按压压暗的节奏：全局反馈和会变形的元素（`MorphSource`）共用一份，接手那一帧才对得上。 */
internal object PressTiming {
    const val TOUCH_IN_MS = 220
    const val TOUCH_OUT_MS = 460
    const val POINTER_IN_MS = 50
    const val POINTER_OUT_MS = 120
}
