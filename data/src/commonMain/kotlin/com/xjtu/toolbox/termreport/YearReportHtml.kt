package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/**
 * 年度总结的 HTML：和学期总结同一套页面骨架（逐块入场、大数字揭晓、导出定格、分享打码、目录），
 * 换一套「纸质年历」的浅色主题——米白纸面、12 个月各一种颜色、封面是一个大大的年份。
 * 学期总结是深夜色调的「回顾」，年度总结是翻开一本年历的感觉，两份放在一起一眼分得开。
 */

/** 12 个月的颜色：从一月的朱红走到十二月的石板灰，在米白纸面上都够深、文字压得住。 */
internal val MONTH_COLORS = listOf(
    "#D9534F", "#E07B39", "#D9A21B", "#7FA83A", "#2F9E6E", "#1F9A94",
    "#2F80C8", "#4A5CC4", "#7D52C2", "#B84A90", "#8C6146", "#47546A",
)

private fun monthColor(m: Int) = MONTH_COLORS[(m - 1).coerceIn(0, 11)]

private const val PAPER_FROM = "#FBF7EE"
private const val PAPER_TO = "#F2EADB"

fun YearReport.toHtml(topInsetPx: Int = 84, bottomInsetPx: Int = 52, logoDataUri: String? = null): String {
    // 每页一个函数，数据不够的页返回 null 不出现；这里只管顺序
    val slides = listOfNotNull(
        coverSlide(),
        cohort?.let { cohortSlide(it) },
        gradesSlide(),
        coursesSlide(),
        spendSlide(),
        awaySlide(),
        eventsSlide(),
        monthsSlide(),
        bestsSlide(),
        festivalsSlide(),
        firstsSlide(),
        specialDaysSlide(),
        extrasSlide(),
        usageSlide(),
        project?.let { boxYearSlide(it, logoDataUri) },
        posterSlide(logoDataUri),
    )
    val safeCss = ":root{--safe-top:${topInsetPx.coerceAtLeast(64)}px;--safe-bottom:${bottomInsetPx.coerceAtLeast(44)}px}"
    return """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>$year 年度总结</title><style>$safeCss$CSS$PAPER_CSS</style></head>
<body class="paper">
${introHtml("这一年", year, "年", "辛苦了，来翻翻这一年", countFrom = year - 12)}
<div class="pbar"><b id="pfill"></b></div>
<button id="tocbtn" class="tocbtn" type="button" aria-label="目录">目录</button>
<main id="deck">${slides.joinToString("")}</main>
<div id="chev" class="chev" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 15l6-6 6 6"/></svg></div>
<div id="drawer" class="drawer" aria-hidden="true"><div class="dpanel" role="dialog" aria-modal="true" aria-labelledby="dtitle"><div class="dhead"><span id="dtitle">目录</span><button id="dclose" type="button">关闭</button></div><div id="dlist" class="dlist"></div></div></div>
<script>$JS</script></body></html>"""
}

private fun LocalDate.plus(days: Int) = LocalDate.fromEpochDays(toEpochDays() + days)

/** 封面：一个大大的年份，下面一排 12 个月的色点。 */
private fun YearReport.coverSlide(): String = slide("封面", PAPER_FROM, PAPER_TO, monthColor(1), null) {
    raw(buildString {
        append("<div class=\"yr-cover\"><div class=\"yr-year\">")
        year.toString().forEachIndexed { i, ch -> append("<span style=\"--i:$i\">$ch</span>") }
        append("</div><div class=\"yr-dots\">")
        for (m in 1..12) {
            val passed = LocalDate(year, m, 1) <= until
            append("<i style=\"--c:${monthColor(m)};--i:$m\" class=\"${if (passed) "" else "off"}\"></i>")
        }
        append("</div></div>")
    })
    body("这一年，你过了")
    count(days.toLong(), 72, suf = "天")
    small("${from.md()} — ${until.md()}" + if (until < LocalDate(year, 12, 31)) " · 统计到今天，年底那几天刷新就能补上" else "")
    quote("翻开这一年，看看你都在忙些什么")
}

