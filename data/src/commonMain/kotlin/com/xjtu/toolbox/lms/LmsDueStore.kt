package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import java.time.Duration
import java.time.Instant

private const val TAG = "LmsDueStore"

/**
 * 作业截止时间的落盘缓存。
 *
 * 这里只读写缓存，不发请求；采集都经 [LmsDueCollector]。Android 由首页刷新（最新学期）和截止提醒
 * Worker（全部课）写入；桌面和 serve 在读缓存前调 [LmsDueCollector.refreshIfStale]，按 TTL 节流、
 * 静默登录，登不上就照旧读旧缓存。各写入方覆盖的课程范围不一样，所以按 (courseId, activityId) 合并，不能直接覆盖。
 *
 * ## 为什么不在 `:app`
 *
 * 原来这份缓存长在 `:app`（`DataCache` + `android.content.Context`），只有 Android 用得上
 * ⇒ 桌面与 web 的日程页「接下来」一栏永远是空的。现在落到 `:data` 并改用共享的
 * [keyValueStore] 缝：Android 走 SharedPreferences、桌面走 properties 文件，同一份代码。
 * `:app` 只剩接线点（谁在什么时候拉数）。
 *
 * 老版本放在 `data_cache<账号后缀>/` 里的那份不用搬：`DataCache.clearIfPackageChanged` 每次换包
 * 都会先清掉 `data_cache*`，升级后旧文件已不存在。
 */
object LmsDueStore {

    /** 兼容已有缓存。旧版写回时会丢掉通知来源，因此新版单独写入，首次读取才回退到旧键。 */
    const val KEY = "lms_due_items"
    private const val WITH_SOURCE = "lms_due_items_v2"
    private const val EARLY_CONFIRMATIONS = "lms_due_early_confirmations"
    private val writeLock = Any()

    /**
     * 截止早于「现在减 8 天」的条目丢掉。周报要数「本周截止 N 份、交了几份」（往回 7 天），
     * 只留 1 天的话周报永远只数到最近一天（#1008）。日程页只看最近的，自己再按 1 天筛。
     */
    private val EXPIRE_MARGIN: Duration = Duration.ofDays(8)

    private fun store(account: String): KeyValueStore =
        keyValueStore("lms_due" + AccountContext.suffixFor(account.ifEmpty { null }))

    /** 两处写入都成功才算采集完成。任一步失败都交给调用方重试，空列表也要同步清掉旧待办。 */
    fun save(items: List<LmsDue>, account: String): List<LmsDue> = synchronized(writeLock) {
        val kv = store(account)
        val now = Instant.now()
        val early = earlyConfirmations(kv, now)
        val merged = mergeDue(readItems(kv), items, now).map { item ->
            val at = early["${item.courseId}:${item.activityId}"]
            if (at == null || item.exam) item else item.confirmed(at)
        }
        persist(kv, merged, account)
        merged
    }

    /** 只更新这门课的这份作业，原截止与截止来源不变。与首页、提醒共用一把锁和待办发布路径。 */
    fun confirmSubmitted(account: String, courseId: Int, activityId: Int) = synchronized(writeLock) {
        val kv = store(account)
        val current = readItems(kv)
        val now = Instant.now()
        if (current.none { it.courseId == courseId && it.activityId == activityId && !it.exam }) {
            // 首次采集还没返回。只在本账号记下确认时间，不往日程或周报里插入空标题的作业。
            val early = earlyConfirmations(kv, now) + ("$courseId:$activityId" to now.toEpochMilli())
            kv.putStringDurably(EARLY_CONFIRMATIONS, AppJson.encodeToString(early))
            return@synchronized
        }
        // 可能上次截止已落盘、收纳写入失败。即使状态未变也要重新发布。
        persist(kv, confirmSubmitted(current, courseId, activityId, now.toEpochMilli()), account)
    }

    private fun earlyConfirmations(kv: KeyValueStore, now: Instant): Map<String, Long> {
        val raw = kv.getString(EARLY_CONFIRMATIONS) ?: return emptyMap()
        val valid = now.minus(EXPIRE_MARGIN).toEpochMilli()..now.toEpochMilli()
        return runCatching { AppJson.decodeFromString<Map<String, Long>>(raw) }
            .onFailure { Log.w(TAG, "Failed to parse LMS confirmations", it) }
            .getOrNull().orEmpty().filterValues { it in valid }
    }

    internal fun confirmSubmitted(items: List<LmsDue>, courseId: Int, activityId: Int, observedAt: Long) =
        items.map { item ->
            if (item.courseId == courseId && item.activityId == activityId && !item.exam) item.confirmed(observedAt)
            else item
        }

    // 再次确认也要推进提交时间，截止的原始观察时间不随之改变。更新的退回重交仍优先。
    private fun LmsDue.confirmed(at: Long): LmsDue =
        if (fetchedAt > at) this else copy(submitted = true, fetchedAt = at, deadlineConfirmedAt = confirmedAt)

    private fun persist(kv: KeyValueStore, merged: List<LmsDue>, account: String) {
        kv.putStringDurably(WITH_SOURCE, AppJson.encodeToString(merged))
        InboxStore.setTodosDurably(
            InboxCategories.LMS,
            OwnInbox.lmsTodos(merged),
            account.ifEmpty { null },
        )
    }

    fun load(account: String): List<LmsDue> = runCatching { readItems(store(account)) }.getOrDefault(emptyList())

    private fun readItems(kv: KeyValueStore): List<LmsDue> {
        return (kv.getString(WITH_SOURCE) ?: kv.getString(KEY))?.let { decode(it) }.orEmpty()
    }

    private fun decode(raw: String): List<LmsDue> =
        runCatching { AppJson.decodeFromString<List<LmsDue>>(raw) }
            .onFailure { Log.w(TAG, "Failed to parse LMS deadline cache", it) }
            .getOrDefault(emptyList())

    /**
     * 按 (courseId, activityId, exam) 合并：采集时间相同取后写入的，截止来源单独比较。
     * 截止超过 [EXPIRE_MARGIN] 的记录不再参与周报。
     *
     * 公开而非 internal：`:app` 的既有单测（`LmsDueStoreTest` / `InboxTest`）直接调它，
     * 那两个测试逐字不动地留着当成这条规则的契约。
     */
    fun mergeDue(
        existing: List<LmsDue>,
        incoming: List<LmsDue>,
        now: Instant = Instant.now(),
    ): List<LmsDue> {
        val cutoff = now.minus(EXPIRE_MARGIN)
        return (existing + incoming)
            .groupBy { Triple(it.courseId, it.activityId, it.exam) }
            .values
            .map { group -> group.reduce(::mergeRecord) }
            .filter { item -> runCatching { Instant.parse(item.deadline) }.getOrNull()?.isAfter(cutoff) ?: true }
    }

    // 首页和提醒可能从同一份快照出发。普通刷新带回的旧通知不能覆盖另一轮刚收到的更正。
    private fun mergeRecord(previous: LmsDue, incoming: LmsDue): LmsDue {
        val latest = if (incoming.fetchedAt >= previous.fetchedAt) incoming else previous
        val other = if (latest === incoming) previous else incoming
        // 截止和提交状态可来自不同轮次。按真实观察时间比较，时间相同时仍以后写入为准。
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

internal val LmsDue.confirmedAt: Long?
    get() = if (deadlineNotificationAt == null && LmsDueCollector.parseDeadline(deadline) != null) {
        deadlineConfirmedAt ?: fetchedAt
    } else null
