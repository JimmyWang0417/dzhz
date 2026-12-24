package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.bus.BusScreen
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.degree.DegreeScreen
import com.xjtu.toolbox.demo.DEMO_UNAVAILABLE
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScoreSupplement
import com.xjtu.toolbox.demo.DemoTextbooks
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.demo.withDemoCapabilities
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.jiaocai.TextbookScreen
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.tips.TipsScreen

/**
 * 路由表。接进来的页要同时登记到 [IOS_OPENABLE_ROUTE_IDS]，其余一律落到「iOS 暂不支持」。
 *
 * 现在只有演示数据。直连学校做好以后，各页照桌面的写法换成 `demo?.xxx ?: 真实数据源`，页面本身不用动。
 */
@Composable
internal fun IosPage(
    options: DemoAccountSettings,
    demo: DemoScheduleHost,
    route: AppRoute,
    /** 浮着的底栏占掉多少。只有首页和课表当参数收，其余的页由 `ProvideBottomPadding` 让开。 */
    bottomPadding: Dp,
    onAppearanceChanged: () -> Unit,
    onBack: () -> Unit,
    onNavigate: (IosTarget) -> Unit,
) {
    val open: (AppRoute) -> Unit = { next ->
        // 没有内置浏览器，外链交给 Safari
        if (next is AppRoute.Browser) next.url.takeIf { it.isNotBlank() }?.let(::openInSafari)
        else onNavigate(IosTarget.App(next))
    }
    when (route) {
        AppRoute.Main -> IosHomeScreen(demo, bottomPadding, onNavigate)

        AppRoute.Settings -> SettingsScreen(
            store = iosSettings,
            host = remember { IosSettingsHost(notifyAppearanceChanged = onAppearanceChanged).withDemoCapabilities() },
            onBack = onBack,
        )

        AppRoute.Accounts -> AccountManagerScreen(
            options.accounts(null),
            DEMO_ACCOUNT_ID,
            canAddAccount = false,
            canManageRealAccounts = false,
            accountsRevision = options.added,
            onBack = onBack,
        )

        AppRoute.Schedule -> ScheduleScreen(
            host = demo,
            onBack = onBack,
            contentBottomPadding = bottomPadding,
            onNavigate = open,
        )

        AppRoute.JwappScore -> JwappScoreScreen(
            source = demo.student.scores,
            onBack = onBack,
            // 电子成绩单还没接，不给入口
            onOpenTranscript = null,
            jwxt = remember(demo) { DemoScoreSupplement(demo.student) },
            sampleReport = true,
        )

        AppRoute.Attendance -> AttendanceScreen(source = demo.student.attendance, onBack = onBack, onOpenIclassface = null)
        AppRoute.SchoolCourse -> SchoolCourseScreen(source = demo.student.schoolCourses, onBack = onBack)
        AppRoute.DegreeProgress -> DegreeScreen(source = demo.degree, onBack = onBack)
        AppRoute.SchoolCalendar -> SchoolCalendarScreen(source = demo.schoolCalendar, onBack = onBack)

        AppRoute.Jiaocai -> {
            val textbooks = remember(demo) { DemoTextbooks(demo) }
            TextbookScreen(
                source = textbooks,
                termTextbooks = textbooks,
                onBack = onBack,
                onOpenBook = { ssno, title -> open(AppRoute.Jiaocai1Reader(ssno, title)) },
                onUnavailableLibrary = { showBriefMessage(DEMO_UNAVAILABLE) },
            )
        }

        is AppRoute.Lms -> LmsScreen(
            source = demo.lms,
            initialCourseId = route.courseId,
            initialActivityId = route.activityId,
            initialBulletinId = route.bulletinId,
            initialMessages = route.messages,
            onBack = onBack,
        )

        AppRoute.CampusCard -> CampusCardScreen(source = demo.student.campusCard, onBack = onBack)
        AppRoute.Library -> LibraryScreen(source = demo.library, onBack = onBack, demo = true)
        AppRoute.CampusBus -> BusScreen(source = DemoBusSource, onBack = onBack)
        AppRoute.EmptyRoom -> EmptyRoomScreen(
            source = demo.emptyRooms,
            accountType = null,
            onBack = onBack,
            showCdnTip = false,
            onCdnTipRead = {},
        )

        AppRoute.Tips -> TipsScreen(onBack = onBack, onRoute = open, openableRouteIds = IOS_OPENABLE_ROUTE_IDS)

        else -> IosUnsupportedScreen(route) { onNavigate(IosTarget.App(AppRoute.Main)) }
    }
}
