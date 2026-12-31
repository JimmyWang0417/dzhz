package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.card.*
import com.xjtu.toolbox.demo.DemoScheduleHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.buildJsonObject
import kotlin.test.*

class CardAgentQueryTest {
    private class Source : CampusCardSource by DemoScheduleHost().student.campusCard {
        var rows = listOf(
            Transaction("2026-10-04 10:00:00", "餐厅", -5.25, 5.0, "secretType", "secretDescription"),
            Transaction("2026-10-04 08:00:00", "充值", 10.0, 10.25),
        )
        var cardFailure: Exception? = null
        var flowFailure: Exception? = null
        var onRead: () -> Unit = {}
        val pages = mutableListOf<Pair<LocalDate, LocalDate>>()
        var writes = 0
        override suspend fun card(): CardInfo {
            cardFailure?.let { throw it }
            onRead()
            return CardInfo("card123", "studentName", "student123", 5.0, 1.25, true, true, "expire", "学生卡", "department")
        }
        override suspend fun transactions(from: LocalDate, to: LocalDate, page: Int, pageSize: Int): Pair<Int, List<Transaction>> {
            pages += from to to
            flowFailure?.let { throw it }
            return rows.size to rows.drop((page - 1) * pageSize).take(pageSize)
        }
        override suspend fun persistCard(card: CardInfo, accountId: String?) { writes++ }
        override suspend fun persist(card: CardInfo, transactions: List<Transaction>, from: LocalDate, to: LocalDate, accountId: String?) { writes++ }
    }
    private val cache = DemoScheduleHost().cache(null)
    private val source = Source()
    private val today = LocalDate(2026, 10, 4)
    private suspend fun read(days: Int? = 3, detail: Boolean = false) =
        CardAgentQuery.query(source, cache, days, detail, today = today)

    @Test fun balanceOnlyNeverLoadsFlowOrPersistsHomepage() = runTest {
        val result = CardAgentQuery.query(source, cache, buildJsonObject {}) { true }
        assertEquals("校园卡余额：¥5.00，待入账¥1.25（已挂失）（已冻结）", result.text)
        assertTrue(source.pages.isEmpty())
        assertEquals(0, source.writes)
        assertFalse(assertIs<CardWidget>(result.widget).transactionsLoaded)
    }

    @Test fun dateRangeTotalsAndPrivateFields() = runTest {
        source.rows += listOf("studentName", "student123", "card123", "付款码", "https://private/?token=private", "private.com/p?sn=12").map {
            Transaction("invalid?token=private", it, 0.0, 5.0)
        }
        val result = read()
        assertEquals(LocalDate(2026, 10, 1) to today, source.pages.single())
        assertEquals(0, source.writes)
        assertContains(result.text, "支出¥5.25，充值/收入¥10.00")
        assertContains(result.text, "餐厅｜-5.25")
        assertContains(result.text, "充值｜+10.00")
        val payload = result.text + result.widget.toString() + cache.readJsonStale("agent_card")
        for (value in listOf("studentName", "student123", "card123", "付款码", "private", "secretType", "secretDescription")) {
            assertFalse(value in payload, value)
        }
    }

    @Test fun ordinarySymbolsInMerchantNamesAreKept() = runTest {
        source.rows = listOf(Transaction("2026-10-04", "3#楼超市", -2.0, 5.0), Transaction("2026-10-04", "茶&咖啡", -3.0, 5.0))
        val text = read().text
        assertContains(text, "3#楼超市")
        assertContains(text, "茶&咖啡")
    }

    @Test fun pagedAggregateAndExplicitDetail() = runTest {
        source.rows = List(61) { Transaction("2026-10-04", "餐厅$it", -1.0, 5.0) }
        val short = read(999)
        assertEquals(2, source.pages.size)
        assertEquals(LocalDate(2026, 4, 7) to today, source.pages.first())
        assertContains(short.text, "按月支出")
        assertContains(short.text, "shown: 60/61")
        assertFalse("餐厅60｜" in short.text)
        assertContains(read(180, true).text, "餐厅60｜")
    }

    @Test fun failureNeverReplaysDifferentRangeOrDetail() = runTest {
        read(7, true)
        source.cardFailure = IllegalStateException("private-url")
        assertContains(read(7, true).text, "as_of:")
        for (result in listOf(read(null), read(7), read(3, true))) {
            assertFalse("餐厅" in result.text)
            assertFalse("private-url" in result.text)
            assertNull(result.widget)
        }
    }

    @Test fun emptyAndFailedAreDistinct() = runTest {
        source.rows = emptyList()
        assertContains(read().text, "无消费记录")
        source.flowFailure = IllegalStateException("private-url")
        val result = read()
        assertContains(result.text, "transactions_3d")
        assertFalse("network" in result.text, "不是网络问题，不能说成网络问题")
        assertFalse("private-url" in result.text)
        assertFalse(assertIs<CardWidget>(result.widget).transactionsLoaded)
    }

    @Test fun missingFlowDoesNotReplaceTheLastCompleteAnswer() = runTest {
        read()
        source.flowFailure = IllegalStateException()
        read()
        source.cardFailure = IllegalStateException()
        assertContains(read().text, "餐厅")
    }

    @Test fun cancellationAndAccountChangeDoNotCache() = runTest {
        source.flowFailure = CancellationException()
        assertFailsWith<CancellationException> { read() }
        var current = true
        source.onRead = { current = false }
        assertFailsWith<StaleSessionOperation> {
            CardAgentQuery.query(source, cache, null, false, { current })
        }
        assertNull(cache.readJsonStale("agent_card"))
    }
}
