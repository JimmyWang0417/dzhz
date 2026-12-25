package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountStore
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.uniqueKey
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.home.fitnessHomeStat
import com.xjtu.toolbox.jwapp.CjcxApi
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.jwapp.withPreciseScores
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleSourceRouter
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val TAG = "TermReportFill"

/** [UNAVAILABLE]：学校那边就没有这块（如新考勤系统里没有这个学期），记下来以后不再拉、也不提示去加载。 */
enum class FillState {
    WAITING, RUNNING, DONE, SKIPPED,
    /** 学校明确没有，记下来以后不再问。 */
    UNAVAILABLE,
    /** 查到了，只是暂时还没有（成绩没出、体测没录）：下次照样再问。 */
    EMPTY,
    FAILED;

    /** 问到了学校的答复，不管有没有东西；其余都是没取到。 */
    val answered get() = this == DONE || this == UNAVAILABLE || this == EMPTY
}

private val unavailableStore get() = com.xjtu.toolbox.platform.keyValueStore("term_report_unavailable")
private fun unavailableKey(account: String?, code: String, key: String) = "${account.orEmpty()}|$code|$key"

/** 这学期确认拿不到的几块（按 [TermDataFill] 的 key）。 */
fun unavailableBlocks(account: String?, code: String): Set<String> =
    TermDataFill.KEYS.filterTo(HashSet()) { key ->
        // 兼容旧版误记为永久不可用的体测结果。
        key != TermDataFill.FITNESS && unavailableStore.getString(unavailableKey(account, code, key)) != null
    }

/** 总结里「还没读到 X」的 X → 补齐步骤的 key。 */
val MISSING_LABEL_KEYS = mapOf(
    "课表" to TermDataFill.SCHEDULE, "考勤" to TermDataFill.ATTENDANCE, "成绩" to TermDataFill.GRADES,
    "校园卡" to TermDataFill.CARD, "体测" to TermDataFill.FITNESS,
)

data class FillStep(val key: String, val label: String, val state: FillState = FillState.WAITING, val note: String = "")

/** 补到的整学期校园卡流水单独存一份：不动校园卡页那份快照（它还管首页余额和今日消费）。 */
private fun cardKey(code: String) = "term_report_card_$code"

/** 按学期单独存一份匹配到该学期的体测摘要，避免把其他学年的体测错配进来。 */
private fun fitnessKey(code: String) = "term_report_fitness_$code"

/** 读补齐时存下的整学期流水；没补过就是 null。 */
fun termCardTransactions(env: TermReportEnv, account: String?, code: String): List<Transaction>? =
    runCatching { env.cache(account).readStaleAs<List<Transaction>>(cardKey(code)) }.getOrNull()

/** 读按学期匹配的体测摘要；没补过就是 null。 */
internal fun termFitnessSummary(env: TermReportEnv, account: String?, code: String): String? =
    runCatching { env.cache(account).readStaleAs<String>(fitnessKey(code)) }.getOrNull()?.ifBlank { null }

/**
 * 这学期的体测摘要：先读补齐存下的；没有就看首页那份是不是这学期的，是就当场存成这学期自己的一份。
 * 首页只放体测页最新那一条，换到下一学年后，没存过的历史学期就再也借不到了。
 */
internal fun termFitness(env: TermReportEnv, account: String?, code: String): String? {
    if (code.endsWith("-3")) return null
    termFitnessSummary(env, account, code)?.let { return it }
    val stat = env.fitness(account) ?: return null
    if (!fitnessLabelMatchesTerm(stat.detail, code)) return null
    val summary = listOfNotNull(stat.value.ifBlank { null }, stat.detail?.ifBlank { null })
        .joinToString(" · ").ifBlank { null } ?: return null
    env.cache(account).writeAs(fitnessKey(code), summary)
    return summary
}

/*
 * 体测系统的标签有两种：往年按学年（「2025学年」「2025-2026学年」「2025」），一个学年秋、春两学期共用一份；
 * 现在按学期（「2026-2027第一学期」），只归那一个学期。小学期（-3）不归任何体测。
 */
