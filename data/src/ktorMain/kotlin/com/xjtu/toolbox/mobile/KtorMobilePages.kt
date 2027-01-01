package com.xjtu.toolbox.mobile

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.OpenInBrowser
import com.xjtu.toolbox.account.activitySite
import com.xjtu.toolbox.account.attendanceSite
import com.xjtu.toolbox.account.checkins
import com.xjtu.toolbox.account.judge
import com.xjtu.toolbox.account.loginFromProfile
import com.xjtu.toolbox.account.paymentCode
import com.xjtu.toolbox.account.schoolCourses
import com.xjtu.toolbox.account.scores
import com.xjtu.toolbox.account.studentInfo
import com.xjtu.toolbox.account.timetable
import com.xjtu.toolbox.account.transcript
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.faculty.FacultyUrls
import com.xjtu.toolbox.ss.SsActivityScreen
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.ProfileInlineLoginState
import com.xjtu.toolbox.account.ProfileLogoutDialogState
import com.xjtu.toolbox.account.ProfileScreen
import com.xjtu.toolbox.account.rememberProfileAvatar
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.degree
import com.xjtu.toolbox.account.ktorFitnessSource
import com.xjtu.toolbox.account.textbookLibrary
import com.xjtu.toolbox.account.textbooks
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.LocalAgentPanel
import com.xjtu.toolbox.agent.PidaiHero
import com.xjtu.toolbox.agent.PidaiHideOrb
import com.xjtu.toolbox.agent.PokeWhisper
import com.xjtu.toolbox.agent.agentWelcomePlainHero
import com.xjtu.toolbox.attendance.AttendanceRecordStore
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.attendance.AttendanceSource
import com.xjtu.toolbox.attendance.AttendanceWaterRecord
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaCancelledException
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SafetyVerifyRequiredException
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.MobileBrowserError
import com.xjtu.toolbox.browser.MobileBrowserToolbar
import com.xjtu.toolbox.browser.SchoolLinksScreen
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.bulletin.NoticeDetailScreen
import com.xjtu.toolbox.bus.BusApi
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.calendar.SchoolCalendarSourceCore
import com.xjtu.toolbox.campusmap.CampusMapScreen
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.community.CommunityScreen
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.community.communityClient
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.degree.DegreeScreen
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.demo.DemoScoreSupplement
import com.xjtu.toolbox.demo.DemoTextbooks
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.emptyroom.publicRoomSource
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.fitness.FitnessScreen
import com.xjtu.toolbox.game.GamesScreen
import com.xjtu.toolbox.game.MergeDisplay
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.board.Leaderboard
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.game.merge.MergeGameSession
import com.xjtu.toolbox.game.merge.MergeGameTopBar
import com.xjtu.toolbox.game.merge.rememberMergeGameFlow
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.home.mobileCouponSummary
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxScreen
import com.xjtu.toolbox.inbox.InboxSource
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks
import com.xjtu.toolbox.nav.MobileTextbookEntry
import com.xjtu.toolbox.jiaocai.MobileTextbookPage
import com.xjtu.toolbox.jiaocai.MobileTextbookReader
import com.xjtu.toolbox.jiaocai.TextbookScreen
import com.xjtu.toolbox.jiaocai.importShelfPdf
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.judge.JudgeListScreen
import com.xjtu.toolbox.judge.JudgeViewModel
import com.xjtu.toolbox.judge.QmsQuestionnaire
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.parseLibrarySeatQr
import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.lms.LmsDeadlineCache
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.lms.LocalLmsRoute
import com.xjtu.toolbox.main.AgentPageHeader
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.LoginGate
import com.xjtu.toolbox.main.MobileEmbeddedBrowserPage
import com.xjtu.toolbox.main.PageFrame
import com.xjtu.toolbox.main.SchedulePageHeader
import com.xjtu.toolbox.main.ScheduleRoutePage
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.main.StudyTab
import com.xjtu.toolbox.main.ZyxfRoutePage
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.mobilePage
import com.xjtu.toolbox.notification.Notification
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryScreen
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryViewModel
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.pay.PaymentCodeScreen
import com.xjtu.toolbox.pay.PaymentSelectionStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.rememberShareLink
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.profile.CertificatesScreen
import com.xjtu.toolbox.profile.DeviceVerificationResult
import com.xjtu.toolbox.profile.StudentInfoCache
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentInfoError
import com.xjtu.toolbox.profile.StudentInfoField
import com.xjtu.toolbox.profile.StudentInfoPart
import com.xjtu.toolbox.profile.StudentInfoPrivacy
import com.xjtu.toolbox.profile.StudentInfoScreen
import com.xjtu.toolbox.profile.StudentInfoVerifyResult
import com.xjtu.toolbox.auth.helloProfile
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.schedule.ScheduleWallpaperEditor
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.settings.SystemCalendarPanelContent
import com.xjtu.toolbox.settings.SystemCalendarReadPreferences
import com.xjtu.toolbox.social.KtorMatchHost
import com.xjtu.toolbox.social.MobileMatchScreen
import com.xjtu.toolbox.social.scanMatchQrImage
import com.xjtu.toolbox.tips.TipsScreen
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.venue.MobileVenuePage
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.webvpn.WebVpnDenied
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.yellowpage.mobileYellowPageApi
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.ZyxfTopBarSortChips
import com.xjtu.toolbox.ui.components.ReportToPidai
import com.xjtu.toolbox.ui.components.pidaiSnapshot
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.LocalGlassStyle
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberReportedScrollState
import io.github.dzhz.ui.nav.PageEntries
import io.github.dzhz.ui.nav.PageTransition
import io.github.dzhz.ui.page.LocalPageVisible
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.campus.l10n.CampusStrings
import io.github.dzhz.ui.background.ImageCropContent
import io.github.dzhz.ui.background.LocalWallpaperBackdrop
import io.github.dzhz.ui.background.pageBackgroundColor
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.live.glassBackdrop
import io.github.dzhz.ui.glass.live.rememberGlassBackdrop
import io.github.dzhz.ui.glass.liveSource
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.platform.sensitive
import io.github.dzhz.ui.glass.live.SearchBar
import io.github.dzhz.ui.glass.live.rememberGlassSearchBarState
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.reflect.KClass
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.widget.BalanceCardStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 登记所有能进返回栈或挂到底栏的路由。 */
internal fun PageEntries.ktorPageEntries(
    host: KtorPageHost,
    context: KtorPageContext,
    expand: (KClass<out AppRoute>) -> PageTransition,
) = with(KtorEntries(host, context, expand)) {
    page<AppRoute.Schedule>()
    page<AppRoute.Agent>()
    page<AppRoute.Zyxf>()

    page<AppRoute.JwappScore>()
    page<AppRoute.Transcript>()
    page<AppRoute.DegreeProgress>()
    page<AppRoute.SchoolCourse>()
    page<AppRoute.Judge>()
    page<AppRoute.Attendance>()
    page<AppRoute.FaceCheckIn>()
    page<AppRoute.Iclassface>()
    page<AppRoute.SchoolCalendar>()
    page<AppRoute.Fitness>()
    page<AppRoute.Certificates>()

    page<AppRoute.CampusCard>()
    page<AppRoute.Coupon>()
    page<AppRoute.Library>()
    page<AppRoute.Venue>()
    page<AppRoute.EmptyRoom>()
    page<AppRoute.CampusBus>()
    page<AppRoute.YellowPage>()
    page<AppRoute.CampusMap>()
    page<AppRoute.Faculty>()
    page<AppRoute.Notification>()
    page<AppRoute.NoticeDetail>()
    page<AppRoute.Inbox>()
    page<AppRoute.SsActivity>()

    page<AppRoute.Lms>()
    page<AppRoute.Jiaocai>()
    page<AppRoute.Jiaocai1>()
    page<AppRoute.Jiaocai1Reader>()
    page<AppRoute.DownloadManager>()

    page<AppRoute.Browser>()
    page<AppRoute.OfficialServices>()
    page<AppRoute.WebVpnConverter>()

    page<AppRoute.Community>()
    page<AppRoute.CommunityPost>()
    page<AppRoute.Feedback>()
    page<AppRoute.Match>()
    page<AppRoute.QrScan>()
    page<AppRoute.Tips>()
    page<AppRoute.TermReport>()
    page<AppRoute.Settings>()
    page<AppRoute.Accounts>()

    page<AppRoute.Games>()
    page<AppRoute.Game2048>()
    page<AppRoute.GameMerge>()
    page<AppRoute.GameBlocks>()
    page<AppRoute.GameHop>()
    page<AppRoute.GameGomoku>()
    page<AppRoute.GameGo>()
    page<AppRoute.GameXiangqi>()

    page<AppRoute.PluginWeb>()
    page<AppRoute.StudentInfo>()
    page<AppRoute.SchoolLinks>()
    page<AppRoute.Plugins>()
    page<AppRoute.PluginDetail>()

    unsupported<AppRoute.Plugin>()
    unsupported<AppRoute.PluginTools>()
}

private class KtorEntries(
    val host: KtorPageHost,
    val context: KtorPageContext,
    val expand: (KClass<out AppRoute>) -> PageTransition,
) {
    inline fun <reified T : AppRoute> PageEntries.page() =
        mobilePage<T>(host, expand(T::class)) { route -> KtorPage(context, route) }

    inline fun <reified T : AppRoute> PageEntries.unsupported() =
        entry<T>(transition = expand(T::class)) { route -> KtorUnsupportedScreen(route, context.back) }
}

