package com.xjtu.toolbox.widget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttendanceWidgetSyncTest {

    @Test fun `#861 同一模式下失败重试仍受五分钟节流`() {
        assertTrue(AttendanceWidgetSync.autoThrottled(now = 60_000, lastAttempt = 0, attemptMode = "m1", mode = "m1"))
        assertFalse(AttendanceWidgetSync.autoThrottled(now = 5 * 60_000, lastAttempt = 0, attemptMode = "m1", mode = "m1"))
    }

    @Test fun `#861 手动查询失败后立即触发自动补查仍被节流`() {
        // requestSync 与 requestAutoSync 记下同一个 modeToken
        assertTrue(AttendanceWidgetSync.autoThrottled(now = 1_000, lastAttempt = 0, attemptMode = "m1", mode = "m1"))
    }

    @Test fun `#861 进出演示换了模式，上一模式留下的节流窗口不拦补查`() {
        assertFalse(AttendanceWidgetSync.autoThrottled(now = 60_000, lastAttempt = 0, attemptMode = "before-demo", mode = "after-demo"))
        assertFalse(AttendanceWidgetSync.autoThrottled(now = 60_000, lastAttempt = 0, attemptMode = null, mode = "after-demo"))
    }

    @Test fun `#863 提示归属按账号和模式区分`() {
        assertEquals(AttendanceWidgetSync.queryingOwner("a", "m"), AttendanceWidgetSync.queryingOwner("a", "m"))
        assertNotEquals(AttendanceWidgetSync.queryingOwner("a", "m"), AttendanceWidgetSync.queryingOwner("b", "m"))
        assertNotEquals(AttendanceWidgetSync.queryingOwner("a", "m"), AttendanceWidgetSync.queryingOwner("a", "demo"))
    }

    @Test fun `#865 重跑的任务认出已落盘的查询，走补重画分支`() {
        assertTrue(checkSatisfied("a", lastStartedAt = 200, account = "a", requestTime = 100))
        assertFalse(checkSatisfied("a", lastStartedAt = 50, account = "a", requestTime = 100))
        assertFalse(checkSatisfied("b", lastStartedAt = 200, account = "a", requestTime = 100))
        assertFalse(checkSatisfied("a", lastStartedAt = 200, account = "a", requestTime = Long.MAX_VALUE))
    }
}
