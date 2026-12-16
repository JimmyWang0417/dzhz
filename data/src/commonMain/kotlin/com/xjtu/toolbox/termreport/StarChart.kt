package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.TasteProfile
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 星盘两页：「星盘」画你的星座连线图，几颗亮星标着你真做过的事，外圈是一学期每周（年度是每月）的轮盘；
 * 「星签」是幸运数字、幸运时辰、幸运日、幸运色、本命档口和一组宜忌。
 *
 * 判词图个乐，只说好话，同一个人每次一样；星星和签上的数字句句是真的。
 * 门槛放得低：数据少的人也有几颗星可点、几支签可抽，不至于一页干瘪。
 * 星座来自学籍生日（只有 Android 读得到），没有生日就只出「星签」；省份来自学号。
 */

/** 一条可拿来作证的数：[strength] 越大越突出，≥ 0.2 才拿出来说。 */
internal data class Proof(val text: String, val strength: Double)

internal data class ZodiacLine(val title: String, val verdict: String, val proofs: List<String>)

/** 12 星座：称号、判词、最「像」它的几种数（取 [Proof] 的键）。 */
internal val ZODIAC = mapOf(
    "白羊座" to ZodiacLine("先冲再说", "想到就去做，犹豫留给别人", listOf("early", "examPeak", "lastMinute")),
    "金牛座" to ZodiacLine("认准就不换", "喜欢的东西，吃多少回都不腻", listOf("stallFav", "canteenFav", "seat")),
    "双子座" to ZodiacLine("好奇心满格", "什么都想试一试、问一问", listOf("agent", "features", "stalls")),
    "巨蟹座" to ZodiacLine("把日子过暖", "三餐和作息，都照顾得妥帖", listOf("breakfast", "meals", "todoRate")),
    "狮子座" to ZodiacLine("天生主场", "上了场就不怯", listOf("best", "top95", "examPeak")),
    "处女座" to ZodiacLine("事事有着落", "列了清单，就一件件勾掉", listOf("todoRate", "streak", "perfect")),
    "天秤座" to ZodiacLine("刚刚好", "学习和生活，哪头都没偏心", listOf("libDays", "games", "meals")),
    "天蝎座" to ZodiacLine("沉得住气", "安静地把一件事做到底", listOf("libDays", "seat", "owl")),
    "射手座" to ZodiacLine("脚印遍地", "校园哪里都留下过你", listOf("stalls", "features", "canteenFav")),
    "摩羯座" to ZodiacLine("一步一个脚印", "不声不响，攒下一份扎实", listOf("early", "streak", "credits")),
    "水瓶座" to ZodiacLine("自有一套", "你的节奏只按自己的来", listOf("latest", "topFeature", "owl")),
    "双鱼座" to ZodiacLine("心里有片海", "一杯饮品、一首歌，就能被打动", listOf("drinks", "games", "agentNight")),
)

/** 星座的元素和它的颜色（年度星签的幸运色用）。 */
private fun elementColor(sign: String): Pair<String, String> = when (sign) {
    "白羊座", "狮子座", "射手座" -> "#FB923C" to "朱砂橙"
    "金牛座", "处女座", "摩羯座" -> "#FBBF24" to "琥珀金"
    "双子座", "天秤座", "水瓶座" -> "#7DD3FC" to "天青"
    else -> "#C4B5FD" to "月光紫"
}

/**
 * 「数据为证」：先挑这个星座最像的几种数，不够三条再从别的数里补，按突出程度排，最多三条。
 * 门槛很低（[Proof.strength] ≥ 0.2），只要有一点记录就有星可点。
 */
internal fun proofsFor(sign: String, metrics: Map<String, Proof>): List<String> {
    val ok = metrics.filterValues { it.strength >= 0.2 }
    val own = ZODIAC[sign]?.proofs.orEmpty().mapNotNull { ok[it] }.sortedByDescending { it.strength }
    val rest = ok.values.filter { it !in own }.sortedByDescending { it.strength }
    return (own + rest).take(3).map { it.text }
}

private fun MutableMap<String, Proof>.proof(key: String, value: Number?, threshold: Double, text: (Long) -> String) {
    val v = value?.toDouble() ?: return
    if (v <= 0) return
    put(key, Proof(text(v.toLong()), v / threshold))
}

/** 学期报告里能拿来作证的数。 */
internal fun TermReport.proofMetrics(taste: TasteProfile?): Map<String, Proof> = buildMap {
    proof("early", courses?.earlyClasses, 20.0) { "赶了 $it 个早八" }
    proof("latest", courses?.latestSection?.takeIf { it >= 9 }, 11.0) { "最晚上到第 $it 节" }
    proof("examPeak", study?.examPeak?.second?.takeIf { it >= 2 }, 2.0) { "一天连考 $it 场" }
    proof("lastMinute", study?.lastMinute, 2.0) { "$it 份作业踩着截止交上" }
    card?.meal?.stall?.let { (s, n) -> proof("stallFav", n, 10.0) { "「$s」吃了 $it 次" } }
    card?.meal?.canteen?.let { (s, n) -> proof("canteenFav", n, 20.0) { "${s}去了 $it 次" } }
    proof("breakfast", card?.meal?.breakfastDays, 20.0) { "吃了 $it 天早饭" }
    proof("meals", card?.meal?.meals, 100.0) { "在学校吃了 $it 顿" }
    proof("drinks", card?.meal?.drinks, 10.0) { "买了 $it 杯饮品" }
    proof("stalls", taste?.stalls, 15.0) { "吃过 $it 家档口" }
    library?.topSeat?.let { (s, n) -> proof("seat", n, 3.0) { "图书馆「$s」坐了 $it 次" } }
    proof("libDays", library?.days, 10.0) { "去了 $it 天图书馆" }
    proof("agent", agent?.messages, 50.0) { "和小岱聊了 $it 句" }
    proof("agentNight", agent?.lateNight, 10.0) { "深夜找小岱聊了 $it 句" }
    proof("features", usage?.features, 8.0) { "用过 $it 个功能" }
    usage?.topFeatures?.firstOrNull()?.let { (f, n) -> proof("topFeature", n, 30.0) { "最常用「$f」，打开了 $it 次" } }
    proof("games", games?.minutes, 60.0) { "小游戏玩了 $it 分钟" }
    proof("owl", usage?.lateLaunches, 10.0) { "过了零点还打开过 $it 次盒子" }
    todos?.takeIf { it.created >= 3 }?.let { t -> proof("todoRate", (t.rate * 100).toInt(), 70.0) { "待办完成 $it%" } }
    proof("streak", attendance?.longestStreak, 15.0) { "连续准时 $it 次" }
    attendance?.takeIf { it.late == 0 && it.absent == 0 && it.total >= 10 }?.let { a ->
        put("perfect", Proof("${a.total} 次打卡零迟到零缺勤", 1.2))
    }
    grades?.best?.let { b -> (equivalentScore(b) ?: 0.0).takeIf { it >= 85 }?.let { put("best", Proof("「${b.courseName}」拿了 ${scoreLabel(b)}", it / 90)) } }
    proof("top95", grades?.top95, 1.0) { "$it 门 95 分以上" }
    proof("credits", grades?.credits, 20.0) { "修了 $it 学分" }
}