@Composable
internal fun KtorPage(context: KtorPageContext, route: AppRoute) {
    when (route) {
        AppRoute.Settings -> KtorSettingsPage(context)
        AppRoute.Accounts -> KtorAccountsPage(context)
        AppRoute.Schedule -> ScheduleRoutePage(context.back) { frame, header -> KtorScheduleContent(context, frame, header) }
        AppRoute.Agent -> AgentRoutePage(context.back) { frame, header ->
            KtorAgentContent(context.workspace, context.open, frame, header)
        }
        AppRoute.Zyxf -> KtorZyxfPage(context)

        AppRoute.JwappScore -> KtorScorePage(context)
        AppRoute.Transcript -> KtorTranscriptPage(context)
        AppRoute.DegreeProgress -> KtorDegreePage(context)
        AppRoute.SchoolCourse -> KtorSchoolCoursePage(context)
        AppRoute.Judge -> KtorJudgePage(context)
        AppRoute.Attendance -> KtorAttendancePage(context)
        AppRoute.FaceCheckIn -> KtorFaceCheckInPage(context)
        AppRoute.Iclassface -> KtorIclassfacePage(context)
        AppRoute.SchoolCalendar -> KtorSchoolCalendarPage(context)
        AppRoute.Fitness -> KtorFitnessPage(context)
        AppRoute.Certificates -> CertificatesScreen(
            accountType = context.workspace.accountType,
            onBack = context.back,
            onOpenExternal = { url -> context.workspace.scope.launch { context.platform.openExternalBrowser(url) } },
            onNavigate = context.open,
        )
        AppRoute.StudentInfo -> KtorStudentInfoPage(context)
        AppRoute.SchoolLinks -> SchoolLinksScreen(
            onBack = context.back,
            onOpen = { url -> context.open(AppRoute.Browser(url, external = true)) },
            platformNote = context.platform.schoolLinksPlatformNote(),
        )
        AppRoute.Plugins -> KtorPluginsPage(context)
        is AppRoute.PluginDetail -> KtorPluginDetailPage(context, route)

        AppRoute.CampusCard -> KtorCampusCardPage(context)
        AppRoute.Coupon -> KtorCouponPage(context)
        AppRoute.Library -> KtorLibraryPage(context)
        AppRoute.Venue -> KtorVenuePage(context)
        AppRoute.EmptyRoom -> KtorEmptyRoomPage(context)
        AppRoute.CampusBus -> BusScreen(
            source = if (context.isDemo) DemoBusSource else remember { BusApi(ktorCampusPublicClient) },
            onBack = context.back,
            requestReminder = if (context.isDemo) null else remember(context.workspace) {
                context.platform.notifications.seatReminderRequest(context.workspace.scope, context.workspace::isCurrent)
            },
        )
        AppRoute.YellowPage -> KtorYellowPagePage(context)
        is AppRoute.CampusMap -> CampusMapScreen(
            initialPlace = route.place,
            onBack = context.back,
            locate = { context.platform.foregroundFix(radius = 200) },
        )
        AppRoute.Faculty -> KtorFacultyPage(context)
        AppRoute.Notification -> KtorNotificationPage(context)
        is AppRoute.NoticeDetail -> NoticeDetailScreen(
            notice = route,
            onBack = context.back,
            onOpenUrl = context::openWeb,
        )
        AppRoute.Inbox -> KtorInboxPage(context)
        AppRoute.SsActivity -> KtorSsActivityPage(context)

        is AppRoute.Lms -> KtorLmsPage(context, route)
        AppRoute.Jiaocai, AppRoute.Jiaocai1 -> KtorTextbookPage(context, route)
        is AppRoute.Jiaocai1Reader -> KtorTextbookReaderPage(context, route)
        is AppRoute.DownloadManager -> KtorDownloadsPage(context, route)

        is AppRoute.Browser -> KtorBrowserPage(context, route)
        AppRoute.OfficialServices -> KtorOfficialServicesPage(context)
        AppRoute.WebVpnConverter -> WebVpnConverterScreen(
            codec = context.workspace.vpn,
            onOpenWithWebVpn = context::openWeb,
            onBack = context.back,
            onOpenApply = { context.openWeb(WebVpnDenied.APPLY_URL) },
        )

        AppRoute.Community -> KtorCommunityPage(context, null)
        is AppRoute.CommunityPost -> KtorCommunityPage(context, route.number)
        AppRoute.Feedback -> {
            val feedbackDiagnostics = remember(context.platform) {
                { ktorDiagnosticsText(context.platform) }
            }
            CompositionLocalProvider(com.xjtu.toolbox.community.LocalCommunityDiagnostics provides feedbackDiagnostics) {
                FeedbackScreen(
                    source = context.platform.profile.feedbackSource,
                    onOpenUrl = { url -> if (url.isNotBlank()) context.workspace.scope.launch { context.platform.openExternalBrowser(url) } },
                    onBack = context.back,
                    onOpenCommunity = if (context.isDemo) null else ({ context.open(AppRoute.Community) }),
                    polls = remember { ktorFeedbackPolls() },
                    store = if (context.isDemo) FeedbackStore.demo else FeedbackStore,
                )
            }
        }
        AppRoute.Match -> KtorMatchPage(context)
        AppRoute.QrScan -> KtorQrScanPage(context)
        AppRoute.Tips -> TipsScreen(onBack = context.back, onRoute = context.open, openableRouteIds = KTOR_OPENABLE_ROUTE_IDS, history = context.workspace.bulletins.history)
        AppRoute.TermReport -> KtorTermReportPage(context)

        AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks, AppRoute.GameHop,
        AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi -> KtorGamePage(context, route)

        is AppRoute.PluginWeb -> {
            val workspace = context.workspace
            val identity by workspace.accounts.state.collectAsState()
            val plugins = rememberKtorPlugins(context)
            KtorWebPluginRoute(
                platform = workspace.platform,
                route = route,
                navigator = context.navigator,
                mainTabs = context.tabs,
                tabId = context.tabId,
                identity = identity,
                active = identity.active,
                epoch = workspace.epoch,
                vpn = workspace.vpn,
                plugins = plugins,
                pluginPositions = workspace.pluginPositions,
                lmsIdentity = KtorLmsIdentity(),
                onBack = context.back,
                renderBrowser = { browserPage, _ ->
                    val pluginAsk: ((AgentForward) -> Unit)? = null
                    KtorEmbeddedBrowserView(
                        page = browserPage,
                        workspace = workspace,
                        onBack = context.back,
                        allowDesktop = false,
                        onAskAgent = pluginAsk,
                    )
                },
            )
        }

        else -> KtorUnsupportedScreen(route, context.back)
    }
}

@Composable
private fun KtorStudentInfoPage(context: KtorPageContext) {
    val workspace = context.workspace
    val demo = context.demo?.student
    val scope = rememberCoroutineScope()
    val accountId = workspace.accountId
    val publicCache = remember(accountId, demo) {
        if (demo == null && accountId.isNotBlank()) {
            KeyValueScheduleCacheStore(StudentInfoCache.publicStore(accountId))
        } else null
    }
    val initialProfile = remember(workspace, demo) {
        if (demo != null) {
            HelloProfile(
                name = demo.name,
                sno = demo.studentId,
                departmentName = demo.department,
                professionName = demo.major,
                className = demo.className,
                academyName = demo.academy,
                campusName = demo.campus,
                grade = demo.grade,
                schoolingLen = demo.schoolingYears,
                cardId = demo.cardNumber,
            )
        } else {
            workspace.accounts.profileFor(workspace.epoch, accountId)?.value
        }
    }
    val demoDoc = remember(demo) {
        demo?.let { student ->
            val fields = listOf(
                "姓名" to student.name, "学号" to student.studentId, "学院" to student.department, // l10n-ignore
                "专业" to student.major, "书院" to student.academy, "校区" to student.campus, // l10n-ignore
                "年级" to "${student.grade}级", "学制" to "${student.schoolingYears}年", "班级" to student.className, // l10n-ignore
                "校园卡号" to student.cardNumber, // l10n-ignore
            ).map { (caption, value) -> StudentInfoField(caption, caption, value, StudentInfoPrivacy.levelOf(caption)) }
            StudentInfoDoc(listOf(StudentInfoPart("基本信息", listOf(fields), false))) // l10n-ignore
        }
    }
    StudentInfoScreen(
        accountId = accountId,
        initialProfile = initialProfile,
        loadProfile = {
            if (demo == null && accountId.isNotBlank()) {
                runCatching { workspace.accounts.withAccount(workspace.epoch) { it.helloProfile() } }.getOrNull()
            } else null
        },
        cachedDoc = { publicCache?.let(StudentInfoCache::cachedPublic) },
        fetchDoc = { interactive ->
            if (demo != null) demoDoc
            else workspace.accounts.withAccount(workspace.epoch) { it.studentInfo(interactive) }
        },
        savePublicDoc = { doc ->
            publicCache?.let { StudentInfoCache.savePublic(it, doc) }
        },
        onBack = context.back,
        io = Dispatchers.IO,
        classifyError = { error ->
            when (error) {
                is MfaRequiredException, is MfaCancelledException, is SafetyVerifyRequiredException -> StudentInfoError.VERIFICATION_REQUIRED
                is AuthExpiredException -> StudentInfoError.AUTH_EXPIRED
                else -> StudentInfoError.UNAVAILABLE
            }
        },
        rememberAuthLauncher = { onResult ->
            val verify: (String, String) -> Unit = { title, description ->
                scope.launch {
                    val mapped = when (workspace.platform.verifyDevice(title, description)) {
                        DeviceVerificationResult.VERIFIED -> StudentInfoVerifyResult.VERIFIED
                        DeviceVerificationResult.MISSING -> StudentInfoVerifyResult.MISSING
                        DeviceVerificationResult.DENIED -> StudentInfoVerifyResult.DENIED
                    }
                    if (workspace.isCurrent()) onResult(mapped)
                }
            }
            verify
        },
        onAcquirePrivacy = workspace.platform::acquireWindowPrivacy,
        onReportSnapshot = { p, publicFields ->
            ReportToPidai(
                title = AccountStrings.current.profileStudentInfoTitle,
                screenshotAllowed = { false },
            ) {
                pidaiSnapshot {
                    p?.let {
                        val gradeLine = listOfNotNull(
                            it.grade.takeIf { g -> g > 0 }?.let { g -> "${g}级" }, // l10n-ignore
                            it.schoolingLen.takeIf { l -> l > 0 }?.let { l -> "${l}年" }, // l10n-ignore
                        ).joinToString("·")
                        note("身份：" + listOf(it.departmentName, it.professionName, gradeLine, it.className, it.academyName, it.campusName) // l10n-ignore
                            .filter(String::isNotBlank).joinToString("｜"))
                        if (it.counselorName.isNotBlank()) note("辅导员：${it.counselorName}") // l10n-ignore
                        if (it.classTeacherName.isNotBlank()) note("班主任：${it.classTeacherName}") // l10n-ignore
                    }
                    publicFields.forEach { f -> filter(f.caption, f.value) }
                    note("个人与敏感信息不在页面快照里") // l10n-ignore
                }
            }
        },
    )
}

