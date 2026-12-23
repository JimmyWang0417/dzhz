package com.xjtu.toolbox.main

import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.dev.DemoOptions
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import com.xjtu.toolbox.agent.feedPidaiTouch
import androidx.compose.ui.text.font.FontWeight
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.AppLoginStateViewModel
import com.xjtu.toolbox.auth.LocalAppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.isSchoolLinkLaunch
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.game.board.LeaderboardHost
import com.xjtu.toolbox.home.HomeStatsRefresher
import com.xjtu.toolbox.auth.handleAuthExpired
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.card.refreshCampusCardCache
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.nav.AppNavHost
import com.xjtu.toolbox.nav.AppPageDeps
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.onboarding.OnboardingStore
import com.xjtu.toolbox.pay.PaymentCodeDialog
import com.xjtu.toolbox.shell.rememberSharedPageWallpaper
import com.xjtu.toolbox.shell.forRoute
import com.xjtu.toolbox.ui.LocalIsWideLayout
import com.xjtu.toolbox.ui.calculateIsWideLayout
import com.xjtu.toolbox.ui.components.MorphingLoader
import com.xjtu.toolbox.ui.glass.LocalGlassStyle
import com.xjtu.toolbox.ui.glass.coui.couiBackdrop
import com.xjtu.toolbox.widget.CampusCardWidgetUpdater
import com.xjtu.toolbox.widget.NoticeWidgetUpdater
import com.xjtu.toolbox.widget.ScheduleWidgetUpdater
import com.xjtu.toolbox.widget.TodoWidgetUpdater
import com.xjtu.toolbox.nav.AwaitSite
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import com.xjtu.toolbox.ui.components.showReplacing
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack
import top.yukonga.miuix.kmp.window.WindowDialog
import kotlin.coroutines.resume

/**
 * 应用的根：导航、启动时的登录恢复、前后台与网络变化、协议与公告。
 *
 * @param initialRoute 启动意图要打开的页面（深链、快捷方式、通知、小组件），消费后回调 [onInitialRouteConsumed]
 * @param launchOwner 这一趟启动请求的所有权对象（Activity 的请求实例）：消费回调把它原样交回，
 *   Activity 只认自己当前那条的对象身份才清（审核 #1131 四轮 Major：旧启动迟到的消费不能清掉新启动）
 * @param schoolLinkHold 这条启动是校园链接「默认打开」时的剪贴板抑制凭据；不是校园链接启动为 null
 * @param initialTab 启动意图要切到的 tab
 * @param onReady 首帧画出后调用，SplashScreen 据此消失
 */
@Composable
internal fun AppRoot(
    initialRoute: AppRoute?,
    initialLmsRecipient: String? = null,
    launchOwner: Any? = null,
    schoolLinkHold: com.xjtu.toolbox.browser.ClipboardSchoolLink.LaunchHold? = null,
    onInitialRouteConsumed: (Any?) -> Unit,
    initialTab: BottomTab?,
    onInitialTabConsumed: () -> Unit,
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    val viewModel = com.xjtu.toolbox.auth.ProcessLoginState.get(context)
    val loginState = viewModel.loginState
    val demo = if (DemoOptions.demo) checkNotNull(DemoOptions.schedule) else null
    // 留在根上的 MFA 能覆盖账号验证，临时身份期间不组合校园业务页。
    if (demo == null || viewModel.accountManager.identityChanging) MfaDialogHost(loginState.sessionManager)
    if (demo == null && viewModel.accountManager.identityChanging) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { MorphingLoader(size = 44.dp) }
        return
    }
    val session = demo ?: loginState.accountId
    AccountPageScope(session, demo != null) {
        AppSessionContent(
            viewModel, demo, initialRoute, initialLmsRecipient, launchOwner, schoolLinkHold, onInitialRouteConsumed,
            initialTab, onInitialTabConsumed, onReady,
        )
    }
}

