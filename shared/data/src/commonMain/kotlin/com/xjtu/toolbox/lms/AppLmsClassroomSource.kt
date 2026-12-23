package com.xjtu.toolbox.lms

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 只请求 #826 列出的学生侧读接口。签到记录使用同一会话里的学堂 uid。 */
internal class AppLmsClassroomSource(private val api: suspend () -> LmsApi) : LmsClassroomSource {
    override suspend fun rollcallOngoing(courseId: Int): Boolean = withContext(Dispatchers.IO) {
        require(courseId > 0)
        parseRollcallOngoing(api().learningJson("/api/course/$courseId/rollcall/is-ongoing"))
    }

    override suspend fun rollcalls(courseId: Int): List<LmsClassroomItem> = withContext(Dispatchers.IO) {
        require(courseId > 0)
        val current = api()
        val uid = current.getUserInfo().id
        check(uid > 0) { "未取得学堂用户编号" }
        parseClassroomItems(current.learningJson("/api/course/$courseId/student/$uid/rollcalls"), courseId, rollcalls = true)
    }

    override suspend fun ongoingInteractions(courseId: Int): List<LmsClassroomItem> = withContext(Dispatchers.IO) {
        require(courseId > 0)
        parseClassroomItems(api().learningJson("/api/courses/interaction/on-going"), courseId, global = true)
    }

    override suspend fun interactions(courseId: Int): List<LmsClassroomItem> = withContext(Dispatchers.IO) {
        require(courseId > 0)
        parseClassroomItems(api().learningJson("/api/courses/$courseId/interactions"), courseId)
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
): List<LmsClassroomItem> {
    val key = if (rollcalls) "rollcalls" else "interactions"
    val root = value as? JsonObject
    val data = root?.get("data")
    val rows = value as? JsonArray ?: root?.get(key) as? JsonArray ?: data as? JsonArray
        ?: (data as? JsonObject)?.get(key) as? JsonArray ?: root?.get("items") as? JsonArray
        ?: malformedClassroom()
    return rows.mapNotNull { element ->
        val row = element as? JsonObject ?: malformedClassroom()
        val detail = row[if (rollcalls) "rollcall" else "interaction"] as? JsonObject ?: row
        val owner = row["course_id"] ?: detail["course_id"] ?: (row["course"] as? JsonObject)?.get("id")
        if (owner != null || global) {
            val id = (owner as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: malformedClassroom()
            if (id != courseId) return@mapNotNull null
        }
        val title = detail.text("title", "name")
        val time = detail.text("start_time", "started_at", "created_at", "created_time")
        val status = classroomStatus(row.text("status", "attendance_status", "state"))
        if (title == null && time == null && status == null) malformedClassroom()
        LmsClassroomItem(title ?: if (rollcalls) "签到" else "课堂互动", time, status)
    }
}
