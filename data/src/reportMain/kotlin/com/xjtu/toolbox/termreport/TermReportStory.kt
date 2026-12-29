// l10n-ignore-file — 写入手账的中文评语、标签和建议词库。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.LocalDate

/**
 * 学期总结的「讲法」：称号、学期之最、写给下学期。
 * 每个位置只有一句、按数据档位定（多 / 一般 / 少），同样的数据读到的永远是同一句，语气温和、不评判。
 */

/** 深夜活跃次数：凌晨开盒子 + 深夜找小岱 + 夜宵。 */
val TermReport.owlCount: Long
    get() = (usage?.lateLaunches ?: 0) + (agent?.lateNight ?: 0) + (card?.meal?.lateNights?.toLong() ?: 0)

/**
 * 学期画像：几个维度各 0–1，画成雷达图，最突出的两项写一句话。
 * 不再起「XX型」这种类型名：称号已经是这学期唯一的标签，两套标签并排只会互相打架。
 */
data class Persona(val desc: String, val axes: List<Pair<String, Float>>)

private val PERSONA_LINES = mapOf(
    "学业" to "成绩单拿得出手",
    "出勤" to "教室里总能找到你",
    "干饭" to "食堂是你的第二个家",
    "自律" to "说好的事，你都做了",
    "自习" to "图书馆和资料库常有你",
    "夜行" to "夜晚才是你的主场",
    "玩心" to "该玩的时候没亏待自己",
    "好奇" to "遇事不决，先问小岱",
)

fun TermReport.persona(): Persona? {
    val discipline = listOfNotNull(
        todos?.takeIf { it.created >= 5 }?.rate,
        card?.meal?.let { it.breakfastDays / 60f },
        attendance?.let { 1f - it.late / 15f },
    ).takeIf { it.isNotEmpty() }?.average()?.toFloat()
    val selfStudy = listOfNotNull(
        library?.let { it.days / 35f },
        study?.takeIf { it.submitted + it.zyxfDownloads > 0 }?.let {
            (it.submitted * 2 + it.zyxfDownloads * 2) / 80f
        },
    ).takeIf { it.isNotEmpty() }?.average()?.toFloat()
    val axes = buildList {
        grades?.let { add("学业" to (it.gpa / 4.0).toFloat()) }
        attendance?.let { add("出勤" to (it.rate - 0.7f) / 0.3f) }
        selfStudy?.let { add("自习" to it) }
        card?.meal?.let { add("干饭" to it.meals / 300f) }
        discipline?.let { add("自律" to it) }
        if (usage != null || agent != null || card?.meal != null) add("夜行" to owlCount / 60f)
        // 仅当确实玩过小游戏/聊过小岱时才计入维度，避免不用这两项的人雷达图塌一角
        games?.takeIf { it.minutes >= 30 }?.let { add("玩心" to it.minutes / 900f) }
        agent?.takeIf { it.messages >= 10 }?.let { add("好奇" to it.messages / 300f) }
    }.map { (k, v) -> k to v.coerceIn(0.08f, 1f) }
    if (axes.size < 3) return null
    val ranked = axes.sortedByDescending { it.second }
    val (a, b) = ranked.take(2).map { it.first }
    // 前两项要比其余的平均高出 0.15 才算「突出」；几项都差不多时不硬挑
    val rest = ranked.drop(2).map { it.second }.average().toFloat()
    val standsOut = ranked[1].second - rest >= 0.15f
    return Persona(
        desc = if (standsOut) "${PERSONA_LINES[a]}，${PERSONA_LINES[b]}——这就是你这学期的日常节奏"
        else "上课、吃饭和自习都被你照顾得很周全，把校园里的日子过得很匀称",
        axes = axes,
    )
}

/** 每个维度一个颜色和一个词：最亮的两项调出「你的学期颜色」，最亮的一项就是「学期关键词」。 */
private val AXIS_STYLE = mapOf(
    "学业" to Triple("#C4B5FD", "星紫", "用功"),
    "出勤" to Triple("#67E8F9", "晴空蓝", "准时"),
    "干饭" to Triple("#FDBA74", "暖橙", "好好吃饭"),
    "自律" to Triple("#6EE7B7", "薄荷绿", "说到做到"),
    "自习" to Triple("#93C5FD", "书页蓝", "自习"),
    "夜行" to Triple("#818CF8", "夜幕蓝", "夜猫子"),
    "玩心" to Triple("#FDE68A", "柠檬黄", "会玩"),
    "好奇" to Triple("#5EEAD4", "湖水青", "好奇"),
)