@Composable
private fun AppSessionContent(
    viewModel: AppLoginStateViewModel,
    demo: DemoScheduleHost?,
    initialRoute: AppRoute?,
    initialLmsRecipient: String?,
    launchOwner: Any?,
    schoolLinkHold: com.xjtu.toolbox.browser.ClipboardSchoolLink.LaunchHold?,
    onInitialRouteConsumed: (Any?) -> Unit,
    initialTab: BottomTab?,
    onInitialTabConsumed: () -> Unit,
    onReady: () -> Unit,
) {
    val context = LocalContext.current
    val loginState = viewModel.loginState
    val credentialStore = viewModel.credentialStore

    // 切号、退出时立即撤掉上一账号的内容，再从持久化激活指针读取新账号。
    LaunchedEffect(loginState.accountId) {
        // 插件页可能显示上一账号的校园数据：切号先关掉，避免串号
        com.xjtu.toolbox.plugin.PluginOverlay.close()
        com.xjtu.toolbox.nav.ExpandOrigins.clear()
        if (demo == null) {
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.cancel(context)
            com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
        }
    }

    // 类型参数必须写父类型，否则推断成 AppRoute.Main，存盘时序列化失败
    val backStack = if (demo == null) rememberNavBackStack<AppRoute>(AppRoute.Main)
    else remember { top.yukonga.miuix.kmp.nav.core.navBackStackOf(AppRoute.Main) }
    val hostView = LocalView.current
    val navigator = remember(backStack, hostView) { AppNavigator(backStack, hostView) }
    val tabs = rememberSessionTabs(credentialStore, demo != null)

    val router = remember(navigator, tabs) {
        AppRouter(navigator, tabs, loginState, credentialStore, context.applicationContext, demo = demo != null)
    }

    val restore = rememberSessionRestore(loginState, demo, onReady)
    val mainWindow = remember(router, navigator) { AppWindow(AppWindow.MAIN, router, com.xjtu.toolbox.nav.ExpandOrigins.mainScope) { navigator.current } }
    RegisterAppWindow(mainWindow)
    // 栈顶子页（栈底主界面为 null）：子页上放悬浮小岱球，小岱也据此知道没登记快照的页叫什么
    val topRoute by remember(backStack) {
        androidx.compose.runtime.derivedStateOf { (backStack.lastOrNull() as? AppRoute)?.takeIf { it != AppRoute.Main } }
    }
    // 小岱大半屏（半屏面板）画在所有页面之上：默认打开的校园链接要像剪贴板消息条那样先把它收起来（#1141），
    // 所以这里先建好 stage，再交给启动路由的 effect 用。
    val pidaiStage = rememberPidaiStage(
        top = { topRoute },
        // 首页上点球是直接进小岱页，没有「这一页」；小岱页自己也不算
        tabTitle = { tabs.bar.firstOrNull { it.id == tabs.selectedId && it.core != BottomTab.HOME && it.core != BottomTab.PIDAI }?.label },
    )
    SessionLaunchEffects(loginState, router, demo != null, restore.gateReady, initialTab, onInitialTabConsumed)
    LaunchRouteEffect(
        initialRoute, launchOwner, schoolLinkHold, restore.gateReady, router, tabs, onInitialRouteConsumed,
        initialLmsRecipient, loginState.accountId.takeIf { demo == null },
        onSchoolLinkOpened = { pidaiStage.hover = false },
    )
    if (demo == null) MainHandoffEffect(restore.gateReady, router)

    // 用户协议：同意前不渲染主界面
    var eulaAccepted by remember { mutableStateOf(credentialStore.isEulaAccepted()) }
    if (!eulaAccepted) {
        EulaScreen(onAccept = {
            credentialStore.acceptEula()
            eulaAccepted = true
        })
        return
    }

    // 匿名使用统计弹窗中「允许」默认勾选，但仍需用户确认；拒绝或允许后都记住选择，以后可在设置改动。
    var telemetryDecisionMade by remember {
        mutableStateOf(!com.xjtu.toolbox.telemetry.TelemetryRecorder.needsConsent())
    }
    if (demo == null && !telemetryDecisionMade) {
        com.xjtu.toolbox.telemetry.TelemetryConsentDialog(
            onAllow = {
                com.xjtu.toolbox.telemetry.TelemetryRecorder.setEnabled(true)
                telemetryDecisionMade = true
            },
            onDecline = {
                com.xjtu.toolbox.telemetry.TelemetryRecorder.setEnabled(false)
                telemetryDecisionMade = true
            },
        )
        return
    }

    if (demo == null) FirstRunLogin(restore.gateReady, loginState, router)

    val notices = if (demo == null) rememberLaunchNotices(credentialStore) else null
    if (notices != null) LaunchNoticeDialogs(notices)

    val openWithWebVpn = rememberWebVpnOpener(loginState, router)

    // 宽屏判断在根部算一次往下传，保证同一帧各处结论一致
    val navStyle by AppearanceSettings.get(context).navBarStyle.collectAsStateWithLifecycle()
    val reducedEffects by AppearanceSettings.get(context).reducedEffects.collectAsStateWithLifecycle()
    // 全应用的「从这一块打开某页」：ROM 支持就走一镜到底，否则照常压路由（见 seamlessOpener）
    val seamlessOpen = remember(router, loginState) {
        com.xjtu.toolbox.sharedview.seamlessOpener(context, loginState, router::landsOnBar, router::open)
    }
    CompositionLocalProvider(
        LocalAppLoginState provides loginState,
        com.xjtu.toolbox.nav.LocalSeamlessOpener provides seamlessOpen,
        com.xjtu.toolbox.nav.LocalOpenAgentSettings provides {
            // 小岱卡未配置提示的跳转（#728）：先挂上「进设置页」的请求，再走小岱；子页上会弹大半屏
            if (router.canOpen(AppRoute.Agent)) {
                com.xjtu.toolbox.nav.AgentSettingsRequest.request()
                router.open(AppRoute.Agent)
            }
        },
        com.xjtu.toolbox.auth.LocalAuthExpiry provides com.xjtu.toolbox.auth.AuthExpiryHandler { route, onBack ->
            loginState.handleAuthExpired(route, onBack)
        },
        LocalIsWideLayout provides calculateIsWideLayout(),
        LocalGlassStyle provides (navStyle == CredentialStore.NAV_STYLE_FLOATING),
        com.xjtu.toolbox.ui.components.LocalReducedEffects provides reducedEffects,
    ) {
        // 小游戏排行榜的弹窗（上榜询问、榜单），同理挂在导航外层
        if (demo == null) LeaderboardHost()

        // 子页的依赖只建一次：底栏格按它缓存页面条目
        val currentOpenWithWebVpn by rememberUpdatedState(openWithWebVpn)
        val pageDeps = remember(router, loginState, credentialStore) {
            AppPageDeps(router, loginState, credentialStore, viewModel.accountManager, demo = demo) { currentOpenWithWebVpn(it) }
        }
        LaunchedEffect(DemoOptions.openDeveloperPage) {
            if (demo != null && DemoOptions.openDeveloperPage) router.open(AppRoute.Settings)
        }
        // 剪贴板里的校园链接（开关默认关，不阻塞启动）：
        // - 主界面露着、不在小岱页 / 大半屏小岱、也没有半屏抽屉盖着底栏：小岱球头顶冒泡；
        //   有半屏抽屉（主页设置、通知来源、收纳设置……）开着时气泡位被抽屉盖住，不用小岱气泡，
        //   改在底部显示可点的消息条（消息条画在抽屉之上，照样看得到、点得到）；
        // - 不在主界面（压栈子页、小岱页、大半屏小岱）：不用悬浮球冒泡，同样改在底部显示可点的消息条。
        // 放在导航外层：主界面被压栈页盖住时会退出组合，挂在里面就收不到「切回盒子」那一下。
        if (demo == null) {
            // 气泡位本来就空着的条件（不在压栈页、不在小岱页、大半屏小岱没开）。
            // 半屏抽屉 / 独立窗口抽屉盖着底栏的情况由 ClipboardLinkWatcher 自己读 OpenDrawers 判定：
            // 放在这里算的话，抽屉关掉那一刻计数已归零、重组还没把新值交进来，会拿旧值误判落点。
            // 传读取函数：复核剪贴板要挂起，返回时必须现读此刻的气泡位，不能用启动这次 effect 时的布尔快照。
            // 读数从 derivedStateOf 取（它本身就是 State 的读取）：读最新值，且在同一快照里读会让快照订阅失效、复核返回后重跑守卫。
            val bubbleSlotReady = remember(tabs, pidaiStage) {
                androidx.compose.runtime.derivedStateOf {
                    topRoute == null && tabs.selectedId != BottomTab.PIDAI.name && !pidaiStage.hover
                }
            }
            ClipboardLinkWatcher(bubbleSlotReady = { bubbleSlotReady.value })
        }
        val qrLoginOverlay = remember { mutableStateOf(false) }
        MainWallpaperEffect(tabs, topRoute, pidaiStage, qrLoginOverlay)
        // 在首页以外（子页、别的底栏页）要打开小岱：弹大半屏，不整页跳
        androidx.compose.runtime.SideEffect {
            router.pidaiOverlay = {
                val elsewhere = topRoute != null || tabs.selectedId != BottomTab.HOME.name
                if (elsewhere) pidaiStage.hover = true
                elsewhere
            }
        }
        ProvidePidaiStage(pidaiStage) {
        // 别在这里套 Scaffold 给弹窗当宿主：SubcomposeLayout 会让整棵导航树被丢弃重建。
        // 外面这层 Box 喂手指位置给屁岱的眼睛，全 App 所有页面都算；玻璃风格下它还是子页悬浮球的采样源
        val pageBackdrop = if (LocalGlassStyle.current) com.xjtu.toolbox.ui.glass.coui.rememberCouiBackdrop() else null
        Box(
            Modifier.fillMaxSize().feedPidaiTouch()
                .then(if (pageBackdrop != null) Modifier.couiBackdrop(pageBackdrop) else Modifier),
        ) {
        AppNavHost(backStack = backStack, deps = pageDeps) {
            MainScreen(
                router = router,
                tabs = tabs,
                onQrLoginOverlayChanged = { qrLoginOverlay.value = it },
                pageDeps = pageDeps,
                loginState = loginState,
                credentialStore = credentialStore,
                accountManager = viewModel.accountManager,
                isRestoring = restore.isRestoring,
                restoreStep = restore.step,
                onWarmupRequest = { restore.warmup(force = true) },
                heroBulletins = notices?.heroBulletins.orEmpty(),
                onHeroBulletinTap = { notices?.onHeroTap(it) },
                onHeroBulletinDismiss = { notices?.dismissHero(it) },
            )
        }
        // 插件页是覆盖层，不进返回栈；账号切换时上面已经关掉。只画在主界面打开的那些
        com.xjtu.toolbox.plugin.PluginPageOverlayHost(AppWindow.MAIN)
        }

        // 子页上的悬浮小岱球 + 大半屏小岱：盖在所有页面之上
        PidaiStageHost(pidaiStage, topRoute, loginState, pageBackdrop, router::open, demo = demo != null)
        // 不在主界面（或主界面有半屏抽屉盖着底栏）时，剪贴板校园链接的底部消息条：
        // 点一下先收起半屏小岱、再用内置浏览器打开（与主界面小岱气泡同一去处）。
        // 半屏小岱开着时消息条就在它面板上面，不先收掉的话浏览器页会被半屏小岱压在后面。
        if (demo == null) {
            ClipboardLinkBarHost(onOpen = { link ->
                openClipboardLink(link, collapsePidai = { pidaiStage.hover = false }) { route -> router.open(route) }
            })
        }
        // 全 App 的短提示（showBriefMessage）：盖在所有页面之上，主界面露着时让开 dock
        BriefMessageHost(dockVisible = topRoute == null)
        }
        WindowOverlays(mainWindow, loginState)
    }
}

