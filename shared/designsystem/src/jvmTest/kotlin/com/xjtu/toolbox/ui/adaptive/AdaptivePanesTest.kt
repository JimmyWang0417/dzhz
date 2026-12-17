package com.xjtu.toolbox.ui.adaptive

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.LocalIsWideLayout
import kotlin.test.Test
import kotlin.test.assertEquals

/** 分栏按页面实际拿到的宽度定，不按窗口（#1040）。 */
@OptIn(ExperimentalComposeUiApi::class)
class AdaptivePanesTest {

    /** 窗口 1280 宽，页面只拿到 [pageWidth]dp 时，360 的副栏加至少 360 的主栏分不分栏。 */
    private fun twoPaneAt(pageWidth: Int, windowWide: Boolean = true): Boolean {
        var decided: Boolean? = null
        val scene = ImageComposeScene(width = 1280, height = 800, density = Density(1f)) {
            CompositionLocalProvider(LocalIsWideLayout provides windowWide) {
                Box(Modifier.width(pageWidth.dp)) {
                    AdaptivePanes(paneWidth = 360.dp, minMainWidth = 360.dp) { decided = it }
                }
            }
        }
        try {
            scene.render(0L)
        } finally {
            scene.close()
        }
        return checkNotNull(decided)
    }

    @Test
    fun `页面被侧栏分走一截、放不下两栏时单栏`() {
        assertEquals(false, twoPaneAt(559))
        assertEquals(false, twoPaneAt(720))
    }

    @Test
    fun `页面放得下副栏、分隔线和主栏时双栏`() {
        assertEquals(true, twoPaneAt(721))
        assertEquals(true, twoPaneAt(943))
    }

    @Test
    fun `窗口本身不是宽屏时，再宽也单栏`() {
        assertEquals(false, twoPaneAt(943, windowWide = false))
    }
}
