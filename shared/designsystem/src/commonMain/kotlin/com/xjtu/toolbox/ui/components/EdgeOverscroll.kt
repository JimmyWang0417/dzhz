package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.xjtu.toolbox.ui.rememberHaptics
import kotlin.math.abs
import top.yukonga.miuix.kmp.utils.overScrollVertical as miuixOverScrollVertical

/**
 * 列表到头的回弹：手感就是 MIUIX 的，另加到边轻震——甩到头一下，拉出去松手一下，一次手势最多震一次。
 *
 * 全 App 的主滚动容器都用这一个，不直接用 MIUIX 的同名函数（`OverscrollGuardTest` 会拦）。
 * 嵌套滚动时只有真正被拉开的那一层会震。
 */
@Composable
fun Modifier.overScrollVertical(): Modifier {
    val haptics by rememberUpdatedState(rememberHaptics())
    val edge = remember { EdgeHaptics { haptics.lowTick() } }
    return pointerInput(edge) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                edge.pressed(event.changes.any { it.pressed })
            }
        }
    }.miuixOverScrollVertical(onOffsetChanged = edge.onOffset)
}

/** 由回弹的偏移和手指起落推出该不该震。偏移是像素，正负是方向。 */
internal class EdgeHaptics(private val tick: () -> Unit) {
    private var offset = 0f
    private var down = false
    private var armed = false

    val onOffset: (Float) -> Unit = { next ->
        // 手指已经抬了、偏移才从 0 冒出来：是惯性撞到头
        if (!down && offset == 0f && next != 0f) fire()
        offset = next
    }

    fun pressed(now: Boolean) {
        if (now == down) return
        down = now
        if (now) armed = true
        else if (abs(offset) > 1f) fire()
    }

    private fun fire() {
        if (!armed) return
        armed = false
        tick()
    }
}
