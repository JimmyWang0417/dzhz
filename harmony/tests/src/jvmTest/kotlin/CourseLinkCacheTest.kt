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
        var streams: suspend () -> List<AttendanceStream> = { error("unexpected") }
        override suspend fun getStreams(startDate: String, endDate: String) = streams()
        override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>) = error("unexpected")
    }

    @Test fun streamPublicationRejectsSwitchCancellationAndFailure() = runTest {
        val day = todayOnCampus().toString()
        var active = AttendanceOwner(owner, false)
        val expected = active
        val stream = AttendanceStream("a", "room", "$day 08:30:00", true)
        val api = Source()
        var refreshed = 0
        val source = RecordingAttendanceSource(api, { active }, { refreshed++ })
        try {
            api.streams = { active = AttendanceOwner("another", false); listOf(stream) }
            assertEquals(listOf(stream), source.getStreams(day, day))
            active = expected
            api.streams = { throw CancellationException("left page") }
            assertFailsWith<CancellationException> { source.getStreams(day, day) }
            api.streams = { error("offline") }
            assertFailsWith<IllegalStateException> { source.getStreams(day, day) }
            assertEquals(0, refreshed)
            assertNull(AttendanceRecordStore.swipeForWidget(active, Clock.System.now().toEpochMilliseconds()))
            api.streams = { listOf(stream) }
            assertEquals(listOf(stream), source.getStreams("", ""))
            assertEquals(1, refreshed)
            assertEquals("08:30", AttendanceRecordStore.swipeForWidget(active, Clock.System.now().toEpochMilliseconds())?.swipe()?.clock)
        } finally {
            clearSwipe(expected)
        }
    }

    private fun clearSwipe(who: AttendanceOwner) {
        val name = if (who.postgraduate) "attendance_records_pg" else "attendance_records_ug"
        val key = com.xjtu.toolbox.account.AccountPreferences.stores(name, who.accountId!!).single()
        com.xjtu.toolbox.platform.keyValueStore(key).clear()
    }

    @Test fun dailySwipeIsScopedByDateAccountAndIdentityAndOnlyCompleteReadsCanClear() {
        val who = AttendanceOwner(owner, false)
        val collision = who.copy(accountId = owner.replace('-', '_'))
        val day = "2026-12-18"
        val at = com.xjtu.toolbox.util.beijingEpochMs("$day 10:00:00")
        fun read(clock: Long = at, id: AttendanceOwner = who) = AttendanceRecordStore.swipeForWidget(id, clock)
        fun save(time: Long, entries: List<AttendanceStream>, start: String = day, end: String = day) =
            AttendanceRecordStore.recordSwipe(who, start, end, time, entries)
        val row = AttendanceStream("s", "room", "$day 09:10:00", true)
        try {
            assertTrue(save(at, listOf(row, row.copy(collectTime = "$day 07:05:00"),
                row.copy(collectTime = "$day 09:50:00", effective = false),
                row.copy(collectTime = "$day 27:99:00"), row.copy(collectTime = "2026-12-19 09:45:00")), "", ""))
            assertNull(read(id = collision))
            assertNull(read(id = who.copy(postgraduate = true)))
            assertNull(read(id = who.copy(accountId = null)))
            assertNull(read(at + 86_400_000))
            assertFalse(save(at - 1, emptyList()))
            assertFalse(save(at + 1, emptyList(), "", ""))
            assertFalse(save(at + 2, listOf(row), "2026-01-01", "2026-06-01"))
            assertFalse(save(at + 3, listOf(row.copy(collectTime = "bad"))))
            assertNull(read()?.checkedAt)
            assertFalse(save(at + 3, listOf(row.copy(collectTime = "$day 08:20:00")), "", ""))
            assertEquals("09:10", read()?.swipe()?.clock)
            assertTrue(save(at + 4, emptyList()))
            assertNull(read(at + 5)?.swipe())
            assertEquals(at + 4, read(at + 5)?.startedAt)
        } finally {
            clearSwipe(who)
        }
        assertNull(read(at + 5))
    }

    @Test fun concurrentBadgeAndDetailUseOneMatchedTermAndSealedCache() = runTest {
        val api = Source()
        api.rows = listOf(row.copy(termString = ""), row.copy(termString = "other", status = WaterType.LATE))
        val indexes = List(3) { async { cache.attendance(false, term, true, { true }) { api } } }.awaitAll()
        assertEquals(1, api.calls.size)
        assertEquals(Triple("646", "start", "end"), api.calls.single())
        for (index in indexes) assertEquals(WaterType.NORMAL, index?.recordOn(course, 1)?.status)
        assertTrue(AttendanceRecordStore.load(false, term, owner)!!.sealed)
        val next = CourseLinkCache(owner, { true })
        assertNotNull(next.attendance(false, term, true, { true }) { fail("sealed cache must not log in") })
        assertNull(next.attendance(true, term, true, { true }) { null })
    }

    @Test fun unmappedTermOnlyUsesExplicitMatchesAndNeverPersists() = runTest {
        val api = Source()
        api.terms = { error("unavailable") }
        api.rows = listOf(row, row.copy(termString = "", status = WaterType.LATE))
        val result = cache.attendance(false, term, false, { true }) { api }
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
        val result = cache.attendance(false, term, false, { true }) { api }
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
        assertFailsWith<CancellationException> { links.attendance(false, term, false, { true }) { api } }
        assertTrue(api.calls.isEmpty())
        val late = Source().apply { after = { active = false } }
        assertNull(links.attendance(false, term, false, { true }) { late })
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
