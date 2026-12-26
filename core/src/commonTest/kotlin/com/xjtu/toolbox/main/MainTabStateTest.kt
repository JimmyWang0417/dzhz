package com.xjtu.toolbox.main

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MainTabStateTest {
    private val home = BottomTab.HOME.name
    private val courses = BottomTab.COURSES.name
    private val tools = BottomTab.TOOLS.name
    private val profile = BottomTab.PROFILE.name

    private fun tabs(vararg ids: String) = MainTabState(home).apply { bar = BarTab.barOf(ids.toList()) }

    @Test
    fun backWalksThroughVisitedTabsOnce() {
        val tabs = tabs(home, courses, tools, profile)
        val onBar = tabs.bar.mapTo(HashSet()) { it.id }
        tabs.selectedId = courses
        tabs.selectedId = profile
        tabs.selectedId = courses

        assertFalse(tabs.returning)
        assertTrue(tabs.back(onBar))
        assertEquals(profile, tabs.selectedId)
        assertTrue(tabs.returning)
        assertTrue(tabs.back(onBar))
        assertEquals(home, tabs.selectedId)
        assertFalse(tabs.back(onBar))
    }

    @Test
    fun backSkipsTabsRemovedFromTheBar() {
        val tabs = tabs(home, courses, tools, profile)
        tabs.selectedId = tools
        tabs.selectedId = profile
        assertTrue(tabs.back(setOf(home, profile)))
        assertEquals(home, tabs.selectedId)
    }

    @Test
    fun jumpHomeLeavesNoWayBackToThePreviousTab() {
        val tabs = tabs(home, profile)
        tabs.selectedId = profile
        tabs.jumpHome()
        assertEquals(home, tabs.selectedId)
        assertFalse(tabs.back(setOf(home, profile)))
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
        tabs.selectedId = BottomTab.PIDAI.name
        assertEquals(null, tabs.pidaiTabTitle())
        tabs.selectedId = courses
        assertEquals("日程", tabs.pidaiTabTitle())
    }
}
