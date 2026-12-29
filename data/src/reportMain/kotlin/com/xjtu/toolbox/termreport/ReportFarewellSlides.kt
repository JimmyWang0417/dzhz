// l10n-ignore-file — 手账正文中的诗词引文及毕业寄语。
package com.xjtu.toolbox.termreport

import kotlinx.datetime.LocalDate

/**
 * 两份总结里插的引文：一句话 → 作者和出处。每句只用在一处，跟那一页的场景对得上；外国作家用流传最广的中译。
 * 不收劝学、励志一类（「三更灯火五更鸡」）：这份总结不该再催人用功。
 */
/** 封面上的落款。 */
internal const val BRAND_LINE = "岱宗盒子 · 学期手账"

/** 「2025-2026-1」→ 学年小字 +「第一学期」大字（逐字落下）；学期码认不出就用学校给的名字。 */
internal fun TermReport.coverTitle(): String {
    val m = Regex("""^(\d{4})-(\d{4})-([123])$""").find(term.code)
    val year = m?.let { "${it.groupValues[1]}—${it.groupValues[2]} 学年" }.orEmpty()
    val name = when (m?.groupValues?.get(3)) {
        "1" -> "第一学期"
        "2" -> "第二学期"
        "3" -> "小学期"
        else -> termName
    }
    return buildString {
        append("<div class=\"tc-brand\">$BRAND_LINE</div>")
        if (year.isNotEmpty()) append("<div class=\"tc-year\">$year</div>")
        append("<div class=\"tc-term\">")
        name.forEachIndexed { i, ch -> append("<span style=\"--i:$i\">${esc(ch.toString())}</span>") }
        append("</div>")
    }
}

/** 这学期每一周你在盒子里留下的记录（上课、刷卡、图书馆……合起来）：一周一根柱子，没记录的周是一道淡线。 */
internal fun TermReport.weekStrip(weeks: Int): String {
    val offset = start.dayOfWeek.ordinal
    val perWeek = IntArray(weeks)
    daily.forEachIndexed { i, n -> ((i + offset) / 7).takeIf { it < weeks }?.let { perWeek[it] += n } }
    val max = perWeek.maxOrNull()?.takeIf { it > 0 } ?: 1
    return "<div class=\"tc-weeks\" aria-hidden=\"true\">" + perWeek.withIndex().joinToString("") { (i, n) ->
        if (n == 0) "<i class=\"off\" style=\"--i:$i\"></i>"
        else "<i style=\"--i:$i;--v:${frac(n.toFloat() / max, 0.08f)}\"></i>"
    } + "</div>"
}

/** 盒子陪你的第几个学期；这学期才装的不说第几个（可能只是换了手机）。 */
internal fun TermReport.companionLine(): String = companionTerms?.takeIf { it >= 2 }
    ?.let { "用盒子的第 $it 个学期" } ?: "西安交通大学"

internal object Quotes {
    val NEW_YEAR = "我们所谓的开始往往就是结束，而结束就是一个新的开始。" to "T.S. 艾略特《小吉丁》"
    val SPRING = "凌晨四点钟，看到海棠花未眠。" to "川端康成《花未眠》"
    val SUMMER = "人生如逆旅，我亦是行人。" to "苏轼《临江仙·送钱穆父》"
    val AUTUMN = "主啊，是时候了。夏日曾经很盛大。" to "里尔克《秋日》，冯至译"
    val FIRST_SNOW = "人生到处知何似，应似飞鸿踏雪泥。" to "苏轼《和子由渑池怀旧》"
    /** 原文下一句是「以有涯随无涯，殆已」：放在成绩页，算是给分数降降温。 */
    val GRADES = "吾生也有涯，而知也无涯。" to "《庄子·养生主》"
    val LIBRARY = "天堂应该是图书馆的模样。" to "博尔赫斯"
    val POETIC = "一个人只拥有此生此世是不够的，他还应该拥有诗意的世界。" to "王小波"
    val PEOPLE = "无穷的远方，无数的人们，都和我有关。" to "鲁迅《“这也是生活”……》"
    val SUMMER_WITHIN = "在隆冬，我终于知道，我身上有一个不可战胜的夏天。" to "加缪"

    // 年度总结里和学期总结同位置的页换一句，两份放一起看不重样；去掉翻译腔重和课本烂大街句
    val YEAR_WINTER_START = "太阳，它每时每刻都是夕阳也都是旭日。" to "史铁生《我与地坛》"
    val YEAR_SPRING = "一定要爱着点什么，恰似草木对光阴的钟情。" to "汪曾祺《人间草木》"
    val YEAR_AUTUMN = "秋风生渭水，落叶满长安。" to "贾岛《忆江上吴处士》"
    val YEAR_GRADES = "我知道什么？" to "蒙田《随笔集》"
    val YEAR_EXTRAS = "我步入丛林，因为我希望生活得有意义。" to "梭罗《瓦尔登湖》"
    val YEAR_PEOPLE = "没有人是一座孤岛。" to "约翰·多恩《沉思录》"
}

