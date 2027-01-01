package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.collectionSuffix
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

/**
 * 作业与测试截止的本机记录，每个账号一份，各端同一套规则。日程「接下来」、待办、周报、截止提醒都读它。
 *
 * 这里只读写本机，不发请求；采集在 [LmsDueCollector]。首页、提醒、日程都会写，
 * 覆盖的范围和取回的先后不一样，所以按 (课, 编号, 是否测试) 合并，不直接覆盖。
 */
object LmsDueStore {
    private const val TAG = "LmsDueStore"

    /** 原来的键。老版本写回时会丢掉截止的来源，所以新版另存一份，没有时才读这里。 */
    const val KEY = "lms_due_items"
    private const val WITH_SOURCE = "lms_due_items_v2"
    private const val EARLY_CONFIRMATIONS = "lms_due_early_confirmations"

    /** 截止早于「现在减 8 天」的不留：周报要数本周截止的（往回 7 天），日程页自己再按 1 天筛。 */
    private val EXPIRE_MARGIN = 8.days

    /** 合并待办时，交过或已截止的旧记录最多带这么久。 */
    private val HISTORY_KEEP = 30.days

    /** 学校待办里的类型串（新站 `LearningActivityEnum`）。 */
    private const val HOMEWORK = "homework"
    private const val EXAM = "exam"

    private val writeLock = Any()
    private val LmsDue.key get() = Triple(courseId, activityId, exam)

    private fun store(account: String): KeyValueStore =
        keyValueStore("lms_due" + collectionSuffix(account.ifEmpty { null }))

    /** iOS 原先的存储名。账号只有字母数字时和 [store] 是同一份。 */
    private fun oldIosStore(account: String): KeyValueStore? = AccountContext.scheduleSuffix(account.ifEmpty { null })
        .takeIf { it != collectionSuffix(account.ifEmpty { null }) }?.let { keyValueStore("lms_due$it") }

    fun load(account: String): List<LmsDue> = runCatching {
        readRaw(store(account), account)?.let(::decode).orEmpty()
    }.getOrDefault(emptyList())

    private fun readRaw(kv: KeyValueStore, account: String?): String? =
        kv.getString(WITH_SOURCE) ?: kv.getString(KEY) ?: account?.let(::oldIosStore)?.getString(KEY)

    internal fun findIn(kv: KeyValueStore, courseId: Int, activityId: Int, exam: Boolean): LmsDue? =
        kv.withFreshSnapshot {
            val key = if (kv.contains(WITH_SOURCE)) WITH_SOURCE else KEY
            val matches = if (kv is CollectionRows.Store && kv.supportsRows(key)) {
                kv.editRows(key) {
                    find(emptyList(), CollectionRows.dueId(courseId, activityId, exam))
                        .map { AppJson.decodeFromJsonElement<LmsDue>(it) }
                }
            } else {
                kv.getString(key)?.let(::decode).orEmpty().filter { it.key == Triple(courseId, activityId, exam) }
            }
            matches.maxByOrNull { it.fetchedAt }
        }

    private fun decode(raw: String): List<LmsDue> = runCatching { AppJson.decodeFromString<List<LmsDue>>(raw) }
        .onFailure { Log.w(TAG, "作业截止缓存解析失败", it) } // l10n-ignore
        .getOrDefault(emptyList())

    // 行存储导入的记录可能含有新版字段。按作业身份保留它们，但不能带回已被清空的截止来源等已知字段。
    private val knownFields by lazy { Json(AppJson) { explicitNulls = true }.encodeToJsonElement(LmsDue()).jsonObject.keys }
    private class Snapshot(
        val items: List<LmsDue>,
        val extra: Map<Triple<Int, Int, Boolean>, JsonObject> = emptyMap(),
    )

    private fun readForUpdate(kv: KeyValueStore, account: String?): Snapshot {
        val raw = readRaw(kv, account) ?: return Snapshot(emptyList())
        if (kv !is CollectionRows.Store || !kv.supportsRows(WITH_SOURCE)) return Snapshot(decode(raw))
        val extra = mutableMapOf<Triple<Int, Int, Boolean>, JsonObject>()
        val rows = runCatching { AppJson.parseToJsonElement(raw).jsonArray }
            .onFailure { Log.w(TAG, "作业截止缓存解析失败", it) } // l10n-ignore
            .getOrElse { return Snapshot(emptyList()) }
        val items = rows.mapNotNull { row ->
            if (row !is JsonObject) return@mapNotNull null
            val item = runCatching { AppJson.decodeFromJsonElement<LmsDue>(row) }
                .onFailure { Log.w(TAG, "作业截止记录解析失败", it) } // l10n-ignore
                .getOrNull() ?: return@mapNotNull null
            val unknown = row - knownFields
            if (unknown.isNotEmpty()) extra[item.key] = JsonObject(unknown)
            item
        }
        return Snapshot(items, extra)
    }