/** 学期颜色：主色、副色（最亮的两项），和主色的名字。数据太少（没有画像）时给一个安静的默认色。 */
data class TermColor(val main: String, val second: String, val name: String)

fun TermReport.termColor(): TermColor {
    val top = persona()?.axes?.sortedByDescending { it.second }?.mapNotNull { AXIS_STYLE[it.first] }.orEmpty()
    val a = top.getOrNull(0) ?: return TermColor("#A5B4FC", "#FDE68A", "月白")
    val b = top.getOrNull(1) ?: a
    return TermColor(a.first, b.first, a.second)
}

/** 学期关键词：画像里最亮的一项；没有画像时看早八，再没有就是「日常」。 */
fun TermReport.keyword(): String =
    persona()?.axes?.maxByOrNull { it.second }?.let { AXIS_STYLE[it.first]?.third }
        ?: if ((courses?.earlyClasses ?: 0) >= 40) "早起" else "日常"

/** 下标 0 = 周一；越界给空串。 */
fun weekdayName(index: Int) = weekdayZh(index + 1)

/** 「12 月 21 日」 */
fun LocalDate.md() = "$monthNumber 月 $dayOfMonth 日"

/** 流水时间 → 「12 月 21 日 23:41」；解析不了原样返回。 */
fun Transaction.stamp(): String =
    runCatching { LocalDate.parse(time.take(10)).md() + " " + time.drop(11).take(5) }.getOrDefault(time).trim()

/**
 * 一个候选称号。[score] 是原始达标度（≥ 1 算够格），[weight] 是拿来比谁更突出的分：
 * 封顶后乘上稀有度——人人都有的（全勤、学分、课多）压一压，少见的（逆袭、踩点、从早吃到晚）抬一抬。
 */
data class TermTitle(val name: String, val reason: String, val score: Double, val weight: Double = score)

/** 原始达标度封顶到这里，免得「课多」「打卡多」这种随总量线性涨的项把别的全压下去。 */
private const val SCORE_CAP = 1.6

