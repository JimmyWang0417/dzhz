package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.safeIntOrNull
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

fun interface KtorLmsTransport {
    /** null means GET, including an empty string means POST. */
    suspend fun request(url: String, form: String?): String
}

interface KtorLmsFileDelegate {
    suspend fun image(url: String): ByteArray?
    suspend fun preview(upload: LmsUpload): ByteArray?
    suspend fun save(job: LmsDownloadJob): LmsDownloadResult
}

interface KtorLmsReplayDelegate {
    val changes: Flow<Unit>
    suspend fun enqueue(courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>): Int
    suspend fun states(activityId: Int): Map<String, String>
}

/** Authenticated requests go only to the LMS origin. Parsers are shared with LmsApi in shared/data. */
internal class KtorLmsSource(
    private val http: KtorLmsTransport,
    private val identity: KtorLmsIdentity,
    private val files: KtorLmsFileDelegate? = null,
    private val replayDownloads: KtorLmsReplayDelegate? = null,
    private val expired: () -> Nothing = { throw KtorLmsExpired() },
    private val postReceipt: suspend (LmsMessageApi.Receipt) -> Int,
    private val rmsRequest: suspend (LmsReplayRequest.Rms) -> JsonObject?,
) : LmsSource {
    private val replayLock = Any()
    private var replayApi: Pair<Long, LmsReplayApi>? = null

    private suspend fun replays(code: String, activityId: Int, version: Long): List<LmsReplayVideo> {
        val api = synchronizedBlock(replayLock) {
            identity.checkVersion(version)
            replayApi?.takeIf { it.first == version }?.second ?: LmsReplayApi { request ->
                identity.checkVersion(version)
                val result = when (request) {
                    is LmsReplayRequest.Player -> readResponse(request.url.removePrefix("$LMS_SITE_URL/"), null)
                    is LmsReplayRequest.Rms -> rmsRequest(request)
                }
                identity.checkVersion(version)
                result
            }.also { replayApi = version to it }
        }
        return api.videos(code, activityId).also { identity.checkVersion(version) }
    }

    private suspend fun request(path: String, body: String? = null): JsonObject {
        val version = identity.verify { profileId() }
        val result = readResponse(path, body)
        identity.checkVersion(version)
        return result
    }

    private suspend fun profileId(): Int? =
        readResponse(LmsIndexProfile.PROFILE, null)["id"].safeIntOrNull()?.takeIf { it > 0 }

    private suspend fun readResponse(path: String, body: String?): JsonObject =
        parseLmsResponse(http.request("$LMS_SITE_URL/$path", body), expired = expired) { error(it) }

    private val overview = LmsOverview(get = { request(it) }, postJson = ::request, invalid = { error(it) })

    override suspend fun myCourses() = overview.courses()

    override suspend fun todos() = overview.todos()

    private suspend fun <T> courseCatalog(read: suspend (LmsCourseCatalog) -> T): T {
        val version = identity.verify { profileId() }
        val catalog = LmsCourseCatalog { path ->
            identity.checkVersion(version)
            readResponse(path, null).also { identity.checkVersion(version) }
        }
        return read(catalog).also { identity.checkVersion(version) }
    }

    override suspend fun courseActivities(courseId: Int): List<LmsActivity> = courseCatalog {
        it.activities(courseId) ?: error(SharedDataStrings.current.commonCourseActivityBadResponse)
    }

    override suspend fun courseOutline(courseId: Int): LmsCourseOutline = courseCatalog { it.outline(courseId) }

    override suspend fun completedHomework(courseId: Int) = courseCatalog { it.completedHomework(courseId) }

    override suspend fun currentUserId(): Int {
        val version = identity.verify { profileId() }
        return identity.checkProfile(version, profileId())
    }

    private suspend fun <T> readActivity(block: suspend (LmsActivityReader) -> T): T {
        var version: Long? = null
        val reader = LmsActivityReader(
            read = { path ->
                val bound = version ?: identity.verify { profileId() }.also { version = it }
                identity.checkVersion(bound)
                readResponse(path, null).also { identity.checkVersion(bound) }
            },
            currentUser = {
                val bound = version ?: identity.verify { profileId() }.also { version = it }
                identity.checkVersion(bound)
                identity.checkProfile(bound, profileId())
            },
            replays = { code, id -> replays(code, id, checkNotNull(version)) },
        )
        return block(reader).also { version?.let(identity::checkVersion) }
    }

    override suspend fun userSubmitCount(activityId: Int) = readActivity { it.submitCount(activityId) }

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) =
        readActivity { it.detail(activityId, brief) }

    private suspend fun <S, T> readLearning(
        create: (suspend (String) -> JsonElement, suspend () -> Int?) -> S,
        read: suspend (S) -> T,
    ): T {
        val version = identity.verify { profileId() }
        val reader = create({ path ->
            identity.checkVersion(version)
            val raw = http.request("$LMS_SITE_URL/$path", null)
            identity.checkVersion(version)
            parseLmsValue(raw, expired = expired) { error(it) }
        }, {
            identity.checkVersion(version)
            identity.checkProfile(version, profileId())
        })
        return read(reader).also { identity.checkVersion(version) }
    }

    override val classroom: LmsClassroomSource = object : LmsClassroomSource {
        override suspend fun currentRollcalls(courseId: Int) = readLearning(::LmsClassroomApi) { it.currentRollcalls(courseId) }
        override suspend fun rollcalls(courseId: Int) = readLearning(::LmsClassroomApi) { it.rollcalls(courseId) }
        override suspend fun ongoingInteractions(courseId: Int) = readLearning(::LmsClassroomApi) { it.ongoingInteractions(courseId) }
        override suspend fun classroomQuizzes(courseId: Int) = readLearning(::LmsClassroomApi) { it.classroomQuizzes(courseId) }
        override suspend fun classroomQuizDetail(courseId: Int, activityId: Int) =
            readLearning(::LmsClassroomApi) { it.classroomQuizDetail(courseId, activityId) }
        override suspend fun classroomQuizResult(courseId: Int, activityId: Int) =
            readLearning(::LmsClassroomApi) { it.classroomQuizResult(courseId, activityId) }
        override suspend fun interactionSubmission(activityId: Int) = readLearning(::LmsClassroomApi) { it.interactionSubmission(activityId) }
        override suspend fun interactions(courseId: Int) = readLearning(::LmsClassroomApi) { it.interactions(courseId) }
    }

    override val studyStats: LmsStudyStatsSource = object : LmsStudyStatsSource {
        override suspend fun studentStats(courseId: Int) = readLearning(::LmsStudyStatsApi) { it.studentStats(courseId) }
        override suspend fun myCompleteness(courseId: Int) = readLearning(::LmsStudyStatsApi) { it.myCompleteness(courseId) }
    }

    override val courseTools: LmsCourseTools = LmsCourseToolsApi { path ->
        readLearning({ get, _ -> get }) { get -> get(path) }
    }

    override val supportsLearningRecords = true
    override suspend fun recentCourses() = readLearning({ get, _ -> LmsLearningRecordsApi(get) }) { it.recentCourses() }
    override suspend fun coursewareQuizzes(activityId: Int, onlineVideo: Boolean) =
        readLearning({ get, _ -> LmsLearningRecordsApi(get) }) { it.coursewareQuizzes(activityId, onlineVideo) }
    override suspend fun quizSubmission(quizId: Int, onlineVideo: Boolean) =
        readLearning({ get, _ -> LmsLearningRecordsApi(get) }) { it.quizSubmission(quizId, onlineVideo) }
    override suspend fun unplayedSegments(activityId: Int) = readLearning({ get, _ -> LmsLearningRecordsApi(get) }) { it.unplayedSegments(activityId) }

    override val supportsMessages = true

    private val messages = LmsMessageApi(
        read = { request(it) },
        user = { currentUserId() },
        organization = {
            val version = identity.verify { profileId() }
            val page = http.request("$LMS_SITE_URL/${LmsIndexProfile.PATH}", null)
            identity.checkVersion(version)
            val profile = readResponse(LmsIndexProfile.PROFILE, null)
            identity.checkProfile(version, profile["id"].safeIntOrNull())
            val index = LmsIndexProfile.resolve(page) { profile }
            identity.checkProfile(version, index.id)
            index.orgId
        },
        post = { receipt ->
            val version = identity.verify { profileId() }
            postReceipt(receipt).also { identity.checkVersion(version) }
        },
    )

    override suspend fun courseBulletins(courseId: Int) = messages.courseBulletins(courseId)
    override suspend fun bulletinDetail(id: Int, courseId: Int): LmsBulletin? {
        val version = identity.verify { profileId() }
        return messages.bulletinDetail(id, courseId).also { identity.checkVersion(version) }
    }
    override suspend fun orgBulletins(page: Int) = messages.bulletins(true, page)
    override suspend fun allCourseBulletins(page: Int) = messages.bulletins(false, page)
    override suspend fun unreadBulletinIds(org: Boolean) = messages.unreadBulletinIds(org)
    override suspend fun notifications(offset: Int) = messages.notifications(offset)
    override suspend fun unreadNotificationCount() = messages.unreadNotificationCount()
    override suspend fun markBulletinRead(bulletin: LmsBulletin) = messages.markBulletinRead(bulletin)
    override suspend fun markNotificationsRead() = messages.markNotificationsRead()
    override suspend fun markNonDeadlineNotificationsRead() = messages.markNotificationsRead(LMS_NON_DEADLINE_TYPES)
    override suspend fun forumCategoryTopics(categoryId: Int, page: Int) = messages.forumCategoryTopics(categoryId, page)
    override suspend fun forumTopicReplies(topicId: Int) = messages.forumTopicReplies(topicId)

    override suspend fun htmlToPlainText(html: String) = com.xjtu.toolbox.lms.htmlToPlainText(html)

    override val supportsDownload get() = files != null
    override val chooseDownloadLocation = true
    override val supportsVideoQueue get() = replayDownloads != null
    override val replayQueueChanges get() = replayDownloads?.changes
    override suspend fun imageBytes(url: String) = files?.image(url)
    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = files?.preview(upload)
    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult =
        files?.save(job) ?: LmsDownloadResult.Failed

    override suspend fun queueReplayVideos(
        courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
    ): Int = replayDownloads?.enqueue(courseName, activityTitle, activityId, videos) ?: 0

    override fun replayQueueKey(activityId: Int, video: LmsReplayVideo): String? = lmsReplayTaskKey(activityId, video)

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        replayDownloads?.states(activityId).orEmpty()

    override fun publicPathLabel() = if (replayDownloads == null) SharedDataStrings.current.ktorLmsSourceLocationSelectedSystemFilePicker
    else SharedDataStrings.current.ktorLmsSourceReplaysStayAppAttachmentsGo
}