private val fitnessYearRange = Regex("""(?<!\d)(20\d{2})\s*(?:[-–—－~/～至到]|年)\s*(20\d{2})(?!\d)""")
private val fitnessSingleYear = Regex("""(?<!\d)20\d{2}(?!\d)""")
private val fitnessTermSuffix = Regex("""(?<!\d)20\d{2}\s*[-–—－]\s*20\d{2}\s*[-–—－_]\s*([123])(?!\d)""")
private val fitnessTermWords = listOf(
    Regex("""第\s*[一1]\s*学期|上学期|秋季?学期|秋季""") to "1",
    Regex("""第\s*[二2]\s*学期|下学期|春季?学期|春季""") to "2",
    Regex("""第\s*[三3]\s*学期|小学期|夏季?学期|夏季""") to "3",
)

/** 标签写明的学期号（「第一学期」「秋季」「2026-2027-1」→ "1"）；只写学年的是 null。 */
internal fun fitnessLabelTerm(label: String): String? =
    fitnessTermSuffix.find(label)?.groupValues?.get(1)
        ?: fitnessTermWords.firstOrNull { (words, _) -> words.containsMatchIn(label) }?.second

/** 体测标签（年份 + 可能写明的学期）是否属于学期码（如「2025-2026-2」）。 */
fun fitnessLabelMatchesTerm(label: String?, termCode: String): Boolean =
    !label.isNullOrBlank() && labelYearMatches(label, termCode) &&
        fitnessLabelTerm(label).let { it == null || it == termCode.substringAfterLast('-') }

private fun labelYearMatches(label: String, termCode: String): Boolean {
    val (startYear, endYear, term) = termCode.split('-').takeIf { it.size == 3 } ?: return false
    if (term == "3" || !fitnessSingleYear.matches(startYear) || !fitnessSingleYear.matches(endYear)) return false
    fitnessYearRange.find(label)?.let { return it.groupValues[1] == startYear && it.groupValues[2] == endYear }
    // 单年份（如「2025学年」「2025」）记的是学年起始年
    val years = fitnessSingleYear.findAll(label).map { it.value }.toList()
    return years.size == 1 && years[0] == startYear
}

/**
 * 体测列表里属于这学期的几条，写明本学期的排在只写学年的前面。年份以 `year_num` 为准（标签可能过时），
 * 学期 `year_num` 没写就看标签。历史学期是用户点名要的，不受体测页「不晚于本学年」的截断。
 */
internal fun matchingTermFitnessYears(years: List<FitnessYear>, termCode: String): List<FitnessYear> = years.filter { year ->
    val key = year.yearNum.trim()
    val explicitKey = fitnessYearRange.matches(key) || fitnessSingleYear.matches(key) || fitnessTermSuffix.matches(key)
    val yearLabel = if (explicitKey) key else year.name
    val labelTerm = fitnessLabelTerm(key) ?: fitnessLabelTerm(year.name)
    labelYearMatches(yearLabel, termCode) && (labelTerm == null || labelTerm == termCode.substringAfterLast('-'))
}.distinctBy { it.yearNum }.sortedBy { (fitnessLabelTerm(it.yearNum) ?: fitnessLabelTerm(it.name)) == null }

/**
 * 学期总结生成前，把本机不全的几块用 App 现成的取数接口补上：课表、考勤（整学期）、成绩、
 * 校园卡流水（整学期）、体测。[plan] 只看本地缓存、不联网；[run] 逐项去拉，每项单独超时、
 * 单独失败，拉不到的那块照旧用本机已有的（或在总结里提示去对应页面加载）。
 */
class TermDataFill(private val env: TermReportEnv, private val term: KnownTerm) {
    private val account = AccountContext.activeAccountId
    private val accountEpoch = AccountContext.switchEpoch
    private val cache = env.cache(account)
    /** 学期最后一天结束的时刻：整学期考勤要在这之后全量扫过才算全。 */
    private val termOverMillis = term.endDate.plus(1, DateTimeUnit.DAY).atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()

    private val postgraduate: Boolean
        get() = runCatching { AccountStore().activeAccount()?.accountType == AccountType.POSTGRADUATE }
            .getOrDefault(AccountContext.activeAccountType == AccountType.POSTGRADUATE)

    /** 哪几块需要补。只读本地，很快。 */
    suspend fun plan(): List<FillStep> = withContext(Dispatchers.IO) {
        val unavailable = unavailableBlocks(account, term.code)
        buildList {
            if (ScheduleCache.readCourses(cache, term.code).isNullOrEmpty()) add(FillStep(SCHEDULE, "课表"))
            val shard = AttendanceRecordStore.load(postgraduate, term.code, account)
            if (shard == null || shard.fullScanAt < termOverMillis) add(FillStep(ATTENDANCE, "考勤记录"))
            val gradeAge = cache.ageMsOfJson(GRADE_KEY)
            // 后台查成绩时见过、缓存里还没有的分（刚出的）：不管缓存新旧都重拉一次
            if (gradeAge == null || gradeAge > GRADE_TTL_MS || TermReportGrades.cacheBehind(cache, account, term.code)) add(FillStep(GRADES, "成绩"))
            if (!cardCovered()) add(FillStep(CARD, "校园卡流水"))
            if (!term.code.endsWith("-3") && termFitness(env, account, term.code) == null) add(FillStep(FITNESS, "体测"))
        }.filter { it.key !in unavailable }
    }

