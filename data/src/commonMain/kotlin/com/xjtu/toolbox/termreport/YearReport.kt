package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentUsage
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.uniqueKey
import com.xjtu.toolbox.card.categoryOf
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable

/**
 * 年度总结：按自然年（1 月 1 日—12 月 31 日）。北京时间 **12 月 26 日** 起能看当年这份，统计到打开那天；
 * 元旦之后再刷新就补上年底那几天。一直到下一年 12 月 26 日之前，打开的都是「去年」那份。
 *
 * 和学期总结分工：学期总结细看一学期（课、考勤、干饭细节）；年度总结看一整年的节奏——
 * 今年出分的课、这一年上过的课、12 个月的花销曲线、假期和学期、节日那天、第一次、最特别的几天，以及你和盒子的一年。
 */
object YearReportSchedule {
    const val UNLOCK_MONTH = 12
    const val UNLOCK_DAY = 26

    fun unlockDate(year: Int) = LocalDate(year, UNLOCK_MONTH, UNLOCK_DAY)

    /** 现在能看哪一年的（北京时间）。 */
    fun availableYear(today: LocalDate = todayOnCampus()): Int =
        if (today >= unlockDate(today.year)) today.year else today.year - 1

    /** 统计到哪天：当年的到今天，往年的到 12 月 31 日。 */
    fun until(year: Int, today: LocalDate = todayOnCampus()): LocalDate =
        minOf(today, LocalDate(year, 12, 31))
}

/**
 * 年度总结的提醒：北京时间 12 月 26 日起，后台第一轮检查时提醒一次「年度总结好了」；
 * 每个账号每年只提醒一次，过了次年 1 月底就不再补发。
 */
object YearReportReminder {
    private val store get() = com.xjtu.toolbox.platform.keyValueStore("year_report")

    /** 今天该不该为哪一年发：12 月 26 日到次年 1 月底之间、这一年还没发过。返回年份或 null（纯函数，好测）。 */
    internal fun dueYear(today: LocalDate, alreadyNotified: (Int) -> Boolean): Int? {
        val year = YearReportSchedule.availableYear(today)
        if (year < 2026 || today > LocalDate(year + 1, 1, 31) || alreadyNotified(year)) return null
        return year
    }

    /** 该发就返回那条提醒；发出去之后调 commit 记下，没发出去下一轮再试。 */
    fun notificationIfDue(account: String?, today: LocalDate = todayOnCampus()): ReportReminder? {
        fun key(y: Int) = "notified:${account.orEmpty()}:$y"
        val year = dueYear(today) { store.getString(key(it)) != null } ?: return null
        return ReportReminder("$year 年度总结好了", "这一年的课、饭和你走过的日子，都替你记着呢。来翻翻吧") {
            store.putString(key(year), today.toString())
        }
    }
}

data class YearReport(
    val year: Int,
    val from: LocalDate,
    val until: LocalDate,
    val courses: YearCourses?,
    val grades: YearGrades?,
    val card: YearCard?,
    val usage: UsageStats?,
    val agent: AgentStats?,
    val games: GameStats?,
    val todos: TodoStats?,
    val library: LibraryStats?,
    val fitness: String?,
    val festivals: List<FestivalDay> = emptyList(),
    /** 「今年第一次」：标题 → 那一次的描述。 */
    val firsts: List<Pair<String, String>> = emptyList(),
    /** 每个月一句话（1–12 月里已经过去的）。 */
    val months: List<MonthLine> = emptyList(),
    /** 这一年最特别的几天：日期 → 那天发生了什么。 */
    val specialDays: List<Pair<LocalDate, String>> = emptyList(),
    val project: ProjectStory? = null,
    val installedOn: LocalDate? = null,
    /** 你是哪一届（推不出来为 null，「你和这些同学」那页就不出）。 */
    val cohort: Cohort? = null,
    /** 交大和学生的大事件，接上你那天在做什么（本机有那天记录的才收）。 */
    val eventDays: List<EventDay> = emptyList(),
) {
    val days get() = (until.toEpochDays() - from.toEpochDays() + 1).toInt()

    /** 这一年的关键词：哪一项最突出就是哪个词。 */
    fun keyword(): String {
        val dims = listOfNotNull(
            card?.meals?.let { "好好吃饭" to it / 600.0 },
            courses?.sections?.let { "满课" to it / 800.0 },
            library?.days?.let { "沉淀" to it / 60.0 },
            usage?.lateLaunches?.let { "夜色" to it / 80.0 },
            agent?.messages?.let { "好奇" to it / 500.0 },
            todos?.created?.let { "计划" to it / 100.0 },
        )
        return dims.maxByOrNull { it.second }?.takeIf { it.second >= 0.15 }?.first ?: "平常"
    }
}