/**
 * 一镜到底的独立页要去底栏页 / 切 tab / 回主界面时（[MainHandoff]）：独立页已经关掉，这里接着做。
 * 登录恢复落定前不动，和启动意图（[LaunchRouteEffect]）一个规矩。
 */
@Composable
private fun MainHandoffEffect(gateReady: Boolean, router: AppRouter) {
    LaunchedEffect(MainHandoff.pending, gateReady) {
        val request = MainHandoff.pending ?: return@LaunchedEffect
        if (!gateReady) return@LaunchedEffect
        MainHandoff.pending = null
        when (request) {
            is MainHandoff.Request.Route -> router.open(request.route)
            is MainHandoff.Request.Tab -> router.selectTab(request.tab)
        }
    }
}

@Composable
private fun rememberSessionTabs(credentialStore: CredentialStore, demo: Boolean): MainTabState {
    val tabs = if (!demo) rememberSaveable(saver = MainTabState.Saver) {
        MainTabState(credentialStore.defaultTab)
    } else remember {
        MainTabState(credentialStore.defaultTab).apply {
            val tab = BarTab.barOf(credentialStore.bottomTabs).firstOrNull { it.id == selectedId }
            if (!isDemoTabAvailable(tab)) jumpHome()
        }
    }
    // 启动意图在 MainScreen 收集设置之前就要按底栏分流，这里先填一次
    remember(tabs) { tabs.bar = BarTab.barOf(credentialStore.bottomTabs) }
    return tabs
}