// ── 主界面常驻页（小岱 / 日程 / 学辅 / 我的） ──

@Composable
internal fun KtorAgentContent(
    workspace: KtorWorkspace,
    onNavigate: (AppRoute) -> Unit,
    frame: PageFrame,
    header: AgentPageHeader,
) {
    val handle = workspace.agent
    val inPanel = LocalAgentPanel.current != null
    val scope = rememberCoroutineScope()
    val voice = rememberKtorMobileAgentVoice(workspace)
    val signedIn = !workspace.isDemo && workspace.isLoggedIn
    AgentScreen(
        host = handle.host,
        imagePicker = { room, onPicked ->
            scope.launch { handle.pickImages(room, onPicked) }
        },
        voiceInput = voice,
        extraBottomPadding = frame.bottomPadding,
        scrollBehavior = frame.scrollBehavior,
        onNavigate = onNavigate,
        onTitleChange = { header.title = it },
        onActionsChange = { header.actions = it },
        onNavIconChange = { header.navIcon = it },
        overlays = header.overlays,
        hero = { heading, facts, now ->
            if (inPanel) agentWelcomePlainHero(heading, facts, now) else PidaiHero(heading, facts, now)
        },
        pokeWhisper = { if (!inPanel) PokeWhisper(it) },
        appearanceSection = if (!signedIn) null else ({ Column { KtorPidaiPushSection(workspace); KtorExternalStudySceneSection(workspace.platform) } }),
        pushPreferences = if (!signedIn) null else ({ KtorPidaiPushSection(workspace, persona = false) }),
        contentTopPadding = frame.topPadding,
    )
}

@Composable
internal fun KtorScheduleContent(context: KtorPageContext, frame: PageFrame, header: SchedulePageHeader) {
    val workspace = context.workspace
    val windowSize = LocalWindowInfo.current.containerSize
    val screen = remember(windowSize) {
        if (windowSize.width > 0 && windowSize.height > 0) windowSize else IntSize(1080, 2400)
    }
    Box(Modifier.fillMaxSize().nestedScroll(frame.scrollBehavior.nestedScrollConnection)) {
        ScheduleScreen(
            host = workspace.schedule,
            onBack = {},
            onActionsChange = { header.actions = it },
            onBottomContentChange = { header.bottomContent = it },
            contentBottomPadding = frame.bottomPadding,
            contentTopPadding = frame.topPadding,
            topAppBarScrollBehavior = frame.scrollBehavior,
            onNavigate = context.open,
            wallpaperEditor = if (workspace.isDemo) null else { courses, week, onDismiss ->
                ScheduleWallpaperEditor(
                    courses = courses,
                    week = week,
                    onDismiss = onDismiss,
                    screen = screen,
                    saveImage = { image, name ->
                        workspace.platform.savePngToAlbum(image, name, workspace::isCurrent)
                    },
                    saveAndViewImage = { image, name ->
                        workspace.platform.saveAndViewPng(image, name, workspace::isCurrent)
                    },
                )
            },
            systemCalendarPanel = if (workspace.isDemo) null else { onIcs, onExport, onDismiss ->
                SystemCalendarPanelContent(
                    onIcs = onIcs,
                    onDismiss = onDismiss,
                    rememberPicker = { onLoaded -> remember(workspace, onLoaded) { workspace.platform.calendar.icsPicker(onLoaded) } },
                    onExport = onExport,
                    preferences = { SystemCalendarReadPreferences(host = workspace.platform.calendar.readHost) },
                )
            },
        )
    }
}

@Composable
internal fun rememberKtorStudyTab(context: KtorPageContext): StudyTab {
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val ownerId = if (workspace.isDemo || !workspace.isLoggedIn) null else workspace.accountId
    val studyHandle = remember(workspace, ownerId) {
        workspace.platform.media.createStudyHost(workspace.epoch, ownerId, scope)
    }
    val vm: ZyxfBrowseViewModel = viewModel(key = "zyxf-tab-${workspace.isDemo}-${workspace.epoch}") {
        ZyxfBrowseViewModel(studyHandle.host)
    }
    val searchState = rememberGlassSearchBarState(expanded = true)
    // Hoist state reads above top bar subcomposition so sort chips stay in sync.
    val searching = vm.searching
    val sort = vm.sort
    val desc = vm.desc
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    return remember(vm, context, searchState, searching, sort, desc) {
        StudyTab(
            searchBar = { collapsed ->
                Column(Modifier.fillMaxWidth()) {
                    SearchBar(
                        state = searchState,
                        query = vm.query,
                        onQueryChange = vm::updateQuery,
                        onExpandedChange = {},
                        showCancel = false,
                        requestFocusOnExpand = false,
                        placeholder = DataStrings.current.zyxfSearchPlaceholder,
                        cancelText = DataStrings.current.ktorCancel,
                        clearDescription = DataStrings.current.ktorStudySearchClear,
                        dark = LocalIsDarkTheme.current,
                        onSearch = {
                            vm.runSearch()
                            focus.clearFocus(force = true)
                            keyboard?.hide()
                        },
                        shadowProgress = collapsed,
                    )
                    if (!searching) {
                        ZyxfTopBarSortChips(sort = sort, desc = desc, onPick = vm::pickSort)
                    }
                }
            },
            canScroll = { vm.entries.isNotEmpty() },
            page = { frame ->
                ZyxfBrowseScreen(
                    vm = vm,
                    contentPadding = PaddingValues(bottom = frame.bottomPadding),
                    scrollBehavior = frame.scrollBehavior,
                    contentTopPadding = frame.topPadding,
                    searchInTopBar = true,
                    onLocateDownload = { ref -> context.open(AppRoute.DownloadManager(focusFileUri = ref)) },
                )
            },
        )
    }
}

