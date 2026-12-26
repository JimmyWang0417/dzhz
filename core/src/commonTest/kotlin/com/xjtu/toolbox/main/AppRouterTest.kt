package com.xjtu.toolbox.main

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AppRouterTest {
    private class Host(
        var online: Boolean? = true,
        override var hasCredentials: Boolean = true,
        override var demoActive: Boolean = false,
    ) : AppRouterHost {
        val log = mutableListOf<String>()
        override fun isOnline() = online
        override fun recordOpenUsage(route: AppRoute) { log += "open:${route.id}" }
        override fun recordSiteUse(type: LoginType) { log += "site:${type.name}" }
        override fun onUnknownRoute(id: String) { log += "unknown:$id" }
    }

    private val host = Host()
    private val stack = navBackStackOf(AppRoute.Main)
    private var pops = 0
    private val tabs = MainTabState(BottomTab.HOME.name).apply {
        bar = BarTab.barOf(listOf("HOME", "COURSES", AppRoute.Library.id, "PROFILE"))
    }

    private fun router(demo: Boolean = false) = AppRouter(AppNavigator(stack) { pops++ }, tabs, host, demo)

    @Test
    fun routeOnTheBarSwitchesTabAndLeavesSubPages() {
        val router = router()
        assertTrue(router.tryOpen(AppRoute.Settings))
        assertTrue(router.tryOpen(AppRoute.Library))
        assertEquals(AppRoute.Library.id, tabs.selectedId)
        assertEquals(1, stack.size)
        assertEquals(1, pops)
    }

    @Test
    fun openAsPageKeepsTheWayBackEvenWhenOnTheBar() {
        router().openAsPage(AppRoute.Library)
        assertEquals(BottomTab.HOME.name, tabs.selectedId)
        assertEquals(AppRoute.Library, stack.last())
    }

    @Test
    fun paymentCodeIsAnOverlayNotAPage() {
        val router = router()
        assertTrue(router.tryOpen(AppRoute.PaymentCode))
        assertTrue(router.showPaymentCode)
        assertEquals(1, stack.size)
    }

    @Test
    fun openingTheSamePageTwiceDoesNotStackIt() {
        val router = router()
        router.open(AppRoute.Settings)
        router.open(AppRoute.Settings)
        router.open(AppRoute.Accounts)
        router.open(AppRoute.Settings)
        assertEquals(listOf<Any>(AppRoute.Main, AppRoute.Settings), stack.toList())
    }

    @Test
    fun offlineOpensCachedPagesAndRefusesTheRest() {
        host.online = false
        val router = router()
        assertTrue(router.tryOpen(AppRoute.Schedule))
        assertEquals("COURSES", tabs.selectedId)
        assertFalse(router.tryOpen(AppRoute.PaymentCode))
        assertFalse(router.showPaymentCode)
    }

    @Test
    fun withoutAnAccountTheSiteIsStillCountedButThePageStaysClosed() {
        host.hasCredentials = false
        assertFalse(router().tryOpen(AppRoute.CampusCard))
        assertEquals(listOf("open:campus_card", "site:CAMPUS_CARD"), host.log)
        assertEquals(1, stack.size)
    }

    @Test
    fun askingPidaiPrefersTheHoverPanel() {
        val router = router()
        router.pidaiOverlay = { true }
        assertFalse(router.tryOpen(AppRoute.Agent))
        assertEquals(1, stack.size)
        assertEquals(emptyList(), host.log)

        router.pidaiOverlay = { false }
        assertTrue(router.tryOpen(AppRoute.Agent))
        assertEquals(AppRoute.Agent, stack.last())
    }

    @Test
    fun standaloneWindowHandsBarPagesBackToTheMainWindow() {
        val handed = mutableListOf<MobileHandoff.Request>()
        val router = router().apply { offMain = { handed += it } }

        assertFalse(router.tryOpen(AppRoute.Library))
        assertFalse(router.tryOpen(AppRoute.Main))
        router.selectTab(BottomTab.PROFILE)
        assertEquals(
            listOf(
                MobileHandoff.Request.Route(AppRoute.Library),
                MobileHandoff.Request.Route(AppRoute.Main),
                MobileHandoff.Request.Tab(BottomTab.PROFILE),
            ),
            handed,
        )
        // 记账由主窗口那一侧做一次
        assertEquals(emptyList(), host.log)

        assertTrue(router.tryOpen(AppRoute.Library, asPage = true))
        assertTrue(router.tryOpen(AppRoute.Settings))
        assertEquals(3, handed.size)
    }

    @Test
    fun tabRemovedFromTheBarOpensAsAPage() {
        router().selectTab(BottomTab.TOOLS)
        assertEquals(AppRoute.Zyxf, stack.last())
    }

    @Test
    fun unknownIdIsReportedAndIgnored() {
        router().open("不存在的页面")
        assertEquals(listOf("unknown:不存在的页面"), host.log)
        assertEquals(1, stack.size)
    }

    @Test
    fun demoOpensSamplePagesOnlyAndRecordsNothing() {
        host.demoActive = true
        val router = router(demo = true)
        assertTrue(router.tryOpen(AppRoute.Library))
        assertFalse(router.tryOpen(AppRoute.Coupon))
        assertEquals(emptyList(), host.log)
        // 退出演示后，旧页面发来的跳转不算数
        host.demoActive = false
        assertFalse(router.tryOpen(AppRoute.Settings))
    }

    @Test
    fun oldLmsReminderKeepsOnlyTheEntrance() {
        val opened = mutableListOf<AppRoute>()
        var acknowledged = 0
        val target = AppRoute.Lms(courseId = 7)
        fun open(session: String?, active: String?) =
            openLaunchRoute(target, "A", session, { active }, opened::add) { acknowledged++ }

        assertTrue(open("A", "A"))
        assertTrue(open("B", "B"))
        assertEquals(listOf<AppRoute>(target, AppRoute.Lms()), opened)
        assertEquals(1, acknowledged)
        assertNull(opened.firstOrNull { it == AppRoute.Main })
    }
}
