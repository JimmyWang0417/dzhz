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
}
