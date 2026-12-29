package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.util.safeString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/** 学校可能返回数字或字符串。保留长整型的原文，不接受小数、路径分隔符或占位值。 */
private val faceId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")
internal fun validFaceCourseId(value: String): Boolean {
    if (value.length !in 1..64 || !faceId.matches(value)) return false
    if (value.all { it == '0' }) return false
    return when (value.lowercase()) {
        "null", "undefined", "true", "false" -> false
        else -> true
    }
}

private fun JsonObject.faceCourseId(): String? {
    val id = this["courseId"] as? JsonPrimitive ?: return null
    if (!id.isString && !id.content.all { it in '0'..'9' }) return null
    return id.content.takeIf(::validFaceCourseId)
}

private suspend fun readOptional(endpoint: AttendanceRead, get: suspend (AttendanceRead) -> JsonObject): JsonObject? =
    try {
        KqHttp.dataObject(get(endpoint))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        if (e is AccountSwitchedFailure) throw e
        null
    }

/** 课程、通用能力互不依赖。只有存在可选课程时再查课程人脸服务。 */
internal suspend fun readFaceCheckIn(
    get: suspend (AttendanceRead) -> JsonObject,
): FaceCheckInInfo = coroutineScope {
    val service = async { readOptional(AttendanceRead.FACE_CAPABILITY, get)?.faceAvailable() }
    val rows = readOptional(AttendanceRead.HOME, get)?.arr("todayCourses")
    val courses = rows?.mapNotNull { (it as? JsonObject)?.course() }?.takeIf { it.size == rows.size }
    val today = courses.orEmpty()
    val canSelect = today.any { course ->
        val id = course.courseId
        course.status == FaceCheckInStatus.ENABLED && id != null && today.count { it.courseId == id } == 1
    }
    FaceCheckInInfo(
        courses = courses,
        serviceAvailable = service.await(),
        courseServiceAvailable = if (canSelect) readOptional(AttendanceRead.COURSE_FACE_CAPABILITY, get)?.faceAvailable() else null,
    )
}

private fun JsonObject.faceAvailable(): Boolean? = when (this["faceCompareAvailable"]) {
    null, JsonNull -> flag("available")
    else -> flag("faceCompareAvailable")
}

/** 只在用户选择签到方式后查询教室，最终核验仍由学校执行。无效课程号不能退回通用签到。 */
internal suspend fun readFaceCheckInLocation(
    courseId: String?,
    get: suspend (AttendanceRead) -> JsonObject,
): FaceCheckInLocation? {
    val endpoint = if (courseId == null) AttendanceRead.FACE_LOCATION else AttendanceRead.courseLocation(courseId) ?: return null
    val data = readOptional(endpoint, get) ?: return null
    val classroom = data["classroomName"].safeString().trim()
    val message = data["message"].safeString().trim()
    val located = data.flag("located")
    val required = data.flag("checkRequired")
    val matched = data.flag("matched")
    val allowed = data.flag("allowed")
    if (classroom.isEmpty() && message.isEmpty() && located == null && required == null && matched == null && allowed == null) return null
    return FaceCheckInLocation(
        classroom = classroom,
        message = message,
        blocked = courseId != null && required == true && (located != true || matched != true || allowed == false),
    )
}

private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private fun JsonObject.course(): FaceCheckInCourse? {
    val name = this["courseName"].safeString().trim().ifEmpty { this["courseCode"].safeString().trim() }
    if (name.isEmpty()) return null
    fun window(start: String, end: String): String {
        val from = this[start].safeString().trim()
        val to = this[end].safeString().trim()
        return if (from.isEmpty() || to.isEmpty()) "" else "$from–$to"
    }
    // 对齐学生移动页的课程按钮条件。开放时段和 Wi-Fi 是否匹配仍以学校实时判定为准。
    val attendance = this["attendanceStatus"].safeString()
    val status = when {
        attendance == "NORMAL" -> FaceCheckInStatus.RECORDED
        attendance == "NOT_REQUIRED" -> FaceCheckInStatus.NOT_REQUIRED
        this["teachingState"].safeString() == "ENDED" -> FaceCheckInStatus.ENDED
        else -> when (flag("faceCheckInEnabled")) {
            true -> FaceCheckInStatus.ENABLED
            false -> FaceCheckInStatus.DISABLED
            null -> FaceCheckInStatus.UNKNOWN
        }
    }
    return FaceCheckInCourse(
        name = name,
        classroom = this["classroomName"].safeString(),
        hours = window("startTime", "endTime"),
        normalWindow = window("normalAttendanceStart", "normalAttendanceEnd")
            .ifBlank { window("attendanceStart", "attendanceEnd") },
        lateWindow = window("lateAttendanceStart", "lateAttendanceEnd"),
        status = status,
        courseId = faceCourseId(),
        teacher = this["teacherName"].safeString().trim(),
        courseCode = this["courseCode"].safeString().trim(),
    )
}
