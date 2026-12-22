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
    fun calendarReturnNeverInfersDeletionFromMissingOrReplacedRecords() {
        val fields = CalendarSyncFields("日程", "", "", 100, 200)
        val row = CalendarSyncSnapshot(42, fields)
        val destination = CalendarSyncDestination("课表", 7)
        val original = CalendarSyncReview(listOf(row), destination)
        fun result(after: CalendarSyncReview) = calendarVisitResult(original, after)
        assertTrue(original.canVisit(99))
        assertFalse(original.canVisit(100))
        assertFalse(original.copy(matches = emptyList()).canVisit(0))
        assertFalse(original.copy(destination = null).canVisit(0))
        assertEquals(CalendarVisitResult.UNCHANGED, result(original))
        assertEquals(CalendarVisitResult.CHANGED, result(original.copy(matches =
            listOf(row.copy(fields = fields.copy(title = "手改"))))))
        assertEquals(CalendarVisitResult.NOT_FOUND, result(original.copy(matches = emptyList())))
        for (other in listOf(
            original.copy(destination = destination.copy(calendarId = 8), matches = emptyList()),
            original.copy(destination = destination.copy(displayName = "其他")),
            original.copy(matches = listOf(row, row)),
            original.copy(matches = listOf(row.copy(eventId = 43))),
        )) assertEquals(CalendarVisitResult.UNKNOWN, result(other))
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
    private val owner = Uuid.random().toString()
    private val term = "2026-2027-1"
    private val key = CalendarSyncKey(owner, term, Uuid.random().toString(), CalendarSyncKey.SOURCE)
    private val receipt = CalendarRemovalReceipt(
        key, 8, CalendarSyncSnapshot(10, CalendarSyncFields("自建", "", "", 100, 120)),
        "instance", "reminder=5", singleOccurrence = true,
    )
    private val one = listOf(receipt)

    private fun preview(record: CalendarRemovalReceipt? = receipt, rows: List<CalendarRemovalReceipt> = one) =
        CalendarRemovalPreview.prepare(record, rows, owner, term, "样例账号", 1, 90)

    @Test
    fun onlyAnUnmodifiedFutureInstanceInTheSameSessionMayBeSubmitted() {
        assertNull(preview(null))
        assertNull(preview(rows = one + one))
        assertFailsWith<IllegalArgumentException> { receipt.copy(singleOccurrence = false) }
        assertFailsWith<IllegalArgumentException> { receipt.copy(instanceToken = "") }
        assertFailsWith<IllegalArgumentException> { receipt.copy(attributes = "") }
        val view = checkNotNull(preview())
        var writes = 0
        fun confirm(
            rows: List<CalendarRemovalReceipt>? = one, yes: Boolean = true, epoch: Long = 1,
            namespace: String = owner, currentTerm: String = term, authorized: Boolean = true, now: Long = 99,
        ) = view.confirm(yes, epoch, namespace, currentTerm, authorized, now, rows, {
            writes++
            true
        }, { true })

        val otherAccount = Uuid.random().toString()
        val otherWeek = Uuid.random().toString()
        val unavailable = CalendarRemovalResult.NOT_SUBMITTED
        assertEquals(unavailable, confirm(null))
        assertEquals(unavailable, confirm(emptyList()))
        assertEquals(unavailable, confirm(one + one))
        assertEquals(unavailable, confirm(listOf(receipt.copy(key = key.copy(accountNamespace = otherAccount)))))
        assertEquals(unavailable, confirm(listOf(receipt.copy(key = key.copy(uid = otherWeek)))))
        assertEquals(unavailable, confirm(listOf(receipt.copy(calendarId = 9))))
        assertEquals(unavailable, confirm(listOf(receipt.copy(event = receipt.event.copy(eventId = 11)))))
        assertEquals(unavailable, confirm(listOf(receipt.copy(attributes = "reminder=10"))))
        assertEquals(unavailable, confirm(listOf(receipt.copy(instanceToken = "replacement"))))
        assertEquals(unavailable, confirm(yes = false))
        assertEquals(unavailable, confirm(epoch = 2))
        assertEquals(unavailable, confirm(namespace = otherAccount))
        assertEquals(unavailable, confirm(currentTerm = "2026-2027-2"))
        assertEquals(unavailable, confirm(authorized = false))
        assertEquals(unavailable, confirm(now = 100))
        assertEquals(unavailable, view.confirm(true, 1, owner, term, true, 90, one, null) {
            error("verify called without an atomic operation")
        })
        assertEquals(0, writes)
    }

    @Test
    fun onlyVerifiedAbsenceCanClearTheExactReceipt() {
        var verificationCalls = 0
        fun confirm(result: Boolean?, absent: Boolean, view: CalendarRemovalPreview = checkNotNull(preview())) =
            view.confirm(true, 1, owner, term, true, 90, one, { target ->
                assertEquals(receipt, target)
                result
            }, { target ->
                assertEquals(receipt, target)
                verificationCalls++
                absent
            })

        assertEquals(CalendarRemovalResult.CHANGED, confirm(false, false))
        val pending = checkNotNull(preview())
        assertEquals(CalendarRemovalResult.PENDING_VERIFICATION, confirm(null, false, pending))
        assertEquals(CalendarRemovalResult.NOT_SUBMITTED, confirm(true, true, pending))
        assertEquals(0, verificationCalls)
        assertEquals(CalendarRemovalResult.PENDING_VERIFICATION, confirm(true, false))
        assertEquals(CalendarRemovalResult.VERIFIED_REMOVED, confirm(true, true))
        assertEquals(2, verificationCalls)
    }

    @Test
    fun aVerifiedSingleMutationLeavesAnotherAccountAndWeekIntact() {
        val otherAccount = receipt.copy(key = key.copy(accountNamespace = Uuid.random().toString()))
        val otherWeek = receipt.copy(key = key.copy(uid = Uuid.random().toString()))
        val events = mutableListOf(receipt, otherAccount, otherWeek)
        val view = checkNotNull(preview())
        val result = view.confirm(true, 1, owner, term, true, 90, one, events::remove) { target ->
            events.none { it.key == target.key }
        }
        assertEquals(CalendarRemovalResult.VERIFIED_REMOVED, result)
        assertEquals(listOf(otherAccount, otherWeek), events)
    }
}
