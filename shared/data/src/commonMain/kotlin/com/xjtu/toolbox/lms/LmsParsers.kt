// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.longValue
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeLong
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import com.xjtu.toolbox.util.obj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal const val LMS_API_LOG_TAG = "LmsApi"

// ════════════════════════════════════════
//  JSON 安全扩展
// ════════════════════════════════════════

internal fun JsonElement?.safeArray(): JsonArray =
    if (this == null || this.isNull || !this.isArray) JsonArray(emptyList()) else this.jsonArray

internal fun JsonElement?.safeObject(): JsonObject? =
    if (this == null || this.isNull || !this.isObject) null else this.jsonObject

/**
 * 把列表级的字段并进详情：只补详情缺的，不覆盖详情已有的。
 *
 * `deadline` 上游只在列表里给（详情 79 个键里没有），只能这样拿。合并不到时才退回
 * [LmsActivity.endTime]——它和真截止最多差 20 天，但总比显示"未设置截止时间"强。
 */
fun LmsActivity.mergeBrief(brief: LmsActivity?): LmsActivity {
    val start = startTime?.takeIf { it.isNotBlank() } ?: brief?.startTime?.takeIf { it.isNotBlank() }
    val visibleStart = visibleStartAt?.takeIf { it.isNotBlank() } ?: brief?.visibleStartAt?.takeIf { it.isNotBlank() }
    val end = endTime?.takeIf { it.isNotBlank() } ?: brief?.endTime?.takeIf { it.isNotBlank() }
    // 截止时间只对作业有意义；课堂、页面的 end_time 是"结束"，别把它存成"截止"
    val due = if (type != LmsActivityType.HOMEWORK) {
        deadline?.takeIf { it.isNotBlank() } ?: brief?.deadline?.takeIf { it.isNotBlank() }
    } else {
        deadline?.takeIf { it.isNotBlank() }
            ?: brief?.deadline?.takeIf { it.isNotBlank() }
            ?: end
    }
    val catId = topicCategoryId ?: brief?.topicCategoryId
    val count = if (topicCount > 0) topicCount else (brief?.topicCount ?: 0)
    return copy(
        startTime = start,
        visibleStartAt = visibleStart,
        endTime = end,
        deadline = due,
        topicCategoryId = catId,
        topicCount = count
    )
}

/**
 * 活动正文：作业/课件在 `data.description`，页面型（课程简介、教学进度、课程考核构成、
 * 平时成绩细则）在 `data.content`。两处都试一次——实测页面型的 description 长度是 0，
 * 正文只在 content 里；讨论区的说明则在 description 里。
 */
fun lmsActivityBody(data: JsonObject?): String? =
    data?.get("description").safeStringOrNull()?.takeIf { it.isNotBlank() }
        ?: data?.get("content").safeStringOrNull()?.takeIf { it.isNotBlank() }

internal fun extractUpload(obj: JsonObject, baseUrl: String = LMS_SITE_URL): LmsUpload {
    val uploadId = obj.get("id").safeInt()
    val refId = obj.get("reference_id").safeInt()
    return LmsUpload(
        id = uploadId,
        name = obj.get("name").safeStringOrNull() ?: "",
        type = obj.get("type").safeStringOrNull() ?: "",
        size = obj.get("size").safeLong(),
        referenceId = refId,
        status = obj.get("status").safeStringOrNull() ?: "",
        createdAt = obj.get("created_at").safeStringOrNull() ?: "",
        updatedAt = obj.get("updated_at").safeStringOrNull() ?: "",
        downloadUrl = if (uploadId > 0) "$baseUrl/${LmsPath.BLOB.path(uploadId)}" else "",
        previewUrl = if (refId > 0) "$baseUrl/${LmsPath.PREVIEW.path(refId)}?preview=true" else ""
    )
}

