package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.*
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.*
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.minus
import kotlin.test.*
import kotlin.time.Clock

class CourseLinkCacheTest {
    private val term = "2026-2027-1"
    private val owner = "fixture-" + java.util.UUID.randomUUID()
    private val cache = CourseLinkCache(owner, { true })
    private val row = AttendanceWaterRecord(
        sbh = "a", week = 1, startTime = 1, date = "2026-09-07", termString = term,
        status = WaterType.NORMAL, courseCode = "COMP101",
    )
    private val course = CourseItem(dayOfWeek = 1, startSection = 1, courseCode = "COMP101")

    private inner class Source : AttendanceSource {
        var rows = listOf(row)
        var terms: suspend () -> List<TermInfo> = { listOf(TermInfo("646", "秋", "start", "end", term)) }
        var after: () -> Unit = {}
        val calls = mutableListOf<Triple<String?, String, String>>()
        override suspend fun getTermList() = terms()
        override suspend fun getWaterRecords(termBh: String?, startDate: String, endDate: String): List<AttendanceWaterRecord> {
            calls.add(Triple(termBh, startDate, endDate))
            yield()
            after()
            return rows
        }
        override suspend fun getStudentInfo() = error("unexpected")
        override suspend fun getTermBh() = error("unexpected")
        override suspend fun getKqtjCurrentWeek() = error("unexpected")
        override suspend fun getKqtjByTime(startDate: String, endDate: String) = error("unexpected")
        override suspend fun getStreams(startDate: String, endDate: String) = error("unexpected")
        override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>) = error("unexpected")
    }

    @Test fun concurrentBadgeAndDetailUseOneMatchedTermAndSealedCache() = runTest {
        val api = Source()
        api.rows = listOf(row.copy(termString = ""), row.copy(termString = "other", status = WaterType.LATE))
        val indexes = List(3) { async { cache.attendance(false, term, true, true) { api } } }.awaitAll()
        assertEquals(1, api.calls.size)
        assertEquals(Triple("646", "start", "end"), api.calls.single())
        for (index in indexes) assertEquals(WaterType.NORMAL, index?.recordOn(course, 1)?.status)
        assertTrue(AttendanceRecordStore.load(false, term, owner)!!.sealed)
        val next = CourseLinkCache(owner, { true })
        assertNotNull(next.attendance(false, term, true, true) { fail("sealed cache must not log in") })
        assertNull(next.attendance(true, term, true, true) { null })
    }

    @Test fun unmappedTermOnlyUsesExplicitMatchesAndNeverPersists() = runTest {
        val api = Source()
        api.terms = { error("unavailable") }
        api.rows = listOf(row, row.copy(termString = "", status = WaterType.LATE))
        val result = cache.attendance(false, term, false, true) { api }
        assertEquals(WaterType.NORMAL, result?.recordOn(course, 1)?.status)
        assertNull(api.calls.single().first)
        assertNull(AttendanceRecordStore.load(false, term, owner))
    }

    @Test fun incrementalFetchPreservesFullScanAndReplacesCorrections() = runTest {
        val now = Clock.System.now().toEpochMilliseconds()
        val old = now - AttendanceRecordStore.FRESH_TTL_MS - 1000
        AttendanceRecordStore.save(false, AttendanceRecordStore.Shard(
            term, listOf(row, row.copy(sbh = "b", week = 2)), old, old,
        ), owner)
        val api = Source()
        api.rows = listOf(row.copy(status = WaterType.LATE))
        val result = cache.attendance(false, term, false, true) { api }
        val today = todayOnCampus()
        assertEquals(today.minus(3, DateTimeUnit.DAY).toString(), api.calls.single().second)
        assertEquals(today.toString(), api.calls.single().third)
        assertEquals(WaterType.LATE, result?.recordOn(course, 1)?.status)
        assertEquals(WaterType.NORMAL, result?.recordOn(course, 2)?.status)
        assertEquals(old, AttendanceRecordStore.load(false, term, owner)?.fullScanAt)
    }

    @Test fun cancellationNeverStartsFallbackAndSwitchDiscardsLateResult() = runTest {
        var active = true
        val links = CourseLinkCache(owner, { active })
        val api = Source()
        api.terms = { throw CancellationException("gone") }
        assertFailsWith<CancellationException> { links.attendance(false, term, false, true) { api } }
        assertTrue(api.calls.isEmpty())
        val late = Source().apply { after = { active = false } }
        assertNull(links.attendance(false, term, false, true) { late })
        assertNull(AttendanceRecordStore.load(false, term, owner))
        assertNull(links.lms(course) { fail("retired owner") })
    }

    @Test fun lmsRetriesAfterErrorMatchesByStemAndDiscardsStaleResults() = runTest {
        val summary = LmsCourseSummary(id = 7, courseCode = "COMP101-03")
        assertNull(cache.lms(course) { error("offline") })
        assertEquals(summary, cache.lms(course) { listOf(summary) })
        assertEquals(summary, cache.lms(course) { fail("expected cache hit") })
        var active = true
        val other = CourseLinkCache(owner, { active })
        assertNull(other.lms(course) { active = false; listOf(summary) })
    }
}
