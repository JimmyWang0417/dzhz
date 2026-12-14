package com.xjtu.toolbox.lms

import kotlinx.datetime.LocalDate

/** 按日期推当前学期的标签（与思源课程的 semesterLabel 同一写法）。 */
fun currentLmsSemester(date: LocalDate): String = when (date.month.ordinal + 1) {
    1 -> "${date.year - 1}-${date.year} 秋"
    in 2..7 -> "${date.year - 1}-${date.year} 春"
    else -> "${date.year}-${date.year + 1} 秋"
}

/** 同一 [label] 学期的课；[start] / [end] 取这组课最早的开课日、最晚的结课日（学校给的 start_date / end_date）。 */
class LmsTerm(val label: String, val courses: List<LmsCourseSummary>) {
    val start: LocalDate? = courses.mapNotNull { lmsDate(it.startDate) }.minOrNull()
    val end: LocalDate? = courses.mapNotNull { lmsDate(it.endDate) }.maxOrNull()

    /** 相对 [today] 的进度：未开课 / 进行中 / 已结课；起止不全时为 null。 */
    fun progress(today: LocalDate): String? = when {
        start != null && today < start -> "未开课"
        end != null && today > end -> "已结课"
        start != null && end != null -> "进行中"
        else -> null
    }
}

/** 按学期分组，新学期在前（按开课日；认不出学期的排最后）。 */
fun lmsTerms(courses: List<LmsCourseSummary>): List<LmsTerm> =
    courses.groupBy { it.semesterLabel }
        .map { (label, list) -> LmsTerm(label, list) }
        .sortedWith(compareByDescending<LmsTerm> { it.start != null }.thenByDescending { it.start })

/** `2026-09-14` 或带时刻的串取日期部分。 */
private fun lmsDate(raw: String?): LocalDate? = raw?.trim()?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