@Composable
private fun FirstRunLogin(gateReady: Boolean, loginState: AppLoginState, router: AppRouter) {
    val context = LocalContext.current
    // 首启直接送新用户去登录；等 gateReady 免得把老用户误判成新用户
    LaunchedEffect(gateReady) {
        if (!gateReady || !OnboardingStore.needsFirstRunLogin(context)) return@LaunchedEffect
        OnboardingStore.markDone(context)
        if (!loginState.hasCredentials) router.open(AppRoute.Accounts)
    }
}

@Composable
private fun rememberWebVpnOpener(loginState: AppLoginState, router: AppRouter): (String) -> Unit {
    val scope = rememberCoroutineScope()
    // 「用 WebVPN 打开」：先探活，失效就在 App 内重登，免得网页里让用户输密码
    var webVpnJob by remember { mutableStateOf<Job?>(null) }
    return { url ->
        if (router.canOpen(AppRoute.Browser(url))) {
            webVpnJob?.cancel()
            webVpnJob = scope.launch {
                if (loginState.ensureWebVpnClient() != null) router.open(AppRoute.Browser(url))
            }
        }
    }
}

/**
 * 每个窗口都挂的一层：插件管理的请求、付款码覆盖层。
 * 插件跳转的回调由 [AppWindows] 在窗口回到前台时绑定，这里不再按组合先后去抢。
 */
@Composable
internal fun WindowOverlays(window: AppWindow, loginState: AppLoginState) {
    // 插件管理页（列表 / 详情）在导航栈里：有人点「插件」就在发请求的那个窗口开一层路由（只消费一次）
    if (com.xjtu.toolbox.plugin.PluginOverlay.listOpen && com.xjtu.toolbox.plugin.PluginOverlay.listWindow == window.id) {
        LaunchedEffect(Unit) {
            com.xjtu.toolbox.plugin.PluginOverlay.consumeListRequest()
            window.router.open(com.xjtu.toolbox.nav.AppRoute.Plugins)
        }
    }
    PaymentCodeOverlay(window.router, loginState)
}

@Composable
private fun SessionLaunchEffects(
    loginState: AppLoginState,
    router: AppRouter,
    demo: Boolean,
    gateReady: Boolean,
    initialTab: BottomTab?,
    onInitialTabConsumed: () -> Unit,
) {
    val context = LocalContext.current
    // ── 启动意图 ──
    LaunchedEffect(initialTab) {
        initialTab ?: return@LaunchedEffect
        router.selectTab(initialTab)
        onInitialTabConsumed()
        if (!demo && initialTab == BottomTab.COURSES) prewarmJwxt(context, loginState)
    }
    // 页面登录过期已自行退回（handleAuthExpired），等退场动画走完重新打开它。独立窗口的由它自己重开。
    // 登录恢复落定前不动（独立窗口交过来时主界面可能刚被重建），和启动意图一个规矩
    LaunchedEffect(loginState.pendingRetry, gateReady) {
        if (demo || !gateReady) return@LaunchedEffect
        val retry = loginState.pendingRetry?.takeIf { it.window == AppWindow.MAIN } ?: return@LaunchedEffect
        loginState.pendingRetry = null
        delay(200)
        if (retry.session == loginState.retrySession()) router.open(retry.route)
    }

    if (!demo) {
        CampusCardResumeRefresh(loginState)
        NetworkChangeWatcher(loginState, AppWindow.MAIN)
    }

    // 首次登录 / 切账号后校园网状态可能还没探过，补探一次
    LaunchedEffect(loginState.isLoggedIn, loginState.accountId) {
        if (demo || !loginState.isLoggedIn || loginState.isOnCampus != null) return@LaunchedEffect
        withContext(Dispatchers.IO) {
            runCatching { loginState.ensureCampusDetected() }
                .onFailure { Log.w("Campus", "login campus detect failed", it) }
        }
    }
}

internal fun acceptsLmsReminder(recipient: String, sessionAccount: String?, activeAccount: String?) =
    recipient.isNotBlank() && recipient == sessionAccount && recipient == activeAccount

