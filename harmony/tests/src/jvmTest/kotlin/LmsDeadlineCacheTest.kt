package com.xjtu.toolbox.lms

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.*
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

class LmsDeadlineCacheTest {
    private val now = Instant.parse("2026-12-18T01:00:00Z")
    private val old = LmsDue(courseId = 2, activityId = 7, deadline = (now + 1.days).toString())
    private fun parse(raw: String) = parseLmsTodos(Json.parseToJsonElement(raw).jsonObject)

    @Test fun missingListIsNotACompletedAssignment() {
        for (invalid in listOf("{}", """{"todo_list":null}""", """{"todo_list":{}}""")) {
            assertFails { parse(invalid) }
        }
        val empty = parse("""{"todo_list":[]}""")
        assertTrue(LmsDeadlineCache.merge(empty, listOf(old), now).single().submitted)
    }

    @Test fun matchingExamDoesNotReplaceHomework() {
        val todos = parse("""{"todo_list":[null,{"type":"exam","id":7,"course_id":2,
            "title":"Quiz","end_time":"2026-12-18T12:00:00+08:00[Asia/Shanghai]"}]}""")
        val result = LmsDeadlineCache.merge(todos, listOf(old), now)
        assertTrue(result.single { !it.exam }.submitted)
        assertFalse(result.single { it.exam }.submitted)
        assertEquals("2026-12-18T04:00:00Z", result.single { it.exam }.deadline)
    }

    @Test fun reopenedHomeworkKeepsLastValidDeadline() {
        val todos = listOf(LmsTodo("homework", 7, 2, "Course", "Task", "invalid"))
        val item = LmsDeadlineCache.merge(todos, listOf(old.copy(submitted = true)), now).single()
        assertFalse(item.submitted)
        assertEquals(old.deadline, item.deadline)
        assertEquals(now.toEpochMilliseconds(), item.fetchedAt)
    }

    @Test fun weeklyHistoryKeepsOnlyNewerEntriesWithinEightDays() {
        val stale = old.copy(activityId = 9, deadline = (now - 8.days).toString())
        val past = old.copy(deadline = (now - 7.days).toString())
        val newer = past.copy(fetchedAt = 2, title = "Updated")
        assertEquals(listOf(newer), LmsDeadlineCache.mergeDue(listOf(past, stale), listOf(newer), now))
    }

    @Test fun accountCleanupCannotDeleteTheOtherHistory() {
        val a = "syntheticLmsDueA"
        val b = "syntheticLmsDueB"
        try {
            LmsDeadlineCache.save(listOf(old.copy(deadline = "", title = "A")), a)
            LmsDeadlineCache.save(listOf(old.copy(deadline = "", title = "B")), b)
            LmsDeadlineCache.clear(a)
            assertTrue(LmsDeadlineCache.load(a).isEmpty())
            assertEquals("B", LmsDeadlineCache.load(b).single().title)
        } finally {
            LmsDeadlineCache.clear(a)
            LmsDeadlineCache.clear(b)
        }
    }

    @Test fun readsAndUpdatesImportedV2KeyWhenPresent() {
        val account = "syntheticLmsDueV2"
        val kv = com.xjtu.toolbox.platform.keyValueStore("lms_due_$account")
        val v1 = old.copy(title = "legacy", deadline = (now + 1.days).toString(), fetchedAt = 1)
        val v2 = old.copy(title = "imported-v2", deadline = (now + 2.days).toString(), fetchedAt = 5, deadlineNotificationAt = 99L)
        try {
            kv.putString("lms_due_items", kotlinx.serialization.json.Json.encodeToString(listOf(v1)))
            kv.putString("lms_due_items_v2", kotlinx.serialization.json.Json.encodeToString(listOf(v2)))
            assertEquals(listOf(v2), LmsDeadlineCache.load(account))
            assertEquals(v2, LmsDeadlineCache.findIn(kv, v2.courseId, v2.activityId, v2.exam))
            val added = old.copy(activityId = 99, title = "new", deadline = (now + 3.days).toString(), fetchedAt = 6)
            LmsDeadlineCache.saveTo(kv, listOf(added), now)
            assertEquals(setOf(v2, added), LmsDeadlineCache.load(account).toSet())
            assertEquals(listOf(v1), kotlinx.serialization.json.Json.decodeFromString<List<LmsDue>>(kv.getString("lms_due_items")!!))
            assertEquals(99L, LmsDeadlineCache.findIn(kv, v2.courseId, v2.activityId, v2.exam)?.deadlineNotificationAt)
        } finally {
            kv.clear()
        }
    }
}