/** 盒子署名的一句收尾：这学期你走过的几样 + [bye]。能说的不到两样就不写（返回 null，调用处换成普通的一句）。 */
internal fun TermReport.boxNote(bye: String): String? {
    val kept = listOfNotNull(
        courses?.totalSections?.takeIf { it > 0 }?.let { "上了 $it 节课" },
        card?.meal?.meals?.takeIf { it > 0 }?.let { "吃了 $it 顿饭" },
        usage?.lateNightCount?.takeIf { it > 0 }?.let { "熬过 $it 个过了零点的夜晚" },
    )
    if (kept.size < 2) return null
    return "<div class=\"tc-note hand\"><p>这学期你${esc(kept.joinToString("，"))}。</p>" +
        "<p>${esc(bye)}</p><p class=\"tc-sign\">—— 岱宗盒子</p></div>"
}

/**
 * 毕业那学期的最后两页：先是「本科/读研这一程的最后一次」（最后一节课、离校前最后一顿、最后一次刷卡），
 * 再是抛帽——和多少同学一起毕业、哪年一起走进交大，最后盒子说一句毕业快乐（不预设离开交大，避免误伤留校深造同学）。
 */
internal fun TermReport.farewellSlides(f: Farewell): List<String> = buildList {
    val stage = if (f.postgraduate) "读研" else "本科"
    if (f.lastClass != null || f.lastMeal != null) add(slide("最后一次", "#1C1626", "#40283A", "#FDBA74", null) {
        raw(ReportScene.friends())
        lead("clock", "${stage}这一程的最后一次")
        raw(buildString {
            append("<ol class=\"fw-list\">")
            var i = 0
            fun row(d: LocalDate, title: String, line: String, you: String?) {
                append("<li style=\"--i:${i++}\"><div class=\"d\"><b>${d.monthNumber}.${d.dayOfMonth}</b><span>${esc(title)}</span></div>")
                append("<div class=\"t\">${esc(line)}${you?.let { "<em class=\"hand\">${esc(it)}</em>" }.orEmpty()}</div></li>")
            }
            f.lastClass?.let { c -> row(c.date, "最后一节课", "「${c.course}」", c.teacher?.let { "${it}老师" }) }
            f.lastMeal?.let { (d, at) -> row(d, "离校前最后一顿", at, null) }
            f.lastSwipe?.let { (d, at) -> row(d, "最后一次刷卡", at, null) }
            append("</ol>")
        })
        if (f.lastMeal == null && f.lastClass != null) small("离校以后再刷新一次，这里会补上最后一顿和最后一次刷卡")
        quote(if (f.lastClass != null) "那天走出教室的时候，还不知道那是最后一节" else "那天刷完卡的时候，大概没留意那是离校前最后一笔")
    })
    add(slide("毕业", "#18142E", "#3A2758", "#FBCFE8", null) {
        celebrate = true
        raw(ReportScene.graduate())
        val who = if (f.postgraduate) "研究生" else "本科"
        val c = f.ceremony
        if (c != null) {
            big("${c.second} 名", 64)
            body("${c.first.md()}，你和 ${c.second} 名${who}同学一起结束了${stage}这一程")
        } else {
            big("毕业了", 64)
            body("这学期结束，${stage}这一程就圆满收官了")
        }
        if (!f.postgraduate) YearEvents.undergradIntake[f.enrollYear]?.let { note("calendar", "${f.enrollYear} 年秋天，你们 ${it.people}同学一起走进交大") }
        boxNote("毕业快乐，愿往后的日子三餐按时，去往想去的地方。")?.let { raw(it) } ?: quote("毕业快乐，愿往后的路越走越宽阔")
    })
}

/** 毕业那两页的样式（深色底上）。 */
internal val FAREWELL_CSS by lazy { reportAsset("farewell.css") }

/** 揭晓的大数字外面手画的一圈：起笔和收笔不闭合、略微出头，像随手圈的。 */
internal const val HAND_RING = "<svg class=\"hand-ring\" viewBox=\"0 0 200 80\" preserveAspectRatio=\"none\" aria-hidden=\"true\">" +
    "<path pathLength=\"100\" d=\"M26 30C46 9 160 4 186 28 C204 46 168 72 104 74 C44 76 6 62 12 40 C16 26 40 16 66 13\"/></svg>"

/** 收尾那句底下手画的一道波浪线。 */
internal const val HAND_UNDERLINE = "<svg class=\"hand-ul\" viewBox=\"0 0 120 12\" aria-hidden=\"true\">" +
    "<path pathLength=\"100\" d=\"M3 8C18 3 28 11 44 6S74 3 90 7 110 9 117 4\"/></svg>"

/** 大字随屏宽缩放：400px 宽时正好是设计值，窄屏最多缩到 72%，宽屏不再放大。 */
internal fun fontSize(px: Int) = "font-size:clamp(${(px * 0.72).toInt()}px,${px / 4.0}vw,${px}px)"

/** "06:48" → 6.8 */
internal fun hourOf(hm: String): Float =
    (hm.substringBefore(':').toIntOrNull() ?: 0) + (hm.substringAfter(':', "0").toIntOrNull() ?: 0) / 60f