data class YearCourses(
    /** 这一年上过的课（门数，按课名去重）。 */
    val courses: Int,
    /** 这一年上课的总节数（只算落在这一年的那几周）。 */
    val sections: Int,
    /** 1–12 月各上了几节。 */
    val perMonth: List<Int>,
    val early: Int,
    val topTeacher: Pair<String, Int>?,
    val topBuilding: Pair<String, Int>?,
    val topCourse: Pair<String, Int>?,
    /** 今年第一节课：日期、课名。 */
    val firstClass: Pair<LocalDate, String>?,
    /** 每天上了几节（算「最特别的几天」用）。 */
    val perDay: Map<LocalDate, Int> = emptyMap(),
    /** 和这一年重叠、但本机没缓存课表的正常学期（名字）：那几个月的零课时不能当成放假。 */
    val missingTerms: List<String> = emptyList(),
)

/** 今年出分的课：上一学年秋季（1 月出分）+ 春季 + 小学期。 */
data class YearGrades(
    val count: Int,
    val credits: Double,
    val gpa: Double,
    val best: ScoreItem?,
    val top95: Int,
    val failed: Int,
)

data class YearCard(
    val spend: Double,
    /** 1–12 月各花了多少。 */
    val monthly: List<Double>,
    val activeDays: Int,
    val meals: Int,
    val topCanteen: Pair<String, Int>?,
    /** 学期里、假期里平均每天花多少；某一边天数太少就是 null。 */
    val termDaily: Double?,
    val vacationDaily: Double?,
    val priciestDay: Pair<LocalDate, Double>?,
    /** 最长连着没刷卡（大概是离校了）：从哪天起、几天。 */
    val longestAway: Pair<LocalDate, Int>?,
    val firstTx: Transaction?,
    /** 本机的流水没覆盖到年初（没补齐整年），数字偏小。 */
    val isPartial: Boolean,
    /** 每天刷了几笔（算「最特别的几天」用）。 */
    val perDay: Map<LocalDate, Int> = emptyMap(),
    /** 每个月最常去的商户和次数。 */
    val monthTop: Map<Int, Pair<String, Int>> = emptyMap(),
    val monthMeals: Map<Int, Int> = emptyMap(),
)

data class FestivalDay(val name: String, val date: LocalDate, val line: String)

/**
 * 你是哪一届。[enrollYear] 由本机数据推：最早有成绩或课表的学期的起始年（2023-2024-1 → 2023 级）。
 * [enrolledThisFall]：这一年秋季学期还有学校排的课。
 *
 * 不替还在读的人判断哪年毕业：四年制、五年制（临床医学、建筑学等）都有，大四也可能还有大五。
 * 只说「这是你在交大的第 N 年」；只有秋季已经没课、入学满四年的，才当作今年已经毕业。
 */
data class Cohort(
    val enrollYear: Int,
    val postgraduate: Boolean,
    val enrolledThisFall: Boolean,
    /** 学制年数（学籍里有才有）。有了它就能准确知道哪年毕业，五年制、八年制都不会错。 */
    val schoolingYears: Int? = null,
) {
    /** 到这一年年底是在交大的第几年（9 月入学，年底已经开始了那一学年）。 */
    fun yearInSchool(year: Int) = year - enrollYear + 1

    /** 按学制算的毕业年份（6 月毕业）；不知道学制为 null。 */
    val graduationYear: Int? get() = schoolingYears?.let { enrollYear + it }

    /** 今年 6 月已经毕业：只有知道学制才说（光看课表缓存会把没缓存秋季课表的在读同学误判成毕业）。 */
    fun graduatedThisYear(year: Int) = graduationYear == year

    /** 学制和年级都是学籍里来的；推算出来的届别只说「第 N 年」，不说新生、毕业这类话。 */
    val fromProfile: Boolean get() = schoolingYears != null

    /** 明年毕业（只有知道学制时才说）。 */
    fun graduatesNextYear(year: Int) = graduationYear == year + 1
}

