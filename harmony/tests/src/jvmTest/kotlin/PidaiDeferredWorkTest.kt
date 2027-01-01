package com.xjtu.toolbox.agent

import com.xjtu.toolbox.platform.DeferredTask
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PidaiDeferredWorkTest {

    @Test
    fun storeIsolatesAccountsAndRespectsMaxTasks() {
        val accA = "pidaiTestA_${System.nanoTime()}"
        val accB = "pidaiTestB_${System.nanoTime()}"
        val taskA = PidaiTask("ta1", "看教务处奖学金通知", 8, 30, days = listOf(1, 3, 5), lastRun = 0L)
        val taskB = PidaiTask("tb1", "提醒还书", 18, 0, days = emptyList(), lastRun = 0L)

        assertTrue(PidaiTaskStore.add(accA, taskA))
        assertTrue(PidaiTaskStore.add(accB, taskB))
        assertEquals(listOf("ta1"), PidaiTaskStore.all(accA).map { it.id })
        assertEquals(listOf("tb1"), PidaiTaskStore.all(accB).map { it.id })

        repeat(PidaiTaskStore.MAX_TASKS - 1) { i ->
            assertTrue(PidaiTaskStore.add(accA, taskA.copy(id = "extra$i")))
        }
        assertFalse(PidaiTaskStore.add(accA, taskA.copy(id = "overflow")))

        PidaiTaskStore.markRun(accA, "ta1", 123456L)
        assertEquals(123456L, PidaiTaskStore.all(accA).first { it.id == "ta1" }.lastRun)
        PidaiTaskStore.remove(accA, "ta1")
        assertTrue(PidaiTaskStore.all(accA).none { it.id == "ta1" })
        assertEquals(listOf("tb1"), PidaiTaskStore.all(accB).map { it.id })
    }

    @Test
    fun dueHonorsWeekdayAndLastRun() {
        val monday9 = LocalDateTime(2026, 12, 28, 9, 0) // Monday
        val tuesday9 = LocalDateTime(2026, 12, 29, 9, 0) // Tuesday
        val task = PidaiTask("t1", "周一早报", 8, 30, days = listOf(1), lastRun = 0L)
        assertEquals(listOf("t1"), PidaiTaskStore.due(monday9, listOf(task)).map { it.id })
        assertTrue(PidaiTaskStore.due(tuesday9, listOf(task)).isEmpty())
    }

    @Test
    fun scopedToolsRejectStaleAccountAndNotifyOnMutation(): Unit = runBlocking {
        val acc = "pidaiScoped_${System.nanoTime()}"
        var current = true
        var changes = 0
        val tools = ScopedPidaiTaskAgentTools(acc, isCurrent = { current }, onChanged = { changes++ })

        val added = tools.execute("task", """{"action":"add","prompt":"查讲座","time":"08:15","days":"MON,WED"}""")
        assertTrue(added.startsWith("ok: scheduled"), added)
        assertEquals(1, changes)

        val listed = tools.execute("task", """{"action":"list"}""")
        assertTrue(listed.contains("查讲座"), listed)

        current = false
        assertEquals("error: account_switched", tools.execute("task", """{"action":"list"}"""))
        assertEquals("error: account_switched", tools.execute("task", """{"action":"cancel","keyword":"讲座"}"""))
        assertEquals(1, PidaiTaskStore.all(acc).size)
        assertEquals(1, changes)

        current = true
        val cancelled = tools.execute("task", """{"action":"cancel","keyword":"讲座"}""")
        assertTrue(cancelled.startsWith("ok: cancelled"), cancelled)
        assertEquals(2, changes)
        assertTrue(PidaiTaskStore.all(acc).isEmpty())
    }

    @Test
    fun budgetUpgradeKeepsTodaysUsageWithoutReusingAmbiguousLegacyKeys() {
        val id = "upgrade" + System.nanoTime().toString().trimStart('-')
        val store = com.xjtu.toolbox.platform.keyValueStore("pidai_budget_$id")
        val day = "2026-12-25"
        store.putString("day", day)
        store.putInt("count", 5)
        assertEquals(5, PidaiTaskBudget.used(id, day))
        assertTrue(PidaiTaskBudget.take(id, day))
        assertFalse(PidaiTaskBudget.take(id, day))
        assertTrue(PidaiTaskBudget.take("$id-a", day))
        assertEquals(0, PidaiTaskBudget.used("${id}_a", day))
    }

    @Test
    fun budgetEnforcesDailyLimitAndResetsNextDay() {
        val acc = "pidaiBudget_${System.nanoTime()}"
        repeat(PidaiTaskBudget.DAILY_BUDGET) {
            assertTrue(PidaiTaskBudget.take(acc, "2026-12-25"))
        }
        assertFalse(PidaiTaskBudget.take(acc, "2026-12-25"))
        assertEquals(PidaiTaskBudget.DAILY_BUDGET, PidaiTaskBudget.used(acc, "2026-12-25"))
        assertTrue(PidaiTaskBudget.take(acc, "2026-12-26"))
        assertEquals(1, PidaiTaskBudget.used(acc, "2026-12-26"))
    }

    @Test
    fun deferredTaskUsesUnusedIdAndTwoHourFloor() {
        val twoHours = 2 * 60 * 60 * 1000L
        val task = DeferredTask(PidaiDeferredPayload.WORK_ID, "pidai_tasks", 30 * 60 * 1000L, enabled = true)
        assertEquals(20, PidaiDeferredPayload.WORK_ID)
        assertEquals(3500, PidaiDeferredPayload.NOTICE_ID)
        assertEquals(twoHours, task.intervalFor(twoHours))
    }

    @Test
    fun noticePayloadStaysBelowBridgeLimitWithMultibyteCharacters() {
        val notices = (0 until 10).map { i ->
            PidaiDeferredPayload.Notice(
                id = PidaiDeferredPayload.NOTICE_ID + i,
                title = "小岱提醒".repeat(40),
                detail = "测试\u0000内容😀".repeat(400),
                clickUri = "xjtu://agent",
            )
        }
        val encoded = PidaiDeferredPayload.encode(notices)
        assertTrue(encoded.isNotEmpty())
        assertTrue(encoded.encodeToByteArray().size <= PidaiDeferredPayload.MAX_BYTES)
        val arr = Json.parseToJsonElement(encoded).jsonObject["notices"]!!.jsonArray
        assertEquals(PidaiDeferredPayload.MAX_NOTICES, arr.size)
        assertEquals("xjtu://agent", arr.first().jsonObject["body"]!!.jsonObject["clickUri"]!!.jsonPrimitive.content)
    }
}
