package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class LmsActivityReaderTest {
    private fun reader(
        user: suspend () -> Int? = { 8 },
        get: suspend (String) -> String,
    ) = LmsActivityReader({ get(it).safeParseJsonObject() }, user, { _, _ -> fail("unexpected replay") })

    @Test
    fun groupHomeworkDoesNotRequestPersonalSubmissions() = runTest {
        val source = reader(user = { fail("unexpected profile") }) { path ->
            when (path) {
                "api/activities/7" -> """{"id":7,"type":"homework","submit_by_group":true,"group_id":9,
                    "user_submit_count":0,"average_score":4.5,"data":{"submit_times":3}}"""
                "api/activities/7/groups/9/submission_list" -> """{"list":[]}"""
                else -> fail(path)
            }
        }
        val detail = source.detail(7, LmsActivity(id = 7, deadline = "2026-10-02"))
        assertEquals(4.5, detail.averageScore)
        assertEquals(3, detail.submitTimes)
        assertEquals("2026-10-02", detail.deadline)
        assertTrue(assertNotNull(detail.submissionList).list.isEmpty())
        assertEquals(0, source.submitCount(7))
    }

    @Test
    fun missingOrDamagedSubmissionsAreUnknown() = runTest {
        for (response in listOf("{}", """{"list":[null]}""", "not json")) {
            val source = reader { path ->
                when (path) {
                    "api/activities/7" -> """{"id":7,"type":"homework","title":"作业"}"""
                    "api/activities/7/students/8/submission_list" -> response
                    else -> fail(path)
                }
            }
            val detail = source.detail(7, null)
            assertEquals("作业", detail.title)
            assertNull(detail.submissionList)
            assertFailsWith<IllegalStateException> { source.submitCount(7) }
        }
    }

    @Test
    fun cancellationAndAccountChangeInvalidateTheWholeDetail() = runTest {
        for (failure in listOf(CancellationException(), AccountSwitchedException(""))) {
            val source = reader { path ->
                if (path == "api/activities/7") """{"id":7,"type":"homework"}""" else throw failure
            }
            assertSame(failure, assertFails { source.detail(7, null) })
        }
    }

    @Test
    fun examsAvoidActivityRequestsAndWrongActivityIsRejected() = runTest {
        val exam = LmsActivity(id = 7, type = LmsActivityType.EXAM)
        val detail = reader { fail(it) }.detail(7, exam)
        assertEquals(7, detail.id)
        assertContains(assertNotNull(detail.description), "网页端")
        val source = reader { """{"id":8,"user_submit_count":1}""" }
        assertFailsWith<IllegalStateException> { source.detail(7, null) }
        assertFailsWith<IllegalStateException> { source.submitCount(7) }
    }
}
