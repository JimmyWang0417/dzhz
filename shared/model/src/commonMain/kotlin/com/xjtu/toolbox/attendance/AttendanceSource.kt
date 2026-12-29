package com.xjtu.toolbox.attendance

/** 考勤的取数端口：屏与 ViewModel 都在 `:core`，两端各自填同一批字段。 */
/** 本端这一份取数真拿得到哪几栏：屏按它决定那一栏画什么。 */
data class AttendanceCapabilities(
    /** 按课程的统计那一栏（`getKqtjCurrentWeek` / `getKqtjByTime` / `computeCourseStatsFromRecords`）。 */
    val stats: Boolean = true,
    /** 打卡原始流水那一栏（`getStreams`）。 */
    val streams: Boolean = true,
)

interface AttendanceSource {

    /** 见 [AttendanceCapabilities]：本端这一份取数真拿得到哪几栏（默认两栏都在）。 */
    val capabilities: AttendanceCapabilities get() = AttendanceCapabilities()

    // ── 考勤流水（AttendanceApi 那半）────────────────────────────────

    /** 学生信息（VM 只用 `name`）。 */
    suspend fun getStudentInfo(): Map<String, Any>

    suspend fun getTermList(): List<TermInfo>

    suspend fun getTermBh(): String

    suspend fun getWaterRecords(termBh: String? = null, startDate: String = "", endDate: String = ""): List<AttendanceWaterRecord>

    suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat>

    suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat>

    suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream>

    /** 按需读取学校今天开放的签到入口。取不到时仍可在学校页面查看。 */
    suspend fun getFaceCheckIn(): FaceCheckInInfo = FaceCheckInInfo()

    /** 按当前教室网络查询学校的定位结果。null 课程号表示通用签到。 */
    suspend fun getFaceCheckInLocation(courseId: String?): FaceCheckInLocation? = null

    /**
     * 按课程统计那一栏。
     *
     * ⚠️ **是 `suspend`**（2026-10-22 批5 改）：serve 那一份的统计要打一发 `/api/attendance/stats`
     *（算路在 `:data`，只有 JVM/Android 变体，浏览器里没有它），而本机那两份只是把纯函数包一层
     * —— 语义一字未改，调用方（`AttendanceViewModel`）本来就在协程里。
     *
     * [records] 是调用方刚拉到的那一份学期流水：本机那一份就是拿它算的；serve 那一份忽略它
     *（服务端按**同一个学期**跑同一条算路，数字与拿这份流水算出来的逐格相同）。
     */
    suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat>
}

/** 课程和通用人脸服务独立开放，null 表示学校没有给出可用结果。 */
data class FaceCheckInInfo(
    val courses: List<FaceCheckInCourse>? = null,
    val serviceAvailable: Boolean? = null,
    val courseServiceAvailable: Boolean? = null,
)

data class FaceCheckInLocation(
    val classroom: String,
    val message: String,
    val blocked: Boolean,
)

data class FaceCheckInCourse(
    val name: String,
    val classroom: String,
    val hours: String,
    val normalWindow: String,
    val lateWindow: String,
    val status: FaceCheckInStatus,
    val courseId: String? = null,
    val teacher: String = "",
    val courseCode: String = "",
)

enum class FaceCheckInStatus { ENABLED, DISABLED, RECORDED, NOT_REQUIRED, ENDED, UNKNOWN }