/** 旧通知和跨账号点击保留学堂首页入口，绝不沿用原来的公告、活动及已读动作。 */
internal fun openLaunchRoute(
    route: AppRoute,
    recipient: String?,
    sessionAccount: String?,
    activeAccount: () -> String?,
    tryOpen: (AppRoute) -> Boolean,
    acknowledge: () -> Unit,
): Boolean {
    if (route == AppRoute.Main) return false
    if (recipient == null || route !is AppRoute.Lms) {
        return tryOpen(route)
    }
    if (!acceptsLmsReminder(recipient, sessionAccount, activeAccount())) {
        return tryOpen(AppRoute.Lms())
    }
    val opened = tryOpen(route)
    if (opened && acceptsLmsReminder(recipient, sessionAccount, activeAccount())) acknowledge()
    return opened
}

/**
 * #1141：系统「默认打开」把校园链接交给盒子、内置浏览器页真的打开（[opened]）时，像剪贴板消息条那样先收起半屏小岱
 * （`pidaiStage.hover = false`）。半屏小岱画在所有页面之上，不先收掉的话浏览器页会被它压在后面；
 * 别处（压栈子页、小岱整页、本来就没开半屏）置 false 无副作用。导航没落地（离线 / 维护 / 被拒绝）时不动它。
 * 纯函数只为能单测「什么时候收」；真正的收起来由调用方传入的 [collapsePidai] 做。
 */
internal fun collapsePidaiForSchoolLink(route: AppRoute?, opened: Boolean, collapsePidai: () -> Unit) {
    if (opened && route.isSchoolLinkLaunch()) collapsePidai()
}

@Composable
private fun LaunchRouteEffect(
    initialRoute: AppRoute?,
    launchOwner: Any?,
    schoolLinkHold: com.xjtu.toolbox.browser.ClipboardSchoolLink.LaunchHold?,
    gateReady: Boolean,
    router: AppRouter,
    tabs: MainTabState,
    onConsumed: (Any?) -> Unit,
    lmsRecipient: String?,
    sessionAccount: String?,
    onSchoolLinkOpened: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val windowInfo = LocalWindowInfo.current
    // 登录恢复前由 Activity 保有请求，避免切号重建页面时丢掉尚未处理的跳转。
    // launchOwner 也是 key：同路由的新一次启动（新对象）必须重启这一趟，旧那趟被取消时不能收尾新启动。
    // 不要把 sessionAccount（账号）放进 key：切号会拆掉并重建整个会话组合，旧会话里已经采纳的启动请求如果没收尾，
    // 新账号会把同一条请求再执行一遍（外部校园 Browser 路由会在新账号下重新导航）；消费与所有权只认 launchOwner。
    LaunchedEffect(initialRoute, launchOwner, gateReady, lmsRecipient) {
        if (initialRoute == null) return@LaunchedEffect
        if (!gateReady) {
            // 日程在底栏时先切过去显示缓存，不提前消费启动请求。
            if (initialRoute == AppRoute.Schedule && tabs.bar.any { it.core == BottomTab.COURSES }) {
                router.selectTab(BottomTab.COURSES)
            }
            return@LaunchedEffect
        }
        val opened = openLaunchRoute(
            initialRoute, lmsRecipient, sessionAccount,
            activeAccount = { com.xjtu.toolbox.account.AccountContext.activeAccountId },
            tryOpen = { router.tryOpen(it) },
        ) {
            com.xjtu.toolbox.inbox.InboxStore.acknowledge(category = com.xjtu.toolbox.inbox.InboxCategories.LMS)
        }
        // #1141：默认打开的校园链接落地后，像剪贴板消息条那样先收起半屏小岱，浏览器页才不会被它压在后面
        collapsePidaiForSchoolLink(initialRoute, opened, onSchoolLinkOpened)
        // 在真正读之前现查窗口焦点与生命周期状态（不能读进 effect 启动时的快照：挂起期间可能已经失焦）
        val canRead = { windowInfo.isWindowFocused && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) }
        // 系统「默认打开」的剪贴板抑制：只有导航真的落地（router.tryOpen 返回 true）才记为已提醒并解除抑制；
        // 没落地（离线、维护、被拒绝）就撤销抑制，同一次复制之后照常提醒（审核 #1131 三轮）。
        // 结清只在窗口 RESUMED 且有焦点时读剪贴板：此刻不满足 / 读不成，抑制留着并记为已落地，
        // 由前台扫描补结清（审核 #1131 四轮）。这里先记上「已落地」，免得 Activity 销毁时被当成没落地而撤销。
        // 采纳与结清的顺序、以及会话组合被拆（切号）时结清不被取消，都收在 [completeAdoptedLaunch] 里（审核 #1131 五轮）。
        completeAdoptedLaunch(
            markLanded = {
                if (schoolLinkHold != null && opened) com.xjtu.toolbox.browser.ClipboardSchoolLink.markLaunchLanded(schoolLinkHold)
            },
            // 只消费自己那条启动请求：把所有权对象原样交回，Activity 按对象身份决定清不清——
            // 结清在 IO 上挂起期间来的新启动（新对象）不能被旧启动的恢复清掉（审核 #1131 四轮 Major）。
            onConsumed = { onConsumed(launchOwner) },
            settle = { settleSchoolLinkLaunch(context, initialRoute, opened, canRead, schoolLinkHold) },
        )
    }
    // 已落地待补结清的剪贴板抑制由监听器在前台有焦点时补结清（见 ClipboardLinkWatcher 的扫描），这里不再重复一份：
    // 补结清也要实时核对焦点与 RESUMED（审核 #1131 五轮），且同一件事只留一个调用点，免得两处各自读剪贴板。
}

