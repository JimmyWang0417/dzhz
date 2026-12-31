@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.campus

import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai.AppJiaocaiSource
import com.xjtu.toolbox.lms.LmsFiles
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.auth.lmsAttachment
import com.xjtu.toolbox.auth.saveLmsAttachment
import com.xjtu.toolbox.jiaocai.JiaocaiSource
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsReplayTransfer
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.lms.lmsInlineImage
import com.xjtu.toolbox.lms.lmsReplayTaskKey
import com.xjtu.toolbox.lms.lmsUploadContentUrl
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.lms.resolveReplayDownload
import com.xjtu.toolbox.media.DownloadEngine
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSDate
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.Foundation.timeIntervalSince1970

/** 账号的散列，用来给本机目录起名：用户能在「文件」里看到目录名，不能直接写学号。 */
fun iosAccountHash(accountId: String): String =
    casSha256(accountId.encodeToByteArray()).toHexString().take(16)

/** 下完的附件：实际大小与类型。 */
data class IosSavedFile(val size: Long, val mime: String)

/** 学堂的文件往哪儿放，由 App 那一层实现；这里只管取数。 */
interface IosLmsStorage {
    /** 界面上「存到哪」那句话里的位置，后面会直接接课程名，所以以 `/` 结尾。 */
    val pathLabel: String

    /** [fetch] 边下边把字节交给收到的函数，全部收完才返回；失败、取消时抛出，由实现方清掉半截文件。 */
    suspend fun save(
        job: LmsDownloadJob,
        fetch: suspend (write: (ByteArray) -> Unit) -> IosSavedFile,
    ): LmsDownloadResult

    val replayChanges: Flow<Unit>

    /** 排进回放下载队列，返回排进去几个。任务用 [iosReplayTaskKey] 认，不存带签名的地址。 */
    suspend fun queueReplays(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>): Int

    suspend fun replayStates(activityId: Int): Map<String, String>
}

/** 回放任务的键：同一个视频每次签名都不同，靠它认出是同一个。没有下载地址时是 null。 */
fun iosReplayTaskKey(activityId: Int, video: LmsReplayVideo): String? = lmsReplayTaskKey(activityId, video)

/** 思源学堂。[storage] 为 null 时只能看，不能存文件。 */
fun IosCampusSession.lms(storage: IosLmsStorage? = null): LmsSource = lms(storage, interactive = true)

internal fun IosCampusSession.silentLms(): LmsSource = lms(storage = null, interactive = false)

private fun IosCampusSession.lms(storage: IosLmsStorage?, interactive: Boolean): LmsSource {
    val site = campus.channel(LoginType.LMS, interactive)
    return AppLmsSource(
        siteProvider = { site },
        files = IosLmsFiles(this, storage),
        // Darwin 会在断线后自己重发 PUT，数字签到由学堂页面做
        canAnswerRollcall = false,
        // 录播服务是另一个站，用它自己的凭证，不带学堂的 Cookie
        createApi = { LmsApi(it) { request -> call { IosPublicHttp.client.readLmsReplay(request) } } },
    )
}

/** 回放下载：每次开始前按任务键重新取签名地址。[ownsPath] 返回 false 就停。 */
fun IosCampusSession.replayDownloads(ownsPath: (String) -> Boolean): DownloadEngine {
    val source = lms()
    return LmsReplayTransfer(
        client = IosPublicHttp.client,
        resolve = { key -> resolveReplayDownload(key) { source.activityDetail(it) } },
        ownsPath = { isCurrent() && ownsPath(it) },
    )
}

/** 教材中心的检索。 */
fun IosCampusSession.textbooks(): JiaocaiSource = AppJiaocaiSource(campus.channel(LoginType.JIAOCAI))

/** 教材全文库。页图缓存在系统的 Caches 目录，空间不够时系统会清。 */
fun IosCampusSession.textbookLibrary(): Jiaocai1Source =
    AppJiaocai1Source(campus.channel(LoginType.JIAOCAI), textbookDisk(accountId))

/** 删除账号时清掉它的全文库页图。 */
suspend fun clearIosTextbookPages(accountId: String) = withContext(Dispatchers.IO) {
    textbookDisk(accountId).clearPartition()
}

/** 本机 Caches 目录，里面的东西随时可能被系统清掉。 */
fun iosCachesDirectory(): String = checkNotNull(
    NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).firstOrNull() as? String,
) { SharedDataStrings.current.commonCannotAccessCacheDir }

private fun textbookDisk(accountId: String) = Jiaocai1PageDisk(
    root = { Path(iosCachesDirectory(), "textbook-online", iosAccountHash(accountId)) },
    lastModified = { path ->
        val modified = NSFileManager.defaultManager.attributesOfItemAtPath(path.toString(), null)?.get(NSFileModificationDate) as? NSDate
        modified?.timeIntervalSince1970?.toLong() ?: 0L
    },
)

/** 学堂的文件：边下边写，跳去媒体域时换不带登录信息的客户端。[storage] 为 null 时只能看，不能存。 */
private class IosLmsFiles(private val session: IosCampusSession, private val storage: IosLmsStorage?) : LmsFiles {
    override suspend fun image(url: String): ByteArray? =
        IosPublicHttp.client.lmsInlineImage(url) { attachment(it, "", "") }

    override suspend fun upload(upload: LmsUpload): ByteArray? {
        val url = lmsUploadContentUrl(upload, allowPreview = true) ?: return null
        return try {
            attachment(url, upload.name, upload.type)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private suspend fun attachment(url: String, name: String, mime: String): ByteArray =
        session.call { it.lmsAttachment(url, name, mime, IosPublicHttp.client).bytes }

    override val canSave: Boolean get() = storage != null

    override suspend fun save(job: LmsDownloadJob): LmsDownloadResult {
        val target = storage ?: return LmsDownloadResult.Failed
        val upload = job.upload
        val url = if (upload != null) lmsUploadContentUrl(upload, allowPreview = false) else job.url
        if (url.isNullOrBlank()) return LmsDownloadResult.Failed
        return try {
            target.save(job) { write ->
                session.call { it.saveLmsAttachment(url, job.name, job.mimeType, IosPublicHttp.client, write) }
                    .let { IosSavedFile(it.size, it.mime) }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (switched: AccountSwitchedException) {
            throw CancellationException(SharedDataStrings.current.commonAccountSwitched, switched)
        } catch (failure: CampusHttpError) {
            // 活动结束后学堂关掉下载，回 403
            if (failure.status == 403) LmsDownloadResult.Forbidden else LmsDownloadResult.Failed
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            LmsDownloadResult.Failed
        }
    }

    override fun publicPathLabel(): String = storage?.pathLabel.orEmpty()
    override val supportsVideoQueue: Boolean get() = storage != null
    override val replayQueueChanges: Flow<Unit>? get() = storage?.replayChanges
    override fun replayQueueKey(activityId: Int, video: LmsReplayVideo): String? = lmsReplayTaskKey(activityId, video)

    override suspend fun queueReplayVideos(
        courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
    ): Int = storage?.queueReplays(courseName, activityTitle, activityId, videos) ?: 0

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        storage?.replayStates(activityId).orEmpty()
}