private fun YearReport.gradesSlide(): String? = grades?.let { g ->
    slide("今年出分的课", PAPER_FROM, PAPER_TO, monthColor(2), null) {
        lead("trophy", "今年出分的课")
        celebrate = g.gpa >= 3.8
        big("%.2f".format(g.gpa), 76, sens = true)
        small("GPA · 包括去年秋季学期（1 月出的分）、今年春季和小学期")
        fact("课程", "${g.count} 门", "book")
        fact("学分", "%.1f".format(g.credits), "star")
        g.best?.let { fact("最高分", scoreLabel(it), "medal") }
        if (g.top95 > 0) fact("95 分以上", "${g.top95} 门", "sparkle")
        g.best?.let { note("medal", "最高分来自「${it.courseName}」") }
        if (g.failed > 0) note("heart", "有 ${g.failed} 门暂时没过，补考和重修都还来得及")
        quote(when {
            g.gpa >= 3.8 -> "这一年的成绩单，值得为自己高兴一下"
            g.gpa >= 3.3 -> "扎实的一年"
            else -> "这一年过去了，后面还长"
        })
    }
}

private fun YearReport.coursesSlide(): String? = courses?.let { c ->
    slide("这一年的课", PAPER_FROM, PAPER_TO, monthColor(3), null) {
        lead("book", "这一年你上了")
        count(c.sections.toLong(), 72, suf = "节课")
        fact("课程", "${c.courses} 门", "book")
        fact("早八", "${c.early} 次", "sunrise")
        raw(monthBars(c.perMonth.map { it.toDouble() }, c.perMonth.map { if (it > 0) it.toString() else "" }))
        c.perMonth.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }?.let { (i, n) ->
            note("flame", "${i + 1} 月最忙，上了 $n 节")
        }
        if (c.missingTerms.isNotEmpty()) {
            // 有学期的课表本机没缓存：零课时的月份可能只是没数据，不说「是假期」
            small(c.missingTerms.joinToString("、") + "的课表本机没有存，那几个月的课没算进来")
        } else {
            val idle = c.perMonth.withIndex().filter { (i, n) -> n == 0 && LocalDate(year, i + 1, 1) <= until }.map { it.index + 1 }
            if (idle.isNotEmpty()) note("sun", idle.joinToString("、") { "$it 月" } + "没有课，是假期")
        }
        quote("一整年的课表摊开，忙和闲都看得见")
    }
}

private fun YearReport.spendSlide(): String? = card?.let { c ->
    slide("一年的花销", PAPER_FROM, PAPER_TO, monthColor(4), null) {
        lead("wallet", "这一年校园卡一共花了")
        count(c.spend.toLong(), 66, pre = "¥", sens = true)
        if (c.isPartial) small("本机的流水从 ${c.firstTx?.time?.take(10)?.let { LocalDate.parse(it).md() } ?: "年中"} 开始，前面的没算进来")
        raw(monthCurve(c.monthly, until.monthNumber))
        c.priciestDay?.let { (d, v) -> note("coin", "花得最多的一天是 ${d.md()}，¥%.0f".format(v)) }
        val t = c.termDaily
        val v = c.vacationDaily
        if (t != null && v != null) note("chart", "上学的日子平均每天 ¥%.0f，假期里每天 ¥%.0f".format(t, v))
        c.topCanteen?.let { (name, n) -> note("store", "去得最多的是$name，$n 次") }
        quote("一年的日子，都在这条曲线里")
    }
}

/** 最长一次没刷卡：多半是离校了（寒暑假）。 */
private fun YearReport.awaySlide(): String? = card?.longestAway?.let { (start, n) ->
    val back = start.plus(n)
    val label = when (start.monthNumber) {
        1, 2 -> "寒假"
        7, 8 -> "暑假"
        else -> null
    }
    slide("离校与返校", PAPER_FROM, PAPER_TO, monthColor(7), null) {
        lead("plane", label?.let { "${it}，你离开学校" } ?: "最长一次离开学校")
        count(n.toLong(), 80, suf = "天")
        small("${start.plus(-1).md()} 之后校园卡就没再刷过，直到 ${back.md()}")
        quote(if (label != null) "${label}回家，好好休息了一阵" else "那段日子，你在学校之外")
    }
}