@Composable
internal fun KtorProfileScreen(context: KtorPageContext, frame: PageFrame) {
    val workspace = context.workspace
    val demo = workspace.demo?.student
    val loggedIn = workspace.isLoggedIn
    val state by workspace.accounts.state.collectAsState()
    val scope = rememberCoroutineScope()
    val dataStrings = DataStrings.current
    val accountStrings = AccountStrings.current
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var loggingIn by remember { mutableStateOf(false) }
    var loginError by remember { mutableStateOf<String?>(null) }

    val pageVisible = LocalPageVisible.current
    val accountId = if (loggedIn) (demo?.studentId ?: workspace.accountId) else ""
    val avatarStorage = remember(workspace, demo, loggedIn, accountId) {
        if (!loggedIn || demo != null || accountId.isEmpty()) null
        else workspace.platform.profile.createAvatarStorage(workspace.epoch, accountId)
    }
    var defaultPortrait by remember(workspace, demo, loggedIn, accountId) { mutableStateOf<ImageBitmap?>(null) }
    val observedProfileFlow = remember(workspace, demo, loggedIn, accountId) {
        if (!loggedIn || demo != null || accountId.isEmpty()) null
        else workspace.accounts.profileFor(workspace.epoch, accountId)
    }
    val observedProfile = observedProfileFlow?.collectAsState()?.value
    var helloProfile by remember(workspace, demo, loggedIn, accountId) {
        mutableStateOf(observedProfile)
    }
    val effectiveProfile = observedProfile ?: helloProfile
    LaunchedEffect(workspace, demo, loggedIn, accountId, avatarStorage) {
        if (!loggedIn || demo != null || accountId.isEmpty()) return@LaunchedEffect
        val cached = runCatching { workspace.platform.profile.cachedAccountAvatar(accountId, workspace::isCurrent) }.getOrNull()
        if (workspace.isCurrent()) defaultPortrait = cached
        snapshotFlow { pageVisible.value }.first { it }
        if (!workspace.isCurrent()) return@LaunchedEffect
        launch { runCatching { workspace.accounts.refreshProfile(workspace.epoch) } }
        val loaded = runCatching { workspace.accounts.withAccount(workspace.epoch) { it.helloProfile() } }.getOrNull()
        if (loaded != null && workspace.isCurrent()) {
            helloProfile = loaded
            val portraitUrl = loaded.pictureUrl
            if (avatarStorage != null && portraitUrl.isNotBlank()) {
                val portrait = runCatching { avatarStorage.schoolPortrait(portraitUrl) }.getOrNull()
                if (portrait != null && workspace.isCurrent()) defaultPortrait = portrait
            }
        }
    }
    val avatarState = if (avatarStorage != null) {
        key(avatarStorage) {
            rememberProfileAvatar<ByteArray>(
                defaultPortrait = defaultPortrait,
                isCurrent = { avatarStorage.isCurrent() },
                rememberPicker = { onSelected ->
                    {
                        workspace.scope.launch {
                            val bytes = runCatching {
                                workspace.platform.pickSystemPhotos(
                                    maxCount = 1,
                                    maxEdge = workspace.platform.profile.profileAvatarDecodeEdge,
                                ).firstOrNull()
                            }.getOrNull() ?: return@launch
                            onSelected(bytes)
                        }
                    }
                },
                decode = { bytes ->
                    runCatching {
                        io.github.dzhz.ui.platform.decodeImageSize(bytes)?.let { size ->
                            io.github.dzhz.ui.platform.decodeImage(
                                bytes,
                                size,
                                workspace.platform.profile.profileAvatarDecodeEdge,
                            )
                        }
                    }.getOrNull()
                },
                readCustom = { runCatching { avatarStorage.readCustom() }.getOrNull() },
                writeCustom = { cropped -> runCatching { avatarStorage.writeCustom(cropped) }.getOrDefault(false) },
                removeCustom = { runCatching { avatarStorage.removeCustom() }.getOrDefault(false) },
            )
        }
    } else null

    val downloadSummary by produceState<String?>(null, workspace, demo, loggedIn, accountId) {
        if (!loggedIn || demo != null || accountId.isEmpty()) {
            value = null
            return@produceState
        }
        val count = withContext(Dispatchers.IO) {
            runCatching { workspace.exportedFiles.records().size }.getOrDefault(0)
        }
        value = if (count > 0) dataStrings.ktorProfileDownloadsCount(count) else dataStrings.ktorProfileDownloadsNone
    }

    val displayName = if (loggedIn) {
        demo?.name ?: effectiveProfile?.name?.takeIf { it.isNotBlank() } ?: state.active?.takeIf { it.accountId == accountId }?.nickname?.takeIf { it.isNotBlank() } ?: accountId
    } else {
        accountStrings.appName
    }
    val heroSubtitle = if (loggedIn) {
        listOfNotNull(
            accountId,
            (demo?.major ?: effectiveProfile?.professionName)?.takeIf { it.isNotBlank() },
        ).joinToString("\n")
    } else {
        accountStrings.heroLoginPrompt
    }
    val heroTags = if (loggedIn) {
        listOfNotNull(
            (demo?.academy ?: effectiveProfile?.academyName)?.takeIf { it.isNotBlank() },
            (demo?.className ?: effectiveProfile?.className)?.takeIf { it.isNotBlank() },
        )
    } else {
        emptyList()
    }
    val accountCount = state.accounts.size + if (demo != null || workspace.options.added) 1 else 0

    ReportToPidai(
        title = accountStrings.appName,
        screenshotAllowed = { loggedIn && demo == null },
    ) {
        if (!loggedIn) return@ReportToPidai "未登录统一身份认证，页面上有账号密码输入框。" // l10n-ignore
        pidaiSnapshot {
            note("已登录：$displayName（$accountId，${workspace.accountType.displayName}）") // l10n-ignore
            effectiveProfile?.let { p ->
                val parts = listOfNotNull(
                    p.departmentName.takeIf { it.isNotBlank() },
                    p.academyName.takeIf { it.isNotBlank() },
                    p.professionName.takeIf { it.isNotBlank() },
                    p.className.takeIf { it.isNotBlank() },
                    p.campusName.takeIf { it.isNotBlank() },
                )
                if (parts.isNotEmpty()) note("学籍：" + parts.joinToString("｜")) // l10n-ignore
            }
            downloadSummary?.let { note("下载：$it") } // l10n-ignore
            if (accountCount > 0) note("已保存账号：$accountCount 个") // l10n-ignore
        }
    }

    fun submitLogin() {
        val user = username.trim()
        if (user.isBlank() || password.isBlank()) {
            loginError = accountStrings.errorMissingCredentials
            return
        }
        loggingIn = true
        loginError = null
        scope.launch {
            try {
                workspace.accounts.loginFromProfile(user, password, AccountType.UNDERGRADUATE)
                password = ""
                loginError = null
                workspace.scope.launch { runCatching { workspace.accounts.refreshProfile(workspace.epoch) } }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                loginError = FriendlyError.of(e, accountStrings.actionLogin)
            } finally {
                loggingIn = false
            }
        }
    }

    val scroll = rememberReportedScrollState(frame.scrollBehavior)
    ProfileScreen(
        isLoggedIn = loggedIn,
        name = displayName,
        subtitle = heroSubtitle,
        tags = heroTags,
        avatar = avatarState?.image,
        avatarVersion = avatarState?.version ?: 0,
        onAvatarClick = when {
            !loggedIn -> null
            demo != null -> { { showBriefMessage(DEMO_UNAVAILABLE) } }
            else -> avatarState?.edit
        },
        onHeroClick = { context.open(AppRoute.Accounts) },
        onNavigate = context.open,
        accountCount = accountCount,
        downloadSummary = downloadSummary,
        showStudentInfo = true,
        studentInfoSubtitle = dataStrings.ktorProfileStudentInfoSubtitle,
        showDownloads = true,
        showPlugins = true,
        pluginsTitle = dataStrings.ktorPluginsTitle,
        pluginsSubtitle = dataStrings.ktorProfilePluginsSubtitle,
        showSponsor = demo == null,
        inlineLogin = if (!loggedIn) {
            ProfileInlineLoginState(
                username = username,
                onUsernameChange = { username = it; loginError = null },
                password = password,
                onPasswordChange = { password = it; loginError = null },
                isBusy = loggingIn,
                error = loginError,
                busyText = accountStrings.loginBusy,
                title = dataStrings.ktorProfileLoginTitle,
                subtitle = dataStrings.ktorProfileLoginSubtitle,
                buttonLabel = accountStrings.loginButton,
                localHint = dataStrings.ktorProfilePasswordLocalHint,
                onSubmit = ::submitLogin,
            )
        } else null,
        logoutLabel = if (demo != null) dataStrings.ktorExitDemoMode else dataStrings.ktorLogoutTitle,
        logoutDialog = ProfileLogoutDialogState(
            title = if (demo != null) dataStrings.ktorExitDemoMode else dataStrings.ktorLogoutTitle,
            summary = if (demo != null) dataStrings.ktorLogoutDemoSummary else dataStrings.ktorLogoutSummary,
            confirmLabel = if (demo != null) dataStrings.ktorConfirm else dataStrings.ktorLogoutTitle,
            cancelLabel = dataStrings.ktorCancel,
            danger = true,
        ),
        onLogoutClick = {
            workspace.scope.launch {
                try {
                    if (demo != null) workspace.options.leave()
                    else workspace.accounts.logout()
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (e: Exception) {
                    showFailure(workspace.platform.errorMessage(e, dataStrings.ktorLogoutFailed))
                }
            }
        },
        scrollState = scroll,
        scrollConnection = frame.scrollBehavior.nestedScrollConnection,
        topPadding = frame.topPadding,
        bottomPadding = frame.bottomPadding,
    )
}

// ── 教务页 ──

@Composable
private fun KtorScorePage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        JwappScoreScreen(
            source = demo.student.scores,
            onBack = context.back,
            onOpenTranscript = { context.open(AppRoute.Transcript) },
            jwxt = remember(demo) { DemoScoreSupplement(demo.student) },
            sampleReport = true,
        )
        return
    }
    val workspace = context.workspace
    val scoreBundle = remember(workspace) {
        workspace.accounts.scores(workspace.epoch, workspace.accountId, interactive = true, preciseInteractive = false)
    }
    JwappScoreScreen(
        source = scoreBundle,
        onBack = context.back,
        onOpenTranscript = if (workspace.accountType == AccountType.UNDERGRADUATE) {
            { context.open(AppRoute.Transcript) }
        } else null,
        jwxt = scoreBundle,
        cache = remember(workspace) { StoreJwappScoreCache(workspace.cache, Dispatchers.IO) },
    )
}

@Composable
private fun KtorTranscriptPage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorPageTranscript, context)
    val scope = rememberCoroutineScope()
    KtorSiteGate(context, LoginType.DZPZ) { workspace ->
        val files = remember(workspace) { workspace.exportedFiles }
        TranscriptScreen(
            source = remember(workspace) { workspace.accounts.transcript(workspace.epoch) },
            onBack = context.back,
            saveSink = remember(workspace) {
                workspace.platform.media.transcriptSaver(workspace.epoch, workspace.accountId, scope, files)
            },
        )
    }
}

@Composable
private fun KtorDegreePage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        DegreeScreen(source = demo.degree, onBack = context.back)
        return
    }
    KtorSiteGate(context, LoginType.JWXT) { workspace ->
        DegreeScreen(
            source = remember(workspace) {
                workspace.accounts.degree(workspace.epoch, workspace.accounts.timetable(workspace.epoch, interactive = true), workspace.cache)
            },
            onBack = context.back,
            onAskAgent = if (!ktorSettings.agentEnabled) null else { forward ->
                context.forwardToAgent(forward)
            },
        )
    }
}

@Composable
private fun KtorSchoolCoursePage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        SchoolCourseScreen(source = demo.student.schoolCourses, onBack = context.back)
        return
    }
    KtorSiteGate(context, LoginType.JWXT) { workspace ->
        SchoolCourseScreen(source = remember(workspace) { workspace.accounts.schoolCourses(workspace.epoch) }, onBack = context.back)
    }
}

@Composable
private fun KtorJudgePage(context: KtorPageContext) {
    val s = DataStrings.current
    if (context.isDemo) return KtorNoDemoPage(s.ktorPageJudge, context)
    KtorSiteGate(context, LoginType.QMS) { workspace ->
        val vm: JudgeViewModel<QmsQuestionnaire> = viewModel(key = "judge-qms-${workspace.epoch}") {
            JudgeViewModel(workspace.accounts.judge(workspace.epoch)) { unfinished, finished ->
                workspace.publishIfCurrent {
                    val strings = DataStrings.current
                    val todos = if (unfinished > 0) {
                        listOf(OwnInbox.todo(InboxCategories.JUDGE, "judge", strings.ktorPageJudge, strings.ktorJudgeUnfinishedTodo(unfinished), AppRoute.Judge.id))
                    } else emptyList()
                    InboxStore.setTodos(InboxCategories.JUDGE, todos, workspace.accountId)
                    val total = unfinished + finished
                    if (total > 0) {
                        val value = if (unfinished == 0) strings.ktorPagesJudgeAllDone else strings.ktorPagesJudgePendingCount(unfinished, total)
                        val detail = if (unfinished == 0) strings.ktorPagesJudgeTermDone else strings.ktorPagesJudgeTotalCount(total)
                        MobileHomeSummaries.push(workspace.cache, AppRoute.Judge, value, detail)
                    } else {
                        workspace.cache.dropJson(MobileHomeSummaries.summaryKey(AppRoute.Judge.id))
                    }
                    KtorSignals.requestHomeRefresh()
                }
            }
        }
        JudgeListScreen(s.ktorPageJudge, vm, context.back)
    }
}

