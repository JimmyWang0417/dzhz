package com.xjtu.toolbox.ios

import androidx.compose.runtime.Stable
import com.xjtu.toolbox.campus.IosSavedFile
import com.xjtu.toolbox.campus.clearIosTextbookPages
import com.xjtu.toolbox.campus.iosAccountHash
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.media.DownloadedFile
import com.xjtu.toolbox.media.DownloadedFilesHost
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.util.safeDocumentName
import kotlin.time.Clock
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.Foundation.NSDocumentDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.QuickLook.QLPreviewController
import platform.QuickLook.QLPreviewControllerDataSourceProtocol
import platform.QuickLook.QLPreviewControllerDelegateProtocol
import platform.QuickLook.QLPreviewItemProtocol
import platform.UIKit.UIApplication
import platform.UIKit.UIBackgroundTaskInvalid
import platform.darwin.NSObject
import com.xjtu.toolbox.ios.l10n.IosStrings

/** App 的 Documents。开了文件共享后，就是「文件」App 里「岱宗盒子」那个文件夹。 */
internal val iosDocumentsPath: String by lazy {
    checkNotNull(NSSearchPathForDirectoriesInDomains(NSDocumentDirectory, NSUserDomainMask, true).firstOrNull() as? String) {
        IosStrings.current.filesDocsUnavailable
    }
}

/** 某个账号的下载目录。用户看得到目录名，所以用散列，不写学号。 */
internal fun iosDownloadsRoot(accountId: String): String = "$iosDocumentsPath/${iosAccountHash(accountId)}"

private const val DOCUMENTS_MARK = "{documents}"

/**
 * 登记表里存的是绝对路径，而 iOS 每次更新 App 都会换沙盒目录。
 * 落盘时把 Documents 换成记号，读出来再换回当前的，更新后旧记录照样打得开。
 */
internal class IosPathStore(private val delegate: KeyValueStore) : KeyValueStore by delegate {
    override fun getString(key: String): String? = delegate.getString(key)?.replace(DOCUMENTS_MARK, iosDocumentsPath)
    override fun putString(key: String, value: String?) = delegate.putString(key, value?.replace(iosDocumentsPath, DOCUMENTS_MARK))
    override fun putStringDurably(key: String, value: String?) =
        delegate.putStringDurably(key, value?.replace(iosDocumentsPath, DOCUMENTS_MARK))
}

private const val FILE_SCHEME = "file://"
private const val FILE_HISTORY_STORE = "exported_files"

private fun fileHistoryStore(accountId: String): KeyValueStore = IosPathStore(iosAccountStore(FILE_HISTORY_STORE, accountId))

internal fun iosFileUri(path: String): String = FILE_SCHEME + path
internal fun iosFilePath(uri: String): String = uri.removePrefix(FILE_SCHEME)

private fun fileExists(uri: String): Boolean = NSFileManager.defaultManager.fileExistsAtPath(iosFilePath(uri))

/** 收完一份文件后知道的东西；名字有时要等服务器给。 */
internal data class IosReceived(val name: String, val mime: String, val size: Long)

/** 已经放进下载目录的文件。[name] 是磁盘上的名字，重名时带序号。 */
internal data class IosStoredFile(val path: String, val name: String, val received: IosReceived)

/**
 * 一个账号下载过的文件：放在 Documents 里按账号分开的目录，记在登记表里，
 * 下载管理、思源附件、学辅、成绩单共用这一份。
 */
@Stable
internal class IosFiles(private val workspace: IosWorkspace) : DownloadedFilesHost {
    private val owner = workspace.accountId
    private val root = iosDownloadsRoot(owner)
    private val history = ExportedFileHistory(
        accountId = owner,
        store = fileHistoryStore(owner),
        available = { fileExists(it) },
        openFile = { openUri(it) },
    )

    override val accountId: String get() = owner

    /** 用户可能在「文件」App 里删掉了，只列还在的。 */
    override suspend fun list(): List<DownloadedFile> = withContext(Dispatchers.IO) { records() }

    fun records(): List<DownloadedFile> = history.records().filter { fileExists(it.uri) }

    override suspend fun findDownloaded(name: String, size: Long): DownloadedFile? =
        withContext(Dispatchers.IO) { history.findDownloaded(name, size) }

