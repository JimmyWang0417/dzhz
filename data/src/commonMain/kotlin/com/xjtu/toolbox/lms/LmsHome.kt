package com.xjtu.toolbox.lms

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.home.HomeStat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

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
