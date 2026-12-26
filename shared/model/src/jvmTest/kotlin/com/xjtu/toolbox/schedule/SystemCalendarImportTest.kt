package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** ICS 导入，以及系统日历日程与自建日程之间的换算。 */
class SystemCalendarImportTest {

    private val start = LocalDate(2026, 9, 7) // 周一
    private val end = LocalDate(2027, 1, 17)

    private fun at(text: String) = LocalDateTime.parse(text).toInstant(CampusTimeZone)

    private fun ics(vararg events: String) =
        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" + events.joinToString("") { "BEGIN:VEVENT\r\n$it\r\nEND:VEVENT\r\n" } + "END:VCALENDAR\r\n"

    private fun parse(vararg events: String) = assertNotNull(IcsImport.parse(ics(*events), start, end))

    private fun event(title: String, from: String, to: String, allDay: Boolean = false) =
        SystemCalendarEvent(title, at(from), at(to), allDay)

    @Test
    fun 不是日历文件返回空() = assertNull(IcsImport.parse("hello", start, end))

    @Test
    fun 续行转义时区与闹钟() {
        val e = parse(
            "UID:1\r\nSUMMARY:组会\\, 第一\r\n  次\r\nLOCATION:主楼A\r\nDTSTART:20260908T060000Z\r\nDTEND:20260908T073000Z\r\n" +
                "BEGIN:VALARM\r\nSUMMARY:提醒\r\nDTSTART:20200101T000000\r\nEND:VALARM",
        ).single()
        assertEquals("组会, 第一 次", e.title)
        assertEquals("主楼A", e.location)
        assertEquals(at("2026-09-08T14:00") to at("2026-09-08T15:30"), e.begin to e.end)
    }

    @Test
    fun 每周重复按次数与星期展开并跳过例外() {
        val list = parse(
            "SUMMARY:实验\r\nDTSTART;TZID=Asia/Shanghai:20260909T190000\r\nDURATION:PT2H\r\n" +
                "RRULE:FREQ=WEEKLY;BYDAY=MO,WE;COUNT=4\r\nEXDATE;TZID=Asia/Shanghai:20260914T190000",
        )
        assertEquals(listOf("2026-09-09T19:00", "2026-09-16T19:00", "2026-09-21T19:00").map(::at), list.map { it.begin })
        assertTrue(list.all { it.end - it.begin == kotlin.time.Duration.parse("2h") })
    }

    @Test
    fun 双周重复按指定周首排序并扣除窗口前的次数() {
        fun starts(fromDay: Int, weekStart: String = "") = assertNotNull(
            IcsImport.parse(
                ics("UID:weekly\r\nDTSTART:20260302T090000\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,SU;COUNT=4$weekStart"),
                LocalDate(2026, 3, fromDay),
                LocalDate(2026, 4, 2),
            ),
        ).map { it.begin }
        fun dates(vararg days: Int) = days.map { at("2026-03-${it.toString().padStart(2, '0')}T09:00") }

        assertEquals(dates(2, 15, 16, 29), starts(2, ";WKST=SU"))
        assertEquals(dates(16, 29), starts(16, ";WKST=SU"))
        assertTrue(starts(30, ";WKST=SU").isEmpty())
        assertEquals(dates(2, 8, 16, 22), starts(2))
        assertEquals(dates(16, 22), starts(16, ";WKST=MO"))
    }

    @Test
    fun 改期只替换相同UID的原始场次() {
        val master = "UID:weekly\r\nSUMMARY:组会\r\nDTSTART;TZID=Asia/Shanghai:20260907T140000\r\nRRULE:FREQ=WEEKLY;COUNT=3"
        val list = parse(
            "UID:weekly\r\nSUMMARY:改期\r\nRECURRENCE-ID:20260914T060000Z\r\nDTSTART:20260915T160000",
            master,
            master,
            "UID:other\r\nSUMMARY:另一场会议\r\nDTSTART:20260914T140000",
        )
        assertEquals(
            listOf(
                "组会" to at("2026-09-07T14:00"),
                "另一场会议" to at("2026-09-14T14:00"),
                "改期" to at("2026-09-15T16:00"),
                "组会" to at("2026-09-21T14:00"),
            ),
            list.map { it.title to it.begin },
        )
    }

