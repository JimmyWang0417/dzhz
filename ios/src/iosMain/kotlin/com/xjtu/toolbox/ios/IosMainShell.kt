package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.PidaiStageEnv
import com.xjtu.toolbox.agent.PidaiStageHost
import com.xjtu.toolbox.agent.ProactiveReminderLoop
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.cache.SavedPagesHost
import com.xjtu.toolbox.campus.iosWebVpn
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.MobileMainScreen
import com.xjtu.toolbox.main.MobileScan
import com.xjtu.toolbox.main.MobileSearchHost
import com.xjtu.toolbox.main.MobileTabPages
import com.xjtu.toolbox.main.MobileWindowLayers
import com.xjtu.toolbox.main.ProvideMobileWindow
import com.xjtu.toolbox.main.pidaiPageTitle
import com.xjtu.toolbox.main.pidaiTabTitle
import com.xjtu.toolbox.main.rememberMainTabs
import com.xjtu.toolbox.main.rememberTopSubRoute
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ExpandOrigins
import com.xjtu.toolbox.nav.MobileNavHost
import com.xjtu.toolbox.nav.PageAsTab
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.shell.ShellProactiveSource
import com.xjtu.toolbox.ui.glass.glassNavStyle
import com.xjtu.toolbox.ui.skin.AppSkins
import kotlinx.coroutines.delay
import platform.UIKit.endEditing
import top.yukonga.miuix.kmp.nav.core.navBackStackOf

/** 同一页登录失效后自动重开的冷却：重登后仍失效就停在上一页，不来回弹。 */
private const val REOPEN_COOLDOWN_MS = 30_000L

/** 登录后的主界面，外壳在公共层（docs/mobile-shell.md），这里接 iOS 的数据和系统能力。换账号时整个重建。 */
@Composable
internal fun IosMainShell(
    workspace: IosWorkspace,
    bulletins: IosBulletins,
    appearanceTick: Int,
    look: IosLook,
) {
    val demo = workspace.demo != null
    val type = workspace.accountType
    remember(workspace) {
        // 要赶在第一个页面读「上次的内容」之前放好；演示账号不读也不写
        SavedPagesHost.open = if (demo) null else ({ owner -> iosAccountCache(owner ?: workspace.accountId) })
        workspace
    }
    LaunchedEffect(workspace) { ExpandOrigins.clear() }
    val backStack = remember(workspace) { navBackStackOf(AppRoute.Main) }
    // 出栈前收起键盘：网页里的输入框还占着焦点时，页面没了键盘却留着
    val navigator = remember(backStack) { AppNavigator(backStack) { iosKeyWindow?.endEditing(true) } }
    val tabs = rememberMainTabs({ iosDefaultTab(type) }, { iosBarIds(type) }, demo)
    val host = remember(workspace) { IosPageHost(workspace) }
    val router = remember(navigator, tabs) { AppRouter(navigator, tabs, host, demo) }
    val context = remember(workspace, router) { IosPageContext(workspace, bulletins, router::back, router::open) }
    val topRoute by rememberTopSubRoute(backStack)
    val expiry = remember(router) { IosAuthExpiry(router) }
    val corner = rememberIosScreenCorner()

    // 两处要用同一份：戳它时回的话，来自提醒循环刚读到的内容
    val proactive = remember(workspace) { ShellProactiveSource(workspace.schedule, workspace.accountId) }
    val pidai = rememberIosPidaiStage(workspace, proactive, { topRoute }, tabs::pidaiTabTitle)
    if (!demo) {
        LaunchedEffect(workspace) { ChatterFactsLoader.recordOpen() }
        ProactiveReminderLoop(proactive, workspace.accountId)
    }

    expiry.Reopen()
    IosLinkEffect(router)
    IosAccountEffects(workspace)

    CompositionLocalProvider(LocalAuthExpiry provides expiry) {
        ProvideMobileWindow(
            router = router,
            glassStyle = glassNavStyle(look.navBarStyle, isWide = false),
            reducedEffects = look.reducedEffects,
        ) {
            MobileWindowLayers(
                router = router,
                tabs = tabs,
                stage = pidai,
                topRoute = { topRoute },
                pages = {
                    MobileNavHost(
                        backStack = backStack,
                        onBack = router::back,
                        screenCornerPx = corner,
                        // 首页自己看着：露出来就按各自的间隔补查
                        onReturnHome = {},
                        pages = { expand -> iosPageEntries(host, context, expand) },
                    ) { IosMainTabs(context, router, tabs, host, expiry, appearanceTick, look, corner) }
                },
                pidai = {
                    PidaiStageHost(stage = pidai, top = topRoute, open = router::open, demo = demo) { onNavigate, onBack ->
                        AgentRoutePage(onBack, inHoverPanel = true) { frame, header ->
                            IosAgentContent(workspace, onNavigate, frame, header)
                        }
                    }
                },
            )
            IosPaymentCodeOverlay(router, context, host.login)
        }
    }
}

