package com.xjtu.toolbox.desktop

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.ShellTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 桌面这一端接共享壳的那条缝（`DesktopShell.kt`）：五格、以及「当前页」两个方向的换算。 */
class DesktopShellJvmTest {

    @Test
    fun `五格的顺序文字与底栏从左到右一致`() {
        assertEquals(
            listOf("首页", "日程", "小岱", "学辅", "我的"),
            desktopTabs().tabs.map { it.label },
        )
        assertEquals(
            listOf("HOME", "COURSES", "PIDAI", "TOOLS", "PROFILE"),
            desktopTabs().ids,
        )
    }

    @Test
    fun `五格的 id 与目标都不重复（一格指向一页）`() {
        val tabs = desktopTabs()
        assertTrue(tabs.ids.all { it.isNotBlank() }, "id 不能是空串：${tabs.ids}")
        assertEquals(tabs.size, tabs.ids.toSet().size, "id 重复了：${tabs.ids}")
        val targets = tabs.tabs.map { it.target }
        assertEquals(tabs.size, targets.toSet().size, "两格指向了同一页：$targets")
    }

    @Test
    fun `一级入口与默认启动页一致`() {
        val startupKeys = listOf(
            SettingsStore.TAB_KEY_HOME, SettingsStore.TAB_KEY_SCHEDULE, SettingsStore.TAB_KEY_AGENT,
            SettingsStore.TAB_KEY_SERVICES, SettingsStore.TAB_KEY_PROFILE,
        )
        assertEquals(startupKeys.map { desktopStartTarget(it).toShell() }, desktopTabs().tabs.map { it.target })
    }

    @Test
    fun `当前页两个方向往返一致`() {
        listOf(
            DesktopTarget.App(AppRoute.Main),
            DesktopTarget.App(AppRoute.Fitness),
            DesktopTarget.App(AppRoute.Schedule),
            DesktopTarget.Profile,
        ).forEach { target ->
            assertEquals(target, target.toShell().toDesktop(), "$target 换算一圈变了")
        }
        assertEquals(AppRoute.Fitness, (DesktopTarget.App(AppRoute.Fitness).toShell() as ShellTarget.App).route)
    }

    @Test
    fun `壳里有而这一端没有的那一档如实返回 null（全部页面、端自己的页）`() {
        assertNull(ShellTarget.AllPages.toDesktop())
        assertNull(ShellTarget.Custom("desktop_only").toDesktop())
    }

    @Test
    fun `自定义底栏：中间格按设置排，小岱跟在第一格后面，打不开的功能不上栏`() {
        val custom = desktopTabs("library,schedule,zyxf")
        assertEquals(listOf("HOME", "library", "PIDAI", "COURSES", "TOOLS", "PROFILE"), custom.ids)
        assertEquals(ShellTarget.App(AppRoute.Library), custom.byId("library")?.target)
        // 扫一扫这一端不做 ⇒ 存盘里有也被滤掉，一格不剩回默认
        assertEquals(desktopTabs().ids, desktopTabs(AppRoute.QrScan.id).ids)
    }

    @Test
    fun `默认启动页认格子 id、规范值与路由 id，被换下底栏的回首页`() {
        val tabs = desktopTabs("library,schedule")
        assertEquals(DesktopTarget.App(AppRoute.Library), desktopStartTarget("library", tabs))
        assertEquals(DesktopTarget.Profile, desktopStartTarget(SettingsStore.TAB_KEY_PROFILE, tabs))
        assertEquals(DesktopTarget.App(AppRoute.Schedule), desktopStartTarget("junk", tabs), "认不出的值回日程")
        assertEquals(DesktopTarget.App(AppRoute.Main), desktopStartTarget("TOOLS", tabs), "学辅不在这条底栏上 ⇒ 回首页")
    }

    @Test
    fun `并存期存下的新思源默认启动页落到思源学堂`() {
        val tabs = desktopTabs("lms_new,schedule")
        assertEquals(DesktopTarget.App(AppRoute.Lms()), desktopStartTarget("lms_new", tabs))
        assertEquals(DesktopTarget.App(AppRoute.Lms()), desktopStartTarget("lms", tabs))
    }

    @Test
    fun `我的是桌面自己的一页，不占 AppRoute`() {
        assertEquals(DesktopTarget.Profile, DesktopTarget.Profile.toShell().toDesktop())
        assertEquals(DesktopTarget.Profile.toShell(), desktopTabs().byId("PROFILE")?.target)
    }

    @Test
    fun `学辅那一格是真的学辅资料页，原服务列表里的功能都在首页宫格里`() {
        assertEquals(ShellTarget.App(AppRoute.Zyxf), desktopTabs().byId("TOOLS")?.target)
        val grid = com.xjtu.toolbox.home.HomeCards
            .groups(AccountType.UNDERGRADUATE, emptyMap(), DESKTOP_OPENABLE_ROUTE_IDS)
            .flatMap { it.rows }.map { it.key }.toSet()
        listOf(AppRoute.SchoolCalendar, AppRoute.Library, AppRoute.YellowPage, AppRoute.Games, AppRoute.SsActivity)
            .forEach { assertTrue(it.id in grid, "${it.id} 不在首页宫格里") }
    }
}