private class KtorRecordingAttendanceSource(
    private val delegate: AttendanceSource,
    private val accountId: String,
    private val postgraduate: Boolean,
    private val isCurrent: () -> Boolean,
    private val onRefreshWidget: () -> Unit,
) : AttendanceSource by delegate {
    override suspend fun getWaterRecords(
        termBh: String?,
        startDate: String,
        endDate: String,
    ): List<AttendanceWaterRecord> {
        val records = delegate.getWaterRecords(termBh, startDate, endDate)
        runCatching { persist(termBh, startDate, records) }
        if (isCurrent()) runCatching(onRefreshWidget)
        return records
    }

    private suspend fun persist(termBh: String?, startDate: String, records: List<AttendanceWaterRecord>) {
        if (records.isEmpty() || !isCurrent()) return
        val terms = delegate.getTermList()
        val bh = termBh ?: delegate.getTermBh()
        val termCode = AttendanceRecordStore.termCodeOf(terms, bh) ?: return
        if (!isCurrent()) return
        val cached = AttendanceRecordStore.load(postgraduate, termCode, accountId)
        val fullScan = startDate.isBlank() || startDate == terms.firstOrNull { it.bh == bh }?.startDate
        AttendanceRecordStore.save(
            postgraduate,
            AttendanceRecordStore.mergedShard(
                termCode = termCode,
                fresh = records,
                cached = cached,
                fullScan = fullScan,
                now = Clock.System.now().toEpochMilliseconds(),
            ),
            accountId,
        )
    }
}

@Composable
private fun KtorAttendancePage(context: KtorPageContext) {
    val demo = context.demo
    val openCheckins = { context.open(AppRoute.Iclassface) }
    if (demo != null) {
        AttendanceScreen(source = demo.student.attendance, onBack = context.back, onOpenIclassface = openCheckins)
        return
    }
    KtorSiteGate(context, LoginType.ATTENDANCE) { workspace ->
        AttendanceScreen(
            source = remember(workspace) {
                KtorRecordingAttendanceSource(
                    delegate = com.xjtu.toolbox.attendance.AppAttendanceSource(
                        workspace.accounts.attendanceSite(workspace.epoch),
                    ),
                    accountId = workspace.accountId,
                    postgraduate = workspace.accountType == AccountType.POSTGRADUATE,
                    isCurrent = workspace::isCurrent,
                    onRefreshWidget = { workspace.platform.refreshWidgets("SmartCard") },
                )
            },
            onBack = context.back,
            onOpenIclassface = openCheckins,
            onOpenFaceCheckIn = com.xjtu.toolbox.attendance.faceCheckInLauncher(workspace.accountType) {
                context.open(AppRoute.FaceCheckIn)
            },
            replayLinks = workspace.schedule.courseLinks,
            onNavigate = context.open,
        )
    }
}

@Composable
private fun KtorIclassfacePage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorPageIclassface, context)
    KtorSiteGate(context, LoginType.ICLASSFACE) { workspace ->
        IclassfaceScreen(source = remember(workspace) { workspace.accounts.checkins(workspace.epoch, interactive = true) }, onBack = context.back)
    }
}

@Composable
private fun KtorSchoolCalendarPage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        SchoolCalendarScreen(source = demo.schoolCalendar, onBack = context.back)
        return
    }
    SchoolCalendarScreen(
        source = remember(context.workspace) {
            SchoolCalendarSourceCore(legacyBody = { keyValueStore("phone").getString("calendar") }) {
                context.platform.publicRequest(it, null)
            }
        },
        onBack = context.back,
        calendarImage = { selectedYear ->
            val files = remember(context.workspace) { context.workspace.exportedFiles }
            com.xjtu.toolbox.calendar.SchoolCalendarImageSlot(
                selectedYear = selectedYear,
                source = context.platform.calendar.images,
            ) { image, bytes ->
                context.platform.calendar.exportCalendarImage(image, bytes, files, context.workspace::isCurrent)
            }
        },
    )
}

@Composable
private fun KtorFitnessPage(context: KtorPageContext) {
    com.xjtu.toolbox.sports.KtorCampusSportsPage(context)
}

// ── 校园生活页 ──

@Composable
private fun KtorCampusCardPage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        CampusCardScreen(
            source = demo.student.campusCard,
            onBack = context.back,
            glass = LocalGlassStyle.current,
            onOpenCoupon = { context.open(AppRoute.Coupon) },
            couponStat = {
                MobileHomeSummaries.read(context.workspace.cache, AppRoute.Coupon.id)?.let {
                    com.xjtu.toolbox.card.CouponEntryStat(it.value, it.detail, it.count ?: 0)
                } ?: com.xjtu.toolbox.card.CouponEntryStat()
            },
            mealReportExport = context.platform.media.mealReportExport(context.workspace::isCurrent),
        )
        return
    }
    KtorSiteGate(context, LoginType.CAMPUS_CARD) { workspace ->
        val cardSnapshot by workspace.card.snapshotFlow.collectAsState()
        val cachedBalance = cardSnapshot?.cardInfo?.balance ?: remember(workspace.accountId) {
            runCatching {
                BalanceCardStore(workspace.accountId).current(todayOnCampus()).balance.takeIf { it >= 0f }?.toDouble()
            }.getOrNull()
        }
        CampusCardScreen(
            source = workspace.card,
            cachedBalance = cachedBalance,
            onBack = context.back,
            glass = LocalGlassStyle.current,
            onOpenCoupon = { context.open(AppRoute.Coupon) },
            onCacheUpdated = { KtorSignals.requestHomeRefresh() },
            onBalanceChanged = { workspace.platform.refreshWidgets("card") },
            couponStat = {
                MobileHomeSummaries.read(workspace.cache, AppRoute.Coupon.id)?.let {
                    com.xjtu.toolbox.card.CouponEntryStat(it.value, it.detail, it.count ?: 0)
                }
            },
            mealReportExport = workspace.platform.media.mealReportExport(workspace::isCurrent),
        )
    }
}

@Composable
internal fun KtorPaymentCodeOverlay(router: AppRouter, context: KtorPageContext, login: SiteLoginHost) {
    if (!router.showPaymentCode || context.isDemo) return
    val workspace = context.workspace
    val close = { router.showPaymentCode = false }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        LoginGate(
            type = LoginType.CAMPUS_CARD,
            title = DataStrings.current.ktorPagePaymentCode,
            cached = false,
            loginState = login,
            onBack = close,
            asCard = true,
        ) {
            DisposableEffect(workspace) {
                val release = workspace.platform.acquireWindowBrightness()
                onDispose(release)
            }
            Box(Modifier.sensitive()) {
                PaymentCodeScreen(
                    source = remember(workspace) { workspace.accounts.paymentCode(workspace.epoch, interactive = true) },
                    selections = remember(workspace) {
                        PaymentSelectionStore(keyValueStore("payment_code" + AccountContext.suffixFor(workspace.accountId)))
                    },
                    onDismiss = close,
                )
            }
        }
    }
}

@Composable
private fun KtorCouponPage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorPageCoupon, context)
    KtorSiteGate(context, LoginType.COUPON) { workspace ->
        CouponScreen(
            source = remember(workspace) { workspace.accounts.coupons(workspace.epoch, interactive = true) },
            onBack = context.back,
            onSummary = { value, detail, count ->
                val summary = mobileCouponSummary(value, detail, count) {
                    MobileHomeSummaries.read(workspace.cache, AppRoute.Coupon.id)?.count
                }
                MobileHomeSummaries.push(workspace.cache, AppRoute.Coupon, summary)
                KtorSignals.requestHomeRefresh()
            },
        )
    }
}

@Composable
private fun KtorLibraryPage(context: KtorPageContext) {
    val demo = context.demo
    if (demo != null) {
        LibraryScreen(source = demo.library, onBack = context.back, demo = true)
        return
    }
    KtorSiteGate(context, LoginType.LIBRARY) { workspace ->
        val libraryHost = workspace.library ?: return@KtorSiteGate
        val hints = remember { keyValueStore("feature_hints") }
        var onScannedSeat by remember { mutableStateOf<((LibraryFocus.Target) -> Unit)?>(null) }
        LibraryScreen(
            source = libraryHost.source,
            onBack = context.back,
            onBookingChanged = { booking, desk ->
                libraryHost.publishBooking(booking, desk)
                if (desk && booking != null) {
                    libraryHost.confirmDeskBooking(booking, com.xjtu.toolbox.platform.elapsedRealtimeMs())
                }
            },
            reAuthenticate = { libraryHost.reAuthenticate() },
            showFirstUseHint = !hints.getBoolean("library_hint_shown", false),
            onFirstUseHintRead = { hints.putBoolean("library_hint_shown", true) },
            onScan = { onSeat -> onScannedSeat = onSeat },
            initialTimer = remember(workspace) {
                workspace.platform.notifications.loadLibraryTimer(workspace.accountId)
            },
            onTimerChanged = { timer ->
                workspace.platform.notifications.saveLibraryTimer(workspace.accountId, timer)
                KtorCampusLiveActivity.notifyChanged()
            },
        )
        // Full-screen dialog ensures bottom-bar Library receives the scanned seat directly without pushing a duplicate route.
        onScannedSeat?.let { onSeat ->
            KtorLibraryQrOverlay(
                context = context,
                onDismiss = { onScannedSeat = null },
                onSeat = { target ->
                    onScannedSeat = null
                    onSeat(target)
                },
            )
        }
    }
}

@Composable
private fun KtorLibraryQrOverlay(
    context: KtorPageContext,
    onDismiss: () -> Unit,
    onSeat: (LibraryFocus.Target) -> Unit,
) {
    val camera = context.platform.qrCamera
    var granted by remember { mutableStateOf<Boolean?>(null) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            when (granted) {
                null -> camera.RequestPermission { ok ->
                    granted = ok
                    if (!ok) onDismiss()
                }
                true -> camera.Preview(
                    modifier = Modifier.fillMaxSize(),
                    onResult = { code ->
                        val qr = parseLibrarySeatQr(code)
                        if (qr == null) {
                            onDismiss()
                            showFailure(DataStrings.current.ktorLibraryInvalidSeatQr)
                        } else {
                            onSeat(qr.focusTarget())
                        }
                    },
                    onFailure = onDismiss,
                )
                false -> Unit
            }
            AppIconButton(
                onClick = onDismiss,
                modifier = Modifier.align(Alignment.TopStart).padding(top = 48.dp, start = 12.dp),
            ) {
                Icon(Icons.Default.Close, contentDescription = DataStrings.current.ktorCancel, tint = Color.White)
            }
        }
    }
}

