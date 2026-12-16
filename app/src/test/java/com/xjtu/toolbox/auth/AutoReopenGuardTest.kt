package com.xjtu.toolbox.auth

import com.xjtu.toolbox.auth.AutoReopenGuard.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class AutoReopenGuardTest {
    @Test
    fun `第一次失效自动重开`() {
        val guard = AutoReopenGuard(windowMs = 30_000, duplicateMs = 2_000)
        assertEquals(Decision.REOPEN, guard.decide("score|a", now = 100_000))
    }

    @Test
    fun `重开后时间窗里又失效就停下`() {
        val guard = AutoReopenGuard(windowMs = 30_000, duplicateMs = 2_000)
        guard.decide("score|a", now = 100_000)
        assertEquals(Decision.GIVE_UP, guard.decide("score|a", now = 105_000))
        // 被拦下的那次不续时间窗：还是从上次重开算
        assertEquals(Decision.GIVE_UP, guard.decide("score|a", now = 129_000))
        assertEquals(Decision.REOPEN, guard.decide("score|a", now = 130_001))
    }

    @Test
    fun `同一次失效的几个请求只算一次`() {
        val guard = AutoReopenGuard(windowMs = 30_000, duplicateMs = 2_000)
        guard.decide("score|a", now = 100_000)
        assertEquals(Decision.DUPLICATE, guard.decide("score|a", now = 100_000))
        assertEquals(Decision.DUPLICATE, guard.decide("score|a", now = 101_500))
        assertEquals(Decision.GIVE_UP, guard.decide("score|a", now = 102_001))
    }

    @Test
    fun `不同页面和不同账号各算各的`() {
        val guard = AutoReopenGuard(windowMs = 30_000, duplicateMs = 2_000)
        guard.decide("score|a", now = 100_000)
        assertEquals(Decision.REOPEN, guard.decide("card|a", now = 105_000))
        assertEquals(Decision.REOPEN, guard.decide("score|b", now = 105_000))
    }

    @Test
    fun `时钟往回拨不卡死`() {
        val guard = AutoReopenGuard(windowMs = 30_000, duplicateMs = 2_000)
        guard.decide("score|a", now = 100_000)
        assertEquals(Decision.REOPEN, guard.decide("score|a", now = 50_000))
    }
}
