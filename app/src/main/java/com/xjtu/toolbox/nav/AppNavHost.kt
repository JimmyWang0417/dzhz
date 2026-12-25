package com.xjtu.toolbox.nav

import com.xjtu.toolbox.main.showsBeforeLogin
import com.xjtu.toolbox.ui.components.excludeFromPageText
import com.xjtu.toolbox.sharedview.isOnline
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.DemoScoreSupplement
import com.xjtu.toolbox.demo.withDemoCapabilities
import com.xjtu.toolbox.demo.accounts
import com.xjtu.toolbox.demo.rememberGuestSettingsHost
import com.xjtu.toolbox.demo.withDeveloperOptions
import com.xjtu.toolbox.ui.components.PageWallpaperHost
import com.xjtu.toolbox.shell.usesSharedPageWallpaper
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.preferredFrameRate
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.createSavedStateHandle
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.account.AppAccountPhotoSource
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.ensureLmsWebSso
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.ensureYwtbWebSso
import com.xjtu.toolbox.browser.BrowserScreen
import com.xjtu.toolbox.browser.SchoolLinksScreen
import com.xjtu.toolbox.browser.browserEntryUrl
import com.xjtu.toolbox.browser.browserCarriesCampusSession
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.browser.isVenueBrowserFlow
import com.xjtu.toolbox.browser.isXjtuLinksNavigation
import com.xjtu.toolbox.bulletin.NoticeDetailScreen
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.appCampusCardStore
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.card.CouponEntryStat
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.CommunityScreen
import com.xjtu.toolbox.community.GithubNetwork
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.coupon.AppCouponSource
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.dzpz.AppTranscriptSaver
import com.xjtu.toolbox.dzpz.AppTranscriptSource
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.emptyroom.AppEmptyRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomCache
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyApiSource
import com.xjtu.toolbox.faculty.FacultyPhoto
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.game.GamesScreen
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.net.rememberAppOnlineLobby
import com.xjtu.toolbox.game.merge.MergeGameScreen
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.game.hop.rememberHopLandmarkImages
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.jiaocai.AppJiaocaiScreen
import com.xjtu.toolbox.jiaocai1.AndroidLocalPdfStore
import com.xjtu.toolbox.jiaocai1.AndroidTextbookAgentLayout
import com.xjtu.toolbox.jiaocai1.AndroidTextbookAnnotations
import com.xjtu.toolbox.jiaocai1.Jiaocai1ReaderScreen
import com.xjtu.toolbox.jiaocai1.AppJiaocai1ShelfStore
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.LocalPdfJiaocai1Source
import com.xjtu.toolbox.jiaocai1.TextbookPluginBridge
import com.xjtu.toolbox.plugin.PluginManager
import com.xjtu.toolbox.plugin.PluginOverlay
import com.xjtu.toolbox.plugin.PluginReaderAssistant
import com.xjtu.toolbox.plugin.apiVersionError
import com.xjtu.toolbox.plugin.hostVersionError
import com.xjtu.toolbox.jiaocai1.isLocalPdfSsno
import com.xjtu.toolbox.judge.JudgeScreen
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.jwapp.appJwappScoreCache
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.library.AppLibrarySource
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.library.LibraryStatus
import com.xjtu.toolbox.lms.AppLmsSink
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.ScheduleRoutePage
import com.xjtu.toolbox.main.ZyxfRoutePage
import com.xjtu.toolbox.media.AndroidVideoPlayerHost
import com.xjtu.toolbox.media.AppDownloadManagerScreen
import com.xjtu.toolbox.notification.AppNoticeSource
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.rememberAppSettingsHost
import com.xjtu.toolbox.social.AppMatchScreen
import com.xjtu.toolbox.termreport.TermReportScreen
import com.xjtu.toolbox.termreport.TrackGamePlaytime
import com.xjtu.toolbox.venue.AppVenueSource
import com.xjtu.toolbox.venue.VenueScreen
import com.xjtu.toolbox.venue.VenueSlideCaptchaHost
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.webvpn.WebVpnUtil
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.yellowpage.appYellowPageApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import top.yukonga.miuix.kmp.nav.transition.NavTransitionScope
import top.yukonga.miuix.kmp.nav.core.NavBackStack
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavEntryBuilder
import top.yukonga.miuix.kmp.nav.core.navBackStackOf
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.nav.transition.NavTransition
import kotlin.reflect.KClass

/** 画子页要用的那几样（压栈与放到底栏上共用）。 */
class AppPageDeps(
    val router: AppRouter,
    val loginState: AppLoginState,
    val credentialStore: CredentialStore,
    val accountManager: AccountManager,
    val demo: DemoScheduleHost? = null,
    /** WebVPN 转换页「用 WebVPN 打开」。 */
    val onOpenWithWebVpn: (String) -> Unit,
)

/**
 * 这一层页面的「返回」。凡是用 [appPageEntries] 挂页面的宿主都要提供（主导航、挂到底栏的子页、一镜到底的独立窗口），
 * 页面注册处的返回拦截和登录门禁的返回键都读它。
 */
internal val LocalAppNavBack = androidx.compose.runtime.staticCompositionLocalOf<() -> Unit> {
    error("LocalAppNavBack 未提供")
}

/**
 * 这个路由能不能在一镜到底的独立 Activity 宿主（`SeamlessPageActivity`）里单独画：
 * 只有 [appPageEntries] 注册过 entry 的页面才行；`Main` 是栈底、`PaymentCode` 是 AppRoot 的覆盖层，都不算。
 */
fun isStandaloneHostable(route: AppRoute): Boolean = when (route) {
    is AppRoute.Main, is AppRoute.PaymentCode, is AppRoute.Schedule, is AppRoute.Agent, is AppRoute.Zyxf -> false
    is AppRoute.Lms, is AppRoute.Jiaocai1Reader, is AppRoute.Browser, is AppRoute.CommunityPost, is AppRoute.NoticeDetail,
    is AppRoute.DownloadManager -> true
    else -> route in standaloneHostedRoutes
}

/** [appPageEntries] 里以 data object 形式注册过的页面（带参数的上面单独判断）。 */
private val standaloneHostedRoutes: Set<AppRoute> = setOf(
    AppRoute.EmptyRoom, AppRoute.Notification, AppRoute.Attendance, AppRoute.Judge, AppRoute.SsActivity, AppRoute.TermReport,
    AppRoute.JwappScore, AppRoute.Library, AppRoute.CampusCard, AppRoute.Coupon,
    AppRoute.Transcript, AppRoute.Certificates, AppRoute.StudentInfo, AppRoute.Venue, AppRoute.Jiaocai,
    AppRoute.Jiaocai1, AppRoute.SchoolCourse, AppRoute.SchoolCalendar, AppRoute.YellowPage, AppRoute.CampusBus, AppRoute.DegreeProgress,
    AppRoute.Fitness, AppRoute.Iclassface, AppRoute.Settings, AppRoute.Inbox, AppRoute.QrScan,
    AppRoute.Community, AppRoute.Feedback, AppRoute.Faculty, AppRoute.Accounts, AppRoute.WebVpnConverter,
    AppRoute.OfficialServices,
    AppRoute.SchoolLinks,
    AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks,
    AppRoute.GameHop, AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi,
    AppRoute.Match,
    AppRoute.Tips,
)

/**
 * 返回栈：栈底是主界面，其余子页见 [appPageEntries]。转场用 miuix-nav 默认，首页格子进来的页面从那一格放大。
 *
 * @param mainContent 栈底的主界面
 */
@Composable
fun AppNavHost(
    backStack: NavBackStack,
    deps: AppPageDeps,
    mainContent: @Composable () -> Unit,
) {
    // 放大转场按页面类型缓存，每次重组换新对象会让页面元数据跟着变
    val screenCornerPx = rememberScreenCornerPx()
    val expandTransitions = remember(screenCornerPx) { mutableMapOf<KClass<out AppRoute>, NavTransition>() }
    val back: () -> Unit = deps.router::back
    Box(Modifier.fillMaxSize()) {
        androidx.compose.runtime.CompositionLocalProvider(LocalAppNavBack provides back) {
            NavDisplay(backStack = backStack, onBack = back) {
                entry<AppRoute.Main> { StableNavScope { MainEntry(backStack, mainContent) } }
                appPageEntries(deps, back) { type -> expandTransitions.getOrPut(type) { expandFromOrigin(type, screenCornerPx) } }
            }
        }
        ExpandOriginPopOverlay(screenCornerPx)
    }
    com.xjtu.toolbox.nav.TrackSystemMotion()
    RefreshHomeOnReturn(backStack)
}

/**
 * 从某页回到首页时，首页上从那一页取数的卡过期、重取一次（#951）：比如在图书馆点了临时离馆，
 * 回首页卡片就是新的，不用等那张卡的有效期。挂在宿主上而不是栈底页：栈深时栈底页会退出组合，记不住从哪回来。
 */
