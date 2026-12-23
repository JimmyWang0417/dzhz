package com.xjtu.toolbox.lms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal class AppLmsStudyStatsSource(private val api: suspend () -> LmsApi) : LmsStudyStatsSource {
    override suspend fun studentStats(courseId: Int): LmsStudyStats = withContext(Dispatchers.IO) {
        require(courseId > 0)
        val current = api()
        val uid = current.getUserInfo().id
        check(uid > 0) { "未取得学堂用户编号" }
        parseLmsStudyStats(current.learningJson("/api/stat/students/$uid/courses/$courseId"))
    }

    override suspend fun myCompleteness(courseId: Int): String = withContext(Dispatchers.IO) {
        require(courseId > 0)
        parseMyCompleteness(api().learningJson("/api/course/$courseId/my-completeness"))
    }
}

internal fun parseLmsStudyStats(json: JsonElement): LmsStudyStats {
    val root = json.statsBody() as? JsonObject ?: unknownStats()
    val student = root["student"] as? JsonObject ?: root
    val course = root["course"] as? JsonObject
    val stats = LmsStudyStats(
        completeness = student.metric("completeness", "student_completeness", "my_completeness"),
        homeworkRatio = student.metric("homework_ratio", "homework_submission_ratio", "homework_completion_ratio"),
        examRatio = student.metric("exam_ratio", "exam_submission_ratio", "exam_completion_ratio"),
        courseAverage = root.metric("course_average", "average_completeness", "course_average_completeness")
            ?: course?.metric("average_completeness", "course_average"),
        studentCount = listOf("student_count", "students_count", "class_size").firstNotNullOfOrNull {
            ((root[it] ?: course?.get(it)) as? JsonPrimitive)?.intOrNull?.takeIf { count -> count >= 0 }
        },
    )
    if (stats == LmsStudyStats()) unknownStats()
    return stats
}

internal fun parseMyCompleteness(json: JsonElement): String {
    val value = json.statsBody()
    return when (value) {
        is JsonObject -> value.metric("my_completeness", "completeness")
        else -> value.numericText()
    } ?: unknownStats()
}

private fun unknownStats(): Nothing = throw UnknownStudyStats()
private fun JsonElement.statsBody(): JsonElement = (this as? JsonObject)?.get("data") ?: this
private fun JsonObject.metric(vararg names: String) = names.firstNotNullOfOrNull { this[it]?.numericText() }

// 不把 0.5 换算成 50%，也不将没有单位的 50 擅自补上百分号。
private fun JsonElement.numericText(): String? {
    val text = (this as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
    val number = text.removeSuffix("%").removeSuffix("％").trimEnd().toDoubleOrNull() ?: return null
    return text.takeIf { number.isFinite() && number >= 0 }
}
