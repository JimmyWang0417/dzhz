package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.lms.LmsActivity
import com.xjtu.toolbox.lms.LmsActivityType
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.LmsReplayVideo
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

private const val MINUTES_PER_HOUR = 60
private const val START_TOLERANCE_MINUTES = 15
private const val END_TOLERANCE_MINUTES = 20
private const val MIN_OVERLAP_PERCENT = 60
private const val PERCENT_BASE = 100

private fun List<LmsReplayVideo>.hasPlayableVideo(): Boolean =
    any { it.playUrl.isNotBlank() || it.downloadUrl.isNotBlank() }

/** 判断该课次是否存在可播放的回放（直播课优先看内联直播回放列表，否则按 replayCode 拉详情确认）。 */
suspend fun hasLessonReplay(
    lesson: LmsActivity,
    loadDetail: suspend (Int, LmsActivity) -> LmsActivity,
): Boolean = if (lesson.type == LmsActivityType.LECTURE_LIVE) {
    lesson.liveReplayVideos.hasPlayableVideo() ||
        (!lesson.replayCode.isNullOrBlank() && loadDetail(lesson.id, lesson).liveReplayVideos.hasPlayableVideo())
} else {
    !lesson.replayCode.isNullOrBlank() && loadDetail(lesson.id, lesson).replayVideos.isNotEmpty()
}

private fun LmsActivityType.isReplayableLesson() =
    this == LmsActivityType.LESSON || this == LmsActivityType.LECTURE_LIVE

private suspend fun matchingLesson(
    courseId: Int,
    activities: List<LmsActivity>,
    metadata: suspend (LmsActivity) -> LmsActivity,
    start: LocalDateTime,
    end: LocalDateTime,
): LmsActivity? {
    val lessons = activities.filter { it.type.isReplayableLesson() && it.id > 0 }.distinctBy { it.id }
    val exactMatches = mutableListOf<LmsActivity>()
    val tolerantMatches = mutableListOf<LmsActivity>()
    for (brief in lessons) {
        if (!brief.couldBeOn(start.date)) continue
        val detail = metadata(brief)
        if (detail.id != brief.id || !detail.type.isReplayableLesson()) return null
        if (detail.courseId != 0 && detail.courseId != courseId) return null
        val recordedStart = lessonTime(detail.lessonStart ?: brief.lessonStart, detail.startTime ?: brief.startTime)
        val recordedEnd = lessonTime(detail.lessonEnd ?: brief.lessonEnd, detail.endTime ?: brief.endTime)
        if (recordedStart.sameMinute(start) && recordedEnd.sameMinute(end)) {
            exactMatches += detail
        } else if (matchesTolerant(recordedStart, recordedEnd, start, end)) {
            tolerantMatches += detail
        }
    }
    if (exactMatches.isNotEmpty()) return exactMatches.singleOrNull()
    return tolerantMatches.singleOrNull()
}

private fun LmsActivity.couldBeOn(date: LocalDate): Boolean {
    val start = lessonTime(lessonStart, startTime)?.date ?: date
    val end = lessonTime(lessonEnd, endTime)?.date ?: date
    return start == date && end == date
}

private fun matchesTolerant(
    recordedStart: LocalDateTime?,
    recordedEnd: LocalDateTime?,
    start: LocalDateTime,
    end: LocalDateTime,
): Boolean {
    if (recordedStart == null || recordedEnd == null) return false
    if (recordedStart.date != start.date || recordedEnd.date != end.date) return false
    val recStart = recordedStart.minuteOfDay()
    val recEnd = recordedEnd.minuteOfDay()
    val schStart = start.minuteOfDay()
    val schEnd = end.minuteOfDay()
    if (recEnd <= recStart || schEnd <= schStart) return false
    val startDiff = kotlin.math.abs(recStart - schStart)
    val endDiff = kotlin.math.abs(recEnd - schEnd)
    if (startDiff <= START_TOLERANCE_MINUTES && endDiff <= END_TOLERANCE_MINUTES) return true
    val overlap = minOf(recEnd, schEnd) - maxOf(recStart, schStart)
    val scheduledLen = schEnd - schStart
    val recordedLen = recEnd - recStart
    return overlap > 0 &&
        overlap * PERCENT_BASE >= scheduledLen * MIN_OVERLAP_PERCENT &&
        overlap * PERCENT_BASE >= recordedLen * MIN_OVERLAP_PERCENT
}

private fun LocalDateTime.minuteOfDay(): Int = hour * MINUTES_PER_HOUR + minute

private fun LocalDateTime?.sameMinute(target: LocalDateTime): Boolean =
    this != null && date == target.date && hour == target.hour && minute == target.minute
