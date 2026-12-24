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
    fun schoolLinksAndOfficialServicesHaveTheirOwnAccents() {
        // 学校链接走亮青（#24F0EA）系、官方服务走紫（#5D4EA8）系：浅色下都够暗能读，深色下提亮；两者互不相同、也不再落到默认 Slate
        for (dark in listOf(false, true)) {
            val cyan = serviceColor("school_links", dark)
            val violet = serviceColor("official_services", dark)
            assertTrue(cyan != violet, "dark=$dark")
            assertTrue(cyan != serviceColor("unknown_key", dark), "dark=$dark")
            assertTrue(violet != serviceColor("unknown_key", dark), "dark=$dark")
            for (color in listOf(cyan, violet)) for (surface in surfaces(dark)) assertContrast(color, surface)
        }
        assertTrue(serviceColor("school_links", true).luminance() > serviceColor("school_links", false).luminance())
        assertTrue(serviceColor("official_services", true).luminance() > serviceColor("official_services", false).luminance())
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
