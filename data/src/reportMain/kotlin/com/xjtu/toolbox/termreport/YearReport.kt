package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings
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
        return ReportReminder(DataStrings.current.yearReportYearReviewReady(year), DataStrings.current.yearReportLookBackEarlyClassesDining) {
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
    /** 冬（1—2 月）、春、夏、秋、冬（12 月）：已经开始的季节，每季一页。 */
    val seasons: List<Season> = emptyList(),
    /** 这一年最特别的几天：日期 → 那天发生了什么。 */
    val specialDays: List<Pair<LocalDate, String>> = emptyList(),
    val project: ProjectStory? = null,
    val installedOn: LocalDate? = null,
    /** 你是哪一届（推不出来为 null，「你和这些同学」那页就不出）。 */
    val cohort: Cohort? = null,
    /** 交大和学生的大事件，接上你那天在做什么（本机有那天记录的才收）。 */
    val eventDays: List<EventDay> = emptyList(),
    /** 明年或今年毕业的同学：入学以来的成绩（「你在交大的这几年」）。 */
    val journey: Journey? = null,
    /** 这一年最晚的一夜。 */
    val lateNight: LateNight? = null,
    /** 留在学校的节日。 */
    val stays: List<StayDay> = emptyList(),
    /** 寒假、暑假、国庆的离校与返校。 */
    val trips: List<Trip> = emptyList(),
    /** 星座（学籍生日推出，只有 Android 有）与口味画像（省份从学号推），给星盘页用。 */
    val zodiac: String? = null,
    val taste: com.xjtu.toolbox.card.TasteProfile? = null,
    /** 打破日常的那几次（全年只去过一次的食堂、最贵的一顿、最早的一笔等）。 */
    val rareMoments: List<RareMoment> = emptyList(),
) {
    val days get() = (until.toEpochDays() - from.toEpochDays() + 1).toInt()

    /** 这一年的关键词（统一 2 字，适配海报竖排装帧）：哪一项最突出就是哪个词。 */
    fun keyword(): String {
        val canteenVariety = card?.monthTop?.values?.map { it.first }?.distinct()?.size ?: 0
        val dims = listOfNotNull(
            card?.meals?.let { "三餐" to it / 600.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            canteenVariety.takeIf { it >= 5 }?.let { "寻味" to it / 8.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            courses?.sections?.let { "满课" to it / 800.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            courses?.early?.let { "早起" to it / 45.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            grades?.takeIf { it.count >= 6 && it.failed == 0 && it.gpa >= 3.7 }?.let { "丰收" to (it.gpa - 3.2) / 1.1 }, // l10n-ignore — 手账正文和归档数据沿用中文
            library?.days?.let { "自习" to it / 60.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            usage?.lateLaunches?.let { "守夜" to it / 80.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            usage?.days?.let { "长伴" to it / 240.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            agent?.messages?.let { "好奇" to it / 500.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            todos?.created?.let { "计划" to it / 100.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
            games?.minutes?.let { "手谈" to it / 360.0 }, // l10n-ignore — 手账正文和归档数据沿用中文
        )
        // 最高那项要够分量（0.5）、也要领先第二项 0.1，才当这一年的关键词
        val ranked = dims.sortedByDescending { it.second }
        val top = ranked.firstOrNull() ?: return "如常" // l10n-ignore — 手账正文和归档数据沿用中文
        val lead = top.second - (ranked.getOrNull(1)?.second ?: 0.0)
        return if (top.second >= 0.5 && lead >= 0.1) top.first else "如常" // l10n-ignore — 手账正文和归档数据沿用中文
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
    /** 每天上的课（按节次先后）：写「那天你上了「高数」」用。 */
    val dayCourses: Map<LocalDate, List<String>> = emptyMap(),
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
    /** 所有连着一周以上没刷卡的日子：从哪天起、几天（寒假、暑假各算在自己那一季）。 */
    val awayStretches: List<Pair<LocalDate, Int>> = emptyList(),
    val firstTx: Transaction?,
    /** 本机的流水没覆盖到年初（没补齐整年），数字偏小。 */
    val isPartial: Boolean,
    /** 每天刷了几笔（算「最特别的几天」用）。 */
    val perDay: Map<LocalDate, Int> = emptyMap(),
    /** 每个月最常去的商户和次数。 */
    val monthTop: Map<Int, Pair<String, Int>> = emptyMap(),
    val monthMeals: Map<Int, Int> = emptyMap(),
    /** 吃得最多的那个窗口（比食堂名具体时才有）。 */
    val topWindow: Pair<String, Int>? = null,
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

/**
 * 入学以来的成绩：教务给的是全部学期，本机整份存着，是少数真能回溯三四年的数据
 * （课表、图书馆、盒子使用都是装上盒子以后才有的，不拿来说「这几年」）。
 */
data class Journey(
    /** 每个正常学期（不含小学期）：「大一上」这样的叫法 → GPA，按先后。 */
    val terms: List<Pair<String, Double>>,
    val courses: Int,
    /** 通过的课的学分合计。 */
    val credits: Double,
    val top95: Int,
    val best: ScoreItem?,
    /** 挂过、后来补上的课（没补上的不算，也不提）。 */
    val madeUp: Int,
)

private val TERM_GRADES = listOf("一", "二", "三", "四", "五", "六", "七", "八") // l10n-ignore — 手账正文和归档数据沿用中文

/** 从全部学期的成绩算「这几年」；正常学期不到 3 个就不出这页。 */
internal fun journeyOf(terms: List<com.xjtu.toolbox.jwapp.TermScore>, enrollYear: Int): Journey? {
    val re = Regex("""^(\d{4})-\d{4}-([12])$""")
    val regular = terms.mapNotNull { t ->
        val m = re.find(t.termCode) ?: return@mapNotNull null
        if (t.scoreList.isEmpty()) return@mapNotNull null
        val n = m.groupValues[1].toInt() - enrollYear + 1
        val grade = TERM_GRADES.getOrNull(n - 1) ?: return@mapNotNull null
        // 只有通过/不通过、缓考这类不计绩点的课的学期，算出来是 0.00：不画进曲线
        val info = ScoreCalculator.calculateGpaForCourses(t.scoreList)
        if (info.totalCredits <= 0.0) return@mapNotNull null
        Triple(t.termCode, "大$grade${if (m.groupValues[2] == "1") "上" else "下"}", info.gpa) // l10n-ignore — 手账正文和归档数据沿用中文
    }.sortedBy { it.first }
    if (regular.size < 3) return null
    val all = terms.flatMap { it.scoreList }
    val level = all.associateWith { equivalentScore(it) }
    // 同一门课（重修、补考）按课程号算一次；没有课程号的退回课名
    fun key(i: com.xjtu.toolbox.jwapp.ScoreItem) = i.courseCode?.takeIf { it.isNotBlank() } ?: i.courseName.trim()
    val byName = all.groupBy(::key)
    return Journey(
        terms = regular.map { it.second to it.third },
        courses = all.map(::key).distinct().size,
        credits = all.filter { ScoreCalculator.isPassed(it) }.distinctBy(::key).sumOf { it.coursePoint },
        top95 = level.values.filterNotNull().count { it >= 95 },
        best = all.filter { level[it] != null }.maxWithOrNull(compareBy({ level[it] }, { it.scoreValue ?: 0.0 })),
        // 「挂过」要有分数而且没过；缓考这类没分数的不算
        madeUp = byName.count { (_, l) -> l.any { !ScoreCalculator.isPassed(it) && it.scoreValue != null } && l.any { ScoreCalculator.isPassed(it) } },
    )
}

/** 一件大事 + 你那天在做什么。 */
data class EventDay(val date: LocalDate, val title: String, val line: String, val you: String, val xjtu: Boolean)

/** 年度总结的五个季节：一年从冬天开始，也在冬天结束。 */
enum class SeasonKey(val glyph: String, val toc: String, val months: IntRange) {
    WINTER_START("冬", "冬 · 1—2 月", 1..2), // l10n-ignore — 手账正文和归档数据沿用中文
    SPRING("春", "春 · 3—5 月", 3..5), // l10n-ignore — 手账正文和归档数据沿用中文
    SUMMER("夏", "夏 · 6—8 月", 6..8), // l10n-ignore — 手账正文和归档数据沿用中文
    AUTUMN("秋", "秋 · 9—11 月", 9..11), // l10n-ignore — 手账正文和归档数据沿用中文
    WINTER_END("冬", "冬 · 12 月", 12..12), // l10n-ignore — 手账正文和归档数据沿用中文
}

/** 这一季校园里的那件事（樱花节、梧桐节、第一场雪），[you] 是那几天你在做什么，接在 [span] 后面。 */
data class SeasonMoment(val start: LocalDate, val end: LocalDate, val title: String, val line: String, val span: String, val you: String?)

/**
 * 季节页时间线上的一天：[line] 是这件事本身，[you] 是那天你在做什么（都可能空着）。
 * [priority] 越大越要留：名额不够、或者手机一屏放不下时，先去掉小的（节日垫底）。
 */
data class SeasonItem(val date: LocalDate, val title: String, val line: String = "", val you: String? = null, val priority: Int = 0)

data class Season(
    val key: SeasonKey,
    val moment: SeasonMoment?,
    val items: List<SeasonItem>,
    val sections: Int,
    val meals: Int,
    /** 这一季最常去的地方和次数（少于 3 次不算）。 */
    val topPlace: Pair<String, Int>?,
    /** 这一季里最长的一次离校：从哪天起、几天。 */
    val away: Pair<LocalDate, Int>?,
)

/** 节日（含农历节日的公历日期，按年写死；没写到的年份只有公历节日）。不收情人节、七夕、清明。 */
internal fun festivals(year: Int): List<Pair<String, LocalDate>> {
    val fixed = listOf(
        "元旦" to LocalDate(year, 1, 1), // l10n-ignore — 手账正文和归档数据沿用中文
        "劳动节" to LocalDate(year, 5, 1), // l10n-ignore — 手账正文和归档数据沿用中文
        "国庆" to LocalDate(year, 10, 1), // l10n-ignore — 手账正文和归档数据沿用中文
        "平安夜" to LocalDate(year, 12, 24), // l10n-ignore — 手账正文和归档数据沿用中文
    )
    val lunar = when (year) {
        2026 -> listOf("春节" to LocalDate(2026, 2, 17), "元宵" to LocalDate(2026, 3, 3), // l10n-ignore — 手账正文和归档数据沿用中文
            "端午" to LocalDate(2026, 6, 19), "中秋" to LocalDate(2026, 9, 25)) // l10n-ignore — 手账正文和归档数据沿用中文
        2027 -> listOf("春节" to LocalDate(2027, 2, 6), "元宵" to LocalDate(2027, 2, 20), // l10n-ignore — 手账正文和归档数据沿用中文
            "端午" to LocalDate(2027, 6, 9), "中秋" to LocalDate(2027, 9, 15)) // l10n-ignore — 手账正文和归档数据沿用中文
        2028 -> listOf("春节" to LocalDate(2028, 1, 26), "元宵" to LocalDate(2028, 2, 9), // l10n-ignore — 手账正文和归档数据沿用中文
            "端午" to LocalDate(2028, 5, 28), "中秋" to LocalDate(2028, 10, 3)) // l10n-ignore — 手账正文和归档数据沿用中文
        else -> emptyList()
    }
    return (fixed + lunar).sortedBy { it.second }
}

// ── 整年校园卡流水：生成前补一次（见 YearDataFill），存一份 ──

/** [until]：流水**完整覆盖**到哪天（抓取当天还没过完，不算）。 */
@Serializable
internal data class YearCardCache(val until: String, val txs: List<Transaction>)

internal fun yearCardKey(year: Int) = "year_report_card_$year"

internal fun yearCardCache(env: ReportAnalysisEnv, account: String?, year: Int): YearCardCache? =
    runCatching { env.cache(account).readStaleAs<YearCardCache>(yearCardKey(year)) }.getOrNull()

/** 这一年本机能拼出来的全部流水：整年补齐的那份、各学期补齐的、校园卡页快照，按时间+金额+商户去重。 */
private suspend fun yearTransactions(env: ReportAnalysisEnv, account: String?, year: Int, terms: List<KnownTerm>): List<Transaction> {
    val all = buildList {
        yearCardCache(env, account, year)?.let { addAll(it.txs) }
        terms.forEach { t -> termCardTransactions(env, account, t.code)?.let { addAll(it) } }
        runCatching { env.cardSnapshot(account) }.getOrNull()?.let { addAll(it.transactions) }
    }
    return all.distinctBy { it.uniqueKey() }
        .filter { dateOf(it.time)?.year == year }
        .sortedBy { it.time }
}

suspend fun loadYearReport(env: ReportAnalysisEnv, year: Int, refreshProjectStory: Boolean = true, today: LocalDate = todayOnCampus()): YearReport =
    withContext(env.reportDispatcher) {
        val account = env.reportAccountId
        val from = LocalDate(year, 1, 1)
        val until = YearReportSchedule.until(year, today)
        // 校历只给当前学年：今年 1—7 月那几个学期从内置的往年学期里找（见 knownTermsWithHistory）
        val terms = runCatching { env.reportTerms(history = true) }.getOrDefault(emptyList())
            .filter { it.startDate <= until && it.endDate >= from }
        val txs = runCatching { yearTransactions(env, account, year, terms) }.getOrDefault(emptyList())
        val courses = runCatching { yearCourses(env, account, terms, from, until) }.getOrNull()
        val card = runCatching { yearCard(txs, terms, from, until, fullYear = yearCardCache(env, account, year) != null) }.getOrNull()
        val usageRows = runCatching { AppUsage.between(from, until) }.getOrDefault(emptyList())
        val agentRows = runCatching { AgentUsage.between(from, until) }.getOrDefault(emptyList())
        val libDays = libraryDays(account, from, until)
        val traces = DayTraces.of(courses, txs, usageRows, agentRows, libDays)
        val special = specialDays(courses, card, usageRows)
        val worldCup = worldCupNight(year, usageRows)?.takeIf { it.date <= until }
        val cohort = runCatching { cohort(env, account, year) }.getOrNull()
        val tripList = runCatching { trips(card?.awayStretches.orEmpty(), txs) }.getOrDefault(emptyList())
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
            festivals = festivalDays(year, until, traces),
            seasons = runCatching {
                val extra = listOfNotNull(worldCup?.let { SeasonItem(it.date, it.title, it.line, it.you) })
                // 生成过总结的学期，称号挂在那学期结束的那天（秋季学期 1 月、春季学期 7 月），进对应季节的时间线
                val titled = termTitles(env, account, year)
                val termEnds = terms.mapNotNull { t ->
                    titled[t.code]?.let { title -> Triple(t.endDate, if (t.code.endsWith("-1")) "秋季学期" else "春季学期", title) } // l10n-ignore — 手账正文和归档数据沿用中文
                }.filter { it.first.year == year && it.first <= until }
                val showKaoyan = cohort != null && cohort.fromProfile && !cohort.postgraduate && cohort.graduatesNextYear(year)
                val showGaokao = cohort != null && cohort.fromProfile && !cohort.postgraduate && cohort.enrollYear == year
                val isNewIntake = cohort != null && cohort.enrollYear == year
                seasons(year, until, courses, card, txs, traces, special, termEnds, extra, includeKaoyan = showKaoyan, includeGaokao = showGaokao, isNewIntake = isNewIntake)
            }.getOrDefault(emptyList()),
            specialDays = special,
            project = runCatching { env.projectStory(refreshProjectStory) }.getOrNull(),
            installedOn = env.installDate(),
            cohort = cohort,
            journey = cohort?.takeIf { it.fromProfile && !it.postgraduate && (it.graduatesNextYear(year) || it.graduatedThisYear(year)) }
                ?.let { c -> runCatching { StoreJwappScoreCache(env.cache(account)).read(Long.MAX_VALUE)?.let { journeyOf(it, c.enrollYear) } }.getOrNull() },
            eventDays = mutableSetOf<String>().let { used ->
                val showKaoyan = cohort != null && cohort.fromProfile && !cohort.postgraduate && cohort.graduatesNextYear(year)
                val showGaokao = cohort != null && cohort.fromProfile && !cohort.postgraduate && cohort.enrollYear == year
                val isNewIntake = cohort != null && cohort.enrollYear == year
                (YearEvents.events(year).filter {
                    it.date <= until && (showKaoyan || it.title != "考研") && (showGaokao || it.title != "高考") // l10n-ignore — 手账正文和归档数据沿用中文
                }.mapNotNull { e ->
                    val line = when {
                        e.title != "开学典礼" -> e.line // l10n-ignore — 手账正文和归档数据沿用中文
                        showGaokao -> YearEvents.undergradIntake[year]?.people?.let { "这一天，你也是这 ${it.removeSuffix("名").trim()} 个人里的一个" } ?: "这一天，你也是今年新同学里的一个" // l10n-ignore — 手账正文和归档数据沿用中文
                        isNewIntake -> YearEvents.undergradIntake[year]?.people?.let { "交大迎来了 $it 本科新同学" } ?: e.line // l10n-ignore — 手账正文和归档数据沿用中文
                        else -> e.line
                    }
                    traces.line(e.date, used)?.let { EventDay(e.date, e.title, line, it, e.kind == YearEvents.Kind.XJTU) }
                } + listOfNotNull(worldCup)).sortedBy { it.date }
            },
            lateNight = runCatching { lateNight(usageHours(usageRows), txs, terms) }.getOrNull(),
            stays = runCatching { stayDays(year, until, txs) }.getOrDefault(emptyList()),
            trips = tripList,
            // 生日那天有记录就排在「打破日常的几天」最前面
            zodiac = runCatching { zodiacOfBirth(env.birthday(account)) }.getOrNull(),
            taste = runCatching { com.xjtu.toolbox.card.HometownTaste.profile(provinceOfAccount(account), txs) }.getOrNull(),
            rareMoments = listOfNotNull(runCatching { yearBirthday(env, account, terms, from, until, txs, libDays) }.getOrNull()) +
                runCatching { rareMoments(txs, libDays) }.getOrDefault(emptyList()),
        )
    }

/** 世界杯决赛那晚：开球前后（凌晨 2—5 点之间）打开过盒子才写，没打开就不猜。 */
private fun worldCupNight(year: Int, usageRows: List<Triple<LocalDate, String, Long>>): EventDay? {
    val (day, kickoff) = YearEvents.worldCupFinal[year] ?: return null
    // 开球前后：凌晨 2:00—4:59
    val hour = usageRows.filter { it.first == day && it.second.startsWith("hour:") }
        .mapNotNull { it.second.removePrefix("hour:").toIntOrNull() }.filter { it in 2..4 }.minOrNull() ?: return null
    return EventDay(day, "世界杯决赛", "那晚半个地球都在等凌晨 $kickoff 点开球", "凌晨 $hour 点，你也还没睡", false) // l10n-ignore — 手账正文和归档数据沿用中文
}

/**
 * 你是哪一届：优先用学籍里的年级和学制（[ReportAnalysisEnv.studentYears]）。
 * 没有就按成绩里最早的学期推，而且只在明显还在读（入学不满四年）时才用：
 * 只看课表缓存会把这学期才开始用盒子的高年级同学认成新生，入学满四年的又分不清毕业没毕业。
 */
private suspend fun cohort(env: ReportAnalysisEnv, account: String?, year: Int): Cohort? {
    val pg = env.reportAccountType == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE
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

/** 一门课某一周某一天的日期：开学那周的周一 + (周次-1)×7 + (星期几-1)。 */
private fun occurrence(term: KnownTerm, week: Int, dayOfWeek: Int): LocalDate =
    term.startDate.minus(term.startDate.dayOfWeek.ordinal, DateTimeUnit.DAY)
        .plus((week - 1) * 7 + (dayOfWeek - 1), DateTimeUnit.DAY)

private fun yearCourses(env: ReportAnalysisEnv, account: String?, terms: List<KnownTerm>, from: LocalDate, until: LocalDate): YearCourses? {
    val perMonth = IntArray(12)
    val perDay = HashMap<LocalDate, Int>()
    val dayCourses = HashMap<LocalDate, MutableList<Pair<Int, String>>>()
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
                perDay.addReportCount(d, sections)
                if (c.courseName.isNotBlank()) dayCourses.getOrPut(d) { mutableListOf() } += c.startSection to c.courseName.trim()
                if (first == null || d < first!!.first) first = d to c.courseName.trim()
            }
            if (c.startSection == 1) early += dates.size
            c.teacher.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }.forEach { teachers.addReportCount(it, n) }
            if (c.location.isNotBlank()) buildings.addReportCount(buildingOf(c.location), n)
            if (c.courseName.isNotBlank()) byCourse.addReportCount(c.courseName.trim(), n)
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
        dayCourses = dayCourses.mapValues { (_, l) -> l.sortedBy { it.first }.map { it.second }.distinct() },
        missingTerms = missing,
    )
}

/** 今年出分的课 = 「(year-1)-year」这一学年的全部成绩（秋季那学期的分是 1 月出的）。 */
private suspend fun yearGrades(env: ReportAnalysisEnv, account: String?, year: Int): YearGrades? {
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
    val meals = spent.filter { categoryOf(it) == "餐饮" } // l10n-ignore — 手账正文和归档数据沿用中文
    fun inTerm(d: LocalDate) = terms.any { d >= it.startDate && d <= it.endDate }
    // 学期 vs 假期：按日历天数平均（没刷卡的那天也算进去），某一边不到两周就不比
    val firstDay = byDay.keys.min()
    val days = generateSequence(maxOf(from, firstDay)) { it.plus(1, DateTimeUnit.DAY) }.takeWhile { it <= until }.toList()
    val (termDays, vacationDays) = days.partition(::inTerm)
    fun daily(ds: List<LocalDate>) = ds.takeIf { it.size >= 14 }?.let { l -> l.sumOf { d -> byDay[d]?.sumOf { -it.amount } ?: 0.0 } / l.size }
    val stretches = byDay.keys.sorted().zipWithNext()
        .map { (a, b) -> a.plus(1, DateTimeUnit.DAY) to (b.toEpochDays() - a.toEpochDays() - 1).toInt() }
        .filter { it.second >= 7 }
    val away = stretches.maxByOrNull { it.second }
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
        awayStretches = stretches,
        firstTx = spent.minByOrNull { it.time },
        // 没补过整年、拼出来的流水又从年中才开始：数字偏小。补过整年的，年中才有流水就是真的（比如秋季才入学）
        isPartial = !fullYear && firstDay > from.plus(30, DateTimeUnit.DAY),
        perDay = byDay.mapValues { it.value.size },
        monthTop = byMonth.mapValues { (_, l) -> l.groupingBy { canteenOf(it.displayMerchant) }.eachCount().filterKeys { it.isNotBlank() }.top() }
            .filterValues { it != null }.mapValues { it.value!! },
        monthMeals = byMonth.mapValues { (_, l) -> l.count { categoryOf(it) == "餐饮" } }, // l10n-ignore — 手账正文和归档数据沿用中文
        topWindow = topWindow(meals),
    )
}

/** 商户名到「去处」：「康桥苑一楼 03 窗口」→「康桥苑」；拆不出来原样用。 */
internal fun canteenOf(merchant: String): String {
    val m = merchant.trim()
    val cut = Regex("""^(.+?(?:苑|餐厅|食堂|超市|广场|中心|楼))""").find(m)?.groupValues?.get(1) // l10n-ignore — 手账正文和归档数据沿用中文
    return (cut ?: m).take(12)
}

private fun festivalDays(year: Int, until: LocalDate, traces: DayTraces): List<FestivalDay> {
    val used = mutableSetOf<String>()
    return festivals(year).filter { it.second <= until }.mapNotNull { (name, d) ->
        traces.line(d, used)?.let { FestivalDay(name, d, it) }
    }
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
            s.takeIf { it > 0 }?.let { "上了 $it 节课" }, // l10n-ignore — 手账正文和归档数据沿用中文
            t.takeIf { it > 0 }?.let { "刷了 $it 次卡" }, // l10n-ignore — 手账正文和归档数据沿用中文
            u.takeIf { it > 0 }?.let { "打开盒子 $it 次" }, // l10n-ignore — 手账正文和归档数据沿用中文
        ).joinToString("，"))
    }.sortedByDescending { it.second }.take(3).filter { it.second > 0 }.map { it.first to it.third }
}

/** 今年生日那天的记录，做成「打破日常的几天」里的一条。 */
private fun yearBirthday(
    env: ReportAnalysisEnv, account: String?, terms: List<KnownTerm>,
    from: LocalDate, until: LocalDate, txs: List<com.xjtu.toolbox.card.Transaction>, libDays: Map<LocalDate, String>,
): RareMoment? {
    val birth = env.birthday(account) ?: return null
    val day = birthdayIn(birth, from, until) ?: return null
    val classes = terms.firstOrNull { day in it.startDate..it.endDate }?.let { classesOn(env, account, it, day) }.orEmpty()
    return birthdayDay(day, classes, txs, libDays[day], age = day.year - birth.year)?.let { RareMoment(it.date, "生日", it.line) } // l10n-ignore — 手账正文和归档数据沿用中文
}
