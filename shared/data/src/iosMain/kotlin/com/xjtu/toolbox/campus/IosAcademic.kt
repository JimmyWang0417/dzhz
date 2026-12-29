package com.xjtu.toolbox.campus

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.attendanceSite
import com.xjtu.toolbox.account.KtorScores
import com.xjtu.toolbox.account.degree
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.fitnessScoreBody
import com.xjtu.toolbox.auth.requestLms
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.dzpz.TranscriptSource
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.fitness.FitnessScoreSource
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.judge.JudgeSource
import com.xjtu.toolbox.judge.QmsQuestionnaire
import com.xjtu.toolbox.judge.judge
import com.xjtu.toolbox.jwapp.JwappScoreSource
import com.xjtu.toolbox.jwapp.JwxtScoreSupplement
import com.xjtu.toolbox.lms.LMS_MY_COURSES_PATH
import com.xjtu.toolbox.lms.LMS_SITE_URL
import com.xjtu.toolbox.lms.LmsCourseSummary
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.parseLmsCourses
import com.xjtu.toolbox.lms.parseLmsResponse
import com.xjtu.toolbox.notification.reminderLmsTodos
import com.xjtu.toolbox.schedule.AppSchoolCourseSourceCore
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.HolidayCalendar
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.schedule.JwxtScheduleCore
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.JwxtTransport
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.SchoolCourseApiCore
import com.xjtu.toolbox.schedule.SchoolCourseSource
import com.xjtu.toolbox.schedule.ServedSchedule
import com.xjtu.toolbox.schedule.courseLinks
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.sync.withLock
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlin.time.Clock

// ── 课表 ──

/**
 * 教务的课表、考试、学期、教材。[interactive] 为 false 时撞上短信验证直接抛错，不弹窗也不发短信。
 *
 * 教务会话放久了会过期，而它的查询全是 POST，会话层不敢替人重发。这里都是只读查询，过期就重登一次再查；
 * 重登失败抛的不是 [AuthExpiredException]，不会再来第二次。
 */
fun IosCampusSession.timetable(interactive: Boolean): JwxtScheduleSource =
    JwxtScheduleCore(transport = teachingTransport(interactive))

private fun IosCampusSession.teachingTransport(interactive: Boolean) = JwxtTransport { url, form, headers ->
    val request = CasRequest(url, headers, form)
    try {
        call { it.requestJwxt(request, interactive) }
    } catch (_: AuthExpiredException) {
        call { it.requestJwxt(request, interactive) }
    }
}

/** 登上教务；已经登着就直接返回。 */
suspend fun IosCampusSession.openTeaching(interactive: Boolean) = call { it.loginSite(LoginType.JWXT, interactive) }

/** 用户点「重试」：扔掉旧的教务会话重登一次。 */
suspend fun IosCampusSession.reopenTeaching(interactive: Boolean) = call { owner ->
    owner.inSession {
        owner.lock.withLock { owner.removeSite(LoginType.JWXT) }
        owner.loginSite(LoginType.JWXT, interactive)
    }
}

fun IosCampusSession.scheduleChanges(termCode: String) =
    com.xjtu.toolbox.schedule.MobileScheduleRouter.changeEvents(termCode, accountId)

/** 按用户在设置里选的来源取整学期课表。 */
suspend fun IosCampusSession.fetchSchedule(
    source: JwxtScheduleSource,
    termCode: String,
    userInitiated: Boolean,
): ServedSchedule = accounts.fetchSchedule(epoch, source, termCode, userInitiated, this::isCurrent)

/** 课程详情里的思源学堂入口与考勤。都在后台静默取，不为它弹验证码。 */
fun IosCampusSession.courseLinks(): CourseLinkAccess = campus.courseLinks(
    accountId = accountId,
    accountType = accountType,
    // 只用得到「我的课程」，换成静默的那一路
    lms = object : LmsSource by lms() {
        override suspend fun myCourses(): List<LmsCourseSummary> = silentLmsCourses()
    },
    isCurrent = this::isCurrent,
    canRefreshSilently = this::canRefreshSilently,
    withIdentityLock = { block -> accounts.withIdentityLock(block) },
)

private suspend fun IosCampusSession.silentLmsCourses(): List<LmsCourseSummary> {
    val body = call { it.requestLms("$LMS_SITE_URL/$LMS_MY_COURSES_PATH", body = "", interactive = false) }
    val root = parseLmsResponse(
        body,
        expired = { throw AuthExpiredException(LoginType.LMS.label) },
        invalid = { throw IOException(it) },
    )
    return parseLmsCourses(root) { throw IOException(it) }
}