/** 年度报告里能拿来作证的数。 */
internal fun YearReport.proofMetrics(taste: TasteProfile?): Map<String, Proof> = buildMap {
    proof("early", courses?.early, 40.0) { "赶了 $it 个早八" }
    card?.topCanteen?.let { (s, n) -> proof("canteenFav", n, 40.0) { "${s}去了 $it 次" } }
    card?.topWindow?.let { (s, n) -> proof("stallFav", n, 20.0) { "「$s」吃了 $it 次" } }
    proof("meals", card?.meals, 200.0) { "在学校吃了 $it 顿" }
    proof("stalls", taste?.stalls, 20.0) { "吃过 $it 家档口" }
    library?.topSeat?.let { (s, n) -> proof("seat", n, 5.0) { "图书馆「$s」坐了 $it 次" } }
    proof("libDays", library?.days, 20.0) { "去了 $it 天图书馆" }
    proof("agent", agent?.messages, 100.0) { "和小岱聊了 $it 句" }
    proof("agentNight", agent?.lateNight, 20.0) { "深夜找小岱聊了 $it 句" }
    proof("features", usage?.features, 10.0) { "用过 $it 个功能" }
    usage?.topFeatures?.firstOrNull()?.let { (f, n) -> proof("topFeature", n, 60.0) { "最常用「$f」，打开了 $it 次" } }
    proof("games", games?.minutes, 120.0) { "小游戏玩了 $it 分钟" }
    proof("owl", lateNight?.nights, 10.0) { "有 $it 个晚上过了零点" }
    todos?.takeIf { it.created >= 5 }?.let { t -> proof("todoRate", (t.rate * 100).toInt(), 70.0) { "待办完成 $it%" } }
    grades?.best?.let { b -> (equivalentScore(b) ?: 0.0).takeIf { it >= 85 }?.let { put("best", Proof("「${b.courseName}」拿了 ${scoreLabel(b)}", it / 90)) } }
    proof("top95", grades?.top95, 1.0) { "$it 门 95 分以上" }
    proof("credits", grades?.credits, 40.0) { "修了 $it 学分" }
}

// ───────────────────────────── 星签 ─────────────────────────────

/** 一支签：标题、大字、小字。 */
internal data class Lot(val label: String, val value: String, val note: String, val color: String? = null)

/** 星签页的材料；宜忌总有（没有数据时用星盘的套话兜底），其余缺了就不摆。 */
internal data class StarLots(val lots: List<Lot>, val yi: Pair<String, String>, val ji: Pair<String, String>)

private val SHICHEN = listOf("子", "丑", "寅", "卯", "辰", "巳", "午", "未", "申", "酉", "戌", "亥")
private val WEEKDAYS = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

/** 一天 24 个钟点里最常出现的那个 → 时辰签。 */
private fun hourLot(hourly: List<Long>): Lot? {
    val h = hourly.indices.maxByOrNull { hourly[it] }?.takeIf { hourly[it] > 0 } ?: return null
    val idx = ((h + 1) / 2) % 12
    val start = (idx * 2 + 23) % 24
    return Lot("幸运时辰", "${SHICHEN[idx]}时", "$start–${(start + 2) % 24} 点，你最常出现")
}

private fun sumHourly(vararg lists: List<Number>?): List<Long> =
    (0 until 24).map { h -> lists.sumOf { it?.getOrNull(h)?.toLong() ?: 0L } }

/** 「宜」：最突出的那条数，换成一句动作。 */
private val YI = mapOf(
    "early" to "早起", "examPeak" to "迎难而上", "stallFav" to "再吃一次老地方", "canteenFav" to "去常去的食堂",
    "breakfast" to "吃早饭", "meals" to "按时吃饭", "drinks" to "来杯喜欢的", "stalls" to "换家档口尝尝",
    "seat" to "坐回老位置", "libDays" to "去图书馆", "agent" to "有事问小岱", "agentNight" to "睡前和小岱聊两句",
    "features" to "多试几个新功能", "topFeature" to "用顺手的那个", "games" to "玩一局小游戏", "todoRate" to "列个清单",
    "streak" to "照常准时", "perfect" to "照常出门", "best" to "挑战拿手的课", "top95" to "冲个高分",
    "credits" to "稳稳地修学分", "latest" to "按自己的节奏来",
)

/** 没数据时的宜忌：按星座（或随便一个固定的种子）取，同一个人每次一样。 */
private val YI_FALLBACK = listOf("出门走走" to "星盘说的", "早点睡" to "星盘说的", "吃顿好的" to "星盘说的")
private val JI_FALLBACK = listOf("想太多" to "星盘说的", "把好天气留在床上" to "星盘说的", "今天的事拖到明天" to "星盘说的")

