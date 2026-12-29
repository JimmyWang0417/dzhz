package com.xjtu.toolbox.server

import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.attendance.TermInfo
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.server.l10n.ServerStrings
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route
import kotlinx.serialization.Serializable

/** `/api/attendance*`。 */
internal fun Route.attendanceRoutes(session: ServeSession) {
    route(ATTENDANCE_SEGMENT) {

        // ── 学期列表（屏上的学期选择器）──────────────────────────────
        get(ATTENDANCE_TERMS) {
            if (!session.authenticated) return@get call.respondLoginRequired()
            try {
                val terms = AppAttendanceSource(session.attendanceSite()).getTermList()
                call.respond(ApiEnvelope.ok(AttendanceTermsData(terms.map { it.toDto() })))
            } catch (e: Exception) {
                call.respondUpstreamFailure(e, ServerStrings.current.actionLoadAttendanceTerms)
            }
        }

        // ── 某学期的考勤流水 ─────────────────────────────────────────
        get(ATTENDANCE_RECORDS) {
            if (!session.authenticated) return@get call.respondLoginRequired()
            val params = call.request.queryParameters
            val requestedTerm = params[ATTENDANCE_PARAM_TERM]?.trim()?.takeIf { it.isNotEmpty() }
            if (requestedTerm != null && !requestedTerm.all { it.isDigit() }) {
                return@get call.respondBadRequestMessage(ATTENDANCE_TERM_SHAPE_MESSAGE)
            }
            val from = params[ATTENDANCE_PARAM_FROM]?.trim().orEmpty()
            val to = params[ATTENDANCE_PARAM_TO]?.trim().orEmpty()
            for ((name, value) in listOf(ATTENDANCE_PARAM_FROM to from, ATTENDANCE_PARAM_TO to to)) {
                if (value.isNotEmpty() && !isIsoDate(value)) {
                    return@get call.respondBadRequestMessage(ServerStrings.current.paramDateFormat20260914(name))
                }
            }
            try {
                val source = AppAttendanceSource(session.attendanceSite())
                // 与 `:app`/桌面的取法逐条相同：没指定学期就用 `getTermBh()`（:data 那边按学期
                // 列表 + 今天算），并把定下来的那个学期原样回给客户端。
                val term = requestedTerm ?: source.getTermBh()
                val records = source.getWaterRecords(termBh = term, startDate = from, endDate = to)
                call.respond(
                    ApiEnvelope.ok(
                        AttendanceRecordsData(term = term, count = records.size, records = records.map { it.toDto() }),
                    ),
                )
            } catch (e: Exception) {
                call.respondUpstreamFailure(e, ServerStrings.current.actionLoadAttendanceRecords)
            }
        }

        // ── 按课程的考勤统计（整学期；与 `:feature:attendance` 的 AttendanceViewModel 同一条算路）────
        //
        // 不端 `getKqtjCurrentWeek`：那个接口只有**本周**，APP 端 #134 就是因为它漏掉前几周的缺勤才改成
        // 「拉整学期流水 + `computeCourseStatsFromRecords`」。这里照同一口径，不另算一份。
        get(ATTENDANCE_STATS) {
            if (!session.authenticated) return@get call.respondLoginRequired()
            val params = call.request.queryParameters
            val requestedTerm = params[ATTENDANCE_PARAM_TERM]?.trim()?.takeIf { it.isNotEmpty() }
            if (requestedTerm != null && !requestedTerm.all { it.isDigit() }) {
                return@get call.respondBadRequestMessage(ATTENDANCE_TERM_SHAPE_MESSAGE)
            }
            try {
                val source = AppAttendanceSource(session.attendanceSite())
                val term = requestedTerm ?: source.getTermBh()
                val window = source.termWindow(term)
                val records = source.getWaterRecords(
                    termBh = term,
                    startDate = window?.startDate.orEmpty(),
                    endDate = window?.endDate.orEmpty(),
                )
                val stats = source.computeCourseStatsFromRecords(records)
                call.respond(
                    ApiEnvelope.ok(
                        AttendanceStatsData(term = term, count = stats.size, stats = stats.map { it.toDto() }),
                    ),
                )
            } catch (e: Exception) {
                call.respondUpstreamFailure(e, ServerStrings.current.actionComputeAttendanceStats)
            }
        }

        // ── 打卡原始流水（原始刷卡数据，与上面那张流水表**不是**一回事）──────────
        //
        // `getStreams` 要一对日期，而 `:data` 那个取数口没有兜底（流水表那一条有）：日期由服务端按
        // 该学期的 `startDate` / `endDate` 填，与 AttendanceViewModel 的做法逐条相同。
        get(ATTENDANCE_STREAMS) {
            if (!session.authenticated) return@get call.respondLoginRequired()
            val params = call.request.queryParameters
            val requestedTerm = params[ATTENDANCE_PARAM_TERM]?.trim()?.takeIf { it.isNotEmpty() }
            if (requestedTerm != null && !requestedTerm.all { it.isDigit() }) {
                return@get call.respondBadRequestMessage(ATTENDANCE_TERM_SHAPE_MESSAGE)
            }
            try {
                val source = AppAttendanceSource(session.attendanceSite())
                val term = requestedTerm ?: source.getTermBh()
                val window = source.termWindow(term)
                    ?: return@get call.respondBadRequestMessage(ATTENDANCE_STREAM_TERM_MESSAGE)
                val streams = source.getStreams(window.startDate, window.endDate)
                call.respond(
                    ApiEnvelope.ok(
                        AttendanceStreamsData(term = term, count = streams.size, streams = streams.map { it.toDto() }),
                    ),
                )
            } catch (e: Exception) {
                call.respondUpstreamFailure(e, ServerStrings.current.actionLoadAttendanceStreams)
            }
        }
    }
}