private fun YearReport.eventsSlide(): String? = eventDays.takeIf { it.size >= 2 }?.let { list ->
    slide("这一年，交大和你", PAPER_FROM, PAPER_TO, monthColor(4), null) {
        lead("calendar", "这一年，交大和你")
        raw(buildString {
            append("<ol class=\"yr-ev\">")
            list.forEachIndexed { i, e ->
                append("<li style=\"--c:${monthColor(e.date.monthNumber)};--i:$i\"><div class=\"d\"><b>${e.date.monthNumber}.${e.date.dayOfMonth}</b>")
                append("<span>${esc(e.title)}</span></div><div class=\"t\"><div>${esc(e.line)}</div><div class=\"you\">${esc(e.you)}</div></div></li>")
            }
            append("</ol>")
        })
        quote("大事发生的那天，你也在过自己的日子")
    }
}

private fun YearReport.monthsSlide(): String? = months.takeIf { it.size >= 3 }?.let { list ->
    slide("你的 12 个月", PAPER_FROM, PAPER_TO, monthColor(5), null) {
        lead("calendar", "你的 ${list.size} 个月")
        raw(buildString {
            append("<ol class=\"yr-months\">")
            list.forEach { m -> append("<li style=\"--c:${monthColor(m.month)};--i:${m.month}\"><b>${m.month}</b><span>${esc(m.line)}</span></li>") }
            append("</ol>")
        })
    }
}

private fun YearReport.bestsSlide(): String? {
    val bests = buildList {
        courses?.topTeacher?.let { add(Triple("见得最多的老师", "${it.first} · ${it.second} 节", "user")) }
        courses?.topBuilding?.let { add(Triple("最常待的楼", "${it.first} · ${it.second} 节", "building")) }
        courses?.topCourse?.let { add(Triple("节数最多的课", "${it.first} · ${it.second} 节", "book")) }
        library?.topSeat?.let { add(Triple("图书馆老位置", "${it.first} · ${it.second} 次", "pin")) }
        card?.topCanteen?.let { add(Triple("最常去的食堂", "${it.first} · ${it.second} 次", "store")) }
    }
    if (bests.size < 2) return null
    return slide("年度之最", PAPER_FROM, PAPER_TO, monthColor(9), null) {
        lead("medal", "年度之最")
        bests.forEach { (l, v, ic) -> fact(l, v, ic) }
        quote("这一年，这些地方和这些人，陪你最久")
    }
}

private fun YearReport.festivalsSlide(): String? = festivals.takeIf { it.size >= 2 }?.let { list ->
    slide("节日那天", PAPER_FROM, PAPER_TO, monthColor(10), null) {
        lead("heart", "节日那天，你在")
        list.take(5).forEach { f -> note("sparkle", "${f.name}（${f.date.md()}）${f.line}") }
        quote("节日也是普通的一天，普通的一天也值得记住")
    }
}

private fun YearReport.firstsSlide(): String? = firsts.takeIf { it.size >= 2 }?.let { list ->
    slide("第一次", PAPER_FROM, PAPER_TO, monthColor(6), null) {
        lead("star", "今年的第一次")
        list.forEach { (h, t) -> fact(h, t, "star") }
    }
}

private fun YearReport.specialDaysSlide(): String? = specialDays.takeIf { it.isNotEmpty() }?.let { list ->
    slide("最特别的几天", PAPER_FROM, PAPER_TO, monthColor(11), null) {
        lead("bolt", "这一年最满的几天")
        big(list.first().first.md(), 44)
        body(list.first().second)
        list.drop(1).forEach { (d, t) -> note("flame", "${d.md()}：$t") }
        quote("那几天一定很累，也一定过得很满")
    }
}

