package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/**
 * 年度总结的 HTML：和学期总结同一套页面骨架（逐块入场、大数字揭晓、导出定格、分享打码、目录），
 * 换一套「纸质年历」的浅色主题——米白纸面、12 个月各一种颜色、封面是一个大大的年份。
 * 学期总结是深夜色调的「回顾」，年度总结是翻开一本年历的感觉，两份放在一起一眼分得开。
 *
 * 文案规矩（学期总结同样适用）：
 * - 只说盒子记下的事（课、卡、图书馆、盒子的使用），不推测记录以外的人生：家庭、感情、钱。
 *   「比见爸妈还多」「发家族群」对父母不在、和家里断了联系的同学是一刀；
 *   春节、中秋留校的可能是没票、家里有事或者没有家可回，不往「家里」引。
 * - 情绪挂在这个人自己的数据上；不写放进谁的报告都成立的抒情，数字说清了就不再补一句。
 * - 一页最多一句引文；盒子少表态（「谢谢你」「我也在」「辛苦了」）。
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
        rareMomentsSlide(),
        extrasSlide(),
        usageSlide(),
        *starSlides(
            zodiac, proofMetrics(taste), monthWheel(), true,
            luckyMonth()?.let { (m, what) -> "${zodiac?.let { "${it}的" } ?: ""}幸运月：$m 月 · $what" }, starLots(), "明年",
        ).toTypedArray(),
        nextYearSlide(),
        letterSlide(),
        posterSlide(logoDataUri),
        // 软件自述和片尾致谢放到海报之后当彩蛋，不打断「写给明年 → 写给你」的情绪收尾
        project?.let { boxYearSlide(it) },
        project?.let { creditsSlide(it, PAPER_FROM, PAPER_TO, monthColor(8), Quotes.YEAR_PEOPLE) },
    )
    val safeCss = ":root{--safe-top:${topInsetPx.coerceAtLeast(64)}px;--safe-bottom:${bottomInsetPx.coerceAtLeast(44)}px}"
    return """<!doctype html><html lang="zh-CN"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover">
<title>$year 年度手账</title><style>$safeCss$CSS$PAPER_CSS$MOMENT_CSS${ReportScene.CSS}</style></head>
<body class="paper">
${introHtml("这一年", year, "年", "", countFrom = year - 12)}
<div class="pbar"><b id="pfill"></b></div>
<button id="tocbtn" class="tocbtn" type="button" aria-label="目录">目录</button>
<main id="deck">${slides.joinToString("")}</main>
<div id="chev" class="chev" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M6 15l6-6 6 6"/></svg></div>
<div id="drawer" class="drawer" aria-hidden="true"><div class="dpanel" role="dialog" aria-modal="true" aria-labelledby="dtitle"><div class="dhead"><span id="dtitle">目录</span><button id="dclose" type="button">关闭</button></div><div id="dlist" class="dlist"></div></div></div>
<script>$JS</script></body></html>"""
}

/** 封面：纸质年历手账扉页——顶栏印章、衬线大年份、12 个月刻度色标、日期与扉页手写题词。 */
private fun YearReport.coverSlide(): String = slide("封面", PAPER_FROM, PAPER_TO, monthColor(1), null) {
    val yearsTag = installedOn?.takeIf { it.year < year }?.let { "用盒子的第 ${year - it.year + 1} 年" }
        ?: "西安交通大学"
    raw(buildString {
        append("<div class=\"yr-book\">")
        append("<div class=\"yr-bhead\"><span>岱宗盒子 · 致 $year</span><b>年历</b></div>")
        append("<div class=\"yr-cover\"><div class=\"yr-year\">")
        year.toString().forEachIndexed { i, ch -> append("<span style=\"--i:$i\">$ch</span>") }
        append("</div><div class=\"yr-months\">")
        for (m in 1..12) {
            val passed = LocalDate(year, m, 1) <= until
            append("<span style=\"--c:${monthColor(m)};--i:$m\" class=\"${if (passed) "" else "off"}\"><i></i><em>$m</em></span>")
        }
        append("</div></div>")
        append("<div class=\"yr-bmeta\"><span>${from.md()} — ${until.md()}</span><span>${esc(yearsTag)}</span></div>")
        append("<p class=\"yr-epigraph hand\">梧桐绿了又黄——小岱、交大，和你的 $year</p>")
        append("</div>")
    })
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
    SeasonKey.WINTER_START -> "掀开食堂门帘是一身白气"
    SeasonKey.SPRING -> "梧桐絮又飘起来了"
    SeasonKey.SUMMER -> "单车座晒得烫手"
    SeasonKey.AUTUMN -> "彭康路在铺金"
    SeasonKey.WINTER_END -> "主楼里外两重天"
}