/**
 * 启动请求被本会话采纳之后的三步（审核 #1131 五轮）：
 * 1. 导航已落地就先记上「已落地」（纯内存，不读剪贴板）；
 * 2. **在挂起之前**同步交回请求所有权（[onConsumed]）：切号会拆掉并重建整个会话组合（[AccountPageScope] 按账号 key），
 *    已采纳的请求若还留在 Activity 里，新账号的会话会拿到同一条再执行一遍（外部校园 Browser 路由会重新导航）；
 * 3. 再挂起到 IO 上结清剪贴板抑制。这一步用 [NonCancellable] 包住：组合被拆、协程被取消时结清也会做完
 *    （只读剪贴板、写「已提醒」，不绑定账号），不会留下半截状态；即便没来得及做完，已落地的抑制也会由前台扫描补结清。
 */
internal suspend fun completeAdoptedLaunch(
    markLanded: () -> Unit,
    onConsumed: () -> Unit,
    settle: suspend () -> Unit,
) {
    markLanded()
    onConsumed()
    withContext(NonCancellable) { withContext(Dispatchers.IO) { settle() } }
}

/**
 * 启动导航结束后结清「系统默认打开」的剪贴板抑制（审核 #1131 三轮）：
 * - 不是校园链接启动：什么都不做；
 * - 导航真的落地（[opened] = true，浏览器页已打开）：把剪贴板里与闸门选定地址相同的那次复制记为已提醒并解除抑制；
 *   只在 [canRead] 为真（窗口 RESUMED 且有焦点）时读剪贴板；此刻不满足 / 读不成时保留抑制并记为已落地待结清，
 *   由监听器前台有焦点的扫描补上（审核 #1131 四轮）；
 * - 导航没落地（离线、维护、被拒绝）：只撤销抑制、不写盘，同一次复制之后照常提醒。
 *
 * @param hold 这条启动的抑制凭据（[com.xjtu.toolbox.MainActivity.LaunchRequest.hold]）；null = 不是校园链接启动或没有抑制
 * @param canRead 实时谓词：窗口 RESUMED 且有焦点时才读剪贴板；不满足时保留抑制并记为已落地待补结清
 */
internal fun settleSchoolLinkLaunch(
    context: Context,
    route: AppRoute?,
    opened: Boolean,
    canRead: () -> Boolean = { true },
    hold: com.xjtu.toolbox.browser.ClipboardSchoolLink.LaunchHold? = null,
) {
    if (route == null || !route.isSchoolLinkLaunch()) return
    val url = (route as AppRoute.Browser).url
    // 只结清自己的凭据：给了 hold 就只认它（旧启动迟到的结清动不了新启动的抑制）；
    // 没给（只按路由结清的调用方 / 单测）才按当前抑制的地址找回凭据。
    val owner = hold ?: com.xjtu.toolbox.browser.ClipboardSchoolLink.pendingLaunchFor(url) ?: return
    if (opened) {
        com.xjtu.toolbox.browser.ClipboardSchoolLink.commitSuppressedLaunch(context, url, owner, canRead)
    } else {
        com.xjtu.toolbox.browser.ClipboardSchoolLink.cancelSuppressedLaunch(owner)
    }
}

@Composable
private fun MainWallpaperEffect(
    tabs: MainTabState,
    topRoute: AppRoute?,
    pidaiStage: PidaiStage,
    qrLoginOverlay: androidx.compose.runtime.State<Boolean>,
) {
    val window = LocalActivity.current?.window ?: return
    val shared = rememberSharedPageWallpaper()
    val selectedTab = tabs.bar.firstOrNull { it.id == tabs.selectedId } ?: tabs.bar.firstOrNull()
    val pageUsesWallpaper = if (topRoute != null) {
        shared.forRoute(topRoute)?.system == true
    } else {
        selectedTab?.core == BottomTab.HOME ||
            selectedTab != null && shared.forRoute(selectedTab.route)?.system == true
    }
    val hover = pidaiStage.hoverVisibility
    val legacyOverlay = com.xjtu.toolbox.ui.components.LocalLegacyWallpaperTouch.current &&
        (qrLoginOverlay.value || hover.targetState || hover.currentState || !hover.isIdle)
    val wanted = pageUsesWallpaper && !legacyOverlay && com.xjtu.toolbox.plugin.PluginOverlay.current == null
    ApplySystemWallpaperAfterTransition(window, wanted)
}

/**
 * 开系统壁纸立即开，关要等转场播完：一打开子页就关，下面那页还露着大半，壁纸当场没了，
 * 窗口格式也在动画中途换。主界面和一镜到底的独立页共用这一条。
 */
@Composable
internal fun ApplySystemWallpaperAfterTransition(window: android.view.Window, wanted: Boolean) {
    var held by remember { androidx.compose.runtime.mutableStateOf(wanted) }
    androidx.compose.runtime.LaunchedEffect(wanted) {
        if (!wanted) kotlinx.coroutines.delay(900)
        held = wanted
    }
    ApplySystemWallpaper(window, wanted || held)
}

