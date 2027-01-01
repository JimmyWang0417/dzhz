package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** 「自建日程那张表」这条缝 —— 读写收成一组动作，怎么存由各端自己定。 */
interface CustomCourseStore {

    /** 某账号某学期的全部日程，按「星期、开始节次、分钟级开始」排序。表一变就重发。 */
    fun observeByTerm(accountId: String, termCode: String): Flow<List<CustomCourse>>

    /** 同上的一次性读。 */
    suspend fun getByTerm(accountId: String, termCode: String): List<CustomCourse>

    /** 同一学期内、同星期、且节次有交集的课程。 */
    suspend fun getConflicts(
        accountId: String,
        termCode: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
    ): List<CustomCourse>

    /** 新增，返回落库后的自增主键。 */
    suspend fun insert(course: CustomCourse): Long

    /**
     * 一次保存同账号、同学期的日程和替换项。验证在写入保护范围内读取最新日程；
     * 返回 null 表示已保存，返回列表表示有变化、需要重新确认（空列表表示冲突已消失）。
     */
    suspend fun saveTogether(
        courses: List<CustomCourse>,
        replacing: List<CustomCourse>,
        conflictsToReview: (List<CustomCourse>) -> List<CustomCourse>? = { null },
    ): List<CustomCourse>?

    suspend fun update(course: CustomCourse)

    suspend fun delete(course: CustomCourse)

    /** 某账号的全部日程（含历史学期），新的学期在前。 */
    suspend fun getAll(accountId: String): List<CustomCourse>

    /** 删除某账号的全部自定义课程（删除账号时调用）。 */
    suspend fun deleteByAccount(accountId: String)
}

