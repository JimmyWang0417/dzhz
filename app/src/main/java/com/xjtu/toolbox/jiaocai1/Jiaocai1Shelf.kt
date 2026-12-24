package com.xjtu.toolbox.jiaocai1

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "jiaocai1_shelf")
data class Jiaocai1ShelfEntity(
    @PrimaryKey val ssno: String,
    val title: String,
    val author: String,
    val coverUrl: String,
    val totalPages: Int,
    val lastReadIndex: Int,
    val lastReadAt: Long,
    val addedAt: Long,
)

data class ShelfPreviewRow(
    val title: String,
    val totalPages: Int,
    val lastReadIndex: Int,
    val bookCount: Int,
)

@Dao
interface Jiaocai1ShelfDao {
    // 旧逻辑先按阅读时间倒序，再按阅读/添加时间的较大者稳定排序。
    // 总数和明细取自同一快照，空书架与原先一样不生成卡片。
    @Query("""
        SELECT title, totalPages, lastReadIndex, (SELECT COUNT(*) FROM jiaocai1_shelf) AS bookCount
        FROM jiaocai1_shelf
        ORDER BY MAX(lastReadAt, addedAt) DESC, lastReadAt DESC, rowid ASC
        LIMIT 4
    """)
    suspend fun homePreview(): List<ShelfPreviewRow>

    @Query("SELECT * FROM jiaocai1_shelf ORDER BY lastReadAt DESC")
    fun observeAll(): Flow<List<Jiaocai1ShelfEntity>>

    @Query("SELECT * FROM jiaocai1_shelf WHERE ssno = :ssno")
    suspend fun get(ssno: String): Jiaocai1ShelfEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(row: Jiaocai1ShelfEntity)

    @Query(
        """
        UPDATE jiaocai1_shelf
        SET lastReadIndex = :index, lastReadAt = :at, totalPages = :totalPages
        WHERE ssno = :ssno
        """
    )
    suspend fun updateProgress(ssno: String, index: Int, at: Long, totalPages: Int)

    @Query("DELETE FROM jiaocai1_shelf WHERE ssno = :ssno")
    suspend fun delete(ssno: String)

}
