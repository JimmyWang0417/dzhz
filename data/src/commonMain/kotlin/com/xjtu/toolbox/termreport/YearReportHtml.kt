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
    // 每页一个函数，数据不够的页返回 null 不出现；这里只管顺序：先说你是谁，再按四季从冬天走到冬天，最后是整年的数
    // 「那一刻」的几页（离校返校、节日留校、最晚的一夜）按日期插在所在季节后面，一年读下来是一条时间线；
    // 季节页没生成出来时就接在「你和这些同学」后面
    val moments = momentSlides()
    val story = if (seasons.isEmpty()) moments.map { it.second } else seasons.flatMap { s ->
        listOf(seasonSlide(s)) + moments.filter { it.first.monthNumber in s.key.months }.map { it.second }
    }
    val slides = listOfNotNull(
        coverSlide(),
        cohort?.let { cohortSlide(it) },
    ) + story + listOfNotNull(
        gradesSlide(),
        journey?.let { j -> cohort?.let { journeySlide(j, it) } },
        spendSlide(),
        bestsSlide(),
        extrasSlide(),
        usageSlide(),
        project?.let { boxYearSlide(it) },
        project?.let { creditsSlide(it, PAPER_FROM, PAPER_TO, monthColor(8), Quotes.YEAR_PEOPLE) },
        nextYearSlide(),
        letterSlide(),
        posterSlide(logoDataUri),
    )
    val safeCss = ":root{--safe-top:${topInsetPx.coerceAtLeast(64)}px;--safe-bottom:${bottomInsetPx.coerceAtLeast(44)}px}"
    return """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>$year 年度手账</title><style>$safeCss$CSS$PAPER_CSS$MOMENT_CSS${ReportScene.CSS}</style></head>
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
        append("<div class=\"tc-brand\">$BRAND_LINE</div>")
        append("<div class=\"yr-cover\"><div class=\"yr-year\">")
        year.toString().forEachIndexed { i, ch -> append("<span style=\"--i:$i\">$ch</span>") }
        append("</div><div class=\"yr-dots\">")
        for (m in 1..12) {
            val passed = LocalDate(year, m, 1) <= until
            append("<i style=\"--c:${monthColor(m)};--i:$m\" class=\"${if (passed) "" else "off"}\"></i>")
        }
        append("</div></div>")
    })
    // 不放「这一年你过了 N 天」：人人都一样。换成盒子陪你的第几年（今年才装的不说第几年，可能只是换了手机）
    small("${from.md()} — ${until.md()}")
    val with = installedOn?.takeIf { it.year < year }?.let { "这是岱宗盒子陪你的第 ${year - it.year + 1} 年" } ?: "这一年，岱宗盒子一直在"
    raw("<div class=\"tc-with hand\">${esc(with)}</div>")
    quote("从一个冬天，走到下一个冬天")
}

// ── 四季 ─────────────────────────────────────────────

/** 每一季的纸色（浅）和点缀色（深，压得住字）。 */
private fun seasonColors(key: SeasonKey): Triple<String, String, String> = when (key) {
    SeasonKey.SPRING -> Triple("#FDF6F7", "#F6E2E8", "#C9577D")
    SeasonKey.SUMMER -> Triple("#F4FAF3", "#DFEFE0", "#2B8A5E")
    SeasonKey.AUTUMN -> Triple("#FCF7EA", "#F3E2C0", "#B9771C")
    SeasonKey.WINTER_START, SeasonKey.WINTER_END -> Triple("#F6F9FC", "#E3EBF5", "#3F6FA8")
}

/** 季节字旁边那句手写的批注：校园里这个季节的样子。 */
private fun seasonFlavor(key: SeasonKey): String = when (key) {
    SeasonKey.WINTER_START -> "期末周，然后回家过年"
    SeasonKey.SPRING -> "梧桐絮又飘起来了"
    SeasonKey.SUMMER -> "七月还在上小学期"
    SeasonKey.AUTUMN -> "彭康路在铺金"
    SeasonKey.WINTER_END -> "主楼里外两重天"
}

/** 这一季没有写到具体的校园事件时的开头（没写到的年份都走这里），只说每年都成立的事。 */
private fun seasonScene(key: SeasonKey): String = when (key) {
    SeasonKey.WINTER_START -> "一年从冬天开始。期末周、寒假和春节，都在这两个月里"
    SeasonKey.SPRING -> "春天，新学期开学"
    SeasonKey.SUMMER -> "夏天是毕业季，也是一年里最长的假期"
    SeasonKey.AUTUMN -> "九月，又一批新同学走进交大"
    SeasonKey.WINTER_END -> "一年走到了冬天"
}

/** 每一季配的一句。 */
private fun seasonQuote(key: SeasonKey): Pair<String, String> = when (key) {
    SeasonKey.WINTER_START -> Quotes.NEW_YEAR
    SeasonKey.SPRING -> Quotes.SPRING
    SeasonKey.SUMMER -> Quotes.SUMMER
    SeasonKey.AUTUMN -> Quotes.AUTUMN
    SeasonKey.WINTER_END -> Quotes.FIRST_SNOW
}

/** 背景里飘的东西：春天花瓣、夏天萤火、秋天梧桐叶、冬天雪。位置和节奏按序号算，每次生成都一样。 */
private fun seasonFx(key: SeasonKey): String {
    val kind = when (key) {
        SeasonKey.SPRING -> "petal"
        SeasonKey.SUMMER -> "glow"
        SeasonKey.AUTUMN -> "leaf"
        else -> "snow"
    }
    return buildString {
        append("<div class=\"ssn-fx $kind\" aria-hidden=\"true\">")
        repeat(16) { i ->
            val x = (i * 37 + 11) % 100
            val delay = (i * 53 % 90) / 10.0
            val dur = 8 + (i * 29 % 60) / 10.0
            val size = 0.6 + (i * 17 % 9) / 10.0
            append("<i style=\"--x:$x%;--d:-${delay}s;--t:${dur}s;--s:$size\"></i>")
        }
        append("</div>")
    }
}

private fun LocalDate.dot() = "$monthNumber.$dayOfMonth"

private fun YearReport.seasonSlide(s: Season): String {
    val (from, to, accent) = seasonColors(s.key)
    val months = if (s.key.months.first == s.key.months.last) "${s.key.months.first} 月" else "${s.key.months.first}—${s.key.months.last} 月"
    return slide(s.key.toc, from, to, accent, null, decor = seasonFx(s.key), fit = true) {
        raw("<div class=\"ssn-h\"><b>${s.key.glyph}</b><div><span>$year · $months</span><em class=\"hand\">${esc(seasonFlavor(s.key))}</em></div></div>")
        val m = s.moment
        if (m != null) {
            raw(buildString {
                append("<div class=\"ssn-m\"><div class=\"d\">${m.start.dot()}${if (m.end != m.start) " — ${m.end.dot()}" else ""}</div>")
                append("<div class=\"t\">${esc(m.title)}</div>")
                // 有那几天的记录就只说一句「樱花开的那周，你……」；没有才写场景本身
                append(m.you?.let { "<p class=\"you hand\">${esc(m.span)}，你${esc(it)}</p>" } ?: "<p>${esc(m.line)}</p>")
                append("</div>")
            })
        } else {
            body(seasonScene(s.key))
        }
        cite(seasonQuote(s.key))
        if (s.items.isNotEmpty()) raw(buildString {
            append("<ol class=\"yr-ev\">")
            s.items.forEachIndexed { i, e ->
                append("<li data-prio=\"${e.priority}\" style=\"--c:$accent;--i:$i\"><div class=\"d\"><b>${e.date.dot()}</b><span>${esc(e.title)}</span></div><div class=\"t\">")
                if (e.line.isNotBlank()) append("<div>${esc(e.line)}</div>")
                e.you?.let { append("<div class=\"you hand\">${esc(it)}</div>") }
                append("</div></li>")
            }
            append("</ol>")
        })
        if (s.sections > 0) fact("上课", "${s.sections} 节", "book")
        s.topPlace?.let { (name, n) -> fact("常去", "$name · $n 次", "store") }
        s.away?.let { (start, n) ->
            val label = when (start.monthNumber) {
                1, 2 -> "寒假离校"
                7, 8 -> "暑假离校"
                else -> "离开学校"
            }
            fact(label, "$n 天", "plane")
        }
    }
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
        cite(Quotes.YEAR_GRADES)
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
    }
}

private fun YearReport.bestsSlide(): String? {
    val bests = buildList {
        courses?.let { add(Triple("一年的课", "${it.courses} 门 · ${it.sections} 节", "book")) }
        courses?.early?.takeIf { it > 0 }?.let { add(Triple("早八", "$it 次", "sunrise")) }
        courses?.topTeacher?.let { add(Triple("见得最多的老师", "${it.first} · ${it.second} 节", "user")) }
        courses?.topBuilding?.let { add(Triple("最常待的楼", "${it.first} · ${it.second} 节", "building")) }
        courses?.topCourse?.let { add(Triple("节数最多的课", "${it.first} · ${it.second} 节", "book")) }
        library?.topSeat?.let { add(Triple("图书馆老位置", "${it.first} · ${it.second} 次", "pin")) }
        card?.topCanteen?.let { add(Triple("最常去的食堂", "${it.first} · ${it.second} 次", "store")) }
        card?.topWindow?.let { add(Triple("吃得最多的窗口", "${it.first} · ${it.second} 次", "bowl")) }
    }
    if (bests.size < 2) return null
    return slide("年度之最", PAPER_FROM, PAPER_TO, monthColor(9), null) {
        lead("medal", "年度之最")
        bests.forEach { (l, v, ic) -> fact(l, v, ic) }
        quote("这一年，这些地方和这些人，陪你最久")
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
        cite(Quotes.YEAR_EXTRAS)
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

private val GRADE_NAMES = listOf("一", "二", "三", "四", "五", "六", "七", "八")

/** 第 n 年 → 「大四」；超出范围的说「第 n 年」。 */
private fun gradeName(n: Int) = GRADE_NAMES.getOrNull(n - 1)?.let { "大$it" } ?: "第 $n 年"

/**
 * 「你和这些同学」：同一届有多少人、今年交大来了多少新同学、走了多少学长学姐。
 * 还在读的不替他判断哪年毕业（除非知道学制），只说「第 N 年」；学籍里有年级学制的才说「大几」。
 */
private fun YearReport.cohortSlide(c: Cohort): String = slide("你和这些同学", PAPER_FROM, PAPER_TO, monthColor(9), null) {
    val y = year
    val n = c.yearInSchool(y)
    val grad = YearEvents.graduation[y]
    val national = YearEvents.nationalGraduates[y]
    // 插画放在最上面：新生是拖着行李箱走进校门，明年毕业的是两个人搂着肩坐在台阶上
    if (!c.postgraduate && c.fromProfile) when {
        c.enrollYear == y -> raw(ReportScene.freshman())
        c.graduatesNextYear(y) -> raw(ReportScene.friends())
    }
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
        // 毕业的先判断：毕业典礼人数只录到有报道的年份，没有时也不能掉到下面「九月成了大五」那支
        c.graduatedThisYear(y) -> {
            celebrate = true
            if (grad != null) {
                big("${grad.undergrad} 名", 64)
                body("${grad.undergradDay.md()}，你和 ${grad.undergrad} 名本科同学一起毕业")
            } else {
                big("毕业了", 64)
                body("今年 6 月，你从交大毕业")
            }
            intake?.let { note("calendar", "${c.enrollYear} 年，你们 ${it.people}同学一起走进交大") }
            national?.let { note("sparkle", "这一年，全国有 $it 万人从大学毕业。毕业快乐") }
        }
        c.fromProfile -> {
            // 学籍里有年级：春天还是上一个年级，九月升了一级
            big(gradeName(n), 80)
            body("春天你还是${gradeName(n - 1)}，九月成了${gradeName(n)}")
            intake?.let { note("calendar", "${c.enrollYear} 年，你和 ${it.people}同学一起走进交大") }
            if (c.graduatesNextYear(y)) note("medal", "按学制，明年 6 月就毕业了")
            YearEvents.undergradIntake[y]?.let { note("heart", "今年，交大又来了 ${it.people}学弟学妹") }
            grad?.let { note("medal", "今年 ${grad.undergradDay.md()}，${grad.undergrad} 名学长学姐毕业了") }
        }
        else -> {
            big("第 $n 年", 72)
            body(intake?.let { "${c.enrollYear} 年，你和 ${it.people}同学一起走进交大" } ?: "这是你在交大的第 $n 年")
            YearEvents.undergradIntake[y]?.let { note("heart", "今年，交大又来了 ${it.people}学弟学妹") }
            grad?.let { note("medal", "今年 ${grad.undergradDay.md()}，${grad.undergrad} 名学长学姐毕业了") }
        }
    }
}

/** 你在交大的这几年：入学以来每学期的 GPA 连成一条线，加几项累计。只拿成绩说，别的数据回溯不了这么久。 */
private fun YearReport.journeySlide(j: Journey, c: Cohort): String = slide("这几年", PAPER_FROM, PAPER_TO, monthColor(10), null) {
    lead("book", "你在交大的这几年")
    count(j.courses.toLong(), 72, suf = "门课")
    small("通过的课一共 ${"%.1f".format(j.credits)} 学分 · 从 ${c.enrollYear} 年秋天到现在")
    raw(termCurve(j.terms))
    val sorted = j.terms.sortedByDescending { it.second }
    // 「最高」要真的拉开（比第二高 0.05 以上）；首尾差 0.3 以上才说涨了。往下走的不说
    if (sorted.size >= 3 && sorted[0].second - sorted[1].second >= 0.05) {
        note("medal", "${sorted[0].first}的 GPA %.2f，是最高的一学期".format(sorted[0].second))
    }
    val rise = j.terms.last().second - j.terms.first().second
    if (rise >= 0.3) note("chart", "从${j.terms.first().first}到${j.terms.last().first}，GPA 涨了 %.2f".format(rise))
    if (j.top95 > 0) note("sparkle", "拿过 ${j.top95} 门 95 分以上")
    j.best?.let { note("trophy", "分数最高的是「${it.courseName}」，${scoreLabel(it)}") }
    if (j.madeUp > 0) note("heart", "挂过的 ${j.madeUp} 门，后来都补上了")
    cite("精勤求学，敦笃励志，果毅力行，忠恕任事。", "西安交通大学校训")
}

/** 每学期 GPA 一条线：横轴「大一上」到现在，点上标数（分享时可打码）。 */
private fun termCurve(terms: List<Pair<String, Double>>): String {
    val w = 320.0
    val h = 140.0
    val pad = 22.0
    val lo = (terms.minOf { it.second } - 0.2).coerceAtLeast(0.0)
    val hi = terms.maxOf { it.second }.coerceAtLeast(lo + 0.1)
    fun x(i: Int) = if (terms.size == 1) w / 2 else pad + i * (w - 2 * pad) / (terms.size - 1)
    fun y(v: Double) = h - 28 - (v - lo) / (hi - lo) * (h - 58)
    val pts = terms.mapIndexed { i, (_, v) -> x(i) to y(v) }
    val d = pts.mapIndexed { i, (px, py) -> "${if (i == 0) "M" else "L"}${px.c1()} ${py.c1()}" }.joinToString("")
    return buildString {
        append("<svg class=\"yr-curve\" viewBox=\"0 0 $w $h\">")
        append("<path class=\"ln\" pathLength=\"100\" d=\"$d\"/>")
        pts.forEachIndexed { i, (px, py) ->
            append("<circle class=\"pt\" style=\"--c:${monthColor(10)};transition-delay:${400 + i * 90}ms\" cx=\"${px.c1()}\" cy=\"${py.c1()}\" r=\"4.5\"/>")
            append("<text class=\"pk sens\" x=\"${px.c1()}\" y=\"${(py - 10).c1()}\">${"%.2f".format(terms[i].second)}</text>")
            append("<text x=\"${px.c1()}\" y=\"${h - 6}\">${esc(terms[i].first.removePrefix("大"))}</text>")
        }
        append("</svg>")
    }
}

/**
 * 写给明年：按届别说下一年是什么样——明年毕业的倒数到 6 月，今年毕业的说常回来看看，其余的说明年升到几年级。
 * 不知道是哪一届就不出这页。
 */
private fun YearReport.nextYearSlide(): String? {
    val c = cohort ?: return null
    val y = year
    val next = c.yearInSchool(y + 1)
    return slide("写给明年", PAPER_FROM, PAPER_TO, monthColor(1), null) {
        // 明年毕业的：先看一眼明年 6 月
        if (c.fromProfile && c.graduatesNextYear(y) && !c.postgraduate) raw(ReportScene.graduate())
        lead("plane", "写给 ${y + 1}")
        when {
            c.graduatedThisYear(y) -> {
                big("毕业快乐", 60)
                body("交大的门一直开着。樱花、梧桐和第一场雪，每年都还在，常回来看看")
            }
            c.fromProfile && c.graduatesNextYear(y) && !c.postgraduate -> {
                val june = LocalDate(y + 1, 6, 1)
                count((june.toEpochDays() - until.toEpochDays()).toLong(), 80, suf = "天")
                body("离明年 6 月还有这么多天。按学制，那时你就毕业了")
                note("flower", "明年三月底还能再看一次樱花；今年秋天的梧桐，是在学校的最后一季")
                quote("最后一年，慢一点过")
            }
            c.postgraduate -> {
                big("读研第 $next 年", 56)
                body("明年 9 月，是你读研的第 $next 年")
            }
            c.fromProfile -> {
                big(gradeName(next), 80)
                body("明年 9 月，你就是${gradeName(next)}了")
                note("flower", "明年三月底樱花还会开，十一月梧桐还会黄")
            }
            else -> {
                big("第 $next 年", 72)
                body("明年 9 月，是你在交大的第 $next 年")
                note("flower", "明年三月底樱花还会开，十一月梧桐还会黄")
            }
        }
        // 从冬天讲到冬天，最后落在这句
        cite(Quotes.SUMMER_WITHIN)
    }
}

// ── 那一刻：离校返校、节日留校、最晚的一夜、写给你 ─────────────────

private fun seasonOf(d: LocalDate) = SeasonKey.entries.first { d.monthNumber in it.months }

/** 插进季节之间的那几页：日期 → 页面，按日期排。 */
private fun YearReport.momentSlides(): List<Pair<LocalDate, String>> = buildList {
    trips.forEach { add(it.leaveDate to tripSlide(it)) }
    // 除夕和春节挨着，合成一页；中秋另一页
    stays.groupBy { seasonOf(it.date) }.values.forEach { add(it.first().date to staySlide(it)) }
    lateNight?.let { add(it.date to nightSlide(it)) }
}.sortedBy { it.first }

/** 离校与返校：走之前最后一笔、回来第一顿。 */
private fun YearReport.tripSlide(t: Trip): String {
    val (from, to, accent) = seasonColors(seasonOf(t.leaveDate))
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
        quote(when (t.label) {
            "寒假" -> "回家过年，然后回来"
            "暑假" -> "一个长长的夏天之后，又回到这里"
            else -> "放假回家看看"
        })
    }
}

/** 留在学校的节日：除夕、春节一页，中秋一页。 */
private fun YearReport.staySlide(list: List<StayDay>): String {
    val autumn = list.all { it.name == "中秋" }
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
        quote(if (autumn) "家里看到的，也是这一个月亮" else "这个年，是在交大过的")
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
            if (n.examWeek) append("。那是期末周")
        })
        if (n.nights > 1) note("moon", "这一年有 ${n.nights} 个晚上，过了零点你还醒着")
        quote("辛苦了。往后早点睡")
    }
}

/**
 * 写给你：盒子署名的一封短信，拿这一年的数说几句，最后一句「明年见」。
 * 能说的数不到两样（新装、本机几乎没记录）就不写，硬凑的信不如没有。
 */
private fun YearReport.letterSlide(): String? {
    val nights = lateNight?.nights ?: 0
    val kept = listOfNotNull(
        courses?.sections?.takeIf { it > 0 }?.let { "$it 节课" },
        card?.meals?.takeIf { it > 0 }?.let { "$it 顿饭" },
        library?.days?.takeIf { it > 0 }?.let { "$it 天图书馆" },
        nights.takeIf { it > 0 }?.let { "$it 个过了零点的夜晚" },
    )
    if (kept.size < 2) return null
    val lines = buildList {
        add(if (until >= LocalDate(year, 12, 31)) "$year 年过完了。" else "$year 年快要过完了。")
        add("这一年，我替你记下了 " + kept.dropLast(1).joinToString("、") + "，还有 " + kept.last() + "。")
        installedOn?.let { d ->
            when {
                d.year == year -> add("${d.md()}，你第一次打开我。谢谢你愿意让我陪着。")
                d.year < year -> add("这是我陪你的第 ${year - d.year + 1} 年。")
            }
        }
        val stay = stays.firstOrNull()
        when {
            stay != null && stay.name != "中秋" -> add("那个没回家的年，我也记得。")
            stay != null -> add("中秋那天的月亮，我也记得。")
            lateNight != null -> add("那些很晚的夜里，我也在。")
        }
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
private const val MOMENT_CSS = """
.yr-trip,.yr-stay{list-style:none;margin:10px 0 4px;padding:0}
.yr-trip li,.yr-stay li{padding:10px 0;border-bottom:1px dashed rgba(43,38,34,.12);opacity:0;transform:translateY(10px)}
section.on .yr-trip li,section.on .yr-stay li{transition:opacity .5s ease calc(.4s + var(--i,0) * .2s),transform .5s ease calc(.4s + var(--i,0) * .2s);opacity:1;transform:none}
.yr-trip b{font-size:20px;font-weight:900;color:var(--a);font-variant-numeric:tabular-nums;letter-spacing:-.02em;margin-right:10px}
.yr-trip span{font-size:12px;color:rgba(43,38,34,.55)}
.yr-stay b{font-size:13px;font-weight:700;color:var(--a);letter-spacing:.04em}
.yr-trip p,.yr-stay p{margin:4px 0 0;font-size:16.5px;font-weight:600;line-height:1.5;color:#2B2622}
.yr-letter{margin:2px 0 0;padding:14px 18px 10px;border-radius:16px;background:#FFFDF8 repeating-linear-gradient(180deg,transparent 0 33px,rgba(43,38,34,.07) 33px 34px);border:1px solid rgba(43,38,34,.08);box-shadow:0 2px 0 rgba(43,38,34,.04)}
.yr-letter p{margin:0;font-family:"Kaiti SC","STKaiti","KaiTi","楷体","Noto Serif CJK SC","Source Han Serif SC","Songti SC",serif;font-size:17px;line-height:34px;color:#2B2622;opacity:0;transform:translateY(6px)}
section.on .yr-letter p{transition:opacity .7s ease calc(2s + var(--i,0) * .5s),transform .7s ease calc(2s + var(--i,0) * .5s);opacity:1;transform:none}
.yr-letter .yr-sign{text-align:right;color:var(--a)}
@media (max-height:720px){.yr-letter p{font-size:15.5px;line-height:30px}.yr-letter{background-image:repeating-linear-gradient(180deg,transparent 0 29px,rgba(43,38,34,.07) 29px 30px)}}
@media (prefers-reduced-motion:reduce){.yr-trip li,.yr-stay li,.yr-letter p{opacity:1!important;transform:none!important}}
"""

/** SVG 坐标：一位小数、固定用「.」作小数点（跟系统语言区域走会变成「12,5」，整张图就坏了）。 */
private fun Double.c1(): String = String.format(java.util.Locale.ROOT, "%.1f", this)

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

/**
 * 盒子这一年：今年发了几版、多了几颗星、多少人参与。
 * 不在这里放「推荐给同学」的二维码：这页后面就是写给明年、写给你，推广会打断情绪；海报上已经有码了。
 */
private fun YearReport.boxYearSlide(p: ProjectStory): String = slide("盒子这一年", PAPER_FROM, PAPER_TO, monthColor(8), null) {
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
    small("盒子是同学们用课余时间一起做的")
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
            append("<div class=\"pz-top\"><span>岱宗盒子 · 年度手账</span><span>我的 $year</span></div>")
            append("<div class=\"pz-title\" style=\"${fontSize(84)}\"><i class=\"pz-wave\"></i><span>$year</span></div>")
            append("<div class=\"pz-why\">这一年的关键词是「${esc(keyword())}」</div>")
            if (lines.isNotEmpty()) {
                append("<ol class=\"pz-hl\">")
                lines.forEachIndexed { i, h -> append("<li style=\"--i:$i\"><em>${(i + 1).toString().padStart(2, '0')}</em><span>${esc(h)}</span></li>") }
                append("</ol>")
            }
            append("<div class=\"pz-foot\"><div><b>岱宗盒子</b><span>年度手账 · $year</span></div>")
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
body.paper .quote{color:#2B2622}
body.paper .tile{background:#FFFDF8;border-color:rgba(43,38,34,.08);box-shadow:0 2px 0 rgba(43,38,34,.04)}
body.paper .tile .l{color:rgba(43,38,34,.55)}body.paper .tile .v{color:#2B2622}
body.paper .note{color:rgba(43,38,34,.82)}
body.paper .sec{color:var(--a)}
body.paper .hbar .row{color:rgba(43,38,34,.85)}body.paper .hbar .track{background:rgba(43,38,34,.08)}
body.paper .vbars{background:#FFFDF8;border-color:rgba(43,38,34,.08)}
body.paper .vbars .val{color:rgba(43,38,34,.7)}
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
/* 这一年，交大和你：左边日期，右边事件 + 你那天 */
.yr-ev{list-style:none;margin:8px 0 0;padding:0}
.yr-ev li{display:flex;gap:14px;padding:10px 0;border-bottom:1px dashed rgba(43,38,34,.12);opacity:0;transform:translateY(10px)}
section.on .yr-ev li{transition:opacity .45s ease calc(var(--i) * .12s),transform .45s ease calc(var(--i) * .12s);opacity:1;transform:none}
.yr-ev .d{flex:none;width:72px;display:flex;flex-direction:column;align-items:flex-start;gap:2px}
.yr-ev .d b{font-size:20px;font-weight:900;color:var(--c);font-variant-numeric:tabular-nums;letter-spacing:-.02em}
.yr-ev .d span{font-size:11px;color:rgba(43,38,34,.55)}
.yr-ev .t{font-size:14px;line-height:1.5;color:rgba(43,38,34,.88)}
.yr-ev .you{margin-top:4px;font-size:14.5px;color:var(--c);font-weight:600}
.yr-ev .you::before{content:"";display:inline-block;width:14px;height:10px;margin-right:5px;vertical-align:1px;
background:no-repeat center/contain url("data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' viewBox='0 0 14 10'%3E%3Cpath d='M1 1.5c.4 4 2.2 6.3 10 6.6M8.4 5.2 11.3 8 8 9.2' fill='none' stroke='%23888' stroke-width='1.4' stroke-linecap='round' stroke-linejoin='round'/%3E%3C/svg%3E")}
/* 四季：大大的季节字 + 旁边一句手写批注；背景里飘花瓣、萤火、落叶、雪 */
.ssn-h{display:flex;align-items:flex-end;gap:14px;margin:0 0 20px}
.ssn-h b{font-size:clamp(92px,32vw,132px);font-weight:900;line-height:.86;color:var(--a);opacity:0;transform:translateY(-24px) rotate(-8deg)}
section.on .ssn-h b{transition:opacity .5s ease,transform .8s cubic-bezier(.2,1.5,.4,1);opacity:1;transform:none}
.ssn-h div{display:flex;flex-direction:column;gap:6px;padding-bottom:10px}
.ssn-h span{font-size:13px;letter-spacing:.08em;color:rgba(43,38,34,.55)}
.ssn-h em{font-style:normal;font-size:18px;opacity:0}
section.on .ssn-h em{transition:opacity .6s ease .5s;opacity:1}
.ssn-m{margin:4px 0 6px}
.ssn-m .d{font-size:13px;font-weight:700;letter-spacing:.04em;color:var(--a);font-variant-numeric:tabular-nums}
.ssn-m .t{font-size:24px;font-weight:800;margin:2px 0 4px;color:#2B2622}
.ssn-m p{margin:0;font-size:15px;line-height:1.6;color:rgba(43,38,34,.86)}
.ssn-m p.you{margin-top:8px;font-size:17px;font-weight:600}
.ssn-title b{font-size:20px;color:var(--a)}.ssn-title i{font-style:normal;font-size:12px;color:rgba(43,38,34,.45)}
.ssn-fx{position:absolute;inset:0;overflow:hidden;pointer-events:none}
.ssn-fx i{position:absolute;left:var(--x);top:-6%;width:calc(12px * var(--s));height:calc(9px * var(--s));opacity:0}
section.on .ssn-fx i{animation:ssn-fall var(--t) linear var(--d) infinite}
@keyframes ssn-fall{0%{transform:translate(0,0) rotate(0);opacity:0}10%{opacity:.8}85%{opacity:.8}100%{transform:translate(48px,108vh) rotate(340deg);opacity:0}}
.ssn-fx.petal i{background:#F2AFC3;border-radius:80% 0 80% 0}
.ssn-fx.leaf i{background:#DDA03A;border-radius:0 80% 0 80%;width:calc(15px * var(--s));height:calc(10px * var(--s))}
.ssn-fx.snow i{width:calc(7px * var(--s));height:calc(7px * var(--s));border-radius:50%;background:#fff;box-shadow:0 0 5px rgba(63,111,168,.5)}
.ssn-fx.glow i{top:auto;bottom:-4%;width:calc(6px * var(--s));height:calc(6px * var(--s));border-radius:50%;background:#C5DE6E;box-shadow:0 0 10px 3px rgba(197,222,110,.55)}
section.on .ssn-fx.glow i{animation-name:ssn-rise}
@keyframes ssn-rise{0%{transform:translate(0,0);opacity:0}20%{opacity:.9}100%{transform:translate(-36px,-82vh);opacity:0}}
@media (prefers-reduced-motion:reduce){.ssn-fx{display:none}}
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
body.paper .pj-num span{color:rgba(43,38,34,.55)}
body.paper .credits li{color:rgba(43,38,34,.85)}
.yr-stripe{display:flex;gap:3px;margin:-8px 0 14px}.yr-stripe i{flex:1;height:6px;border-radius:3px}
"""
