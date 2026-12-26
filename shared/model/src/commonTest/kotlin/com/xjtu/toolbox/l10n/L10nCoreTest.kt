package com.xjtu.toolbox.l10n

import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class L10nCoreTest {
    @AfterTest
    fun tearDown() {
        AppLocale.overrideForTest(null)
        AppLocale.setPreference(AppLanguage.SYSTEM, persist = false)
    }

    @Test
    fun languageTagMapping() {
        assertEquals(ResolvedLanguage.EN, ResolvedLanguage.fromLanguageTag("en"))
        assertEquals(ResolvedLanguage.EN, ResolvedLanguage.fromLanguageTag("en-US"))
        assertEquals(ResolvedLanguage.EN, ResolvedLanguage.fromLanguageTag("en_GB"))
        assertEquals(ResolvedLanguage.ZH_CN, ResolvedLanguage.fromLanguageTag("zh-CN"))
        assertEquals(ResolvedLanguage.ZH_CN, ResolvedLanguage.fromLanguageTag("zh-Hans-CN"))
        assertEquals(ResolvedLanguage.ZH_CN, ResolvedLanguage.fromLanguageTag(""))
        assertEquals(ResolvedLanguage.ZH_CN, ResolvedLanguage.fromLanguageTag(null))
    }

    @Test
    fun appLanguageStorageMapping() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageKey(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageKey("system"))
        assertEquals(AppLanguage.ZH_CN, AppLanguage.fromStorageKey("zh-CN"))
        assertEquals(AppLanguage.EN, AppLanguage.fromStorageKey("en"))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromStorageKey("unknown"))
    }

    @Test
    fun localeOverrideAndUiText() {
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        assertEquals(ResolvedLanguage.EN, AppLocale.current)
        val text = UiText.dynamic { lang -> if (lang == ResolvedLanguage.EN) "Hello" else "你好" }
        assertEquals("Hello", text.resolve())
        assertEquals("你好", text.resolve(ResolvedLanguage.ZH_CN))
        assertEquals("literal", UiText.raw("literal").resolve())
    }

    @Test
    fun formatDateAndRelativeTime() {
        val date = LocalDate(2026, 3, 5)
        assertEquals("3月5日", L10nFormat.monthDay(date, ResolvedLanguage.ZH_CN))
        assertEquals("Mar 5", L10nFormat.monthDay(date, ResolvedLanguage.EN))
        assertEquals("2026年3月5日", L10nFormat.yearMonthDay(date, ResolvedLanguage.ZH_CN))
        assertEquals("Mar 5, 2026", L10nFormat.yearMonthDay(date, ResolvedLanguage.EN))
        assertEquals("周一", L10nFormat.weekdayShort(DayOfWeek.MONDAY, ResolvedLanguage.ZH_CN))
        assertEquals("Mon", L10nFormat.weekdayShort(DayOfWeek.MONDAY, ResolvedLanguage.EN))
        assertEquals("刚刚", L10nFormat.relativeMinutesAgo(0, ResolvedLanguage.ZH_CN))
        assertEquals("Just now", L10nFormat.relativeMinutesAgo(0, ResolvedLanguage.EN))
        assertEquals("1 min ago", L10nFormat.relativeMinutesAgo(1, ResolvedLanguage.EN))
        assertEquals("5 mins ago", L10nFormat.relativeMinutesAgo(5, ResolvedLanguage.EN))
    }
}
