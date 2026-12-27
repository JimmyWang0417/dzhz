package com.xjtu.toolbox.home

import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class HomeCardTintTest {

    @Test
    fun `built-in routes never share a color`() {
        val keys = listOf(
            AppRoute.SchoolCourse.id, AppRoute.WebVpnConverter.id,
            AppRoute.SsActivity.id, AppRoute.Match.id,
            AppRoute.JwappScore.id, AppRoute.Community.id,
        )
        for (dark in listOf(false, true)) {
            assertEquals(keys.size, keys.map { homeCardVividColor(it, Color.Gray, dark) }.toSet().size)
        }
    }

    @Test
    fun `academic and study groups match real AppRoute ids and avoid color clashes`() {
        val fallback = Color.Gray
        val academicKeys = listOf(
            AppRoute.Schedule.id,
            AppRoute.Lms().id,
            AppRoute.SchoolCourse.id,
            AppRoute.Attendance.id,
            AppRoute.JwappScore.id,
            AppRoute.Judge.id,
            AppRoute.DegreeProgress.id,
            AppRoute.Transcript.id,
        )
        val studyKeys = listOf(
            AppRoute.EmptyRoom.id,
            AppRoute.Jiaocai.id,
            AppRoute.Jiaocai1.id,
            AppRoute.Library.id,
            AppRoute.Zyxf.id,
        )
        for (dark in listOf(false, true)) {
            val academicColors = academicKeys.map { homeCardVividColor(it, fallback, dark) }
            assertEquals(academicKeys.size, academicColors.toSet().size, "教务与课程组内不应撞色 (dark=$dark)")
            // 确认考勤、WebVPN 命中了色板而非回落到 fallback
            assertNotEquals(fallback, homeCardVividColor(AppRoute.Attendance.id, fallback, dark))
            assertNotEquals(fallback, homeCardVividColor(AppRoute.WebVpnConverter.id, fallback, dark))

            val studyColors = studyKeys.map { homeCardVividColor(it, fallback, dark) }
            assertEquals(studyKeys.size, studyColors.toSet().size, "资料与自习组内不应撞色 (dark=$dark)")
        }
    }

    @Test
    fun `plugin declared icon colors are preserved instead of overwritten`() {
        val customRed = Color(0xFFE53935)
        assertEquals(customRed, homeCardVividColor("plugin-web/demo", customRed, dark = false))
        assertEquals(customRed, homeCardVividColor("plugin/demo/main", customRed, dark = false))
    }
}
