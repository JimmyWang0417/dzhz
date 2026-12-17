package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.lms.LmsCourseSummary
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

// 课程详情的两项下钻（思源学堂入口、考勤角标）里**不含取数**的那一半：判据与索引。
//
// 这里全是纯函数：吃一份已经拿到手的数据、吐一个判据，不碰会话、网络、落盘、时钟。
// 放在 `:shared:model` 的 commonMain ⇒ android / jvm / wasm 三端同一份判据（以前这两段和
// `java.time` + `SessionManager` 缠在一起长在 `:shared:data`，只有 JVM 变体，web 编不出来）。
//
// 取数那一侧由各端自己给（Android / 桌面是 `:shared:data` 的 `CourseLinks`），
// 拿到的数据进这里，配对与角标判据各端一致。

/** 考勤流水与课表格子的联合键。 */
data class AttendanceSlotKey(val week: Int, val dayOfWeek: Int, val startSection: Int)

/**
 * 一学期的考勤流水，按 [AttendanceSlotKey] 建索引。
 *
 * 这三个字段两边同源于教务排课数据，逐字相等。教室不能当键：考勤拼的是
 * 「楼宇名-房间号」，课表是教务原始的 `JASMC`，格式不同。
 *
 * 一格里可能有好几门课的记录（同一时间排了两门课），所以每格存一个列表，
 * 取的时候再按课程号 / 课名认是哪门（[sameCourse]）。只按格子取的话，
 * 一门课迟到或缺勤会盖掉同一时间另一门课的正常考勤。
 */
class SlotAttendanceMarks(
    private val bySlot: Map<AttendanceSlotKey, List<AttendanceWaterRecord>>,
    /** 原始流水，按日期取记录时用（见 [recordAt]）。周次算不出来的行也在这里。 */
    private val records: List<AttendanceWaterRecord> = bySlot.values.flatten(),
) : AttendanceMarks {

    override fun statusOf(
        week: Int,
        dayOfWeek: Int,
        startSection: Int,
        courseName: String,
        courseCode: String,
    ): WaterType? = statusRecordOf(week, dayOfWeek, startSection, courseName, courseCode)?.status

    /**
     * 这一格里属于这门课的记录；同一门课重复上报时取「更坏」的那条。
     * 课名、课程号都不给时不区分课程，取这一格里最坏的一条。
     *
     * 认不出时有一个兜底：这一格只有一条记录，且没法拿课程号比（这门课或这条记录没有课程号，
     * 比如网页端课表不带课程号），就认这一条 —— 课名两边写法不一（带不带班号）时不至于丢掉考勤。
     * 一格里有好几条时不兜底，免得又把别的课的考勤安到这门课上。
     */
    fun statusRecordOf(
        week: Int,
        dayOfWeek: Int,
        startSection: Int,
        courseName: String = "",
        courseCode: String = "",
    ): AttendanceWaterRecord? {
        val inSlot = bySlot[AttendanceSlotKey(week, dayOfWeek, startSection)].orEmpty()
        inSlot.filter { it.sameCourse(courseName, courseCode) }
            .maxByOrNull { it.status.severity() }
            ?.let { return it }
        val only = inSlot.singleOrNull() ?: return null
        return only.takeIf { courseCode.isBlank() || it.courseCode.isBlank() }
    }

    /** 指定周次的那一次考勤。没有记录 = 还没上，或这门课不考勤。 */
    override fun recordOn(course: CourseItem, week: Int): AttendanceWaterRecord? =
        statusRecordOf(week, course.dayOfWeek, course.startSection, course.courseName, course.courseCode)

    /**
     * 按**日期 + 节次**找这一个格子的记录，智能卡片用它。
     *
     * 为什么不共用 [statusOf] 的「周次」键：那是两套系统各自算的周次。教务的开学日期和
     * 考勤系统的学期起始日未必是同一天（一个从注册周算，一个从第一教学周算），
     * 差一天就整体错一周 —— 于是明明记了考勤，按周次去查却是空的，界面上就成了
     * 「考勤未记录」。日期是学校写在流水里的原样字符串，没有换算，不会错位。
     *
     * 同一天同一时间常有好几门课（同节次不同课），所以还要认一遍是哪门课，见 [sameCourse]。
     * 认课**课程号优先**：两个系统用的是同一套教务课程号（实测逐字相同），比课名可靠得多 ——
     * 考勤系统的课名和课表里的写法未必一字不差（「高等数学（甲）」对「高等数学(甲)」、
     * 带不带班号后缀），逐字比就查不到，表现出来又是「明明有记录却说没刷上」。
     *
     * @param date `2026-11-17` 这样的日期
     * @param startSection 这一格的起始节次
     * @param endSection 这一格的结束节次；学校可能只报起始节
     * @param courseName 课程名
     * @param courseCode 教务课程号，与流水里的 `courseCode` 同源
     */
    fun recordAt(
        date: String,
        startSection: Int,
        endSection: Int = startSection,
        courseName: String = "",
        courseCode: String = "",
    ): AttendanceWaterRecord? {
        if (date.isBlank() || startSection <= 0) return null
        val sameDay = byDate[date].orEmpty().filter { it.sameCourse(courseName, courseCode) }
        if (sameDay.isEmpty()) return null
        // 先按起始节精确命中，再容忍「流水里的节次落在这门课的节次区间内」
        return sameDay.firstOrNull { it.startTime == startSection }
            ?: sameDay.firstOrNull { it.startTime >= startSection && it.startTime <= maxOf(startSection, endSection) }
    }

    /**
     * 日期 → 那天的记录，**按「节次 + 课程号 + 课名」一格一条**（同名课不同课号是两门课）。
     *
     * 直接从原始流水建，不复用 [byKey]：索引键带着周次，周次算不出来（0）的行进不去，
     * 而按日期取恰恰要能看见那些行。同一格重复上报时和 [attendanceMarksOf] 一样留「更坏」的。
     */
    private val byDate: Map<String, List<AttendanceWaterRecord>> by lazy {
        records.filter { it.startTime > 0 && it.date.isNotBlank() }
            .groupBy { it.date.take(10) }
            .mapValues { (_, sameDay) ->
                sameDay.groupBy { Triple(it.startTime, it.courseCode.trim(), it.courseName.trim()) }
                    .mapNotNull { (_, rows) -> rows.maxByOrNull { it.status.severity() } }
            }
    }
}

