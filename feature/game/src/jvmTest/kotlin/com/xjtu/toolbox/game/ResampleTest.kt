package com.xjtu.toolbox.game

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class ResampleTest {
    @Test
    fun invalidRateLeavesSamplesUntouched() {
        val samples = floatArrayOf(0f, 1f)
        for (rate in listOf(0f, -1f, Float.NaN, Float.POSITIVE_INFINITY)) {
            assertSame(samples, resample(samples, rate))
        }
    }

    @Test
    fun `rate 1 原样返回，2 倍速长度减半，0_5 倍速长度翻倍`() {
        val x = FloatArray(100) { it / 100f }
        assertSame(x, resample(x, 1f))
        assertEquals(50, resample(x, 2f).size)
        assertEquals(200, resample(x, 0.5f).size)
    }

    @Test
    fun `线性插值落在相邻样本之间`() {
        val y = resample(floatArrayOf(0f, 1f, 0f, 1f), 0.5f)
        assertEquals(0.5f, y[1], 1e-6f)
    }
}
