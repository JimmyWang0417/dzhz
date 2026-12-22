package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.util.nowOnCampus
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.*
import kotlinx.serialization.json.JsonObject
import kotlin.time.Clock
import kotlin.time.Instant

/** 文本和卡片来自同一次读取。宿主决定何时展示或发送。 */
data class ScheduleAgentResult(
    val text: String,
    val widget: AgentWidget? = null,
    /** Only retained by the current reviewed turn, never serialized with a widget. */
    val checkBeforeSend: (suspend () -> Unit)? = null,
)

/** Only join the account's existing course and deadline snapshots. Never fetch or update either source. */
suspend fun cachedScheduleLmsLinks(
    cache: ScheduleCacheStore,
    accountId: String,
    current: () -> Boolean,
    now: Instant = Clock.System.now(),
    loadDues: (String) -> List<LmsDue> = LmsDeadlineCache::load,
): ScheduleAgentQueries.LmsLinks? {
    suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
        if (!current()) throw StaleSessionOperation()
    }
    checkOwner()
    if (accountId.isBlank()) return null
    val courses = try {
        StoreLmsCache(cache).readCourses()
    } catch (e: Exception) {
        e.checkAgentSessionFailure()
        null
    }
    checkOwner()
    if (courses.isNullOrEmpty()) return null
    val dues = loadDues(accountId)
    checkOwner()
    val asOf = dues.maxOfOrNull { it.fetchedAt }?.takeIf { it > 0 }?.let(::agentAsOf)
    // Keep unparseable deadlines in the count, but never treat one as the earliest instant.
    val open = dues.filterNot { it.submitted }.groupBy({ it.courseId }, { lmsInstant(it.deadline) })
        .mapValues { (_, dates) -> dates.filter { it == null || it > now } }
    return ScheduleAgentQueries.LmsLinks(asOf) link@{ course ->
        if (course.isUserCreated) return@link null
        val lms = lmsCourseMatched(courses, course) ?: return@link null
        val pending = open[lms.id].orEmpty()
        buildString {
            append("思源 id ${lms.id}")
            if (pending.isNotEmpty()) {
                append("｜待交 ${pending.size}")
                pending.filterNotNull().minOrNull()?.let {
                    append("，最近 ${agentAsOf(it.toEpochMilliseconds())} 截止")
                }
            }
        }
    }
}