/** 零散几块合成一页：图书馆、待办、小游戏、小岱、体测。 */
private fun YearReport.extrasSlide(): String? {
    val extras = buildList {
        library?.let { add(Triple("图书馆", "约座 ${it.days} 天", "pin")) }
        todos?.takeIf { it.created > 0 }?.let { add(Triple("待办", "完成 ${it.done}/${it.created} 件", "check")) }
        games?.takeIf { it.minutes > 0 }?.let { add(Triple("小游戏", "${it.minutes} 分钟", "game")) }
        agent?.let { add(Triple("和小岱", "聊了 ${it.messages} 句", "chat")) }
        fitness?.let { add(Triple("体测", it, "run")) }
    }
    if (extras.size < 2) return null
    return slide("这一年还有这些", PAPER_FROM, PAPER_TO, monthColor(8), null) {
        lead("sparkle", "这一年还有这些")
        extras.forEach { (l, v, ic) -> fact(l, v, ic) }
        // 年度流行语接上你的数据：今年第一名是「词元」，正好和 AI 有关
        val word = YearEvents.wordOfYear[year]
        if (word != null && agent != null) note("chat", "今年的年度流行语第一名是「${word.first}」：${word.second}。这一年，你和小岱聊了 ${agent.messages} 句")
        quote("零零碎碎的小事，拼起来就是一整年")
    }
}

private fun YearReport.usageSlide(): String? = usage?.let { u ->
    slide("你和盒子", PAPER_FROM, PAPER_TO, monthColor(12), null) {
        lead("phone", "这一年你打开岱宗盒子")
        count(u.launches, 70, suf = "次")
        fact("用到它", "${u.days} 天", "calendar")
        if (u.features > 0) fact("用过功能", "${u.features} 个", "sparkle")
        if (u.payCodeOpens > 0) fact("亮付款码", "${u.payCodeOpens} 次", "qr")
        u.busiestDay?.let { (d, n) -> fact("打开最多的一天", "${d.md()} · $n 次", "bolt") }
        if (u.topFeatures.isNotEmpty()) note("star", "最常用：" + u.topFeatures.take(3).joinToString("、") { it.first })
        installedOn?.takeIf { it.year == year }?.let { note("heart", "你是 ${it.md()} 装上盒子的，谢谢你来") }
    }
}

/**
 * 「你和这些同学」：同一届有多少人、今年交大来了多少新同学、走了多少学长学姐。
 * 还在读的不替他判断哪年毕业（除非知道学制），只说「第 N 年」。
 */
private fun YearReport.cohortSlide(c: Cohort): String = slide("你和这些同学", PAPER_FROM, PAPER_TO, monthColor(9), null) {
    val y = year
    val n = c.yearInSchool(y)
    val grad = YearEvents.graduation[y]
    val national = YearEvents.nationalGraduates[y]
    lead("user", "你和这些同学")
    if (c.postgraduate) {
        val intake = YearEvents.postgradIntake[y]
        if (c.enrollYear == y && intake != null) {
            celebrate = true
            big(intake.people, 64)
            body((intake.opening?.let { "${it.md()}，" } ?: "") + "你和 ${intake.people}研究生新同学一起开学")
        } else {
            big("读研第 $n 年", 52)
        }
        grad?.let { note("medal", "今年 ${it.postgradDay.md()}，${it.postgrad} 名研究生在创新港毕业") }
        return@slide
    }
    val intake = YearEvents.undergradIntake[c.enrollYear]
    when {
        c.enrollYear == y && c.fromProfile -> {
            celebrate = true
            big(intake?.people ?: "第 1 年", 64)
            body((intake?.opening?.let { "${it.md()}，" } ?: "今年 9 月，") + "你和 ${intake?.people ?: "几千名"}新同学一起走进交大")
            intake?.note?.let { small(it) }
            // 不说「你是考生之一」：保送、国际学生都没参加高考
            YearEvents.gaokao[y]?.let { (_, w) -> note("doc", "今年 6 月，全国有 $w 万人参加高考") }
            note("heart", "你入学这年，正好是交大 ${YearEvents.schoolAge(y)} 岁、西迁 ${YearEvents.westMigrationYears(y)} 周年")
        }
        c.graduatedThisYear(y) && grad != null -> {
            celebrate = true
            big("${grad.undergrad} 名", 64)
            body("${grad.undergradDay.md()}，你和 ${grad.undergrad} 名本科同学一起毕业")
            intake?.let { note("calendar", "${c.enrollYear} 年，你们 ${it.people}同学一起走进交大") }
            national?.let { note("sparkle", "这一年，全国有 $it 万人从大学毕业。毕业快乐") }
        }
        else -> {
            big("第 $n 年", 72)
            body(intake?.let { "${c.enrollYear} 年，你和 ${it.people}同学一起走进交大" } ?: "这是你在交大的第 $n 年")
            if (c.fromProfile && c.graduatesNextYear(y)) note("medal", "按学制，明年 6 月就毕业了")
            YearEvents.undergradIntake[y]?.let { note("heart", "今年，交大又来了 ${it.people}学弟学妹") }
            grad?.let { note("medal", "今年 ${grad.undergradDay.md()}，${grad.undergrad} 名学长学姐毕业了") }
        }
    }
}