    override fun open(record: DownloadedFile) {
        openUri(record.uri)
    }

    /** 在 App 里预览；系统不认识的格式改用分享面板交给别的 App。文件已经不在返回 false。只能在主线程调。 */
    fun openUri(uri: String): Boolean {
        if (!workspace.isCurrent()) return false
        if (!fileExists(uri)) {
            showBriefMessage(IosStrings.current.commonFileMissingLocal)
            return false
        }
        val path = iosFilePath(uri)
        if (!previewIosFile(path)) shareUri(uri)
        return true
    }

    fun shareUri(uri: String) {
        workspace.scope.launch {
            if (!shareIosFile(iosFilePath(uri))) showFailure(IosStrings.current.commonSharePanelFailed)
        }
    }

    override suspend fun delete(record: DownloadedFile) = deleteAll(listOf(record))

    override suspend fun deleteAll(records: List<DownloadedFile>) = withContext(Dispatchers.IO) {
        records.forEach { record ->
            val path = iosFilePath(record.uri)
            // 只删自己目录里登记过的，不信任传进来的路径
            if (path.startsWith("$root/") && ".." !in path.split('/') && history.contains(record.uri)) {
                NSFileManager.defaultManager.removeItemAtPath(path, null)
            }
        }
        history.deleteAll(records)
    }

    /**
     * 收一份文件：先写到临时文件，收完整了再改名进 [folder]（相对账号目录，可以有多级），中途失败或取消不留半截。
     * [fetch] 边下边把字节交给收到的函数，[commit] 负责登记。
     * 改名和登记不可取消，登记失败就把文件撤掉：不会留下一份下载管理里找不到的。
     */
    @OptIn(ExperimentalUuidApi::class)
    suspend fun <T> receive(
        folder: String,
        fetch: suspend (write: (ByteArray) -> Unit) -> IosReceived,
        commit: suspend (IosStoredFile) -> T,
    ): T =
        withIosBackgroundTime(IosStrings.current.filesBgDownload) {
            withContext(Dispatchers.IO) {
                val part = Path(NSTemporaryDirectory(), "download-${Uuid.random()}.part")
                try {
                    val received = SystemFileSystem.sink(part).buffered().use { sink -> fetch { sink.write(it) } }
                    requireCurrent()
                    val directory = Path(accountDirectory(), *folder.split('/').filter { it.isNotBlank() }.map(::safeSegment).toTypedArray())
                    SystemFileSystem.createDirectories(directory)
                    withContext(NonCancellable) {
                        val stored = placing.withLock {
                            val target = freeName(directory, safeSegment(received.name))
                            SystemFileSystem.atomicMove(part, Path(directory, target))
                            IosStoredFile(Path(directory, target).toString(), target, received)
                        }
                        try {
                            commit(stored)
                        } catch (failure: Throwable) {
                            SystemFileSystem.delete(Path(stored.path), mustExist = false)
                            throw failure
                        }
                    }
                } finally {
                    withContext(NonCancellable) { SystemFileSystem.delete(part, mustExist = false) }
                }
            }
        }

    /** 分两步用的：先收文件，再调 [register]。收完那一刻被取消也不留文件。 */
    suspend fun receive(folder: String, fetch: suspend (write: (ByteArray) -> Unit) -> IosReceived): IosStoredFile {
        var placed: IosStoredFile? = null
        try {
            return receive(folder, fetch) { stored -> stored.also { placed = it } }
        } catch (failure: Throwable) {
            placed?.let { discard(it) }
            throw failure
        }
    }

    /** 登记 [receive] 收好的文件；登记不上（包括被取消）就把文件撤掉。 */
    suspend fun register(stored: IosStoredFile, category: String, zyxfFileId: Int? = null): DownloadedFile {
        val record = recordOf(stored, category).copy(zyxfFileId = zyxfFileId)
        try {
            history.record(record, workspace::isCurrent)
        } catch (failure: Throwable) {
            discard(stored)
            throw failure
        }
        return record
    }

    private suspend fun discard(stored: IosStoredFile) = withContext(NonCancellable + Dispatchers.IO) {
        SystemFileSystem.delete(Path(stored.path), mustExist = false)
    }