    /**
     * 与本机记录合并后存下，待办收纳跟着更新，返回合并后的全部。
     * 两处都写成才算完成，任一步失败都抛给调用方重试；空列表也要写，好清掉旧待办。
     */
    fun save(items: List<LmsDue>, account: String): List<LmsDue> = synchronizedBlock(writeLock) {
        saveTo(store(account), items, Clock.System.now(), account)
    }

    internal fun saveTo(
        kv: KeyValueStore,
        items: List<LmsDue>,
        now: Instant,
        account: String? = null,
    ): List<LmsDue> = kv.withFreshSnapshot {
        val current = readForUpdate(kv, account)
        val early = earlyConfirmations(kv, now)
        val merged = mergeDue(current.items, items, now).map { item ->
            val at = early["${item.courseId}:${item.activityId}"]
            if (at == null || item.exam) item else item.confirmed(at)
        }
        persist(kv, merged, account, current)
        merged
    }

    /** 在盒子里看到这份作业已经交了：只改这一份的提交状态，截止和它的来源不变。 */
    fun confirmSubmitted(account: String, courseId: Int, activityId: Int) = synchronizedBlock(writeLock) {
        val kv = store(account)
        kv.withFreshSnapshot { confirmSubmitted(kv, account, courseId, activityId) }
    }

    private fun confirmSubmitted(kv: KeyValueStore, account: String, courseId: Int, activityId: Int) {
        val current = readForUpdate(kv, account)
        val now = Clock.System.now()
        if (current.items.none { it.courseId == courseId && it.activityId == activityId && !it.exam }) {
            // 首次采集还没返回。只在本账号记下确认时间，不往日程或周报里插入空标题的作业
            val early = earlyConfirmations(kv, now) + ("$courseId:$activityId" to now.toEpochMilliseconds())
            kv.putStringDurably(EARLY_CONFIRMATIONS, AppJson.encodeToString(early))
        } else {
            // 可能上次截止已落盘、收纳写入失败，状态没变也要重新写
            persist(kv, confirmSubmitted(current.items, courseId, activityId, now.toEpochMilliseconds()), account, current)
        }
    }

    fun clear(account: String) {
        store(account).clear()
        oldIosStore(account)?.clear()
    }

    private fun persist(kv: KeyValueStore, merged: List<LmsDue>, account: String?, current: Snapshot) {
        val raw = if (current.extra.isEmpty()) AppJson.encodeToString(merged) else JsonArray(merged.map { item ->
            JsonObject(current.extra[item.key].orEmpty() + AppJson.encodeToJsonElement(item).jsonObject)
        }).toString()
        kv.putStringDurably(WITH_SOURCE, raw)
        if (account != null) InboxStore.setTodosDurably(InboxCategories.LMS, OwnInbox.lmsTodos(merged), account.ifEmpty { null })
    }

    private fun earlyConfirmations(kv: KeyValueStore, now: Instant): Map<String, Long> {
        val raw = kv.getString(EARLY_CONFIRMATIONS) ?: return emptyMap()
        val valid = (now - EXPIRE_MARGIN).toEpochMilliseconds()..now.toEpochMilliseconds()
        return runCatching { AppJson.decodeFromString<Map<String, Long>>(raw) }
            .onFailure { Log.w(TAG, "作业提交记录解析失败", it) } // l10n-ignore
            .getOrNull().orEmpty().filterValues { it in valid }
    }

    fun confirmSubmitted(items: List<LmsDue>, courseId: Int, activityId: Int, observedAt: Long): List<LmsDue> =
        items.map { item ->
            if (item.courseId == courseId && item.activityId == activityId && !item.exam) item.confirmed(observedAt) else item
        }

    // 再次确认也要推进提交时间，截止的原始观察时间不随之改变。更新的退回重交仍优先
    private fun LmsDue.confirmed(at: Long): LmsDue =
        if (fetchedAt > at) this else copy(submitted = true, fetchedAt = at, deadlineConfirmedAt = confirmedAt)

    /** 截止已过（解析不了不算过）。 */
    fun isPast(due: LmsDue, now: Instant): Boolean = lmsInstant(due.deadline)?.let { it <= now } == true

    private class NotificationDeadline(val timestamp: Long, val deadline: Instant)

