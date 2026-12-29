package com.xjtu.toolbox.lms

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.safeDoubleOrNull
import com.xjtu.toolbox.util.safeIntOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** 随堂测试只用课堂接口的元数据。读取详情不发卷、不取题目、不读取班级提交列表。 */
internal fun parseClassroomQuizDetail(
    value: JsonElement,
    courseId: Int,
    activityId: Int,
): LmsClassroomQuizDetail {
    val row = value as? JsonObject ?: invalidQuiz()
    if (row["id"].safeIntOrNull() != activityId || !row.matchesIfPresent("course_id", courseId)) invalidQuiz()
    if ("type" in row && row.quizText("type") !in setOf("classroom", "classroom_exam")) invalidQuiz()
    val timed = row.flag("is_timed")
    val detail = LmsClassroomQuizDetail(
        title = row.quizText("title"),
        status = when (row.quizText("status")) {
            "none" -> SharedDataStrings.current.lmsQuizStatusNotStarted
            "start" -> SharedDataStrings.current.lmsQuizStatusOngoing
            "finish" -> SharedDataStrings.current.lmsQuizStatusFinished
            else -> if (row.flag("is_in_progress") == true) SharedDataStrings.current.lmsQuizStatusOngoing else null
        },
        startAt = row.quizText("start_at") ?: row.quizText("start_time"),
        finishAt = row.quizText("finish_at"),
        subjectCount = row["subjects_count"].safeIntOrNull()?.takeIf { it >= 0 },
        timed = timed,
        durationSeconds = row["duration"].safeIntOrNull()?.takeIf { timed == true && it > 0 },
        controlledBySubject = row.flag("is_quiz_control_by_subject"),
    )
    if (detail == LmsClassroomQuizDetail()) invalidQuiz()
    return detail
}

internal fun parseClassroomQuizResult(
    value: JsonElement,
    courseId: Int,
    activityId: Int,
    studentId: Int,
): LmsClassroomQuizResult? {
    if (value == JsonNull) return null
    val row = value as? JsonObject ?: invalidQuiz()
    if (row.isEmpty()) return null
    if (row["examinee_id"].safeIntOrNull() != studentId ||
        !row.matchesIfPresent("course_id", courseId) || !row.matchesIfPresent("classroom_id", activityId)
    ) invalidQuiz()
    val subjects = (row["submission_data"] as? JsonObject)?.get("subjects") as? JsonArray
    val score = row["score"].safeDoubleOrNull()?.takeIf { it.isFinite() }
    val count = subjects?.answeredSubjectCount()
    if (score == null && count == null && (row["id"].safeIntOrNull() ?: 0) <= 0) invalidQuiz()
    return LmsClassroomQuizResult(score, count)
}

// 按学堂的提交统计口径，文本、选择、填空、附件任一有值才算作答，空的题目占位不计入。
private fun JsonArray.answeredSubjectCount(): Int? {
    val answered = mutableSetOf<Int>()
    for (subject in this) {
        val row = subject as? JsonObject ?: return null
        val id = row["subject_id"].safeIntOrNull()?.takeIf { it > 0 } ?: return null
        val hasAnswer = row.quizText("answer") != null ||
            listOf("answer_option_ids", "answers", "attachments").any { (row[it] as? JsonArray)?.isNotEmpty() == true }
        if (hasAnswer) answered += id
    }
    return answered.size
}

private fun JsonObject.flag(name: String) = (get(name) as? JsonPrimitive)?.booleanOrNull
private fun JsonObject.matchesIfPresent(name: String, expected: Int) = name !in this || get(name).safeIntOrNull() == expected
private fun JsonObject.quizText(name: String) =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
private fun invalidQuiz(): Nothing = error(SharedDataStrings.current.lmsQuizDataUnconfirmed)
