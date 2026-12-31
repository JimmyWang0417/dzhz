package com.xjtu.toolbox.lms

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.IO
import com.xjtu.toolbox.auth.SiteChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 思源学堂，各端共用。
 *
 * @param siteProvider 第一次取数时才要会话：页面可以先显示缓存，登录放在后台。
 * @param canAnswerRollcall 数字签到只能提交一次。网络库会在断线后自己重发请求的端不提供，由学堂页面签。
 */
class AppLmsSource internal constructor(
    private val siteProvider: suspend () -> SiteChannel,
    private val files: LmsFiles,
    override val siteUrl: String = LmsLogin.BASE_URL,
    private val canAnswerRollcall: Boolean = true,
    private val createApi: (SiteChannel) -> LmsApi = ::LmsApi,
) : LmsSource {
    private var current: Pair<SiteChannel, LmsApi>? = null

    /** 活动和公告并行取，这里可能同时进来：多建一个 [LmsApi] 无妨，它只是几张本地缓存表。 */
    private suspend fun api(): LmsApi {
        // 切号后站点会话是另一个，上个账号缓存的学堂编号不会沿用
        val site = siteProvider()
        return current?.takeIf { it.first === site }?.second ?: createApi(site).also { current = site to it }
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
        override val submitNumberRollcall: (suspend (LmsNumberRollcall, String) -> LmsRollcallResult)? =
            if (canAnswerRollcall) { target, code -> withClassroom { it.answerNumberRollcall(target, code) } } else null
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

    override suspend fun imageBytes(url: String): ByteArray? = withContext(Dispatchers.IO) { files.image(url) }

    override suspend fun todos(): List<LmsTodo> = withContext(Dispatchers.IO) { api().getTodos() }

    override suspend fun userSubmitCount(activityId: Int): Int =
        withContext(Dispatchers.IO) { api().getUserSubmitCount(activityId) }

    /** 拼官方 h5 提交页要的那一格（个人作业的 committerId）。`0` 当拿不到，别拿它去拼地址。 */
    override suspend fun currentUserId(): Int? =
        withContext(Dispatchers.IO) { api().getUserInfo().id.takeIf { it > 0 } }

    override suspend fun htmlToPlainText(html: String): String =
        withContext(Dispatchers.IO) { com.xjtu.toolbox.lms.htmlToPlainText(html) }

    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = withContext(Dispatchers.IO) { files.upload(upload) }

    override val supportsDownload: Boolean get() = files.canSave

    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult = withContext(Dispatchers.IO) { files.save(job) }

    override val supportsVideoQueue: Boolean get() = files.supportsVideoQueue
    override val replayQueueChanges: Flow<Unit>? get() = files.replayQueueChanges
    override fun replayQueueKey(activityId: Int, video: LmsReplayVideo): String? = files.replayQueueKey(activityId, video)

    override suspend fun queueReplayVideos(
        courseName: String,
        activityTitle: String,
        activityId: Int,
        videos: List<LmsReplayVideo>,
    ): Int = withContext(Dispatchers.IO) { files.queueReplayVideos(courseName, activityTitle, activityId, videos) }

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        withContext(Dispatchers.IO) { files.replayDownloadStates(activityId) }

    override fun publicPathLabel(): String = files.publicPathLabel()
}
