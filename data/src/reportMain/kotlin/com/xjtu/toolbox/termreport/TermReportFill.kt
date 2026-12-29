package com.xjtu.toolbox.termreport

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.uniqueKey
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.fitness.FitnessYear
import com.xjtu.toolbox.fitness.hasResults
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.home.fitnessHomeStat
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.readStaleAs
import com.xjtu.toolbox.schedule.writeAs
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlin.time.Clock
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus

private const val TAG = "TermReportFill"

/**
 * 学期总结生成前，把本机不全的几块用 App 现成的取数接口补上：课表、考勤（整学期）、成绩、
 * 校园卡流水（整学期）、体测。[plan] 只看本地缓存、不联网；[run] 逐项去拉，每项单独超时、
 * 单独失败，拉不到的那块照旧用本机已有的（或在总结里提示去对应页面加载）。
 */
class TermDataFill(private val env: ReportFillEnv, private val term: KnownTerm) {
    private val account = env.reportAccountId
    private val accountEpoch = AccountContext.switchEpoch
    private val cache = env.cache(account)
    /** 学期最后一天结束的时刻：整学期考勤要在这之后全量扫过才算全。 */
    private val termOverMillis = term.endDate.plus(1, DateTimeUnit.DAY).atStartOfDayIn(CampusTimeZone).toEpochMilliseconds()

    /** 哪几块需要补。只读本地，很快。 */
    suspend fun plan(): List<FillStep> = withContext(env.reportDispatcher) {
        val unavailable = unavailableBlocks(account, term.code)
        buildList {
            if (ScheduleCache.readCourses(cache, term.code).isNullOrEmpty()) add(FillStep(SCHEDULE, DataStrings.current.widgetRefreshSchedule))
            val shard = AttendanceRecordStore.load(env.postgraduateAttendance, term.code, account)
            if (shard == null || shard.fullScanAt < termOverMillis) add(FillStep(ATTENDANCE, DataStrings.current.termReportFillAttendanceRecords))
            val gradeAge = cache.ageMsOfJson(GRADE_KEY)
            // 后台查成绩时见过、缓存里还没有的分（刚出的）：不管缓存新旧都重拉一次
            if (gradeAge == null || gradeAge > GRADE_TTL_MS || TermReportGrades.cacheBehind(cache, account, term.code)) add(FillStep(GRADES, DataStrings.current.appScoreTitle))
            if (!cardCovered()) add(FillStep(CARD, DataStrings.current.termReportFillCampusCardTransactions))
            if (!term.code.endsWith("-3") && termFitness(env, account, term.code) == null) add(FillStep(FITNESS, DataStrings.current.siteFitness))
        }.filter { it.key !in unavailable }
    }

    private suspend fun cardCovered(): Boolean {
        if (termCardTransactions(env, account, term.code) != null) return true
        val snap = try {
            env.cardSnapshot(account)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } ?: return false
        return snap.transactionsComplete && snap.rangeStart.isNotBlank() &&
            snap.rangeStart <= term.start && snap.rangeEnd >= term.end
    }

