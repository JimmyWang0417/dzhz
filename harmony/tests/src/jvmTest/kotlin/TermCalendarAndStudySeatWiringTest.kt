package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.agent.PidaiDeferredPayload
import com.xjtu.toolbox.emptyroom.StudySeat
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.LibraryReminderDeadline
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.schedule.CalendarSyncBatchPlan
import com.xjtu.toolbox.schedule.CalendarSyncChange
import com.xjtu.toolbox.schedule.CalendarSyncDestination
import com.xjtu.toolbox.schedule.CalendarSyncFields
import com.xjtu.toolbox.schedule.CalendarSyncKey
import com.xjtu.toolbox.schedule.CalendarSyncRemoval
import com.xjtu.toolbox.schedule.CalendarSyncSnapshot
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TermCalendarAndStudySeatWiringTest {
    private val namespace = "11111111-1111-4111-8111-111111111111"
    private val uidA = "22222222-2222-4222-8222-222222222222"
    private val uidB = "33333333-3333-4333-8333-333333333333"
    private val term = "2026-2027-1"
    private val dest = CalendarSyncDestination(displayName = "岱宗盒子课表", calendarId = 7L)
    private val sampleFields = CalendarSyncFields(
        title = "高等数学",
        location = "主楼A-101",
        description = "张老师",
        startMs = 1_760_000_000_000L,
        endMs = 1_760_003_600_000L,
    )

    private fun fakeDigest(input: String): String {
        var h1 = -3750763034362895579L
        var h2 = 0x517cc1b727220a95L
        for (ch in input) {
            h1 = (h1 xor ch.code.toLong()) * 1099511628211L
            val saltedCode = ch.code.toLong() + 31L
            h2 = (h2 xor saltedCode) * 1099511628211L
        }
        return (h1.toULong().toString(16).padStart(16, '0') +
            h2.toULong().toString(16).padStart(16, '0')).repeat(2)
    }

    @Test
    fun calendarPolicyAllowsSelfCreatedChangesAndRejectsTimetableOrDeletions() {
        val selfKey = CalendarSyncKey(namespace, term, uidA, CalendarSyncKey.SOURCE)
        val timetableKey = CalendarSyncKey(namespace, term, uidB, CalendarSyncKey.TIMETABLE)
        val selfChange = CalendarSyncChange(selfKey, sampleFields, destination = dest)
        val timetableChange = CalendarSyncChange(timetableKey, sampleFields, destination = dest)
        val removal = CalendarSyncRemoval(selfKey, CalendarSyncSnapshot(11L, sampleFields), dest)

        assertNull(HarmonyTermCalendarPolicy.rejectUnsupportedChanges(listOf(selfChange)))
        assertEquals(7L, HarmonyTermCalendarPolicy.confirmedCalendarId(selfChange))
        assertNull(HarmonyTermCalendarPolicy.confirmedCalendarId(selfChange.copy(destination = dest.copy(calendarId = null))))

        assertEquals(
            HarmonyTermCalendarPolicy.UNSUPPORTED_TIMETABLE_WRITE_MESSAGE,
            HarmonyTermCalendarPolicy.rejectUnsupportedChanges(listOf(timetableChange)),
        )
        assertEquals(
            HarmonyTermCalendarPolicy.UNSUPPORTED_TIMETABLE_WRITE_MESSAGE,
            HarmonyTermCalendarPolicy.rejectUnsupportedPlan(
                CalendarSyncBatchPlan(dest, listOf(selfChange, timetableChange), emptyList(), 0, 0),
            ),
        )
        assertEquals(
            HarmonyTermCalendarPolicy.UNSUPPORTED_DELETE_MESSAGE,
            HarmonyTermCalendarPolicy.rejectUnsupportedPlan(
                CalendarSyncBatchPlan(dest, listOf(selfChange), listOf(removal), 0, 0),
            ),
        )
        assertNull(
            HarmonyTermCalendarPolicy.rejectUnsupportedPlan(
                CalendarSyncBatchPlan(dest, listOf(selfChange), emptyList(), 0, 0),
            ),
        )
    }

    @Test
    fun studySeatReminderMergesIntoLocalReminderSnapshotWithoutTouchingWorkIds() {
        val reservedWorkIds = buildSet {
            addAll(NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL).map { it.id })
            add(3)
            addAll(CampusWatch.entries.map { it.taskId })
            addAll(LibraryReminderDeadline.ids)
            add(PidaiDeferredPayload.WORK_ID)
            add(WebDavAutoSyncWork.WORK_ID)
        }
        assertEquals(setOf(1, 2, 3, 4, 5, 6, 7, 10, 11, 12, 13, 20, 21), reservedWorkIds)
        assertTrue(StudySeatReminderPlan.BASE_SLOT_ID in StudySeatReminderPlan.MIN_SLOT_ID..StudySeatReminderPlan.MAX_SLOT_ID)
        assertEquals("xjtu://empty_room", StudySeatReminderPlan.CLICK_URI)

        val todoPayload = buildJsonArray {
            addJsonObject {
                put("id", StudySeatReminderPlan.BASE_SLOT_ID)
                put("key", fakeDigest("todo-1"))
                put("deadlineMs", 1_760_000_000_000L)
                put("title", "待办：高数作业")
                put("text", "截止今晚")
                put("clickUri", "xjtu://inbox")
                put("delivered", false)
            }
        }.toString()
        val now = LocalDateTime(2026, 12, 25, 9, 0)
        val seat = StudySeat(
            room = "主楼A-101",
            date = "2026-12-25",
            scheduleKnown = true,
            untilMinute = 10 * 60,
            remind = true,
            reminded = false,
        )

        val merged = StudySeatReminderPlan.mergeSnapshot(
            todoPayloadJson = todoPayload,
            account = "2210000001",
            seat = seat,
            now = now,
            deliveredKeys = emptySet(),
            digest = ::fakeDigest,
        )
        val items = Json.parseToJsonElement(merged.payload).jsonArray
        assertEquals(2, items.size)
        val seatSlot = assertNotNull(merged.seatSlotId)
        assertNotEquals(StudySeatReminderPlan.BASE_SLOT_ID, seatSlot)
        assertTrue(seatSlot in StudySeatReminderPlan.MIN_SLOT_ID..StudySeatReminderPlan.MAX_SLOT_ID)

        val seatJson = items.last().jsonObject
        assertEquals("主楼A-101 10:00 有课", seatJson["title"]?.jsonPrimitive?.content)
        assertEquals("还有 10 分钟", seatJson["text"]?.jsonPrimitive?.content)
        assertEquals("xjtu://empty_room", seatJson["clickUri"]?.jsonPrimitive?.content)
        assertEquals(campusEpochMsOf(LocalDateTime(2026, 12, 25, 9, 50)), seatJson["deadlineMs"]?.jsonPrimitive?.content?.toLong())
        assertEquals(64, seatJson["key"]?.jsonPrimitive?.content?.length)
        assertFalse(seatJson["delivered"]?.jsonPrimitive?.content.toBoolean())

        // Countdown text remains stable as time advances before the scheduled reminder fires.
        val laterMerged = StudySeatReminderPlan.mergeSnapshot(
            todoPayloadJson = "[]",
            account = "2210000001",
            seat = seat,
            now = LocalDateTime(2026, 12, 25, 9, 25),
            deliveredKeys = emptySet(),
            digest = ::fakeDigest,
        )
        assertEquals(merged.entry?.text, laterMerged.entry?.text)
        assertEquals(merged.entry?.deadlineMs, laterMerged.entry?.deadlineMs)

        // Delivery confirmation strips only the StudySeat slot and triggers the callback once.
        var deliveredCount = 0
        val stripped = StudySeatReminderPlan.stripSeatSlot(
            resultJson = """{"delivered":[${StudySeatReminderPlan.BASE_SLOT_ID},$seatSlot],"retry":false}""",
            seatSlotId = seatSlot,
            onSeatDelivered = { deliveredCount++ },
        )
        assertEquals(1, deliveredCount)
        val remaining = Json.parseToJsonElement(stripped).jsonObject["delivered"]!!.jsonArray
        assertEquals(listOf(StudySeatReminderPlan.BASE_SLOT_ID), remaining.map { it.jsonPrimitive.int })
    }

    @Test
    fun studySeatReminderOmitsDemoDisabledTooLateExpiredAndKeepsDeliveredUntilClassStart() {
        val now = LocalDateTime(2026, 12, 25, 9, 55)
        val seat = StudySeat("主楼A-101", "2026-12-25", scheduleKnown = true, untilMinute = 10 * 60, remind = true)
        val key = StudySeatReminderPlan.identityKey("2210000001", seat, ::fakeDigest)

        assertNull(StudySeatReminderPlan.entryFor(DEMO_ACCOUNT_ID, seat, now, emptySet(), emptySet(), ::fakeDigest))
        assertNull(StudySeatReminderPlan.entryFor("2210000001", seat.copy(remind = false), now, emptySet(), emptySet(), ::fakeDigest))
        assertNull(StudySeatReminderPlan.entryFor("2210000001", seat.copy(untilMinute = null), now, emptySet(), emptySet(), ::fakeDigest))
        assertNull(StudySeatReminderPlan.entryFor("2210000001", seat.copy(reminded = true), now, emptySet(), emptySet(), ::fakeDigest))
        assertNull(
            StudySeatReminderPlan.entryFor(
                "2210000001",
                seat,
                LocalDateTime(2026, 12, 25, 10, 0),
                setOf(key),
                emptySet(),
                ::fakeDigest,
            ),
        )

        val kept = assertNotNull(
            StudySeatReminderPlan.entryFor("2210000001", seat.copy(reminded = true), now, setOf(key), emptySet(), ::fakeDigest),
        )
        assertTrue(kept.delivered)
        assertEquals("还有 5 分钟", kept.text)
        assertEquals(
            campusEpochMsOf(LocalDateTime(2026, 12, 25, 10, 0)),
            StudySeatReminderPlan.nextWakeMs(kept, seat.copy(reminded = true), now),
        )
    }
}
