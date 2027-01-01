package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.notification.LibraryReminderDeadline
import com.xjtu.toolbox.notification.NoticePresentation
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.util.campusEpochMsOf
import com.xjtu.toolbox.widget.smart.SwipeReminderRules
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Verdict
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExternalBrowserAndSwipeReminderTest {

    @Test
    fun externalBrowserAllowsOnlyStrictHttpAndHttpsUrls() {
        val allowed = listOf(
            "https://www.xjtu.edu.cn",
            "https://www.xjtu.edu.cn/path?a=1&b=2#frag",
            "http://example.com:8080/test",
            "https://example.com:65535/",
            "HTTP://INTRANET/status",
            "https://medium.com/@author/post",
        )
        allowed.forEach { assertTrue(ExternalBrowserUrl.isAllowed(it), it) }

        val rejected = listOf(
            "",
            "javascript:alert(1)",
            "file:///etc/passwd",
            "ohos://settings",
            "xjtu://schedule",
            "data:text/html,<script>alert(1)</script>",
            "intent://example.com#Intent;scheme=https;end",
            "//evil.com/path",
            "https://user:pass@example.com/",
            "https://user@example.com/",
            "https://example.com:0/",
            "https://example.com:080/",
            "https://example.com:65536/",
            "https://example.com/a b",
            "https://example.com/a\nb",
            "https://example.com/a\\b",
            "https://example.com/\u0000",
            "https://example.com/\u007f",
            "https://example..com/",
            "https://-example.com/",
            "https://example-.com/",
            "https://example.com/" + "a".repeat(ExternalBrowserUrl.MAX_LENGTH),
        )
        rejected.forEach { assertFalse(ExternalBrowserUrl.isAllowed(it), it) }
    }

    @Test
    fun swipeReminderIdsDoNotCollideWithExistingHarmonyWorkOrNotices() {
        val reservedWorkIds = buildSet {
            addAll(NoticeWatchSchedule.tasks(NoticeWatchSchedule.Plan.PERIODIC_AND_INITIAL).map { it.id })
            add(3) // CommunityWatch.ID
            addAll(CampusWatch.entries.map { it.taskId })
            addAll(LibraryReminderDeadline.ids)
            add(com.xjtu.toolbox.agent.PidaiDeferredPayload.WORK_ID)
            add(WebDavAutoSyncWork.WORK_ID)
        }
        assertTrue(SwipeReminderWork.WORK_IDS.none { it in reservedWorkIds })
        assertEquals(SwipeReminderWork.ALT_WORK_ID, SwipeReminderWork.nextWorkId(SwipeReminderWork.WORK_ID))
        assertEquals(SwipeReminderWork.WORK_ID, SwipeReminderWork.nextWorkId(SwipeReminderWork.ALT_WORK_ID))

        val reservedNoticeIds = buildSet {
            add(NoticePresentation.ID)
            add(LibraryReminderDeadline.NOTICE_ID)
            add(com.xjtu.toolbox.notification.DYNAMIC_SCHEDULE_NOTIFICATION_ID)
            addAll(CampusWatch.entries.map { it.noticeId })
            for (i in 0 until com.xjtu.toolbox.agent.PidaiDeferredPayload.MAX_NOTICES) {
                add(com.xjtu.toolbox.agent.PidaiDeferredPayload.NOTICE_ID + i)
            }
        }
        assertFalse(SwipeReminderWork.NOTICE_ID in reservedNoticeIds)
    }

    @Test
    fun swipeReminderAccountGuardsAndSchedulingContract() {
        assertFalse(SwipeReminderWork.isEligibleAccount(null))
        assertFalse(SwipeReminderWork.isEligibleAccount(""))
        assertFalse(SwipeReminderWork.isEligibleAccount("   "))
        assertFalse(SwipeReminderWork.isEligibleAccount(DEMO_ACCOUNT_ID))
        assertTrue(SwipeReminderWork.isEligibleAccount("2203112345"))

        val today = LocalDate(2026, 10, 12) // Monday
        val course = CourseItem(
            courseName = "高等数学",
            courseCode = "MATH1001",
            weekBits = "1".repeat(20),
            dayOfWeek = 1,
            startSection = 1,
            endSection = 2,
        )
        val agenda = TermAgenda("2026-2027-1", listOf(course), today, totalWeeks = 20, synced = true)
        val blocks = SwipeReminderRules.blocksOn(agenda, today, emptyList())
        assertEquals(1, blocks.size)
        val block = blocks.single()

        // First ask at endMinute - 10; retry ask at endMinute - 5.
        val firstAsk = block.askMinute(retried = false)
        assertEquals(firstAsk, SwipeReminderWork.dueBlock(blocks, firstAsk, { false }, { false })?.askMinute(false))
        assertNull(SwipeReminderWork.dueBlock(blocks, firstAsk - 1, { false }, { false }))
        assertNull(SwipeReminderWork.dueBlock(blocks, firstAsk, { true }, { false }))

        val nextMorning = campusEpochMsOf(LocalDateTime(LocalDate(2026, 10, 13), LocalTime(0, 5)))
        assertEquals(nextMorning, SwipeReminderWork.nextAskAtMs(today, firstAsk, blocks, { true }, { false }))

        val expectedFirstAt = campusEpochMsOf(LocalDateTime(today, LocalTime(firstAsk / 60, firstAsk % 60)))
        assertEquals(expectedFirstAt, SwipeReminderWork.nextAskAtMs(today, firstAsk - 5, blocks, { false }, { false }))

        // Fail-closed stillWanted checks.
        val beforeEnd = LocalDateTime(today, LocalTime(firstAsk / 60, firstAsk % 60))
        assertTrue(SwipeReminderWork.stillWanted(block, beforeEnd, "2203112345", "2203112345", true))
        assertFalse(SwipeReminderWork.stillWanted(block, beforeEnd, "2203112345", "other", true))
        assertFalse(SwipeReminderWork.stillWanted(block, beforeEnd, "2203112345", "2203112345", false))
        assertFalse(SwipeReminderWork.stillWanted(block, beforeEnd, DEMO_ACCOUNT_ID, DEMO_ACCOUNT_ID, true))
        assertFalse(SwipeReminderWork.stillWanted(block, LocalDateTime(today, LocalTime(block.endMinute / 60, block.endMinute % 60)), "2203112345", "2203112345", true))

        // Account key scoping for cleanup.
        assertTrue(SwipeReminderWork.belongsToAccount(SwipeReminderWork.seenKey("a1", block), "a1"))
        assertTrue(SwipeReminderWork.belongsToAccount(SwipeReminderWork.triedKey("a1", block), "a1"))
        assertFalse(SwipeReminderWork.belongsToAccount(SwipeReminderWork.seenKey("a10", block), "a1"))

        // Judge integration: prior matched swipe evidence yields REMIND; cached covering swipe skips.
        val priorDay = LocalDate(2026, 10, 5).toString()
        val streams = listOf(AttendanceStream(id = "1", location = "主楼A-101", collectTime = "$priorDay 07:55:00", effective = true))
        val records = listOf(
            AttendanceWaterRecord(courseCode = "MATH1001", date = priorDay, startTime = 1, endTime = 2, status = WaterType.NORMAL),
        )
        assertEquals(Verdict.REMIND, SwipeReminderRules.judge(block, firstAsk, streams, records))
        assertTrue(SwipeReminderWork.shouldSkipFromCachedSwipe(block.startMinute, block))
        assertFalse(SwipeReminderWork.shouldSkipFromCachedSwipe(null, block))

        // Plan JSON matches DeferredSchedule.ets validation.
        val rev = "11111111-2222-3333-4444-555555555555"
        val fg = Json.parseToJsonElement(SwipeReminderWork.encodeForegroundPlan(SwipeReminderWork.WORK_ID, 60_000L, rev)).jsonArray
        assertEquals(2, fg.size)
        assertTrue(fg[0].jsonObject["enabled"]!!.jsonPrimitive.boolean)
        assertEquals(SwipeReminderWork.ALT_WORK_ID, fg[0].jsonObject["successorId"]!!.jsonPrimitive.int)
        assertFalse(fg[1].jsonObject["enabled"]!!.jsonPrimitive.boolean)

        val disabled = Json.parseToJsonElement(SwipeReminderWork.encodeForegroundPlan(null, 0L, null)).jsonArray
        assertTrue(disabled.all { !it.jsonObject["enabled"]!!.jsonPrimitive.boolean })

        val successor = Json.parseToJsonElement(SwipeReminderWork.encodeSuccessorPlan(SwipeReminderWork.ALT_WORK_ID, 30_000L, rev)).jsonArray
        assertEquals(1, successor.size)
        val item = assertNotNull(successor[0].jsonObject)
        assertEquals(SwipeReminderWork.ALT_WORK_ID, item["id"]!!.jsonPrimitive.int)
        assertEquals(SwipeReminderWork.WORK_ID, item["successorId"]!!.jsonPrimitive.int)
        assertTrue(item["enabled"]!!.jsonPrimitive.boolean)
        assertEquals(0, item["interval"]!!.jsonPrimitive.int)
    }
}
