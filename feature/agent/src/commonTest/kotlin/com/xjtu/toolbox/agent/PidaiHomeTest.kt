package com.xjtu.toolbox.agent

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 小岱归位到哪里：看当前这一页，收起窗口的那一刻定住。 */
class PidaiHomeTest {
    private fun home(route: AppRoute?, onBar: Boolean = route == null, hidden: Boolean = false) = pidaiHome(route, onBar, hidden)

    @Test
    fun eachPageHasOnePlace() {
        assertEquals(PidaiHome.Bar, home(null))
        assertEquals(PidaiHome.Edge, home(AppRoute.Library))
        // 桌面和网页：放在栏上的功能也算站在栏上
        assertEquals(PidaiHome.Bar, home(AppRoute.Library, onBar = true))
        assertEquals(PidaiHome.None, home(AppRoute.Settings))
        assertEquals(PidaiHome.None, home(AppRoute.Agent, onBar = true))
        assertEquals(PidaiHome.None, home(AppRoute.Library, hidden = true))
        assertEquals(PidaiHome.None, home(null, hidden = true))
    }

    @Test
    fun closingOnTheSamePageGoesBackToItsPlace() {
        for (home in PidaiHome.entries) {
            val homing = PidaiHoming(home)
            homing.follow(home, open = true)
            homing.follow(home, open = false)
            assertEquals(home, homing.panel)
        }
    }

    @Test
    fun changingPagesWhileOpenChangesWhereItLands() {
        for (from in PidaiHome.entries) for (to in PidaiHome.entries) {
            val homing = PidaiHoming(from)
            homing.follow(from, open = true)
            homing.follow(to, open = true)
            homing.follow(to, open = false)
            assertEquals(to, homing.panel, "$from 换到 $to 再收起")

            // 点卡片里的链接：收起和换页在同一帧
            val linked = PidaiHoming(from)
            linked.follow(from, open = true)
            linked.follow(to, open = false)
            assertEquals(to, linked.panel, "从 $from 点链接去 $to")
        }
    }

    @Test
    fun onceItLeavesTheCardItKeepsItsCourse() {
        val homing = PidaiHoming(PidaiHome.Edge)
        homing.follow(PidaiHome.Edge, open = true)
        homing.follow(PidaiHome.Edge, open = false)
        homing.follow(PidaiHome.Bar, open = false)
        assertEquals(PidaiHome.Edge, homing.panel)
        // 落完之前边上那只得留着，不然又没有地方落
        assertTrue(homing.floats(away = false, panelShown = true))
        assertFalse(homing.floats(away = false, panelShown = false))
        // 收到一半又打开，按新的这一页算
        homing.follow(PidaiHome.Bar, open = true)
        assertEquals(PidaiHome.Bar, homing.panel)
    }

    /** 人脸签到这类页面进了组合才声明不要小岱，比收起晚一帧。 */
    @Test
    fun aPageThatRefusesItLateLeavesItNowhereToGo() {
        val homing = PidaiHoming(PidaiHome.Bar)
        homing.follow(PidaiHome.Bar, open = true)
        homing.follow(PidaiHome.Edge, open = false)
        homing.follow(PidaiHome.None, open = false)
        assertEquals(PidaiHome.None, homing.panel)
    }

    @Test
    fun theFloatingOneStaysUntilItIsBackOnTheBar() {
        val homing = PidaiHoming(PidaiHome.Edge)
        assertTrue(homing.floats(away = true, panelShown = false))
        homing.follow(PidaiHome.Bar, open = false)
        assertTrue(homing.floats(away = true, panelShown = false))
        assertFalse(homing.floats(away = false, panelShown = false))
        // 从不放小岱的页回来，它一直站在底栏上，没有路要走
        homing.follow(PidaiHome.None, open = false)
        assertFalse(homing.floats(away = true, panelShown = false))
        homing.follow(PidaiHome.Bar, open = false)
        assertFalse(homing.floats(away = true, panelShown = false))
    }
}
