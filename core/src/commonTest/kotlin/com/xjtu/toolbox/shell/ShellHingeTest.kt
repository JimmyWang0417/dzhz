package com.xjtu.toolbox.shell

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class ShellHingeTest {
    private val window = IntSize(1440, 1680)
    private val sides = PaddingValues.Absolute(left = 100.dp, right = 12.dp, bottom = 48.dp)

    private fun content(fold: Rect) = sides.avoidVerticalHinge(fold, window, Density(2f), LayoutDirection.Rtl)

    @Test
    fun `铰链按窗口像素避让，扣掉侧栏后再选较宽一侧，保留系统栏`() {
        val center = content(Rect(704f, 0f, 736f, 1680f))
        assertEquals(PaddingValues.Absolute(left = 368.dp, right = 12.dp, bottom = 48.dp), center)
        val offCenter = content(Rect(980f, 0f, 1012f, 1680f))
        assertEquals(PaddingValues.Absolute(left = 100.dp, right = 230.dp, bottom = 48.dp), offCenter)
    }

    @Test
    fun `无宽度折痕、横铰链和已让开的区域不收窄正文`() {
        assertEquals(sides, content(Rect(720f, 0f, 720f, 1680f)))
        assertEquals(sides, content(Rect(0f, 830f, 1440f, 850f)))
        assertEquals(sides, content(Rect(100f, 0f, 132f, 1680f)))
        assertEquals(sides, content(Rect(704f, 1700f, 736f, 3380f)))
    }
}
