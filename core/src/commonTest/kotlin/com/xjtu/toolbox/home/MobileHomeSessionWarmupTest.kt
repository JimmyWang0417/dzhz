package com.xjtu.toolbox.home

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class MobileHomeSessionWarmupTest {
    @Test fun barKeepsUserOrderAndSkipsRepeatedSites() {
        val home = BarTab.of(BottomTab.HOME)
        val ss = home.copy(route = AppRoute.SsActivity)
        assertEquals(
            listOf(LoginType.SS, LoginType.CAMPUS_CARD),
            homeBarSites(listOf(home, ss, home.copy(route = AppRoute.CampusCard), ss)),
        )
    }

    @Test fun backgroundTimeDoesNotCountTowardsANewForegroundPeriod() = runTest {
        var calls = 0
        fun start() = launch { runHomeSessionKeepAlive { calls++ } }
        val interval = HomeSessionWarmup.FOREGROUND_INTERVAL_MS
        val first = start()
        advanceTimeBy(interval - 1)
        first.cancelAndJoin()
        advanceTimeBy(interval)
        val second = start()
        advanceTimeBy(interval - 1)
        assertEquals(0, calls)
        advanceTimeBy(1)
        runCurrent()
        assertEquals(1, calls)
        second.cancelAndJoin()
        advanceTimeBy(interval)
        assertEquals(1, calls)
    }
}
