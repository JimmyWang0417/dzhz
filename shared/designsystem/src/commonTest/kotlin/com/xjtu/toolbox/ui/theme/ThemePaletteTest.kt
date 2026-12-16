package com.xjtu.toolbox.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ThemePaletteTest {
    @Test
    fun semanticForegroundsHaveReadableContrastOnPagesAndBadges() {
        for (dark in listOf(false, true)) {
            val colors = SemanticColors.forTheme(dark)
            for (role in listOf(colors.success, colors.warning, colors.danger, colors.info)) {
                assertContrast(role.foreground, role.container)
                for (surface in surfaces(dark)) assertContrast(role.foreground, surface)
            }
        }
    }

    @Test
    fun serviceAccentsUseEightGroupsAndLightenInDarkTheme() {
        // Each built-in color group, plus both plugin fallback routes.
        val routes = listOf(
            "schedule", "school_course", "campus_card", "jwapp_score", "jiaocai",
            "library", "faculty", "notification", "plugin/abc/main", "plugin-web/abc",
        )
        for (dark in listOf(false, true)) {
            val colors = routes.map { serviceColor(it, dark) }
            assertEquals(8, colors.toSet().size)
            for (color in colors) {
                for (surface in surfaces(dark)) assertContrast(color, surface)
            }
        }
        for (route in routes) {
            assertTrue(serviceColor(route, true).luminance() > serviceColor(route, false).luminance(), route)
        }
    }

    @Test
    fun manifestOverridesKeepTheirExactColor() {
        assertEquals(Color(0xFF2F7CFF), serviceColorOverride(" #2f7cff "))
        assertNull(serviceColorOverride("#xyzxyz"))
        assertNull(serviceColorOverride(""))
        // toLongOrNull(16) 会放过带符号的写法，插件清单里写错了也不能当成一个颜色
        assertNull(serviceColorOverride("+12345"))
        assertNull(serviceColorOverride("-12345"))
    }

    private fun surfaces(dark: Boolean): List<Color> =
        if (dark) listOf(Color(0xFF121212), Color(0xFF242424))
        else listOf(Color(0xFFF0F1F2), Color.White)

    private fun assertContrast(foreground: Color, background: Color) {
        val fg = foreground.luminance()
        val bg = background.luminance()
        val ratio = (maxOf(fg, bg) + 0.05f) / (minOf(fg, bg) + 0.05f)
        assertTrue(ratio >= 4.5f, "Contrast $ratio for $foreground on $background")
    }
}
