package com.xjtu.toolbox.widget.smart

import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.TermAgenda
import com.xjtu.toolbox.widget.WidgetCourse
import com.xjtu.toolbox.widget.smart.SwipeReminderRules.Verdict
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SwipeReminderRulesTest {
    @BeforeTest
    fun setUpLocale() { AppLocale.overrideForTest(ResolvedLanguage.ZH_CN) }

    @AfterTest
    fun tearDownLocale() { AppLocale.overrideForTest(null) }

    /** 周四。 */
    private val day = LocalDate(2026, 12, 24)
    private val termStart = LocalDate(2026, 9, 14)

    private fun course(code: String, from: Int, to: Int, name: String = "高等数学") =
        CourseItem(courseName = name, weekBits = "1".repeat(20), dayOfWeek = 4, startSection = from, endSection = to, courseCode = code)

    private fun agenda(vararg courses: CourseItem, start: LocalDate? = termStart, holidays: Map<LocalDate, String> = emptyMap(), synced: Boolean = true) =
        TermAgenda("2026-2027-1", courses.toList(), start, totalWeeks = 20, holidays = holidays, synced = synced)

    private fun blocks(agenda: TermAgenda, date: LocalDate = day, exams: List<WidgetCourse> = emptyList()) =
        SwipeReminderRules.blocksOn(agenda, date, exams)

    private fun exam(start: Int, end: Int) = WidgetCourse("线性代数", "", start, end, 0, isExam = true)

    /** 5–6 节，冬季 14:00–15:50。 */
    private val block = blocks(agenda(course("MATH1", 5, 6))).single()
    private val askAt = 15 * 60 + 40

    private fun swipe(time: String, effective: Boolean = true) = AttendanceStream("1", "主楼A-101", time, effective)
    private fun record(date: String, status: WaterType = WaterType.NORMAL, code: String = "MATH1", from: Int = 5, to: Int = 6) =
        AttendanceWaterRecord(startTime = from, endTime = to, courseName = "高等数学", courseCode = code, status = status, date = date)

    /** 上周这门课刷过卡、记了正常。 */
    private val lastWeekSwipe = swipe("2026-12-17 13:55:10")
    private val lastWeekRecord = record("2026-12-17")

    private fun judge(
        streams: List<AttendanceStream>? = listOf(lastWeekSwipe),
        records: List<AttendanceWaterRecord>? = listOf(lastWeekRecord),
        now: Int = askAt,
    ) = SwipeReminderRules.judge(block, now, streams, records)

    @Test
    fun `连上几节合成一次，按最后一节的下课时间`() {
        val merged = blocks(agenda(course("MATH1", 1, 2), course("MATH1", 3, 4))).single()
        assertEquals(1 to 4, merged.startSection to merged.endSection)
        assertEquals(8 * 60 to 12 * 60, merged.startMinute to merged.endMinute)
        assertEquals(11 * 60 + 50, merged.askMinute(retried = false))
        assertEquals(11 * 60 + 55, merged.askMinute(retried = true))
    }

    @Test
    fun `隔着午休的、不同的课分开算`() {
        assertEquals(listOf(12 * 60, 15 * 60 + 50), blocks(agenda(course("MATH1", 3, 4), course("MATH1", 5, 6))).map { it.endMinute })
        assertEquals(2, blocks(agenda(course("MATH1", 1, 2), course("PHYS1", 3, 4))).size)
        // 隔一节的也不连
        assertEquals(2, blocks(agenda(course("MATH1", 1, 1), course("MATH1", 3, 4))).size)
    }

    @Test
    fun `最后一节和夏季作息`() {
        assertEquals(22 * 60, blocks(agenda(course("MATH1", 11, 11))).single().endMinute)
        val june = LocalDate(2027, 6, 10)
        val summer = blocks(agenda(course("MATH1", 5, 6), start = LocalDate(2027, 3, 1)), june).single()
        assertEquals(16 * 60 + 20, summer.endMinute)
    }

    @Test
    fun `放假、学期外、算不出周次、没同步、自建日程都不看`() {
        val math = course("MATH1", 5, 6)
        assertTrue(blocks(agenda(math, holidays = mapOf(day to "元旦"))).isEmpty())
        assertTrue(blocks(agenda(math, start = LocalDate(2026, 3, 2))).isEmpty())
        assertTrue(blocks(agenda(math, start = null)).isEmpty())
        assertTrue(blocks(agenda(math, synced = false)).isEmpty())
        assertTrue(blocks(agenda(course("custom_1", 5, 6))).isEmpty())
        assertTrue(blocks(agenda(course("", 5, 6))).isEmpty())
    }

    @Test
    fun `假期表里没有今年的就当分不清`() {
        val old = setOf(LocalDate(2026, 1, 1), LocalDate(2026, 10, 1))
        assertTrue(SwipeReminderRules.coversYear(old, day))
        assertTrue(!SwipeReminderRules.coversYear(old, LocalDate(2027, 1, 1)))
        assertTrue(!SwipeReminderRules.coversYear(emptySet(), day))
    }

    @Test
    fun `和考试撞上的不看`() {
        val math = agenda(course("MATH1", 5, 6))
        assertTrue(blocks(math, exams = listOf(exam(14 * 60 + 30, 16 * 60 + 30))).isEmpty())
        // 没写结束时间按两小时算；时间待定的整天都不看
        assertTrue(blocks(math, exams = listOf(exam(13 * 60, 13 * 60))).isEmpty())
        assertTrue(blocks(math, exams = listOf(exam(24 * 60, 24 * 60))).isEmpty())
        assertEquals(1, blocks(math, exams = listOf(exam(8 * 60, 10 * 60))).size)
    }

    @Test
    fun `学校明确答了没有刷卡才提醒`() {
        assertEquals(Verdict.REMIND, judge())
        assertEquals("高等数学还没查到刷卡记录" to "15:50 下课，下课前可以找老师看看", SwipeReminderRules.text(block))
    }

    @Test
    fun `查询失败不提醒`() {
        assertEquals(Verdict.UNKNOWN, judge(streams = null))
        assertEquals(Verdict.UNKNOWN, judge(records = null))
        // 返回了但时间认不出：不能当成没刷
        assertEquals(Verdict.UNKNOWN, judge(streams = listOf(lastWeekSwipe, swipe("2026-12-24 --"))))
        assertEquals(Verdict.UNKNOWN, judge(streams = listOf(lastWeekSwipe, swipe(""))))
        assertEquals(Verdict.REMIND, judge(streams = listOf(lastWeekSwipe, swipe("2026-12-10 --"))))
    }

    @Test
    fun `刷上了就不提醒，无效的刷卡也不说没查到`() {
        assertEquals(Verdict.SWIPED, judge(streams = listOf(swipe("2026-12-24 13:40:00"))))
        assertEquals(Verdict.SWIPED, judge(streams = listOf(swipe("2026-12-24 15:30:00")), records = null))
        assertEquals(Verdict.SWIPED, judge(streams = listOf(swipe("2026-12-24 14:01:00", effective = false))))
        // 上午那门课的刷卡不算
        assertEquals(Verdict.REMIND, judge(streams = listOf(lastWeekSwipe, swipe("2026-12-24 09:58:00"))))
    }

    @Test
    fun `今天已有记录的不提醒，请假和补录都在内`() {
        listOf(WaterType.LEAVE, WaterType.NORMAL, WaterType.ABSENCE, WaterType.UNKNOWN).forEach {
            assertEquals(Verdict.RECORDED, judge(records = listOf(lastWeekRecord, record("2026-12-24", it))), it.name)
        }
        assertEquals(Verdict.REMIND, judge(records = listOf(lastWeekRecord, record("2026-12-24", code = "PHYS1", from = 1, to = 2))))
    }

    @Test
    fun `看不出是刷卡考勤的课不提醒`() {
        assertEquals(Verdict.NOT_TRACKED, judge(records = emptyList()))
        assertEquals(Verdict.NOT_TRACKED, judge(records = listOf(record("2026-12-17", code = "PHYS1"))))
        assertEquals(Verdict.NOT_TRACKED, judge(records = listOf(record("2026-12-17", WaterType.ABSENCE))))
        // 记了正常但当时没有刷卡：靠别的方式考勤
        assertEquals(Verdict.NOT_TRACKED, judge(streams = emptyList()))
    }

    @Test
    fun `已经下课就不发`() {
        assertEquals(Verdict.REMIND, judge(now = 15 * 60 + 49))
        assertEquals(Verdict.TOO_LATE, judge(now = 15 * 60 + 50))
    }
}
