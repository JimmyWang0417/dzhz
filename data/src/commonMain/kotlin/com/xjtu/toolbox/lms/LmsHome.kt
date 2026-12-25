package com.xjtu.toolbox.lms

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.home.HomeLine
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.nav.AppRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal const val LMS_HOME_TILE_LINES = 8

/** 单门课或待办失败不影响其他课。失效的会话不能继续发请求或发布摘要。 */
private suspend fun <T> optionalRead(read: suspend () -> T): T? = try {
    read()
} catch (e: Exception) {
    currentCoroutineContext().ensureActive()
    if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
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
    val perCourse = inTerm.map { course ->
        if (!current()) return null
        course to optionalRead { activities(course.id) }.orEmpty()
    }
    if (!current()) return null
    optionalRead { collectDeadlines() }
    if (!current()) return null
    return lmsHomeSummary(perCourse)
}

/** 网络和离线共用活动选择、排序和链接。部分课程未缓存时不能断言没有作业。 */
fun lmsHomeSummary(
    perCourse: List<Pair<LmsCourseSummary, List<LmsActivity>>>,
    complete: Boolean = true,
): HomeStat {
    val inTerm = perCourse.map { it.first }
    val wanted = setOf(LmsActivityType.HOMEWORK, LmsActivityType.MATERIAL)
    val all = perCourse.flatMap { (c, acts) -> acts.map { Triple(c.id, c.name, it) } }
    val acts = all.filter { it.third.type in wanted }
    if (acts.isEmpty()) {
        return HomeStat(
            "${inTerm.size} 门课程",
            if (complete) "本学期暂无作业或资料" else "部分课程活动未缓存",
            inTerm.take(LMS_HOME_TILE_LINES).map { HomeLine(it.name, "app:${AppRoute.Lms(it.id).id}") },
        )
    }
    val latest = acts.sortedByDescending { (_, _, a) ->
        a.updatedAt.ifBlank { a.createdAt }
            .ifBlank { a.deadline.orEmpty() }
            .ifBlank { a.endTime.orEmpty() }
            .ifBlank { a.startTime.orEmpty() }
    }.take(LMS_HOME_TILE_LINES)
    fun label(triple: Triple<Int, String, LmsActivity>): String {
        val (_, course, a) = triple
        val kind = if (a.type == LmsActivityType.HOMEWORK) "作业" else "资料"
        return "$kind · ${a.title.ifBlank { course }.take(14)}"
    }
    return HomeStat(
        label(latest[0]),
        latest.getOrNull(1)?.let(::label),
        latest.map { t -> HomeLine("${t.second.take(6)} · ${t.third.title.ifBlank { "未命名" }}", "app:${AppRoute.Lms(t.first, t.third.id).id}") },
    )
}
