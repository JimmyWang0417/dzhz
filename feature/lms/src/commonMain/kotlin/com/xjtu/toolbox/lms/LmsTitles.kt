package com.xjtu.toolbox.lms

import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.lms.l10n.LmsStrings
import kotlinx.datetime.LocalDate

/**
 * 活动标题的本地精简（只改显示，不动数据）。学堂自动生成的标题把课名、日期、时间段全写进去，
 * 卡片下面那行又写一遍：`核物理导论 中3-2306 2026-06-18 15:30:00-16:20:00`、`2026-06-15-核物理导论`。
 *
 * 规则：去掉课名、去掉日期、时间段去掉秒；剩下的几段用「·」连起来。
 * 去完什么都不剩（只有课名和日期的直播），按日期和类型起名：`6 月 15 日直播`。
 * 什么都没去掉的标题原样返回（老师自己起的名字不碰）。
 */
internal fun lmsShortTitle(title: String, courseName: String, typeLabel: String): String {
    val original = title.trim()
    var t = original
    val date = DATE.find(t)
    val name = courseName.trim()
    if (name.length >= 2) t = t.replace(name, " ")
    t = TIME_RANGE.replace(t) { m -> " ${m.groupValues[1]}–${m.groupValues[2]} " }
    t = DATE.replace(t, " ")
    val parts = t.split(WHITESPACE).map { it.trim(*TRIM) }.filter { it.isNotEmpty() }
    val shortened = parts.joinToString(" · ")
    if (shortened.replace(" · ", " ") == original.replace(WHITESPACE, " ")) return original
    if (shortened.isNotEmpty()) return shortened
    val (_, month, day) = date?.destructured ?: return original
    val m = month.toInt()
    val d = day.toInt()
    val lang = AppLocale.current
    val dateLabel = if (lang == ResolvedLanguage.ZH_CN) {
        "$m 月 $d 日" // l10n-ignore
    } else {
        L10nFormat.monthDay(LocalDate(2000, m, d), lang)
    }
    return LmsStrings.of(lang).shortTitleDateType(dateLabel, typeLabel)
}

private val DATE = Regex("""(\d{4})[-/.年](\d{1,2})[-/.月](\d{1,2})日?""") // l10n-ignore
private val TIME_RANGE = Regex("""(\d{1,2}:\d{2})(?::\d{2})?\s*[-~–—至]\s*(\d{1,2}:\d{2})(?::\d{2})?""") // l10n-ignore
private val WHITESPACE = Regex("""\s+""")
private val TRIM = charArrayOf('-', '_', '·', '|', ':', '：', ',', '，', '、', '/', ' ') // l10n-ignore

/** 标题拆出来的几块：日期（月、日）、时间段，以及去掉课名和日期后剩下的（教室之类）。 */
internal data class LmsTitleParts(val month: Int?, val day: Int?, val range: String?, val rest: String)

internal fun lmsTitleParts(title: String, courseName: String): LmsTitleParts {
    var t = title.trim()
    val date = DATE.find(t)
    val name = courseName.trim()
    if (name.length >= 2) t = t.replace(name, " ")
    val range = TIME_RANGE.find(t)?.let { "${it.groupValues[1]}–${it.groupValues[2]}" }
    t = TIME_RANGE.replace(t, " ")
    t = DATE.replace(t, " ")
    val rest = t.split(WHITESPACE).map { it.trim(*TRIM) }.filter { it.isNotEmpty() }.joinToString(" · ")
    return LmsTitleParts(date?.groupValues?.get(2)?.toInt(), date?.groupValues?.get(3)?.toInt(), range, rest)
}
