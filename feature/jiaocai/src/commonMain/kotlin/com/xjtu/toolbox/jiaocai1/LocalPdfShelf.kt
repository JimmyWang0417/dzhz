package com.xjtu.toolbox.jiaocai1

import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** A signed-out reader only shows files that were imported on this device. */
class LocalOnlyShelf(private val store: Jiaocai1ShelfStore) : Jiaocai1ShelfStore by store {
    override fun observeAll(): Flow<List<Jiaocai1ShelfRecord>> =
        store.observeAll().map { rows -> rows.filter { isLocalPdfSsno(it.ssno) } }
}

fun localPdfShelfRecord(
    ssno: String,
    title: String,
    pageCount: Int,
    time: Long,
    existing: Jiaocai1ShelfRecord?,
): Jiaocai1ShelfRecord {
    require(pageCount > 0)
    return existing?.copy(
        totalPages = pageCount,
        lastReadIndex = existing.lastReadIndex.coerceIn(0, pageCount - 1),
        lastReadAt = time,
    ) ?: Jiaocai1ShelfRecord(
        ssno = ssno,
        title = title,
        author = JiaocaiStrings.current.localPdfAuthor,
        coverUrl = "",
        totalPages = pageCount,
        lastReadIndex = 0,
        lastReadAt = time,
        addedAt = time,
    )
}
