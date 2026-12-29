package com.xjtu.toolbox.lms

import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock

internal suspend fun collectLmsDeadlines(
    account: String,
    fetch: suspend () -> List<LmsTodo>,
    publish: (() -> Unit) -> Unit,
    isCurrent: () -> Boolean,
): List<LmsDue> {
    if (!isCurrent()) return emptyList()
    val todos = fetch()
    val caller = currentCoroutineContext()
    caller.ensureActive()
    if (!isCurrent()) return emptyList()
    val items = LmsDeadlineCache.merge(todos, LmsDeadlineCache.load(account), Clock.System.now())
    publish {
        caller.ensureActive()
        if (isCurrent()) publishLmsDeadlines(items, account)
    }
    return if (isCurrent()) items.filterNot { it.exam } else emptyList()
}

/** Call inside the account publication guard, after a successful todo response. */
internal fun publishLmsDeadlines(items: List<LmsDue>, account: String) {
    val merged = LmsDeadlineCache.save(items, account) ?: return
    runCatching {
        InboxStore.setTodos(InboxCategories.LMS, OwnInbox.lmsTodos(merged), account.ifEmpty { null })
    }.onFailure { Log.w("LmsDueStore", "Failed to update LMS todo inbox", it) }
}

/** Caller owns the current account's identity lock. A quiz may share the same activity id. */
internal fun confirmLmsHomework(account: String, courseId: Int, activityId: Int) {
    val item = LmsDeadlineCache.find(account, courseId, activityId, exam = false) ?: return
    val now = Clock.System.now().toEpochMilliseconds()
    if (item.submitted || item.fetchedAt > now) return
    val confirmed = item.copy(
        submitted = true,
        fetchedAt = maxOf(now, item.fetchedAt + 1),
        deadlineConfirmedAt = item.deadlineConfirmedAt ?: item.fetchedAt.takeIf {
            item.deadlineNotificationAt == null && lmsInstant(item.deadline) != null
        },
    )
    publishLmsDeadlines(listOf(confirmed), account)
}
