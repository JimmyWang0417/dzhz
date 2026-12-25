package com.xjtu.toolbox.ui.glass.coui

import kotlin.test.Test
import kotlin.test.assertEquals

class CouiNavigationReleaseTest {
    @Test fun tapSelectsAnotherItemOnly() {
        assertEquals(2, couiNavigationReleaseTarget(selected = 0, pending = null, down = 2, up = 2))
        assertEquals(null, couiNavigationReleaseTarget(selected = 0, pending = null, down = 0, up = 0))
        assertEquals(1, couiNavigationReleaseTarget(selected = -1, pending = null, down = 1, up = 1))
    }

    @Test fun dragSelectsWhereItEnds() {
        assertEquals(3, couiNavigationReleaseTarget(selected = 0, pending = 3, down = 0, up = 3))
        // 从格子之间的缝里松手，按最后预选的那格算
        assertEquals(2, couiNavigationReleaseTarget(selected = 0, pending = 2, down = 0, up = null))
    }
}