private fun yiOf(metrics: Map<String, Proof>, seed: Int): Pair<String, String> =
    metrics.filterKeys { it in YI }.filterValues { it.strength >= 0.2 }.maxByOrNull { it.value.strength }
        ?.let { (k, p) -> YI.getValue(k) to p.text }
        ?: YI_FALLBACK[seed.mod(YI_FALLBACK.size)]

/** 「忌」：挑一个最多的小毛病，轻轻调侃一句；只挑无伤大雅的，不碰成绩和缺勤。 */
private fun jiOf(candidates: List<Triple<String, String, Long>>, seed: Int): Pair<String, String> =
    candidates.filter { it.third > 0 }.maxByOrNull { it.third }?.let { it.first to it.second }
        ?: JI_FALLBACK[seed.mod(JI_FALLBACK.size)]

/** 本命档口：家乡味对得上就用家乡味，对不上用最常吃的那家。 */
private fun stallLot(taste: TasteProfile?, top: Pair<String, Int>?, period: String): Lot? {
    taste?.hometown?.let { (s, n) ->
        val note = if (taste.province == "陕西") "家门口的味道，${period}去了 $n 次" else "${taste.province}来的胃，${period}去了 $n 次"
        return Lot("本命档口", s, note)
    }
    return top?.takeIf { it.second > 0 }?.let { (s, n) -> Lot("本命档口", s, "你最常吃的，${period}去了 $n 次") }
}

/** 幸运数字：图书馆最常坐的座位号；没有就用本命档口去的次数、早八次数。 */
private fun numberLot(seat: Pair<String, Int>?, stall: Pair<String, Int>?, early: Int?): Lot? {
    seat?.first?.let { s -> Regex("""(\d+)\s*$""").find(s)?.groupValues?.get(1) }?.let { n ->
        return Lot("幸运数字", n, "你最常坐的「${seat.first.substringAfterLast(' ')}」")
    }
    stall?.takeIf { it.second > 0 }?.let { (s, n) -> return Lot("幸运数字", "$n", "「$s」你吃了 $n 次") }
    return early?.takeIf { it > 0 }?.let { Lot("幸运数字", "$it", "你赶了 $it 个早八") }
}

internal fun TermReport.starLots(): StarLots {
    val seed = (zodiac ?: term.code).hashCode()
    val lots = buildList {
        numberLot(library?.topSeat, taste?.hometown ?: card?.meal?.stall, courses?.earlyClasses)?.let(::add)
        hourLot(sumHourly(usage?.hourly, card?.meal?.hourlyCounts, agent?.hourly))?.let(::add)
        if (daily.any { it > 0 }) {
            val byDow = LongArray(7)
            daily.forEachIndexed { i, n -> byDow[(term.startDate.dayOfWeek.ordinal + i) % 7] += n.toLong() }
            byDow.indices.maxByOrNull { byDow[it] }?.let { add(Lot("幸运日", WEEKDAYS[it], "一周里你最忙的一天")) }
        }
        // 学期颜色已经在海报上，这里不再重复，换成「幸运方位」：这学期最常去的地方
        (card?.meal?.canteen?.let { (s, n) -> Lot("幸运方位", s, "这学期去了 $n 次") }
            ?: courses?.topBuilding?.let { (s, n) -> Lot("幸运方位", s, "这学期在这儿上了 $n 次课") }
            ?: library?.topArea?.let { (s, n) -> Lot("幸运方位", s.substringAfterLast(' '), "这学期约了 $n 次座") })?.let(::add)
        stallLot(taste, card?.meal?.stall, "这学期")?.let(::add)
    }
    val ji = listOfNotNull(
        study?.lastMinute?.let { Triple("拖到截止前", "这学期 $it 份作业踩着截止交", it.toLong()) },
        card?.meal?.lateNights?.let { Triple("太晚吃东西", "吃了 $it 顿夜宵", it.toLong()) },
        agent?.lateNight?.let { Triple("熬夜聊天", "深夜找小岱聊了 $it 句", it) },
        usage?.lateLaunches?.let { Triple("过了零点还不睡", "零点后打开盒子 $it 次", it) },
        library?.cancelled?.let { Triple("约了座又放鸽子", "取消了 $it 次", it.toLong()) },
    )
    return StarLots(lots, yiOf(proofMetrics(taste), seed), jiOf(ji, seed))
}

internal fun YearReport.starLots(): StarLots {
    val seed = (zodiac ?: year.toString()).hashCode()
    val lots = buildList {
        numberLot(library?.topSeat, taste?.hometown ?: card?.topWindow, courses?.early)?.let(::add)
        hourLot(sumHourly(usage?.hourly, agent?.hourly))?.let(::add)
        library?.perWeekday?.takeIf { l -> l.any { it > 0 } }?.let { l ->
            add(Lot("幸运日", WEEKDAYS[l.indices.maxBy { l[it] }], "你最常去图书馆的一天"))
        }
        zodiac?.let { s -> elementColor(s).let { (hex, name) -> add(Lot("幸运色", name, "${s}的颜色", hex)) } }
        stallLot(taste, card?.topWindow, "今年")?.let(::add)
    }
    val ji = listOfNotNull(
        lateNight?.nights?.let { Triple("熬过零点", "有 $it 个晚上过了零点", it.toLong()) },
        agent?.lateNight?.let { Triple("熬夜聊天", "深夜找小岱聊了 $it 句", it) },
        usage?.lateLaunches?.let { Triple("过了零点还不睡", "零点后打开盒子 $it 次", it) },
        library?.cancelled?.let { Triple("约了座又放鸽子", "取消了 $it 次", it.toLong()) },
    )
    return StarLots(lots, yiOf(proofMetrics(taste), seed), jiOf(ji, seed))
}

