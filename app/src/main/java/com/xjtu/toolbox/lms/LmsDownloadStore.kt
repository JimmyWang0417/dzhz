package com.xjtu.toolbox.lms

import android.content.Context
import android.content.ContentUris
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import com.xjtu.toolbox.media.DownloadedFile
import java.io.IOException
import java.io.OutputStream
/** 「文件类下载」的一条记录。 */
typealias LmsDownloadRecord = DownloadedFile

object LmsDownloadStore {
    private val updates = kotlinx.coroutines.flow.MutableStateFlow(0L)
    internal val changes: kotlinx.coroutines.flow.StateFlow<Long> get() = updates

    private const val PREFS = "lms_downloads"
    private const val KEY_RECORDS = "records"
    private const val ZYXF_IDS_PREFS = "zyxf_download_ids"
    private const val HISTORY_LIMIT = 100
    const val CATEGORY_LMS = DownloadedFile.CATEGORY_LMS
    const val CATEGORY_TRANSCRIPT = DownloadedFile.CATEGORY_TRANSCRIPT
    const val CATEGORY_OTHER = DownloadedFile.CATEGORY_OTHER

    /** 仲英学辅资料站下载的文件。与思源课件分开，它们来源和用途都不一样。 */
    const val CATEGORY_ZYXF = DownloadedFile.CATEGORY_ZYXF
    const val PUBLIC_DIR_NAME = "XJTUToolBox"
    const val RELATIVE_PATH = "Download/$PUBLIC_DIR_NAME"
    const val RELATIVE_PATH_WITH_SLASH = "$RELATIVE_PATH/"
    private const val LEGACY_RELATIVE_PATH = "Download/岱宗盒子/" // l10n-ignore

    fun getAll(context: Context): List<LmsDownloadRecord> =
        readDownloads(context, publishedOnly = false, includeOlderZyxf = false).orEmpty()

    internal fun attachmentList(context: Context, onScanFailure: () -> Unit): List<LmsDownloadRecord> =
        readDownloads(context, publishedOnly = false, includeOlderZyxf = false, onScanFailure = onScanFailure).orEmpty()

    fun listForDownloadManager(context: Context, onScanFailure: () -> Unit = {}): List<LmsDownloadRecord> =
        readDownloads(context, publishedOnly = false, includeOlderZyxf = true, onScanFailure = onScanFailure).orEmpty()

    /** null 表示扫描失败，调用方应继续使用上一份结果。 */
    fun scanPublished(context: Context): List<LmsDownloadRecord>? =
        readDownloads(context, publishedOnly = true, includeOlderZyxf = true)

    @Synchronized
    private fun readDownloads(
        context: Context,
        publishedOnly: Boolean,
        includeOlderZyxf: Boolean,
        onScanFailure: () -> Unit = {},
    ): List<LmsDownloadRecord>? {
        val raw = com.xjtu.toolbox.data.recordPreferences(context, PREFS)
            .getString(KEY_RECORDS, "[]") ?: "[]"
        val stored = runCatching {
            val array = JSONArray(raw)
            buildList {
                for (index in 0 until array.length()) {
                    val item = array.getJSONObject(index)
                    add(
                        LmsDownloadRecord(
                            name = item.getString("name"),
                            mimeType = item.optString("mimeType", "application/octet-stream"),
                            uri = item.getString("uri"),
                            savedAt = item.optLong("savedAt"),
                            category = item.optString("category", inferCategory(item.optString("name"), item.optString("mimeType"))),
                            size = item.optLong("size"),
                            lmsUploadName = item.optString("lmsUploadName").takeIf { it.isNotBlank() },
                            zyxfFileId = item.optInt("zyxfFileId").takeIf { it > 0 },
                        )
                    )
                }
            }.sortedByDescending { it.savedAt }
        }.getOrDefault(emptyList())
        val discovered = discoverDownloads(context) ?: run {
            onScanFailure()
            return if (publishedOnly) null else stored
        }
        val sourceIds = context.getSharedPreferences(ZYXF_IDS_PREFS, Context.MODE_PRIVATE).all
        val published = discovered.associateBy { it.uri }
        val history = stored.filter { (it.zyxfFileId == null && it.uri !in sourceIds) || it.uri in published }
        val merged = (history + discovered)
            .distinctBy { it.uri }
            .map { record ->
                val id = sourceIds[record.uri] as? Int ?: return@map record
                record.copy(category = CATEGORY_ZYXF, zyxfFileId = id)
            }
            .sortedByDescending { it.savedAt }
        val capped = merged.take(HISTORY_LIMIT)
        if (capped != stored) save(context, capped)

        // 通用历史有容量上限，学辅文件只要仍在下载目录中就可以打开和定位。
        return merged.mapIndexedNotNull { index, record ->
            if (index >= HISTORY_LIMIT && (!includeOlderZyxf || record.zyxfFileId == null)) {
                return@mapIndexedNotNull null
            }
            if (!publishedOnly) return@mapIndexedNotNull record
            val current = published[record.uri] ?: return@mapIndexedNotNull null
            record.copy(size = current.size)
        }
    }