internal fun extractBulletin(obj: JsonObject, courseId: Int, baseUrl: String = LMS_SITE_URL): LmsBulletin {
    val createdByObj = obj.get("created_by").safeObject()
    val updatedByObj = obj.get("updated_by").safeObject()
    val uploads = obj.get("uploads").safeArray().mapNotNull { elem ->
        try { extractUpload(elem.jsonObject, baseUrl).copy(courseId = courseId) } catch (_: Exception) { null }
    }
    return LmsBulletin(
        id = obj.get("id").safeInt(),
        courseId = courseId,
        title = obj.get("title").safeStringOrNull() ?: "",
        content = obj.get("content").safeStringOrNull() ?: "",
        createdAt = obj.get("created_at").safeStringOrNull() ?: "",
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsBulletinAuthor(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull() ?: ""
        ),
        updatedBy = updatedByObj?.let {
            LmsBulletinAuthor(
                id = it.get("id").safeInt(),
                name = it.get("name").safeStringOrNull() ?: ""
            )
        },
        startTime = obj.get("start_time").safeStringOrNull(),
        endTime = obj.get("end_time").safeStringOrNull(),
        targets = obj.get("targets").safeArray().mapNotNull { it.safeStringOrNull() },
        targetsName = obj.get("targets_name").safeArray().mapNotNull { it.safeStringOrNull() },
        classificationId = if (courseId == 0) obj.get("classification_id").safeInt().takeIf { it > 0 } else null,
        uploads = uploads
    )
}

internal fun extractCourseSummary(obj: JsonObject): LmsCourseSummary {
    val instructors = obj.get("instructors").safeArray().mapNotNull { elem ->
        elem.safeObject()?.let { LmsInstructor(it.get("id").safeInt(), it.get("name").safeStringOrNull() ?: "") }
    }
    return LmsCourseSummary(
        id = obj.get("id").safeInt(),
        name = obj.get("name").safeStringOrNull() ?: "",
        courseCode = obj.get("course_code").safeStringOrNull() ?: "",
        courseType = obj.get("course_type").safeInt(),
        credit = obj.get("credit").safeStringOrNull() ?: "",
        compulsory = obj.get("compulsory").safeBoolean(),
        startDate = obj.get("start_date").safeStringOrNull(),
        endDate = obj.get("end_date").safeStringOrNull(),
        academicYear = parseAcademicYear(obj.get("academic_year").safeObject()),
        semester = parseSemester(obj.get("semester").safeObject()),
        department = parseDepartment(obj.get("department").safeObject()),
        instructors = instructors,
        courseAttributes = parseCourseAttributes(obj.get("course_attributes").safeObject()),
    )
}

private fun parseAcademicYear(ay: JsonObject?): LmsAcademicYear = LmsAcademicYear(
    id = ay?.get("id").safeInt(),
    code = ay?.get("code").safeStringOrNull() ?: "",
    name = ay?.get("name").safeStringOrNull() ?: "",
    sort = ay?.get("sort").safeInt(),
)

private fun parseSemester(sem: JsonObject?): LmsSemester = LmsSemester(
    id = sem?.get("id").safeInt(),
    code = sem?.get("code").safeStringOrNull() ?: "",
    name = sem?.get("name").safeStringOrNull(),
    realName = sem?.get("real_name").safeStringOrNull(),
    sort = sem?.get("sort").safeInt(),
)

private fun parseDepartment(dept: JsonObject?): LmsDepartment = LmsDepartment(
    id = dept?.get("id").safeInt(),
    name = dept?.get("name").safeStringOrNull() ?: "",
)

private fun parseCourseAttributes(attrs: JsonObject?): LmsCourseAttributes = LmsCourseAttributes(
    published = attrs?.get("published").safeBoolean(),
    studentCount = attrs?.get("student_count").safeInt(),
    teachingClassName = attrs?.get("teaching_class_name").safeStringOrNull() ?: "",
)

internal fun extractActivityBrief(obj: JsonObject): LmsActivity {
    return LmsActivity(
        id = obj.get("id").safeInt(),
        courseId = obj.get("course_id").safeInt(),
        type = LmsActivityType.fromString(obj.get("type").safeStringOrNull() ?: ""),
        typeValue = obj.get("type").safeStringOrNull().orEmpty(),
        title = obj.get("title").safeStringOrNull() ?: "",
        moduleId = obj.get("module_id")?.let { if (it.isNull) null else it.safeInt() },
        startTime = obj.get("start_time").safeStringOrNull(),
        visibleStartAt = obj.get("visible_start_at").safeStringOrNull(),
        endTime = obj.get("end_time").safeStringOrNull(),
        deadline = obj.get("deadline").safeStringOrNull(),
        submitByGroup = obj.get("submit_by_group").safeBoolean(),
        published = obj.get("published").safeBoolean(),
        createdAt = obj.get("created_at").safeStringOrNull() ?: "",
        updatedAt = obj.get("updated_at").safeStringOrNull() ?: "",
        isClosed = obj.get("is_closed").safeBoolean(),
        topicCategoryId = obj.get("topic_category_id")?.safeInt() ?: obj.get("category_id")?.safeInt(),
        topicCount = obj.get("topic_count")?.safeInt() ?: obj.get("forum_count")?.safeInt() ?: 0,
        lessonStart = obj.obj("data")?.get("lesson_start").safeStringOrNull(),
        lessonEnd = obj.obj("data")?.get("lesson_end").safeStringOrNull(),
    )
}

