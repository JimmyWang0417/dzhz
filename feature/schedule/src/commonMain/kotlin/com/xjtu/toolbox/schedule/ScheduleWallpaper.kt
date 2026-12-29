package com.xjtu.toolbox.schedule

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.shadow.DropShadowPainter
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import com.xjtu.toolbox.util.WEEKDAY_NAMES_ZH
import kotlin.math.min

private fun alpha(color: Int, a: Int) = (color and 0xffffff) or (a shl 24)

// Match ColorUtils.blendARGB in sRGB, including its truncation to whole channels.
private fun blend(a: Int, b: Int, fraction: Float): Int {
    fun channel(shift: Int) = (((a ushr shift) and 255) * (1 - fraction) +
        ((b ushr shift) and 255) * fraction).toInt() shl shift
    return channel(24) or channel(16) or channel(8) or channel(0)
}

/** 壁纸底色。 */
internal enum class WallpaperTheme { LIGHT, DARK, ACCENT }

internal fun WallpaperTheme.localizedLabel(strings: ScheduleStringsTable = ScheduleStrings.current): String = when (this) {
    WallpaperTheme.LIGHT -> strings.wallpaperThemeLight
    WallpaperTheme.DARK -> strings.wallpaperThemeDark
    WallpaperTheme.ACCENT -> strings.wallpaperThemeAccent
}

/**
 * @param top 课表卡片上沿在屏幕高度上的位置（0–1），默认让开锁屏时钟。
 * @param scale 卡片缩放，1 = 默认大小。
 */
internal data class WallpaperOptions(
    val theme: WallpaperTheme = WallpaperTheme.LIGHT,
    val weekdaysOnly: Boolean = false,
    val daytimeOnly: Boolean = false,
    val top: Float = 0.3f,
    val scale: Float = 1f,
)

/** 一周课表画成整屏壁纸：渐变底上一张圆角卡片，左边节次与钟点，课程色与课表页一致。 */
internal object ScheduleWallpaper {
    private const val DAYTIME_SECTIONS = 8

    internal data class Grid(val days: Int, val lastSection: Int, val shown: List<CourseItem>)

    internal fun grid(courses: List<CourseItem>, week: Int, o: WallpaperOptions): Grid {
        val days = if (o.weekdaysOnly) 5 else 7
        // 教务多来源按课名、节次去重。自建日程可能同名且落在同一节，保留各自的标识和钟点。
        val weekCourses = courses.filter { it.isInWeek(week) && it.dayOfWeek in 1..days }
            .distinctBy {
                if (it.isUserCreated) it else listOf(it.courseName, it.dayOfWeek, it.startSection, it.endSection)
            }
        val lastSection = if (o.daytimeOnly) DAYTIME_SECTIONS
        else {
            val sections = XjtuTime.getAllTimes().size
            maxOf(DAYTIME_SECTIONS, weekCourses.maxOfOrNull {
                // 最后一节之后的自建日程可能落在第 12 格，仍要给它留出位置。
                it.endSection.coerceAtMost(if (it.isUserCreated) MAX_SECTIONS else sections)
            } ?: 0)
        }
        val shown = weekCourses.filter { it.startSection in 1..lastSection }
        return Grid(days, lastSection, shown)
    }

