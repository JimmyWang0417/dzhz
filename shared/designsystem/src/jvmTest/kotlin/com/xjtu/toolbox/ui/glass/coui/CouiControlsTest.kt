package com.xjtu.toolbox.ui.glass.coui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppSelectionBarHost
import com.xjtu.toolbox.ui.components.AppWheelPicker
import com.xjtu.toolbox.ui.components.SelectionAction
import com.xjtu.toolbox.ui.components.Switch
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 从 COUI 17 搬来的开关、滚轮、进度条、多选操作条：手势、键鼠、打断、宿主不接受（#1219）。 */
class CouiControlsTest {
    private var rtl = false

    private fun scene(content: @androidx.compose.runtime.Composable () -> Unit, test: InputScene.() -> Unit) =
        InputScene.run(InputProfile.Pointer, {
            CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                Box(Modifier.fillMaxSize()) { content() }
            }
        }, test)

    // ---- 开关：左上角 100,100，44×24 ----

    private var on by mutableStateOf(false)
    private var loading by mutableStateOf(false)
    private var accept = true
    private val changes = mutableListOf<Boolean>()
    private val switchAt = Offset(122f, 112f)

    private fun switch(test: InputScene.() -> Unit) = scene({
        Switch(on, { changes += it; if (accept) on = it }, Modifier.offset(100.dp, 100.dp), loading = loading)
    }, test)

    @Test fun switchTogglesByTapAndClick() = switch {
        touchDown(switchAt); touchUp(switchAt); advance(600)
        click(switchAt)
        assertEquals(listOf(true, false), changes)
    }

    @Test fun switchFollowsADrag() = switch {
        drag(Offset(109f, 112f), Offset(160f, 112f), PointerType.Touch)
        assertEquals(listOf(true), changes)
        // 同方向再拖一次：已经开着，不重复提交
        drag(Offset(130f, 112f), Offset(180f, 112f), PointerType.Touch)
        assertEquals(listOf(true), changes)
    }

    @Test fun switchDragsTheOtherWayWhenMirrored() {
        rtl = true
        // 从右到左时开关在右上角，往左是开
        switch { drag(Offset(290f, 112f), Offset(230f, 112f), PointerType.Touch) }
        assertEquals(listOf(true), changes)
    }

    @Test fun verticalSwipesAreLeftToThePage() = switch {
        drag(switchAt, Offset(124f, 180f), PointerType.Touch)
        assertEquals(emptyList(), changes)
    }

    @Test fun waitingSwitchIgnoresInput() {
        loading = true
        switch { click(switchAt); drag(Offset(109f, 112f), Offset(160f, 112f), PointerType.Touch) }
        assertEquals(emptyList(), changes)
    }

    // ---- 滚轮：100×135，中间一格 y=67 ----

    private var hour by mutableIntStateOf(9)
    private val hours = mutableListOf<Int>()

    private fun wheel(range: IntRange = 0..23, test: InputScene.() -> Unit) = scene({
        AppWheelPicker(hour, { hours += it; if (accept) hour = it }, range, "小时", Modifier.width(100.dp))
    }, test)

    @Test fun wheelStepsByTapKeyAndMouseWheel() = wheel {
        click(Offset(50f, 120f)); assertEquals(10, hour)
        click(Offset(50f, 15f)); assertEquals(9, hour)
        wheel(Offset(50f, 60f), 1f, ctrl = false); advance(300); assertEquals(10, hour)
        press(Key.Tab); press(Key.DirectionDown); assertEquals(11, hour)
    }

    @Test fun wheelWrapsAroundAndStopsAtWholeItems() {
        hour = 23
        wheel { click(Offset(50f, 120f)); assertEquals(0, hour) }
    }

    @Test fun shortRangesDoNotWrap() {
        hour = 0
        wheel(0..0) { click(Offset(50f, 120f)); drag(Offset(50f, 100f), Offset(50f, 20f), PointerType.Touch) }
        assertEquals(emptyList(), hours)
    }

    @Test fun wheelFlingsThroughSeveralItems() = wheel {
        drag(Offset(50f, 110f), Offset(50f, -150f), PointerType.Touch); advance(3000)
        assertTrue(hours.size >= 7, "只走了 $hours")
        assertEquals(hour, hours.last())
    }

    @Test fun rejectedValueRollsBack() {
        accept = false
        wheel {
            click(Offset(50f, 120f)); advance(400)
            assertEquals(listOf(10), hours); assertEquals(9, hour)
            // 又从 9 走到 10，说明滚轮自己退回去了
            click(Offset(50f, 120f)); advance(400)
            assertEquals(listOf(10, 10), hours)
        }
    }

    // ---- 进度条：左上角，400 宽 ----

    private var progress by mutableFloatStateOf(0.1f)
    private val seeks = mutableListOf<Float>()
    private val previews = mutableListOf<Float?>()

    private fun bar(test: InputScene.() -> Unit) = scene({
        CouiProgressBar(progress, { seeks += it; progress = it }, "播放进度", Modifier.size(400.dp, 32.dp), onPreview = { previews += it })
    }, test)

    @Test fun progressTapSeeksOnceAfterGliding() = bar {
        touchDown(Offset(200f, 16f)); touchUp(Offset(200f, 16f))
        assertEquals(emptyList(), seeks, "还没滑到就跳了")
        advance(1500)
        assertEquals(listOf(0.5f), seeks)
        assertNull(previews.last())
    }

    @Test fun progressDragPreviewsAndSeeksOnRelease() = bar {
        touchDown(Offset(40f, 16f))
        for (x in 60..300 step 20) touchMove(Offset(x.toFloat(), 16f))
        assertEquals(0.75f, previews.last()); assertEquals(emptyList(), seeks)
        repeat(12) { frame() } // 停住再松手，没有惯性
        touchMove(Offset(301f, 16f)); repeat(12) { frame() }
        touchUp(Offset(301f, 16f)); advance(800)
        assertEquals(1, seeks.size); assertTrue(abs(seeks[0] - 0.75f) < 0.01f, "$seeks")
    }

    @Test fun progressKeepsGoingAfterAFling() = bar {
        touchDown(Offset(40f, 16f))
        for (x in 60..200 step 20) touchMove(Offset(x.toFloat(), 16f))
        touchUp(Offset(200f, 16f)); advance(2000)
        assertEquals(1, seeks.size); assertTrue(seeks[0] > 0.52f, "没有惯性：$seeks")
    }

    @Test fun progressTakesArrowKeys() = bar {
        press(Key.Tab); press(Key.DirectionRight); press(Key.MoveEnd)
        assertEquals(2, seeks.size); assertTrue(abs(seeks[0] - 0.15f) < 0.001f); assertEquals(1f, seeks[1])
    }

    // ---- 多选操作条 ----

    private var selecting by mutableStateOf(false)
    private var actions by mutableStateOf(listOf("全选", "下载"))
    private val used = mutableListOf<String>()
    private val icons = mapOf("全选" to Icons.Default.SelectAll, "下载" to Icons.Default.Download,
        "分享" to Icons.Default.Share, "删除" to Icons.Default.Delete)

    private fun selection(test: InputScene.() -> Unit) = scene({
        AppSelectionBarHost(selecting, "已选 2", actions.map { SelectionAction(it, it, icons[it] ?: Icons.Default.Share) },
            { used += it }, Modifier.fillMaxSize()) { Box(Modifier.fillMaxSize()) }
    }, test)

    @Test fun selectionBarComesAndGoes() = selection {
        assertNull(find("下载"))
        selecting = true; advance(800)
        assertNotNull(find("已选 2")); click(assertNotNull(find("下载")))
        assertEquals(listOf("下载"), used)
        selecting = false; advance(1200)
        assertNull(find("下载"))
    }

    @Test fun selectionBarFollowsItsActions() = selection {
        selecting = true; advance(800)
        actions = listOf("全选", "分享", "删除"); advance(2500)
        assertNull(find("下载")); click(assertNotNull(find("删除")))
        assertEquals(listOf("删除"), used)
    }

    @Test fun actionsThatDoNotFitGoToTheMenu() {
        actions = List(12) { "操作$it" }
        selection {
            selecting = true; advance(800)
            assertNotNull(find("操作0")); assertNull(find("操作11"))
            assertNotNull(find("更多"))
        }
    }
}
