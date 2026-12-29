package com.xjtu.toolbox.lms

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import com.xjtu.toolbox.home.HomeLine
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.CampusTimeZone
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

internal const val LMS_HOME_TILE_LINES = 8

/** 单门课或待办失败不影响其他课。失效的会话不能继续发请求或发布摘要。 */
private suspend fun <T> optionalRead(read: suspend () -> T): T? = try {
    read()
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure ||
        e is CampusAuthenticationBlocked || e is SiteAuthenticationDeferred
    ) throw e
    null
}

suspend fun loadLmsHome(
    courses: suspend () -> List<LmsCourseSummary>,
    activities: suspend (Int) -> List<LmsActivity>,
    isCurrent: () -> Boolean,
    collectDeadlines: suspend () -> Unit,
): HomeStat? {
    suspend fun current(): Boolean {
        currentCoroutineContext().ensureActive()
        return isCurrent()
    }
    if (!current()) return null
    val inTerm = newestTermCourses(courses())
    if (inTerm.isEmpty()) return null
    var failed = 0
    val perCourse = inTerm.map { course ->
        if (!current()) return null
        val items = optionalRead { activities(course.id) }
        if (items == null) failed++
        course to items.orEmpty()
    }
    if (!current()) return null
    // 待办是独立请求，即使所有活动都失败也要尝试，不让其中一路的问题阻断另一路。
    val deadlinesOk = optionalRead { collectDeadlines() } != null
    if (!current()) return null
    // null 表示没有课程，会清除旧缓存。全失败必须走异常路径保留上一份摘要。
    val strings = DataStrings.current
    check(failed < inTerm.size) { strings.lmsHomeAllCoursesFailed }
    if (failed == 0 && deadlinesOk) return lmsHomeSummary(perCourse)
    val notice = when {
        failed > 0 && !deadlinesOk -> strings.lmsHomeNoticeCoursesAndTodosIncomplete
        failed > 0 -> strings.lmsHomeNoticePartialCourses
        else -> strings.lmsHomeNoticeTodosUnsynced
    }
    return lmsHomeSummary(perCourse, complete = false, notice = notice).copy(needsRetry = true)
}

/**
 * 网络和离线共用活动选择、排序和链接：大字是最新一条的标题，小字是课程和截止时间。
 * 部分课程未缓存时不能断言没有作业。
 *
 * 不看 `published`：活动列表接口返回的本就是学生可见的内容，而该字段在**列表**响应里常常缺失
 * （详情接口才有），按它筛会把所有活动都滤没。
 */
fun lmsHomeSummary(
    perCourse: List<Pair<LmsCourseSummary, List<LmsActivity>>>,
    complete: Boolean = true,
    now: Instant = Clock.System.now(),
    notice: String? = null,
): HomeStat {
    val strings = DataStrings.current
    val inTerm = perCourse.map { it.first }
    val wanted = setOf(LmsActivityType.HOMEWORK, LmsActivityType.MATERIAL)
    val all = perCourse.flatMap { (c, acts) -> acts.map { Triple(c.id, c.name, it) } }
    val acts = all.filter { it.third.type in wanted }
    if (acts.isEmpty()) {
        return HomeStat(
            strings.lmsHomeCoursesCount(inTerm.size),
            notice ?: if (complete) strings.lmsHomeEmptyTerm else strings.lmsHomePartialCached,
            inTerm.take(LMS_HOME_TILE_LINES).map { HomeLine(it.name, "app:${AppRoute.Lms(it.id).id}") },
        )
    }
    // 部分作业既没有 updated_at 也没有 created_at，逐级退到截止、结束、开始时间，否则永远排在最后
    val latest = acts.sortedByDescending { (_, _, a) ->
        a.updatedAt.ifBlank { a.createdAt }
            .ifBlank { a.deadline.orEmpty() }
            .ifBlank { a.endTime.orEmpty() }
            .ifBlank { a.startTime.orEmpty() }
    }.take(LMS_HOME_TILE_LINES)
    val (_, course, newest) = latest[0]
    val homework = newest.type == LmsActivityType.HOMEWORK
    val untitled = strings.lmsHomeUntitled
    return HomeStat(
        newest.title.ifBlank { untitled },
        // 提示放在课程名前，重算截止时间时仍保留它。
        (notice?.let { "$it｜" } ?: "") + shortCourse(course, strings) + if (homework) "" else "$SEPARATOR${strings.lmsHomeMaterialLabel}",
        latest.map { t -> HomeLine("${t.second.take(6)} · ${t.third.title.ifBlank { untitled }}", "app:${AppRoute.Lms(t.first, t.third.id).id}") },
        // 资料的结束时间不是截止
        dueAt = if (homework) newest.deadlineInstant()?.toEpochMilliseconds() else null,
    ).withLmsDue(now)
}

