package com.xjtu.toolbox.mobile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.snapshotFlow
import com.xjtu.toolbox.agent.AgentInsightEngine
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.agent.AgentInsights
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.MobileAgentVoice
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.PidaiStageEnv
import com.xjtu.toolbox.agent.PidaiStageHost
import com.xjtu.toolbox.agent.pidaiHome
import com.xjtu.toolbox.agent.ProactiveReminderLoop
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.agent.ProactiveSource
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.MfaRequiredException
import com.xjtu.toolbox.auth.SiteLoginGateResult
import com.xjtu.toolbox.cache.SavedPagesHost
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.data.SiteUsageStore
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackPromptSheet
import com.xjtu.toolbox.home.AppServices
import com.xjtu.toolbox.home.BottomBarRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.main.AgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.main.AppRouterHost
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.MobileMainScreen
import com.xjtu.toolbox.main.MobileSearchHost
import com.xjtu.toolbox.main.MobileTabPages
import com.xjtu.toolbox.main.MobileWindowLayers
import com.xjtu.toolbox.main.ProvideMobileWindow
import com.xjtu.toolbox.main.SiteLoginHost
import com.xjtu.toolbox.main.pidaiPageTitle
import com.xjtu.toolbox.main.pidaiTabTitle
import com.xjtu.toolbox.main.rememberMainTabs
import com.xjtu.toolbox.main.rememberTopSubRoute
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileNavHost
import com.xjtu.toolbox.nav.MobilePageHost
import com.xjtu.toolbox.nav.PageAsTab
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.platform.elapsedRealtimeMs
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.homeServices
import com.xjtu.toolbox.ui.skin.AppSkins
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.glass.glassBarSupported
import io.github.dzhz.ui.nav.ExpandOrigins
import io.github.dzhz.ui.nav.pageStackOf
import io.github.dzhz.ui.platform.LocalWindowCornerRadiusPx
import io.github.dzhz.ui.theme.DzhzTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** HarmonyOS / Ktor 客户端可打开的路由集合，与 `ktorPageEntries` 一一对应。 */
internal val KTOR_OPENABLE_ROUTE_IDS: Set<String> = listOf(
    AppRoute.Main, AppRoute.Schedule, AppRoute.Agent, AppRoute.Zyxf, AppRoute.PaymentCode,
    AppRoute.JwappScore, AppRoute.Transcript, AppRoute.DegreeProgress, AppRoute.SchoolCourse, AppRoute.Judge,
    AppRoute.Attendance, AppRoute.FaceCheckIn, AppRoute.Iclassface, AppRoute.SchoolCalendar, AppRoute.Fitness, AppRoute.Certificates, AppRoute.StudentInfo,
    AppRoute.CampusCard, AppRoute.Coupon, AppRoute.Library, AppRoute.Venue, AppRoute.EmptyRoom, AppRoute.CampusBus, AppRoute.CampusMap(),
    AppRoute.YellowPage, AppRoute.Faculty, AppRoute.Notification, AppRoute.Inbox, AppRoute.SsActivity,
    AppRoute.Lms(), AppRoute.Jiaocai, AppRoute.Jiaocai1, AppRoute.DownloadManager(),
    AppRoute.OfficialServices(), AppRoute.WebVpnConverter, AppRoute.SchoolLinks, AppServices.XJTU_LINKS,
    AppRoute.Community, AppRoute.Feedback, AppRoute.Match, AppRoute.QrScan, AppRoute.Tips, AppRoute.TermReport,
    AppRoute.Games, AppRoute.Game2048, AppRoute.GameMerge, AppRoute.GameBlocks, AppRoute.GameHop,
    AppRoute.GameGomoku, AppRoute.GameGo, AppRoute.GameXiangqi,
    AppRoute.Plugins, AppRoute.PluginDetail(""), AppRoute.PluginWeb(""),
    AppRoute.Settings, AppRoute.Accounts,
).map { it.id }.toSet()

internal val KTOR_BAR_RULES = BottomBarRules(openableRouteIds = KTOR_OPENABLE_ROUTE_IDS, agentTab = false)

internal fun ktorBarIds(accountType: AccountType): List<String> =
    BottomBarTabs.barIds(ktorSettings.bottomBar, accountType, KTOR_BAR_RULES)

internal fun ktorDefaultTab(accountType: AccountType): String =
    BottomBarTabs.defaultTab(ktorSettings.defaultTab, ktorBarIds(accountType))

