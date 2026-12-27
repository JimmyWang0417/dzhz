package com.xjtu.toolbox.core.net

import com.xjtu.toolbox.network.l10n.NetworkStrings
import com.xjtu.toolbox.attendance.AttendanceCapabilities
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceStream
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.CourseAttendanceStat
import com.xjtu.toolbox.attendance.TermInfo
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.safeBoolean
import com.xjtu.toolbox.util.safeInt
import com.xjtu.toolbox.util.safeString
import io.ktor.client.HttpClient
import kotlinx.serialization.json.JsonObject

/** 考勤（`kq.xjtu.edu.cn`）的 serve 版取数：给 `:web` 用，实现 [AttendanceSource]。 */
class CampusAttendanceApi(
    private val client: HttpClient,
    private val baseUrl: String = "",
    /** 见 [ApiMode]：这一份取数只认 serve 契约。 */
    private val mode: ApiMode = ApiMode.CAMPUS_API,
) : AttendanceSource {

    /** 两栏都在：统计与打卡流水。 */
    override val capabilities: AttendanceCapabilities = AttendanceCapabilities(stats = true, streams = true)

    /** 服务端定下来的当前学期号（`/records` 响应里的 `term`），问到过才记。 */
    private var currentTermBh: String? = null

    /**
     * 最近一次拉流水用的学期号：统计、打卡跟着它走。用户切到别的学期后要跟着换，
     * 不能一直用第一次记下的那个（#1013）。
     */
    private var selectedTermBh: String? = null

    private val viewedTermBh: String? get() = selectedTermBh ?: currentTermBh

    override suspend fun getStudentInfo(): Map<String, Any> {
        requireServe()
        return emptyMap()
    }

    override suspend fun getTermList(): List<TermInfo> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.attendanceLoadTerms, baseUrl, TERMS_PATH)
        return data.arr("terms").orEmpty().mapNotNull { element ->
            val term = element as? JsonObject ?: return@mapNotNull null
            val bh = term["bh"].safeString().trim()
            if (bh.isEmpty()) return@mapNotNull null
            // name / code 都是 `:data` 拼好的（本层不再拼第二份），缺就是空串
            TermInfo(
                bh = bh,
                name = term["name"].safeString(),
                startDate = term["startDate"].safeString(),
                endDate = term["endDate"].safeString(),
                code = term["code"].safeString(),
            )
        }
    }

    override suspend fun getTermBh(): String {
        requireServe()
        currentTermBh?.let { return it }
        val term = client.serveData(NetworkStrings.current.attendanceLoadCurrentTerm, baseUrl, RECORDS_PATH)["term"].safeString().trim()
        if (term.isEmpty()) error(NetworkStrings.current.attendanceMissingTerm)
        currentTermBh = term
        return term
    }

    override suspend fun getWaterRecords(
        termBh: String?,
        startDate: String,
        endDate: String,
    ): List<AttendanceWaterRecord> {
        requireServe()
        val data = client.serveData(
            NetworkStrings.current.attendanceLoadRecords,
            baseUrl,
            RECORDS_PATH,
            // 空值参数不发：省略 `?term=` 由服务端算当前学期。
            listOf(
                "term" to termBh.orEmpty(),
                "from" to startDate,
                "to" to endDate,
            ),
        )
        val usedTerm = data["term"].safeString().trim().ifEmpty { termBh?.trim().orEmpty() }.takeIf { it.isNotEmpty() }
        if (usedTerm != null) {
            selectedTermBh = usedTerm
            // 没指定学期时服务端回的就是当前学期
            if (termBh.isNullOrBlank() && currentTermBh == null) currentTermBh = usedTerm
        }
        return data.arr("records").orEmpty().mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val id = row["id"].safeString().trim()
            val courseName = row["courseName"].safeString().trim()
            if (id.isEmpty() || courseName.isEmpty()) return@mapNotNull null
            AttendanceWaterRecord(
                sbh = id,
                termString = row["term"].safeString(),
                // 契约把 `:core` 那两个 `Time` 字段名改成了 `startSection` / `endSection`
                // （它们其实是节次，1..11），这里改回来就是原字段
                startTime = row["startSection"].safeInt(),
                endTime = row["endSection"].safeInt(),
                week = row["week"].safeInt(),
                location = row["location"].safeString(),
                courseName = courseName,
                courseCode = row["courseCode"].safeString(),
                teacher = "",
                status = WaterType.fromValue(row["status"].safeInt(WaterType.UNKNOWN.value)),
                date = row["date"].safeString(),
            )
        }
    }

    // ── 统计 / 打卡流水（两条端点都只认学期号）────────────────

    override suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat> = statsOf(viewedTermBh)

    /**
     * 端点只认学期号（不认一对日期）—— 这两个参数是屏上用来算学期窗口的，同一个学期算出来的是同一份统计。
     */
    override suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat> =
        statsOf(viewedTermBh)

    /**
     * 按课程统计那一栏。
     *
     * [records] **不参与**：算路在 `:data`（只有 JVM/Android 变体，浏览器里没有它），所以 serve 这一份
     * 让服务端按**同一个学期**跑同一条算路（`/api/attendance/stats` 与 `/records` 同一口径
     * 那句「缺勤按学期全量算」）。调用方总是刚拿完这个学期的流水（`currentTermBh` 于是已知），
     * 所以这里不会再发一次学期发现请求。
     */
    override suspend fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> =
        statsOf(viewedTermBh)

    override suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> {
        requireServe()
        // 同样只认学期号：日期窗由服务端按该学期的起止推。
        val term = viewedTermBh ?: getTermBh()
        val data = client.serveData(NetworkStrings.current.attendanceLoadStreams, baseUrl, STREAMS_PATH, listOf("term" to term))
        return data.arr("streams").orEmpty().mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            AttendanceStream(
                id = row["id"].safeString(),
                location = row["location"].safeString(),
                // 上游给的 `2026-09-16 08:05:00` 原样投影：本层不编一个时区
                collectTime = row["collectTime"].safeString(),
                effective = row["effective"].safeBoolean(),
            )
        }
    }

    /** `GET /api/attendance/stats`（`?term=` 省略 = 服务端算当前学期）。 */
    private suspend fun statsOf(term: String?): List<CourseAttendanceStat> {
        requireServe()
        val data = client.serveData(NetworkStrings.current.attendanceLoadStats, baseUrl, STATS_PATH, listOf("term" to term.orEmpty()))
        return data.arr("stats").orEmpty().mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            val name = row["courseName"].safeString().trim()
            if (name.isEmpty()) return@mapNotNull null
            CourseAttendanceStat(
                subjectName = name,
                subjectCode = row["courseCode"].safeString(),
                normalCount = row["normalCount"].safeInt(),
                lateCount = row["lateCount"].safeInt(),
                absenceCount = row["absenceCount"].safeInt(),
                leaveEarlyCount = row["leaveEarlyCount"].safeInt(),
                leaveCount = row["leaveCount"].safeInt(),
                total = row["total"].safeInt(),
            )
        }
    }

    private fun requireServe() {
        if (mode != ApiMode.SERVE) {
            serveOnly(
                "attendance",
                "$TERMS_PATH + $RECORDS_PATH",
            )
        }
    }
}

/** 按课程的考勤统计（`?term=`）。 */
private const val STATS_PATH = "/api/attendance/stats"

/** 打卡原始流水（`?term=`）。 */
private const val STREAMS_PATH = "/api/attendance/streams"

/** 学期列表。 */
private const val TERMS_PATH = "/api/attendance/terms"
/** 某学期的考勤流水（`?term=` 学期号 / `?from=&to=` 日期，都可省略）。 */
private const val RECORDS_PATH = "/api/attendance/records"
