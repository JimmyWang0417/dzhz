package com.xjtu.toolbox.notification

import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.serialization.json.*
import kotlinx.coroutines.test.runTest
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SelfTodoReminderPlanTest {
    private val account = "synthetic-plan-a"
    private val other = "synthetic-plan-b"
    private val cursors = keyValueStore("self_todo_plan_test")
    private val now = Instant.parse("2026-09-01T09:00:00+08:00").toEpochMilliseconds()

    @AfterTest fun cleanup() {
        InboxStore.clearAccount(account)
        InboxStore.clearAccount(other)
        cursors.clear()
    }

    private fun todo(id: String, due: String): SelfTodo {
        val (date, allDay) = requireNotNull(SelfTodoRules.parseDue(due))
        return SelfTodo(id = id, title = "提交报告", content = "仅在详情展示", dueDate = date, isAllDay = allDay)
    }

    @Test fun accountImportanceAndDeadlineMatchTheApkMessageAndSchedule() {
        val item = todo("task", "2026-09-05 10:30").copy(priority = InboxRules.IMPORTANCE_LOW)
        val inboxId = SelfTodoRules.inboxId(item.id)
        InboxStore.setImportance(inboxId, InboxRules.IMPORTANCE_HIGH, account)
        val entry = SelfTodoReminderPlan.entries(account, listOf(item), now).single()
        assertEquals("task", entry.todoId)
        assertEquals("待办：紧急 · 提交报告", entry.title)
        assertEquals("截止 2026-09-05 10:30", entry.text)
        assertEquals("待办：提交报告", SelfTodoReminderPlan.entries(other, listOf(item), now).single().title)
        assertEquals(SelfTodoRules.dueMillis(item), entry.dueMs)
        assertEquals(entry.dueMs - 48 * 60 * 60 * 1000L, entry.deadlineMs)
        val apk = SelfTodoReminderRules.message(item, account)
        assertEquals(entry.title, apk.title)
        assertEquals(entry.text, apk.text)
        assertEquals(AppRoute.Inbox, apk.route)
        assertEquals("self_todo:task", apk.key)
        cursors.clear()
        val state = ReminderState(cursors)
        assertEquals(entry.deadlineMs, SelfTodoReminderRules.pendingAt(state, item, now))
        state.markSeen(ReminderKind.SELF_TODO, listOf(item.id))
        assertNull(SelfTodoReminderRules.pendingAt(state, item, now))
        assertEquals(listOf(entry), SelfTodoReminderPlan.entries(account, listOf(item), now))
    }

    @Test fun quietHoursAndLateCreationUseTheSameCampusTimeRules() {
        val night = todo("night", "2026-09-05 03:00")
        val soon = todo("soon", "2026-09-01 09:01")
        val day = todo("day", "2026-09-06")
        val entries = SelfTodoReminderPlan.entries(account, listOf(night, soon, day), now)
        assertEquals(listOf("night", "soon", "day"), entries.map { it.todoId })
        assertEquals("2026-09-03 07:00", SelfTodoRules.instantText(entries[0].deadlineMs))
        assertEquals(now, entries[1].deadlineMs)
        assertEquals("截止 2026-09-06", entries[2].text)
        val beforeDawn = Instant.parse("2026-09-05T01:00:00+08:00").toEpochMilliseconds()
        assertTrue(SelfTodoReminderPlan.entries(account, listOf(night), beforeDawn).isEmpty())
    }

    @Test fun noReminderWithoutAnOpenFutureDeadline() {
        val item = todo("task", "2026-09-01 09:00")
        val excluded = listOf(
            item,
            todo("past", "2026-08-31 23:59"),
            todo("done", "2026-09-08").copy(status = SelfTodoRules.STATUS_DONE),
            item.copy(id = "none", dueDate = null),
            item.copy(id = "invalid", dueDate = "invalid"),
        )
        assertTrue(SelfTodoReminderPlan.entries(null, excluded, now).isEmpty())
    }

    private fun batch(vararg todos: SelfTodo, owner: String = account, at: Long = now) =
        SelfTodoReminderBatch.create(owner, todos.toList(), at, cursors) { value ->
            // Force equal numeric slots, retaining different reminder identities.
            value.hashCode().toUInt().toString(16).padStart(64, '0')
        }

    private fun SelfTodoReminderBatch.items() =
        Json.parseToJsonElement(payload("xjtu://inbox")).jsonArray.map { it.jsonObject }

    @Test fun lateDeliveryIsBoundToAccountAndDueTime() {
        val todo = todo("private-task", "2026-09-01 12:00")
        val original = batch(todo)
        val wire = original.items().single()
        val id = wire.getValue("id").jsonPrimitive.int
        assertEquals("xjtu://inbox", wire.getValue("clickUri").jsonPrimitive.content)
        assertEquals(false, wire.getValue("delivered").jsonPrimitive.boolean)
        assertTrue(listOf(todo.id, account, todo.content).none { it in wire.toString() })
        original.acknowledge(cursors, listOf(id, id + 1), now)
        val edited = todo.copy(title = "新名字")
        assertEquals(true, batch(edited, at = now + 5000).items().single().getValue("delivered").jsonPrimitive.boolean)
        assertEquals(false, batch(todo, owner = other).items().single().getValue("delivered").jsonPrimitive.boolean)
        val moved = todo(todo.id, "2026-09-01 13:00")
        assertEquals(false, batch(moved).items().single().getValue("delivered").jsonPrimitive.boolean)
        val completed = batch(todo.copy(status = SelfTodoRules.STATUS_DONE))
        assertTrue(completed.items().isEmpty())
        completed.acknowledge(cursors, emptyList(), now)
        assertEquals(true, batch(todo).items().single().getValue("delivered").jsonPrimitive.boolean)
        batch().acknowledge(cursors, emptyList(), now)
        assertEquals(false, batch(todo).items().single().getValue("delivered").jsonPrimitive.boolean)
    }

    @Test fun futureRegistrationDoesNotCountAsDeliveryAndCollisionsAreStable() {
        val a = todo("a", "2026-09-05 10:00")
        val b = a.copy(id = "b")
        val plan = batch(a, b)
        val ids = plan.items().map { it.getValue("id").jsonPrimitive.int }
        assertEquals(2, ids.distinct().size)
        assertTrue(ids.all { it in 0x700000..0x7fffff })
        assertEquals(SelfTodoRules.reminderAt(a, now), plan.nextWake(now))
        plan.acknowledge(cursors, ids, now)
        assertEquals(plan.items(), batch(b, a).items())
    }

    @Test fun refusedRegistrationKeepsForegroundWakeWithoutRetryingTheQuota() = runTest {
        val task = todo("later", "2026-09-08 13:30")
        val plan = batch(task)
        var calls = 0
        val warning = plan.submit("xjtu://inbox", { true }, {
            calls++
            """{"delivered":[],"retry":false,"limited":true}"""
        }) { plan.acknowledge(cursors, it, now) }
        assertEquals(1, calls)
        assertTrue(warning?.contains("前台") == true)
        assertEquals(SelfTodoRules.reminderAt(task, now), batch(task).nextWake(now))
    }

    @Test fun partialReceiptSurvivesRetryAndEarlierDeadlinesAreOfferedFirst() = runTest {
        val first = todo("first", "2026-09-01 12:00")
        val later = todo("later", "2026-09-08 13:30")
        val plan = batch(later, first)
        var calls = 0
        val firstId = plan.items().first().getValue("id").jsonPrimitive.int
        plan.submit("xjtu://inbox", { true }, { payload ->
            val rows = Json.parseToJsonElement(payload).jsonArray
            assertTrue("09-01" in rows.first().jsonObject.getValue("text").jsonPrimitive.content)
            assertEquals(calls > 0, rows.first().jsonObject.getValue("delivered").jsonPrimitive.boolean)
            calls++
            if (calls == 1) """{"delivered":[$firstId],"retry":true}""" else """{"delivered":[],"retry":false}"""
        }) { plan.acknowledge(cursors, it, now) }
        assertEquals(2, calls)
        assertTrue(batch(first).items().single().getValue("delivered").jsonPrimitive.boolean)
    }

    @Test fun failedLastCancellationIsVisibleWithoutMultiplyingHostRetries() = runTest {
        var calls = 0
        val warning = batch().submit("xjtu://inbox", { true }, { payload ->
            assertEquals("[]", payload)
            calls++
            """{"delivered":[],"retry":true}"""
        }) {}
        assertEquals(1, calls)
        assertTrue(warning?.contains("撤销") == true)
        assertNull(batch().submit("xjtu://inbox", { true }, {
            """{"delivered":[],"retry":false}"""
        }) {})
    }

    @Test fun staleOwnerNeverCommitsOrRetriesAndFailuresAreBounded() = runTest {
        val plan = batch(todo("a", "2026-09-01 12:00"))
        var current = true
        var calls = 0
        plan.submit("xjtu://inbox", { current }, {
            calls++
            current = false
            """{"delivered":[],"retry":true}"""
        }) { error("late receipt") }
        assertEquals(1, calls)
        calls = 0
        plan.submit("xjtu://inbox", { true }, { calls++; error("unavailable") }) { error("no receipt") }
        assertEquals(3, calls)
    }
}
