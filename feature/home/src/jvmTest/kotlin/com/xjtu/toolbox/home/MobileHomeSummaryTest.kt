package com.xjtu.toolbox.home

import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MobileHomeSummaryTest {
    private val exam = mapOf(EXAM_KEY to HomeStat("测试课程", "明天 · 09:00 · 模拟考场"))

    @Test fun guestDoesNotDisplayCachedAccountData() {
        assertTrue(MobileHomeSummary.glances(false, 12f, 5f, exam).isEmpty())
    }

    @Test fun aMissingCardDoesNotBecomeZeroBalance() {
        val item = MobileHomeSummary.glances(true, -1f, -1f, emptyMap()).single()
        assertEquals("—", item.value)
        assertNull(item.number)
        assertEquals(HomeTone.NORMAL, item.tone)
    }

    @Test fun balanceBeforeExamAndBothRoutesMatchTheMobileHome() {
        val items = MobileHomeSummary.glances(true, 25f, 5f, exam)
        assertEquals(listOf(AppRoute.CampusCard, AppRoute.Schedule), items.map { it.route })
        assertEquals("¥25.00", items[0].value)
        assertEquals(HomeTone.NORMAL, items[0].tone)
        assertEquals("明天", items[1].label)
        assertEquals("09:00 · 模拟考场", items[1].caption)
        assertEquals(HomeTone.ALERT, MobileHomeSummary.glances(true, 25f, -1f, exam)[0].tone)
    }

    @Test fun recentTransactionsAreLimitedAndSigned() {
        val snap = CampusCardSnapshot(CardInfo(balance = 50.2), List(5) {
            Transaction(merchant = "食堂", amount = if (it == 0) -1.25 else 3.0)
        })
        val stat = MobileHomeSummary.cardStat(snap)
        assertEquals("¥50.20", stat.value)
        assertEquals("最近 食堂 -1.25", stat.detail)
        assertEquals(4, stat.lines.size)
        assertEquals("食堂  +3.00", stat.lines.last().text)
    }

    @Test fun recentPeriodCannotBeReplacedByHistoricalLookup() {
        val today = kotlinx.datetime.LocalDate(2026, 12, 17)
        assertEquals(false, com.xjtu.toolbox.card.coversCurrentCardPeriod(kotlinx.datetime.LocalDate(2026, 12, 16), today))
        assertTrue(com.xjtu.toolbox.card.coversCurrentCardPeriod(today, today))
    }

    @Test fun mobileThresholdsAndMissingExamDetails() {
        fun glance(balance: Float) = MobileHomeSummary.glances(true, balance, 10f, emptyMap()).first()
        assertEquals("撑不过 3 天", glance(20f).caption)
        assertEquals("约够 3 天", glance(30f).caption)
        assertEquals(HomeTone.ALERT, glance(30f).tone)
        assertEquals(HomeTone.NORMAL, glance(40f).tone)
        val examOnly = mapOf(EXAM_KEY to HomeStat("测试", "明天"))
        val item = MobileHomeSummary.glances(true, 0f, 0f, examOnly).last()
        assertEquals("明天", item.label)
        assertNull(item.caption)
        fun noHistory(balance: Double) = MobileHomeSummary.cardStat(CampusCardSnapshot(CardInfo(balance = balance), emptyList()))
        assertEquals("只剩这些了，记得充值", noHistory(19.99).detail)
        assertEquals("校园卡余额", noHistory(20.0).detail)
        assertTrue(noHistory(20.0).lines.isEmpty())
    }
}