/** 栈底的主界面：底栏几格各画什么。 */
@Composable
private fun IosMainTabs(
    context: IosPageContext,
    router: AppRouter,
    tabs: MainTabState,
    host: IosPageHost,
    expiry: IosAuthExpiry,
    appearanceTick: Int,
    look: IosLook,
    corner: Float,
) {
    val workspace = context.workspace
    val demo = workspace.demo != null
    // 放上来的功能的图标跟着主题走
    val bar = remember(appearanceTick, workspace, AppSkins.current) { BarTab.barOf(iosBarIds(workspace.accountType)) }
    val accounts by workspace.accounts.changes.collectAsState(workspace.accounts.current())
    MobileMainScreen(
        router = router,
        tabs = tabs,
        bar = bar,
        host = host,
        pages = MobileTabPages(
            home = { frame -> IosHomeScreen(context, frame) { tabs.select(BottomTab.PROFILE) } },
            agent = { frame, header -> IosAgentContent(workspace, router::open, frame, header) },
            schedule = { frame, header -> IosScheduleContent(context, frame, header) },
            study = rememberIosStudyTab(context),
            profile = { frame -> IosProfileScreen(context, frame) },
            route = { route, onBack ->
                // 登录失效重开时换一份：页签页是常驻的，不换的话打开的还是失效的那份内容
                key(expiry.round(route)) {
                    val page = remember(context, onBack) {
                        IosPageContext(workspace, context.bulletins, onBack, router::open)
                    }
                    PageAsTab(route, onBack) { expand -> iosPageEntries(host, page, expand) }
                }
            },
        ),
        searchHost = MobileSearchHost(
            accountType = workspace.accountType,
            openWithWebVpn = if (demo) null else ({ url -> context.openWeb(iosWebVpn.toVpnUrl(url)) }),
        ),
        scan = MobileScan(
            page = { onBack, onLibrarySeat -> IosScanScreen(context, onBack) { onLibrarySeat(it.focusTarget()) } },
        ),
        isLoggedIn = true,
        accountCount = accounts.accounts.size + if (workspace.options.added) 1 else 0,
        glassStyle = glassNavStyle(look.navBarStyle, isWide = false),
        screenCornerPx = corner,
        isRestoring = false,
        restoreStep = "",
        // iOS 的应用不能自己退出
        onExit = null,
        sheets = {},
    )
}

/** 小岱在 iOS 上：按住说话要用的 Key、戳一下回的话。界面文字和截图都不读，它只看各页自己登记的内容。 */
private class IosPidaiStageEnv(
    private val workspace: IosWorkspace,
    private val source: ProactiveSource,
) : PidaiStageEnv {
    override fun captureSession(): () -> Boolean = workspace::isCurrent
    override fun voiceKey(): String = runCatching { workspace.agent.loadConfig().voiceKey }.getOrDefault("")
    override fun pokeLine(): String? = ProactiveRules.pickOnTap(source)?.also(ProactiveRules::markTapped)?.text
}

@Composable
private fun rememberIosPidaiStage(
    workspace: IosWorkspace,
    source: ProactiveSource,
    top: () -> AppRoute?,
    tabTitle: () -> String?,
): PidaiStage {
    val voice = rememberIosAgentVoice(workspace.agent)
    return remember(workspace, voice) {
        PidaiStage(
            voice = voice,
            env = IosPidaiStageEnv(workspace, source),
            routeTitle = { pidaiPageTitle(top(), tabTitle) },
            pageKey = { top() ?: tabTitle() },
        )
    }
}

/** 页面发现登录失效：退回上一页，再重新打开它，进门时重登一次。冷却期内只退不重开。 */
@Stable
internal class IosAuthExpiry(private val router: AppRouter) : AuthExpiryHandler {
    private var pending by mutableStateOf<AppRoute?>(null)
    private var rounds by mutableIntStateOf(0)
    private val roundOf = mutableMapOf<String, Int>()
    private val lastAt = mutableMapOf<String, Long>()

    /** 底栏上这一页重开过几次。 */
    fun round(route: AppRoute): Int = if (rounds == 0) 0 else roundOf[route.id] ?: 0

    override fun onAuthExpired(route: AppRoute, onBack: () -> Unit) {
        onBack()
        val now = elapsedRealtimeMs()
        if (now - (lastAt[route.id] ?: -REOPEN_COOLDOWN_MS) < REOPEN_COOLDOWN_MS) return
        lastAt[route.id] = now
        pending = route
    }

    @Composable
    fun Reopen() {
        LaunchedEffect(pending) {
            val route = pending ?: return@LaunchedEffect
            // 等退场动画播完，旧页面和它的 ViewModel 拆干净了再开新的
            delay(100)
            SavedPagesHost.awaitSettled()
            roundOf[route.id] = (roundOf[route.id] ?: 0) + 1
            rounds++
            pending = null
            router.open(route)
        }
    }
}

/** 深链、点通知、点小组件进来的目标：主界面在了才处理，一条只处理一次。 */
@Composable
private fun IosLinkEffect(router: AppRouter) {
    val pending by IosLinks.pending.collectAsState()
    LaunchedEffect(pending) {
        val url = pending ?: return@LaunchedEffect
        IosLinks.consume(url)
        val link = XjtuDeepLink.parse(url)
        if (link == null) {
            showBriefMessage("无法识别该链接")
            return@LaunchedEffect
        }
        // 只预填，不自动发送
        link.prompt?.let { AgentPendingPrompt.set(it, draftOnly = true) }
        router.open(link.route)
    }
}

/** 账号就绪后的静默作业：更新昵称与身份、重排提醒、刷新小组件。全都不弹登录、不报错。 */
@Composable
private fun IosAccountEffects(workspace: IosWorkspace) {
    val session = workspace.session
    LaunchedEffect(session) { session?.refreshIdentity() }
    val revision by IosSignals.scheduleRevision.collectAsState()
    val weather by com.xjtu.toolbox.weather.CampusWeatherStore.snapshots.collectAsState()
    val venueOrders by com.xjtu.toolbox.venue.VenueOrderCache.revision.collectAsState()
    LaunchedEffect(workspace, revision, weather, venueOrders) { IosSystem.sync(workspace) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(workspace, lifecycle) {
        if (workspace.demo == null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { IosAutoSync.runIfDue(workspace) }
    }
    if (workspace.demo == null) {
        com.xjtu.toolbox.ui.VisiblePageEffect {
            com.xjtu.toolbox.weather.CampusWeatherStore.refresh()
        }
    }
}
