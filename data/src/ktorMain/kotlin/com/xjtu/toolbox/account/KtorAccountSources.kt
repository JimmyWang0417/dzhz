package com.xjtu.toolbox.account

import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceApi
import com.xjtu.toolbox.attendance.AttendanceLogin
import com.xjtu.toolbox.attendance.AttendanceOwner
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.RecordingAttendanceSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CampusSession
import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteCall
import com.xjtu.toolbox.auth.SiteChannel
import com.xjtu.toolbox.auth.SiteReply
import com.xjtu.toolbox.auth.alternateSchedules
import com.xjtu.toolbox.auth.channel
import com.xjtu.toolbox.auth.classroomChannel
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.CampusCardApi
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CampusCardStore
import com.xjtu.toolbox.card.CardInfo
import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.coupon.CouponApi
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.degree.AppDegreeSource
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.degree.collectDegreeCurrentCourses
import com.xjtu.toolbox.dzpz.TranscriptApi
import com.xjtu.toolbox.dzpz.TranscriptSource
import com.xjtu.toolbox.emptyroom.AppEmptyRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.emptyroom.MemoryRoomStore
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.jiaocai.AppJiaocaiSource
import com.xjtu.toolbox.jiaocai.JiaocaiSource
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageDisk
import com.xjtu.toolbox.jiaocai1.Jiaocai1Source
import com.xjtu.toolbox.judge.JudgeSource
import com.xjtu.toolbox.judge.QmsJudgeSource
import com.xjtu.toolbox.judge.QmsQuestionnaire
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.jwapp.JwappApi
import com.xjtu.toolbox.jwapp.TermScore
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsNotification
import com.xjtu.toolbox.lms.LmsTodo
import com.xjtu.toolbox.notification.CampusWatch
import com.xjtu.toolbox.pay.PaymentCodeApi
import com.xjtu.toolbox.pay.PaymentCodeSource
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.studentInfoDoc
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.CourseLinkAccess
import com.xjtu.toolbox.schedule.CourseLinkCache
import com.xjtu.toolbox.schedule.CourseLinks
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.MobileScheduleRouter
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleChangesMissing
import com.xjtu.toolbox.schedule.SchoolCourseSource
import com.xjtu.toolbox.schedule.ServedSchedule
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivitySource
import com.xjtu.toolbox.ss.SsProfileApi
import com.xjtu.toolbox.venue.AppVenueSource
import com.xjtu.toolbox.venue.VenueSource
import kotlinx.coroutines.CancellationException

private const val FACE_CHECK_IN_STUDENT_URL = "https://${AttendanceLogin.UNDERGRAD_HOST}/studenth5/student/home"

internal fun KtorAccounts.siteChannel(
    epoch: Long,
    type: LoginType,
    interactive: Boolean = true,
): SiteChannel = AccountSiteChannel(this, epoch, type, interactive)

internal fun KtorAccounts.classroomSiteChannel(
    epoch: Long,
    interactive: Boolean = true,
): SiteChannel = object : SiteChannel {
    override val siteName: String get() = "智慧教室" // l10n-ignore
    override val loginEpoch: Long
        get() = state.value.active?.accountId?.let { sessionFor(epoch, it)?.classroomChannel(interactive)?.loginEpoch } ?: -1L
    override fun token(name: String): String? =
        state.value.active?.accountId?.let { sessionFor(epoch, it)?.classroomChannel(interactive)?.token(name) }
    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) {
        withAccount(epoch) { it.classroomChannel(interactive).ensureLogin(force, staleEpoch, userInitiated, silent) }
    }
    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
        withAccount(epoch) { it.classroomChannel(interactive).send(request, call, method, followRedirects) }
    override suspend fun image(url: String, referer: String?): ByteArray? =
        withAccount(epoch) { it.classroomChannel(interactive).image(url, referer) }
}

private class AccountSiteChannel(
    private val accounts: KtorAccounts,
    private val epoch: Long,
    private val type: LoginType,
    private val interactive: Boolean,
) : SiteChannel {
    private fun currentChannel(): SiteChannel? =
        accounts.state.value.active?.accountId?.let { accounts.sessionFor(epoch, it)?.channel(type, interactive) }

    override val siteName: String get() = type.label
    override val loginEpoch: Long get() = currentChannel()?.loginEpoch ?: -1L
    override fun token(name: String): String? = currentChannel()?.token(name)

    override suspend fun ensureLogin(force: Boolean, staleEpoch: Long, userInitiated: Boolean, silent: Boolean) {
        accounts.withAccount(epoch) { it.channel(type, interactive).ensureLogin(force, staleEpoch, userInitiated, silent) }
    }

    override suspend fun send(request: CasRequest, call: SiteCall, method: String?, followRedirects: Boolean): SiteReply =
        accounts.withAccount(epoch) { it.channel(type, interactive).send(request, call, method, followRedirects) }

    override suspend fun image(url: String, referer: String?): ByteArray? =
        accounts.withAccount(epoch) { it.channel(type, interactive).image(url, referer) }
}