@Stable
internal class KtorPageContext(
    val workspace: KtorWorkspace,
    val back: () -> Unit,
    val open: (AppRoute) -> Unit,
    val navigator: AppNavigator,
    val tabs: MainTabState,
    val tabId: String? = null,
) {
    val platform: KtorMobilePlatform get() = workspace.platform
    val demo get() = workspace.demo
    val isDemo: Boolean get() = demo != null

    fun openWeb(url: String) {
        if (url.isNotBlank()) open(AppRoute.Browser(url))
    }
}

private val KTOR_HOME_REFRESH_ROUTE_IDS: Set<String> = setOf(
    AppRoute.CampusCard.id,
    AppRoute.Library.id,
    AppRoute.JwappScore.id,
    AppRoute.DegreeProgress.id,
    AppRoute.Fitness.id,
    AppRoute.Coupon.id,
    AppRoute.Attendance.id,
    AppRoute.Iclassface.id,
    AppRoute.Lms().id,
    AppRoute.Judge.id,
    AppRoute.Notification.id,
    AppRoute.EmptyRoom.id,
    AppRoute.Community.id,
    AppRoute.SchoolCalendar.id,
    AppRoute.TermReport.id,
    AppRoute.Schedule.id,
)

internal class KtorPageHost(private val workspace: KtorWorkspace) : MobilePageHost, AppRouterHost {
    private val usageStore = SiteUsageStore()
    override val login: SiteLoginHost = KtorSiteLogins(workspace)
    override val isDemo: Boolean get() = workspace.isDemo
    override val demoActive: Boolean get() = workspace.options.demo
    override val hasCredentials: Boolean get() = login.hasCredentials
    override fun isOnline(): Boolean? = workspace.platform.isOnline()
    override fun recordOpenUsage(route: AppRoute) {
        if (workspace.isLoggedIn && !workspace.isDemo && route.id.none { it == '?' || it == '/' }) {
            usageStore.recordSiteUse(route.id)
        }
    }
    override fun recordSiteUse(type: LoginType) {
        if (workspace.isLoggedIn && !workspace.isDemo) usageStore.recordSiteUse(type)
    }
    override fun onUnknownRoute(id: String) = showFailure(DataStrings.current.ktorUnknownLink)
}

private class KtorSiteLogins(private val workspace: KtorWorkspace) : SiteLoginHost {
    override val accountId: String get() = workspace.accountId
    override val hasCredentials: Boolean get() = !workspace.isDemo && workspace.isLoggedIn
    override val sessionKey: Any? get() = if (workspace.isDemo || !workspace.isLoggedIn) null else workspace.epoch to workspace.accountId
    override val awaitingMfaInput: StateFlow<Boolean> = workspace.accounts.mfa.awaitingMfaInput
    override fun hasLogin(type: LoginType): Boolean =
        !workspace.isDemo && workspace.isLoggedIn && workspace.accounts.isSiteReady(workspace.epoch, type)
    override fun siteLogin(type: LoginType): Deferred<SiteLoginGateResult> =
        if (workspace.isDemo || !workspace.isLoggedIn) CompletableDeferred(SiteLoginGateResult(DataStrings.current.ktorDemoUnsupportedAction))
        else workspace.accounts.siteLogin(workspace.epoch, workspace.accountId, type)
}

@Composable
internal fun KtorSiteGate(
    context: KtorPageContext,
    type: LoginType,
    content: @Composable (KtorWorkspace) -> Unit,
) {
    val workspace = context.workspace
    if (workspace.isDemo || !workspace.isLoggedIn) {
        KtorPageBox { ErrorState(message = DataStrings.current.ktorSiteLoginRequired(type.label), onRetry = null, modifier = Modifier.fillMaxSize()) }
        return
    }
    var attempt by remember(workspace, type) { mutableIntStateOf(0) }
    var ready by remember(workspace, type) {
        mutableStateOf(workspace.accounts.isSiteReady(workspace.epoch, type))
    }
    var failure by remember(workspace, type) { mutableStateOf<SiteLoginGateResult?>(null) }
    LaunchedEffect(workspace, type, attempt) {
        if (ready) return@LaunchedEffect
        failure = null
        val result = workspace.accounts.siteLogin(workspace.epoch, workspace.accountId, type).await()
        if (result.ok) ready = true else failure = result
    }
    val failed = failure
    when {
        ready -> content(workspace)
        failed != null -> KtorPageBox {
            ErrorState(
                title = DataStrings.current.ktorSiteLoginFailed(type.label),
                message = failed.error.orEmpty(),
                onRetry = { attempt++ },
                modifier = Modifier.fillMaxSize(),
            )
        }
        else -> KtorPageBox { LoadingState(DataStrings.current.ktorSiteLoggingIn(type.label), Modifier.fillMaxSize()) }
    }
}