    /** 拉一项；返回完成后的状态说明。异常照常抛，由 [runStep] 统一兜。 */
    private suspend fun fetch(key: String): Pair<FillState, String> = withContext(env.reportDispatcher) {
        when (key) {
            SCHEDULE -> {
                if (!env.fillReportSchedule(cache, term.code) { !accountChanged() }) return@withContext notLoggedIn()
                if (accountChanged()) return@withContext switchedAccount()
                val n = ScheduleCache.readCourses(cache, term.code)?.size ?: 0
                if (n > 0) FillState.DONE to DataStrings.current.termReportFillClasses(n) else FillState.UNAVAILABLE to DataStrings.current.termReportFillNoClassesListedSemester
            }
            ATTENDANCE -> {
                val api = env.attendanceForReport() ?: return@withContext notLoggedIn()
                val t = api.getTermList().firstOrNull { it.code == term.code }
                    ?: return@withContext FillState.UNAVAILABLE to DataStrings.current.termReportFillSemesterMissingAttendanceSystem
                val records = api.getWaterRecords(t.bh, t.startDate.ifBlank { term.start }, t.endDate.ifBlank { term.end })
                if (accountChanged()) return@withContext switchedAccount()
                val pg = env.postgraduateAttendance
                AttendanceRecordStore.save(
                    pg,
                    AttendanceRecordStore.mergedShard(
                        termCode = term.code,
                        fresh = records,
                        cached = AttendanceRecordStore.load(pg, term.code, account),
                        fullScan = true,
                        now = Clock.System.now().toEpochMilliseconds(),
                    ),
                    account,
                )
                FillState.DONE to DataStrings.current.sportsQRowsCount(records.size)
            }
            GRADES -> {
                val terms = env.gradesForReport() ?: return@withContext notLoggedIn()
                if (terms.isEmpty()) return@withContext FillState.EMPTY to DataStrings.current.termReportFillNoGradesPostedYet
                if (accountChanged()) return@withContext switchedAccount()
                StoreJwappScoreCache(cache).write(terms)
                val n = terms.firstOrNull { it.termCode == term.code }?.scoreList?.size ?: 0
                if (n > 0) FillState.DONE to DataStrings.current.termReportFillCoursesSemester(n) else FillState.EMPTY to DataStrings.current.termReportFillGradesSemesterPending
            }
            CARD -> {
                val source = env.campusCardForReport() ?: return@withContext notLoggedIn()
                val txs = source.allTransactions(term.startDate, term.endDate, maxPages = 400, allowIncomplete = false)
                if (accountChanged()) return@withContext switchedAccount()
                cache.writeAs(cardKey(term.code), txs)
                FillState.DONE to DataStrings.current.termReportFillTransactions(txs.size)
            }
            FITNESS -> fetchFitness()
            else -> FillState.SKIPPED to ""
        }
    }

    /** 后台补齐期间切了账号：结果只对发起时那个账号有效。 */
    private fun accountChanged() = AccountContext.activeAccountId != account || AccountContext.switchEpoch != accountEpoch

    private fun switchedAccount() = FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime

    private suspend fun fetchFitness(): Pair<FillState, String> {
        if (accountChanged()) return switchedAccount()
        val api = env.fitnessForReport() ?: return notLoggedIn()
        if (accountChanged()) return switchedAccount()
        val years = api.years()
        val matched = matchingTermFitnessYears(years, term.code)
        Log.i(TAG, "体测 ${term.code}：学校列表 ${years.joinToString { "${it.yearNum}/${it.name}" }}；" + // l10n-ignore — 内部诊断
            DataStrings.current.termReportFillMatch(matched.joinToString { it.yearNum }.ifEmpty { DataStrings.current.optionNone }))
        var failed = false
        val picked = matched.firstNotNullOfOrNull { y ->
            if (accountChanged()) return switchedAccount()
            val score = try {
                api.score(y.yearNum)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "体测 ${y.yearNum} 成绩拉取失败：${e::class.simpleName} ${e.message}") // l10n-ignore — 内部诊断
                failed = true
                null
            }
            score?.takeIf { it.hasResults() }?.let { y to it }
        }
        if (picked == null) {
            // 网络失败 / 超时不能当成「这学年没有体测成绩」：UNAVAILABLE 会被记进
            // `unavailableStore`，这一项之后就不再重试了（成绩晚些发布也一样要能再拉）
            return if (failed) {
                FillState.FAILED to DataStrings.current.termReportFillCouldNotFetchFitnessResults
            } else {
                FillState.EMPTY to DataStrings.current.termReportFillNoFitnessResultsFoundAcademic
            }
        }
        if (accountChanged()) return switchedAccount()
        val (year, score) = picked
        val label = year.name.takeIf { fitnessLabelMatchesTerm(it, term.code) } ?: DataStrings.current.termReportFillAcademicYear(term.code.substringBeforeLast('-'))
        val stat = fitnessHomeStat(label, score)
        val summary = listOfNotNull(stat.value.ifBlank { null }, stat.detail?.ifBlank { null }).joinToString(" · ")
        if (summary.isNotBlank()) cache.writeAs(fitnessKey(term.code), summary)
        // 若刚好是最新的有成绩学年，顺手更新首页摘要
        if (orderedFitnessYears(years).firstOrNull()?.yearNum == year.yearNum) env.saveFitness(stat, account)
        return FillState.DONE to label
    }

    private fun notLoggedIn() = FillState.SKIPPED to DataStrings.current.termReportFillSignVerificationNeededUsingLocal

    /**
     * 跑一项，结果一定落到 WAITING、RUNNING 以外的一种：超时、网络错、接口改版都不往外抛，
     * 只有整体被取消（用户点了跳过、离开页面）才抛 [CancellationException]。
     */
    suspend fun runStep(step: FillStep): FillStep = try {
        val (state, note) = withTimeout(if (step.key == CARD) CARD_TIMEOUT_MS else STEP_TIMEOUT_MS) { fetch(step.key) }
        if (state == FillState.UNAVAILABLE) unavailableStore.putString(unavailableKey(account, term.code, step.key), note)
        step.copy(state = state, note = note)
    } catch (e: TimeoutCancellationException) {
        step.copy(state = FillState.FAILED, note = DataStrings.current.termReportFillTimedOutUsingLocalData)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "${step.key} 补齐失败：${e::class.simpleName} ${e.message}") // l10n-ignore — 内部诊断
        step.copy(state = FillState.FAILED, note = FriendlyError.of(e, DataStrings.current.termReportFillLoad(step.label)))
    }

    companion object {
        const val SCHEDULE = ReportFillKey.SCHEDULE
        const val ATTENDANCE = ReportFillKey.ATTENDANCE
        const val GRADES = ReportFillKey.GRADES
        const val CARD = ReportFillKey.CARD
        const val FITNESS = ReportFillKey.FITNESS
        val KEYS = ReportFillKey.KEYS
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
 * 年度总结生成前补两块：整年的校园卡流水（学期之间的假期，学期总结不会去拉）、成绩。
 * 流水按「上次补到哪天」接着补：第一次拉一整年，之后只拉最近几天，合并去重。
 */
class YearDataFill(private val env: ReportFillEnv, private val year: Int, private val today: LocalDate = com.xjtu.toolbox.util.todayOnCampus()) {
    private val account = env.reportAccountId
    private val accountEpoch = AccountContext.switchEpoch
    private val cache = env.cache(account)
    private val until = YearReportSchedule.until(year, today)

    suspend fun plan(): List<FillStep> = withContext(env.reportDispatcher) {
        buildList {
            val card = yearCardCache(env, account, year)
            if (card == null || card.until < until.toString()) add(FillStep(TermDataFill.CARD, DataStrings.current.termReportFillCampusCardTransactionsYear))
            val gradeAge = cache.ageMsOfJson("score_all_terms")
            if (gradeAge == null || gradeAge > 12L * 60 * 60 * 1000) add(FillStep(TermDataFill.GRADES, DataStrings.current.appScoreTitle))
            // 「你和这些同学」要年级和学制：智慧社区档案平时就有，换包清了缓存才需要现拉
            if (env.studentYears(account) == null) add(FillStep(PROFILE, DataStrings.current.termReportFillStudentProfileCohortProgramLength))
            // 今年涉及的学期课表没缓存（没在课表里点开过）就去教务补；内置表还没追加的学年，学期本身也问教务
            val known = env.reportTerms(history = true).map { it.code }.toSet()
            // 小学期可能问不到（研究生通常没有、教务没给）：不在表里就不强求，不然这一步每次都出现、每次白跑
            val lacking = yearTermCodes().any { code ->
                if (code !in known) !code.endsWith("-3") else ScheduleCache.readCourses(cache, code, rememberCourseNames = false) == null
            }
            if (lacking) {
                add(FillStep(TERMS, DataStrings.current.termReportFillSemestersTimetablesYear))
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

    private suspend fun fetch(key: String): Pair<FillState, String> = withContext(env.reportDispatcher) {
        when (key) {
            TERMS -> {
                if (env.scheduleForReport() == null) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillSignVerificationNeededUsingLocal
                var terms = 0
                var schedules = 0
                var failed = false
                val knownCodes = env.reportTerms(history = true).map { it.code }.toSet()
                for (code in yearTermCodes()) {
                    if (accountChanged()) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime
                    val known = code in knownCodes
                    // resolveTerm 问到的会记下（rememberResolved）；问不到（比如研究生没有小学期）就跳过
                    if (!known && resolveTerm(env, code) == null) continue
                    if (!known) terms++
                    if (ScheduleCache.readCourses(cache, code, rememberCourseNames = false) == null) {
                        runCatching {
                            env.fillReportSchedule(cache, code) { !accountChanged() }
                        }.onFailure { if (it is CancellationException) throw it else failed = true }
                        if (ScheduleCache.readCourses(cache, code, rememberCourseNames = false) != null) schedules++
                    }
                }
                if (accountChanged()) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime
                if (failed) return@withContext FillState.FAILED to DataStrings.current.termReportFillSomeTimetablesUnavailableUsingLocal
                FillState.DONE to listOfNotNull(terms.takeIf { it > 0 }?.let { DataStrings.current.termReportFillSemesters(it) }, schedules.takeIf { it > 0 }?.let { DataStrings.current.termReportFillTimetables(it) })
                    .joinToString("、").ifBlank { DataStrings.current.termReportFillAllAvailable }
            }
            TermDataFill.CARD -> {
                val source = env.campusCardForReport() ?: return@withContext FillState.SKIPPED to DataStrings.current.termReportFillSignVerificationNeededUsingLocal
                val old = yearCardCache(env, account, year)
                // 接着上次补：往前多拉一周，免得那天下午的几笔漏掉
                val start = old?.until?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    ?.minus(7, DateTimeUnit.DAY)?.coerceAtLeast(LocalDate(year, 1, 1)) ?: LocalDate(year, 1, 1)
                val fresh = source.allTransactions(start, until, maxPages = 800, allowIncomplete = false)
                if (accountChanged()) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime
                val merged = (old?.txs.orEmpty() + fresh).distinctBy { it.uniqueKey() }.sortedBy { it.time }
                // 记「完整覆盖到哪天」，不是查询截止日：当天还没过完，下午的消费下次还得补
                val covered = minOf(until, today.minus(1, DateTimeUnit.DAY))
                cache.writeAs(yearCardKey(year), YearCardCache(covered.toString(), merged))
                FillState.DONE to DataStrings.current.termReportFillTransactions(merged.size)
            }
            PROFILE -> {
                if (accountChanged()) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime
                val y = env.refreshStudentYears(account) ?: return@withContext FillState.SKIPPED to DataStrings.current.termReportFillCouldNotFetchDataEstimated
                FillState.DONE to DataStrings.current.termReportFillClassYearProgram(y.grade, y.schoolingYears)
            }
            TermDataFill.GRADES -> {
                val terms = env.gradesForReport() ?: return@withContext FillState.SKIPPED to DataStrings.current.termReportFillSignVerificationNeededUsingLocal
                if (terms.isEmpty()) return@withContext FillState.EMPTY to DataStrings.current.termReportFillNoGradesPostedYet
                if (accountChanged()) return@withContext FillState.SKIPPED to DataStrings.current.termReportFillAccountChangedSkippingTime
                StoreJwappScoreCache(cache).write(terms)
                val n = terms.filter { it.termCode.startsWith("${year - 1}-$year-") }.sumOf { it.scoreList.size }
                FillState.DONE to DataStrings.current.termReportFillGradesPostedCoursesYear(n)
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
        step.copy(state = FillState.FAILED, note = DataStrings.current.termReportFillTimedOutUsingLocalData)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "year ${step.key} 补齐失败：${e::class.simpleName} ${e.message}") // l10n-ignore — 内部诊断
        step.copy(state = FillState.FAILED, note = FriendlyError.of(e, DataStrings.current.termReportFillLoad(step.label)))
    }
}

fun termNameOf(code: String): String = reportTermName(code)

/**
 * 按学期码找学期：先看校历 / 本机记过的，没有就问教务要开学日和周数。调试版指定学期时用。
 */
suspend fun resolveTerm(env: ReportFillEnv, code: String): KnownTerm? {
    env.reportTerms(history = false).firstOrNull { it.code == code }?.let { return it }
    return runCatching {
        withContext(env.reportDispatcher) {
            val api = env.scheduleForReport() ?: return@withContext null
            val start: LocalDate = api.termStartDate(code)
            val weeks = api.termWeeksOf(code) ?: if (code.endsWith("-3")) 4 else 18
            KnownTerm(code, termNameOf(code), start.toString(), start.plus(weeks * 7 - 1, DateTimeUnit.DAY).toString(), weeks)
        }
    }.onFailure { if (it is CancellationException) throw it }.getOrNull()?.also(env::rememberReportTerm)
}