/** 幸运月：全年课和饭加起来最多的那个月（年度报告用）。 */
internal fun YearReport.luckyMonth(): Pair<Int, String>? {
    val sections = courses?.perMonth.orEmpty()
    val meals = card?.monthMeals.orEmpty()
    val score = (1..12).associateWith { m -> sections.getOrElse(m - 1) { 0 } + (meals[m] ?: 0) }
    val (m, _) = score.maxByOrNull { it.value }?.takeIf { it.value > 0 } ?: return null
    val parts = listOfNotNull(
        sections.getOrElse(m - 1) { 0 }.takeIf { it > 0 }?.let { "上了 $it 节课" },
        meals[m]?.takeIf { it > 0 }?.let { "吃了 $it 顿" },
    )
    return m to "这个月你" + parts.joinToString("、")
}

internal fun YearReport.monthWheel(): List<Int> {
    val sections = courses?.perMonth.orEmpty()
    val meals = card?.monthMeals.orEmpty()
    return (1..12).map { m -> sections.getOrElse(m - 1) { 0 } + (meals[m] ?: 0) }
}

internal fun TermReport.weekWheel(): List<Int> = daily.chunked(7).map { it.sum() }

// ───────────────────────────── 星图 ─────────────────────────────

/** 一个星座的简化星图：星点（0..100 坐标）、连线、最亮的几颗（标数据用）。 */
private class Asterism(val stars: List<Pair<Int, Int>>, val lines: List<Pair<Int, Int>>, val bright: List<Int>)

private fun chain(vararg i: Int) = i.toList().zipWithNext()

private val ASTERISMS = mapOf(
    "白羊座" to Asterism(listOf(14 to 30, 50 to 40, 70 to 52, 78 to 64, 30 to 22), chain(4, 0, 1, 2, 3), listOf(1, 2, 0)),
    "金牛座" to Asterism(
        listOf(60 to 58, 52 to 50, 44 to 42, 14 to 14, 50 to 62, 38 to 66, 10 to 80, 86 to 28, 74 to 72),
        chain(3, 2, 1, 0, 4, 5, 6) + listOf(0 to 8), listOf(5, 3, 7),
    ),
    "双子座" to Asterism(
        listOf(28 to 12, 46 to 16, 26 to 44, 20 to 84, 48 to 46, 54 to 86, 8 to 54, 66 to 56),
        chain(0, 2, 3) + chain(1, 4, 5) + listOf(2 to 6, 4 to 7, 2 to 4, 0 to 1), listOf(1, 0, 5),
    ),
    "巨蟹座" to Asterism(listOf(50 to 46, 48 to 12, 24 to 82, 78 to 84, 62 to 36), listOf(0 to 1, 0 to 2, 0 to 3), listOf(0, 3, 1)),
    "狮子座" to Asterism(
        listOf(72 to 72, 70 to 52, 62 to 38, 66 to 22, 78 to 14, 88 to 22, 30 to 40, 32 to 62, 8 to 54),
        chain(0, 1, 2, 3, 4, 5) + chain(2, 6, 8, 7, 0), listOf(0, 8, 2),
    ),
    "处女座" to Asterism(
        listOf(58 to 88, 50 to 64, 40 to 50, 22 to 48, 8 to 40, 48 to 36, 62 to 18, 70 to 54),
        chain(0, 1, 2, 3, 4) + chain(2, 5, 6) + listOf(1 to 7), listOf(0, 2, 6),
    ),
    "天秤座" to Asterism(listOf(26 to 60, 46 to 22, 76 to 44, 20 to 86, 82 to 80), listOf(1 to 0, 0 to 3, 1 to 2, 2 to 4, 0 to 2), listOf(1, 0, 2)),
    "天蝎座" to Asterism(
        listOf(22 to 10, 14 to 22, 12 to 36, 32 to 36, 38 to 46, 42 to 56, 48 to 66, 52 to 78, 62 to 88, 74 to 90, 86 to 82, 90 to 70, 82 to 62),
        listOf(0 to 1, 1 to 2, 1 to 3) + chain(3, 4, 5, 6, 7, 8, 9, 10, 11, 12), listOf(4, 12, 0),
    ),
    "射手座" to Asterism(
        listOf(18 to 60, 32 to 50, 28 to 74, 54 to 72, 60 to 54, 46 to 48, 70 to 66, 38 to 28),
        listOf(0 to 1, 0 to 2, 1 to 2, 1 to 7, 7 to 5, 1 to 5, 2 to 3, 5 to 3, 5 to 4, 4 to 6, 6 to 3), listOf(2, 4, 7),
    ),
    "摩羯座" to Asterism(
        listOf(84 to 18, 78 to 32, 50 to 30, 24 to 32, 10 to 30, 36 to 70, 52 to 78, 62 to 62),
        chain(0, 1, 2, 3, 4, 5, 6, 7, 1), listOf(4, 1, 6),
    ),
    "水瓶座" to Asterism(
        listOf(6 to 46, 22 to 36, 40 to 30, 52 to 24, 60 to 32, 66 to 22, 58 to 54, 44 to 74, 72 to 66, 82 to 82),
        chain(0, 1, 2, 3, 4, 5) + chain(2, 6, 7) + chain(6, 8, 9), listOf(2, 1, 7),
    ),
    "双鱼座" to Asterism(
        listOf(90 to 86, 70 to 78, 52 to 74, 36 to 70, 22 to 62, 12 to 70, 16 to 82, 28 to 82, 84 to 62, 76 to 42, 68 to 22, 58 to 10),
        chain(0, 1, 2, 3, 4, 5, 6, 7, 3) + chain(0, 8, 9, 10, 11), listOf(0, 4, 10),
    ),
)

private fun f1(v: Double) = ((v * 10).toLong() / 10.0).toString()