/** 启动时的登录恢复状态。 */
private class SessionRestore(
    private val loginState: AppLoginState,
    private val credentialStore: CredentialStore,
    private val scope: CoroutineScope,
) {
    var isRestoring by mutableStateOf(false)
    var step by mutableStateOf("")

    /** 登录恢复已落定。 */
    var gateReady by mutableStateOf(false)

    private var lastWarmupAt = 0L

    /** 刚登录完：先登教务建立统一认证会话，再预热常用站点（见 [com.xjtu.toolbox.auth.SessionManager.warmUp]）。 */
    fun warmup(force: Boolean = false) {
        val now = System.currentTimeMillis()
        if (!force && now - lastWarmupAt < 60_000L) return
        lastWarmupAt = now
        val manager = loginState.sessionManager ?: return
        scope.launch(Dispatchers.IO) {
            try {
                com.xjtu.toolbox.dev.DemoOptions.normalOperation {
                    try {
                        manager.ensureSite(LoginType.JWXT)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) { }
                    manager.warmUp(credentialStore.topSites(com.xjtu.toolbox.auth.SessionManager.WARM_SITES))
                }
            } catch (_: com.xjtu.toolbox.auth.StaleSessionOperation) { }
        }
    }

    /**
     * 有凭据但还没有任何会话时，后台只登教务一个站点；其余站点进页面时按需走 SSO，
     * 冷启动不做别的主动认证。
     */
    suspend fun run() {
        if (loginState.hasCredentials && (loginState.sessionManager?.activeSiteCount ?: 0) == 0) {
            isRestoring = true
            withContext(Dispatchers.IO) {
                // 冷启动时网络回调可能不来，主动探一次校园网。和教务登录并行：教务钉死直连，不用等判定
                launch {
                    try {
                        loginState.ensureCampusDetected()
                    } catch (e: Exception) {
                        Log.w("Restore", "网络探测失败", e)
                    }
                }
                try {
                    val startTime = System.currentTimeMillis()
                    step = "正在认证…"
                    val jwxt = com.xjtu.toolbox.dev.DemoOptions.normalOperation { loginState.sessionManager?.ensureSite(LoginType.JWXT) }
                    Log.d("Restore", "完成 ${System.currentTimeMillis() - startTime}ms: JWXT=${jwxt != null}, campus=${loginState.isOnCampus}")
                } catch (e: Exception) {
                    Log.e("Restore", "恢复失败", e)
                }
            }
            isRestoring = false
        }
        gateReady = true
    }
}

@Composable
private fun rememberSessionRestore(loginState: AppLoginState, demo: DemoScheduleHost?, onReady: () -> Unit): SessionRestore {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val restore = remember { SessionRestore(loginState, CredentialStore(context), scope) }
    LaunchedEffect(Unit) {
        // 首帧真正画出后再撤 Splash，免得白屏一闪
        suspendCancellableCoroutine { cont -> view.post { cont.resume(Unit) } }
        if (demo != null) {
            DemoOptions.refreshWidgets(context)
            restore.gateReady = true
            onReady()
            return@LaunchedEffect
        }
        // 升级后旧的小组件实例点击行为滞后，重建一次
        runCatching {
            ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false)
            CampusCardWidgetUpdater.requestUpdate(context)
            NoticeWidgetUpdater.requestUpdate(context)
            TodoWidgetUpdater.requestUpdate(context)
        }
        onReady()
        restore.run()
    }
    return restore
}