/** 一件大事 + 你那天在做什么。 */
data class EventDay(val date: LocalDate, val title: String, val line: String, val you: String, val xjtu: Boolean)

data class MonthLine(val month: Int, val line: String)

/** 节日（含农历节日的公历日期，按年写死；没写到的年份只有公历节日）。 */
internal fun festivals(year: Int): List<Pair<String, LocalDate>> {
    val fixed = listOf(
        "元旦" to LocalDate(year, 1, 1),
        "情人节" to LocalDate(year, 2, 14),
        "劳动节" to LocalDate(year, 5, 1),
        "国庆" to LocalDate(year, 10, 1),
        "平安夜" to LocalDate(year, 12, 24),
    )
    val lunar = when (year) {
        2026 -> listOf("春节" to LocalDate(2026, 2, 17), "元宵" to LocalDate(2026, 3, 3), "清明" to LocalDate(2026, 4, 5),
            "端午" to LocalDate(2026, 6, 19), "七夕" to LocalDate(2026, 8, 19), "中秋" to LocalDate(2026, 9, 25))
        2027 -> listOf("春节" to LocalDate(2027, 2, 6), "元宵" to LocalDate(2027, 2, 20), "清明" to LocalDate(2027, 4, 5),
            "端午" to LocalDate(2027, 6, 9), "七夕" to LocalDate(2027, 8, 8), "中秋" to LocalDate(2027, 9, 15))
        2028 -> listOf("春节" to LocalDate(2028, 1, 26), "元宵" to LocalDate(2028, 2, 9), "清明" to LocalDate(2028, 4, 4),
            "端午" to LocalDate(2028, 5, 28), "七夕" to LocalDate(2028, 8, 26), "中秋" to LocalDate(2028, 10, 3))
        else -> emptyList()
    }
    return (fixed + lunar).sortedBy { it.second }
}

// ── 整年校园卡流水：生成前补一次（见 YearDataFill），存一份 ──

/** [until]：流水**完整覆盖**到哪天（抓取当天还没过完，不算）。 */
@Serializable
internal data class YearCardCache(val until: String, val txs: List<Transaction>)

internal fun yearCardKey(year: Int) = "year_report_card_$year"

internal fun yearCardCache(env: TermReportEnv, account: String?, year: Int): YearCardCache? =
    runCatching { env.cache(account).readStaleAs<YearCardCache>(yearCardKey(year)) }.getOrNull()

/** 这一年本机能拼出来的全部流水：整年补齐的那份、各学期补齐的、校园卡页快照，按时间+金额+商户去重。 */
private suspend fun yearTransactions(env: TermReportEnv, account: String?, year: Int, terms: List<KnownTerm>): List<Transaction> {
    val all = buildList {
        yearCardCache(env, account, year)?.let { addAll(it.txs) }
        terms.forEach { t -> termCardTransactions(env, account, t.code)?.let { addAll(it) } }
        runCatching { env.cardSnapshot(account) }.getOrNull()?.let { addAll(it.transactions) }
    }
    return all.distinctBy { it.uniqueKey() }
        .filter { dateOf(it.time)?.year == year }
        .sortedBy { it.time }
}

