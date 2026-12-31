package com.xjtu.toolbox.attendance

import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.obj
import kotlinx.serialization.json.JsonObject
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.schedule.XjtuTime
import kotlinx.datetime.*
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException

/** 只提供固定业务路径和单个已核验的课程路径段，客户端不能传入自定义网址。 */
internal class AttendanceRead private constructor(
    val path: String,
    val paged: Boolean = false,
    val logPath: String = path,
) {
    companion object {
        val PROFILE = AttendanceRead("/student/profile")
        val HOME = AttendanceRead("/student/home")
        val FACE_CAPABILITY = AttendanceRead("/student/face-check-in/capability")
        val FACE_LOCATION = AttendanceRead("/student/face-check-in/location")
        val COURSE_FACE_CAPABILITY = AttendanceRead("/student/home/face-check-in/capability")
        val TERMS = AttendanceRead("/student/service/timetable/semesters")
        val CURRENT_WEEK = AttendanceRead("/student/pc/home/attendance-statistics")
        val RECORDS = AttendanceRead("/student/pc/attendance-records/page", paged = true)
        val STREAMS = AttendanceRead("/student/pc/attendance-streams/page", paged = true)

        val fixed = listOf(PROFILE, HOME, FACE_CAPABILITY, FACE_LOCATION, COURSE_FACE_CAPABILITY, TERMS, CURRENT_WEEK, RECORDS, STREAMS)

        private const val COURSE_PREFIX = "/student/home/courses/"
        private const val LOCATION_SUFFIX = "/ap-location"

        fun courseLocation(courseId: String): AttendanceRead? =
            if (validFaceCourseId(courseId)) AttendanceRead(COURSE_PREFIX + courseId + LOCATION_SUFFIX, logPath = "course-location") else null

        /** Ktor 重定向校验直接检查编码路径，拒绝斜杠、转义字符和额外路径段。 */
        fun isCourseLocation(path: String): Boolean =
            path.startsWith(COURSE_PREFIX) && path.endsWith(LOCATION_SUFFIX) &&
                validFaceCourseId(path.removePrefix(COURSE_PREFIX).removeSuffix(LOCATION_SUFFIX))
    }
}

private fun LocalDate.monday() = minus(dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY)

/**
 * 考勤（kq.xjtu.edu.cn）接口。site 应当是 `ensureSite(LoginType.ATTENDANCE)` 拿到的会话。
 */
class AttendanceApi(private val site: SiteChannel) {

    @Volatile private var cachedTerms: List<TermInfo> = emptyList()

    private suspend fun getJson(endpoint: AttendanceRead): JsonObject {
        return KqHttp.execute(site, endpoint)
    }

    suspend fun getStudentInfo(): Map<String, Any> {
        val root = getJson(AttendanceRead.PROFILE)
        var obj = KqHttp.dataObject(root)
        obj = KqHttp.obj(obj.get("user")) ?: KqHttp.obj(obj.get("student")) ?: obj
        return mapOf(
            "name" to KqHttp.str(obj, "name", "studentName", "userName", "realName"),
            "sno" to KqHttp.str(obj, "studentNo", "personNo", "sno", "studentNumber"),
            "identity" to "",
            "campusName" to "",
            "departmentName" to KqHttp.str(obj, "collegeName", "college", "facultyName", "departmentName"),
        )
    }

    suspend fun getTermList(): List<TermInfo> {
        val root = getJson(AttendanceRead.TERMS)
        val rows = KqHttp.rows(root.get("data")).ifEmpty { KqHttp.rows(root) }
        val terms = rows.mapNotNull { row ->
            val bh = KqHttp.str(row, "semesterId", "termId", "id", "semesterCode", "termNo")
            if (bh.isBlank()) return@mapNotNull null
            val year = KqHttp.str(row, "academicYear", "schoolYear", "year")
            val semesterName = KqHttp.str(row, "semesterName", "termName", "name")
            val name = when {
                year.isNotBlank() && semesterName.isNotBlank() -> "$year $semesterName"
                KqHttp.str(row, "name", "displayName").isNotBlank() -> KqHttp.str(row, "name", "displayName")
                semesterName.isNotBlank() -> semesterName
                else -> bh
            }
            TermInfo(
                bh = bh,
                name = name,
                startDate = KqDates.normalizeDate(KqHttp.str(row, "startDate", "beginDate", "startTime")),
                endDate = KqDates.normalizeDate(KqHttp.str(row, "endDate", "finishDate", "endTime")),
                code = termCodeOf(year, semesterName),
            )
        }.distinctBy { it.bh }.sortedByDescending { it.startDate }
        cachedTerms = terms
        return terms
    }

    private fun termCodeOf(year: String, semesterName: String): String = TermCodeMapper.termCodeOf(year, semesterName)

