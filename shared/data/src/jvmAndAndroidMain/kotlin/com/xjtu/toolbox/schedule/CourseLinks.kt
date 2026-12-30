package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsCourseSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Android 与桌面端会话绑定；课程匹配与刷新规则位于 CourseLinkCache。 */
object CourseLinks {
    private val sealedTerms: MutableSet<String> = ConcurrentHashMap.newKeySet()
    @Volatile private var storageAttached = false

    fun attachStorage(enabled: Boolean, finishedTerms: Collection<String>) {
        storageAttached = enabled
        sealedTerms.addAll(finishedTerms)
    }

    private class Owner(
        val id: String? = AccountContext.activeAccountId,
        val epoch: Long = AccountContext.switchEpoch,
    ) {
        fun isCurrent() = id == AccountContext.activeAccountId && epoch == AccountContext.switchEpoch
        val cache = CourseLinkCache(id, ::isCurrent)
    }

    private var current = Owner()
    private fun caches() = synchronized(this) {
        if (!current.isCurrent()) current = Owner()
        current.cache
    }

    fun invalidate() {
        synchronized(this) { current = Owner() }
    }

    suspend fun lmsCourseFor(manager: SessionManager?, course: CourseItem): LmsCourseSummary? =
        caches().lms(course) {
            val site = manager?.ensureSite(LoginType.LMS, userInitiated = false, silent = true) ?: return@lms null
            withContext(Dispatchers.IO) { LmsApi(site).getMyCourses() }
        }

    suspend fun lessonReplayFor(manager: SessionManager?, session: LessonSession): LessonReplayLink? =
        withContext(Dispatchers.IO + SilentReAuth()) {
            val cache = caches()
            val site = try {
                manager?.ensureSite(LoginType.LMS, userInitiated = false, silent = true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@withContext null
            val api = LmsApi(site)
            cache.replay(session, api::getMyCourses, api::getCourseActivities, api::getLessonMetadata) { lesson ->
                !lesson.replayCode.isNullOrBlank() && api.getActivityDetail(lesson.id, lesson).replayVideos.isNotEmpty()
            }
        }

    suspend fun attendanceIndex(
        manager: SessionManager?,
        accountType: AccountType,
        termCode: String,
        userInitiated: Boolean = false,
    ): SlotAttendanceMarks? {
        val cache = caches()
        return withContext(Dispatchers.IO) {
            cache.attendance(accountType == AccountType.POSTGRADUATE, termCode, termCode in sealedTerms, { storageAttached }) {
                manager?.ensureSite(LoginType.ATTENDANCE, userInitiated = userInitiated, silent = true)
                    ?.let(::AppAttendanceSource)
            }
        }
    }
}