/** 外圈轮盘：每格一周（或一月），越亮越忙；最忙那格发光。 */
private fun wheelSvg(values: List<Int>, labels: Boolean): String {
    if (values.none { it > 0 }) return ""
    val max = values.max().toDouble()
    val hot = values.indices.maxBy { values[it] }
    val n = values.size
    val r = 138.0
    return buildString {
        values.forEachIndexed { i, v ->
            val gap = if (n > 12) 1.2 else 3.0
            val a0 = -90 + i * 360.0 / n + gap
            val a1 = -90 + (i + 1) * 360.0 / n - gap
            fun pt(a: Double, rr: Double) = (150 + rr * cos(a * PI / 180)) to (150 + rr * sin(a * PI / 180))
            val (x0, y0) = pt(a0, r)
            val (x1, y1) = pt(a1, r)
            val op = if (i == hot) 1.0 else 0.12 + 0.6 * v / max
            append("<path class=\"as-seg${if (i == hot) " hot" else ""}\" style=\"--i:$i;opacity:${f1(op)}\" d=\"M${f1(x0)},${f1(y0)} A$r,$r 0 0 1 ${f1(x1)},${f1(y1)}\"/>")
            if (labels) {
                val (lx, ly) = pt((a0 + a1) / 2, r + 14)
                append("<text class=\"as-ml${if (i == hot) " hot" else ""}\" x=\"${f1(lx)}\" y=\"${f1(ly)}\">${i + 1}</text>")
            }
        }
    }
}

/** 星座连线图 + 背景星点 + 外圈轮盘；[marks] 颗亮星标上 1、2、3。 */
private fun starMapSvg(sign: String, marks: Int, wheel: List<Int>, wheelLabels: Boolean): String {
    val a = ASTERISMS[sign] ?: return ""
    // 按这个星座自己的外接框放大到内圈里（约 170 见方），星点少的星座也不会缩在圆心一小块
    val minX = a.stars.minOf { it.first }; val maxX = a.stars.maxOf { it.first }
    val minY = a.stars.minOf { it.second }; val maxY = a.stars.maxOf { it.second }
    val k = 170.0 / maxOf(maxX - minX, maxY - minY, 1)
    fun x(p: Pair<Int, Int>) = 150 + (p.first - (minX + maxX) / 2.0) * k
    fun y(p: Pair<Int, Int>) = 150 + (p.second - (minY + maxY) / 2.0) * k
    return buildString {
        append("<svg class=\"as-map\" viewBox=\"-10 -10 320 320\" aria-hidden=\"true\">")
        // 背景星点：位置按星座名定死，每次一样
        var s = sign.hashCode()
        fun rnd(): Int { s = s * 1103515245 + 12345 and 0x7fffffff; return s }
        repeat(46) {
            val bx = 20 + rnd() % 260
            val by = 20 + rnd() % 260
            val br = 0.5 + (rnd() % 10) / 10.0
            append("<circle class=\"as-bg\" style=\"--d:-${rnd() % 30 / 10.0}s\" cx=\"$bx\" cy=\"$by\" r=\"${f1(br)}\"/>")
        }
        append("<circle cx=\"150\" cy=\"150\" r=\"124\" class=\"as-orbit\"/>")
        append(wheelSvg(wheel, wheelLabels))
        a.lines.forEachIndexed { i, (p, q) ->
            append("<line class=\"as-ln\" pathLength=\"1\" style=\"--i:$i\" x1=\"${f1(x(a.stars[p]))}\" y1=\"${f1(y(a.stars[p]))}\" x2=\"${f1(x(a.stars[q]))}\" y2=\"${f1(y(a.stars[q]))}\"/>")
        }
        val lit = a.bright.take(marks)
        a.stars.forEachIndexed { i, p ->
            val k = lit.indexOf(i)
            if (k >= 0) append("<circle class=\"as-halo\" style=\"--i:$k\" cx=\"${f1(x(p))}\" cy=\"${f1(y(p))}\" r=\"11\"/>")
            append("<circle class=\"as-st${if (k >= 0) " as-hi" else ""}\" style=\"--i:$i\" cx=\"${f1(x(p))}\" cy=\"${f1(y(p))}\" r=\"${if (k >= 0) 4.4 else 2.6}\"/>")
            if (k >= 0) append("<text class=\"as-no\" style=\"--i:$k\" x=\"${f1(x(p) + 9)}\" y=\"${f1(y(p) - 8)}\">${k + 1}</text>")
        }
        append("</svg>")
    }
}

private const val NIGHT_FROM = "#0B1026"
private const val NIGHT_TO = "#2B1C52"
private const val NIGHT_ACCENT = "#F5D0FE"

/**
 * 星盘两页。[sign] 为 null 时只出「星签」；星签一支签也凑不出两支时不出。
 * [wheelCaption] 是轮盘下那行字（「最亮的是第 9 周」「幸运月：11 月 · …」）。
 */
internal fun starSlides(
    sign: String?,
    metrics: Map<String, Proof>,
    wheel: List<Int>,
    wheelLabels: Boolean,
    wheelCaption: String?,
    lots: StarLots,
    nextLabel: String,
): List<String> = buildList {
    val z = sign?.let { ZODIAC[it] }
    if (sign != null && z != null) {
        val proofs = proofsFor(sign, metrics)
        add(slide("星盘", NIGHT_FROM, NIGHT_TO, NIGHT_ACCENT, null) {
            raw(buildString {
                append(ASTRO_CSS)
                append("<div class=\"astro\">")
                append("<div class=\"as-k\">✦ 星 盘 ✦</div>")
                append("<div class=\"as-h\">${esc(sign)}<small>${esc(z.title)}</small></div>")
                append("<div class=\"as-v\">${esc(z.verdict)}</div>")
                append(starMapSvg(sign, proofs.size, wheel, wheelLabels))
                wheelCaption?.let { append("<div class=\"as-cap\">${esc(it)}</div>") }
                if (proofs.isNotEmpty()) {
                    append("<ol class=\"as-pf\">")
                    proofs.forEachIndexed { i, p -> append("<li style=\"--i:$i\"><b>${i + 1}</b><span>${esc(p)}</span></li>") }
                    append("</ol>")
                }
                append("<div class=\"as-foot\">亮着的星，是你真做过的事 · 星盘图个乐，数字都是真的</div>")
                append("</div>")
            })
        })
    }
    if (lots.lots.size >= 2) {
        add(slide("星签", LOT_FROM, LOT_TO, LOT_GOLD, null) { raw(lotCard(sign, lots, nextLabel)) })
    }
}