@Composable
private fun RefreshHomeOnReturn(backStack: NavBackStack) {
    androidx.compose.runtime.LaunchedEffect(backStack) {
        var lastTop: AppRoute? = null
        androidx.compose.runtime.snapshotFlow { backStack.lastOrNull() as? AppRoute }.collect { top ->
            val from = lastTop
            lastTop = top
            if (top is AppRoute.Main && from != null) refreshHomeAfterLeaving(from)
        }
    }
}

/**
 * 刚从 [from] 回到首页：首页上从那一页取数的卡过期、重取一次。主界面的返回（[RefreshHomeOnReturn]）
 * 和关掉一镜到底的独立页（那时独立页的栈顶就是 [from]）走同一条。
 */
internal fun refreshHomeAfterLeaving(from: AppRoute) {
    if (from !is AppRoute.Main && com.xjtu.toolbox.home.HomeStatsRefresher.hasCardFor(from)) {
        com.xjtu.toolbox.home.HomeSignals.requestRefresh(force = false, from = from)
    }
}

/** 栈底的主界面：被盖住时算不可见，并按盖住的深度压暗。 */
@Composable
private fun MainEntry(backStack: NavBackStack, mainContent: @Composable () -> Unit) {
    val navScope = LocalNavTransitionScope.current
    // 上面的页缩回去时还算盖着，落定才恢复
    val covered by remember(navScope) { derivedStateOf { navScope.relativeDepth > 0.001f } }
    // 被上面的页盖住时算不可见：液态背景这些循环动画要停下，
    // 否则它每帧都让整页玻璃重画，正好和转场抢时间。信号对象不换，只换里面的值（见 PageSignal）
    val visible = remember(navScope, backStack) {
        com.xjtu.toolbox.ui.components.PageSignal { backStack.size <= 1 && !covered }
    }
    val systemWallpaper = rememberSharedPageWallpaper()?.system == true
    // 主界面被盖住的深度交给小岱球：子页上的悬浮球按它在底栏那颗球和停靠点之间走
    val pidaiStage = com.xjtu.toolbox.main.LocalPidaiStage.current
    androidx.compose.runtime.DisposableEffect(navScope, pidaiStage) {
        pidaiStage.mainDepth = { navScope.relativeDepth.coerceIn(0f, 1f) }
        // 栈深了主界面会退出组合（导航只留栈顶附近的页面）：这时它是被完全盖住的，不是没被盖。
        // 归零的话悬浮球会回到底栏那颗的位置并完全透明，第二层及更深的子页就看不到小岱了
        onDispose { pidaiStage.mainDepth = { if (backStack.size > 1) 1f else 0f } }
    }
    // 被子页盖着时整棵不算「这页看得见的字」：否则小岱读子页时把底下首页的卡片一起读进去
    val hiddenUnder = covered || backStack.size > 1
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            if (systemWallpaper) alpha = 1f - navScope.relativeDepth.coerceIn(0f, 1f)
        }.excludeFromPageText(hiddenUnder),
    ) {
        androidx.compose.runtime.CompositionLocalProvider(
            com.xjtu.toolbox.ui.components.LocalPageVisible provides visible,
        ) { mainContent() }
        // 压暗由这一页被盖住的深度现算：页面落定时深度必为 0，不会残留
        Box(
            Modifier.fillMaxSize().drawBehind {
                if (!ExpandOrigins.coveredFromOrigin.value) return@drawBehind
                // 跟飞回那一块的进度走（见 recedeDepth），落地时正好不压暗，不在结束那帧一下子变亮
                val dim = ButtonZoom.RECEDE_DIM * ButtonZoom.recedeDepth(navScope.relativeDepth).coerceIn(0f, 1f)
                if (dim > 0f) drawRect(androidx.compose.ui.graphics.Color.Black.copy(alpha = dim))
            },
        )
    }
}

/**
 * miuix-nav 每次重组都给每个条目新建一份 [NavTransitionScope]，经 [LocalNavTransitionScope] 往下传。
 * Local 一换值，条目里所有子组合（页签插槽、懒列表的项、BoxWithConstraints）下一次重组都不能跳过——
 * 入栈、出栈时连栈底常驻的几个页签一起整页重跑。这里换成每个条目一个、终身不变的转发对象：
 * 读到的始终是库最新给的那份，往下传的 Local 值不再变。
 */
@Composable
private fun StableNavScope(content: @Composable () -> Unit) {
    val live = androidx.compose.runtime.rememberUpdatedState(LocalNavTransitionScope.current)
    val stable = remember { ForwardingNavTransitionScope(live) }
    androidx.compose.runtime.CompositionLocalProvider(LocalNavTransitionScope provides stable, content = content)
}

@androidx.compose.runtime.Stable
private class ForwardingNavTransitionScope(
    private val live: androidx.compose.runtime.State<NavTransitionScope>,
) : NavTransitionScope {
    override val relativeDepth get() = live.value.relativeDepth
    override val role get() = live.value.role
    override val change get() = live.value.change
    override val gesture get() = live.value.gesture
    override val isRunning get() = live.value.isRunning
    override val settle get() = live.value.settle
    override val layoutSize get() = live.value.layoutSize
    override val layoutDirection get() = live.value.layoutDirection
    override val density get() = live.value.density
}

/**
 * 把子页 [route] 挂到底栏上画：与压栈用同一份条目（[appPageEntries]），所以任何子页都能放进底栏。
 * [onBack]（页面里的返回、会话丢了的退回）改为回首页；返回键本身由 `LocalTabRoot` 藏掉。
 */
@Composable
fun AppPageAsTab(route: AppRoute, deps: AppPageDeps, onBack: () -> Unit) {
    // 只有一页的返回栈：miuix 不公开单独取条目的接口
    val stack = remember(route) { navBackStackOf(route) }
    androidx.compose.runtime.CompositionLocalProvider(LocalAppNavBack provides onBack) {
        NavDisplay(backStack = stack, onBack = onBack) {
            appPageEntries(deps, onBack) { TabPageTransition }
        }
    }
}

/** 子页条目：转场期间（含放大、平移、返回）不播控件入场、停常驻循环，页面画面在转场里保持不动。 */
private inline fun <reified T : AppRoute> NavEntryBuilder.page(
    transition: NavTransition,
    swipeDismiss: NavSwipeDirection? = null,
    noinline content: @Composable (T) -> Unit,
) = entry<T>(transition = transition, swipeDismiss = swipeDismiss) { key ->
    // 预测性返回只给「划入划出」的子页（#736）：从首页卡片放大进来的页跟手缩回卡片观感很差，
    // 有起点时注册普通 BackHandler 抢在 NavDisplay 的预测式回调前面——返回键照常弹栈，只是不跟手。
    // 底栏里的页返回归壳级回调管（LocalTabRoot），不在这里截。originOf 是压栈时写、返回时清的
    // 普通表，页面成为栈顶必然重组，读到的值总与本次进栈方式一致。
    if (!com.xjtu.toolbox.ui.glass.LocalTabRoot.current && ExpandOrigins.originOf(T::class) != null) {
        BackHandler(onBack = LocalAppNavBack.current)
    }
    // 性能探针：这一页的组合耗时（录 trace 时按页面类型归账）
    androidx.compose.ui.util.trace("xjtu:compose:route:${T::class.simpleName}") {
        StableNavScope {
            SettlingGate {
                val tabRoot = com.xjtu.toolbox.ui.glass.LocalTabRoot.current
                val type = key.loginType
                val loginState = com.xjtu.toolbox.auth.LocalAppLoginState.current
                val back = LocalAppNavBack.current
                val gateContext = androidx.compose.ui.platform.LocalContext.current
                // 要登录的页面先进、在页面里等登录（底栏上的那几格由壳统一套门禁；思源学堂自己在第一次取数时登）
                val body: @Composable () -> Unit = if (com.xjtu.toolbox.dev.DemoOptions.demo || type == null || tabRoot || key is AppRoute.Lms) {
                    { content(key) }
                } else {
                    {
                        com.xjtu.toolbox.main.LoginGate(
                            type = type,
                            title = remember(key) { com.xjtu.toolbox.home.AppServices.all.firstOrNull { it.route == key }?.title } ?: type.label,
                            cached = key.showsBeforeLogin(loginState.hasCredentials, gateContext.isOnline()),
                            loginState = loginState,
                            onBack = back,
                        ) { content(key) }
                    }
                }
                if (tabRoot || !key.usesSharedPageWallpaper()) {
                    body()
                } else {
                    val wallpaper = rememberSharedPageWallpaper().forRoute(key)
                    val navScope = LocalNavTransitionScope.current
                    PageWallpaperHost(
                        wallpaper,
                        Modifier.fillMaxSize().graphicsLayer {
                            if (wallpaper?.system == true) alpha = 1f - navScope.relativeDepth.coerceIn(0f, 1f)
                        },
                        frostCards = key == AppRoute.Schedule,
                    ) { body() }
                }
            }
        }
    }
}

/** 正在进场、退场的页。先显示上次内容的页等它空了再把内容放上来（见 [com.xjtu.toolbox.cache.SavedPagesHost.awaitSettled]）。 */
private val settlingPages = androidx.compose.runtime.mutableStateListOf<() -> Boolean>()

