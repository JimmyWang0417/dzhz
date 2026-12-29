package com.xjtu.toolbox.card

import androidx.lifecycle.SavedStateHandle
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.LocalDate

/** 校园卡：页面上的范围只随流水一起换；余额、流水各自失败各自交代。 */
class CampusCardViewModelTest {

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `换范围失败：数据和范围都留在原来那段，菜单退回，常驻失败提示`() {
        val source = FakeCardSource()
        val vm = CampusCardViewModel(source, SavedStateHandle(), now = { 1_000L })
        vm.awaitIdle()
        assertEquals(TimeRange.ONE_MONTH, vm.shown?.kind)
        val before = vm.transactions
        assertEquals(1, before.size)

        source.failTransactions = true
        vm.selectRange(TimeRange.ONE_YEAR)
        vm.awaitIdle()

        assertEquals(TimeRange.ONE_MONTH, vm.shown?.kind, "流水没换，范围也不能换")
        assertEquals(TimeRange.ONE_MONTH, vm.timeRange, "菜单退回页面上那段")
        assertEquals(before, vm.transactions)
        assertEquals(1_000L, vm.shown?.updatedAt, "更新时间还是旧的那次")
        assertNotNull(vm.transactionsError)
        assertNull(vm.errorMessage)
        val message = runBlocking { withTimeout(5_000) { vm.events.first { it is CampusCardEvent.Message } } }
        assertTrue("失败" in (message as CampusCardEvent.Message).text)
    }

    @Test
    fun `余额成功、流水失败：余额照常显示，流水单独失败，不给整页错误`() {
        val source = FakeCardSource().apply { failTransactions = true }
        val vm = CampusCardViewModel(source, SavedStateHandle())
        vm.awaitIdle()

        assertEquals(88.5, vm.cardInfo?.balance)
        assertNull(vm.shown)
        assertNotNull(vm.transactionsError)
        assertNull(vm.errorMessage)
        assertEquals(1, source.persistedCards, "余额照样落盘")

        source.failTransactions = false
        vm.load(silent = true)
        vm.awaitIdle()
        assertNotNull(vm.shown)
        assertNull(vm.transactionsError)
    }

    @Test
    fun `两样都失败且没有缓存：整页错误`() {
        val source = FakeCardSource().apply { failTransactions = true; failCard = true }
        val vm = CampusCardViewModel(source, SavedStateHandle())
        vm.awaitIdle()

        assertNotNull(vm.errorMessage)
        assertNull(vm.cardInfo)
    }

    @Test
    fun lateRangeWriteCannotNotifyHomeOrWidgetsAfterSwitchingBack() = runBlocking {
        val originalEpoch = AccountContext.switchEpoch
        val originalId = AccountContext.activeAccountId
        val writing = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        try {
            AccountContext.activeAccountId = "synthetic-a"
            val source = FakeCardSource()
            var widgets = 0
            val vm = CampusCardViewModel(source, SavedStateHandle(), onBalanceChanged = { widgets++ })
            vm.awaitIdle()
            assertEquals(1, widgets)
            // 首轮 CacheUpdated 仍在队列中，第二轮区间写入正在挂起。
            source.onPersist = {
                writing.complete(Unit)
                resume.await()
            }
            vm.selectRange(TimeRange.THREE_MONTHS)
            withTimeout(5_000) { writing.await() }
            AccountContext.activeAccountId = "synthetic-b"
            AccountContext.advanceSwitchEpoch()
            AccountContext.activeAccountId = "synthetic-a"
            AccountContext.advanceSwitchEpoch()
            resume.complete(Unit)
            vm.awaitIdle()
            assertEquals(1, widgets)
            val delivered = mutableListOf<CampusCardEvent>()
            val collector = launch(start = CoroutineStart.UNDISPATCHED) { vm.events.collect { delivered += it } }
            collector.cancel()
            assertTrue(delivered.isEmpty())
        } finally {
            resume.complete(Unit)
            AccountContext.activeAccountId = originalId
            AccountContext.switchEpoch = originalEpoch
        }
    }

