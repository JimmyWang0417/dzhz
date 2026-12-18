package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.lms.*
import com.xjtu.toolbox.util.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Authenticated requests go only to the mobile host's LMS origin. The parsers
 * are shared with LmsApi in shared/data/LmsParsers.kt. */
internal class PhoneLms(
    private val http: Transport,
    private val identity: LmsIdentity,
    private val files: HarmonyLmsFiles? = null,
    private val rmsRequest: suspend (LmsReplayRequest.Rms) -> JsonObject?,
) : LmsSource {
    private var replayVersion: Long? = null
    private var replayApi: LmsReplayApi? = null

    private suspend fun replays(code: String, activityId: Int, version: Long): List<LmsReplayVideo> {
        identity.checkVersion(version)
        val api = replayApi?.takeIf { replayVersion == version } ?: LmsReplayApi { request ->
            identity.checkVersion(version)
            val result = when (request) {
                is LmsReplayRequest.Player -> readResponse(request.url.removePrefix("$LMS/"), null)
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

    private suspend fun readResponse(path: String, body: String?): JsonObject {
        val root = http.request("$LMS/$path", body).phoneResponse("思源学堂")
        check(root["error"].safeString().isBlank() && root["errors"].isNull) {
            "思源学堂请求失败，请检查登录状态"
        }
        return root
    }

    override suspend fun myCourses() =
        request("api/my-courses", "").requireArr("courses").map { extractCourseSummary(it.jsonObject) }

    override suspend fun todos() = request("api/todos?no-intercept=true").requireArr("todo_list").map {
        val row = it.jsonObject
        LmsTodo(
            type = row["type"].safeString(), id = row["id"].safeInt(), courseId = row["course_id"].safeInt(),
            courseName = row["course_name"].safeString(), title = row["title"].safeString(),
            endTime = row["end_time"].safeStringOrNull()?.takeIf(String::isNotBlank),
        )
    }

    override suspend fun courseActivities(courseId: Int) =
        request("api/courses/$courseId/activities").requireArr("activities").map { extractActivityBrief(it.jsonObject) }

    private suspend fun pages(path: String, key: String): List<JsonObject> {
        val rows = mutableListOf<JsonObject>()
        val separator = if ('?' in path) '&' else '?'
        for (page in 1..50) {
            val data = request("$path${separator}page=$page&page_size=100")
            val items = data.requireArr(key)
            rows.addAll(items.map { it.jsonObject })
            if (page >= data["pages"].safeInt(1)) return rows
            check(items.isNotEmpty()) { "思源学堂分页数据不完整" }
        }
        error("课程活动数量超过可加载上限")
    }

    override suspend fun courseOutline(courseId: Int): LmsCourseOutline {
        val base = courseActivities(courseId)
        val exams = pages("api/courses/$courseId/exams", "exams").map {
            val exam = extractActivityBrief(it)
            exam.copy(id = lmsExamActivityId(exam.id), type = LmsActivityType.EXAM)
        }
        val homeworks = pages("api/courses/$courseId/homework-activities", "homework_activities")
        val filter = encodeUrlComponent("""{"category":"all","itemsSortBy":{"predicate":"chapter","reverse":false}}""")
        val materials = pages("api/course/$courseId/coursewares?conditions=$filter", "activities")
        val extra = (materials + homeworks).map(::extractActivityBrief)
        val activities = (base + exams + extra).distinctBy { it.id }
        val submitted = homeworks.mapNotNull { item ->
            val count = item["user_submit_count"].safeIntOrNull()
            if (count == null && item["submitted"].isNull) return@mapNotNull null
            item["id"].safeInt() to (item["submitted"].safeBoolean() || (count ?: 0) > 0)
        }.toMap()
        return LmsCourseOutline(activities, lmsCategoriesByType(activities), submitted)
    }

    override suspend fun currentUserId() = request("api/profile")["id"].safeIntOrNull()?.takeIf { it > 0 }

    override suspend fun userSubmitCount(activityId: Int): Int =
        request("api/activities/$activityId")["user_submit_count"].safeIntOrNull()
            ?: error("无法确认该作业的提交次数")

    private suspend fun submissions(activity: LmsActivity): LmsSubmissionListResponse {
        val path = if (activity.submitByGroup) {
            val group = activity.groupId?.takeIf { it > 0 } ?: error("无法确认小组信息，请在思源学堂查看提交记录")
            "groups/$group"
        } else {
            val user = currentUserId() ?: throw Expired()
            "students/$user"
        }
        val data = request("api/activities/${activity.id}/$path/submission_list")
        val list = data.requireArr("list")
        return extractSubmissionList(data).also {
            check(it.list.size == list.size) { "提交记录不完整，请在思源学堂查看" }
        }.withMarkedAttachments { submissionId ->
            request("api/submissions/$submissionId/marked_attachments")
        }
    }

    override suspend fun activityDetail(activityId: Int, brief: LmsActivity?): LmsActivity {
        if (brief?.type == LmsActivityType.EXAM) {
            return brief.copy(description = "测试需要在思源学堂网页端作答，这里只显示时间安排。")
        }
        val version = identity.verify { profileId() }
        val row = readResponse("api/activities/$activityId", null)
        identity.checkVersion(version)
        check(row["id"].safeIntOrNull() == activityId) { "思源学堂未返回对应的活动详情" }
        val data = row.obj("data")
        val summary = extractActivityBrief(row)
        val detail = summary.copy(
            description = lmsActivityBody(data),
            topicCategoryId = summary.topicCategoryId ?: data?.get("category_id").safeIntOrNull(),
            uploads = row.arr("uploads").orEmpty().map {
                extractUpload(it.jsonObject).copy(activityId = activityId, courseId = summary.courseId)
            },
            groupId = row["group_id"].safeIntOrNull(),
            groupSetName = row["group_set_name"].safeStringOrNull(),
            userSubmitCount = row["user_submit_count"].safeInt(),
            averageScore = row["average_score"].safeDoubleOrNull(),
            highestScore = row["highest_score"].safeDoubleOrNull(),
            lowestScore = row["lowest_score"].safeDoubleOrNull(),
            hasScoreCount = row["has_score_count"].safeIntOrNull(),
            submitTimes = data?.get("submit_times").safeIntOrNull(),
            nonSubmitTimes = row["non_submit_times"].safeBoolean(),
            lessonStart = data?.get("lesson_start").safeStringOrNull(),
            lessonEnd = data?.get("lesson_end").safeStringOrNull(),
        ).mergeBrief(brief)
        val result = if (detail.type == LmsActivityType.HOMEWORK) {
            try {
                detail.copy(submissionList = submissions(detail))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (switched: AccountSwitchedException) {
                throw switched
            } catch (_: Exception) {
                detail
            }
        } else {
            withLmsActivityMedia(detail, row) { code, id -> replays(code, id, version) }
        }
        identity.checkVersion(version)
        return result
    }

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
    override val supportsVideoQueue = false
    override suspend fun uploadBytes(upload: LmsUpload): ByteArray? = files?.preview(upload)
    override suspend fun saveDownload(job: LmsDownloadJob): LmsDownloadResult =
        files?.save(job) ?: LmsDownloadResult.Failed

    override suspend fun queueReplayVideos(
        courseName: String, activityTitle: String, activityId: Int, videos: List<LmsReplayVideo>,
    ): Int = throw UnsupportedOperationException("请在思源学堂网页中查看回放")

    override fun publicPathLabel() = "系统文件选择器中指定的位置"
}
