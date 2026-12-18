package com.xjtu.toolbox.home

import com.xjtu.toolbox.main.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.ShellPage
import com.xjtu.toolbox.shell.ShellTarget
import kotlin.test.*

class MobileSlotTest {
    @Test fun builtInTabsShareTargetsAndProfileIsNotAccounts() {
        val routes = mapOf(
            BottomTab.HOME to AppRoute.Main,
            BottomTab.COURSES to AppRoute.Schedule,
            BottomTab.PIDAI to AppRoute.Agent,
            BottomTab.TOOLS to AppRoute.Zyxf,
            BottomTab.PROFILE to null,
        )
        assertEquals(BottomTab.entries.toSet(), routes.keys)
        for ((tab, expected) in routes) {
            val slot = BarTab.of(tab).shellTab()
            val page = ShellPage(slot.target, slot)
            assertEquals(tab, page.mobileTab)
            assertEquals(expected, page.mobileRoute)
        }
    }

    @Test fun detailKeepsItsArgumentsAndUnrelatedSlotsNeverOpenAccounts() {
        val route = AppRoute.Jiaocai1Reader("local:123", "教材")
        val highlighted = BarTab.of(BottomTab.PROFILE).shellTab()
        val detail = ShellPage(ShellTarget.App(route), highlighted)
        assertNull(detail.mobileTab)
        assertSame(route, detail.mobileRoute)
        assertSame(route, ShellPage(ShellTarget.App(route), null).mobileRoute)
        assertNull(ShellPage(ShellTarget.Custom("other"), null).mobileRoute)
        assertNull(ShellPage(ShellTarget.AllPages, null).mobileRoute)
        assertEquals(AppRoute.Accounts, ShellPage(ShellTarget.App(AppRoute.Accounts), null).mobileRoute)
    }
}