suspend fun loadYearReport(env: TermReportEnv, year: Int, refreshProjectStory: Boolean = true, today: LocalDate = todayOnCampus()): YearReport =
    withContext(Dispatchers.IO) {
        val account = AccountContext.activeAccountId
        val from = LocalDate(year, 1, 1)
        val until = YearReportSchedule.until(year, today)
        val terms = runCatching { knownTerms() }.getOrDefault(emptyList())
            .filter { it.startDate <= until && it.endDate >= from }
        val txs = runCatching { yearTransactions(env, account, year, terms) }.getOrDefault(emptyList())
        val courses = runCatching { yearCourses(env, account, terms, from, until) }.getOrNull()
        val card = runCatching { yearCard(txs, terms, from, until, fullYear = yearCardCache(env, account, year) != null) }.getOrNull()
        val usageRows = runCatching { AppUsage.between(from, until) }.getOrDefault(emptyList())
        val agentRows = runCatching { AgentUsage.between(from, until) }.getOrDefault(emptyList())
        YearReport(
            year = year,
            from = from,
            until = until,
            courses = courses,
            grades = runCatching { yearGrades(env, account, year) }.getOrNull(),
            card = card,
            usage = runCatching { usageStats(from, until) }.getOrNull(),
            agent = runCatching { agentStats(from, until) }.getOrNull(),
            games = runCatching { gameStats(from, until) }.getOrNull(),
            todos = runCatching { todoStats(account, from, until) }.getOrNull(),
            library = runCatching { libraryStats(account, from, until) }.getOrNull(),
            fitness = runCatching { env.fitness(account) }.getOrNull()
                ?.let { s -> listOfNotNull(s.value.ifBlank { null }, s.detail?.ifBlank { null }).joinToString(" · ") }
                ?.takeIf { it.isNotBlank() && year.toString() in it },
            festivals = festivalDays(year, until, txs),
            firsts = firsts(txs, courses, usageRows, agentRows),
            months = monthLines(year, until, courses, card),
            specialDays = specialDays(courses, card, usageRows),
            project = runCatching { loadProjectStory(refreshProjectStory) }.getOrNull(),
            installedOn = env.installDate(),
            cohort = runCatching { cohort(env, account, year) }.getOrNull(),
            eventDays = (YearEvents.events(year).filter { it.date <= until }.mapNotNull { e ->
                dayLine(e.date, courses, txs, usageRows)?.let { EventDay(e.date, e.title, e.line, it, e.kind == YearEvents.Kind.XJTU) }
            } + listOfNotNull(worldCupNight(year, usageRows))).sortedBy { it.date },
        )
    }

/** 世界杯决赛那晚：开球前后（凌晨 2—5 点之间）打开过盒子才写，没打开就不猜。 */
private fun worldCupNight(year: Int, usageRows: List<Triple<LocalDate, String, Long>>): EventDay? {
    val (day, kickoff) = YearEvents.worldCupFinal[year] ?: return null
    // 开球前后：凌晨 2:00—4:59
    val hour = usageRows.filter { it.first == day && it.second.startsWith("hour:") }
        .mapNotNull { it.second.removePrefix("hour:").toIntOrNull() }.filter { it in 2..4 }.minOrNull() ?: return null
    return EventDay(day, "世界杯决赛", "北京时间凌晨 $kickoff 点开球，全世界一起熬夜", "那晚凌晨 $hour 点，你也醒着", false)
}

/**
 * 你是哪一届：优先用学籍里的年级和学制（[TermReportEnv.studentYears]）。
 * 没有就按成绩里最早的学期推，而且只在明显还在读（入学不满四年）时才用：
 * 只看课表缓存会把这学期才开始用盒子的高年级同学认成新生，入学满四年的又分不清毕业没毕业。
 */
private suspend fun cohort(env: TermReportEnv, account: String?, year: Int): Cohort? {
    val pg = AccountContext.activeAccountType == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE
    val fallCode = "$year-${year + 1}-1"
    val fallCourses = ScheduleCache.readCourses(env.cache(account), fallCode).orEmpty().any { !it.isUserCreated }
    env.studentYears(account)?.takeIf { it.grade in (year - 10)..year }?.let { y ->
        return Cohort(y.grade, pg, fallCourses, y.schoolingYears)
    }
    val codeRe = Regex("""^(\d{4})-\d{4}-[123]$""")
    val scoreTerms = StoreJwappScoreCache(env.cache(account)).read(Long.MAX_VALUE).orEmpty()
        .filter { it.scoreList.isNotEmpty() }.map { it.termCode }
    val enroll = scoreTerms.mapNotNull { codeRe.find(it)?.groupValues?.get(1)?.toIntOrNull() }.minOrNull() ?: return null
    // 推算的只用在入学 1–3 年的同学身上（今年入学的年底多半还没成绩，也到不了这里）
    if (year - enroll !in 1..3) return null
    return Cohort(enrollYear = enroll, postgraduate = pg, enrolledThisFall = fallCourses)
}

