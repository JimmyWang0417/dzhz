package com.xjtu.toolbox.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ScheduleLoadProblemTest {
    @Test fun guestWithoutCacheCanOpenAccounts() {
        val problem = assertNotNull(offlineScheduleProblem(false, "", false))
        assertTrue(problem.loginRequired)
        assertEquals("查看学校课表需要登录", problem.message)
    }

    @Test fun cachedTimetablesRemainReadable() {
        assertNull(offlineScheduleProblem(true, "", false))
        assertNull(offlineScheduleProblem(true, "student", true))
    }

    @Test fun accountOrSavedCredentialsKeepRetry() {
        for ((account, saved) in listOf("student" to false, "student" to true, "" to true)) {
            val problem = assertNotNull(offlineScheduleProblem(false, account, saved))
            assertFalse(problem.loginRequired)
            assertEquals("所选学期暂无缓存课表，请联网后重试", problem.message)
        }
    }
}
