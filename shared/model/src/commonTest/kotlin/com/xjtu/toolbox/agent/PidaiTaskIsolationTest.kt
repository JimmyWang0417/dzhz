package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPreferences
import com.xjtu.toolbox.platform.keyValueStore
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PidaiTaskIsolationTest {
    private val previousAccount = AccountContext.activeAccountId

    // The JVM preference store persists across test processes. Only reset these fixtures.
    @BeforeTest
    fun clearBudgets() {
        for (id in listOf("iso_budget_a", "iso_budget_delayed", "iso-budget-pair", "iso_budget_pair")) {
            AccountPreferences.stores("pidai_budget", id).forEach { keyValueStore(it).clear() }
        }
    }

    @AfterTest
    fun restoreAccount() {
        AccountContext.activeAccountId = previousAccount
        clearBudgets()
    }


    @Test
    fun taskStoreIsolatesPerAccount() {
        val accA = "iso_task_a"
        val accB = "iso_task_b"
        AccountContext.activeAccountId = accA
        PidaiTaskStore.all(accA).forEach { PidaiTaskStore.remove(accA, it.id) }
        PidaiTaskStore.all(accB).forEach { PidaiTaskStore.remove(accB, it.id) }

        val taskA = PidaiTask(id = "ta1", prompt = "查A的公告", hour = 9, minute = 0)
        assertTrue(PidaiTaskStore.add(accA, taskA))
        assertEquals(listOf(taskA), PidaiTaskStore.all(accA))
        assertTrue(PidaiTaskStore.all(accB).isEmpty())

        PidaiTaskStore.remove(accB, taskA.id)
        assertEquals(1, PidaiTaskStore.all(accA).size)

        PidaiTaskStore.markRun(accA, taskA.id, 12345L)
        assertEquals(12345L, PidaiTaskStore.all(accA).single().lastRun)
        PidaiTaskStore.remove(accA, taskA.id)
    }

    @Test
    fun scopedPidaiTaskAgentToolsRejectsAfterAccountSwitchAndNotifiesOnChange() = runTest {
        val acc = "iso_scoped_a"
        PidaiTaskStore.all(acc).forEach { PidaiTaskStore.remove(acc, it.id) }
        var current = true
        var changes = 0
        val scoped = ScopedPidaiTaskAgentTools(acc, { current }) { changes++ }

        val added = scoped.execute("task", """{"action":"add","prompt":"看教务处","time":"08:30"}""")
        assertTrue(added.startsWith("ok: scheduled"), added)
        assertEquals(1, changes)

        val listed = scoped.execute("task", """{"action":"list"}""")
        assertTrue("看教务处" in listed, listed)

        current = false
        val denied = scoped.execute("task", """{"action":"cancel","keyword":"教务处"}""")
        assertEquals("error: account_switched", denied)
        assertEquals(1, changes)
        assertEquals(1, PidaiTaskStore.all(acc).size)

        current = true
        val cancelled = scoped.execute("task", """{"action":"cancel","keyword":"教务处"}""")
        assertTrue(cancelled.startsWith("ok: cancelled"), cancelled)
        assertEquals(2, changes)
        assertTrue(PidaiTaskStore.all(acc).isEmpty())
    }

    @Test
    fun taskBudgetEnforcesDailyLimitAndResetsNextDay() {
        val acc = "iso_budget_a"
        val day1 = "2026-12-25"
        val day2 = "2026-12-26"
        assertEquals(0, PidaiTaskBudget.used(acc, day1))
        repeat(PidaiTaskBudget.DAILY_BUDGET) {
            assertTrue(PidaiTaskBudget.take(acc, day1))
        }
        assertFalse(PidaiTaskBudget.take(acc, day1))
        assertEquals(PidaiTaskBudget.DAILY_BUDGET, PidaiTaskBudget.used(acc, day1))

        assertTrue(PidaiTaskBudget.take(acc, day2))
        assertEquals(1, PidaiTaskBudget.used(acc, day2))
        assertFalse(PidaiTaskBudget.take("", day2))
        assertFalse(PidaiTaskBudget.take(acc, ""))
        assertEquals(0, PidaiTaskBudget.used(acc, ""))
    }

    @Test
    fun taskBudgetPreservesCurrentDayCountOnDelayedPriorDayCall() {
        val acc = "iso_budget_delayed"
        val yesterday = "2026-12-25"
        val today = "2026-12-26"
        repeat(PidaiTaskBudget.DAILY_BUDGET) {
            assertTrue(PidaiTaskBudget.take(acc, today))
        }
        assertFalse(PidaiTaskBudget.take(acc, today))

        assertTrue(PidaiTaskBudget.take(acc, yesterday))
        assertEquals(1, PidaiTaskBudget.used(acc, yesterday))
        assertEquals(PidaiTaskBudget.DAILY_BUDGET, PidaiTaskBudget.used(acc, today))
        assertFalse(PidaiTaskBudget.take(acc, today))
    }

    @Test
    fun taskBudgetUsesLosslessAccountSuffixAndClearsWithAccountPreferences() {
        val accDash = "iso-budget-pair"
        val accUnderscore = "iso_budget_pair"
        val day = "2026-12-25"
        assertTrue(PidaiTaskBudget.take(accDash, day))
        assertEquals(1, PidaiTaskBudget.used(accDash, day))
        assertEquals(0, PidaiTaskBudget.used(accUnderscore, day))

        assertTrue(PidaiTaskBudget.take(accUnderscore, day))
        assertEquals(1, PidaiTaskBudget.used(accUnderscore, day))

        com.xjtu.toolbox.account.AccountPreferences.clearSavedData(accDash)
        assertEquals(0, PidaiTaskBudget.used(accDash, day))
        assertEquals(1, PidaiTaskBudget.used(accUnderscore, day))
    }
}
