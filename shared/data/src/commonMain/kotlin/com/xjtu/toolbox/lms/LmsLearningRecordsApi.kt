// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.ceil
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
        val data = get(endpoint.path(quizId))
        // 选择题只返回所选选项编号。展开后确实有选择题才取题目，一份提交最多再请求一次。
        val subjects = if (!onlineVideo && data.submissionBody()?.answers().orEmpty().any { it.optionIds().isNotEmpty() }) {
            try {
                get(LmsPath.QUIZ_SUBJECTS.path(quizId))
            } catch (e: CancellationException) {
                throw e
            } catch (e: AccountSwitchedException) {
                throw e
            } catch (_: Exception) {
                null // 选项文字取不到也保留已取得的提交记录
            }
        } else null
        return parseQuizSubmission(data, subjects)
    }

    suspend fun unplayedSegments(activityId: Int): List<LmsUnplayedSegment> {
        require(activityId > 0)
        return parseUnplayedSegments(get(LmsPath.UNPLAYED_SEGMENTS.path(activityId)))
    }
}

internal fun parseRecentCourses(data: JsonElement): List<LmsCourseSummary> =
    data.records("visited_courses", "courses", "recently_visited_courses") { entry ->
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
            id = id,
            title = obj.text("title", "name")?.let(::htmlToPlainText).orEmpty(),
            timeSeconds = obj.number("time_point", "start_time", "time")?.takeIf { it >= 0 },
            uploadReferenceId = obj.number("upload_reference_id")?.takeIf { it > 0 },
            subjectCount = obj.number("subjects_count", "num_of_subjects")?.takeIf { it >= 0 },
            submittedTimes = obj.number("submitted_times")?.takeIf { it >= 0 },
            hasSubmission = (obj["has_submission"] as? JsonPrimitive)?.booleanOrNull,
        )
    }.distinctBy { it.id }

private fun JsonElement.submissionBody(): JsonObject? {
    val body = (this as? JsonObject)?.let { it["submission"] ?: it["my_submission"] } ?: this
    if (body == JsonNull) return null
    val obj = body as? JsonObject ?: invalidRecord()
    return obj.takeUnless { it.number("id") == 0 }
}

private fun JsonObject.answers() = ((this["submission_data"] as? JsonObject)?.get("subjects_answers") as? JsonArray)
    .orEmpty().filterIsInstance<JsonObject>()

private fun JsonObject.optionIds() = (this["answer_option_ids"] as? JsonArray).orEmpty().mapNotNull { it.asInt() }

/** 仅按题号和本人选择的选项编号匹配文字，不投影参考答案或解析。 */
private fun JsonObject.answerText(subject: JsonObject?): String? {
    val ids = optionIds()
    if (ids.isNotEmpty()) {
        val options = (subject?.get("options") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val selected = ids.mapNotNull { id ->
            options.firstOrNull { it.number("id") == id }?.text("content")?.let(::htmlToPlainText)?.takeIf(String::isNotBlank)
        }
        return if (selected.size == ids.size) selected.joinToString("、") else "已选 ${ids.size} 项（选项内容暂不可用）"
    }
    return (this["answers"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .sortedBy { it.number("sort") }.mapNotNull { it.text("content")?.let(::htmlToPlainText) }
        .joinToString("、").takeIf(String::isNotBlank)
}

internal fun parseQuizSubmission(data: JsonElement, subjects: JsonElement? = null): LmsQuizSubmission? {
    val obj = data.submissionBody() ?: return null
    val submitted = obj.text("submitted_at", "submit_time", "created_at")
    val score = obj.text("score")?.toDoubleOrNull()?.takeIf { it.isFinite() }
    val answer = obj.text("answer", "content")?.let(::htmlToPlainText)?.takeIf(String::isNotBlank)
    val times = obj.number("submitted_times")?.takeIf { it > 0 }
    val rows = (subjects as? JsonObject)?.get("subjects") as? JsonArray ?: subjects as? JsonArray
    // 提交数组可乱序或缺题。只有题目列表里的位置可以作题号，未匹配时只显示答案。
    val byId = rows.orEmpty().mapIndexedNotNull { index, item ->
        val subject = item as? JsonObject ?: return@mapIndexedNotNull null
        subject.number("id")?.let { it to IndexedValue(index, subject) }
    }.toMap()
    val replies = obj.answers().mapNotNull { row ->
        val subject = row.number("subject_id")?.let(byId::get)
        row.answerText(subject?.value)?.let { subject?.index to it }
    }.sortedBy { it.first ?: Int.MAX_VALUE }.map { (index, text) ->
        if (index == null) text else "第 ${index + 1} 题 · $text"
    }
    if (submitted == null && score == null && answer == null && times == null &&
        replies.isEmpty() && (obj.number("id") ?: 0) <= 0
    ) invalidRecord()
    val limit = (data as? JsonObject)?.number("submit_times")?.takeIf { it > 0 }
    return LmsQuizSubmission(submitted, score, answer, times, limit, replies)
}

internal fun parseUnplayedSegments(data: JsonElement): List<LmsUnplayedSegment> =
    data.records("unplayed_segments", "segments") { item ->
        val (start, end) = when (item) {
            is JsonArray -> item.getOrNull(0).seconds() to item.getOrNull(1).seconds()
            is JsonObject -> (item["start"].seconds() ?: item["start_time"].seconds()) to
                (item["end"].seconds() ?: item["end_time"].seconds())
            else -> return@records null
        }
        if (start == null || end == null || end <= start) return@records null
        // 按整秒显示时向外取整，保留不足一秒的区间。
        LmsUnplayedSegment(start.toInt(), ceil(end).toInt())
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
private fun JsonElement?.seconds() = (this as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0 && it <= Int.MAX_VALUE }