/** SVG 坐标：一位小数、固定用「.」作小数点（跟系统语言区域走会变成「12,5」，整张图就坏了）。 */
private fun Double.c1(): String = String.format(java.util.Locale.ROOT, "%.1f", this)

/** 12 根柱子，每根用那个月的颜色。 */
private fun monthBars(values: List<Double>, labels: List<String>): String {
    val max = values.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    return "<div class=\"vbars yr-bars\">" + values.withIndex().joinToString("") { (i, v) ->
        "<div><span class=\"val\">${esc(labels.getOrElse(i) { "" })}</span>" +
            "<div class=\"bar\" style=\"--v:${frac((v / max).toFloat(), 0.02f)};--bc:${monthColor(i + 1)};transition-delay:${i * 40}ms\"></div>" +
            "<span class=\"small\">${i + 1}</span></div>"
    } + "</div>"
}

/** 12 个月的花销曲线：一笔画出来，每个月一个彩色的点。[lastMonth] 之后的月份还没到，不画。 */
private fun monthCurve(monthly: List<Double>, lastMonth: Int): String {
    val w = 320.0
    val h = 130.0
    val pad = 14.0
    val shown = monthly.take(lastMonth.coerceIn(1, 12))
    val max = shown.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    fun x(i: Int) = pad + i * (w - 2 * pad) / 11
    fun y(v: Double) = h - 22 - v / max * (h - 44)
    val pts = shown.mapIndexed { i, v -> x(i) to y(v) }
    val d = pts.mapIndexed { i, (px, py) -> "${if (i == 0) "M" else "L"}${px.c1()} ${py.c1()}" }.joinToString("")
    val peak = shown.withIndex().maxByOrNull { it.value }?.index
    return buildString {
        append("<svg class=\"yr-curve\" viewBox=\"0 0 $w $h\">")
        append("<path class=\"ln\" pathLength=\"100\" d=\"$d\"/>")
        pts.forEachIndexed { i, (px, py) ->
            append("<circle class=\"pt\" style=\"--c:${monthColor(i + 1)};transition-delay:${400 + i * 70}ms\" cx=\"${px.c1()}\" cy=\"${py.c1()}\" r=\"${if (i == peak) 6 else 4.2}\"/>")
        }
        for (i in 0 until 12) append("<text x=\"${x(i).c1()}\" y=\"${h - 4}\">${i + 1}</text>")
        peak?.let { i -> append("<text class=\"pk sens\" x=\"${x(i).c1()}\" y=\"${(pts[i].second - 12).c1()}\">¥${shown[i].toLong()}</text>") }
        append("</svg>")
    }
}

