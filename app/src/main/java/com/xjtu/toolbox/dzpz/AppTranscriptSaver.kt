package com.xjtu.toolbox.dzpz

import android.content.ContentValues
import android.content.Context
import android.provider.MediaStore
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.lms.LmsDownloadRecord
import com.xjtu.toolbox.lms.LmsDownloadStore
import com.xjtu.toolbox.platform.showBriefMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

/** 成绩单 PDF 的落盘实现（本端宿主能力）—— `:feature:score` 的 [TranscriptSaveSink] 在 Android 侧的填法。 */
class AppTranscriptSaver(context: Context) : TranscriptSaveSink {

    private val appContext = context.applicationContext

    override val actionLabel: String get() = AppStrings.current.dzpzSaveToDownloads

    override val hint: String get() = AppStrings.current.dzpzSaveHint

    override val locationLabel: String get() = LmsDownloadStore.publicDisplayPath()

    override suspend fun save(filename: String, bytes: ByteArray) {
        val message = withContext(Dispatchers.IO) { write(filename, bytes) }
        showBriefMessage(message)
    }

    /** 写进系统下载目录并登记到下载管理，返回给用户看的结果。 */
    private fun write(filename: String, bytes: ByteArray): String =
        try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, filename)
                put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                put(MediaStore.Downloads.RELATIVE_PATH, LmsDownloadStore.RELATIVE_PATH)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = appContext.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, contentValues)
            if (uri != null) {
                try {
                    checkNotNull(resolver.openOutputStream(uri)) { AppStrings.current.dzpzCannotOpenDownloads }.use { it.write(bytes) }
                } catch (e: Exception) {
                    runCatching { resolver.delete(uri, null, null) } // 没写成的空文件不留
                    throw e
                }
                contentValues.clear()
                contentValues.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, contentValues, null, null)
                LmsDownloadStore.add(
                    appContext,
                    LmsDownloadRecord(
                        name = filename,
                        mimeType = "application/pdf",
                        uri = uri.toString(),
                        savedAt = System.currentTimeMillis(),
                        category = LmsDownloadStore.CATEGORY_TRANSCRIPT
                    )
                )
                AppStrings.current.dzpzSavedToDownloads
            } else {
                AppStrings.current.dzpzSaveFailed
            }
        } catch (e: Exception) {
            FriendlyError.of(e, AppStrings.current.dzpzSaveAction)
        }
}
