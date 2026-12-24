@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class SystemCalendarSyncTest {
    private val term = "2026-2027-1"
    private val start = LocalDate(2026, 9, 9)
    private val course = CustomCourse(
        id = 11, accountId = "sample", courseName = "自建日程", location = "教室", weekBits = "101",
        dayOfWeek = 1, startSection = 1, endSection = 1, startMinuteOfDay = 23 * 60 + 45,
        endMinuteOfDay = 24 * 60, termCode = term, note = encodeAgendaNote("只展示确认的这一条"), createdAt = 1000,
    )

    @Test
    fun occurrenceUsesTheSharedWeekAndCampusClock() {
        val event = checkNotNull(calendarSyncOccurrence(course, "sample", term, start, 3)).fields
        assertEquals(LocalDateTime(2026, 9, 21, 23, 45), campusDateTimeOf(event.startMs))
        assertEquals(LocalDateTime(2026, 9, 22, 0, 0), campusDateTimeOf(event.endMs))
        assertEquals("只展示确认的这一条", event.description)
        assertNull(calendarSyncOccurrence(course, "sample", term, start, 2))
        assertNull(calendarSyncOccurrence(course, "other", term, start, 1))
        assertNull(calendarSyncOccurrence(course, "sample", "2026-2027-2", start, 1))
        assertNull(calendarSyncOccurrence(course.copy(id = 0), "sample", term, start, 1))
    }

    @Test
    fun editKeepsOpaqueIdentityButReusedRowAndOtherSelectionsDoNot() {
        val owner = "sample-" + Uuid.random()
        val other = "sample-" + Uuid.random()
        val saved = course.copy(accountId = owner)
        fun key(row: CustomCourse, week: Int = 1): CalendarSyncKey {
            val occurrence = checkNotNull(calendarSyncOccurrence(row, row.accountId, row.termCode, start, week))
            return CalendarSyncIds.keyFor(occurrence) { true }
        }
        try {
            assertNull(CalendarSyncIds.knownNamespace(owner))
            val first = key(saved)
            val edit = key(saved.copy(courseName = "改名", dayOfWeek = 5, startMinuteOfDay = 12 * 60))
            assertEquals(first, edit)
            assertEquals(first.accountNamespace, CalendarSyncIds.knownNamespace(owner))
            assertNotEquals(first.uid, key(saved.copy(createdAt = 2000)).uid)
            assertNotEquals(first.uid, key(saved, 3).uid)
            assertNotEquals(first.uid, key(saved.copy(termCode = "2026-2027-2")).uid)
            assertNotEquals(first.accountNamespace, key(saved.copy(accountId = other)).accountNamespace)
            assertFalse(first.identifier.contains(owner))
            assertTrue(Json.encodeToString(first).contains("\"source\":\"self-created\""))
        } finally {
            CalendarSyncIds.clearAccount(owner)
            CalendarSyncIds.clearAccount(other)
        }
    }

    @Test
    fun planCanOnlyAddOrUpdateAUniqueOwnedEvent() {
        val key = CalendarSyncKey(Uuid.random().toString(), term, Uuid.random().toString(), CalendarSyncKey.SOURCE)
        val fields = checkNotNull(calendarSyncOccurrence(course, "sample", term, start, 1)).fields
        val old = CalendarSyncSnapshot(42, fields)
        assertEquals(CalendarSyncChange(key, fields), calendarSyncChange(key, fields, emptyList()))
        assertNull(calendarSyncChange(key, fields, listOf(old)))
        val changed = fields.copy(location = "新教室")
        assertEquals(CalendarSyncChange(key, changed, old), calendarSyncChange(key, changed, listOf(old)))
        assertFailsWith<IllegalStateException> {
            calendarSyncChange(key, changed, listOf(old, old.copy(eventId = 43)))
        }
    }

    @Test
    fun displayNameDistinguishesEqualAliasesAndBoundsTheSystemLabel() {
        val first = CalendarSyncKey(
            "232b97d7-94ee-49a6-bfc4-6666cfa382b4", term, Uuid.random().toString(), CalendarSyncKey.SOURCE,
        )
        val other = first.copy(accountNamespace = "c9629b03-9ba3-46d8-acb8-3cca8383a684")
        assertEquals("岱宗盒子课表（样例 · 232b97d7）", calendarSyncDisplayName(first, " 样例\n "))
        assertNotEquals(calendarSyncDisplayName(first, "样例"), calendarSyncDisplayName(other, "样例"))
        assertEquals("岱宗盒子课表（232b97d7）", calendarSyncDisplayName(first, " \u0000"))
        val truncated = calendarSyncDisplayName(first, "甲".repeat(31) + "😀")
        assertEquals("岱宗盒子课表（" + "甲".repeat(31) + " · 232b97d7）", truncated)
    }

    @Test
    fun staleAccountCannotAllocateAnIdentifier() {
        val owner = "sample-" + Uuid.random()
        val occurrence = checkNotNull(calendarSyncOccurrence(course.copy(accountId = owner), owner, term, start, 1))
        assertFailsWith<IllegalArgumentException> {
            CalendarSyncIds.keyFor(occurrence) { false }
        }
        assertNull(CalendarSyncIds.knownNamespace(owner))
    }

    private val lecture = CourseItem(
        courseName = "示例课", courseCode = "CS101", location = "A", teacher = "教师",
        weekBits = "110", dayOfWeek = 1, startSection = 1, endSection = 2,
    )

    @Test
    fun timetableIncludesOnlyTeachingSlotsOfSelectedWeek() {
        val owner = "sample-" + Uuid.random()
        try {
            val courses = listOf(
                lecture.copy(dayOfWeek = 3), lecture, lecture,
                lecture.copy(weekBits = "001"), lecture.copy(courseCode = "syscal:1"),
                lecture.copy(courseCode = "exam:1"), course.toCourseItem(),
            )
            val entries = CalendarSyncIds.timetable(courses, owner, term, start, 1) { true }
            assertEquals(2, entries.size)
            val first = entries.values.first()
            assertEquals(LocalDateTime(2026, 9, 7, 8, 0), campusDateTimeOf(first.startMs))
            assertEquals(LocalDateTime(2026, 9, 7, 9, 50), campusDateTimeOf(first.endMs))
            assertTrue(entries.keys.all { it.source == CalendarSyncKey.TIMETABLE && "CS101" !in it.identifier })
            assertEquals(2, entries.keys.map { it.uid }.distinct().size)
        } finally {
            CalendarSyncIds.clearAccount(owner)
        }
    }

    @Test
    fun timetableEditsKeepKeysAndSeparateAccountsWeeksAndTerms() {
        val owner = "sample-" + Uuid.random()
        val other = "sample-" + Uuid.random()
        fun key(item: CourseItem, account: String = owner, week: Int = 1, semester: String = term) =
            CalendarSyncIds.timetable(listOf(item), account, semester, start, week) { true }.keys.single()
        try {
            val first = key(lecture)
            assertEquals(first, key(lecture.copy(location = "B", teacher = "新教师", endSection = 3)))
            assertNotEquals(first, key(lecture, week = 2))
            assertNotEquals(first, key(lecture, semester = "2026-2027-2"))
            assertNotEquals(first.accountNamespace, key(lecture, other).accountNamespace)
            val custom = calendarSyncOccurrence(course.copy(accountId = owner), owner, term, start, 1)!!
            assertEquals(first.accountNamespace, CalendarSyncIds.keyFor(custom) { true }.accountNamespace)
        } finally {
            CalendarSyncIds.clearAccount(owner)
            CalendarSyncIds.clearAccount(other)
        }
    }

    @Test
    fun ambiguousOrStaleTimetableStopsBeforeWriting() {
        val owner = "sample-" + Uuid.random()
        assertFailsWith<IllegalStateException> {
            CalendarSyncIds.timetable(listOf(lecture, lecture.copy(location = "B")), owner, term, start, 1) { true }
        }
        assertFailsWith<IllegalArgumentException> {
            CalendarSyncIds.timetable(listOf(lecture), owner, term, start, 1) { false }
        }
        assertNull(CalendarSyncIds.knownNamespace(owner))
    }
}
