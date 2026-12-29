package com.xjtu.toolbox.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update

/** group 区分同一份数据的不同字段，position 为整个键内的顺序。 */
data class RecordPart(
    val group: String,
    val id: String,
    val position: Int,
    val payload: String,
    /** 仅单行且可解析的图书馆状态参与按时间裁剪。 */
    val timestamp: Long? = null,
)

/** 单独记录键的存在性，保证空集合不会被当作从未迁移过的键。 */
@Entity(tableName = "record_keys", primaryKeys = ["store", "name"])
data class RecordKey(val store: String, val name: String)

@Entity(
    tableName = "record_parts",
    primaryKeys = ["store", "name", "group", "id"],
    indices = [
        Index(value = ["store", "name", "position"]),
        Index(value = ["store", "name", "timestamp"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = RecordKey::class,
            parentColumns = ["store", "name"],
            childColumns = ["store", "name"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class RecordRow(@Embedded val owner: RecordKey, @Embedded val part: RecordPart)

data class RecordOrder(@Embedded val owner: RecordKey, val group: String, val id: String, val position: Int)

@Dao
abstract class RecordDao {
    @Query("SELECT DISTINCT store FROM record_keys")
    protected abstract fun storeNames(): List<String>

    @Query("SELECT name FROM record_keys WHERE store = :store")
    protected abstract fun keyNames(store: String): List<String>

    fun stores(): Set<String> = storeNames().toSet()
    fun keys(store: String): Set<String> = keyNames(store).toSet()

    @Query("SELECT EXISTS(SELECT 1 FROM record_keys WHERE store = :store AND name = :key)")
    protected abstract fun exists(store: String, key: String): Boolean

    @Query("SELECT `group`, id, position, payload, timestamp FROM record_parts WHERE store = :store AND name = :key ORDER BY position")
    protected abstract fun parts(store: String, key: String): List<RecordPart>

    @Transaction
    open fun read(store: String, key: String): List<RecordPart>? =
        if (exists(store, key)) parts(store, key) else null

    @Query("DELETE FROM record_keys WHERE store = :store")
    protected abstract fun clearStore(store: String)

    @Delete
    protected abstract fun deleteKey(key: RecordKey)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract fun ensureKey(key: RecordKey)

    @Delete
    protected abstract fun deleteRows(rows: List<RecordRow>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract fun saveRows(rows: List<RecordRow>)

    @Update(entity = RecordRow::class)
    protected abstract fun moveRows(rows: List<RecordOrder>)

    // 旧档含无法识别的记录或分片时，由原业务逻辑决定如何解码，不能只删掉其中几行。
    @Query("SELECT NOT EXISTS(SELECT 1 FROM record_parts WHERE store = :store AND name = 'marks' AND timestamp IS NULL)")
    abstract fun supportsMarks(store: String): Boolean

    @Query("SELECT payload FROM record_parts WHERE store = :store AND name = 'marks' ORDER BY position DESC LIMIT 1")
    abstract fun lastMark(store: String): String?

    @Query("DELETE FROM record_parts WHERE store = :store AND name = 'marks' AND timestamp <= :oldestExclusive")
    protected abstract fun expireMarks(store: String, oldestExclusive: Long)

    @Query("SELECT MAX(position) FROM record_parts WHERE store = :store AND name = 'marks'")
    protected abstract fun lastPosition(store: String): Int?

    @Query("SELECT EXISTS(SELECT 1 FROM record_parts WHERE store = :store AND name = 'marks' AND timestamp = :at)")
    protected abstract fun hasTimestamp(store: String, at: Long): Boolean

    @Query(
        """DELETE FROM record_parts WHERE store = :store AND name = 'marks' AND position <= (
            SELECT position FROM record_parts WHERE store = :store AND name = 'marks'
            ORDER BY position DESC LIMIT 1 OFFSET :keep
        )"""
    )
    protected abstract fun trimMarks(store: String, keep: Int)

    @Insert
    protected abstract fun addRow(row: RecordRow)

    /** 按时间过期，按追加顺序保留最后几条。系统时钟回拨和同毫秒多条都不能覆盖旧记录。 */
    @Transaction
    open fun appendMark(store: String, payload: String, at: Long, oldestExclusive: Long, maxMarks: Int) {
        require(maxMarks > 0)
        check(supportsMarks(store))
        val owner = RecordKey(store, "marks")
        ensureKey(owner)
        expireMarks(store, oldestExclusive)
        val previous = lastPosition(store) ?: -1
        check(previous < Int.MAX_VALUE)
        val position = previous + 1
        val id = if (hasTimestamp(store, at)) "#$position:$at" else at.toString()
        addRow(RecordRow(owner, RecordPart("list", id, position, payload, at)))
        trimMarks(store, maxMarks)
    }

    @Query("SELECT MIN(position) FROM record_parts WHERE store = :store AND name = 'tickets'")
    protected abstract fun firstTicket(store: String): Int?

    @Query("""
        SELECT EXISTS(SELECT 1 FROM record_parts WHERE store = :store AND name = 'tickets'
            AND (`group` IN ('raw', 'rating') OR (`group` = 'list' AND id = :id)))
    """)
    protected abstract fun requiresTicketRewrite(store: String, id: String): Boolean

    /** 前插工单不读取未设上限的历史正文，也不搬动原有序号。 */
    @Transaction
    open fun prependTicket(store: String, id: String, payload: String): Boolean {
        if (requiresTicketRewrite(store, id)) return false
        val first = firstTicket(store) ?: 0
        if (first == Int.MIN_VALUE) return false
        val owner = RecordKey(store, "tickets")
        ensureKey(owner)
        addRow(RecordRow(owner, RecordPart("list", id, first - 1, payload)))
        return true
    }

    /** 与 Editor 相同，先清空再应用同批变更。失败时连空键标记一起回滚。 */
    @Transaction
    open fun applyChanges(store: String, clear: Boolean, changes: Map<String, List<RecordPart>?>) {
        if (clear) clearStore(store)
        for ((key, next) in changes) {
            val owner = RecordKey(store, key)
            if (next == null) {
                deleteKey(owner)
                continue
            }
            ensureKey(owner)
            val old = parts(store, key).associateByTo(HashMap()) { it.group to it.id }
            val seen = HashSet<Pair<String, String>>()
            val writes = mutableListOf<RecordRow>()
            val moves = mutableListOf<RecordOrder>()
            for (part in next) {
                val identity = part.group to part.id
                require(seen.add(identity)) { "同一分组内的记录 ID 必须唯一" } // l10n-ignore
                val previous = old.remove(identity)
                if (previous == null || previous.payload != part.payload || previous.timestamp != part.timestamp) {
                    writes += RecordRow(owner, part)
                } else if (previous.position != part.position) {
                    moves += RecordOrder(owner, part.group, part.id, part.position)
                }
            }
            if (old.isNotEmpty()) deleteRows(old.values.map { RecordRow(owner, it) })
            if (writes.isNotEmpty()) saveRows(writes)
            if (moves.isNotEmpty()) moveRows(moves)
        }
    }
}

/** 与应用原有数据库分开升级，旧版仍可打开原数据库。 */
@Database(entities = [RecordKey::class, RecordRow::class], version = 1, exportSchema = false)
abstract class RecordDatabase : RoomDatabase() {
    abstract fun records(): RecordDao

    companion object {
        fun open(context: Context): RecordDatabase =
            Room.databaseBuilder(context.applicationContext, RecordDatabase::class.java, "records.db").build()
    }
}
