package com.xjtu.toolbox.lms

import kotlin.test.Test
import kotlin.test.assertEquals

class LmsShortTitleTest {
    @Test
    fun lessonReplayDropsCourseAndDate() {
        assertEquals("中3-2306 · 15:30–16:20", lmsShortTitle("核物理导论 中3-2306 2026-06-18 15:30:00-16:20:00", "核物理导论", "课堂录播"))
    }

    @Test
    fun liveWithOnlyDateAndCourseIsNamedByDate() {
        assertEquals("6 月 15 日直播", lmsShortTitle("2026-06-15-核物理导论", "核物理导论", "直播"))
    }

    @Test
    fun teacherWrittenTitlesAreKept() {
        assertEquals("第三章 课件", lmsShortTitle("第三章 课件", "核物理导论", "资料"))
        assertEquals("期中作业", lmsShortTitle("期中作业", "核物理导论", "作业"))
    }

    @Test
    fun leadingCourseNameIsDropped() {
        assertEquals("期末复习提纲", lmsShortTitle("核物理导论-期末复习提纲", "核物理导论", "资料"))
    }
}

class LmsTitlePartsTest {
    @Test
    fun lessonTitleSplitsIntoDateRangeAndRoom() {
        assertEquals(
            LmsTitleParts(6, 15, "20:40–21:30", "中3-2306"),
            lmsTitleParts("核物理导论 中3-2306 2026-06-15 20:40:00-21:30:00", "核物理导论"),
        )
    }
}
