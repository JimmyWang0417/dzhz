package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.input.InputProfile
import com.xjtu.toolbox.ui.input.InputScene
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 卡片长成整页：外框一路连着，头部滚走了也能缩回去，长内容不越出外框。 */
class SharedPageTest {
    private var open by mutableStateOf(false)
    private var scrolled by mutableStateOf(false)

    private fun page(test: InputScene.() -> Unit) = InputScene.run(InputProfile.Touch, {
        SharedAnimatedContent(open, Modifier.fillMaxSize().background(Color.White)) { detail ->
            if (!detail) Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.offset(y = 300.dp).padding(horizontal = 20.dp).fillMaxWidth().height(100.dp)
                        .sharedContainer("card", RoundedCornerShape(16.dp), Alignment.TopCenter).background(Color.Red),
                ) { Box(Modifier.fillMaxWidth().height(20.dp).sharedReveal("body").background(Color.Red)) }
            } else Box(Modifier.fillMaxSize().sharedPage("card", 16.dp).background(Color.Blue)) {
                val list = rememberLazyListState()
                LaunchedEffect(scrolled) { if (scrolled) list.scrollToItem(3) }
                LazyColumn(state = list) {
                    item { Box(Modifier.fillMaxWidth().height(3000.dp).sharedReveal("body").background(Color.Blue)) }
                    items(8) { Box(Modifier.fillMaxWidth().height(400.dp).background(Color.Blue)) }
                }
            }
        }
    }, test)

    /** 屏幕正中那一列里不是白底的上下边。 */
    private fun InputScene.block(): IntRange {
        val pixels = framePixels()
        val coloured = (0 until 800).filter { y -> (0..2).any { pixels[(y * 400 + 200) * 4 + it].toInt() and 255 < 200 } }
        return if (coloured.isEmpty()) IntRange.EMPTY else coloured.first()..coloured.last()
    }

    private fun assertContinuous(scene: InputScene, from: Int, to: Int) {
        val heights = (1..70).map { scene.block().let { if (it.isEmpty()) 0 else it.last - it.first + 1 } }
        assertEquals(to, heights.last(), "$heights")
        val steps = (listOf(from) + heights).zipWithNext { a, b -> abs(a - b) }
        assertTrue(steps.max() < 160, "外框跳了：$heights")
        assertTrue(heights.count { it in 140..760 } >= 5, "没有逐帧变化：$heights")
    }

    @Test fun cardGrowsIntoThePageAndLongContentStaysInside() = page {
        assertEquals(300..399, block())
        open = true
        assertContinuous(this, 100, 800)
    }

    @Test fun scrolledPageStillShrinksIntoTheCard() = page {
        open = true; advance(1500)
        scrolled = true; advance(300)
        open = false
        assertContinuous(this, 800, 100)
        assertEquals(300..399, block())
    }
}
