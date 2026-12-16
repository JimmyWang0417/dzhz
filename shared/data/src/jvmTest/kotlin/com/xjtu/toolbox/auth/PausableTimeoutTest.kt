package com.xjtu.toolbox.auth

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PausableTimeoutTest {

    @Test fun `不暂停时到点取消正在跑的块并返回 null`() = runTest {
        var cancelled = false
        val result = withTimeoutPausedWhile(1_000, MutableStateFlow(false), testTimeSource) {
            try { awaitCancellation() } finally { cancelled = true }
        }
        assertNull(result)
        assertTrue(cancelled)
        assertEquals(1_000, testScheduler.currentTime)
    }

    @Test fun `等验证码的时段不计时，前后两段网络时间累加`() = runTest {
        val paused = MutableStateFlow(false)
        launch {
            delay(600); paused.value = true   // 网络 600
            delay(5_000); paused.value = false // 等输入 5000，不计
        }
        val result = withTimeoutPausedWhile(1_000, paused, testTimeSource) { delay(5_900); "ok" }
        assertEquals("ok", result)

        paused.value = false
        launch { delay(600); paused.value = true; delay(5_000); paused.value = false }
        val late = withTimeoutPausedWhile(1_000, paused, testTimeSource) { delay(6_500); "late" }
        // 600 + 400 = 1000 毫秒网络时间用完，在 6000 处取消
        assertNull(late)
    }
}
