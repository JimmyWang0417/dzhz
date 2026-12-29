package com.xjtu.toolbox.termreport


import kotlinx.coroutines.IO
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentUsage
import com.xjtu.toolbox.agent.agentToolLabel
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.attendance.TermCodeMapper
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.card.MealReport
import com.xjtu.toolbox.card.Transaction

import com.xjtu.toolbox.card.categorizeSpending
import com.xjtu.toolbox.card.categoryOf
import com.xjtu.toolbox.card.uniqueKey


import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.home.AppServices

import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.jwapp.ScoreItem
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.Serializable
import kotlin.time.Instant

/**
 * 学期总结（#282）：只读本机已有的缓存与计数，不新登录、不上传。
 * 某一块读不到（没打开过那个页面、缓存过期）就是 null，那一页不出现，页面上给出去加载的入口。
 */
data class TermReport(
    val term: KnownTerm,
    val courses: CourseStats?,
    val attendance: AttendanceStats?,
    val grades: GradeStats?,
    val todos: TodoStats?,
    val card: CardStats?,
    val fitness: String?,
    val games: GameStats?,
    val agent: AgentStats?,
    val usage: UsageStats?,
    /** 学期里每天的动静（打卡 + 刷卡 + 打开盒子 + 找小岱），从开学那天排起；画学期日历用。 */
    val daily: List<Int> = emptyList(),
    /** 「关于岱宗盒子」那一页的数据，生成时取最新的一份写进 HTML。 */
    val project: ProjectStory? = null,
    /** 本机第一次装上岱宗盒子的日期。 */
    val installedOn: LocalDate? = null,
    /**
     * 这是岱宗盒子陪你的第几个学期：从装上盒子那天起数到这学期（只数正常学期）。
     * 这学期才装的是 1——分不清是新用户还是换了手机，封面就不说第几个。
     */
    val companionTerms: Int? = null,
    val library: LibraryStats? = null,
    val study: StudyStats? = null,
    val major: MajorChange? = null,
    /** 生日那天留下的记录（只在那天有课、刷过卡或约过座时才有）。 */
    val birthday: BirthdayDay? = null,
    /** 星座（学籍生日推出，只有 Android 有）与口味画像（省份从学号推），给星盘页用。 */
    val zodiac: String? = null,
    val taste: com.xjtu.toolbox.card.TasteProfile? = null,
    /** 跨模块交叉洞察（如早八与早餐、迟到与前夜熬夜、考试周与图书馆/夜宵）。 */
    val insights: List<CrossInsight> = emptyList(),
    /** 上一个正常学期（跳过小学期）的几项数，用来按周对比；没数据就是 null，页面上不提对比。 */
    val previous: PreviousTerm? = null,
    /** 毕业那学期才有：抛帽和「在交大的最后一次」。 */
    val farewell: Farewell? = null,
) {
    val termName get() = term.name
    val start get() = term.startDate
    val end get() = term.endDate
    val days get() = (end.toEpochDays() - start.toEpochDays() + 1).toInt()

    /** 本机没缓存到的几块，以及去哪一页加载一次就能补上。 */
    val missing: List<Pair<String, AppRoute>>
        get() = reportBlocks(term).filter { (_, route) ->
            when (route) {
                AppRoute.Schedule -> courses == null
                AppRoute.Attendance -> attendance == null
                AppRoute.JwappScore -> grades == null
                AppRoute.CampusCard -> card == null
                AppRoute.Fitness -> fitness == null
                else -> false
            }
        }
}

private fun reportBlocks(term: KnownTerm): List<Pair<String, AppRoute>> = listOfNotNull(
    "课表" to AppRoute.Schedule,
    "考勤" to AppRoute.Attendance,
    "成绩" to AppRoute.JwappScore,
    "校园卡" to AppRoute.CampusCard,
    ("体测" to AppRoute.Fitness).takeUnless { term.code.endsWith("-3") },
)

/** 回顾存档时从本机数据判断缺项，保留存档原本的页面和内容。 */
suspend fun cachedReportMissing(env: TermReportEnv, term: KnownTerm): List<Pair<String, AppRoute>> = withContext(Dispatchers.IO) {
    val account = AccountContext.activeAccountId
    val unavailable = unavailableBlocks(account, term.code)
    reportBlocks(term).filter { (label, route) ->
        MISSING_LABEL_KEYS[label] !in unavailable && !hasCachedReportBlock(env, term, route, account)
    }
}

suspend fun cachedReportHasBlock(env: TermReportEnv, term: KnownTerm, route: AppRoute, account: String?): Boolean =
    withContext(Dispatchers.IO) { hasCachedReportBlock(env, term, route, account) }

