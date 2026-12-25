package com.xjtu.toolbox.agent

import com.xjtu.toolbox.attendance.*
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.*

class AttendanceAgentQueryTest {
    private val cache = DemoScheduleHost().cache(null)
    private val source = Source()
    private class Expired : Exception(), SessionExpiredFailure
    private class Source : AttendanceSource by DemoScheduleHost().student.attendance {
        var termFailure: Exception? = null
        var recordFailure: Exception? = null
        var onRecords: () -> Unit = {}
        val calls = mutableListOf<Pair<String?, String>>()
        var rows = listOf(
            AttendanceWaterRecord(sbh = "private-id", teacher = "private-name", courseName = "高数",
                location = "主楼", startTime = 3, endTime = 4, date = "2026-10-21", status = WaterType.LATE),
            AttendanceWaterRecord(courseName = "高数", status = WaterType.ABSENCE),
            AttendanceWaterRecord(courseName = "物理", status = WaterType.UNKNOWN),
        )
        override suspend fun getTermBh(): String {
            termFailure?.let { throw it }
            return "T1"
        }
        override suspend fun getTermList() = listOf(TermInfo("T1", "秋", "2026-09-07"))
        override suspend fun getWaterRecords(termBh: String?, startDate: String, endDate: String): List<AttendanceWaterRecord> {
            calls += termBh to startDate
            onRecords()
            recordFailure?.let { throw it }
            return rows
        }
    }

    @Test fun limitOnlyTrimsRecentRecords() = runTest {
        val result = AttendanceAgentQuery.query(source, cache, 1)
        assertEquals("T1" to "2026-09-07", source.calls.single())
        assertContains(result.text, "本学期 3 条")
        assertContains(result.text, "高数｜迟到 1，缺勤 1")
        assertContains(result.text, "物理｜未知 1")
        assertContains(result.text, "shown: 1/3")
        assertContains(result.text, "高数｜2026-10-21 3–4节｜迟到｜主楼")
        assertFalse("private-" in result.text)
        assertEquals(1, assertIs<AttendanceWidget>(result.widget).records.size)
    }

    @Test fun missingTermStillQueriesAndClampsLimit() = runTest {
        source.termFailure = IllegalStateException()
        source.rows = List(250) { source.rows.first() }
        val result = AttendanceAgentQuery.query(source, cache, 300)
        assertNull(source.calls.single().first)
        assertEquals("", source.calls.single().second)
        assertEquals(200, assertIs<AttendanceWidget>(result.widget).records.size)
    }

    @Test fun liveEmptyDoesNotShowStaleOrWidget() = runTest {
        cache.writeJson("agent_attendance", "stale")
        source.rows = emptyList()
        val result = AttendanceAgentQuery.query(source, cache, 20)
        assertEquals(ToolReply.empty("attendance"), result.text)
        assertNull(result.widget)
    }

    @Test fun offlineLookupCannotReplayLargerQueryOrEarlierNonemptyResult() = runTest {
        AttendanceAgentQuery.query(source, cache, 200)
        source.recordFailure = IllegalStateException()
        assertFalse("高数" in AttendanceAgentQuery.query(source, cache, 1).text)
        source.recordFailure = null
        source.rows = emptyList()
        AttendanceAgentQuery.query(source, cache, 200)
        source.recordFailure = IllegalStateException()
        val fallback = AttendanceAgentQuery.query(source, cache, 200)
        assertFalse("高数" in fallback.text)
        assertContains(fallback.text, ToolReply.empty("attendance"))
        assertNull(fallback.widget)
    }

    @Test fun ordinaryFailureUsesTimestampedCacheWithoutCardOrErrorDetail() = runTest {
        AttendanceAgentQuery.query(source, cache, 1)
        source.recordFailure = IllegalStateException("private-url")
        val result = AttendanceAgentQuery.query(source, cache, 1)
        assertContains(result.text, "as_of:")
        assertContains(result.text, "高数")
        assertFalse("private-url" in result.text)
        assertNull(result.widget)
    }

    @Test fun cancelledAndExpiredLookupsDoNotAdvance() = runTest {
        cache.writeJson("agent_attendance", "stale")
        source.termFailure = CancellationException()
        assertFailsWith<CancellationException> { AttendanceAgentQuery.query(source, cache, 1) }
        source.termFailure = Expired()
        assertFailsWith<Expired> { AttendanceAgentQuery.query(source, cache, 1) }
        assertTrue(source.calls.isEmpty())
    }

    @Test fun switchedAccountDiscardsLateResult() = runTest {
        var current = true
        source.onRecords = { current = false }
        assertFailsWith<StaleSessionOperation> { AttendanceAgentQuery.query(source, cache, 1) { current } }
        assertNull(cache.readJsonStale("agent_attendance"))
    }
}
