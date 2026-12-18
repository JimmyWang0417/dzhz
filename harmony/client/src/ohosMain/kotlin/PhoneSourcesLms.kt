package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.lms.*
import com.xjtu.toolbox.util.*
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Authenticated requests go only to the mobile host's LMS origin. The parsers
 * are shared with LmsApi in shared/data/LmsParsers.kt. */
internal class PhoneLms(
    private val http: Transport,
    private val identity: LmsIdentity,
    private val files: HarmonyLmsFiles? = null,
    private val replayDownloads: HarmonyReplayDownloads? = null,
    private val rmsRequest: suspend (LmsReplayRequest.Rms) -> JsonObject?,
) : LmsSource {
    private var replayVersion: Long? = null
    private var replayApi: LmsReplayApi? = null

    private suspend fun replays(code: String, activityId: Int, version: Long): List<LmsReplayVideo> {
        identity.checkVersion(version)
        val api = replayApi?.takeIf { replayVersion == version } ?: LmsReplayApi { request ->
            identity.checkVersion(version)
            val result = when (request) {
                is LmsReplayRequest.Player -> readResponse(request.url.removePrefix("$LMS_SITE_URL/"), null)
                is LmsReplayRequest.Rms -> rmsRequest(request)
            }
            identity.checkVersion(version)
            result
        }.also {
            replayVersion = version
            replayApi = it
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
        readResponse("api/profile", null)["id"].safeIntOrNull()?.takeIf { it > 0 }

    private suspend fun readResponse(path: String, body: String?) = http.lmsResponse(path, body)

    override suspend fun myCourses() =
        request("api/my-courses", "").requireArr("courses").map { extractCourseSummary(it.jsonObject) }

    override suspend fun todos() = parseLmsTodos(request(LMS_TODOS_PATH))

    private suspend fun <T> courseCatalog(read: suspend (LmsCourseCatalog) -> T): T {
        val version = identity.verify { profileId() }
        val catalog = LmsCourseCatalog { path ->
            identity.checkVersion(version)
            readResponse(path, null).also { identity.checkVersion(version) }
        }
        return read(catalog).also { identity.checkVersion(version) }
    }

    override suspend fun courseActivities(courseId: Int): List<LmsActivity> = courseCatalog {
        it.activities(courseId) ?: error("课程活动响应不对")
    }

    override suspend fun courseOutline(courseId: Int): LmsCourseOutline = courseCatalog { it.outline(courseId) }

    override suspend fun currentUserId() = request("api/profile")["id"].safeIntOrNull()?.takeIf { it > 0 }

    private suspend fun <T> readActivity(block: suspend (LmsActivityReader) -> T): T {
        var version: Long? = null
        val reader = LmsActivityReader(
            read = { path ->
                val bound = version ?: identity.verify { profileId() }.also { version = it }
                identity.checkVersion(bound)
                readResponse(path, null).also { identity.checkVersion(bound) }
            },
            currentUser = { profileId() },
            replays = { code, id -> replays(code, id, checkNotNull(version)) },
        )
        return block(reader).also { version?.let(identity::checkVersion) }
    }

    override suspend fun userSubmitCount(activityId: Int) = readActivity { it.submitCount(activityId) }

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?) =
        readActivity { it.detail(activityId, brief) }

    override suspend fun courseBulletins(courseId: Int) =
        request("api/courses/$courseId/bulletins").requireArr("bulletins").map { extractBulletin(it.jsonObject, courseId) }

    private fun bulletinPath(org: Boolean) = if (org) "api/org-bulletin/bulletins" else "api/course-bulletins"

    private suspend fun bulletins(org: Boolean, page: Int): List<LmsBulletin> {
        val conditions = encodeUrlComponent("""{"start_date":null,"end_date":null,"keyword":""}""")
        val path = "${bulletinPath(org)}?page=$page&page_size=$LMS_MESSAGE_PAGE_SIZE&conditions=$conditions"
        return request(path).requireArr("bulletins").map {
            val row = it.jsonObject
            extractBulletin(row, if (org) 0 else row["course_id"].safeInt())
        }
    }

    override suspend fun orgBulletins(page: Int) = bulletins(true, page)
    override suspend fun allCourseBulletins(page: Int) = bulletins(false, page)

    override suspend fun unreadBulletinIds(org: Boolean): Set<Int> {
        val filter = encodeUrlComponent("""{"unread":true}""")
        return request("${bulletinPath(org)}?fields=id&conditions=$filter").requireArr("bulletins")
            .mapNotNullTo(mutableSetOf()) { it.jsonObject["id"].safeIntOrNull() }
    }

    override val supportsMessages = true

    private suspend fun notificationsPath(suffix: String = ""): String {
        val uid = currentUserId() ?: throw Expired()
        val filters = LmsNotificationGroups.ALL.flatMap { it.types }.joinToString("&") { "types=" + encodeUrlComponent(it) }
        return "ntf/users/$uid/notifications$suffix?$filters"
    }

    override suspend fun notifications(offset: Int): List<LmsNotification> {
        val path = notificationsPath() + "&limit=$LMS_MESSAGE_PAGE_SIZE&offset=$offset&additionalFields=total_count&removed=only_mobile"
        return request(path).requireArr("notifications").map { extractNotification(it.jsonObject) }
    }

    override suspend fun unreadNotificationCount(): Int =
        request(notificationsPath("/unread-count"))["unread_count"].safeIntOrNull() ?: error("无法获取未读消息数")

    override suspend fun forumCategoryTopics(categoryId: Int, page: Int): LmsForumCategoryResult {
        val filter = encodeUrlComponent("""{"topic_sort_by":{"predicate":"lastUpdatedDate","reverse":true}}""")
        val fields = "id,title,created_by(id,name,nickname,comment),group_id,created_at,updated_at,content," +
            "read_replies(reply_id),reply_count,unread_reply_count,like_count,current_user_read,current_user_liked," +
            "in_common_category,enrollments(roles,aliases),has_matched_replies,uploads"
        val data = request("api/forum/categories/$categoryId?conditions=$filter&fields=$fields&page=$page").requireObj("result")
        val topics = data.requireArr("topics").map { extractForumTopic(it.jsonObject, categoryId) }
        return LmsForumCategoryResult(data["page"].safeInt(page), data["page_size"].safeInt(10),
            data["pages"].safeInt(1), data["total"].safeInt(topics.size), topics)
    }

    override suspend fun forumTopicReplies(topicId: Int) =
        request("api/forum/topics/$topicId/replies").requireArr("result").map { extractForumReply(it.jsonObject, topicId) }

    override suspend fun htmlToPlainText(html: String) = com.xjtu.toolbox.lms.htmlToPlainText(html)

    override val supportsDownload get() = files != null
    override val supportsVideoQueue get() = replayDownloads != null
    override val replayQueueChanges get() = replayDownloads?.manager?.changes
    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = files?.preview(upload)
    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult =
        files?.save(job) ?: LmsDownloadResult.Failed

    override suspend fun queueReplayVideos(
        courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
    ): Int = replayDownloads?.enqueue(courseName, activityTitle, activityId, videos) ?: 0

    override fun replayQueueKey(activityId: Int, video: LmsReplayVideo): String? = lmsReplayTaskKey(activityId, video)

    override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
        replayDownloads?.states(activityId).orEmpty()

    override fun publicPathLabel() = if (replayDownloads == null) "系统文件选择器中指定的位置"
        else "回放保存在应用内，附件另存到所选位置"
}