private suspend fun hasCachedReportBlock(env: TermReportEnv, term: KnownTerm, route: AppRoute, account: String?): Boolean {
    val code = term.code
    return try {
        when (route) {
            AppRoute.Schedule -> courseStats(env, account, code, term.weeks) != null
            AppRoute.Attendance -> attendanceStats(account, code) != null
            AppRoute.JwappScore -> gradeStats(env, account, code) != null
            AppRoute.CampusCard -> cardStats(env, account, code, term.startDate, term.endDate) != null
            AppRoute.Fitness -> termFitness(env, account, code) != null
            else -> false
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}

/** 跨模块交叉洞察：图标名、短标题、一句话具体数字发现。 */
data class CrossInsight(val icon: String, val title: String, val detail: String)

data class CourseStats(
    val courses: Int,
    val totalSections: Int,
    val weeklyAvg: Int,
    /** 周一到周日整学期各上了多少节。 */
    val perWeekday: List<Int>,
    /** 第 1 节开始的课上了几次。 */
    val earlyClasses: Int,
    /** 最晚上到第几节。 */
    val latestSection: Int,
    /** 单日最多上了几节，以及是星期几（0 = 周一）。 */
    val busiestDay: Pair<Int, Int>,
    val topTeacher: Pair<String, Int>?,
    /** 上课最多的楼（教室号前面那段）和节数。 */
    val topBuilding: Pair<String, Int>?,
    val customEvents: Int,
    /** 节数最多的几门课。 */
    val topCourses: List<Pair<String, Int>> = emptyList(),
    /** 上午（1–4 节）/ 下午（5–8）/ 晚上（9 节起）各上了多少节。 */
    val periods: List<Int> = emptyList(),
)

data class AttendanceStats(
    val total: Int,
    val normal: Int,
    val late: Int,
    val absent: Int,
    val leave: Int,
    /** 到场率：正常 + 迟到，占除请假外的全部。 */
    val rate: Float,
    val courses: Int,
    /** 一次迟到缺勤都没有的课。 */
    val perfectCourses: Int,
    val mostLate: Pair<String, Int>?,
    val topPlace: Pair<String, Int>?,
    /** 最长连续正常打卡次数。 */
    val longestStreak: Int,
    /** 全勤的课名（最多 3 个）。 */
    val perfectNames: List<String> = emptyList(),
    /** 迟到缺勤最多的星期几（0 = 周一）和次数。 */
    val slipWeekday: Pair<Int, Int>? = null,
)

data class GradeStats(
    val count: Int,
    val credits: Double,
    val gpa: Double,
    val average: Double,
    val best: ScoreItem?,
    val failed: Int,
    /** 95 分及以上（含 A+ / 优+）的门数。 */
    val top95: Int,
    /** 90+ / 80–89 / 70–79 / 60–69 / 60 以下 的门数；等级制按等效分归档，通过/不通过不算。 */
    val bands: List<Pair<String, Int>>,
    val previousGpa: Double?,
    /** 分数最高的几门：课名、显示用的分（「A+ · 98」）、等效分。 */
    val top: List<Triple<String, String, Double>> = emptyList(),
    /** 到这学期为止每学期的 GPA（「25秋」→ 3.61），按时间排。 */
    val history: List<Pair<String, Double>> = emptyList(),
    /** 学分最重的一门。 */
    val heaviest: ScoreItem? = null,
)

data class TodoStats(
    val created: Int,
    val done: Int,
    val overdue: Int,
    /** 每月新建几件（"2025-09" → 件数）。 */
    val monthly: List<Pair<String, Int>> = emptyList(),
    /** 小岱代建的件数。 */
    val byAgent: Int = 0,
) {
    val rate get() = if (created == 0) 0f else done.toFloat() / created
}

data class CardStats(
    /** 本机流水最早覆盖到哪天（可能晚于开学）。 */
    val from: LocalDate,
    val spend: Double,
    val activeDays: Int,
    val monthly: List<Pair<String, Double>>,
    val categories: List<Pair<String, Double>>,
    val meal: MealReport?,
    val priciest: Transaction?,
    val priciestDay: Pair<LocalDate, Double>?,
    /** 花钱最多的星期几（0 = 周一）。 */
    val topWeekday: Pair<Int, Double>?,
    val recharges: Int,
    /** 吃饭跨度最长的一天：日期、第一顿、最后一顿（HH:mm）。 */
    val longestMealDay: Triple<LocalDate, String, String>?,
    /** 周一到周日各花了多少。 */
    val perWeekday: List<Double> = emptyList(),
    /** 最长连着几天没刷卡：从哪天起、几天。 */
    val quietStreak: Pair<LocalDate, Int>? = null,
    /** 是否仅为不完整的快照流水（未拉满整学期且起始日明显晚于开学）。 */
    val isPartial: Boolean = false,
)

data class GameStats(
    val minutes: Long,
    val days: Int,
    val favorite: String?,
    val longestDay: Pair<LocalDate, Long>?,
    /** 各游戏的历史战绩，如「合成西交大：最高 8192」。 */
    val records: List<String>,
    /** 各游戏玩了几分钟，多的在前。 */
    val perGame: List<Pair<String, Long>> = emptyList(),
)

data class AgentStats(
    val messages: Long,
    val chats: Long,
    val tools: Long,
    val topTools: List<Pair<String, Long>>,
    val days: Int,
    val peakHour: Int?,
    /** 23 点到凌晨 4 点发的消息数。 */
    val lateNight: Long,
    /** 0–23 点各发了几句。 */
    val hourly: List<Long> = emptyList(),
)

data class UsageStats(
    val launches: Long,
    val days: Int,
    val topFeatures: List<Pair<String, Long>>,
    /** 凌晨 0–4 点打开的次数。 */
    val lateLaunches: Long,
    val payCodeOpens: Long,
    /** 0–23 点各打开几次。 */
    val hourly: List<Long> = emptyList(),
    /** 用过几个功能。 */
    val features: Int = 0,
    /** 打开最多的一天和次数。 */
    val busiestDay: Pair<LocalDate, Long>? = null,
    /** 最晚的一夜：哪天、凌晨几点（0–3）还打开过盒子；一样晚的取最近的那天。 */
    val latestNight: Pair<LocalDate, Int>? = null,
    /** 过了零点还打开过盒子的晚上有几个。 */
    val lateNightCount: Int = 0,
)

/** 转专业：学籍档案里的专业在上学期结束后到本学期结束前变了。[seen] 是本机第一次看到新专业的日子。 */
data class MajorChange(val from: String, val to: String, val fromDept: String, val toDept: String, val seen: LocalDate)

/** 图书馆座位预约，只算本机攒下的、预约日落在本学期的卡。 */
data class LibraryStats(
    val bookings: Int,
    val days: Int,
    /** 去得最多的区域（含馆名）和次数。 */
    val topArea: Pair<String, Int>?,
    /** 坐得最多的座位（区域 + 座位号）和次数。 */
    val topSeat: Pair<String, Int>?,
    val missed: Int,
    val cancelled: Int,
    /** 周一到周日各约了几次。 */
    val perWeekday: List<Int>,
    /** 本机看到的最早一次签到（HH:mm）。 */
    val earliestIn: String?,
    /** 中途离开过几次。 */
    val leaves: Int,
)

/** 思源学堂交作业、学辅资料、空闲教室、考试。 */
data class StudyStats(
    val submitted: Int,
    /** 截止前 3 小时内交的。 */
    val lastMinute: Int,
    /** 交得最多的课和份数。 */
    val topCourse: Pair<String, Int>?,
    val zyxfDownloads: Int,
    /** 学辅里翻得最多的目录（课程或类别）。 */
    val zyxfTop: Pair<String, Int>?,
    val roomQueries: Int,
    val topRoomBuilding: Pair<String, Int>?,
    val exams: Int,
    /** 考试最集中的一天和场数。 */
    val examPeak: Pair<LocalDate, Int>?,
    /** 第一场和最后一场的日期。 */
    val examSpan: Pair<LocalDate, LocalDate>?,
) {
    val isEmpty get() = submitted == 0 && zyxfDownloads == 0 && roomQueries == 0 && exams == 0
}

/** 校历里见过的学期，记在本机：换学年后校历可能不再列上学期，总结也不能跟着丢。 */
@Serializable
data class KnownTerm(val code: String, val name: String, val start: String, val end: String, val weeks: Int) {
    val startDate get() = LocalDate.parse(start)
    /** 全部教学周过完的那天：校历结束日与「开学 + 周数」取较晚的（常规 18–19 周，小学期 4 周）。 */
    val endDate get() = LocalDate.parse(end)
}

/** [ended]：最近一个所有周都已过完的学期；[current]：今天所在的学期及第几周；[allEnded]：所有已结束学期（新在前）。 */
data class TermStatus(
    val ended: KnownTerm?,
    val current: Pair<KnownTerm, Int>?,
    val allEnded: List<KnownTerm> = listOfNotNull(ended),
)

private val termMemory get() = keyValueStore("term_report_terms")

private fun rememberedTerms(): List<KnownTerm> = runCatching {
    AppJson.decodeFromString<List<KnownTerm>>(termMemory.getString("terms") ?: "[]")
}.getOrDefault(emptyList())

/** 优先恢复已经见过的学期，回顾本地存档时无需再请求校历。 */
suspend fun cachedReportTerm(code: String): KnownTerm? = withContext(Dispatchers.IO) {
    rememberedTerms().firstOrNull { it.code == code }
        ?: BUILTIN_TERMS.firstOrNull { it.code == code }
        ?: resolvedTerms().firstOrNull { it.code == code }
}

/** 拉校历并和本机记过的合并；拉不到就只用记过的。 */
suspend fun knownTerms(): List<KnownTerm> = withContext(Dispatchers.IO) {
    val remembered = rememberedTerms()
    val fetched = runCatching { reportCalendar().terms() }.getOrDefault(emptyList()).mapNotNull { t ->
        val code = TermCodeMapper.termCodeOf(t.yearName, t.termName).ifBlank { return@mapNotNull null }
        val weeksEnd = com.xjtu.toolbox.schedule.TermWeeks.dateOf(t.startDate, t.totalWeeks, 7)
        KnownTerm(code, t.termName, t.startDate.toString(), maxOf(t.endDate, weeksEnd).toString(), t.totalWeeks)
    }
    val all = (remembered.filter { r -> fetched.none { it.code == r.code } } + fetched).sortedBy { it.start }.takeLast(16)
    if (fetched.isNotEmpty()) termMemory.putString("terms", AppJson.encodeToString(all))
    all
}

/**
 * 往年的学期：校历接口只给当前学年，过去的学年写死在这里（开学日、周数都是教务给的值），
 * 和 [YearEvents] 一样每年年底追加上一学年。所有人一样，不看个人缓存、不用联网。
 * 2025 秋季学期留着给年度手账算 1 月的课，往期列表从 [HISTORY_FLOOR] 开始。
 */
internal val BUILTIN_TERMS: List<KnownTerm> = listOf(
    builtinTerm("2025-2026-1", LocalDate(2025, 9, 8), 19),
    builtinTerm("2025-2026-2", LocalDate(2026, 3, 2), 18),
    builtinTerm("2025-2026-3", LocalDate(2026, 7, 6), 4),
)

private fun builtinTerm(code: String, start: LocalDate, weeks: Int) =
    KnownTerm(code, termNameOf(code), start.toString(), start.plus(weeks * 7 - 1, DateTimeUnit.DAY).toString(), weeks)

/** 往期列表最早列到哪个学期：盒子 2026 年 2 月诞生，春季学期是第一个有盒子记录的学期。 */
internal const val HISTORY_FLOOR = "2025-2026-2"

/**
 * 校历（当前学年，连同本机记过的）+ 内置的往年学期 + 问教务补到的（兜底：内置表还没追加的年份）。
 * 只在往期列表和年度手账里用；首页「最近结束的学期」、成绩出齐提醒仍只看校历。暑假（`-4`）不收。
 */
suspend fun knownTermsWithHistory(base: List<KnownTerm>? = null): List<KnownTerm> = withContext(Dispatchers.IO) {
    val calendar = base ?: knownTerms()
    val extra = (BUILTIN_TERMS + resolvedTerms()).filter { e -> calendar.none { it.code == e.code } }.distinctBy { it.code }
    (calendar + extra).filter { TEACHING_TERM.matches(it.code) }.sortedBy { it.start }
}

private val TEACHING_TERM = Regex("""^\d{4}-\d{4}-[123]$""")

private fun resolvedTerms(): List<KnownTerm> = runCatching {
    AppJson.decodeFromString<List<KnownTerm>>(termMemory.getString("resolved") ?: "[]")
}.getOrDefault(emptyList())

/** 记下问教务补到的学期（开学日、周数），往期总结和年度总结以后都能用。 */
internal fun rememberResolved(t: KnownTerm) {
    if (!TEACHING_TERM.matches(t.code)) return
    val all = (resolvedTerms().filter { it.code != t.code } + t).sortedBy { it.start }.takeLast(16)
    runCatching { termMemory.putString("resolved", AppJson.encodeToString(all)) }
}

/**
 * [history] 为真时，[TermStatus.allEnded]（往期列表）带上往年的学期：从 [HISTORY_FLOOR] 起，不列小学期
 * （只有几周、内容太薄；年度手账里照样算它的课）。[TermStatus.ended] 始终只看校历。
 */
suspend fun termStatus(today: LocalDate = todayOnCampus(), history: Boolean = false): TermStatus {
    val all = knownTerms()
    val current = all.firstOrNull { today >= it.startDate && today <= it.endDate }
    val ended = all.filter { it.endDate < today }.maxByOrNull { it.start }
    val allEnded = if (history) {
        knownTermsWithHistory(all).filter { it.endDate < today && it.code >= HISTORY_FLOOR && !it.code.endsWith("-3") }
    } else {
        all.filter { it.endDate < today }
    }.sortedByDescending { it.start }
    return TermStatus(
        ended = ended,
        current = current?.let { it to ((today.toEpochDays() - it.startDate.toEpochDays()) / 7 + 1).toInt() },
        allEnded = allEnded,
    )
}

/**
 * 上一个正常学期的几项数。学期长短不一（秋季 20 周、春季 18 周…），对比一律按周折算；
 * 小学期（`-3`）只有几周、内容也不一样，不拿来比。
 */
@kotlinx.serialization.Serializable
data class PreviousTerm(
    val name: String,
    val weeks: Int,
    /** 校园卡总支出；那学期流水不全时为 null。 */
    val spend: Double? = null,
    val meals: Int? = null,
    val sections: Int? = null,
) {
    fun perWeek(v: Number) = v.toDouble() / weeks.coerceAtLeast(1)
}

/** 本学期之前最近的一个正常学期（秋、春），跳过小学期。 */
internal fun previousRegularTerm(terms: List<KnownTerm>, term: KnownTerm): KnownTerm? =
    terms.filter { !it.code.endsWith("-3") && it.code < term.code && it.endDate < term.startDate }
        .maxByOrNull { it.startDate }

private suspend fun previousTermStats(
    env: TermReportEnv,
    account: String?,
    term: KnownTerm,
    calendar: List<KnownTerm>,
): PreviousTerm? {
    val prev = previousRegularTerm(calendar, term) ?: return null
    // 金额只在上学期的流水确定是整学期的时候才比：补齐过整学期，或校园卡页那份快照明确覆盖了开学到期末。
    // 只查过开学一周的快照也能过 isPartial（首笔在开学两周内），按整学期周数一折算就错了
    // 覆盖检查和统计用同一次读到的快照：分两次读，中间校园卡页存了一份更短的，统计出来的就是部分流水
    val snap = if (termCardTransactions(env, account, prev.code) == null) runCatching { env.cardSnapshot(account) }.getOrNull() else null
    val fullTerm = termCardTransactions(env, account, prev.code) != null ||
        snap?.let { s -> s.transactionsComplete && s.rangeStart.isNotBlank() && s.rangeStart <= prev.start && s.rangeEnd >= prev.end } == true
    val card = if (fullTerm) runCatching { cardStats(env, account, prev.code, prev.startDate, prev.endDate, snap) }.getOrNull() else null
    val courses = runCatching { courseStats(env, account, prev.code, prev.weeks) }.getOrNull()
    if (card == null && courses == null) return null
    return PreviousTerm(
        name = prev.name,
        weeks = prev.weeks,
        spend = card?.spend,
        meals = card?.meal?.meals,
        sections = courses?.totalSections,
    )
}

/** 从 [installed] 那天起到 [term] 为止经历的正常学期数（含这学期）；不在学期表里返回 null。 */
internal fun companionTermCount(all: List<KnownTerm>, term: KnownTerm, installed: LocalDate): Int? {
    val regular = all.filter { it.code.endsWith("-1") || it.code.endsWith("-2") }
    if (regular.none { it.code == term.code }) return null
    return regular.count { it.endDate >= installed && it.startDate <= term.startDate }.coerceAtLeast(1)
}

/** 按日期范围逐块读缓存，所以学期结束后过一阵再生成也一样准（成绩出得晚，刷新一下就有）。 */
suspend fun loadTermReport(
    env: TermReportEnv,
    term: KnownTerm,
    refreshProjectStory: Boolean = true,
    refreshCalendar: Boolean = true,
): TermReport = withContext(Dispatchers.IO) {
    val account = AccountContext.activeAccountId
    val start = term.startDate
    val end = term.endDate
    val courses = runCatching { courseStats(env, account, term.code, term.weeks) }.getOrNull()
    val attendance = runCatching { attendanceStats(account, term.code) }.getOrNull()
    val grades = runCatching { gradeStats(env, account, term.code) }.getOrNull()
    val todos = runCatching { todoStats(account, start, end) }.getOrNull()
    val card = runCatching { cardStats(env, account, term.code, start, end) }.getOrNull()
    val library = runCatching { libraryStats(account, start, end) }.getOrNull()
    val study = runCatching { studyStats(env, account, term.code, start, end) }.getOrNull()?.takeUnless { it.isEmpty }
    val calendar = if (refreshCalendar) {
        runCatching { knownTerms() }.getOrElse { rememberedTerms() }
    } else {
        rememberedTerms()
    }
    TermReport(
        term = term,
        courses = courses,
        attendance = attendance,
        grades = grades,
        todos = todos,
        card = card,
        fitness = runCatching { termFitness(env, account, term.code) }.getOrNull(),
        games = runCatching { gameStats(start, end) }.getOrNull(),
        agent = runCatching { agentStats(start, end) }.getOrNull(),
        usage = runCatching { usageStats(start, end) }.getOrNull(),
        daily = runCatching { dailyActivity(env, account, term.code, start, end) }.getOrDefault(emptyList()),
        project = runCatching { loadProjectStory(refreshProjectStory) }.getOrNull(),
        installedOn = env.installDate(),
        companionTerms = env.installDate()?.let { d ->
            runCatching {
                companionTermCount(knownTermsWithHistory(calendar), term, d)
            }.getOrNull()
        },
        library = library,
        study = study,
        major = runCatching { majorChange(env, account, term) }.getOrNull(),
        birthday = runCatching { termBirthday(env, account, term) }.getOrNull(),
        zodiac = runCatching { zodiacOfBirth(env.birthday(account)) }.getOrNull(),
        taste = runCatching { termTaste(env, account, term) }.getOrNull(),
        insights = runCatching { crossInsights(env, account, term, courses, card, study) }.getOrDefault(emptyList()),
        previous = runCatching { previousTermStats(env, account, term, calendar) }.getOrNull(),
        farewell = runCatching { farewellOf(env, account, term) }.getOrNull(),
    )
}

/** 毕业那学期（按学籍的年级 + 学制算）才有；学籍本机没有就静默拉一次，拉不到就当不是。 */
private suspend fun farewellOf(env: TermReportEnv, account: String?, term: KnownTerm): Farewell? {
    if (!term.code.endsWith("-2")) return null
    val years = env.studentYears(account) ?: env.refreshStudentYears(account) ?: return null
    if (!isGraduatingTerm(term.code, years)) return null
    val pg = AccountContext.activeAccountType == com.xjtu.toolbox.auth.AccountType.POSTGRADUATE
    val ceremony = YearEvents.graduation[years.grade + years.schoolingYears]
        ?.let { if (pg) it.postgradDay to it.postgrad else it.undergradDay to it.undergrad }
    // 学期补齐的流水只到学期结束；校园卡页那份快照可能更新，两份合起来看最后刷在哪
    val txs = (termCardTransactions(env, account, term.code).orEmpty() + runCatching { env.cardSnapshot(account) }.getOrNull()?.transactions.orEmpty())
        .distinctBy { it.uniqueKey() }.filter { tx -> dateOf(tx.time)?.let { it >= term.startDate } == true }
    val (meal, swipe) = lastSwipesOf(txs, todayOnCampus())
    return Farewell(years.grade, pg, ceremony, lastClassOf(env, account, term), meal, swipe)
}

/** 生日落在这学期里、那天又有记录时的那一句（见 [birthdayDay]）。 */
private suspend fun termBirthday(env: TermReportEnv, account: String?, term: KnownTerm): BirthdayDay? {
    val birth = env.birthday(account) ?: return null
    val day = birthdayIn(birth, term.startDate, term.endDate) ?: return null
    val txs = termCardTransactions(env, account, term.code)
        ?: runCatching { env.cardSnapshot(account) }.getOrNull()?.transactions.orEmpty()
    val area = com.xjtu.toolbox.library.LibraryLog.readCards(account)
        .firstOrNull { dateOf(it.date) == day }
        ?.let { c -> listOf(c.place, c.area).filter { it.isNotBlank() }.distinct().joinToString(" ") }
    return birthdayDay(day, classesOn(env, account, term, day), txs, area, age = day.year - birth.year)
}

/** 这学期的口味画像（[com.xjtu.toolbox.card.HometownTaste]，和校园卡页同一份判据）。 */
private suspend fun termTaste(env: TermReportEnv, account: String?, term: KnownTerm): com.xjtu.toolbox.card.TasteProfile {
    val txs = (termCardTransactions(env, account, term.code)
        ?: runCatching { env.cardSnapshot(account) }.getOrNull()?.transactions.orEmpty())
        .filter { tx -> dateOf(tx.time)?.let { it in term.startDate..term.endDate } == true }
    return com.xjtu.toolbox.card.HometownTaste.profile(provinceOfAccount(account), txs)
}

/** 归到本学期的专业变化：上一学期结束之后、本学期结束之前第一次见到新专业（暑假里转的算进秋季学期）。 */
private fun majorChange(env: TermReportEnv, account: String?, term: KnownTerm): MajorChange? {
    val remembered = rememberedTerms()
    val after = remembered.filter { it.endDate < term.startDate }.maxOfOrNull { it.endDate }
        ?: term.startDate.plus(-100, DateTimeUnit.DAY)
    return env.majorHistory(account).zipWithNext().lastOrNull { (_, b) ->
        localOf(b.at).date.let { it > after && it <= term.endDate }
    }?.let { (a, b) -> MajorChange(a.profession, b.profession, a.department, b.department, localOf(b.at).date) }
}

private fun localOf(ms: Long) = Instant.fromEpochMilliseconds(ms).toLocalDateTime(CampusTimeZone)

internal fun libraryStats(account: String?, start: LocalDate, until: LocalDate): LibraryStats? {
    val cards = com.xjtu.toolbox.library.LibraryLog.readCards(account)
        .filter { c -> dateOf(c.date)?.let { it in start..until } == true }
    if (cards.isEmpty()) return null
    val marks = com.xjtu.toolbox.library.LibraryLog.readMarks(account)
        .map { it to localOf(it.at) }.filter { (_, t) -> t.date in start..until }
    fun areaName(c: com.xjtu.toolbox.library.LibraryCard) =
        listOf(c.place, c.area).filter { it.isNotBlank() }.distinct().joinToString(" ")
    val weekdays = IntArray(7)
    cards.forEach { c -> dateOf(c.date)?.let { weekdays[it.dayOfWeek.ordinal]++ } }
    return LibraryStats(
        bookings = cards.size,
        days = cards.map { it.date }.distinct().size,
        topArea = cards.map(::areaName).filter { it.isNotBlank() }.groupingBy { it }.eachCount().top(),
        topSeat = cards.filter { it.seat.isNotBlank() }.groupingBy { "${it.area} ${it.seat}".trim() }.eachCount().top()
            ?.takeIf { it.second >= 2 },
        missed = cards.count { s -> listOf("违约", "未签到", "超时", "爽约").any { it in s.status } },
        cancelled = cards.count { "取消" in it.status },
        perWeekday = weekdays.toList(),
        earliestIn = marks.filter { (m, _) -> listOf("使用中", "已签到", "已入馆", "在馆").any { it in m.status } }
            .map { (_, t) -> "%02d:%02d".fmt(t.hour, t.minute) }.filter { it >= "05:00" }.minOrNull(),
        leaves = marks.count { (m, _) -> "离开" in m.status || "暂离" in m.status },
    )
}

private fun studyStats(env: TermReportEnv, account: String?, code: String, start: LocalDate, until: LocalDate): StudyStats {
    val subs = com.xjtu.toolbox.util.LmsSubmitLog.all(account).filter { localOf(it.submittedAt).date in start..until }
    val zyxf = com.xjtu.toolbox.util.ZyxfUsage.between(start, until)
    fun count(key: String) = zyxf.filter { it.second == key }.sumOf { it.third }.toInt()
    val rooms = com.xjtu.toolbox.util.RoomQueries.between(start, until)
    val exams = ScheduleCache.readExams(env.cache(account), code).orEmpty()
        .mapNotNull { e -> dateOf(e.examDate)?.let { e to it } }
    val examDays = exams.groupingBy { it.second }.eachCount()
    return StudyStats(
        submitted = subs.size,
        lastMinute = subs.count { s -> s.deadline?.let { it >= s.submittedAt && it - s.submittedAt < 3 * 3600_000L } == true },
        topCourse = subs.filter { it.course.isNotBlank() }.groupingBy { it.course }.eachCount().top()?.takeIf { it.second >= 2 },
        zyxfDownloads = count("download"),
        zyxfTop = zyxf.filter { it.second.startsWith("course:") }.groupBy { it.second.removePrefix("course:") }
            .mapValues { (_, l) -> l.sumOf { it.third }.toInt() }.top()?.takeIf { it.second >= 2 },
        roomQueries = rooms.sumOf { it.third }.toInt(),
        topRoomBuilding = rooms.groupBy { it.second }.mapValues { (_, l) -> l.sumOf { it.third }.toInt() }.top(),
        exams = exams.size,
        examPeak = examDays.maxByOrNull { it.value }?.toPair()?.takeIf { it.second >= 2 },
        examSpan = exams.map { it.second }.takeIf { it.size >= 2 }?.let { it.min() to it.max() },
    )
}

/**
 * 每天的动静（加权归一化）：考勤、考试、图书馆、交作业权重高；刷卡、打开盒子、找小岱按单日上限折算，
 * 避免某天和小岱聊几十句就把真正满课或考试周的日子压平。
 */
private suspend fun dailyActivity(env: TermReportEnv, account: String?, code: String, start: LocalDate, until: LocalDate): List<Int> {
    val n = (until.toEpochDays() - start.toEpochDays() + 1).toInt().coerceIn(0, 400)
    val out = IntArray(n)
    fun bump(date: LocalDate?, by: Int = 1) {
        val i = date?.let { (it.toEpochDays() - start.toEpochDays()).toInt() } ?: return
        if (i in 0 until n) out[i] += by
    }
    (AttendanceRecordStore.load(false, code, account) ?: AttendanceRecordStore.load(true, code, account))
        ?.records?.forEach { bump(dateOf(it.date), 3) }
    ScheduleCache.readExams(env.cache(account), code).orEmpty()
        .forEach { bump(dateOf(it.examDate), 6) }
    com.xjtu.toolbox.library.LibraryLog.readCards(account)
        .forEach { bump(dateOf(it.date), 3) }
    com.xjtu.toolbox.util.LmsSubmitLog.all(account)
        .forEach { bump(localOf(it.submittedAt).date, 3) }
    val cardPerDay = HashMap<LocalDate, Int>()
    (termCardTransactions(env, account, code) ?: env.cardSnapshot(account)?.transactions)
        ?.forEach { tx -> dateOf(tx.time)?.let { cardPerDay.add(it, 1) } }
    cardPerDay.forEach { (d, c) -> bump(d, c.coerceAtMost(6)) }
    AppUsage.between(start, until).filter { it.second == "launch" }
        .forEach { (d, _, c) -> bump(d, ((c + 2) / 3).toInt().coerceAtMost(4)) }
    AgentUsage.between(start, until).filter { it.second == "msg" }
        .forEach { (d, _, c) -> bump(d, ((c + 4) / 5).toInt().coerceAtMost(4)) }
    return if (out.any { it > 0 }) out.toList() else emptyList()
}

/** 跨模块交叉洞察：只从真实原始数据中交叉统计，算得够扎实才出，最多 4 条。 */
private suspend fun crossInsights(
    env: TermReportEnv,
    account: String?,
    term: KnownTerm,
    courses: CourseStats?,
    card: CardStats?,
    study: StudyStats?,
): List<CrossInsight> = buildList {
    val start = term.startDate
    val end = term.endDate
    val txs = (termCardTransactions(env, account, term.code)
        ?: env.cardSnapshot(account)?.transactions).orEmpty()
        .filter { tx -> dateOf(tx.time)?.let { it in start..end } == true && tx.amount < 0 }
    val meals = txs.filter { categoryOf(it) == "餐饮" && it.time.length >= 16 }

    // 1. 早八 × 早餐：有早八的日子里吃早饭的比例 vs 非早八日
    if (courses != null && courses.earlyClasses >= 8 && meals.isNotEmpty()) {
        val scheduleItems = ScheduleCache.readCourses(env.cache(account), term.code).orEmpty()
        val earlyDates = HashSet<LocalDate>()
        for (c in scheduleItems) {
            if (c.startSection != 1 || c.dayOfWeek !in 1..7) continue
            for (w in c.getWeeks()) {
                if (w !in 1..term.weeks) continue
                val d = start.plus((w - 1) * 7 + (c.dayOfWeek - 1), DateTimeUnit.DAY)
                if (d in start..end) earlyDates += d
            }
        }
        val mealDays = meals.mapNotNull { dateOf(it.time) }.toSet()
        val earlyWithMeal = earlyDates.filter { it in mealDays }
        if (earlyWithMeal.size >= 6) {
            val breakfastDates = meals.filter {
                val h = it.time.drop(11).take(2).toIntOrNull() ?: -1
                h in 5..9
            }.mapNotNull { dateOf(it.time) }.toSet()
            val earlyBf = earlyWithMeal.count { it in breakfastDates }
            val pct = earlyBf * 100 / earlyWithMeal.size
            val nonEarlyMealDays = mealDays - earlyDates
            val nonEarlyPct = if (nonEarlyMealDays.size >= 6) nonEarlyMealDays.count { it in breakfastDates } * 100 / nonEarlyMealDays.size else null
            val cmp = when {
                nonEarlyPct != null && pct >= nonEarlyPct + 12 -> "，比没早八的日子高 ${pct - nonEarlyPct}%"
                nonEarlyPct != null && nonEarlyPct >= pct + 12 -> "，比没早八的日子低 ${nonEarlyPct - pct}%"
                else -> ""
            }
            add(CrossInsight(
                "sunrise",
                "早八与早餐",
                "有早八的 ${earlyWithMeal.size} 天里，你在食堂吃了 $earlyBf 次早饭（$pct%$cmp）",
            ))
        }
    }

    // 2. 迟到/缺勤 × 前夜熬夜（前一晚 23 点后有夜宵 / 找小岱 / 打开盒子）
    val attRecords = (AttendanceRecordStore.load(false, term.code, account)
        ?: AttendanceRecordStore.load(true, term.code, account))?.records.orEmpty()
    val slipDates = attRecords.filter { it.status == WaterType.LATE || it.status == WaterType.ABSENCE }
        .mapNotNull { dateOf(it.date) }.distinct()
    if (slipDates.size >= 3) {
        val lateNightDates = HashSet<LocalDate>()
        meals.forEach { tx ->
            val d = dateOf(tx.time) ?: return@forEach
            val h = tx.time.drop(11).take(2).toIntOrNull() ?: return@forEach
            if (h >= 23) lateNightDates += d else if (h in 0..3) lateNightDates += d.plus(-1, DateTimeUnit.DAY)
        }
        fun collectLate(rows: List<Triple<LocalDate, String, Long>>) {
            rows.forEach { (d, k, _) ->
                val h = k.removePrefix("hour:").takeIf { k.startsWith("hour:") }?.toIntOrNull() ?: return@forEach
                if (h >= 23) lateNightDates += d else if (h in 0..3) lateNightDates += d.plus(-1, DateTimeUnit.DAY)
            }
        }
        collectLate(AppUsage.between(start, end))
        collectLate(AgentUsage.between(start, end))
        val linked = slipDates.count { it.plus(-1, DateTimeUnit.DAY) in lateNightDates }
        if (linked >= 2) {
            add(CrossInsight(
                "moon",
                "熬夜与次日出勤",
                "迟到或缺勤的 ${slipDates.size} 天里，有 $linked 天的前一晚过了 23 点还在活跃",
            ))
        }
    }

    // 3. 考试周 × 图书馆 / 夜宵
    study?.examSpan?.let { (exStart, exEnd) ->
        val windowStart = exStart.plus(-7, DateTimeUnit.DAY)
        val libCards = com.xjtu.toolbox.library.LibraryLog.readCards(account)
            .filter { c -> dateOf(c.date)?.let { it in windowStart..exEnd } == true }
        val examNightMeals = meals.count { tx ->
            val d = dateOf(tx.time) ?: return@count false
            val h = tx.time.drop(11).take(2).toIntOrNull() ?: return@count false
            d in windowStart..exEnd && (h >= 22 || h in 0..3)
        }
        val parts = buildList {
            if (libCards.size >= 3) add("约了 ${libCards.size} 次图书馆座位")
            if (examNightMeals >= 3) add("吃了 $examNightMeals 顿夜宵")
        }
        if (parts.isNotEmpty()) {
            add(CrossInsight(
                "flame",
                "期末冲刺期",
                "从考前一周到最后一门考完（${windowStart.md()}—${exEnd.md()}），你${parts.joinToString("，")}",
            ))
        }
    }

    // 4. 最满课日 × 消费习惯
    if (courses != null && card != null && card.perWeekday.size == 7 && courses.perWeekday.size == 7) {
        val busyCourseDay = courses.perWeekday.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }
        val busySpendDay = card.perWeekday.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }
        if (busyCourseDay != null && busySpendDay != null) {
            if (busyCourseDay.index == busySpendDay.index) {
                add(CrossInsight(
                    "bolt",
                    "最忙也最舍得花",
                    "${weekdayName(busyCourseDay.index)}既是课最满的一天，也是校园卡花得最多的一天（共 ¥%.0f）".fmt(busySpendDay.value),
                ))
            } else {
                add(CrossInsight(
                    "coffee",
                    "上课与消费错峰",
                    "课最满在${weekdayName(busyCourseDay.index)}，花钱最多却在${weekdayName(busySpendDay.index)}（¥%.0f）".fmt(busySpendDay.value),
                ))
            }
        }
    }
}.take(4)