// ── 数据模型（客户端形状）──────────────────────────────────────────

/** `GET /api/attendance/terms` 的 `data`。 */
@Serializable
internal data class AttendanceTermsData(val terms: List<AttendanceTermDto>)

/** [TermInfo] 的线上形状（`:core` 的五个字段，一个不多）。 */
@Serializable
internal data class AttendanceTermDto(
    val bh: String,
    val name: String,
    /** 教务风格学期码（`2026-2027-1`）；取不到是空串（`:data` 不编）。 */
    val code: String,
    val startDate: String,
    val endDate: String,
)

/** `GET /api/attendance/records` 的 `data`。 */
@Serializable
internal data class AttendanceRecordsData(
    /** 本次查询用的学期号（请求没给就是当前学期）。 */
    val term: String,
    val count: Int,
    val records: List<AttendanceRecordDto>,
)

/** 一条考勤流水的线上形状。 */
@Serializable
internal data class AttendanceRecordDto(
    val id: String,
    val courseName: String,
    val courseCode: String,
    /** 学期码（`:data` 取不到码时兜底成学期名）。 */
    val term: String,
    /** 上课日期，`YYYY-MM-DD`。 */
    val date: String,
    /** 第几周（0 = 算不出来，`:data` 不编）。 */
    val week: Int,
    /** 起始节次（`:core` 的 `startTime`：是节次不是时刻）。 */
    val startSection: Int,
    /** 结束节次（`:core` 的 `endTime`）。 */
    val endSection: Int,
    val location: String,
    /** 当堂上课的教师名（隐私红线的例外：我自己那条记录上的人名）。 */
    val teacher: String,
    /** `WaterType.value`：1 正常 / 2 迟到 / 3 缺勤 / 5 请假 / **-1 未识别**。 */
    val status: Int,
    /** 配套中文：正常 / 迟到 / 缺勤 / 请假 / **未知**（`-1` 必须按这一格显示）。 */
    val statusText: String,
)

/** `GET /api/attendance/stats` 的 `data`：整学期按课程的统计。 */
@Serializable
internal data class AttendanceStatsData(
    /** 本次统计的学期号（请求没给就是当前学期）。 */
    val term: String,
    val count: Int,
    val stats: List<AttendanceCourseStatDto>,
)

