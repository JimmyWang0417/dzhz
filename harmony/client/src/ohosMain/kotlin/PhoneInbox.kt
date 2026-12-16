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
import com.xjtu.toolbox.inbox.*
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.notification.NoticeRuleStore
import com.xjtu.toolbox.notification.NotificationSource
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

private const val INBOX_REFRESH_MS = 15 * 60_000L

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

/** The shared screen handles local tasks, read state, filtering, swipe actions and undo. */
@Composable
internal fun PhoneInbox(
    sessions: List<AppRoute>,
    onBack: () -> Unit,
    onNavigate: (AppRoute) -> Unit,
    termStart: LocalDate? = null,
) {
    val account = AccountContext.activeAccountId
    val epoch = AccountContext.switchEpoch
    val withLms = account != null && AppRoute.Lms() in sessions
    val expiry = LocalAuthExpiry.current
    val expired = rememberUpdatedState { expiry.onAuthExpired(AppRoute.Lms(), onBack) }
    val source = remember(account, epoch, withLms) {
        PhoneInboxSource(account, epoch, withLms) { expired.value() }
    }
    LaunchedEffect(source) {
        try {
            if (source.isDue(account, Clock.System.now().toEpochMilliseconds())) {
                source.refresh(account)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Host.notify(FriendlyError.of(e, "刷新学校消息"))
        }
    }
    key(account, epoch) {
        InboxScreen(
            source = source,
            account = account,
            termStart = termStart,
            onBack = onBack,
            onOpen = { id ->
                val route = appRouteOf(id)
                if (route != null) onNavigate(route) else Host.notify("此消息暂时无法打开")
            },
        )
    }
}

private class PhoneInboxSource(
    private val owner: String?,
    private val epoch: Long,
    withLms: Boolean,
    private val expired: () -> Unit,
) : InboxSource {
    private val lock = Mutex()
    private val notices = PhoneNotices()
    private val lms = if (withLms) PhoneLms(Transport { url, body -> Host.call("http", url, body) }) else null

    private fun current() = owner == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch

    override fun isDue(account: String?, now: Long): Boolean {
        if (account != owner || !current()) return false
        val data = InboxStore.load(owner)
        return data.schoolFetchedAt == 0L || (lms != null && InboxCategories.LMS !in data.todos) ||
            now - data.schoolFetchedAt !in 0L until INBOX_REFRESH_MS
    }

    // A failed source must never replace the previous todo list with an empty one.
    override suspend fun refresh(account: String?) = lock.withLock {
        if (account != owner || !current()) return@withLock
        suspend fun attempt(label: String, load: suspend () -> Unit): String? = try {
            load()
            null
        } catch (e: Exception) {
            currentCoroutineContext().ensureActive()
            if (e is SessionExpiredFailure) throw e
            label
        }

        val failed = try {
            coroutineScope {
                val tasks = mutableListOf(async { attempt("校园通知") { refreshNotices() } })
                if (lms != null) {
                    tasks += async { attempt("思源待办") { refreshTodos(lms) } }
                    tasks += async { attempt("思源消息") { refreshMessages(lms) } }
                }
                tasks.awaitAll().filterNotNull()
            }
        } catch (e: Exception) {
            if (e !is SessionExpiredFailure) throw e
            if (current()) expired()
            return@withLock
        }
        if (!current()) return@withLock
        if (failed.isNotEmpty()) throw InboxRefreshFailure(failed)
        InboxStore.setSchoolFetchedAt(Clock.System.now().toEpochMilliseconds(), owner)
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
        InboxStore.post(items, owner)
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
        if (current()) InboxStore.setTodos(InboxCategories.LMS, OwnInbox.lmsTodos(due), owner)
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
        InboxStore.post(items, owner)
        InboxStore.markRead(read)
    }
}
