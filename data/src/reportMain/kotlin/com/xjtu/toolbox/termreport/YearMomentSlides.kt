// l10n-ignore-file — 生成中文手账文档的 HTML 模板，正文与历史手账使用相同语言。
package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

// ── 那一刻：离校返校、节日留校、最晚的一夜、写给你 ─────────────────

private fun seasonOf(d: LocalDate) = SeasonKey.entries.first { d.monthNumber in it.months }

/** 插进季节之间的那几页：日期 → 页面，按日期排。 */
internal fun YearReport.momentSlides(): List<Pair<LocalDate, String>> = buildList {
    trips.forEach { add(it.leaveDate to tripSlide(it)) }
    // 除夕和春节挨着，合成一页；中秋另一页
    stays.groupBy { seasonOf(it.date) }.values.forEach { add(it.first().date to staySlide(it)) }
    lateNight?.let { add(it.date to nightSlide(it)) }
}.sortedBy { it.first }

/** 离校与返校：走之前最后一笔、回来第一顿。 */
private fun YearReport.tripSlide(t: Trip): String {
    val (from, to, accent) = seasonColors(seasonOf(t.leaveDate))
    val backPlace = t.backPlace.ifBlank { t.back.substringAfter("在", "") }
    val isFav = backPlace.isNotBlank() && card?.topCanteen?.first == backPlace
    val closing = when {
        t.backMeal && backPlace.isNotBlank() && isFav -> "隔了 ${t.days} 天，回来第一顿还是${backPlace}，果然还是这口"
        t.backMeal && backPlace.isNotBlank() -> "隔了 ${t.days} 天，回来第一顿还是${backPlace}，一进门就还是熟悉的味道"
        backPlace.isNotBlank() -> "隔了 ${t.days} 天，回来第一站是${backPlace}"
        else -> "隔了 ${t.days} 天，终于又回到这里"
    }
    return slide("${t.label}离校", from, to, accent, null) {
        raw(ReportScene.trip())
        lead("plane", "${t.label}，你离开学校")
        count(t.days.toLong(), 72, suf = "天")
        raw(buildString {
            append("<ol class=\"yr-trip\">")
            append("<li style=\"--i:0\"><b>${t.leaveDate.dot()}</b><span>走之前最后一笔</span><p>${esc(t.leave)}</p></li>")
            append("<li style=\"--i:1\"><b>${t.backDate.dot()}</b><span>${if (t.backMeal) "回来第一顿" else "回来第一笔"}</span><p>${esc(t.back)}</p></li>")
            append("</ol>")
        })
        quote(closing)
    }
}

/** 留在学校的节日：除夕、春节一页，中秋一页。 */
private fun YearReport.staySlide(list: List<StayDay>): String {
    val autumn = list.all { it.name == "中秋" }
    val ate = list.any { it.ateAtCanteen }
    val (from, to, accent) = seasonColors(seasonOf(list.first().date))
    val names = list.joinToString("和") { it.name }
    return slide("${names}在学校", from, to, accent, null) {
        raw(ReportScene.festival(moon = autumn))
        lead("bowl", "$names，你在学校")
        raw(buildString {
            append("<ol class=\"yr-stay\">")
            list.forEachIndexed { i, d -> append("<li style=\"--i:$i\"><b>${esc(d.name)} · ${d.date.dot()}</b><p>${esc(d.line)}</p></li>") }
            append("</ol>")
        })
        quote(when {
            autumn && year == 2026 -> "130 周年限定的那盒月饼，那天拆开吃了吗"
            autumn -> "学校发的那盒月饼，那天拆开吃了吗"
            ate -> "那天食堂人不多，饭菜热乎就好"
            else -> "那天校园安静得很，还好有亮着的灯"
        })
    }
}

/** 这一年最晚的一夜。 */
private fun YearReport.nightSlide(n: LateNight): String {
    val (from, to, accent) = seasonColors(seasonOf(n.date))
    return slide("最晚的一夜", from, to, accent, null) {
        raw(ReportScene.night())
        lead("moon", "这一年最晚的一夜")
        big(if (n.clock == "零点多") "零点多" else "凌晨 ${n.clock}", 56)
        body(buildString {
            append("${n.date.md()}，你还醒着")
            n.where?.let { append("，在${it}刷了一笔卡") }
            if (n.examWeek) append("，那是期末周")
        })
        if (n.nights > 1) note("moon", "这一年有 ${n.nights} 个晚上，过了零点你还没睡")
        val nearDawn = n.clock.startsWith("3:") || n.clock.startsWith("4:")
        quote(when {
            n.isMeal && nearDawn -> "快天亮了，还好有口热的"
            n.isMeal -> "这么晚了，还好有口热的"
            n.examWeek -> "期末周的凌晨，宿舍楼里大概不止你一盏灯还亮着"
            else -> "那天真的熬得太晚了，希望第二天你睡了个懒觉"
        })
    }
}

/**
 * 写给你：一封克制、具体的信，少说「我」，把这一年的真实切片轻轻串起来。
 * 能说的数不到两样（新装、本机几乎没记录）就不写，硬凑的信不如没有。
 */
internal fun YearReport.letterSlide(): String? {
    val nights = lateNight?.nights ?: 0
    val kept = listOfNotNull(
        courses?.sections?.takeIf { it > 0 }?.let { "上了 $it 节课" },
        card?.meals?.takeIf { it > 0 }?.let { "吃了 $it 顿饭" },
        library?.days?.takeIf { it > 0 }?.let { "跑了 $it 天图书馆" },
        nights.takeIf { it > 0 }?.let { "还有 $it 个过了零点还没睡的晚上" },
    )
    if (kept.size < 2) return null
    val lines = buildList {
        add(if (until >= LocalDate(year, 12, 31)) "翻到这里，$year 年也就真的过完了。" else "翻到这里，$year 年也就快过完了。")
        add("这一年你" + kept.joinToString("，") + "。说起来只是几个数，可都是你一天一天过出来的。")
        val stay = stays.firstOrNull()
        val failed = grades?.failed ?: 0
        val madeUp = journey?.madeUp ?: 0
        when {
            madeUp == 1 -> add("挂过的那门课后来也过了，总算把这茬翻篇了。")
            madeUp > 1 -> add("挂过的那 $madeUp 门课后来都过了，总算把这茬翻篇了。")
            failed > 0 -> add("今年有 $failed 门课这次没过，补考时再把它们拿下就好。")
            stay != null -> add("那个安静的${stay.name}，食堂的灯也替你留着。")
            lateNight != null -> {
                val at = if (lateNight.clock == "零点多") "零点多" else "凌晨 ${lateNight.clock}"
                add("还有 ${lateNight.date.md()} 那个熬到 $at 的晚上，那天实在太晚了。")
            }
        }
        add(
            if (cohort?.graduatedThisYear(year) == true) "走出校门后的第一个冬天，天冷了多穿点，按时吃饭。"
            else "冬天冷，考完试好好睡几个懒觉。"
        )
        add("明年见。")
    }
    return slide("写给你", PAPER_FROM, PAPER_TO, monthColor(12), null) {
        raw(ReportScene.letter())
        raw(buildString {
            append("<div class=\"yr-letter\">")
            lines.forEachIndexed { i, t -> append("<p style=\"--i:$i\">${esc(t)}</p>") }
            append("<p class=\"yr-sign\" style=\"--i:${lines.size}\">—— 岱宗盒子</p></div>")
        })
    }
}

/** 那一刻几页的样式。 */
internal val MOMENT_CSS by lazy { reportAsset("year-moments.css") }
