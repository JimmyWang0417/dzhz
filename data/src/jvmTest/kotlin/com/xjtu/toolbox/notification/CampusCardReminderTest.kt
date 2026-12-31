package com.xjtu.toolbox.notification

import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.dailySpendRate
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

class CampusCardReminderTest {

    private open class MemoryStore : KeyValueStore {
        private val map = mutableMapOf<String, Any>()
        override fun getString(key: String): String? = map[key] as? String
        override fun putString(key: String, value: String?) {
            if (value == null) map.remove(key) else map[key] = value
        }
        override fun getBoolean(key: String, default: Boolean): Boolean = map[key] as? Boolean ?: default
        override fun putBoolean(key: String, value: Boolean) { map[key] = value }
        override fun getInt(key: String, default: Int): Int = map[key] as? Int ?: default
        override fun putInt(key: String, value: Int) { map[key] = value }
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String): Set<String>? = map[key] as? Set<String>
        override fun putStringSet(key: String, value: Set<String>) { map[key] = value.toSet() }
        override fun remove(key: String) { map.remove(key) }
        override fun clear() { map.clear() }
        override fun contains(key: String): Boolean = key in map
        override fun keys(): Set<String> = map.keys.toSet()
    }

    private class FakeHost(
        override val account: String? = "2201000001",
        var allowDeliver: Boolean = true,
    ) : ReminderHost {
        val delivered = mutableListOf<ReminderMessage>()
        var deliveryAttempts = 0
            private set
        override val supportsYearReport: Boolean = false
        override suspend fun site(type: LoginType): SiteSession? = null
        override suspend fun manager(): SessionManager? = null
        override val cache: ScheduleCacheStore
            get() = error("unused in campus card test")

        override fun deliver(message: ReminderMessage): Boolean {
            deliveryAttempts++
            if (!allowDeliver) return false
            delivered.add(message)
            return true
        }
    }

    @Test
    fun deniedNotificationsDoNotRepeatAnInboxMessageAcrossDays() {
        val store = MemoryStore()
        val state = ReminderState(store)
        val host = FakeHost(account = "campus-card-denied-test", allowDeliver = false)
        val now = Clock.System.now()
        val first = ReminderChecks(host, state, clock = { now })
        val nextDay = ReminderChecks(host, ReminderState(store), clock = { now + 1.days })
        fun messages() = InboxStore.load(host.account).messages.filter { it.category == InboxCategories.CAMPUS_CARD }
        state.setEnabled(ReminderKind.CAMPUS_CARD, true)

        first.checkCampusCardBalance(balance = 25.0)
        val initial = messages().single()
        nextDay.checkCampusCardBalance(balance = 20.0)
        nextDay.checkCampusCardBalance(balance = Double.NaN)
        nextDay.checkCampusCardBalance(balance = 15.0)
        assertEquals(listOf(initial), messages())
        assertEquals(1, host.deliveryAttempts)

        nextDay.checkCampusCardBalance(balance = 100.0)
        nextDay.checkCampusCardBalance(balance = 25.0)
        assertEquals(2, messages().size)
        assertEquals(2, host.deliveryAttempts)

        // 同一天充值后再跌破也属于新一轮。
        nextDay.checkCampusCardBalance(balance = 100.0)
        nextDay.checkCampusCardBalance(balance = 25.0)
        assertEquals(3, messages().map { it.id }.distinct().size)
        assertEquals(3, host.deliveryAttempts)
        assertTrue(host.delivered.isEmpty())
    }

    private fun recentSpends(days: Int = 8, dailyAmount: Double = 20.0): List<Transaction> {
        val today = todayOnCampus()
        return (0 until days).map { offset ->
            val d = today.minus(offset, DateTimeUnit.DAY)
            Transaction(
                time = "$d 12:15:00",
                merchant = "康桥苑一楼",
                amount = -dailyAmount,
                balance = 100.0,
                type = "消费",
                description = "消费",
            )
        }
    }

    @Test
    fun lowBalanceMatchesHomeHeroContract() {
        assertTrue(ReminderRules.campusCardLow(balance = 60.0, runwayDays = 3))
        assertFalse(ReminderRules.campusCardLow(balance = 80.0, runwayDays = 4))
        // 样本不足时兜底 30 元
        assertTrue(ReminderRules.campusCardLow(balance = 30.0, runwayDays = null))
        assertFalse(ReminderRules.campusCardLow(balance = 30.5, runwayDays = null))
        assertFalse(ReminderRules.campusCardLow(balance = Double.NaN, runwayDays = null))
    }

    @Test
    fun decisionNotifiesOnceResetsAfterTopUpAndNotifiesAgain() {
        assertEquals(
            ReminderRules.CampusCardDecision.NOTIFY,
            ReminderRules.campusCardDecision(balance = 50.0, runwayDays = 2, alreadyNotified = false),
        )
        assertEquals(
            ReminderRules.CampusCardDecision.NONE,
            ReminderRules.campusCardDecision(balance = 40.0, runwayDays = 2, alreadyNotified = true),
        )
        assertEquals(
            ReminderRules.CampusCardDecision.RESET,
            ReminderRules.campusCardDecision(balance = 120.0, runwayDays = 6, alreadyNotified = true),
        )
    }

    @Test fun sharedCheckReadsExistingKeysAndDistinguishesMissingFromEmptyHistory() {
        val store = MemoryStore()
        val a = "card-shared-fixture-a"
        val b = "card-shared-fixture-b"
        val kind = ReminderKind.CAMPUS_CARD
        fun check(owner: String, amount: Double, rows: List<Transaction>?) =
            CampusCardReminder(ReminderState(store)).check(amount, 0.0, rows, owner)
        fun clear() = listOf(a, b).forEach { InboxStore.clearAccount(it) }
        clear()
        try {
            store.putBoolean("enabled_campus_card", true)
            store.putString("seen_campus_card", "low:$a")
            val spending = recentSpends()
            assertNull(check(a, 50.0, null))
            assertNull(check(a, -1.0, spending))
            assertNull(check(a, 50.0, spending))
            assertTrue(InboxStore.load(a).messages.isEmpty())
            val reminder = assertNotNull(check(b, 30.0, emptyList()))
            assertEquals(AppRoute.CampusCard, reminder.route)
            val row = InboxStore.load(b).messages.single()
            assertEquals(row.title, reminder.title)
            assertEquals(row.body, reminder.text)
            assertTrue(reminder.text.contains("¥30.00"))
            assertNull(check(a, 50.0, emptyList()))
            assertEquals("low:$b", store.getString("seen_campus_card"))
            assertNotNull(check(a, 50.0, spending))
            // 同一份旧键也能阻止原 Android 入口重复投递。
            val host = FakeHost(a)
            ReminderChecks(host, ReminderState(store)).checkCampusCardBalance(10.0)
            assertEquals(0, host.deliveryAttempts)
            ReminderState(store).setEnabled(kind, false)
            assertNull(store.getString("seen_campus_card"))
            assertNull(check(a, 10.0, emptyList()))
            ReminderState(store).setEnabled(kind, true)
            assertNotNull(check(a, 10.0, emptyList()))
            assertEquals(2, InboxStore.load(a).messages.size)
        } finally { clear() }
    }

    @Test fun onlyRealTransitionsAdvanceGenerationIncludingCommunityAndDefaultOnGrade() {
        val store = MemoryStore()
        val state = ReminderState(store)
        for (kind in listOf(ReminderKind.CAMPUS_CARD, ReminderKind.GRADE, ReminderKind.COMMUNITY_MENTION)) {
            assertEquals(0, state.generation(kind))
            state.setEnabled(kind, kind.defaultEnabled)
            assertEquals(0, state.generation(kind))
            state.setEnabled(kind, !kind.defaultEnabled)
            state.setEnabled(kind, !kind.defaultEnabled)
            assertEquals(1, ReminderState(store).generation(kind))
            state.setEnabled(kind, kind.defaultEnabled)
            assertEquals(2, state.generation(kind))
        }
        assertEquals(0, state.generation(ReminderKind.COMMUNITY_REPLY))
        val kind = ReminderKind.CAMPUS_CARD
        state.setEnabled(kind, true)
        val old = state.generation(kind)
        state.setEnabled(kind, false)
        state.setEnabled(kind, true)
        val id = "low:test"
        assertNull(state.recordCampusCardCheck(id, 10.0, null, old) { error("stale check") })
        state.markSeen(kind, listOf(id))
        assertNull(CampusCardReminder(state).check(100.0, 0.0, emptyList(), "test", old))
        assertTrue(state.hasSeen(kind, id))
        assertNull(CampusCardReminder(state).check(100.0, 0.0, emptyList(), "test", state.generation(kind)))
        assertFalse(state.hasSeen(kind, id))
    }

    @Test fun persistedSwitchIsRecheckedWithCursorAndPostingFailureDoesNotAdvanceIt() {
        val store = object : MemoryStore(), ProcessSnapshotStore {
            var active = false
            var persistedEnabled = false
            override fun <T> withFreshSnapshot(block: () -> T): T {
                check(!active)
                active = true
                try {
                    putBoolean("enabled_campus_card", persistedEnabled)
                    return block()
                } finally { active = false }
            }
        }
        val state = ReminderState(store)
        val kind = ReminderKind.CAMPUS_CARD
        val id = "low:fixture"
        store.persistedEnabled = true
        assertTrue(state.isEnabled(kind))
        store.persistedEnabled = false
        assertNull(state.recordCampusCardCheck(id, 10.0, null) { error("setting disabled") })
        store.persistedEnabled = true
        assertFailsWith<IllegalStateException> {
            state.recordCampusCardCheck(id, 10.0, null) { error("storage unavailable") }
        }
        assertFalse(state.hasSeen(kind, id))
        val message = ReminderMessage(ReminderMessage.CAMPUS_CARD, "测试", "余额", AppRoute.CampusCard)
        assertEquals(message, state.recordCampusCardCheck(id, 10.0, null) {
            assertTrue(store.active)
            message
        })
        assertNull(ReminderState(store).recordCampusCardCheck(id, 10.0, null) { error("duplicate") })
    }

    @Test
    fun checkCampusCardBalanceFullLifecycle() {
        val state = ReminderState(MemoryStore())
        val host = FakeHost()
        val checks = ReminderChecks(host, state)
        val txs = recentSpends(days = 8, dailyAmount = 20.0)
        assertEquals(20.0, dailySpendRate(txs)!!, 1e-9)

        // 默认关闭时不提醒
        checks.checkCampusCardBalance(balance = 50.0, recentTransactions = txs)
        assertTrue(host.delivered.isEmpty())

        // 打开开关，余额 50 → 约够 2 天（<= 3）→ 提醒一次
        state.setEnabled(ReminderKind.CAMPUS_CARD, true)
        checks.checkCampusCardBalance(balance = 50.0, recentTransactions = txs)
        assertEquals(1, host.delivered.size)
        assertEquals(ReminderMessage.CAMPUS_CARD, host.delivered[0].tag)
        assertEquals(AppRoute.CampusCard, host.delivered[0].route)
        assertTrue(host.delivered[0].text.contains("¥50.00"))
        assertTrue(host.delivered[0].text.contains("撑不过 3 天"))

        // 余额继续下降但已提醒过 → 不重复打扰
        checks.checkCampusCardBalance(balance = 30.0, recentTransactions = txs)
        assertEquals(1, host.delivered.size)

        // 充值到 120 元（够 6 天）→ 重置状态，不发通知
        checks.checkCampusCardBalance(balance = 120.0, recentTransactions = txs)
        assertEquals(1, host.delivered.size)

        // 再次跌破安全线（60 元，够 3 天）→ 重新提醒
        checks.checkCampusCardBalance(balance = 60.0, pendingAmount = 5.5, recentTransactions = txs)
        assertEquals(2, host.delivered.size)
        assertTrue(host.delivered[1].text.contains("约够 3 天"))
        assertTrue(host.delivered[1].text.contains("待结算 ¥5.50"))
    }
}
