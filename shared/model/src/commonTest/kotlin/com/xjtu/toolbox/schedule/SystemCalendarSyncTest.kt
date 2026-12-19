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
    fun staleAccountCannotAllocateAnIdentifier() {
        val owner = "sample-" + Uuid.random()
        val occurrence = checkNotNull(calendarSyncOccurrence(course.copy(accountId = owner), owner, term, start, 1))
        assertFailsWith<IllegalArgumentException> {
            CalendarSyncIds.keyFor(occurrence) { false }
        }
        assertNull(CalendarSyncIds.knownNamespace(owner))
    }
}

class CalendarRemovalTest {
    @Test fun onlyOneUnmodifiedFutureInstanceCanBeConfirmed() {
        val owner = Uuid.random().toString()
        val key = CalendarSyncKey(owner, "2026-2027-1", Uuid.random().toString(), CalendarSyncKey.SOURCE)
        val receipt = CalendarRemovalReceipt(key, 8, CalendarSyncSnapshot(10,
            CalendarSyncFields("自建", "", "", 100, 120)), "instance", "reminder=5")
        val one = listOf(receipt)
        fun preview(record: CalendarRemovalReceipt?, rows: List<CalendarRemovalReceipt>) =
            CalendarRemovalPreview.prepare(record, rows, owner, "A", 1, 90)
        assertNull(preview(null, one))
        assertNull(preview(receipt, one + one))
        val view = checkNotNull(preview(receipt, one))
        var writes = 0
        fun confirm(rows: List<CalendarRemovalReceipt> = one, yes: Boolean = true, epoch: Long = 1,
                    namespace: String = owner, authorized: Boolean = true, now: Long = 99) =
            view.confirm(yes, epoch, namespace, authorized, now, rows) { writes++; true }
        assertFalse(confirm(emptyList()))
        assertFalse(confirm(one + one))
        assertFalse(confirm(listOf(receipt.copy(attributes = "reminder=10"))))
        assertFalse(confirm(listOf(receipt.copy(instanceToken = "replacement"))))
        assertFalse(confirm(yes = false))
        assertFalse(confirm(epoch = 2))
        assertFalse(confirm(namespace = Uuid.random().toString()))
        assertFalse(confirm(authorized = false))
        assertFalse(confirm(now = 100))
        assertFalse(view.confirm(true, 1, owner, true, 90, one, null))
        assertEquals(0, writes)
        assertTrue(confirm())
        assertEquals(1, writes)
    }
}
