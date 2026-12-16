package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServiceSearchTest {
    @Test
    fun quickChipsFollowHostCapabilities() {
        assertEquals(listOf("课表", "空教室", "校园卡", "成绩", "付款码", "通知"), GlobalSearchIndex.quickChips(null))
        val routes = setOf(AppRoute.JwappScore.id, AppRoute.Schedule.id)
        assertEquals(listOf("课表", "成绩"), GlobalSearchIndex.quickChips(routes))
        assertTrue(GlobalSearchIndex.search("付款码", openable = routes).isEmpty())
        assertTrue(GlobalSearchIndex.entries(openable = emptySet()).isEmpty())
    }

    @Test
    fun matchesAliasesFeaturesAndNonHomeServices() {
        val routes = setOf(AppRoute.JwappScore.id, AppRoute.CampusCard.id, AppRoute.Settings.id)
        fun routeOf(query: String) = GlobalSearchIndex.search(query, openable = routes)
            .filterIsInstance<SearchEntry.Screen>().single().route
        assertEquals(AppRoute.JwappScore, routeOf("  GpA  "))
        assertEquals(AppRoute.CampusCard, routeOf("干饭人账单"))
        assertEquals(AppRoute.Settings, routeOf("偏好"))
        assertTrue(GlobalSearchIndex.search("问小岱", openable = routes).isEmpty())
    }

    @Test
    fun pinyinUsesTheSameVisibilityFilterAsChineseSearch() {
        val routes = setOf(AppRoute.CampusCard.id)
        for (query in listOf("校园卡", "xiaoyuanka", "xyk")) {
            val result = GlobalSearchIndex.search(query, openable = routes)
            assertEquals(AppRoute.CampusCard, (result.single() as SearchEntry.Screen).route)
            assertTrue(GlobalSearchIndex.search(query, openable = emptySet()).isEmpty())
        }
    }

    @Test
    fun accountAndPluginServicesRetainTheirOwnVisibility() {
        val routes = setOf(AppRoute.Iclassface.id)
        assertTrue(GlobalSearchIndex.entries(AccountType.POSTGRADUATE, openable = routes).isEmpty())
        assertEquals(1, GlobalSearchIndex.entries(AccountType.UNDERGRADUATE, openable = routes).size)
        val plugin = AppService(AppRoute.Plugin("test"), "测试插件", "", ServiceCategory.TOOL, pluginPage = true)
        val hit = GlobalSearchIndex.search("测试插件", extra = listOf(plugin)).single()
        assertEquals(plugin.route, (hit as SearchEntry.Screen).route)
        assertTrue(GlobalSearchIndex.search("测试插件", extra = listOf(plugin), openable = routes).isEmpty())
    }

    @Test
    fun recognizesAddressesWithoutRewritingThePathOrQuery() {
        assertEquals("https://Example.COM/Course?ID=1", searchUrlOf(" Example.COM/Course?ID=1 "))
        assertEquals("HTTPS://localhost:8080", searchUrlOf("HTTPS://localhost:8080"))
        assertNull(searchUrlOf("成绩 查询"))
        assertNull(searchUrlOf("file:///test"))
    }
}
