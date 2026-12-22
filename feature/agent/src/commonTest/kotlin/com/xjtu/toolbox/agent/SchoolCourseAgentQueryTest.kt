package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.schedule.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import kotlin.test.*

class SchoolCourseAgentQueryTest {
    private class Fixture : SchoolCourseSource {
        val calls = mutableListOf<String>()
        var active = true
        var expireAt = ""
        var filter: SchoolCourseQuery? = null
        val row = SchoolCourse(
            "M1", "数学", "03", "教师甲", "数学学院", 3.0,
            enrollCount = 31, capacity = 30, className = "一班", scheduleLocation = "三教", campus = "兴庆",
        )
        var rows = listOf(row)
        private fun call(method: String) {
            calls.add(method)
            if (expireAt == method) active = false
        }
        override suspend fun terms(): List<TermOption> = error("unexpected")
        override suspend fun currentTerm(): String {
            call("term")
            return "new"
        }
        override suspend fun departments(): List<DepartmentOption> {
            call("department")
            return listOf(DepartmentOption("D1", "数学学院"))
        }
        override suspend fun query(query: SchoolCourseQuery, page: Int, pageSize: Int): SchoolCourseResult {
            call("query:$page:$pageSize")
            filter = query
            return SchoolCourseResult(3, page, pageSize, rows)
        }
        suspend fun search(args: JsonObject) = SchoolCourseAgentQuery.search(args, { this }, { active })
    }

    @Test fun invalidFiltersDoNotOpenASession() = runTest {
        val checks = mapOf(
            buildJsonObject {} to ToolReply.missing("any_filter"),
            buildJsonObject { put("weekday", 8) } to ToolReply.outOfRange("weekday", "1-7"),
            buildJsonObject { put("section", 0) } to ToolReply.outOfRange("section", "1-11"),
            buildJsonObject { put("end_section", 12) } to ToolReply.outOfRange("end_section", "1-11"),
        )
        checks.forEach { (args, expected) ->
            assertEquals(expected, SchoolCourseAgentQuery.search(args, { fail("unexpected") }, { true }))
        }
    }

    @Test fun requestUsesFirstPageAndFormatsCapacityAndLocation() = runTest {
        val source = Fixture()
        val result = source.search(buildJsonObject {
            put("course_name", "数学")
            put("teacher", "教师甲")
            put("department", "数学")
            put("campus", "兴庆")
            put("elective_category", "特色课")
            put("public_elective", true)
            put("weekday", 2)
            put("section", 3)
            put("limit", 99)
        })
        assertEquals(listOf("term", "department", "query:1:20"), source.calls)
        assertEquals(SchoolCourseQuery(
            termCode = "new", courseName = "数学", teacher = "教师甲", departmentCode = "D1",
            campusCode = "1", isPublicElective = true, electiveCategoryCode = "08",
            weekday = 2, startSection = 3, endSection = 3,
        ), source.filter)
        assertContains(result, "数学（M1-03） / 教师甲")
        assertContains(result, "三教")
        assertContains(result, "已选31/30，剩余0")
        assertTrue(result.endsWith("shown: 1/3"))
    }

    @Test fun explicitTermSkipsLookupAndMissingCapacityIsOmitted() = runTest {
        val source = Fixture()
        source.rows = listOf(source.row.copy(capacity = null))
        val args = buildJsonObject { put("term", "old"); put("limit", 0) }
        assertFalse("已选" in source.search(args))
        assertEquals(listOf("query:1:1"), source.calls)
        assertEquals("old", source.filter?.termCode)
        source.rows = emptyList()
        assertEquals(ToolReply.empty("school_courses"), source.search(args))
    }

    @Test fun switchWhileReadingNeverReturnsOldDataOrContinuesToNextStep() = runTest {
        val steps = listOf("term", "department", "query:1:10")
        steps.forEachIndexed { index, step ->
            val source = Fixture().apply { expireAt = step }
            assertFailsWith<StaleSessionOperation> {
                source.search(buildJsonObject { put("department", "数学") })
            }
            assertEquals(steps.take(index + 1), source.calls)
        }
    }

    @Test fun cancellationPropagatesAndNetworkFailuresAreRedacted() = runTest {
        val args = buildJsonObject { put("course_name", "数学") }
        assertFailsWith<CancellationException> {
            SchoolCourseAgentQuery.search(args, { throw CancellationException() }, { true })
        }
        assertEquals(ToolReply.failed("search_school_courses", "request_failed"),
            SchoolCourseAgentQuery.search(args, { error("private") }, { true }))
    }
}
