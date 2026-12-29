package com.xjtu.toolbox.lms

import androidx.compose.runtime.*
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.DownloadedFilesHost
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Activity, bulletin and forum attachments share the download manager's name, size and access checks. */
internal class LmsAttachmentState(
    private val files: DownloadedFilesHost?,
    private val name: String,
    private val size: Long,
) {
    private val account = files?.accountId
    var ready by mutableStateOf(files == null)
        private set
    var saved by mutableStateOf(false)
        private set

    private suspend fun checkOwner() {
        currentCoroutineContext().ensureActive()
        if (files?.accountId != account) throw CancellationException("Account switched")
    }

    suspend fun refresh() {
        saved = find() != null
        ready = true
    }

    private suspend fun find(): DownloadedFile? {
        checkOwner()
        val file = try {
            files?.findDownloaded(name, size)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
        checkOwner()
        return file
    }

    /** The file may have been removed since composition. Never turn an Open tap into a network request. */
    suspend fun open(): Boolean {
        val file = find()
        saved = file != null
        if (file == null) return false
        checkNotNull(files).open(file)
        return true
    }
}

@Composable
internal fun rememberLmsAttachment(upload: LmsUpload, files: DownloadedFilesHost?): LmsAttachmentState {
    val state = remember(files, files?.accountId, upload.id, upload.name, upload.size) {
        LmsAttachmentState(files, upload.name, upload.size)
    }
    LaunchedEffect(state) { state.refresh() }
    return state
}
