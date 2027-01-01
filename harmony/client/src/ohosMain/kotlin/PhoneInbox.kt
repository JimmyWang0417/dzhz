@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.NoticeWatchRefresh
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.noticePreferences
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot

/** Called before changing the account. Guest-created local tasks have a separate namespace. */
internal fun clearPhoneInbox(account: String?) {
    if (account == null) return
    val cleanup = com.xjtu.toolbox.account.AccountCleanup()
    cleanup.step { localReminderReceipts(account).erasePartition() }
    cleanup.step { com.xjtu.toolbox.notification.CommunityWatch().clearAccount(account) }
    cleanup.step { InboxStore.clearAccount(account) }
    cleanup.step { com.xjtu.toolbox.notification.NoticeHandoff.forOwner(account).clear() }
    cleanup.step { LmsDeadlineCache.clear(account) }
    val suffix = AccountContext.scheduleSuffix(account)
    cleanup.step { keyValueStore("self_todos$suffix").erasePartition() }
    cleanup.step { noticePreferences(account).erasePartition() }
    cleanup.finish()
}

/** The shared watcher owns refresh intervals, source selection and deduplication. */
internal object NoticeWatchBinding {
    private val prefs by lazy { keyValueStore(NoticeWatchState.PREFS) }
    val state by lazy { NoticeWatchState(prefs) }
    val enabled get() = state.enabled
    fun cached() = state.cachedTitles()
    private fun lastSync() = prefs.getString("last_sync_at")?.toLongOrNull() ?: 0L
    fun plan() = prefs.withFreshSnapshot { NoticeWatchSchedule.plan(state, ::lastSync) }
    private val watcher by lazy {
        NoticeWatchRefresh(
            state, lastSync = ::lastSync, cardRevision = { kotlin.uuid.Uuid.random().toString() },
            saveSync = { prefs.putString("last_sync_at", it.toString()) },
        )
    }

    suspend fun refresh(
        owner: String?, current: () -> Boolean, notifications: NoticeDelivery?, force: Boolean = false,
        background: ((List<Notification>) -> Unit)? = null,
    ): com.xjtu.toolbox.notification.NoticeWatchResult {
        val source = com.xjtu.toolbox.notification.AppNoticeSource(
            com.xjtu.toolbox.notification.NotificationApi(
                com.xjtu.toolbox.notification.KtorNoticePages(campusPublicClient),
            ),
        )
        val selection = prefs.withFreshSnapshot {
            if (background != null && (!current() || !NoticeWatchSchedule.enabled(state))) null
            else state.sources() to state.keywords()
        } ?: return com.xjtu.toolbox.notification.NoticeWatchResult(emptyList(), null, 0, true)
        fun commit(write: () -> Unit) = prefs.withFreshSnapshot { if (current()) write() }
        return watcher.refresh(
            force = force,
            publishIfCurrent = { write ->
                if (background == null) mobileAccounts.withIdentityLock { commit(write) } else commit(write)
            },
            post = { fresh -> if (owner != null) InboxStore.post(fresh.map(OwnInbox::notice), owner) },
            published = { poll, _ ->
                if (background == null) Host.post("updateForms", "NoticeCard")
                if (current() && enabled && poll != null) {
                    if (background == null) notifications?.publish(poll.toPush)
                    else prefs.withFreshSnapshot {
                        if (current() && NoticeWatchSchedule.enabled(state) &&
                            state.sources() == selection.first && state.keywords() == selection.second
                        ) background(poll.toPush)
                    }
                }
            },
        ) { source.page(it, 1) }
    }
}
