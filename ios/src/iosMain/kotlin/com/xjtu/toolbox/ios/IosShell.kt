package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.main.AppRouterHost
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobilePageHost
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.termreport.AppUsage
import kotlinx.cinterop.useContents
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import com.xjtu.toolbox.ios.l10n.IosStrings

/**
 * iOS 真能打开的页（与 [IosPage] 的分支一一对应）。其余入口首页不画，从别处跳进来落到「暂不支持」。
 *
 * 没列的：学籍信息、校园链接还没有公共版。
 */
internal val IOS_OPENABLE_ROUTE_IDS: Set<String> = listOf(
    AppRoute.Main, AppRoute.Schedule, AppRoute.Agent, AppRoute.Zyxf, AppRoute.PaymentCode,
    AppRoute.JwappScore, AppRoute.Transcript, AppRoute.DegreeProgress, AppRoute.SchoolCourse, AppRoute.Judge,
    AppRoute.Attendance, AppRoute.FaceCheckIn, AppRoute.Iclassface, AppRoute.SchoolCalendar, AppRoute.Fitness, AppRoute.Certificates,
    AppRoute.CampusCard, AppRoute.Coupon, AppRoute.Library, AppRoute.Venue, AppRoute.EmptyRoom, AppRoute.CampusBus, AppRoute.CampusMap(),
    AppRoute.YellowPage, AppRoute.Faculty, AppRoute.Notification, AppRoute.Inbox, AppRoute.SsActivity,
    AppRoute.Lms(), AppRoute.Jiaocai, AppRoute.Jiaocai1, AppRoute.DownloadManager(),
    AppRoute.OfficialServices(), AppRoute.WebVpnConverter, AppServices.XJTU_LINKS,
    AppRoute.Community, AppRoute.Feedback, AppRoute.Match, AppRoute.QrScan, AppRoute.Tips, AppRoute.TermReport,
    AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks, AppRoute.GameHop,
    AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi,
    AppRoute.Plugins, AppRoute.Settings, AppRoute.Accounts,
).map { it.id }.toSet()

/** 小岱站在栏上，不占一格；能放进底栏的功能 = 这一端打得开的页。 */
internal val IOS_BAR_RULES = BottomBarRules(openableRouteIds = IOS_OPENABLE_ROUTE_IDS, agentTab = false)

/** 底栏从左到右的格子 id。 */
internal fun iosBarIds(accountType: AccountType): List<String> =
    BottomBarTabs.barIds(iosSettings.bottomBar, accountType, IOS_BAR_RULES)

/** 设置里的「默认启动 Tab」；不在当前底栏上回首页。 */
internal fun iosDefaultTab(accountType: AccountType): String =
    BottomBarTabs.defaultTab(iosSettings.defaultTab, iosBarIds(accountType))

/** 公共外壳要问这一端的几件事。跟着账号重建。 */
internal class IosPageHost(private val workspace: IosWorkspace) : MobilePageHost, AppRouterHost {
    override val login: SiteLoginHost = IosSiteLogins(workspace)
    override val isDemo: Boolean get() = workspace.demo != null
    override val demoActive: Boolean get() = workspace.options.demo
    override val hasCredentials: Boolean get() = login.hasCredentials
    override fun isOnline(): Boolean? = IosNetwork.online.value

    /** 学期手账用：只记功能页，带参数的（网址、帖子号）不记。 */
    override fun recordOpenUsage(route: AppRoute) {
        if (route.id.none { it == '?' || it == '/' }) AppUsage.add("open:${route.id}")
    }

    /** 这一端不预热会话。 */
    override fun recordSiteUse(type: LoginType) = Unit

    override fun onUnknownRoute(id: String) = showFailure(IosStrings.current.commonUnrecognizedLink)
}

private class IosSiteLogins(private val workspace: IosWorkspace) : SiteLoginHost {
    private val session get() = workspace.session
    override val accountId: String get() = workspace.accountId
    override val hasCredentials: Boolean get() = session != null
    override val sessionKey: Any? get() = session
    override val awaitingMfaInput: StateFlow<Boolean>? = workspace.accounts.awaitingMfaInput
    override fun hasLogin(type: LoginType): Boolean = session?.isSiteReady(type) == true
    override fun siteLogin(type: LoginType): Deferred<SiteLoginGateResult> =
        session?.siteLogin(type) ?: CompletableDeferred(SiteLoginGateResult(IosStrings.current.commonSignInCampusFirst))
}

/**
 * 屏幕圆角（像素），转场缩放时四角和屏幕接上。系统不公开这个数，全面屏按常见机型取一个相近值，带 Home 键的是直角。
 */
@Composable
internal fun rememberIosScreenCorner(): Float {
    val density = LocalDensity.current
    return remember(density) {
        val rounded = iosKeyWindow?.safeAreaInsets?.useContents { bottom > 0.0 } == true
        if (rounded) with(density) { 48.dp.toPx() } else 0f
    }
}

/** 跨页面的信号。 */
internal object IosSignals {
    private val schedule = MutableStateFlow(0)

    /** 课表、考试、自建日程、待办、「隐藏余额和成绩」变了就加一：首页重读缓存，提醒和小组件重排。 */
    val scheduleRevision: StateFlow<Int> = schedule.asStateFlow()

    fun scheduleChanged() = schedule.update { it + 1 }
}
