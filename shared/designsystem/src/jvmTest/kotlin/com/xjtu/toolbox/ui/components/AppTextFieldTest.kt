@file:OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)

package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 离屏布局回归（#1237）：浮动标签按真实 11sp 排版并置于输入框上方，不与输入文字重叠。 */
class AppTextFieldTest {

    @Test
    fun assistantNameLabelFitsOneLineAboveInput() = runScene(Density(density = 1f, fontScale = 1f), {
        Box(Modifier.width(320.dp)) {
            TextField(
                value = "小岱",
                onValueChange = {},
                label = "助手名字（默认 小岱，新对话生效）",
                singleLine = true,
            )
        }
    }) {
        val label = assertNotNull(findByTag("app_textfield_label"), "浮动标签节点应存在")
        val input = assertNotNull(findByTag("app_textfield_input"), "输入内容节点应存在")
        val layouts = textLayouts(label)
        assertEquals(1, layouts.size, "应能拿到标签排版结果")
        assertEquals(1, layouts[0].lineCount, "320dp 宽下 11sp 标签应排在一行")
        assertTrue(
            label.boundsInRoot.bottom <= input.boundsInRoot.top,
            "标签底部 (${label.boundsInRoot.bottom}) 不得压住输入顶部 (${input.boundsInRoot.top})",
        )
    }

    @Test
    fun longLabelWrapsWithoutOverlappingAtLargeFontScale() = runScene(Density(density = 1f, fontScale = 1.5f), {
        Box(Modifier.width(240.dp)) {
            TextField(
                value = "https://dav.jianguoyun.com",
                onValueChange = {},
                label = "WebDAV 主目录地址（如 https://dav.jianguoyun.com/dav/）",
                singleLine = true,
            )
        }
    }) {
        val label = assertNotNull(findByTag("app_textfield_label"), "浮动标签节点应存在")
        val input = assertNotNull(findByTag("app_textfield_input"), "输入内容节点应存在")
        val layouts = textLayouts(label)
        assertEquals(1, layouts.size, "应能拿到标签排版结果")
        assertTrue(layouts[0].lineCount > 1, "240dp + 1.5x 字号下长标签应折行，实际 ${layouts[0].lineCount} 行")
        assertTrue(
            label.boundsInRoot.bottom <= input.boundsInRoot.top,
            "折行后标签底部 (${label.boundsInRoot.bottom}) 不得压住输入顶部 (${input.boundsInRoot.top})",
        )
    }

    @Test
    fun placeholderLabelHidesWhenTextIsNonEmpty() {
        var text by mutableStateOf("")
        runScene(Density(density = 1f, fontScale = 1f), {
            Box(Modifier.width(320.dp)) {
                TextField(
                    value = text,
                    onValueChange = { text = it },
                    label = "搜索",
                    useLabelAsPlaceholder = true,
                    singleLine = true,
                )
            }
        }) {
            assertNotNull(findByTag("app_textfield_label"), "空内容时应显示占位标签")
            text = "课程表"
            advance()
            assertNull(findByTag("app_textfield_label"), "非空内容时占位标签应隐藏")
        }
    }

    @Test
    fun stringAndTextFieldValueOverloadsAcceptUpdates() {
        var strValue by mutableStateOf("初始")
        runScene(Density(density = 1f, fontScale = 1f), {
            Box(Modifier.width(320.dp)) {
                TextField(
                    value = strValue,
                    onValueChange = { strValue = it },
                    label = "String 输入",
                    singleLine = true,
                )
            }
        }) {
            val editable = assertNotNull(findEditable(), "应找到可编辑节点")
            val setText = assertNotNull(editable.config.getOrNull(SemanticsActions.SetText)?.action)
            assertTrue(setText(AnnotatedString("已更新")))
            advance()
            assertEquals("已更新", strValue)
        }

        var tfvValue by mutableStateOf(TextFieldValue("初始"))
        runScene(Density(density = 1f, fontScale = 1f), {
            Box(Modifier.width(320.dp)) {
                TextField(
                    value = tfvValue,
                    onValueChange = { tfvValue = it },
                    label = "TextFieldValue 输入",
                    singleLine = true,
                )
            }
        }) {
            val editable = assertNotNull(findEditable(), "应找到可编辑节点")
            val setText = assertNotNull(editable.config.getOrNull(SemanticsActions.SetText)?.action)
            assertTrue(setText(AnnotatedString("新文本")))
            advance()
            assertEquals("新文本", tfvValue.text)
        }
    }

    private fun textLayouts(node: SemanticsNode): List<TextLayoutResult> {
        val out = mutableListOf<TextLayoutResult>()
        val action = assertNotNull(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action)
        assertTrue(action(out), "GetTextLayoutResult 应成功")
        return out
    }

    private class SceneScope(
        private val scene: ImageComposeScene,
        private val clock: kotlinx.coroutines.test.TestDispatcher,
    ) {
        private var now = 0L

        fun advance(frames: Int = 4) {
            repeat(frames) {
                clock.scheduler.advanceTimeBy(16)
                now += 16
                scene.render(now * 1_000_000)
                clock.scheduler.runCurrent()
            }
        }

        fun findByTag(tag: String): SemanticsNode? = findUnmerged {
            it.config.getOrNull(SemanticsProperties.TestTag) == tag
        }

        fun findEditable(): SemanticsNode? = findUnmerged {
            it.config.getOrNull(SemanticsProperties.EditableText) != null
        }

        private fun findUnmerged(predicate: (SemanticsNode) -> Boolean): SemanticsNode? {
            fun walk(node: SemanticsNode): SemanticsNode? {
                if (predicate(node)) return node
                return node.children.firstNotNullOfOrNull(::walk)
            }
            return scene.semanticsOwners.firstNotNullOfOrNull { walk(it.unmergedRootSemanticsNode) }
        }
    }

    private fun runScene(density: Density, content: @Composable () -> Unit, block: SceneScope.() -> Unit) {
        val clock = StandardTestDispatcher()
        val scene = ImageComposeScene(width = 400, height = 400, density = density, coroutineContext = clock) {
            XJTUToolBoxTheme(darkModeOverride = "light", content = content)
        }
        try {
            SceneScope(scene, clock).apply {
                advance(6)
                block()
            }
        } finally {
            scene.close()
        }
    }
}
