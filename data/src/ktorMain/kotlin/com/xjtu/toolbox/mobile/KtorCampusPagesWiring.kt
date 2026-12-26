package com.xjtu.toolbox.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.KtorScores
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.degree
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.helloProfile
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.auth.refreshLibraryLogin
import com.xjtu.toolbox.auth.studentInfo
import com.xjtu.toolbox.judge.judge
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.calendar.SchoolCalendarImageSlot
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.coupon.CouponPageSummary
import com.xjtu.toolbox.coupon.CouponSource
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultyPhotoContent
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.inbox.refreshInboxBooking
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.library.KtorLibraryHost
import com.xjtu.toolbox.library.MobileLibrary
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileCampusPage
import com.xjtu.toolbox.nav.MobileCard
import com.xjtu.toolbox.nav.MobileFaculty
import com.xjtu.toolbox.nav.MobileInbox
import com.xjtu.toolbox.nav.MobileJudge
import com.xjtu.toolbox.nav.MobileMatch
import com.xjtu.toolbox.nav.MobileScores
import com.xjtu.toolbox.nav.MobileStudent
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.officialservices.KtorDirectory
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.profile.publicCertificateUrl
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.social.KtorMatchHost
import com.xjtu.toolbox.social.scanMatchQrImage
import com.xjtu.toolbox.ss.KtorSsActivitySite
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow

@Composable
internal fun KtorCampusRouteContent(
    platform: KtorMobilePlatform,
    current: AppRoute,
    navigator: AppNavigator,
    mainTabs: MainTabState,
    tabId: String?,
    scope: CoroutineScope,
    epoch: Long,
    active: Account?,
    homeAccount: Account?,
    homeReady: Boolean,
    accountType: AccountType,
    profileData: StateFlow<HelloProfile?>?,
    hello: HelloProfile?,
    agent: KtorMobileAgentHandle,
    schedule: KtorScheduleHost,
    library: KtorLibraryHost,
    campusCard: KtorCampusCard,
    noticeSource: KtorNoticeSource,
    directory: KtorDirectory,
    teaching: JwxtScheduleSource,
    coupon: CouponSource,
    couponPage: CouponPageSummary,
    announcements: MobileBulletins,
    studyHost: KtorStudyHostHandle,
    vpn: CampusWebVpnCodec,
    scanner: @Composable (() -> Unit, (com.xjtu.toolbox.library.LibrarySeatQr) -> Unit) -> Unit,
    onBack: () -> Unit,
    onOpen: (AppRoute) -> Unit,
    onOpenWeb: (String) -> Unit,
    onOpenExternal: (String) -> Unit,
    onForwardToAgent: (AgentForward) -> Unit,
    onOpenCertificateLink: (AppRoute.Browser) -> Unit,
    onNavigateWithScope: (AppRoute, BrowserLoginScope) -> Unit,
) {
    val accounts = platform.accounts
    val visible = LocalPageVisible.current
    val pageVisible = { navigator.isVisibleRoute(mainTabs, current, tabId, visible.value) }
    MobileCampusPage.pages.getValue(current).Content(
        bulletinHistory = announcements.history,
        requestSeatReminder = if (!homeReady) null else {
            val seatEpoch = epoch
            val seatAccount = active?.accountId
            platform.notifications.seatReminderRequest(scope) {
                AccountContext.switchEpoch == seatEpoch && AccountContext.activeAccountId == seatAccount &&
                    (seatAccount == null || accounts.ownsSession(seatEpoch, seatAccount))
            }
        },
        onBack = onBack,
        onNavigate = onOpen,
        onAskAgent = onForwardToAgent,
        library = { provide ->
            val timerOwner = homeAccount?.accountId
            provide(
                MobileLibrary(
                    seatRequests = navigator.seatRequests,
                    source = library.source,
                    onBookingChanged = library::publishBooking,
                    onDeskBookingConfirmed = library::confirmDeskBooking,
                    reAuthenticate = { accounts.withAccount(epoch) { it.refreshLibraryLogin() } },
                    scanner = scanner,
                    initialTimer = remember(epoch, timerOwner) { platform.notifications.loadLibraryTimer(timerOwner) },
                    onTimerChanged = { timer ->
                        if (timerOwner != null && accounts.ownsSession(epoch, timerOwner)) {
                            platform.notifications.saveLibraryTimer(timerOwner, timer)
                        }
                    },
                ),
            )
        },
        accountType = { accountType },
        rooms = { schedule.roomPage },
        notices = { noticeSource },
        bus = { schedule.publicFeeds.bus },
        directory = { schedule.publicFeeds.yellowPage },
        courses = { remember(epoch) { accounts.schoolCourses(epoch) } },
        calendar = { schedule.publicFeeds.calendar },
        calendarImage = { year ->
            SchoolCalendarImageSlot(year, platform.calendar.images) { image, bytes ->
                platform.calendar.exportCalendarImage(image, bytes, studyHost.files, studyHost::isCurrent)
            }
        },
        certificateAccount = { accountType },
        student = {
            MobileStudent(
                epoch = epoch,
                accountId = active?.accountId.orEmpty(),
                cachedProfile = { profileData?.value },
                refreshProfile = { accounts.withAccount(epoch) { it.helloProfile() } },
                cache = remember(epoch, homeAccount?.accountId, profileData) {
                    homeAccount?.takeIf { profileData != null }?.let {
                        KeyValueScheduleCacheStore(StudentInfoCache.publicStore(it.accountId))
                    }
                },
                fetch = { accounts.withAccount(epoch) { it.studentInfo() } },
                isCurrent = { homeAccount != null && accounts.ownsSession(epoch, homeAccount.accountId) },
                verify = platform::verifyDevice,
            )
        },
        match = {
            val profileState = rememberUpdatedState(hello)
            val match = remember(epoch, schedule, campusCard) {
                KtorMatchHost(schedule, campusCard) { profileState.value }
            }
            MobileMatch(
                host = match,
                camera = platform.qrCamera,
                epoch = epoch,
                isCurrent = agent::isCurrentAccount,
                pickCodeFromImage = {
                    scanMatchQrImage {
                        try {
                            platform.pickSystemPhotos(1).singleOrNull()
                        } catch (_: Exception) {
                            null
                        }
                    }
                },
            )
        },
        inbox = {
            val account = active?.accountId
            val source = remember(account, epoch, library) {
                accounts.schoolInbox(epoch, account, silent = false) {
                    refreshInboxBooking(library.source::myBooking) {
                        library.publishBooking(it, desk = false)
                    }
                }
            }
            val version by schedule.cacheRevision.collectAsState()
            MobileInbox(
                source, account,
                cache = { if (homeAccount != null && schedule.captureSession()()) schedule.screenCache else null },
                revision = version,
                isCurrent = agent::isCurrentAccount,
            )
        },
        card = { render ->
            val export = remember(epoch, active?.accountId) {
                val owner = active?.accountId
                platform.media.mealReportExport { owner != null && accounts.ownsSession(epoch, owner) }
            }
            render(
                MobileCard(
                    campusCard,
                    couponStat = { couponPage.entry() },
                    export = export,
                    balanceChanged = {
                        platform.refreshWidgets("BalanceCard")
                        platform.refreshWidgets("SmartCard")
                    },
                ),
            )
        },
        attendance = {
            remember(epoch, active?.accountId) {
                accounts.attendance(epoch, active?.accountId.orEmpty()) { platform.refreshWidgets("SmartCard") }
            }
        },
        judge = {
            val source = remember(epoch, active?.accountId) { accounts.judge(epoch, interactive = true) }
            MobileJudge(source, active?.accountId, schedule.screenCache) { publish ->
                accounts.withIdentityLock {
                    if (homeAccount != null && accounts.ownsSession(epoch, homeAccount.accountId)) publish()
                }
            }
        },
        activitySite = {
            remember(epoch, active?.accountId) { KtorSsActivitySite(accounts, epoch) }
        },
        locate = { radius ->
            val account = active?.accountId
            if (account == null || !accounts.ownsSession(epoch, account)) null
            else platform.foregroundFix(radius)?.takeIf { accounts.ownsSession(epoch, account) }
        },
        checkins = { remember(epoch) { accounts.checkins(epoch, interactive = true) } },
        venue = {
            remember(epoch, active?.accountId) { accounts.venues(epoch, platform::decodeCampusText) }
        },
        openVenueOrder = { page ->
            if (pageVisible() && active != null && accounts.ownsSession(epoch, active.accountId)) {
                onNavigateWithScope(page, BrowserLoginScope.VENUE_ORDER)
            }
        },
        scores = {
            val source = remember(accounts, epoch) { KtorScores(accounts, epoch) }
            MobileScores(source, source, remember(schedule) { StoreJwappScoreCache(schedule.screenCache) })
        },
        transcript = { remember(epoch) { accounts.transcript(epoch) } },
        saveTranscript = {
            val saveScope = rememberCoroutineScope()
            remember(epoch, active?.accountId, saveScope, studyHost.files) {
                platform.media.transcriptSaver(epoch, active?.accountId, saveScope, studyHost.files)
            }
        },
        degree = { remember(schedule) { accounts.degree(epoch, teaching, schedule.screenCache) } },
        coupon = { coupon },
        couponSummary = { couponPage },
        openCertificateLink = onOpenCertificateLink,
        openPublicCertificate = onOpenExternal,
        openSchoolSession = if (active == null) null else { page ->
            directory.openInBrowser(page.url, pageVisible) {
                onNavigateWithScope(page, BrowserLoginScope.SCHOOL_LINK)
            }
        },
        vpn = vpn,
        openVpn = onOpenWeb,
        faculty = {
            val transport = remember { FacultyKtor(ktorCampusPublicClient.engine) }
            DisposableEffect(transport) { onDispose { transport.close() } }
            val photos = remember(transport) { FacultyImages(transport) }
            MobileFaculty(remember(transport) { FacultyDirectSource(transport) }) { member, modifier ->
                FacultyPhotoContent(
                    member, modifier, FacultyDirectSource.absoluteUrl(member.picUrl),
                    photos::cached, photos::load,
                )
            }
        },
    )
}
