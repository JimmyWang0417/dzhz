package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.util.campusEpochMsOf
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScheduleProxyReminderPlanTest {
    private val nowMs = 1_800_000_000_000L
    private fun hexDigest(input: String): String =
        casSha256(input.encodeToByteArray()).toHexString().lowercase()

    @Test fun enforcesWindowLeadFloorSortDedupCapAndDeterministicIds() {
        val events = mutableListOf(
            // Below 60s lead floor
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + 59_999L, "TooSoon", "", hexDigest("soon")),
            // Beyond 72h horizon
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + ScheduleProxyReminderPlan.HORIZON_MS + 1L, "TooFar", "", hexDigest("far")),
            // Invalid clickUri
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + 120_000L, "BadUri", "", hexDigest("baduri"), "https://example.com"),
            // Duplicate key (later should be dropped in favor of earlier)
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + 300_000L, "DupLate", "", hexDigest("dup")),
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + 180_000L, "DupEarly", "", hexDigest("dup")),
        )
        // Add 15 valid events at staggered times
        for (i in 0 until 15) {
            val trigger = nowMs + ScheduleProxyReminderPlan.MIN_LEAD_MS + (15 - i) * 10 * 60_000L
            events.add(ScheduleProxyReminderPlan.ScheduleProxyEvent(trigger, "Event $i", "Room $i", hexDigest("ev-$i")))
        }

        val planned = ScheduleProxyReminderPlan.planProxyReminders(events, nowMs)
        assertEquals(12, planned.size)
        assertEquals((0x810000..0x81000b).toList(), planned.map { it.id })
        assertTrue(planned.all { it.id in ScheduleProxyReminderPlan.PROXY_BASE..ScheduleProxyReminderPlan.PROXY_MAX })
        assertTrue(planned.zipWithNext().all { (a, b) -> a.deadlineMs <= b.deadlineMs })
        assertEquals("DupEarly", planned.first { it.key == hexDigest("dup") }.title)
        assertTrue(planned.none { it.title == "TooSoon" || it.title == "TooFar" || it.title == "BadUri" || it.title == "DupLate" })

        val decoded = Json.parseToJsonElement(ScheduleProxyReminderPlan.encodeProxyReminders(planned)).jsonArray
        assertEquals(12, decoded.size)
        assertEquals(0x810000, decoded[0].jsonObject.getValue("id").jsonPrimitive.int)
        assertEquals(planned[0].deadlineMs, decoded[0].jsonObject.getValue("deadlineMs").jsonPrimitive.long)
    }

    @Test fun emptyInputEncodesEmptyArrayAndExactBoundariesAreIncluded() {
        assertEquals("[]", ScheduleProxyReminderPlan.encodeProxyReminders(ScheduleProxyReminderPlan.planProxyReminders(emptyList(), nowMs)))
        val exact = listOf(
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + ScheduleProxyReminderPlan.MIN_LEAD_MS, "Floor", "", hexDigest("floor")),
            ScheduleProxyReminderPlan.ScheduleProxyEvent(nowMs + ScheduleProxyReminderPlan.HORIZON_MS, "Ceil", "", hexDigest("ceil")),
        )
        val planned = ScheduleProxyReminderPlan.planProxyReminders(exact, nowMs)
        assertEquals(listOf("Floor", "Ceil"), planned.map { it.title })
        assertEquals(listOf(0x810000, 0x810001), planned.map { it.id })
    }

    @Test fun convertsUpcomingCoursesAndExamsSkippingHolidaysAndPast() {
        val termStart = LocalDate(2026, 9, 7) // Monday, week 1
        val now = campusEpochMsOf(LocalDateTime(LocalDate(2026, 9, 7), LocalTime(7, 0)))
        val courses = listOf(
            CourseItem(
                courseName = "高等数学",
                location = "主楼A101",
                weekBits = "1",
                dayOfWeek = 1,
                startSection = 1,
                endSection = 2,
                courseCode = "MATH101",
            ),
            // On holiday (day 2)
            CourseItem(
                courseName = "大学物理",
                location = "中二1200",
                weekBits = "1",
                dayOfWeek = 2,
                startSection = 1,
                endSection = 2,
                courseCode = "PHYS101",
            ),
            // User-created agenda on holiday should still remind
            CourseItem(
                courseName = "小组讨论",
                location = "图书馆",
                weekBits = "1",
                dayOfWeek = 2,
                startSection = 3,
                endSection = 4,
                courseCode = "custom_1",
                courseType = "日程",
                startMinuteOfDay = 10 * 60,
                endMinuteOfDay = 11 * 60,
            ),
            // Next week (beyond 72h)
            CourseItem(
                courseName = "下周课",
                weekBits = "01",
                dayOfWeek = 1,
                startSection = 1,
                endSection = 2,
                courseCode = "NEXT",
            ),
        )
        val exams = listOf(
            ExamItem(
                courseName = "线性代数",
                courseCode = "LIN101",
                examDate = "2026-09-09",
                examTime = "14:00-16:00",
                location = "东二101",
                seatNumber = "12",
            ),
            // Past exam
            ExamItem(
                courseName = "已考完",
                courseCode = "OLD",
                examDate = "2026-09-06",
                examTime = "09:00-11:00",
            ),
        )
        val events = ScheduleProxyReminderPlan.eventsFromSchedule(
            courses = courses,
            termStart = termStart,
            exams = exams,
            holidays = setOf(LocalDate(2026, 9, 8)),
            nowMs = now,
            digest = ::hexDigest,
        )
        val planned = ScheduleProxyReminderPlan.planProxyReminders(events, now)
        assertEquals(listOf("上课提醒 · 高等数学", "日程提醒 · 小组讨论"), planned.take(2).map { it.title })
        assertTrue(planned.all { it.key.matches(Regex("^[a-f0-9]{64}$")) })
        val examAlerts = planned.drop(2)
        val date = LocalDate(2026, 9, 9)
        assertEquals(listOf(
            campusEpochMsOf(LocalDateTime(LocalDate(2026, 9, 8), LocalTime(20, 0))),
            campusEpochMsOf(LocalDateTime(date, LocalTime(13, 0))),
        ), examAlerts.map { it.deadlineMs })
        assertTrue(examAlerts.all { it.title.contains("线性代数") && it.text.contains("12") })
        val early = campusEpochMsOf(LocalDateTime(LocalDate(2026, 9, 6), LocalTime(8, 0)))
        val rings = ScheduleProxyReminderPlan.eventsFromSchedule(emptyList(), null, exams.take(1), emptySet(), early, ::hexDigest)
        // At 08:00 three days out, the one-hour alert is still 77 hours away.
        val firstAlert = early + 3_600_000L
        assertEquals(listOf(firstAlert, examAlerts.first().deadlineMs), rings.map { it.triggerAtMs })
        assertTrue(rings.all { it.triggerAtMs <= early + ScheduleProxyReminderPlan.HORIZON_MS })
        val acrossRefreshes = (rings.map { it.triggerAtMs } + examAlerts.map { it.deadlineMs }).distinct()
        assertEquals(listOf(firstAlert) + examAlerts.map { it.deadlineMs }, acrossRefreshes)
    }
}