/** 你那天在做什么：上了几节课、在哪吃的饭、打开了几次盒子。那天本机什么都没记就是 null。 */
private fun dayLine(d: LocalDate, courses: YearCourses?, txs: List<Transaction>, usageRows: List<Triple<LocalDate, String, Long>>): String? {
    val sections = courses?.perDay?.get(d) ?: 0
    val meals = txs.filter { it.amount < 0 && dateOf(it.time) == d && categoryOf(it) == "餐饮" }
    val launches = usageRows.filter { it.first == d && it.second == "launch" }.sumOf { it.third }
    val parts = buildList {
        if (sections > 0) add("上了 $sections 节课")
        if (meals.isNotEmpty()) {
            val where = meals.groupingBy { canteenOf(it.displayMerchant) }.eachCount().maxBy { it.value }.key
            add(if (meals.size == 1) "在${where}吃了一顿" else "在${where}吃了 ${meals.size} 顿")
        }
        if (isEmpty() && launches > 0) add("打开了 $launches 次盒子")
    }
    return parts.joinToString("，").ifBlank { null }
}

/** 一门课某一周某一天的日期：开学那周的周一 + (周次-1)×7 + (星期几-1)。 */
private fun occurrence(term: KnownTerm, week: Int, dayOfWeek: Int): LocalDate =
    term.startDate.minus(term.startDate.dayOfWeek.ordinal, DateTimeUnit.DAY)
        .plus((week - 1) * 7 + (dayOfWeek - 1), DateTimeUnit.DAY)

private fun yearCourses(env: TermReportEnv, account: String?, terms: List<KnownTerm>, from: LocalDate, until: LocalDate): YearCourses? {
    val perMonth = IntArray(12)
    val perDay = HashMap<LocalDate, Int>()
    val teachers = HashMap<String, Int>()
    val buildings = HashMap<String, Int>()
    val byCourse = HashMap<String, Int>()
    var early = 0
    var first: Pair<LocalDate, String>? = null
    val missing = ArrayList<String>()
    for (t in terms) {
        val cached = ScheduleCache.readCourses(env.cache(account), t.code)
        if (cached == null && !t.code.endsWith("-3")) missing += t.name
        val items = cached.orEmpty().filter { !it.isUserCreated }
        for (c in items) {
            if (c.dayOfWeek !in 1..7) continue
            val sections = (c.endSection - c.startSection + 1).coerceAtLeast(1)
            val dates = c.getWeeks().filter { it in 1..t.weeks.coerceAtLeast(1) }
                .map { occurrence(t, it, c.dayOfWeek) }.filter { it in from..until }
            if (dates.isEmpty()) continue
            val n = dates.size * sections
            dates.forEach { d ->
                perMonth[d.monthNumber - 1] += sections
                perDay.merge(d, sections, Int::plus)
                if (first == null || d < first!!.first) first = d to c.courseName.trim()
            }
            if (c.startSection == 1) early += dates.size
            c.teacher.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.forEach { teachers.merge(it, n, Int::plus) }
            if (c.location.isNotBlank()) buildings.merge(buildingOf(c.location), n, Int::plus)
            if (c.courseName.isNotBlank()) byCourse.merge(c.courseName.trim(), n, Int::plus)
        }
    }
    if (byCourse.isEmpty()) return null
    return YearCourses(
        courses = byCourse.size,
        sections = perMonth.sum(),
        perMonth = perMonth.toList(),
        early = early,
        topTeacher = teachers.top(),
        topBuilding = buildings.top(),
        topCourse = byCourse.top(),
        firstClass = first,
        perDay = perDay,
        missingTerms = missing,
    )
}

