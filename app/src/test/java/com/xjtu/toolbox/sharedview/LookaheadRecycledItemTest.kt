package com.xjtu.toolbox.sharedview

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.ComposeNodeLifecycleCallback
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutInfo
import androidx.compose.ui.layout.LookaheadScope
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.testing.ComposeTestApplication
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import java.lang.reflect.InvocationTargetException

/**
 * #1038：LookaheadScope 里的列表在 lookahead 摆放子项前，会去重测「待重新测量」的子项，
 * 不跳过已回收进复用池的列表项，于是抛「measure is called on a deactivated node」。
 *
 * 真机上要在特定的一帧里凑齐「已回收、仍带测量标记、父节点只重排不重测」才会崩，单测里用真实列表操作没能稳定凑出来，
 * 这里直接对一个已回收的节点做 lookahead 重测：没有构建期补丁（build-logic 的 ComposeLookaheadPatch）时抛出
 * 线上那条异常，有补丁时跳过并返回「尺寸未变」。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ComposeTestApplication::class)
@LooperMode(LooperMode.Mode.PAUSED)
class LookaheadRecycledItemTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun lookaheadRemeasureSkipsRecycledNode() {
        compose.setContent {
            LookaheadScope { Box(Modifier.size(40.dp).testTag("item")) }
        }
        compose.runOnIdle {
            val node = compose.onNodeWithTag("item").fetchSemanticsNode().layoutInfo
            val lifecycle = node as ComposeNodeLifecycleCallback
            // 列表把滑出屏幕的项放进复用池时走的就是 onDeactivate
            lifecycle.onDeactivate()
            try {
                val changed = try {
                    lookaheadRemeasure(node, Constraints.fixed(100, 100))
                } catch (e: InvocationTargetException) {
                    throw AssertionError("已回收的节点不该被 lookahead 重测（#1038）", e.targetException)
                }
                assertEquals(false, changed)
            } finally {
                lifecycle.onReuse()
            }
        }
    }

    /** LookaheadPassDelegate.remeasure 是 Compose 内部 API，只能反射调用。 */
    private fun lookaheadRemeasure(node: LayoutInfo, constraints: Constraints): Boolean {
        val layoutDelegate = node.javaClass.methods.single { it.name.startsWith("getLayoutDelegate") }.invoke(node)
        val lookahead = layoutDelegate.javaClass.methods
            .single { it.name.startsWith("getLookaheadPassDelegate") && it.parameterCount == 0 }
            .invoke(layoutDelegate)
        val remeasure = lookahead.javaClass.methods.single { it.name.startsWith("remeasure-") }
        val packed = Constraints::class.java.getDeclaredField("value").apply { isAccessible = true }
            .get(constraints as Any)
        return remeasure.invoke(lookahead, packed) as Boolean
    }
}