private suspend fun awaitPagesSettled() {
    // 最长等一秒：动画出了岔子也不能一直不给内容
    kotlinx.coroutines.withTimeoutOrNull(1_000) {
        androidx.compose.runtime.snapshotFlow { settlingPages.any { it() } }.first { !it }
    }
}

@Composable
private fun SettlingGate(content: @Composable () -> Unit) {
    val navScope = LocalNavTransitionScope.current
    // relativeDepth < 0：这一页正在进场或退场；被上面的页盖住（> 0）不算
    val settling by remember(navScope) { derivedStateOf { navScope.relativeDepth < -0.001f } }
    androidx.compose.runtime.DisposableEffect(navScope) {
        val page = { settling }
        settlingPages += page
        com.xjtu.toolbox.cache.SavedPagesHost.awaitSettled = ::awaitPagesSettled
        onDispose { settlingPages -= page }
    }
    // 转场开始、落定时只换信号里的值，不换 Local 的值：后者会让这一页所有子组合（插槽、列表项）整体重跑
    val outerEnter = com.xjtu.toolbox.ui.components.LocalEnterAnimations.current
    val enter = remember(navScope, outerEnter) {
        com.xjtu.toolbox.ui.components.PageSignal { !settling && outerEnter.value }
    }
    val settlingSignal = remember(navScope) { com.xjtu.toolbox.ui.components.PageSignal { settling } }
    // 被上面的子页盖住（> 0）就不算看得见：和栈底主界面同一个口径。否则盖在下面的子页仍报「我在显示」，
    // 小岱读「这一页」可能读到它；页内的常驻动画也不必在底下空转
    val covered by remember(navScope) { derivedStateOf { navScope.relativeDepth > 0.001f } }
    val outerVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    val visible = remember(navScope, outerVisible) {
        com.xjtu.toolbox.ui.components.PageSignal { outerVisible.value && !covered }
    }
    androidx.compose.runtime.CompositionLocalProvider(
        com.xjtu.toolbox.ui.components.LocalEnterAnimations provides enter,
        com.xjtu.toolbox.ui.components.LocalPageSettling provides settlingSignal,
        com.xjtu.toolbox.ui.components.LocalPageVisible provides visible,
    ) {
        // 进场、退场途中这一页不接触摸：转场只改画出来的样子，命中区域还是整屏原位，
        // 页面缩回卡片的路上点屏幕，会点中它原位置上的按钮
        Box(
            Modifier.fillMaxSize().pointerInput(navScope) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (settling) event.changes.forEach { it.consume() }
                    }
                }
            },
        ) { content() }
    }
}

/** 返回栈里每种子页画什么；跳转一律交给 router。[back] 是页面要退回时调的。 */
fun NavEntryBuilder.appPageEntries(
    deps: AppPageDeps,
    back: () -> Unit,
    expand: (KClass<out AppRoute>) -> NavTransition,
) {
    with(PageEnv(deps, back, expand)) {
        schedulePages()
        campusLifePages()
        servicePages()
        lmsPages()
        schoolInfoPages()
        systemPages()
        communityPages()
        gamePages()
    }
}