/** "2025-09-08 12:03:21" / "2025-09-08" → 日期。 */
internal fun dateOf(s: String): LocalDate? = runCatching { LocalDate.parse(s.take(10)) }.getOrNull()

internal fun <K> Map<K, Int>.ranked(n: Int): List<Pair<K, Int>> =
    entries.sortedByDescending { it.value }.take(n).map { it.toPair() }

internal fun <K> Map<K, Int>.top(): Pair<K, Int>? = maxByOrNull { it.value }?.toPair()

/** 「主楼A-301」「东3-205」→「主楼A」「东3」：教室号前那段当楼名。 */
internal fun buildingOf(location: String): String =
    location.trim().replace(Regex("""[-—\s]*\d{3,4}[A-Za-z]?$"""), "").ifBlank { location.trim() }

private suspend fun courseStats(env: TermReportEnv, account: String?, code: String, weeks: Int): CourseStats? {
    val items = ScheduleCache.readCourses(env.cache(account), code)?.takeIf { it.isNotEmpty() } ?: return null
    val perWeekday = IntArray(7)
    val perDay = HashMap<Int, Int>()
    val teachers = HashMap<String, Int>()
    val buildings = HashMap<String, Int>()
    val byCourse = HashMap<String, Int>()
    val periods = IntArray(3)
    var total = 0
    var early = 0
    for (c in items) {
        val active = c.getWeeks().filter { it <= weeks }
        val sections = (c.endSection - c.startSection + 1).coerceAtLeast(1)
        total += active.size * sections
        if (c.dayOfWeek in 1..7) perWeekday[c.dayOfWeek - 1] += active.size * sections
        if (c.startSection == 1) early += active.size
        active.forEach { w -> perDay.add(w * 10 + c.dayOfWeek, sections) }
        c.teacher.split(',', '，', '、').map { it.trim() }.filter { it.isNotEmpty() }
            .forEach { teachers.add(it, active.size * sections) }
        if (c.location.isNotBlank()) buildings.add(buildingOf(c.location), active.size * sections)
        if (c.courseName.isNotBlank()) byCourse.add(c.courseName.trim(), active.size * sections)
        for (s in c.startSection..c.endSection.coerceAtLeast(c.startSection)) {
            periods[if (s <= 4) 0 else if (s <= 8) 1 else 2] += active.size
        }
    }
    val busiest = perDay.maxByOrNull { it.value }
    val customs = runCatching {
        env.customCourseCount(account, code)
    }.getOrDefault(0)
    return CourseStats(
        courses = items.map { it.courseCode.ifBlank { it.courseName } }.distinct().size,
        totalSections = total,
        weeklyAvg = total / weeks.coerceAtLeast(1),
        perWeekday = perWeekday.toList(),
        earlyClasses = early,
        latestSection = items.maxOf { it.endSection },
        busiestDay = ((busiest?.key ?: 1) % 10 - 1).coerceIn(0, 6) to (busiest?.value ?: 0),
        topTeacher = teachers.top(),
        topBuilding = buildings.top(),
        customEvents = customs,
        topCourses = byCourse.ranked(4),
        periods = periods.toList(),
    )
}

