package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import com.xjtu.toolbox.nav.MobileNavDisplay
import com.xjtu.toolbox.nav.StableNavScope
import com.xjtu.toolbox.nav.SettlingGate
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.page.PageSignal
import top.yukonga.miuix.kmp.nav.core.LocalNavTransitionScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.onboarding.FirstRunOnboarding
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.*
import io.github.dzhz.ui.background.PageWallpaperHost
import io.github.dzhz.ui.glass.*
import com.xjtu.toolbox.ui.show
import com.xjtu.toolbox.platform.Brief
import io.github.dzhz.ui.overlay.OverlayHost
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** 窗口级服务可跨账号存活，账号级服务只在 MobileAppRoot 的会话作用域里创建。 */
class MobileSession(
    val key: Any?,
    val type: AccountType,
    val accountCount: Int,
    val loggedIn: Boolean,
    val ready: Boolean,
    val bind: @Composable (AppNavigator, MainTabState, ShellTarget, MobileHomeSearch) -> MobileWindowBindings,
)

class MobileWindowBindings(
    val open: (AppRoute) -> Unit,
    val login: () -> MobileLoginSession,
    val online: () -> Boolean?,
    val scheduleKey: Any,
    val voice: MobileAgentVoice,
    val pokes: PidaiPokeState,
    val holdStart: () -> (() -> Unit)?,
    val overlays: @Composable () -> Unit,
    val sheets: @Composable () -> Unit,
    val toolsSearchBar: @Composable () -> Unit,
    val accountId: String? = null,
    val passwordRejected: Boolean = false,
    val onAuthExpired: ((AppRoute, () -> Unit) -> Unit)? = null,
    val pidaiEnv: PidaiStageEnv? = null,
    val proactiveSource: ProactiveSource? = null,
    val hoverAgent: (@Composable (onNavigate: (AppRoute) -> Unit, onBack: () -> Unit) -> Unit)? = null,
    val content: @Composable MobilePageFrame.() -> MobileContent,
)

class MobileContent(
    val home: @Composable () -> Unit,
    val profile: @Composable () -> Unit,
    val pages: MobilePages,
)

class MobilePageFrame(
    val tab: ShellTab?,
    val insets: ShellPageInsets,
    val scrollBehavior: GlassTopBarScrollBehavior,
    val agentHeader: AgentPageHeader,
    val scheduleHeader: ScheduleHeader,
) {
    val top get() = insets.contentTopPadding
    val bottom get() = insets.bottomBarReserve
}