    @Test
    fun `卡面失败而流水成功时不把旧余额当作刚更新的余额写回`() {
        val source = FakeCardSource()
        var changes = 0
        val vm = CampusCardViewModel(source, SavedStateHandle(), onBalanceChanged = { changes++ })
        vm.awaitIdle()
        source.failCard = true
        source.amount = -9.5
        vm.load()
        vm.awaitIdle()

        assertEquals(88.5, vm.cardInfo?.balance)
        assertEquals(1, source.persistedCards)
        assertEquals(1, source.persistedSnapshots)
        assertEquals(-9.5, source.transactionsOnly?.single()?.amount)
        assertEquals(vm.range, source.transactionsRange)
        assertEquals(1, changes)
    }

    @Test
    fun `流水失败仍通知余额变化并保留选中的历史范围`() {
        val source = FakeCardSource()
        var changes = 0
        val vm = CampusCardViewModel(source, SavedStateHandle(), onBalanceChanged = { changes++ })
        vm.awaitIdle()
        vm.selectRange(TimeRange.THREE_MONTHS)
        vm.awaitIdle()
        source.failTransactions = true
        source.balance = 34.5
        vm.load()
        vm.awaitIdle()

        assertEquals(34.5, vm.cardInfo?.balance)
        assertEquals(TimeRange.THREE_MONTHS, vm.shown?.kind)
        assertEquals(3, changes)
    }

    @Test
    fun `请求期间切换后即使账号相同也不能发布原会话的余额`() {
        val initial = AccountContext.switchEpoch
        val pending = CompletableDeferred<Unit>()
        try {
            val source = FakeCardSource().apply { waitForCard = pending }
            val vm = CampusCardViewModel(source, SavedStateHandle())
            AccountContext.advanceSwitchEpoch()
            pending.complete(Unit)
            vm.awaitIdle()
            assertNull(vm.cardInfo)
            assertEquals(0, source.persistedCards)
            assertEquals(0, source.persistedSnapshots)
            assertNull(source.transactionsOnly)
        } finally {
            AccountContext.switchEpoch = initial
        }
    }

    @Test
    fun pageKeysSeparateAccountsAndNewSessions() {
        val first = CardPageOwner("A", 1L)
        assertEquals(first.key, CardPageOwner("A", 1L).key)
        assertNotEquals(first.key, CardPageOwner("B", 1L).key)
        assertNotEquals(first.key, CardPageOwner("A", 3L).key)
    }

    private fun CampusCardViewModel.awaitIdle() = runBlocking {
        withTimeout(5_000) {
            // 统计在 Dispatchers.Default 上算，等它落回来
            while (isLoading || isReloadingRange) kotlinx.coroutines.delay(10)
        }
    }

    private class FakeCardSource : CampusCardSource {
        @Volatile var failTransactions = false
        @Volatile var failCard = false
        @Volatile var persistedCards = 0
        var onPersist: suspend () -> Unit = {}
        @Volatile var persistedSnapshots = 0
        @Volatile var transactionsOnly: List<Transaction>? = null
        @Volatile var transactionsRange: Pair<LocalDate, LocalDate>? = null
        @Volatile var amount = -12.0
        @Volatile var balance = 88.5
        var waitForCard: CompletableDeferred<Unit>? = null

        override suspend fun card(): CardInfo {
            waitForCard?.await()
            if (failCard) throw java.io.IOException("卡服务超时（假）")
            return CardInfo(name = "示例同学（假）", balance = balance)
        }

        override suspend fun transactions(from: LocalDate, to: LocalDate, page: Int, pageSize: Int): Pair<Int, List<Transaction>> {
            if (failTransactions) throw java.io.IOException("流水服务超时（假）")
            val day = todayOnCampus()
            return 1 to listOf(Transaction(time = "$day 12:00:00", merchant = "一食堂（假）", amount = amount, type = "消费"))
        }

        override suspend fun snapshot(from: LocalDate, to: LocalDate, accountId: String?): CampusCardSnapshot? = null

        override suspend fun persistCard(card: CardInfo, accountId: String?) {
            persistedCards++
        }

        override suspend fun persist(card: CardInfo, transactions: List<Transaction>, from: LocalDate, to: LocalDate, accountId: String?) {
            onPersist()
            persistedSnapshots++
        }

        override suspend fun persistTransactions(
            transactions: List<Transaction>,
            from: LocalDate,
            to: LocalDate,
            accountId: String?,
        ) {
            transactionsOnly = transactions
            transactionsRange = Pair(from, to)
        }
    }
}