    fun DrawScope.drawSchedule(courses: List<CourseItem>, week: Int, o: WallpaperOptions, accent: Int,
        colors: Map<String, Color>, measurer: TextMeasurer) {
        if (size.isEmpty()) return
        val width = size.width
        val height = size.height
        // All text measurements are in output pixels, independent of system font scale.
        fun layout(value: String, px: Float, bold: Boolean, widthPx: Int = Constraints.Infinity, lines: Int = 1) =
            measurer.measure(value, style = TextStyle(fontSize = px.sp,
                fontWeight = if (bold) FontWeight.Bold else FontWeight.Normal,
                lineHeight = (px * 1.18f).sp),
                overflow = TextOverflow.Ellipsis, maxLines = lines,
                constraints = Constraints(maxWidth = widthPx), density = Density(1f))

        fun label(value: String, x: Float, base: Float, px: Float, color: Int, bold: Boolean = false, anchor: Float = 0.5f) {
            val result = layout(value, px, bold)
            drawText(result, Color(color), Offset(x - result.size.width * anchor, base - result.firstBaseline))
        }

        val u = width / 400f
        val s = o.scale
        val dark = o.theme != WallpaperTheme.LIGHT
        val ink = if (dark) 0xFFF2F4F8.toInt() else 0xFF1C1F26.toInt()
        val sub = alpha(ink, if (dark) 150 else 130)
        // 底色：浅色、深色是两档灰阶渐变；主题色把主题色压暗做渐变，字一律白色
        val (top, bottom) = when (o.theme) {
            WallpaperTheme.LIGHT -> 0xFFE9EEF6.toInt() to 0xFFF7F8FA.toInt()
            WallpaperTheme.DARK -> 0xFF0F1218.toInt() to 0xFF1A1F2A.toInt()
            WallpaperTheme.ACCENT -> blend(accent, 0xFF000000.toInt(), 0.35f) to
                blend(accent, 0xFF000000.toInt(), 0.72f)
        }
        drawRect(Brush.verticalGradient(listOf(Color(top), Color(bottom))))
        val (days, lastSection, shown) = grid(courses, week, o)
        val times = XjtuTime.getAllTimes().toMap()
        // 卡片尺寸：宽度随缩放；默认高度控制在屏高 52% 内，正好落在时钟之下、指纹区之上
        val pad = 14 * u * s
        val cardW = min((width - 32 * u) * s, width - 12 * u)
        val headerH = 40 * u * s
        val dayH = 24 * u * s
        val maxRowH = (height * 0.52f * s - headerH - dayH - pad * 2) / lastSection
        val rowH = min(46 * u * s, maxRowH)
        val cardH = pad * 2 + headerH + dayH + rowH * lastSection
        val left = (width - cardW) / 2
        val cardTop = (o.top * height).coerceIn(12 * u, (height - cardH - 12 * u).coerceAtLeast(12 * u))
        val card = Rect(left, cardTop, left + cardW, cardTop + cardH)
        val radius = 24 * u * s

        val background = when (o.theme) {
            WallpaperTheme.LIGHT -> 0xE6FFFFFF.toInt()
            WallpaperTheme.DARK -> 0x14FFFFFF
            WallpaperTheme.ACCENT -> 0x1FFFFFFF
        }
        if (o.theme == WallpaperTheme.LIGHT) {
            val shadow = DropShadowPainter(RoundedCornerShape(radius),
                Shadow(radius = (18 * u).toDp(), color = Color(0x18000000), offset = DpOffset(0.dp, (6 * u).toDp())))
            translate(card.left, card.top) { with(shadow) { draw(card.size) } }
        }
        drawRoundRect(Color(background), card.topLeft, card.size, CornerRadius(radius))
        val titleBase = card.top + pad + headerH * 0.62f
        val strings = ScheduleStrings.current
        label(strings.wallpaperTitle, card.left + pad, titleBase, 18 * u * s, ink, bold = true, anchor = 0f)
        label(strings.wallpaperSubtitle(shown.size, week.toString()), card.right - pad, titleBase, 12 * u * s, sub, anchor = 1f)

        val timeW = 34 * u * s
        val gridLeft = card.left + pad + timeW
        val gridTop = card.top + pad + headerH + dayH
        val colW = (card.right - pad - gridLeft) / days

        for (d in 0 until days) {
            label(WEEKDAY_NAMES_ZH[d], gridLeft + colW * (d + 0.5f), gridTop - dayH * 0.35f, 11 * u * s, sub)
        }
        for (sec in 1..lastSection) {
            val y = gridTop + rowH * (sec - 1)
            val mid = card.left + pad + timeW / 2
            label("$sec", mid, y + rowH * 0.45f, 11 * u * s, ink, bold = true)
            times[sec]?.let { t ->
                val time = "${t.start.hour}:${t.start.minute.toString().padStart(2, '0')}"
                label(time, mid, y + rowH * 0.45f + 11 * u * s, 8.5f * u * s, sub)
            }
            if (sec > 1) drawLine(Color(alpha(ink, if (sec == 5 || sec == 9) 40 else 16)),
                Offset(gridLeft, y), Offset(card.right - pad, y), u)
        }

        // 课程块：浅色底是课程色的淡底加左侧色条、字用课程色；深色、主题色底上整块加深、字用白色
        val gap = 1.5f * u * s
        val blockR = 8 * u * s
        val stripe = 3 * u * s
        for ((c, lane, lanes) in lanesOf(shown, lastSection)) {
            val color = colors.colorOf(c.courseName).toArgb()
            val end = c.endSection.coerceIn(c.startSection, lastSection)
            val laneW = colW / lanes
            val x0 = gridLeft + colW * (c.dayOfWeek - 1) + laneW * lane
            val r = Rect(
                x0 + gap,
                gridTop + rowH * (c.startSection - 1) + gap,
                x0 + laneW - gap,
                gridTop + rowH * end - gap,
            )
            val block = when (o.theme) {
                WallpaperTheme.LIGHT -> alpha(color, 36)
                WallpaperTheme.DARK -> alpha(color, 150)
                WallpaperTheme.ACCENT -> alpha(blend(color, 0xFFFFFFFF.toInt(), 0.15f), 170)
            }
            drawRoundRect(Color(block), r.topLeft, r.size, CornerRadius(blockR))
            if (o.theme == WallpaperTheme.LIGHT) clipRect(r.left, r.top, r.left + stripe, r.bottom) {
                drawRoundRect(Color(color), r.topLeft, r.size, CornerRadius(blockR))
            }

            val inset = 4 * u * s
            val textW = (r.width - inset * 2 - if (o.theme == WallpaperTheme.LIGHT) stripe else 0f).toInt()
            if (textW <= 0) continue
            val textLeft = r.left + inset + if (o.theme == WallpaperTheme.LIGHT) stripe else 0f
            val nameColor = if (o.theme == WallpaperTheme.LIGHT) blend(color, 0xFF000000.toInt(), 0.15f) else 0xFFFFFFFF.toInt()
            val placeColor = if (o.theme == WallpaperTheme.LIGHT) sub else 0xCCFFFFFF.toInt()

            // 并排的窄块字号小一档
            val narrow = if (lanes > 1) 0.85f else 1f
            val nameSize = 10.5f * u * s * narrow
            val availH = r.height - inset * 2
            val placeSize = 9 * u * s * narrow
            val placeLines = if (c.location.isNotBlank() && availH > nameSize * 3.6f) 2 else 0
            val nameLines = ((availH - placeLines * placeSize * 1.15f) / (nameSize * 1.18f)).toInt().coerceIn(1, 4)
            val title = if (c.isAgenda && c.startMinuteOfDay in 0 until CourseItem.MINUTES_PER_DAY)
                "${com.xjtu.toolbox.util.minuteOfDayText(c.startMinuteOfDay)} ${c.courseName}" else c.courseName
            val name = layout(title, nameSize, true, textW, nameLines)
            drawText(name, Color(nameColor), Offset(textLeft, r.top + inset))
            if (placeLines > 0) {
                val lines = ((availH - name.size.height) / (placeSize * 1.15f)).toInt().coerceIn(0, placeLines)
                if (lines > 0) drawText(layout(c.location, placeSize, false, textW, lines),
                    Color(placeColor), Offset(textLeft, r.top + inset + name.size.height + 2 * u * s))
            }
        }
    }