    private suspend fun cardCovered(): Boolean {
        if (termCardTransactions(env, account, term.code) != null) return true
        val snap = runCatching { env.cardSnapshot(account) }.getOrNull() ?: return false
        return snap.transactionsComplete && snap.rangeStart.isNotBlank() &&
            snap.rangeStart <= term.start && snap.rangeEnd >= term.end
    }

    /** 拉一项；返回完成后的状态说明。异常照常抛，由 [runStep] 统一兜。 */
    private suspend fun fetch(key: String): Pair<FillState, String> = withContext(Dispatchers.IO) {
        when (key) {
            SCHEDULE -> {
                val site = env.site(LoginType.JWXT) ?: return@withContext notLoggedIn()
                ScheduleSourceRouter.ensureCached(
                    cache, JwxtScheduleApi(site), env.manager(), term.code,
                    // 补课表期间切了账号：不把可能用新账号会话取到的结果写进旧账号缓存
                    isCurrent = { !accountChanged() },
                )
                if (accountChanged()) return@withContext switchedAccount()
                val n = ScheduleCache.readCourses(cache, term.code)?.size ?: 0
                if (n > 0) FillState.DONE to "$n 条课程" else FillState.UNAVAILABLE to "教务里这学期没有课"
            }
            ATTENDANCE -> {
                val site = env.site(LoginType.ATTENDANCE) ?: return@withContext notLoggedIn()
                val api = AttendanceApi(site)
                val t = api.getTermList().firstOrNull { it.code == term.code }
                    ?: return@withContext FillState.UNAVAILABLE to "考勤系统里没有这个学期"
                val records = api.getWaterRecords(t.bh, t.startDate.ifBlank { term.start }, t.endDate.ifBlank { term.end })
                if (accountChanged()) return@withContext switchedAccount()
                val pg = postgraduate
                AttendanceRecordStore.save(
                    pg,
                    AttendanceRecordStore.mergedShard(
                        termCode = term.code,
                        fresh = records,
                        cached = AttendanceRecordStore.load(pg, term.code, account),
                        fullScan = true,
                        now = System.currentTimeMillis(),
                    ),
                    account,
                )
                FillState.DONE to "${records.size} 条"
            }
            GRADES -> {
                val terms = fetchAllGrades(env) ?: return@withContext notLoggedIn()
                if (terms.isEmpty()) return@withContext FillState.EMPTY to "教务还没有成绩"
                if (accountChanged()) return@withContext switchedAccount()
                StoreJwappScoreCache(cache).write(terms)
                val n = terms.firstOrNull { it.termCode == term.code }?.scoreList?.size ?: 0
                if (n > 0) FillState.DONE to "这学期 $n 门" else FillState.EMPTY to "这学期成绩还没出"
            }
            CARD -> {
                val site = env.site(LoginType.CAMPUS_CARD) ?: return@withContext notLoggedIn()
                val txs = AppCampusCardSource(site).allTransactions(term.startDate, term.endDate, maxPages = 400, allowIncomplete = false)
                if (accountChanged()) return@withContext switchedAccount()
                cache.writeAs(cardKey(term.code), txs)
                FillState.DONE to "${txs.size} 笔"
            }
            FITNESS -> fetchFitness()
            else -> FillState.SKIPPED to ""
        }
    }

    /** 后台补齐期间切了账号：结果只对发起时那个账号有效。 */
    private fun accountChanged() = AccountContext.activeAccountId != account || AccountContext.switchEpoch != accountEpoch

    private fun switchedAccount() = FillState.SKIPPED to "账号已切换，本轮跳过"

