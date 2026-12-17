package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.WaterType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * 按周次取考勤（周视图角标、课程详情、今日已上课）。
 *
 * 2026-12-17 的反馈：同一时间排了两节课时，一节迟到或缺勤，课表上另一节本来正常的考勤也显示成
 * 迟到或缺勤。成因是索引只按「周次 + 星期 + 节次」一格存一条，同格留「更坏」的那条，取的时候不认课。
 */
class AttendanceSlotMarksTest {

    // 2026-11-17 是周二，学校算第 6 周
    private fun rec(name: String, code: String, status: WaterType, startTime: Int = 3) = AttendanceWaterRecord(
        sbh = "$name-$startTime-$status", startTime = startTime, endTime = startTime + 1,
        week = 6, date = "2026-11-17", courseName = name, courseCode = code, status = status,
    )

    private fun course(name: String, code: String) =
        CourseItem(courseName = name, courseCode = code, dayOfWeek = 2, startSection = 3, endSection = 4)

    @Test
    fun `同一时间两门课各认各的考勤`() {
        val marks = attendanceMarksOf(
            listOf(
                rec("形势与政策", "MARX100101-03", WaterType.LATE),
                rec("大学英语", "ENGL100201-12", WaterType.NORMAL),
            ),
        )
        assertEquals(WaterType.LATE, marks.statusOf(6, 2, 3, "形势与政策", "MARX100101-03"))
        assertEquals(WaterType.NORMAL, marks.statusOf(6, 2, 3, "大学英语", "ENGL100201-12"), "不能被另一门的迟到盖掉")
        assertEquals(WaterType.NORMAL, marks.recordOn(course("大学英语", "ENGL100201-12"), 6)?.status)
        assertEquals(WaterType.LATE, marks.recordOn(course("形势与政策", "MARX100101-03"), 6)?.status)
    }

    @Test
    fun `同一时间别的课有记录、这门课没有，就不标`() {
        val marks = attendanceMarksOf(listOf(rec("形势与政策", "MARX100101-03", WaterType.ABSENCE)))
        assertNull(marks.statusOf(6, 2, 3, "大学英语", "ENGL100201-12"))
        assertNull(marks.recordOn(course("自己加的日程", "custom-1"), 6), "自建日程不该带上同一时间课程的考勤")
    }

    @Test
    fun `同一门课重复上报取更坏的那条`() {
        val marks = attendanceMarksOf(
            listOf(
                rec("大学英语", "ENGL100201-12", WaterType.NORMAL),
                rec("大学英语", "ENGL100201-12", WaterType.ABSENCE),
            ),
        )
        assertEquals(WaterType.ABSENCE, marks.statusOf(6, 2, 3, "大学英语", "ENGL100201-12"))
    }

    @Test
    fun `不给课名和课程号时取这一格里最坏的一条`() {
        val marks = attendanceMarksOf(
            listOf(
                rec("形势与政策", "MARX100101-03", WaterType.LATE),
                rec("大学英语", "ENGL100201-12", WaterType.NORMAL),
            ),
        )
        assertEquals(WaterType.LATE, marks.statusOf(6, 2, 3))
    }

    @Test
    fun `没有课程号、课名写法不一时：一格只有一条就认，有好几条不认`() {
        // 网页端课表不带课程号，只能比课名；考勤那边课名带班号
        val single = attendanceMarksOf(listOf(rec("大学英语（3）-12班", "ENGL100201-12", WaterType.LATE)))
        assertEquals(WaterType.LATE, single.statusOf(6, 2, 3, "大学英语（3）", ""))
        val two = attendanceMarksOf(
            listOf(
                rec("大学英语（3）-12班", "ENGL100201-12", WaterType.LATE),
                rec("形势与政策", "MARX100101-03", WaterType.NORMAL),
            ),
        )
        assertNull(two.statusOf(6, 2, 3, "大学英语（3）", ""), "一格好几条时认不出就不给，免得安错")
    }

    @Test
    fun `两边都有课程号且对不上时不兜底`() {
        val marks = attendanceMarksOf(listOf(rec("大学英语", "ENGL100201-12", WaterType.LATE)))
        assertNull(marks.statusOf(6, 2, 3, "英语听说", "ENGL200301-01"))
        assertNull(marks.statusOf(6, 2, 3, "", "ENGL200301-01"), "课名为空时也不能认成别的课")
    }

    @Test
    fun `同名不同课程号是两门课，各认各的`() {
        val marks = attendanceMarksOf(
            listOf(
                rec("大学英语", "ENGL100201-12", WaterType.NORMAL),
                rec("大学英语", "ENGL200301-01", WaterType.ABSENCE),
            ),
        )
        assertEquals(WaterType.NORMAL, marks.statusOf(6, 2, 3, "大学英语", "ENGL100201-12"))
        assertEquals(WaterType.ABSENCE, marks.statusOf(6, 2, 3, "大学英语", "ENGL200301-01"))
        assertEquals(WaterType.NORMAL, marks.recordAt("2026-11-17", 3, 4, "大学英语", "ENGL100201-12")?.status)
        assertEquals(WaterType.ABSENCE, marks.recordAt("2026-11-17", 3, 4, "大学英语", "ENGL200301-01")?.status)
    }
}
