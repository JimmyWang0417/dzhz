@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlin.uuid.ExperimentalUuidApi::class)

package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.harmony.Host
import com.xjtu.toolbox.harmony.campusPublicClient
import com.xjtu.toolbox.media.*
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import platform.posix.*
import kotlin.time.Clock
import kotlin.uuid.Uuid

private val transfer by lazy { ZyxfTransfer(campusPublicClient) }

internal suspend fun ZyxfApi.listFolder(folderId: Int, sort: ZyxfApi.Sort, desc: Boolean) =
    transfer.fetch(folderQuery(folderId, sort, desc))

internal suspend fun ZyxfApi.search(keyword: String) = transfer.fetch(searchQuery(keyword))

fun interface ZyxfSaver {
    suspend fun save(fileId: Int): String?
}

internal data class ExportedFile(val ref: String)
internal suspend fun ZyxfApi.download(saver: ZyxfSaver, fileId: Int) = saver.save(fileId)?.let(::ExportedFile)

private fun historyStore(account: String?) =
    keyValueStore("download_history_" + (account?.takeIf { it.isNotBlank() }?.let { casSha256(it.encodeToByteArray()).toHexString() } ?: "guest"))

internal suspend fun clearDownloadHistory(account: String) = ExportedFileHistory.clear(historyStore(account))

internal class HarmonyStudyHost(
    private val epoch: Long,
    private val account: String?,
    private val scope: CoroutineScope,
) : ZyxfBrowseHost {
    val files by lazy {
        ExportedFileHistory(account, historyStore(account), available = ::isReadable) { handOff("openFile", it) }
    }

    private suspend fun isReadable(ref: String): Boolean = try {
        isCurrent() && Host.call("fileAvailable", ref) == "true" && isCurrent()
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        false
    }

    override val io: CoroutineDispatcher = Dispatchers.IO

    override suspend fun list(folderId: Int, sort: ZyxfApi.Sort, desc: Boolean) =
        transfer.fetch(ZyxfApi.folderQuery(folderId, sort, desc))

    override suspend fun search(keyword: String) =
        transfer.fetch(ZyxfApi.searchQuery(keyword))

    override fun downloadedFiles() = files.records().filter { it.category == DownloadedFile.CATEGORY_ZYXF }.map {
        ZyxfLocalFile(it.zyxfFileId, it.name, it.size, it.uri)
    }

    override suspend fun download(entry: ZyxfApi.Entry): String? = saveFile(entry.id)

    suspend fun saveFile(id: Int): String? {
        if (!isCurrent()) return null
        val token = Uuid.random().toString()
        val path = "${Host.directory}/export-$token.part"
        val file = checkNotNull(fopen(path, "wbx"))
        return try {
            var complete = false
            val metadata = try {
                transfer.download(id) { bytes ->
                    check(isCurrent())
                    bytes.usePinned {
                        check(fwrite(it.addressOf(0), 1uL, bytes.size.toULong(), file) == bytes.size.toULong())
                    }
                }.also {
                    check(fflush(file) == 0 && fsync(fileno(file)) == 0)
                    complete = true
                }
            } finally {
                val closed = fclose(file)
                if (complete) check(closed == 0)
            }
            currentCoroutineContext().ensureActive()
            check(isCurrent())
            val uri = Host.call("exportFile", token, metadata.name)
            currentCoroutineContext().ensureActive()
            if (uri.isEmpty()) throw CancellationException("保存已取消")
            check(isCurrent())
            files.record(DownloadedFile(
                name = metadata.name, mimeType = metadata.mime, uri = uri,
                savedAt = Clock.System.now().toEpochMilliseconds(), category = DownloadedFile.CATEGORY_ZYXF,
                size = metadata.size, zyxfFileId = metadata.id,
            ), ::isCurrent)
            uri
        } finally {
            unlink(path)
        }
    }

    internal fun isCurrent() = scope.isActive && AccountContext.switchEpoch == epoch &&
        AccountContext.activeAccountId == account

    override val share: (ZyxfApi.Entry, String) -> Unit = { _, ref -> handOff("shareFile", ref) }
    override fun notifyDownloadComplete() { if (isCurrent()) Host.notify("已保存到所选位置") }

    override fun openDownloaded(ref: String): Boolean {
        val record = handOffRecord(ref) ?: return false
        handOff("openFile", record.uri)
        return true
    }

    private fun handOffRecord(ref: String): DownloadedFile? =
        if (isCurrent()) files.records().firstOrNull { it.uri == ref } else null

    private fun handOff(op: String, ref: String) {
        val record = handOffRecord(ref) ?: return
        scope.launch {
            if (!isCurrent()) return@launch
            if (!awaitHandOff(op, record) && isCurrent()) {
                Host.notify("无法访问文件，请在文件管理中检查文件和授权")
            }
        }
    }

    private suspend fun awaitHandOff(op: String, record: DownloadedFile): Boolean = try {
        Host.call(op, record.uri, record.mimeType)
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        false
    }
}
