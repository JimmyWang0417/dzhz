package com.xjtu.toolbox.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.calculateIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import top.yukonga.miuix.kmp.basic.Text

/**
 * 平板、折叠屏、可调大小的桌面窗口下的排版（#1040）：
 * 展开侧栏会不会把页面挤窄，协议页从两侧留白起滑能不能读到底。
 */
@OptIn(ExperimentalComposeUiApi::class)
class AdaptiveLayoutJvmTest {

    private fun flatten(root: SemanticsNode): List<SemanticsNode> =
        listOf(root) + root.children.flatMap { flatten(it) }

    private fun ImageComposeScene.nodes(): List<SemanticsNode> =
        semanticsOwners.flatMap { flatten(it.rootSemanticsNode) + flatten(it.unmergedRootSemanticsNode) }

    private fun ImageComposeScene.clickDescription(description: String) {
        val action = assertNotNull(
            nodes().firstNotNullOfOrNull { node ->
                node.config.getOrNull(SemanticsActions.OnClick)?.action
                    ?.takeIf { description in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            },
            "找不到可点击的「$description」",
        )
        assertTrue(action())
    }

    private fun ImageComposeScene.hasDescription(description: String): Boolean =
        nodes().any { description in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }

    private class Frames(val scene: ImageComposeScene) {
        var time = 0L
        fun run(count: Int = 40) = repeat(count) {
            time += 16_000_000
            scene.render(time)
        }
        fun tap(x: Float, y: Float) {
            val ms = time / 1_000_000
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, y), timeMillis = ms, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, y), timeMillis = ms + 50, type = PointerType.Touch)
            run()
        }
        fun drag(x: Float, fromY: Float, toY: Float) {
            val start = time / 1_000_000
            scene.sendPointerEvent(PointerEventType.Press, Offset(x, fromY), timeMillis = start, type = PointerType.Touch)
            for (step in 1..10) {
                val y = fromY + (toY - fromY) * step / 10
                scene.sendPointerEvent(PointerEventType.Move, Offset(x, y), timeMillis = start + step * 30, type = PointerType.Touch)
            }
            scene.sendPointerEvent(PointerEventType.Release, Offset(x, toY), timeMillis = start + 330, type = PointerType.Touch)
            time += 330_000_000
            run(60)
        }
    }

    /** 共享壳里放一张只报自己宽度的页，窗口形状交给壳自己判侧栏还是底栏。 */
    private fun shellWithPage(width: Int, height: Int, onPageWidth: (Int) -> Unit): ImageComposeScene =
        ImageComposeScene(width = width, height = height, density = Density(1f)) {
            XJTUToolBoxTheme {
                CompositionLocalProvider(LocalIsWideLayout provides calculateIsWideLayout()) {
                    AppShell(
                        nav = ShellNavState(tabs = desktopTabs(), target = ShellTarget.App(AppRoute.Main), onSelect = {}),
                        pageHost = ShellPageHost.CURRENT_ONLY,
                        glassStyle = false,
                        bottomInset = 0.dp,
                        contentWindowInsets = WindowInsets(0),
                        page = { _, _ ->
                            Box(Modifier.fillMaxSize().onSizeChanged { onPageWidth(it.width) }) { Text("当前页") }
                        },
                    )
                }
            }
        }

    @Test
    fun `640×720 展开侧栏盖在页面上，页面宽度不变，点遮罩收起`() {
        var pageWidth = 0
        val scene = shellWithPage(640, 720) { pageWidth = it }
        try {
            val frames = Frames(scene)
            frames.run()
            val collapsed = pageWidth
            assertTrue(collapsed in 500..570, "收起时页面应约为 640 减去收起的侧栏，实际 $collapsed")

            scene.clickDescription("展开导航栏")
            frames.run()
            assertTrue(scene.hasDescription("收起导航栏"), "侧栏没有展开")
            assertEquals(collapsed, pageWidth, "展开侧栏后页面宽度变了：$collapsed → $pageWidth")

            // 点侧栏外面（遮罩）收起
            frames.tap(600f, 360f)
            assertTrue(scene.hasDescription("展开导航栏"), "点遮罩后侧栏没有收起")
            assertEquals(collapsed, pageWidth)
        } finally {
            scene.close()
        }
    }

    @Test
    fun `1024×768 宽度富余，展开侧栏照旧推开页面`() {
        var pageWidth = 0
        val scene = shellWithPage(1024, 768) { pageWidth = it }
        try {
            val frames = Frames(scene)
            frames.run()
            val collapsed = pageWidth
            scene.clickDescription("展开导航栏")
            frames.run()
            assertTrue(
                collapsed - pageWidth in 140..180,
                "宽窗口展开侧栏应把页面推窄约 160dp：$collapsed → $pageWidth",
            )
        } finally {
            scene.close()
        }
    }

    @Test
    fun `协议页横屏从两侧留白上滑也能滚到底`() {
        // 1280 宽、正文限宽 720：两侧各约 280dp 留白，x=100 落在左边留白里
        val scene = ImageComposeScene(width = 1280, height = 800, density = Density(1f)) {
            XJTUToolBoxTheme {
                CompositionLocalProvider(LocalIsWideLayout provides true) {
                    EulaScreen(onAccept = {})
                }
            }
        }
        try {
            val frames = Frames(scene)
            frames.run()
            fun acceptEnabled(): Boolean {
                val button = scene.nodes().first { node ->
                    node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "我已阅读并同意" } &&
                        node.config.getOrNull(SemanticsActions.OnClick) != null
                }
                return button.config.getOrNull(SemanticsProperties.Disabled) == null
            }
            assertFalse(acceptEnabled(), "长文协议一进来按钮就可用了，测不出滑动")
            repeat(30) {
                if (!acceptEnabled()) frames.drag(x = 100f, fromY = 656f, toY = 192f)
            }
            assertTrue(acceptEnabled(), "从左侧留白上滑读不到底，同意按钮一直不可用")
        } finally {
            scene.close()
        }
    }
}
