package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.AccountType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import com.xjtu.toolbox.nav.AppRoute

/**
 * GlobalSearchIndex 单元测试。
 *
 * 不依赖 Compose：GlobalSearchIndex 是 plain Kotlin。
 */
class GlobalSearchIndexTest {

    @Test
    fun blankQuery_returnsEmpty() {
        assertEquals(0, GlobalSearchIndex.search("").size)
        assertEquals(0, GlobalSearchIndex.search("   ").size)
    }

    @Test
    fun aliasHits() {
        // "GPA" 是别名
        val results = GlobalSearchIndex.search("GPA")
        assertTrue(
            "expected at least 1 GPA match, got ${results.size}",
            results.isNotEmpty()
        )
    }

    @Test
    fun noMatch_returnsEmpty() {
        val results = GlobalSearchIndex.search("完全不可能匹配的字符串xyz123")
        assertEquals(0, results.size)
    }

    @Test
    fun allEntries_haveNonBlankTitle() {
        GlobalSearchIndex.entries().forEach {
            assertTrue("title blank", it.title.isNotBlank())
        }
    }

    @Test
    fun fitnessAlias_hitsFitnessScreen() {
        val results = GlobalSearchIndex.search("体测")
        assertTrue(
            "expected 体测查询 screen, got ${results.map { it.title }}",
            results.any { it is SearchEntry.Screen && it.route == AppRoute.Fitness }
        )
    }

    @Test
    fun catalogCoversEveryAppService() {
        val screenRoutes = GlobalSearchIndex.entries()
            .filterIsInstance<SearchEntry.Screen>()
            .map { it.route }
            .toSet()
        val catalogRoutes = AppServices.all.map { it.route }.toSet()
        assertEquals(catalogRoutes, screenRoutes)
    }

    @Test
    fun attendance_isSearchableForBothUndergradAndPostgrad() {
        // 考勤（kq.xjtu.edu.cn）本研统一，取代了旧版按学籍分开的两个入口，
        // 两边都应该搜得到、首页都应该看得见。
        assertTrue(
            AppServices.all.any { it.route == AppRoute.Attendance && it.showOnHome },
        )
        for (accountType in listOf(AccountType.UNDERGRADUATE, AccountType.POSTGRADUATE)) {
            val homeRoutes = AppServices.homeFor(accountType).map { it.route }
            assertTrue("$accountType 首页应包含考勤", AppRoute.Attendance in homeRoutes)
            val results = GlobalSearchIndex.search("考勤", accountType)
            assertTrue(
                "$accountType 搜索「考勤」应命中考勤，got ${results.map { it.title }}",
                results.any { it is SearchEntry.Screen && it.route == AppRoute.Attendance },
            )
        }
    }

    @Test
    fun postgraduate_cannotSeeUndergraduateOnlyIclassface() {
        val homeRoutes = AppServices.homeFor(AccountType.POSTGRADUATE).map { it.route }
        assertFalse(AppRoute.Iclassface in homeRoutes)
    }
}