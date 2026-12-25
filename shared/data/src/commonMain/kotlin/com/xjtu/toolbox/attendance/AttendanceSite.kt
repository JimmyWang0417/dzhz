package com.xjtu.toolbox.attendance

/** 考勤站点会话抽象（JVM/Android 为 SiteSession，Ktor/iOS 为独立封装）。 */
expect abstract class AttendanceSite {
    val siteName: String
}

/** 在考勤会话内执行一次只读或分页查询，返回状态码与响应文本。 */
internal expect suspend fun AttendanceSite.readAttendance(
    endpoint: AttendanceRead,
    jsonBody: String?,
): Pair<Int, String>