    /** 存一份已经在内存里的文件并登记，返回登记好的那条。成绩单、网页附件用它。 */
    suspend fun save(name: String, mime: String, bytes: ByteArray, category: String = DownloadedFile.CATEGORY_OTHER): DownloadedFile =
        download(category) { write ->
            write(bytes)
            IosReceived(name, mime, bytes.size.toLong())
        }

    /** 下载一份文件并登记，返回登记好的那条。 */
    suspend fun download(
        category: String,
        zyxfFileId: Int? = null,
        fetch: suspend (write: (ByteArray) -> Unit) -> IosReceived,
    ): DownloadedFile = receive(folderOf(category), fetch) { stored ->
        recordOf(stored, category).copy(zyxfFileId = zyxfFileId).also { history.record(it, workspace::isCurrent) }
    }

    /** 思源附件：文件存好了但登记不上时如实告诉用户，不当成失败。 */
    suspend fun saveLms(
        job: LmsDownloadJob,
        fetch: suspend (write: (ByteArray) -> Unit) -> IosSavedFile,
    ): LmsDownloadResult = receive(
        folder = "${folderOf(DownloadedFile.CATEGORY_LMS)}/${job.folder}",
        fetch = { write -> fetch(write).let { IosReceived(job.name, it.mime, it.size) } },
    ) { stored ->
        val record = recordOf(stored, DownloadedFile.CATEGORY_LMS).copy(lmsUploadName = job.originalUploadName(stored.name))
        history.recordLmsExport(record, workspace::isCurrent)
    }

    private fun recordOf(stored: IosStoredFile, category: String) = DownloadedFile(
        name = stored.name,
        mimeType = stored.received.mime,
        uri = iosFileUri(stored.path),
        savedAt = Clock.System.now().toEpochMilliseconds(),
        category = category,
        size = stored.received.size,
    )

    private suspend fun requireCurrent() {
        currentCoroutineContext().ensureActive()
        if (!workspace.isCurrent()) throw CancellationException(IosStrings.current.commonAccountSwitched)
    }

    /** 下载的东西都能重新下，不占用户的 iCloud 备份。 */
    private fun accountDirectory(): Path = ensureIosDownloadsRoot(root)

    companion object {
        /** 挑名字和改名要一起做，两份同名的同时下完才不会互相覆盖。 */
        private val placing = Mutex()

        fun folderOf(category: String): String = when (category) {
            DownloadedFile.CATEGORY_LMS -> IosStrings.current.filesCatLms
            DownloadedFile.CATEGORY_TRANSCRIPT -> IosStrings.current.filesCatTranscript
            DownloadedFile.CATEGORY_ZYXF -> IosStrings.current.filesCatZyxf
            else -> IosStrings.current.commonOther
        }
    }
}

/** 建好账号的下载目录，并标成不进 iCloud 备份。 */
internal fun ensureIosDownloadsRoot(root: String): Path {
    val path = Path(root)
    if (!SystemFileSystem.exists(path)) {
        SystemFileSystem.createDirectories(path)
        NSURL.fileURLWithPath(root).setResourceValue(true, forKey = NSURLIsExcludedFromBackupKey, error = null)
    }
    return path
}

/** `a.pdf` 已经有了就用 `a (1).pdf`、`a (2).pdf`…… */
private fun freeName(directory: Path, name: String): String {
    if (!SystemFileSystem.exists(Path(directory, name))) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    var index = 1
    while (true) {
        val candidate = "${name.substring(0, dot)} ($index)${name.substring(dot)}"
        if (!SystemFileSystem.exists(Path(directory, candidate))) return candidate
        index++
    }
}

/** 单段文件名的上限是 255 字节，留出加序号的余地。 */
private const val MAX_NAME_BYTES = 230

/** 变成一段能用的文件名：去掉路径分隔符等，太长的从中间截、保住扩展名。登记表不收带 `#` 的路径，也换掉。 */
private fun safeSegment(raw: String): String {
    val clean = runCatching { safeDocumentName(raw.replace('#', '_')) }.getOrDefault(IosStrings.current.commonUnnamed).trimStart('.').ifBlank { IosStrings.current.commonUnnamed }
    if (clean.encodeToByteArray().size <= MAX_NAME_BYTES) return clean
    val extension = clean.substringAfterLast('.', "").takeIf { it.length in 1..12 }?.let { ".$it" }.orEmpty()
    return fitIosBytes(clean.removeSuffix(extension), MAX_NAME_BYTES - extension.encodeToByteArray().size) + extension
}