/** 今年出分的课 = 「(year-1)-year」这一学年的全部成绩（秋季那学期的分是 1 月出的）。 */
private suspend fun yearGrades(env: TermReportEnv, account: String?, year: Int): YearGrades? {
    val terms = StoreJwappScoreCache(env.cache(account)).read(Long.MAX_VALUE) ?: return null
    val prefix = "${year - 1}-$year-"
    val list = terms.filter { it.termCode.startsWith(prefix) }.flatMap { it.scoreList }
    if (list.isEmpty()) return null
    val info = ScoreCalculator.calculateGpaForCourses(list)
    val level = list.associateWith { equivalentScore(it) }
    return YearGrades(
        count = list.size,
        credits = list.sumOf { it.coursePoint },
        gpa = info.gpa,
        best = list.filter { level[it] != null }.maxWithOrNull(compareBy({ level[it] }, { it.scoreValue ?: 0.0 })),
        top95 = level.values.filterNotNull().count { it >= 95 },
        failed = list.count { !ScoreCalculator.isPassed(it) },
    )
}

/** [fullYear]：整年流水从 1 月 1 日补齐过（有了它就不提示「前面的没算进来」）。 */
private fun yearCard(txs: List<Transaction>, terms: List<KnownTerm>, from: LocalDate, until: LocalDate, fullYear: Boolean): YearCard? {
    val spent = txs.filter { it.amount < 0 && dateOf(it.time)?.let { d -> d in from..until } == true }
    if (spent.isEmpty()) return null
    val byDay = spent.groupBy { dateOf(it.time)!! }
    val monthly = DoubleArray(12)
    spent.forEach { monthly[dateOf(it.time)!!.monthNumber - 1] += -it.amount }
    val meals = spent.filter { categoryOf(it) == "餐饮" }
    fun inTerm(d: LocalDate) = terms.any { d >= it.startDate && d <= it.endDate }
    // 学期 vs 假期：按日历天数平均（没刷卡的那天也算进去），某一边不到两周就不比
    val firstDay = byDay.keys.min()
    val days = generateSequence(maxOf(from, firstDay)) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= until }.toList()
    val (termDays, vacationDays) = days.partition(::inTerm)
    fun daily(ds: List<LocalDate>) = ds.takeIf { it.size >= 14 }?.let { l -> l.sumOf { d -> byDay[d]?.sumOf { -it.amount } ?: 0.0 } / l.size }
    val away = byDay.keys.sorted().zipWithNext().maxByOrNull { (a, b) -> b.toEpochDays() - a.toEpochDays() }
        ?.let { (a, b) -> a.plus(1, DateTimeUnit.DAY) to (b.toEpochDays() - a.toEpochDays() - 1).toInt() }
        ?.takeIf { it.second >= 7 }
    val byMonth = spent.groupBy { dateOf(it.time)!!.monthNumber }
    return YearCard(
        spend = spent.sumOf { -it.amount },
        monthly = monthly.toList(),
        activeDays = byDay.size,
        meals = meals.size,
        topCanteen = meals.groupingBy { canteenOf(it.displayMerchant) }.eachCount().filterKeys { it.isNotBlank() }.top(),
        termDaily = daily(termDays),
        vacationDaily = daily(vacationDays),
        priciestDay = byDay.mapValues { (_, l) -> l.sumOf { -it.amount } }.maxByOrNull { it.value }?.toPair(),
        longestAway = away,
        firstTx = spent.minByOrNull { it.time },
        // 没补过整年、拼出来的流水又从年中才开始：数字偏小。补过整年的，年中才有流水就是真的（比如秋季才入学）
        isPartial = !fullYear && firstDay > from.plus(30, DateTimeUnit.DAY),
        perDay = byDay.mapValues { it.value.size },
        monthTop = byMonth.mapValues { (_, l) -> l.groupingBy { canteenOf(it.displayMerchant) }.eachCount().filterKeys { it.isNotBlank() }.top() }
            .filterValues { it != null }.mapValues { it.value!! },
        monthMeals = byMonth.mapValues { (_, l) -> l.count { categoryOf(it) == "餐饮" } },
    )
}

