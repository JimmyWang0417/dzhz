package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.CollectionRows
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/**
 * 教材书架的 JSON 落盘版（桌面与 serve 共用；Android 用 Room）。
 *
 * 一个键 [KEY_ROWS] 存整份 JSON 数组，字段名与 [Jiaocai1ShelfRecord] 的属性同名；进程内留一份快照，
 * 支持按条操作的宿主只修改对应记录。读写都在一把锁里：serve 会有并发请求。
 * 两端各用自己的店名（桌面 `jiaocai1_shelf`、serve `serve_jiaocai1_shelf`），互不读写对方的文件。
 */
class JsonJiaocai1ShelfStore(
    private val store: KeyValueStore,
    private val requirePersistence: Boolean = false,
) : Jiaocai1ShelfStore {

    private val lock = Any()
    private val rowStore = (store as? CollectionRows.Store)?.takeIf { it.supportsRows(KEY_ROWS) }

    /** 进程内的当前快照（构造时读一次，落盘后更新）。 */
    private val rows = MutableStateFlow(read())

    override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> = rows

    override suspend fun get(ssno: String): Jiaocai1ShelfRecord? =
        synchronizedBlock(lock) {
            val storage = rowStore
            if (storage == null) rows.value.firstOrNull { it.ssno == ssno }
            else storage.editRows(KEY_ROWS) {
                shelfIds(ssno).firstNotNullOfOrNull { id ->
                    find(emptyList(), id).firstNotNullOfOrNull(::decodeRow)
                }
            }
        }

    override suspend fun upsert(row: Jiaocai1ShelfRecord) {
        synchronizedBlock(lock) {
            val next = rows.value.filterNot { it.ssno == row.ssno } + row
            persist(next) {
                val id = CollectionRows.id(row.ssno)
                numericShelfId(row.ssno)?.let { delete(emptyList(), it) }
                if (find(emptyList(), id).size > 1) delete(emptyList(), id)
                upsert(emptyList(), encodeRow(row))
            }
        }
    }

    override suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int) {
        synchronizedBlock(lock) {
            saveProgress(ssno, index, at, totalPages)
        }
    }

    override suspend fun delete(ssno: String) {
        synchronizedBlock(lock) {
            persist(rows.value.filterNot { it.ssno == ssno }) {
                shelfIds(ssno).forEach { delete(emptyList(), it) }
            }
        }
    }

    /**
     * 离开阅读器时的最后一枪（`:core` 那一侧不阻塞）。
     *
     * ⚠️ 接口把它写成**非 suspend**（原实现自带页面之外的作用域）；这里就是同步落盘 ——
     * 与本类的其余写方法同一条路径，不会因为调用方那个作用域已经取消而丢这一格。
     */
    override fun saveProgressOnLeave(ssno: String, index: Int, at: Long, totalPages: Int) {
        synchronizedBlock(lock) {
            runCatching { saveProgress(ssno, index, at, totalPages) }
        }
    }

    private fun saveProgress(ssno: String, index: Int, at: Long, totalPages: Int) {
        persist(progressed(rows.value, ssno, index, at, totalPages)) {
            val progress = mapOf(
                "lastReadIndex" to JsonPrimitive(index),
                "lastReadAt" to JsonPrimitive(at),
                "totalPages" to JsonPrimitive(totalPages),
            )
            shelfIds(ssno).forEach { id ->
                update(emptyList(), id) { old -> JsonObject(old as JsonObject + progress) }
            }
        }
    }

    private fun progressed(
        current: List<Jiaocai1ShelfRecord>,
        ssno: String,
        index: Int,
        at: Long,
        totalPages: Int,
    ): List<Jiaocai1ShelfRecord> = current.map { row ->
        if (row.ssno != ssno) row
        else row.copy(lastReadIndex = index, lastReadAt = at, totalPages = totalPages)
    }

    private fun persist(next: List<Jiaocai1ShelfRecord>, edit: CollectionRows.Editor.() -> Unit) {
        val sorted = next.sortedByDescending { it.lastReadAt }
        val storage = rowStore
        // 本地文件与书架一同提交时，写盘失败不能发布新快照。
        when {
            storage != null -> storage.editRows(KEY_ROWS, edit)
            requirePersistence -> store.putStringDurably(KEY_ROWS, encode(sorted))
            else -> runCatching { store.putString(KEY_ROWS, encode(sorted)) }
        }
        rows.value = sorted
    }

    private fun read(): List<Jiaocai1ShelfRecord> {
        val raw = store.getString(KEY_ROWS) ?: return emptyList()
        val array = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        val records = array.mapNotNull(::decodeRow)
        return if (rowStore == null) records else records.sortedByDescending { it.lastReadAt }
    }

    private fun decodeRow(element: JsonElement): Jiaocai1ShelfRecord? {
        val o = element as? JsonObject ?: return null
        val ssno = o.text("ssno")
        if (ssno.isEmpty()) return null
        return Jiaocai1ShelfRecord(
            ssno = ssno,
            title = o.text("title"),
            author = o.text("author"),
            coverUrl = o.text("coverUrl"),
            totalPages = o.text("totalPages").toIntOrNull() ?: 0,
            lastReadIndex = o.text("lastReadIndex").toIntOrNull() ?: 0,
            lastReadAt = o.text("lastReadAt").toLongOrNull() ?: 0L,
            addedAt = o.text("addedAt").toLongOrNull() ?: 0L,
        )
    }

    private fun encode(items: List<Jiaocai1ShelfRecord>): String = JsonArray(items.map(::encodeRow)).toString()

    private fun shelfIds(ssno: String) = listOfNotNull(CollectionRows.id(ssno), numericShelfId(ssno))

    private fun numericShelfId(ssno: String): String? = ssno.takeIf(JSON_NUMBER::matches)?.let {
        CollectionRows.id(AppJson.parseToJsonElement(it) as JsonPrimitive)
    }

    private fun encodeRow(row: Jiaocai1ShelfRecord): JsonObject = buildJsonObject {
        put("ssno", row.ssno)
        put("title", row.title)
        put("author", row.author)
        put("coverUrl", row.coverUrl)
        put("totalPages", row.totalPages)
        put("lastReadIndex", row.lastReadIndex)
        put("lastReadAt", row.lastReadAt)
        put("addedAt", row.addedAt)
    }

    /** 缺字段 / JSON null 都当空串。 */
    private fun JsonObject.text(key: String): String {
        val v = this[key] ?: return ""
        if (v is JsonNull) return ""
        return (v as? JsonPrimitive)?.content.orEmpty()
    }

    companion object {
        private val JSON_NUMBER = Regex("-?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?")
        /** 整份书架存在这一个键下。 */
        const val KEY_ROWS = "rows"
    }
}