private fun attendanceStats(account: String?, code: String): AttendanceStats? {
    val records = (AttendanceRecordStore.load(false, code, account) ?: AttendanceRecordStore.load(true, code, account))
        ?.records?.takeIf { it.isNotEmpty() } ?: return null
    val byStatus = records.groupingBy { it.status }.eachCount()
    val normal = byStatus[WaterType.NORMAL] ?: 0
    val late = byStatus[WaterType.LATE] ?: 0
    val absent = byStatus[WaterType.ABSENCE] ?: 0
    val leave = byStatus[WaterType.LEAVE] ?: 0
    val counted = (normal + late + absent).coerceAtLeast(1)
    val byCourse = records.groupBy { it.courseCode.ifBlank { it.courseName } }
    var streak = 0
    var best = 0
    records.sortedWith(compareBy({ it.date }, { it.startTime })).forEach {
        if (it.status == WaterType.NORMAL) best = maxOf(best, ++streak) else if (it.status != WaterType.LEAVE) streak = 0
    }
    val slips = records.filter { it.status == WaterType.LATE || it.status == WaterType.ABSENCE }
    val perfect = byCourse.filter { (_, l) -> l.size >= 3 && l.all { it.status == WaterType.NORMAL || it.status == WaterType.LEAVE } }
    return AttendanceStats(
        total = records.size,
        normal = normal,
        late = late,
        absent = absent,
        leave = leave,
        rate = (normal + late).toFloat() / counted,
        courses = byCourse.size,
        perfectCourses = perfect.size,
        mostLate = records.filter { it.status == WaterType.LATE }.groupingBy { it.courseName }.eachCount().top(),
        topPlace = records.filter { it.location.isNotBlank() }.groupingBy { it.location }.eachCount().top(),
        longestStreak = best,
        perfectNames = perfect.values.sortedByDescending { it.size }.mapNotNull { l -> l.first().courseName.ifBlank { null } }.take(3),
        slipWeekday = slips.mapNotNull { dateOf(it.date)?.dayOfWeek?.ordinal }.groupingBy { it }.eachCount().top(),
    )
}