@Composable
internal fun KtorMainShell(
    workspace: KtorWorkspace,
    appearanceTick: Int,
    look: KtorLook,
    setBack: ((() -> Boolean)?) -> Unit,
    onTopRouteChange: (AppRoute?) -> Unit = {},
) {
    val demo = workspace.isDemo
    val loggedIn = workspace.isLoggedIn
    val type = workspace.accountType
    val agentEnabled = ktorSettings.agentEnabled
    val campusForOwner = remember(workspace) {
        SavedPagesHost.open = if (demo || !loggedIn) null else ({ _ -> workspace.cache })
        val lookup: (String?) -> String? = { owner ->
            if (demo || owner != workspace.accountId || !workspace.isCurrent()) null
            else workspace.accounts.profileFor(workspace.epoch, workspace.accountId)?.value?.campusName
        }
        UsualCampus.profileCampus = lookup
        lookup
    }
    DisposableEffect(campusForOwner) {
        onDispose {
            if (UsualCampus.profileCampus === campusForOwner) UsualCampus.profileCampus = { null }
        }
    }
    LaunchedEffect(workspace) { ExpandOrigins.clear() }
    val backStack = remember(workspace) { pageStackOf(AppRoute.Main) }
    val navigator = remember(backStack) { AppNavigator(backStack) }
    val tabs = rememberMainTabs({ ktorDefaultTab(type) }, { ktorBarIds(type) }, demo)
    val host = remember(workspace) { KtorPageHost(workspace) }
    val router = remember(navigator, tabs) { AppRouter(navigator, tabs, host, demo) }
    val context = remember(workspace, router) { KtorPageContext(workspace, router::back, router::open, navigator, tabs) }
    val topRoute by rememberTopSubRoute(backStack)
    val expiry = remember(workspace, router) { KtorAuthExpiry(workspace, router) }
    val corner = LocalWindowCornerRadiusPx.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val bar = remember(appearanceTick, workspace, agentEnabled, AppSkins.current) {
        BarTab.barOf(ktorBarIds(workspace.accountType), agentEnabled)
    }

    LaunchedEffect(topRoute) { onTopRouteChange(topRoute) }
    LaunchedEffect(agentEnabled, topRoute) {
        if (!agentEnabled && topRoute == AppRoute.Agent) router.back()
    }
    LaunchedEffect(workspace) {
        if (!needsKtorFirstRunLogin()) return@LaunchedEffect
        markKtorFirstRunLoginDone()
        if (!loggedIn) router.open(AppRoute.Accounts)
    }

    DisposableEffect(router, setBack) {
        setBack {
            when {
                topRoute != null -> {
                    router.back()
                    true
                }
                else -> false
            }
        }
        onDispose { setBack(null) }
    }

    val proactive = remember(workspace) { KtorProactiveSource(workspace) }
    val pidai = rememberKtorPidaiStage(workspace, proactive, { topRoute }, tabs::pidaiTabTitle)
    if (!demo && loggedIn && agentEnabled) {
        DisposableEffect(workspace, router) {
            AgentInsightHub.insights = AgentInsightEngine(workspace.agent.host) { prompt, snap ->
                workspace.openAgentPrompt(prompt, snap) { router.open(AppRoute.Agent) }
            }
            onDispose { AgentInsightHub.insights = AgentInsights.None }
        }
    }
    if (!demo && loggedIn) {
        LaunchedEffect(workspace) { ChatterFactsLoader.recordOpen() }
        LaunchedEffect(workspace) { runCatching { workspace.accounts.refreshProfile(workspace.epoch) } }
        LaunchedEffect(workspace, lifecycle) {
            workspace.platform.notifications.bindLocalReminders(lifecycle, workspace.epoch, workspace.accountId)
        }
        KtorMainSessionPrewarm(workspace, bar, agentEnabled)
        KtorCampusCardResumeRefresh(workspace, lifecycle, { topRoute }, { router.showPaymentCode })
        ProactiveReminderLoop(proactive, workspace.accountId)
        KtorCampusLiveActivityEffect(workspace, lifecycle)
    }
    if (!demo && (loggedIn || workspace.isGuest)) {
        KtorLaunchIntentEffect(workspace, router, closePidai = pidai::giveWay)
    }

    expiry.Reopen()

    CompositionLocalProvider(LocalAuthExpiry provides expiry) {
        ProvideMobileWindow(router = router, glassStyle = glassBarSupported) {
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
                        onReturnHome = { from ->
                            if (!demo && loggedIn && from !is AppRoute.Main && from.id in KTOR_HOME_REFRESH_ROUTE_IDS) {
                                KtorSignals.requestHomeRefresh()
                            }
                        },
                        pages = { expand -> ktorPageEntries(host, context, expand) },
                    ) {
                        KtorMainTabs(context, router, tabs, bar, host, expiry, look, corner)
                    }
                },
                pidai = {
                    if (agentEnabled) {
                        PidaiStageHost(stage = pidai, home = pidaiHome(topRoute), open = router::open, demo = demo) { onNavigate, onBack ->
                            AgentRoutePage(onBack, inHoverPanel = true) { frame, header ->
                                KtorAgentContent(workspace, onNavigate, frame, header)
                            }
                        }
                    }
                },
            )
            KtorPaymentCodeOverlay(router, context, host.login)
        }
    }
}

