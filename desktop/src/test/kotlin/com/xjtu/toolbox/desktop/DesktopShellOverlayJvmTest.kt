package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.page.AppPageScaffold
import io.github.dzhz.ui.glass.GlassWindow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellTarget
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import org.jetbrains.skia.Image
import io.github.dzhz.ui.overlay.RoundDialog
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 共享壳是根 Scaffold ⇒ 页里的弹窗画在整窗范围里（含底栏），页框不裁它。 */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopShellOverlayJvmTest {



    private val dialogTitleLabel = "测试弹窗"

    /** 一次渲染量到的东西：语义树那一侧（底栏 / 弹窗标题）+ 像素那一侧（弹窗卡片）。 */
    private class Probe(
        /** 弹窗标题那一块：miuix 那个 popup 宿主里的文字。 */
        val dialogTitle: Rect?,
        /** 弹窗卡片占了哪几行（像素量出来的）。 */
        val cardRows: IntRange,
        val texts: List<String>,
    )
    private fun flatten(root: SemanticsNode): List<SemanticsNode> =
        listOf(root) + root.children.flatMap { flatten(it) }

    /** 合并树 + 未合并树：纯 `Text` 只在其中一棵里是一枚独立的节点。 */
    private fun nodesOf(owner: SemanticsOwner): List<SemanticsNode> =
        flatten(owner.rootSemanticsNode) + flatten(owner.unmergedRootSemanticsNode)

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

    private fun List<SemanticsNode>.withText(label: String): SemanticsNode? =
        firstOrNull { label in it.texts() }

    /** 弹窗卡片占了哪几行（闭区间；末行 + 1 就是卡片的底边）。 */
    private fun Image.cardRows(): IntRange {
        val pixels = requireNotNull(peekPixels()) { "弹窗那一层读不回来（peekPixels 给了 null）" }
        fun brightChannel(argb: Int, shift: Int) = ((argb shr shift) and 0xFF) > 230
        var first = -1
        var last = -1
        for (y in 0 until height) {
            var run = 0
            var longest = 0
            for (x in 0 until width) {
                val argb = pixels.getColor(x, y)
                val bright = brightChannel(argb, 24) && brightChannel(argb, 16) &&
                    brightChannel(argb, 8) && brightChannel(argb, 0)
                run = if (bright) run + 1 else 0
                if (run > longest) longest = run
            }
            if (longest >= 200) {
                if (first < 0) first = y
                last = y
            }
        }
        return first..last
    }

    /** 渲染给定的内容并量出 [Probe]：520×900（与 `Main.kt` 的默认窗口同比例）。 */
    private fun probe(content: @Composable () -> Unit): Probe {
        val owner = object : ViewModelStoreOwner {
            override val viewModelStore = ViewModelStore()
        }
        val scene = onEdt {
            ImageComposeScene(width = 520, height = 900, density = Density(1f)) {
                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides owner,
                    LocalIsWideLayout provides false,
                ) {
                    // 钉成浅色：像素探针找的是白卡片；跟系统走的话，Windows 深色模式下卡片是暗的，一行都量不到。
                    XJTUToolBoxTheme(darkModeOverride = "light") { GlassWindow(glass = false) { content() } }
                }
            }
        }
        try {
            onEdt { scene.render(0L) }
            repeat(12) { i ->
                Thread.sleep(150)
                onEdt { scene.render((i + 1) * 300_000_000L) }
            }
            return onEdt {
                val image = scene.render(13 * 300_000_000L)
                val semantics = assertNotNull(scene.semanticsOwners.firstOrNull(), "读不到语义树")
                val nodes = nodesOf(semantics)
                Probe(
                    dialogTitle = nodes.withText(dialogTitleLabel)?.boundsInRoot,
                    cardRows = image.cardRows(),
                    texts = nodes.flatMap { it.texts() }.distinct(),
                )
            }
        } finally {
            onEdt { scene.close() }
        }
    }

    /** 与功能页相同的嵌套 Scaffold，弹窗始终打开以便对照宿主边界。 */
    @Composable
    private fun pageWithDialog() {
        AppPageScaffold {
            RoundDialog(show = true, title = dialogTitleLabel, onDismissRequest = {}) {}
        }
    }

    @Composable
    private fun shellWithDialog() {
        AppShell(
            nav = ShellNavState(
                tabs = desktopTabs(),
                target = ShellTarget.App(AppRoute.Library),
                onSelect = {},
            ),
            pageHost = ShellPageHost.CURRENT_ONLY,
            glassStyle = false,
            bottomInset = 0.dp,
            contentWindowInsets = WindowInsets(0),
            page = { _, _ -> pageWithDialog() },
        )
    }

    @Test
    fun `页里的弹窗按整个窗口居中，不是按底栏上面那块`() {
        val probe = probe { shellWithDialog() }
        println("PROBE[shell] 弹窗标题=${probe.dialogTitle}")
        println("PROBE[shell] 弹窗卡片 rows=${probe.cardRows.first}..${probe.cardRows.last}")
        println("PROBE[shell] 语义树文字=${probe.texts}")

        val title = assertNotNull(probe.dialogTitle, "弹窗标题不在语义树里 —— 提示没弹？")

        val card = probe.cardRows
        val cardBottom = card.last + 1f
        // 两侧互为对照：语义树里那个标题就落在像素量出来的那张卡里
        assertTrue(
            title.top >= card.first - 1f && title.bottom <= cardBottom + 1f,
            "弹窗标题 $title 不在像素量出来的那张卡（rows=${card.first}..${card.last}）里 —— " +
                "两边量的不是同一个东西？",
        )

        // 对话框比正中略低。按整个窗口算，不是按去掉底栏的那块
        val height = cardBottom - card.first
        val center = (900f + 0.12f * (900f - height)) / 2f
        assertEquals(center, (card.first + cardBottom) / 2f, 8f, "弹窗没有按窗口摆：rows=${card.first}..${card.last}")
    }

}

/** 在 AWT 事件队列上执行并等结果（与 `RenderScreens.onEdt` 同一份纪律）。 */
private fun <T> onEdt(block: () -> T): T {
    var result: T? = null
    var failure: Throwable? = null
    SwingUtilities.invokeAndWait {
        try {
            result = block()
        } catch (t: Throwable) {
            failure = t
        }
    }
    failure?.let { throw it }
    @Suppress("UNCHECKED_CAST")
    return result as T
}