@Composable
private fun KtorVenuePage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorPageVenue, context)
    KtorSiteGate(context, LoginType.VENUE) { workspace ->
        MobileVenuePage(
            source = remember(workspace) {
                workspace.accounts.venues(workspace.epoch)
            },
            onBack = context.back,
            onOpenBrowser = { url, then -> context.open(AppRoute.Browser(url, then)) },
        )
    }
}

@Composable
private fun KtorEmptyRoomPage(context: KtorPageContext) {
    val demo = context.demo
    val prefs = remember { keyValueStore("empty_room") }
    EmptyRoomScreen(
        source = remember(demo, context.workspace) {
            demo?.emptyRooms ?: context.workspace.ktorSchedule?.roomPage ?: publicRoomSource(ktorCampusPublicClient)
        },
        accountType = if (demo != null) null else context.workspace.accountType,
        onBack = context.back,
        showCdnTip = demo == null && !prefs.getBoolean("empty_room_cdn_tip", false),
        onCdnTipRead = { prefs.putBoolean("empty_room_cdn_tip", true) },
        requestSeatReminder = if (demo != null) null else remember(context.workspace) {
            context.platform.notifications.seatReminderRequest(context.workspace.scope, context.workspace::isCurrent)
        },
    )
}

@Composable
private fun KtorYellowPagePage(context: KtorPageContext) {
    val s = DataStrings.current
    YellowPageScreen(
        api = remember(context.workspace) { mobileYellowPageApi(ktorCampusPublicClient, context.workspace.cache) },
        onBack = context.back,
        errorText = { it.message ?: s.ktorYellowPageLoadFailed },
    )
}

@Composable
private fun KtorSsActivityPage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(CampusStrings.current.ssActivityTitle, context)
    KtorSiteGate(context, LoginType.SS) { workspace ->
        SsActivityScreen(
            source = remember(workspace) { workspace.accounts.activitySite(workspace.epoch) },
            onBack = context.back,
            onOpenWeb = context::openWeb,
            locate = { context.platform.foregroundFix(radius = 200) },
        )
    }
}

@Composable
private fun KtorFacultyPage(context: KtorPageContext) {
    val transport = remember { FacultyKtor(ktorCampusPublicClient.engine) }
    val images = remember(transport) { FacultyImages(transport) }
    DisposableEffect(transport) { onDispose { transport.close() } }
    FacultyScreen(
        source = remember(transport) { FacultyDirectSource(transport) },
        onBack = context.back,
        onOpenUrl = context::openWeb,
        photo = { member, modifier ->
            val url = FacultyUrls.absoluteUrl(member.picUrl)
            key(images, url) {
                val bmp by produceState<ImageBitmap?>(images.cached(url)) {
                    if (value != null || url.isBlank()) return@produceState
                    value = try {
                        images.load(url)
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // 头像是可选内容，限流或解码失败时保留占位，重进页面仍可重试。
                        null
                    }
                }
                bmp?.let { Image(it, contentDescription = null, modifier = modifier) }
            }
        },
    )
}

private fun KtorPageContext.forwardToAgent(forward: AgentForward) {
    workspace.openAgentPrompt(forward.text, forward.snapshot, draftOnly = true, label = forward.label) {
        open(AppRoute.Agent)
    }
}

@Composable
private fun KtorNotificationPage(context: KtorPageContext) {
    val demo = context.demo != null
    val source = remember {
        com.xjtu.toolbox.notification.AppNoticeSource(
            com.xjtu.toolbox.notification.NotificationApi(
                com.xjtu.toolbox.notification.KtorNoticePages(ktorCampusPublicClient),
            ),
        )
    }
    NotificationScreen(
        source = source,
        onBack = context.back,
        onNavigate = context.open,
        onAskAgent = if (!ktorSettings.agentEnabled) null else { forward ->
            context.forwardToAgent(forward)
        },
        preferences = remember(demo) { if (demo) keyValueStore("notification_sources_demo") else null },
        article = if (demo) null else { link, close ->
            val paneContext = remember(context, close) {
                KtorPageContext(context.workspace, close, context.open, context.navigator, context.tabs, context.tabId)
            }
            KtorBrowserPage(paneContext, AppRoute.Browser(link))
        },
    )
}

@Composable
private fun KtorInboxPage(context: KtorPageContext) {
    val workspace = context.workspace
    val demo = context.demo != null
    val source = remember(workspace, demo) {
        if (demo || !workspace.isLoggedIn) {
            object : InboxSource {
                override suspend fun refresh(account: String?) {}
                override fun isDue(account: String?, now: Long): Boolean = false
            }
        } else {
            workspace.accounts.schoolInbox(
                workspace.epoch,
                workspace.accountId,
                silent = false,
                online = { workspace.platform.isOnline() != false },
            )
        }
    }
    val termStart by produceState<LocalDate?>(null, workspace) {
        value = withContext(Dispatchers.IO) {
            runCatching { ScheduleCache.readCurrentTermSchedule(workspace.cache)?.start }.getOrNull()
        }
    }
    InboxScreen(
        source = source,
        onBack = context.back,
        onOpen = { id -> appRouteOf(id)?.let(context.open) },
        account = if (demo) DEMO_ACCOUNT_ID else workspace.accountId.ifEmpty { null },
        onAskPidai = if (!ktorSettings.agentEnabled) null else { item ->
            workspace.openAgentPrompt(
                DataStrings.current.ktorInboxAskPidai(item.title),
                snapshot = DataStrings.current.ktorInboxSnapshot(item.title, item.body),
            ) { context.open(AppRoute.Agent) }
        },
        onForwardToAgent = if (!ktorSettings.agentEnabled) null else { forward ->
            context.forwardToAgent(forward)
        },
        termStart = termStart,
    )
}

// ── 学习资料页 ──

@Composable
private fun KtorLmsPage(context: KtorPageContext, route: AppRoute.Lms) {
    val demo = context.demo
    if (demo != null) {
        LmsScreen(
            source = demo.lms,
            initialCourseId = route.courseId,
            initialActivityId = route.activityId,
            initialBulletinId = route.bulletinId,
            initialMessages = route.messages,
            onBack = context.back,
        )
        return
    }
    KtorSiteGate(context, LoginType.LMS) { workspace ->
        val source = workspace.foregroundLms ?: return@KtorSiteGate
        val hints = remember { keyValueStore("feature_hints") }
        val lmsScope = rememberCoroutineScope()
        var lmsWebOpen by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
        CompositionLocalProvider(LocalLmsRoute provides route) {
            LmsScreen(
                source = source,
                initialCourseId = route.courseId,
                initialActivityId = route.activityId,
                initialBulletinId = route.bulletinId,
                initialMessages = route.messages,
                onBack = context.back,
                cacheStore = workspace.lmsCache,
                showFirstUseHint = !hints.getBoolean("lms_hint_shown", false),
                onFirstUseHintRead = { hints.putBoolean("lms_hint_shown", true) },
                onAskAgent = if (!ktorSettings.agentEnabled) null else { forward ->
                    context.forwardToAgent(forward)
                },
                onOpenUrl = { url ->
                    if (lmsWebOpen?.isActive != true) {
                        lmsWebOpen = lmsScope.launch {
                            try {
                                workspace.directory?.warmUpSso()
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                            }
                            context.openWeb(url)
                        }
                    }
                },
                files = remember(workspace) { workspace.exportedFiles },
                videoPlayer = remember(workspace) { workspace.platform.media.createVideoPlayer(ownsAccount = workspace::isCurrent) },
                classroomPlayer = { task, onClose ->
                    if (com.xjtu.toolbox.lms.LmsClassroomTask.allowsPage(task.url)) {
                        val page = remember(workspace, task.url) {
                            workspace.platform.browser.openPage(
                                KtorBrowserOpenSpec(
                                    startUrl = task.url,
                                    thenUrl = "",
                                    staticLink = false,
                                    epoch = workspace.epoch,
                                    accountId = workspace.accountId,
                                ),
                                KtorLmsIdentity(),
                            )
                        }
                        KtorEmbeddedBrowserView(page, workspace, onClose, classroom = true)
                    } else {
                        LaunchedEffect(task.url) {
                            showBriefMessage(DataStrings.current.ktorBrowserActionUnavailable)
                            onClose()
                        }
                    }
                },
                homeworkScope = workspace.scope,
                onHomeworkSubmitted = { course, activity ->
                    withContext(Dispatchers.IO) {
                        if (workspace.accountId.isNotEmpty() && workspace.isCurrent()) {
                            val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                            val current = LmsDeadlineCache.load(workspace.accountId)
                            val updated = current.map { item ->
                                if (item.courseId == course && item.activityId == activity && !item.exam && item.fetchedAt <= nowMs) {
                                    item.copy(submitted = true, fetchedAt = nowMs)
                                } else item
                            }
                            if (updated != current) {
                                LmsDeadlineCache.save(updated, workspace.accountId)
                            }
                        }
                    }
                    KtorSignals.scheduleChanged()
                    workspace.platform.refreshWidgets("todo")
                },
            )
        }
    }
}

@Composable
private fun KtorTextbookPage(context: KtorPageContext, route: AppRoute) {
    val demo = context.demo
    if (demo != null) {
        val textbooks = remember(demo) { DemoTextbooks(demo) }
        TextbookScreen(
            source = textbooks,
            termTextbooks = textbooks,
            onBack = context.back,
            onOpenBook = { ssno, title -> context.open(AppRoute.Jiaocai1Reader(ssno, title)) },
            onUnavailableLibrary = { showBriefMessage(DataStrings.current.ktorDemoNoOnlineTextbooks) },
        )
        return
    }
    val workspace = context.workspace
    val offline = remember { workspace.platform.isOnline() == false }
    if (offline || !workspace.isLoggedIn) {
        KtorTextbooksBody(context, route, online = false)
    } else {
        KtorSiteGate(context, LoginType.JIAOCAI) { KtorTextbooksBody(context, route, online = true) }
    }
}

