package com.xjtu.toolbox.liveview

import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.BusTrip
import com.xjtu.toolbox.library.LibraryBookingTimer
import com.xjtu.toolbox.library.LibraryCountdownKind
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.venue.OrderDetail
import com.xjtu.toolbox.venue.OrderInfo
import com.xjtu.toolbox.venue.VenueReminders
import com.xjtu.toolbox.venue.bookings
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CampusLiveActivityPolicyTest {
    private val sampleClass = CampusLiveActivityPolicy.ClassCandidate(
        courseName = "计算机图形学",
        location = "教2楼-西403",
        startMinuteOfDay = 16 * 60 + 10,
        endMinuteOfDay = 18 * 60,
    )

    @Test
    fun hidesForGuestOrOutsideLeadWindow() {
        assertEquals(
            CampusLiveActivityPolicy.Snapshot.None,
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = true,
                nowMinuteOfDay = 16 * 60,
                classes = listOf(sampleClass),
            ),
        )
        assertEquals(
            CampusLiveActivityPolicy.Snapshot.None,
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 15 * 60,
                classes = listOf(sampleClass),
            ),
        )
        assertEquals(
            CampusLiveActivityPolicy.Snapshot.None,
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 18 * 60,
                classes = listOf(sampleClass),
            ),
        )
    }

    @Test
    fun resolvesScheme3PreClassPickupAndInClassProgress() {
        val seq = CampusLiveActivityPolicy.Sequencer()

        val pre = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 15 * 60 + 50,
                classes = listOf(sampleClass),
            ),
        )
        assertEquals(20, pre.remainingMinutes)
        assertFalse(pre.inProgress)

        val prePayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(
            seq.next(pre, nowEpochMs = 1_000_000L),
        ).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PICKUP, prePayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_CRIMSON, prePayload.accentColor)
        assertEquals("上课地点", prePayload.pickupTitle)
        assertEquals("教2楼-西403", prePayload.pickupContent)
        assertEquals("20分", prePayload.badgeText)
        assertEquals(960_000L + 20 * 60_000L, prePayload.countdownEndMs)

        val during = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 16 * 60 + 20,
                classes = listOf(sampleClass),
            ),
        )
        assertEquals(100, during.remainingMinutes)
        assertTrue(during.inProgress)

        val duringPayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(
            seq.next(during, nowEpochMs = 2_800_000L),
        ).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PROGRESS, duringPayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_CRIMSON, duringPayload.accentColor)
        assertEquals(9, duringPayload.progress)
        assertEquals("距下课100分", duringPayload.badgeText)
        assertTrue(duringPayload.content.contains("上课中 · 第9%"))
    }

    @Test
    fun resolvesBackToBackCrossClassroomFlightAndSameRoomPickup() {
        val c1 = CampusLiveActivityPolicy.ClassCandidate(
            courseName = "计算机图形学",
            location = "教2楼-西403",
            startMinuteOfDay = 8 * 60,
            endMinuteOfDay = 9 * 60 + 40,
        )
        val c2DiffRoom = CampusLiveActivityPolicy.ClassCandidate(
            courseName = "操作系统",
            location = "主楼C-204",
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 11 * 60 + 40,
            walkHintText = "步行约 7 分钟",
        )
        val c2SameRoom = CampusLiveActivityPolicy.ClassCandidate(
            courseName = "操作系统",
            location = "教2楼-西403",
            startMinuteOfDay = 10 * 60,
            endMinuteOfDay = 11 * 60 + 40,
        )
        val seq = CampusLiveActivityPolicy.Sequencer()

        // Stage 1: Last 10 minutes of Class 1 previews cross-room transition.
        val lateClass1 = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 9 * 60 + 32,
                classes = listOf(c1, c2DiffRoom),
            ),
        )
        assertEquals("主楼C-204", lateClass1.followingCrossRoomLocation)
        val stage1 = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(lateClass1)).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PROGRESS, stage1.layoutStyle)
        assertTrue(stage1.content.contains("下节需换教室 → 主楼C-204"))
        assertTrue(stage1.content.contains("步行约 7 分钟"))

        // Stage 2: Break triggers amber FlightLayout route card.
        val breakSnap = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 9 * 60 + 42,
                classes = listOf(c1, c2DiffRoom),
            ),
        )
        assertEquals("教2楼-西403", breakSnap.previousLocation)
        val stage2 = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(breakSnap)).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_FLIGHT, stage2.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_AMBER, stage2.accentColor)
        assertEquals("刚结束", stage2.flightFirstTitle)
        assertEquals("教2楼-西403", stage2.flightFirstContent)
        assertEquals("前往教室", stage2.flightLastTitle)
        assertEquals("主楼C-204", stage2.flightLastContent)
        assertEquals("跨楼换教室", stage2.badgeText)
        assertEquals("09:40 下课 · 10:00 上课", stage2.flightAdditionalText)

        // Stage 3: Class 2 start switches back to Scheme 1 crimson ProgressLayout.
        val class2 = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 10 * 60 + 5,
                classes = listOf(c1, c2DiffRoom),
            ),
        )
        val stage3 = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(class2)).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PROGRESS, stage3.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_CRIMSON, stage3.accentColor)
        assertEquals("操作系统", stage3.title)

        // Same-room back-to-back stays calm Pickup without cross-room alert.
        val sameBreak = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(
                isDemoOrGuest = false,
                nowMinuteOfDay = 9 * 60 + 42,
                classes = listOf(c1, c2SameRoom),
            ),
        )
        assertNull(sameBreak.previousLocation)
        assertTrue(sameBreak.sameRoomBackToBack)
        val samePayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(sameBreak)).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PICKUP, samePayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_CRIMSON, samePayload.accentColor)
        assertEquals("原地连堂", samePayload.pickupTitle)
    }

    @Test
    fun supportsAllFourNewCampusScenariosAndExamPrivacy() {
        val seq = CampusLiveActivityPolicy.Sequencer()

        // 1. Library CHECK_IN (Pickup blue) and AWAY (Progress amber)
        val libCheckIn = CampusLiveActivityPolicy.fromLibraryTimer(
            LibraryBookingTimer("A108", "主馆3层", LibraryCountdownKind.CHECK_IN, 2_000_000L, 1_000_000L),
            nowEpochMs = 1_280_000L,
        )!!
        val libInPayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(libCheckIn)).payload
        assertEquals(CampusLiveActivityPolicy.LIBRARY_LIVE_VIEW_ID, libInPayload.id)
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PICKUP, libInPayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_BLUE, libInPayload.accentColor)
        assertEquals("预约座位", libInPayload.pickupTitle)
        assertEquals("主馆3层 · A108", libInPayload.pickupContent)
        assertEquals("xjtu://library", libInPayload.clickUri)

        // External timer without deadline returns null.
        assertNull(
            CampusLiveActivityPolicy.fromLibraryTimer(
                LibraryBookingTimer("A108", "主馆3层", LibraryCountdownKind.CHECK_IN, null, 1_000_000L),
                nowEpochMs = 1_280_000L,
            ),
        )

        val libAway = CampusLiveActivityPolicy.Snapshot.LibrarySeat(
            seatLabel = "A108",
            areaName = "主馆3层",
            mode = CampusLiveActivityPolicy.LibraryMode.AWAY,
            remainingSeconds = 900L,
            totalSeconds = 1800L,
        )
        val libAwayPayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(libAway)).payload
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PROGRESS, libAwayPayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_AMBER, libAwayPayload.accentColor)
        assertEquals(50, libAwayPayload.progress)

        // 2. ShuttleBus (Flight blue)
        val bus = CampusLiveActivityPolicy.Snapshot.ShuttleBus("兴庆校区", "创新港", "17:30", 8)
        val busPayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(bus)).payload
        assertEquals(CampusLiveActivityPolicy.BUS_LIVE_VIEW_ID, busPayload.id)
        assertEquals(CampusLiveActivityPolicy.LAYOUT_FLIGHT, busPayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_BLUE, busPayload.accentColor)
        assertEquals("兴庆校区", busPayload.flightFirstContent)
        assertEquals("创新港", busPayload.flightLastContent)
        assertEquals("xjtu://bus", busPayload.clickUri)

        // 3. UpcomingExam privacy gate
        val examPublic = CampusLiveActivityPolicy.Snapshot.UpcomingExam("数据结构", "主楼C-105", "23", true, 45)
        val examPublicPayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(examPublic)).payload
        assertEquals(CampusLiveActivityPolicy.EXAM_LIVE_VIEW_ID, examPublicPayload.id)
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PICKUP, examPublicPayload.layoutStyle)
        assertEquals("主楼C-105 · 23号座", examPublicPayload.pickupContent)

        val examPrivate = examPublic.copy(showExamPlace = false)
        val examPrivatePayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(examPrivate)).payload
        assertEquals("请进入应用查看考场", examPrivatePayload.pickupContent)
        assertFalse(examPrivatePayload.toString().contains("主楼C-105"))
        assertFalse(examPrivatePayload.toString().contains("23号座"))

        // 4. VenueBooking (Pickup teal)
        val venue = CampusLiveActivityPolicy.Snapshot.VenueBooking("羽毛球场", "5号场", "19:00-20:00", 20)
        val venuePayload = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(venue)).payload
        assertEquals(CampusLiveActivityPolicy.VENUE_LIVE_VIEW_ID, venuePayload.id)
        assertEquals(CampusLiveActivityPolicy.LAYOUT_PICKUP, venuePayload.layoutStyle)
        assertEquals(CampusLiveActivityPolicy.COLOR_TEAL, venuePayload.accentColor)
        assertEquals("羽毛球场 · 5号场", venuePayload.pickupContent)
        assertEquals("xjtu://venue", venuePayload.clickUri)
    }

    @Test
    fun enforcesFullPriorityOrderAndDeduplication() {
        val run = CampusLiveActivityPolicy.Snapshot.SportsRun(122L, "0.42 km", false, progressPercent = 14, paceText = "6'48\"")
        val lib = CampusLiveActivityPolicy.Snapshot.LibrarySeat("A01", "主馆", CampusLiveActivityPolicy.LibraryMode.CHECK_IN, 600L, 1800L)
        val bus = CampusLiveActivityPolicy.BusCandidate("兴庆校区", "创新港", 16 * 60 + 10, "16:10")
        val exam = CampusLiveActivityPolicy.ExamCandidate("高数", "主楼A-101", "12", 16 * 60 + 20)
        val venue = CampusLiveActivityPolicy.VenueCandidate("羽毛球场", "2号场", "16:15-17:15", 16 * 60 + 15, 17 * 60 + 15)

        val now = 16 * 60
        assertEquals(run, CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), run, lib, listOf(bus), listOf(exam), true, listOf(venue)))
        assertEquals(lib, CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), null, lib, listOf(bus), listOf(exam), true, listOf(venue)))
        assertIs<CampusLiveActivityPolicy.Snapshot.ShuttleBus>(
            CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), null, null, listOf(bus), listOf(exam), true, listOf(venue)),
        )
        assertIs<CampusLiveActivityPolicy.Snapshot.UpcomingExam>(
            CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), null, null, emptyList(), listOf(exam), true, listOf(venue)),
        )
        assertIs<CampusLiveActivityPolicy.Snapshot.VenueBooking>(
            CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), null, null, emptyList(), emptyList(), true, listOf(venue)),
        )
        assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(false, now, listOf(sampleClass), null, null, emptyList(), emptyList(), true, emptyList()),
        )

        val seq = CampusLiveActivityPolicy.Sequencer()
        val first = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(
            seq.next(
                CampusLiveActivityPolicy.Snapshot.NextClass("计算机图形学", "教2楼", 970, 1080, 15, false),
                nowEpochMs = 1_000_000L,
            ),
        )
        assertEquals(1, first.payload.sequence)
        assertNull(first.stopId)
        assertEquals("xjtu://schedule", first.payload.clickUri)

        // Same snapshot deduplicates.
        assertEquals(
            CampusLiveActivityPolicy.Sequencer.Update.NoChange,
            seq.next(
                CampusLiveActivityPolicy.Snapshot.NextClass("计算机图形学", "教2楼", 970, 1080, 15, false),
                nowEpochMs = 1_001_000L,
            ),
        )

        // Switching to SportsRun stops the previous class live view ID and bumps sequence.
        val second = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(run))
        assertEquals(2, second.payload.sequence)
        assertEquals(CampusLiveActivityPolicy.CLASS_LIVE_VIEW_ID, second.stopId)
        assertEquals(CampusLiveActivityPolicy.RUN_LIVE_VIEW_ID, second.payload.id)
        assertEquals(CampusLiveActivityPolicy.COLOR_GREEN, second.payload.accentColor)
        assertEquals("xjtu://sports", second.payload.clickUri)

        // Paused SportsRun uses neutral slate color.
        val paused = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(run.copy(paused = true))).payload
        assertEquals(CampusLiveActivityPolicy.COLOR_PAUSED, paused.accentColor)
        assertEquals("已暂停", paused.badgeText)

        // Stopping emits Stop for the active run ID.
        val stop = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Stop>(
            seq.next(CampusLiveActivityPolicy.Snapshot.None),
        )
        assertEquals(CampusLiveActivityPolicy.RUN_LIVE_VIEW_ID, stop.id)
        assertTrue(seq.next(CampusLiveActivityPolicy.Snapshot.None) is CampusLiveActivityPolicy.Sequencer.Update.NoChange)
    }

    @Test
    fun estimatesWalkHintAndConvertsExamsBusesAndVenues() {
        val hint = CampusLiveActivityPolicy.estimateWalkHint("主楼A-403", "梧桐苑")
        assertTrue(hint.startsWith("步行约 ") && hint.endsWith(" 分钟"), "unexpected hint: $hint")
        assertEquals("", CampusLiveActivityPolicy.estimateWalkHint("主楼A-403", "主楼A-403"))
        assertEquals("", CampusLiveActivityPolicy.estimateWalkHint("不存在的楼-101", "主楼A-403"))

        // Auto-populated walk hint during cross-room break without caller-supplied walkHintText.
        val c1 = CampusLiveActivityPolicy.ClassCandidate("高数", "主楼A-403", 8 * 60, 9 * 60 + 40)
        val c2 = CampusLiveActivityPolicy.ClassCandidate("英语", "东1东-303", 10 * 60, 11 * 60 + 40)
        val breakSnap = assertIs<CampusLiveActivityPolicy.Snapshot.NextClass>(
            CampusLiveActivityPolicy.resolve(false, 9 * 60 + 45, listOf(c1, c2)),
        )
        assertTrue(breakSnap.walkHintText.startsWith("步行约 "), "expected auto walk hint, got '${breakSnap.walkHintText}'")

        val today = LocalDate(2026, 6, 15)
        val examCandidates = CampusLiveActivityPolicy.examsFromSchedule(
            listOf(
                ExamItem(
                    courseName = "数据结构",
                    examDate = "2026-06-15",
                    examTime = "14:30-16:30",
                    location = "主楼C-105",
                    seatNumber = "23",
                ),
            ),
            today,
        )
        assertEquals(1, examCandidates.size)
        val resolvedExam = assertIs<CampusLiveActivityPolicy.Snapshot.UpcomingExam>(
            CampusLiveActivityPolicy.resolve(false, 14 * 60, emptyList(), exams = examCandidates, showExamPlace = false),
        )
        assertEquals(30, resolvedExam.remainingMinutes)
        assertFalse(resolvedExam.showExamPlace)

        val busReminder = BusTrip(
            date = today,
            run = BusRun(
                lineName = "兴庆-创新港班车",
                time = "17:30",
                category = "创新港班车",
                seats = 45,
                usedSeats = 12,
                plate = "陕A12345",
                from = "兴庆校区",
                to = "创新港",
                stops = emptyList(),
            ),
            aheadMinutes = 15,
        ).reminder()!!
        val busCandidates = CampusLiveActivityPolicy.busesFromTimedReminders(
            listOf(busReminder),
            today = today,
            nowEpochMs = busReminder.until - 10 * 60_000L,
        )
        assertEquals(1, busCandidates.size)
        assertEquals("兴庆校区", busCandidates[0].origin)
        assertEquals("创新港", busCandidates[0].destination)
        assertEquals("17:30", busCandidates[0].departureTimeText)

        val order = OrderInfo(
            orderId = "o1",
            status = 1,
            createdAt = "",
            price = 0.0,
            details = listOf(
                OrderDetail(
                    date = "2026-06-15",
                    timeSlot = "19:00-20:00",
                    areaName = "5号场",
                    price = 10.0,
                    serviceId = "1",
                    serviceName = "羽毛球场",
                ),
            ),
        )
        val venueReminder = VenueReminders.reminderOf(listOf(order).bookings().single())
        val venueCandidates = CampusLiveActivityPolicy.venuesFromTimedReminders(
            listOf(venueReminder),
            today = today,
            nowEpochMs = venueReminder.until - 20 * 60_000L,
        )
        assertEquals(1, venueCandidates.size)
        assertEquals("羽毛球场", venueCandidates[0].venueName)
        assertEquals("5号场", venueCandidates[0].courtLabel)
    }

    @Test
    fun minuteAlignmentAndChangingDetailsUpdateExistingCards() {
        val seq = CampusLiveActivityPolicy.Sequencer()
        val course = CampusLiveActivityPolicy.Snapshot.NextClass("数学", "A", 480, 580, 1, false)
        val first = assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(course, 119_999L))
        assertEquals(120_000L, first.payload.countdownEndMs)
        assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(course.copy(timeRangeText = "08:00–09:40")))
        val seat = CampusLiveActivityPolicy.Snapshot.LibrarySeat("A", "B", CampusLiveActivityPolicy.LibraryMode.AWAY, 61, 1800)
        seq.next(seat)
        assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(seat.copy(remainingSeconds = 60)))
        assertIs<CampusLiveActivityPolicy.Sequencer.Update.Publish>(seq.next(seat.copy(remainingSeconds = 60, totalSeconds = 3600)))
        assertEquals("", CampusLiveActivityPolicy.estimateWalkHint("主楼C-104", "主楼C-204"))
    }

    @Test
    fun lastMinuteAndNextDayReservationsKeepTheirRealStart() {
        val today = LocalDate(2026, 12, 31)
        val midnight = LocalDate(2027, 1, 1).atStartOfDayIn(com.xjtu.toolbox.util.CampusTimeZone).toEpochMilliseconds()
        val events = listOf(-1, 10).map { offset ->
            val start = midnight + offset * 60_000L
            com.xjtu.toolbox.notification.TimedReminder("id", "球场", "1号场", start - 1_800_000L, start, "venue")
        }
        val venues = CampusLiveActivityPolicy.venuesFromTimedReminders(events, today, midnight - 600_000L)
        assertEquals(listOf(1439, 1450), venues.map { it.startMinuteOfDay })
        assertTrue(venues.all { it.endMinuteOfDay > it.startMinuteOfDay })
        assertEquals("00:10 入场", venues.last().slotText)
    }
}
