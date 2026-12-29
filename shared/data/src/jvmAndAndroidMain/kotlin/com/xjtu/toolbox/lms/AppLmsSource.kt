package com.xjtu.toolbox.lms

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `:core` 的 [LmsSource] 在 `:data` 里的实现（Android 与桌面共用） */
class AppLmsSource private constructor(
    /** 第一次取数时才要会话：页面可以先显示缓存，登录放在后台。 */
    private val siteProvider: suspend () -> SiteSession,
    private val sink: LmsDownloadSink,
    override val siteUrl: String = LmsLogin.BASE_URL,
) : LmsSource {

    constructor(site: SiteSession, sink: LmsDownloadSink = LmsDownloadSink.Unsupported) :
        this({ site }, sink, LmsLogin.BASE_URL)

    companion object {
        fun lazy(siteProvider: suspend () -> SiteSession, sink: LmsDownloadSink, siteUrl: String = LmsLogin.BASE_URL): AppLmsSource =
            AppLmsSource(siteProvider, sink, siteUrl)
    }

    private var current: Pair<SiteSession, LmsApi>? = null

    /** 活动和公告并行取，这里可能同时进来：多建一个 [LmsApi] 无妨，它只是几张本地缓存表。 */
    private suspend fun api(): LmsApi {
        // 切号时同一个 SiteSession 可能被重新绑定，不能沿用上个账号缓存的学堂编号。
        val epoch = AccountContext.switchEpoch
        val site = siteProvider()
        val api = current?.takeIf { it.first === site && it.second.accountEpoch == epoch }?.second
            ?: LmsApi(site).also { current = site to it }
        if (AccountContext.switchEpoch != epoch) throw AccountSwitchedException(SharedDataStrings.current.lmsSiteName)
        return api
    }

    private suspend fun <T> withClassroom(block: suspend (LmsClassroomApi) -> T): T =
        withContext(Dispatchers.IO) {
            val current = api()
            block(LmsClassroomApi(current::readJsonValue, { current.getUserInfo().id }, current::putRollcallAnswer))
        }

    override val classroom: LmsClassroomSource = object : LmsClassroomSource {
        override suspend fun currentRollcalls(courseId: Int) = withClassroom { it.currentRollcalls(courseId) }
        override suspend fun rollcalls(courseId: Int) = withClassroom { it.rollcalls(courseId) }
        override suspend fun ongoingInteractions(courseId: Int) = withClassroom { it.ongoingInteractions(courseId) }
        override suspend fun classroomQuizzes(courseId: Int) = withClassroom { it.classroomQuizzes(courseId) }
        override suspend fun classroomQuizDetail(courseId: Int, activityId: Int) =
            withClassroom { it.classroomQuizDetail(courseId, activityId) }
        override suspend fun classroomQuizResult(courseId: Int, activityId: Int) =
            withClassroom { it.classroomQuizResult(courseId, activityId) }
        override suspend fun interactionSubmission(activityId: Int) = withClassroom { it.interactionSubmission(activityId) }
        override val submitNumberRollcall: suspend (LmsNumberRollcall, String) -> LmsRollcallResult =
            { target, code -> withClassroom { it.answerNumberRollcall(target, code) } }
        override suspend fun interactions(courseId: Int) = withClassroom { it.interactions(courseId) }
    }

    private suspend fun <T> readStudyStats(block: suspend (LmsStudyStatsSource) -> T): T =
        withContext(Dispatchers.IO) {
            val current = api()
            block(LmsStudyStatsApi(current::readJsonValue) { current.getUserInfo().id })
        }

    override val studyStats: LmsStudyStatsSource = object : LmsStudyStatsSource {
        override suspend fun studentStats(courseId: Int) = readStudyStats { it.studentStats(courseId) }
        override suspend fun myCompleteness(courseId: Int) = readStudyStats { it.myCompleteness(courseId) }
    }

    private suspend fun <T> readLearningRecords(read: suspend (LmsLearningRecordsApi) -> T): T =
        withContext(Dispatchers.IO) { read(LmsLearningRecordsApi(api()::readJsonValue)) }

    override val courseTools: LmsCourseTools = LmsCourseToolsApi { path ->
        withContext(Dispatchers.IO) { api().readJsonValue(path) }
    }

    override val supportsLearningRecords = true
    override suspend fun recentCourses() = readLearningRecords { it.recentCourses() }
    override suspend fun coursewareQuizzes(activityId: Int, onlineVideo: Boolean) =
        readLearningRecords { it.coursewareQuizzes(activityId, onlineVideo) }
    override suspend fun quizSubmission(quizId: Int, onlineVideo: Boolean) =
        readLearningRecords { it.quizSubmission(quizId, onlineVideo) }
    override suspend fun unplayedSegments(activityId: Int) = readLearningRecords { it.unplayedSegments(activityId) }

    override suspend fun myCourses(): List<LmsCourseSummary> =
        withContext(Dispatchers.IO) { api().getMyCourses() }

    override suspend fun courseActivities(courseId: Int): List<LmsActivity> =
        withContext(Dispatchers.IO) { api().getCourseActivities(courseId) }

    override suspend fun courseOutline(courseId: Int): LmsCourseOutline =
        withContext(Dispatchers.IO) { api().getCourseOutline(courseId) }

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity =
        withContext(Dispatchers.IO) { api().getActivityDetail(activityId, brief) }

    override suspend fun courseBulletins(courseId: Int): List<LmsBulletin> =
        withContext(Dispatchers.IO) { api().getCourseBulletins(courseId) }

    override val supportsMessages: Boolean get() = true

    override suspend fun bulletinDetail(id: Int, courseId: Int) =
        withContext(Dispatchers.IO) { api().bulletinDetail(id, courseId) }

    override suspend fun orgBulletins(page: Int): List<LmsBulletin> =
        withContext(Dispatchers.IO) { api().getOrgBulletins(page) }

    override suspend fun allCourseBulletins(page: Int): List<LmsBulletin> =
        withContext(Dispatchers.IO) { api().getAllCourseBulletins(page) }

    override suspend fun unreadBulletinIds(org: Boolean): Set<Int> =
        withContext(Dispatchers.IO) { api().unreadBulletinIds(org) }

    override suspend fun markBulletinRead(bulletin: LmsBulletin): Boolean =
        withContext(Dispatchers.IO) { api().markBulletinRead(bulletin) }

    override suspend fun notifications(offset: Int): List<LmsNotification> =
        withContext(Dispatchers.IO) { api().getNotifications(offset) }

    override suspend fun unreadNotificationCount(): Int =
        withContext(Dispatchers.IO) { api().unreadNotificationCount() }

    override suspend fun markNotificationsRead(): Boolean =
        withContext(Dispatchers.IO) { api().markNotificationsRead() }

    override suspend fun markNonDeadlineNotificationsRead(): Boolean =
        withContext(Dispatchers.IO) { api().markNotificationsRead(LMS_NON_DEADLINE_TYPES) }

    override suspend fun completedHomework(courseId: Int): Set<Int> =
        withContext(Dispatchers.IO) { api().completedHomework(courseId) }

    override suspend fun forumCategoryTopics(categoryId: Int, page: Int): LmsForumCategoryResult =
        withContext(Dispatchers.IO) { api().getForumCategoryTopics(categoryId, page) }

    override suspend fun forumTopicReplies(topicId: Int): List<LmsForumReply> =
        withContext(Dispatchers.IO) { api().getTopicReplies(topicId) }

    /**
     * 校内（`*.xjtu.edu.cn`）的图走学堂会话取：校外要靠它改走 WebVPN，老课件里还有不少 `http://` 的图。
     * 外站图不带学堂的凭据，用一个干净的客户端取。
     */
    override suspend fun imageBytes(url: String): ByteArray? = withContext(Dispatchers.IO) {
        val target = if (url.startsWith('/') && !url.startsWith("//")) LmsLogin.BASE_URL + url else url
        val host = runCatching { java.net.URI(target).host }.getOrNull()?.lowercase() ?: return@withContext null
        if (host == "xjtu.edu.cn" || host.endsWith(".xjtu.edu.cn")) api().downloadBytes(target)
        else runCatching {
            externalImageClient.newCall(okhttp3.Request.Builder().url(target).get().build()).execute().use { r ->
                if (r.isSuccessful) r.body?.bytes() else null
            }
        }.getOrNull()
    }

    private val externalImageClient by lazy {
        okhttp3.OkHttpClient.Builder()
            .callTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    override suspend fun todos(): List<LmsTodo> = withContext(Dispatchers.IO) { api().getTodos() }

    override suspend fun userSubmitCount(activityId: Int): Int =
        withContext(Dispatchers.IO) { api().getUserSubmitCount(activityId) }

    /** 拼官方 h5 提交页要的那一格（个人作业的 committerId）。`0` 当拿不到，别拿它去拼地址。 */
    override suspend fun currentUserId(): Int? =
        withContext(Dispatchers.IO) { api().getUserInfo().id.takeIf { it > 0 } }

    override suspend fun htmlToPlainText(html: String): String =
        withContext(Dispatchers.IO) { com.xjtu.toolbox.lms.htmlToPlainText(html) }

    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? =
        withContext(Dispatchers.IO) { api().downloadUploadBytes(upload) }

    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult =
        withContext(Dispatchers.IO) {
            // `job` 的类型在 `:core`（另一个模块）⇒ 它的 `upload` / `url` 是 public API 属性，
            // 跨模块拿不到 smart cast，只能先取成局部 val 再判空（语义一字不变）。
            val upload = job.upload
            val url = job.url
            val api = api()
            sink.save(job) { out ->
                when {
                    upload != null -> api.downloadUpload(upload, out)
                    url != null ->
                        if (api.downloadToStream(url, out)) LmsDownloadResult.Ok else LmsDownloadResult.Failed
                    else -> LmsDownloadResult.Failed
                }
            }
        }

    override val supportsVideoQueue: Boolean get() = sink.supportsVideoQueue

    override suspend fun queueReplayVideos(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = withContext(Dispatchers.IO) {
        sink.queueReplayVideos(courseName, activityTitle, activityId, videos)
    }

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        withContext(Dispatchers.IO) { sink.replayDownloadStates(activityId) }

    override fun publicPathLabel(): String = sink.publicPathLabel()
}
