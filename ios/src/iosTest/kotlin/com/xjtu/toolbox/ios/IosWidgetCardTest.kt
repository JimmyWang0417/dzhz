package com.xjtu.toolbox.ios

import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.widget.BalanceCard
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

class IosWidgetCardTest {
    private val saved = BalanceCard(balance = 42.5f, todaySpend = 18.25f, cacheTime = 1_000L)

    @Test
    fun hiddenCardWritesNoAmounts() {
        val text = Json { encodeDefaults = true }.encodeToString(assertNotNull(saved.toIosWidget(hidden = true)))
        assertFalse("42.5" in text, text)
        assertFalse("18.25" in text, text)
        assertEquals(BalanceCard.HIDDEN, saved.toIosWidget(hidden = true)?.mask)
        assertEquals(CommonStrings.current.amountHidden, saved.toIosWidget(hidden = true)?.maskLabel)
        assertEquals(IosWidgetCard(1_000L, 42.5, 18.25), saved.toIosWidget(hidden = false))
    }

    @Test
    fun cardNeverCheckedStaysEmpty() {
        for (hidden in listOf(true, false)) assertNull(BalanceCard().toIosWidget(hidden))
    }
}
