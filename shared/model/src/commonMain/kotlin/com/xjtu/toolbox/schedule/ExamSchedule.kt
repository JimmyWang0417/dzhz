package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.util.minuteOfDayText
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime

/**
 * 落在具体某一天的一场考试，带解析好的分钟级时间、考场座位文案和结束判定。
 *
 * 日程页（今日时间轴、周视图网格）与桌面小组件（2x2 / 4x2）共用这一份规则，
 * 保证去重、时间容错、考完状态在各处完全一致。
 */
data class ExamDayEntry(
    val exam: ExamItem,
    val date: LocalDate,
    /** 开考时刻（距 00:00 的分钟）；解析不出为 null。 */
    val startMinute: Int?,
    /** 结束时刻（距 00:00 的分钟）；仅当解析出且晚于 [startMinute] 时非 null。 */
    val endMinute: Int?,
    /** 考场与座位号合并后的展示文案（如 `主楼A-101 · 12座`），都为空时为空串。 */
    val placeLabel: String,
) {
    /**
     * 这场考试在 [now] 时刻是否已结束。
     *
     * 过去的日期直接算结束；今天仅当明确解析出结束时刻且当前时刻已达到或超过结束时刻才算结束，
     * 避免把无结束时刻或时间待定的考试提前压暗或划线。
     */
    fun isDoneAt(now: LocalDateTime): Boolean {
        if (date < now.date) return true
        if (date > now.date) return false
        val end = endMinute ?: return false
        val nowMinute = now.hour * 60 + now.minute
        return nowMinute >= end
    }

    /**
     * 用于周视图网格定位的分钟段 `(start, end)`。
     *
     * 有开考时刻但没有结束时刻时，按 [defaultDurationMinutes]（默认 2 小时）估算占位高度，
     * 且截断到 24:00；完全解析不出开考时刻时返回 null（调用方放入全天栏或显示待定，不瞎猜位置）。
     */
    fun gridMinutes(defaultDurationMinutes: Int = ExamSchedule.DEFAULT_DURATION_MINUTES): Pair<Int, Int>? {
        val start = startMinute ?: return null
        if (endMinute != null && endMinute > start) {
            return start to endMinute.coerceAtMost(CourseItem.MINUTES_PER_DAY)
        }
        val end = (start + defaultDurationMinutes).coerceAtMost(CourseItem.MINUTES_PER_DAY)
        return if (end > start) start to end else (start - 1).coerceAtLeast(0) to CourseItem.MINUTES_PER_DAY
    }

    /** 面向日程列表 / 桌面小组件的时间文案。 */
    fun timeDisplayText(): String = when {
        startMinute != null && endMinute != null -> "${minuteOfDayText(startMinute)}-${minuteOfDayText(endMinute)}"
        startMinute != null -> minuteOfDayText(startMinute)
        exam.examTime.isNotBlank() -> exam.examTime.trim()
        else -> "时间待定"
    }
}

/** 周视图里一周的考试：有具体时间的画成网格块（[slots]），无具体时间的标在全天栏（[allDay]）。 */
data class WeekExams(
    val slots: List<CourseItem>,
    val allDay: Map<LocalDate, List<String>>,
    /** `courseCode` → 原始 [ExamItem]，点击网格块时直接还原考试详情。 */
    val slotToExam: Map<String, ExamItem>,
)

/**
 * 考试同步进日程的纯逻辑工具（无平台依赖，供日程页与桌面小组件共用）。
 */
object ExamSchedule {
    /** 仅解析出开考时刻、未给出结束时刻时，在周视图网格中的默认占位时长（分钟）。 */
    const val DEFAULT_DURATION_MINUTES = 120

    /** 周视图全天栏中无具体时段考试的前缀，用于与系统日历全天日程区分样式。 */
    const val ALL_DAY_EXAM_PREFIX = "考试 · "

    /** 去重：教务偶尔会给同一场考试返回两条完全一致的记录。 */
    fun distinct(exams: List<ExamItem>): List<ExamItem> =
        exams.distinctBy { "${it.courseCode.trim()}_${it.courseName.trim()}_${it.examDate.trim()}_${it.examTime.trim()}" }

    /** 考场与座位号拼接：`主楼A-101 · 12座`。 */
    fun placeLabelOf(exam: ExamItem): String {
        val loc = exam.location.trim()
        val seat = exam.seatNumber.trim().takeIf { it.isNotEmpty() }?.let { s ->
            if (s.endsWith("座")) s else "${s}座"
        }
        return listOfNotNull(loc.takeIf { it.isNotEmpty() }, seat).joinToString(" · ")
    }

    /** 生成稳定的考试日程 `courseCode`。 */
    fun examCourseCode(exam: ExamItem, date: LocalDate): String =
        "$EXAM_COURSE_CODE_PREFIX$date:${exam.courseCode.ifBlank { exam.courseName }.trim()}:${exam.examTime.trim()}"

