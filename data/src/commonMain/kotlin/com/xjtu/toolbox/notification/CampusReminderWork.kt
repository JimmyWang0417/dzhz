package com.xjtu.toolbox.notification

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.nav.XjtuDeepLink
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.serialization.json.put
import kotlin.time.Clock

/** The network callback must finish and release its session before publication. */
class CampusReminderWork(private val state: ReminderState = ReminderState()) {
    fun plan(owner: String?) = CampusWatch.entries.map { it.registration(owner, state.enabledGenerations(it).isNotEmpty()) }

    /** Check switches before opening the vault. Retain the activation stamp, never the password. */
    suspend fun dispatch(
        id: Int,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
        cache: (String, () -> Boolean) -> ScheduleCacheStore,
        holidays: (ScheduleCacheStore) -> Map<LocalDate, String>,
        timetable: suspend (String, () -> Boolean) -> ScheduleReminderReading?,
        learning: suspend (String, () -> Boolean, LearningQuery) -> LearningReading?,
        grades: suspend (String, () -> Boolean) -> List<TermScore>?,
        balance: suspend (String, () -> Boolean) -> Pair<CardInfo, List<Transaction>>?,
        active: () -> com.xjtu.toolbox.account.Account? = com.xjtu.toolbox.account.AccountStore()::activeAccount,
        quietUntil: (String, ReminderMessage) -> Long? = { _, _ -> null },
    ): String {
        val watch = CampusWatch.entries.singleOrNull { it.taskId == id } ?: return ""
        currentCoroutineContext().ensureActive()
        // 打开凭据库期间可能关开提醒。旧任务只能使用派发时已订阅且至今未换代的项目。
        val subscriptions = state.enabledGenerations(watch)
        if (subscriptions.isEmpty()) return ""
        val (owner, stamp) = active()?.let { it.accountId to it.lastUsedAt } ?: return ""
        currentCoroutineContext().ensureActive()
        if (!CampusWatch.eligible(owner)) return ""
        fun owns() = active()?.let { it.accountId == owner && it.lastUsedAt == stamp } == true
        fun quietDeadline(message: ReminderMessage) = if (owns()) quietUntil(owner, message) else null
        return when (watch) {
            CampusWatch.TIMETABLE -> schedule(owner, ::owns, { cache(owner, it) }, holidays, attach, subscriptions[watch.kind], ::quietDeadline) {
                timetable(owner, it)
            }
            CampusWatch.LEARNING -> this.learning(owner, ::owns, attach, subscriptions, ::quietDeadline) { enabled, due, messages, reminders ->
                learning(owner, enabled, object : LearningQuery {
                    override suspend fun invoke(
                        todos: suspend () -> List<LmsTodo>,
                        page: suspend (Int, () -> Boolean) -> List<LmsNotification>,
                        lookup: suspend (Int) -> Set<Int>,
                    ): LearningReading {
                        val observedAt = Clock.System.now()
                        val rows = if (due()) optionalReminderRead { todos() } else null
                        val notices = if (messages()) optionalReminderRead {
                            val recent = reminders.recentNotifications(messages) { offset -> page(offset, messages) }
                            reminders.visibleMessages(recent, due(), messages, lookup)
                        } else null
                        // 网络补查仍在这次会话内完成。发布时只使用结果，绝不跨会话保留查询对象。
                        val items = if (rows != null && due()) {
                            reminders.mergeDue(rows, owner, notices.orEmpty(), observedAt)
                        } else null
                        val completed = if (items != null && state.filterCompletedLms) {
                            reminders.completedDue(items, due, lookup)
                        } else emptySet()
                        return LearningReading(rows, notices, completed, items)
                    }
                })
            }
            CampusWatch.GRADES, CampusWatch.BALANCE -> collect(watch, owner, ::owns,
                grades = { grades(owner, it) }, balance = { balance(owner, it) }, attach = attach,
                expectedGeneration = subscriptions[watch.kind], quietDeadline = ::quietDeadline)
        }
    }

    suspend fun schedule(
        owner: String, owns: () -> Boolean,
        cache: (() -> Boolean) -> ScheduleCacheStore,
        holidays: (ScheduleCacheStore) -> Map<LocalDate, String>,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
        expectedGeneration: Int? = state.enabledGeneration(ReminderKind.SCHEDULE),
        quietDeadline: (ReminderMessage) -> Long? = { null },
        read: suspend (enabled: () -> Boolean) -> ScheduleReminderReading?,
    ): String {
        val watch = CampusWatch.TIMETABLE
        val generation = expectedGeneration ?: return ""
        fun enabled() = state.enabledGeneration(watch.kind) == generation
        fun current() = owns() && enabled()
        if (!current()) return ""
        // 会话创建前也要验证派发时的激活时间，避免切出又切回同一账号后旧任务重新登录。
        val reading = read(::current) ?: return ""
        currentCoroutineContext().ensureActive()
        if (!current()) return ""
        val store = cache(::current)
        val reminders = ScheduleReminder(state)
        val messages = reminders.check(reading, owner, store, ::current, { holidays(store) })
        return deliveryBatch(watch, messages, ::current, attach, quietDeadline = quietDeadline) { message, delivered ->
            if (delivered) reminders.delivered(message) else reminders.undelivered(message, owner)
        }
    }