    @Test
    fun 取消和移出学期的场次仍替换原场次() {
        val list = parse(
            "UID:weekly\r\nDTSTART;VALUE=DATE:20260907\r\nRRULE:FREQ=WEEKLY;COUNT=3",
            "UID:weekly\r\nRECURRENCE-ID;VALUE=DATE:20260914\r\nSTATUS:CANCELLED",
            "UID:weekly\r\nRECURRENCE-ID;VALUE=DATE:20260921\r\nDTSTART;VALUE=DATE:20270301",
        )
        assertEquals(at("2026-09-07T00:00"), list.single().begin)
    }

    @Test
    fun 无效的改期记录保留原场次() {
        val list = parse(
            "UID:weekly\r\nDTSTART:20260907T090000\r\nRRULE:FREQ=WEEKLY;COUNT=2",
            "UID:weekly\r\nRECURRENCE-ID:20260907T090000",
            "UID:weekly\r\nRECURRENCE-ID:20260914T090000\r\nDTSTART:invalid",
        )
        assertEquals(listOf(at("2026-09-07T09:00"), at("2026-09-14T09:00")), list.map { it.begin })
    }

    @Test
    fun 改成全天的有效场次替换原时段() {
        val list = parse(
            "UID:weekly\r\nDTSTART:20260907T090000\r\nRRULE:FREQ=WEEKLY;COUNT=1",
            "UID:weekly\r\nRECURRENCE-ID:20260907T090000\r\nDTSTART;VALUE=DATE:20260908",
        )
        assertEquals(at("2026-09-08T00:00"), list.single().begin)
        assertTrue(list.single().allDay)
    }

    @Test
    fun 排除场次不占窗口内的导入上限() {
        val rule = "DTSTART:20200101T090000\r\nRRULE:FREQ=DAILY\r\nEXDATE;VALUE=DATE:20260907"
        val list = assertNotNull(IcsImport.parse(ics(rule), start, LocalDate(2030, 1, 1)))
        assertEquals(1000, list.size)
        assertEquals(at("2026-09-08T09:00"), list.first().begin)
    }

    @Test
    fun 三年前开始的每日重复仍导入本学期且次数从起始日算() {
        val daily = "DTSTART:20230907T073000\r\nRRULE:FREQ=DAILY"
        val open = parse(daily)
        assertEquals(133, open.size)
        assertEquals(at("2026-09-07T07:30"), open.first().begin)
        assertEquals(at("2027-01-17T07:30"), open.last().begin)
        assertEquals(
            listOf(at("2026-09-07T07:30"), at("2026-09-08T07:30")),
            parse("$daily;COUNT=1098").map { it.begin },
        )
    }

    @Test
    fun 跳到学期时保留双周相位和首日重叠日程() {
        val list = parse("DTSTART:20230910T230000\r\nDURATION:PT2H\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;UNTIL=20260920")
        assertEquals(listOf(at("2026-09-06T23:00"), at("2026-09-20T23:00")), list.map { it.begin })
        assertEquals(at("2026-09-07T01:00"), list.first().end)
    }

    @Test
    fun 仅日期的排除按日程所在时区匹配且可和时刻排除并用() {
        val list = parse(
            "DTSTART;TZID=America/New_York:20260907T220000\r\nRRULE:FREQ=DAILY;COUNT=4\r\n" +
                "EXDATE;VALUE=DATE:20260908,20260910\r\nEXDATE:20260910T020000Z",
        )
        assertEquals(at("2026-09-08T10:00"), list.single().begin)
    }

