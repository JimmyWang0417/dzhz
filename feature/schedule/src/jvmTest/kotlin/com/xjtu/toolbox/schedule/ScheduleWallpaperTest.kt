package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.fillMaxSize
import com.xjtu.toolbox.schedule.ScheduleWallpaper.drawSchedule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScheduleWallpaperTest {
    private fun course(name: String, start: Int, end: Int, day: Int = 1) =
        CourseItem(courseName = name, weekBits = "10", dayOfWeek = day, startSection = start, endSection = end)

    @Test fun weekDayAndEveningFiltersKeepTheOriginalEightSectionMinimum() {
        val morning = course("A", 1, 2)
        val evening = course("B", 9, 10)
        val weekend = course("C", 1, 2, 6)
        val list = listOf(morning, morning.copy(location = "另一来源"), evening, weekend, course("D", 1, 2, 0))
        val all = ScheduleWallpaper.grid(list, 1, WallpaperOptions())
        assertEquals(7, all.days)
        assertEquals(10, all.lastSection)
        assertEquals(listOf(morning, evening, weekend), all.shown)
        val work = ScheduleWallpaper.grid(list, 1, WallpaperOptions(weekdaysOnly = true, daytimeOnly = true))
        assertEquals(5, work.days)
        assertEquals(8, work.lastSection)
        assertEquals(listOf(morning), work.shown)
        assertTrue(ScheduleWallpaper.grid(list, 2, WallpaperOptions()).shown.isEmpty())
    }

    @Test fun separateMinuteSlotsAndLateAgendasAreNotLost() {
        val first = course("读书", 1, 1).copy(courseType = "日程", courseCode = "${CUSTOM_COURSE_CODE_PREFIX}1",
            startMinuteOfDay = 480, endMinuteOfDay = 490)
        val second = first.copy(courseCode = "${CUSTOM_COURSE_CODE_PREFIX}2", startMinuteOfDay = 500, endMinuteOfDay = 510)
        val late = first.copy(courseCode = "${CUSTOM_COURSE_CODE_PREFIX}3", startSection = 12, endSection = 12,
            startMinuteOfDay = 1370, endMinuteOfDay = 1440)
        val items = listOf(first, first, second, late)
        val all = ScheduleWallpaper.grid(items, 1, WallpaperOptions())
        assertEquals(12, all.lastSection)
        assertEquals(listOf(first, second, late), all.shown)
        assertEquals(listOf(first, second),
            ScheduleWallpaper.grid(items, 1, WallpaperOptions(daytimeOnly = true)).shown)
    }

    @Test fun transitiveOverlapsReuseLanesAndResetForEachDay() {
        val items = listOf(course("A", 1, 2), course("B", 2, 3), course("C", 3, 4),
            course("D", 5, 6), course("E", 1, 3, 2))
        val placed = ScheduleWallpaper.lanesOf(items, 8)
        assertEquals(items, placed.map { it.first })
        assertEquals(listOf(0, 1, 0, 0, 0), placed.map { it.second })
        assertEquals(listOf(2, 2, 2, 1, 1), placed.map { it.third })
    }

    @OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
    @Test fun allThemesRenderWithTextAndOverlapsAtPhoneSize() {
        val lessons = listOf(course("合成课程甲", 1, 3).copy(location = "教学楼甲"),
            course("合成课程乙", 2, 4), course("周末课程", 9, 10, 7))
        val colors = courseColorMap(termCourseColorNames(lessons), useSavedColors = false)
        javax.swing.SwingUtilities.invokeAndWait {
            for (theme in WallpaperTheme.entries) {
                val scene = androidx.compose.ui.ImageComposeScene(390, 844, androidx.compose.ui.unit.Density(2f)) {
                    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
                    androidx.compose.foundation.Canvas(androidx.compose.ui.Modifier.fillMaxSize()) {
                        drawSchedule(lessons, 1, WallpaperOptions(theme), 0xff0055cc.toInt(), colors, measurer)
                    }
                }
                try {
                    scene.render(0L).use { image ->
                        org.jetbrains.skia.Bitmap.makeFromImage(image).use { bitmap ->
                            val start = bitmap.getColor(2, 0)
                            assertEquals(255, start ushr 24)
                            assertTrue(start != bitmap.getColor(2, 843))
                            assertTrue(bitmap.getColor(10, 345) != bitmap.getColor(195, 345))
                        }
                        val out = java.io.File("build/reports/layout/wallpaper-$theme.png")
                        out.parentFile.mkdirs()
                        out.writeBytes(checkNotNull(image.encodeToData()).use { it.bytes })
                    }
                } finally { scene.close() }
            }
        }
    }
}
