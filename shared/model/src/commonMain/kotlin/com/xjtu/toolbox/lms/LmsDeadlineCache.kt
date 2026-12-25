package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.rowEditorFor
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.util.AppJson
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import kotlin.time.Clock

private const val TAG = "LmsDueStore"

/** One account's deadline history. The caller publishes the merged snapshot to the inbox. */
object LmsDeadlineCache {
    const val KEY = "lms_due_items"
    private const val WITH_SOURCE = "lms_due_items_v2"
    private val EXPIRE_MARGIN = 8.days
    private val HISTORY_KEEP = 30.days
    private const val HOMEWORK = "homework"
    private const val EXAM = "exam"
    private val LmsDue.key get() = Triple(courseId, activityId, exam)

    fun isPast(d: LmsDue, now: Instant) = lmsInstant(d.deadline)?.let { it <= now } == true

    /**
     * 学校待办与盘上旧记录合并。身份与 [LmsDeadlineCache] 一致：（课、编号、是否测试），同一门课里作业和测试可以同号。
     *
     * 在待办里的一律算没交；截止解析不了就沿用旧记录的截止，没有旧记录就留原文（解析不了的截止各处都当「没到」）。
     * 不在待办里的旧记录：截止没到就是交了；截止已过的原样留着，[HISTORY_KEEP] 之后清掉。
     */
    fun merge(todos: List<LmsTodo>, stored: List<LmsDue>, now: Instant): List<LmsDue> {
        val fetchedAt = now.toEpochMilliseconds()
        val storedByKey = stored.associateBy { it.key }
        val pending = todos.filter { it.type == HOMEWORK || it.type == EXAM }.map { t ->
            val exam = t.type == EXAM
            val parsed = t.endTime?.let(::lmsInstant)?.toString()
            LmsDue(
                courseId = t.courseId, courseName = t.courseName, activityId = t.id, title = t.title,
                deadline = parsed ?: storedByKey[Triple(t.courseId, t.id, exam)]?.deadline ?: t.endTime.orEmpty(),
                fetchedAt = fetchedAt, exam = exam,
            )
        }
        val pendingKeys = pending.mapTo(HashSet()) { it.key }
        val keepAfter = now - HISTORY_KEEP
        val history = stored.filter { it.key !in pendingKeys }.mapNotNull { d ->
            when {
                !isPast(d, now) -> d.copy(submitted = true, fetchedAt = fetchedAt)
                lmsInstant(d.deadline)?.let { it < keepAfter } == true -> null
                else -> d
            }
        }
        return pending + history
    }

    private fun store(account: String): KeyValueStore =
        keyValueStore("lms_due" + com.xjtu.toolbox.platform.collectionSuffix(account.ifEmpty { null }))

    fun clear(account: String) = store(account).clear()

    fun save(items: List<LmsDue>, account: String): List<LmsDue>? {
        if (items.isEmpty()) return null
        return runCatching {
            saveTo(store(account), items, Clock.System.now())
        }.onFailure { Log.w(TAG, "作业截止缓存写入失败", it) }.getOrNull()
    }

    fun load(account: String): List<LmsDue> = runCatching { readItems(store(account)) }.getOrDefault(emptyList())

    fun find(account: String, courseId: Int, activityId: Int, exam: Boolean): LmsDue? =
        runCatching { findIn(store(account), courseId, activityId, exam) }.getOrNull()

    private fun activeKey(kv: KeyValueStore): String =
        if (kv.contains(WITH_SOURCE)) WITH_SOURCE else KEY

    internal fun findIn(kv: KeyValueStore, courseId: Int, activityId: Int, exam: Boolean): LmsDue? {
        val key = activeKey(kv)
        val rows = kv.rowEditorFor(key)
        return if (rows == null) readItems(kv).filter { it.key == Triple(courseId, activityId, exam) }
            .maxByOrNull { it.fetchedAt }
        else rows.editRows(key) {
            find(emptyList(), CollectionRows.dueId(courseId, activityId, exam))
                .mapNotNull { runCatching { AppJson.decodeFromJsonElement<LmsDue>(it) }.getOrNull() }
                .maxByOrNull { it.fetchedAt }
        }
    }

    internal fun saveTo(kv: KeyValueStore, items: List<LmsDue>, now: Instant): List<LmsDue> {
        val key = activeKey(kv)
        val rows = kv.rowEditorFor(key)
        if (rows == null) return kv.withFreshSnapshot {
            val target = activeKey(kv)
            val next = mergeDue(readItems(kv), items, now)
            writeItems(kv, next, target)
            next
        }
        return rows.editRows(key) {
            val raw = mutableMapOf<LmsDue, JsonElement>()
            val elements = (get(emptyList()) as? JsonArray).orEmpty()
            val existing = runCatching {
                elements.map { element ->
                    AppJson.decodeFromJsonElement<LmsDue>(element).also { item ->
                        if (item !in raw) raw[item] = element
                    }
                }
            }.onFailure {
                raw.clear()
                Log.w(TAG, "作业截止缓存解析失败", it)
            }.getOrDefault(emptyList())
            val next = mergeDue(existing, items, now)
            put(emptyList(), JsonArray(next.map { raw[it] ?: AppJson.encodeToJsonElement(it) }))
            next
        }
    }

    private fun readItems(kv: KeyValueStore): List<LmsDue> {
        return (kv.getString(WITH_SOURCE) ?: kv.getString(KEY))?.let { decode(it) }.orEmpty()
    }

    private fun writeItems(kv: KeyValueStore, items: List<LmsDue>, key: String = KEY) {
        kv.putString(key, AppJson.encodeToString(items))
    }

    private fun decode(raw: String): List<LmsDue> =
        runCatching { AppJson.decodeFromString<List<LmsDue>>(raw) }
            .onFailure { Log.w(TAG, "作业截止缓存解析失败", it) }
            .getOrDefault(emptyList())

    fun mergeDue(
        existing: List<LmsDue>,
        incoming: List<LmsDue>,
        now: Instant = Clock.System.now(),
    ): List<LmsDue> {
        val cutoff = now - EXPIRE_MARGIN
        return (existing + incoming)
            .groupBy { Triple(it.courseId, it.activityId, it.exam) }
            .values
            .map { group -> group.maxBy { it.fetchedAt } }
            .filter { item -> lmsInstant(item.deadline)?.let { it > cutoff } ?: true }
    }
}
