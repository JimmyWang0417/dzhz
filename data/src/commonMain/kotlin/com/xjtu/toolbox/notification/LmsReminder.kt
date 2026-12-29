package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.lms.LMS_MESSAGE_PAGE_SIZE
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsNotificationGroups
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.lms.completedLmsHomework
import com.xjtu.toolbox.lms.isCompletedDeadline
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.synchronizedBlock
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.Duration.Companion.hours

/** 学堂两种提醒共用的分页、筛选与分组。网络请求先完成，发布时再核对开关和账号。 */
class LmsReminder(
    private val state: ReminderState = ReminderState(),
    private val clock: () -> Instant = { Clock.System.now() },
    private val post: (List<InboxItem>, String) -> Unit = { items, owner -> InboxStore.postDurably(items, owner) },
    private val setTodos: (List<InboxItem>, String) -> Unit = { items, owner ->
        InboxStore.setTodosDurably(InboxCategories.LMS, items, owner)
    },
) {
    internal class Batch(val message: ReminderMessage, val ids: List<String>)

    /** 学堂按新到旧分页。忽略 offset 的上游第二次就会返回重复页，此时直接结束。 */
    suspend fun recentNotifications(
        current: () -> Boolean,
        fetch: suspend (offset: Int) -> List<LmsNotification>,
    ): List<LmsNotification> {
        val since = clock().toEpochMilliseconds() - MESSAGE_WINDOW_MS
        val all = LinkedHashMap<String, LmsNotification>()
        var offset = 0
        repeat(MAX_MESSAGE_PAGES) {
            currentCoroutineContext().ensureActive()
            if (!current()) return emptyList()
            val page = fetch(offset)
            currentCoroutineContext().ensureActive()
            if (!current()) return emptyList()
            offset += page.size
            val before = all.size
            page.forEach { item -> all.getOrPut(item.id) { item } }
            if (all.size == before || page.size < LMS_MESSAGE_PAGE_SIZE || page.last().timestamp < since)
                return all.values.toList()
        }
        Log.w("ReminderChecks", "LMS messages reached $MAX_MESSAGE_PAGES pages before 2-week cutoff; reporting collected items")
        return all.values.toList()
    }

    /** 本地截止提醒开启时已接管这类消息，无需为即将丢弃的远端通知查两次。 */
    suspend fun visibleMessages(
        notifications: List<LmsNotification>,
        dueEnabled: Boolean,
        current: () -> Boolean,
        lookup: suspend (Int) -> Set<Int>,
    ): List<LmsNotification> {
        if (dueEnabled || !state.filterCompletedLms) return notifications
        val since = clock().toEpochMilliseconds() - MESSAGE_WINDOW_MS
        val candidates = notifications.filter {
            it.unread && it.timestamp >= since && it.type == "homework_expiring"
        }
        val completed = completedLmsHomework(candidates, isCurrent = current, lookup = lookup)
        return notifications.filterNot { it.isCompletedDeadline(completed) }
    }

    /** 只复查提醒窗口内的作业。结果用于本轮展示，不能改写日程和周报使用的历史。 */
    suspend fun completedDue(
        items: List<LmsDue>,
        current: () -> Boolean,
        lookup: suspend (Int) -> Set<Int>,
    ): Set<LmsDue> {
        if (!state.filterCompletedLms) return emptySet()
        val now = clock()
        val horizon = now + ReminderRules.LMS_AHEAD_HOURS.hours
        val candidates = items.filter { item ->
            if (item.exam || item.submitted) return@filter false
            val deadline = runCatching { Instant.parse(item.deadline) }.getOrNull() ?: return@filter false
            deadline in now..horizon
        }
        val keys = candidates.map { it.courseId to it.activityId }
        val completed = completedLmsHomework(emptyList(), keys, current, lookup)
        return candidates.filterTo(mutableSetOf()) { completed.contains(it.courseId to it.activityId) }
    }

    internal fun dueBatch(items: List<LmsDue>, seen: Set<String>): Batch? {
        val fresh = ReminderRules.lmsFresh(items.filterNot { it.exam }, clock()) { it in seen }
        if (fresh.isEmpty()) return null
        val lines = fresh.map { it.second }
        return Batch(ReminderMessage(
            tag = ReminderMessage.LMS,
            title = DataStrings.current.lmsReminderDueTitle(lines.size),
            text = lines.first(), route = AppRoute.Lms(), lines = lines,
        ), fresh.map { it.first })
    }

    internal fun messageBatches(
        notifications: List<LmsNotification>,
        seen: Set<String>,
        dueEnabled: Boolean,
        /** 收件账号。安卓没有它就不发通知，所以不给默认值。 */
        owner: String?,
    ): List<Batch> {
        val since = clock().toEpochMilliseconds() - MESSAGE_WINDOW_MS
        return notifications.asSequence()
            .filter { it.unread && it.timestamp >= since && (!dueEnabled || it.type != "homework_expiring") }
            .filter { "ntf:${it.id}" !in seen }
            .distinctBy { it.id }
            .groupBy { LmsNotificationGroups.of(it.type) }.map { (group, items) ->
                val lines = items.map { n ->
                    listOf(n.courseName, n.title).filter { it.isNotBlank() }.joinToString("：").ifBlank { group.title }
                }
                Batch(ReminderMessage(
                    tag = ReminderMessage.LMS_MESSAGE,
                    title = DataStrings.current.lmsReminderMessageTitle(items.size, group.title),
                    text = lines.first(), route = ReminderRules.lmsMessageRoute(items), lines = lines, key = group.key,
                    inboxIds = items.map { "lms:ntf:${it.id}" }, recipient = owner,
                ), items.map { "ntf:${it.id}" })
            }
    }

    private val pending = mutableListOf<ReminderState.LmsReceipt>()

    /** 每个账号每类只保留最新一批。即使文案相同，也不能用上一轮的回执提交这一轮的游标。 */
    private fun prepare(
        kind: ReminderKind,
        owner: String,
        expected: Int?,
        session: String? = null,
        post: (Set<String>, Boolean) -> List<Batch>,
    ): List<ReminderMessage> = synchronizedBlock(pending) {
        pending.removeAll { it.kind == kind && it.account == owner }
        val receipts = state.prepareLmsCheck(kind, owner, expected, session, post)
        pending.addAll(receipts)
        receipts.map { it.batch.message }
    }

    // Android 和桌面已在采集阶段写入缓存，无需再合并待办或写一次收纳。
    // 与异步宿主共用按账号生成的回执，投递成功后才推进各自的游标。
    internal fun prepareCollectedDue(items: List<LmsDue>, owner: String, generation: Int, session: String) =
        prepare(ReminderKind.LMS, owner, generation, session) { seen, _ -> listOfNotNull(dueBatch(items, seen)) }

    internal fun prepareVisibleMessages(items: List<LmsNotification>, owner: String, generation: Int, session: String) =
        prepare(ReminderKind.LMS_MESSAGE, owner, generation, session) { seen, dueOn ->
            messageBatches(items, seen, dueOn, owner)
        }

    fun onDelivery(message: ReminderMessage, delivered: Boolean) {
        val receipt = synchronizedBlock(pending) {
            val index = pending.indexOfFirst { it.batch.message === message }
            if (index < 0) null else pending.removeAt(index)
        } ?: return
        if (delivered) state.commitLmsDelivery(receipt)
    }

    /** 待办包含测试，截止提醒只报作业。 */
    fun checkDue(todos: List<LmsTodo>, owner: String, expectedGeneration: Int? = null): List<ReminderMessage> =
        publishDue(LmsDeadlineCache.merge(todos, LmsDeadlineCache.load(owner), clock()), owner, expectedGeneration, emptySet())

    suspend fun checkFilteredDue(
        todos: List<LmsTodo>, owner: String, expectedGeneration: Int,
        current: () -> Boolean, lookup: suspend (Int) -> Set<Int>,
    ): List<ReminderMessage> {
        val reading = readDue(todos, owner, current, lookup)
        if (!current()) return emptyList()
        return publishDue(reading.items, owner, expectedGeneration, reading.completed)
    }

    // 在只读会话关闭后才发布。同一份快照保留原始 fetchedAt，不能在补查后重新生成。
    class DueReading internal constructor(internal val items: List<LmsDue>, internal val completed: Set<LmsDue>)

    internal suspend fun readDue(
        todos: List<LmsTodo>, owner: String, current: () -> Boolean, lookup: suspend (Int) -> Set<Int>,
    ): DueReading {
        val items = LmsDeadlineCache.merge(todos, LmsDeadlineCache.load(owner), clock())
        return DueReading(items, completedDue(items, current, lookup))
    }

    internal fun publishDue(
        items: List<LmsDue>, owner: String, expectedGeneration: Int?, completed: Set<LmsDue>,
    ): List<ReminderMessage> =
        prepare(ReminderKind.LMS, owner, expectedGeneration) { seen, _ ->
            val saved = LmsDeadlineCache.save(items, owner) ?: return@prepare emptyList()
            // 和首页、课表使用同一份待办，临时过滤不能触发完成、重开或清除忽略标记。
            setTodos(OwnInbox.lmsTodos(saved), owner)
            listOfNotNull(dueBatch(saved.filterNot { it in completed }, seen))
        }

    fun checkMessages(
        notifications: List<LmsNotification>,
        owner: String,
        expectedGeneration: Int? = null,
    ): List<ReminderMessage> = prepare(ReminderKind.LMS_MESSAGE, owner, expectedGeneration) { seen, dueOn ->
        val batches = messageBatches(notifications, seen, dueOn, owner)
        if (batches.isNotEmpty()) {
            val items = notifications.filter { it.unread }.distinctBy { it.id }.associateBy { "ntf:${it.id}" }
            val inbox = batches.flatMap { batch ->
                batch.ids.mapIndexed { index, id ->
                    val notification = items.getValue(id)
                    InboxItem(
                        id = "lms:$id", category = InboxCategories.school(DataStrings.current.lmsReminderInboxSource), source = DataStrings.current.lmsReminderInboxSource,
                        title = DataStrings.current.lmsReminderInboxTitle(LmsNotificationGroups.of(notification.type).title),
                        body = batch.message.lines[index], time = notification.timestamp,
                        route = ReminderRules.lmsMessageRoute(listOf(notification)).id,
                    )
                }
            }
            post(inbox, owner)
        }
        batches
    }

    internal companion object {
        const val MAX_MESSAGE_PAGES = 50
        private const val MESSAGE_WINDOW_MS = 14L * 24 * 60 * 60 * 1000
    }
}
