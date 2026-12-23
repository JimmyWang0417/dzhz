package com.xjtu.toolbox.home

import com.xjtu.toolbox.nav.AppRoute
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeStatsSummaryTest {
    @Test
    fun degreeProgressIsReadBackFromPushedSummary() {
        assertTrue(AppRoute.DegreeProgress.id in HomeStats.PUSHED_KEYS)
    }

    @Test
    fun creditsKeepHalfAndOmitTrailingZero() {
        assertEquals("112/160", formatCredits(112.0) + "/" + formatCredits(160.0))
        assertEquals("112.5/160.5", formatCredits(112.5) + "/" + formatCredits(160.5))
        assertEquals("0.5", formatCredits(0.5))
        assertEquals("0", formatCredits(0.0))
    }
}