/** 注册子页共用的那几样（依赖、返回、转场）；各组页面按业务域拆成它的成员函数，登记顺序同下。 */
private class PageEnv(
    deps: AppPageDeps,
    val back: () -> Unit,
    val expand: (KClass<out AppRoute>) -> NavTransition,
) {
    val demo = deps.demo
    val demoNoticePreferences = if (demo != null) com.xjtu.toolbox.platform.keyValueStore("notification_sources_demo") else null
    fun openPublicUrl(context: Context, url: String) {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    val router = deps.router
    val loginState = deps.loginState
    val credentialStore = deps.credentialStore
    val accountManager = deps.accountManager
    val onOpenWithWebVpn = deps.onOpenWithWebVpn

    /** 拿站点会话，拿不到（被清掉、切了账号）就退回。 */
    @Composable
    fun WithSite(siteKey: String, content: @Composable (SiteSession) -> Unit) {
        val site = loginState.sessionManager?.getSiteOrNull(siteKey)
        if (site != null) content(site) else LaunchedEffect(Unit) { back() }
    }

    @Composable
    fun InboxPage() {
        val inboxContext = androidx.compose.ui.platform.LocalContext.current
        val sessionManager = loginState.sessionManager
        com.xjtu.toolbox.inbox.InboxScreen(
            source = remember(inboxContext, sessionManager, loginState.accountId) {
                com.xjtu.toolbox.inbox.AppInboxSource(sessionManager,
                    com.xjtu.toolbox.inbox.appInboxLibraryBooking(inboxContext, sessionManager))
            },
            onBack = back,
            onOpen = { router.open(it) },
            account = loginState.accountId.ifEmpty { null },
            onAskPidai = { item ->
                com.xjtu.toolbox.agent.AgentPendingPrompt.set(
                    "展开说说「${item.title}」",
                    snapshot = "用户从消息收纳里你发的这条消息点进来：\n${item.title}\n${item.body}",
                )
                router.open(AppRoute.Agent)
            },
            onForwardToAgent = { sendToPidai(it, router::open) },
            termStart = androidx.compose.runtime.produceState<kotlinx.datetime.LocalDate?>(null, inboxContext) {
                value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        com.xjtu.toolbox.schedule.ScheduleCache.readCurrentTermSchedule(com.xjtu.toolbox.data.DataCache(inboxContext))?.start
                    }.getOrNull()
                }
            }.value,
        )
    }

    /** 课表、小岱、学辅，以及教务日常的几页。 */
    fun NavEntryBuilder.schedulePages() {
        // 底栏那几格被用户移出底栏后，作为普通页压栈
        page<AppRoute.Schedule>(transition = expand(AppRoute.Schedule::class)) {
            ScheduleRoutePage(loginState, onNavigate = router::open, onBack = back, demo = demo)
        }
        page<AppRoute.Agent>(transition = expand(AppRoute.Agent::class)) {
            AgentRoutePage(loginState, onNavigate = router::open, onBack = back, demo = demo)
        }
        page<AppRoute.Zyxf>(transition = expand(AppRoute.Zyxf::class)) {
            ZyxfRoutePage(onBack = back, onLocateDownload = { router.open(AppRoute.DownloadManager(focusFileUri = it)) }, demo = demo != null)
        }

        page<AppRoute.EmptyRoom>(transition = expand(AppRoute.EmptyRoom::class)) {
            val context = LocalContext.current
            // 标记「我坐这儿」时要发提醒，没给通知权限就当场问一次
            var onPermission by remember { mutableStateOf<((Boolean) -> Unit)?>(null) }
            val permission = androidx.activity.compose.rememberLauncherForActivityResult(
                androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
            ) {
                onPermission?.invoke(com.xjtu.toolbox.notification.NoticeNotifier.canPost(context))
                onPermission = null
            }
            val requestSeatReminder: com.xjtu.toolbox.emptyroom.SeatReminderRequest = remember(permission) {
                { onResult ->
                    if (com.xjtu.toolbox.notification.NoticeNotifier.canPost(context)) onResult(true)
                    else {
                        onPermission = onResult
                        permission.launch(android.Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
            }
            EmptyRoomScreen(
                source = demo?.emptyRooms ?: remember { AppEmptyRoomSource(loginState.sessionManager, EmptyRoomCache(context)) },
                accountType = remember { credentialStore.accountType },
                onBack = back,
                showCdnTip = demo == null && !credentialStore.hasReadEmptyRoomCdnTip,
                onCdnTipRead = { credentialStore.hasReadEmptyRoomCdnTip = true },
                requestSeatReminder = requestSeatReminder.takeIf { demo == null },
            )
        }
        page<AppRoute.Notification>(transition = expand(AppRoute.Notification::class)) {
            val context = LocalContext.current
            NotificationScreen(
                source = remember { AppNoticeSource() },
                onBack = back,
                onNavigate = { route ->
                    if (demo != null && route is AppRoute.Browser) {
                        route.url.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let { openPublicUrl(context, it) }
                    } else router.open(route)
                },
                preferences = demoNoticePreferences,
                onAskAgent = { sendToPidai(it, router::open) },
            )
        }
        page<AppRoute.Attendance>(transition = expand(AppRoute.Attendance::class)) {
            val attendanceContext = LocalContext.current
            if (demo != null) {
                AttendanceScreen(
                    source = demo.student.attendance,
                    onBack = back,
                    onOpenIclassface = { router.open(AppRoute.Iclassface) },
                    savedState = { createSavedStateHandle() },
                )
            } else WithSite("new_attendance") { site ->
                AttendanceScreen(
                    // 包一层：这一页每次现拉的流水要顺手落盘、并重画智能卡片。
                    // 不包的话卡片只能等日程页的考勤角标去写缓存，页面对了卡片还错（见那个类的注释）。
                    source = remember(site) {
                        com.xjtu.toolbox.attendance.AppAttendanceRecordingSource(
                            AppAttendanceSource(site),
                            attendanceContext.applicationContext,
                        )
                    },
                    onBack = back,
                    onOpenIclassface = { router.open(AppRoute.Iclassface) },
                    savedState = { createSavedStateHandle() },
                )
            }
        }
        page<AppRoute.JwappScore>(transition = expand(AppRoute.JwappScore::class)) {
            val scoreContext = LocalContext.current
            val scoreSource = if (demo == null) remember(loginState.sessionManager) {
                loginState.sessionManager?.let { AppJwappScoreSource(it) { loginState.activeUsername } }
            } else null
            JwappScoreScreen(
                source = demo?.student?.scores ?: scoreSource,
                onBack = back,
                // 成绩单只有本科生的流程，研究生不显示入口
                onOpenTranscript = if (demo != null || loginState.accountType == AccountType.UNDERGRADUATE) { { router.open(AppRoute.Transcript) } } else null,
                jwxt = if (demo != null) remember(demo) { DemoScoreSupplement(demo.student) } else scoreSource,
                sampleReport = demo != null,
                cache = if (demo == null) remember(scoreContext, loginState.accountId) {
                    appJwappScoreCache(scoreContext, loginState.accountId)
                } else null,
            )
        }
        page<AppRoute.Judge>(transition = expand(AppRoute.Judge::class)) {
            WithSite("qms") { JudgeScreen(site = it, onBack = back) }
        }
        page<AppRoute.SsActivity>(transition = expand(AppRoute.SsActivity::class)) {
            WithSite(com.xjtu.toolbox.auth.SsSession.SITE_KEY) {
                val locationContext = androidx.compose.ui.platform.LocalContext.current
                com.xjtu.toolbox.ss.SsActivityScreen(
                    site = it,
                    onBack = back,
                    onOpenWeb = { url -> router.open(AppRoute.Browser(url)) },
                    locate = { com.xjtu.toolbox.agent.AgentLocation.current(locationContext) },
                )
            }
        }
    }

    /** 图书馆与校园卡。 */
    fun NavEntryBuilder.campusLifePages() {
        page<AppRoute.Library>(transition = expand(AppRoute.Library::class)) {
            val libraryContext = LocalContext.current
            if (demo != null) LibraryScreen(source = demo.library, onBack = back, demo = true)
            else WithSite("library") { site ->
                val hintPrefs = remember(libraryContext) {
                    libraryContext.getSharedPreferences("feature_hints", Context.MODE_PRIVATE)
                }
                // 页内扫一扫，扫到座位码交回页面定位（null = 没在扫）
                var onScannedSeat by remember { mutableStateOf<((com.xjtu.toolbox.library.LibraryFocus.Target) -> Unit)?>(null) }
                LibraryScreen(
                    onScan = { onSeat -> onScannedSeat = onSeat },
                    source = remember(site) { AppLibrarySource(site, libraryContext) },
                    onBack = back,
                    onBookingChanged = { booking, atDesk -> LibraryStatus.publish(libraryContext, booking, bookedAtDesk = atDesk) },
                    initialTimer = remember(libraryContext) { com.xjtu.toolbox.library.LibrarySeatStore.loadTimer(libraryContext) },
                    onTimerChanged = { timer ->
                        val activeAccount = com.xjtu.toolbox.account.AccountContext.activeAccountId
                        com.xjtu.toolbox.library.LibrarySeatStore.saveTimer(libraryContext, timer, fromLocalAction = true)
                        com.xjtu.toolbox.notification.LibraryCountdownNotifier.sync(libraryContext, timer, account = activeAccount)
                        com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                    },
                    reAuthenticate = {
                        val creds = loginState.sessionManager?.credentials ?: error("未配置凭据")
                        withContext(Dispatchers.IO) {
                            site.ensureLogin(creds.first, creds.second, force = true, userInitiated = true)
                        }
                    },
                    showFirstUseHint = !hintPrefs.getBoolean("library_hint_shown", false),
                    onFirstUseHintRead = { hintPrefs.edit().putBoolean("library_hint_shown", true).apply() },
                )
                // 单开一个全屏窗口：图书馆放进底栏时页面只占内容区，盖在页内会被底栏挡住
                onScannedSeat?.let { onSeat ->
                    androidx.compose.ui.window.Dialog(
                        onDismissRequest = { onScannedSeat = null },
                        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
                    ) {
                        com.xjtu.toolbox.qrlogin.QrLoginScreen(
                            sessionManager = loginState.sessionManager,
                            onBack = { onScannedSeat = null },
                            onLibrarySeat = { qr ->
                                onScannedSeat = null
                                onSeat(qr.focusTarget())
                            },
                        )
                    }
                }
            }
        }
        page<AppRoute.CampusCard>(transition = expand(AppRoute.CampusCard::class)) {
            if (demo != null) {
                CampusCardScreen(
                    source = demo.student.campusCard,
                    onBack = back,
                    glass = com.xjtu.toolbox.ui.glass.LocalGlassStyle.current,
                    onOpenCoupon = { router.open(AppRoute.Coupon) },
                    couponStat = { null },
                    savedState = { createSavedStateHandle() },
                )
            } else AwaitSite(loginState, "campus_card", onTimeout = back) { site ->
                val cardContext = LocalContext.current
                CampusCardScreen(
                    source = remember(site) { AppCampusCardSource(site, appCampusCardStore(cardContext)) },
                    onBack = back,
                    // 跟着设置实时变：直接读存储只在进页那一刻读一次，页面开着时切风格不会跟过来
                    glass = com.xjtu.toolbox.ui.glass.LocalGlassStyle.current,
                    onOpenCoupon = { router.open(AppRoute.Coupon) },
                    mealReportExport = remember(cardContext) { com.xjtu.toolbox.card.appMealReportExport(cardContext) },
                    onCacheUpdated = { loginState.campusCardCacheVersion++ },
                    onBalanceChanged = {
                        com.xjtu.toolbox.widget.CampusCardWidgetUpdater.requestUpdate(cardContext)
                    },
                    couponStat = {
                        withContext(Dispatchers.IO) {
                            HomeStats.pushed(cardContext, AppRoute.Coupon)?.let { stat ->
                                CouponEntryStat(stat.value, stat.detail, stat.count ?: 0)
                            }
                        }
                    },
                    savedState = { createSavedStateHandle() },
                )
            }
        }
    }

    /** 餐券、成绩单、证明材料、学籍、场馆、下载管理。 */
    fun NavEntryBuilder.servicePages() {
        page<AppRoute.Coupon>(transition = expand(AppRoute.Coupon::class)) {
            val couponContext = LocalContext.current
            WithSite("coupon") { site ->
                CouponScreen(
                    source = remember(site) { AppCouponSource(site) },
                    onBack = back,
                    onSummary = { value, detail, count ->
                        // 只查了一类时张数不全，沿用上次算全的那个数（后台刷新会再算准）
                        val badge = count ?: HomeStats.pushed(couponContext, AppRoute.Coupon)?.count
                        HomeStats.push(couponContext, AppRoute.Coupon, value, detail, count = badge)
                    },
                )
            }
        }
        page<AppRoute.Transcript>(transition = expand(AppRoute.Transcript::class)) {
            val transcriptContext = LocalContext.current
            WithSite("dzpz") { site ->
                TranscriptScreen(
                    source = remember(site) { AppTranscriptSource(site) },
                    onBack = back,
                    saveSink = remember(transcriptContext) { AppTranscriptSaver(transcriptContext) },
                )
            }
        }
        page<AppRoute.Certificates>(transition = expand(AppRoute.Certificates::class)) {
            com.xjtu.toolbox.profile.CertificatesScreen(
                accountType = loginState.accountType,
                onBack = back,
                onNavigate = { router.open(it) },
            )
        }
        page<AppRoute.StudentInfo>(transition = expand(AppRoute.StudentInfo::class)) {
            com.xjtu.toolbox.profile.StudentInfoScreen(loginState, accountManager, demo?.student, onBack = back)
        }
        page<AppRoute.Venue>(transition = expand(AppRoute.Venue::class)) {
            val context = LocalContext.current
            val hintPrefs = remember(context) {
                context.getSharedPreferences("feature_hints", Context.MODE_PRIVATE)
            }
            WithSite("venue") { site ->
                VenueScreen(
                    source = remember(site) { AppVenueSource(site) },
                    onBack = back,
                    onOpenBrowser = { url, then -> router.open(AppRoute.Browser(url, then)) },
                    captchaHost = VenueSlideCaptchaHost,
                    showFirstUseHint = !hintPrefs.getBoolean("venue_hint_shown", false),
                    onFirstUseHintRead = { hintPrefs.edit().putBoolean("venue_hint_shown", true).apply() },
                )
            }
        }
        page<AppRoute.DownloadManager>(transition = expand(AppRoute.DownloadManager::class)) { route ->
            AppDownloadManagerScreen(onBack = back, focusFileUri = route.focusFileUri)
        }
    }

    /** 思源学堂与教材。 */
    fun NavEntryBuilder.lmsPages() {
        val lmsPage: @Composable (AppRoute.Lms) -> Unit = { route ->
            val courseId = route.courseId
            val activityId = route.activityId
            val manager = loginState.sessionManager
            if (demo != null) {
                LmsScreen(
                    source = demo.lms, initialCourseId = route.courseId, initialActivityId = route.activityId,
                    initialBulletinId = route.bulletinId, initialMessages = route.messages, onBack = back,
                )
            } else if (manager == null) {
                LaunchedEffect(Unit) { back() }
            } else {
                val lmsContext = LocalContext.current
                val lmsScope = rememberCoroutineScope()
                var lmsWebOpen by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                val accountId = loginState.accountId
                val hintPrefs = remember { lmsContext.getSharedPreferences("feature_hints", Context.MODE_PRIVATE) }
                // 入口路由带着深链参数往下传：会话过期重新登录后回到同一门课、同一个活动
                androidx.compose.runtime.CompositionLocalProvider(com.xjtu.toolbox.lms.LocalLmsRoute provides route) { LmsScreen(
                    // 第一次取数时才登录，页面不用等
                    source = remember(manager) {
                        AppLmsSource.lazy(
                            { manager.ensureSite(com.xjtu.toolbox.auth.LoginType.LMS, userInitiated = true) },
                            AppLmsSink(lmsContext),
                        )
                    },
                    onBack = back,
                    initialCourseId = courseId,
                    initialActivityId = activityId,
                    initialBulletinId = route.bulletinId,
                    initialMessages = route.messages,
                    cacheStore = remember(accountId) {
                        StoreLmsCache(com.xjtu.toolbox.data.DataCache(lmsContext, accountId.ifEmpty { null }), Dispatchers.IO)
                    },
                    showFirstUseHint = !hintPrefs.getBoolean("lms_hint_shown", false),
                    onFirstUseHintRead = { hintPrefs.edit().putBoolean("lms_hint_shown", true).apply() },
                    videoPlayer = AndroidVideoPlayerHost,
                    onAskAgent = { sendToPidai(it, router::open) },
                    // 「去提交作业」：只开官方 h5 提交页，提交本身在学堂网页里做。走 App 内置浏览器，
                    // 它会先把 App 的登录态 cookie（含统一认证的 TGC）注进 WebView，UA 也与 OkHttp
                    // 同一串（TGC 绑定 UA），到了 lms-h5 就是 SSO 直通。打开之前先把统一认证的登录态
                    // 补新（学堂会话比它活得久，过期的 TGC 注进去网页照样要重新登录），见 ensureLmsWebSso。
                    onOpenUrl = { url ->
                        if (lmsWebOpen?.isActive != true) lmsWebOpen = lmsScope.launch {
                            try {
                                manager.ensureLmsWebSso()
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                // 补不上（没网、取消了短信验证）也照样打开：网页里还能自己登录
                                android.util.Log.w("AppNavHost", "lms web SSO warm-up failed: ${e.message}")
                            }
                            router.open(AppRoute.Browser(url))
                        }
                    },
                    // 附件「已经下过就不再重复下载、点一下打开」用的登记表 —— 与「我的-下载管理」同一份
                    files = remember(lmsContext) { com.xjtu.toolbox.media.AppDownloadedFilesHost(lmsContext) },
                ) }
            }
        }
        page<AppRoute.Lms>(transition = expand(AppRoute.Lms::class)) { route -> lmsPage(route) }
        page<AppRoute.Jiaocai>(transition = expand(AppRoute.Jiaocai::class)) {
            AppJiaocaiScreen(
                site = if (demo == null) jiaocaiSite(loginState) else null,
                demo = demo,
                onBack = back,
                onOpenBook = { ssno, title -> router.open(AppRoute.Jiaocai1Reader(ssno, title)) },
                initialTab = if (demo != null || loginState.hasCredentials) 0 else 1,
                authExpiredRoute = AppRoute.Jiaocai,
            )
        }
        page<AppRoute.Jiaocai1>(transition = expand(AppRoute.Jiaocai1::class)) {
            AppJiaocaiScreen(
                site = jiaocaiSite(loginState),
                onBack = back,
                onOpenBook = { ssno, title -> router.open(AppRoute.Jiaocai1Reader(ssno, title)) },
                initialTab = if (loginState.hasCredentials) 2 else 1,
                authExpiredRoute = AppRoute.Jiaocai1,
            )
        }
        // 横向翻页，关掉页内侧滑返回
        page<AppRoute.Jiaocai1Reader>(
            transition = expand(AppRoute.Jiaocai1Reader::class),
            swipeDismiss = NavSwipeDirection.None,
        ) { reader ->
            val jiaocai1Context = LocalContext.current
            val plugins = remember(jiaocai1Context) { PluginManager.get(jiaocai1Context) }
            LaunchedEffect(plugins) { plugins.refresh() }
            val compatiblePlugins = if (demo == null) plugins.records.filter {
                it.enabled && it.id !in plugins.brokenIds &&
                    it.manifest.apiVersionError() == null && it.manifest.hostVersionError() == null
            } else emptyList()
            val textbookPlugin = compatiblePlugins.firstOrNull { it.id == TextbookPluginBridge.ID }
            val textbookPluginEnabled = textbookPlugin != null
            val annotationProfile = textbookPlugin?.manifest?.readerAnnotations
            val penPalette = remember(annotationProfile) {
                annotationProfile?.let { profile ->
                    fun colors(values: List<com.xjtu.toolbox.plugin.PluginReaderColor>) = values.map {
                        com.xjtu.toolbox.jiaocai1.Jiaocai1PenColor(
                            it.label,
                            it.rgb.drop(1).toInt(16) or (0xFF shl 24),
                        )
                    }
                    fun widths(value: com.xjtu.toolbox.plugin.PluginReaderWidths?) = value?.let { widthSet ->
                        com.xjtu.toolbox.jiaocai1.Jiaocai1PenWidthRange(
                            widthSet.minPercent, widthSet.maxPercent, widthSet.defaultPercent,
                        )
                    }
                    com.xjtu.toolbox.jiaocai1.Jiaocai1PenPalette(
                        colors(profile.ink), colors(profile.highlighter), widths(profile.inkWidths), widths(profile.highlighterWidths),
                    )
                }
            }
            val readerAssistant = compatiblePlugins.firstNotNullOfOrNull { it.manifest.readerAssistant }
                ?: PluginReaderAssistant().takeIf { textbookPluginEnabled }
            val epoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
            val annotationStore = remember(jiaocai1Context, reader.ssno, textbookPluginEnabled, epoch) {
                if (textbookPluginEnabled) AndroidTextbookAnnotations(jiaocai1Context, reader.ssno) else null
            }
            AndroidTextbookAgentLayout(readerAssistant, loginState, router) { askAgent ->
                if (isLocalPdfSsno(reader.ssno)) {
                    val pageTools: ((String, Int) -> Unit)? = if (textbookPluginEnabled) {
                        { title, index ->
                            if (TextbookPluginBridge.select(reader.ssno, title, index)) {
                                PluginOverlay.open(TextbookPluginBridge.ID, TextbookPluginBridge.PAGE)
                            }
                        }
                    } else null
                    val localSource = remember(jiaocai1Context) {
                        LocalPdfJiaocai1Source(null, AndroidLocalPdfStore(jiaocai1Context))
                    }
                    Jiaocai1ReaderScreen(
                        source = localSource,
                        shelfStore = remember(jiaocai1Context) { AppJiaocai1ShelfStore(jiaocai1Context) },
                        ssno = reader.ssno,
                        fallbackTitle = reader.title,
                        onBack = back,
                        onOpenPageTools = pageTools,
                        annotationStore = annotationStore,
                        penPalette = penPalette,
                        onAskAgent = askAgent,
                        askAgentLabel = readerAssistant?.actionLabel.orEmpty(),
                    )
                } else {
                    WithSite("jiaocai") {
                        val jiaocai1Source = remember(it, jiaocai1Context) {
                            LocalPdfJiaocai1Source(
                                AppJiaocai1Source(it, jiaocai1Context.cacheDir),
                                AndroidLocalPdfStore(jiaocai1Context),
                            )
                        }
                        Jiaocai1ReaderScreen(
                            source = jiaocai1Source,
                            shelfStore = remember(jiaocai1Context) { AppJiaocai1ShelfStore(jiaocai1Context) },
                            ssno = reader.ssno,
                            fallbackTitle = reader.title,
                            onBack = back,
                            annotationStore = annotationStore,
                            penPalette = penPalette,
                            onAskAgent = askAgent,
                            askAgentLabel = readerAssistant?.actionLabel.orEmpty(),
                        )
                    }
                }
            }
        }
    }

    /** 全校课程、校历、黄页、学业进度、校车、体测、快速考勤流水。 */
    fun NavEntryBuilder.schoolInfoPages() {
        page<AppRoute.SchoolCourse>(transition = expand(AppRoute.SchoolCourse::class)) {
            // 没会话就直接退回。
            val jwxtSite = loginState.sessionManager?.getSiteOrNull("jwxt")
            if (demo == null && jwxtSite == null) {
                LaunchedEffect(Unit) { back() }
            } else {
                SchoolCourseScreen(
                    source = demo?.student?.schoolCourses ?: remember(jwxtSite) { AppSchoolCourseSource(checkNotNull(jwxtSite)) },
                    onBack = back,
                )
            }
        }
        page<AppRoute.SchoolCalendar>(transition = expand(AppRoute.SchoolCalendar::class)) {
            SchoolCalendarScreen(
                source = demo?.schoolCalendar ?: remember { com.xjtu.toolbox.calendar.SchoolCalendarApi() },
                onBack = back,
                calendarImage = if (demo == null) {
                    { year -> com.xjtu.toolbox.calendar.AppSchoolCalendarImage(year) }
                } else null,
            )
        }
        page<AppRoute.YellowPage>(transition = expand(AppRoute.YellowPage::class)) {
            val yellowPageContext = LocalContext.current
            val yellowPageApi = remember(loginState.accountId) {
                appYellowPageApi(yellowPageContext, loginState.accountId.takeIf { it.isNotEmpty() })
            }
            YellowPageScreen(
                api = yellowPageApi,
                onBack = back,
                errorText = { FriendlyError.of(it, "加载") },
            )
        }
        page<AppRoute.DegreeProgress>(transition = expand(AppRoute.DegreeProgress::class)) {
            val degreeContext = LocalContext.current
            val degreeSource = demo?.degree ?: remember(loginState.sessionManager) {
                loginState.sessionManager?.let { com.xjtu.toolbox.degree.appDegreeSource(degreeContext, it) }
            }
            if (degreeSource != null) {
                com.xjtu.toolbox.degree.DegreeScreen(
                    source = degreeSource,
                    onBack = back,
                    onAskAgent = { sendToPidai(it, router::open) },
                )
            }
        }
        page<AppRoute.CampusBus>(transition = expand(AppRoute.CampusBus::class)) {
            com.xjtu.toolbox.bus.BusScreen(
                source = if (demo != null) DemoBusSource else com.xjtu.toolbox.bus.appBusApi,
                onBack = back,
            )
        }
        page<AppRoute.Fitness>(transition = expand(AppRoute.Fitness::class)) {
            val fitnessContext = LocalContext.current
            val account = loginState.accountId.takeIf { it.isNotEmpty() }
            val sportsEpoch = com.xjtu.toolbox.account.AccountContext.switchEpoch
            val sportsCalendar = remember(account, sportsEpoch) {
                val session = com.xjtu.toolbox.schedule.DataScheduleSession(
                    { loginState.sessionManager }, { loginState.sessionManager?.credentials },
                )
                com.xjtu.toolbox.sports.SportsScheduleCalendar(
                    com.xjtu.toolbox.data.DataCache(fitnessContext, account),
                    { session.ensureLogin(userInitiated = false) },
                    { com.xjtu.toolbox.account.AccountContext.switchEpoch == sportsEpoch },
                )
            }
            WithSite("fitness") { site ->
                com.xjtu.toolbox.sports.CampusSportsScreen(
                    source = remember(site, account, sportsEpoch) { com.xjtu.toolbox.fitness.CampusSportsApi(site) },
                    fitnessSource = remember(site, account, sportsEpoch) { com.xjtu.toolbox.fitness.FitnessApi(site) },
                    accountKey = "${account.orEmpty()}_$sportsEpoch",
                    runningAccountId = account.orEmpty(),
                    runningWebSession = site,
                    onBack = back,
                    onOpenWeb = { url -> router.open(AppRoute.Browser(url)) },
                    loadTermStart = sportsCalendar::start,
                    onScoreLoaded = { year, score ->
                        val stat = com.xjtu.toolbox.home.fitnessHomeStat(year.name, score)
                        HomeStats.push(fitnessContext, AppRoute.Fitness, stat.value, stat.detail, account, stat.lines)
                        HomeStats.markFetched(fitnessContext, AppRoute.Fitness, account)
                        com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                    },
                )
            }
        }
        page<AppRoute.Iclassface>(transition = expand(AppRoute.Iclassface::class)) {
            WithSite("iclassface") { site ->
                IclassfaceScreen(
                    source = remember(site) { AppIclassfaceSource(site) },
                    onBack = back,
                )
            }
        }
    }

    /** 插件、内置浏览器、设置、消息收纳、扫一扫、小贴士、公告详情。 */
    fun NavEntryBuilder.systemPages() {
        // 插件管理：列表和详情是两个路由类型，各占一层返回栈
        page<AppRoute.Plugins>(transition = expand(AppRoute.Plugins::class)) {
            com.xjtu.toolbox.plugin.PluginsPage(
                onBack = back,
                onOpenDetail = { id -> router.open(AppRoute.PluginDetail(id)) },
            )
        }
        // web 插件：内置浏览器（可选 WebVPN）
        page<AppRoute.PluginWeb>(transition = expand(AppRoute.PluginWeb::class)) { web ->
            com.xjtu.toolbox.plugin.PluginWebScreen(
                pluginId = web.pluginId,
                loginState = loginState,
                demo = demo != null,
                onBack = back,
            )
        }
        page<AppRoute.PluginTools>(transition = expand(AppRoute.PluginTools::class)) { tools ->
            com.xjtu.toolbox.plugin.PluginToolsScreen(
                pluginId = tools.pluginId,
                onBack = back,
            )
        }
        page<AppRoute.PluginDetail>(transition = expand(AppRoute.PluginDetail::class)) { detail ->
            com.xjtu.toolbox.plugin.PluginDetailScreen(
                pluginId = detail.pluginId,
                onBack = back,
            )
        }
        // 插件自己的一级公开页：和普通页面一样进返回栈、能深链、能断言来源
        page<AppRoute.Plugin>(transition = expand(AppRoute.Plugin::class)) { plugin ->
            com.xjtu.toolbox.plugin.PluginPageScreen(
                pluginId = plugin.pluginId,
                pageId = plugin.page,
                onBack = back,
            )
        }
        // WebView 常有横向滚动，关掉页内侧滑返回
        page<AppRoute.Browser>(
            transition = expand(AppRoute.Browser::class),
            swipeDismiss = NavSwipeDirection.None,
        ) { browser ->
            val host = remember(browser.url) { runCatching { Uri.parse(browser.url).host?.lowercase() }.getOrNull() }
            val destinationHost = remember(browser.then) { runCatching { Uri.parse(browser.then).host?.lowercase() }.getOrNull() }
            // #1056 安全：自动登录（cookie/TGC 注入）只给学校域名白名单与场馆 IP。
            // 以前这里对任意网址都回退 jwxt 会话，内置浏览器打开一个普通外链也会被注进学校 cookie。
            val manager = loginState.sessionManager
            val venueFlow = isVenueBrowserFlow(host, destinationHost)
            val campusBrowser = isSchoolHost(host) || isSchoolHost(destinationHost) || venueFlow
            // 「网站导航」（xjtu-links.com）不是学校域，但它是校内服务的目录页：同样带 jwxt 会话进来
            // （browserCarriesCampusSession，含目录页），点开的校内链接才能补新后注进新 TGC、按当前访问方式
            // 走网关（#1020）。cookie 注入仍受 restrictToSchool 白名单约束，目录自己的域拿不到任何会话 cookie。
            val carriesSession = browserCarriesCampusSession(host, destinationHost, browser.url)
            val site = if (carriesSession) {
                manager?.getSiteOrNull(siteKeyForHost(destinationHost ?: host.orEmpty()))
                    ?: manager?.getSiteOrNull("jwxt")
            } else {
                null
            }
            // 这个站点走着 WebVPN（「校外全部经 WebVPN」）时，它的登录态在网关会话里，直连地址上一个 cookie 都没有，
            // 浏览器打开直连地址就得重新登录（#1015）。改成网关地址打开，cookie 用网关那份
            val viaGateway = site?.currentAccessMode == com.xjtu.toolbox.auth.AccessMode.WEBVPN
            // 「网站导航」（xjtu-links.com）里点开的都是校内服务：进页时先把统一认证的登录态补新，
            // 点开时注进 WebView 的 TGC 才是活的；补不上（没网、取消短信验证、未登录）也照常打开，
            // 页里点开时网页还能自己登录。与「官方服务」同一条路，见 ensureYwtbWebSso（#1020、#918）。
            // #1056：只有学校链接的**外部入口**（系统「默认打开」/页内粘贴，external = true）首载前才补新并等待；
            // 普通内置浏览器路由（学籍证明 dzpz、学堂作业提交等应用内页面）保持基线——不额外启动前台补新
            // （可能弹短信验证或拖慢首载），也不改变它们原来的首载时序。场馆预订有自己的会话，不额外补新。
            val schoolEntry = browser.external && campusBrowser && !venueFlow
            // 学校链接外部入口要补的是**目标页真正要用的那一份**登录态（#1056 审查）：「校外全部经 WebVPN」关着时，
            // 一网通办 / 教务钉死直连，图书馆、考勤却绑在网关后端——只跑 ensureYwtbWebSso 补的是直连那份，
            // 校外打开图书馆 / 考勤的链接时网关会话过期了照样落到网关登录页。目标站点此刻在网关后端（viaGateway，
            // 取自同一份 site 快照）时改补网关会话（ensureWebVpnLogin：探活 / 续票 / 必要时重登，顺带覆盖网关背后
            // 那份统一认证登录态）；直连目标仍走 ensureYwtbWebSso（同一 NORMAL backend 的 TGC 各站点共用）。
            val prepareWebSso: (suspend () -> Unit)? = remember(browser.url, manager, demo, viaGateway, schoolEntry) {
                val m = manager
                if (demo != null || m == null || !(isXjtuLinksNavigation(browser.url) || schoolEntry)) {
                    null
                } else {
                    val prepare: suspend () -> Unit = {
                        if (schoolEntry && viaGateway) m.ensureWebVpnLogin() else m.ensureYwtbWebSso()
                    }
                    prepare
                }
            }
            val deferred = schoolEntry && prepareWebSso != null
            val url = remember(browser.url, viaGateway, deferred) {
                browserEntryUrl(browser.url, viaGateway, deferred)
            }
            val thenUrl = remember(browser.then, viaGateway, deferred) {
                browserEntryUrl(browser.then, viaGateway, deferred)
            }
            BrowserScreen(
                initialUrl = url,
                thenUrl = thenUrl,
                site = site,
                cookieClient = if (url.contains("webvpn.xjtu.edu.cn", ignoreCase = true)) loginState.webVpnClientOrNull else null,
                extraCookieDomains = if (carriesSession) {
                    listOfNotNull(host, destinationHost, "webvpn.xjtu.edu.cn".takeIf { viaGateway })
                } else {
                    emptyList()
                },
                prepareWebSso = prepareWebSso,
                awaitWebSsoBeforeLoad = deferred,
                onAskAgent = { sendToPidai(it, router::open) },
                onBack = back,
            )
        }
        // 官方服务：学校官方服务入口宫格。点服务走 Browser——内置浏览器注入统一认证的 TGC，
        // 登录态有效时接入统一认证的服务免密进入；进页时先把统一认证补新（见 OfficialServicesScreen）。
        page<AppRoute.OfficialServices>(transition = expand(AppRoute.OfficialServices::class)) {
            WithSite(com.xjtu.toolbox.auth.YwtbSession.SITE_KEY) { site ->
                com.xjtu.toolbox.officialservices.OfficialServicesScreen(
                    site = site,
                    manager = loginState.sessionManager,
                    onBack = back,
                    onOpen = { url -> router.open(AppRoute.Browser(url)) },
                )
            }
        }
        // 学校链接（#1056）：独立功能页，不是设置里的一行。顶部粘贴学校网址直接交给内置浏览器，
        // 其余篇幅说明默认打开、当前授权状态与厂商差异。外链入口（external）不走 dzpz 登录门禁，
        // 没有校园账号也能打开；有登录态时由 Browser 页按学校域名白名单注入。
        page<AppRoute.SchoolLinks>(transition = expand(AppRoute.SchoolLinks::class)) {
            SchoolLinksScreen(
                onBack = back,
                onOpen = { url -> router.open(AppRoute.Browser(url, external = true)) },
            )
        }
        page<AppRoute.Settings>(transition = expand(AppRoute.Settings::class)) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val options = remember(context) { com.xjtu.toolbox.dev.DemoOptions.settings(context) }
            val guest = rememberGuestSettingsHost(
                "v${com.xjtu.toolbox.BuildConfig.VERSION_NAME}",
                dataPrivacySection = { com.xjtu.toolbox.settings.AppDataPrivacySection(allowCredentials = false) },
            )
            SettingsScreen(
                openDeveloperPage = com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage,
                onDeveloperPageOpened = { com.xjtu.toolbox.dev.DemoOptions.openDeveloperPage = false },
                store = remember { SettingsStore(keyValueStore(SettingsStore.APP_SETTINGS_FILE)) },
                host = if (demo == null && !loginState.hasCredentials) guest.withDeveloperOptions(
                    options,
                    forced = if (com.xjtu.toolbox.dev.DemoOptions.ALWAYS_ON) true else null,
                    page = if (com.xjtu.toolbox.dev.DemoOptions.ALWAYS_ON) ({ com.xjtu.toolbox.dev.DeveloperOptionsScreen(it) }) else null,
                ) else rememberAppSettingsHost(
                    credentialStore = credentialStore,
                    onNetworkModeChanged = { loginState.onNetworkChanged() },
                    agentPage = { onAgentBack ->
                        val agentContext = androidx.compose.ui.platform.LocalContext.current
                        com.xjtu.toolbox.agent.AgentSettingsStandalone(
                            host = remember(agentContext, loginState) {
                                com.xjtu.toolbox.agent.AndroidAgentHost(agentContext, loginState, demo)
                            },
                            onBack = onAgentBack,
                            appearanceSection = if (demo == null) ({ com.xjtu.toolbox.agent.PidaiAppearancePanel { com.xjtu.toolbox.agent.PidaiPushPreferences() } }) else null,
                        )
                    },
                ).let { if (demo != null) it.withDemoCapabilities() else it },
                onBack = back,
            )
        }
        page<AppRoute.Inbox>(transition = expand(AppRoute.Inbox::class)) {
            InboxPage()
        }
        // 扫一扫：顶栏圆钮的落点。ROM 支持金标联盟一镜到底时由 sharedview.SeamlessPageActivity
        // 承载这一屏；其余设备由主界面自己的整屏浮层承载（不压这条路由，见 MainScreen 的 onScan）。
        page<AppRoute.QrScan>(transition = expand(AppRoute.QrScan::class)) {
            com.xjtu.toolbox.qrlogin.QrLoginScreen(
                sessionManager = loginState.sessionManager,
                onBack = back,
                onLibrarySeat = { qr ->
                    com.xjtu.toolbox.library.LibraryFocus.request(qr.focusTarget())
                    router.open(AppRoute.Library)
                },
            )
        }
        // 小贴士与常见问题：首页小贴士的「更多」、我的页入口
        page<AppRoute.Tips>(transition = expand(AppRoute.Tips::class)) {
            com.xjtu.toolbox.tips.TipsScreen(onBack = back, onRoute = { router.open(it) },
                openableRouteIds = demo?.let { com.xjtu.toolbox.demo.demoTipRouteIds() },
                history = if (demo != null) null else com.xjtu.toolbox.bulletin.BulletinHistorySource(
                    com.xjtu.toolbox.BuildConfig.VERSION_NAME, com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                ) {
                    com.xjtu.toolbox.bulletin.BulletinApi.fetch(com.xjtu.toolbox.BuildConfig.VERSION_NAME)?.rawJson
                },
            )
        }
        // 公告详情：首页公告条「查看详情」的落点。ROM 支持金标联盟一镜到底时由
        // sharedview.SeamlessPageActivity 承载同一个屏；其余设备压这条路由，从公告卡放大进来。
        page<AppRoute.NoticeDetail>(transition = expand(AppRoute.NoticeDetail::class)) { route ->
            val context = LocalContext.current
            NoticeDetailScreen(
                notice = route,
                onBack = back,
                onOpenUrl = { url -> if (demo != null) openPublicUrl(context, url) else router.open(AppRoute.Browser(url)) },
                resolveBulletin = { noticeId ->
                    com.xjtu.toolbox.bulletin.BulletinStore().refreshFeed(
                        com.xjtu.toolbox.BuildConfig.VERSION_NAME, com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                    ) {
                        com.xjtu.toolbox.bulletin.BulletinApi.fetch(com.xjtu.toolbox.BuildConfig.VERSION_NAME)?.rawJson
                    }?.items?.firstOrNull { it.id == noticeId }
                },
            )
        }
    }

    /** 社区、反馈、教师检索。 */
    fun NavEntryBuilder.communityPages() {
        page<AppRoute.Community>(transition = expand(AppRoute.Community::class)) {
            val app = LocalContext.current.applicationContext
            androidx.compose.runtime.CompositionLocalProvider(com.xjtu.toolbox.community.LocalCommunityDiagnostics provides { communityDiagnostics(app) }) {
                CommunityScreen(
                    session = remember { SecureGithubSession.get() },
                    deviceAuth = remember {
                        GithubOAuthDeviceAuthRepository(
                            GithubNetwork.client,
                            CommunityRepo.CLIENT_ID,
                        )
                    },
                    onBack = back,
                )
            }
        }
        page<AppRoute.Feedback>(transition = expand(AppRoute.Feedback::class)) {
            val context = LocalContext.current
            androidx.compose.runtime.CompositionLocalProvider(com.xjtu.toolbox.community.LocalCommunityDiagnostics provides { feedbackDiagnostics(context.applicationContext) }) {
            FeedbackScreen(
                source = AppFeedbackSource,
                store = if (demo != null) com.xjtu.toolbox.feedback.FeedbackStore.demo else com.xjtu.toolbox.feedback.FeedbackStore,
                onOpenUrl = { url ->
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                },
                onBack = back,
                onOpenCommunity = if (demo == null) ({ router.open(AppRoute.Community) }) else null,
                polls = com.xjtu.toolbox.feedback.AppFeedbackPolls,
            )
            }
        }
        page<AppRoute.CommunityPost>(transition = expand(AppRoute.CommunityPost::class)) { route ->
            val app = LocalContext.current.applicationContext
            androidx.compose.runtime.CompositionLocalProvider(com.xjtu.toolbox.community.LocalCommunityDiagnostics provides { communityDiagnostics(app) }) {
                CommunityScreen(
                    session = remember { SecureGithubSession.get() },
                    deviceAuth = remember { GithubOAuthDeviceAuthRepository(GithubNetwork.client, CommunityRepo.CLIENT_ID) },
                    onBack = back,
                    discussionNumber = route.number,
                )
            }
        }
        page<AppRoute.Faculty>(transition = expand(AppRoute.Faculty::class)) {
            FacultyScreen(
                source = remember { FacultyApiSource() },
                onBack = back,
                onOpenUrl = { url -> router.open(AppRoute.Browser(url)) },
                photo = { member, modifier -> FacultyPhoto(member, modifier) },
            )
        }
    }

    /** 游戏、学期总结、匹配、账号、WebVPN 转换。 */
    fun NavEntryBuilder.gamePages() {
        page<AppRoute.Games>(transition = expand(AppRoute.Games::class)) {
            GamesScreen(onBack = back, onNavigate = router::open)
        }
        // 每个游戏页都记时长，给学期总结用
        page<AppRoute.Game2048>(transition = expand(AppRoute.Game2048::class)) {
            TrackGamePlaytime("2048")
            Gpa2048Screen(onBack = back)
        }
        page<AppRoute.GameMerge>(transition = expand(AppRoute.GameMerge::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("合成")
            MergeGameScreen(onBack = back)
        }
        page<AppRoute.GameBlocks>(transition = expand(AppRoute.GameBlocks::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("方块")
            BlocksScreen(onBack = back)
        }
        page<AppRoute.GameHop>(transition = expand(AppRoute.GameHop::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("跳一跳")
            HopScreen(onBack = back, landmarkImages = rememberHopLandmarkImages())
        }
        page<AppRoute.GameGomoku>(transition = expand(AppRoute.GameGomoku::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("五子棋")
            GomokuScreen(onBack = back, onlineLobby = rememberAppOnlineLobby())
        }
        page<AppRoute.GameGo>(transition = expand(AppRoute.GameGo::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("围棋")
            GoScreen(onBack = back, onlineLobby = rememberAppOnlineLobby())
        }
        page<AppRoute.GameXiangqi>(transition = expand(AppRoute.GameXiangqi::class), swipeDismiss = NavSwipeDirection.None) {
            TrackGamePlaytime("象棋")
            XiangqiScreen(onBack = back, onlineLobby = rememberAppOnlineLobby())
        }
        page<AppRoute.TermReport>(transition = expand(AppRoute.TermReport::class), swipeDismiss = NavSwipeDirection.None) {
            TermReportScreen(onBack = back, onNavigate = router::openAsPage)
        }
        page<AppRoute.Match>(transition = expand(AppRoute.Match::class)) {
            AppMatchScreen(onBack = back)
        }
        page<AppRoute.Accounts>(transition = expand(AppRoute.Accounts::class)) {
            val context = androidx.compose.ui.platform.LocalContext.current
            val options = remember(context) { com.xjtu.toolbox.dev.DemoOptions.settings(context) }
            AccountManagerScreen(
                accountManager = remember(options, accountManager) { options.accounts(accountManager) },
                accountsRevision = options.added,
                onOpenSettings = if (!loginState.hasCredentials) { { router.open(AppRoute.Settings) } } else null,
                activeAccountId = if (demo != null) DEMO_ACCOUNT_ID else loginState.accountId,
                canAddAccount = demo == null,
                canManageRealAccounts = demo == null,
                accountPhoto = if (demo == null) AppAccountPhotoSource else null,
                onBack = back,
            )
        }
        page<AppRoute.WebVpnConverter>(transition = expand(AppRoute.WebVpnConverter::class)) {
            WebVpnConverterScreen(
                codec = WebVpnUtil,
                onBack = back,
                onOpenWithWebVpn = onOpenWithWebVpn,
                onOpenApply = { router.open(AppRoute.Browser(com.xjtu.toolbox.webvpn.WebVpnDenied.APPLY_URL)) },
            )
        }
        // 付款码是覆盖层，不进返回栈（见 AppRouter.open）
    }
}

/** 打开和返回都使用同一个源卡片叠加层，与目标页双向渐变。 */
@Composable
internal fun ExpandOriginPopOverlay(screenCornerPx: Float) {
    // 自适应刷新率下没人声明就按低档出帧（实测 30 帧）：转场在跑时每帧重画这一层，替整段转场要高帧率
    if (ExpandOrigins.contentTransition.value != null) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxSize()
                .preferredFrameRate(androidx.compose.ui.FrameRateCategory.High)
                .drawBehind { ExpandOrigins.contentTransition.value?.progress },
        )
    }
    OriginContentOverlay(screenCornerPx, com.xjtu.toolbox.ui.components.AppCardColor)
}

/** 等站点会话出现再显示（刚登上时可能晚一两帧注册），约 1.5 秒还没有就 [onTimeout]。 */
@Composable
fun AwaitSite(
    loginState: AppLoginState,
    siteKey: String,
    onTimeout: () -> Unit,
    content: @Composable (SiteSession) -> Unit,
) {
    var site by remember { mutableStateOf(loginState.sessionManager?.getSiteOrNull(siteKey)) }
    val ready = site
    if (ready != null) {
        content(ready)
    } else {
        LaunchedEffect(Unit) {
            repeat(12) {
                delay(120)
                loginState.sessionManager?.getSiteOrNull(siteKey)?.let {
                    site = it
                    return@LaunchedEffect
                }
            }
            onTimeout()
        }
    }
}

/** 公开社区沿用原有诊断字段，不读取手动工单的冷启动统计。 */
internal fun communityDiagnostics(context: android.content.Context): String = diagnosticsText(context, null)

internal fun feedbackDiagnostics(context: android.content.Context): String = diagnosticsText(
    context,
    runCatching { com.xjtu.toolbox.feedback.FeedbackApi.config?.diagnostics?.invoke() }
        .getOrNull()?.takeIf { it.isNotBlank() },
)

private fun diagnosticsText(context: android.content.Context, startup: String?): String = listOfNotNull(
    "app版本：${com.xjtu.toolbox.BuildConfig.VERSION_NAME} (${com.xjtu.toolbox.BuildConfig.VERSION_CODE})",
    "预览版：${if (com.xjtu.toolbox.BuildConfig.IS_PREVIEW) "是" else "否"}",
    "设备型号：${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
    "系统版本：${android.os.Build.DISPLAY}, Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
    startup,
    com.xjtu.toolbox.error.CrashReporter.latestCrash(context)?.let {
        "<details><summary>最近一次崩溃日志</summary>\n\n```\n${it.trim()}\n```\n</details>"
    },
).joinToString("\n")

/** 教材中心会话；没账号时为 null，教材页只剩书架里的本地 PDF 可用。 */
private fun jiaocaiSite(loginState: AppLoginState): SiteSession? =
    loginState.sessionManager?.getSiteOrNull("jiaocai")?.takeIf { loginState.hasCredentials }

private fun siteKeyForHost(host: String): String = when {
    host == "dzpz.xjtu.edu.cn" -> "dzpz"
    "tyxylp.xjtu.edu.cn" in host -> "fitness"
    "rg.lib.xjtu.edu.cn" in host -> "library"
    "jwapp.xjtu.edu.cn" in host -> "jwapp"
    "ywtb.xjtu.edu.cn" in host || "workflow.xjtu.edu.cn" in host -> "ywtb"
    "ncard.xjtu.edu.cn" in host -> "campus_card"
    "kq.xjtu.edu.cn" in host -> "new_attendance"
    // 学堂与它的移动端站点（作业提交页在那儿）同一个站点会话：不写这一条会落到 else 的
    // 「jwxt」，虽然眼下两者都锁在 NORMAL backend、拿的是同一罐 cookie，但那是巧合不是语义。
    "lms-new.xjtu.edu.cn" in host || "lms-h5.xjtu.edu.cn" in host -> "lms"
    "202.117.17.144" in host -> "venue"
    else -> "jwxt"
}

/**
 * 把通知、活动、网页转给小岱：开新对话，问题填进输入框、页面内容挂成「附带」标签，
 * 由用户自己改一改再点发送（不替他发）。
 */
private fun sendToPidai(forward: com.xjtu.toolbox.agent.AgentForward, open: (AppRoute) -> Unit) {
    com.xjtu.toolbox.agent.AgentPendingPrompt.set(forward.text, snapshot = forward.snapshot, draftOnly = true, label = forward.label)
    open(AppRoute.Agent)
}
