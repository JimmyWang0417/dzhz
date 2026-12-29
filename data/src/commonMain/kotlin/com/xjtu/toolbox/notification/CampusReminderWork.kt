package com.xjtu.toolbox.notification

import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.CampusAuthenticationBlocked
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.error.SiteAuthenticationDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.xjtu.toolbox.lms.LmsNotificationGroups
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
        return when (watch) {
            CampusWatch.TIMETABLE -> schedule(
                owner, ::owns, { cache(owner, it) }, holidays, attach, subscriptions[watch.kind],
                quietUntil = quietUntil,
            ) {
                timetable(owner, it)
            }
            CampusWatch.LEARNING -> this.learning(
                owner, ::owns, attach, subscriptions, quietUntil = quietUntil,
            ) { enabled, due, messages, reminders ->
                learning(owner, enabled, LearningQuery { todos, page, lookup ->
                    val pending = if (due()) optionalReminderRead { todos() } else null
                    val recent = if (messages()) optionalReminderRead {
                        reminders.recentNotifications(messages) { offset -> page(offset, messages) }
                    } else null
                    val checked = if (pending != null && due() && state.filterCompletedLms)
                        reminders.readDue(pending, owner, due, lookup) else null
                    val visible = if (recent != null && messages())
                        reminders.visibleMessages(recent, due(), messages, lookup) else null
                    LearningReading(pending, visible, checked)
                })
            }
            CampusWatch.GRADES, CampusWatch.BALANCE -> collect(watch, owner, ::owns,
                grades = { grades(owner, it) }, balance = { balance(owner, it) }, attach = attach,
                expectedGeneration = subscriptions[watch.kind], quietUntil = quietUntil)
        }
    }

    suspend fun schedule(
        owner: String, owns: () -> Boolean,
        cache: (() -> Boolean) -> ScheduleCacheStore,
        holidays: (ScheduleCacheStore) -> Map<LocalDate, String>,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
        expectedGeneration: Int? = state.enabledGeneration(ReminderKind.SCHEDULE),
        quietUntil: (String, ReminderMessage) -> Long? = { _, _ -> null },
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
        var formChanged = false
        val messages = reminders.check(
            reading, owner, store, ::current, { holidays(store) },
            scheduleChanged = { formChanged = true },
            examsChanged = { formChanged = true },
        )
        return deliveryBatch(
            watch, messages, ::current, attach,
            form = watch.formName().takeIf { formChanged || messages.isNotEmpty() },
            quietUntil = { quietUntil(owner, it) },
        ) { message, delivered ->
            if (delivered) reminders.delivered(message) else reminders.undelivered(message, owner)
        }
    }

    data class LearningReading(
        val todos: List<LmsTodo>?, val messages: List<LmsNotification>?,
        val checkedDue: LmsReminder.DueReading? = null,
    )

    suspend fun learning(
        owner: String, owns: () -> Boolean,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)?,
        subscriptions: Map<ReminderKind, Int> = state.enabledGenerations(CampusWatch.LEARNING),
        quietUntil: (String, ReminderMessage) -> Long? = { _, _ -> null },
        read: suspend (enabled: () -> Boolean, due: () -> Boolean, messages: () -> Boolean, reminders: LmsReminder) -> LearningReading?,
    ): String {
        val due = subscriptions[ReminderKind.LMS]
        val messages = subscriptions[ReminderKind.LMS_MESSAGE]
        // 启用过滤后，消息补查是否省略取决于本地截止提醒的接管状态。
        val dueGeneration = if (messages != null && state.filterCompletedLms)
            due ?: state.generation(ReminderKind.LMS) else null
        fun dueEnabled() = due != null && state.enabledGeneration(ReminderKind.LMS) == due
        fun messagesEnabled() = messages != null && if (dueGeneration == null)
            state.enabledGeneration(ReminderKind.LMS_MESSAGE) == messages
        else state.lmsCurrent(ReminderKind.LMS_MESSAGE, dueGeneration, messages)
        fun current() = owns() && (dueEnabled() || messagesEnabled())
        fun canReadDue() = due != null && owns() && dueEnabled()
        fun canReadMessages() = messages != null && owns() && messagesEnabled()
        if (!current()) return ""
        val reminders = LmsReminder(state)
        val reading = read(::current, ::canReadDue, ::canReadMessages, reminders) ?: return ""
        currentCoroutineContext().ensureActive()
        var todosUpdated = false
        val output = buildList {
            if (reading.todos != null && canReadDue()) {
                todosUpdated = true
                val checked = reading.checkedDue
                addAll(if (checked == null) reminders.checkDue(reading.todos, owner, due)
                    else reminders.publishDue(checked.items, owner, due, checked.completed))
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
        }, form = CampusWatch.LEARNING.formName().takeIf { todosUpdated || output.isNotEmpty() },
            quietUntil = { quietUntil(owner, it) }, onResult = reminders::onDelivery)
    }

    suspend fun collect(
        watch: CampusWatch,
        owner: String,
        ownsAccount: () -> Boolean,
        grades: suspend (enabled: () -> Boolean) -> List<TermScore>?,
        balance: suspend (enabled: () -> Boolean) -> Pair<CardInfo, List<Transaction>>?,
        attach: (((Int, Boolean?) -> Boolean) -> Unit)? = null,
        expectedGeneration: Int? = state.enabledGeneration(watch.kind),
        quietUntil: (String, ReminderMessage) -> Long? = { _, _ -> null },
    ): String {
        val generation = expectedGeneration ?: return ""
        fun enabled() = state.enabledGeneration(watch.kind) == generation
        fun current() = ownsAccount() && enabled()
        if (!watch.registration(owner, enabled()).enabled) return ""
        var freshCount = 0
        val message = when (watch) {
            CampusWatch.GRADES -> watch.check(::current, { grades(::current) }) { terms ->
                terms?.let {
                    if (it.any { term -> term.scoreList.isNotEmpty() }) {
                        com.xjtu.toolbox.termreport.TermReportGrades.recordGraded(it, owner)
                    }
                    GradeReminder(state).check(it, owner, generation) { count -> freshCount = count }
                }
            }
            CampusWatch.BALANCE -> watch.check(::current, { balance(::current) }) { reading ->
                reading?.let { (card, transactions) ->
                    CampusCardReminder(state).check(card.balance, card.pendingAmount, transactions, owner, generation)
                }
            }
            else -> return ""
        } ?: return ""
        return deliveryBatch(
            watch, listOf(message), ::current, attach,
            form = watch.formName(),
            quietUntil = { quietUntil(owner, it) },
        ) { _, delivered ->
            if (!delivered && freshCount > 0) GradeCursorStore.addPending(freshCount, owner)
        }
    }
}

