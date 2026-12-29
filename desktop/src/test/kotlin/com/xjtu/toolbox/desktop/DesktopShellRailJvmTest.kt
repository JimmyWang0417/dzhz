package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.glass.glassBarSupported
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeCardGroupScreen
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.home.HomeNextUp
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.mobileShellTabs
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.shell.ShellTarget
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.calculateIsWideLayout
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** 共享壳在两种窗口形状下的形态：五格是画成侧栏、还是画成底栏，以及五格挤不挤得下。 */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopShellRailJvmTest {

    /** 900×900 里「这一格属于侧栏」的判据：整格都在左边这条竖带里。 */
    private val railStripRight = 100f

    /** 520×900 里「这一格属于底栏」的判据：整格都在下边这条横带里。 */
    private val barStripTop = 700f

    private fun flatten(root: SemanticsNode): List<SemanticsNode> =
        listOf(root) + root.children.flatMap { flatten(it) }

    /** 合并树 + 未合并树：文字叶子（纯 Text）只在未合并树里是一枚独立的节点（宽度从它身上读）。 */
    private fun nodesOf(owner: SemanticsOwner): List<SemanticsNode> =
        flatten(owner.rootSemanticsNode) + flatten(owner.unmergedRootSemanticsNode)

    private fun SemanticsNode.texts(): List<String> =
        config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            // 底栏只有图标，名字在读屏描述里
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    /** 能点的那一层（`selectable` 会把格子里那几样合并上来，所以标签文字也在它身上）。 */
    private fun List<SemanticsNode>.clickable(label: String): SemanticsNode? =
        firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) != null && label in it.texts() }

    /** 纯文字那一层：宽度就是那几个字真占的宽度（拿来判「有没有被挤到换行/截断」）。 */
    private fun List<SemanticsNode>.labelLeaf(label: String): SemanticsNode? =
        firstOrNull { it.config.getOrNull(SemanticsActions.OnClick) == null && label in it.texts() }

    private fun renderScene(width: Int, height: Int, content: @Composable () -> Unit): ImageComposeScene =
        ImageComposeScene(width = width, height = height, density = Density(1f)) {
            XJTUToolBoxTheme { content() }
        }

    /** 把窗口形状喂给共享壳，壳自己判「底栏还是侧栏」（与 `ToolboxDesktopApp` 同型）。 */
    private fun shellScene(
        width: Int,
        height: Int,
        glass: Boolean = false,
        onSelect: (ShellTab) -> Unit = {},
        target: ShellTarget = ShellTarget.App(AppRoute.Main),
        pageContent: @Composable () -> Unit = { Box(Modifier.fillMaxSize()) { Text("当前页") } },
    ): ImageComposeScene =
        renderScene(width, height) {
            CompositionLocalProvider(LocalIsWideLayout provides calculateIsWideLayout()) {
                AppShell(
                    nav = ShellNavState(
                        tabs = desktopTabs(),
                        target = target,
                        onSelect = onSelect,
                    ),
                    pageHost = ShellPageHost.CURRENT_ONLY,
                    // 玻璃/经典两个形态都跑得动（宽窗玻璃下侧栏同形，见下面那条测试）
                    glassStyle = glass,
                    bottomInset = 0.dp,
                    contentWindowInsets = WindowInsets(0),
                    page = { _, _ -> pageContent() },
                )
            }
        }

    @Test
    fun `实体竖铰链两侧的首页课程和考勤都落在侧栏对面`() {
        val host = object : HomeHost {
            override val honoredCards = setOf(HomeCard.NEXT_UP, HomeCard.SERVICE_GRID, HomeCard.CATEGORY_STATS)
            override val audience = AccountType.UNDERGRADUATE
            override val greetingName = ""
            override val dateLabel = ""
            override val weekNumber = 1
            override val nextUp = HomeNextUp(HomeIcons.of(AppRoute.Schedule), "大学物理", timeLabel = "14:00")
            override val stats = mapOf(AppRoute.Attendance.id to HomeStat("本周出勤正常"))
            override val openableRouteIds = setOf(AppRoute.Schedule.id, AppRoute.Attendance.id)
        }
        val tabs = mobileShellTabs(listOf(BarTab.of(BottomTab.HOME), BarTab.of(BottomTab.PROFILE)))
        fun checkHome(width: Int, height: Int, sideOnRight: Boolean) {
            val hinge = Rect(width / 2f - 8f, 0f, width / 2f + 8f, height.toFloat())
            val scene = renderScene(width, height) {
                CompositionLocalProvider(LocalIsWideLayout provides true) {
                    AppShell(
                        nav = ShellNavState(tabs, ShellTarget.App(AppRoute.Main), {}),
                        pageHost = ShellPageHost.CURRENT_ONLY,
                        glassStyle = false,
                        bottomInset = 0.dp,
                        contentWindowInsets = WindowInsets(0),
                        sideOnRight = sideOnRight,
                        fold = hinge,
                        page = { _, insets -> HomeCardGroupScreen(host, sideInsets = insets.sides) },
                    )
                }
            }
            try {
                repeat(8) { scene.render(it * 100_000_000L) }
                val nodes = nodesOf(scene.semanticsOwners.first())
                for (label in listOf("大学物理", "本周出勤正常")) {
                    val bounds = assertNotNull(nodes.labelLeaf(label), "找不到「$label」").boundsInRoot
                    assertFalse(bounds.isEmpty, "「$label」未显示")
                    assertTrue(if (sideOnRight) bounds.right <= hinge.left else bounds.left >= hinge.right, "$label $bounds / $hinge")
                }
            } finally {
                scene.close()
            }
        }
        checkHome(720, 840, sideOnRight = false)
        checkHome(840, 900, sideOnRight = true)
    }

    @Test
    fun `宽窗里五格画在左侧栏里（不是底栏），文字也没被挤掉`() {
        val tabs = desktopTabs()
        val scene = shellScene(width = 900, height = 900)
        try {
            scene.render(0L)
            val owner = assertNotNull(scene.semanticsOwners.firstOrNull(), "读不到语义树")
            val nodes = nodesOf(owner)

            tabs.tabs.forEach { tab ->
                val item = assertNotNull(nodes.clickable(tab.label), "宽窗里找不到「${tab.label}」那一格")
                val box = item.boundsInRoot
                assertTrue(
                    box.left >= 0f && box.right <= railStripRight,
                    "宽窗（900×900）里「${tab.label}」不在左侧栏里：left=${box.left} right=${box.right}",
                )
                val label = assertNotNull(nodes.labelLeaf(tab.label), "「${tab.label}」那格没有文字层")
                val w = label.boundsInRoot.width
                assertTrue(
                    w in 16f..70f,
                    "「${tab.label}」的文字宽度是 $w（胶囊宽 72dp）—— 要么没画出来、要么被挤到换行/截断",
                )
            }
            // 侧栏是竖着排的：五格的纵坐标依次变大（底栏那一排五格会是同一个 y）
            val tops = tabs.tabs.map { assertNotNull(nodes.clickable(it.label), "${it.label} 不在").boundsInRoot.top }
            assertEquals(tops.sorted(), tops, "五格没有按竖序排：$tops —— 这看着像还画着底栏")
        } finally {
            scene.close()
        }
    }

    @Test
    fun `窄窗（手机比例）里五格画在底栏里（不是侧栏）`() {
        val tabs = desktopTabs()
        val scene = shellScene(width = 520, height = 900)
        try {
            scene.render(0L)
            val owner = assertNotNull(scene.semanticsOwners.firstOrNull(), "读不到语义树")
            val nodes = nodesOf(owner)

            tabs.tabs.forEach { tab ->
                val item = assertNotNull(nodes.clickable(tab.label), "窄窗里找不到「${tab.label}」那一格")
                val box = item.boundsInRoot
                assertTrue(
                    box.top >= barStripTop && box.bottom <= 900f,
                    "窄窗（520×900）里「${tab.label}」不在底栏里（或底栏被挤到窗外了）：" +
                        "top=${box.top} bottom=${box.bottom}",
                )
                assertTrue(box.width > 40f, "底栏那一格只有 ${box.width} 宽 —— 五格挤不下?")
            }
            // 底栏是一排：五格的横坐标依次变大
            val lefts = tabs.tabs.map { assertNotNull(nodes.clickable(it.label), "${it.label} 不在").boundsInRoot.left }
            assertEquals(lefts.sorted(), lefts, "五格没有按横序排：$lefts —— 这看着像还画着侧栏")
        } finally {
            scene.close()
        }
    }

    @Test
    fun `侧栏里点「学辅」那一格，回调拿到的是学辅资料页`() {
        var picked: ShellTarget? = null
        val scene = shellScene(width = 900, height = 900, onSelect = { picked = it.target })
        try {
            scene.render(0L)
            val owner = assertNotNull(scene.semanticsOwners.firstOrNull(), "读不到语义树")
            val services = assertNotNull(nodesOf(owner).clickable("学辅"), "侧栏里找不到「学辅」那一格")
            val action = assertNotNull(services.config.getOrNull(SemanticsActions.OnClick), "「学辅」那一格不可点")
            assertEquals(true, action.action?.invoke(), "「学辅」那一格的点击没被处理")
            assertEquals(DesktopTarget.App(AppRoute.Zyxf), picked?.toDesktop())
        } finally {
            scene.close()
        }
    }

    @Test
    fun `玻璃风格在宽窗里与经典同形：五格仍然在左侧栏里`() {
        val tabs = desktopTabs()
        val scene = shellScene(width = 900, height = 900, glass = true)
        try {
            scene.render(0L)
            val owner = assertNotNull(scene.semanticsOwners.firstOrNull(), "读不到语义树")
            val nodes = nodesOf(owner)

            tabs.tabs.forEach { tab ->
                val box = assertNotNull(nodes.clickable(tab.label), "宽窗玻璃下找不到「${tab.label}」那一格").boundsInRoot
                assertTrue(
                    box.left >= 0f && box.right <= railStripRight,
                    "宽窗 + 玻璃下「${tab.label}」跑出侧栏了：left=${box.left} right=${box.right}",
                )
            }
        } finally {
            scene.close()
        }
    }

}