    /**
     * 当前学期直接取列表第 0 个——接口按当前学期在前排序，不用再猜 current/isCurrent
     * 标志位，也不用为此多打一次请求。日期兜底只在列表异常（比如年初还没排出新学期）
     * 时才用得上。
     */
    suspend fun getTermBh(): String {
        val terms = cachedTerms.ifEmpty { getTermList() }
        if (terms.isEmpty()) return ""
        val first = terms.first()
        val today = nowOnCampus().date.toString()
        if (first.startDate.isBlank() || first.endDate.isBlank() ||
            (first.startDate <= today && today <= first.endDate)
        ) {
            return first.bh
        }
        return terms.firstOrNull { it.startDate.isNotBlank() && it.endDate.isNotBlank() && it.startDate <= today && today <= it.endDate }?.bh
            ?: first.bh
    }

    suspend fun getWaterRecords(termBh: String? = null, startDate: String = "", endDate: String = ""): List<AttendanceWaterRecord> =
        fetchWaterRecords(termBh, startDate, endDate).records

    /** 一次拉到的考勤流水：[records] 是出了结果的，[exempt] 是学校标了「不考勤」的那几节。 */
    class WaterRecords(val records: List<AttendanceWaterRecord>, val exempt: List<AttendanceWaterRecord>)

    suspend fun fetchWaterRecords(termBh: String? = null, startDate: String = "", endDate: String = ""): WaterRecords {
        val terms = cachedTerms.ifEmpty {
            try { getTermList() }
            catch (cancel: CancellationException) { throw cancel }
            catch (expired: AuthExpiredException) { throw expired }
            catch (_: Exception) { emptyList() }
        }
        val bh = termBh ?: getTermBh()
        val term = terms.firstOrNull { it.bh == bh }
        val start = KqDates.normalizeDate(startDate).ifBlank { term?.startDate.orEmpty() }
        val end = KqDates.normalizeDate(endDate).ifBlank { nowOnCampus().date.toString() }
        val (exempt, others) = fetchAttendanceRows(bh, start, end).partition { it.statusCode() == NOT_REQUIRED }
        return WaterRecords(
            records = waterRecordsOf(others.filter { it.statusCode() != PENDING }, bh, term),
            exempt = waterRecordsOf(exempt, bh, term),
        )
    }

    private fun waterRecordsOf(rows: List<JsonObject>, bh: String, term: TermInfo?): List<AttendanceWaterRecord> =
        rows.mapNotNull { row ->
            val courseName = KqHttp.str(row, "courseName", "course")
            val courseCode = KqHttp.str(row, "courseCode", "courseNo")
            if (courseName.isBlank() && courseCode.isBlank()) return@mapNotNull null
            val date = recordDate(row)
            val startSection = KqHttp.int(row, "startSection", "startJc").takeIf { it > 0 }
                ?: KqDates.sectionAt(KqHttp.str(row, "startTime", "beginTime"), date, KqDates.SectionEdge.START)
            val endSection = KqHttp.int(row, "endSection", "endJc").takeIf { it > 0 }
                ?: KqDates.sectionAt(KqHttp.str(row, "endTime", "finishTime"), date, KqDates.SectionEdge.END)
            val id = KqHttp.str(row, "resultId", "id", "recordId").ifBlank {
                listOf(bh, date, courseCode, courseName, startSection).joinToString("|")
            }
            AttendanceWaterRecord(
                sbh = id,
                termString = term?.code?.ifBlank { term.name }.orEmpty(),
                startTime = startSection,
                endTime = endSection,
                week = KqDates.weekOf(term?.startDate.orEmpty(), date),
                location = KqHttp.str(row, "classroomName", "classroom", "location"),
                courseName = courseName.ifBlank { courseCode },
                courseCode = courseCode,
                teacher = KqHttp.str(row, "teacherName", "teacher"),
                status = WaterType.fromCode(KqHttp.str(row, "attendanceStatus", "status")),
                date = date,
            )
        }.sortedWith(compareByDescending<AttendanceWaterRecord> { it.date }.thenByDescending { it.startTime })

