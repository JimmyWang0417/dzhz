@file:OptIn(ExperimentalForeignApi::class)

package com.xjtu.toolbox.campus

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.account.textbookLibrary
import com.xjtu.toolbox.account.textbooks
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.auth.lmsAttachment
import com.xjtu.toolbox.auth.markLmsRead
import com.xjtu.toolbox.auth.requestLms
import com.xjtu.toolbox.auth.saveLmsAttachment
import com.xjtu.toolbox.jiaocai.JiaocaiSource
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityReader
import com.xjtu.toolbox.lms.LmsBulletin
import com.xjtu.toolbox.lms.LmsClassroomApi
import com.xjtu.toolbox.lms.LmsClassroomSource
import com.xjtu.toolbox.lms.LmsCourseCatalog
import com.xjtu.toolbox.lms.LMS_NON_DEADLINE_TYPES
import com.xjtu.toolbox.lms.LmsCourseOutline
import com.xjtu.toolbox.lms.LmsCourseTools
import com.xjtu.toolbox.lms.LmsCourseToolsApi
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsIndexProfile
import com.xjtu.toolbox.lms.LmsLearningRecordsApi
import com.xjtu.toolbox.lms.LmsMessageApi
import com.xjtu.toolbox.lms.LmsOverview
import com.xjtu.toolbox.lms.LmsReplayApi
import com.xjtu.toolbox.lms.LmsReplayRequest
import com.xjtu.toolbox.lms.LmsReplayTransfer
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.LmsStudyStatsApi
import com.xjtu.toolbox.lms.LmsStudyStatsSource
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.lms.lmsInlineImage
import com.xjtu.toolbox.lms.lmsReplayTaskKey
import com.xjtu.toolbox.lms.lmsUploadContentUrl
import com.xjtu.toolbox.lms.parseLmsResponse
import com.xjtu.toolbox.lms.parseLmsValue
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.lms.resolveReplayDownload
import com.xjtu.toolbox.media.DownloadEngine
import com.xjtu.toolbox.util.safeIntOrNull
import kotlin.concurrent.Volatile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.io.files.Path
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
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
fun IosCampusSession.lms(storage: IosLmsStorage? = null): LmsSource = IosLmsSource(this, storage, interactive = true)

internal fun IosCampusSession.silentLms(): LmsSource = IosLmsSource(this, null, interactive = false)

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
fun IosCampusSession.textbooks(): JiaocaiSource = campus.textbooks(::decodeCampusText)

/** 教材全文库。页图缓存在系统的 Caches 目录，空间不够时系统会清。 */
fun IosCampusSession.textbookLibrary(): Jiaocai1Source = campus.textbookLibrary(
    disk = textbookDisk(accountId),
    unwrapVpn = iosWebVpn::fromVpnUrl,
    isCurrent = { isCurrent() },
    decode = ::decodeCampusText,
)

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