/** 盒子这一年：今年发了几版、多了几颗星、多少人参与，最后请你推荐给同学。 */
private fun YearReport.boxYearSlide(p: ProjectStory, logo: String?): String = slide("盒子这一年", PAPER_FROM, PAPER_TO, monthColor(8), null) {
    val y = year.toString()
    val releases = p.releases.filter { it.d.startsWith(y) }
    val starsThisYear = p.stars.count { it.startsWith(y) }
    lead("sparkle", "岱宗盒子的 $y")
    if (releases.isNotEmpty()) {
        count(releases.size.toLong(), 70, suf = "个版本")
        small("从 ${releases.first().v} 到 ${releases.last().v}")
    } else {
        count(p.commits.toLong(), 70, suf = "次提交")
    }
    if (starsThisYear > 0) fact("今年新加的 Star", "$starsThisYear 颗", "star")
    fact("一共", "${p.stars.size} 颗 Star", "star")
    if (p.people > 0) fact("参与的人", "${p.people} 位", "user")
    if (p.issuesClosed > 0) fact("解决的问题", "${p.issuesClosed} 个", "check")
    body("盒子是同学们用业余时间一起做的。觉得好用，就推荐给身边的同学吧。")
    raw("<div class=\"yr-share\"><div class=\"pz-qr\">${posterQrSvg(logo)}<span>$SITE</span></div><div><b>推荐给同学</b><span>扫码下载岱宗盒子</span></div></div>")
}

/** 年度海报：大年份 + 关键词 + 几条这一年的数字，和学期海报同一套入场（翻起、盖章、彩带）。 */
private fun YearReport.posterSlide(logo: String?): String {
    val busiest = (courses?.perMonth ?: card?.monthly?.map { it.toInt() })?.withIndex()?.maxByOrNull { it.value }?.index?.plus(1) ?: 1
    val c1 = monthColor(busiest)
    val c2 = monthColor((busiest + 5) % 12 + 1)
    val lines = buildList {
        grades?.let { add("今年出分 ${it.count} 门") }
        courses?.let { add("上了 ${it.courses} 门课、${it.sections} 节") }
        card?.let { add("吃了 ${it.meals} 顿饭") }
        library?.let { add("图书馆约座 ${it.days} 天") }
        festivals.firstOrNull()?.let { add("${it.name}那天${it.line}") }
        usage?.let { add("打开盒子 ${it.launches} 次") }
    }.take(5)
    return slide("年度海报", PAPER_FROM, PAPER_TO, c1, null, id = "poster-slide") {
        celebrate = true
        raw(buildString {
            append("<div class=\"pz\" style=\"--c1:$c1;--c2:$c2\"><b class=\"pz-orb\"></b><div class=\"pz-card\"><b class=\"pz-holo\"></b>")
            append("<div class=\"pz-kw\" aria-hidden=\"true\">${esc(keyword())}</div>")
            append("<div class=\"yr-stripe\">${(1..12).joinToString("") { "<i style=\"background:${monthColor(it)}\"></i>" }}</div>")
            append("<div class=\"pz-top\"><span>岱宗盒子 · 年度总结</span><span>我的 $year</span></div>")
            append("<div class=\"pz-title\" style=\"${fontSize(84)}\"><i class=\"pz-wave\"></i><span>$year</span></div>")
            append("<div class=\"pz-why\">这一年的关键词是「${esc(keyword())}」</div>")
            if (lines.isNotEmpty()) {
                append("<ol class=\"pz-hl\">")
                lines.forEachIndexed { i, h -> append("<li style=\"--i:$i\"><em>${(i + 1).toString().padStart(2, '0')}</em><span>${esc(h)}</span></li>") }
                append("</ol>")
            }
            append("<div class=\"pz-foot\"><div><b>岱宗盒子</b><span>年度总结 · $year</span></div>")
            append("<div class=\"pz-qr\">${posterQrSvg(logo)}<span>$SITE</span></div></div>")
            append("</div></div>")
        })
    }
}

