package com.xjtu.toolbox.notification

import com.xjtu.toolbox.notification.LibraryReminderScheduler.returnDelayMinutes
import org.junit.Assert.assertEquals
import org.junit.Test

/** #730：饭点（校园时间 11:00–13:30 / 17:00–19:30）暂离，第一次回馆提示推迟半小时。 */
class LibraryReminderMealTest {

    @Test fun `饭点内的回馆提示推迟半小时`() {
        assertEquals(50L, returnDelayMinutes(11 * 60))
        assertEquals(50L, returnDelayMinutes(11 * 60 + 30))
        assertEquals(50L, returnDelayMinutes(13 * 60 + 29))
        assertEquals(50L, returnDelayMinutes(17 * 60 + 45))
    }

    @Test fun `饭点外的回馆提示保持原样`() {
        assertEquals(20L, returnDelayMinutes(9 * 60))
        assertEquals(20L, returnDelayMinutes(13 * 60 + 30))
        assertEquals(20L, returnDelayMinutes(16 * 60))
        assertEquals(20L, returnDelayMinutes(19 * 60 + 30))
    }
}
