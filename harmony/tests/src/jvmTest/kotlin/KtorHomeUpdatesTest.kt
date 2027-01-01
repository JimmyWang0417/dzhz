package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals

class KtorHomeUpdatesTest {
    @Test
    fun cachedPagesReplaceAndRemoveOnlyTheirOwnSummaries() {
        val report = HomeStat("学期报告")
        val before = mapOf(
            AppRoute.Coupon.id to HomeStat("旧券", count = 1),
            AppRoute.Judge.id to HomeStat("旧评教"),
            AppRoute.TermReport.id to report,
        )
        val coupon = HomeStat("新券", count = 3)
        val saved = mapOf(AppRoute.Coupon.id to coupon)
        assertEquals(
            saved + (AppRoute.TermReport.id to report),
            before.withSavedSummaries(listOf(AppRoute.Coupon, AppRoute.Judge), saved),
        )
    }

    @Test
    fun quickPinsPreserveUserOrderAndFilterUnavailableServices() {
        val web = AppService(AppRoute.PluginWeb("enabled"), "web", "", ServiceCategory.TOOL, pluginPage = true)
        val hidden = web.copy(route = AppRoute.PluginWeb("hidden"), showOnHome = false)
        val other = web.copy(route = AppRoute.PluginWeb("other"), audience = AccountType.POSTGRADUATE)
        val blocked = web.copy(route = AppRoute.PluginWeb("blocked"))
        val plugins = listOf(web, hidden, other, blocked)
        val keys = listOf(
            web.route.id, AppRoute.Coupon.id, AppRoute.CampusCard.id, hidden.route.id,
            other.route.id, blocked.route.id, AppRoute.Agent.id,
        )
        val openable = keys.toSet() - blocked.route.id
        fun pins(services: List<AppService>, enabled: Boolean) =
            mobileQuickRoutes(keys, AccountType.UNDERGRADUATE, services, openable, enabled)
        assertEquals(listOf(web.route, AppRoute.CampusCard), pins(plugins, false))
        assertEquals(listOf(AppRoute.CampusCard, AppRoute.Agent), pins(emptyList(), true))
    }
}
