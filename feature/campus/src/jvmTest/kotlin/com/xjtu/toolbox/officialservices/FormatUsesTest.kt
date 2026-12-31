package com.xjtu.toolbox.officialservices

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class FormatUsesTest {
    @After fun tearDown() = AppLocale.overrideForTest(null)

    @Test
    fun formatsUsesReadably() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        assertEquals("9999", formatOfficialServiceUses(9_999))
        assertEquals("1万", formatOfficialServiceUses(10_000))
        assertEquals("3.6万", formatOfficialServiceUses(36_420))
        assertEquals("309万", formatOfficialServiceUses(3_096_123))
        assertEquals("1.2亿", formatOfficialServiceUses(123_456_789))
    }

    @Test
    fun englishUsesItsOwnUnits() {
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals("9999", formatOfficialServiceUses(9_999))
        assertEquals("10k", formatOfficialServiceUses(10_000))
        assertEquals("36.4k", formatOfficialServiceUses(36_420))
        assertEquals("3.1M", formatOfficialServiceUses(3_096_123))
        assertEquals("123.5M", formatOfficialServiceUses(123_456_789))
    }
}
