package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceSite
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.lms.LmsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** The timetable is a silent consumer, even when a course detail is expanded. */
internal fun KtorAccounts.courseLinks(
    epoch: Long, id: String, accountType: AccountType, lms: LmsSource, isCurrent: () -> Boolean,
): CourseLinkAccess {
    fun current() = isCurrent() && ownsSession(epoch, id) && state.value.active?.accountType == accountType
    val cache = CourseLinkCache(id, ::current) { publish ->
        withIdentityLock { if (current()) publish() }
    }
    return object : CourseLinkAccess {
        override suspend fun attendanceMarks(
            termCode: String, finishedTerms: Collection<String>, userInitiated: Boolean,
        ) = withContext(Dispatchers.IO) {
            cache.attendance(accountType == AccountType.POSTGRADUATE, termCode, termCode in finishedTerms, { true }) {
                if (!canRefreshSilently(epoch, id)) null
                else AppAttendanceSource(AttendanceSite(this@courseLinks, epoch, interactive = false))
            }
        }

        override suspend fun lmsCourseFor(course: CourseItem) = cache.lms(course) {
            if (canRefreshSilently(epoch, id)) lms.myCourses() else null
        }
    }
}