/** 从日程 tab 启动时提前登教务。失败交给日程页处理，异常必须吞掉，否则主线程闪退。 */
private suspend fun prewarmJwxt(context: Context, loginState: AppLoginState) {
    if (loginState.sessionManager?.getSiteOrNull("jwxt")?.hasLogin == true || !loginState.hasCredentials) return
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
    val online = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    if (!online) return
    try {
        withTimeoutOrNull(10_000L) {
            withContext(Dispatchers.IO) {
                com.xjtu.toolbox.dev.DemoOptions.normalOperation { loginState.sessionManager?.ensureSite(LoginType.JWXT) }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w("Startup", "预登录教务失败，交给日程页处理: ${e.message}")
    }
}

/**
 * 回到前台时刷新校园卡缓存（只用已有会话，一分钟最多一次）。
 * 不在这里逐站点探活：保活已由 SessionKeepAlive 和请求级重登负责，探活会占住登录锁拖慢所有页面。
 */
@Composable
private fun CampusCardResumeRefresh(loginState: AppLoginState) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val lastRefresh = remember { mutableLongStateOf(0L) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event != Lifecycle.Event.ON_RESUME || !loginState.isLoggedIn) return@LifecycleEventObserver
            val now = System.currentTimeMillis()
            if (now - lastRefresh.longValue < 60_000L) return@LifecycleEventObserver
            lastRefresh.longValue = now
            val cardSite = loginState.sessionManager?.getSiteOrNull("campus_card")?.takeIf { it.hasLogin }
                ?: return@LifecycleEventObserver
            scope.launch {
                try {
                    refreshCampusCardCache(context, cardSite)
                    loginState.campusCardCacheVersion++
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Lifecycle", "ON_RESUME: 校园卡缓存刷新失败: ${e.message}")
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
}

/**
 * 默认网络真变了时（0.3 秒防抖）重探校园网；访问方式真变了且在要登录的页面上，就让该页重新打开。
 *
 * 主界面和一镜到底的独立窗口各挂一个（进程回收后可能只恢复了独立窗口），只有 [window] 是前台那个窗口时才动手，
 * 一次网络变化只处理一遍；不动手的那个也照样记着网络指纹，轮到它时不会把旧指纹当成「换了网络」。
 */
@Composable
internal fun NetworkChangeWatcher(loginState: AppLoginState, window: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        var job: Job? = null
        // 这一轮防抖里默认网络换过（WiFi / 数据互切），而不只是同一张网的属性变化
        val switched = java.util.concurrent.atomic.AtomicBoolean(false)
        fun trigger(reason: String) {
            job?.cancel()
            job = scope.launch {
                // 只等 0.3 秒并掉同一波回调：新网络没起来时探测会判「没网」而不改判，后续回调还会再探
                delay(300L)
                val networkSwitched = switched.getAndSet(false)
                try {
                    Log.d("Network", "Network changed ($reason, switched=$networkSwitched), re-evaluating access mode")
                    val modeChanged = withContext(Dispatchers.IO) { loginState.onNetworkChanged(networkSwitched) }
                    // 看前台那个窗口的栈顶：被一镜到底的独立页盖住时，主界面的栈顶不是用户眼前那一页
                    val window = AppWindows.active
                    val current = window?.currentRoute()
                    if (loginState.isLoggedIn && modeChanged && current?.loginType != null) {
                        Log.d("Network", "Mode changed while on ${current.id} → markStaleAndRetry")
                        loginState.markStaleAndRetry(current, window.id)
                    }
                    // 断网那几秒没拉成的首页数据补一轮（各源仍按 TTL，断网失败不记退避）。
                    // 单独起协程：下一次网络回调会取消本 job，别把跑到一半的刷新也带走
                    if (loginState.isLoggedIn && com.xjtu.toolbox.home.HomeStatsRefresher.isOnline(context)) {
                        scope.launch {
                            com.xjtu.toolbox.home.HomeStatsRefresher.refreshDue(context, loginState.sessionManager, loginState.accountType)
                            com.xjtu.toolbox.home.HomeSignals.bumpStatsVersion()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w("Network", "Network callback error: ${e.message}")
                }
            }
        }
        // 默认网络的指纹：哪张网、什么类型、是否通过验证、地址。注册回调时系统会把当前网络原样再报一遍，
        // 移动数据下信号强弱一变也会回调，指纹没变都不算数；网络本身换了才算「换了网络」
        fun fingerprint(network: Network?): Pair<Network?, String> {
            val caps = network?.let { cm?.getNetworkCapabilities(it) }
            val addrs = network?.let { cm?.getLinkProperties(it) }?.linkAddresses?.joinToString { it.address.hostAddress.orEmpty() }
            return network to "${caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)}:" +
                "${caps?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)}:" +
                "${caps?.hasTransport(NetworkCapabilities.TRANSPORT_VPN)}:" +
                "${caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)}:$addrs"
        }
        val last = java.util.concurrent.atomic.AtomicReference(fingerprint(cm?.activeNetwork))
        loginState.hasNetwork = HomeStatsRefresher.isOnline(context)
        // online 取回调自带的网络状态：网络刚恢复时 activeNetwork 常还没更新，回读会误判没网
        fun onChange(reason: String, online: Boolean) {
            val now = fingerprint(cm?.activeNetwork)
            val prev = last.getAndSet(now)
            if (!AppWindows.isActive(window)) return
            // 回调在后台线程，切回主线程改 Compose 状态
            scope.launch { loginState.hasNetwork = online }
            if (now == prev) return
            if (now.first != prev.first) {
                loginState.sessionManager?.evictConnections()
                switched.set(true)
            }
            trigger(reason)
        }
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onChange("onAvailable", true)
            override fun onLost(network: Network) = onChange("onLost", false)
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) =
                onChange("onCapabilitiesChanged", caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET))
            override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = onChange("onLinkPropertiesChanged", true)
        }
        runCatching { cm?.registerDefaultNetworkCallback(callback) }
            .onFailure { Log.w("Network", "registerDefaultNetworkCallback failed: ${it.message}") }
        onDispose { runCatching { cm?.unregisterNetworkCallback(callback) } }
    }
}

/** 主界面底栏离屏幕底边的高度：[MainScreen] 每次排版写入，[BriefMessageHost] 读。底栏藏起来时是 0。 */
internal object BriefMessageDock {
    var clearance by androidx.compose.runtime.mutableStateOf(0.dp)
}

/**
 * [com.xjtu.toolbox.platform.showBriefMessage] 在安卓上的落点：一颗居中的小胶囊（[com.xjtu.toolbox.ui.components.AppToastHost]）。
 * 主界面和一镜到底的独立页各挂一个，哪个窗口在前台且有焦点就由哪个接；失焦、App 在后台时 sink 撤掉，
 * 这期间新发的提示走系统 Toast。已经在显示的这条不改交系统 Toast：回桌面的手势一开始就失焦、过一会儿才暂停，
 * 分不清是被盖住还是离开了，交过去就会在桌面上再弹一遍；App 里的对话框、底部弹窗都画在同一个窗口里，也盖不住它。
 * [dockVisible]：主界面露着底栏时贴在底栏上方，否则离导航条 96dp。
 */
@Composable
internal fun BriefMessageHost(dockVisible: Boolean) {
    val state = remember { com.xjtu.toolbox.ui.components.AppToastState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val started by lifecycle.currentStateFlow.collectAsState()
    val focused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    val live = focused && started.isAtLeast(Lifecycle.State.STARTED)
    androidx.compose.runtime.DisposableEffect(live, state) {
        val sink: (String) -> Unit = { message -> scope.launch { state.show(message) } }
        if (live) com.xjtu.toolbox.platform.BriefMessages.sink = sink
        onDispose { if (com.xjtu.toolbox.platform.BriefMessages.sink === sink) com.xjtu.toolbox.platform.BriefMessages.sink = null }
    }
    val dock = BriefMessageDock.clearance.takeIf { dockVisible && it > 0.dp }
    com.xjtu.toolbox.ui.components.AppToastHost(state, Modifier.imePadding(), bottomPadding = dock)
}