    suspend fun getKqtjCurrentWeek(): List<CourseAttendanceStat> {
        return try {
            val root = getJson(AttendanceRead.CURRENT_WEEK)
            parseCourseStats(root.get("data")).ifEmpty { parseCourseStats(root) }
                .ifEmpty {
                    val monday = nowOnCampus().date.monday()
                    getKqtjByTime(monday.toString(), monday.plus(6, DateTimeUnit.DAY).toString())
                }
        } catch (e: AuthExpiredException) {
            throw e
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (_: Exception) {
            val monday = nowOnCampus().date.monday()
            getKqtjByTime(monday.toString(), monday.plus(6, DateTimeUnit.DAY).toString())
        }
    }

    suspend fun getKqtjByTime(startDate: String, endDate: String): List<CourseAttendanceStat> {
        val bh = getTermBh()
        // 失败照常往外抛（含取消）：吞成空表的话首页显示「本周暂无」，还被当成功缓存两天（#1025）
        val rows = fetchAttendanceRows(bh, KqDates.normalizeDate(startDate), KqDates.normalizeDate(endDate))
            .filter { it.statusCode() !in NON_RESULT_STATUSES }
        return aggregateCourseStats(rows)
    }

    fun computeCourseStatsFromRecords(records: List<AttendanceWaterRecord>): List<CourseAttendanceStat> {
        if (records.isEmpty()) return emptyList()
        return records.groupBy { it.courseName }
            .filter { it.key.isNotEmpty() }
            .map { (name, recs) ->
                CourseAttendanceStat(
                    subjectName = name,
                    subjectCode = recs.firstOrNull()?.courseCode.orEmpty(),
                    normalCount = recs.count { it.status == WaterType.NORMAL },
                    lateCount = recs.count { it.status == WaterType.LATE },
                    absenceCount = recs.count { it.status == WaterType.ABSENCE },
                    leaveEarlyCount = 0,
                    leaveCount = recs.count { it.status == WaterType.LEAVE },
                    total = recs.size,
                )
            }
    }

    /**
     * 考勤流水分页，学校给的行原样返回。
     *
     * 状态全集（上游 PR #72 取自前端状态标签）：PENDING / NORMAL / LATE / ABSENT / LEAVE / NOT_REQUIRED。
     * PENDING（待考勤，课还没上完或还没出结果）和 NOT_REQUIRED（不考勤）都不是考勤结果，算结果时要去掉；
     * 留着的话 PENDING 会落进 WaterType.UNKNOWN，课表角标按「最坏」标红，今天还没上的课全是红的。
     * 已出结果的记录由增量/全量刷新补上。
     *
     * 路径里的 `pc` 那一段不能省：网页端 PC 版实测走的是
     * `/sa/student/pc/attendance-records/page`，而 `profile`、`service/timetable`
     * 这类跨端共用的接口才没有这一段。我们登录时申请的就是 `student-pc` 终端，
     * 路径也要对上同一个终端。
     */
    private suspend fun fetchAttendanceRows(term: String, startDate: String, endDate: String): List<JsonObject> {
        val data = buildJsonObject {
            put("startDate", startDate)
            put("endDate", endDate)
            put("courseName", "")
            put("courseCode", "")
            put("attendanceStatus", "")
            if (term.isNotBlank()) put("semesterId", term)
        }
        return fetchAllPages(AttendanceRead.RECORDS, data)
    }

    private fun JsonObject.statusCode(): String = KqHttp.str(this, "attendanceStatus", "status").uppercase()

    private companion object {
        const val NOT_REQUIRED = "NOT_REQUIRED"
        const val PENDING = "PENDING"
        val NON_RESULT_STATUSES = setOf(NOT_REQUIRED, PENDING)
    }

    /**
     * 考勤打卡流水分页，跟 [fetchAttendanceRows] 同一套接口形状，字段不同。
     */
    suspend fun getStreams(startDate: String, endDate: String): List<AttendanceStream> {
        val data = buildJsonObject {
            put("startDate", startDate)
            put("endDate", endDate)
        }
        val rows = fetchAllPages(AttendanceRead.STREAMS, data)
        return rows.map { row ->
            AttendanceStream(
                id = KqHttp.str(row, "id", "streamId"),
                location = KqHttp.str(row, "classroomName", "classroom", "location"),
                collectTime = KqHttp.str(row, "collectTime", "time"),
                effective = KqHttp.bool(row, "effective", "isEffective"),
            )
        }
    }

    /**
     * 通用分页拉取：每页 50 条，靠 `data.total` 判断是否还有下一页，最多拉 40 页
     * （2000 条），避免账号数据异常时无限翻页。以前是单页 pageSize=500 硬取，
     * 数据量一旦超过 500 条（比如整年流水）后面的就直接丢了。
     */
    private suspend fun fetchAllPages(endpoint: AttendanceRead, data: JsonObject): List<JsonObject> {
        val pageSize = 50
        val maxPages = 40
        val result = mutableListOf<JsonObject>()
        var page = 1
        while (page <= maxPages) {
            val root = KqHttp.execute(
                site, endpoint, jsonBody = KqHttp.pagePayload(data, pageNum = page, pageSize = pageSize).toString(),
            )
            val rows = KqHttp.rows(root.get("data")).ifEmpty { KqHttp.rows(root) }
            result += rows
            val total = KqHttp.total(root)
            // total 取不到时是 0，不能拿它当"已经取完"——只靠不满一页来判断结束。
            if (rows.isEmpty() || (total > 0 && result.size >= total) || rows.size < pageSize) break
            page++
        }
        return result
    }

    private fun aggregateCourseStats(records: List<JsonObject>): List<CourseAttendanceStat> {
        return records.groupBy { row ->
            KqHttp.str(row, "courseCode", "courseNo").ifBlank { KqHttp.str(row, "courseName", "course") }
        }.mapNotNull { (key, recs) ->
            if (key.isBlank()) return@mapNotNull null
            val sample = recs.first()
            val normal = recs.count { WaterType.fromCode(KqHttp.str(it, "attendanceStatus", "status")) == WaterType.NORMAL }
            val late = recs.count { WaterType.fromCode(KqHttp.str(it, "attendanceStatus", "status")) == WaterType.LATE }
            val absence = recs.count { WaterType.fromCode(KqHttp.str(it, "attendanceStatus", "status")) == WaterType.ABSENCE }
            val leave = recs.count { WaterType.fromCode(KqHttp.str(it, "attendanceStatus", "status")) == WaterType.LEAVE }
            CourseAttendanceStat(
                subjectName = KqHttp.str(sample, "courseName", "course"),
                subjectCode = KqHttp.str(sample, "courseCode", "courseNo"),
                normalCount = normal,
                lateCount = late,
                absenceCount = absence,
                leaveEarlyCount = 0,
                leaveCount = leave,
                total = normal + late + absence + leave,
            )
        }
    }

    private fun parseCourseStats(data: JsonElement?): List<CourseAttendanceStat> {
        return KqHttp.rows(data).mapNotNull { obj ->
            val name = KqHttp.str(obj, "courseName", "subjectname", "course")
            if (name.isBlank()) return@mapNotNull null
            CourseAttendanceStat(
                subjectName = name,
                subjectCode = KqHttp.str(obj, "courseCode", "subjectCode", "courseNo"),
                normalCount = KqHttp.int(obj, "normalCount"),
                lateCount = KqHttp.int(obj, "lateCount"),
                absenceCount = KqHttp.int(obj, "absenceCount", "absentCount"),
                leaveEarlyCount = KqHttp.int(obj, "leaveEarlyCount"),
                leaveCount = KqHttp.int(obj, "leaveCount"),
                total = KqHttp.int(obj, "total"),
            )
        }
    }

    private fun recordDate(row: JsonObject): String {
        val raw = KqHttp.str(row, "courseDate", "date", "attendanceDate", "checkDate")
        return KqDates.normalizeDate(raw).ifBlank {
            KqDates.normalizeDate(KqHttp.str(row, "collectTime", "attendanceTime"))
        }
    }
}

/** 考勤记录里的日期、周次、节次换算（纯函数，单测直接调）。 */
internal object KqDates {
    fun normalizeDate(value: String): String {
        if (value.isBlank()) return ""
        val head = value.trim().take(10)
        return runCatching { LocalDate.parse(head).toString() }.getOrDefault(head)
    }

