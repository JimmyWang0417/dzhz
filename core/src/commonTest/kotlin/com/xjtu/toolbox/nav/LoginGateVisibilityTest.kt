package com.xjtu.toolbox.nav

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import com.xjtu.toolbox.plugin.isPluginManagement
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginGateVisibilityTest {
    @Test fun pluginManagementDoesNotClaimRuntimeRoutes() {
        assertTrue(AppRoute.Plugins.isPluginManagement)
        assertTrue(AppRoute.PluginDetail("test").isPluginManagement)
        assertFalse(AppRoute.PluginWeb("test").isPluginManagement)
        assertFalse(AppRoute.PluginTools("test").isPluginManagement)
        assertFalse(AppRoute.Plugin("test", "page").isPluginManagement)
    }

    @Test fun onlyOnlineBooksRequireATextbookSession() {
        val local = AppRoute.Jiaocai1Reader("local:abc123")
        val online = AppRoute.Jiaocai1Reader("abc123")
        assertEquals(null, local.mobileRouteGate(false, false, false))
        assertEquals(com.xjtu.toolbox.auth.LoginType.JIAOCAI, online.mobileRouteGate(false, false, false)?.type)
        assertEquals(null, online.mobileRouteGate(true, false, false))
    }

    @Test fun loginGateIsTitledByThePageEvenWithArguments() {
        for (route in listOf(AppRoute.OfficialServices(), AppRoute.OfficialServices("选课"))) {
            assertEquals("官方服务", route.mobileRouteGate(false, false, false)?.title)
        }
        // 网页也带参数，不能认成目录里的「网站导航」
        val print = AppRoute.Browser("https://dzpz.xjtu.edu.cn/").mobileRouteGate(false, false, false)
        assertEquals(com.xjtu.toolbox.auth.LoginType.DZPZ.label, print?.title)
    }

    @Test fun textbookLaunchersPreserveGuestShelfAndReaderArguments() {
        val opened = mutableListOf<AppRoute>()
        for (route in listOf(AppRoute.Jiaocai, AppRoute.Jiaocai1)) {
            assertTrue(route.isTextbookEntry)
            assertEquals(1, MobileTextbookEntry(route, false, {}).initialTab)
            val entry = MobileTextbookEntry(route, true, { opened.add(it) })
            assertEquals(route, entry.route)
            assertEquals(if (route == AppRoute.Jiaocai) 0 else 2, entry.initialTab)
            entry.onOpenBook("id +/", "书名 +/")
            assertEquals(AppRoute.Jiaocai1Reader("id +/", "书名 +/"), opened.single())
            opened.clear()
        }
        assertEquals(0, MobileTextbookEntry(AppRoute.Jiaocai, false, {}, demo = true).initialTab)
        assertFalse(AppRoute.Jiaocai1Reader("1", "T").isTextbookEntry)
        assertFailsWith<IllegalStateException> { MobileTextbookEntry(AppRoute.Main, false, {}) }
    }

    @Test
    fun onlyAccountIndependentContentCanShowForGuests() {
        for (online in listOf(false, true)) {
            assertFalse(AppRoute.Schedule.showsBeforeLogin(hasCredentials = false, online = online))
            assertTrue(AppRoute.Jiaocai.showsBeforeLogin(hasCredentials = false, online = online))
            assertTrue(AppRoute.Jiaocai1.showsBeforeLogin(hasCredentials = false, online = online))
        }
    }

    @Test
    fun cachedPagesCanShowExceptForOnlineTextbooks() {
        for (online in listOf(false, true)) {
            assertTrue(AppRoute.Schedule.showsBeforeLogin(hasCredentials = true, online = online))
            assertFalse(AppRoute.PaymentCode.showsBeforeLogin(hasCredentials = true, online = online))
            assertFalse(AppRoute.Lms().showsBeforeLogin(hasCredentials = true, online = online))
        }
        for (route in listOf(AppRoute.Jiaocai, AppRoute.Jiaocai1)) {
            assertTrue(route.showsBeforeLogin(hasCredentials = true, online = false))
            assertFalse(route.showsBeforeLogin(hasCredentials = true, online = true))
        }
    }

    @Test
    fun nativeTabsAndStandaloneLmsOwnTheirLoading() {
        fun AppRoute.gate(native: Boolean = false, pinned: Boolean = false, demo: Boolean = false) =
            mobileGateType(demo, native, pinned)
        val lms = AppRoute.Lms()
        assertTrue(lms.gate() == null)
        assertTrue(lms.gate(pinned = true) == lms.loginType)
        assertTrue(AppRoute.Schedule.gate(native = true) == null)
        assertTrue(AppRoute.Schedule.gate() == AppRoute.Schedule.loginType)
        assertTrue(AppRoute.Schedule.gate(demo = true) == null)
        assertTrue(AppRoute.Main.gate() == null)
    }

    @Test fun bothMobileHostsUseTheSamePinnedTitleAndLazyNetworkCheck() {
        val lms = AppRoute.Lms()
        val gate = checkNotNull(lms.mobileRouteGate(false, false, true))
        assertTrue(gate.title == com.xjtu.toolbox.home.BottomBarTabs.label(lms))
        assertTrue(lms.mobileRouteGate(false, false, false) == null)
        assertTrue(AppRoute.Schedule.mobileRouteGate(false, true, false) == null)
        assertTrue(AppRoute.Schedule.mobileRouteGate(true, false, false) == null)
        val schedule = checkNotNull(AppRoute.Schedule.mobileRouteGate(false, false, false))
        assertTrue(schedule.showsContent(true) { error("Not needed") })
        assertFalse(schedule.showsContent(false) { error("No credentials") })
    }

    @Test fun onlyKnownOfflineBypassesTextbookLoginWithCredentials() {
        for (route in listOf(AppRoute.Jiaocai, AppRoute.Jiaocai1)) {
            val gate = checkNotNull(route.mobileRouteGate(false, false, false))
            assertTrue(gate.showsContent(false) { error("guest shelf is local") })
            var reads = 0
            assertFalse(gate.showsContent(true) { reads++; null })
            assertTrue(reads == 1)
            assertTrue(gate.showsContent(true) { false })
            assertFalse(gate.showsContent(true) { true })
        }
    }
}
