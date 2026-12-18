package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray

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
        require(ownerAccountId == null || ownerAccountId == accountId)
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
    ): List<CustomCourse> {
        checkOwner(accountId)
        return all().filter {
            it.accountId == accountId && it.termCode == termCode && it.dayOfWeek == dayOfWeek &&
                !(it.endSection < startSection || it.startSection > endSection)
        }.sortedBy { it.startMinuteOfDay }
    }

    override suspend fun insert(course: CustomCourse): Long = lock.withLock {
        checkOwner(course.accountId)
        val rows = all()
        val id = (rows.maxOfOrNull { it.id } ?: 0L) + 1
        write(rows + course.copy(id = id))
        id
    }

    override suspend fun saveTogether(
        courses: List<CustomCourse>,
        replacing: List<CustomCourse>,
        conflictsToReview: (List<CustomCourse>) -> List<CustomCourse>?,
    ): List<CustomCourse>? = lock.withLock {
        courses.forEach { checkOwner(it.accountId) }
        replacing.forEach { checkOwner(it.accountId) }
        val rows = all()
        val first = courses.first()
        val termRows = rows.filter { it.accountId == first.accountId && it.termCode == first.termCode }
        conflictsToReview(termRows)?.let { return@withLock it }
        var lastId = rows.maxOfOrNull { it.id } ?: 0L
        val replacedIds = replacing.map { it.id }.toSet()
        val updated = courses.filter { it.id != 0L }.associateBy { it.id }
        val remaining = rows.filterNot { it.id in replacedIds }.map { updated[it.id] ?: it }
        val added = courses.filter { it.id == 0L }.map { it.copy(id = ++lastId) }
        store.putStringDurably(KEY, AppJson.encodeToString(remaining + added))
        version.value++
        null
    }

    override suspend fun update(course: CustomCourse) = lock.withLock {
        checkOwner(course.accountId)
        write(all().map { if (it.id == course.id) course else it })
    }

    override suspend fun delete(course: CustomCourse) = lock.withLock {
        checkOwner(course.accountId)
        write(all().filterNot { it.id == course.id })
    }

    override suspend fun getAll(accountId: String): List<CustomCourse> {
        checkOwner(accountId)
        return all().filter { it.accountId == accountId }
            .sortedWith(compareByDescending<CustomCourse> { it.termCode }.thenBy { it.dayOfWeek }
                .thenBy { it.startSection }.thenBy { it.startMinuteOfDay })
    }

    override suspend fun deleteByAccount(accountId: String) = lock.withLock {
        checkOwner(accountId)
        write(all().filterNot { it.accountId == accountId })
    }

    private fun byTerm(accountId: String, termCode: String): List<CustomCourse> {
        checkOwner(accountId)
        return all().filter { it.accountId == accountId && it.termCode == termCode }
            .sortedWith(compareBy<CustomCourse> { it.dayOfWeek }.thenBy { it.startSection }
                .thenBy { it.startMinuteOfDay })
    }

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
        val revisions: kotlinx.coroutines.flow.StateFlow<Long> get() = version

        /** 落盘键。桌面端这份文件里只有这一个键。 */
        const val KEY = "custom_courses"

        /** 读不全时原文的备份。 */
        const val BROKEN_KEY = "custom_courses.unreadable"
    }
}
