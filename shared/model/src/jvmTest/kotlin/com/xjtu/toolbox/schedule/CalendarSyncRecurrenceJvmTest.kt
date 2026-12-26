package com.xjtu.toolbox.schedule

import java.util.UUID
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 用实际课次 UID 和持久化快照走整学期同步，只用内存替代系统日历。 */
class CalendarSyncRecurrenceJvmTest {
    private val owner = "recurrence-test-" + UUID.randomUUID()
    private val term = "2026-2027-1"
    private val destination = CalendarSyncDestination("岱宗盒子课表", 7, "app", isAppOwned = true)
    private val calendar = mutableMapOf<CalendarSyncKey, List<CalendarSyncSnapshot>>()
    private val lecture = CourseItem(
        courseName = "高等数学", courseCode = "MATH01", teacher = "李老师", location = "教一楼",
        dayOfWeek = 1, startSection = 1, endSection = 2, weekBits = "11111",
    )

    @AfterTest
    fun cleanUp() = CalendarSyncIds.clearAccount(owner)

    private fun slots(vararg courses: CourseItem) = CalendarSyncIds.termTimetable(
        courses.toList(), owner, term, LocalDate(2026, 9, 7), totalWeeks = 5,
    ) { true }

    private fun managed() = CalendarSyncStateStore.readManagedSnapshots(owner, term, 7)

    private fun plan(
        desired: Map<CalendarSyncKey, CalendarSyncFields>,
        protectedKeys: Set<CalendarSyncKey> = emptySet(),
    ) = buildTermSyncPlan(destination, desired, calendar, managed(), protectedKeys, recurrenceAccountId = owner)

    private fun commit(desired: Map<CalendarSyncKey, CalendarSyncFields>, plan: CalendarSyncBatchPlan) {
        CalendarSyncStateStore.prepareSnapshots(owner, 7, desired, plan)
        plan.removals.forEach { calendar.remove(it.key) }
        var nextId = (calendar.values.maxOfOrNull { it.single().eventId } ?: 0L) + 1
        for (change in plan.changes) {
            calendar[change.key] = listOf(CalendarSyncSnapshot(change.previous?.eventId ?: nextId++, change.fields))
        }
        CalendarSyncStateStore.recordCommitted(owner, 7, plan.changes, plan.removals)
    }

    @Test
    fun weeklyAndAlternatingSeriesReuseFirstSlotAndResyncWithoutLosingRules() {
        val lab = lecture.copy(courseCode = "LAB", courseName = "实验", dayOfWeek = 2, weekBits = "10101")
        val desired = slots(lecture, lab)
        assertEquals(8, desired.size)
        val first = plan(desired)
        val expected = desired.entries.take(2).associate { (key, fields) ->
            val rule = if (fields.title == "实验") CalendarSyncRecurrence(2, 3) else CalendarSyncRecurrence(1, 5)
            key to fields.copy(recurrence = rule)
        }
        assertEquals(expected, first.changes.associate { it.key to it.fields })
        assertEquals(2, first.insertCount)
        commit(desired, first)

        val again = slots(lab, lecture)
        val second = plan(again)
        assertFalse(second.hasMutations)
        assertEquals(0, second.protectedCount)
        commit(again, second)
        assertEquals(expected.mapKeys { it.key.uid }, managed())
    }

    @Test
    fun matchingSeriesRecoversMissingReceiptAndRemindersButNotManualEdits() {
        val desired = slots(lecture)
        val first = plan(desired)
        val change = first.changes.single()
        assertEquals(desired.keys - change.key, first.seriesMembers)
        val event = CalendarSyncSnapshot(1, change.fields, reminders = listOf(10))
        calendar[change.key] = listOf(event)
        val policy = CalendarReminderPolicy(listOf(10), emptyMap())
        fun retry() = buildTermSyncPlan(
            destination, desired, calendar, managed(), reminders = policy, recurrenceAccountId = owner,
        )
        val same = retry()
        assertFalse(same.hasMutations)
        assertEquals(1, same.unchangedCount)
        assertEquals(mapOf(change.key.uid to listOf(10)), same.recoveredReminders)
        assertTrue(plan(desired, setOf(change.key)).protectedCount > 0)
        calendar[change.key] = listOf(event.copy(fields = event.fields.copy(location = "手动改动")))
        assertTrue(retry().protectedCount > 0)
        assertTrue(retry().recoveredReminders.isEmpty())
        calendar[change.key] = listOf(event)
        commit(desired, same)
        assertEquals(change.fields, managed().getValue(change.key.uid))
        val moved = slots(lecture.copy(location = "新教室"))
        assertEquals(1, plan(moved).updateCount)
    }

    @Test
    fun retryAfterMissingReceiptRepairsDroppedAlarmAndReportsForeignAlarms() {
        val desired = slots(lecture)
        val change = plan(desired).changes.single()
        fun retry(actual: List<Int>): CalendarSyncBatchPlan {
            calendar[change.key] = listOf(CalendarSyncSnapshot(1, change.fields, reminders = actual))
            return buildTermSyncPlan(
                destination, desired, calendar, managed(),
                reminders = CalendarReminderPolicy(listOf(10), emptyMap()), recurrenceAccountId = owner,
            )
        }
        val missing = retry(emptyList())
        assertEquals(listOf(10), missing.changes.single().reminders)
        assertEquals(0, missing.preservedReminderCount)
        val different = retry(listOf(30))
        assertFalse(different.hasMutations)
        assertTrue(different.recoveredReminders.isEmpty())
        assertEquals(1, different.preservedReminderCount)
        assertEquals(0, retry(listOf(10)).preservedReminderCount)
    }