private suspend fun gradeStats(env: TermReportEnv, account: String?, code: String): GradeStats? {
    val terms = StoreJwappScoreCache(env.cache(account)).read(Long.MAX_VALUE) ?: return null
    val list = terms.firstOrNull { it.termCode == code }?.scoreList?.takeIf { it.isNotEmpty() } ?: return null
    val info = ScoreCalculator.calculateGpaForCourses(list)
    // 上学期 = 上一个正常学期；小学期（-3）不比
    val previous = terms.filter { it.termCode < code && !it.termCode.endsWith("-3") && it.scoreList.isNotEmpty() }.maxByOrNull { it.termCode }
        ?.let { ScoreCalculator.calculateGpaForCourses(it.scoreList).gpa }
    // 分档按「等效分」：数字成绩直接用，等级制（A+ / 优- 等）按绩点折回该档下限分；通过/不通过不分档
    val level = list.associateWith { equivalentScore(it) }
    val numeric = level.values.filterNotNull()
    return GradeStats(
        count = list.size,
        credits = list.sumOf { it.coursePoint },
        gpa = info.gpa,
        average = info.averageScore,
        // 同档时数字分优先（92 比 A 更具体）
        best = list.filter { level[it] != null }.maxWithOrNull(compareBy({ level[it] }, { it.scoreValue ?: 0.0 })),
        failed = list.count { !ScoreCalculator.isPassed(it) },
        top95 = numeric.count { it >= 95 },
        bands = listOf(
            "90+" to numeric.count { it >= 90 },
            "80–89" to numeric.count { it >= 80 && it < 90 },
            "70–79" to numeric.count { it >= 70 && it < 80 },
            "60–69" to numeric.count { it >= 60 && it < 70 },
            "60 以下" to numeric.count { it < 60 },
        ),
        previousGpa = previous,
        top = list.mapNotNull { item -> level[item]?.let { Triple(item.courseName, scoreLabel(item), it) } }
            .sortedByDescending { it.third }.take(5),
        history = terms.filter { it.termCode <= code && it.scoreList.isNotEmpty() }.sortedBy { it.termCode }
            .map { termShortName(it.termCode) to ScoreCalculator.calculateGpaForCourses(it.scoreList).gpa }
            .filter { it.second > 0 }.takeLast(8),
        heaviest = list.filter { it.coursePoint > 0 }.maxByOrNull { it.coursePoint },
    )
}

