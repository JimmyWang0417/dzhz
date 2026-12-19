package com.xjtu.toolbox.nav

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoginGateVisibilityTest {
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