    /**
     * 同一天时间重叠的课并排画：按重叠的传递闭包分组，组内贪心分道，每道等宽。
     * 返回（课、第几道、这一组共几道）。
     */
    internal fun lanesOf(courses: List<CourseItem>, lastSection: Int): List<Triple<CourseItem, Int, Int>> {
        val out = mutableListOf<Triple<CourseItem, Int, Int>>()
        courses.groupBy { it.dayOfWeek }.values.forEach { day ->
            val sorted = day.sortedWith(compareBy({ it.startSection }, { -it.endSection }))
            var group = mutableListOf<CourseItem>()
            var groupEnd = 0
            fun flush() {
                if (group.isEmpty()) return
                val laneEnds = mutableListOf<Int>()
                val placed = group.map { c ->
                    val i = laneEnds.indexOfFirst { it < c.startSection }
                    val lane = if (i >= 0) i else laneEnds.size.also { laneEnds += 0 }
                    laneEnds[lane] = c.endSection.coerceAtMost(lastSection)
                    c to lane
                }
                placed.forEach { (c, lane) -> out += Triple(c, lane, laneEnds.size) }
                group = mutableListOf()
                groupEnd = 0
            }
            for (c in sorted) {
                if (c.startSection > groupEnd) flush()
                group += c
                groupEnd = maxOf(groupEnd, c.endSection)
            }
            flush()
        }
        return out
    }

}
