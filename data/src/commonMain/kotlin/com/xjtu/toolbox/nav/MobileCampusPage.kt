package com.xjtu.toolbox.nav

import androidx.compose.runtime.Composable
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.library.LibrarySource
import com.xjtu.toolbox.library.MobileLibrary
import com.xjtu.toolbox.library.MobileLibraryPage
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import com.xjtu.toolbox.inbox.InboxSource
import com.xjtu.toolbox.main.MobileInboxPage
import com.xjtu.toolbox.main.inboxTermStart
import androidx.compose.ui.Modifier
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.judge.MobileJudgeScreen
import com.xjtu.toolbox.judge.QmsJudgeSource
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.ss.SsActivityScreen
import com.xjtu.toolbox.ss.SsActivitySite
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.bus.BusSource
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.calendar.SchoolCalendarSource
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.CouponEntryStat
import com.xjtu.toolbox.card.MealReportExport
import io.github.dzhz.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.degree.DegreeScreen
import com.xjtu.toolbox.degree.DegreeSource
import com.xjtu.toolbox.dzpz.TranscriptSaveSink
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.dzpz.TranscriptSource
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.iclassface.IclassfaceSource
import com.xjtu.toolbox.jwapp.JwappScoreCache
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.jwapp.JwappScoreSource
import com.xjtu.toolbox.jwapp.JwxtPreciseScores
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.emptyroom.EmptyRoomSource
import com.xjtu.toolbox.faculty.FacultyMember
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.faculty.FacultySource
import com.xjtu.toolbox.notification.NoticeSource
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.profile.DeviceVerificationResult
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentInfoContent
import com.xjtu.toolbox.qrlogin.QrCamera
import com.xjtu.toolbox.social.MatchHost
import com.xjtu.toolbox.social.MatchScanOutcome
import com.xjtu.toolbox.social.MobileMatchScreen
import com.xjtu.toolbox.profile.CertificatesScreen
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.schedule.SchoolCourseSource
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.tips.TipsScreen
import com.xjtu.toolbox.bulletin.BulletinHistorySource
import com.xjtu.toolbox.venue.MobileVenuePage
import com.xjtu.toolbox.venue.VenueSource
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.webvpn.WebVpnDenied
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.yellowpage.YellowPageSource

class MobileStudent(
    val accountId: String,
    val epoch: Long,
    val cachedProfile: () -> HelloProfile?,
    val refreshProfile: suspend () -> HelloProfile?,
    val cache: ScheduleCacheStore?,
    val fetch: suspend () -> StudentInfoDoc?,
    val verify: suspend (String, String) -> DeviceVerificationResult,
    val isCurrent: () -> Boolean,
)

class MobileMatch(
    val host: MatchHost,
    val epoch: Long,
    val camera: QrCamera,
    val isCurrent: () -> Boolean,
    val pickCodeFromImage: suspend () -> MatchScanOutcome,
)

class MobileInbox(
    val source: InboxSource,
    val account: String?,
    val cache: () -> ScheduleCacheStore?,
    val revision: Any? = null,
    val isCurrent: () -> Boolean = { true },
)

class MobileCard(
    val source: CampusCardSource,
    val couponStat: suspend () -> CouponEntryStat?,
    val export: MealReportExport? = null,
    val cacheUpdated: () -> Unit = {},
    val balanceChanged: () -> Unit = {},
    val cachedBalance: Double? = null,
)

class MobileJudge(
    val source: QmsJudgeSource,
    val account: String?,
    val cache: ScheduleCacheStore,
    val publishIfCurrent: (() -> Unit) -> Unit,
)

class MobileScores(
    val source: JwappScoreSource?,
    val precise: JwxtPreciseScores?,
    val cache: JwappScoreCache?,
    val demo: Boolean = false,
)

class MobileFaculty(val source: FacultySource, val photo: @Composable (FacultyMember, Modifier) -> Unit)

/** Both phone hosts supply lazy sources. Only the visible destination acquires its dependencies. */
enum class MobileCampusPage(val route: AppRoute) {
    ROOMS(AppRoute.EmptyRoom), NOTICES(AppRoute.Notification), BUS(AppRoute.CampusBus),
    DIRECTORY(AppRoute.YellowPage), FACULTY(AppRoute.Faculty),
    COURSES(AppRoute.SchoolCourse), CALENDAR(AppRoute.SchoolCalendar),
    STUDENT(AppRoute.StudentInfo), MATCH(AppRoute.Match),
    LIBRARY(AppRoute.Library), CARD(AppRoute.CampusCard), INBOX(AppRoute.Inbox),
    ATTENDANCE(AppRoute.Attendance), JUDGE(AppRoute.Judge), ACTIVITIES(AppRoute.SsActivity),
    CHECKINS(AppRoute.Iclassface), VENUE(AppRoute.Venue),
    SCORES(AppRoute.JwappScore), TRANSCRIPT(AppRoute.Transcript),
    DEGREE(AppRoute.DegreeProgress), COUPON(AppRoute.Coupon),
    CERTIFICATES(AppRoute.Certificates), TIPS(AppRoute.Tips), VPN(AppRoute.WebVpnConverter);

