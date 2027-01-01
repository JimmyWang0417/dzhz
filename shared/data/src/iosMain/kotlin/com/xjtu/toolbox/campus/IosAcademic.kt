package com.xjtu.toolbox.campus

import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.attendance.RecordingAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceOwner
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.judge.QmsJudgeSource
import com.xjtu.toolbox.dzpz.TranscriptApi
import com.xjtu.toolbox.degree.collectDegreeCurrentCourses
import com.xjtu.toolbox.degree.AppDegreeSource
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleChangesMissing
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.auth.alternateSchedules
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusHttpError
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.fitnessScoreBody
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
import com.xjtu.toolbox.jwapp.JwappScoreSource
import com.xjtu.toolbox.jwapp.JwxtScoreSupplement
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.HolidayCalendar
import com.xjtu.toolbox.schedule.HolidaySource
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.SchoolCourseSource
import com.xjtu.toolbox.schedule.ServedSchedule
import com.xjtu.toolbox.schedule.CourseLinkCache
import com.xjtu.toolbox.schedule.CourseLinks
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.utils.io.readRemaining
import kotlinx.io.IOException
import kotlinx.io.readByteArray
import kotlin.time.Clock

// ── 课表 ──

/**
 * 教务的课表、考试、学期、教材。[interactive] 为 false 时撞上短信验证直接抛错，不弹窗也不发短信。
 *
 * 教务会话放久了会过期，过期时会话层重登一次再查。
 */
fun IosCampusSession.timetable(interactive: Boolean): JwxtScheduleSource =
    JwxtScheduleApi(campus.channel(LoginType.JWXT, interactive))

/** 登上教务；已经登着就直接返回。 */
suspend fun IosCampusSession.openTeaching(interactive: Boolean) = call { it.loginSite(LoginType.JWXT, interactive) }

/** 用户点「重试」：扔掉旧的教务会话重登一次。 */
suspend fun IosCampusSession.reopenTeaching(interactive: Boolean) = call { owner ->
    owner.invalidateSite(LoginType.JWXT)
    owner.loginSite(LoginType.JWXT, interactive)
}

fun IosCampusSession.scheduleChanges(termCode: String) =
    com.xjtu.toolbox.schedule.MobileScheduleRouter.changeEvents(termCode, accountId)

/** 按用户在设置里选的来源取整学期课表。 */
suspend fun IosCampusSession.fetchSchedule(
    source: JwxtScheduleSource,
    termCode: String,
    userInitiated: Boolean,
): ServedSchedule = MobileScheduleRouter.fetch(source, termCode, campus.alternateSchedules(), userInitiated, this::isCurrent)

/** 课程详情里的思源学堂入口与考勤。都在后台静默取，不为它弹验证码。 */
fun IosCampusSession.courseLinks(): CourseLinkAccess {
    val cache = CourseLinkCache(accountId, ::isCurrent) { publish -> publishIfCurrent(publish) }
    return CourseLinks(
        cache = { cache },
        postgraduate = { accountType == AccountType.POSTGRADUATE },
        open = { type, _ -> if (canRefreshSilently()) campus.channel(type, interactive = false) else null },
    )
}

/**
 * 静默拉一次学堂待办，与本机旧记录合并后存下。[publish] 收合并后的结果，与落盘在同一把锁里，换了账号就不执行。
 * 失败抛错，旧记录不动。
 */
suspend fun IosCampusSession.refreshLmsDue(publish: (List<LmsDue>) -> Unit) {
    val todos = call { LmsApi(it.channel(LoginType.LMS, interactive = false)).getTodos() }
    publishIfCurrent {
        val merged = LmsDeadlineCache.merge(todos, LmsDeadlineCache.load(accountId), Clock.System.now())
        LmsDeadlineCache.save(merged, accountId)?.let(publish)
    }
}

/** 全国节假日，公开数据。取到的留在实例里，日程和校车共用这一份。 */
val iosHolidays: HolidaySource by lazy { HolidayCalendar { url -> IosPublicHttp.text(url) } }

