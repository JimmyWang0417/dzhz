package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.SiteChannel
import kotlinx.coroutines.IO
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `:shared:model` 的 [AttendanceSource] 在 `:data` 里的实现（Android 与桌面侧共用） */
class AppAttendanceSource(private val site: SiteChannel) : AttendanceSource {

    private val api = AttendanceApi(site)

    // ── 考勤流水（AttendanceApi 那半）────────────────────────────────

    override suspend fun getStudentInfo(): Map<String, Any> = withContext(Dispatchers.IO) { api.getStudentInfo() }

    override suspend fun getTermList(): List<TermInfo> = withContext(Dispatchers.IO) { api.getTermList() }

    override suspend fun getTermBh(): String = withContext(Dispatchers.IO) { api.getTermBh() }

    override suspend fun getWaterRecords(
        termBh: String?,
        startDate: String,
        endDate: String,
    ): List<AttendanceWaterRecord> = withContext(Dispatchers.IO) { api.getWaterRecords(termBh, startDate, endDate) }

    override suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat> =
        withContext(Dispatchers.IO) { api.getKqtjCurrentWeek() }

    override suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat> =
        withContext(Dispatchers.IO) { api.getKqtjByTime(startDate, endDate) }

    override suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> =
        withContext(Dispatchers.IO) { api.getStreams(startDate, endDate) }

    override suspend fun getFaceCheckIn(): FaceCheckInInfo = withContext(Dispatchers.IO) {
        readFaceCheckIn { endpoint -> KqHttp.execute(site, endpoint) }
    }

    override suspend fun getFaceCheckInLocation(courseId: String?): FaceCheckInLocation? = withContext(Dispatchers.IO) {
        readFaceCheckInLocation(courseId) { endpoint -> KqHttp.execute(site, endpoint) }
    }

    /** 端口改 suspend 只是为了让 serve 那一份能打端点；本机这一份仍是同一个纯函数（语义一字未改）。 */
    override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> =
        api.computeCourseStatsFromRecords(records)
}
