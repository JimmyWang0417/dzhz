package com.xjtu.toolbox.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.LocalTitleSwipeStep
import com.xjtu.toolbox.ui.components.titleSwipeToSwitch
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * 「标题上左右划切模块」的手势边界（#724）：手势只认从标题起手的那一笔。
 *
 * 钉三件事：
 * 1. 从标题起手、横向划够阈值 → 切一次；向左划是去后一格（`+1`），向右划是回前一格（`-1`）；
 * 2. 从内容区起手划同样的距离 → 一次都不切（日程、校园卡那些横划不被抢走）；
 * 3. 同一笔划得再长也只切一次（不许一路连跳好几格）。
 */
@OptIn(ExperimentalComposeUiApi::class)
class TitleSwipeGestureJvmTest {

    @Test
    fun `标题上横划切模块，内容区横划一动不动，一笔只切一次`() {
        val steps = mutableListOf<Int>()
        lateinit var scene: ImageComposeScene
        SwingUtilities.invokeAndWait {
            scene = ImageComposeScene(412, 915, Density(1f)) {
                CompositionLocalProvider(LocalTitleSwipeStep provides { steps += it }) {
                    Column(Modifier.fillMaxSize().background(Color.White)) {
                        // 标题：只有这一条挂了手势
                        Box(Modifier.fillMaxWidth().height(120.dp).titleSwipeToSwitch().background(Color(0xFFEEEEEE)))
                        // 内容区：模拟课表/卡片，一个手势都不挂
                        Box(Modifier.fillMaxWidth().height(600.dp).background(Color(0xFFDDDDDD)))
                    }
                }
            }
            scene.render(0L)
        }
        try {
            // 从内容区（y = 400）起手划：不该切
            drag(scene, fromY = 400f, from = 300f, to = 60f)
            assertEquals(emptyList(), steps, "内容区起手不该切模块")

            // 从标题（y = 60）起手向左划 240px：去后一格
            drag(scene, fromY = 60f, from = 340f, to = 100f)
            assertEquals(listOf(1), steps, "标题上向左划应去后一格")

            // 向右划：回前一格
            drag(scene, fromY = 60f, from = 80f, to = 340f)
            assertEquals(listOf(1, -1), steps, "标题上向右划应回前一格")

            // 一笔划得再长也只切一次
            steps.clear()
            drag(scene, fromY = 60f, from = 400f, to = 10f, steps = 16)
            assertEquals(1, steps.size, "一笔手势只该切一次，实际 $steps")
        } finally {
            SwingUtilities.invokeAndWait { scene.close() }
        }
    }

    private fun drag(scene: ImageComposeScene, fromY: Float, from: Float, to: Float, steps: Int = 8) {
        SwingUtilities.invokeAndWait {
            val t0 = System.nanoTime() / 1_000_000
            scene.sendPointerEvent(PointerEventType.Press, Offset(from, fromY), timeMillis = t0, type = PointerType.Touch)
            for (i in 1..steps) {
                val x = from + (to - from) * i / steps
                scene.sendPointerEvent(
                    PointerEventType.Move,
                    Offset(x, fromY),
                    timeMillis = t0 + i * 16L,
                    type = PointerType.Touch,
                )
            }
            scene.sendPointerEvent(
                PointerEventType.Release,
                Offset(to, fromY),
                timeMillis = t0 + steps * 16L + 8,
                type = PointerType.Touch,
            )
            scene.render(System.nanoTime())
        }
    }
}