    /** 取出落在 [date] 当天的全部考试（去重并按开考时刻排序，无具体时刻的排在末尾）。 */
    fun onDate(exams: List<ExamItem>, date: LocalDate): List<ExamDayEntry> =
        distinct(exams)
            .mapNotNull { exam ->
                if (ExamCountdown.parseDate(exam.examDate) != date) return@mapNotNull null
                val start = ExamCountdown.startTimeOf(exam)?.let { it.hour * 60 + it.minute }
                val rawEnd = ExamCountdown.endTimeOf(exam)?.let { it.hour * 60 + it.minute }
                val end = if (start != null && rawEnd != null && rawEnd > start) rawEnd else null
                ExamDayEntry(
                    exam = exam,
                    date = date,
                    startMinute = start,
                    endMinute = end,
                    placeLabel = placeLabelOf(exam),
                )
            }
            .sortedWith(
                compareBy<ExamDayEntry> { it.startMinute ?: Int.MAX_VALUE }
                    .thenBy { it.endMinute ?: Int.MAX_VALUE }
                    .thenBy { it.exam.courseName },
            )

    /**
     * 将 [exams] 映射到第 [week] 周的 [weekDates]（周一到周日），供周视图网格直接渲染。
     *
     * - 有开考时刻的生成带分钟级时间的 [CourseItem]（`isExam == true`）；
     * - 无具体时刻但有日期的放进 [WeekExams.allDay]，避免瞎猜时间插错位置；
     * - 日期解析不出的跳过（留在考试列表中作为「日期待定」）。
     */
    fun weekExams(
        weekDates: List<LocalDate>,
        week: Int,
        exams: List<ExamItem>,
    ): WeekExams {
        if (week <= 0 || weekDates.isEmpty() || exams.isEmpty()) {
            return WeekExams(emptyList(), emptyMap(), emptyMap())
        }
        val bits = "0".repeat(week - 1) + "1"
        val slots = mutableListOf<CourseItem>()
        val allDay = linkedMapOf<LocalDate, MutableList<String>>()
        val slotToExam = linkedMapOf<String, ExamItem>()

        fun sectionOf(minute: Int): Int =
            (minute / 60 - DAY_START_HOUR + 1).coerceIn(1, MAX_SECTIONS)

        weekDates.forEachIndexed { i, day ->
            for (entry in onDate(exams, day)) {
                val title = entry.exam.courseName.ifBlank { "考试" }
                val grid = entry.gridMinutes()
                if (grid == null) {
                    allDay.getOrPut(day) { mutableListOf() } += "$ALL_DAY_EXAM_PREFIX$title"
                    continue
                }
                val (start, end) = grid
                val code = examCourseCode(entry.exam, day)
                slotToExam[code] = entry.exam
                slots += CourseItem(
                    courseName = title,
                    location = entry.placeLabel,
                    weekBits = bits,
                    dayOfWeek = i + 1,
                    startSection = sectionOf(start),
                    endSection = sectionOf((end - 1).coerceAtLeast(start)),
                    courseCode = code,
                    courseType = "考试",
                    startMinuteOfDay = start,
                    endMinuteOfDay = end,
                )
            }
        }
        return WeekExams(slots, allDay, slotToExam)
    }

    /**
     * 全学期总览用：把每一周的考试网格块拼成一份，块的 weekBits 只标它所在的那一周。
     *
     * 总览网格没有全天栏，也不知道具体日期，无具体时刻的考试在这里不画（考试列表和单周视图里照样有）；
     * 开学日期未知时推不出周次，返回空。
     */
    fun termExams(exams: List<ExamItem>, startOfTerm: LocalDate?): WeekExams {
        val lastWeek = maxWeekOf(exams, startOfTerm)
        if (startOfTerm == null || lastWeek <= 0) return WeekExams(emptyList(), emptyMap(), emptyMap())
        val slots = mutableListOf<CourseItem>()
        val slotToExam = linkedMapOf<String, ExamItem>()
        for (week in 1..lastWeek) {
            val dates = (1..7).map { TermWeeks.dateOf(startOfTerm, week, it) }
            val w = weekExams(dates, week, exams)
            slots += w.slots
            slotToExam.putAll(w.slotToExam)
        }
        return WeekExams(slots, emptyMap(), slotToExam)
    }

    /** 判断第 [week] 周内是否有至少一场考试（供选周菜单高亮考试周）。 */
    fun hasExamInWeek(exams: List<ExamItem>, startOfTerm: LocalDate?, week: Int): Boolean {
        if (startOfTerm == null || week <= 0 || exams.isEmpty()) return false
        return distinct(exams).any { exam ->
            val date = ExamCountdown.parseDate(exam.examDate) ?: return@any false
            TermWeeks.weekOf(startOfTerm, date) == week
        }
    }

    /** 算出全部考试所在周次的最大值（1 起）；无法推算或没有考试时返回 0。 */
    fun maxWeekOf(exams: List<ExamItem>, startOfTerm: LocalDate?): Int {
        if (startOfTerm == null || exams.isEmpty()) return 0
        return distinct(exams).maxOfOrNull { exam ->
            val date = ExamCountdown.parseDate(exam.examDate) ?: return@maxOfOrNull 0
            TermWeeks.weekOf(startOfTerm, date).coerceAtLeast(0)
        } ?: 0
    }
}