@Composable
private fun KtorMainTabs(
    context: KtorPageContext,
    router: AppRouter,
    tabs: MainTabState,
    bar: List<BarTab>,
    host: KtorPageHost,
    expiry: KtorAuthExpiry,
    look: KtorLook,
    corner: Float,
) {
    val workspace = context.workspace
    val demo = workspace.isDemo
    val accounts by workspace.accounts.state.collectAsState()
    MobileMainScreen(
        router = router,
        tabs = tabs,
        bar = bar,
        host = host,
        pages = MobileTabPages(
            home = { frame -> KtorHomeScreen(context, frame, host.login) { tabs.select(BottomTab.PROFILE) } },
            agent = { frame, header -> KtorAgentContent(workspace, router::open, frame, header) },
            schedule = { frame, header -> KtorScheduleContent(context, frame, header) },
            study = rememberKtorStudyTab(context),
            profile = { frame -> KtorProfileScreen(context, frame) },
            route = { route, onBack ->
                key(expiry.round(route)) {
                    val page = remember(context, onBack, route) {
                        KtorPageContext(workspace, onBack, router::open, context.navigator, context.tabs, tabId = route.id)
                    }
                    PageAsTab(route, onBack) { expand -> ktorPageEntries(host, page, expand) }
                }
            },
        ),
        searchHost = MobileSearchHost(
            accountType = workspace.accountType,
            openWithWebVpn = if (demo || !workspace.isLoggedIn) null else ({ url -> context.openWeb(workspace.vpn.toVpnUrl(url)) }),
            extraServices = {
                val plugins = rememberKtorPlugins(context)
                val pluginRevision by KtorPluginsSignal.state.collectAsState()
                LaunchedEffect(plugins, pluginRevision) { plugins.host.refresh() }
                plugins.host.homeServices()
            },
        ),
        isLoggedIn = workspace.isLoggedIn,
        accountCount = accounts.accounts.size + if (workspace.options.added) 1 else 0,
        glassStyle = glassBarSupported,
        sideOnRight = look.wideNavigationOnRight,
        screenCornerPx = corner,
        isRestoring = false,
        restoreStep = "",
        canExit = true,
        sheets = {
            if (!demo && workspace.isLoggedIn) {
                FeedbackPromptSheet(
                    source = AppFeedbackSource,
                    versionCode = workspace.platform.appVersionCode,
                    versionName = workspace.platform.appVersion,
                )
            }
        },
    )
}

@Composable
private fun KtorMainSessionPrewarm(workspace: KtorWorkspace, bar: List<BarTab>, agentEnabled: Boolean) {
    if (agentEnabled) {
        LaunchedEffect(workspace) {
            withContext(Dispatchers.Default) {
                runCatching { workspace.agent.loadConfig() }
            }
        }
    }
    val barSites = remember(bar) { bar.mapNotNull { it.route?.loginType }.distinct() }
    LaunchedEffect(workspace, barSites) {
        if (barSites.isEmpty()) return@LaunchedEffect
        withContext(Dispatchers.Default) {
            if (!workspace.isCurrent() || workspace.platform.isOnline() == false) return@withContext
            if (!workspace.accounts.canRefreshSilently(workspace.epoch, workspace.accountId)) return@withContext
            for (type in barSites) {
                if (!workspace.isCurrent()) return@withContext
                if (workspace.accounts.isSiteReady(workspace.epoch, type)) continue
                try {
                    workspace.accounts.withAccount(workspace.epoch) { it.loginSite(type, interactive = false) }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: MfaRequiredException) {
                    return@withContext
                } catch (_: CasGate.ThrottledException) {
                    return@withContext
                } catch (_: CasGate.VerificationRequiredException) {
                    return@withContext
                } catch (_: Exception) {
                }
            }
        }
    }
}

