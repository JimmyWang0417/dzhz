package com.xjtu.toolbox.harmony

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.UserFacingFailure
import com.xjtu.toolbox.home.HomeRefreshPolicy
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.collectLmsDeadlines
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
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

/** Called before changing the account. Guest-created local tasks have a separate namespace. */
internal fun clearPhoneInbox(account: String?) {
    if (account == null) return
    InboxStore.clearAccount(account)
    com.xjtu.toolbox.notification.NoticeHandoff.forOwner(account).clear()
    LmsDeadlineCache.clear(account)
    val suffix = AccountContext.suffixFor(account)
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
            state, lastSync = ::lastSync,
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

/** The shared screen handles local tasks, read state, filtering, swipe actions and undo. */
@Composable
internal fun PhoneInbox(
    lms: PhoneLms?,
    feeds: InboxFeedState,
    library: PhoneLibrary,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    account: String?,
    epoch: Long,
    termStart: LocalDate?,
    isCurrent: () -> Boolean,
) {
    val expiry = LocalAuthExpiry.current
    val expired = rememberUpdatedState { expiry.onAuthExpired(AppRoute.Lms(), onBack) }
    val source = remember(account, epoch, lms, feeds, library) {
        val school = mobileAccounts.schoolInbox(epoch, account, silent = false) {
            refreshInboxBooking(library.source::myBooking) { library.publishBooking(it, desk = false) }
        }
        PhoneInboxSource(account, epoch, lms, feeds, school) { expired.value() }
    }
    LaunchedEffect(source) {
        try {
            // Supplemental feeds must never advance the portal's refresh timestamp or prompt for MFA.
            source.refreshFeeds(manual = false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isCurrent()) Host.notify(FriendlyError.of(e, "刷新学校消息"))
        }
    }
    key(account, epoch) {
        com.xjtu.toolbox.main.MobileInboxPage(
            source = source,
            account = account,
            termStart = termStart,
            onBack = onBack,
            open = onNavigate,
            isCurrent = isCurrent,
        )
    }
}

private class PhoneInboxSource(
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

    suspend fun refreshFeeds(manual: Boolean) = feeds.lock.withLock {
        if (!current()) return@withLock
        suspend fun attempt(label: String, load: suspend () -> Unit): String? = try {
            load()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is CancellationException || e is SessionExpiredFailure || e is com.xjtu.toolbox.auth.AccountSwitchedException) throw e
            label
        }

        val failed = try {
            coroutineScope {
                val now = Clock.System.now().toEpochMilliseconds()
                val earlyLms = manual && mobileAccounts.isSiteReady(epoch, com.xjtu.toolbox.auth.LoginType.LMS)
                val lmsTtl = HomeRefreshPolicy.interval(HomeRefreshPolicy.LMS_MS, earlyLms)
                val learning = if (lms != null && HomeRefreshPolicy.due(now, feeds.lmsAt, lmsTtl)) {
                    listOf(
                        async { attempt("思源待办") { refreshTodos(lms) } },
                        async { attempt("思源消息") { refreshMessages(lms) } },
                    )
                } else emptyList()
                val lmsFailures = learning.awaitAll().filterNotNull()
                if (learning.isNotEmpty() && lmsFailures.isEmpty()) feeds.lmsAt = now
                lmsFailures
            }
        } catch (e: Exception) {
            if (e !is SessionExpiredFailure) throw e
            if (current()) expired()
            return@withLock
        }
        if (!current()) return@withLock
        if (failed.isNotEmpty()) throw InboxRefreshFailure(failed)
    }

    private suspend fun refreshTodos(api: PhoneLms) {
        val account = owner ?: return
        collectLmsDeadlines(account, api::todos, ::publish) { mobileAccounts.ownsSession(epoch, account) }
    }

    private suspend fun refreshMessages(api: PhoneLms) {
        val messages = api.notifications(0)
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
