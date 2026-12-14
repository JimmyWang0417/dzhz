package com.xjtu.toolbox.attendance

import kotlin.test.Test
import kotlin.test.assertEquals

/** 考勤记录的周次、节次反推。 */
class KqDatesTest {

    @Test
    fun `周次锚到开学那周的周一：周三开学，下周一就是第 2 周`() {
        // 2026-09-16 是周三
        assertEquals(1, KqDates.weekOf("2026-09-16", "2026-09-20"))
        assertEquals(2, KqDates.weekOf("2026-09-16", "2026-09-21"))
        assertEquals(0, KqDates.weekOf("2026-09-16", "2026-09-15"))
    }

    @Test
    fun `下课时刻对下课时间：12 点下课是第 4 节`() {
        assertEquals(4, KqDates.sectionAt("2026-11-10 12:00:00", "2026-11-10", KqDates.SectionEdge.END))
        // 10:55 离第 4 节上课（11:10）更近，按上课时间会多算一节；按下课时间是第 3 节（11:00）
        assertEquals(3, KqDates.sectionAt("10:55", "2026-11-10", KqDates.SectionEdge.END))
    }

    @Test
    fun `作息按记录日期：九月下午两点半上课是夏令时第 5 节，十一月同一时刻不是`() {
        assertEquals(5, KqDates.sectionAt("14:30", "2026-09-10", KqDates.SectionEdge.START))
        assertEquals(5, KqDates.sectionAt("14:00", "2026-11-10", KqDates.SectionEdge.START))
        assertEquals(6, KqDates.sectionAt("16:20", "2026-09-10", KqDates.SectionEdge.END), "夏令时第 6 节 16:20 下课")
    }
}