    @Synchronized
    fun add(context: Context, record: LmsDownloadRecord) {
        val records = (listOf(record) + getAll(context).filterNot { it.uri == record.uri }).take(HISTORY_LIMIT)
        save(context, records)
        updates.value++
    }

    @Synchronized
    fun remove(context: Context, uri: String, fileDeleted: Boolean) {
        if (fileDeleted) forgetZyxfId(context, uri)
        save(context, getAll(context).filterNot { it.uri == uri }.take(HISTORY_LIMIT))
        updates.value++
    }

    private fun forgetZyxfId(context: Context, uri: String) {
        context.getSharedPreferences(ZYXF_IDS_PREFS, Context.MODE_PRIVATE).edit().remove(uri).apply()
    }

    /**
     * 把一段**已在内存里**的字节写入公共 Downloads 并登记。
     *
     * 用于资料站那类 `blob:` 下载：blob 只存在于 WebView 的 JS 上下文，App 侧取不到 URL，
     * 只能由页面把内容读成 base64 送回来，再由这里落盘。
     *
     * 走 MediaStore 而不是应用私有目录：不需要存储权限、系统文件管理器可见、卸载不丢，
     * 与成绩单/思源课件同一个目录，用户找文件时不用记「哪类在哪」。
     *
     * @return 成功时返回 MediaStore uri 字符串，失败返回 null
     */
    fun saveBytes(
        context: Context,
        fileName: String,
        mimeType: String,
        bytes: ByteArray,
        category: String = CATEGORY_OTHER,
    ): String? = saveStream(context, fileName, mimeType, category) { out ->
        out.write(bytes)
        bytes.size.toLong()
    }

