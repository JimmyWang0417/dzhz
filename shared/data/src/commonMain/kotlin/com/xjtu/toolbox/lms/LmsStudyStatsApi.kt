// l10n-ignore-file
package com.xjtu.toolbox.lms

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

internal class LmsStudyStatsApi(
    private val get: suspend (String) -> JsonElement,
    private val userId: suspend () -> Int?,
) : LmsStudyStatsSource {
    override suspend fun studentStats(courseId: Int): LmsStudyStats {
        require(courseId > 0)
        val uid = checkNotNull(userId()?.takeIf { it > 0 }) { "未取得学堂用户编号" }
        return parseLmsStudyStats(get(LmsPath.STUDENT_STATS.path(uid, courseId)))
    }

    override suspend fun myCompleteness(courseId: Int): String {
        require(courseId > 0)
        return parseMyCompleteness(get(LmsPath.MY_COMPLETENESS.path(courseId)))
    }
}

internal fun parseLmsStudyStats(json: JsonElement): LmsStudyStats {
    val root = json.statsBody() as? JsonObject ?: unknownStats()
    val student = root["student_stats"] as? JsonObject ?: root["student"] as? JsonObject ?: root
    val course = root["course"] as? JsonObject
    val stats = LmsStudyStats(
        completeness = root.percentage("study_completeness")
            ?: student.metric("completeness", "student_completeness", "my_completeness"),
        courseAverage = root.percentage("avg_study_completeness")
            ?: root.metric("course_average", "average_completeness", "course_average_completeness")
            ?: course?.metric("average_completeness", "course_average"),
        studentCount = listOf("student_count", "students_count", "class_size").firstNotNullOfOrNull {
            root.count(it) ?: course?.count(it)
        },
        student = student.ratios(),
        course = (root["course_avg"] as? JsonObject)?.ratios() ?: LmsStudyRatios(),
    )
    if (stats == LmsStudyStats()) unknownStats()
    return stats
}

private fun JsonObject.ratios() = LmsStudyRatios(
    attendance = percentage("attendance"),
    homework = percentage("homework_percentage")
        ?: metric("homework_ratio", "homework_submission_ratio", "homework_completion_ratio"),
    forum = percentage("forum_percentage"),
    interaction = percentage("interaction_percentage"),
    exam = percentage("exam_percentage")
        ?: metric("exam_ratio", "exam_submission_ratio", "exam_completion_ratio"),
)

internal fun parseMyCompleteness(json: JsonElement): String {
    val value = json.statsBody()
    if (value !is JsonObject) return value.numericText() ?: unknownStats()
    val progress = value.percentage("study_completeness") ?: value.metric("my_completeness", "completeness")
    val result = value["completed_result"] as? JsonObject
    val done = result?.count("total_completed")
    val total = result?.count("total_activities")
    // 完成度由学堂根据活动规则计算，完成项数只作为补充，不用两者相除替代。
    if (done != null && total != null && done <= total) {
        if (total == 0) return progress ?: "暂无活动"
        return listOfNotNull(progress, "$done/$total 项").joinToString(" · ")
    }
    return progress ?: unknownStats()
}

private fun unknownStats(): Nothing = throw UnknownStudyStats()
private fun JsonElement.statsBody(): JsonElement = (this as? JsonObject)?.get("data") ?: this
private fun JsonObject.metric(vararg names: String) = names.firstNotNullOfOrNull { this[it]?.numericText() }
private fun JsonObject.count(name: String) = (this[name] as? JsonPrimitive)?.intOrNull?.takeIf { it >= 0 }

// 新版统计和课程页的这些字段已是百分制，0.5 表示 0.5%。旧版未标单位的 ratio 保留原文。
private fun JsonObject.percentage(name: String): String? {
    val text = get(name)?.numericText() ?: return null
    return if (text.endsWith('%') || text.endsWith('％')) text else "$text%"
}

private fun JsonElement.numericText(): String? {
    val text = (this as? JsonPrimitive)?.contentOrNull?.trim() ?: return null
    val digits = if (text.endsWith('%') || text.endsWith('％')) text.dropLast(1).trimEnd() else text
    val number = digits.toDoubleOrNull() ?: return null
    return text.takeIf { number.isFinite() && number >= 0 }
}