internal fun KtorAccounts.timetable(epoch: Long, interactive: Boolean): JwxtScheduleSource =
    JwxtScheduleApi(siteChannel(epoch, LoginType.JWXT, interactive))

internal suspend fun KtorAccounts.fetchSchedule(
    epoch: Long,
    source: JwxtScheduleSource,
    term: String,
    userInitiated: Boolean,
    isCurrent: () -> Boolean,
): ServedSchedule = withAccount(epoch) { owner ->
    MobileScheduleRouter.fetch(source, term, owner.alternateSchedules(), userInitiated, isCurrent)
}

internal fun KtorAccounts.scores(
    epoch: Long,
    accountId: String,
    interactive: Boolean = true,
    preciseInteractive: Boolean = false,
): AppJwappScoreSource {
    val teaching = siteChannel(epoch, LoginType.JWXT, interactive = preciseInteractive)
    return AppJwappScoreSource(
        jwapp = { siteChannel(epoch, LoginType.JWAPP, interactive) },
        openJwxt = { teaching },
        studentId = { accountId },
    )
}

internal fun KtorAccounts.degree(
    epoch: Long,
    source: JwxtScheduleSource,
    cache: ScheduleCacheStore,
    interactive: Boolean = true,
): DegreeSource = AppDegreeSource(
    openJwxt = { siteChannel(epoch, LoginType.JWXT, interactive) },
    openJwapp = { siteChannel(epoch, LoginType.JWAPP, interactive) },
    currentCourses = {
        collectDegreeCurrentCourses(
            currentTerm = { ScheduleCache.readCurrentTerm(cache) },
            loadCourses = { term ->
                val code = term ?: ScheduleCache.readCurrentTerm(cache)
                    ?: source.currentTerm().also {
                        if (AccountContext.switchEpoch == epoch) ScheduleCache.writeCurrentTerm(cache, it)
                    }
                ScheduleCache.readCourses(cache, code, rememberCourseNames = false) ?: run {
                    val courses: List<CourseItem> = try {
                        source.schedule(code).courses
                    } catch (e: ScheduleChangesMissing) {
                        e.courses
                    }
                    if (AccountContext.switchEpoch == epoch) ScheduleCache.writeRawCourses(cache, code, courses)
                    courses
                }
            },
        )
    },
)

internal fun KtorAccounts.schoolCourses(epoch: Long, interactive: Boolean = true): SchoolCourseSource =
    AppSchoolCourseSource(siteChannel(epoch, LoginType.JWXT, interactive))

internal fun KtorAccounts.transcript(epoch: Long): TranscriptSource =
    TranscriptApi(siteChannel(epoch, LoginType.DZPZ))

internal fun KtorAccounts.judge(epoch: Long, interactive: Boolean = true): JudgeSource<QmsQuestionnaire> =
    QmsJudgeSource(siteChannel(epoch, LoginType.QMS, interactive))

internal fun KtorAccounts.attendanceSite(epoch: Long, interactive: Boolean = true): SiteChannel =
    siteChannel(epoch, LoginType.ATTENDANCE, interactive)

internal fun CampusSession.attendanceSite(interactive: Boolean = true): SiteChannel =
    channel(LoginType.ATTENDANCE, interactive)

internal fun KtorAccounts.attendance(
    epoch: Long,
    accountId: String,
    onChanged: () -> Unit = {},
): AttendanceSource = RecordingAttendanceSource(
    AppAttendanceSource(siteChannel(epoch, LoginType.ATTENDANCE)),
    identity = {
        if (!ownsSession(epoch, accountId)) throw CancellationException("账号已切换") // l10n-ignore
        AttendanceOwner(accountId, state.value.active?.accountType == AccountType.POSTGRADUATE)
    },
    onChanged = onChanged,
    publishIfCurrent = { publish -> withIdentityLock { if (ownsSession(epoch, accountId)) publish() } },
)

internal fun KtorAccounts.checkins(epoch: Long, interactive: Boolean = true): IclassfaceSource =
    AppIclassfaceSource(siteChannel(epoch, LoginType.ICLASSFACE, interactive))

internal fun KtorAccounts.campusCard(
    epoch: Long,
    store: CampusCardStore,
    interactive: Boolean = true,
): CampusCardSource = AppCampusCardSource(siteChannel(epoch, LoginType.CAMPUS_CARD, interactive), store)

internal fun KtorAccounts.paymentCode(epoch: Long, interactive: Boolean = true): PaymentCodeSource =
    PaymentCodeApi(siteChannel(epoch, LoginType.CAMPUS_CARD, interactive))