/** 这一季没有写到具体的校园事件时的开头（没写到的年份都走这里），只说每年都成立的事。 */
private fun seasonScene(key: SeasonKey): String = when (key) {
    SeasonKey.WINTER_START -> "一月考完最后一门，终于解放了"
    SeasonKey.SPRING -> "三月底樱花开的时候，你有没有停下来拍一张"
    SeasonKey.SUMMER -> "晚上八点天还亮着，那么长的白天，后来都去哪了呢"
    SeasonKey.AUTUMN -> "九月回来，宿舍楼下的梧桐还绿着"
    SeasonKey.WINTER_END -> "十二月，起床全靠意志力"
}

/** 每一季配的一句。 */
private fun seasonQuote(key: SeasonKey): Pair<String, String> = when (key) {
    SeasonKey.WINTER_START -> Quotes.YEAR_WINTER_START
    SeasonKey.SPRING -> Quotes.YEAR_SPRING
    SeasonKey.SUMMER -> Quotes.SUMMER
    SeasonKey.AUTUMN -> Quotes.YEAR_AUTUMN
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
                // 有那几天的记录就把校园画面和「你」咬合在一起；没有才写场景本身
                val youLine = m.you?.let { formatSeasonMomentYou(s.key, m.span, it) }
                append(youLine?.let { "<p class=\"you hand\">${esc(it)}</p>" } ?: "<p>${esc(m.line)}</p>")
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
        big("%.2f".formatReportFields(g.gpa), 76, sens = true)
        small("GPA · 包括去年秋季学期（1 月出的分）、今年春季和小学期")
        fact("课程", "${g.count} 门", "book")
        fact("学分", "%.1f".formatReportFields(g.credits), "star")
        g.best?.let { fact("最高分", scoreLabel(it), "medal") }
        if (g.top95 > 0) fact("95 分以上", "${g.top95} 门", "sparkle")
        g.best?.let {
            val high = (equivalentScore(it) ?: 0.0) >= 90.0
            note(
                "medal",
                if (high) "「${it.courseName}」拿了 ${scoreLabel(it)}，查到这门的时候，嘴角压不住了吧"
                else "今年最拿手的是「${it.courseName}」，${scoreLabel(it)}"
            )
        }
        quote(
            if (g.gpa >= 3.8) "${g.count} 门课，点开教务系统那天，应该松了好大一口气"
            else "${g.count} 门课都出完分了，关掉教务系统，去吃顿好的吧"
        )
    }
}

