package com.xjtu.toolbox.main

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainTabStateTest {
    @BeforeTest
    fun setUp() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
    }

    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }
    private val home = BottomTab.HOME.name
    private val courses = BottomTab.COURSES.name
    private val tools = BottomTab.TOOLS.name
    private val profile = BottomTab.PROFILE.name

    private fun tabs(vararg ids: String) = MainTabState(home).apply { bar = BarTab.barOf(ids.toList()) }

    /** 点底栏逛过几格都一样：按一次回首页，再按就该离开了。 */
    @Test
    fun backGoesHomeNoMatterHowManyTabsWereVisited() {
        val tabs = tabs(home, courses, tools, profile)
        for (id in listOf(courses, profile, tools)) tabs.select(id)
        assertTrue(tabs.back())
        assertEquals(home, tabs.selectedId)
        assertFalse(tabs.back())
    }

    /** 从页面内容跳过来的：先回原来那格，只退这一步，再回首页。 */
    @Test
    fun backReturnsToWhereAJumpCameFrom() {
        val tabs = tabs(home, courses, tools, profile)
        tabs.select(profile)
        tabs.jumpTo(tools)
        tabs.jumpTo(courses)
        tabs.jumpTo(courses)
        assertTrue(tabs.back())
        assertEquals(tools, tabs.selectedId)
        assertTrue(tabs.back())
        assertEquals(home, tabs.selectedId)
        assertFalse(tabs.back())
    }

    /** 跳过来以后又点了底栏（哪怕点的就是这一格），或那一格已移出底栏：直接回首页。 */
    @Test
    fun tappingTheBarForgetsTheJump() {
        val tabs = tabs(home, courses, tools)
        tabs.select(tools)
        tabs.jumpTo(courses)
        tabs.select(courses)
        assertTrue(tabs.back())
        assertEquals(home, tabs.selectedId)

        tabs.select(tools)
        tabs.jumpTo(courses)
        tabs.bar = BarTab.barOf(listOf(home, courses))
        assertTrue(tabs.back())
        assertEquals(home, tabs.selectedId)
    }

    /** 跳去首页后按返回该离开应用，不能又回到来的那格。 */
    @Test
    fun jumpingHomeLeavesNoWayBack() {
        val tabs = tabs(home, profile)
        tabs.select(profile)
        tabs.jumpTo(home)
        assertEquals(home, tabs.selectedId)
        assertFalse(tabs.back())
    }

    @Test
    fun barDropsUnknownAndRepeatedIds() {
        val bar = BarTab.barOf(listOf(home, "没有这一格", AppRoute.Library.id, home, profile))
        assertEquals(listOf(home, AppRoute.Library.id, profile), bar.map { it.id })
        assertTrue(bar[1].isRouteTab)
        assertEquals(home, bar.selectedOf("已移走").id)
    }

    @Test
    fun demoOnlyOffersTabsWithSampleData() {
        assertTrue(isDemoTabAvailable(BarTab.of(BottomTab.HOME)))
        assertTrue(isDemoTabAvailable(BarTab.of(AppRoute.Library.id)))
        assertFalse(isDemoTabAvailable(BarTab.of(AppRoute.Coupon.id)))
        assertFalse(isDemoTabAvailable(null))
    }

    @Test
    fun pidaiReadsTheTabNameExceptOnHomeAndItsOwnTab() {
        val tabs = tabs(home, BottomTab.PIDAI.name, courses)
        assertEquals(null, tabs.pidaiTabTitle())
        tabs.select(BottomTab.PIDAI.name)
        assertEquals(null, tabs.pidaiTabTitle())
        tabs.select(courses)
        assertEquals("日程", tabs.pidaiTabTitle())
    }
}