/** 全部候选称号按 [TermTitle.weight] 排好。 */
fun TermReport.titleCandidates(): List<TermTitle> {
    return buildList {
        fun add(names: List<String>, reason: String, score: Double, rarity: Double = 1.0) {
            if (score <= 0) return
            val name = names.first()
            add(TermTitle(name, reason, score, score.coerceAtMost(SCORE_CAP) * rarity))
        }
        grades?.let { g ->
            add(listOf("学业优等生"), "GPA %.2f".formatReportFields(g.gpa), g.gpa / 3.8, 0.95)
            add(listOf("高分收割机"), "${g.top95} 门 95 分以上", g.top95 / 2.0, 1.1)
            g.previousGpa?.let { p ->
                val d = g.gpa - p
                add(listOf("逆风上扬"), "GPA 比上学期高 %.2f".formatReportFields(d), d / 0.4, 1.25)
                add(listOf("稳步向上"), "GPA 比上学期高 %.2f".formatReportFields(d), d / 0.15 * 0.9, 1.05)
            }
            add(listOf("均衡发展"), "均分 %.1f".formatReportFields(g.average), (g.average - 70) / 15, 0.8)
            add(listOf("满载而归"), "%.1f 学分".formatReportFields(g.credits), g.credits / 30, 0.75)
        }
        courses?.let { c ->
            add(listOf("早八战士"), "早八 ${c.earlyClasses} 次", c.earlyClasses / 40.0, 1.0)
            add(listOf("满课一族"), "一学期 ${c.totalSections} 节课", c.totalSections / 420.0, 0.75)
            add(listOf("夜课党"), "最晚上到第 ${c.latestSection} 节", if (c.latestSection >= 11) 1.05 else 0.0, 0.9)
            c.topBuilding?.let { (b, n) -> add(listOf("${b}住户"), "在${b}上了 $n 节", n / 160.0, 0.95) }
        }
        attendance?.let { a ->
            add(listOf("从不缺席"), "${a.total} 次打卡零迟到零缺勤", if (a.late == 0 && a.absent == 0) a.total / 60.0 else 0.0, 0.85)
            add(listOf("稳定在场"), "最长连续正常 ${a.longestStreak} 次", a.longestStreak / 50.0, 0.9)
            add(listOf("风雨无阻"), "一次没缺，偶尔和铃声同时进门", if (a.absent == 0 && a.late > 0) a.total / 60.0 else 0.0, 1.1)
            add(listOf("按时上课"), "到场率 ${(a.rate * 100).toInt()}%", a.rate / 0.97, 0.7)
        }
        card?.let { c ->
            c.meal?.let { m ->
                add(listOf("夜宵党"), "夜宵 ${m.lateNights} 次", m.lateNights / 15.0, 1.15)
                add(listOf("早饭不缺席"), "吃了 ${m.breakfastDays} 天早饭", m.breakfastDays / 40.0, 1.05)
                add(listOf("好好吃饭"), "在学校吃了 ${m.meals} 顿", m.meals / 220.0, 0.8)
                add(listOf("饮品爱好者"), "饮品 ${m.drinks} 次", m.drinks / 25.0, 1.1)
                add(listOf("精打细算"), "平均一顿 ¥%.1f".formatReportFields(m.avgMeal), if (m.meals >= 60 && m.avgMeal > 0) 11.0 / m.avgMeal else 0.0, 1.0)
                add(listOf("犒劳自己"), "平均一顿 ¥%.1f".formatReportFields(m.avgMeal), if (m.meals >= 30) m.avgMeal / 20.0 else 0.0, 1.05)
                m.canteen?.let { (name, n) -> add(listOf("${name}老顾客"), "去了 $n 次", n / 60.0, 1.0) }
            }
            add(listOf("从早吃到晚"), "最长一天从 ${c.longestMealDay?.second} 吃到 ${c.longestMealDay?.third}", if (c.longestMealDay != null) 0.95 else 0.0, 1.1)
            add(listOf("日子过得丰富"), "一学期花了 ¥%.0f".formatReportFields(c.spend), c.spend / 5000.0, 0.9)
        }
        todos?.let { t ->
            add(listOf("说到做到"), "待办完成率 ${(t.rate * 100).toInt()}%", if (t.created >= 10) t.rate / 0.85 else 0.0, 1.05)
            add(listOf("爱做计划"), "给自己定了 ${t.created} 件事", t.created / 40.0, 1.0)
        }
        agent?.let { a ->
            add(listOf("小岱的老朋友"), "和小岱聊了 ${a.messages} 句", a.messages / 200.0, 1.05)
            add(listOf("十万个为什么"), "开了 ${a.chats} 个对话", a.chats / 30.0, 1.0)
        }
        games?.let { g ->
            add(listOf("劳逸结合"), "小游戏 ${g.minutes} 分钟", g.minutes / 600.0, 1.05)
            g.favorite?.let { add(listOf("${it}玩家"), "最爱玩「$it」", g.minutes / 180.0, 1.0) }
        }
        usage?.let { u ->
            add(listOf("盒不离手"), "打开了 ${u.launches} 次", u.launches / 400.0, 0.8)
            add(listOf("扫码熟手"), "亮了 ${u.payCodeOpens} 次付款码", u.payCodeOpens / 120.0, 0.9)
        }
        add(listOf("夜猫子"), "深夜活跃 $owlCount 次", owlCount / 25.0, 1.1)
        fitness?.let { if ("优秀" in it || "良好" in it) add(listOf("活力满满"), "体测 $it", if ("优秀" in it) 1.3 else 1.0, 1.05) }
        library?.let { l ->
            add(listOf("泡馆"), "在图书馆约座 ${l.days} 天", l.days / 30.0, 1.05)
            l.topSeat?.takeIf { it.second >= 6 }?.let { (seat, n) ->
                add(listOf("老位置"), "「$seat」坐了 $n 次", n / 8.0, 1.15)
            }
            if (l.earliestIn != null && l.earliestIn < "07:45") {
                add(listOf("开馆就到"), "最早 ${l.earliestIn} 进馆签到", 1.05, 1.1)
            }
        }
        study?.let { s ->
            if (s.lastMinute >= 4) {
                add(listOf("截止前冲刺"), "${s.lastMinute} 份作业在截止前 3 小时内交上", s.lastMinute / 5.0, 1.15)
            }
            // 学辅只剩下载（在线预览已下线）：门槛按下载份数算
            if (s.zyxfDownloads >= 15) {
                add(listOf("资料猎人"), "下载学辅资料 ${s.zyxfDownloads} 份", s.zyxfDownloads / 25.0, 1.0)
            }
            if (s.exams >= 6) {
                add(listOf("考试周连轴转"), "这学期考了 ${s.exams} 场试", s.exams / 8.0, 0.95)
            }
        }
    }.sortedByDescending { it.weight }
}

