package com.xjtu.toolbox.ui.overlay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** 元素长成对话框（MorphDialog）途中各层的透明度：两头逐像素、中间不空。 */
class MorphDialogFadeTest {

    @Test
    fun `起点只有元素，终点只有对话框内容`() {
        assertEquals(1f, dialogFaceAlpha(0f), 0.0001f)
        assertEquals(0f, dialogContentAlpha(0f), 0.0001f)
        assertEquals(0f, dialogFaceAlpha(1f), 0.0001f)
        assertEquals(1f, dialogContentAlpha(1f), 0.0001f)
    }

    @Test
    fun `元素淡出和内容淡入有重叠，任何一帧两者加起来都不少于四成`() {
        for (i in 0..200) {
            val s = i / 200f
            val sum = dialogFaceAlpha(s) + dialogContentAlpha(s)
            assertTrue(sum >= 0.4f, "进度 $s 时元素 + 内容只剩 $sum")
        }
        // 内容在元素淡完之前就开始出来
        assertTrue(dialogContentAlpha(0.3f) > 0f && dialogFaceAlpha(0.3f) > 0f)
    }
}