    /**
     * 由 [write] 把内容写进公共 Downloads 并登记，返回写入的字节数。
     * 网络下载走这里边收边写，大文件整包进内存会 OOM。
     */
    fun saveStream(
        context: Context,
        fileName: String,
        mimeType: String,
        category: String = CATEGORY_OTHER,
        zyxfFileId: Int? = null,
        write: (OutputStream) -> Long,
    ): String? {
        val mime = mimeType.ifBlank { "application/octet-stream" }
        val cv = android.content.ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, mime)
            put(MediaStore.Downloads.RELATIVE_PATH, RELATIVE_PATH)
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: return null
        var published = false
        var registered = false
        return try {
            val size = resolver.openOutputStream(uri)?.use(write)
                ?: throw IOException("openOutputStream returned null")
            val record = LmsDownloadRecord(
                name = fileName,
                mimeType = mime,
                uri = uri.toString(),
                savedAt = System.currentTimeMillis(),
                category = category,
                size = size,
                zyxfFileId = zyxfFileId,
            )
            cv.clear()
            cv.put(MediaStore.Downloads.IS_PENDING, 0)
            synchronized(this) {
                if (zyxfFileId != null) {
                    // 资料 ID 写入独立登记表，通用历史只会从已发布文件中导入这条记录。
                    registered = true
                    val ids = context.getSharedPreferences(ZYXF_IDS_PREFS, Context.MODE_PRIVATE)
                    if (!ids.edit().putInt(record.uri, zyxfFileId).commit()) {
                        throw IOException("Could not persist the download record")
                    }
                }
                if (resolver.update(uri, cv, null, null) != 1) {
                    throw IOException("Could not publish the download")
                }
                if (zyxfFileId == null) {
                    add(context, record)
                } else {
                    // 发布成功后也更新历史，供之后 MediaStore 查询失败时读取。
                    // 学辅 ID 已持久化，历史写入失败仍能从 MediaStore 恢复。
                    runCatching { add(context, record) }
                }
                published = true
            }
            uri.toString()
        } catch (_: Exception) {
            null
        } finally {
            if (!published && runCatching { resolver.delete(uri, null, null) }.isSuccess && registered) {
                forgetZyxfId(context, uri.toString())
            }
        }
    }

    private fun save(context: Context, records: List<LmsDownloadRecord>) {
        val array = JSONArray()
        records.forEach { record ->
            array.put(
                JSONObject()
                    .put("name", record.name)
                    .put("mimeType", record.mimeType)
                    .put("uri", record.uri)
                    .put("savedAt", record.savedAt)
                    .put("category", record.category)
                    .put("size", record.size)
                    .put("lmsUploadName", record.lmsUploadName)
                    .put("zyxfFileId", record.zyxfFileId)
            )
        }
        com.xjtu.toolbox.data.recordPreferences(context, PREFS)
            .edit()
            .putString(KEY_RECORDS, array.toString())
            .apply()
    }

    private fun discoverDownloads(context: Context): List<LmsDownloadRecord>? = runCatching {
        val projection = arrayOf(
            MediaStore.Downloads._ID,
            MediaStore.Downloads.DISPLAY_NAME,
            MediaStore.Downloads.MIME_TYPE,
            MediaStore.Downloads.DATE_ADDED,
            MediaStore.Downloads.RELATIVE_PATH,
            // 大小也扫出来：思源附件卡靠「同名 + 同大小」判这份已经下过，
            // 只从登记表里来的老记录没有大小，扫一遍 MediaStore 才能把这一格补齐
            MediaStore.Downloads.SIZE,
        )
        context.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            projection,
            "${MediaStore.Downloads.RELATIVE_PATH} IN (?, ?) AND ${MediaStore.Downloads.IS_PENDING} = 0",
            arrayOf(RELATIVE_PATH_WITH_SLASH, LEGACY_RELATIVE_PATH),
            "${MediaStore.Downloads.DATE_ADDED} DESC"
        )?.use { cursor ->
            buildList {
                val idIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads._ID)
                val nameIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.MIME_TYPE)
                val dateIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.DATE_ADDED)
                val pathIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.RELATIVE_PATH)
                val sizeIndex = cursor.getColumnIndexOrThrow(MediaStore.Downloads.SIZE)
                while (cursor.moveToNext()) {
                    val name = cursor.getString(nameIndex).orEmpty()
                    val mime = cursor.getString(mimeIndex).orEmpty().ifBlank { "application/octet-stream" }
                    val path = cursor.getString(pathIndex).orEmpty()
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idIndex)
                    )
                    add(
                        LmsDownloadRecord(
                            name = name,
                            mimeType = mime,
                            uri = uri.toString(),
                            savedAt = cursor.getLong(dateIndex) * 1000L,
                            category = if (path == LEGACY_RELATIVE_PATH) CATEGORY_LMS else inferCategory(name, mime),
                            size = cursor.getLong(sizeIndex),
                        )
                    )
                }
            }
        }
    }.getOrNull()

    fun publicDisplayPath(): String = "${Environment.DIRECTORY_DOWNLOADS}/$PUBLIC_DIR_NAME/"

    private fun inferCategory(name: String, mimeType: String): String {
        val lowerName = name.lowercase()
        val lowerMime = mimeType.lowercase()
        return when {
            lowerName.contains("成绩单") || lowerName.contains("transcript") -> CATEGORY_TRANSCRIPT // l10n-ignore
            lowerMime == "application/pdf" && (lowerName.contains("score") || lowerName.contains("grade")) -> CATEGORY_TRANSCRIPT
            else -> CATEGORY_LMS
        }
    }
}
