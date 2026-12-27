package com.xjtu.toolbox.lms

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

private const val EXPIRING = "homework_expiring"

private fun LmsNotification.deadlineKey(): Pair<Int, Int>? {
    val activity = activityId ?: return null
    if (type != EXPIRING || courseId <= 0 || activity <= 0) return null
    if (activityType != LmsActivityType.HOMEWORK && activityType != LmsActivityType.UNKNOWN) return null
    return courseId to activity
}

fun LmsNotification.isCompletedDeadline(completed: Set<Pair<Int, Int>>): Boolean =
    deadlineKey()?.let { it in completed } == true

/**
 * 只查询本轮候选的课程，不复用跨账号或旧学期的缓存。消息翻页可能涉及很多课程，
 * 限制补查耗时和课程数，查不到的保留提醒。返回值只供当前账号的这轮刷新使用。
 */
suspend fun completedLmsHomework(
    notifications: List<LmsNotification>,
    homework: List<Pair<Int, Int>> = emptyList(),
    isCurrent: () -> Boolean = { true },
    lookup: suspend (Int) -> Set<Int>,
): Set<Pair<Int, Int>> {
    val candidates = homework.filterTo(linkedSetOf()) { (course, id) -> course > 0 && id > 0 }
    notifications.mapNotNullTo(candidates) { it.deadlineKey() }
    if (candidates.isEmpty()) return emptySet()
    val completed = mutableSetOf<Pair<Int, Int>>()
    withTimeoutOrNull(5_000L) {
        for ((course, keys) in candidates.groupBy { it.first }.entries.take(8)) {
            currentCoroutineContext().ensureActive()
            if (!isCurrent()) return@withTimeoutOrNull
            val submitted = try {
                lookup(course)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                if (failure is AccountSwitchedFailure) throw failure
                if (failure is CampusAuthenticationBlocked) break
                continue
            }
            currentCoroutineContext().ensureActive()
            keys.filterTo(completed) { it.second in submitted }
        }
    }
    currentCoroutineContext().ensureActive()
    return if (isCurrent()) completed else emptySet()
}