/** 每日更新的全校教室表，查座位数用。当天的数据留在实例里，请只建一份。 */
fun iosRoomTable(): EmptyRoomSource = publicRoomSource(IosPublicHttp.client)

// ── 成绩、方案、全校课表 ──

/** 成绩页的两路上游，背后是同一份会话。 */
class IosScores internal constructor(val source: JwappScoreSource, val supplement: JwxtScoreSupplement)

/** 移动教务的成绩，外加教务的精确分。精确分只是补充，不为它单独弹验证码。 */
fun IosCampusSession.scores(interactive: Boolean = true): IosScores {
    val teaching = campus.channel(LoginType.JWXT, interactive = false) // 反复用同一份，成绩应用首页不必每次预热
    return AppJwappScoreSource(
        jwapp = { campus.channel(LoginType.JWAPP, interactive) },
        openJwxt = { teaching },
        studentId = { accountId },
    ).let { IosScores(it, it) }
}

fun IosCampusSession.degreeProgress(cache: ScheduleCacheStore, interactive: Boolean = true): DegreeSource {
    val teaching = timetable(interactive = false)
    return AppDegreeSource(
        openJwxt = { campus.channel(LoginType.JWXT, interactive) },
        openJwapp = { campus.channel(LoginType.JWAPP, interactive) },
        currentCourses = {
            collectDegreeCurrentCourses(
                currentTerm = { ScheduleCache.readCurrentTerm(cache) },
                loadCourses = { term -> degreeCourses(teaching, cache, term) },
            )
        },
    )
}

/** 某学期的教务课表：先看本机存的，没有再取，取到顺手存下。 */
private suspend fun IosCampusSession.degreeCourses(
    teaching: JwxtScheduleSource, cache: ScheduleCacheStore, term: String?,
): List<CourseItem> {
    val code = term ?: ScheduleCache.readCurrentTerm(cache)
        ?: teaching.currentTerm().also { if (isCurrent()) ScheduleCache.writeCurrentTerm(cache, it) }
    ScheduleCache.readCourses(cache, code, rememberCourseNames = false)?.let { return it }
    val courses = try {
        teaching.schedule(code).courses
    } catch (e: ScheduleChangesMissing) {
        e.courses
    }
    if (isCurrent()) ScheduleCache.writeRawCourses(cache, code, courses)
    return courses
}

fun IosCampusSession.schoolCourses(interactive: Boolean = true): SchoolCourseSource =
    AppSchoolCourseSource(campus.channel(LoginType.JWXT, interactive))

/** 电子成绩单。 */
fun IosCampusSession.transcripts(): TranscriptSource = TranscriptApi(campus.channel(LoginType.DZPZ))

/** 本科评教。登录失效时提交不重发。 */
fun IosCampusSession.undergraduateJudge(): JudgeSource<QmsQuestionnaire> = QmsJudgeSource(campus.channel(LoginType.QMS))

// ── 考勤、体测 ──

/** 考勤页的取数。查到的流水按账号存在本机，课表角标读同一份；[onChanged] 在存下之后调用。 */
fun IosCampusSession.attendanceRecords(onChanged: () -> Unit): AttendanceSource = RecordingAttendanceSource(
    AppAttendanceSource(campus.channel(LoginType.ATTENDANCE)),
    identity = {
        if (!isCurrent()) throw CancellationException(SharedDataStrings.current.commonAccountSwitched)
        AttendanceOwner(accountId, accountType == AccountType.POSTGRADUATE)
    },
    onChanged = onChanged,
    publishIfCurrent = this::publishIfCurrent,
)

/** 考勤的原始接口，静默：学期手账按学期取整段流水用。 */
fun IosCampusSession.attendanceApi(): AttendanceApi = AttendanceApi(campus.channel(LoginType.ATTENDANCE, interactive = false))

/** 快速考勤的刷脸流水。 */
fun IosCampusSession.faceCheckins(interactive: Boolean = true): IclassfaceSource = AppIclassfaceSource(campus.channel(LoginType.ICLASSFACE, interactive))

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
