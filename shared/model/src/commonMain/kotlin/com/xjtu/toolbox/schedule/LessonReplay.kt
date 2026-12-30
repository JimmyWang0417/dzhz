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

private fun lessonTime(raw: String?, scheduled: String?, otherDay: LocalDate?): LocalDateTime? {
    raw.lessonDateTime()?.let { return it }
    if (raw.isNullOrBlank()) return scheduled.lessonDateTime()
    // 有的课次只在一端提供日期。仅从同一活动取日期，不能拿正在查找的考勤日期补齐。
    val date = scheduled.lessonDate() ?: otherDay ?: return null
    val clock = raw.trim().let { if (it.indexOf(':') == 1) "0$it" else it }
    val time = runCatching { LocalTime.parse(clock) }.getOrNull() ?: return null
    return LocalDateTime(date, time)
}

/** 只有凭课程信息就能唯一确认时，才允许在没有录像的情况下退回课程页。 */
internal class ReplayCourses(
    val candidates: List<LmsCourseSummary>,
    val confirmed: LmsCourseSummary? = candidates.singleOrNull(),
)

internal fun lessonReplayCourses(courses: List<LmsCourseSummary>, session: LessonSession): ReplayCourses {
    val code = session.course.courseCode.trim()
    val available = courses.filter { course ->
        val firstDay = course.startDate.lessonDate() ?: session.date
        val lastDay = course.endDate.lessonDate() ?: session.date
        course.id > 0 && session.date in firstDay..lastDay
    }.distinctBy { it.id }
    val exact = available.filter { code.isNotEmpty() && it.courseCode.trim().equals(code, ignoreCase = true) }
    if (exact.isNotEmpty()) return ReplayCourses(exact)

    val stem = code.substringBefore('-')
    val sameStem = available.filter {
        val other = it.courseCode.trim()
        stem.isNotEmpty() && other.substringBefore('-').equals(stem, ignoreCase = true) &&
            ('-' !in code || '-' !in other)
    }
    if (sameStem.isNotEmpty()) return ReplayCourses(sameStem)

    val name = session.course.courseName.courseNameKey()
    val byName = available.filter {
        val other = it.courseCode.trim()
        // 两个系统的编号可能不同，但同一主课号下明确不同的教学班不能互相替代。
        val otherSection = '-' in code && '-' in other && other.substringBefore('-').equals(stem, ignoreCase = true)
        name.isNotEmpty() && it.name.courseNameKey() == name && !otherSection
    }
    val confirmed = byName.singleOrNull()?.takeIf { code.isEmpty() || it.courseCode.isBlank() }
    return ReplayCourses(byName, confirmed)
}

private fun String?.lessonDate(): LocalDate? =
    this?.lessonDateTime()?.date ?: this?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }

/** 两个入口共用。只有候选课程中唯一的课次与起止时间都吻合，才核验录像并生成深链。 */
suspend fun resolveLessonReplay(
    session: LessonSession,
    courses: List<LmsCourseSummary>,
    activities: suspend (Int) -> List<LmsActivity>,
    metadata: suspend (LmsActivity) -> LmsActivity,
    hasReplay: suspend (LmsActivity) -> Boolean,
): LessonReplayLink? {
    val matches = lessonReplayCourses(courses, session)
    if (matches.candidates.isEmpty()) return null
    val fallback = matches.confirmed?.let { LessonReplayLink(it.id) }
    val summer = XjtuTime.isSummerTime(session.date.month.number)
    val start = XjtuTime.getClassTime(session.course.startSection, summer)?.start ?: return fallback
    val end = XjtuTime.getClassTime(session.course.endSection, summer)?.end ?: return fallback
    if (start >= end) return fallback

    val replay = try {
        matchingLesson(
            matches.candidates,
            activities,
            metadata,
            LocalDateTime(session.date, start),
            LocalDateTime(session.date, end),
        )?.takeIf { hasReplay(it.activity) }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
    return replay?.let { LessonReplayLink(it.courseId, it.activity.id) } ?: fallback
}

private class LessonMatch(val courseId: Int, val activity: LmsActivity)

private suspend fun matchingLesson(
    courses: List<LmsCourseSummary>,
    activities: suspend (Int) -> List<LmsActivity>,
    metadata: suspend (LmsActivity) -> LmsActivity,
    start: LocalDateTime,
    end: LocalDateTime,
): LessonMatch? {
    var match: LessonMatch? = null
    for (course in courses) {
        val lessons = activities(course.id).filter { it.type == LmsActivityType.LESSON && it.id > 0 }.distinctBy { it.id }
        for (brief in lessons) {
            if (!brief.couldBeOn(start.date)) continue
            if (brief.courseId != 0 && brief.courseId != course.id) return null
            val detail = metadata(brief)
            if (detail.id != brief.id || detail.type != LmsActivityType.LESSON) return null
            if (detail.courseId != 0 && detail.courseId != course.id) return null
            if (!detail.matchesTime(brief, start, end)) continue
            // 先在全部候选中确认唯一课次，再请求这一个课次的回放。
            if (match != null) return null
            match = LessonMatch(course.id, detail)
        }
    }
    return match
}

private fun LmsActivity.couldBeOn(date: LocalDate): Boolean {
    val start = lessonStart.lessonDate() ?: startTime.lessonDate() ?: date
    val end = lessonEnd.lessonDate() ?: endTime.lessonDate() ?: date
    return start == date && end == date
}

private fun LmsActivity.matchesTime(brief: LmsActivity, start: LocalDateTime, end: LocalDateTime): Boolean {
    val from = lessonStart?.takeIf { it.isNotBlank() } ?: brief.lessonStart
    val until = lessonEnd?.takeIf { it.isNotBlank() } ?: brief.lessonEnd
    val startsAt = startTime?.takeIf { it.isNotBlank() } ?: brief.startTime
    val endsAt = endTime?.takeIf { it.isNotBlank() } ?: brief.endTime
    val recordedStart = lessonTime(from, startsAt, until.lessonDate() ?: endsAt.lessonDate())
    val recordedEnd = lessonTime(until, endsAt, recordedStart?.date)
    return recordedStart.sameMinute(start) && recordedEnd.sameMinute(end)
}

private fun LocalDateTime?.sameMinute(target: LocalDateTime): Boolean =
    this != null && date == target.date && hour == target.hour && minute == target.minute