    data class LearningReading(
        val todos: List<LmsTodo>?,
        val messages: List<LmsNotification>?,
        val completed: Set<LmsDue> = emptySet(),
        val dueItems: List<LmsDue>? = null,
    )

    suspend fun learning(
        owner: String, owns: () -> Boolean,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
        subscriptions: Map<ReminderKind, Int> = state.enabledGenerations(CampusWatch.LEARNING),
        quietDeadline: (ReminderMessage) -> Long? = { null },
        read: suspend (enabled: () -> Boolean, due: () -> Boolean, messages: () -> Boolean, reminders: LmsReminder) -> LearningReading?,
    ): String {
        val due = subscriptions[ReminderKind.LMS]
        val messages = subscriptions[ReminderKind.LMS_MESSAGE]
        fun dueEnabled() = due != null && state.enabledGeneration(ReminderKind.LMS) == due
        fun messagesEnabled() = messages != null && state.enabledGeneration(ReminderKind.LMS_MESSAGE) == messages
        fun current() = owns() && (dueEnabled() || messagesEnabled())
        fun canReadDue() = due != null && owns() && dueEnabled()
        fun canReadMessages() = messages != null && owns() && messagesEnabled()
        if (!current()) return ""
        val reminders = LmsReminder(state)
        val reading = read(::current, ::canReadDue, ::canReadMessages, reminders) ?: return ""
        currentCoroutineContext().ensureActive()
        val output = buildList {
            if (reading.todos != null && canReadDue()) {
                // 保持本轮观察时间与核实过的整条记录，不能用过期的完成状态遮住退回重交。
                val items = reading.dueItems ?: reminders.mergeDue(reading.todos, owner, reading.messages.orEmpty())
                addAll(reminders.publishDue(items, owner, due, reading.completed))
            }
            if (reading.messages != null && canReadMessages())
                addAll(reminders.checkMessages(reading.messages, owner, messages))
        }
        // 共用一次登录，但某类提醒关闭或重新开启只会使该类原有回执失效。
        return deliveryBatch(CampusWatch.LEARNING, output, ::current, attach, eligible = {
            when (it.tag) {
                ReminderMessage.LMS -> dueEnabled()
                ReminderMessage.LMS_MESSAGE -> messagesEnabled()
                else -> false
            }
        }, quietDeadline = quietDeadline, onResult = reminders::onDelivery)
    }

    suspend fun collect(
        watch: CampusWatch,
        owner: String,
        ownsAccount: () -> Boolean,
        grades: suspend (enabled: () -> Boolean) -> List<TermScore>?,
        balance: suspend (enabled: () -> Boolean) -> Pair<CardInfo, List<Transaction>>?,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)? = null,
        expectedGeneration: Int? = state.enabledGeneration(watch.kind),
        quietDeadline: (ReminderMessage) -> Long? = { null },
    ): String {
        val generation = expectedGeneration ?: return ""
        fun enabled() = state.enabledGeneration(watch.kind) == generation
        fun current() = ownsAccount() && enabled()
        if (!watch.registration(owner, enabled()).enabled) return ""
        var freshCount = 0
        val message = when (watch) {
            CampusWatch.GRADES -> watch.check(::current, { grades(::current) }) { terms ->
                terms?.let { GradeReminder(state).check(it, owner, generation) { count -> freshCount = count } }
            }
            CampusWatch.BALANCE -> watch.check(::current, { balance(::current) }) { reading ->
                reading?.let { (card, transactions) ->
                    CampusCardReminder(state).check(card.balance, card.pendingAmount, transactions, owner, generation)
                }
            }
            else -> return ""
        } ?: return ""
        return deliveryBatch(watch, listOf(message), ::current, attach, quietDeadline = quietDeadline) { _, delivered ->
            if (!delivered && freshCount > 0) GradeCursorStore.addPending(freshCount, owner)
        }
    }
}

