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

/** 两个只读入口互不依赖。Wi-Fi 教室校验、相机和签到都留在学校手机页。 */
internal suspend fun readFaceCheckIn(
    get: suspend (AttendanceRead) -> JsonObject,
): FaceCheckInInfo = coroutineScope {
    suspend fun optional(endpoint: AttendanceRead): JsonObject? = try {
        KqHttp.dataObject(get(endpoint))
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (e: Exception) {
        if (e is AccountSwitchedFailure) throw e
        null
    }

    val home = async { optional(AttendanceRead.HOME) }
    val capability = optional(AttendanceRead.FACE_CAPABILITY)
    val rows = home.await()?.arr("todayCourses")
    val courses = rows?.mapNotNull { (it as? JsonObject)?.course() }
    FaceCheckInInfo(
        courses = courses?.takeIf { it.size == rows.size },
        serviceAvailable = capability?.let {
            when (it["faceCompareAvailable"]) {
                null, JsonNull -> it.flag("available")
                else -> it.flag("faceCompareAvailable")
            }
        },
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
    )
}
