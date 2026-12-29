package com.xjtu.toolbox.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 壳模型（[ShellTab] / [ShellTabs] / [ShellNavState] / [ShellLayout] / [ShellLaunchLayer]）。 */
class ShellModelTest {

    private fun tab(id: String, target: ShellTarget = ShellTarget.Custom(id), badge: Boolean = false) = ShellTab(
        id = id,
        label = id,
        icon = Icons.Filled.Home,
        target = target,
        showsAccountBadge = badge,
    )

    // 与 `:app` 的 BottomTab 同序：首页 / 日程 / 屁岱 / 学辅 / 我的（角标在最后那一格）
    private val tabs = ShellTabs(
        listOf(
            tab("HOME"),
            tab("COURSES"),
            tab("PIDAI"),
            tab("TOOLS"),
            tab("PROFILE", badge = true),
        ),
    )

    /** 桌面那一份 tab 集合的形状（最后一格是「全部」）：钉「非 tab 路由不高亮任何一格」用它。 */
    private val routeTabs = ShellTabs(
        listOf(
            tab("home", ShellTarget.App(AppRoute.Main)),
            tab("all", ShellTarget.AllPages),
        ),
    )

    // ── tab 集合语义 ──

    @Test
    fun `集合按 id 反查并保住顺序`() {
        assertEquals(listOf("HOME", "COURSES", "PIDAI", "TOOLS", "PROFILE"), tabs.ids)
        assertEquals(5, tabs.size)
        assertEquals("HOME", tabs.first.id)
        assertEquals(2, tabs.indexOf("PIDAI"))
        assertEquals("TOOLS", tabs.byId("TOOLS")?.id)
        assertEquals("TOOLS", tabs[3].id)
    }

    @Test
    fun `认不出的 id 返回 null 与负序号（端上自己决定退到哪一格）`() {
        assertNull(tabs.byId("PIDAI_V2"))
        assertNull(tabs.byId(null))
        assertEquals(-1, tabs.indexOf("PIDAI_V2"))
    }

    @Test
    fun `空集合与重复 id 都是构造错误`() {
        assertFailsWith<IllegalArgumentException> { ShellTabs(emptyList()) }
        assertFailsWith<IllegalArgumentException> { ShellTabs(listOf(tab("A"), tab("A"))) }
    }

    // ── 选中态 ──

    @Test
    fun `当前页落在某一格上就高亮那一格`() {
        val nav = ShellNavState(tabs = tabs, target = ShellTarget.Custom("HOME"), onSelect = {})
        assertEquals("HOME", nav.selected?.id)
        val known = ShellNavState(tabs = tabs, target = ShellTarget.Custom("TOOLS"), onSelect = {})
        assertEquals("TOOLS", known.selected?.id)
    }

    @Test
    fun `非 tab 路由不高亮任何一格`() {
        // 不属于底栏任何一格的路由不能被画成第一格高亮。
        val offTab = ShellNavState(tabs = routeTabs, target = ShellTarget.App(AppRoute.Fitness), onSelect = {})
        assertNull(offTab.selected)
        // 一格都不高亮时序号是 -1（底栏 / 侧栏按它判「没有一格是选中态」）
        assertEquals(-1, routeTabs.indexOf(offTab.selected?.id))

        // 落在某一格上、以及落在「全部」那一格上，高亮的就还是它
        assertEquals("home", ShellNavState(routeTabs, ShellTarget.App(AppRoute.Main), {}).selected?.id)
        assertEquals("all", ShellNavState(routeTabs, ShellTarget.AllPages, {}).selected?.id)
    }

    @Test
    fun `按需读取的当前页随来源变化，同一份状态不必重建`() {
        var current: ShellTarget = ShellTarget.Custom("HOME")
        val nav = ShellNavState(tabs, targetOf = { current }, onSelect = {})
        assertEquals("HOME", nav.selected?.id)
        current = ShellTarget.Custom("PIDAI")
        assertEquals("PIDAI", nav.selected?.id)
    }

    @Test
    fun `点按时只判断一次，拒绝后不执行切页回调`() {
        val checked = mutableListOf<String>()
        val selected = mutableListOf<String>()
        val nav = ShellNavState(
            tabs = tabs,
            target = tabs.first.target,
            canSelect = { checked += it.id; it.id != "TOOLS" },
            onSelect = { selected += it.id },
        )
        nav.onSelect(tabs[3])
        nav.onSelect(tabs[1])
        assertEquals(listOf("TOOLS", "COURSES"), checked)
        assertEquals(listOf("COURSES"), selected)
    }

