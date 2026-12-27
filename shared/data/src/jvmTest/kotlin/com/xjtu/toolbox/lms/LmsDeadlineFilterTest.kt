package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LmsDeadlineFilterTest {
    private val deadline = LmsNotification(type = "homework_expiring", courseId = 1, activityId = 7)

    @Test
    fun onlyConfirmedCurrentSubmissionsCount() = runTest {
        val catalog = LmsCourseCatalog { path ->
            assertEquals("api/courses/1/homework-activities?page=1&page_size=100", path)
            Json.parseToJsonElement(
                """{"homework_activities":[
                    {"id":1,"submitted":true},
                    {"id":2,"submission_status":"pending_review"},
                    {"id":3,"status":"graded","course_id":1},
                    {"id":4,"submitted":true,"status":"returned"},
                    {"id":5,"submitted":true,"is_redo":true},
                    {"id":6,"user_submit_count":1},
                    {"id":7,"submitted":false,"user_submit_count":3},
                    {"id":8,"submitted":true,"course_id":2},
                    {"id":9,"submitted":true,"is_draft":true},
                    {"id":10,"status":"submitted"},{"id":10,"status":"returned"},
                    {"id":11,"status":"unknown"},{"id":12,"type":"exam","submitted":true}
                ]}""",
            ).jsonObject
        }
        assertEquals(setOf(1, 2, 3), catalog.completedHomework(1))
    }

    @Test
    fun deadlinesShareOneLookupPerCourseAndNeverHideFeedback() = runTest {
        val requests = mutableListOf<Int>()
        val rows = listOf(
            deadline, deadline.copy(courseId = 2), deadline.copy(type = "homework_redo"),
            deadline.copy(type = "homework_score_updated"), deadline.copy(courseId = 3, activityId = null),
            deadline.copy(courseId = 0), deadline.copy(activityType = LmsActivityType.EXAM),
        )
        val completed = completedLmsHomework(rows, listOf(1 to 8, 1 to 7)) { course ->
            requests += course
            if (course == 2) error("unavailable")
            setOf(7, 8, 9)
        }
        assertEquals(listOf(1, 2), requests)
        assertEquals(setOf(1 to 7, 1 to 8), completed)
        assertEquals(listOf(deadline), rows.filter { it.isCompletedDeadline(completed) })
    }

    @Test
    fun unrelatedMessagesNeverTriggerRequestsAndLargePagesStayBounded() = runTest {
        val feedback = deadline.copy(type = "homework_score_updated")
        var calls = 0
        val lookup: suspend (Int) -> Set<Int> = { calls++; setOf(7) }
        assertTrue(completedLmsHomework(listOf(feedback), lookup = lookup).isEmpty())
        assertEquals(0, calls)
        val rows = (1..20).map { deadline.copy(courseId = it) }
        val completed = completedLmsHomework(rows, lookup = lookup)
        assertEquals(8, calls)
        assertEquals(rows.take(8), rows.filter { it.isCompletedDeadline(completed) })
    }

    @Test
    fun timeoutKeepsOtherRemindersAndCancellationPropagates() = runTest {
        val rows = listOf(deadline, deadline.copy(courseId = 2))
        val completed = completedLmsHomework(rows) { if (it == 1) setOf(7) else awaitCancellation() }
        assertEquals(setOf(1 to 7), completed)
        assertFailsWith<CancellationException> { completedLmsHomework(rows) { throw CancellationException() } }
        assertFailsWith<AccountSwitchedException> { completedLmsHomework(rows) { throw AccountSwitchedException("学堂") } }
        var current = true
        val stale = completedLmsHomework(rows, isCurrent = { current }) {
            current = false
            setOf(7)
        }
        assertTrue(stale.isEmpty())
    }
}
