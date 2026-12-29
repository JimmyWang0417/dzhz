// l10n-ignore-file
package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.AccountSwitchedException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/** 每次操作绑定到调用方的同一学堂会话。 */
internal class LmsClassroomApi(
    private val get: suspend (String) -> JsonElement,
    private val userId: suspend () -> Int?,
    private val putAnswer: (suspend (Int, String) -> Pair<Int, String>)? = null,
    private val deviceId: () -> String = { rollcallDeviceId },
) : LmsClassroomSource {
    private suspend fun student() = checkNotNull(userId()?.takeIf { it > 0 }) { "未取得学堂用户编号" }

    override suspend fun currentRollcalls(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        // 部分课程对学生的 is-ongoing 返回 403。学生端接口还给出点名编号和本人状态。
        val studentId = student()
        return try {
            parseClassroomItems(get(LmsPath.CURRENT_ROLLCALLS.path(courseId)), courseId, rollcalls = true, studentId = studentId)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (switched: AccountSwitchedException) {
            throw switched
        } catch (_: Exception) {
            val active = parseRollcallOngoing(get(LmsPath.ROLLCALL_STATUS.path(courseId)))
            if (active) listOf(
                LmsClassroomItem("有进行中的签到", action = LmsClassroomAction("rollcall_history", courseId)),
            ) else emptyList()
        }
    }

    override suspend fun rollcalls(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        val uid = student()
        return parseClassroomItems(get(LmsPath.STUDENT_ROLLCALLS.path(courseId, uid)), courseId, rollcalls = true, studentId = uid)
    }

    override suspend fun classroomQuizzes(courseId: Int): List<LmsClassroomItem> {
        require(courseId > 0)
        // 随堂测试单独列出，不与同号的普通活动或投票合并。
        val value = get(LmsPath.CLASSROOM_QUIZZES.path(courseId))
        return classroomRows(value, "classrooms").mapNotNull {
            val row = it as? JsonObject ?: malformedClassroom()
            parseClassroomRow(row, courseId, rollcalls = false, classroomQuiz = true)
        }
    }

    override suspend fun classroomQuizDetail(courseId: Int, activityId: Int): LmsClassroomQuizDetail {
        require(courseId > 0 && activityId > 0)
        return parseClassroomQuizDetail(get(LmsPath.CLASSROOM_QUIZ_DETAIL.path(activityId)), courseId, activityId)
    }

    override suspend fun classroomQuizResult(courseId: Int, activityId: Int): LmsClassroomQuizResult? {
        require(courseId > 0 && activityId > 0)
        val uid = student()
        val value = get(LmsPath.CLASSROOM_QUIZ_RESULT.path(activityId))
        return parseClassroomQuizResult(value, courseId, activityId, uid)
    }

    override suspend fun interactionSubmission(activityId: Int) = readInteractionSubmission(activityId, get)

    override val submitNumberRollcall = if (putAnswer != null) ::answerNumberRollcall else null

    suspend fun answerNumberRollcall(target: LmsNumberRollcall, code: String): LmsRollcallResult {
        val send = checkNotNull(putAnswer)
        require(code.length == 4 && code.all { it in '0'..'9' })
        require(target.courseId > 0 && target.id > 0 && target.studentId == student())
        val detail = get(LmsPath.ROLLCALL_DETAIL.path(target.id))
        checkRollcall(detail, target)?.let { return it }
        currentCoroutineContext().ensureActive()
        return sendRollcallAnswer(target.id, code, deviceId(), send)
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
    "present", "normal", "attended", "on_call", "on_call_fine" -> "已到"
    "absence", "absent" -> "缺勤"
    "late", "on_call_arrive_late" -> "迟到"
    "on_call_leave_early" -> "早退"
    "on_call_arrive_late_leave_early" -> "迟到、早退"
    "leave", "excused", "on_leave", "on_personal_leave", "on_sick_leave", "on_public_leave",
    "on_physiological_leave", "on_funeral_leave", "on_mental_health_leave" -> "请假"
    "none", "waiting" -> "未开始"
    "ongoing", "in_progress", "start" -> "进行中"
    "closed", "ended", "finished", "finish" -> "已结束"
    else -> raw?.takeIf { it.length <= 20 && it.any { char -> char in '一'..'龥' } }
}

/** 全站进行中接口必须逐条核对课程，不能把另一门课的互动挂在当前课下。 */
internal fun parseClassroomItems(
    value: JsonElement,
    courseId: Int,
    rollcalls: Boolean = false,
    global: Boolean = false,
    studentId: Int? = null,
): List<LmsClassroomItem> = buildList {
    for (element in classroomRows(value, if (rollcalls) "rollcalls" else "interactions")) {
        val row = element as? JsonObject ?: malformedClassroom()
        val items = row["items"] as? JsonArray
        if (global && items != null) {
            if (!matchesCourseOwner(row["course_id"], courseId)) continue
            for (item in items) {
                val notice = item as? JsonObject ?: malformedClassroom()
                parseClassroomRow(notice, courseId, rollcalls = false)?.let(::add)
            }
        } else {
            parseClassroomRow(row, courseId, rollcalls, global, studentId)?.let(::add)
        }
    }
}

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
    row: JsonObject,
    courseId: Int,
    rollcalls: Boolean,
    global: Boolean = false,
    studentId: Int? = null,
    classroomQuiz: Boolean = false,
): LmsClassroomItem? {
    if ((row["hidden"] as? JsonPrimitive)?.booleanOrNull == true) return null
    val detail = row[if (rollcalls) "rollcall" else "interaction"] as? JsonObject ?: row
    val payload = row["payload"] as? JsonObject
    val owners = listOfNotNull(row["course_id"], detail["course_id"], (row["course"] as? JsonObject)?.get("id"), payload?.get("course_id"))
    if (global && owners.isEmpty()) malformedClassroom()
    if (studentId != null && row["student_id"] != null && (row["student_id"] as? JsonPrimitive)?.intOrNull != studentId) return null
    if (owners.any { !matchesCourseOwner(it, courseId) }) return null

    val type = when {
        classroomQuiz -> "classroom"
        rollcalls -> detail.text("source", "type")
        else -> detail.text("type")
    }
    val title = payload?.text("name", "title") ?: detail.text("title", "name")
        ?: (detail["data"] as? JsonObject)?.text("topic") ?: interactionLabel(type)
    val time = payload?.text("start_time") ?: detail.text("rollcall_time", "start_time", "start_at", "started_at", "created_at", "created_time")
    val rawStatus = row.text("status", "student_status", "attendance_status", "state") ?: detail.text("status")
    val active = row.text("rollcall_status") == "in_progress" && (row["is_expired"] as? JsonPrimitive)?.booleanOrNull != true
    val pending = rollcalls && active && rawStatus == "absent"
    val status = if (pending) "待签到" else classroomStatus(rawStatus)
    if (title == null && time == null && status == null) malformedClassroom()
    val id = (row["rollcall_id"] as? JsonPrimitive)?.intOrNull
    val target = if (studentId != null && pending && row.isNumberRollcall() && id != null && id > 0) {
        LmsNumberRollcall(courseId, id, studentId)
    } else null
    val actionId = ((payload ?: detail)["id"] as? JsonPrimitive)?.intOrNull
    // 签到作答只使用进行中通知携带的点名编号，历史列表的行号不能用来作答。
    val actionable = type != "number_rollcall" || payload != null && rawStatus !in setOf("finished", "finish", "closed", "ended")
    val action = if (!rollcalls && actionable && type != null && actionId != null && actionId > 0) {
        LmsClassroomAction(type, actionId)
    } else null
    return LmsClassroomItem(title ?: if (rollcalls) "签到" else "课堂互动", time, status, target, action)
}

private fun interactionLabel(type: String?): String? = when (type) {
    "number", "number_rollcall" -> "数字签到"
    "qr", "qrcode_rollcall" -> "二维码签到"
    "radar", "radar_rollcall" -> "雷达签到"
    "group_rollcall" -> "分组点名"
    "race_answer" -> "抢答"
    "select_student" -> "随机选人"
    "select_group" -> "随机选组"
    "classroom", "classroom_exam" -> "随堂测试"
    "vote" -> "投票"
    "danmu" -> "弹幕"
    "feedback" -> "教学反馈"
    else -> null
}

private fun matchesCourseOwner(owner: JsonElement?, courseId: Int): Boolean {
    val id = (owner as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 } ?: malformedClassroom()
    return id == courseId
}
