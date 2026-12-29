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