@Composable
private fun KtorTextbooksBody(context: KtorPageContext, route: AppRoute, online: Boolean) {
    val workspace = context.workspace
    val entry = remember(route, online) { MobileTextbookEntry(route, hasCredentials = online, navigate = context.open) }
    val bridge = workspace.platform.textbooks
    val importScope = rememberCoroutineScope()
    MobileTextbookPage(
        catalog = remember(workspace, online) {
            if (online) workspace.accounts.textbooks(workspace.epoch) else null
        },
        library = remember(workspace, online) {
            if (online) {
                workspace.accounts.textbookLibrary(
                    epoch = workspace.epoch,
                    disk = bridge.disk(workspace.accountId),
                )
            } else null
        },
        localPdf = remember(workspace) { bridge.createLocalPdfStore() },
        shelf = bridge.shelf,
        cache = workspace.cache,
        termTextbooks = remember(workspace) {
            object : JiaocaiTermTextbooks {
                override suspend fun currentTerm() = withContext(Dispatchers.IO) { workspace.cache.currentTermTextbooks() }
            }
        },
        libraryKey = ":${workspace.epoch}",
        initialTab = entry.initialTab,
        authExpiredRoute = route,
        onBack = context.back,
        onOpenBook = entry.onOpenBook,
        importPicker = { shelf ->
            { importScope.launch { importShelfPdf(errorMessage = { it.message }) { bridge.importLocalPdf(shelf) } } }
        },
    )
}

@OptIn(ExperimentalEncodingApi::class)
@Composable
private fun KtorTextbookReaderPage(context: KtorPageContext, route: AppRoute.Jiaocai1Reader) {
    val workspace = context.workspace
    val bridge = workspace.platform.textbooks
    val bookTitle = route.title.ifBlank { route.ssno }
    MobileTextbookReader(
        route = route,
        localPdf = remember(route.ssno) { bridge.createLocalPdfStore() },
        shelf = bridge.shelf,
        onBack = context.back,
        onAskAgent = if (!ktorSettings.agentEnabled) null else ask@{ pageLabel, loadPage ->
            if (!workspace.isCurrentAgentSession()) return@ask
            val bytes = loadPage()
            if (!workspace.isCurrentAgentSession()) return@ask
            val snapshotPath = if (bytes != null && bytes.isNotEmpty()) {
                val dataUri = "data:image/jpeg;base64," + Base64.Default.encode(bytes)
                workspace.agent.savePageSnapshot(dataUri)
            } else null
            if (bytes != null && snapshotPath == null) {
                showFailure(DataStrings.current.ktorPagesTextbookImageFailed)
                return@ask
            }
            workspace.openAgentPrompt(
                text = DataStrings.current.ktorPagesTextbookAskPrompt(bookTitle, pageLabel),
                draftOnly = true,
                images = listOfNotNull(snapshotPath),
                label = DataStrings.current.ktorPagesTextbookPageLabel,
            ) { context.open(AppRoute.Agent) }
        },
    ) { show ->
        if (context.isDemo) {
            show(null)
        } else {
            KtorSiteGate(context, LoginType.JIAOCAI) { ws ->
                show(
                    remember(ws) {
                        ws.accounts.textbookLibrary(
                            epoch = ws.epoch,
                            disk = bridge.disk(ws.accountId),
                        )
                    },
                )
            }
        }
    }
}

@Composable
private fun KtorZyxfPage(context: KtorPageContext) = ZyxfRoutePage(context.back) { frame ->
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val ownerId = if (workspace.isDemo || !workspace.isLoggedIn) null else workspace.accountId
    val studyHandle = remember(workspace, ownerId) {
        workspace.platform.media.createStudyHost(workspace.epoch, ownerId, scope)
    }
    val vm: ZyxfBrowseViewModel = viewModel(key = "zyxf-page-${workspace.isDemo}-${workspace.epoch}") {
        ZyxfBrowseViewModel(studyHandle.host)
    }
    ZyxfBrowseScreen(
        vm = vm,
        searchField = { query, onQueryChange, onSearch ->
            val backdrop = rememberGlassBackdrop(parent = LocalWallpaperBackdrop.current.liveSource(), sampleOnly = true)
            val state = rememberGlassSearchBarState(expanded = true)
            Box(Modifier.fillMaxWidth()) {
                Box(
                    Modifier
                        .matchParentSize()
                        .glassBackdrop(backdrop)
                        .background(pageBackgroundColor),
                )
                SearchBar(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    state = state,
                    query = query,
                    onQueryChange = onQueryChange,
                    onExpandedChange = {},
                    showCancel = false,
                    requestFocusOnExpand = false,
                    placeholder = DataStrings.current.zyxfSearchPlaceholder,
                    cancelText = DataStrings.current.ktorCancel,
                    clearDescription = DataStrings.current.ktorStudySearchClear,
                    dark = LocalIsDarkTheme.current,
                    backdrop = backdrop,
                    onSearch = onSearch,
                )
            }
        },
        contentPadding = PaddingValues(bottom = frame.bottomPadding),
        scrollBehavior = frame.scrollBehavior,
        contentTopPadding = frame.topPadding,
        searchInTopBar = false,
        onLocateDownload = { ref -> context.open(AppRoute.DownloadManager(focusFileUri = ref)) },
    )
}

@Composable
private fun KtorDownloadsPage(context: KtorPageContext, route: AppRoute.DownloadManager) {
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val replays = remember(workspace) {
        workspace.platform.media.createReplayDownloads(workspace.epoch, workspace.accountId, scope) { id ->
            val lms = workspace.lms ?: error(DataStrings.current.ktorSessionExpired)
            lms.activityDetail(id)
        }
    }
    val files = workspace.exportedFiles
    var playing by remember(replays) { mutableStateOf<VideoPlayRequest?>(null) }
    val player = remember(replays) {
        workspace.platform.media.createVideoPlayer(allowLocalReplay = replays::canPlayLocal, ownsAccount = workspace::isCurrent)
    }
    DownloadManagerScreen(
        host = replays.manager,
        onBack = context.back,
        dirInfo = remember(workspace) { workspace.platform.media.downloadDirInfo(hasReplayDirectory = true) },
        files = files,
        onPlayTask = { task ->
            val request = replays.playback(task)
            if (request == null) showBriefMessage(DataStrings.current.ktorDownloadLocalMissing) else playing = request
        },
        focusFileUri = route.focusFileUri,
    )
    playing?.let { request -> player.Play(request) { playing = null } }
}

// ── 网页、目录、社区与其他 ──

@Composable
private fun KtorBrowserPage(context: KtorPageContext, route: AppRoute.Browser) {
    val workspace = context.workspace
    val handoff = remember(workspace.epoch, route.url) {
        KtorBrowserHandoffBus.consume(workspace.epoch, route.url)
    }
    val page = remember(workspace, route) {
        workspace.platform.browser.openPage(
            KtorBrowserOpenSpec(
                startUrl = route.url,
                thenUrl = route.then,
                staticLink = route.external,
                epoch = workspace.epoch,
                accountId = if (workspace.isDemo) null else workspace.accountId,
                handoff = handoff,
            ),
            KtorLmsIdentity(),
        )
    }
    KtorEmbeddedBrowserView(
        page = page,
        workspace = workspace,
        onBack = context.back,
        onAskAgent = if (!ktorSettings.agentEnabled) null else { forward ->
            context.forwardToAgent(forward)
        },
    )
}

internal fun buildBrowserAgentForward(
    title: String,
    actionUrl: String?,
    isWebVpn: Boolean,
): AgentForward? {
    val target = actionUrl?.trim().orEmpty()
    if (target.isEmpty() || (!target.startsWith("https://", ignoreCase = true) && !target.startsWith("http://", ignoreCase = true))) return null
    return AgentForward.webPage(
        title = title.ifBlank { target },
        url = target,
        pageText = "",
        needsLogin = isWebVpn,
    )
}

@Composable
internal fun KtorEmbeddedBrowserView(
    page: MobileEmbeddedBrowserPage,
    workspace: KtorWorkspace,
    onBack: () -> Unit,
    classroom: Boolean = false,
    allowDesktop: Boolean = true,
    onAskAgent: ((AgentForward) -> Unit)? = null,
) {
    val dark = LocalIsDarkTheme.current
    val scope = rememberCoroutineScope()
    val shareLink = rememberShareLink()
    val s = DataStrings.current
    val isWebVpn = page.url.contains("webvpn.xjtu.edu.cn", ignoreCase = true)
    val askAgentAction: (() -> Unit)? = onAskAgent?.let { callback ->
        {
            val forward = buildBrowserAgentForward(
                title = page.title,
                actionUrl = page.actionUrl(workspace.vpn),
                isWebVpn = isWebVpn,
            )
            if (forward == null) {
                showBriefMessage(s.ktorBrowserActionUnavailable)
            } else {
                callback(forward)
            }
        }
    }
    if (classroom) PidaiHideOrb()
    LaunchedEffect(page, page.attempt) { page.show() }
    LaunchedEffect(page, dark) { page.updateArea(dark) }
    BackHandler(enabled = true, onBack = onBack)
    Column(Modifier.fillMaxSize().background(DzhzTheme.colors.page)) {
        if (!classroom) {
            MobileBrowserToolbar(
                currentUrl = page.url,
                title = page.title,
                vpn = workspace.vpn,
                isWebVpn = isWebVpn,
                progress = page.progress,
                desktop = allowDesktop && page.desktop,
                siteDark = BrowserPreferences.darkChoice(page.url, dark, page.siteDark),
                onClose = onBack,
                onRefresh = page::retry,
                onToggleDesktop = { if (allowDesktop) page.toggleDesktop() },
                onToggleSiteDark = page::toggleDark,
                onShare = {
                    val target = page.actionUrl(workspace.vpn)
                    if (target == null) showBriefMessage(s.ktorBrowserActionUnavailable)
                    else shareLink(page.shareTitle(target), target)
                },
                onAskAgent = askAgentAction,
                onUseWebVpn = if (!workspace.isDemo && page.canUseVpn && !isWebVpn) ({
                    val target = workspace.vpn.toVpnUrl(page.url)
                    if (target.isNotBlank() && target != page.url) {
                        page.load(target)
                    }
                }) else null,
                onExternal = {
                    val target = page.actionUrl(workspace.vpn) ?: page.url
                    scope.launch { workspace.platform.openExternalBrowser(target) }
                },
                onMenuExpandedChange = { page.menuOpen = it },
            )
        }
        Box(
            Modifier.weight(1f).fillMaxWidth().onGloballyPositioned { coords ->
                page.bounds = coords.boundsInWindow()
            },
        ) {
            page.failure?.let { msg ->
                MobileBrowserError(
                    message = msg,
                    retry = page::retry,
                    openOriginal = {
                        val target = page.actionUrl(workspace.vpn) ?: page.url
                        scope.launch { workspace.platform.openExternalBrowser(target) }
                    },
                )
            }
        }
    }
}