    @Test
    fun committedUpdateWithStaleReceiptCanBeRecovered() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val moved = slots(lecture.copy(location = "新教室"))
        val change = plan(moved).changes.single()
        calendar[change.key] = listOf(checkNotNull(change.previous).copy(fields = change.fields))
        val retry = plan(moved)
        assertEquals(1, retry.unchangedCount)
        commit(moved, retry)
        assertEquals(change.fields, managed()[change.key.uid])
        assertEquals(1, plan(desired).updateCount)
    }

    @Test
    fun previousPlannerSeesReceiptsForEveryWeekAfterDowngrade() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val oldReceipts = snapshotsForOlderReaders(managed(), CalendarSyncIds.timetableSlots(owner, term), term)
        assertEquals(desired.keys.map { it.uid }.toSet(), oldReceipts.keys)
        val legacy = buildTermSyncPlan(destination, desired, emptyMap(), oldReceipts, calendar.keys)
        assertFalse(legacy.hasMutations)
        assertEquals(1, managed().size)
    }

    @Test
    fun externalCalendarAndLegacySingleEventsKeepTheirIndividualSlots() {
        val desired = slots(lecture)
        val external = buildTermSyncPlan(
            destination.copy(isAppOwned = false), desired, emptyMap(), emptyMap(), recurrenceAccountId = owner,
        )
        assertEquals(desired, external.changes.associate { it.key to it.fields })

        // 模拟旧版已同步的五条单次日程。
        val legacy = buildTermSyncPlan(destination, desired, emptyMap(), emptyMap())
        assertEquals(5, legacy.insertCount)
        commit(desired, legacy)
        val next = plan(slots(lecture))
        assertFalse(next.hasMutations)
        assertEquals(5, next.unchangedCount)
    }

    @Test
    fun deletingOrEditingTheSeriesDoesNotRecreateItsRemainingLessons() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val (key, existing) = calendar.entries.single()
        val previous = existing.single()
        fun assertProtected(protectedKeys: Set<CalendarSyncKey> = emptySet()) {
            val next = plan(desired, protectedKeys)
            assertFalse(next.hasMutations)
            assertTrue(next.protectedCount > 0)
        }

        calendar.clear()
        assertProtected()
        assertProtected(setOf(key))
        calendar[key] = listOf(previous.copy(fields = previous.fields.copy(location = "我改的教室")))
        assertProtected()
    }

    @Test
    fun aRoomChangeInTheMiddleSplitsTheSeriesAndOnlyMovesOneOccurrence() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val moved = slots(lecture.copy(weekBits = "11011"), lecture.copy(weekBits = "00100", location = "实验楼"))
        val next = plan(moved)
        commit(moved, next)

        // 展开日历中的所有事件，既不能少掉课次，也不能在调课当周多保留原教室。
        val actual = calendar.values.flatMap { rows ->
            val fields = rows.single().fields
            val recurrence = fields.recurrence ?: return@flatMap listOf(fields)
            List(recurrence.count) { index ->
                val shift = index * recurrence.intervalWeeks * 7 * 86_400_000L
                fields.copy(startMs = fields.startMs + shift, endMs = fields.endMs + shift, recurrence = null)
            }
        }
        assertEquals(moved.values.sortedBy { it.startMs }, actual.sortedBy { it.startMs })
        assertFalse(plan(moved).hasMutations)
    }

    @Test
    fun insertingAnEarlierWeekKeepsExistingSeriesAndItsReminder() {
        val original = slots(lecture.copy(weekBits = "01111"))
        commit(original, plan(original))
        val root = calendar.keys.single()
        calendar[root] = listOf(calendar.getValue(root).single().copy(reminders = listOf(20)))
        val desired = slots(lecture)
        val next = plan(desired)
        assertEquals(1, next.insertCount)
        assertEquals(1, next.unchangedCount)
        assertNull(next.changes.single().fields.recurrence)
        assertTrue(next.removals.isEmpty())
        commit(desired, next)
        assertFalse(plan(desired).hasMutations)
        assertEquals(listOf(20), calendar.getValue(root).single().reminders)
    }

    @Test
    fun unknownExtendedRuleDoesNotBlockOtherCoursesOrCreateDuplicateLessons() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val root = calendar.keys.single()
        val event = calendar.getValue(root).single()
        calendar[root] = listOf(event.copy(fields = event.fields.copy(recurrence = CalendarSyncRecurrence(1, 20))))
        val changed = slots(lecture, lecture.copy(courseCode = "LAB", courseName = "实验", dayOfWeek = 2))
        val next = plan(changed)
        assertEquals("实验", next.changes.single().fields.title)
        assertTrue(next.removals.isEmpty())
    }

    @Test
    fun shorteningTheSeriesToItsFirstLessonClearsTheRuleOnTheSameEvent() {
        val desired = slots(lecture)
        commit(desired, plan(desired))
        val previous = calendar.values.single().single()
        val once = slots(lecture.copy(weekBits = "10000"))
        val next = plan(once)
        val update = next.changes.single()
        assertEquals(previous, update.previous)
        assertEquals(once.keys.single(), update.key)
        assertNull(update.fields.recurrence)
        assertTrue(next.removals.isEmpty())
        commit(once, next)
        assertFalse(plan(once).hasMutations)
    }
}