    private suspend fun fetchFitness(): Pair<FillState, String> {
        if (accountChanged()) return switchedAccount()
        val site = env.site(LoginType.FITNESS) ?: return notLoggedIn()
        val api = FitnessApi(site)
        if (accountChanged()) return switchedAccount()
        val years = api.years()
        val matched = matchingTermFitnessYears(years, term.code)
        Log.i(TAG, "体测 ${term.code}：学校列表 ${years.joinToString { "${it.yearNum}/${it.name}" }}；" +
            "匹配 ${matched.joinToString { it.yearNum }.ifEmpty { "无" }}")
        var failed = false
        val picked = matched.firstNotNullOfOrNull { y ->
            if (accountChanged()) return switchedAccount()
            val score = try {
                api.score(y.yearNum)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "体测 ${y.yearNum} 成绩拉取失败：${e.javaClass.simpleName} ${e.message}")
                failed = true
                null
            }
            score?.takeIf { it.hasResults() }?.let { y to it }
        }
        if (picked == null) {
            // 网络失败 / 超时不能当成「这学年没有体测成绩」：UNAVAILABLE 会被记进
            // `unavailableStore`，这一项之后就不再重试了（成绩晚些发布也一样要能再拉）
            return if (failed) {
                FillState.FAILED to "体测成绩拉取失败，稍后重试"
            } else {
                FillState.EMPTY to "这学年暂未查到体测成绩"
            }
        }
        if (accountChanged()) return switchedAccount()
        val (year, score) = picked
        val label = year.name.takeIf { fitnessLabelMatchesTerm(it, term.code) } ?: "${term.code.substringBeforeLast('-')}学年"
        val stat = fitnessHomeStat(label, score)
        val summary = listOfNotNull(stat.value.ifBlank { null }, stat.detail?.ifBlank { null }).joinToString(" · ")
        if (summary.isNotBlank()) cache.writeAs(fitnessKey(term.code), summary)
        // 若刚好是最新的有成绩学年，顺手更新首页摘要
        if (orderedFitnessYears(years).firstOrNull()?.yearNum == year.yearNum) env.saveFitness(stat, account)
        return FillState.DONE to label
    }

    private fun notLoggedIn() = FillState.SKIPPED to "没登录或需要验证，先用本机已有的"

    /**
     * 跑一项，结果一定落到 WAITING、RUNNING 以外的一种：超时、网络错、接口改版都不往外抛，
     * 只有整体被取消（用户点了跳过、离开页面）才抛 [CancellationException]。
     */
    suspend fun runStep(step: FillStep): FillStep = try {
        val (state, note) = withTimeout(if (step.key == CARD) CARD_TIMEOUT_MS else STEP_TIMEOUT_MS) { fetch(step.key) }
        if (state == FillState.UNAVAILABLE) unavailableStore.putString(unavailableKey(account, term.code, step.key), note)
        step.copy(state = state, note = note)
    } catch (e: TimeoutCancellationException) {
        step.copy(state = FillState.FAILED, note = "超时了，先用本机已有的")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "${step.key} 补齐失败：${e.javaClass.simpleName} ${e.message}")
        step.copy(state = FillState.FAILED, note = FriendlyError.of(e, "加载${step.label}"))
    }

    companion object {
        const val SCHEDULE = "schedule"
        const val ATTENDANCE = "attendance"
        const val GRADES = "grades"
        const val CARD = "card"
        const val FITNESS = "fitness"
        val KEYS = listOf(SCHEDULE, ATTENDANCE, GRADES, CARD, FITNESS)
        /** 成绩缓存文件名，和 appJwappScoreCache 同一个。 */
        private const val GRADE_KEY = "score_all_terms"
        /** 成绩出得晚：缓存超过半天就重拉一次。 */
        private const val GRADE_TTL_MS = 12L * 60 * 60 * 1000
        private const val STEP_TIMEOUT_MS = 45_000L
        /** 整学期流水可能上百页。 */
        private const val CARD_TIMEOUT_MS = 120_000L
    }
}

/**
 * 拉全部学期的成绩（学期总结、年度总结共用）。没登录返回 null。
 * 和成绩页一样换上 xscjcx 的精确总评（等级制也有具体分），否则会把成绩页存的精确分覆盖掉。
 */
internal suspend fun fetchAllGrades(env: TermReportEnv): List<com.xjtu.toolbox.jwapp.TermScore>? {
    val site = env.site(LoginType.JWAPP) ?: return null
    val precise = runCatching { env.site(LoginType.JWXT)?.let { CjcxApi(it).getAllScores() } }
        .onFailure { if (it is CancellationException) throw it }.getOrNull()
    return JwappApi(site).getGrade().withPreciseScores(precise)
}

