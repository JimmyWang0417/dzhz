// l10n-ignore-file — 生成中文手账文档的 HTML 模板，正文与历史手账使用相同语言。
package com.xjtu.toolbox.termreport

/** SVG 坐标：一位小数、固定用「.」作小数点（跟系统语言区域走会变成「12,5」，整张图就坏了）。 */
internal fun Double.c1(): String = reportDecimal(this, 1)

/** 12 个月的花销曲线：一笔画出来，每个月一个彩色的点。[lastMonth] 之后的月份还没到，不画。 */
internal fun monthCurve(monthly: List<Double>, lastMonth: Int): String {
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
internal fun YearReport.boxYearSlide(p: ProjectStory): String = slide("盒子这一年", PAPER_FROM, PAPER_TO, monthColor(8), null) {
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
internal fun YearReport.posterSlide(logo: String?): String {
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
internal val PAPER_CSS by lazy { reportAsset("year.css") }

/** 体测摘要里的等级字样（摘要格式「总分 · 学年 · 等级」）。 */
internal val FITNESS_GRADES = setOf("优秀", "良好", "及格", "不及格", "合格", "不合格")