/** 单窗口宿主直接挂载。多 Activity 宿主使用同一 MobileAppRoot、MobileMainShell 和页面登记表。 */
@Composable
fun MobileApplication(
    systemPaletteSeed: () -> Color?,
    bindBack: ((() -> Boolean)?) -> Unit,
    session: @Composable (SettingsStore, () -> Unit) -> MobileSession,
) {
    val settings = remember {
        PidaiAppearanceHost.load()
        SettingsStore()
    }
    var appearance by remember { mutableIntStateOf(0) }
    val revision = appearance
    val onboarding = remember { FirstRunOnboarding(settings) }
    XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
        settings.themeSeedHex(true), useHomeWallpaperSeed = true,
        systemPaletteSeed = systemPaletteSeed) {
        if (!mobileAgreementAccepted({ settings.eulaAccepted }, onboarding::acceptEula)) return@XJTUToolBoxTheme
        val user = session(settings) { appearance++ }
        val bar = remember(revision, user.type, AppSkins.current) {
            BarTab.barOf(BottomBarTabs.barIds(settings.bottomBar, user.type))
        }
        val tabs = remember(bar) { androidShellTabs(bar) }
        MobileAppRoot(
            session = user.key,
            initialTab = { BottomBarTabs.defaultTab(settings.defaultTab, tabs.ids) },
            initialBar = { bar },
        ) { navigator, mainTabs ->
            BindMobileTabs(mainTabs, bar)
            val root = bar.selectedOf(mainTabs.selectedId).shellTab().target
            val target = if (navigator.current == AppRoute.Main) root
                else ShellTarget.App(navigator.current)
            val search = rememberMobileHomeSearch()
            val host = user.bind(navigator, mainTabs, target, search)
            FirstRunLogin(onboarding, user.ready, { user.loggedIn }, host.open)
            val home = BarTab.of(BottomTab.HOME).shellTab().target
            val nav = ShellNavState(tabs, { root }, { tab ->
                if (tab.target != home) {
                    search.expanded = false
                    search.keyboard?.hide()
                }
                navigator.selectBarTab(mainTabs, tab.id)
            }, signedOut = !user.loggedIn)
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            val routeTitle: () -> String? = remember(navigator, mainTabs) {
                {
                    val top = navigator.current.takeIf { it != AppRoute.Main }
                    if (top == null) {
                        mainTabs.bar.firstOrNull {
                            it.id == mainTabs.selectedId && it.core != BottomTab.HOME && it.core != BottomTab.PIDAI
                        }?.label
                    } else if (top == AppRoute.Agent) {
                        null
                    } else {
                        (com.xjtu.toolbox.home.AppServices.all.firstOrNull { it.route == top }
                            ?: com.xjtu.toolbox.home.AppServices.all.firstOrNull { it.route::class == top::class })?.title
                            ?: mobileFallbackRouteTitle(top)
                    }
                }
            }
            val pidaiStage = host.pidaiEnv?.let { env ->
                remember(host.voice, env, navigator, mainTabs) {
                    PidaiStage(
                        voice = host.voice,
                        env = env,
                        routeTitle = routeTitle,
                        pageKey = { navigator.current.takeIf { it != AppRoute.Main } ?: mainTabs.selectedId },
                    )
                }
            }
            val exit = remember { MobileExit() }
            val backAction by rememberUpdatedState<() -> Boolean> {
                if (pidaiStage?.hover == true) {
                    pidaiStage.hover = false
                    true
                } else {
                    mainTabs.consumeBack(bar, exit, search.takeIf { target == home }, navigator::popBackStack)
                }
            }
            DisposableEffect(bindBack) {
                bindBack { backAction() }
                onDispose { bindBack(null) }
            }
            val pidaiPageHost = pidaiStage ?: remember(routeTitle) {
                object : com.xjtu.toolbox.ui.components.PidaiPageHost {
                    override fun fallbackTitle(): String? = routeTitle()
                    override fun fallbackText(): String? = null
                    override fun screenshot(): String? = null
                }
            }
            DisposableEffect(pidaiPageHost, lifecycle) {
                val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                    if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                        com.xjtu.toolbox.ui.components.PidaiPageContext.activate(pidaiPageHost)
                    }
                }
                if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                    com.xjtu.toolbox.ui.components.PidaiPageContext.activate(pidaiPageHost)
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                    com.xjtu.toolbox.ui.components.PidaiPageContext.deactivate(pidaiPageHost)
                }
            }
            if (host.proactiveSource != null && pidaiStage != null) {
                LaunchedEffect(host.accountId) { ChatterFactsLoader.recordOpen() }
                LaunchedEffect(pidaiStage, mainTabs) {
                    var last = mainTabs.selectedId
                    snapshotFlow { mainTabs.selectedId }.collect { id ->
                        if (id != last) {
                            last = id
                            pidaiStage.hover = false
                            ProactiveBubbleHost.clear()
                        }
                    }
                }
                ProactiveReminderLoop(host.proactiveSource, host.accountId)
            }
            val openAgentSettingsLatest by rememberUpdatedState<() -> Unit> {
                com.xjtu.toolbox.nav.AgentSettingsRequest.request()
                host.open(AppRoute.Agent)
            }
            val openAgentSettings = remember { { openAgentSettingsLatest() } }
            val authExpiryLatest by rememberUpdatedState<com.xjtu.toolbox.auth.AuthExpiryHandler>(
                com.xjtu.toolbox.auth.AuthExpiryHandler { route, onBack ->
                    host.onAuthExpired?.invoke(route, onBack) ?: onBack()
                },
            )
            val authExpiry = remember {
                com.xjtu.toolbox.auth.AuthExpiryHandler { route, onBack ->
                    authExpiryLatest.onAuthExpired(route, onBack)
                }
            }
            val toastState = remember { io.github.dzhz.ui.overlay.BannerState() }
            val toastScope = rememberCoroutineScope()
            DisposableEffect(toastState, toastScope) {
                val sink: (Brief) -> Unit = { msg -> toastScope.launch { toastState.show(msg) } }
                com.xjtu.toolbox.platform.BriefMessages.sink = sink
                onDispose {
                    if (com.xjtu.toolbox.platform.BriefMessages.sink === sink) {
                        com.xjtu.toolbox.platform.BriefMessages.sink = null
                    }
                }
            }
            CompositionLocalProvider(
                com.xjtu.toolbox.ui.components.LocalPidaiPageHost provides pidaiPageHost,
                com.xjtu.toolbox.nav.LocalOpenAgentSettings provides openAgentSettings,
                com.xjtu.toolbox.auth.LocalAuthExpiry provides authExpiry,
            ) {
                MobileWindow(settings.navBarStyle, settings.reducedEffects) {
                    io.github.dzhz.ui.theme.ThemeRevealHost {
                        OverlayHost(
                            modifier = Modifier.fillMaxSize().feedPidaiTouch().background(MiuixTheme.colorScheme.surface),
                        ) {
                            if (host.proactiveSource != null && pidaiStage != null) {
                                val sheets = io.github.dzhz.ui.overlay.rememberOverlayHost()?.sheets
                                val topRoute = navigator.current.takeIf { it != AppRoute.Main }
                                LaunchedEffect(pidaiStage, topRoute, mainTabs.selectedId, sheets) {
                                    snapshotFlow {
                                        topRoute != null || mainTabs.selectedId == BottomTab.PIDAI.name ||
                                            pidaiStage.hover || sheets?.anyOpen == true
                                    }.collect { ProactiveBubbleHost.autoSuppressed = it }
                                }
                            }
                            io.github.dzhz.ui.glass.menu.ProvideGlassMenuBackdrop(isolateContent = false) { windowSource ->
                                Box(Modifier.fillMaxSize().then(windowSource)) {
                                    host.overlays()
                                    SingleWindowPages(
                                        navigator = navigator,
                                        nav = nav,
                                        host = host,
                                        searchingHome = root == home && search.expanded,
                                        pidaiStage = pidaiStage,
                                        selectedTabId = mainTabs.selectedId,
                                    ) {
                                        mainTabs.pageBack(navigator::popBackStack)
                                    }
                                    if (pidaiStage != null && host.hoverAgent != null) {
                                        PidaiStageHost(
                                            stage = pidaiStage,
                                            top = navigator.current.takeIf { it != AppRoute.Main },
                                            open = host.open,
                                            chat = host.hoverAgent,
                                        )
                                    }
                                    MobilePasswordInvalidatedDialog(host.accountId, host.passwordRejected) {
                                        host.open(AppRoute.Settings)
                                    }
                                }
                            }
                            io.github.dzhz.ui.overlay.BannerHost(toastState, Modifier.imePadding())
                        }
                    }
                }
            }
        }
    }
}