internal fun extractSubmissionList(data: JsonObject, baseUrl: String = LMS_SITE_URL): LmsSubmissionListResponse {
    val items = data.get("list").safeArray().mapNotNull { elem ->
        parseSubmissionItemOrNull(elem, baseUrl)
    }
    return LmsSubmissionListResponse(list = items, uploads = extractUploads(data, baseUrl))
}

private fun parseSubmissionItemOrNull(elem: JsonElement, baseUrl: String): LmsSubmissionItem? = try {
    val obj = elem.jsonObject
    LmsSubmissionItem(
        id = obj.get("id").safeInt(),
        activityId = obj.get("activity_id").safeInt(),
        studentId = obj.get("student_id").safeInt(),
        groupId = obj.get("group_id").safeInt(),
        canRetract = obj.get("can_retract").safeBoolean(),
        comment = obj.get("comment").safeStringOrNull() ?: "",
        createdAt = obj.get("created_at").safeStringOrNull(),
        createdBy = parseSubmissionCreator(obj.get("created_by").safeObject()),
        instructorComment = obj.get("instructor_comment").safeStringOrNull() ?: "",
        isLatestVersion = obj.get("is_latest_version").safeBoolean(),
        isResubmitted = obj.get("is_resubmitted").safeBoolean(),
        isRedo = obj.get("is_redo").safeBoolean(),
        mode = obj.get("mode").safeStringOrNull() ?: "",
        status = obj.get("status").safeStringOrNull() ?: "",
        isDraft = obj.get("is_draft").safeBoolean(),
        score = obj.get("score").safeStringOrNull(),
        finalScore = obj.get("final_score").safeStringOrNull(),
        scoreAt = obj.get("score_at").safeStringOrNull(),
        submittedAt = obj.get("submitted_at").safeStringOrNull(),
        submitByInstructor = obj.get("submit_by_instructor").safeBoolean(),
        submissionCorrect = parseSubmissionCorrect(obj.get("submission_correct").safeObject(), baseUrl),
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        content = obj.get("content").safeStringOrNull() ?: "",
        uploads = extractUploads(obj, baseUrl),
    )
} catch (e: Exception) {
    Log.w(LMS_API_LOG_TAG, "extractSubmissionList: skip bad item", e)
    null
}

private fun extractUploads(owner: JsonObject?, baseUrl: String): List<LmsUpload> =
    owner?.get("uploads").safeArray().mapNotNull { u ->
        try { extractUpload(u.jsonObject, baseUrl) } catch (_: Exception) { null }
    }

private fun parseSubmissionCreator(createdBy: JsonObject?): LmsSubmissionCreator = LmsSubmissionCreator(
    id = createdBy?.get("id").safeInt(),
    name = createdBy?.get("name").safeStringOrNull() ?: "",
    userNo = createdBy?.get("user_no").safeStringOrNull() ?: createdBy?.get("userNo").safeStringOrNull() ?: "",
)

private fun parseSubmissionCorrect(sc: JsonObject?, baseUrl: String): LmsSubmissionCorrect = LmsSubmissionCorrect(
    id = sc?.get("id").safeInt(),
    comment = sc?.get("comment").safeStringOrNull() ?: "",
    instructorScore = sc?.get("instructor_score").safeStringOrNull(),
    score = sc?.get("score").safeStringOrNull(),
    updatedAt = sc?.get("updated_at").safeStringOrNull() ?: "",
    uploads = extractUploads(sc, baseUrl),
)