/**
 * 这条流水是不是这门课的。
 *
 * 课程号优先：考勤系统和教务用的是同一套课程号，能比对就别去比名字。
 * 课程号都为空（脏数据 / 老记录）才退回课名，且只做**窄**归一化，见 [courseNameKey]。
 */
private fun AttendanceWaterRecord.sameCourse(courseName: String, courseCode: String): Boolean {
    val wantCode = courseCode.trim()
    val haveCode = this.courseCode.trim()
    if (wantCode.isNotEmpty() && haveCode.isNotEmpty()) {
        if (wantCode.equals(haveCode, ignoreCase = true)) return true
        // 课程号常带班号后缀（`MATH100101-05`）：主段相同也算同一门，见 lmsCourseMatched。
        val wantStem = wantCode.substringBefore('-').trim()
        val haveStem = haveCode.substringBefore('-').trim()
        if (wantStem.length >= 4 && wantStem.equals(haveStem, ignoreCase = true)) return true
        // 两边都有课程号却对不上，就不是这门课，同名也不算（同名课不同课号是常事）
        return false
    }
    // 没给课名：至少一边没有课程号，没法区分，算是
    if (courseName.isBlank()) return true
    if (this.courseName.isBlank()) return false
    return this.courseName.courseNameKey() == courseName.courseNameKey()
}

/**
 * 比课名用的键：只抹掉「同一个名字的两种写法」的差异 —— 空白、全角半角括号。
 *
 * **故意不用 [normalizedCourseName]**：那个会剥掉结尾的括号后缀，对教材匹配是对的
 * （「高等数学（上）」「高等数学（下）」共用一个教材表），但拿来认考勤就会把
 * 「大学物理」和「大学物理（实验）」判成同一门 —— 那天同一节课两门都上，
 * 于是讲座的考勤显示在实验课上。宁可认不出，也不能认错。
 */
fun String.courseNameKey(): String = trim()
    .replace(Regex("[\\s　]"), "")
    .replace('（', '(')
    .replace('）', ')')

/**
 * 拉到的考勤流水 → 课表格子索引。
 *
 * 一格里的记录全留着，取的时候按课认（见 [SlotAttendanceMarks.statusRecordOf]）；
 * 同一门课重复上报时那边取「更坏」的那条：缺勤 > 迟到 > 请假 > 正常 —— 把异常盖成正常等于丢信息。
 * 周次/节次说不清的行直接跳过（脏数据不该占住一格）。
 */
fun attendanceMarksOf(records: List<AttendanceWaterRecord>): SlotAttendanceMarks {
    val bySlot = HashMap<AttendanceSlotKey, MutableList<AttendanceWaterRecord>>()
    for (r in records) {
        val dow = r.date.dayOfWeekOfDate() ?: continue
        if (r.week <= 0 || r.startTime <= 0) continue
        bySlot.getOrPut(AttendanceSlotKey(r.week, dow, r.startTime)) { mutableListOf() } += r
    }
    return SlotAttendanceMarks(bySlot = bySlot, records = records)
}

/**
 * 这门课在思源学堂对应哪门。
 *
 * 先按课程号精确配——两个系统用的是同一套教务课程号，这是唯一可靠的判据；
 * 课程号常带班号后缀（`MATH100101-05`），所以再退一步比主段。
 * 都不中才按课程名，且只认归一化后完全相同的，不做包含匹配：
 * 「大学物理」能包含到「大学物理实验」，那是两门课，给错比不给更糟。
 */
fun lmsCourseMatched(all: List<LmsCourseSummary>, course: CourseItem): LmsCourseSummary? {
    if (all.isEmpty()) return null
    val code = course.courseCode.trim()
    if (code.isNotEmpty()) {
        all.firstOrNull { it.courseCode.trim().equals(code, ignoreCase = true) }?.let { return it }
        val stem = code.substringBefore('-').trim()
        if (stem.length >= 4) {
            all.firstOrNull {
                it.courseCode.trim().substringBefore('-').equals(stem, ignoreCase = true)
            }?.let { return it }
        }
    }
    val target = course.courseName.normalizedCourseName()
    if (target.isEmpty()) return null
    return all.firstOrNull { it.name.normalizedCourseName() == target }
}

/** 考勤状态的轻重：数字越大越「坏」。未识别状态按最坏处理，避免被一条正常记录悄悄盖掉。 */
private fun WaterType.severity(): Int = when (this) {
    WaterType.ABSENCE -> 3
    WaterType.LATE -> 2
    WaterType.LEAVE -> 1
    WaterType.NORMAL -> 0
    WaterType.UNKNOWN -> 4
}

/** 考勤的 `checkdate` 形如 `2025-09-15`，可能带时间后缀，取前 10 位解析。 */
private fun String.dayOfWeekOfDate(): Int? = runCatching {
    LocalDate.parse(take(10)).dayOfWeek.isoDayNumber
}.getOrNull()
