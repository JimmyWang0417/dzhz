package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.attendanceSite
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.lms.LmsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** 课表详情始终作为静默消费方读取考勤与思源学堂关联信息。 */
internal fun CampusSession.courseLinks(
    accountId: String,
    accountType: AccountType,
    lms: LmsSource,
    isCurrent: () -> Boolean,
    canRefreshSilently: () -> Boolean = isCurrent,
    withIdentityLock: (() -> Unit) -> Unit = { it() },
): CourseLinkAccess {
    val cache = CourseLinkCache(accountId, isCurrent) { publish ->
        withIdentityLock { if (isCurrent()) publish() }
    }
    return object : CourseLinkAccess {
        override suspend fun attendanceMarks(
            termCode: String,
            finishedTerms: Collection<String>,
            userInitiated: Boolean,
        ) = withContext(Dispatchers.IO) {
            cache.attendance(
                postgraduate = accountType == AccountType.POSTGRADUATE,
                term = termCode,
                sealedTerm = termCode in finishedTerms,
                storageEnabled = { true },
            ) {
                if (!canRefreshSilently()) null
                else AppAttendanceSource(attendanceSite(this@courseLinks, interactive = false))
            }
        }

        override suspend fun lmsCourseFor(course: CourseItem) = cache.lms(course) {
            if (canRefreshSilently()) lms.myCourses() else null
        }

        override suspend fun lessonReplayFor(session: LessonSession): LessonReplayLink? {
            if (!canRefreshSilently()) return null
            return cache.replay(session, lms::myCourses, lms::courseActivities, lms::lessonMetadata) { lesson ->
                !lesson.replayCode.isNullOrBlank() && lms.activityDetail(lesson.id, lesson).replayVideos.isNotEmpty()
            }
        }
    }
}