private fun YearReport.spendSlide(): String? = card?.let { c ->
    slide("一年的花销", PAPER_FROM, PAPER_TO, monthColor(4), null) {
        lead("wallet", "这一年校园卡一共花了")
        count(c.spend.toLong(), 66, pre = "¥", sens = true)
        if (c.isPartial) small("本机的流水从 ${c.firstTx?.time?.take(10)?.let { LocalDate.parse(it).md() } ?: "年中"} 开始，前面的没算进来")
        raw(monthCurve(c.monthly, until.monthNumber))
        c.priciestDay?.let { (d, v) -> note("coin", "花得最多的一天是 ${d.md()}，¥%.0f".formatReportFields(v)) }
        c.topCanteen?.let { (name, n) -> note("store", "去得最多的是$name，$n 次") }
        if (c.meals >= 100) quote("一年 ${c.meals} 顿饭，不管哪天多忙，至少没饿着自己")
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
    val closing = card?.topWindow?.let { (name, n) -> "${name}你去了 $n 次，窗口的阿姨大概都眼熟你了" }
        ?: card?.topCanteen?.takeIf { it.second >= 10 }?.let { (name, n) -> "${name}去了 $n 次，不知道吃什么的时候，脚步多半往那儿拐" }
        ?: (library?.topSeat ?: library?.topArea)?.takeIf { it.second >= 15 }?.let { (name, n) -> "${name}你去了 $n 次，心里乱的时候，坐到那儿就踏实了" }
        ?: "今年的 C 位，就是它们了"
    return slide("年度之最", PAPER_FROM, PAPER_TO, monthColor(9), null) {
        lead("medal", "年度之最")
        bests.forEach { (l, v, ic) -> fact(l, v, ic) }
        quote(closing)
    }
}

/** 打破日常的那几次：紧接在年度之最之后，一常一变。不够 2 条就不出。 */
private fun YearReport.rareMomentsSlide(): String? {
    if (rareMoments.size < 2) return null
    return slide("打破日常的几天", PAPER_FROM, PAPER_TO, monthColor(5), null) {
        lead("sparkle", "打破日常的几天")
        raw(buildString {
            append("<ol class=\"yr-ev\">")
            rareMoments.forEachIndexed { i, r ->
                append("<li style=\"--c:${monthColor(5)};--i:$i\"><div class=\"d\"><b>${r.date.dot()}</b><span>${esc(r.tag)}</span></div><div class=\"t\">${esc(r.line)}</div></li>")
            }
            append("</ol>")
        })
        quote("每天都是差不多的路线，偏偏就记住了这几天")
    }
}

/** 零散几块合成一页：图书馆、待办、小游戏、小岱、体测。 */
private fun YearReport.extrasSlide(): String? {
    val extras = buildList {
        library?.let { add(Triple("图书馆", "约座 ${it.days} 天", "pin")) }
        todos?.takeIf { it.created > 0 }?.let { add(Triple("待办", "完成 ${it.done}/${it.created} 件", "check")) }
        games?.takeIf { it.minutes > 0 }?.let { add(Triple("小游戏", "${it.minutes} 分钟", "game")) }
        agent?.let { add(Triple("和小岱", "聊了 ${it.messages} 句", "chat")) }
        // 只给等级不给分数；没测过的说清楚补测，不和图书馆、小游戏并排轻描淡写
        fitness?.let { fit ->
            val grade = fit.split(" · ").lastOrNull { it in FITNESS_GRADES }
            add(Triple("体测", if (fitnessFailed(fit)) "这次没测过，补测还有机会" else grade ?: fit, "run"))
        }
    }
    if (extras.size < 2) return null
    val closing = when {
        (agent?.messages ?: 0) >= 50 -> "和小岱聊的那 ${agent!!.messages} 句里，藏着不少半夜才冒出来的念头吧"
        (games?.minutes ?: 0) >= 60 -> "课余玩了 ${games!!.minutes} 分钟小游戏，劳逸结合嘛"
        (todos?.done ?: 0) >= 20 -> "${todos!!.done} 件事一件件划掉，划掉的那一下，挺爽的吧"
        (library?.days ?: 0) >= 30 -> "去了 ${library!!.days} 天图书馆，有几天走出来，天已经黑透了吧"
        else -> null
    }
    return slide("这一年还有这些", PAPER_FROM, PAPER_TO, monthColor(8), null) {
        lead("sparkle", "这一年还有这些")
        extras.forEach { (l, v, ic) -> fact(l, v, ic) }
        closing?.let { quote(it) }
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
        installedOn?.let { d ->
            when {
                d.year == year -> note("heart", "${d.md()} 第一次点开，不知不觉陪你走到年底了")
                d.year < year -> note("heart", "从 ${d.year} 年装上算起，在手机里陪你第 ${year - d.year + 1} 年了")
            }
        }
        quote(
            if (u.payCodeOpens >= 50) "赶早八、排队亮码的那些早晨，它一直在你兜里"
            else "查课表、看成绩，点开它成了习惯"
        )
    }
}

private val GRADE_NAMES = listOf("一", "二", "三", "四", "五", "六", "七", "八")

/** 校龄的汉字写法：130 → 一百三十，105 → 一百零五。只用到 100–199。 */
private fun cnAge(n: Int): String {
    val d = "零一二三四五六七八九"
    if (n !in 100..199) return n.toString()
    val r = n % 100
    return "一百" + when {
        r == 0 -> ""
        r < 10 -> "零" + d[r]
        r % 10 == 0 -> d[r / 10] + "十"
        else -> d[r / 10] + "十" + d[r % 10]
    }
}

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
            body((intake.opening?.let { "${it.md()}，" } ?: "") + "你和 ${intake.people}研究生新同学一起，开始在交大的新一程")
            note("heart", "入学这年，正好赶上交大 ${YearEvents.schoolAge(y)} 岁、西迁 ${YearEvents.westMigrationYears(y)} 周年")
        } else {
            big("读研第 $n 年", 52)
            body("工位、食堂、宿舍，三点一线跑了一年，偶尔也出去透透气")
        }
        grad?.let { note("medal", "${it.postgradDay.md()}，${it.postgrad} 名研究生在创新港毕业，也许里面有带过你的师兄师姐") }
        return@slide
    }
    val intake = YearEvents.undergradIntake[c.enrollYear]
    when {
        c.enrollYear == y && c.fromProfile -> {
            celebrate = true
            big(intake?.people ?: "第 1 年", 64)
            body("交大${cnAge(YearEvents.schoolAge(y))}岁这年，收到最好的礼物，是你们来了")
            intake?.note?.let { small(it) }
            note("heart", "也是西迁 ${YearEvents.westMigrationYears(y)} 周年")
        }
        // 毕业的先判断：毕业典礼人数只录到有报道的年份，没有时也不能掉到下面「九月成了大五」那支
        c.graduatedThisYear(y) -> {
            celebrate = true
            if (grad != null) {
                big("${grad.undergrad} 名", 64)
                body("${grad.undergradDay.md()}，你和 ${grad.undergrad} 名本科同学一起结束了本科这一程")
            } else {
                big("毕业了", 64)
                body("今年 6 月，你结束了本科这一程")
            }
            intake?.let { note("calendar", "${c.enrollYear} 年秋天一起进校的 ${it.people}同学，这一年各奔前程了，有空记得约一顿") }
        }
        c.fromProfile -> {
            big(gradeName(n), 80)
            body(
                if (c.graduatesNextYear(y)) "好多再普通不过的日子，都在悄悄变成最后一次"
                else "课业最重的一段路，你正走在这中间"
            )
            intake?.let { note("calendar", "${c.enrollYear} 年秋天，你和 ${it.people}同学一起走进交大") }
            YearEvents.undergradIntake[y]?.let { note("heart", "今年 9 月，交大又来了 ${it.people}学弟学妹") }
            grad?.let { note("medal", "${grad.undergradDay.md()}，${grad.undergrad} 名学长学姐毕业了，也许有带过你的人，想他们就发个消息吧") }
        }
        else -> {
            big("第 $n 年", 72)
            body(intake?.let { "${c.enrollYear} 年秋天，你和 ${it.people}同学一起走进交大" } ?: "这是你在交大的第 $n 年")
            YearEvents.undergradIntake[y]?.let { note("heart", "今年 9 月，交大又来了 ${it.people}学弟学妹") }
            grad?.let { note("medal", "${grad.undergradDay.md()}，${grad.undergrad} 名学长学姐毕业了，也许有带过你的人，想他们就发个消息吧") }
        }
    }
}