/**
 * 静默拉一次学堂待办，与本机旧记录合并后存下。[publish] 收合并后的结果，与落盘在同一把锁里，换了账号就不执行。
 * 失败抛错，旧记录不动。
 */
suspend fun IosCampusSession.refreshLmsDue(publish: (List<LmsDue>) -> Unit) {
    val todos = call { it.reminderLmsTodos() }
    publishIfCurrent {
        val merged = LmsDeadlineCache.merge(todos, LmsDeadlineCache.load(accountId), Clock.System.now())
        LmsDeadlineCache.save(merged, accountId)?.let(publish)
    }
}

/** 全国节假日，公开数据。 */
fun iosHolidays(): HolidaySource = HolidayCalendar { url -> IosPublicHttp.text(url) }

/** 每日更新的全校教室表，查座位数用。当天的数据留在实例里，请只建一份。 */
fun iosRoomTable(): EmptyRoomSource = publicRoomSource(IosPublicHttp.client)

// ── 成绩、方案、全校课表 ──

/** 成绩页的两路上游，背后是同一份会话。 */
class IosScores internal constructor(val source: JwappScoreSource, val supplement: JwxtScoreSupplement)

/** 移动教务的成绩，外加教务的精确分。精确分只是补充，不为它单独弹验证码。 */
fun IosCampusSession.scores(interactive: Boolean = true): IosScores =
    KtorScores(campus, interactive = interactive, preciseInteractive = false).let { IosScores(it, it) }

fun IosCampusSession.degreeProgress(cache: ScheduleCacheStore, interactive: Boolean = true): DegreeSource {
    val teaching = timetable(interactive = false)
    return campus.degree(
        source = teaching,
        cache = cache,
        isCurrent = this::isCurrent,
        fetchSchedule = { term -> teaching.schedule(term) },
        interactive = interactive,
    )
}

fun IosCampusSession.schoolCourses(interactive: Boolean = true): SchoolCourseSource =
    AppSchoolCourseSourceCore(SchoolCourseApiCore(teachingTransport(interactive).courses()))

/** 电子成绩单。 */
fun IosCampusSession.transcripts(): TranscriptSource = accounts.transcript(epoch)

/** 本科评教。提交不会自动重发。 */
fun IosCampusSession.undergraduateJudge(): JudgeSource<QmsQuestionnaire> = campus.judge()

// ── 考勤、体测 ──

/** 考勤页的取数。查到的流水按账号存在本机，课表角标读同一份；[onChanged] 在存下之后调用。 */
fun IosCampusSession.attendanceRecords(onChanged: () -> Unit): AttendanceSource = campus.attendance(
    accountId = accountId,
    postgraduate = accountType == AccountType.POSTGRADUATE,
    isCurrent = this::isCurrent,
    onChanged = onChanged,
    publishIfCurrent = this::publishIfCurrent,
)

/** 考勤的原始接口，静默：学期手账按学期取整段流水用。 */
fun IosCampusSession.attendanceApi(): AttendanceApi = AttendanceApi(attendanceSite(campus, interactive = false))

/** 快速考勤的刷脸流水。 */
fun IosCampusSession.faceCheckins(interactive: Boolean = true): IclassfaceSource = accounts.checkins(epoch, interactive)

/** 体测成绩。 */
fun IosCampusSession.fitnessScores(interactive: Boolean = true): FitnessSource =
    FitnessScoreSource { path, fields, legacy -> call { it.fitnessScoreBody(path, fields, legacy, interactive) } }

// ── 校历 ──

/** 学校公开的校历，不用登录。 */
fun iosSchoolCalendar(): SchoolCalendarSource = SchoolCalendarSourceCore { url -> IosPublicHttp.text(url) }

private const val CALENDAR_FILE_LIMIT = 8L * 1024 * 1024

/** 教务处的校历页与原图。[referer] 取图时要带上所在的页面。 */
suspend fun schoolCalendarBytes(url: String, referer: String? = null): ByteArray =
    IosPublicHttp.client.prepareGet(url) {
        referer?.let { header(HttpHeaders.Referrer, it) }
        // 原图有几兆，校外网络下二十秒不一定够
        timeout { requestTimeoutMillis = 60_000 }
    }.execute { response ->
        if (response.status.value != 200) throw CampusHttpError(response.status.value)
        val bytes = response.bodyAsChannel().readRemaining(CALENDAR_FILE_LIMIT + 1).readByteArray()
        if (bytes.isEmpty() || bytes.size > CALENDAR_FILE_LIMIT) throw IOException(SharedDataStrings.current.commonDataEmptyOrTooLarge)
        bytes
    }
