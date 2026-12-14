package com.xjtu.toolbox.schedule

import kotlin.test.Test
import kotlin.test.assertEquals

class CustomCourseDurationTest {
    @Test
    fun movingStartPreservesDefaultAndCustomDurations() {
        assertEquals(9 * 60 + 25, shiftedScheduleEnd(8 * 60 + 25, 60))
        assertEquals(10 * 60 + 10, shiftedScheduleEnd(8 * 60 + 25, 105))
    }

    @Test
    fun endIsClampedToMidnight() {
        assertEquals(24 * 60, shiftedScheduleEnd(23 * 60 + 40, 60))
    }
}