private fun CampusWatch.formName(): String? = when (this) {
    CampusWatch.TIMETABLE -> "schedule"
    CampusWatch.LEARNING -> "TodoCard"
    CampusWatch.BALANCE -> "BalanceCard"
    CampusWatch.GRADES -> null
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
    form: String? = watch.formName(),
    quietUntil: (ReminderMessage) -> Long? = { null },
    onResult: (ReminderMessage, Boolean) -> Unit,
): String {
    if ((messages.isEmpty() && form == null) || !current()) return ""
    val done = BooleanArray(messages.size)
    val handoffs = arrayOfNulls<String>(messages.size)
    if (messages.isNotEmpty()) {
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
    }
    return buildJsonObject {
        form?.let { put("form", it) }
        if (messages.isNotEmpty()) {
            put("notices", buildJsonArray {
                messages.forEachIndexed { index, message ->
                    add(buildJsonObject {
                        put("id", watch.topicId(message))
                        put("body", buildJsonObject {
                            quietUntil(message)?.takeIf { it > 0L }?.let { put("quietUntil", it) }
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
        }
    }.toString()
}

// At most eight grouped notices cross the 64 KiB bridge. Budget for six JSON bytes per
// UTF-16 unit even for escaped controls. Keep the complete entries in the shared inbox.
private fun String.preview(limit: Int): String {
    if (length <= limit) return this
    val end = if (this[limit - 2].isHighSurrogate()) limit - 2 else limit - 1
    return take(end) + "…"
}

fun interface LearningQuery {
    suspend operator fun invoke(
        todos: suspend () -> List<LmsTodo>,
        page: suspend (Int, () -> Boolean) -> List<LmsNotification>,
        lookup: suspend (Int) -> Set<Int>,
    ): CampusReminderWork.LearningReading

    suspend operator fun invoke(
        todos: suspend () -> List<LmsTodo>,
        page: suspend (Int, () -> Boolean) -> List<LmsNotification>,
    ) = invoke(todos, page) { emptySet() }
}

/** 普通单项错误仍可尝试下一项。认证已失效时不让同一后台任务再次登录或发布部分结果。 */
internal suspend fun <T> optionalReminderRead(label: String? = null, read: suspend () -> T): T? = try {
    read().also { currentCoroutineContext().ensureActive() }
} catch (failure: Exception) {
    if (failure is CancellationException || failure is AccountSwitchedFailure ||
        failure is CampusAuthenticationBlocked || failure is SiteAuthenticationDeferred ||
        failure is SessionExpiredFailure) throw failure
    currentCoroutineContext().ensureActive()
    if (label != null) com.xjtu.toolbox.platform.Log.w("ScheduleReminder", "$label fetch failed")
    null
}