/**
 * 主称号：够格的里取最突出的那个（[TermTitle.weight] 最高）；
 * 都不够格就挑最接近的；什么数据都没有给个兜底。
 */
fun TermReport.mainTitle(): TermTitle {
    val all = titleCandidates()
    val eligible = all.filter { it.score >= 1 }
    if (eligible.isNotEmpty()) return eligible.first()
    return all.firstOrNull { it.score >= 0.5 }
        ?: if (courses == null && card == null && grades == null) {
            TermTitle("安静的一学期", "这学期盒子里留下的记录不多，假期好好歇一歇", 1.0)
        } else {
            TermTitle("每一项都稳稳的", "上课、吃饭、作息都按着自己的步子来", 1.0)
        }
}

/** 学期之最：只挑算得出来的，最多 6 条，保证尾页海报排版松弛有呼吸感。 */
fun TermReport.highlights(): List<String> = buildList {
    major?.let { add("来到新专业：从「${it.from}」到「${it.to}」") }
    grades?.best?.let { add("最高分：${it.courseName} ${scoreLabel(it)}") }
    courses?.let { c ->
        if (c.busiestDay.second >= 8) add("最满的一天上了 ${c.busiestDay.second} 节课（${weekdayName(c.busiestDay.first)}）")
        if (c.latestSection >= 11) add("最晚上到第 ${c.latestSection} 节")
        c.topTeacher?.let { add("给你上课最多的老师：${it.first}") }
    }
    attendance?.let { a -> if (a.longestStreak >= 10) add("连续 ${a.longestStreak} 次准时打卡") }
    library?.let { l ->
        l.topSeat?.let { (s, n) -> add("图书馆老位置：$s（$n 次）") }
            ?: l.topArea?.let { (a, n) -> add("图书馆最常去：$a（$n 次）") }
    }
    study?.examPeak?.let { (d, n) -> add("${d.md()} 一天连考 $n 场") }
    card?.let { c ->
        c.longestMealDay?.let { (d, first, last) -> add("${d.md()}，你从 $first 吃到了 $last") }
        c.meal?.latest?.let { add("最晚的一顿：${it.stamp()} · ${it.displayMerchant}") }
        c.meal?.earliest?.let { add("最早的一顿：${it.stamp()} · ${it.displayMerchant}") }
        c.meal?.canteen?.let { add("最常去：${it.first}（${it.second} 次）") }
        c.priciestDay?.let { (d, v) -> add("花钱最多的一天：${d.md()}，¥%.0f".formatReportFields(v)) }
    }
    usage?.topFeatures?.firstOrNull()?.let { add("最常打开：${it.first}（${it.second} 次）") }
    agent?.peakHour?.let { add("最常在 $it 点找小岱") }
    games?.favorite?.let { add("最爱玩：$it") }
    todos?.takeIf { it.created >= 5 && it.rate >= 0.5f }?.let { add("待办完成率 ${(it.rate * 100).toInt()}%") }
}.take(6)

/**
 * 彩蛋：命中几条出几条，最有意思的在前（第一条当大标题）。
 * 每条是（大字、说明）。
 */
