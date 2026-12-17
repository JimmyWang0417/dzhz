package com.xjtu.toolbox.schedule

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.platform.keyValueStoreRootOverride
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.nio.file.Files
import javax.swing.SwingUtilities
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 周视图常驻右栏按课表实际拿到的宽度定（#1040）。
 * 左边放一条 80dp 的收起侧栏占位，和平板上带侧栏的样子一致。
 */
@OptIn(ExperimentalComposeUiApi::class, ExperimentalCoroutinesApi::class)
class ScheduleSidePaneWidthTest {

    @Test
    fun `640×767 带侧栏时不常驻右栏，周表课名看得清`() = withSchedule(640, 767) { nodes ->
        val names = nodes.filter { it.texts().contains("高等数学") }
        assertTrue(names.isNotEmpty(), "周表里找不到「高等数学」")
        val narrowest = names.minOf { it.boundsInRoot.width }
        assertTrue(narrowest >= 40f, "「高等数学」只分到 ${narrowest}dp 宽，课名看不清")
        assertFalse(nodes.hasSidePane(), "放不下右栏时不该常驻「今天的课」")
    }

    @Test
    fun `1280×800 带侧栏时宽度够，右栏照常常驻`() = withSchedule(1280, 800) { nodes ->
        assertTrue(nodes.hasSidePane(), "宽度足够时右栏应常驻")
    }

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun List<SemanticsNode>.hasSidePane(): Boolean =
        any { node -> node.texts().any { it == "今天的课" || it == "点一门课查看详情" } }

    private fun withSchedule(width: Int, height: Int, check: (List<SemanticsNode>) -> Unit) {
        val root = Files.createTempDirectory("schedule-side-pane").toFile()
        val previousRoot = keyValueStoreRootOverride
        keyValueStoreRootOverride = root
        Dispatchers.setMain(Dispatchers.Unconfined)
        val viewModels = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry.createUnsafe(this).apply {
                currentState = Lifecycle.State.RESUMED
            }
        }
        val header = mutableStateOf<(@Composable () -> Unit)?>(null)
        var scene: ImageComposeScene? = null
        try {
            val host = scheduleFixtureHost()
            edt {
                scene = ImageComposeScene(width, height, Density(1f)) {
                    XJTUToolBoxTheme(darkModeOverride = "light") {
                        CompositionLocalProvider(
                            LocalViewModelStoreOwner provides viewModels,
                            LocalLifecycleOwner provides lifecycle,
                            LocalIsWideLayout provides true,
                        ) {
                            Row(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) {
                                Spacer(Modifier.width(80.dp).fillMaxHeight())
                                Column(Modifier.weight(1f)) {
                                    header.value?.invoke()
                                    Column(Modifier.weight(1f)) {
                                        ScheduleScreen(host, onBottomContentChange = { header.value = it })
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val preview = assertNotNull(scene)
            var frameTime = 0L
            fun renderFrames() = repeat(32) {
                edt {
                    frameTime += 16_000_000
                    preview.render(frameTime)
                }
            }
            fun nodes(): List<SemanticsNode> {
                var nodes = emptyList<SemanticsNode>()
                edt {
                    fun descend(node: SemanticsNode): List<SemanticsNode> =
                        listOf(node) + node.children.flatMap(::descend)
                    nodes = preview.semanticsOwners.flatMap { descend(it.rootSemanticsNode) }
                }
                return nodes
            }
            renderFrames()
            // 切到周视图
            val week = assertNotNull(nodes().firstNotNullOfOrNull { node ->
                node.config.getOrNull(SemanticsActions.OnClick)?.action?.takeIf { node.texts().contains("第1周") }
            }, "找不到周视图标签")
            edt { assertTrue(week()) }
            renderFrames()
            check(nodes())
        } finally {
            edt {
                scene?.close()
                viewModels.viewModelStore.clear()
            }
            Dispatchers.resetMain()
            keyValueStoreRootOverride = previousRoot
            root.deleteRecursively()
        }
    }

    private fun edt(block: () -> Unit) = SwingUtilities.invokeAndWait(block)
}