    @Test
    fun 未指定时区的排除时刻使用导入时区() {
        val list = parse("DTSTART:20260907T010000Z\r\nRRULE:FREQ=DAILY;COUNT=3\r\nEXDATE:20260908T090000")
        assertEquals(listOf(at("2026-09-07T09:00"), at("2026-09-09T09:00")), list.map { it.begin })
    }

    @Test
    fun 跳过窗口前的带星期条件场次仍计入次数() {
        val expected = listOf(at("2026-09-07T09:00"), at("2026-09-09T09:00"))
        val daily = parse("DTSTART:20260824T090000\r\nRRULE:FREQ=DAILY;INTERVAL=2;BYDAY=MO,WE,FR;COUNT=5")
        val weekly = parse("DTSTART:20260812T090000\r\nRRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE;COUNT=5")
        assertEquals(expected, daily.map { it.begin })
        assertEquals(expected, weekly.map { it.begin })
    }

    @Test
    fun 截止日期算在内且学期外的不要() {
        val daily = parse("SUMMARY:早读\r\nDTSTART:20260907T073000\r\nDTEND:20260907T080000\r\nRRULE:FREQ=DAILY;INTERVAL=2;UNTIL=20260911")
        assertEquals(listOf(7, 9, 11), daily.map { (it.begin - at("2026-09-07T07:30")).inWholeDays.toInt() + 7 })
        assertTrue(parse("SUMMARY:旧\r\nDTSTART:20250101T080000\r\nDTEND:20250101T090000").isEmpty())
    }

    @Test
    fun 全天取消和自己导出的() {
        assertTrue(parse("SUMMARY:放假\r\nDTSTART;VALUE=DATE:20261001").single().allDay)
        assertTrue(parse("SUMMARY:取消\r\nSTATUS:CANCELLED\r\nDTSTART:20260908T080000").isEmpty())
        assertTrue(parse("UID:abc@xjtu-toolbox\r\nSUMMARY:课\r\nDTSTART:20260908T080000").isEmpty())
    }

    @Test
    fun 同一格的多次合成一条自建日程() {
        val courses = listOf(
            event("实验", "2026-09-09T19:00", "2026-09-09T21:00"),
            event("实验", "2026-09-16T19:00", "2026-09-16T21:00"),
            event("放假", "2026-10-01T00:00", "2026-10-02T00:00", allDay = true),
            event("跨天", "2026-09-10T22:00", "2026-09-11T02:00"),
        ).toCustomCourses("acc", "2026-2027-1", start, 18)
        val c = courses.single()
        assertEquals(3, c.dayOfWeek)
        assertEquals(19 * 60 to 21 * 60, c.startMinuteOfDay to c.endMinuteOfDay)
        assertEquals(listOf(1, 2), c.toCourseItem().getWeeks())
        assertTrue(c.startSection <= c.endSection)
    }

    @Test
    fun 已存成自建日程的不再显示() {
        val saved = listOf(event("组会", "2026-09-08T14:00", "2026-09-08T15:00")).toCustomCourses("acc", "t", start, 18)
        val events = listOf(
            event("组会", "2026-09-08T14:00", "2026-09-08T15:00"),
            event("组会", "2026-09-15T14:00", "2026-09-15T15:00"),
        )
        assertEquals(listOf(events[1]), events.withoutSaved(saved, start))
    }

    @Test
    fun 总览把每周同一格合在一起并能找回日程() {
        val cal = termCalendar(start, 18, listOf(
            event("健身", "2026-09-08T20:00", "2026-09-08T21:00"),
            event("健身", "2026-09-22T20:00", "2026-09-22T21:00"),
        ))
        val slot = cal.slots.single()
        assertEquals(listOf(1, 3), slot.getWeeks())
        assertEquals(at("2026-09-08T20:00"), cal.events.getValue(slot.courseCode).begin)
        assertTrue(slot.isSystemCalendar)
    }
}