internal fun extractNotification(o: JsonObject): LmsNotification {
    val p = o.get("payload").safeObject()
    val type = o.get("type").safeStringOrNull().orEmpty()
    val group = LmsNotificationGroups.of(type)
    val courseName = p?.get("course_name").safeStringOrNull().orEmpty()
    // #826 的公告路由以是否有课程名为准，不能仅凭附带的 course_id 改变公告已读接口。
    val courseId = if (group == LmsNotificationGroups.BULLETIN && courseName.isBlank()) 0 else positiveId(p, "course_id") ?: 0
    val (activityId, activityType, titleKey) = resolveNotificationTarget(group, p)
    val bulletinId = if (group == LmsNotificationGroups.BULLETIN && (courseName.isBlank() || courseId > 0)) {
        positiveId(p, "bulletin_id")
    } else null
    return LmsNotification(
        id = o.get("id").safeStringOrNull().orEmpty(),
        type = type,
        unread = o.get("unread").safeBoolean(),
        timestamp = o.get("timestamp")?.let { runCatching { it.longValue }.getOrNull() } ?: 0,
        courseId = courseId,
        courseName = courseName,
        activityId = activityId,
        activityType = activityType,
        bulletinId = bulletinId,
        title = (p?.get(titleKey).safeStringOrNull() ?: p?.get("activity_title").safeStringOrNull()).orEmpty(),
        deadline = extractNotificationDeadline(p),
        score = p?.get("score")?.takeUnless { it.isNull }?.safeStringOrNull(),
    )
}

private fun positiveId(payload: JsonObject?, key: String): Int? =
    payload?.get(key)?.safeInt()?.takeIf { it > 0 }

// payload 可能同时含多种 id，按新站分组决定目标，缺少对应 id 则只打开课程。
private fun resolveNotificationTarget(group: LmsNotificationGroup, p: JsonObject?): Triple<Int?, LmsActivityType, String> =
    when (group) {
        LmsNotificationGroups.HOMEWORK -> Triple(positiveId(p, "homework_id"), LmsActivityType.HOMEWORK, "homework_title")
        LmsNotificationGroups.EXAM -> Triple(positiveId(p, "exam_id")?.let(::lmsExamActivityId), LmsActivityType.EXAM, "exam_title")
        LmsNotificationGroups.BULLETIN -> Triple(null, LmsActivityType.UNKNOWN, "bulletin_title")
        else -> Triple(
            positiveId(p, "activity_id"),
            LmsActivityType.fromString(p?.get("activity_type").safeStringOrNull().orEmpty()),
            "activity_title",
        )
    }

private fun extractNotificationDeadline(p: JsonObject?): String? =
    p?.get("submit_closed_time").safeStringOrNull()
        ?: p?.get("deadline").safeStringOrNull()
        ?: p?.get("end_time").safeStringOrNull()

/** 讨论区一条主题的解析（公开给单测；`LmsApi.getForumTopics` 用它）。 */
internal fun extractForumTopic(obj: JsonObject, categoryId: Int, baseUrl: String = LMS_SITE_URL): LmsForumTopic {
    val createdByObj = obj.get("created_by").safeObject()
    val enrollments = obj.get("enrollments").safeArray()
    val role = enrollments.firstOrNull()?.safeObject()?.arr("roles")?.firstOrNull()?.safeStringOrNull()
    val uploads = obj.get("uploads").safeArray().mapNotNull { elem ->
        try { extractUpload(elem.jsonObject, baseUrl) } catch (_: Exception) { null }
    }
    val topicId = obj.get("id").safeInt()

    return LmsForumTopic(
        id = topicId,
        categoryId = categoryId,
        title = obj.get("title").safeStringOrNull().orEmpty(),
        content = obj.get("content").safeStringOrNull().orEmpty(),
        createdAt = obj.get("created_at").safeStringOrNull().orEmpty(),
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsForumUser(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull().orEmpty(),
            nickname = createdByObj?.get("nickname").safeStringOrNull(),
            userNo = createdByObj?.get("user_no").safeStringOrNull(),
            role = role
        ),
        replyCount = obj.get("reply_count").safeInt(),
        unreadReplyCount = obj.get("unread_reply_count").safeInt(),
        likeCount = obj.get("like_count").safeInt(),
        currentUserLiked = obj.get("current_user_liked").safeBoolean(),
        currentUserRead = obj.get("current_user_read").safeBoolean(),
        isHotTopic = obj.get("is_hot_topic").safeBoolean(),
        isTeacherTop = obj.get("is_teacher_top").safeBoolean(),
        topicToppedSort = obj.get("topic_topped_sort").safeInt(),
        userVisitsNumber = obj.get("user_visits_number").safeInt(),
        uploads = uploads
    )
}