/**
 * 年度总结生成前补两块：整年的校园卡流水（学期之间的假期，学期总结不会去拉）、成绩。
 * 流水按「上次补到哪天」接着补：第一次拉一整年，之后只拉最近几天，合并去重。
 */
class YearDataFill(private val env: TermReportEnv, private val year: Int, private val today: LocalDate = com.xjtu.toolbox.util.todayOnCampus()) {
    private val account = AccountContext.activeAccountId
    private val accountEpoch = AccountContext.switchEpoch
    private val cache = env.cache(account)
    private val until = YearReportSchedule.until(year, today)

    suspend fun plan(): List<FillStep> = withContext(Dispatchers.IO) {
        buildList {
            val card = yearCardCache(env, account, year)
            if (card == null || card.until < until.toString()) add(FillStep(TermDataFill.CARD, "这一年的校园卡流水"))
            val gradeAge = cache.ageMsOfJson("score_all_terms")
            if (gradeAge == null || gradeAge > 12L * 60 * 60 * 1000) add(FillStep(TermDataFill.GRADES, "成绩"))
            // 「你和这些同学」要年级和学制：智慧社区档案平时就有，换包清了缓存才需要现拉
            if (env.studentYears(account) == null) add(FillStep(PROFILE, "个人档案（年级、学制）"))
            // 今年涉及的学期课表没缓存（没在课表里点开过）就去教务补；内置表还没追加的学年，学期本身也问教务
            val known = knownTermsWithHistory().map { it.code }.toSet()
            // 小学期可能问不到（研究生通常没有、教务没给）：不在表里就不强求，不然这一步每次都出现、每次白跑
            val lacking = yearTermCodes().any { code ->
                if (code !in known) !code.endsWith("-3") else ScheduleCache.readCourses(cache, code, rememberCourseNames = false) == null
            }
            if (lacking) {
                add(FillStep(TERMS, "这一年的学期和课表"))
            }
        }
    }

    private fun accountChanged() = AccountContext.activeAccountId != account || AccountContext.switchEpoch != accountEpoch

    /** 和这一年有交集的学期：去年秋季（1 月收尾）、春季、小学期，9 月以后再加今年秋季。 */
    /** 只算入学以后的（今年入学的新生没有去年的两个学期，不然这一步每次都判成缺）。 */
    private fun yearTermCodes(): List<String> {
        val enrolled = env.studentYears(account)?.grade
        return (listOf("${year - 1}-$year-1", "${year - 1}-$year-2", "${year - 1}-$year-3") +
            if (LocalDate(year, 9, 1) <= until) listOf("$year-${year + 1}-1") else emptyList())
            .filter { code -> enrolled == null || code.take(4).toInt() >= enrolled }
    }

