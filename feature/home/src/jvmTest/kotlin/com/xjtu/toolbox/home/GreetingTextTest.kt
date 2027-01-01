@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package com.xjtu.toolbox.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import io.github.dzhz.ui.theme.DzhzTheme
import javax.swing.SwingUtilities
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GreetingTextTest {
    private class Shown(val texts: List<String>, val sizes: List<Float>, val cut: Boolean, val bottom: Float, val below: Float)

    @BeforeTest
    fun chinese() = AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)

    @AfterTest
    fun reset() = AppLocale.overrideForTest(null)

    /** 320 宽的屏上画出来的几行字，[Shown.below] 是紧接着的内容从哪开始。 */
    private fun show(name: String, fontScale: Float = 1f): Shown {
        lateinit var shown: Shown
        SwingUtilities.invokeAndWait {
            val scene = ImageComposeScene(320, 1600, Density(1f, fontScale)) {
                DzhzTheme(dark = false, applySystemBars = false) {
                    Column(Modifier.width(280.dp)) {
                        GreetingText("下午好", name, Color.Black, drawn = false)
                        Box(Modifier.size(10.dp).testTag("below"))
                    }
                }
            }
            try {
                repeat(2) { scene.render(it * 16_000_000L).close() }
                val nodes = mutableListOf<SemanticsNode>()
                fun walk(node: SemanticsNode) {
                    nodes += node
                    node.children.forEach(::walk)
                }
                scene.semanticsOwners.forEach { walk(it.unmergedRootSemanticsNode) }
                val texts = nodes.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
                val layouts = texts.map { node ->
                    mutableListOf<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.single()
                }
                shown = Shown(
                    texts.map { it.config[SemanticsProperties.Text].joinToString("") },
                    layouts.map { it.layoutInput.style.fontSize.value },
                    // 语义里取到的排版宽度总按整行算，hasVisualOverflow 短名字也会是 true，这里自己比
                    layouts.any { text -> text.didOverflowHeight || (0 until text.lineCount).any { text.isLineEllipsized(it) || text.getLineRight(it) > 280.5f } },
                    texts.maxOf { it.boundsInRoot.bottom },
                    nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "below" }.boundsInRoot.top,
                )
            } finally {
                scene.close()
            }
        }
        return shown
    }

    /** 出场演完就不该再要新的一帧，不然首页一直在重画。 */
    @Test
    fun `问好演完以后停下来`() {
        for (name in listOf("张建国", "迪丽热巴·迪力木拉提·买买提江")) {
            var settled = false
            SwingUtilities.invokeAndWait {
                val scene = ImageComposeScene(320, 400, Density(1f)) {
                    DzhzTheme(dark = false, applySystemBars = false) {
                        Column(Modifier.width(280.dp)) { GreetingText("下午好", name, Color.Black) }
                    }
                }
                try {
                    var frame = 0L
                    repeat(300) { scene.render(frame++ * 16_000_000L).close() }
                    settled = !scene.hasInvalidations()
                } finally {
                    scene.close()
                }
            }
            assertTrue(settled, name)
        }
    }

    @Test
    fun `名字越长，先缩一档，再另起一行`() {
        assertEquals(listOf("下午好，张建国"), show("张建国").texts)
        val smaller = show("阿依古丽买买提江")
        assertEquals(listOf("下午好，阿依古丽买买提江"), smaller.texts)
        assertTrue(smaller.sizes.single() < show("张建国").sizes.single())
        assertEquals(listOf("下午好，", "迪丽热巴·迪力木拉提·买买提江"), show("迪丽热巴·迪力木拉提·买买提江").texts)
    }

    @Test
    fun `长名字写全，不盖住下面的内容，大字体也一样`() {
        val names = listOf("张建国", "迪丽热巴·迪力木拉提·买买提江·阿卜杜热合曼", "Abdurrahman Muhammad Al-Hashimi bin Khalifa", "Oluwaseun Adebayo-Ogunlesi")
        for (name in names) for (scale in listOf(1f, 1.5f, 2f)) {
            val shown = show(name, scale)
            assertTrue(name in shown.texts.joinToString(""), "$name ×$scale：${shown.texts}")
            assertFalse(shown.cut, "$name ×$scale 被截断")
            assertTrue(shown.below >= shown.bottom, "$name ×$scale 盖住了下面")
        }
    }
}
