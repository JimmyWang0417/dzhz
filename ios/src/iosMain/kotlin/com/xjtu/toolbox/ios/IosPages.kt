package com.xjtu.toolbox.ios

import io.github.dzhz.ui.nav.PageTransition
import io.github.dzhz.ui.nav.PageEntries
import androidx.compose.runtime.Composable
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.ScheduleRoutePage
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.mobilePage
import kotlin.reflect.KClass

/**
 * 登记能进返回栈的页，每种路由都要有：没登记的一打开就会出错。
 * 画什么见 [IosPage]；这一端没有的落到「iOS 暂不支持」，不先登录。
 */
internal fun PageEntries.iosPageEntries(
    host: IosPageHost,
    context: IosPageContext,
    expand: (KClass<out AppRoute>) -> PageTransition,
) = with(IosEntries(host, context, expand)) {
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

    unsupported<AppRoute.StudentInfo>()
    unsupported<AppRoute.SchoolLinks>()
    page<AppRoute.Plugins>()
    page<AppRoute.Plugin>()
    page<AppRoute.PluginWeb>()
    page<AppRoute.PluginTools>()
    page<AppRoute.PluginDetail>()
}

private class IosEntries(
    val host: IosPageHost,
    val context: IosPageContext,
    val expand: (KClass<out AppRoute>) -> PageTransition,
) {
    inline fun <reified T : AppRoute> PageEntries.page() =
        mobilePage<T>(host, expand(T::class)) { route -> IosPage(context, route) }

    inline fun <reified T : AppRoute> PageEntries.unsupported() =
        entry<T>(transition = expand(T::class)) { route -> IosUnsupportedScreen(route, context.back) }
}

/**
 * 每种路由画什么。接进来的页要同时登记到 [IOS_OPENABLE_ROUTE_IDS] 和 [iosPageEntries]。
 * 每一页自己分演示与真实数据：先看 `context.demo`，再过 [IosSiteGate] 拿会话。付款码是盖在页面上的一层，见 [IosPaymentCodeOverlay]。
 */
@Composable
internal fun IosPage(context: IosPageContext, route: AppRoute) {
    when (route) {
        AppRoute.Settings -> IosSettingsPage(context)
        AppRoute.Accounts -> IosAccountsPage(context)
        // 底栏那几格被用户移出底栏后，作为普通页压栈
        AppRoute.Schedule -> ScheduleRoutePage(context.back) { frame, header -> IosScheduleContent(context, frame, header) }
        AppRoute.Agent -> AgentRoutePage(context.back) { frame, header ->
            IosAgentContent(context.workspace, context.open, frame, header)
        }
        AppRoute.Zyxf -> IosZyxfPage(context)

        // 教务
        AppRoute.JwappScore -> IosScorePage(context)
        AppRoute.Transcript -> IosTranscriptPage(context)
        AppRoute.DegreeProgress -> IosDegreePage(context)
        AppRoute.SchoolCourse -> IosSchoolCoursePage(context)
        AppRoute.Judge -> IosJudgePage(context)
        AppRoute.Attendance -> IosAttendancePage(context)
        AppRoute.FaceCheckIn -> IosFaceCheckInPage(context)
        AppRoute.Iclassface -> IosIclassfacePage(context)
        AppRoute.SchoolCalendar -> IosSchoolCalendarPage(context)
        AppRoute.Fitness -> IosFitnessPage(context)
        AppRoute.Certificates -> IosCertificatesPage(context)

        // 校园生活
        AppRoute.CampusCard -> IosCampusCardPage(context)
        AppRoute.Coupon -> IosCouponPage(context)
        AppRoute.Library -> IosLibraryPage(context)
        AppRoute.Venue -> IosVenuePage(context)
        AppRoute.EmptyRoom -> IosEmptyRoomPage(context)
        AppRoute.CampusBus -> IosBusPage(context)
        AppRoute.YellowPage -> IosYellowPagePage(context)
        is AppRoute.CampusMap -> com.xjtu.toolbox.campusmap.CampusMapScreen(route.place, context.back, locate = { IosLocation.current() })
        AppRoute.Faculty -> IosFacultyPage(context)
        AppRoute.Notification -> IosNotificationPage(context)
        AppRoute.Inbox -> IosInboxPage(context)
        AppRoute.SsActivity -> IosSsActivityPage(context)

        // 学习资料
        is AppRoute.Lms -> IosLmsPage(context, route)
        AppRoute.Jiaocai, AppRoute.Jiaocai1 -> IosTextbookPage(context, route)
        is AppRoute.Jiaocai1Reader -> IosTextbookReaderPage(context, route)
        is AppRoute.DownloadManager -> IosDownloadsPage(context, route)

        // 网页
        is AppRoute.Browser -> IosBrowserPage(context, route)
        is AppRoute.OfficialServices -> IosOfficialServicesPage(context, route.find)
        AppRoute.WebVpnConverter -> IosWebVpnPage(context)

        // 社区与其他
        AppRoute.Community -> IosCommunityPage(context, null)
        is AppRoute.CommunityPost -> IosCommunityPage(context, route.number)
        AppRoute.Feedback -> IosFeedbackPage(context)
        AppRoute.Match -> IosMatchPage(context)
        AppRoute.QrScan -> IosQrScanPage(context)
        AppRoute.Tips -> IosTipsPage(context)
        AppRoute.TermReport -> IosTermReportPage(context)
        is AppRoute.NoticeDetail -> IosNoticeDetailPage(context, route)
        AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks, AppRoute.GameHop,
        AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi -> IosGamePage(context, route)

        // 插件
        AppRoute.Plugins -> IosPluginsPage(context)
        is AppRoute.Plugin -> IosPluginRunPage(context, route.pluginId, route.page)
        is AppRoute.PluginWeb -> IosPluginWebPage(context, route.pluginId)
        is AppRoute.PluginTools -> IosPluginToolsPage(context, route.pluginId)
        is AppRoute.PluginDetail -> IosPluginDetailPage(context, route.pluginId)

        else -> IosUnsupportedScreen(route, context.back)
    }
}