    private suspend fun fetch(key: String): Pair<FillState, String> = withContext(Dispatchers.IO) {
        when (key) {
            TERMS -> {
                val site = env.site(LoginType.JWXT) ?: return@withContext FillState.SKIPPED to "没登录或需要验证，先用本机已有的"
                var terms = 0
                var schedules = 0
                var failed = false
                val knownCodes = knownTermsWithHistory().map { it.code }.toSet()
                for (code in yearTermCodes()) {
                    if (accountChanged()) return@withContext FillState.SKIPPED to "账号已切换，本轮跳过"
                    val known = code in knownCodes
                    // resolveTerm 问到的会记下（rememberResolved）；问不到（比如研究生没有小学期）就跳过
                    if (!known && resolveTerm(env, code) == null) continue
                    if (!known) terms++
                    if (ScheduleCache.readCourses(cache, code, rememberCourseNames = false) == null) {
                        runCatching {
                            ScheduleSourceRouter.ensureCached(cache, JwxtScheduleApi(site), env.manager(), code, isCurrent = { !accountChanged() })
                        }.onFailure { if (it is CancellationException) throw it else failed = true }
                        if (ScheduleCache.readCourses(cache, code, rememberCourseNames = false) != null) schedules++
                    }
                }
                if (accountChanged()) return@withContext FillState.SKIPPED to "账号已切换，本轮跳过"
                if (failed) return@withContext FillState.FAILED to "有学期的课表没取到，先用本机已有的"
                FillState.DONE to listOfNotNull(terms.takeIf { it > 0 }?.let { "$it 个学期" }, schedules.takeIf { it > 0 }?.let { "$it 份课表" })
                    .joinToString("、").ifBlank { "都齐了" }
            }
            TermDataFill.CARD -> {
                val site = env.site(LoginType.CAMPUS_CARD) ?: return@withContext FillState.SKIPPED to "没登录或需要验证，先用本机已有的"
                val old = yearCardCache(env, account, year)
                // 接着上次补：往前多拉一周，免得那天下午的几笔漏掉
                val start = old?.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?.minus(7, DateTimeUnit.DAY)?.coerceAtLeast(LocalDate(year, 1, 1)) ?: LocalDate(year, 1, 1)
                val fresh = AppCampusCardSource(site).allTransactions(start, until, maxPages = 800, allowIncomplete = false)
                if (accountChanged()) return@withContext FillState.SKIPPED to "账号已切换，本轮跳过"
                val merged = (old?.txs.orEmpty() + fresh).distinctBy { it.uniqueKey() }.sortedBy { it.time }
                // 记「完整覆盖到哪天」，不是查询截止日：当天还没过完，下午的消费下次还得补
                val covered = minOf(until, today.minus(1, DateTimeUnit.DAY))
                cache.writeAs(yearCardKey(year), YearCardCache(covered.toString(), merged))
                FillState.DONE to "${merged.size} 笔"
            }
            PROFILE -> {
                if (accountChanged()) return@withContext FillState.SKIPPED to "账号已切换，本轮跳过"
                val y = env.refreshStudentYears(account) ?: return@withContext FillState.SKIPPED to "没拉到，按成绩和课表推算"
                FillState.DONE to "${y.grade} 级 · ${y.schoolingYears} 年制"
            }
            TermDataFill.GRADES -> {
                val terms = fetchAllGrades(env) ?: return@withContext FillState.SKIPPED to "没登录或需要验证，先用本机已有的"
                if (terms.isEmpty()) return@withContext FillState.EMPTY to "教务还没有成绩"
                if (accountChanged()) return@withContext FillState.SKIPPED to "账号已切换，本轮跳过"
                StoreJwappScoreCache(cache).write(terms)
                val n = terms.filter { it.termCode.startsWith("${year - 1}-$year-") }.sumOf { it.scoreList.size }
                FillState.DONE to "今年出分 $n 门"
            }
            else -> FillState.SKIPPED to ""
        }
    }

    companion object {
        const val PROFILE = "profile"
        const val TERMS = "terms"

        /** 有该拉的没拉到（断网、登不上、点了跳过），生成的可能缺一大块。个人档案只是辅助推算，不算在内。 */
        fun incomplete(steps: List<FillStep>): Boolean =
            steps.any { it.key != PROFILE && !it.state.answered }
    }

    suspend fun runStep(step: FillStep): FillStep = try {
        // 学期和课表要逐个学期问教务（经 WebVPN），比单项慢
        val limit = when (step.key) { TermDataFill.CARD -> 180_000L; TERMS -> 120_000L; else -> 45_000L }
        val (state, note) = withTimeout(limit) { fetch(step.key) }
        step.copy(state = state, note = note)
    } catch (e: TimeoutCancellationException) {
        step.copy(state = FillState.FAILED, note = "超时了，先用本机已有的")
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "year ${step.key} 补齐失败：${e.javaClass.simpleName} ${e.message}")
        step.copy(state = FillState.FAILED, note = FriendlyError.of(e, "加载${step.label}"))
    }
}

/** 学期码 → 中文名：「2025-2026-2」→「2025-2026学年第二学期」。 */
fun termNameOf(code: String): String {
    val parts = code.split('-')
    if (parts.size != 3) return code
    val n = when (parts[2]) { "1" -> "一"; "2" -> "二"; "3" -> "三"; else -> parts[2] }
    return "${parts[0]}-${parts[1]}学年第${n}学期"
}

/**
 * 按学期码找学期：先看校历 / 本机记过的，没有就问教务要开学日和周数。调试版指定学期时用。
 */
suspend fun resolveTerm(env: TermReportEnv, code: String): KnownTerm? {
    knownTerms().firstOrNull { it.code == code }?.let { return it }
    return runCatching {
        withContext(Dispatchers.IO) {
            val site = env.site(LoginType.JWXT) ?: return@withContext null
            val api = JwxtScheduleApi(site)
            val start: LocalDate = api.termStartDate(code)
            val weeks = api.termWeeksOf(code) ?: if (code.endsWith("-3")) 4 else 18
            KnownTerm(code, termNameOf(code), start.toString(), start.plus(weeks * 7 - 1, DateTimeUnit.DAY).toString(), weeks)
        }
    }.getOrNull()?.also(::rememberResolved)
}