/** 成绩怎么显示：等级制带上教务给的具体分（「A+ · 98」），数字分原样。 */
fun scoreLabel(item: ScoreItem): String {
    val raw = item.score.trim()
    val value = item.scoreValue ?: return raw
    val num = if (value % 1.0 == 0.0) value.toInt().toString() else "%.1f".fmt(value)
    return when {
        raw.isEmpty() -> num
        raw.toDoubleOrNull() != null -> raw
        else -> "$raw · $num"
    }
}

/** "2025-2026-1" → 「25秋」，"-2" → 「26春」，"-3" → 「26夏」。 */
fun termShortName(code: String): String {
    val parts = code.split('-')
    val from = parts.getOrNull(0)?.takeLast(2) ?: return code
    val to = parts.getOrNull(1)?.takeLast(2) ?: return code
    return when (parts.getOrNull(2)) {
        "1" -> "${from}秋"
        "2" -> "${to}春"
        "3" -> "${to}夏"
        else -> code
    }
}

/** 绩点 → 该档的下限分（西交 4.3 制）：A+ 95、A 90、A- 85、B+ 81、B 78、B- 75、C+ 72、C 68、C- 64、D 60。 */
private val GPA_FLOOR = listOf(4.3 to 95.0, 4.0 to 90.0, 3.7 to 85.0, 3.3 to 81.0, 3.0 to 78.0, 2.7 to 75.0,
    2.3 to 72.0, 2.0 to 68.0, 1.7 to 64.0, 1.3 to 60.0)