/** [CourseAttendanceStat] 的线上形状（八格）。`actualCount` / `abnormalCount` 是换算属性，不进线上形状。 */
@Serializable
internal data class AttendanceCourseStatDto(
    /** ← `:core` 的 `subjectName`（与 `/records` 用同一个名字，免得消费方两套叫法）。 */
    val courseName: String,
    /** ← `:core` 的 `subjectCode`。 */
    val courseCode: String,
    val normalCount: Int,
    val lateCount: Int,
    val absenceCount: Int,
    /** 早退（上游有这一栏，`WaterType` 里没有对应状态）。 */
    val leaveEarlyCount: Int,
    val leaveCount: Int,
    val total: Int,
)

/** `GET /api/attendance/streams` 的 `data`。 */
@Serializable
internal data class AttendanceStreamsData(
    val term: String,
    val count: Int,
    val streams: List<AttendanceStreamDto>,
)

/** 一条打卡流水（[AttendanceStream] 的四格原样投影）。 */
@Serializable
internal data class AttendanceStreamDto(
    val id: String,
    val location: String,
    /** 刷卡时刻：上游给的 `2026-09-16 08:05:00` 原样投影（`:data` 不转，本层也不编一个时区）。 */
    val collectTime: String,
    /** 这次刷卡算不算有效（上游 `effective`）。 */
    val effective: Boolean,
)

// ── 投影 helpers ─────────────────────────────────────────────────────

private fun TermInfo.toDto() = AttendanceTermDto(bh = bh, name = name, code = code, startDate = startDate, endDate = endDate)

private fun AttendanceWaterRecord.toDto() = AttendanceRecordDto(
    id = sbh,
    courseName = courseName,
    courseCode = courseCode,
    term = termString,
    date = date,
    week = week,
    startSection = startTime,
    endSection = endTime,
    location = location,
    teacher = teacher,
    status = status.value,
    statusText = status.displayName,
)

private fun CourseAttendanceStat.toDto() = AttendanceCourseStatDto(
    courseName = subjectName,
    courseCode = subjectCode,
    normalCount = normalCount,
    lateCount = lateCount,
    absenceCount = absenceCount,
    leaveEarlyCount = leaveEarlyCount,
    leaveCount = leaveCount,
    total = total,
)

private fun AttendanceStream.toDto() = AttendanceStreamDto(
    id = id,
    location = location,
    collectTime = collectTime,
    effective = effective,
)

/** `YYYY-MM-DD` 的形状判据（与 `/api/card/transactions` 的 `from`/`to` 同一条）。 */
private fun isIsoDate(value: String): Boolean =
    value.length == 10 && runCatching { kotlinx.datetime.LocalDate.parse(value) }.isSuccess

/** 学期号定下来之后那一对起止日期（`:data` 的 `TermInfo`）；学期列表里没有就是 null。 */
private suspend fun AppAttendanceSource.termWindow(term: String): TermInfo? =
    getTermList().firstOrNull { it.bh == term }

// ── 常量 ─────────────────────────────────────────────────────────────

/** 考勤站点会话（key = `new_attendance`，`:data` 的 `AttendanceSession`）。 */
internal fun ServeSession.attendanceSite(): SiteSession = sessionManager.getSite(ServeSession.ATTENDANCE_SITE_KEY)

internal const val ATTENDANCE_SEGMENT = "attendance"
internal const val ATTENDANCE_TERMS = "terms"
internal const val ATTENDANCE_RECORDS = "records"
internal const val ATTENDANCE_STATS = "stats"
internal const val ATTENDANCE_STREAMS = "streams"
internal const val ATTENDANCE_PARAM_TERM = "term"
internal const val ATTENDANCE_PARAM_FROM = "from"
internal const val ATTENDANCE_PARAM_TO = "to"

/** `?term=` 的形状（学期号 = `bh`，形如 `646`；不是就 400）。 */
private val ATTENDANCE_TERM_SHAPE_MESSAGE: String get() = ServerStrings.current.attendanceTermShape

/** `streams` 那一格要一对日期，而学期列表里查不到这个学期 ⇒ 400（不是默默用空日期）。 */
private val ATTENDANCE_STREAM_TERM_MESSAGE: String get() = ServerStrings.current.attendanceStreamTerm
