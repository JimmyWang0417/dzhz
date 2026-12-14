package com.xjtu.toolbox.home

import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.nav.AppRoute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HomeCardTintTest {

    @Test
    fun `glass cards are tinted too`() {
        for (dark in listOf(false, true)) {
            val glass = homeCardTintSpec(dark = dark, glass = true)
            assertTrue(glass.tintBottomAlpha > glass.tintTopAlpha)
            assertTrue(glass.tintTopAlpha > 0f)
            assertTrue(glass.watermarkAlpha > 0f)
        }
    }

    @Test
    fun `solid cards get a faint tint gradient`() {
        for (dark in listOf(false, true)) {
            val solid = homeCardTintSpec(dark = dark, glass = false)
            assertTrue(solid.tintBottomAlpha > solid.tintTopAlpha)
            assertTrue(solid.tintBottomAlpha <= 0.2f)
        }
    }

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

    @Test
    fun `watermark size adapts across classic and all tile spans`() {
        assertEquals(30f, homeCardWatermarkSizeDp(widthDp = 160f, heightDp = 60f))

        val oneByOne = homeCardWatermarkSizeDp(widthDp = 76f, heightDp = 76f)
        assertEquals(oneByOne, homeCardWatermarkSizeDp(widthDp = 160f, heightDp = 76f))
        assertEquals(oneByOne, homeCardWatermarkSizeDp(widthDp = 76f, heightDp = 160f))
        assertEquals(38f, oneByOne)

        assertEquals(64f, homeCardWatermarkSizeDp(widthDp = 160f, heightDp = 160f))
        assertEquals(64f, homeCardWatermarkSizeDp(widthDp = 328f, heightDp = 244f))

        assertEquals(36f, homeCardWatermarkSizeDp(widthDp = 0f, heightDp = 76f))
    }
}