/** 课表与考试工具。数据来源按账号绑定；没有提供扩展信息时不额外查询。 */
class ScheduleAgentQueries(
    private val cache: ScheduleCacheStore,
    private val custom: suspend (String) -> List<CustomCourse>,
    private val readHolidays: suspend () -> Map<LocalDate, String>,
    private val changes: (String) -> List<ScheduleChangeEvent> = { emptyList() },
    private val rememberCourseNames: Boolean = false,
    private val lmsLinks: suspend () -> LmsLinks? = { null },
    private val systemCalendarNote: suspend (LocalDate, Int, String, LocalDate) -> String = { _, _, _, _ -> "" },
    private val nextTermNote: suspend (LocalDate) -> String = { "" },
    private val today: () -> LocalDate = { todayOnCampus() },
    private val loadMissing: (suspend (String?) -> String?)? = null,
) {
    class LmsLinks(val asOf: String?, val of: (CourseItem) -> String?)

    /** 课表缓存不完整时调用宿主的补查接口。考试优先查询教务默认学期，普通失败才回退到本账号的缓存。 */
    suspend fun query(
        name: String,
        args: JsonObject,
        examSource: JwxtScheduleSource? = null,
        isOnline: () -> Boolean = { true },
        isCurrent: () -> Boolean,
    ): ScheduleAgentResult {
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (!isCurrent()) throw StaleSessionOperation()
        }
        checkOwner()
        val result = when (name) {
            "get_schedule" -> schedule(args.argStr("date"), args.argStr("term"))
            "get_exam_schedule" -> {
                val live = optional { if (examSource != null && isOnline()) loadExams(examSource) else null }
                checkOwner()
                live ?: cachedExams()
            }
            else -> ScheduleAgentResult(ToolReply.notFound("tool", name))
        }
        checkOwner()
        return result
    }

    suspend fun loadExams(source: JwxtScheduleSource): ScheduleAgentResult = exams(source.examSchedule())

    private fun cachedExams(): ScheduleAgentResult {
        val term = ScheduleCache.readCurrentTerm(cache)
        val rows = term?.let { ScheduleCache.readExams(cache, it) }
        if (term == null || rows == null) {
            val error = ToolReply.failed("get_exam_schedule", if (term == null) "no_term_code" else "bad_cache")
            return ScheduleAgentResult(ToolReply.noCache(error))
        }
        val age = cache.ageMsOfJson(ScheduleCache.examsKey(term))
        val asOf = age?.let { agentAsOf(Clock.System.now().toEpochMilliseconds() - it) } ?: "unknown"
        // 和 APK 一样，过期记录只返回带时间的文字，避免卡片丢掉来源标记。
        return ScheduleAgentResult(ToolReply.stale(asOf, exams(rows).text))
    }

    private inline fun <T> optional(read: () -> T): T? = try {
        read()
    } catch (e: Exception) {
        if (e is CancellationException || e is AccountSwitchedFailure) throw e
        null
    }

    suspend fun ensureScheduleLoaded(targetTerm: String?): String? {
        val load = loadMissing ?: return null
        val term = targetTerm?.takeIf { it.isNotBlank() }
        return if (ScheduleCache.isReady(cache, term)) null else load(term)
    }

    suspend fun schedule(dateStr: String?, term: String?): ScheduleAgentResult {
        ensureScheduleLoaded(term)?.let { return ScheduleAgentResult(it) }
        var widget: ScheduleWidget? = null
        val text = render(dateStr, term?.takeIf { it.isNotBlank() }) { widget = it }
        return ScheduleAgentResult(text, widget)
    }

    private suspend fun render(dateStr: String?, requested: String?, emit: (ScheduleWidget) -> Unit): String {
        // 单次读取学期代码，避免重复打开缓存文件
        val currentTerm = ScheduleCache.readCurrentTerm(cache) ?: return ToolReply.failed("get_schedule", "no_term_code")
        val termCode = requested ?: currentTerm
        val isHistorical = termCode != currentTerm

        val cachedCourses = ScheduleCache.readCourses(cache, termCode, rememberCourseNames)
            ?: return ToolReply.failed("get_schedule", "bad_cache")
        // 合并该学期用户手动添加的日程（历史学期同样按该学期读取）
        val customCourses = optional {
            custom(termCode).map { it.toCourseItem() }
        }.orEmpty()
        val courses = cachedCourses + customCourses
        val changeNote = scheduleChangeNote(termCode, courses)

        // 指定历史学期且未指定日期：给整学期总览（"本周"对历史学期无意义）
        if (isHistorical && dateStr == null) {
            if (courses.isEmpty()) return "${termCode}学期没有课程记录。"
            emit(ScheduleWidget("${termCode}学期课表", courses))
            return buildString {
                // 一门课一周上几次、临时换过教室，都会是好几条；"共几门"按课程数，不按条数
                val courseCount = courses.map { it.courseCode.ifBlank { it.courseName } }.distinct().size
                append("${termCode}学期课表（共${courseCount}门，含手动添加${customCourses.size}）：\n")
                // 历史学期跨冬夏两套作息，只给节次不给钟点
                courses.sortedWith(compareBy({ it.dayOfWeek }, { it.startSection })).forEach {
                    append("${it.courseName}｜${weekdayZh(it.dayOfWeek)} ${it.startSection}–${it.endSection}节｜${agentWeekRange(it).trim()}｜${it.location}\n")
                }
            }.withAgentChangeNote(changeNote)
        }

        val startDate = optional { ScheduleCache.readStartDate(cache, termCode) }
            ?: return ToolReply.failed("get_schedule", "no_term_start_date")
        val holidays = optional { readHolidays() }.orEmpty()

        if (dateStr != null) {
            val targetDate = runCatching { LocalDate.parse(dateStr) }.getOrElse { return ToolReply.badFormat("date", "yyyy-MM-dd") }
            val weekNum = TermWeeks.weekOf(startDate, targetDate)
            val targetSummer = XjtuTime.isSummerTime(targetDate.month.number)
            val dayCourses = courses.filter { it.dayOfWeek == targetDate.dayOfWeek.isoDayNumber && it.isInWeek(weekNum) }
                .sortedBy { it.clockMinutes(targetSummer).first }
            val holiday = holidays[targetDate]
            val calendarNote = systemCalendarNote(targetDate, 1, termCode, startDate)
            if (dayCourses.isEmpty()) {
                return "${targetDate} 第${weekNum}周${weekdayZh(targetDate.dayOfWeek.isoDayNumber)}｜无课" +
                    (holiday?.let { "｜法定假日 $it" } ?: "") + calendarNote.takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty()
            }
            emit(ScheduleWidget("${targetDate} 第${weekNum}周${weekdayZh(targetDate.dayOfWeek.isoDayNumber)}", dayCourses))
            return buildString {
                append("${targetDate} 第${weekNum}周${weekdayZh(targetDate.dayOfWeek.isoDayNumber)}")
                holiday?.let { h ->
                    append("｜法定假日 $h")
                    if (dayCourses.any { !it.isUserCreated }) append("，教务课程停课，自建日程照常")
                }
                append("\n")
                val lms = if (isHistorical || dayCourses.all { it.isUserCreated }) null else lmsLinks()
                lms?.asOf?.let { append("lms_due_as_of: $it\n") }
                dayCourses.forEach { c ->
                    append(agentCourseLine(c, targetSummer, withTeacher = true))
                    lms?.of(c)?.let { append("｜$it") }
                    append('\n')
                }
                append(calendarNote)
            }.withAgentChangeNote(changeNote)
        } else {
            val today = today()
            val weekNum = TermWeeks.weekOf(startDate, today)
            if (weekNum <= 0) return "今天（$today）不在学期 $termCode 的教学周内。" + nextTermNote(today)
            // 每门课按它那天的日期算作息，跨月那周也不会错
            val monday = TermWeeks.dateOf(startDate, weekNum, 1)
            val weekCourses = courses.filter { it.isInWeek(weekNum) }
                .sortedWith(compareBy({ it.dayOfWeek }, {
                    it.clockMinutes(XjtuTime.isSummerTime(monday.plus(it.dayOfWeek - 1, DateTimeUnit.DAY).month.number)).first
                }))
            val calendarNote = systemCalendarNote(monday, 7, termCode, startDate)
            if (weekCourses.isEmpty()) return "第${weekNum}周没有课。" + calendarNote.takeIf { it.isNotEmpty() }?.let { "\n$it" }.orEmpty()
            emit(ScheduleWidget("第${weekNum}周课表", weekCourses))
            val lms = if (weekCourses.all { it.isUserCreated }) null else lmsLinks()
            return buildString {
                append("第${weekNum}周（${monday} 至 ${monday.plus(6, DateTimeUnit.DAY)}，今天 $today ${weekdayZh(today.dayOfWeek.isoDayNumber)}）：\n")
                lms?.asOf?.let { append("lms_due_as_of: $it\n") }
                appendWeekCourses(weekCourses, monday, today, holidays, lms)
                append(calendarNote)
            }.withAgentChangeNote(changeNote)
        }
    }

    /**
     * 教务的调停课记录（课表已按它合并过），只提这次列出的课相关的；报太多反而像凑数，
     * 取最后 3 条（记录按申请时间排）。
     */
    private fun scheduleChangeNote(termCode: String, courses: List<CourseItem>): String? {
        val codes = courses.map { it.courseCode }.toSet()
        val relevant = changes(termCode)
            .filter { it.courseCode.isBlank() || it.courseCode in codes }
            .takeLast(3)
        if (relevant.isEmpty()) return null
        return "调课记录：" + relevant.joinToString("；") { "${it.courseName}${it.describe()}" }
    }

    /** 一周的课按天分段，标出今天；法定假日停课、思源配对附在行尾。 */
    private fun StringBuilder.appendWeekCourses(
        weekCourses: List<CourseItem>,
        monday: LocalDate,
        today: LocalDate,
        holidays: Map<LocalDate, String>,
        lms: LmsLinks?,
    ) {
        var lastDay = 0
        weekCourses.forEach { c ->
            val day = monday.plus(c.dayOfWeek - 1, DateTimeUnit.DAY)
            if (c.dayOfWeek != lastDay) {
                lastDay = c.dayOfWeek
                append("${weekdayZh(c.dayOfWeek)} $day" + (if (day == today) "（今天）" else "") + "\n")
            }
            append(agentCourseLine(c, XjtuTime.isSummerTime(day.month.number)))
            if (!c.isUserCreated) holidays[day]?.let { append("｜停课（$it）") }
            lms?.of(c)?.let { append("｜$it") }
            append('\n')
        }
    }

    /** 考试按日期排，分未考、已考（今天的考完结束时刻才算已考）、日期认不出。 */
    fun exams(exams: List<ExamItem>, now: LocalDateTime = nowOnCampus()): ScheduleAgentResult {
        if (exams.isEmpty()) return ScheduleAgentResult(ToolReply.empty("exams"))
        val cd = ExamCountdown
        val groups = exams.sortedWith(compareBy({ cd.parseDate(it.examDate) ?: kotlinx.datetime.LocalDate(9999, 1, 1) }, { it.examTime }))
            .groupBy { e ->
                when (cd.phaseOf(e, now)) {
                    ExamCountdown.ExamPhase.ENDED -> "已考"
                    ExamCountdown.ExamPhase.UNDATED -> "日期不明"
                    else -> "未考"
                }
            }
        val text = buildString {
            append("考试安排（${exams.size}场，今天 ${now.date}）\n")
            listOf("未考", "已考", "日期不明").forEach { g ->
                val list = groups[g] ?: return@forEach
                append("$g（${list.size}）：\n")
                list.forEach { e -> append("${e.courseName}｜${e.examDate} ${e.examTime}｜${e.location}｜座位 ${e.seatNumber.ifBlank { "待定" }}\n") }
            }
        }
        return ScheduleAgentResult(text, ExamWidget(exams))
    }
}