/** 讨论区一条回复（含楼中楼评论）的解析（公开给单测；`LmsApi.getTopicReplies` 用它）。 */
internal fun extractForumReply(obj: JsonObject, topicId: Int, baseUrl: String = LMS_SITE_URL): LmsForumReply {
    val createdByObj = obj.get("created_by").safeObject()
    val comments = obj.arr("comments")?.mapNotNull { elem ->
        try {
            val cObj = elem.jsonObject
            val cCreatedBy = cObj.get("created_by").safeObject()
            LmsForumComment(
                id = cObj.get("id").safeInt(),
                content = cObj.get("content").safeStringOrNull().orEmpty(),
                createdAt = cObj.get("created_at").safeStringOrNull().orEmpty(),
                createdBy = LmsForumUser(
                    id = cCreatedBy?.get("id").safeInt(),
                    name = cCreatedBy?.get("name").safeStringOrNull().orEmpty(),
                    nickname = cCreatedBy?.get("nickname").safeStringOrNull(),
                    userNo = cCreatedBy?.get("user_no").safeStringOrNull()
                ),
                likeCount = cObj.get("like_count").safeInt()
            )
        } catch (_: Exception) { null }
    }.orEmpty()

    return LmsForumReply(
        id = obj.get("id").safeInt(),
        topicId = topicId,
        content = obj.get("content").safeStringOrNull().orEmpty(),
        createdAt = obj.get("created_at").safeStringOrNull().orEmpty(),
        updatedAt = obj.get("updated_at").safeStringOrNull(),
        createdBy = LmsForumUser(
            id = createdByObj?.get("id").safeInt(),
            name = createdByObj?.get("name").safeStringOrNull().orEmpty(),
            nickname = createdByObj?.get("nickname").safeStringOrNull(),
            userNo = createdByObj?.get("user_no").safeStringOrNull()
        ),
        likeCount = obj.get("like_count").safeInt(),
        currentUserLiked = obj.get("current_user_liked").safeBoolean(),
        replyCount = obj.get("reply_count").safeInt(),
        userVisitsNumber = obj.get("user_visits_number").safeInt(),
        comments = comments
    )
}

internal const val LMS_TODOS_PATH = "api/todos?no-intercept=true"

internal fun parseLmsTodos(data: JsonObject): List<LmsTodo> {
    val list = data.arr("todo_list") ?: throw RuntimeException("待办响应缺少 todo_list，顶层键=${data.keys}")
    return list.mapNotNull { elem ->
        val o = elem.safeObject() ?: return@mapNotNull null
        LmsTodo(
            type = o.get("type").safeStringOrNull().orEmpty(),
            id = o.get("id").safeInt(),
            courseId = o.get("course_id").safeInt(),
            courseName = o.get("course_name").safeStringOrNull().orEmpty(),
            title = o.get("title").safeStringOrNull().orEmpty(),
            endTime = o.get("end_time").safeStringOrNull()?.takeIf { it.isNotBlank() },
        )
    }
}


internal const val LMS_MY_COURSES_PATH = "api/my-courses"

/** 区分空列表与无效响应。单个非对象条目不应使整学期课程消失。 */
internal fun parseLmsCourses(data: JsonObject, invalid: (String) -> Nothing): List<LmsCourseSummary> {
    val rows = data["courses"] as? JsonArray ?: invalid("课程列表响应缺少 courses")
    return rows.mapNotNull { (it as? JsonObject)?.let(::extractCourseSummary) }
}

/** 两端映射到各自会话错误。解析异常可能包含响应原文，不向上层传递。 */
internal fun parseLmsResponse(body: String?, expired: () -> Nothing, invalid: (String) -> Nothing): JsonObject =
    parseLmsValue(body, expired, invalid) as? JsonObject ?: invalid("思源学堂返回了非预期的数据")

internal fun parseLmsValue(body: String?, expired: () -> Nothing, invalid: (String) -> Nothing): JsonElement {
    if (body.isNullOrBlank()) invalid("思源学堂返回了空响应")
    if (body.trimStart().startsWith('<')) expired()
    val root = try {
        com.xjtu.toolbox.util.AppJson.parseToJsonElement(body)
    } catch (_: IllegalArgumentException) {
        null
    } ?: invalid("思源学堂返回了非预期的数据")
    val objectValue = root as? JsonObject ?: return root
    if (objectValue["code"].safeInt() in setOf(401, 403)) expired()
    if (objectValue["error"].safeString().isNotBlank() || objectValue["errors"].let {
            when (it) {
                is JsonArray -> it.isNotEmpty()
                is JsonObject -> it.isNotEmpty()
                else -> !it.isNull
            }
        }) {
        invalid("思源学堂请求失败，请检查登录状态")
    }
    return root
}