private fun mobileFallbackRouteTitle(route: AppRoute): String? = when (route) {
    AppRoute.Inbox -> CoreStrings.current.routeTitleInbox
    AppRoute.Plugins -> CoreStrings.current.routeTitlePlugin
    is AppRoute.PluginDetail -> CoreStrings.current.routeTitlePluginDetail
    is AppRoute.PluginWeb -> CoreStrings.current.routeTitlePluginWeb
    is AppRoute.PluginTools -> CoreStrings.current.routeTitlePluginTools
    is AppRoute.Plugin -> CoreStrings.current.routeTitlePlugin
    is AppRoute.NoticeDetail -> CoreStrings.current.routeTitleNoticeDetail
    is AppRoute.CommunityPost -> CoreStrings.current.routeTitleCommunityPost
    AppRoute.Jiaocai1 -> CoreStrings.current.routeTitleJiaocai1
    is AppRoute.Jiaocai1Reader -> route.title.ifBlank { CoreStrings.current.routeTitleJiaocai1Reader }
    else -> null
}

@Composable
private fun MobilePasswordInvalidatedDialog(
    accountId: String?,
    passwordRejected: Boolean,
    onUpdatePassword: () -> Unit,
) {
    var dismissedFor by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(accountId, passwordRejected) {
        if (!passwordRejected && dismissedFor == accountId) dismissedFor = null
    }
    if (accountId.isNullOrBlank() || !passwordRejected || dismissedFor == accountId) return
    val dismiss = { dismissedFor = accountId }
    io.github.dzhz.ui.platform.BackHandler(onBack = dismiss)
    top.yukonga.miuix.kmp.overlay.OverlayDialog(
        show = true,
        title = CoreStrings.current.passwordInvalidatedTitle,
        summary = CoreStrings.current.mobileApplicationSingleSignRejectedPasswordAutomatic,
        onDismissRequest = dismiss,
    ) {
        Row(Modifier.fillMaxWidth()) {
            top.yukonga.miuix.kmp.basic.TextButton(text = CoreStrings.current.passwordInvalidatedLater, onClick = dismiss, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            top.yukonga.miuix.kmp.basic.TextButton(
                text = CoreStrings.current.passwordInvalidatedUpdate,
                onClick = {
                    dismiss()
                    onUpdatePassword()
                },
                modifier = Modifier.weight(1f),
                colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}

@Composable
private fun SingleWindowPages(
    navigator: AppNavigator,
    nav: ShellNavState,
    host: MobileWindowBindings,
    searchingHome: Boolean,
    pidaiStage: PidaiStage?,
    selectedTabId: String,
    back: () -> Unit,
) {
    val savedTabs = rememberSaveableStateHolder()
    val owners = nav.tabs.tabs.associate { tab -> tab.id to key(tab.id) { rememberMobilePageOwner() } }
    val scrolls = nav.tabs.tabs.associate { tab ->
        tab.id to key(tab.id) { rememberGlassTopAppBarScrollBehavior() }
    }
    fun scrollFor(tab: ShellTab?) = scrolls[tab?.id]
    val scheduleHeader = remember(host.scheduleKey) { ScheduleHeader() }
    val agentHeader = remember { AgentPageHeader() }
    val stack = navigator.backStack
    DisposableEffect(navigator) { onDispose { ExpandOrigins.clear() } }
    val renderPage: @Composable (ShellPage, ShellPageInsets) -> Unit = { page, insets ->
        val tab = page.tab
        val route = page.mobileRoute
        val pinned = tab?.drawsOwnTopBar == true && route != AppRoute.Main
        val owner = owners[tab?.id] ?: LocalViewModelStoreOwner.current ?: rememberMobilePageOwner()
        val scroll = scrollFor(tab) ?: rememberGlassTopAppBarScrollBehavior()
        val render: @Composable () -> Unit = {
            MobileRouteContent(
                route, demo = false, nativeTab = tab != null && !pinned,
                pinnedBottomReserve = if (pinned) insets.bottomBarReserve else null,
                session = host.login, online = host.online, onBack = back,
            ) {
                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                    val frame = remember(tab, insets, scroll, agentHeader, scheduleHeader) {
                        MobilePageFrame(tab, insets, scroll, agentHeader, scheduleHeader)
                    }
                    val content = host.content(frame)
                    when {
                        page.mobileTab == BottomTab.PROFILE -> content.profile()
                        route == AppRoute.Main -> content.home()
                        route != null -> content.pages.Content(route)
                    }
                }
            }
        }
        if (page.target == ShellTarget.App(AppRoute.Agent)) savedTabs.SaveableStateProvider("page:agent", render)
        else if (tab == null) key(page.target) { render() }
        else savedTabs.SaveableStateProvider(tab.id, render)
    }
    MobileNavDisplay(stack, back, main = {
        val transition = LocalNavTransitionScope.current
        if (pidaiStage != null) {
            SideEffect { pidaiStage.mainDepth = { transition.relativeDepth } }
        }
        var pidaiAnchor by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
        var overlayOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
        val visible = remember(transition, stack) {
            PageSignal { stack.size == 1 && transition.relativeDepth <= 0.001f }
        }
        val onPidaiTab = selectedTabId == BottomTab.PIDAI.name
        val openPidaiHover: () -> Unit = {
            if (pidaiStage != null && host.hoverAgent != null && !onPidaiTab) {
                pidaiStage.hover = true
                pidaiStage.speak()
            } else {
                host.open(AppRoute.Agent)
            }
        }
        CompositionLocalProvider(
            LocalPageVisible provides visible,
        ) {
            MobileMainShell(
                nav = nav,
                rootModifier = if (pidaiStage != null) {
                    Modifier.onGloballyPositioned { overlayOrigin = it.positionInRoot() }
                } else Modifier,
                glassStyle = LocalGlassStyle.current,
                agent = agentHeader, schedule = scheduleHeader, scrollFor = ::scrollFor,
                toolsSearchBar = host.toolsSearchBar, sheets = host.sheets,
                barAnchor = pidaiStage?.dockAnchor,
                onScan = { source -> source.open(AppRoute.QrScan) { host.open(AppRoute.QrScan) } }, onSettings = { host.open(AppRoute.Settings) },
                barBubble = if (pidaiStage == null) null else { handles ->
                    val msg = ProactiveBubbleHost.message
                    if (msg != null && !onPidaiTab) {
                        val screenWidth = with(androidx.compose.ui.platform.LocalDensity.current) {
                            androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp()
                        }
                        BarBubbleSlot(anchorX = (pidaiStage.barAnchor.boundsInWindow ?: pidaiAnchor)?.center?.x) { pivot ->
                            ShellProactiveBubble(
                                handles,
                                msg,
                                (screenWidth - 32.dp).coerceAtLeast(200.dp),
                                pivot,
                                open = host.open,
                                openAgent = {
                                    if (host.hoverAgent != null) pidaiStage.hover = true
                                    else host.open(AppRoute.Agent)
                                },
                            )
                        }
                    }
                },
                railOverlay = if (pidaiStage == null) null else { handles ->
                    SideBubble(
                        anchor = { pidaiAnchor },
                        overlayOrigin = { overlayOrigin },
                        bubbleView = { msg, maxWidth, pivot ->
                            ShellProactiveBubble(
                                handles,
                                msg,
                                maxWidth,
                                pivot,
                                open = host.open,
                                openAgent = {
                                    if (host.hoverAgent != null) pidaiStage.hover = true
                                    else host.open(AppRoute.Agent)
                                },
                            )
                        },
                    )
                },
                barAccessory = { form ->
                    val shown = androidx.compose.animation.core.animateFloatAsState(
                        if (searchingHome) 0f else 1f, label = "orbShown",
                    )
                    if (pidaiStage != null) {
                        val block = if (searchingHome) {
                            Modifier.pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                                            .changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } else Modifier
                        PidaiOrb(
                            modifier = block,
                            shown = { shown.value },
                            anchor = pidaiStage.barAnchor,
                            inRail = form == ShellBarAccessoryForm.SIDE,
                            motion = pidaiStage.barMotion,
                            strolls = form != ShellBarAccessoryForm.SIDE && !searchingHome && !pidaiStage.hover,
                            voice = pidaiStage.voice,
                            onTap = {
                                if (ProactiveBubbleHost.message?.id == ProactiveRules.CHATTER_ID) {
                                    ProactiveBubbleHost.clear()
                                }
                                if (onPidaiTab) {
                                    host.pokes.poke()
                                    pidaiStage.speak()
                                } else {
                                    pidaiStage.tap(openPidaiHover)
                                }
                            },
                            onHoldStart = { pidaiStage.holdStart(openPidaiHover) },
                            onHoldEnd = pidaiStage::holdEnd,
                            onBoundsChange = { pidaiAnchor = it },
                        )
                    } else {
                        val appearance = pidaiNavAppearance()
                        val gaze = rememberPidaiGaze()
                        val diameter = form.mobileOrbDiameter
                        val slot = Modifier.size(diameter * 1.5f).graphicsLayer {
                            alpha = shown.value
                            scaleX = 0.6f + shown.value * 0.4f
                            scaleY = scaleX
                        }
                        if (searchingHome) Spacer(slot.clearAndSetSemantics {})
                        else MobilePidaiNavButton(
                            onClick = { host.pokes.poke(); host.open(AppRoute.Agent) },
                            modifier = slot.then(gaze.track), diameter = diameter,
                            selected = nav.target == ShellTarget.App(AppRoute.Agent),
                            plain = PidaiAppearanceHost.plain, cast = appearance.cast,
                            shape = appearance.shape, ink = appearance.ink, gaze = gaze.look,
                            thinking = AgentThinkingHost.isThinking,
                            voicePhase = host.voice.phase, voiceLevel = { host.voice.level },
                            onHoldStart = host.holdStart(), onHoldEnd = host.voice::end,
                        )
                    }
                },
                page = renderPage,
            )
        }
    }) { transitions ->
        MobilePageCatalog.installRoutes(this, transitions) { route ->
            StableNavScope {
                SettlingGate {
                    val body: @Composable () -> Unit = {
                        renderPage(ShellPage(ShellTarget.App(route), null), ShellPageInsets(0.dp, 0.dp))
                    }
                    if (!route.usesSharedPageWallpaper()) {
                        Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface)) { body() }
                    } else {
                        val wallpaper = rememberSharedPageWallpaper().forRoute(route)
                        val navScope = LocalNavTransitionScope.current
                        PageWallpaperHost(
                            wallpaper,
                            Modifier.fillMaxSize()
                                .then(if (wallpaper == null) Modifier.background(MiuixTheme.colorScheme.surface) else Modifier)
                                .graphicsLayer {
                                    if (wallpaper?.system == true) alpha = 1f - navScope.relativeDepth.coerceIn(0f, 1f)
                                },
                            frostCards = route == AppRoute.Schedule,
                        ) { body() }
                    }
                }
            }
        }
    }
}
