package com.xjtu.toolbox.home

import com.xjtu.toolbox.home.l10n.HomeStrings
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HomeTranslationBannerTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
    }

    @Test
    fun hiddenForSimplifiedChinese() {
        assertFalse(shouldShowTranslationBanner(ResolvedLanguage.ZH_CN, dismissed = false))
    }

    @Test
    fun shownForEnglishUntilDismissed() {
        assertTrue(shouldShowTranslationBanner(ResolvedLanguage.EN, dismissed = false))
        assertFalse(shouldShowTranslationBanner(ResolvedLanguage.EN, dismissed = true))
    }

    @Test
    fun tbdNoteFollowsSourceCounts() {
        val none = object : L10nTbdSource {
            override fun tbdCount(language: ResolvedLanguage) = 0
        }
        val some = object : L10nTbdSource {
            override fun tbdCount(language: ResolvedLanguage) = if (language == ResolvedLanguage.EN) 2 else 0
        }
        assertFalse(translationBannerHasTbd(ResolvedLanguage.EN, listOf(none)))
        assertTrue(translationBannerHasTbd(ResolvedLanguage.EN, listOf(none, some)))
        assertFalse(translationBannerHasTbd(ResolvedLanguage.ZH_CN, listOf(some)))
    }

    @Test
    fun bannerStringsAreLocalized() {
        assertEquals(0, HomeStrings.tbdCount(ResolvedLanguage.ZH_CN))
        assertEquals(0, HomeStrings.tbdCount(ResolvedLanguage.EN))
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val en = HomeStrings.current
        assertEquals("like this", en.translationBannerTbdSample)
        assertTrue("like this" in en.translationBannerTbdNote(en.translationBannerTbdSample))
        assertEquals("Dismiss", en.translationBannerClose)
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        val zh = HomeStrings.current
        assertEquals("待定术语", zh.translationBannerTbdSample)
        assertTrue("待定术语" in zh.translationBannerTbdNote(zh.translationBannerTbdSample))
        assertEquals("关闭", zh.translationBannerClose)
    }
}
