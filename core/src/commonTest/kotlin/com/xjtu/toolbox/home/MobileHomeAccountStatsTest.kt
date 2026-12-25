package com.xjtu.toolbox.home

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.degree.DegreeGrade
import com.xjtu.toolbox.degree.DegreeRaw
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.notification.GradeCursorStore
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MobileHomeAccountStatsTest {
    @Test fun scoreCountsUseCurrentTermWhenKnown() {
        val past = TermScore("2025-2026-2", "春季", listOf(ScoreItem(courseName = "高数", score = "92")))
        assertEquals("暂无", scoreHomeStat(listOf(past), "2026-2027-1")?.value)
        assertEquals("1 门", scoreHomeStat(listOf(past), null)?.value)
        assertNull(scoreHomeStat(emptyList(), "2026-2027-1"))
    }

    @Test fun scoreTermUsesTheServiceThenScheduleCacheThenLatestAvailableTerm() = runTest {
        val account = "score-term-fallback"
        val store = keyValueStore(GradeCursorStore.storeName(account))
        val past = TermScore("2025-2026-2", "春季", listOf(ScoreItem(courseName = "高数", score = "92")))
        val newer = "2026-2027-1"
        val grades = listOf(past)
        store.clear()
        try {
            val online = loadScoreHome({ grades }, { past.termCode }, { error("unexpected cache read") })
            assertEquals("1 门", online.publish(account)?.value)
            val blank = loadScoreHome({ grades }, { "  " }, { newer })
            assertEquals("暂无", blank.publish(account)?.value)
            val offline = loadScoreHome({ grades }, { error("offline") }, { newer })
            assertEquals("暂无", offline.publish(account)?.value)
            val unknown = loadScoreHome({ grades }, { error("offline") }, { null })
            assertEquals("1 门", unknown.publish(account)?.value)
        } finally {
            store.clear()
            InboxStore.clearAccount(account)
        }
    }

    @Test fun cancelledAndSwitchedScoreReadsNeverFallBackOrPublish() = runTest {
        class Switched : Exception(), AccountSwitchedFailure
        val grades = listOf(TermScore("2025-2026-2", "春季", listOf(ScoreItem(courseName = "高数", score = "92"))))
        for (duringGrades in listOf(true, false)) {
            suspend fun read(failure: Exception) = loadScoreHome(
                grades = { if (duringGrades) throw failure else grades },
                currentTerm = { throw failure },
                cachedTerm = { error("obsolete query must not read the cache") },
                onGradeFailure = { error("obsolete query treated as an empty response") },
            )
            assertFailsWith<CancellationException> { read(CancellationException()) }
            assertFailsWith<Switched> { read(Switched()) }
        }
    }

    @Test fun gradeHomeSharesTheBackgroundCursorAndIsolatesAccounts() {
        val first = "home-grade-fixture-a"
        val other = "home-grade-fixture-b"
        fun clear() {
            for (account in listOf(first, other)) {
                GradeCursorStore.clearAccount(account)
                InboxStore.clearAccount(account)
            }
        }
        val term = "2026-2027-1"
        val firstCourse = ScoreItem(courseName = "高数", courseCode = "MATH", score = "92")
        val secondCourse = ScoreItem(courseName = "物理", courseCode = "PHYS", score = "97")
        val base = listOf(TermScore(term, "秋季", listOf(firstCourse)))
        val changed = listOf(TermScore(term, "秋季", listOf(secondCourse)))
        clear()
        try {
            assertNull(ScoreHomeReading(emptyList(), term).publish(first))
            assertEquals(emptyList(), GradeCursorStore.advance(base, first))
            assertEquals("1 门新成绩", ScoreHomeReading(changed, term).publish(first)?.value)
            val message = InboxStore.load(first).messages.single()
            assertEquals("出了 1 门新成绩", message.title)
            assertEquals("物理 · 目前共 1 门", message.body)
            assertEquals("1 门", ScoreHomeReading(changed, term).publish(first)?.value)
            assertEquals(emptyList(), GradeCursorStore.advance(changed, first))
            assertEquals("1 门", ScoreHomeReading(changed, term).publish(other)?.value)
            assertEquals(emptyList(), InboxStore.load(other).messages)
            assertEquals(0, GradeCursorStore.pending(first))
        } finally {
            clear()
        }
    }

    @Test fun degreeCountsPassedCoursesOnceAndOmitsMissingGrades() {
        val grade = DegreeGrade("MATH", "高数", 4.0, "92", true, null, "2025-2026-2")
        val raw = DegreeRaw(
            "plan", "培养方案", 160.0, "", emptyList(), emptyList(), null,
            listOf(grade, grade, grade.copy(code = "FAIL", passed = false)),
        )
        assertEquals("4/160", degreeHomeStat(raw)?.value)
        val half = raw.copy(required = 160.5, grades = listOf(grade.copy(credit = 112.5)))
        assertEquals("112.5/160.5", degreeHomeStat(half)?.value)
        assertEquals("0.5", degreeHomeStat(half.copy(required = null, grades = listOf(grade.copy(credit = 0.5))))?.value)
        assertNull(degreeHomeStat(raw.copy(gradesMissing = true)))
    }

    @Test fun degreeCreditsRoundToTenthsWithoutFloatArtifacts() {
        val g1 = DegreeGrade("C1", "一", 0.1, "90", true, null, "2025-2026-2")
        val g2 = DegreeGrade("C2", "二", 0.2, "90", true, null, "2025-2026-2")
        val g3 = DegreeGrade("C3", "三", 1.0, "90", true, null, "2025-2026-2")
        val g4 = DegreeGrade("C4", "四", 0.2, "90", true, null, "2025-2026-2")
        val sum = DegreeRaw("plan", "培养方案", 2.0, "", emptyList(), emptyList(), null, listOf(g1, g2))
        assertEquals("0.3/2", degreeHomeStat(sum)?.value)
        val four = sum.copy(required = null, grades = listOf(g3, g2, g4, g2.copy(code = "C5")))
        assertEquals("1.6", degreeHomeStat(four)?.value)
        val whole = sum.copy(required = 1.96, grades = listOf(g1.copy(credit = 1.96)))
        assertEquals("2/2", degreeHomeStat(whole)?.value)
        val zero = sum.copy(required = null, grades = emptyList())
        assertEquals("0", degreeHomeStat(zero)?.value)
    }

    @Test fun onlyNewWeeklyAttendanceProblemsPublishForTheCurrentAccount() {
        val first = "weekly-fixture-a"
        val other = "weekly-fixture-b"
        val math = CourseAttendanceStat("高数", "M", 4, 0, 0, 0, 0, 4)
        val late = math.copy(normalCount = 3, lateCount = 1)
        fun clear() = listOf(first, other).forEach {
            keyValueStore("attendance_watch" + AccountContext.suffixFor(it)).clear()
            InboxStore.clearAccount(it)
        }
        clear()
        try {
            assertNull(publishAttendanceChange(listOf(math), first))
            assertNull(publishAttendanceChange(emptyList(), first))
            assertNull(publishAttendanceChange(listOf(late), other))
            assertEquals("高数的考勤有异常了", publishAttendanceChange(listOf(late), first))
            assertNull(publishAttendanceChange(listOf(late), first))
            assertEquals(1, InboxStore.load(first).messages.size)
            assertEquals(0, InboxStore.load(other).messages.size)
        } finally {
            clear()
        }
    }

    @Test fun attendanceUsesSchoolTotalsAndListsAbnormalCoursesFirst() {
        val normal = CourseAttendanceStat("高数", "MATH", 4, 0, 0, 0, 0, 4)
        val late = CourseAttendanceStat("物理", "PHYS", 2, 1, 0, 0, 1, 4)
        val stat = attendanceHomeStat(listOf(normal, late))
        assertEquals("87%", stat.value)
        assertEquals("本周 7/8 次正常 · 1 次异常", stat.detail)
        assertEquals("物理 · 迟到 1 / 缺勤 0", stat.lines.first().text)
        assertEquals("本周暂无", attendanceHomeStat(emptyList()).value)
    }
}