/** Each topic replaces only its own earlier notification, regardless of the order returned by the server. */
fun CampusWatch.notificationIds(kind: ReminderKind): List<Int> = when {
    kind !in kinds -> emptyList()
    kind == ReminderKind.LMS_MESSAGE -> LmsNotificationGroups.ALL.indices.map { noticeId + 1 + it }
    kind == ReminderKind.SCHEDULE -> listOf(noticeId, noticeId + 1, noticeId + 2)
    else -> listOf(noticeId)
}

private fun CampusWatch.topicId(message: ReminderMessage) = when (message.tag) {
    ReminderMessage.EXAM_CHANGE -> noticeId + 1
    ReminderMessage.EXAM -> noticeId + 2
    ReminderMessage.LMS_MESSAGE -> noticeId + 1 + LmsNotificationGroups.ALL.indexOfFirst { it.key == message.key }
    else -> noticeId
}

/** A receipt is one-use and scoped to this invocation and owner. */
internal fun deliveryBatch(
    watch: CampusWatch,
    messages: List<ReminderMessage>,
    current: () -> Boolean,
    attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
    eligible: (ReminderMessage) -> Boolean = { true },
    handoffForOwner: (String?) -> LmsNoticeHandoff = LmsNoticeHandoff::forOwner,
    quietDeadline: (ReminderMessage) -> Long? = { null },
    onResult: (ReminderMessage, Boolean) -> Unit,
): String {
    if (messages.isEmpty() || !current()) return ""
    val done = BooleanArray(messages.size)
    val handoffs = arrayOfNulls<String>(messages.size)
    attach?.invoke { index, outcome ->
        synchronizedBlock(done) {
            if (index !in messages.indices || done[index] || !current() || !eligible(messages[index])) false
            else {
                if (outcome != null) {
                    done[index] = true
                    onResult(messages[index], outcome)
                    if (!outcome) handoffs[index]?.let { token ->
                        messages[index].recipient?.let { owner -> runCatching { handoffForOwner(owner).discard(token) } }
                    }
                }
                true
            }
        }
    }
    return buildJsonObject {
        put("notices", buildJsonArray {
            messages.forEachIndexed { index, message ->
                add(buildJsonObject {
                    put("id", watch.topicId(message))
                    put("body", buildJsonObject {
                        quietDeadline(message)?.let { put("quietUntil", it) }
                        put("title", message.title.preview(128))
                        put("detail", message.text.preview(256))
                        put("expandedText", message.lines.ifEmpty { listOf(message.text) }.joinToString("\n", limit = 24) { it.preview(768) }.preview(768))
                        val clickUri = if (message.tag == ReminderMessage.LMS_MESSAGE &&
                            message.route is com.xjtu.toolbox.nav.AppRoute.Lms && !message.recipient.isNullOrBlank()) {
                            runCatching {
                                handoffForOwner(message.recipient).save(
                                    message.route, message.inboxIds.ifEmpty { listOfNotNull(message.inboxId) }, message.recipient,
                                )
                            }.getOrNull()?.also { handoffs[index] = it.removePrefix(LmsNoticeHandoff.URI) }
                        } else null
                        put("clickUri", clickUri ?: XjtuDeepLink.linkFor(message.route)
                            ?: XjtuDeepLink.linkFor(com.xjtu.toolbox.nav.AppRoute.Inbox)!!)
                    })
                })
            }
        })
    }.toString()
}

// At most eight grouped notices cross the 64 KiB bridge. Budget for six JSON bytes per
// UTF-16 unit even for escaped controls. Keep the complete entries in the shared inbox.
private fun String.preview(limit: Int): String {
    if (length <= limit) return this
    val end = if (this[limit - 2].isHighSurrogate()) limit - 2 else limit - 1
    return take(end) + "…"
}

interface LearningQuery {
    suspend operator fun invoke(
        todos: suspend () -> List<LmsTodo>,
        page: suspend (Int, () -> Boolean) -> List<LmsNotification>,
        lookup: suspend (Int) -> Set<Int> = { emptySet() },
    ): CampusReminderWork.LearningReading
}

/** 普通单项错误仍可尝试下一项。认证已失效时不让同一后台任务再次登录或发布部分结果。 */
suspend fun <T> optionalReminderRead(label: String? = null, read: suspend () -> T): T? = try {
    read().also { currentCoroutineContext().ensureActive() }
} catch (failure: Exception) {
    if (failure is CancellationException || failure is AccountSwitchedFailure ||
        failure is CampusAuthenticationBlocked || failure is SiteAuthenticationDeferred ||
        failure is SessionExpiredFailure) throw failure
    currentCoroutineContext().ensureActive()
    if (label != null) com.xjtu.toolbox.platform.Log.w("ScheduleReminder", "$label fetch failed")
    null
}