/** 键值缝上的那份实现 —— 桌面端用（这一端没有 Room）。 */
class KeyValueCustomCourseStore(
    private val store: KeyValueStore,
    private val ownerAccountId: String? = null,
) : CustomCourseStore {
    private fun checkOwner(accountId: String) {
        require(ownerAccountId == null || accountId == ownerAccountId)
    }

    override fun observeByTerm(accountId: String, termCode: String): Flow<List<CustomCourse>> =
        version.map { byTerm(accountId, termCode) }.distinctUntilChanged()

    override suspend fun getByTerm(accountId: String, termCode: String): List<CustomCourse> =
        byTerm(accountId, termCode)

    override suspend fun getConflicts(
        accountId: String,
        termCode: String,
        dayOfWeek: Int,
        startSection: Int,
        endSection: Int,
    ): List<CustomCourse> = allFor(accountId)
        .filter {
            it.accountId == accountId && it.termCode == termCode && it.dayOfWeek == dayOfWeek &&
                !(it.endSection < startSection || it.startSection > endSection)
        }
        .sortedBy { it.startMinuteOfDay }

    /** 新编号按整张表分配，不能与其他账号或未归属日程相撞，也不能溢出。 */
    private fun List<CustomCourse>.checkedLastId(adding: Int): Long {
        val last = maxOf(0L, maxOfOrNull { it.id } ?: 0L)
        check(last <= Long.MAX_VALUE - adding) { "日程编号已用尽" }
        return last
    }

    override suspend fun insert(course: CustomCourse): Long = lock.withLock {
        checkOwner(course.accountId)
        val rows = all()
        val id = rows.checkedLastId(1) + 1
        write(rows + course.copy(id = id))
        id
    }

    // Import previews must fail on unreadable rows without invoking normal read recovery.
    private fun strictSnapshot(): Pair<JsonArray, List<CustomCourse>> {
        val raw = store.getString(KEY)?.let { AppJson.parseToJsonElement(it).jsonArray } ?: JsonArray(emptyList())
        return raw to raw.map { AppJson.decodeFromJsonElement<CustomCourse>(it) }
    }

    suspend fun snapshotForAppend(accountId: String): List<CustomCourse> = lock.withLock {
        checkOwner(accountId)
        strictSnapshot().second.filter { it.accountId == accountId }
    }

    /** 只在用户确认后认领旧日程。保留未来版本字段和其他账号的所有行。 */
    suspend fun claimUnassigned(
        accountId: String,
        expected: List<CustomCourse>,
        current: () -> Boolean,
    ) = lock.withLock {
        checkOwner(accountId)
        require(accountId.isNotBlank() && expected.isNotEmpty())
        val (raw, rows) = strictSnapshot()
        check(rows.filter { it.accountId.isEmpty() } == expected) { "待归属的日程已变化" }
        // 旧标签页的编辑器只按 ID 更新或删除。认领时换成全表未使用的新 ID，让旧引用失效。
        var id = rows.checkedLastId(expected.size)
        val claimed = JsonArray(raw.mapIndexed { index, row ->
            if (rows[index].accountId.isNotEmpty()) return@mapIndexed row
            JsonObject(row.jsonObject + mapOf("accountId" to JsonPrimitive(accountId), "id" to JsonPrimitive(++id)))
        }).toString()
        currentCoroutineContext().ensureActive()
        check(current()) { "当前账号已变化" }
        try {
            store.putStringDurably(KEY, claimed)
        } catch (failure: Throwable) {
            // Web 先写主表再写 #written_at。后者超配额时主表可能已落盘，必须按实际内容报告结果。
            if (failure is CancellationException || failure is Error || store.getString(KEY) != claimed) throw failure
        } finally {
            version.value++
        }
    }

    suspend fun appendIfUnchanged(
        accountId: String,
        expected: List<CustomCourse>,
        additions: List<CustomCourse>,
        current: () -> Boolean,
    ) = importIfUnchanged(accountId, expected, additions, emptyList(), current)

    /** Apply a reviewed batch atomically. Replacement IDs come from the local preview, never the file. */
    suspend fun importIfUnchanged(
        accountId: String,
        expected: List<CustomCourse>,
        additions: List<CustomCourse>,
        replacements: List<CustomCourse>,
        current: () -> Boolean,
    ) = lock.withLock {
        checkOwner(accountId)
        require(additions.isNotEmpty() || replacements.isNotEmpty())
        require(additions.all { it.accountId == accountId && it.id == 0L })
        require(replacements.all { it.accountId == accountId && it.id > 0L })
        val context = currentCoroutineContext()
        val updates = replacements.associateBy { it.id }
        require(updates.size == replacements.size)
        check(current())
        context.ensureActive()
        val (raw, rows) = strictSnapshot()
        check(rows.filter { it.accountId == accountId }.sortedBy { it.id } == expected.sortedBy { it.id })
        val targets = rows.filter { it.id in updates }
        check(targets.all { it.accountId == accountId } && targets.map { it.id }.toSet() == updates.keys &&
            targets.size == updates.size) { "自建日程归属冲突" }
        var id = rows.checkedLastId(additions.size)
        val retained = raw.mapIndexed { i, row ->
            val update = updates[rows[i].id] ?: return@mapIndexed row
            JsonObject(row.jsonObject + AppJson.encodeToJsonElement(update).jsonObject + ("id" to row.jsonObject.getValue("id")))
        }
        val merged = JsonArray(retained + additions.map { AppJson.encodeToJsonElement(it.copy(id = ++id)) })
        val text = merged.toString()
        check(current())
        context.ensureActive()
        store.putStringDurably(KEY, text)
        version.value++
    }

    override suspend fun saveTogether(
        courses: List<CustomCourse>,
        replacing: List<CustomCourse>,
        conflictsToReview: (List<CustomCourse>) -> List<CustomCourse>?,
    ): List<CustomCourse>? = lock.withLock {
        val first = courses.first()
        checkOwner(first.accountId)
        val rows = all()
        fun sameTerm(row: CustomCourse) = row.accountId == first.accountId && row.termCode == first.termCode
        require(courses.all(::sameTerm) && replacing.all(::sameTerm))
        val termRows = rows.filter(::sameTerm)
        conflictsToReview(termRows)?.let { return@withLock it }
        val additions = courses.filter { it.id == 0L }
        var lastId = rows.checkedLastId(additions.size)
        val replacedIds = replacing.map { it.id }.toSet()
        val updated = courses.filter { it.id != 0L }.associateBy { it.id }
        val targets = replacedIds + updated.keys
        check(termRows.mapTo(mutableSetOf()) { it.id }.containsAll(targets)) { "日程已删除或归属已变化" }
        val remaining = rows.filterNot { sameTerm(it) && it.id in replacedIds }
            .map { if (sameTerm(it)) updated[it.id] ?: it else it }
        val added = additions.map { it.copy(id = ++lastId) }
        store.putStringDurably(KEY, AppJson.encodeToString(remaining + added))
        version.value++
        null
    }

    override suspend fun update(course: CustomCourse) = lock.withLock {
        checkOwner(course.accountId)
        val rows = all().toMutableList()
        val index = rows.indexOfFirst { it.id == course.id && it.accountId == course.accountId }
        if (index < 0) return@withLock
        rows[index] = course
        write(rows)
    }

    override suspend fun delete(course: CustomCourse) = lock.withLock {
        checkOwner(course.accountId)
        val rows = all()
        val remaining = rows.filterNot { it.id == course.id && it.accountId == course.accountId }
        if (remaining.size != rows.size) write(remaining)
    }

    override suspend fun getAll(accountId: String): List<CustomCourse> =
        allFor(accountId)
            .sortedWith(compareByDescending<CustomCourse> { it.termCode }.thenBy { it.dayOfWeek }
                .thenBy { it.startSection }.thenBy { it.startMinuteOfDay })

    override suspend fun deleteByAccount(accountId: String) = lock.withLock {
        checkOwner(accountId)
        write(all().filterNot { it.accountId == accountId })
        // 另存的那份读不全的原文里，认得出是这个账号的也删掉
        val broken = store.getString(BROKEN_KEY) ?: return@withLock
        val elements = runCatching { AppJson.parseToJsonElement(broken).jsonArray }.getOrNull() ?: return@withLock
        val rest = elements.filterNot { (it as? JsonObject)?.get("accountId").safeStringOrNull() == accountId }
        if (rest.size != elements.size) store.putStringDurably(BROKEN_KEY, if (rest.isEmpty()) null else JsonArray(rest).toString())
    }

    /** 同 [getByTerm]，只是手上没有账号原文、只能判断是不是（网页端只记了归属的摘要）。 */
    suspend fun getByTerm(termCode: String, owned: (accountId: String) -> Boolean): List<CustomCourse> = byTerm(termCode, owned)

    private fun allFor(accountId: String): List<CustomCourse> {
        checkOwner(accountId)
        return all().filter { it.accountId == accountId }
    }

    private fun byTerm(accountId: String, termCode: String): List<CustomCourse> {
        checkOwner(accountId)
        return byTerm(termCode) { it == accountId }
    }

    private fun byTerm(termCode: String, owned: (String) -> Boolean): List<CustomCourse> =
        all().filter { it.termCode == termCode && (ownerAccountId == null || it.accountId == ownerAccountId) && owned(it.accountId) }
            .sortedWith(compareBy<CustomCourse> { it.dayOfWeek }.thenBy { it.startSection }
                .thenBy { it.startMinuteOfDay })

    /**
     * 逐条解码：坏掉的那几条跳过，其余照常可用。只要有读不出来的，原文先另存一份再说——
     * 以前整份解不开就当空表，下一次写入拿空表覆盖，全部自建日程就没了。
     */
    private fun all(): List<CustomCourse> {
        val raw = store.getString(KEY) ?: return emptyList()
        val elements = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull()
        val rows = elements?.mapNotNull { runCatching { AppJson.decodeFromJsonElement<CustomCourse>(it) }.getOrNull() }
        if (rows == null || rows.size != elements.size) keepUnreadable(raw)
        return rows.orEmpty()
    }

    /** 读不全的原文留在 [BROKEN_KEY]（同一份只存一次），写入照常进行而不丢它。 */
    private fun keepUnreadable(raw: String) {
        if (store.getString(BROKEN_KEY) == raw) return
        Log.w("CustomCourseStore", "自建日程有 ${raw.length} 字节读不全，原文另存到 $BROKEN_KEY")
        store.putStringDurably(BROKEN_KEY, raw)
    }

    private fun write(rows: List<CustomCourse>) {
        store.putString(KEY, AppJson.encodeToString(rows))
        version.value++
    }

    companion object {
        // 同一份课程表可能被多个 Store 实例访问。
        private val lock = Mutex()
        private val version = MutableStateFlow(0L)

        /** 落盘键。桌面端这份文件里只有这一个键。 */
        const val KEY = "custom_courses"

        /** 读不全时原文的备份。 */
        const val BROKEN_KEY = "custom_courses.unreadable"
    }
}
