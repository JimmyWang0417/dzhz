package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsCourseSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * 课程详情里的考勤与思源学堂入口，各端共用；匹配与保存规则见 [CourseLinkCache]。
 *
 * @param cache 跟着账号走，换账号后要给新的一份。
 * @param open 静默登好站点，不弹验证码；此刻不该去登的返回 null。
 */
internal class CourseLinks(
    private val cache: () -> CourseLinkCache,
    private val postgraduate: () -> Boolean,
    private val open: suspend (type: LoginType, userInitiated: Boolean) -> SiteChannel?,
) : CourseLinkAccess {
    override suspend fun attendanceMarks(
        termCode: String,
        finishedTerms: Collection<String>,
        userInitiated: Boolean,
    ): AttendanceMarks? = withContext(Dispatchers.IO) {
        cache().attendance(postgraduate(), termCode, sealedTerm = termCode in finishedTerms, storageEnabled = { true }) {
            open(LoginType.ATTENDANCE, userInitiated)?.let(::AppAttendanceSource)
        }
    }

    override suspend fun lmsCourseFor(course: CourseItem): LmsCourseSummary? = withContext(Dispatchers.IO) {
        cache().lms(course) { open(LoginType.LMS, false)?.let { LmsApi(it).getMyCourses() } }
    }

    /** 回放只是附带的入口，登不上就不显示。 */
    override suspend fun lessonReplayFor(session: LessonSession): LessonReplayLink? =
        withContext(Dispatchers.IO + SilentReAuth()) {
            val held = cache()
            val site = try {
                open(LoginType.LMS, false)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: return@withContext null
            val api = LmsApi(site)
            held.replay(session, api::getMyCourses, api::getCourseActivities, api::getLessonMetadata) { lesson ->
                hasLessonReplay(lesson, api::getActivityDetail)
            }
        }
}