@Composable
private fun KtorCampusCardResumeRefresh(
    workspace: KtorWorkspace,
    lifecycle: Lifecycle,
    topRoute: () -> AppRoute?,
    showingPaymentCode: () -> Boolean,
) {
    LaunchedEffect(workspace, lifecycle) {
        var lastAtMs = -CARD_RESUME_COOLDOWN_MS
        var paymentPending = false
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow {
                val route = topRoute()
                showingPaymentCode() to (route == null || route == AppRoute.Main || route == AppRoute.CampusCard)
            }.collectLatest { (paying, visible) ->
                if (paying) {
                    paymentPending = true
                    return@collectLatest
                }
                if (workspace.platform.isOnline() == false || (!visible && !paymentPending)) return@collectLatest
                val now = elapsedRealtimeMs()
                if (!paymentPending && now - lastAtMs < CARD_RESUME_COOLDOWN_MS) return@collectLatest
                paymentPending = false
                lastAtMs = now
                try {
                    val source = workspace.card.homeSource()
                    val info = source.card()
                    if (workspace.isCurrent()) {
                        source.persistCard(info, workspace.accountId)
                        KtorSignals.requestHomeRefresh()
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
            }
        }
    }
}

private const val CARD_RESUME_COOLDOWN_MS = 60_000L

@Composable
private fun KtorLaunchIntentEffect(
    workspace: KtorWorkspace,
    router: AppRouter,
    closePidai: () -> Unit,
) {
    DisposableEffect(workspace, router, closePidai) {
        workspace.platform.markLaunchRestored(workspace.epoch)
        val unbind = workspace.launches.bind(workspace::isCurrentAgentSession) { intent, valid ->
            fun open(route: AppRoute) {
                if (!valid()) return
                closePidai()
                router.open(route)
            }
            if (intent.shared) {
                if (workspace.agent.receiveShared(intent.text, intent.images)) open(AppRoute.Agent)
                return@bind
            }
            val handled = workspace.isLoggedIn && workspace.noticeDelivery.handleIntent(
                text = intent.text,
                open = ::open,
                forwardToAgent = { forward ->
                    if (valid()) workspace.openAgentPrompt(
                        forward.text, forward.snapshot, draftOnly = true, label = forward.label,
                    ) { open(AppRoute.Agent) }
                },
            )
            if (!handled && valid()) {
                XjtuDeepLink.parse(intent.text)?.let { link ->
                    val prompt = link.prompt
                    if (prompt == null) open(link.route)
                    else workspace.openAgentPrompt(prompt, draftOnly = true) { open(link.route) }
                }
            }
        }
        onDispose(unbind)
    }
}

private class KtorPidaiStageEnv(
    private val workspace: KtorWorkspace,
    private val source: ProactiveSource,
    private val noScreenshot: () -> Boolean,
) : PidaiStageEnv {
    override fun captureSession(): () -> Boolean = workspace::isCurrentAgentSession
    override fun screenshotAllowed(): Boolean =
        workspace.isLoggedIn && !workspace.isDemo && !noScreenshot()
    override fun capture(isCurrent: () -> Boolean, done: (String?) -> Unit) {
        if (!isCurrent() || !screenshotAllowed()) {
            done(null)
            return
        }
        workspace.scope.launch {
            val path = try {
                val uri = workspace.platform.capturePageSnapshot(privacyBlocked = !screenshotAllowed())
                if (!isCurrent() || uri == null) null else workspace.agent.savePageSnapshot(uri)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                null
            }
            if (!isCurrent()) {
                path?.let(::deleteShot)
                done(null)
            } else {
                done(path)
            }
        }
    }
    override fun deleteShot(path: String) {
        workspace.agent.host.deleteImageFiles(listOf(path))
    }
    override fun voiceKey(): String = runCatching {
        workspace.agent.loadConfig().takeIf { it.voiceInputEnabled }?.voiceKey.orEmpty()
    }.getOrDefault("")
    override fun offlineVoiceAvailable(): Boolean = runCatching {
        workspace.agent.voiceAvailable(workspace.agent.loadConfig())
    }.getOrDefault(false)
    override fun pokeLine(): String? = ProactiveRules.pickOnTap(source)?.also(ProactiveRules::markTapped)?.text
}

@Composable
internal fun rememberKtorMobileAgentVoice(workspace: KtorWorkspace): MobileAgentVoice {
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return remember(workspace, lifecycle) {
        val bridge = workspace.platform.voice
        MobileAgentVoice(
            scope = scope,
            permission = bridge::requestMicrophonePermission,
            capture = bridge.systemSpeechCapture,
            recognize = bridge::transcribeSpeech,
            available = {
                lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                    workspace.agent.isCurrentAccount() &&
                    workspace.agent.voiceAvailable(workspace.agent.loadConfig())
            },
            notify = ::showBriefMessage,
            autoSendTranscript = false,
            offlineRecognizer = {
                if (workspace.agent.loadConfig().offlineVoice) bridge::transcribeOffline else null
            },
        )
    }
}

@Composable
private fun rememberKtorPidaiStage(
    workspace: KtorWorkspace,
    source: ProactiveSource,
    top: () -> AppRoute?,
    tabTitle: () -> String?,
): PidaiStage {
    val voice = rememberKtorMobileAgentVoice(workspace)
    return remember(workspace, voice) {
        PidaiStage(
            voice = voice,
            env = KtorPidaiStageEnv(
                workspace = workspace,
                source = source,
                noScreenshot = {
                    val route = top()
                    route is AppRoute.Accounts || route is AppRoute.PaymentCode || route is AppRoute.Settings || route is AppRoute.StudentInfo
                },
            ),
            routeTitle = { pidaiPageTitle(top(), tabTitle) },
            pageKey = { top() ?: tabTitle() },
        )
    }
}

private const val REOPEN_COOLDOWN_MS = 30_000L

@Stable
internal class KtorAuthExpiry(
    private val workspace: KtorWorkspace,
    private val router: AppRouter,
) : AuthExpiryHandler {
    private var pending by mutableStateOf<AppRoute?>(null)
    private var rounds by mutableIntStateOf(0)
    private val roundOf = mutableMapOf<String, Int>()
    private val lastAt = mutableMapOf<String, Long>()

    fun round(route: AppRoute): Int = if (rounds == 0) 0 else roundOf[route.id] ?: 0

    override suspend fun relogin(route: AppRoute): Boolean {
        if (workspace.isDemo || !workspace.isLoggedIn) return false
        val type = route.loginType ?: return false
        return runCatching {
            workspace.accounts.siteLogin(workspace.epoch, workspace.accountId, type).await().ok
        }.getOrDefault(false)
    }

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
            delay(100)
            SavedPagesHost.awaitSettled()
            roundOf[route.id] = (roundOf[route.id] ?: 0) + 1
            rounds++
            pending = null
            router.open(route)
        }
    }
}

