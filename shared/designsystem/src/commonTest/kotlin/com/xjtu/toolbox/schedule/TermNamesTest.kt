package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class TermNamesTest {
    @AfterTest
    fun reset() = AppLocale.overrideForTest(null)

    @Test
    fun attendanceAndScoreNamesBothBecomeEnglish() {
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals("2026 Fall", termTitle("2026-2027 第一学期"))
        assertEquals("2026 Fall", termTitle("2026-2027学年 第一学期"))
        assertEquals("2027 Spring", termTitle("2026-2027 第二学期"))
        assertEquals("2026 Fall", termTitle("2026-2027 第1学期"))
        assertEquals("2027 Summer", termTitle("2026-2027 第3学期"))
        assertEquals("2026 Summer", termTitle("2025-2026学年 夏季小学期"))
        assertEquals("2025 级", termTitle("2025 级"))
    }

    @Test
    fun chineseKeepsTheFullName() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertEquals("2026-2027 第一学期", termTitle("2026-2027 第一学期"))
        assertEquals("2026 秋", shortTermName("2026-2027学年 第一学期"))
    }
}