internal fun KtorAccounts.coupons(epoch: Long, interactive: Boolean = true): CouponSource =
    CouponApi(siteChannel(epoch, LoginType.COUPON, interactive))

internal fun KtorAccounts.venues(epoch: Long): VenueSource =
    AppVenueSource(siteChannel(epoch, LoginType.VENUE))

internal fun KtorAccounts.activitySite(epoch: Long): SsActivitySource =
    SsActivityApi(siteChannel(epoch, LoginType.SS))

internal fun KtorAccounts.textbooks(epoch: Long): JiaocaiSource =
    AppJiaocaiSource(siteChannel(epoch, LoginType.JIAOCAI))

internal fun KtorAccounts.textbookLibrary(epoch: Long, disk: Jiaocai1PageDisk): Jiaocai1Source =
    AppJiaocai1Source(siteChannel(epoch, LoginType.JIAOCAI), disk)

internal fun KtorAccounts.courseLinks(epoch: Long, accountId: String): CourseLinkAccess {
    val cache = CourseLinkCache(accountId, { ownsSession(epoch, accountId) }) { publish ->
        withIdentityLock { if (ownsSession(epoch, accountId)) publish() }
    }
    return CourseLinks(
        cache = { cache },
        postgraduate = { state.value.active?.accountType == AccountType.POSTGRADUATE },
        open = { type, _ -> if (canRefreshSilently(epoch, accountId)) siteChannel(epoch, type, interactive = false) else null },
    )
}

internal fun KtorAccounts.emptyRooms(
    epoch: Long,
    publicRooms: EmptyRoomSource,
    interactive: Boolean = true,
): EmptyRoomSource = AppEmptyRoomSource(
    timetable = publicRooms,
    store = MemoryRoomStore(),
    openLive = { classroomSiteChannel(epoch, interactive) },
    openJwxt = { siteChannel(epoch, LoginType.JWXT, interactive) },
)

internal suspend fun CampusSession.studentInfo(interactive: Boolean = false): StudentInfoDoc? =
    studentInfoDoc(SsProfileApi(channel(LoginType.SS, interactive = interactive)).load(SsProfileApi.Part.entries))

internal suspend fun KtorAccounts.studentInfo(epoch: Long): StudentInfoDoc? =
    withAccount(epoch) { it.studentInfo() }

internal fun KtorAccounts.faceCheckInBrowserHandoff(
    epoch: Long,
    accountId: String,
    destination: String,
): BrowserSessionHandoff? {
    if (destination != FACE_CHECK_IN_STUDENT_URL) return null
    fun isCurrent() =
        ownsSession(epoch, accountId) && AccountContext.activeAccountType == AccountType.UNDERGRADUATE
    if (!isCurrent()) return null
    return BrowserSessionHandoff(destination, ::isCurrent) {
        withAccount(epoch) { owner ->
            if (!isCurrent() || owner.account.accountId != accountId) return@withAccount emptyList()
            owner.browserCookieInstalls(destination, BrowserLoginScope.FACE_CHECK_IN)
        }
    }
}

internal suspend fun KtorAccounts.loginFromProfile(user: String, password: String, type: AccountType) =
    login(user, password, type)

internal fun CampusSession.cachedOnCampusForPlugin(): Boolean? = cachedOnCampus()

internal fun CampusSession.reminderTimetable(): JwxtScheduleSource =
    JwxtScheduleApi(channel(LoginType.JWXT, interactive = false))

internal suspend fun CampusSession.readReminderSchedule(
    owner: String,
    source: JwxtScheduleSource,
    term: String,
): ServedSchedule = MobileScheduleRouter.fetch(
    source, term, alternateSchedules(allowPrompt = false),
    userInitiated = false, isCurrent = { false }, readOnlyOwner = owner,
)

internal suspend fun CampusSession.reminderLmsTodos(): List<LmsTodo> =
    LmsApi(channel(LoginType.LMS, interactive = false)).getTodos()

internal suspend fun CampusSession.reminderLmsNotifications(offset: Int, enabled: () -> Boolean): List<LmsNotification> =
    LmsApi(channel(LoginType.LMS, interactive = false)).getNotifications(offset, enabled = enabled)

internal suspend fun CampusSession.reminderCompletedHomework(courseId: Int): Set<Int> =
    LmsApi(channel(LoginType.LMS, interactive = false)).completedHomework(courseId)

internal suspend fun CampusSession.reminderGrades(): List<TermScore> =
    JwappApi(channel(LoginType.JWAPP, interactive = false)).getGrade()

internal suspend fun CampusSession.reminderBalance(): Pair<CardInfo, List<Transaction>> {
    val api = CampusCardApi(channel(LoginType.CAMPUS_CARD, interactive = false))
    return api.getCardInfo() to api.getTransactions(page = 1, pageSize = CampusWatch.BALANCE_SAMPLE_SIZE).second
}
