package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReportFillEnvTest {
    private val term = KnownTerm("2025-2026-2", "春季学期", "2026-03-02", "2026-07-05", 18)
    private val step = FillStep(TermDataFill.CARD, "校园卡流水")
    private val tx = Transaction(time = "2026-03-03 12:10:00", merchant = "测试餐厅", amount = -22.0)

    @Test
    fun onlyCompletedSourceReadsForTheOriginalAccountCanFillReportCache() = runBlocking {
        val previous = AccountContext.activeAccountId
        val previousEpoch = AccountContext.switchEpoch
        val account = "synthetic-report-owner"
        AccountContext.activeAccountId = account
        try {
            val completed = TestReportEnv(account, card { })
            val filled = TermDataFill(completed, term).runStep(step)
            assertEquals(FillState.DONE, filled.state, filled.note)
            assertEquals(listOf(tx), termCardTransactions(completed, account, term.code))

            val switched = TestReportEnv(account, card { AccountContext.advanceSwitchEpoch() })
            val result = TermDataFill(switched, term).runStep(step)
            assertEquals(FillState.SKIPPED, result.state)
            assertNull(termCardTransactions(switched, account, term.code))

            val unavailable = TestReportEnv(account, null)
            assertEquals(FillState.SKIPPED, TermDataFill(unavailable, term).runStep(step).state)
            assertNull(termCardTransactions(unavailable, account, term.code))
        } finally {
            AccountContext.activeAccountId = previous
            AccountContext.switchEpoch = previousEpoch
        }
    }

    private fun card(onRead: () -> Unit) = object : CampusCardSource {
        override suspend fun card() = CardInfo()

        override suspend fun transactions(from: LocalDate, to: LocalDate, page: Int, pageSize: Int): Pair<Int, List<Transaction>> {
            assertEquals(term.startDate, from)
            assertEquals(term.endDate, to)
            assertEquals(1, page)
            onRead()
            return 1 to listOf(tx)
        }

        override suspend fun snapshot(from: LocalDate, to: LocalDate, accountId: String?) = null
        override suspend fun persistCard(card: CardInfo, accountId: String?) = error("report fill updates its own cache")
        override suspend fun persist(
            card: CardInfo,
            transactions: List<Transaction>,
            from: LocalDate,
            to: LocalDate,
            accountId: String?,
        ) = error("report fill updates its own cache")
    }

    private class TestReportEnv(
        override val reportAccountId: String,
        private val card: CampusCardSource?,
    ) : ReportFillEnv {
        override val reportAccountType = AccountType.UNDERGRADUATE
        private val memory = object : ScheduleCacheStore {
            private val values = mutableMapOf<String, String>()
            override fun readJson(key: String, ttlMs: Long) = values[key]
            override fun writeJson(key: String, json: String) { values[key] = json }
            override fun readJsonStale(key: String) = values[key]
            override fun dropJson(key: String) { values.remove(key) }
            override fun ageMsOfJson(key: String): Long? = null
        }

        override fun cache(account: String?) = memory.also { assertEquals(reportAccountId, account) }
        override suspend fun customCourseCount(account: String?, termCode: String) = 0
        override fun fitness(account: String?) = null
        override fun installDate() = null
        override fun majorHistory(account: String?) = emptyList<TermMajorRecord>()
        override suspend fun cardSnapshot(account: String?) = null
        override fun rememberedReportTerms() = emptyList<KnownTerm>()
        override suspend fun reportTerms(history: Boolean) = emptyList<KnownTerm>()
        override suspend fun projectStory(refresh: Boolean) = null
        override fun termMeta(account: String?, code: String) = null
        override suspend fun attendanceForReport() = null
        override suspend fun campusCardForReport() = card
        override suspend fun fitnessForReport() = null
        override suspend fun scheduleForReport() = null
        override suspend fun gradesForReport() = null
        override suspend fun fillReportSchedule(cache: ScheduleCacheStore, code: String, isCurrent: () -> Boolean) = false
        override fun rememberReportTerm(term: KnownTerm) = Unit
        override fun saveFitness(stat: HomeStat, account: String?) = Unit
    }
}