/** 你在交大的这几年：入学以来每学期的 GPA 连成一条线，加几项累计。只拿成绩说，别的数据回溯不了这么久。 */
private fun YearReport.journeySlide(j: Journey, c: Cohort): String = slide("这几年", PAPER_FROM, PAPER_TO, monthColor(10), null) {
    lead("book", "你在交大的这几年")
    count(j.courses.toLong(), 72, suf = "门课")
    small("从 ${c.enrollYear} 年秋天拖着箱子进校，到现在已经通过了 ${"%.1f".formatReportFields(j.credits)} 学分")
    raw(termCurve(j.terms))
    val sorted = j.terms.sortedByDescending { it.second }
    // 「最高」要真的拉开（比第二高 0.05 以上）；首尾差 0.3 以上才说涨了。往下走的不说
    if (sorted.size >= 3 && sorted[0].second - sorted[1].second >= 0.05) {
        note("medal", "${sorted[0].first}的 GPA %.2f，是最高的一学期".formatReportFields(sorted[0].second))
    }
    val rise = j.terms.last().second - j.terms.first().second
    if (rise >= 0.3) note("chart", "从${j.terms.first().first}到${j.terms.last().first}，GPA 涨了 %.2f".formatReportFields(rise))
    if (j.top95 > 0) note("sparkle", "拿过 ${j.top95} 门 95 分以上")
    j.best?.let { note("trophy", "分数最高的是「${it.courseName}」，${scoreLabel(it)}") }
    if (j.madeUp > 0) note("heart", "挂过的 ${j.madeUp} 门，后来一门一门都补回来了，成绩单上没留下欠账")
    if (rise < 0.3 && j.top95 == 0 && j.madeUp == 0) note("check", "好几个学期都没掉过链子，一门一门，稳稳当当")
    quote("从${j.terms.first().first}到现在，${j.courses} 门课，好些老师和同桌的名字，现在还能想起来吧")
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
            append("<text class=\"pk sens\" x=\"${px.c1()}\" y=\"${(py - 10).c1()}\">${"%.2f".formatReportFields(terms[i].second)}</text>")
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
                body(
                    if (c.postgraduate) "这是你读研的最后一本手账，愿往后的路顺顺当当"
                    else "这是你本科的最后一本手账，以后不用再定早八的闹钟了"
                )
                note("heart", "祝往后的日子三餐按时，常有好觉")
            }
            c.fromProfile && c.graduatesNextYear(y) && !c.postgraduate -> {
                val june = LocalDate(y + 1, 6, 1)
                count((june.toEpochDays() - until.toEpochDays()).toLong(), 80, suf = "天")
                body("本科剩下的日子，已经在按天倒数了")
                note("flower", "明年三月底还能再看一次樱花，今年秋天的梧桐，是本科的最后一季")
                note(
                    "heart",
                    if ((lateNight?.nights ?: 0) >= 15) "今年熬了 ${lateNight!!.nights} 个深夜，祝明年写毕设时一切顺手，夜里都能早点睡个安稳觉"
                    else "祝毕业前剩下的这半年不留遗憾，能去往你真正想去的地方"
                )
                quote("能一块儿吃饭的人都还在，多约几顿吧")
            }
            c.postgraduate -> {
                big("读研第 $next 年", 56)
                body("工位和食堂都熟门熟路了，新的一年，也记得抬头看看天")
                note("heart", "祝明年手头的实验和论文都少走弯路，早点忙完出来晒晒太阳")
            }
            c.fromProfile -> {
                big(gradeName(next), 80)
                body(
                    if (c.graduatesNextYear(y + 1)) "明年秋天就进毕业年级了，想约的人早点约，想上的课早点选"
                    else "哪个食堂好吃、哪条路近，你已经门儿清了"
                )
                note("flower", "三月底樱花还会开，十一月梧桐还会黄")
                note("heart", nextYearBlessing())
            }
            else -> {
                big("第 $next 年", 72)
                body("在交大的第 $next 年，慢慢走，好日子还长")
                note("flower", "三月底樱花还会开，十一月梧桐还会黄")
                note("heart", nextYearBlessing())
            }
        }
        // 从冬天讲到冬天，最后落在这句
        cite(Quotes.SUMMER_WITHIN)
    }
}