@Composable
private fun KtorOfficialServicesPage(context: KtorPageContext) {
    if (context.isDemo) return KtorNoDemoPage(DataStrings.current.ktorPageOfficialServices, context)
    KtorSiteGate(context, LoginType.YWTB) { workspace ->
        val directory = workspace.directory ?: return@KtorSiteGate
        val open: (String) -> Unit = { url ->
            directory.openInBrowser(url, pageVisible = { true }) {
                val handoff = directory.browserSession(it, BrowserLoginScope.DIRECTORY_TAP)
                KtorBrowserHandoffBus.put(workspace.epoch, it, handoff)
                context.open(AppRoute.Browser(it))
            }
        }
        OfficialServicesDirectoryScreen(
            vm = viewModel { OfficialServicesDirectoryViewModel(directory) },
            onBack = context.back,
            onOpen = open,
            toVpnUrl = workspace.vpn::toVpnUrl,
            cleartextAllowed = ::isSchoolHost,
            showMessage = ::showBriefMessage,
            renderIcon = { url, tint, modifier, loaded ->
                val icon by produceState(directory.cachedIcon(url), url, directory) {
                    if (value == null) value = directory.icon(url)
                }
                SideEffect { loaded(icon != null) }
                icon?.let { Image(it, contentDescription = null, modifier = modifier, colorFilter = tint) }
            },
            warmUpKey = workspace,
            warmUpSso = { directory.warmUpSso() },
            resolveOffCampus = { directory.offCampus(ktorSettings.networkMode) },
            topBarActions = { openAfterWarmUp ->
                GlassToolbarActionButton(onClick = { openAfterWarmUp(OfficialServicesQuery.ORIGIN) }) {
                    Icon(
                        Icons.Outlined.OpenInBrowser,
                        contentDescription = DataStrings.current.ktorPagesOfficialOpenMobileXjtu,
                        modifier = Modifier.size(22.dp),
                    )
                }
            },
        )
    }
}

@Composable
private fun KtorCommunityPage(context: KtorPageContext, postNumber: Int?) {
    val s = DataStrings.current
    if (context.isDemo) return KtorNoDemoPage(s.ktorPageCommunity, context)
    val client = communityClient ?: return KtorPageBox {
        ErrorState(message = s.ktorCommunityNotInitialized, onRetry = null, modifier = Modifier.fillMaxSize())
    }
    val session = remember { SecureGithubSession.available() } ?: return KtorPageBox {
        ErrorState(message = s.ktorCredentialServiceRetry, onRetry = null, modifier = Modifier.fillMaxSize())
    }
    val auth = remember(client) { GithubOAuthDeviceAuthRepository(client, CommunityRepo.CLIENT_ID) }
    val diagnostics = remember(context.platform) {
        { ktorDiagnosticsText(context.platform) }
    }
    CompositionLocalProvider(com.xjtu.toolbox.community.LocalCommunityDiagnostics provides diagnostics) {
        CommunityScreen(
            session = session,
            deviceAuth = auth,
            onBack = context.back,
            discussionNumber = postNumber,
        )
    }
}

@Composable
private fun KtorMatchPage(context: KtorPageContext) {
    val s = DataStrings.current
    if (context.isDemo || !context.workspace.isLoggedIn) return KtorNoDemoPage(s.ktorPageMatch, context)
    val workspace = context.workspace
    val schedule = workspace.ktorSchedule ?: return KtorNoDemoPage(s.ktorPageMatch, context)
    MobileMatchScreen(
        host = remember(workspace) {
            KtorMatchHost(
                schedule = schedule,
                card = workspace.card,
                profile = { workspace.accounts.profileFor(workspace.epoch, workspace.accountId)?.value },
            )
        },
        camera = workspace.platform.qrCamera,
        onBack = context.back,
        pickCodeFromImage = {
            scanMatchQrImage { workspace.platform.pickSystemPhotos(maxCount = 1, maxEdge = 1600).firstOrNull() }
        },
        isCurrent = workspace::isCurrent,
    )
}

private object KtorBrowserHandoffBus {
    private var epoch: Long = -1L
    private var url: String = ""
    private var handoff: com.xjtu.toolbox.account.BrowserSessionHandoff? = null

    fun put(epoch: Long, url: String, value: com.xjtu.toolbox.account.BrowserSessionHandoff) {
        this.epoch = epoch
        this.url = url
        this.handoff = value
    }

    fun consume(epoch: Long, url: String): com.xjtu.toolbox.account.BrowserSessionHandoff? {
        val current = handoff
        val match = current != null && this.epoch == epoch && this.url == url
        this.epoch = -1L
        this.url = ""
        this.handoff = null
        return if (match) current else null
    }
}

private fun ktorDiagnosticsText(platform: KtorMobilePlatform): String {
    val device = runCatching { platform.profile.readFeedbackDevice() }.getOrNull()
    return listOfNotNull(
        platform.profile.deviceDiagnosticsLabel.takeIf { it.isNotBlank() },
        device?.model?.takeIf { it.isNotBlank() }?.let { "设备型号：$it" }, // l10n-ignore
        device?.system?.takeIf { it.isNotBlank() }?.let { "系统版本：$it" }, // l10n-ignore
    ).joinToString("\n")
}

@Composable
private fun KtorGamePage(context: KtorPageContext, route: AppRoute) {
    val back = context.back
    if (route != AppRoute.Games) {
        DisposableEffect(context.platform) {
            context.platform.game.setAudioForeground(true)
            onDispose { context.platform.game.setAudioForeground(false) }
        }
    }
    when (route) {
        AppRoute.Games -> GamesScreen(
            onBack = back,
            onNavigate = context.open,
            supportsOnline = true,
            canOpen = { it.id in KTOR_OPENABLE_ROUTE_IDS },
        )
        AppRoute.Game2048 -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("2048") // l10n-ignore
            Gpa2048Screen(onBack = back)
        }
        AppRoute.GameMerge -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("合成") // l10n-ignore
            KtorMergeGamePage(context)
        }
        AppRoute.GameBlocks -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("方块") // l10n-ignore
            BlocksScreen(onBack = back)
        }
        AppRoute.GameHop -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("跳一跳") // l10n-ignore
            val landmarks by produceState<List<ImageBitmap>>(emptyList()) {
                value = runCatching { context.platform.game.hopLandmarks() }.getOrDefault(emptyList())
            }
            HopScreen(onBack = back, landmarkImages = landmarks)
        }
        AppRoute.GameGomoku -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("五子棋") // l10n-ignore
            val lobby = rememberKtorOnlineLobby(context.platform)
            GomokuScreen(onBack = back, onlineLobby = lobby)
        }
        AppRoute.GameGo -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("围棋") // l10n-ignore
            val lobby = rememberKtorOnlineLobby(context.platform)
            GoScreen(onBack = back, onlineLobby = lobby)
        }
        AppRoute.GameXiangqi -> {
            com.xjtu.toolbox.termreport.TrackGamePlaytime("象棋") // l10n-ignore
            val lobby = rememberKtorOnlineLobby(context.platform)
            XiangqiScreen(onBack = back, onlineLobby = lobby)
        }
        else -> KtorUnsupportedScreen(route, back)
    }
}

@Composable
private fun KtorMergeGamePage(context: KtorPageContext) {
    val platform = context.platform
    val back = context.back
    val session = remember { MergeGameSession() }
    var restart by remember { mutableIntStateOf(0) }
    val flow = rememberMergeGameFlow(session, back) { restart++ }
    val owner = LocalLifecycleOwner.current
    var resumed by remember(owner) { mutableStateOf(owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, _ ->
            resumed = owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    val dark = LocalIsDarkTheme.current
    val background = Color(if (dark) 0xFF0E141D else 0xFFEAF1FF)
    val paused = !resumed || flow.menuShown || Leaderboard.sheet != null || Leaderboard.renaming != null
    val display = MergeDisplay(dark, paused, restart, background)
    val leave by rememberUpdatedState { platform.game.onMergeRendererLost(back) }
    val surface = remember(session) { platform.game.createSurface(session) { leave() } }
    val visible = LocalPageVisible.current.value
    var bounds by remember { mutableStateOf(Rect.Zero) }
    LaunchedEffect(surface, bounds, display, visible) {
        if (!bounds.isEmpty) {
            surface.display(bounds, display.copy(paused = display.paused || !visible))
        }
    }
    DisposableEffect(surface) {
        onDispose { surface.close() }
    }
    Column(Modifier.fillMaxSize().background(background)) {
        MergeGameTopBar(flow, background)
        Box(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.navigationBars)
                .onGloballyPositioned { bounds = it.boundsInWindow() }
        ) {
            if (visible && !surface.ready) {
                LoadingState(message = null, modifier = Modifier.fillMaxSize())
            }
        }
    }
    flow.Overlays()
}
