package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceRead
import com.xjtu.toolbox.attendance.AttendanceSite
import com.xjtu.toolbox.attendance.attendanceSite
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.attendanceRead
import com.xjtu.toolbox.lms.LmsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/** The timetable is a silent consumer, even when a course detail is expanded. */
internal fun KtorAccounts.courseLinks(
    epoch: Long,
    id: String,
    accountType: AccountType,
    lms: LmsSource,
    isCurrent: () -> Boolean,
): CourseLinkAccess {
    fun current() = isCurrent() && ownsSession(epoch, id) && state.value.active?.accountType == accountType
    val cache = CourseLinkCache(id, ::current) { publish ->
        withIdentityLock { if (current()) publish() }
    }
    return object : CourseLinkAccess {
        override suspend fun attendanceMarks(
            termCode: String,
            finishedTerms: Collection<String>,
            userInitiated: Boolean,
        ) = withContext(Dispatchers.IO) {
            cache.attendance(accountType == AccountType.POSTGRADUATE, termCode, termCode in finishedTerms, { true }) {
                if (!canRefreshSilently(epoch, id)) null
                else AppAttendanceSource(
                    object : AttendanceSite() {
                        override suspend fun read(endpoint: AttendanceRead, body: String?): Pair<Int, String> =
                            withAccount(epoch) { it.attendanceRead(endpoint, body, interactive = false) }
                    },
                )
            }
        }

        override suspend fun lmsCourseFor(course: CourseItem) = cache.lms(course) {
            if (canRefreshSilently(epoch, id)) lms.myCourses() else null
        }
    }
}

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
    }
}