    // ── 账号角标（没登录时一个红点）──

    @Test
    fun `只有标了角标的那一格才画`() {
        val nav = ShellNavState(tabs = tabs, target = ShellTarget.Custom("HOME"), onSelect = {}, signedOut = true)
        // 登录着的时候一格都不画
        val bare = ShellNavState(tabs = tabs, target = ShellTarget.Custom("HOME"), onSelect = {})
        assertNull(bare.badge(tabs.byId("PROFILE")!!))
        // 没登录时只有那一格画（其余四格仍然不画）
        assertNotNull(nav.badge(tabs.byId("PROFILE")!!))
        tabs.tabs.filter { it.id != "PROFILE" }.forEach { assertNull(nav.badge(it)) }
    }

    // ── 当前页那一层（ShellPage / ShellPageHost）──

    @Test
    fun `当前页不属于任何一格时交给 page 的仍然是当前页`() {
        val nav = ShellNavState(tabs = routeTabs, target = ShellTarget.App(AppRoute.Fitness), onSelect = {})
        assertEquals(ShellTarget.App(AppRoute.Fitness), nav.currentShellPage().target)
        assertNull(nav.currentShellPage().tab)
    }

    @Test
    fun `Custom 页也能进 page`() {
        // 端自己的页（不属于共享路由表、也不落在任何一格上）同样要有渲染入口
        val only = ShellNavState(tabs = routeTabs, target = ShellTarget.Custom("desktop_only"), onSelect = {})
        assertEquals(ShellTarget.Custom("desktop_only"), only.currentShellPage().target)
        assertNull(only.currentShellPage().tab)

        // 落在某一格上时两样都给：`page` 按格认屏（`:app`）或按路由认屏（桌面）都拿得到判据
        val onTab = ShellNavState(tabs = routeTabs, target = ShellTarget.AllPages, onSelect = {})
        assertEquals(ShellTarget.AllPages, onTab.currentShellPage().target)
        assertEquals("all", onTab.currentShellPage().tab?.id)
    }

    @Test
    fun `哪一种摆法由端上说（不属于任何一格时退回只画当前页）`() {
        val onTab = ShellNavState(tabs = routeTabs, target = ShellTarget.App(AppRoute.Main), onSelect = {})
        assertTrue(onTab.keepsVisitedTabPages(ShellPageHost.VISITED_TABS))
        assertFalse(onTab.keepsVisitedTabPages(ShellPageHost.CURRENT_ONLY))

        val offTab = ShellNavState(tabs = routeTabs, target = ShellTarget.App(AppRoute.Fitness), onSelect = {})
        // 不属于任何一格时不能走 tab 宿主：那一档没一格是 active，画出来是一张全空的页
        assertFalse(offTab.keepsVisitedTabPages(ShellPageHost.VISITED_TABS))
        assertFalse(offTab.keepsVisitedTabPages(ShellPageHost.CURRENT_ONLY))
    }

    // ── 形态学（屏形状 × 界面风格）──

    @Test
    fun `形态判据`() {
        // 宽屏一律竖向胶囊，经典风格只是画成实底
        assertEquals(ShellForm.SIDE_BAR, shellForm(isWide = true))
        assertEquals(ShellForm.GLASS_BAR, shellForm(isWide = false))
    }

    @Test
    fun `只有浮着的底栏要页面留白`() {
        assertEquals(GLASS_BAR_HEIGHT + 24.dp + 24.dp, ShellForm.GLASS_BAR.bottomReserve(24.dp))
        assertEquals(0.dp, ShellForm.SIDE_BAR.bottomReserve(24.dp))
    }

    // ── 冷启动弹层的优先级 ──

    @Test
    fun `冷启动同一刻只弹一层，公告优先`() {
        assertNull(ShellLaunchLayer.layer(bulletin = false, update = false, changelog = false))
        assertEquals(ShellLaunchLayer.CHANGELOG, ShellLaunchLayer.layer(false, false, true))
        assertEquals(ShellLaunchLayer.UPDATE, ShellLaunchLayer.layer(false, true, true))
        assertEquals(ShellLaunchLayer.BULLETIN, ShellLaunchLayer.layer(true, true, true))
    }

    // ── 导航模型 ──

}
