package com.xjtu.toolbox.attendance

expect abstract class AttendanceSite {
    open val siteName: String
}

internal expect suspend fun AttendanceSite.readAttendance(
    endpoint: AttendanceRead,
    jsonBody: String?,
): Pair<Int, String>
