// l10n-ignore-file — 按季节生成的中文手账正文和交易分类。
package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.categoryOf
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * 本机记下的每天的痕迹，拿来写「那天你……」。
 *
 * 一天里能说的有好几样：上了什么课、约了图书馆、几点刷的第一笔、凌晨还开着盒子、吃了夜宵、找小岱聊天……
 * 每次挑最有特点的一两样说；同一页里说过的那一类往后排（[used]），不会满页都是「在某某苑吃了几顿」。
 * 吃饭排在最后：每天都有，最没特点，别的都没有时才说。
 */
internal class DayTraces(
    private val courses: Map<LocalDate, List<String>>,
    private val sections: Map<LocalDate, Int>,
    private val txs: Map<LocalDate, List<Transaction>>,
    /** 每天打开盒子的那些钟点。 */
    private val hours: Map<LocalDate, Set<Int>>,
    private val launches: Map<LocalDate, Long>,
    private val agent: Map<LocalDate, Long>,
    /** 每天约的图书馆区域。 */
    private val library: Map<LocalDate, String>,
) {
    private class Fact(val kind: String, val text: String, val weight: Int)

    /** 某一天：挑一两样最有特点的说。那天本机什么都没记就是 null。 */
    fun line(d: LocalDate, used: MutableSet<String>): String? = pick(dayFacts(d), used)

    /** 一段日子（樱花节那一周、第一场雪那两天）：说这几天合起来最有特点的一样，只说一样。 */
    fun line(days: ClosedRange<LocalDate>, used: MutableSet<String>): String? {
        val list = generateSequence(days.start) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= days.endInclusive }.toList()
        if (list.size == 1) return line(list.first(), used)
        val facts = buildList {
            val n = list.sumOf { sections[it] ?: 0 }
            if (n > 0) add(Fact("course", "上了 $n 节课", 5))
            list.count { it in library }.takeIf { it > 0 }?.let { add(Fact("library", "往图书馆钻了 $it 趟", 6)) }
            list.count { d -> hours[d].orEmpty().any { it in 0..3 } }.takeIf { it > 0 }?.let { add(Fact("night", "有 $it 个晚上过了零点还没睡", 6)) }
            list.sumOf { agent[it] ?: 0 }.takeIf { it >= 5 }?.let { add(Fact("agent", "和小岱聊了 $it 句", 3)) }
            val meals = list.flatMap { txs[it].orEmpty() }.filter { it.amount < 0 && categoryOf(it) == "餐饮" }
            if (meals.isNotEmpty()) {
                val where = meals.groupingBy { canteenOf(it.displayMerchant) }.eachCount().maxBy { it.value }.key
                add(Fact("meal", "在${where}吃了 ${meals.size} 顿", 1))
            }
            if (isEmpty()) list.sumOf { launches[it] ?: 0 }.takeIf { it > 0 }?.let { add(Fact("launch", "打开了 $it 次盒子", 0)) }
        }
        return pick(facts, used, single = true)
    }

    private fun dayFacts(d: LocalDate): List<Fact> = buildList {
        val names = courses[d].orEmpty()
        val n = sections[d] ?: 0
        when {
            n >= 8 -> add(Fact("course", "一天 $n 节课，从早坐到晚", 6))
            names.isNotEmpty() -> add(Fact("course", "上了「${names.first()}」" + if (names.size > 1) "等 ${names.size} 门课" else "", 5))
        }
        library[d]?.let { add(Fact("library", "约了图书馆${it.ifBlank { "的座" }}", 6)) }
        hours[d].orEmpty().filter { it in 0..3 }.maxOrNull()?.let { add(Fact("night", "凌晨 $it 点还开着盒子", 7)) }
        val day = txs[d].orEmpty().filter { it.amount < 0 }.sortedBy { it.time }
        // 5 点前的第一笔是熬夜（夜宵、自动售货机），不是早起
        day.firstOrNull()?.let { tx ->
            tx.hm()?.let { hm ->
                when {
                    hm < "05:00" -> add(Fact("night", "凌晨 ${hm.take(2).trimStart('0').ifEmpty { "0" }} 点还在刷卡", 7))
                    hm < "07:40" -> add(Fact("early", "$hm 就刷了第一笔，天大概刚亮", 6))
                }
            }
        }
        val meals = day.filter { categoryOf(it) == "餐饮" }
        meals.lastOrNull()?.let { tx -> tx.hm()?.takeIf { it >= "21:00" }?.let { add(Fact("late", "$it 还在${canteenOf(tx.displayMerchant)}吃夜宵", 5)) } }
        (agent[d] ?: 0).takeIf { it >= 5 }?.let { add(Fact("agent", "和小岱聊了 $it 句", 3)) }
        day.filter { categoryOf(it) != "餐饮" }.groupingBy { canteenOf(it.displayMerchant) }.eachCount()
            .filterKeys { it.isNotBlank() }.maxByOrNull { it.value }?.let { add(Fact("shop", "去了趟${it.key}", 2)) }
        if (meals.isNotEmpty()) {
            val where = meals.groupingBy { canteenOf(it.displayMerchant) }.eachCount().maxBy { it.value }.key
            add(Fact("meal", if (meals.size == 1) "在${where}吃了一顿" else "在${where}吃了 ${meals.size} 顿", 1))
        }
        if (isEmpty()) (launches[d] ?: 0).takeIf { it > 0 }?.let { add(Fact("launch", "打开了 $it 次盒子", 0)) }
    }

    /** 最有特点的一样，再配一样不同类的（够格的话）。这一页说过的类别扣分。 */
    private fun pick(facts: List<Fact>, used: MutableSet<String>, single: Boolean = false): String? {
        val ranked = facts.sortedByDescending { it.weight - if (it.kind in used) 10 else 0 }
        val first = ranked.firstOrNull() ?: return null
        val second = if (single) null
        else ranked.drop(1).firstOrNull { it.kind !in used && it.weight >= 3 && first.text.length + it.text.length <= 24 }
        return listOfNotNull(first, second).onEach { used += it.kind }.joinToString("，") { it.text }
    }

    private fun Transaction.hm(): String? = time.drop(11).take(5).takeIf { it.length == 5 }

    companion object {
        fun of(
            courses: YearCourses?,
            txs: List<Transaction>,
            usageRows: List<Triple<LocalDate, String, Long>>,
            agentRows: List<Triple<LocalDate, String, Long>>,
            library: Map<LocalDate, String>,
        ) = DayTraces(
            courses = courses?.dayCourses.orEmpty(),
            sections = courses?.perDay.orEmpty(),
            txs = txs.groupBy { dateOf(it.time) }.filterKeys { it != null }.mapKeys { it.key!! },
            hours = usageRows.filter { it.second.startsWith("hour:") }.groupBy { it.first }
                .mapValues { (_, l) -> l.mapNotNull { it.second.removePrefix("hour:").toIntOrNull() }.toSet() },
            launches = usageRows.filter { it.second == "launch" }.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third } },
            agent = agentRows.filter { it.second == "msg" }.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third } },
            library = library,
        )
    }
}