/** 商户名到「去处」：「康桥苑一楼 03 窗口」→「康桥苑」；拆不出来原样用。 */
internal fun canteenOf(merchant: String): String {
    val m = merchant.trim()
    val cut = Regex("""^(.+?(?:苑|餐厅|食堂|超市|广场|中心|楼))""").find(m)?.groupValues?.get(1)
    return (cut ?: m).take(12)
}

private fun festivalDays(year: Int, until: LocalDate, txs: List<Transaction>): List<FestivalDay> {
    val byDay = txs.filter { it.amount < 0 }.groupBy { dateOf(it.time) }
    return festivals(year).filter { it.second <= until }.mapNotNull { (name, d) ->
        val l = byDay[d].orEmpty()
        if (l.isEmpty()) return@mapNotNull null
        val meals = l.filter { categoryOf(it) == "餐饮" }
        val line = when {
            meals.isNotEmpty() -> {
                val where = meals.groupingBy { canteenOf(it.displayMerchant) }.eachCount().maxBy { it.value }.key
                "在${where}吃了 ${meals.size} 顿" + (meals.maxOf { it.time }.drop(11).take(5).takeIf { it >= "21:00" }?.let { "，最晚一顿在 $it" } ?: "")
            }
            else -> "在${canteenOf(l.first().displayMerchant)}刷了卡"
        }
        FestivalDay(name, d, line)
    }
}

private fun firsts(
    txs: List<Transaction>,
    courses: YearCourses?,
    usageRows: List<Triple<LocalDate, String, Long>>,
    agentRows: List<Triple<LocalDate, String, Long>>,
): List<Pair<String, String>> = buildList {
    txs.firstOrNull { it.amount < 0 }?.let { tx ->
        add("今年第一笔" to "${dateOf(tx.time)!!.md()} ${tx.time.drop(11).take(5)}，在${tx.displayMerchant}")
    }
    courses?.firstClass?.let { (d, name) -> add("今年第一节课" to "${d.md()}，「$name」") }
    usageRows.filter { it.second == "launch" }.minByOrNull { it.first }?.let { add("今年第一次打开盒子" to it.first.md()) }
    agentRows.filter { it.second == "msg" }.minByOrNull { it.first }?.let { add("今年第一次找小岱" to it.first.md()) }
}

private fun monthLines(year: Int, until: LocalDate, courses: YearCourses?, card: YearCard?): List<MonthLine> =
    (1..12).filter { LocalDate(year, it, 1) <= until }.map { m ->
        val parts = buildList {
            courses?.perMonth?.getOrNull(m - 1)?.takeIf { it > 0 }?.let { add("上了 $it 节课") }
            card?.monthMeals?.get(m)?.takeIf { it > 0 }?.let { add("吃了 $it 顿饭") }
            card?.monthTop?.get(m)?.takeIf { it.second >= 5 }?.let { add("最常去${it.first}") }
        }
        MonthLine(m, parts.take(3).joinToString("，").ifBlank { "这个月比较安静" })
    }

/** 最特别的几天：上课、刷卡、打开盒子加起来最满的三天。 */
private fun specialDays(courses: YearCourses?, card: YearCard?, usageRows: List<Triple<LocalDate, String, Long>>): List<Pair<LocalDate, String>> {
    val launches = usageRows.filter { it.second == "launch" }.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third }.toInt() }
    val days = courses?.perDay.orEmpty().keys + card?.perDay.orEmpty().keys + launches.keys
    return days.map { d ->
        val s = courses?.perDay?.get(d) ?: 0
        val t = card?.perDay?.get(d) ?: 0
        val u = launches[d] ?: 0
        Triple(d, s * 2 + t * 3 + u, listOfNotNull(
            s.takeIf { it > 0 }?.let { "上了 $it 节课" },
            t.takeIf { it > 0 }?.let { "刷了 $it 次卡" },
            u.takeIf { it > 0 }?.let { "打开盒子 $it 次" },
        ).joinToString("，"))
    }.sortedByDescending { it.second }.take(3).filter { it.second > 0 }.map { it.first to it.third }
}