/** 请求都带着会话走，换账号后还没回来的一律作废。解析在后台线程做，长课程列表不卡界面。 */
private class IosLmsSource(
    private val session: IosCampusSession,
    private val storage: IosLmsStorage?,
    private val interactive: Boolean,
) : LmsSource {
    /** 会话绑定一个账号，学堂的用户编号不会变，取到一次就留着。 */
    @Volatile
    private var userId: Int? = null

    private suspend fun raw(path: String, body: String? = null): String =
        session.call { it.requestLms("$LMS_SITE_URL/$path", body, interactive = interactive) }

    private suspend fun json(path: String, body: String? = null): JsonObject =
        parseLmsResponse(raw(path, body), expired = { throw expired() }, invalid = { error(it) })

    private suspend fun value(path: String): JsonElement =
        parseLmsValue(raw(path), expired = { throw expired() }, invalid = { error(it) })

    private fun expired() = AuthExpiredException(LoginType.LMS.label)

    private suspend fun profileId(): Int? = userId
        ?: json(LmsIndexProfile.PROFILE)["id"].safeIntOrNull()?.takeIf { it > 0 }?.also { userId = it }

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private val overview = LmsOverview(get = { json(it) }, postJson = { path, body -> json(path, body) }, invalid = { error(it) })
    private val catalog = LmsCourseCatalog { json(it) }

    override suspend fun myCourses() = io { overview.courses() }
    override suspend fun todos() = io { overview.todos() }
    override suspend fun courseActivities(courseId: Int): List<LmsActivity> =
        io { catalog.activities(courseId) ?: error(SharedDataStrings.current.commonCourseActivityBadResponse) }
    override suspend fun courseOutline(courseId: Int): LmsCourseOutline = io { catalog.outline(courseId) }
    override suspend fun currentUserId(): Int? = io { profileId() }

    override suspend fun lessonMetadata(brief: LmsActivity): LmsActivity =
        io { activities.lessonMetadata(brief) }

    /** 播放页要学堂登录态；录播服务是另一个站，用它自己的凭证，不带学堂的 Cookie。 */
    private val replays = LmsReplayApi { request ->
        when (request) {
            is LmsReplayRequest.Player -> json(request.url.removePrefix("$LMS_SITE_URL/"))
            is LmsReplayRequest.Rms -> session.call { IosPublicHttp.client.readLmsReplay(request) }
        }
    }
    private val activities = LmsActivityReader(
        read = { json(it) },
        currentUser = { profileId() },
        replays = { code, id -> replays.videos(code, id) },
    )

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) = io { activities.detail(activityId, brief) }
    override suspend fun userSubmitCount(activityId: Int) = io { activities.submitCount(activityId) }

    // Darwin 可在丢失响应后自动重发 PUT。保留只读查询，数字签到由学堂页面确认。
    private val classroomApi = LmsClassroomApi(::value, ::profileId)
    override val classroom: LmsClassroomSource = object : LmsClassroomSource {
        override suspend fun currentRollcalls(courseId: Int) = io { classroomApi.currentRollcalls(courseId) }
        override suspend fun rollcalls(courseId: Int) = io { classroomApi.rollcalls(courseId) }
        override suspend fun ongoingInteractions(courseId: Int) = io { classroomApi.ongoingInteractions(courseId) }
        override suspend fun classroomQuizzes(courseId: Int) = io { classroomApi.classroomQuizzes(courseId) }
        override suspend fun classroomQuizDetail(courseId: Int, activityId: Int) =
            io { classroomApi.classroomQuizDetail(courseId, activityId) }
        override suspend fun classroomQuizResult(courseId: Int, activityId: Int) =
            io { classroomApi.classroomQuizResult(courseId, activityId) }
        override suspend fun interactionSubmission(activityId: Int) = io { classroomApi.interactionSubmission(activityId) }
        override suspend fun interactions(courseId: Int) = io { classroomApi.interactions(courseId) }
    }

    private val statsApi = LmsStudyStatsApi({ value(it) }, { profileId() })
    override val studyStats: LmsStudyStatsSource = object : LmsStudyStatsSource {
        override suspend fun studentStats(courseId: Int) = io { statsApi.studentStats(courseId) }
        override suspend fun myCompleteness(courseId: Int) = io { statsApi.myCompleteness(courseId) }
    }

    override val courseTools: LmsCourseTools = LmsCourseToolsApi { path -> io { value(path) } }

    private val records = LmsLearningRecordsApi { value(it) }
    override val supportsLearningRecords = true
    override suspend fun recentCourses() = io { records.recentCourses() }
    override suspend fun coursewareQuizzes(activityId: Int, onlineVideo: Boolean) =
        io { records.coursewareQuizzes(activityId, onlineVideo) }
    override suspend fun quizSubmission(quizId: Int, onlineVideo: Boolean) = io { records.quizSubmission(quizId, onlineVideo) }
    override suspend fun unplayedSegments(activityId: Int) = io { records.unplayedSegments(activityId) }

    private val messages = LmsMessageApi(
        read = { json(it) },
        user = { profileId() },
        organization = { organizationId() },
        post = { receipt -> session.call { it.markLmsRead(receipt) } },
    )

    private suspend fun organizationId(): Int? {
        val info = LmsIndexProfile.resolve(raw(LmsIndexProfile.PATH)) { json(LmsIndexProfile.PROFILE) }
        return info.orgId.takeIf { it > 0 && info.id > 0 }
    }

    override val supportsMessages = true
    override suspend fun courseBulletins(courseId: Int) = io { messages.courseBulletins(courseId) }
    override suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin? = io { messages.bulletinDetail(id, courseId) }
    override suspend fun orgBulletins(page: Int) = io { messages.bulletins(true, page) }
    override suspend fun allCourseBulletins(page: Int) = io { messages.bulletins(false, page) }
    override suspend fun unreadBulletinIds(org: Boolean) = io { messages.unreadBulletinIds(org) }
    override suspend fun markBulletinRead(bulletin: LmsBulletin) = io { messages.markBulletinRead(bulletin) }
    override suspend fun notifications(offset: Int) = io { messages.notifications(offset) }
    override suspend fun unreadNotificationCount() = io { messages.unreadNotificationCount() }
    override suspend fun markNotificationsRead() = io { messages.markNotificationsRead() }
    override suspend fun markNonDeadlineNotificationsRead() = io { messages.markNotificationsRead(LMS_NON_DEADLINE_TYPES) }
    override suspend fun completedHomework(courseId: Int) = io { catalog.completedHomework(courseId) }
    override suspend fun forumCategoryTopics(categoryId: Int, page: Int) = io { messages.forumCategoryTopics(categoryId, page) }
    override suspend fun forumTopicReplies(topicId: Int) = io { messages.forumTopicReplies(topicId) }

    override suspend fun htmlToPlainText(html: String): String = io { com.xjtu.toolbox.lms.htmlToPlainText(html) }

    override suspend fun imageBytes(url: String): ByteArray? = io {
        IosPublicHttp.client.lmsInlineImage(url) { attachment(it, "", "") }
    }

    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? {
        val url = lmsUploadContentUrl(upload, allowPreview = true) ?: return null
        return try {
            io { attachment(url, upload.name, upload.type) }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            null
        }
    }

    private suspend fun attachment(url: String, name: String, mime: String): ByteArray =
        session.call { it.lmsAttachment(url, name, mime, IosPublicHttp.client).bytes }

    override val supportsDownload: Boolean get() = storage != null

    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult {
        val target = storage ?: return LmsDownloadResult.Failed
        val upload = job.upload
        val url = if (upload != null) lmsUploadContentUrl(upload, allowPreview = false) else job.url
        if (url.isNullOrBlank()) return LmsDownloadResult.Failed
        return try {
            io {
                target.save(job) { write ->
                    session.call { it.saveLmsAttachment(url, job.name, job.mimeType, IosPublicHttp.client, write) }
                        .let { IosSavedFile(it.size, it.mime) }
                }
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

    override val supportsVideoQueue: Boolean get() = storage != null
    override val replayQueueChanges: Flow<Unit>? get() = storage?.replayChanges
    override fun replayQueueKey(activityId: Int, video: LmsReplayVideo): String? = lmsReplayTaskKey(activityId, video)

    override suspend fun queueReplayVideos(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = storage?.queueReplays(courseName, activityTitle, activityId, videos) ?: 0

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        storage?.replayStates(activityId).orEmpty()

    override fun publicPathLabel(): String = storage?.pathLabel.orEmpty()
}
