@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeWatchState
import com.xjtu.toolbox.notification.NoticeWatchRefresh
import com.xjtu.toolbox.notification.NoticeWatchSchedule
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.noticePreferences
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

/** Called before changing the account. Guest-created local tasks have a separate namespace. */
internal fun clearPhoneInbox(account: String?) {
    if (account == null) return
    InboxStore.clearAccount(account)
    com.xjtu.toolbox.notification.NoticeHandoff.forOwner(account).clear()
    LmsDeadlineCache.clear(account)
    val suffix = AccountContext.scheduleSuffix(account)
    keyValueStore("self_todos$suffix").clear()
    noticePreferences(account).clear()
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
        val source = com.xjtu.toolbox.notification.KtorNoticeSource(campusPublicClient)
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

private class InboxRefreshFailure(sources: List<String>) :
    Exception("${sources.joinToString("、")}刷新失败，请下拉重试"), UserFacingFailure

/** Owned by the signed-in composition, never used as a school refresh timestamp. */
internal class InboxFeedState {
    val lock = Mutex()
    var lmsAt: Long? = null
}

internal fun phoneInboxSource(
    account: String?, epoch: Long, lms: PhoneLms?, feeds: InboxFeedState,
    library: PhoneLibrary, expired: () -> Unit,
): PhoneInboxSource {
    val school = mobileAccounts.schoolInbox(epoch, account, silent = false) {
        refreshInboxBooking(library.source::myBooking) { library.publishBooking(it, desk = false) }
    }
    return PhoneInboxSource(account, epoch, lms, feeds, school, expired)
}

internal class PhoneInboxSource(
    private val owner: String?,
    private val epoch: Long,
    private val lms: PhoneLms?,
    private val feeds: InboxFeedState,
    private val school: InboxSource,
    private val expired: () -> Unit,
) : InboxSource by school {

    private fun current() = owner == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch

    override suspend fun refresh(account: String?) {
        if (account != owner || !current()) return
        school.refresh(account)
        refreshFeeds(manual = true)
    }

    private fun publish(write: () -> Unit) = mobileAccounts.withIdentityLock {
        if (current()) write()
    }

    suspend fun refreshMessagesOnEntry() {
        try {
            refreshFeeds(manual = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (current()) Host.notify(FriendlyError.of(e, "刷新学校消息"))
        }
    }

    // Deadlines are collected by the shared home refresh, never by a second inbox request.
    private suspend fun refreshFeeds(manual: Boolean) = feeds.lock.withLock {
        val api = lms ?: return@withLock
        if (!current()) return@withLock
        val now = Clock.System.now().toEpochMilliseconds()
        val early = manual && mobileAccounts.isSiteReady(epoch, com.xjtu.toolbox.auth.LoginType.LMS)
        if (!HomeRefreshPolicy.due(now, feeds.lmsAt, HomeRefreshPolicy.interval(HomeRefreshPolicy.LMS_MS, early))) return@withLock
        try {
            refreshMessages(api)
            if (current()) feeds.lmsAt = now
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException || e is com.xjtu.toolbox.auth.AccountSwitchedException) throw e
            if (!current()) return@withLock
            if (e is SessionExpiredFailure) expired() else throw InboxRefreshFailure(listOf("思源消息"))
        }
    }

    private suspend fun refreshMessages(api: PhoneLms) {
        val messages = api.notifications(0)
        currentCoroutineContext().ensureActive()
        if (!current()) return
        val read = mutableListOf<String>()
        val items = messages.mapNotNull { message ->
            if (message.id.isBlank() || message.timestamp <= 0) return@mapNotNull null
            val id = "lms-message:${message.id}"
            if (!message.unread) read.add(id)
            val course = message.courseId.takeIf { it > 0 }
            val activity = message.activityId?.takeIf { course != null && it > 0 }
            InboxItem(
                id = id,
                category = InboxCategories.school("思源学堂"),
                source = message.courseName.ifBlank { "思源学堂" },
                title = message.title.ifBlank { LmsNotificationGroups.of(message.type).title },
                time = message.timestamp,
                route = AppRoute.Lms(course, activity).id,
            )
        }
        publish {
            InboxStore.post(items, owner)
            InboxStore.markRead(read, owner)
        }
    }
}
