package com.xjtu.toolbox.lms

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 作业截止的静默查询节流，桌面、网页服务端和 iOS 共用。 */
class LmsDueRefreshTest {
    private var now = 0L
    private var runs = 0
    private val refresh = LmsDueRefresh { now }

    @Test
    fun `失败也算查过，间隔内不再登学堂`() = runBlocking {
        assertTrue(refresh.ifStale("a") { runs++; error("学堂登不上") })
        now += LmsDueRefresh.TTL.inWholeMilliseconds - 1
        assertFalse(refresh.ifStale("a") { runs++ })
        now += 1
        assertTrue(refresh.ifStale("a") { runs++ })
        assertEquals(2, runs)
    }

    @Test
    fun `没网或密码被拒时不跑也不记，恢复后立即能查`() = runBlocking {
        assertFalse(refresh.ifStale("a", allowed = { false }) { runs++ })
        assertTrue(refresh.ifStale("a") { runs++ })
        assertEquals(1, runs)
    }

    @Test
    fun `账号各算各的，没有账号不跑`() = runBlocking {
        assertTrue(refresh.ifStale("a") { runs++ })
        assertTrue(refresh.ifStale("b") { runs++ })
        assertFalse(refresh.ifStale("") { runs++ })
        assertEquals(2, runs)
    }
}
