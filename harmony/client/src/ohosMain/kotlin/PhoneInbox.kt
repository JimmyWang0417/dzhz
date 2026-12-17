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
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NoticeRuleStore
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

/** Called before changing the account. Guest-created local tasks have a separate namespace. */
internal fun clearPhoneInbox(account: String?) {
    if (account == null) return
    InboxStore.clearAccount(account)
    val suffix = AccountContext.suffixFor(account)
    keyValueStore("self_todos$suffix").clear()
    keyValueStore("notification_sources$suffix").clear()
}

private class InboxRefreshFailure(sources: List<String>) :
    Exception("${sources.joinToString("、")}刷新失败，请下拉重试"), UserFacingFailure

/** Owned by the signed-in composition, never used as a school refresh timestamp. */
internal class InboxFeedState {
    val lock = Mutex()
    var noticesAt: Long? = null
    var lmsAt: Long? = null
}

/** The shared screen handles local tasks, read state, filtering, swipe actions and undo. */
@Composable
internal fun PhoneInbox(
    lms: PhoneLms?,
    feeds: InboxFeedState,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    account: String?,
    epoch: Long,
    termStart: LocalDate?,
    isCurrent: () -> Boolean,
) {
    val expiry = LocalAuthExpiry.current
    val expired = rememberUpdatedState { expiry.onAuthExpired(AppRoute.Lms(), onBack) }
    val source = remember(account, epoch, lms, feeds) {
        PhoneInboxSource(account, epoch, lms, feeds, mobileAccounts.schoolInbox(epoch, account, silent = false)) { expired.value() }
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
    private val notices = PhoneNotices()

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
                val noticeTtl = HomeRefreshPolicy.interval(HomeRefreshPolicy.NOTICES_MS, manual)
                val earlyLms = manual && mobileAccounts.isSiteReady(epoch, com.xjtu.toolbox.auth.LoginType.LMS)
                val lmsTtl = HomeRefreshPolicy.interval(HomeRefreshPolicy.LMS_MS, earlyLms)
                val notices = if (HomeRefreshPolicy.due(now, feeds.noticesAt, noticeTtl)) {
                    async { attempt("校园通知") { refreshNotices() } }
                } else null
                val learning = if (lms != null && HomeRefreshPolicy.due(now, feeds.lmsAt, lmsTtl)) {
                    listOf(
                        async { attempt("思源待办") { refreshTodos(lms) } },
                        async { attempt("思源消息") { refreshMessages(lms) } },
                    )
                } else emptyList()
                val noticeFailure = notices?.await()
                val lmsFailures = learning.awaitAll().filterNotNull()
                if (notices != null && noticeFailure == null) feeds.noticesAt = now
                if (learning.isNotEmpty() && lmsFailures.isEmpty()) feeds.lmsAt = now
                listOfNotNull(noticeFailure) + lmsFailures
            }
        } catch (e: Exception) {
            if (e !is SessionExpiredFailure) throw e
            if (current()) expired()
            return@withLock
        }
        if (!current()) return@withLock
        if (failed.isNotEmpty()) throw InboxRefreshFailure(failed)
    }

    private suspend fun refreshNotices() {
        // Mirror NotificationViewModel's selected feeds and per-site title rules.
        val prefs = keyValueStore("notification_sources" + AccountContext.suffixFor(owner))
        val names = prefs.getStringSet("sources").orEmpty()
        val feeds = NotificationSource.entries.filter { it.name in names }.ifEmpty { listOf(NotificationSource.JWC) }
        val rules = NoticeRuleStore(prefs).load()
        val page = notices.merged(feeds, 1)
        if (!current()) return
        val items = page.items.filter { rules[it.source]?.accepts(it.title) != false }.map(OwnInbox::notice)
        publish { InboxStore.post(items, owner) }
        check(page.skipped.isEmpty())
    }

    private suspend fun refreshTodos(api: PhoneLms) {
        val todos = api.todos()
        val now = Clock.System.now().toEpochMilliseconds()
        val due = todos.filter { it.type == "homework" || it.type == "exam" }.map { todo ->
            require(todo.id > 0 && todo.courseId > 0 && todo.title.isNotBlank())
            LmsDue(
                courseId = todo.courseId,
                courseName = todo.courseName,
                activityId = todo.id,
                title = todo.title,
                deadline = todo.endTime?.let(::lmsInstant)?.toString().orEmpty(),
                fetchedAt = now,
                exam = todo.type == "exam",
            )
        }
        publish { InboxStore.setTodos(InboxCategories.LMS, OwnInbox.lmsTodos(due), owner) }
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