/** 按 [now] 重写小字里的截止时间：「数学物理方法 · 周日 23:59 截止」，过了就写「已截止」。没有截止的原样返回。 */
fun HomeStat.withLmsDue(now: Instant = Clock.System.now()): HomeStat {
    val due = Instant.fromEpochMilliseconds(dueAt ?: return this)
    val strings = DataStrings.current
    val course = detail.orEmpty().substringBefore(SEPARATOR)
    val text = if (due <= now) strings.lmsHomeOverdue else strings.lmsHomeDueAt(dueLabel(due, now))
    return copy(detail = course + SEPARATOR + text)
}

/** 仅在读取时标记旧数据，不能把旧摘要写回去延长它的有效期。 */
fun unavailableLmsHome(cached: HomeStat?, lastUpdate: Instant?): HomeStat {
    val strings = DataStrings.current
    if (cached == null) return HomeStat(strings.lmsHomeSyncFailedTitle, strings.lmsHomePullToRetry)
    val time = lastUpdate?.toLocalDateTime(CampusTimeZone)
    val stamp = if (time == null) strings.lmsHomeLastData else
        "${time.month.ordinal + 1}/${time.day} ${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"
    return cached.copy(detail = strings.lmsHomeSyncFailedStamp(stamp), dueAt = null)
}

private const val SEPARATOR = " · "

/** 小字里的课程名最多这么多字，给后面的截止时间留位置；格子更窄时由卡面接着截课程名。 */
private const val COURSE_MAX_CHARS = 10

/** 课程名里自带的分隔符换掉、空名补上，[withLmsDue] 才总能把课程名和截止时间分开。 */
private fun shortCourse(name: String, strings: com.xjtu.toolbox.data.l10n.DataStringsTable = DataStrings.current): String {
    val plain = name.trim().replace(SEPARATOR, " ").ifBlank { strings.lmsHomeUntitledCourse }
    return if (plain.length <= COURSE_MAX_CHARS) plain else plain.take(COURSE_MAX_CHARS - 1) + "…"
}

/**
 * 选出"最新学期"的全部课程。
 *
 * 认不出学期的课（`academic_year` / `semester` 为 null）不参与，也不会被当成最新；
 * 一门都认不出时退化成不筛——宁可多查几门，也别让待办空着。
 */
fun newestTermCourses(courses: List<LmsCourseSummary>): List<LmsCourseSummary> {
    fun order(c: LmsCourseSummary) = lmsTermOrder(c.semester.code, c.academicYear.code)
    val newest = courses.mapNotNull(::order).maxOrNull() ?: return courses
    return courses.filter { order(it) == newest }
}

/**
 * 思源学期排序键：`2026-1` → `202601`，越大越新；认不出返回 null。
 *
 * 为什么不用 `academicYear.sort` + `semester.sort`：实测 `academic_year.sort` 恒为 0
 * （字段在，值不区分学年），退化后只剩 `semester.sort`，而它的顺序是**越旧越大**
 * （2025-1=5 > 2025-2=4 > 2026-1=1），于是"最新学期"恰好选中一年前那个。
 * `semester.name` / `real_name` 实测全是 null，`code` 是唯一单调可比的锚点。
 */
fun lmsTermOrder(semesterCode: String?, academicYearCode: String?): Int? {
    val year = semesterCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: academicYearCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: return null
    val term = semesterCode?.substringAfter('-', "")?.trim()?.toIntOrNull() ?: 0
    return year * 100 + term
}
