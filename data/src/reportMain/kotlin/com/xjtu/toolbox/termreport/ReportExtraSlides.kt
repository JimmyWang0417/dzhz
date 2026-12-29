// l10n-ignore-file — 生成中文手账文档的 HTML 模板，正文与历史手账使用相同语言。
package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

private const val REPO_URL = "https://github.com/xjtu-dzhz/dzhz"

/**
 * 「关于岱宗盒子」一页：来历、你和它、Star 曲线、参与人数，收在开源与致谢上。
 * 只写数据里查得到的事；时间、人数都按 [ProjectStory] 截至那天的数。
 */
internal fun TermReport.projectSlides(p: ProjectStory): List<String> = listOf(projectStorySlide(p), creditsSlide(p))

/** 来历：一条竖着的时间线——它出生那晚、你装上它那天、今天，再看 Star 一颗颗攒起来。 */
private fun TermReport.projectStorySlide(p: ProjectStory): String = slide("关于岱宗盒子", "#0D172E", "#241B4B", "#FDE68A", null) {
    val born = p.bornDate
    fun day(s: String) = LocalDate.parse(s)
    val today = day(p.date)
    lead("sparkle", "最后，说说这个盒子")
    raw(buildString {
        append("<ol class=\"pj-tl\">")
        // 2026-02-18 是农历正月初二
        val eve = if (born == LocalDate(2026, 2, 18)) "大年初二，" else ""
        append("<li style=\"--i:0\"><b>${born.year}.${born.monthNumber}.${born.dayOfMonth}</b>")
        append("<span>${eve}晚上 ${esc(p.born.drop(11))}，第一行代码</span>")
        append("<em>「${esc(p.firstCommit.substringAfter(": "))}」</em></li>")
        installedOn?.takeIf { it >= born }?.let { d ->
            val then = p.releases.lastOrNull { day(it.d) <= d }
            append("<li class=\"you\" style=\"--i:1\"><b>${d.year}.${d.monthNumber}.${d.dayOfMonth}</b><span>你装上了它</span>")
            then?.let { append("<em class=\"hand\">那时它还是 v${esc(it.v)}</em>") }
            append("</li>")
        }
        val after = installedOn?.let { d -> p.releases.count { day(it.d) > d } } ?: 0
        append("<li style=\"--i:2\"><b>${today.monthNumber}.${today.dayOfMonth}</b><span>今天</span>")
        p.releases.lastOrNull()?.let { r -> append("<em>v${esc(r.v)}" + if (after > 0) "，这中间又更新了 $after 个版本</em>" else "</em>") }
        append("</li></ol>")
    })
    if (p.stars.isNotEmpty()) {
        val dates = p.stars.map(::day)
        val marks = (listOf(1, 100, 500).filter { it < dates.size } + dates.size).distinct()
        starCurve(dates, born, maxOf(today, dates.last()), marks)
        val inTerm = dates.count { it in start..end }
        small("一共 ${dates.size} 颗星" + if (inTerm > 0) "，其中 $inTerm 颗是这学期点的" else "")
    }
}

/**
 * 致谢：像片尾字幕一样把写过代码、提过问题、参与过讨论的同学一个个滚过去，最后说一声谢谢。
 * 名字是 GitHub 上公开的用户名（[ProjectStory] 里本来就有）。
 */
internal fun creditsSlide(
    p: ProjectStory,
    from: String = "#0B1226",
    to: String = "#1C1640",
    accent: String = "#FDE68A",
    quote: Pair<String, String> = Quotes.PEOPLE,
): String = slide("致谢", from, to, accent, null) {
    // 机器人账号（AI 写代码、自动审查、依赖更新）不算同学：名单和人数里都去掉
    fun human(name: String) = !name.endsWith("[bot]") && name.lowercase() !in BOT_ACCOUNTS
    val groups = listOf("写代码" to p.coders, "提问题" to p.askers, "一起讨论" to p.talkers)
        .map { (h, l) -> h to l.map { it.name }.filter(::human).distinct() }.filter { it.second.isNotEmpty() }
    val people = groups.flatMap { it.second }.map { it.lowercase() }.distinct().size
    lead("heart", "致谢")
    body("写盒子的同学大多也在交大上课，说不定你们在食堂排过同一队")
    raw("<div class=\"pj-num\"><div><b data-count=\"$people\">0</b><span>位 GitHub 参与者</span></div>" +
        "<div><b data-count=\"${p.commits}\">0</b><span>次提交</span></div>" +
        "<div><b data-count=\"${p.lateCommits}\">0</b><span>次在凌晨</span></div></div>")
    cite(quote)
    if (groups.isNotEmpty()) raw(buildString {
        // 名单只有 GitHub 上留过名的；在群里、匿名反馈里提意见的同学没有名字可写，最后单独算上他们
        val lines = groups.sumOf { it.second.size + 1 } + 3
        append("<div class=\"credits\" style=\"--dur:${(lines * 0.9 + 6).toInt()}s\"><ol>")
        groups.forEach { (h, names) ->
            append("<li class=\"h\">${esc(h)}</li>")
            names.forEach { append("<li>${esc(it)}</li>") }
        }
        append("<li class=\"h\">还有</li><li>在群里和匿名反馈里</li><li>提过意见的每一位同学</li>")
        append("</ol></div>")
    })
    quote("下一个名字，也可以是你")
    small("GPL-3.0 开源 · 免费")
    link(REPO_URL, "☆ 在 GitHub 点个 Star")
}

