package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.lmsAttachment
import com.xjtu.toolbox.auth.saveLmsAttachment
import com.xjtu.toolbox.lms.LmsAttachment
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.lms.lmsUploadContentUrl
import com.xjtu.toolbox.lms.lmsInlineImage
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.util.safeDocumentName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.time.Clock

/** Sends an existing attachment to the system document picker and records its selected URI. */
internal class HarmonyLmsFiles(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val owner: String,
    private val files: ExportedFileHistory,
) : com.xjtu.toolbox.lms.KtorLmsFileDelegate {
    private fun current() = files.accountId == owner && accounts.ownsSession(epoch, owner)

    private suspend fun requireCurrent() {
        currentCoroutineContext().ensureActive()
        if (!current()) throw CancellationException("账号已切换")
    }

    private suspend fun fetch(url: String, name: String, mime: String): LmsAttachment =
        withContext(Dispatchers.IO) {
            requireCurrent()
            try {
                accounts.withAccount(epoch) { it.lmsAttachment(url, name, mime, campusPublicClient) }
                    .also { requireCurrent() }
            } catch (_: AccountSwitchedException) {
                throw CancellationException("账号已切换")
            }
        }

    override suspend fun image(url: String): ByteArray? = withContext(Dispatchers.IO) {
        requireCurrent()
        campusPublicClient.lmsInlineImage(url) { fetch(it, "", "").bytes }.also { requireCurrent() }
    }

    override suspend fun preview(upload: LmsUpload): ByteArray? {
        val url = lmsUploadContentUrl(upload, allowPreview = true) ?: return null
        return try {
            fetch(url, upload.name, upload.type).bytes
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    override suspend fun save(job: LmsDownloadJob): LmsDownloadResult {
        val upload = job.upload
        val url = if (upload != null) lmsUploadContentUrl(upload, allowPreview = false) else job.url
        if (url.isNullOrBlank()) return LmsDownloadResult.Failed
        return try {
            val name = safeDocumentName(job.name)
            val result = withStagedExport(write = { sink ->
                requireCurrent()
                accounts.withAccount(epoch) {
                    it.saveLmsAttachment(url, job.name, job.mimeType, campusPublicClient, sink)
                }.also { requireCurrent() }
            }) { token, attachment ->
                val uri = Host.call("exportDownload", token, name, enqueueWith = { enqueue ->
                    accounts.withIdentityLock { if (current()) enqueue() }
                })
                requireCurrent()
                withContext(Dispatchers.IO) {
                    files.recordLmsExport(DownloadedFile(
                        name = name,
                        mimeType = attachment.mime,
                        uri = uri,
                        savedAt = Clock.System.now().toEpochMilliseconds(),
                        category = DownloadedFile.CATEGORY_LMS,
                        size = attachment.size,
                        lmsUploadName = job.originalUploadName(name),
                    ), ::current)
                }
            }
            requireCurrent()
            result
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (error: CampusHttpError) {
            if (error.status == 403) LmsDownloadResult.Forbidden else LmsDownloadResult.Failed
        } catch (_: Exception) {
            requireCurrent()
            LmsDownloadResult.Failed
        }
    }
}