private val CN_DIGITS = listOf("零", "一", "二", "三", "四", "五", "六", "七", "八", "九")

/** 1..99 → 「四十二」「十」「九」。 */
private fun chineseNumber(n: Int): String {
    val t = n / 10
    val u = n % 10
    return when {
        t == 0 -> CN_DIGITS[u]
        t == 1 -> "十" + (if (u == 0) "" else CN_DIGITS[u])
        else -> CN_DIGITS[t] + "十" + (if (u == 0) "" else CN_DIGITS[u])
    }
}

/** 签面上淡淡的一层星座连线（没有星座就只有几颗散星）。 */
private fun watermarkSvg(sign: String?): String {
    val a = sign?.let { ASTERISMS[it] } ?: return ""
    val minX = a.stars.minOf { it.first }; val maxX = a.stars.maxOf { it.first }
    val minY = a.stars.minOf { it.second }; val maxY = a.stars.maxOf { it.second }
    val k = 200.0 / maxOf(maxX - minX, maxY - minY, 1)
    fun x(p: Pair<Int, Int>) = 150 + (p.first - (minX + maxX) / 2.0) * k
    fun y(p: Pair<Int, Int>) = 150 + (p.second - (minY + maxY) / 2.0) * k
    return buildString {
        append("<svg class=\"lot-wm\" viewBox=\"0 0 300 300\" aria-hidden=\"true\">")
        a.lines.forEach { (p, q) ->
            append("<line x1=\"${f1(x(a.stars[p]))}\" y1=\"${f1(y(a.stars[p]))}\" x2=\"${f1(x(a.stars[q]))}\" y2=\"${f1(y(a.stars[q]))}\"/>")
        }
        a.stars.forEach { p -> append("<circle cx=\"${f1(x(p))}\" cy=\"${f1(y(p))}\" r=\"3\"/>") }
        append("</svg>")
    }
}

/**
 * 星签：一张签文卡。金线双框描出来、四角星芒，签面印着淡淡的星座，右上角落一枚朱砂印「上上」；
 * 签号按这个人的数定死，每次打开都是同一签。
 */
private fun lotCard(sign: String?, lots: StarLots, nextLabel: String): String = buildString {
    val no = ((sign.orEmpty() + lots.lots.joinToString { it.value }).hashCode().mod(99)) + 1
    val stall = lots.lots.firstOrNull { it.label == "本命档口" }
    val grid = lots.lots.filter { it !== stall }
    append(LOT_CSS)
    append("<div class=\"lot\">")
    append("<i class=\"lot-f f1\"></i><i class=\"lot-f f2\"></i>")
    listOf("tl", "tr", "bl", "br").forEach { append("<span class=\"lot-c $it\">✦</span>") }
    append(watermarkSvg(sign))
    append("<div class=\"lot-seal\"><span>上上</span></div>")
    append("<div class=\"lot-in\">")
    append("<div class=\"lot-no\" style=\"--i:0\">第${chineseNumber(no)}签</div>")
    append("<div class=\"lot-t\" style=\"--i:1\">${esc(sign ?: "星签")}</div>")
    append("<div class=\"lot-sub\" style=\"--i:2\">带 去 ${esc(nextLabel.toList().joinToString(" "))}</div>")
    append("<div class=\"lot-rule\" style=\"--i:3\"><i></i><em>✦</em><i></i></div>")
    append("<div class=\"lot-g\" style=\"--i:4\">")
    grid.forEachIndexed { i, l ->
        val wide = i == grid.lastIndex && grid.size % 2 == 1
        val dot = l.color?.let { "<u style=\"background:$it;box-shadow:0 0 10px $it\"></u>" }.orEmpty()
        val color = l.color?.let { " style=\"color:$it\"" }.orEmpty()
        append("<div class=\"it${if (wide) " wide" else ""}\" style=\"--i:$i\"><i>${esc(l.label)}</i><b$color>$dot${esc(l.value)}</b><small>${esc(l.note)}</small></div>")
    }
    append("</div>")
    stall?.let { l ->
        append("<div class=\"lot-rule\" style=\"--i:5\"><i></i><em>${esc(l.label)}</em><i></i></div>")
        append("<div class=\"lot-stall\" style=\"--i:6\"><b>${esc(l.value)}</b><small>${esc(l.note)}</small></div>")
    }
    append("<div class=\"lot-yj\" style=\"--i:7\">")
    append("<div class=\"y\"><b>宜</b><p>${esc(lots.yi.first)}<small>${esc(lots.yi.second)}</small></p></div>")
    append("<div class=\"j\"><b>忌</b><p>${esc(lots.ji.first)}<small>${esc(lots.ji.second)}</small></p></div>")
    append("</div>")
    append("</div></div>")
    append("<div class=\"lot-foot\">签上的数字，都来自你的记录</div>")
}

private const val LOT_FROM = "#070B1C"
private const val LOT_TO = "#1A1638"
private const val LOT_GOLD = "#E9C989"