/** 按 UTF-8 字节数截短，不把一个字切成两半。 */
internal fun fitIosBytes(text: String, limit: Int): String {
    var end = text.length
    while (end > 0 && text.substring(0, end).encodeToByteArray().size > limit) {
        end--
        if (end > 0 && text[end - 1].isHighSurrogate()) end--
    }
    return text.substring(0, end)
}

private class IosPreviewItem(private val path: String) : NSObject(), QLPreviewItemProtocol {
    override fun previewItemURL(): NSURL? = NSURL.fileURLWithPath(path)
    override fun previewItemTitle(): String? = path.substringAfterLast('/')
}

private class IosPreviewSource(private val item: IosPreviewItem) :
    NSObject(), QLPreviewControllerDataSourceProtocol, QLPreviewControllerDelegateProtocol {
    override fun numberOfPreviewItemsInPreviewController(controller: QLPreviewController): Long = 1L

    override fun previewController(controller: QLPreviewController, previewItemAtIndex: Long): QLPreviewItemProtocol = item

    override fun previewControllerDidDismiss(controller: QLPreviewController) {
        if (previewSource === this) previewSource = null
    }
}

/** 预览界面只持弱引用，看的时候要自己留着。 */
private var previewSource: IosPreviewSource? = null

/** 用系统的「快速查看」打开本地文件，PDF、Office、图片、文本都行。系统看不了的返回 false。只能在主线程调。 */
internal fun previewIosFile(path: String): Boolean {
    val item = IosPreviewItem(path)
    if (!QLPreviewController.canPreviewItem(item)) return false
    val source = IosPreviewSource(item)
    val controller = QLPreviewController()
    controller.dataSource = source
    controller.delegate = source
    previewSource = source
    return presentIos(controller)
}

/** 向系统借的后台时间，一般几十秒。到点系统会把 App 挂起，[expired] 随之变真。 */
internal class IosBackgroundTime private constructor() {
    private var task = UIBackgroundTaskInvalid
    var expired = false
        private set

    private fun begin(name: String) {
        task = UIApplication.sharedApplication.beginBackgroundTaskWithName(name) {
            expired = true
            end()
        }
    }

    private fun end() {
        if (task == UIBackgroundTaskInvalid) return
        val finished = task
        task = UIBackgroundTaskInvalid
        UIApplication.sharedApplication.endBackgroundTask(finished)
    }

    companion object {
        suspend fun <T> use(name: String, block: suspend (IosBackgroundTime) -> T): T {
            val time = IosBackgroundTime()
            withContext(Dispatchers.Main) { time.begin(name) }
            try {
                return block(time)
            } finally {
                withContext(NonCancellable + Dispatchers.Main) { time.end() }
            }
        }
    }
}

/** 跑 [block] 时退到后台也尽量让它跑完。 */
internal suspend fun <T> withIosBackgroundTime(name: String, block: suspend (IosBackgroundTime) -> T): T =
    IosBackgroundTime.use(name, block)

/** 删除账号时清掉它在「学习资料」这一块留下的东西：下载的文件、回放、登记表、教材页图。 */
internal suspend fun clearIosStudyData(accountId: String) = withContext(Dispatchers.IO) {
    // 一步失败不耽误后面的，最后再把第一个错误抛出去
    val failures = listOf<suspend () -> Unit>(
        { ExportedFileHistory.clear(fileHistoryStore(accountId)) },
        { clearIosReplayTasks(accountId) },
        {
            val root = iosDownloadsRoot(accountId)
            val files = NSFileManager.defaultManager
            check(!files.fileExistsAtPath(root) || files.removeItemAtPath(root, null)) { IosStrings.current.filesDirDeleteFailed }
        },
        { clearIosTextbookPages(accountId) },
    ).mapNotNull { step -> runCatching { step() }.exceptionOrNull() }
    failures.firstOrNull()?.let { throw it }
    Unit
}
