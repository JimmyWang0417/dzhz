package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put

/**
 * 教材书架的 JSON 落盘版（桌面与 serve 共用；Android 用 Room）。
 *
 * 一个键 [KEY_ROWS] 存整份 JSON 数组，字段名与 [Jiaocai1ShelfRecord] 的属性同名；进程内留一份快照，
 * 每次写整份落盘（按最近阅读倒序）。读写都在一把锁里：serve 会有并发请求。
 * 两端各用自己的店名（桌面 `jiaocai1_shelf`、serve `serve_jiaocai1_shelf`），互不读写对方的文件。
 */
class JsonJiaocai1ShelfStore(
    private val store: KeyValueStore,
    private val requirePersistence: Boolean = false,
) : Jiaocai1ShelfStore {

    private val lock = Any()

    /** 进程内的当前快照（构造时读一次；每次写整份落盘）。 */
    private val rows = MutableStateFlow(read())

    override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> = rows

    override suspend fun get(ssno: String): Jiaocai1ShelfRecord? =
        synchronizedBlock(lock) { rows.value.firstOrNull { it.ssno == ssno } }

    override suspend fun upsert(row: Jiaocai1ShelfRecord) {
        synchronizedBlock(lock) {
            write(rows.value.filterNot { it.ssno == row.ssno } + row)
        }
    }

    override suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int) {
        synchronizedBlock(lock) {
            write(progressed(rows.value, ssno, index, at, totalPages))
        }
    }

    override suspend fun delete(ssno: String) {
        synchronizedBlock(lock) {
            write(rows.value.filterNot { it.ssno == ssno })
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
            runCatching { write(progressed(rows.value, ssno, index, at, totalPages)) }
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

    private fun write(next: List<Jiaocai1ShelfRecord>) {
        val sorted = next.sortedByDescending { it.lastReadAt }
        // 本地文件与书架一同提交时，写盘失败不能发布新快照；其余场景沿用尽力落盘语义。
        if (requirePersistence) store.putStringDurably(KEY_ROWS, encode(sorted))
        else runCatching { store.putString(KEY_ROWS, encode(sorted)) }
        rows.value = sorted
    }

    private fun read(): List<Jiaocai1ShelfRecord> {
        val raw = store.getString(KEY_ROWS) ?: return emptyList()
        val array = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val ssno = o.text("ssno")
            if (ssno.isEmpty()) return@mapNotNull null
            Jiaocai1ShelfRecord(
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
    }

    private fun encode(items: List<Jiaocai1ShelfRecord>): String = buildJsonArray {
        items.forEach { row ->
            add(
                buildJsonObject {
                    put("ssno", row.ssno)
                    put("title", row.title)
                    put("author", row.author)
                    put("coverUrl", row.coverUrl)
                    put("totalPages", row.totalPages)
                    put("lastReadIndex", row.lastReadIndex)
                    put("lastReadAt", row.lastReadAt)
                    put("addedAt", row.addedAt)
                },
            )
        }
    }.toString()

    /** 缺字段 / JSON null 都当空串。 */
    private fun JsonObject.text(key: String): String {
        val v = this[key] ?: return ""
        if (v is JsonNull) return ""
        return (v as? JsonPrimitive)?.content.orEmpty()
    }

    companion object {
        /** 整份书架存在这一个键下。 */
        const val KEY_ROWS = "rows"
    }
}