private val LOT_CSS = """<style>
.lot{position:relative;width:100%;max-width:360px;margin:0 auto;box-sizing:border-box;padding:30px 24px 22px;color:#F3EEDF;
  background:radial-gradient(120% 70% at 50% 0%,rgba(233,201,137,.14),rgba(233,201,137,0) 60%),linear-gradient(180deg,rgba(255,244,220,.06),rgba(255,244,220,.015));
  border-radius:6px;text-align:center;opacity:0;font-family:"Noto Serif CJK SC","Source Han Serif SC","Songti SC","STSong",serif}
section.on .lot{animation:lot-rise .9s cubic-bezier(.2,.8,.3,1) .1s forwards}
.lot-f{position:absolute;pointer-events:none;border:1.4px solid rgba(233,201,137,.85);border-radius:4px;clip-path:inset(0 100% 100% 0)}
.lot-f.f1{inset:0}.lot-f.f2{inset:6px;border-width:.8px;border-color:rgba(233,201,137,.42);border-radius:2px}
section.on .lot-f{animation:lot-frame 1.5s cubic-bezier(.5,0,.2,1) .35s forwards}
section.on .lot-f.f2{animation-delay:.6s}
.lot-c{position:absolute;color:#F6DFA4;font-size:15px;line-height:1;text-shadow:0 0 8px rgba(246,223,164,.8);opacity:0}
.lot-c.tl{left:-7px;top:-8px}.lot-c.tr{right:-7px;top:-8px}.lot-c.bl{left:-7px;bottom:-8px}.lot-c.br{right:-7px;bottom:-8px}
section.on .lot-c{animation:lot-twinkle 2.8s ease-in-out 1.6s infinite}
.lot-wm{position:absolute;left:50%;top:44%;width:86%;transform:translate(-50%,-50%);opacity:0;pointer-events:none}
.lot-wm line{stroke:#E9C989;stroke-width:1.2}.lot-wm circle{fill:#F6DFA4}
section.on .lot-wm{animation:lot-wm 2s ease 1s forwards}
.lot-seal{position:absolute;right:16px;top:18px;width:46px;height:46px;border:2px solid #C8402E;border-radius:5px;color:#E0533C;
  display:flex;align-items:center;justify-content:center;font-weight:800;font-size:17px;line-height:1.05;writing-mode:vertical-rl;letter-spacing:2px;
  background:rgba(200,64,46,.08);box-shadow:inset 0 0 0 2px rgba(200,64,46,.25);transform:rotate(-9deg);opacity:0}
section.on .lot-seal{animation:lot-stamp .45s cubic-bezier(.3,1.6,.5,1) 2.5s forwards}
.lot-in{position:relative}
.lot-in>*{opacity:0}
section.on .lot-in>*{animation:as-fade .6s ease calc(.7s + var(--i,0) * .12s) forwards}
.lot-no{font-size:12px;letter-spacing:.5em;color:#E9C989;opacity:.9;margin-left:.5em}
.lot-t{font-size:36px;font-weight:900;letter-spacing:.12em;margin:8px 0 2px;color:#FFF7E4;text-shadow:0 0 24px rgba(233,201,137,.35)}
.lot-sub{font-size:12px;letter-spacing:.3em;color:#E9C989;opacity:.75}
.lot-rule{display:flex;align-items:center;gap:10px;margin:14px 0 10px;color:#E9C989}
.lot-rule i{flex:1;height:1px;background:linear-gradient(90deg,rgba(233,201,137,0),rgba(233,201,137,.6),rgba(233,201,137,0))}
.lot-rule em{font-style:normal;font-size:11px;letter-spacing:.35em;opacity:.85}
.lot-g{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);row-gap:12px}
.lot-g .it{min-width:0;padding:2px 8px;overflow-wrap:anywhere}
.lot-g .it:nth-child(2n){border-left:1px solid rgba(233,201,137,.22)}
.lot-g .wide{grid-column:1/-1;border-left:none!important}
.lot-g i,.lot-stall i{font-style:normal;display:block;font-size:10.5px;letter-spacing:.35em;color:#E9C989;opacity:.8}
.lot-g b{display:flex;align-items:center;justify-content:center;gap:7px;font-size:24px;font-weight:800;margin:4px 0 3px;color:#FFF7E4}
.lot-g b u{display:inline-block;width:10px;height:10px;border-radius:50%}
.lot-g small,.lot-stall small,.lot-yj small{display:block;font-size:11px;line-height:1.45;opacity:.62;font-family:system-ui,sans-serif}
.lot-stall b{display:block;font-size:22px;font-weight:800;color:#FFF7E4;margin-bottom:3px}
.lot-yj{display:flex;flex-direction:column;gap:10px;margin-top:16px;padding-top:14px;border-top:1px solid rgba(233,201,137,.22)}
.lot-yj>div{display:flex;align-items:center;gap:12px;text-align:left;min-width:0;padding:0 6px}
.lot-yj b{flex:none;width:38px;height:38px;border-radius:50%;display:flex;align-items:center;justify-content:center;font-size:21px;font-weight:900}
.lot-yj .y b{color:#F6DFA4;border:1.5px solid rgba(246,223,164,.75);box-shadow:0 0 14px rgba(246,223,164,.25)}
.lot-yj .j b{color:#E79A8A;border:1.5px solid rgba(231,154,138,.6)}
.lot-yj p{margin:0;font-size:15.5px;line-height:1.35;color:#FFF7E4;min-width:0;overflow-wrap:anywhere}
.lot-foot{margin-top:14px;font-size:11px;letter-spacing:.2em;text-align:center;color:#E9C989;opacity:.45}
@keyframes lot-frame{to{clip-path:inset(0 0 0 0)}}
@keyframes lot-rise{from{opacity:0;transform:translateY(18px) scale(.97)}to{opacity:1;transform:none}}
@keyframes lot-wm{to{opacity:.09}}
@keyframes lot-twinkle{0%,100%{opacity:.35;transform:scale(.8)}50%{opacity:1;transform:scale(1.15)}}
@keyframes lot-stamp{0%{opacity:0;transform:rotate(-9deg) scale(1.9)}70%{opacity:1;transform:rotate(-9deg) scale(.92)}100%{opacity:.92;transform:rotate(-9deg) scale(1)}}
@keyframes as-draw{to{stroke-dashoffset:0}}
@keyframes as-fade{from{opacity:0;transform:translateY(6px)}to{opacity:1;transform:none}}
@media (prefers-reduced-motion:reduce){.lot,.lot-in>*,.lot-seal,.lot-c{opacity:1}.lot-wm{opacity:.09}.lot-f{clip-path:none}}
</style>"""