    companion object {
        val pages = entries.associateBy { it.route }
    }

    @Composable
    fun Content(
        onBack: () -> Unit,
        onNavigate: (AppRoute) -> Unit,
        onAskAgent: (AgentForward) -> Unit,
        accountType: @Composable () -> AccountType?,
        rooms: @Composable () -> EmptyRoomSource,
        notices: @Composable () -> NoticeSource,
        bus: () -> BusSource,
        directory: @Composable () -> YellowPageSource,
        faculty: @Composable () -> MobileFaculty,
        courses: @Composable () -> SchoolCourseSource?,
        calendar: @Composable () -> SchoolCalendarSource,
        calendarImage: (@Composable (String?) -> Unit)?,
        certificateAccount: () -> AccountType,
        attendance: @Composable () -> AttendanceSource?,
        onOpenFaceCheckIn: (() -> Unit)? = null,
        student: @Composable () -> MobileStudent,
        match: @Composable () -> MobileMatch,
        inbox: @Composable () -> MobileInbox,
        library: @Composable (@Composable (MobileLibrary) -> Unit) -> Unit,
        demoLibrary: (() -> LibrarySource)? = null,
        card: @Composable (@Composable (MobileCard) -> Unit) -> Unit,
        savedState: CreationExtras.() -> SavedStateHandle = { SavedStateHandle() },
        judge: @Composable () -> MobileJudge?,
        activitySite: @Composable () -> SsActivitySite?,
        locate: suspend (Int) -> Pair<Double, Double>?,
        checkins: @Composable () -> IclassfaceSource?,
        venue: @Composable () -> VenueSource?,
        openVenueOrder: (AppRoute.Browser) -> Unit,
        scores: @Composable () -> MobileScores,
        transcript: @Composable () -> TranscriptSource?,
        saveTranscript: @Composable () -> TranscriptSaveSink,
        degree: @Composable () -> DegreeSource?,
        coupon: @Composable () -> CouponSource?,
        couponSummary: @Composable () -> CouponPageSummary,
        openCertificateLink: (AppRoute.Browser) -> Unit,
        openSchoolSession: ((AppRoute.Browser) -> Unit)? = null,
        vpn: WebVpnCodec,
        openVpn: (String) -> Unit,
        tipRoutes: () -> Set<String>? = { null },
        demoOpenUrl: ((String) -> Unit)? = null,
        bulletinHistory: BulletinHistorySource? = null,
        openPublicCertificate: ((String) -> Unit)? = null,
        requestSeatReminder: com.xjtu.toolbox.emptyroom.SeatReminderRequest? = null,
    ) {
        when (this) {
            STUDENT -> {
                val data = student()
                key(data.accountId, data.epoch) {
                    StudentInfoContent(
                        accountId = data.accountId, cachedProfile = data.cachedProfile,
                        refreshProfile = data.refreshProfile, cache = data.cache, fetch = data.fetch,
                        verify = data.verify, isCurrent = data.isCurrent, onBack = onBack,
                    )
                }
            }
            MATCH -> {
                val data = match()
                key(data.host, data.epoch) {
                    MobileMatchScreen(
                        host = data.host, camera = data.camera, onBack = onBack,
                        pickCodeFromImage = data.pickCodeFromImage, isCurrent = data.isCurrent,
                    )
                }
            }
            INBOX -> {
                val data = inbox()
                key(data.account, data.source) {
                    MobileInboxPage(
                        source = data.source,
                        account = data.account,
                        termStart = inboxTermStart(data.account, data.source, data.revision, cache = data.cache),
                        onBack = onBack,
                        open = onNavigate,
                        isCurrent = data.isCurrent,
                    )
                }
            }
            LIBRARY -> if (demoLibrary != null) {
                LibraryScreen(source = demoLibrary(), onBack = onBack, demo = true)
            } else library { binding ->
                key(binding.source) { binding.MobileLibraryPage(onBack) }
            }
            CARD -> card { data ->
                CampusCardScreen(
                    source = data.source,
                    onBack = onBack,
                    glass = LocalGlassStyle.current,
                    onOpenCoupon = { onNavigate(AppRoute.Coupon) },
                    mealReportExport = data.export,
                    onCacheUpdated = data.cacheUpdated,
                    onBalanceChanged = data.balanceChanged,
                    cachedBalance = data.cachedBalance,
                    couponStat = data.couponStat,
                    savedState = savedState,
                )
            }
            ATTENDANCE -> WithSource(attendance(), onBack) { source ->
                AttendanceScreen(source, onBack, onOpenFaceCheckIn = onOpenFaceCheckIn,
                    onOpenIclassface = { onNavigate(AppRoute.Iclassface) },
                    savedState = savedState)
            }
            JUDGE -> WithSource(judge(), onBack) { data ->
                MobileJudgeScreen(data.source, data.account, data.cache, onBack, data.publishIfCurrent)
            }
            ACTIVITIES -> WithSource(activitySite(), onBack) { site ->
                SsActivityScreen(
                    site, onBack, onOpenWeb = { onNavigate(AppRoute.Browser(it)) }, locate = locate,
                    onSchoolSessionLink = { (openSchoolSession ?: onNavigate)(AppRoute.Browser(it)) },
                )
            }
            CHECKINS -> WithSource(checkins(), onBack) { IclassfaceScreen(it, onBack) }
            VENUE -> WithSource(venue(), onBack) { source ->
                MobileVenuePage(source, onBack) { url, then ->
                    openVenueOrder(AppRoute.Browser(url, then))
                }
            }
            SCORES -> {
                val data = scores()
                JwappScoreScreen(
                    source = data.source, onBack = onBack, jwxt = data.precise,
                    cache = data.cache, sampleReport = data.demo,
                    onOpenTranscript = if (data.demo || certificateAccount() == AccountType.UNDERGRADUATE) {
                        { onNavigate(AppRoute.Transcript) }
                    } else null,
                )
            }
            TRANSCRIPT -> WithSource(transcript(), onBack) { source ->
                TranscriptScreen(source, onBack, saveSink = saveTranscript())
            }
            COUPON -> WithSource(coupon(), onBack) { source ->
                CouponScreen(source, onBack, onSummary = couponSummary()::publish)
            }
            DEGREE -> {
                val source = degree()
                if (source != null) DegreeScreen(source, onBack, onAskAgent)
            }
            COURSES -> WithSource(courses(), onBack) { source ->
                SchoolCourseScreen(source, onBack)
            }
            CALENDAR -> SchoolCalendarScreen(calendar(), onBack, calendarImage)
            CERTIFICATES -> CertificatesScreen(
                certificateAccount(), onBack, onOpenExternal = openPublicCertificate.takeIf { demoOpenUrl == null },
            ) { target ->
                openCertificateTarget(target, onNavigate, openSchoolSession, openCertificateLink)
            }
            TIPS -> TipsScreen(onBack, onNavigate, openableRouteIds = tipRoutes(), history = bulletinHistory)
            VPN -> WebVpnConverterScreen(
                codec = vpn, onBack = onBack, onOpenWithWebVpn = openVpn,
                onOpenApply = { onNavigate(AppRoute.Browser(WebVpnDenied.APPLY_URL)) },
            )
            ROOMS -> {
                val settings = remember { SettingsStore() }
                val hints = remember { com.xjtu.toolbox.settings.CampusHints() }
                EmptyRoomScreen(
                    source = rooms(), accountType = accountType(), onBack = onBack,
                    showCdnTip = hints.showRoomTip(settings, demo = demoOpenUrl != null),
                    onCdnTipRead = { settings.hasReadEmptyRoomCdnTip = true },
                    requestSeatReminder = requestSeatReminder,
                )
            }
            NOTICES -> NotificationScreen(
                source = notices(), onBack = onBack,
                onNavigate = { target ->
                    if (demoOpenUrl != null && target is AppRoute.Browser) {
                        target.url.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(demoOpenUrl)
                    } else onNavigate(target)
                },
                preferences = remember(demoOpenUrl != null) {
                    if (demoOpenUrl != null) keyValueStore("notification_sources_demo") else null
                },
                onAskAgent = onAskAgent,
            )
            BUS -> BusScreen(bus(), onBack)
            DIRECTORY -> YellowPageScreen(directory(), onBack)
            FACULTY -> {
                val directory = faculty()
                FacultyScreen(
                    source = directory.source, onBack = onBack,
                    onOpenUrl = { onNavigate(AppRoute.Browser(it)) }, photo = directory.photo,
                )
            }
        }
    }
}

/** The account can disappear after the login gate opens but before the page is composed. */
@Composable
private fun <T : Any> WithSource(source: T?, onBack: () -> Unit, content: @Composable (T) -> Unit) {
    if (source == null) LaunchedEffect(Unit) { onBack() } else content(source)
}

/** 校内证明即使没有可交接的会话，也要经过普通路由的登录和离线检查。 */
internal fun openCertificateTarget(
    target: AppRoute,
    navigate: (AppRoute) -> Unit,
    school: ((AppRoute.Browser) -> Unit)?,
    external: (AppRoute.Browser) -> Unit,
) {
    when {
        target !is AppRoute.Browser -> navigate(target)
        com.xjtu.toolbox.profile.isSchoolCertificateLink(target) -> (school ?: navigate)(target)
        else -> external(target)
    }
}
