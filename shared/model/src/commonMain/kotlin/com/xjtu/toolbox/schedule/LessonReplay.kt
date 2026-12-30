package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.lmsInstant
import com.xjtu.toolbox.util.campusDateTimeOf
import kotlinx.coroutines.CancellationException
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.number

data class LessonSession(val course: CourseItem, val date: LocalDate) {
    companion object {
        fun from(record: AttendanceWaterRecord): LessonSession? {
            val date = runCatching { LocalDate.parse(record.date.take(10)) }.getOrNull() ?: return null
            return LessonSession(
                CourseItem(
                    courseName = record.courseName,
                    courseCode = record.courseCode,
                    startSection = record.startTime,
                    endSection = record.endTime,
                ),
                date,
            )
        }
    }
}

data class LessonReplayLink(val courseId: Int, val activityId: Int? = null)

private fun String?.lessonDateTime(): LocalDateTime? {
    val value = this?.trim()?.replace(' ', 'T') ?: return null
    return lmsInstant(value)?.let { campusDateTimeOf(it.toEpochMilliseconds()) }
        ?: runCatching { LocalDateTime.parse(value) }.getOrNull()
}

private fun lessonTime(raw: String?, scheduled: String?): LocalDateTime? {
    raw.lessonDateTime()?.let { return it }
    val scheduledAt = scheduled.lessonDateTime() ?: return null
    if (raw.isNullOrBlank()) return scheduledAt
    val time = runCatching { LocalTime.parse(raw.trim()) }.getOrNull() ?: return null
    return LocalDateTime(scheduledAt.date, time)
}

internal fun lessonReplayCourse(courses: List<LmsCourseSummary>, session: LessonSession): LmsCourseSummary? {
    val code = session.course.courseCode.trim()
    val available = courses.filter { course ->
        val firstDay = course.startDate.lessonDate() ?: session.date
        val lastDay = course.endDate.lessonDate() ?: session.date
        course.id > 0 && session.date in firstDay..lastDay
    }.distinctBy { it.id }
    val exact = available.filter { code.isNotEmpty() && it.courseCode.trim().equals(code, ignoreCase = true) }
    if (exact.isNotEmpty()) return exact.singleOrNull()

    val stem = code.substringBefore('-')
    val sameStem = available.filter {
        val other = it.courseCode.trim()
        stem.isNotEmpty() && other.substringBefore('-').equals(stem, ignoreCase = true) &&
            ('-' !in code || '-' !in other)
    }
    if (sameStem.isNotEmpty()) return sameStem.singleOrNull()

    val name = session.course.courseName.courseNameKey()
    return available.singleOrNull {
        name.isNotEmpty() && it.name.courseNameKey() == name &&
            (code.isEmpty() || it.courseCode.isBlank())
    }
}

private fun String?.lessonDate(): LocalDate? =
    this?.lessonDateTime()?.date ?: this?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }

/** 两个入口共用。课程或课次有歧义时，不生成回放深链。 */
suspend fun resolveLessonReplay(
    session: LessonSession,
    courses: List<LmsCourseSummary>,
    activities: suspend (Int) -> List<LmsActivity>,
    metadata: suspend (LmsActivity) -> LmsActivity,
    hasReplay: suspend (LmsActivity) -> Boolean,
): LessonReplayLink? {
    val course = lessonReplayCourse(courses, session) ?: return null
    val fallback = LessonReplayLink(course.id)
    val summer = XjtuTime.isSummerTime(session.date.month.number)
    val start = XjtuTime.getClassTime(session.course.startSection, summer)?.start ?: return fallback
    val end = XjtuTime.getClassTime(session.course.endSection, summer)?.end ?: return fallback
    if (start >= end) return fallback

    val replay = try {
        matchingLesson(
            course.id,
            activities(course.id),
            metadata,
            LocalDateTime(session.date, start),
            LocalDateTime(session.date, end),
        )?.takeIf { hasReplay(it) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    return replay?.let { LessonReplayLink(course.id, it.id) } ?: fallback
}

private suspend fun matchingLesson(
    courseId: Int,
    activities: List<LmsActivity>,
    metadata: suspend (LmsActivity) -> LmsActivity,
    start: LocalDateTime,
    end: LocalDateTime,
): LmsActivity? {
    val lessons = activities.filter { it.type == LmsActivityType.LESSON && it.id > 0 }.distinctBy { it.id }
    var match: LmsActivity? = null
    for (brief in lessons) {
        if (!brief.couldBeOn(start.date)) continue
        val detail = metadata(brief)
        if (detail.id != brief.id || detail.type != LmsActivityType.LESSON) return null
        if (detail.courseId != 0 && detail.courseId != courseId) return null
        if (!detail.matchesTime(brief, start, end)) continue
        if (match != null) return null
        match = detail
    }
    return match
}

private fun LmsActivity.couldBeOn(date: LocalDate): Boolean {
    val start = lessonTime(lessonStart, startTime)?.date ?: date
    val end = lessonTime(lessonEnd, endTime)?.date ?: date
    return start == date && end == date
}

private fun LmsActivity.matchesTime(brief: LmsActivity, start: LocalDateTime, end: LocalDateTime): Boolean {
    val recordedStart = lessonTime(lessonStart ?: brief.lessonStart, startTime ?: brief.startTime)
    val recordedEnd = lessonTime(lessonEnd ?: brief.lessonEnd, endTime ?: brief.endTime)
    return recordedStart.sameMinute(start) && recordedEnd.sameMinute(end)
}

private fun LocalDateTime?.sameMinute(target: LocalDateTime): Boolean =
    this != null && date == target.date && hour == target.hour && minute == target.minute
