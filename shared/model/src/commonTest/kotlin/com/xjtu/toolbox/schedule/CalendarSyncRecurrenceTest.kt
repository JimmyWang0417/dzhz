package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class CalendarSyncRecurrenceTest {
    @Test
    fun generatedRulesRoundTripAndIncludeTheFirstClass() {
        for (interval in 1..2) for (count in 2..53) {
            val recurrence = CalendarSyncRecurrence(interval, count)
            assertEquals("FREQ=WEEKLY;INTERVAL=$interval;COUNT=$count;WKST=MO", recurrence.rule)
            assertEquals(recurrence, CalendarSyncRecurrence.parse(recurrence.rule))
            assertEquals(recurrence, Json.decodeFromString<CalendarSyncRecurrence>(Json.encodeToString(recurrence)))
        }
    }

    @Test
    fun invalidBoundsAndNonCanonicalRulesAreRejected() {
        for (interval in listOf(0, 3)) assertFailsWith<IllegalArgumentException> { CalendarSyncRecurrence(interval, 3) }
        for (count in listOf(1, 54)) assertFailsWith<IllegalArgumentException> { CalendarSyncRecurrence(1, count) }
        val rule = CalendarSyncRecurrence(1, 4).rule
        for (other in listOf(
            "", "RRULE:$rule", "$rule\n", "$rule;BYDAY=MO", "$rule;UNTIL=20261001T000000Z",
            rule.replace("COUNT=4;", ""), rule.replace("INTERVAL=1;", ""), rule.replace(";WKST=MO", ""),
            rule.replace("=MO", "=SU"), rule.replace("WEEKLY", "DAILY"), rule.replace("=1;", "=3;"),
            rule.replace("=4;", "=04;"), rule.replace("=4;", "=1;"), rule.replace("=4;", "=54;"),
            rule.replace("=4;", "=9999999999999;"), rule.replace("=4;", "=4;COUNT=4;"),
        )) assertNull(CalendarSyncRecurrence.parse(other), other)
    }

    private fun entry(
        week: Int,
        code: String = "MATH",
        day: Int = 1,
        section: Int = 1,
        term: String = "2026-2027-1",
    ): Pair<String, CalendarSyncFields> {
        val date = TermWeeks.dateOf(LocalDate(2026, 9, 7), week, day)
        val time = checkNotNull(XjtuTime.getClassTime(section, XjtuTime.isSummerTime(date.month.ordinal + 1)))
        val midnight = date.atStartOfDayIn(CampusTimeZone)
        val start = midnight + (time.start.hour * 60 + time.start.minute).minutes
        val end = midnight + (time.end.hour * 60 + time.end.minute).minutes
        val slot = "class:$term:$week:$day:$section:" + base64UrlEncode("code:$code".encodeToByteArray())
        return slot to CalendarSyncFields("数学", "教一楼", "李老师", start.toEpochMilliseconds(), end.toEpochMilliseconds())
    }

    @Test
    fun weeklyAndAlternateWeeksAreSortedWithoutFillingHolidays() {
        val entries = listOf(12, 5, 2, 9, 1, 7, 13, 17).map { entry(it) }
        val expected = listOf(listOf(1, 2), listOf(5, 7, 9), listOf(12, 13))
        assertEquals(expected.map { weeks -> weeks.map { entry(it).first } }, recurringTimetableSlots(entries))
        val wholeYear = (1..53).map { entry(it) }
        assertEquals(listOf(wholeYear.map { it.first }), recurringTimetableSlots(wholeYear.reversed()))
    }

    @Test
    fun changeInIntervalSplitsTheSeriesWithoutReusingALesson() {
        val entries = listOf(1, 2, 3, 5, 7, 8).map { entry(it) }
        assertEquals(
            listOf(entries.take(3), entries.slice(3..4)).map { group -> group.map { it.first } },
            recurringTimetableSlots(entries),
        )
    }

    @Test
    fun summerAfternoonScheduleSplitsAtOctoberButMorningsDoNot() {
        val afternoons = (2..6).map { entry(it, section = 5) }
        val mornings = (2..6).map { entry(it) }
        assertEquals(
            listOf(afternoons.take(3), afternoons.drop(3)).map { group -> group.map { it.first } },
            recurringTimetableSlots(afternoons),
        )
        assertEquals(listOf(mornings.map { it.first }), recurringTimetableSlots(mornings))
    }

    @Test
    fun everyIdentityAndTimeFieldMustMatch() {
        val first = entry(1)
        val (slot, fields) = entry(2)
        for (other in listOf(
            entry(2, code = "MATH2"), entry(2, term = "2026-2027-2"), entry(2, day = 2).first to fields,
            entry(2, section = 2).first to fields, "event:custom" to fields,
            slot to fields.copy(title = "另一门课"), slot to fields.copy(location = "教二楼"),
            slot to fields.copy(description = "张老师"), slot to fields.copy(startMs = fields.startMs + 1),
            slot to fields.copy(endMs = fields.endMs + 1), slot to entry(3).second,
        )) assertTrue(recurringTimetableSlots(listOf(first, other)).isEmpty(), other.first)
    }
}