/** 参与者名单里要去掉的机器人账号（小写）。 */
private val BOT_ACCOUNTS = setOf("codex", "copilot", "claude", "coderabbitai", "dependabot", "github-actions", "renovate")

/** 图书馆一页：只算本机攒下的预约卡（学校页面只列最近几张）。 */
internal fun librarySlide(l: LibraryStats): String = slide("图书馆", "#0F2030", "#1E425E", "#BAE6FD", null) {
    lead("building", "图书馆")
    body("这学期约了座位")
    count(l.bookings.toLong(), 64, suf = "次")
    val libFacts = buildList {
        add(Triple("去了", "${l.days} 天", "calendar"))
        l.earliestIn?.let { add(Triple("最早签到", it, "sunrise")) }
        l.topArea?.let { (a, n) -> add(Triple("最常去", "$a · $n 次", "pin")) }
        l.topSeat?.let { (s, n) -> add(Triple("老位置", "$s · $n 次", "star")) }
    }
    libFacts.take(if (libFacts.size == 3) 2 else 4).forEach { (k, v, ic) -> fact(k, v, ic) }
    if (l.perWeekday.count { it > 0 } >= 3) {
        val max = l.perWeekday.max().coerceAtLeast(1)
        vbars(l.perWeekday.mapIndexed { i, n -> weekdayName(i).drop(1) to n.toFloat() / max }, l.perWeekday.map { it.toString() })
    }
    if (l.leaves > 0) note("coffee", "中途暂离过 ${l.leaves} 次，出去透口气、接杯水再接着看")
    if (l.days >= 20) quote("在图书馆待过的这 ${l.days} 天，外头再吵，翻开书的那一刻都是属于你自己的")
    cite(Quotes.LIBRARY)
    small("只算在这台手机上用盒子约的座")
}

/** 作业、学辅资料、空闲教室、考试，凑成一页。 */
internal fun studySlide(s: StudyStats): String = slide("作业与考试", "#131F36", "#253D66", "#A5F3FC", null) {
    lead("doc", "作业、资料与考试")
    val stFacts = buildList {
        if (s.submitted > 0) add(Triple("思源交作业", "${s.submitted} 份", "doc"))
        if (s.exams > 0) add(Triple("考试", "${s.exams} 场", "calendar"))
        if (s.zyxfDownloads > 0) add(Triple("学辅资料", "${s.zyxfDownloads} 份", "book"))
        if (s.roomQueries > 0) add(Triple("查空教室", "${s.roomQueries} 次", "building"))
    }
    stFacts.forEach { (k, v, ic) -> fact(k, v, ic) }
    val stNotes = buildList {
        if (s.lastMinute > 0) add("clock" to "有 ${s.lastMinute} 份作业是截止前 3 小时内交的")
        s.topCourse?.let { (c, n) -> add("medal" to "交得最多的是「$c」，$n 份") }
        s.zyxfTop?.let { (c, n) -> add("book" to "学辅里翻得最多的是「$c」，$n 次") }
        s.examSpan?.let { (a, b) ->
            val peakStr = s.examPeak?.let { (d, n) -> "（${d.md()} 一天考了 $n 场）" }.orEmpty()
            add("calendar" to "考试从 ${a.md()} 考到 ${b.md()}$peakStr")
        } ?: s.examPeak?.let { (d, n) -> add("flame" to "${d.md()} 一天考了 $n 场") }
    }
    stNotes.take(3).forEach { (ic, txt) -> note(ic, txt) }
    when {
        s.exams > 0 && s.submitted > 0 -> quote("交完 ${s.submitted} 份作业、考完 ${s.exams} 场试，这学期的担子总算卸下来了")
        s.exams > 0 -> quote("${s.exams} 场试都考完了，合上笔袋，安心放假")
        s.submitted > 0 -> quote("${s.submitted} 份作业全部交齐，没有悬着的截止日期了")
    }
    if (s.submitted + s.zyxfDownloads + s.roomQueries > 0) {
        small("作业、学辅和空教室，只算在盒子里留下的记录")
    }
}

/**
 * 开场序幕：黑屏上逐字打出学期名，四散的光点向中心汇聚，「N 天」从光里亮出来，然后整幕放大淡出露出封面。
 * 约 3 秒，轻点跳过；App 记着看过的学期，第二次打开时给 body 加 `nointro` 直接进封面。
 */