fun TermReport.eggs(): List<Pair<String, String>> = buildList {
    birthday?.let { add(it.date.md() to it.line) }
    card?.longestMealDay?.let { (d, first, last) ->
        add(d.md() to "从 $first 到 $last 都在学校解决三餐，那天在外头忙了一整天")
    }
    card?.meal?.latest?.takeIf { (mealMinutes(it) ?: 0) >= 24 * 60 }?.let {
        add(it.stamp() to "凌晨还在「${it.displayMerchant}」吃了一顿热的，还好没饿着肚子熬夜")
    }
    card?.meal?.earliest?.takeIf { (mealMinutes(it) ?: 24 * 60) < 6 * 60 + 40 }?.let {
        add(it.stamp() to "天还没亮透，你已经在「${it.displayMerchant}」吃上了")
    }
    library?.topSeat?.takeIf { it.second >= 8 }?.let { (s, n) ->
        add("$n 次" to "图书馆的「$s」你坐了 $n 次，那张桌子快成你的固定工位了")
    }
    library?.earliestIn?.takeIf { it < "07:30" }?.let { t ->
        add(t to "最早 $t 就进馆签到了，图书馆的灯大概刚亮不久")
    }
    study?.examPeak?.takeIf { it.second >= 2 }?.let { (d, n) ->
        add("一天 $n 场" to "${d.md()} 连考 $n 场试，交卷走出考场那刻总算松了一大口气")
    }
    attendance?.takeIf { it.late == 0 && it.absent == 0 && it.total >= 30 }?.let {
        add("满勤" to "${it.total} 次打卡，没缺过一次，也没迟到过一次")
    }
    courses?.takeIf { it.busiestDay.second >= 10 }?.let {
        add("最满的一天" to "有一个${weekdayName(it.busiestDay.first)}，你上满了 ${it.busiestDay.second} 节课，下课那顿饭应该吃得特别香")
    }
    card?.meal?.stall?.takeIf { it.second >= 30 }?.let { (s, n) ->
        add("$n 次" to "「$s」你一共吃了 $n 次，档口师傅大概都眼熟你了")
    }
    card?.meal?.drinks?.takeIf { it >= 40 }?.let { n ->
        add("$n 杯" to "一共买了 $n 杯饮品，困了累了全靠这一口续着")
    }
    usage?.busiestDay?.takeIf { it.second >= 25 }?.let { (d, n) ->
        add(d.md() to "这一天你打开了岱宗盒子 $n 次，是在等出分还是在看课表？")
    }
    games?.longestDay?.takeIf { it.second >= 2 * 3600 }?.let { (d, s) ->
        add(d.md() to "这天你在小游戏里泡了 ${s / 60} 分钟，偶尔把正事放一放、专心玩上一场也挺开心的")
    }
    card?.quietStreak?.takeIf { it.second >= 10 }?.let { (d, n) ->
        add("$n 天" to "从 ${d.md()} 起，校园卡歇了 $n 天，大概是离开学校透了口气")
    }
    grades?.takeIf { it.top95 >= 3 }?.let { add("${it.top95} 门 95+" to "一学期拿了 ${it.top95} 门 95 分以上，每一门都是实打实啃下来的") }
}

/** 流水时间换成「一天里的分钟数」，凌晨 0–3 点算前一天的 24–27 点。 */
private fun mealMinutes(tx: Transaction): Int? {
    val h = tx.time.drop(11).take(2).toIntOrNull() ?: return null
    val m = tx.time.drop(14).take(2).toIntOrNull() ?: 0
    return (if (h < 4) h + 24 else h) * 60 + m
}

/** 换算：把数字变成摸得着的东西。 */
object Equivalents {
    /** 校内一碗牛肉面按 15 元算。 */
    fun noodles(spend: Double) = (spend / 15).toInt()
    fun classHours(sections: Int) = sections * 45 / 60
    /** 一部电影按 110 分钟算。 */
    fun movies(minutes: Long) = (minutes / 110).toInt()
}

/** 写给下学期：挑两三条最相关的，不说教。 */
fun TermReport.advice(): List<String> = buildList {
    attendance?.let { a ->
        if (a.late >= 5) add("早八前一晚早点睡，闹钟往前拨十分钟，早上出门不慌张")
        if (a.absent >= 3) add("下学期先把重头课跟稳，期末复习能省不少心")
    }
    grades?.let { g ->
        if (g.failed > 0) add("暂时没过的课留意一下补考或重修通知，早点翻篇更轻松")
        val d = g.previousGpa?.let { g.gpa - it }
        if (d != null && d < -0.15) add("挑一两门学分重的课多留点心，成绩很快就能稳回来")
    }
    todos?.let { t ->
        if (t.created >= 8 && t.rate < 0.5) add("待办不必记太满，只列最要紧的两三件，做完一件勾一件")
        if (t.overdue >= 5) add("过了期的旧待办随手清一清，看着清爽不少")
    }
    card?.meal?.let { m ->
        if (m.lateNights >= 15) add("夜宵少吃两顿，留点胃口给第二天的早饭")
        if (m.meals >= 60 && m.breakfastDays * 4 < m.meals / 3) add("早起顺路去食堂买口热的，上午听课更有精神")
    }
    if ((usage?.lateLaunches ?: 0) >= 20 || (agent?.lateNight ?: 0) >= 30) add("每周挑两天十二点前关灯睡觉，第二天人会舒坦很多")
    if ((games?.minutes ?: 0) >= 1200) add("玩游戏放松之余，要紧的事提前留出整块时间，心里更踏实")
    if (isEmpty()) add("你已经找到适合自己的节奏了，下学期就按现在的步子慢慢走")
}.take(3)