    /**
     * 学校待办与本机旧记录合并。同一门课里作业和测试可以同号，按 (课, 编号, 是否测试) 认。
     *
     * 在待办里的一律算没交。截止以待办给的为准；待办没给时用 [notifications]（学堂消息）补缺，或更正更早一条消息补的，
     * 消息本身不能证明作业还没交。不在待办里的旧记录：截止没到就是交了；截止已过的原样留着，[HISTORY_KEEP] 之后清掉。
     */
    fun merge(
        todos: List<LmsTodo>,
        stored: List<LmsDue>,
        now: Instant,
        notifications: List<LmsNotification> = emptyList(),
    ): List<LmsDue> {
        // 先按消息时间取最后一次有效的，再看它过没过，免得旧消息里的未来时间又冒出来
        val deadlines = notifications.asSequence()
            .filter { it.courseId > 0 && (it.activityId ?: 0) > 0 && LmsNotificationGroups.of(it.type) == LmsNotificationGroups.HOMEWORK }
            .sortedBy { it.timestamp }
            .mapNotNull { n ->
                val deadline = n.deadline?.let(::lmsInstant) ?: return@mapNotNull null
                (n.courseId to n.activityId) to NotificationDeadline(n.timestamp, deadline)
            }.toMap()
        val fetchedAt = now.toEpochMilliseconds()
        val storedByKey = stored.associateBy { it.key }
        val pending = todos.filter { it.type == HOMEWORK || it.type == EXAM }.map { t ->
            val exam = t.type == EXAM
            val old = storedByKey[Triple(t.courseId, t.id, exam)]
            val oldTimestamp = old?.deadlineNotificationAt
            // 没有来源标记的旧版缓存沿用原优先级，不能凭猜测把真实截止降级成消息里的
            val observed = t.endTime?.let(::lmsInstant)?.toString()
            val retainedAt = if (observed == null) old?.confirmedAt else null
            val confirmed = observed ?: old?.deadline?.takeIf { retainedAt != null }
            val update = deadlines[t.courseId to t.id]?.takeIf {
                !exam && confirmed == null && (oldTimestamp == null || it.timestamp > oldTimestamp)
            }
            val deadline = when {
                confirmed != null -> confirmed
                // 更正说已经截止时清掉旧的未来时间，仍保留消息时间，防止下一轮旧消息复活
                update != null -> update.deadline.takeIf { it > now }?.toString() ?: t.endTime.orEmpty()
                else -> old?.deadline ?: t.endTime.orEmpty()
            }
            LmsDue(
                courseId = t.courseId, courseName = t.courseName, activityId = t.id, title = t.title,
                deadline = deadline,
                deadlineConfirmedAt = retainedAt,
                deadlineNotificationAt = if (confirmed != null) null else update?.timestamp ?: oldTimestamp,
                fetchedAt = fetchedAt, exam = exam,
            )
        }
        val pendingKeys = pending.mapTo(HashSet()) { it.key }
        val keepAfter = now - HISTORY_KEEP
        val history = stored.filter { it.key !in pendingKeys }.mapNotNull { d ->
            when {
                !isPast(d, now) -> d.copy(submitted = true, fetchedAt = fetchedAt, deadlineConfirmedAt = d.confirmedAt)
                lmsInstant(d.deadline)?.let { it < keepAfter } == true -> null
                else -> d
            }
        }
        return pending + history
    }

    /** 两份记录合并：采集时间相同取后写入的，截止按来源单独比较；截止超过 [EXPIRE_MARGIN] 的丢掉。 */
    fun mergeDue(existing: List<LmsDue>, incoming: List<LmsDue>, now: Instant = Clock.System.now()): List<LmsDue> {
        val cutoff = now - EXPIRE_MARGIN
        return (existing + incoming).groupBy { it.key }.values
            .map { group -> group.reduce(::mergeRecord) }
            .filter { item -> lmsInstant(item.deadline)?.let { it > cutoff } ?: true }
    }

    // 首页和提醒可能从同一份快照出发。普通刷新带回的旧消息不能覆盖另一轮刚收到的更正
    private fun mergeRecord(previous: LmsDue, incoming: LmsDue): LmsDue {
        val latest = if (incoming.fetchedAt >= previous.fetchedAt) incoming else previous
        val other = if (latest === incoming) previous else incoming
        // 截止和提交状态可来自不同轮次。按真实观察时间比较，时间相同时仍以后写入为准
        val previousAt = previous.confirmedAt
        val incomingAt = incoming.confirmedAt
        val otherNotice = other.deadlineNotificationAt
        val latestNotice = latest.deadlineNotificationAt
        val source = when {
            incomingAt != null && (previousAt == null || incomingAt >= previousAt) -> incoming
            previousAt != null -> previous
            otherNotice != null && (latestNotice == null || otherNotice > latestNotice) -> other
            else -> latest
        }
        return if (source === latest) latest else latest.copy(
            deadline = source.deadline,
            deadlineNotificationAt = source.deadlineNotificationAt,
            deadlineConfirmedAt = source.confirmedAt,
        )
    }
}

/** 学校待办里看到这个截止的时刻（毫秒）；截止是消息补的或解析不了时为 null。 */
val LmsDue.confirmedAt: Long?
    get() = if (deadlineNotificationAt == null && lmsInstant(deadline) != null) deadlineConfirmedAt ?: fetchedAt else null
