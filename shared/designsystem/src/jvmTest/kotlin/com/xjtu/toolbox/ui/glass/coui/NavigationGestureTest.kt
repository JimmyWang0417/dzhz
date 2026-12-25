package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import com.xjtu.toolbox.platform.LocalSkikoWindow
import com.xjtu.toolbox.platform.SkikoWindow
import com.xjtu.toolbox.ui.HapticFeel
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import kotlin.test.Test
import kotlin.test.assertEquals

/** 底栏按住左右拖：每过一格震一下，松手才切页；被系统打断不切（#1218、#1219）。 */
class NavigationGestureTest {
    private var selected by mutableIntStateOf(0)
    private var cancelled by mutableStateOf(false)
    private val picked = mutableListOf<Int>()
    private var preview = -1
    private var ticks = 0

    // 胶囊 20..380，三格等宽
    private fun cell(index: Int) = Offset(80f + 120f * index, 44f)

    @Test fun dragTicksPerItemAndSelectsOnRelease() = bar {
        touchDown(cell(0)); touchMove(cell(1)); touchMove(cell(2))
        assertEquals(2, preview); assertEquals(2, ticks); assertEquals(emptyList(), picked)
        touchUp(cell(2))
        assertEquals(listOf(2), picked)
    }

    @Test fun slidingBackToTheStartTicksToo() = bar {
        touchDown(cell(0)); touchMove(cell(1)); touchMove(cell(0))
        assertEquals(2, ticks)
    }

    @Test fun interruptedDragStaysOnThePage() = bar {
        touchDown(cell(0)); touchMove(cell(2))
        cancelled = true
        touchMove(cell(2) + Offset(1f, 0f))
        assertEquals(emptyList(), picked)
        assertEquals(0, preview, "高亮没退回当前页")
    }

    /** 切页那一下由外壳震，底栏再震就是两次。 */
    @Test fun tapLeavesTheTickToTheShell() = bar {
        touchDown(cell(1)); touchUp(cell(1))
        assertEquals(listOf(1), picked); assertEquals(0, ticks)
    }

    /** 拇指划弧线，中途滑出胶囊上沿也照样换格、照样震。 */
    @Test fun slidingAboveTheBarStillTicks() = bar {
        touchDown(cell(0)); touchMove(cell(1) - Offset(0f, 60f)); touchMove(cell(2) - Offset(0f, 60f))
        assertEquals(2, preview); assertEquals(2, ticks)
        touchUp(cell(2) - Offset(0f, 60f))
        assertEquals(listOf(2), picked); assertEquals(2, ticks)
    }

    private fun bar(test: InputScene.() -> Unit) = InputScene.run(InputProfile.Touch, {
        CompositionLocalProvider(LocalSkikoWindow provides window) {
            MobileGlassNavigation(Modifier, WindowInsets(0), 3, selected, dark = false,
                itemContent = { index, on -> if (on) preview = index },
                onSelection = { picked += it; selected = it },
                isCancelled = { cancelled }) { width, items ->
                Box(Modifier.width(width).fillMaxHeight()) { items() }
            }
        }
    }, test)

    private val window = object : SkikoWindow {
        override val useShortEdge = false
        override fun haptic(feel: HapticFeel) { ticks++ }
        override fun setSystemBars(darkTheme: Boolean) = Unit
        override fun acquireScreenOn(): () -> Unit = {}
    }
}
