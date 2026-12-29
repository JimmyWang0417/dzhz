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

/** 只查询当前登录人的互动教材记录。这里用课程活动 id，不用课堂互动列表里的点名或投票 id。 */
internal suspend fun readInteractionSubmission(
    activityId: Int,
    get: suspend (String) -> JsonElement,
): LmsInteractionSubmission? {
    require(activityId > 0)
    val value = get(LmsPath.INTERACTION_SUBMISSION.path(activityId))
    if (value == JsonNull) return null
    val row = value as? JsonObject ?: error(SharedDataStrings.current.lmsInteractionFormatInvalid)
    if (row.isEmpty()) return null
    check("activity_id" !in row || row["activity_id"].safeIntOrNull() == activityId) { SharedDataStrings.current.lmsInteractionRecordMismatch }
    val finished = when (row.text("status")) {
        "finished" -> true
        "not_finished" -> false
        else -> error(SharedDataStrings.current.lmsInteractionStatusUnknown)
    }
    val selected = (row["submission_data"] as? JsonObject)?.selections()
    val subjects = (row["subjects_data"] as? JsonObject)?.get("subjects") as? JsonArray
    return LmsInteractionSubmission(
        finished = finished,
        valid = (row["is_valid"] as? JsonPrimitive)?.booleanOrNull,
        score = row["score"].safeDoubleOrNull()?.takeIf { it.isFinite() },
        recordedAt = row.text("updated_at") ?: row.text("created_at"),
        answeredCount = selected?.size,
        answeredSubjectIds = selected?.keys?.toSet(),
        subjectCount = subjects?.size?.takeIf { it > 0 && it >= (selected?.size ?: 0) },
        answers = subjects.orEmpty().mapIndexedNotNull { index, item ->
            val question = item as? JsonObject ?: return@mapIndexedNotNull null
            val id = question["id"].safeIntOrNull() ?: return@mapIndexedNotNull null
            val choices = selected?.get(id) ?: return@mapIndexedNotNull null
            question.answer(index, choices)
        },
    )
}

internal fun parseInteractionMaterial(activity: JsonObject): LmsInteractionMaterial? {
    val attributes = activity["interaction_activity_attributes"] as? JsonObject ?: return null
    val video = attributes["video_quiz"] as? JsonObject ?: return null
    val times = video["subjects_timestamp"] as? JsonObject
    return LmsInteractionMaterial(
        subjectCount = video["num_of_subjects"].safeIntOrNull()?.takeIf { it >= 0 },
        repeatAnswer = (attributes["repeat_answer"] as? JsonPrimitive)?.booleanOrNull,
        requiresCorrectAnswer = when (attributes.text("answer_limit")) {
            "answer_correctly_to_continue" -> true
            "unlimited" -> false
            else -> null
        },
        groups = times?.entries.orEmpty().mapNotNull { (time, value) ->
            // 学堂播放器用 HHmmss 作为题组键，不能按视频秒数解析。
            if (!videoTimestamp.matches(time)) return@mapNotNull null
            val ids = value as? JsonArray ?: return@mapNotNull null
            val subjects = ids.map { it.safeIntOrNull()?.takeIf { id -> id > 0 } ?: return@mapNotNull null }
            if (subjects.isEmpty()) return@mapNotNull null
            LmsInteractionGroup(time.chunked(2).joinToString(":"), subjects.distinct())
        }.sortedBy { it.timestamp },
    )
}

private val videoTimestamp = Regex("[0-9]{2}[0-5][0-9][0-5][0-9]")

// 空选项数组表示该题未作答。识别不了选择记录时，仍展示状态，但不推断答了几题。
private fun JsonObject.selections(): Map<Int, Set<Int>>? {
    val answers = mutableMapOf<Int, Set<Int>>()
    for ((key, value) in this) {
        val subjectId = key.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val options = value as? JsonArray ?: return null
        if (options.isEmpty()) continue
        answers[subjectId] = options.map { it.safeIntOrNull()?.takeIf { id -> id > 0 } ?: return null }.toSet()
    }
    return answers
}

// 仅用本次作答的题目快照还原学生选项。图片选项或旧快照缺失时，不根据选项编号猜答案。
private fun JsonObject.answer(index: Int, ids: Set<Int>): LmsInteractionAnswer? {
    val options = this["options"] as? JsonArray ?: return null
    val choices = options.mapNotNull { item ->
        val option = item as? JsonObject ?: return@mapNotNull null
        val id = option["id"].safeIntOrNull() ?: return@mapNotNull null
        if (id !in ids) return@mapNotNull null
        val label = option.text("content")?.let(::htmlToPlainText)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        id to label
    }.toMap()
    if (choices.size != ids.size) return null
    val title = text("description")?.let(::htmlToPlainText)?.takeIf { it.isNotBlank() } ?: SharedDataStrings.current.lmsQuestionNumber(index + 1)
    return LmsInteractionAnswer(title, choices.values.toList())
}

private fun JsonObject.text(name: String): String? =
    (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.takeIf { it.isNotEmpty() }
