package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.test.Test
import kotlin.test.assertTrue

/** 灰胶囊换成 [TextLink] 只是不画底，点按范围不能比 miuix 的 TextButton 小。 */
class TextLinkSizeTest {
    /** 单独放、宽度随文字走的都在四个字以内；更长的撑满一行，不用量。 */
    private val labels = listOf("重试", "取消", "设置", "上一页", "显示更多", "恢复原文", "账号管理")

    private val fontScales = listOf(0.85f, 1f, 1.3f, 1.5f, 2f)

    @Test
    fun touchPaddingIsNotSmallerThanTextButton() {
        for (fontScale in fontScales) for (label in labels) {
            val (old, new) = measure(label, fontScale) { TextLinkDefaults.TouchPadding }
            assertTrue(new.width >= old.width && new.height >= old.height, "「$label」字号 $fontScale 倍：原来 $old，现在 $new")
        }
    }

    /** 教材画笔栏的高度由栏撑满，只看宽度。 */
    @Test
    fun annotationBarPaddingKeepsWidth() {
        for (fontScale in fontScales) for (label in listOf("笔宽", "撤销", "重做")) {
            val (old, new) = measure(label, fontScale) {
                with(LocalDensity.current) { PaddingValues(horizontal = 16.5.dp + 3.sp.toDp()) }
            }
            assertTrue(new.width >= old.width, "「$label」字号 $fontScale 倍：原来 $old，现在 $new")
        }
    }

    private fun measure(label: String, fontScale: Float, padding: @Composable () -> PaddingValues): Pair<IntSize, IntSize> {
        var old = IntSize.Zero
        var new = IntSize.Zero
        val scene = ImageComposeScene(width = 1200, height = 600, density = Density(2f, fontScale)) {
            MiuixTheme {
                Column {
                    TextButton(text = label, onClick = {}, modifier = Modifier.onSizeChanged { old = it })
                    TextLink(text = label, onClick = {}, modifier = Modifier.onSizeChanged { new = it }, contentPadding = padding())
                }
            }
        }
        try {
            scene.render().close()
        } finally {
            scene.close()
        }
        assertTrue(old != IntSize.Zero && new != IntSize.Zero, "没量到尺寸")
        return old to new
    }
}