/** 按这一年最显著的日常痕迹给一句贴身的新年祝愿。 */
private fun YearReport.nextYearBlessing(): String = when {
    (courses?.early ?: 0) >= 35 -> "今年赶了 ${courses!!.early} 次早八，祝明年的课表能让你多睡几个好觉"
    (lateNight?.nights ?: 0) >= 15 -> "今年熬了 ${lateNight!!.nights} 个深夜，祝明年少一点半夜赶工，早点休息"
    (library?.days ?: 0) >= 30 -> "祝明年去图书馆时，常坐的那个位置总给你留着"
    else -> "祝明年常去的食堂窗口不排队，想见的人常能约上"
}

/** 季节校园事件 + 你的记录：把「樱花开的那周 / 梧桐节那周 / 下雪那两天」和你的具体痕迹咬合出画面感。 */
private fun formatSeasonMomentYou(key: SeasonKey, span: String, you: String): String = when {
    key == SeasonKey.SPRING && you.startsWith("上了 ") -> "$span，你$you，下课路过樱花道时，应该抬头看过吧"
    key == SeasonKey.SPRING && you.contains("图书馆") -> "樱花道上人挤人的那周，你$you"
    key == SeasonKey.AUTUMN && you.contains("图书馆") -> "彭康路铺满金黄的那周，你$you，走出门天大概都快黑了"
    key == SeasonKey.WINTER_END && you.startsWith("上了 ") -> "$span，踩着雪去$you，教室里暖气挺足的吧"
    key == SeasonKey.WINTER_END && you.contains("吃了") -> "$span，你$you，还好有口热的"
    else -> "$span，你$you"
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
private fun YearReport.letterSlide(): String? {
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
private fun Double.c1(): String = reportDecimal(this, 1)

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
    small(
        if (p.people > 0) "写盒子的 ${p.people} 个人，大多也在交大上课，说不定你们在食堂排过同一队"
        else "写盒子的人大多也在交大上课，说不定你们在食堂排过同一队"
    )
}

/** 年度海报：大年份 + 关键词 + 几条这一年最有记忆点的数字，和学期海报同一套入场（翻起、盖章、彩带）。 */
private fun YearReport.posterSlide(logo: String?): String {
    val busiest = (courses?.perMonth ?: card?.monthly?.map { it.toInt() })?.withIndex()?.maxByOrNull { it.value }?.index?.plus(1) ?: 1
    val c1 = monthColor(busiest)
    val c2 = monthColor((busiest + 5) % 12 + 1)
    val kw = keyword()
    val why = when (kw) {
        "三餐" -> "一日三餐，把自己照顾得很好"
        "寻味" -> "把食堂吃了个遍，哪个窗口好吃，问你就对了"
        "满课" -> "课表排得满满当当，教学楼之间的路，闭着眼都能走"
        "早起" -> "那么多个早八，你见过这座校园最早醒来的样子"
        "丰收" -> "一年的课都过来了，出分那几天，总算能松口气"
        "自习" -> "图书馆那个座位，陪你熬过了好多个下午"
        "守夜" -> "那么多个夜里还醒着，新的一年，早点睡吧"
        "长伴" -> "一年到头，天天打卡"
        "好奇" -> "这一年冒出来的许多好奇，你都认真去寻找过答案"
        "计划" -> "再乱的日子，到你手里都能理出头绪"
        "手谈" -> "忙里偷闲下几盘棋，这一年也有慢下来的时候"
        else -> "普普通通的一年，回头看，也有不少想记住的时候"
    }
    val lines = buildList {
        card?.topCanteen?.let { (name, n) -> add("去了 $n 次$name") }
        courses?.early?.takeIf { it > 0 }?.let { add("赶了 $it 次早八") }
        courses?.let { add("上了 ${it.courses} 门课、${it.sections} 节") }
        library?.let { add("图书馆约座 ${it.days} 天") }
        lateNight?.let { add("最晚的一夜熬到${if (it.clock == "零点多") "零点多" else "凌晨 ${it.clock}"}") }
        card?.let { add("吃了 ${it.meals} 顿饭") }
        usage?.let { add("打开盒子 ${it.launches} 次") }
    }.take(5)
    return slide("年度海报", PAPER_FROM, PAPER_TO, c1, null, id = "poster-slide") {
        celebrate = true
        raw(buildString {
            append("<div class=\"pz\" style=\"--c1:$c1;--c2:$c2\"><b class=\"pz-orb\"></b><div class=\"pz-card\"><b class=\"pz-holo\"></b>")
            append("<div class=\"pz-kw\" aria-hidden=\"true\">${esc(kw)}</div>")
            append("<div class=\"yr-stripe\">${(1..12).joinToString("") { "<i style=\"background:${monthColor(it)}\"></i>" }}</div>")
            append("<div class=\"pz-top\"><span>岱宗盒子 · 致 $year</span><span>我的 $year</span></div>")
            append("<div class=\"yr-head\"><div class=\"pz-title\" style=\"${fontSize(84)}\"><i class=\"pz-wave\"></i><span>$year</span></div><span class=\"yr-seal\">${esc(kw)}</span></div>")
            append("<div class=\"pz-why\">${esc(why)}</div>")
            if (lines.isNotEmpty()) {
                append("<ol class=\"pz-hl\">")
                lines.forEachIndexed { i, h -> append("<li style=\"--i:$i\"><em>${(i + 1).toString().padStart(2, '0')}</em><span>${esc(h)}</span></li>") }
                append("</ol>")
            }
            append("<div class=\"pz-foot\"><div><b>岱宗盒子</b><span>致 $year</span></div>")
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
/* 封面：纸质年历手账扉页卡片，衬线大年份逐字落下，12 个月刻度色标依次亮起 */
.yr-book{width:100%;box-sizing:border-box;background:#FFFDF8;border:1px solid rgba(43,38,34,.13);border-radius:18px;padding:26px 22px 24px;box-shadow:inset 8px 0 0 rgba(43,38,34,.025),0 14px 36px rgba(43,38,34,.07),0 2px 0 rgba(43,38,34,.05)}
.yr-bhead{display:flex;align-items:center;justify-content:space-between;padding-bottom:16px;border-bottom:1px solid rgba(43,38,34,.09)}
.yr-bhead span{font-size:12px;letter-spacing:.14em;color:rgba(43,38,34,.58);font-weight:600}
.yr-bhead b{font-size:11px;font-weight:700;letter-spacing:.14em;color:#C84B31;border:1px solid rgba(200,75,49,.55);border-radius:4px;padding:2px 6px 2px 7px;line-height:1.2}
.yr-cover{margin:24px 0 20px}
.yr-year{font-family:"Songti SC","Noto Serif CJK SC","Source Han Serif SC",Georgia,serif;font-size:clamp(76px,25vw,122px);font-weight:800;line-height:.92;letter-spacing:-.03em;color:#231E1A;display:flex;justify-content:center}
.yr-year span{display:inline-block;opacity:0;transform:translateY(-28px)}
section.on .yr-year span{transition:opacity .55s ease calc(var(--i) * .1s),transform .7s cubic-bezier(.2,1.3,.4,1) calc(var(--i) * .1s);opacity:1;transform:none}
.yr-months{display:grid;grid-template-columns:repeat(12,1fr);gap:5px;margin:24px 0 0}
.yr-months span{display:flex;flex-direction:column;align-items:center;gap:5px;opacity:0;transform:translateY(6px)}
section.on .yr-months span{transition:opacity .35s ease calc(.45s + var(--i) * .045s),transform .4s ease calc(.45s + var(--i) * .045s);opacity:1;transform:none}
.yr-months i{display:block;width:100%;height:6px;border-radius:3px;background:var(--c)}
.yr-months span.off i{background:transparent;border:1px dashed rgba(43,38,34,.24);box-sizing:border-box}
.yr-months em{font-style:normal;font-size:10px;color:rgba(43,38,34,.45);font-variant-numeric:tabular-nums}
.yr-bmeta{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:12px 0;border-top:1px dashed rgba(43,38,34,.14);border-bottom:1px dashed rgba(43,38,34,.14);font-size:12px;color:rgba(43,38,34,.58);font-variant-numeric:tabular-nums}
.yr-epigraph{margin:18px 0 0;padding-left:12px;border-left:2px solid rgba(200,75,49,.45);font-size:17px;line-height:1.65;color:#3A312A;opacity:0;transform:translateY(8px)}
section.on .yr-epigraph{transition:opacity .65s ease .95s,transform .65s ease .95s;opacity:1;transform:none}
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
body.paper .pz-kw{font-family:"Songti SC","Noto Serif CJK SC","Source Han Serif SC","STSong",serif;font-weight:700;color:var(--c1);-webkit-text-stroke:0;letter-spacing:.08em;-webkit-mask-image:linear-gradient(180deg,#000 38%,transparent 100%);mask-image:linear-gradient(180deg,#000 38%,transparent 100%)}
body.paper section.on .pz-kw{opacity:.13}
.yr-head{display:flex;align-items:baseline;gap:12px}
.yr-seal{display:inline-flex;align-items:center;padding:3px 9px;border-radius:6px;border:1px solid color-mix(in srgb,var(--c1) 52%,transparent);background:color-mix(in srgb,var(--c1) 8%,transparent);color:var(--c1);font-family:"Songti SC","Noto Serif CJK SC","Source Han Serif SC","STSong",serif;font-size:15px;font-weight:700;letter-spacing:.16em;line-height:1.25}
body.paper .cta{background:rgba(43,38,34,.04);color:#2B2622;border-color:rgba(43,38,34,.22)}
body.paper .pj-num span{color:rgba(43,38,34,.55)}
body.paper .credits li{color:rgba(43,38,34,.85)}
.yr-stripe{display:flex;gap:3px;margin:-8px 0 14px}.yr-stripe i{flex:1;height:6px;border-radius:3px}
"""

/** 体测摘要里的等级字样（摘要格式「总分 · 学年 · 等级」）。 */
private val FITNESS_GRADES = setOf("优秀", "良好", "及格", "不及格", "合格", "不合格")
