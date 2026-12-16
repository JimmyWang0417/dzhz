package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.HometownTaste
import com.xjtu.toolbox.card.TasteProfile

/**
 * 星盘页：星座判词 + 数据为证 + 家乡口味（年度报告再加一条幸运月）。
 *
 * 判词图个乐，只说好话，同一个人每次一样；「数据为证」从这个人真实的数里挑两条最突出的，
 * 句句是真的（判词写得宽、事实挑得准，这就是星座「准」的原理）。
 * 星座来自学籍生日（只有 Android 读得到），省份来自学号（三端都有）；两样都凑不出东西时整页不出。
 * 星座、省份只在这一页出现，不上总结海报。
 */

/** 一条可拿来作证的数：[strength] ≥ 1 才够格，越大越突出。 */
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

/** 这个星座的「数据为证」：在它的几种数里挑够格的、最突出的两条。 */
internal fun proofsFor(sign: String, metrics: Map<String, Proof>): List<String> =
    ZODIAC[sign]?.proofs.orEmpty().mapNotNull { metrics[it] }.filter { it.strength >= 1.0 }
        .sortedByDescending { it.strength }.take(2).map { it.text }

private fun MutableMap<String, Proof>.proof(key: String, value: Number?, threshold: Double, text: (Long) -> String) {
    val v = value?.toDouble() ?: return
    if (v <= 0) return
    put(key, Proof(text(v.toLong()), v / threshold))
}

/** 学期报告里能拿来作证的数。 */
internal fun TermReport.proofMetrics(taste: TasteProfile?): Map<String, Proof> = buildMap {
    proof("early", courses?.earlyClasses, 20.0) { "赶了 $it 个早八" }
    proof("latest", courses?.latestSection?.takeIf { it >= 11 }, 11.0) { "最晚上到第 $it 节" }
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
    proof("owl", owlCount, 10.0) { "深夜活跃 $it 次" }
    todos?.takeIf { it.created >= 5 }?.let { t -> proof("todoRate", (t.rate * 100).toInt(), 70.0) { "待办完成 $it%" } }
    proof("streak", attendance?.longestStreak, 15.0) { "连续准时 $it 次" }
    attendance?.takeIf { it.late == 0 && it.absent == 0 && it.total >= 20 }?.let { a ->
        put("perfect", Proof("${a.total} 次打卡零迟到零缺勤", 1.2))
    }
    grades?.best?.let { b -> (equivalentScore(b) ?: 0.0).takeIf { it >= 90 }?.let { put("best", Proof("「${b.courseName}」拿了 ${scoreLabel(b)}", it / 90)) } }
    proof("top95", grades?.top95, 1.0) { "$it 门 95 分以上" }
    proof("credits", grades?.credits, 20.0) { "修了 $it 学分" }
}

/** 年度报告里能拿来作证的数（字段比学期少，够不上的星座就只放判词）。 */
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
    todos?.takeIf { it.created >= 10 }?.let { t -> proof("todoRate", (t.rate * 100).toInt(), 70.0) { "待办完成 $it%" } }
    grades?.best?.let { b -> (equivalentScore(b) ?: 0.0).takeIf { it >= 90 }?.let { put("best", Proof("「${b.courseName}」拿了 ${scoreLabel(b)}", it / 90)) } }
    proof("top95", grades?.top95, 1.0) { "$it 门 95 分以上" }
    proof("credits", grades?.credits, 40.0) { "修了 $it 学分" }
}

/** 幸运月：全年课和饭加起来最多的那个月（年度报告用）。 */
internal fun YearReport.luckyMonth(): Pair<Int, String>? {
    val sections = courses?.perMonth.orEmpty()
    val meals = card?.monthMeals.orEmpty()
    val score = (1..12).associateWith { m -> sections.getOrElse(m - 1) { 0 } + (meals[m] ?: 0) }
    val (m, s) = score.maxByOrNull { it.value }?.takeIf { it.value > 0 } ?: return null
    if (s <= 0) return null
    val parts = listOfNotNull(
        sections.getOrElse(m - 1) { 0 }.takeIf { it > 0 }?.let { "上了 $it 节课" },
        meals[m]?.takeIf { it > 0 }?.let { "吃了 $it 顿" },
    )
    return m to "这个月你" + parts.joinToString("、")
}

/**
 * 星盘页本体。[sign] 为 null 时只放家乡口味；判词、家乡口味都没有就返回 null（整页不出）。
 * 学期页深色、年度页纸色，配色由调用方给。
 */
internal fun starChartSlide(
    sign: String?,
    metrics: Map<String, Proof>,
    tasteLine: String?,
    lucky: Pair<Int, String>?,
    from: String, to: String, accent: String,
): String? {
    val z = sign?.let { ZODIAC[it] }
    if (z == null && tasteLine == null) return null
    return slide("星盘", from, to, accent, null) {
        lead("sparkle", "星盘")
        if (z != null && sign != null) {
            big("$sign · ${z.title}", 34)
            body(z.verdict)
            proofsFor(sign, metrics).forEach { note("check", it) }
            lucky?.let { (m, what) -> note("calendar", "${sign}的幸运月：$m 月。$what") }
        }
        tasteLine?.let { note("bowl", it) }
        small("星盘图个乐，数字都是真的")
    }
}

/** 家乡口味那一句（两份报告共用 [HometownTaste.line]）。 */
internal fun tasteLineOf(taste: TasteProfile?, period: String): String? = taste?.let { HometownTaste.line(it, period) }