@Composable
internal fun KtorPageBox(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().background(DzhzTheme.colors.card)) { content() }
}

@Composable
internal fun KtorUnsupportedScreen(route: AppRoute, onBack: () -> Unit) {
    val colors = DzhzTheme.colors
    Box(
        modifier = Modifier.fillMaxSize().background(colors.page).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.widthIn(max = 360.dp).verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            val s = DataStrings.current
            Text(
                s.ktorPlatformUnsupportedTitle(BottomBarTabs.label(route)),
                color = colors.ink,
                style = DzhzTheme.type.title,
                textAlign = TextAlign.Center,
            )
            Text(
                s.ktorPlatformUnsupportedSubtitle,
                color = colors.muted,
                style = DzhzTheme.type.small,
                textAlign = TextAlign.Center,
            )
            PillButton(s.ktorBack, onClick = onBack, primary = true)
        }
    }
}

@Composable
internal fun KtorNoDemoPage(title: String, context: KtorPageContext) {
    val colors = DzhzTheme.colors
    val s = DataStrings.current
    Box(
        modifier = Modifier.fillMaxSize().background(colors.page).padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, color = colors.ink, style = DzhzTheme.type.title)
            Text(s.ktorDemoUnsupportedPage, color = colors.muted, style = DzhzTheme.type.small)
            PillButton(s.ktorBack, onClick = context.back, primary = true)
        }
    }
}
