package com.xjtu.toolbox.schedule

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

/** 周视图格子的键（[slotKey] / [slotKeys]）：数据刷新后同一门课还是同一个键，不同的课不撞键。 */
class GridSlotKeyTest {

    private fun course(name: String, code: String = "", day: Int = 1, start: Int = 1, end: Int = 2, weeks: String = "1111") =
        CourseItem(courseName = name, courseCode = code, dayOfWeek = day, startSection = start, endSection = end, weekBits = weeks)

    @Test
    fun `同一门课刷新前后键不变，顺序变了也认得出`() {
        val a = course("高等数学", "MATH101", day = 1, start = 1, end = 2)
        val b = course("大学物理", "PHYS101", day = 1, start = 3, end = 4)
        val before = slotKeys(listOf(a, b))
        val after = slotKeys(listOf(b.copy(), a.copy()))
        assertEquals(before[0], after[1])
        assertEquals(before[1], after[0])
    }

    @Test
    fun `同名同时段但课程号、周次或时间不同的是不同的格子`() {
        val base = course("高等数学", "MATH101")
        assertNotEquals(slotKey(base), slotKey(base.copy(courseCode = "MATH102")))
        assertNotEquals(slotKey(base), slotKey(base.copy(weekBits = "0011")))
        assertNotEquals(slotKey(base), slotKey(base.copy(dayOfWeek = 2)))
        assertNotEquals(slotKey(base), slotKey(base.copy(startSection = 3, endSection = 4)))
    }

    @Test
    fun `完全一样的两格也拿到两个不同的键（翻页要求唯一）`() {
        val a = course("高等数学", "MATH101")
        val keys = slotKeys(listOf(a, a.copy()))
        assertEquals(2, keys.toSet().size)
        assertEquals(slotKey(a), keys[0])
    }
}