/** [countFrom]：数字从几开始滚（年份从 0 滚会闪过「1912」这种不相干的年份）。 */
internal fun introHtml(termName: String, days: Int, unit: String = "天", sub: String = "", countFrom: Int = 0): String = buildString {
    append("<div id=\"intro\" role=\"button\" aria-label=\"跳过开场\"><div class=\"in-dots\">")
    // 光点位置用固定的伪随机（同一份报告每次一样）
    var seed = 7
    fun rnd(): Int { seed = seed * 1103515245 + 12345 and 0x7fffffff; return seed }
    repeat(28) { i ->
        val ang = i * 360.0 / 28 + rnd() % 9
        val dist = 34 + rnd() % 30
        val x = (kotlin.math.cos(ang * kotlin.math.PI / 180) * dist).toInt()
        val y = (kotlin.math.sin(ang * kotlin.math.PI / 180) * dist).toInt()
        append("<i style=\"--x:${x}vmin;--y:${y}vmin;animation-delay:${700 + rnd() % 300}ms\"></i>")
    }
    append("</div><div class=\"in-t\">")
    termName.forEachIndexed { i, ch -> append("<span style=\"animation-delay:${200 + i * 55}ms\">${esc(ch.toString())}</span>") }
    append("</div><div class=\"in-n\"><span data-count=\"$days\" data-from=\"$countFrom\">$countFrom</span><em>${esc(unit)}</em></div>")
    append("<div class=\"in-s\">${esc(sub)}</div><div class=\"in-skip\">轻点跳过</div></div>")
}

/**
 * 给存下来的报告 HTML 的 `<body>` 加上 class（`nointro` 跳过开场、`private` 分享打码），
 * body 上原来有没有 class 都行（年度总结是 `<body class="paper">`）。每次装进 WebView 前按当时的状态加。
 */
fun withBodyClasses(html: String, classes: List<String>): String {
    if (classes.isEmpty()) return html
    val extra = classes.joinToString(" ")
    val tag = Regex("<body\\b([^>]*)>").find(html) ?: return html
    val attrs = tag.groupValues[1]
    val cls = Regex("class=\"([^\"]*)\"").find(attrs)
    val newAttrs = if (cls != null) attrs.replaceRange(cls.range, "class=\"${cls.groupValues[1]} $extra\"") else "$attrs class=\"$extra\""
    return html.replaceRange(tag.range, "<body$newAttrs>")
}

/** 海报上的二维码和导出图品牌条都指向这里。 */
internal const val SITE = "dzhz.top"

/**
 * 海报上那个指向 [SITE] 的二维码：内容固定，离线用 zxing 按 **H 级纠错**（可损 30%）编好写死在这里，
 * 中间盖应用图标也扫得出（平台的 [com.xjtu.toolbox.platform.qrCodeModules] 是 L 级，盖不得）。
 * 换网址要重新生成：zxing `QRCodeWriter`，ErrorCorrectionLevel.H，MARGIN 0。
 */
private val POSTER_QR = listOf(
    "11111110110111100110001111111",
    "10000010000110101100001000001",
    "10111010010110110011001011101",
    "10111010100111001010001011101",
    "10111010011001101001001011101",
    "10000010001010010101001000001",
    "11111110101010101010101111111",
    "00000000000010000110000000000",
    "00101110111110111011010001001",
    "10010100100101001011000100001",
    "10110011101101100110000110111",
    "11000001010100011011011100010",
    "00011010011101110110001100000",
    "01110001110001010100111100001",
    "00101111000111110110110100111",
    "00101000000010011111111100011",
    "11000011100111010100110011010",
    "00011100110100010111110010111",
    "10101011100111011001110001011",
    "01000000111111100000101010010",
    "10000110011011111011111111001",
    "00000000111011100001100010011",
    "11111110011110101011101010101",
    "10000010101110100110100010011",
    "10111010100001010000111111000",
    "10111010011110001000110011000",
    "10111010111110001011000110101",
    "10000010000001010000010101010",
    "11111110000010001000111010111",
)

/** 中间留白的格数（奇数，居中）：9×9 约占 29×29 的 10%，远在 H 级纠错能补回的范围内，也避开了定位和校正图形。 */
private const val QR_HOLE = 9

/** 海报二维码的 SVG。[logo] 是应用图标的 data URI；给了就在中间挖空放图标，没给就是完整的码。 */
internal fun posterQrSvg(logo: String?): String {
    val n = POSTER_QR.size
    val from = (n - QR_HOLE) / 2
    val hole = if (logo != null) from until from + QR_HOLE else IntRange.EMPTY
    val d = buildString {
        for (y in 0 until n) for (x in 0 until n) {
            if (POSTER_QR[y][x] == '1' && !(x in hole && y in hole)) append("M$x ${y}h1v1h-1z")
        }
    }
    val icon = logo?.let {
        val inset = from + 1.0
        val size = QR_HOLE - 2.0
        "<image href=\"$it\" x=\"$inset\" y=\"$inset\" width=\"$size\" height=\"$size\" style=\"clip-path:inset(0 round 1.6px)\"/>"
    }.orEmpty()
    return "<svg viewBox=\"0 0 $n $n\" shape-rendering=\"crispEdges\" aria-label=\"$SITE\"><path fill=\"#111\" d=\"$d\"/>$icon</svg>"
}
