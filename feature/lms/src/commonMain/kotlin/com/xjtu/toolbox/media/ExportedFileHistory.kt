package com.xjtu.toolbox.media

import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.platform.KeyValueStore
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray

/** 用户另存的文件记录。调用方按账号提供独立的 [store]。 */
class ExportedFileHistory(
    override val accountId: String?,
    private val store: KeyValueStore,
    private val available: suspend (String) -> Boolean = { true },
    private val openFile: (String) -> Unit,
) : DownloadedFilesHost {
    override val removesRecordsOnly: Boolean get() = true

    /** 仅在系统保存成功后登记。存储失败时由调用方获知。 */
    suspend fun record(file: DownloadedFile, isCurrent: () -> Boolean = { true }) {
        val local = requireNotNull(file.localRecordOrNull()) { "另存记录需要本地文件 URI 和有效文件名" } // l10n-ignore
        update { rows ->
            check(isCurrent()) { "账号状态已变化" } // l10n-ignore
            (listOf(local) + rows.filterNot { it.uri == local.uri }).latest()
        }
    }

    /** 选择器返回已完成写入的 URI 后，区分文件保存和历史登记的结果。 */
    suspend fun recordLmsExport(file: DownloadedFile, isCurrent: () -> Boolean): LmsDownloadResult {
        if (file.uri.isEmpty() || !isCurrent()) throw CancellationException()
        if (file.category != DownloadedFile.CATEGORY_LMS || file.localRecordOrNull() == null) return LmsDownloadResult.Failed
        val result = try {
            record(file, isCurrent)
            LmsDownloadResult.Ok
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            LmsDownloadResult.SavedWithoutRecord
        }
        if (!isCurrent()) throw CancellationException()
        return result
    }

    fun records(): List<DownloadedFile> = runCatching { read() }.getOrDefault(emptyList())

    fun contains(uri: String): Boolean = records().any { it.uri == uri }

    override suspend fun list(): List<DownloadedFile> = records()

    override suspend fun findDownloaded(name: String, size: Long): DownloadedFile? =
        records().firstOrNull { it.category == DownloadedFile.CATEGORY_LMS &&
            it.matchesUpload(name, size) && available(it.uri) }

    override fun open(record: DownloadedFile) {
        if (contains(record.uri)) openFile(record.uri)
    }

    override suspend fun delete(record: DownloadedFile) = deleteAll(listOf(record))

    override suspend fun deleteAll(records: List<DownloadedFile>) {
        val uris = records.mapTo(hashSetOf()) { it.uri }
        if (uris.isEmpty()) return
        update { rows -> rows.filterNot { it.uri in uris } }
    }

    private fun read(): List<DownloadedFile> {
        val raw = store.getString(KEY) ?: return emptyList()
        val array = runCatching { AppJson.parseToJsonElement(raw) as? JsonArray }.getOrNull()
            ?: return emptyList()
        return array.mapNotNull { element ->
            runCatching { AppJson.decodeFromJsonElement(DownloadedFile.serializer(), element) }
                .getOrNull()?.localRecordOrNull()
        }.latest()
    }

    private suspend fun update(transform: (List<DownloadedFile>) -> List<DownloadedFile>) {
        // 与 FileStore 的平台锁独立。多个实例共用 store 时，读改写也由同一个 Mutex 串行化。
        writeLock.withLock {
            val before = read()
            val after = transform(before)
            if (after != before) store.putStringDurably(KEY, AppJson.encodeToString(after))
        }
    }

    companion object {
        /** Serialize account cleanup with any in-flight record update. */
        suspend fun clear(store: KeyValueStore) {
            writeLock.withLock { store.putStringDurably(KEY, null) }
        }

        private const val KEY = "exported_file_history"
        private const val HISTORY_LIMIT = 100
        private val writeLock = Mutex()

        private fun List<DownloadedFile>.latest(): List<DownloadedFile> =
            sortedByDescending { it.savedAt }.distinctBy { it.uri }.take(HISTORY_LIMIT)
    }
}

private val localAuthority = Regex("[a-zA-Z0-9._-]*")
private val mimeTypePattern = Regex("[a-zA-Z0-9!#$&^_.+*-]+/[a-zA-Z0-9!#$&^_.+*-]+")

private fun String.isLocalExportUri(): Boolean {
    val scheme = substringBefore("://").lowercase()
    if ((scheme != "file" && scheme != "content") || "://" !in this) return false
    if (any { it == '?' || it == '#' || it == '\\' || it.isISOControl() }) return false
    val location = substringAfter("://")
    val authority = location.substringBefore('/')
    val path = location.substringAfter('/', "")
    return path.isNotBlank() && "://" !in path && localAuthority.matches(authority) &&
        (scheme == "file" || authority.isNotEmpty())
}

private fun DownloadedFile.localRecordOrNull(): DownloadedFile? {
    if (!uri.isLocalExportUri() || name.isBlank() || name.any { it == '/' || it == '\\' || it.isISOControl() }) return null
    return copy(
        mimeType = mimeType.takeIf(mimeTypePattern::matches) ?: "application/octet-stream",
        lmsUploadName = lmsUploadName?.takeIf { category == DownloadedFile.CATEGORY_LMS &&
            it.isNotBlank() && it.none(Char::isISOControl) },
        category = when (category) {
            DownloadedFile.CATEGORY_TRANSCRIPT, DownloadedFile.CATEGORY_LMS, DownloadedFile.CATEGORY_ZYXF -> category
            else -> DownloadedFile.CATEGORY_OTHER
        },
    )
}
