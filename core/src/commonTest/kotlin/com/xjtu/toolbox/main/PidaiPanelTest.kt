package com.xjtu.toolbox.main

import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 打开小岱时弹不弹浮窗：不能和小岱页同时出现两个输入框。 */
class PidaiPanelTest {
    private val home = BottomTab.HOME.name

    @Test
    fun alreadyOnThePidaiPageNothingPopsUpOverIt() {
        assertFalse(opensPidaiPanel(AppRoute.Agent, home, panelOpen = false))
        assertFalse(opensPidaiPanel(null, BottomTab.PIDAI.name, panelOpen = false))
    }

    @Test
    fun anOpenPanelKeepsTheConversation() {
        assertTrue(opensPidaiPanel(null, home, panelOpen = true))
    }

    @Test
    fun otherPagesPopItUpAndHomeGoesToThePage() {
        assertTrue(opensPidaiPanel(AppRoute.Library, home, panelOpen = false))
        // 小岱那一格上面盖着别的子页
        assertTrue(opensPidaiPanel(AppRoute.Library, BottomTab.PIDAI.name, panelOpen = false))
        assertTrue(opensPidaiPanel(null, BottomTab.COURSES.name, panelOpen = false))
        assertFalse(opensPidaiPanel(null, home, panelOpen = false))
    }
}