internal fun equivalentScore(item: ScoreItem): Double? {
    item.scoreValue?.let { return it }
    val gpa = ScoreCalculator.scoreToGpa(item.score.trim()) ?: return null
    return GPA_FLOOR.firstOrNull { gpa >= it.first - 0.01 }?.second ?: 0.0
}

internal fun todoStats(account: String?, start: LocalDate, until: LocalDate): TodoStats? {
    fun due(t: SelfTodo) = t.dueDate?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
    fun created(t: SelfTodo) = t.createdTime.takeIf { it > 0 }
        ?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(CampusTimeZone).date }
    val inTerm = SelfTodoStore.all(account).filter { t -> (created(t) ?: due(t))?.let { it in start..until } == true }
    if (inTerm.isEmpty()) return null
    return TodoStats(
        created = inTerm.size,
        done = inTerm.count { it.done },
        overdue = inTerm.count { t -> !t.done && due(t)?.let { it < until } == true },
        monthly = inTerm.mapNotNull { t -> (created(t) ?: due(t))?.toString()?.take(7) }
            .groupingBy { it }.eachCount().toList().sortedBy { it.first },
        byAgent = inTerm.count { it.source == "agent" },
    )
}

/** [snapshot]：调用方已经读过的快照（要和它自己的覆盖检查用同一份）；不给就现读。 */
private suspend fun cardStats(
    env: TermReportEnv,
    account: String?,
    code: String,
    start: LocalDate,
    until: LocalDate,
    snapshot: com.xjtu.toolbox.card.CampusCardSnapshot? = null,
): CardStats? {
    // 优先用生成前补齐的整学期流水；没补过才用校园卡页那份快照（可能只有最近几页）
    val fullTerm = termCardTransactions(env, account, code)
    val snap = if (fullTerm == null) snapshot ?: env.cardSnapshot(account) else null
    val source = fullTerm ?: snap?.transactions ?: return null
    fun dateOf(tx: Transaction) = dateOf(tx.time)
    val txs = source.filter { tx -> dateOf(tx)?.let { it in start..until } == true }
    val spent = txs.filter { it.amount < 0 }
    if (spent.isEmpty()) return null
    val firstDate = txs.mapNotNull(::dateOf).min()
    val snapCovered = snap != null && snap.transactionsComplete && snap.rangeStart.isNotBlank() &&
        snap.rangeStart <= start.toString() && snap.rangeEnd >= until.toString()
    val isPartial = fullTerm == null && !snapCovered && firstDate > start.plus(14, DateTimeUnit.DAY)
    val byDay = spent.groupBy { dateOf(it)!! }
    // 相邻两个刷卡日之间空了几天；开学前、期末后不算
    val quiet = byDay.keys.sorted().zipWithNext().maxByOrNull { (a, b) -> b.toEpochDays() - a.toEpochDays() }
        ?.let { (a, b) -> a.plus(1, DateTimeUnit.DAY) to (b.toEpochDays() - a.toEpochDays() - 1).toInt() }
        ?.takeIf { it.second >= 4 }
    val meals = spent.filter { categoryOf(it) == "餐饮" && it.time.length >= 16 }
    val mealDay = meals.groupBy { dateOf(it)!! }
        .mapValues { (_, l) -> l.minOf { it.time.substring(11, 16) } to l.maxOf { it.time.substring(11, 16) } }
        .maxByOrNull { (_, span) -> minutesOf(span.second) - minutesOf(span.first) }
    return CardStats(
        from = firstDate,
        spend = spent.sumOf { -it.amount },
        activeDays = byDay.size,
        monthly = spent.groupBy { it.time.take(7) }.map { (m, l) -> m to l.sumOf { -it.amount } }.sortedBy { it.first },
        categories = categorizeSpending(txs).toList().take(5),
        meal = MealReport.build(txs) { categoryOf(it) == "餐饮" },
        priciest = spent.minByOrNull { it.amount },
        priciestDay = byDay.mapValues { (_, l) -> l.sumOf { -it.amount } }.maxByOrNull { it.value }?.toPair(),
        topWeekday = byDay.entries.groupBy { it.key.dayOfWeek.ordinal }
            .mapValues { (_, days) -> days.sumOf { d -> d.value.sumOf { -it.amount } } }.maxByOrNull { it.value }?.toPair(),
        recharges = txs.count { it.amount > 0 },
        longestMealDay = mealDay?.takeIf { (_, s) -> minutesOf(s.second) - minutesOf(s.first) >= 12 * 60 }
            ?.let { (d, s) -> Triple(d, s.first, s.second) },
        perWeekday = (0..6).map { d -> byDay.filterKeys { it.dayOfWeek.ordinal == d }.values.sumOf { l -> l.sumOf { -it.amount } } },
        quietStreak = quiet,
        isPartial = isPartial,
    )
}