    /** 教学周：从开学那天所在那周的周一起算，开学日不是周一时也不会整体错位。 */
    fun weekOf(termStart: String, dateText: String): Int {
        val start = runCatching { LocalDate.parse(normalizeDate(termStart)) }.getOrNull() ?: return 0
        val date = runCatching { LocalDate.parse(normalizeDate(dateText)) }.getOrNull() ?: return 0
        if (date < start) return 0
        val firstMonday = start.monday()
        return firstMonday.daysUntil(date) / 7 + 1
    }

    enum class SectionEdge { START, END }

    /**
     * 接口没给节次时按钟点反推：上课时刻对各节的上课时间、下课时刻对各节的下课时间，取最近的一节。
     * 作息表（夏令时 / 冬令时）按这条记录的日期选，不按今天。
     */
    fun sectionAt(value: String, dateText: String, edge: SectionEdge): Int {
        val text = value.trim()
        if (text.isBlank()) return 0
        val time = runCatching {
            val hm = text.substringAfter(' ').ifBlank { text }.take(5)
            LocalTime.parse(hm)
        }.getOrNull() ?: return 0
        val month = runCatching { LocalDate.parse(normalizeDate(dateText)).month.number }
            .getOrElse { nowOnCampus().date.month.number }
        val summer = XjtuTime.isSummerTime(month)
        val minute = time.hour * 60 + time.minute
        return (1..11).minByOrNull { section ->
            val slot = XjtuTime.getClassTime(section, summer) ?: return@minByOrNull Int.MAX_VALUE
            val edgeTime = if (edge == SectionEdge.START) slot.start else slot.end
            kotlin.math.abs(edgeTime.hour * 60 + edgeTime.minute - minute)
        } ?: 0
    }
}
