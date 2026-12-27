package com.xjtu.toolbox.l10n

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TranslationStatusTest {
    private class FakeSource(private val zh: Int, private val en: Int) : L10nTbdSource {
        override fun tbdCount(language: ResolvedLanguage): Int = when (language) {
            ResolvedLanguage.ZH_CN -> zh
            ResolvedLanguage.EN -> en
        }
    }

    @Test
    fun aggregatesAcrossSourcesPerLanguage() {
        val a = FakeSource(zh = 0, en = 2)
        val b = FakeSource(zh = 0, en = 1)
        assertEquals(3, TranslationStatus.tbdCount(ResolvedLanguage.EN, a, b))
        assertTrue(TranslationStatus.hasTbd(ResolvedLanguage.EN, a, b))
        assertFalse(TranslationStatus.hasTbd(ResolvedLanguage.ZH_CN, a, b))
        assertFalse(TranslationStatus.hasTbd(ResolvedLanguage.EN, emptyList()))
    }

    @Test
    fun translationBannerDismissalResetsOnUpgradeOrLanguageSwitch() {
        val raw = keyValueStore("translation_status_unit_test").apply { clear() }
        val settings = SettingsStore(raw)
        assertFalse(settings.isTranslationBannerDismissed("1.0.0", ResolvedLanguage.EN))
        settings.dismissTranslationBanner("1.0.0", ResolvedLanguage.EN)
        assertTrue(SettingsStore(raw).isTranslationBannerDismissed("1.0.0", ResolvedLanguage.EN))
        assertFalse(settings.isTranslationBannerDismissed("1.0.1", ResolvedLanguage.EN))
        assertFalse(settings.isTranslationBannerDismissed("1.0.0", ResolvedLanguage.ZH_CN))
        assertEquals("1.0.0|en", raw.getString(SettingsStore.KEY_TRANSLATION_BANNER_DISMISSED))
    }
}
