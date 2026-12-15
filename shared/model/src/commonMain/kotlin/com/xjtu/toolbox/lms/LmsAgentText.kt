package com.xjtu.toolbox.lms

import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatTwoDigits

// 思源数据交给小岱时的共用写法：工具结果、页面快照、「问小岱」转发三处一致。

/** 上游时间串（多为 UTC）换成北京时间 `yyyy-MM-dd HH:mm`；解析不了原样截取。 */
fun lmsAgentTime(raw: String?): String? {
    val text = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val at = lmsInstant(text)?.let { campusDateTimeOf(it.toEpochMilliseconds()) }
        ?: return text.take(16).replace('T', ' ')
    return "${at.year}-${formatTwoDigits(at.month.ordinal + 1)}-${formatTwoDigits(at.day)} ${formatTwoDigits(at.hour)}:${formatTwoDigits(at.minute)}"
}

/** 作业、测试、问卷的结束时刻就是截止；作业以上游 deadline 为准（与 end_time 不总相同）。 */
fun LmsActivity.dueRaw(): String? = when (type) {
    LmsActivityType.HOMEWORK -> deadline?.takeIf { it.isNotBlank() } ?: endTime
    LmsActivityType.EXAM, LmsActivityType.QUESTIONNAIRE -> endTime
    else -> null
}

/** 「截止 2026-12-12 23:59」或「结束 …」；没有时间为空串。 */
fun LmsActivity.agentTimeText(): String {
    dueRaw()?.let(::lmsAgentTime)?.let { return "截止 $it" }
    return lmsAgentTime(endTime)?.let { "结束 $it" }.orEmpty()
}

/** 课程的一行身份：名称、学期、id。 */
fun LmsCourseSummary.agentLabel(): String = "$name（$semesterLabel，id $id）"

/** 按 id 或名称找课的结果。 */
sealed interface LmsCourseMatch {
    /** [others]：同名但学期更早的课。 */
    class Found(val course: LmsCourseSummary, val others: List<LmsCourseSummary> = emptyList()) : LmsCourseMatch
    class Ambiguous(val candidates: List<LmsCourseSummary>) : LmsCourseMatch
    data object NotFound : LmsCourseMatch
}

/**
 * 有 [id] 按 id；否则按名称：完全相同优先，其次课名包含 [name]，再次 [name] 包含课名。
 * 命中的都是同一个课名时取开课最晚的那门（同名课跨学期重名），课名不止一个时返回候选。
 */
fun matchLmsCourse(courses: List<LmsCourseSummary>, name: String?, id: Int?): LmsCourseMatch {
    if (id != null && id > 0) return courses.firstOrNull { it.id == id }?.let { LmsCourseMatch.Found(it) } ?: LmsCourseMatch.NotFound
    val key = name?.trim().orEmpty()
    if (key.isEmpty()) return LmsCourseMatch.NotFound
    val hits = courses.filter { it.name == key }
        .ifEmpty { courses.filter { it.name.contains(key, ignoreCase = true) } }
        .ifEmpty { courses.filter { it.name.isNotBlank() && key.contains(it.name, ignoreCase = true) } }
    if (hits.isEmpty()) return LmsCourseMatch.NotFound
    if (hits.map { it.name }.distinct().size > 1) return LmsCourseMatch.Ambiguous(hits.newestFirst())
    val sorted = hits.newestFirst()
    return LmsCourseMatch.Found(sorted.first(), sorted.drop(1))
}

private fun List<LmsCourseSummary>.newestFirst() = sortedByDescending { it.startDate.orEmpty() }
