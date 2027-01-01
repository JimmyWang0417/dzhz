package com.xjtu.toolbox.home

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.weather.weatherDescription
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class HomeWeatherNamesTest {
    @AfterTest
    fun reset() = AppLocale.overrideForTest(null)

    @Test
    fun `界面和小岱对同一种天气说法一致，英文没有漏掉的`() {
        AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)
        for (code in 0..99) assertEquals(weatherDescription(code), weatherName(code), "天气代码 $code")
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        for (code in 0..99) {
            val name = weatherName(code)
            assertEquals(weatherDescription(code) == null, name == null, "天气代码 $code")
            assertTrue(name.orEmpty().all { it.code < 128 }, "天气代码 $code：$name")
        }
    }
}
