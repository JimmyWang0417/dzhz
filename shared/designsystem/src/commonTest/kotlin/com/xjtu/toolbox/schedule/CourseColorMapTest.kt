package com.xjtu.toolbox.schedule

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** [courseColorMap] 的分配规则。 */
class CourseColorMapTest {

    private val names = listOf("高等数学", "大学物理", "线性代数", "大学英语", "程序设计", "思想道德与法治", "工程图学")

    @Test
    fun `同一批课程的默认色互不相同`() {
        val map = courseColorMap(names)
        assertEquals(names.size, map.values.toSet().size)
    }

    @Test
    fun `结果与输入顺序无关`() {
        assertEquals(courseColorMap(names), courseColorMap(names.reversed()))
    }

    @Test
    fun `没有撞色时和单门课的默认色一致`() {
        // 单独一门课不会撞色：思源学堂只认识单门课，取到的必须与课表同色
        for (n in names) assertEquals(defaultCourseColor(n), courseColorMap(listOf(n)).getValue(n))
    }

    @Test
    fun `超过色板数量才允许重复`() {
        val many = (1..COURSE_COLORS.size + 3).map { "课程$it" }
        val map = courseColorMap(many)
        assertEquals(many.size, map.size)
        assertTrue(map.values.toSet().size == COURSE_COLORS.size)
    }

    /** 用户改过的色优先于默认色 —— 这一条正是 `courseColorMap` 要读存储的原因。 */
    @Test
    fun `用户改过的颜色优先`() {
        val name = "改色优先专用课-20261006"
        val custom = Color(0xFF123456)
        CourseColors.set(name, custom)
        try {
            assertEquals(custom, courseColorMap(listOf(name, "大学物理")).getValue(name))
            // 改色不占默认色板的空位：其它课的分配不受影响
            assertEquals(courseColorMap(listOf("大学物理")).getValue("大学物理"),
                courseColorMap(listOf(name, "大学物理")).getValue("大学物理"))
        } finally {
            CourseColors.set(name, null)
        }
    }
}

/** [termCourseColorNames]：课表页和桌面课表卡片的配色输入是同一批课名（#966）。 */
class TermCourseColorNamesTest {
    @Test
    fun `整段落在假期里的课也算进配色输入，课表页按假期滤过的列表不影响配色`() {
        val start = kotlinx.datetime.LocalDate(2026, 9, 7)
        val regular = listOf("高等数学", "大学物理", "线性代数").map {
            CourseItem(courseName = it, weekBits = "1".repeat(18), dayOfWeek = 1, startSection = 1, endSection = 2)
        }
        // 只在第 4 周周三上一次，那天正好放假：课表页过滤后这门课整个没了，桌面卡片读的缓存里还有
        val holidayOnly = CourseItem(courseName = "国庆调课", weekBits = "0001", dayOfWeek = 3, startSection = 1, endSection = 2)
        val all = regular + holidayOnly
        val filtered = ScheduleCache.filterByHolidays(all, start, mapOf(TermWeeks.dateOf(start, 4, 3) to "国庆"))
        assertTrue(filtered.none { it.courseName == "国庆调课" }, "前提：按假期过滤会把这门课整个去掉")

        val names = termCourseColorNames(all)
        assertTrue("国庆调课" in names)
        // 重复条目、顺序都不影响
        assertEquals(names, termCourseColorNames(all.reversed() + all))
    }
}