internal fun minutesOf(hhmm: String) = (hhmm.take(2).toIntOrNull() ?: 0) * 60 + (hhmm.drop(3).take(2).toIntOrNull() ?: 0)

internal fun gameStats(start: LocalDate, until: LocalDate): GameStats? {
    val rows = GamePlaytime.between(start, until)
    val records = GameStore.titles.mapNotNull { (route, title) ->
        GameStore.summary(route)?.takeIf { !it.startsWith("继续") }?.let { "$title：$it" }
    }
    if (rows.isEmpty() && records.isEmpty()) return null
    val byDay = rows.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third } }
    return GameStats(
        minutes = rows.sumOf { it.third } / 60,
        days = byDay.size,
        favorite = rows.groupBy { it.second }.maxByOrNull { (_, l) -> l.sumOf { it.third } }?.key,
        longestDay = byDay.maxByOrNull { it.value }?.toPair(),
        records = records,
        perGame = rows.groupBy { it.second }.map { (g, l) -> g to l.sumOf { it.third } / 60 }
            .filter { it.second > 0 }.sortedByDescending { it.second }.take(4),
    )
}

/** `hour:<0–23>` 计数摊成 24 格。 */
private fun hourly(rows: List<Triple<LocalDate, String, Long>>): List<Long> {
    val out = LongArray(24)
    rows.forEach { (_, key, n) -> key.removePrefix("hour:").takeIf { key.startsWith("hour:") }?.toIntOrNull()?.takeIf { it in 0..23 }?.let { out[it] += n } }
    return out.toList()
}

internal fun agentStats(start: LocalDate, until: LocalDate): AgentStats? {
    val rows = AgentUsage.between(start, until)
    fun grouped(prefix: String) = rows.filter { it.second.startsWith(prefix) }
        .groupBy { it.second.removePrefix(prefix) }.mapValues { (_, l) -> l.sumOf { it.third } }
    val messages = rows.filter { it.second == "msg" }.sumOf { it.third }
    if (messages == 0L) return null
    val tools = grouped("tool:")
    val hours = grouped("hour:").mapKeys { it.key.toIntOrNull() ?: -1 }
    return AgentStats(
        messages = messages,
        chats = rows.filter { it.second == "chat" }.sumOf { it.third },
        tools = tools.values.sum(),
        topTools = tools.entries.sortedByDescending { it.value }.take(3).map { agentToolLabel(it.key).removeSuffix("…") to it.value },
        days = rows.filter { it.second == "msg" }.map { it.first }.distinct().size,
        peakHour = hours.maxByOrNull { it.value }?.key?.takeIf { it >= 0 },
        lateNight = hours.filterKeys { it >= 23 || it in 0..3 }.values.sum(),
        hourly = hourly(rows),
    )
}

internal fun usageStats(start: LocalDate, until: LocalDate): UsageStats? {
    val rows = AppUsage.between(start, until)
    val launches = rows.filter { it.second == "launch" }
    if (launches.isEmpty()) return null
    val titles = AppServices.all.associate { it.route.id to it.title } + GameStore.titles
    val opens = rows.filter { it.second.startsWith("open:") }.groupBy { it.second.removePrefix("open:") }
        .mapValues { (_, l) -> l.sumOf { it.third } }
    return UsageStats(
        launches = launches.sumOf { it.third },
        days = launches.map { it.first }.distinct().size,
        topFeatures = opens.filterKeys { it in titles && it != AppRoute.TermReport.id }.entries
            .sortedByDescending { it.value }.take(3).map { titles.getValue(it.key) to it.value },
        lateLaunches = rows.filter { it.second.removePrefix("hour:").toIntOrNull() in 0..3 && it.second.startsWith("hour:") }.sumOf { it.third },
        payCodeOpens = opens[AppRoute.PaymentCode.id] ?: 0,
        hourly = hourly(rows),
        features = opens.keys.count { it in titles },
        busiestDay = launches.groupBy { it.first }.mapValues { (_, l) -> l.sumOf { it.third } }.maxByOrNull { it.value }?.toPair(),
        latestNight = lateHours(rows).entries.maxWithOrNull(compareBy({ it.value }, { it.key }))?.toPair(),
        lateNightCount = lateHours(rows).size,
    )
}

/** 每天凌晨 0–3 点里最晚打开盒子的那个钟点（那天没熬夜就不在里面）。 */
private fun lateHours(rows: List<Triple<LocalDate, String, Long>>): Map<LocalDate, Int> =
    rows.filter { it.second.startsWith("hour:") }.mapNotNull { (d, key, _) -> key.removePrefix("hour:").toIntOrNull()?.takeIf { it in 0..3 }?.let { d to it } }
        .groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.max() }
