package com.xjtu.toolbox.notification

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.*
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class ScheduleReminderTest {
    @BeforeTest
    fun useChinese() = AppLocale.overrideForTest(ResolvedLanguage.ZH_CN)

    @AfterTest
    fun restoreLanguage() = AppLocale.overrideForTest(null)

    private val term = "2026-2027-1"
    private val owner = "fixtureReminderSchedule123"
    private val exam = ExamItem("概率论", "MATH", "2026-12-20", "09:00-11:00", "A101", "12")
    private val course = CourseItem(
        courseName = "数学", courseCode = "MATH", location = "A101", dayOfWeek = 1,
        startSection = 1, endSection = 2, weekBits = "11",
    )
    private val cache = object : ScheduleCacheStore {
        private val values = mutableMapOf<String, String>()
        override fun readJson(key: String, ttlMs: Long) = values[key]
        override fun writeJson(key: String, json: String) { values[key] = json }
        override fun readJsonStale(key: String) = values[key]
        override fun dropJson(key: String) { values.remove(key) }
        override fun ageMsOfJson(key: String): Long? = null
    }

    @Test fun scheduleChangeDetailsUseEnglishWhenSelected() {
        AppLocale.overrideForTest(ResolvedLanguage.EN)
        val prefs = scheduleDiffStore(owner)
        prefs.clear()
        try {
            assertTrue(ScheduleDiff.diffAndStore(prefs, term, listOf(course), "jwxt").isEmpty())
            val moved = course.copy(dayOfWeek = 3, location = "B201")
            val changes = ScheduleDiff.diffAndStore(prefs, term, listOf(moved), "jwxt")
            val line = changes.single().line()
            assertTrue(line.startsWith("Changed "), line)
            assertTrue("Mon Periods 1–2 A101" in line && "Wed Periods 1–2 B201" in line, line)
        } finally {
            prefs.clear()
        }
    }

    @Test fun historyKeepsBothArrangementsAndExpiresWithoutMixingAccountsOrSources() {
        val prefs = scheduleDiffStore(owner)
        val other = scheduleDiffStore(owner + "Other")
        val now = 1_800_000_000_000L
        val extra = course.copy(courseName = "英语", courseCode = "ENG", dayOfWeek = 2)
        val moved = course.copy(dayOfWeek = 3, location = "B201", weekBits = "01")
        val before = listOf(course, extra)
        val after = listOf(moved)
        fun diff(rows: List<CourseItem>, source: String = "jwxt", semester: String = term) =
            ScheduleDiff.diffAndStore(prefs, semester, rows, source, now)

        prefs.clear()
        other.clear()
        try {
            assertTrue(diff(before).isEmpty())
            assertTrue(diff(emptyList()).isEmpty())
            assertTrue(diff(after, source = "attendance").isEmpty())
            assertTrue(diff(after, semester = "2026-2027-2").isEmpty())
            val changes = diff(after)
            assertEquals(2, changes.size)
            val removed = changes.single { it.kind == ScheduleDiff.Change.Kind.REMOVED }
            assertEquals("英语", removed.courseName)
            assertTrue("周二" in removed.before.orEmpty())
            assertTrue("英语" in ScheduleDiff.summarize(changes).orEmpty())
            val adjusted = changes.single { it.kind == ScheduleDiff.Change.Kind.MOVED }
            assertTrue("周一" in adjusted.before.orEmpty() && "A101" in adjusted.before.orEmpty())
            assertTrue("周三" in adjusted.after.orEmpty() && "B201" in adjusted.after.orEmpty())
            assertTrue(diff(after).isEmpty())
            ScheduleDiff.setPending(prefs, null)
            assertEquals(changes, ScheduleDiff.history(prefs, now).single().changes)
            assertTrue(ScheduleDiff.history(other, now).isEmpty())
            assertTrue(ScheduleDiff.history(prefs, now + 31L * 86_400_000).isEmpty())
            assertTrue(ScheduleDiff.history(prefs, now).isEmpty())
        } finally {
            prefs.clear()
            other.clear()
        }
    }

    @Test fun legacyRemovalIncludesWeeksAndEndSection() {
        val prefs = scheduleDiffStore(owner)
        prefs.clear()
        try {
            prefs.putStringSet("snap3_${term}_jwxt", setOf("ENG|2|3=>A101|101|4|张老师"))
            val changes = ScheduleDiff.diffAndStore(prefs, term, listOf(course), "jwxt")
            val line = changes.single { it.kind == ScheduleDiff.Change.Kind.REMOVED }.line()
            assertTrue("ENG" in line && "周二第3-4节" in line && "A101" in line && "第1,3周" in line, line)
        } finally {
            prefs.clear()
        }
    }

    @Test fun failedWriteDoesNotLeaveHistoryAheadOfTheBaseline() {
        val prefs = scheduleDiffStore(owner)
        val failing = object : com.xjtu.toolbox.platform.KeyValueStore by prefs {
            override fun putString(key: String, value: String?) = error("disk full")
        }
        prefs.clear()
        try {
            ScheduleDiff.diffAndStore(prefs, term, listOf(course), "jwxt")
            val moved = listOf(course.copy(location = "B201"))
            assertFailsWith<IllegalStateException> { ScheduleDiff.diffAndStore(failing, term, moved, "jwxt") }
            assertTrue(ScheduleDiff.history(prefs).isEmpty())
            val changes = ScheduleDiff.diffAndStore(prefs, term, moved, "jwxt")
            assertEquals(changes, ScheduleDiff.history(prefs).single().changes)
            assertTrue(ScheduleDiff.diffAndStore(prefs, term, moved, "jwxt").isEmpty())
        } finally {
            prefs.clear()
        }
    }

    @Test fun oldSnapshotUpgradesWithoutReportingUnchangedCourses() {
        val prefs = scheduleDiffStore(owner)
        prefs.clear()
        try {
            prefs.putStringSet("snap3_${term}_jwxt", setOf("MATH|1|1=>A101|11|2|${course.teacher}"))
            assertTrue(ScheduleDiff.diffAndStore(prefs, term, listOf(course), "jwxt").isEmpty())
            val next = course.copy(courseCode = "PHY", courseName = "物理")
            val changes = ScheduleDiff.diffAndStore(prefs, term, listOf(next), "jwxt")
            assertEquals("数学", changes.single { it.kind == ScheduleDiff.Change.Kind.REMOVED }.courseName)
            assertEquals("物理", changes.single { it.kind == ScheduleDiff.Change.Kind.ADDED }.courseName)
        } finally {
            prefs.clear()
        }
    }

    @Test fun changesAndCountdownShareCacheButOnlySuccessfulDeliveryConsumesCountdown() = runTest {
        val prefs = keyValueStore("test_schedule_reminder")
        suspend fun clear() {
            prefs.clear()
            scheduleDiffStore(owner).clear()
            InboxStore.clearAccount(owner)
            withExamReminderCacheCleared(owner) {}
        }
        clear()
        try {
            val state = ReminderState(prefs)
            var now = Instant.parse("2026-12-16T02:00:00Z")
            val reminder = ScheduleReminder(state) { now }
            val monday = LocalDate(2026, 12, 14)
            ScheduleCache.writeCurrentTerm(cache, term)
            ScheduleCache.writeStartDate(cache, term, monday)
            val initial = ScheduleReminderReading(term, ServedSchedule(listOf(course), "jwxt"), listOf(exam))
            suspend fun check(reading: ScheduleReminderReading, active: Boolean = true) =
                reminder.check(reading, owner, cache, { active }, holidays = { mapOf(monday to "假期") })

            assertTrue(check(initial).isEmpty())
            assertNull(ScheduleCache.readRawCourses(cache, term))
            state.setEnabled(ReminderKind.SCHEDULE, true)
            assertTrue(check(initial).isEmpty())
            assertEquals(listOf(course), ScheduleCache.readRawCourses(cache, term))
            assertEquals("01", ScheduleCache.readOptimizedCourses(cache, term)?.single()?.weekBits)

            now = Instant.parse("2026-12-17T02:00:00Z")
            val moved = initial.copy(
                schedule = ServedSchedule(listOf(course.copy(location = "B201"), course.copy(courseCode = "PHY", courseName = "物理")), "jwxt"),
                exams = listOf(exam.copy(location = "B201")),
            )
            assertTrue(check(moved, active = false).isEmpty())
            assertEquals(listOf(course), ScheduleCache.readRawCourses(cache, term))
            val messages = check(moved)
            assertEquals(
                listOf(ReminderMessage.SCHEDULE, ReminderMessage.EXAM_CHANGE, ReminderMessage.EXAM),
                messages.map { it.tag },
            )
            assertEquals(owner, messages.first().recipient)
            assertEquals(2, messages.first().lines.size)
            assertTrue(messages.first().lines.any { "A101" in it && "B201" in it })
            assertTrue(messages.first().lines.any { "物理" in it })
            reminder.undelivered(messages.first(), owner)
            assertEquals(messages.first().text, ScheduleDiff.pendingForWidget(owner))
            assertEquals(messages.last(), check(moved).single())
            reminder.delivered(messages.last())
            assertTrue(check(moved).isEmpty())
            assertTrue(check(moved.copy(schedule = null, exams = emptyList())).isEmpty())
            assertEquals("B201", ScheduleCache.readExams(cache, term)?.single()?.location)
        } finally {
            clear()
        }
    }

    @Test fun sameExamIsIndependentAcrossAccountsAndCleanupOnlyRemovesItsOwnersReceipts() = runTest {
        val prefs = keyValueStore("test_reminder_account_cursors")
        val state = ReminderState(prefs)
        val first = "schedule-a"
        val other = "schedule_a"
        val reminder = ScheduleReminder(state) { Instant.parse("2026-12-18T02:00:00Z") }
        val reading = ScheduleReminderReading(term, null, listOf(exam))
        suspend fun notices(account: String) = reminder.check(reading, account, cache, { true })
        suspend fun reset() {
            prefs.clear()
            for (account in listOf(first, other)) withExamReminderCacheCleared(account) {}
        }
        reset()
        try {
            state.setEnabled(ReminderKind.SCHEDULE, true)
            state.setEnabled(ReminderKind.CAMPUS_CARD, true)
            state.markSeen(ReminderKind.SCHEDULE, listOf(ReminderRules.examId(exam)))
            state.markSeen(ReminderKind.CAMPUS_CARD, listOf(first, other).map(ReminderRules::campusCardLowKey))
            reminder.delivered(notices(first).single())
            assertTrue(notices(first).isEmpty())
            reminder.delivered(notices(other).single())
            assertTrue(notices(other).isEmpty())
            state.clearExamAndBalance(first)
            assertEquals(ReminderMessage.EXAM, notices(first).single().tag)
            assertTrue(notices(other).isEmpty())
            assertEquals(listOf("low:$other"), state.seen(ReminderKind.CAMPUS_CARD))
            assertTrue(state.isEnabled(ReminderKind.CAMPUS_CARD))
            state.clearExamAndBalance(other)
            assertTrue(state.seen(ReminderKind.CAMPUS_CARD).isEmpty())
        } finally {
            reset()
        }
    }

    @Test fun synchronousChecksRetryScheduleFailureOnlyAfterExamDelivery() = runTest {
        val failure = IllegalStateException("schedule unavailable")
        val sent = mutableListOf<ReminderMessage>()
        val prefs = keyValueStore("test_schedule_sync_reminder")
        val account = "fixtureScheduleSync123"
        val reminder = ScheduleReminder(ReminderState(prefs)) { Instant.parse("2026-12-18T02:00:00Z") }
        try {
            val thrown = assertFailsWith<IllegalStateException> {
                reminder.runChecks(
                    term, account, { cache }, { true }, { emptyMap() },
                    schedule = { throw failure }, exams = { listOf(exam) },
                    publish = { it() }, send = { sent += it },
                    scheduleChanged = {}, examsChanged = {}, retryScheduleFailure = true,
                )
            }
            assertEquals(failure, thrown)
            assertEquals(ReminderMessage.EXAM, sent.single().tag)
        } finally {
            prefs.clear()
            withExamReminderCacheCleared(account) {}
        }
    }

    private class Expired : Exception(), com.xjtu.toolbox.error.SessionExpiredFailure
    private class Switched : Exception(), AccountSwitchedFailure

    @Test fun failedScheduleStillReadsExamsButCancellationOrAccountSwitchStopsBoth() = runTest {
        var reads = 0
        val source = Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(JwxtScheduleSource::class.java),
        ) { _, method, _ ->
            when (method.name) {
                "currentTerm" -> term
                "examSchedule" -> listOf(exam).also { reads++ }
                else -> error(method.name)
            }
        } as JwxtScheduleSource
        val result = ScheduleReminder.read(source) { error("offline") }
        assertNull(result.schedule)
        assertEquals(listOf(exam), result.exams)
        assertFailsWith<CancellationException> { ScheduleReminder.read(source) { throw CancellationException() } }
        assertFailsWith<Switched> { ScheduleReminder.read(source) { throw Switched() } }
        assertFailsWith<Expired> { ScheduleReminder.read(source) { throw Expired() } }
        assertEquals(1, reads)
    }
}