/** 两页自带的样式：颜色全写死，学期的深色页、年度的纸色主题里看起来都一样。 */
private val ASTRO_CSS = """<style>
.astro{color:#EEF0FF;display:flex;flex-direction:column;gap:10px;width:100%;max-width:100%;min-width:0;box-sizing:border-box;text-align:left}
.astro .as-k{font-size:12px;letter-spacing:.2em;color:#F5D0FE;opacity:.85}
.astro .as-h{font-size:32px;font-weight:800;line-height:1.15;color:#fff}
.astro .as-h small{display:block;font-size:16px;font-weight:600;color:#F5D0FE;letter-spacing:.12em;margin-top:6px}
.astro .as-v{font-size:15px;opacity:.88}
.astro .as-map{width:100%;max-width:300px;align-self:center;overflow:visible;margin:2px auto}
.as-bg{fill:#fff;opacity:.3}
section.on .as-bg{animation:as-tw 3.4s ease-in-out var(--d) infinite}
.as-orbit{fill:none;stroke:rgba(245,208,254,.14);stroke-width:1;stroke-dasharray:2 5}
.as-seg{fill:none;stroke:#C4B5FD;stroke-width:8}
.as-seg.hot{stroke:#F5D0FE;filter:drop-shadow(0 0 6px #F0ABFC)}
.as-ml{fill:rgba(238,240,255,.5);font-size:10px;text-anchor:middle;dominant-baseline:middle}
.as-ml.hot{fill:#F5D0FE;font-weight:700}
.as-ln{stroke:rgba(255,255,255,.7);stroke-width:1.3;stroke-dasharray:1;stroke-dashoffset:1}
section.on .as-ln{animation:as-draw .45s ease calc(.4s + var(--i) * .14s) forwards}
.as-st{fill:#fff;opacity:0;transform-box:fill-box;transform-origin:center}
.as-st.as-hi{fill:#F5D0FE}
section.on .as-st{animation:as-pop .5s ease calc(.15s + var(--i) * .08s) forwards}
.as-halo{fill:#F0ABFC;opacity:0}
section.on .as-halo{animation:as-halo 2.6s ease-in-out calc(1.6s + var(--i) * .3s) infinite}
.as-no{fill:#F5D0FE;font-size:12px;font-weight:800;opacity:0}
section.on .as-no{animation:as-fade .4s ease calc(1.8s + var(--i) * .3s) forwards}
.as-cap{font-size:12px;opacity:.72;text-align:center;margin-top:-4px}
.as-pf{list-style:none;margin:0;padding:0;display:flex;flex-direction:column;gap:7px}
.as-pf li{display:flex;gap:10px;align-items:center;font-size:15px;opacity:0}
section.on .as-pf li{animation:as-fade .5s ease calc(1.9s + var(--i) * .3s) forwards}
.as-pf b{flex:none;width:20px;height:20px;border-radius:50%;background:rgba(240,171,252,.22);color:#F5D0FE;font-size:12px;display:flex;align-items:center;justify-content:center}
.as-grid{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:8px;margin-top:4px}
.as-grid div{min-width:0;overflow-wrap:anywhere;box-sizing:border-box;background:rgba(255,255,255,.07);border:1px solid rgba(245,208,254,.18);border-radius:14px;padding:10px 12px;opacity:0}
section.on .as-grid div{animation:as-flip .55s cubic-bezier(.2,.9,.3,1.2) calc(.2s + var(--i) * .15s) forwards}
.as-grid .wide{grid-column:1/-1}
.as-grid i{font-style:normal;font-size:11px;letter-spacing:.18em;color:#F5D0FE;opacity:.8;display:block}
.as-grid b{font-size:22px;display:block;margin:3px 0 2px;color:#fff}
.as-grid small{font-size:11.5px;opacity:.72;display:block;line-height:1.4}
.as-yj{display:grid;grid-template-columns:minmax(0,1fr) minmax(0,1fr);gap:8px}
.as-yj div{min-width:0;overflow-wrap:anywhere;box-sizing:border-box;border-radius:14px;padding:10px 12px;font-size:15px;line-height:1.4;opacity:0}
section.on .as-yj div{animation:as-flip .55s cubic-bezier(.2,.9,.3,1.2) 1.1s forwards}
section.on .as-yj .j{animation-delay:1.35s}
.as-yj .y{background:rgba(134,239,172,.1);border:1px solid rgba(134,239,172,.4)}
.as-yj .j{background:rgba(253,164,175,.1);border:1px solid rgba(253,164,175,.4)}
.as-yj b{display:block;font-size:24px;font-family:"Songti SC","Noto Serif CJK SC",serif;margin-bottom:2px}
.as-yj .y b{color:#86EFAC}.as-yj .j b{color:#FDA4AF}
.as-yj small{display:block;font-size:11.5px;opacity:.72;margin-top:3px}
.as-foot{font-size:11px;opacity:.5;text-align:center;margin-top:2px}
@keyframes as-tw{0%,100%{opacity:.12}50%{opacity:.85}}
@keyframes as-draw{to{stroke-dashoffset:0}}
@keyframes as-pop{from{opacity:0;transform:scale(.2)}to{opacity:1;transform:none}}
@keyframes as-fade{from{opacity:0;transform:translateY(6px)}to{opacity:1;transform:none}}
@keyframes as-flip{from{opacity:0;transform:perspective(400px) rotateX(-70deg)}to{opacity:1;transform:none}}
@keyframes as-halo{0%,100%{opacity:.06}50%{opacity:.38}}
@media (prefers-reduced-motion:reduce){.as-ln{stroke-dashoffset:0}.as-st,.as-no,.as-pf li,.as-grid div,.as-yj div{opacity:1}}
</style>"""

/** 家乡口味那一句（两份报告共用 [com.xjtu.toolbox.card.HometownTaste.line]）。 */
internal fun tasteLineOf(taste: TasteProfile?, period: String): String? = taste?.let { com.xjtu.toolbox.card.HometownTaste.line(it, period) }