/** 纸质年历主题：盖在学期总结那套深色样式上面。 */
private const val PAPER_CSS = """
body.paper .tocbtn{background:rgba(255,253,248,.85);color:#2B2622;border-color:rgba(43,38,34,.15)}
body.paper,body.paper main{background:#F6F0E4;color:#2B2622}
body.paper .bg::after{content:"";position:absolute;inset:0;background:repeating-linear-gradient(180deg,transparent 0 31px,rgba(43,38,34,.035) 31px 32px)}
body.paper .glow{opacity:.2}
body.paper .kicker{background:rgba(43,38,34,.06);border-color:rgba(43,38,34,.1);color:#4A423B}
body.paper .big{color:#2B2622}
body.paper .body{color:rgba(43,38,34,.86)}
body.paper .small{color:rgba(43,38,34,.58)}
body.paper .quote{background:rgba(43,38,34,.045);color:#2B2622}
body.paper .tile{background:#FFFDF8;border-color:rgba(43,38,34,.08);box-shadow:0 2px 0 rgba(43,38,34,.04)}
body.paper .tile .l{color:rgba(43,38,34,.55)}body.paper .tile .v{color:#2B2622}
body.paper .note{color:rgba(43,38,34,.82)}
body.paper .sec{color:var(--a)}
body.paper .hbar .row{color:rgba(43,38,34,.85)}body.paper .hbar .track{background:rgba(43,38,34,.08)}
body.paper .vbars{background:#FFFDF8;border-color:rgba(43,38,34,.08)}
body.paper .vbars .val{color:rgba(43,38,34,.7)}
body.paper .yr-bars{gap:4px;padding:12px 8px 8px}
body.paper .yr-bars .bar{width:100%;max-width:16px;background:var(--bc)}
body.paper .chev svg{stroke:#2B2622}
body.paper .pbar{background:rgba(43,38,34,.08)}
body.paper .pbar b{background:linear-gradient(90deg,#D9534F,#D9A21B,#2F9E6E,#2F80C8,#7D52C2,#47546A)}
body.paper .drawer .dpanel{background:#FFFBF2;border-color:rgba(43,38,34,.12);color:#2B2622}
body.paper .ditem{background:rgba(43,38,34,.04);border-color:rgba(43,38,34,.08);color:#2B2622}
body.paper .dhead button{background:rgba(43,38,34,.08);color:#2B2622}
body.paper.private .sens{background:rgba(43,38,34,.14)}
body.paper #intro{background:radial-gradient(circle at 50% 46%,#FFFAF0,#EFE3CC 72%);color:#2B2622}
body.paper .in-t{color:rgba(43,38,34,.7)}
body.paper .in-dots i{background:#D9A21B;box-shadow:0 0 8px #D9A21B}
body.paper .in-n{text-shadow:none;color:#2B2622}body.paper .in-n em{color:#D9534F}
body.paper .in-s{color:rgba(43,38,34,.75)}body.paper .in-skip{color:rgba(43,38,34,.4)}
/* 封面：大年份逐字落下，12 个月的色点依次亮起 */
.yr-cover{margin:0 0 6px}
.yr-year{font-size:clamp(96px,34vw,150px);font-weight:900;line-height:.9;letter-spacing:-.05em;color:#2B2622;display:flex}
.yr-year span{display:inline-block;opacity:0;transform:translateY(-40px) rotate(-6deg)}
section.on .yr-year span{transition:opacity .5s ease calc(var(--i) * .12s),transform .7s cubic-bezier(.2,1.5,.4,1) calc(var(--i) * .12s);opacity:1;transform:none}
.yr-dots{display:flex;gap:7px;margin:14px 0 4px}
.yr-dots i{width:16px;height:16px;border-radius:50%;background:var(--c);opacity:0;transform:scale(0)}
.yr-dots i.off{background:transparent;border:1.5px dashed rgba(43,38,34,.25)}
section.on .yr-dots i{transition:opacity .3s ease calc(.5s + var(--i) * .06s),transform .4s cubic-bezier(.2,1.6,.4,1) calc(.5s + var(--i) * .06s);opacity:1;transform:none}
/* 花销曲线 */
.yr-curve{width:100%;margin:12px 0 6px;overflow:visible;background:#FFFDF8;border:1px solid rgba(43,38,34,.08);border-radius:16px;padding:8px 4px 0;box-sizing:border-box}
.yr-curve .ln{fill:none;stroke:#2B2622;stroke-width:2;stroke-linejoin:round;stroke-linecap:round;stroke-dasharray:100;stroke-dashoffset:100;transition:stroke-dashoffset 1.6s ease .2s}
section.on .yr-curve .ln{stroke-dashoffset:0}
.yr-curve .pt{fill:var(--c);stroke:#FFFDF8;stroke-width:2;opacity:0;transition:opacity .3s ease}
section.on .yr-curve .pt{opacity:1}
.yr-curve text{fill:rgba(43,38,34,.5);font-size:10px;text-anchor:middle}
.yr-curve .pk{fill:#2B2622;font-weight:800;font-size:11px}
/* 12 个月时间线 */
.yr-months{list-style:none;margin:8px 0 0;padding:0}
.yr-months li{display:flex;align-items:baseline;gap:12px;padding:6px 0;font-size:14px;line-height:1.5;color:rgba(43,38,34,.88);border-bottom:1px dashed rgba(43,38,34,.1);opacity:0;transform:translateX(-12px)}
section.on .yr-months li{transition:opacity .4s ease calc(var(--i) * .06s),transform .4s ease calc(var(--i) * .06s);opacity:1;transform:none}
.yr-months b{flex:none;width:26px;height:26px;border-radius:50%;background:var(--c);color:#fff;font-size:12px;display:inline-flex;align-items:center;justify-content:center;transform:translateY(2px)}
/* 这一年，交大和你：左边日期，右边事件 + 你那天 */
.yr-ev{list-style:none;margin:8px 0 0;padding:0}
.yr-ev li{display:flex;gap:14px;padding:10px 0;border-bottom:1px dashed rgba(43,38,34,.12);opacity:0;transform:translateY(10px)}
section.on .yr-ev li{transition:opacity .45s ease calc(var(--i) * .12s),transform .45s ease calc(var(--i) * .12s);opacity:1;transform:none}
.yr-ev .d{flex:none;width:72px;display:flex;flex-direction:column;align-items:flex-start;gap:2px}
.yr-ev .d b{font-size:20px;font-weight:900;color:var(--c);font-variant-numeric:tabular-nums;letter-spacing:-.02em}
.yr-ev .d span{font-size:11px;color:rgba(43,38,34,.55)}
.yr-ev .t{font-size:14px;line-height:1.5;color:rgba(43,38,34,.88)}
.yr-ev .you{margin-top:3px;font-size:13px;color:var(--c);font-weight:600}
.yr-ev .you::before{content:"你：";color:rgba(43,38,34,.45);font-weight:400}
/* 推荐给同学 */
.yr-share{display:flex;align-items:center;gap:16px;margin:16px 0 4px;padding:14px;border-radius:18px;background:#FFFDF8;border:1px solid rgba(43,38,34,.08)}
.yr-share>div:last-child{display:flex;flex-direction:column;gap:4px}
.yr-share b{font-size:17px}.yr-share span{font-size:12px;color:rgba(43,38,34,.6)}
.yr-share .pz-qr span{color:rgba(43,38,34,.6)}
.yr-share .pz-qr svg{border:1px solid rgba(43,38,34,.1)}
/* 年度海报：米白卡片、顶上一条 12 色年历、大年份 */
body.paper .pz-card{background:#FFFBF2;border-color:rgba(43,38,34,.12);box-shadow:0 30px 70px rgba(80,60,30,.22)}
body.paper .pz-top{color:rgba(43,38,34,.6)}
body.paper .pz-title{background:linear-gradient(120deg,#2B2622 20%,var(--c1) 60%,var(--c2));-webkit-background-clip:text;background-clip:text}
body.paper .pz-why{color:rgba(43,38,34,.85)}
body.paper .pz-hl{border-top-color:rgba(43,38,34,.1)}
body.paper .pz-hl li{color:rgba(43,38,34,.88);border-bottom-color:rgba(43,38,34,.07)}
body.paper .pz-foot>div:first-child{color:rgba(43,38,34,.5)}body.paper .pz-foot b{color:#2B2622}
body.paper .pz-qr{color:rgba(43,38,34,.6)}body.paper .pz-qr svg{border:1px solid rgba(43,38,34,.1)}
body.paper .pz-holo{mix-blend-mode:multiply;opacity:.35}
.yr-stripe{display:flex;gap:3px;margin:-8px 0 14px}.yr-stripe i{flex:1;height:6px;border-radius:3px}
"""