/** 本机记下的图书馆约座：哪天、约在哪个区域。 */
internal fun libraryDays(account: String?, from: LocalDate, until: LocalDate): Map<LocalDate, String> =
    runCatching { com.xjtu.toolbox.library.LibraryLog.readCards(account) }.getOrDefault(emptyList())
        .mapNotNull { c -> dateOf(c.date)?.takeIf { it in from..until }?.let { it to c.area.ifBlank { c.place } } }
        .toMap()

/** 这一年碰到的几个正常学期，生成过总结的拿出称号：学期码 → 称号。 */
internal fun termTitles(env: ReportAnalysisEnv, account: String?, year: Int): Map<String, String> =
    listOf("${year - 1}-$year-1", "${year - 1}-$year-2", "$year-${year + 1}-1").mapNotNull { code ->
        runCatching { env.termMeta(account, code)?.title }.getOrNull()?.takeIf { it.isNotBlank() }?.let { code to it }
    }.toMap()

/**
 * 把这一年切成五季，每季收：校园里的那件事（[YearEvents.moments]）、这一季的大事和节日、今年第一笔 / 第一节课、
 * 最满的那天，都接上「那天你……」；再加这一季上了几节课、吃了几顿、最常去哪、离校最久的一次。
 */
internal fun seasons(
    year: Int,
    until: LocalDate,
    courses: YearCourses?,
    card: YearCard?,
    txs: List<Transaction>,
    traces: DayTraces,
    specialDays: List<Pair<LocalDate, String>>,
    /** 生成过总结的学期：结束那天、「秋季学期 / 春季学期」、称号。挂在时间线上「秋季学期结束 · 那学期你是……」。 */
    termEnds: List<Triple<LocalDate, String, String>> = emptyList(),
    /** 别处算好的特别的一天（世界杯决赛那晚你也醒着）。 */
    extraItems: List<SeasonItem> = emptyList(),
    /** 考研事件只面向本科毕业年级（明年 6 月毕业的应届生），其余年级和研究生不展示。 */
    includeKaoyan: Boolean = false,
    /** 高考事件只面向当年入学的本科大一新生。 */
    includeGaokao: Boolean = false,
    /** 当年刚入学的新生（本科或研究生）：开学典礼不说「你的学号又老了一届」。 */
    isNewIntake: Boolean = false,
): List<Season> = SeasonKey.entries.filter { LocalDate(year, it.months.first, 1) <= until }.map { key ->
    fun inSeason(d: LocalDate) = d.year == year && d.monthNumber in key.months && d <= until
    val used = mutableSetOf<String>()
    val moment = YearEvents.moments(year).firstOrNull { inSeason(it.start) }?.let { m ->
        val end = minOf(m.end, until)
        SeasonMoment(m.start, end, m.title, m.line, m.span, traces.line(m.start..end, used))
    }
    // 留谁的顺序（priority）：交大自己的事 > 只属于你的日子（今年第一笔、第一节课）> 学生的大事、世界杯那晚 >
    // 最满的一天 > 节日。节日最多、也最不特别，垫底；先排的也先挑「你」那句的说法
    // 先选定留哪几条，再按日期顺序生成「你那天」：被挤掉的条目不该占掉「你」那句的说法（used）
    val needsYou = mutableSetOf<Pair<LocalDate, String>>()
    val candidates = buildList {
        YearEvents.events(year).filter { inSeason(it.date) && it.kind == YearEvents.Kind.XJTU }.forEach { e ->
            val line = when {
                e.title != "开学典礼" -> e.line
                includeGaokao -> YearEvents.undergradIntake[year]?.people?.let { "这一天，你也是这 ${it.removeSuffix("名").trim()} 个人里的一个" } ?: "这一天，你也是今年新同学里的一个"
                isNewIntake -> YearEvents.undergradIntake[year]?.people?.let { "交大迎来了 $it 本科新同学" } ?: e.line
                else -> e.line
            }
            add(SeasonItem(e.date, e.title, line, priority = 5)); needsYou += e.date to e.title
        }
        txs.firstOrNull { it.amount < 0 }?.let { tx ->
            dateOf(tx.time)?.takeIf(::inSeason)?.let { d ->
                val clock = tx.time.drop(11).take(5).trimStart('0').let { if (it.startsWith(":")) "0$it" else it }
                val where = canteenOf(tx.displayMerchant).ifBlank { tx.displayMerchant }
                add(SeasonItem(d, "今年第一笔", "", "$clock，在$where", priority = 4))
            }
        }
        courses?.firstClass?.takeIf { inSeason(it.first) }?.let { (d, name) -> add(SeasonItem(d, "今年第一节课", "", "「$name」", priority = 4)) }
        termEnds.filter { inSeason(it.first) }.forEach { (d, label, title) ->
            add(SeasonItem(d, "${label}结束", "", "那学期你是「$title」", priority = 4))
        }
        YearEvents.events(year).filter {
            inSeason(it.date) && it.kind == YearEvents.Kind.STUDENT &&
                (includeKaoyan || it.title != "考研") &&
                (includeGaokao || it.title != "高考")
        }.forEach { e ->
            add(SeasonItem(e.date, e.title, e.line, priority = 3)); needsYou += e.date to e.title
        }
        addAll(extraItems.filter { inSeason(it.date) }.map { it.copy(priority = 3) })
        // 只有全年最满的那天才叫「今年最满的一天」（季节里的前几名不一定拉得开）
        specialDays.firstOrNull()?.takeIf { inSeason(it.first) }?.let { (d, t) -> add(SeasonItem(d, "今年最满的一天", "", t, priority = 2)) }
        // 节日那天本机没记录就不收（只看有没有，说法等选定以后再定）
        festivals(year).filter { inSeason(it.second) && traces.line(it.second, mutableSetOf()) != null }.forEach { (name, d) ->
            add(SeasonItem(d, name, "", priority = 1)); needsYou += d to name
        }
    }
    // 名额放宽到 6：屏幕放不下时页面脚本按 priority 从小往大藏（见 fitSlides），大屏能多看几条
    val items = candidates.distinctBy { it.date to it.title }.sortedByDescending { it.priority }.take(6).sortedBy { it.date }
        .map { if (it.date to it.title in needsYou) it.copy(you = traces.line(it.date, used)) else it }
    val seasonMeals = txs.filter { tx -> tx.amount < 0 && categoryOf(tx) == "餐饮" && dateOf(tx.time)?.let(::inSeason) == true }
    Season(
        key = key,
        moment = moment,
        items = items,
        sections = key.months.sumOf { courses?.perMonth?.getOrNull(it - 1) ?: 0 },
        meals = key.months.sumOf { card?.monthMeals?.get(it) ?: 0 },
        topPlace = seasonMeals.groupingBy { canteenOf(it.displayMerchant) }.eachCount()
            .filterKeys { it.isNotBlank() }.maxByOrNull { it.value }?.takeIf { it.value >= 3 }?.toPair(),
        away = card?.awayStretches.orEmpty().filter { inSeason(it.first) }.maxByOrNull { it.second },
    )
}
