package com.xjtu.toolbox.main

import androidx.compose.runtime.mutableStateOf
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.*
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

class MobileNavigationTest {
    private val bar = listOf(BottomTab.HOME, BottomTab.COURSES, BottomTab.TOOLS, BottomTab.PROFILE).map { BarTab.of(it) }
    private val tabs = MainTabState(BottomTab.COURSES.name).also { it.bar = bar }
    private val stack = navBackStackOf(AppRoute.Main)
    private var blur = 0
    private val navigator = AppNavigator(stack) { blur++ }

    @Test fun tabHistorySkipsRemovedItemsAndFallsBackHome() {
        val exit = MobileExit { fail("unexpected exit") }
        tabs.select(BottomTab.TOOLS)
        tabs.select(BottomTab.PROFILE)
        assertTrue(tabs.consumeBack(bar.filterNot { it.core == BottomTab.TOOLS }, exit))
        assertTrue(tabs.returning)
        assertEquals(BottomTab.COURSES.name, tabs.selectedId)
        assertTrue(tabs.consumeBack(bar, exit))
        assertFalse(tabs.returning)
        assertEquals(BottomTab.HOME.name, tabs.selectedId)
    }

    @Test fun secondBackOnlyExitsWithinWindow() {
        var time = 0L
        var notices = 0
        val exit = MobileExit({ time }) { notices++ }
        tabs.jumpHome()
        assertTrue(tabs.consumeBack(bar, exit))
        time = 2000
        assertTrue(tabs.consumeBack(bar, exit))
        time += 1999
        assertFalse(tabs.consumeBack(bar, exit))
        assertEquals(2, notices)
    }

    @Test fun rootBackClosesSearchBeforeUnwindingDetailsAndTabHistory() {
        val search = MobileHomeSearch(mutableStateOf(true), mutableStateOf("校历"), keyboard = null)
        val exit = MobileExit { fail("These events must not exit") }
        tabs.select(BottomTab.PROFILE)
        navigator.navigate(AppRoute.Settings)

        assertTrue(tabs.consumeBack(bar, exit, search, navigator::popBackStack))
        assertFalse(search.expanded)
        assertEquals("校历", search.query)
        assertEquals(AppRoute.Settings, navigator.current)
        assertTrue(tabs.consumeBack(bar, exit, search, navigator::popBackStack))
        assertEquals(AppRoute.Main, navigator.current)
        assertEquals(BottomTab.PROFILE.name, tabs.selectedId)
        assertTrue(tabs.consumeBack(bar, exit, search, navigator::popBackStack))
        assertEquals(BottomTab.COURSES.name, tabs.selectedId)
    }

    @Test fun courseTileUsesTabBeforeLoginAndFallsBackToNormalRoutingWhenRemoved() {
        val opened = mutableListOf<AppRoute>()
        tabs.select(BottomTab.PROFILE)
        navigator.selectTab(tabs, BottomTab.COURSES, { opened.add(it) })
        assertTrue(opened.isEmpty())
        assertEquals(BottomTab.COURSES.name, tabs.selectedId)
        tabs.bar = bar.filterNot { it.core == BottomTab.COURSES }
        tabs.select(BottomTab.HOME)
        navigator.selectTab(tabs, BottomTab.COURSES, { opened.add(it) })
        assertEquals(listOf<AppRoute>(AppRoute.Schedule), opened)
        assertEquals(BottomTab.HOME.name, tabs.selectedId)
    }

    @Test fun onboardingAndRepeatedNavigationKeepOneRoot() {
        navigator.navigate(AppRoute.Accounts)
        navigator.navigate(AppRoute.Accounts)
        navigator.navigate(AppRoute.Settings)
        navigator.navigate(AppRoute.Accounts)
        assertEquals(1, blur)
        assertEquals(2, stack.size)
        assertTrue(navigator.popBackStack())
        assertEquals(AppRoute.Main, navigator.current)
        assertFalse(navigator.popBackStack())
        assertEquals(2, blur)
        assertEquals(BottomTab.COURSES.name, tabs.selectedId)
    }

    @Test fun landingAsPagePreservesCallerAndTabSelectionClearsDetails() {
        navigator.land(tabs, AppRoute.Settings) { fail() }
        navigator.land(tabs, AppRoute.Zyxf, asPage = true) { fail() }
        assertEquals(AppRoute.Zyxf, navigator.current)
        navigator.popBackStack()
        assertEquals(AppRoute.Settings, navigator.current)
        navigator.land(tabs, AppRoute.Zyxf) { fail() }
        assertEquals(BottomTab.TOOLS.name, tabs.selectedId)
        assertEquals(1, stack.size)
        var overlays = 0
        navigator.land(tabs, AppRoute.PaymentCode) { overlays++ }
        assertEquals(1, overlays)
        assertEquals(1, stack.size)
    }
}
