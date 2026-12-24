package com.xjtu.toolbox.lms

import kotlinx.serialization.json.*

internal class LmsLearningRecordsApi(private val get: suspend (String) -> JsonElement) {
    suspend fun recentCourses(): List<LmsCourseSummary> =
        parseRecentCourses(get(LmsPath.RECENT_COURSES.path()))

    suspend fun coursewareQuizzes(activityId: Int, onlineVideo: Boolean): List<LmsCoursewareQuiz> {
        require(activityId > 0)
        val endpoint = if (onlineVideo) LmsPath.VIDEO_QUIZZES else LmsPath.COURSEWARE_QUIZZES
        return parseCoursewareQuizzes(get(endpoint.path(activityId)))
    }

    suspend fun quizSubmission(quizId: Int, onlineVideo: Boolean): LmsQuizSubmission? {
        require(quizId > 0)
        val endpoint = if (onlineVideo) LmsPath.VIDEO_QUIZ_SUBMISSION else LmsPath.QUIZ_SUBMISSION
        return parseQuizSubmission(get(endpoint.path(quizId)))
    }

    suspend fun unplayedSegments(activityId: Int): List<LmsUnplayedSegment> {
        require(activityId > 0)
        return parseUnplayedSegments(get(LmsPath.UNPLAYED_SEGMENTS.path(activityId)))
    }
}

internal fun parseRecentCourses(data: JsonElement): List<LmsCourseSummary> =
    data.records("courses", "recently_visited_courses") { entry ->
        val obj = entry as? JsonObject ?: return@records null
        val course = obj["course"] as? JsonObject ?: obj
        val id = course.number("course_id", "id")?.takeIf { it > 0 } ?: return@records null
        val name = course.text("course_name", "name") ?: return@records null
        extractCourseSummary(course).copy(id = id, name = name)
    }.distinctBy { it.id }

internal fun parseCoursewareQuizzes(data: JsonElement): List<LmsCoursewareQuiz> =
    data.records("quizzes", "courseware_quizzes") { entry ->
        val obj = entry as? JsonObject ?: return@records null
        val id = obj.number("quiz_id", "id")?.takeIf { it > 0 } ?: return@records null
        LmsCoursewareQuiz(
            id,
            obj.text("title", "name")?.let(::htmlToPlainText).orEmpty(),
            obj.number("time_point", "start_time", "time")?.takeIf { it >= 0 },
        )
    }.distinctBy { it.id }

internal fun parseQuizSubmission(data: JsonElement): LmsQuizSubmission? {
    val body = (data as? JsonObject)?.let { it["submission"] ?: it["my_submission"] } ?: data
    if (body == JsonNull) return null
    val obj = body as? JsonObject ?: invalidRecord()
    val submitted = obj.text("submitted_at", "submit_time", "created_at")
    val score = obj.text("score")?.toDoubleOrNull()?.takeIf { it.isFinite() }
    val answer = obj.text("answer", "content")?.let(::htmlToPlainText)
    if (submitted == null && score == null && answer == null && obj.number("id") == null) invalidRecord()
    return LmsQuizSubmission(submitted, score, answer)
}

internal fun parseUnplayedSegments(data: JsonElement): List<LmsUnplayedSegment> =
    data.records("unplayed_segments", "segments") { item ->
        val (start, end) = when (item) {
            is JsonArray -> item.getOrNull(0).asInt() to item.getOrNull(1).asInt()
            is JsonObject -> item.number("start", "start_time") to item.number("end", "end_time")
            else -> return@records null
        }
        if (start == null || end == null || start < 0 || end <= start) return@records null
        LmsUnplayedSegment(start, end)
    }.distinct().sortedBy { it.startSeconds }

// 新站返回空列表和返回异常页必须分开，尤其不能因格式变化而显示「没有未看片段」。
private fun <T : Any> JsonElement.records(vararg keys: String, parse: (JsonElement) -> T?): List<T> {
    val array = when (this) {
        is JsonArray -> this
        is JsonObject -> keys.firstNotNullOfOrNull { this[it] as? JsonArray } ?: invalidRecord()
        else -> invalidRecord()
    }
    return array.mapNotNull(parse).also { if (array.isNotEmpty() && it.isEmpty()) invalidRecord() }
}

private fun invalidRecord(): Nothing = throw IllegalStateException("无法识别学堂学习记录")
private fun JsonObject.text(vararg keys: String) = keys.firstNotNullOfOrNull {
    (this[it] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
}
private fun JsonObject.number(vararg keys: String) = keys.firstNotNullOfOrNull { this[it].asInt() }
private fun JsonElement?.asInt() = (this as? JsonPrimitive)?.intOrNull