/** 「写给下学期」：做得好的、可以试试的、带数字的小目标（label, value, icon）。 */
data class NextTerm(val keep: List<String>, val tries: List<String>, val goals: List<Triple<String, String, String>>)

fun TermReport.nextTerm(): NextTerm {
    val keep = buildList {
        grades?.let { g ->
            val d = g.previousGpa?.let { g.gpa - it }
            when {
                d != null && d >= 0.1 -> add("GPA 涨了 %.2f，这学期的方法管用，接着用".formatReportFields(d))
                g.gpa >= 3.7 -> add("GPA %.2f，继续保持".formatReportFields(g.gpa))
            }
            if (g.top95 > 0) add("${g.top95} 门拿到 95 分或 A+，相关的选修和竞赛可以看看")
        }
        attendance?.let { a ->
            if (a.late == 0 && a.absent == 0 && a.total >= 20) add("零迟到零缺勤，老师点名从来不用找你")
            else if (a.rate >= 0.97f) add("到场率 ${(a.rate * 100).toInt()}%，出勤稳得住")
            if (a.longestStreak >= 30) add("连续准时 ${a.longestStreak} 次，准时已经成了习惯")
        }
        card?.meal?.let { m ->
            if (m.breakfastDays >= 40) add("吃了 ${m.breakfastDays} 天早饭，好习惯继续")
            if (m.meals >= 150) add("在学校好好吃了 ${m.meals} 顿饭，三餐没怎么糊弄")
        }
        todos?.takeIf { it.created >= 10 && it.rate >= 0.8f }?.let { add("待办完成率 ${(it.rate * 100).toInt()}%，说到做到") }
        courses?.takeIf { it.earlyClasses >= 30 }?.let { add("扛下了 ${it.earlyClasses} 个早八，起床这关你过了") }
    }.take(3)

    val extra = listOf(
        "每周留半天给自己，不排课也不催自己干活",
        "去一个还没吃过的食堂窗口试一次新品",
        "天气好的傍晚，绕着操场或梧桐道散散步",
        "挑个没课的下午去图书馆靠窗坐坐，看半天和考试无关的闲书",
        "选一门纯粹因为好奇的选修课",
        "期中前把堆着的琐事理一理，期末能少熬几个夜",
        "周末坐地铁去城墙根或曲江走走，换换心情",
    )
    val tries = (advice().filterNot { it.startsWith("保持") || it.startsWith("照现在") || it.startsWith("没什么要改") } +
        List(extra.size) { i -> extra[i % extra.size] }).distinct().take(3)

    val goals = buildList {
        grades?.let { g ->
            val target = (g.gpa + if (g.gpa < 3.0) 0.2 else if (g.gpa < 4.0) 0.1 else 0.0).coerceAtMost(4.3)
            add(Triple("GPA", if (target > g.gpa + 0.001) "冲 %.2f".formatReportFields(target) else "守住 %.2f".formatReportFields(g.gpa), "trophy"))
        }
        attendance?.let { a ->
            add(Triple("迟到", if (a.late == 0) "继续 0 次" else "≤ ${a.late / 2} 次", "clock"))
        }
        card?.meal?.let { m ->
            val weekly = m.breakfastDays * 7f / days.coerceAtLeast(1)
            add(Triple("早饭", "每周 ${(weekly + 1).toInt().coerceIn(3, 7)} 天", "sunrise"))
        }
        todos?.takeIf { it.created >= 5 }?.let { t ->
            add(Triple("待办完成", "${((t.rate * 100).toInt() + 10).coerceAtMost(95)}%", "list"))
        }
        if (owlCount >= 20) add(Triple("深夜活跃", "减半到 ${owlCount / 2} 次", "moon"))
        if (size < 4) add(Triple("新尝试", "一件没做过的事", "sparkle"))
    }.take(4)
    return NextTerm(keep, tries, goals)
}

