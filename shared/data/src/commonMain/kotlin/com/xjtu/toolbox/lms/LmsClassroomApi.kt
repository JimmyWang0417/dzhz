package com.xjtu.toolbox.lms

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 共享的只读课堂互动请求，由调用方将每次操作绑定到当前激活账号。 */
internal class LmsClassroomApi(
    private val get: suspend (String) -> JsonElement,
    private val userId: suspend () -> Int?,
) : LmsClassroomSource {
    override suspend fun rollcallOngoing(courseId: Int): Boolean {
        require(courseId > 0)
        return parseRollcallOngoing(get(LmsPath.ROLLCALL_STATUS.path(courseId)))
    }

    override suspend fun rollcalls(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        val uid = checkNotNull(userId()?.takeIf { it > 0 }) { "未取得学堂用户编号" }
        return parseClassroomItems(get(LmsPath.STUDENT_ROLLCALLS.path(courseId, uid)), courseId, rollcalls = true)
    }

    override suspend fun ongoingInteractions(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        return parseClassroomItems(get(LmsPath.ONGOING_INTERACTIONS.path()), courseId, global = true)
    }

    override suspend fun interactions(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        return parseClassroomItems(get(LmsPath.COURSE_INTERACTIONS.path(courseId)), courseId)
    }
}

private fun malformedClassroom(): Nothing = error("学堂课堂响应无法识别")

internal fun parseRollcallOngoing(value: JsonElement): Boolean {
    val flag = when (value) {
        is JsonObject -> value["is_ongoing"] ?: value["ongoing"] ?: value["isOngoing"] ?: value["data"]
        else -> value
    }
    return when ((flag as? JsonPrimitive)?.contentOrNull) {
        "true", "1" -> true
        "false", "0" -> false
        else -> malformedClassroom()
    }
}

private fun JsonObject.text(vararg names: String): String? = names.firstNotNullOfOrNull {
    (get(it) as? JsonPrimitive)?.takeIf { field -> field.isString }?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)
}

private fun classroomStatus(raw: String?): String? = when (raw) {
    "present", "normal", "attended" -> "已到"
    "absence", "absent" -> "缺勤"
    "late" -> "迟到"
    "leave", "excused" -> "请假"
    "ongoing", "in_progress" -> "进行中"
    "closed", "ended", "finished" -> "已结束"
    else -> raw?.takeIf { it.length <= 20 && it.any { char -> char in '一'..'龥' } }
}

/** 全站进行中接口必须逐条核对课程，不能把另一门课的互动挂在当前课下。 */
internal fun parseClassroomItems(
    value: JsonElement,
    courseId: Int,
    rollcalls: Boolean = false,
    global: Boolean = false,
): List<LmsClassroomItem> = classroomRows(value, if (rollcalls) "rollcalls" else "interactions")
    .mapNotNull { element -> parseClassroomRow(element, courseId, rollcalls, global) }

private fun classroomRows(value: JsonElement, key: String): JsonArray {
    if (value is JsonArray) return value
    val root = value as? JsonObject ?: malformedClassroom()
    val data = root["data"]
    return root[key] as? JsonArray
        ?: data as? JsonArray
        ?: (data as? JsonObject)?.get(key) as? JsonArray
        ?: root["items"] as? JsonArray
        ?: malformedClassroom()
}

private fun parseClassroomRow(
    element: JsonElement,
    courseId: Int,
    rollcalls: Boolean,
    global: Boolean,
): LmsClassroomItem? {
    val row = element as? JsonObject ?: malformedClassroom()
    val detail = row[if (rollcalls) "rollcall" else "interaction"] as? JsonObject ?: row
    val owner = row["course_id"] ?: detail["course_id"] ?: (row["course"] as? JsonObject)?.get("id")
    if ((owner != null || global) && !matchesCourseOwner(owner, courseId)) return null
    val title = detail.text("title", "name")
    val time = detail.text("start_time", "started_at", "created_at", "created_time")
    val status = classroomStatus(row.text("status", "attendance_status", "state"))
    if (title == null && time == null && status == null) malformedClassroom()
    return LmsClassroomItem(title ?: if (rollcalls) "签到" else "课堂互动", time, status)
}

private fun matchesCourseOwner(owner: JsonElement?, courseId: Int): Boolean {
    val id = (owner as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: malformedClassroom()
    return id == courseId
}
