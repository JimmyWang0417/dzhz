package com.xjtu.toolbox.ui.theme

import io.github.dzhz.ui.theme.LocalIsDarkTheme
import io.github.dzhz.ui.theme.SemanticColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private enum class ServiceAccent(val light: Color, val dark: Color) {
    Blue(Color(0xFF2450B2), Color(0xFFA8C3FF)),
    Teal(Color(0xFF08675F), Color(0xFF71D5C7)),
    Green(Color(0xFF25653B), Color(0xFF8CD7A4)),
    Purple(Color(0xFF653E9F), Color(0xFFC7ADFF)),
    Rose(Color(0xFF913B5D), Color(0xFFFFA9C5)),
    Amber(Color(0xFF81500C), Color(0xFFF5C77B)),
    Slate(Color(0xFF465667), Color(0xFFB6C7DA)),
    // 学校链接：亮青（#24F0EA）系的前景色版本——浅色取深青保可读，深色取提亮后的青
    Cyan(Color(0xFF086E6A), Color(0xFF5CF5F0)),
    // 官方服务：紫（#5D4EA8）系
    Violet(Color(0xFF5D4EA8), Color(0xFFA99BE8)),
}

/**
 * 插件页自己声明的颜色（清单里的 `pages[].iconColor`，`#RRGGBB`）。
 * 解析不了就返回 null，调用方退回默认色。和课程配色同一个解析器：只认十六进制字符，
 * 不会把 `"+12345"`、`"-12345"` 这种 `toLongOrNull(16)` 放过的写法当成颜色。
 */
fun serviceColorOverride(hex: String): Color? = com.xjtu.toolbox.schedule.CourseColors.parseHex(hex)

/** 功能入口的分组配色。通知公告使用语义红色。 */
@Composable
fun serviceColor(key: String): Color = serviceColor(key, LocalIsDarkTheme.current)

internal fun serviceColor(key: String, darkTheme: Boolean): Color {
    if (key == "notification") return SemanticColors.forTheme(darkTheme).danger.foreground
    val accent = when {
        key.startsWith("plugin-web/") -> ServiceAccent.Blue
        key.startsWith("plugin/") -> ServiceAccent.Amber
        else -> when (key) {
            "schedule", "empty_room", "lms", "transcript", "yellow_page" -> ServiceAccent.Blue
            "school_course", "iclassface", "payment_code", "school_calendar", "venue", "fitness", "agent" ->
                ServiceAccent.Teal
            "campus_card" -> ServiceAccent.Green
            "jwapp_score", "judge" -> ServiceAccent.Purple
            "jiaocai", "jiaocai1", "schedule_match" -> ServiceAccent.Rose
            "library", "coupon", "community", "games" -> ServiceAccent.Amber
            "school_links" -> ServiceAccent.Cyan
            "official_services" -> ServiceAccent.Violet
            else -> ServiceAccent.Slate
        }
    }
    return if (darkTheme) accent.dark else accent.light
}
