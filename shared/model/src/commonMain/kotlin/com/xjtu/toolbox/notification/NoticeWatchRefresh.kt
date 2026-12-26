package com.xjtu.toolbox.notification

import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

data class NoticeWatchResult(
    val titles: List<String>,
    val newestTitle: String?,
    val newCount: Int,
    val usedCache: Boolean,
)

/** Shared by the foreground and scheduled callers. Only published batches advance the cursor. */
class NoticeWatchRefresh(
    private val state: NoticeWatchState,
    private val lastSync: () -> Long,
    private val titles: () -> List<String> = state::cachedTitles,
    private val saveSync: (Long) -> Unit,
    private val saveTitles: (List<String>) -> Unit = state::saveTitles,
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val cardRevision: (() -> String)? = null,
) {
    private val lock = Mutex()

    suspend fun refresh(
        force: Boolean,
        publishIfCurrent: (() -> Unit) -> Unit,
        post: (List<Notification>) -> Unit,
        published: suspend (NoticeWatchState.Poll?, Boolean) -> Unit = { _, _ -> },
        onFailure: (NotificationSource, Throwable) -> Unit = { _, _ -> },
        read: suspend (NotificationSource) -> NotificationPage,
    ): NoticeWatchResult = lock.withLock {
        val selected = state.sources()
        val enabled = state.enabled
        val keywords = state.keywords()
        val multi = selected.size > 1
        val time = now()
        val last = lastSync()
        val cached = titles()
        fun fallback(): NoticeWatchResult {
            val available = if (state.sources() == selected) titles() else emptyList()
            return NoticeWatchResult(available, available.firstOrNull(), 0, true)
        }
        if (selected.isNotEmpty() && !force && last > 0 && time - last < HomeRefreshPolicy.NOTICES_MS &&
            cached.isNotEmpty()) return@withLock fallback()
        val poll = if (selected.isEmpty()) null else state.pollPages(selected, todayOnCampus(), onFailure) {
            currentCoroutineContext().ensureActive()
            read(it)
        } ?: return@withLock fallback()
        val top = poll?.items.orEmpty().take(3).map { formatTitle(it, multi) }
        val context = currentCoroutineContext()
        context.ensureActive()
        var applied = false
        publishIfCurrent commit@{
            context.ensureActive()
            // A job in another process may have committed while this caller was online.
            // The platform reloads the snapshot under its commit lock before invoking this block.
            if (lastSync() != last || state.enabled != enabled || state.sources() != selected ||
                state.keywords() != keywords) return@commit
            if (poll != null) {
                post(poll.fresh)
                context.ensureActive()
                state.commit(poll)
            }
            cardRevision?.let { revision ->
                state.saveCard(NoticeCard(NoticeCard.entries(poll?.items.orEmpty(), multi), time, selected, revision()))
            }
            saveTitles(top)
            if (poll != null) saveSync(time)
            applied = true
        }
        if (!applied) return@withLock fallback()
        published(poll, multi)
        NoticeWatchResult(top, poll?.items?.firstOrNull()?.title, poll?.fresh?.size ?: 0, false)
    }

    companion object {
        fun formatTitle(item: Notification, multi: Boolean): String =
            if (multi) sourcePrefix(item.source) + item.title else item.title

        internal fun sourcePrefix(source: NotificationSource): String = "${source.displayName} · "
    }
}
