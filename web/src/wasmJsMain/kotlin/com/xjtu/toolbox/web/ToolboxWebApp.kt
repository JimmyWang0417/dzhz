package com.xjtu.toolbox.web

import io.github.dzhz.ui.glass.glassBarSupported
import com.xjtu.toolbox.ui.show
import com.xjtu.toolbox.demo.*
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.shell.ProvideBottomPadding
import io.github.dzhz.ui.controls.PillButton
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.xjtu.toolbox.account.ProfileLogoutDialogState
import com.xjtu.toolbox.account.ProfileScreen
import com.xjtu.toolbox.account.l10n.AccountStrings
import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.core.net.CampusIclassfaceApi
import com.xjtu.toolbox.core.net.CampusJiaocaiApi
import com.xjtu.toolbox.core.net.CampusJwappScoreApi
import com.xjtu.toolbox.core.net.CampusLmsApi
import com.xjtu.toolbox.core.net.CampusFeedbackApi
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.core.net.CampusPayApi
import com.xjtu.toolbox.core.net.CampusWebVpnApi
import com.xjtu.toolbox.core.net.CampusJwxtScheduleApi
import com.xjtu.toolbox.pay.PaymentCodeScreen
import com.xjtu.toolbox.pay.PaymentSelectionStore
import com.xjtu.toolbox.social.MatchScreen
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.community.CommunityScreen
import com.xjtu.toolbox.community.GithubSession
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.core.net.CampusCardNetApi
import com.xjtu.toolbox.core.net.CampusAttendanceApi
import com.xjtu.toolbox.core.net.CampusCouponApi
import com.xjtu.toolbox.core.net.CampusTranscriptApi
import com.xjtu.toolbox.core.net.CampusInboxApi
import com.xjtu.toolbox.core.net.CampusEmptyRoomApi
import com.xjtu.toolbox.core.net.CampusLibraryApi
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.jiaocai.TextbookScreen
import com.xjtu.toolbox.jiaocai1.Jiaocai1LibraryScreen
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageImages
import com.xjtu.toolbox.jiaocai1.Jiaocai1ReaderScreen
import com.xjtu.toolbox.jiaocai1.Jiaocai1ViewModel
import com.xjtu.toolbox.jiaocai1.ServeJiaocai1Api
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.ServeDownloadsApi
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.core.net.CampusFitnessApi
import com.xjtu.toolbox.core.net.CampusSchoolCourseApi
import com.xjtu.toolbox.core.net.CampusFacultyApi
import com.xjtu.toolbox.core.net.CampusNoticeApi
import com.xjtu.toolbox.core.net.CampusSchoolCalendarApi
import com.xjtu.toolbox.core.net.CampusYellowPageApi
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.fitness.FitnessScreen
import com.xjtu.toolbox.game.GamesScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.inbox.InboxScreen
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.agent.feedPidaiTouch
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageHost
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.shell.ShellPidaiAccessory
import com.xjtu.toolbox.shell.ShellPidaiBarBubble
import com.xjtu.toolbox.shell.ShellPidaiHost
import com.xjtu.toolbox.shell.ShellPidaiSideBubble
import com.xjtu.toolbox.shell.ShellProactiveLoop
import com.xjtu.toolbox.shell.ShellProactiveSource
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.shell.rememberShellPidaiStage
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.calculateIsWideLayout
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.web.l10n.WebStrings
import io.ktor.client.HttpClient
import kotlinx.coroutines.withTimeoutOrNull

/** Web 外壳：共享壳 + `:core` 的屏。 */
@Composable
fun ToolboxWebApp(onAppearanceChanged: () -> Unit = {}) {
    val options = remember { LocalDemoAccountSettings() }
    val demo = remember(options.demo) { if (options.demo) DemoScheduleHost() else null }
    var guestRoute by remember(demo) { mutableStateOf<AppRoute?>(null) }
    var openServeAfterDemo by remember { mutableStateOf(false) }
    var serveAuthorized by remember { mutableStateOf(false) }
    val client = remember { toolboxWebClient() }
    val session = remember { WebGithubSession(client) }
    // serve 模式的会话（登录 / 短信二验 / 登出）：令牌持有者是页面级单例，见 ServeSession.kt
    val serveSession = remember { WebServeSession(client, serveToken) }
    if (demo == null) WebMfaHost(serveSession)
    // 后端模式：探测完成前**不起任何屏** —— 取数装配要按模式选实现，猜错了就是一批白打的请求
    val backendState = rememberWebBackend(client, serveSession)
    val mode = backendState.mode
    val shellSettings = remember { SettingsStore() }
    val agentEnabled = shellSettings.agentEnabled
    val agentTarget = WebTarget.App(AppRoute.Agent)
    var firstSession by remember { mutableStateOf(true) }
    var target: WebTarget by remember(demo) {
        val start = when {
            demo == null && openServeAfterDemo && mode == ApiMode.SERVE -> WebTarget.Serve
            firstSession -> initialWebTarget()
            else -> webStartTarget(SettingsStore().defaultTab)
        }
        val allowed = (demo == null || isDemoTargetAvailable(start)) && (agentEnabled || start != agentTarget)
        mutableStateOf(if (allowed) start else WebTarget.App(AppRoute.Main))
    }
    androidx.compose.runtime.SideEffect {
        firstSession = false
        if (demo == null) openServeAfterDemo = false
    }
    fun canNavigate(destination: WebTarget): Boolean {
        if (options.demo != (demo != null)) return false
        if (destination == agentTarget && !shellSettings.agentEnabled) return false
        if (demo != null && !isDemoTargetAvailable(destination)) {
            showBriefMessage(DEMO_UNAVAILABLE)
            return false
        }
        return true
    }
    val navigate = WebRouteHistory(target, demo, ::canNavigate) { target = it }
    val archiveActions = remember { WebArchiveActions() }
    val banner = remember { io.github.dzhz.ui.overlay.BannerState() }
    // 撤销条要落在浮着的底栏上方
    var messageClearance by remember { mutableStateOf(0.dp) }
    val scope = rememberCoroutineScope()
    var afterLogin by remember(demo) { mutableStateOf<WebTarget>(WebTarget.App(AppRoute.Schedule)) }
    LaunchedEffect(agentEnabled) {
        if (!agentEnabled && target == agentTarget) navigate(WebTarget.App(AppRoute.Main))
    }
    var shellTick by remember { mutableIntStateOf(0) }
    val notifyShellAppearance = {
        shellTick++
        onAppearanceChanged()
    }
    DisposableEffect(Unit) {
        BriefMessages.sink = { brief -> scope.launch { banner.show(brief) } }
        onDispose { BriefMessages.sink = null }
    }
    DisposableEffect(mode, demo) {
        WebAuthEvents.onUnauthorized = {
            serveAuthorized = false
            if (!options.demo && mode == ApiMode.SERVE && target != WebTarget.Serve) {
                afterLogin = target
                target = WebTarget.Serve
                showBriefMessage(WebStrings.current.appReloginRequired)
            }
        }
        onDispose { WebAuthEvents.onUnauthorized = null }
    }
    val checkingSession = demo == null || target == WebTarget.App(AppRoute.Accounts)
    LaunchedEffect(mode, demo, checkingSession) {
        // serve 模式：过不了闸门（没令牌 / 令牌不对）就直接落到「会话」屏去贴令牌。
        if (!checkingSession || mode != ApiMode.SERVE) return@LaunchedEffect
        val revision = serveSession.tokenRevision
        val authorized = serveSession.sessionState().isSuccess
        if (options.demo != (demo != null) || revision != serveSession.tokenRevision) return@LaunchedEffect
        serveAuthorized = authorized
        if (demo == null && !serveAuthorized) {
            afterLogin = target
            target = WebTarget.Serve
        }
    }

    // 用户协议：没同意过当前版本先看协议（与 App 首启同一份），同意后才进外壳
    var eulaAccepted by remember { mutableStateOf(shellSettings.eulaAccepted) }
    if (!eulaAccepted) {
        EulaScreen(onAccept = {
            shellSettings.eulaAccepted = true
            eulaAccepted = true
        })
        return
    }

    val backend = mode
    // 后端未确认时仍可使用已保存的演示账号，新增入口等能力探测结束后开放。
    val forced = if (backend == null) false else backendState.developerOptions
    var guestSettingsFromAccounts by remember(demo) { mutableStateOf(false) }
    val openGuestSettings = {
        guestSettingsFromAccounts = guestRoute == AppRoute.Accounts
        guestRoute = AppRoute.Settings
    }
    val openGuestAccounts = { guestRoute = AppRoute.Accounts }
    val closeGuest = {
        guestRoute = if (guestRoute == AppRoute.Settings && guestSettingsFromAccounts) AppRoute.Accounts else null
    }
    val guestDataPrivacySection: (@Composable () -> Unit)? =
        if (backend != null && demo == null && !(backend == ApiMode.SERVE && !serveAuthorized)) {
            { WebDataPrivacySection(archiveActions, allowCredentials = false) }
        } else null
    val guestSettings = rememberGuestSettingsHost(
        version = WebStrings.current.archiveAppVersion,
        onAppearanceChanged = notifyShellAppearance,
        dataPrivacySection = guestDataPrivacySection,
    )
    val accountsState = rememberWebAccounts(client, backend, options, serveAuthorized,
        guestRoute == AppRoute.Accounts || target == WebTarget.App(AppRoute.Accounts) || target == WebTarget.Profile)
    val webOptions = remember(options, backend, accountsState.real) {
        object : DemoAccountSettings by options {
            private fun clearScheduleAfterDemo(wasSelected: Boolean) {
                // 演示不读真实课表，无法确认浏览器里那份课表还属于当前 Serve 账号。
                if (wasSelected && backend != ApiMode.CAMPUS_API) clearServeAccountCaches()
            }

            override fun leave(): Boolean {
                clearScheduleAfterDemo(options.demo)
                return options.leave()
            }

            override fun remove(): Boolean {
                val wasSelected = options.demo
                if (!options.remove()) return false
                clearScheduleAfterDemo(wasSelected)
                if (wasSelected && backend == ApiMode.SERVE && accountsState.real?.activeAccountId == null) {
                    openServeAfterDemo = true
                }
                return true
            }
        }
    }
    if (demo == null && (guestRoute != null || backend == null)) {
        WebLocalPage(guestRoute, accountsState, shellSettings,
            guestSettings.withDeveloperOptions(options, forced),
            backendState, banner, openGuestSettings, openGuestAccounts, closeGuest)
        return
    }
    // Offline samples use the same sidebar and routes as a Serve-backed installation.
    val pageMode = backend ?: ApiMode.SERVE
    val visibleRouteIds = remember(pageMode, demo, agentEnabled) {
        val routes = WebSupport.visibleRouteIds(pageMode == ApiMode.SERVE, demo != null)
        if (agentEnabled) routes else routes - AppRoute.Agent.id
    }
    val settingsHost = remember(guestSettings, pageMode, serveAuthorized, forced, options, demo, client) {
        val host = if (demo == null && pageMode == ApiMode.SERVE && !serveAuthorized) guestSettings
        else WebSettingsHost(
            notifyShellAppearance,
            archiveActions,
            serveMode = pageMode == ApiMode.SERVE,
            apiClient = client.takeIf { demo == null },
            demo = demo != null,
        )
        host.withDeveloperOptions(options, forced).let { if (demo != null) it.withDemoCapabilities() else it }
    }

    // 当前页交给共享壳的导航模型：五格 + 当前页 + 「点了哪一格」。
    val navState = ShellNavState(
        tabs = webTabs(serveMode = agentEnabled && pageMode != ApiMode.CAMPUS_API),
        target = target.toShell(),
        onSelect = { tab ->
            // 五格里每一格都有对应的一档；映射不出来就不动（不假装能去）—— 与桌面同一条写法。
            tab.target.toWeb()?.let(navigate)
        },
    )
    // 窗口形状喂给共享壳（`:app` 那边由 `AppNavigation` 算好往下提供）：窗口够宽时底栏换侧栏，
    // 判据就是 `:core` 那条 `calculateIsWideLayout` —— 与 Android 在宽屏 / 折叠屏上同一套。
    val wideLayout = calculateIsWideLayout()
    CompositionLocalProvider(
        LocalIsWideLayout provides wideLayout,
        // 发给 serve 的只有用户那句话，带不上页面内容：不登记，就不会冒「要我帮你看看这页」
        com.xjtu.toolbox.ui.components.LocalReportToPidaiEnabled provides false,
        com.xjtu.toolbox.nav.LocalOpenAgentSettings provides {
            // 小岱卡未配置提示的跳转（#728）：先挂上「进设置页」的请求，再切到小岱格
            if (pageMode == ApiMode.SERVE) com.xjtu.toolbox.nav.AgentSettingsRequest.request()
            navigate(WebTarget.App(AppRoute.Agent))
        },
    ) {
      Box(Modifier.fillMaxSize()) {
        val sessionKey = demo ?: accountsState.real?.activeAccountId
        AccountPageScope(sessionKey, demo != null) {
        // 换了人就换一份会话：上一个人的对话不能留在屏上
        val agent = rememberWebAgent(client, demo != null, serveIdentityGeneration)
        val source = remember(client, pageMode, serveIdentityGeneration) { ShellProactiveSource(WebScheduleHost(client, pageMode), null) }
        // 小岱的对话在 serve 上：没接 serve、还没登录、登录和自检那几页都不放它
        val hasPidai = agentEnabled && pageMode == ApiMode.SERVE && (demo != null || serveAuthorized) &&
            (target is WebTarget.App || target == WebTarget.Services || target == WebTarget.Profile)
        val pidai = if (hasPidai) rememberShellPidaiStage(navState, source) else null
        val openRoute: (AppRoute) -> Unit = { navigate(WebTarget.App(it)) }
        if (pidai != null && demo == null) ShellProactiveLoop(pidai, navState, source, serveIdentityGeneration)
        // 喂光标位置给小岱的眼睛，全窗口都算
        val modifier = Modifier.fillMaxSize()
        Box(if (pidai != null) modifier.feedPidaiTouch(followMouse = true) else modifier) {
        AppShell(
            nav = navState,
            barAccessory = if (pidai == null) null else { form ->
                ShellPidaiAccessory(pidai, navState, form, demo != null) { openRoute(AppRoute.Agent) }
            },
            barBubble = { if (pidai != null) ShellPidaiBarBubble(pidai, navState, it, openRoute) },
            sideOverlay = { if (pidai != null) ShellPidaiSideBubble(pidai, navState, it, openRoute) },
            barAnchor = pidai?.dockAnchor,
            // 这一端的导航模型是**路由表**（`:core` 的路由里多数不属于底栏任何一格）⇒ 只画当前这一页，
            // 不做「进过的 tab 常驻」（那是 `:app` 五格的形态，见 ShellPageHost）。
            pageHost = ShellPageHost.CURRENT_ONLY,
            // 真读设置里的界面风格（与 `:app` 同一个键）：不宽屏时是玻璃胶囊底栏，选「经典」就是今天这一套
            glassStyle = glassBarSupported,
            sideOnRight = remember(shellTick) { shellSettings.wideNavigationOnRight },
            bottomInset = 0.dp,
            contentWindowInsets = WindowInsets(0),
            page = { opened, insets ->
                DisposableEffect(insets.messageClearance) {
                    messageClearance = insets.messageClearance
                    onDispose { messageClearance = 0.dp }
                }
                when (val t = opened.target) {
                    is ShellTarget.App -> insets.ProvideBottomPadding(t.route) { AppPage(
                        route = t.route,
                        client = client,
                        mode = pageMode,
                        serveAuthorized = serveAuthorized,
                        demo = demo,
                        visibleRouteIds = visibleRouteIds,
                        session = session,
                        agent = agent,
                        insets = insets,
                        accountsPage = { accountsState.Content(
                            onBack = { navigate(WebTarget.Profile) },
                            onOpenSettings = { navigate(WebTarget.App(AppRoute.Settings)) },
                            selection = webOptions,
                        ) },
                        settingsPage = { SettingsScreen(shellSettings, settingsHost, onBack = { navigate(WebTarget.Profile) }) },
                        onNavigate = navigate,
                    ) }

                    // 这一端没有「全部页面」那一档（底栏里也不会长出那一格）—— 落到本端能力页，不白屏。
                    ShellTarget.AllPages -> insets.ProvideBottomPadding(null) { WebServicesScreen(
                        serveMode = pageMode == ApiMode.SERVE,
                        visibleRouteIds = visibleRouteIds,
                        onNavigate = navigate,
                    ) }

                    // 「我的」这一格使用统一的 ProfileScreen，底部留白直接传给页面
                    is ShellTarget.Custom -> insets.ProvideBottomPadding(null) { WebCustomPage(
                        id = t.id,
                        settings = shellSettings,
                        serveMode = pageMode == ApiMode.SERVE,
                        serveAuthorized = serveAuthorized,
                        accounts = accountsState,
                        demo = demo?.student,
                        bottomPadding = insets.bottomBarReserve,
                        visibleRouteIds = visibleRouteIds,
                        onNavigate = navigate,
                        onLogout = {
                            if (demo != null) {
                                if (!webOptions.leave()) showFailure(AccountStrings.current.demoSaveFailed)
                            } else {
                                scope.launch {
                                    val result = serveSession.logout()
                                    if (result.isSuccess) {
                                        serveAuthorized = false
                                        clearServeAccountCaches()
                                        navigate(WebTarget.Serve)
                                    } else {
                                        showFailure(
                                            FriendlyError.of(
                                                result.exceptionOrNull() ?: IllegalStateException(),
                                                AccountStrings.current.profileUnifiedLogout,
                                            ),
                                        )
                                    }
                                }
                            }
                        },
                        servePage = {
                            WebServeSessionScreen(
                                session = serveSession,
                                onOpenSettings = openGuestSettings,
                                onOpenAccounts = openGuestAccounts,
                                onAuthorizationChanged = { serveAuthorized = it },
                                onBack = {
                                    navigate(afterLogin)
                                    afterLogin = WebTarget.App(AppRoute.Schedule)
                                },
                            )
                        },
                    ) }
                }
            },
        )
        if (pidai != null) ShellPidaiHost(pidai, navState, demo != null, openRoute) { open ->
            WebAgentScreen(agent, onNavigate = { (it as? WebTarget.App)?.let { to -> open(to.route) } }, demo = demo != null)
        }
        }
        }
        io.github.dzhz.ui.overlay.BannerHost(banner, bottomPadding = messageClearance + 24.dp)
      }
    }
}

@Composable
private fun WebCustomPage(
    id: String,
    settings: SettingsStore,
    serveMode: Boolean,
    serveAuthorized: Boolean,
    accounts: WebAccountPages,
    demo: DemoStudent?,
    bottomPadding: Dp,
    visibleRouteIds: Set<String>,
    onNavigate: (WebTarget) -> Unit,
    onLogout: () -> Unit,
    servePage: @Composable () -> Unit,
) {
    when (id) {
        WebRoutes.PROBE -> ProbeScreen()
        WebRoutes.EULA -> EulaScreen(onAccept = { onNavigate(webStartTarget(settings.defaultTab)) })
        WebRoutes.SERVE -> servePage()
        WebRoutes.SERVICES -> WebServicesScreen(serveMode, onNavigate, visibleRouteIds)
        WebRoutes.PROFILE -> {
            val accountStrings = AccountStrings.current
            val available = accounts.available?.takeIf { serveMode && serveAuthorized }
            val activeId = demo?.studentId ?: available?.activeAccountId.orEmpty()
            val isLoggedIn = demo != null || activeId.isNotEmpty()
            val accountCount = (available?.accountList()?.size ?: 0) + if (demo != null) 1 else 0
            val displayName = demo?.name ?: activeId.ifEmpty { accountStrings.appName }
            val heroSubtitle = if (isLoggedIn) {
                listOfNotNull(
                    activeId.takeIf { it != displayName },
                    demo?.major?.takeIf { it.isNotBlank() },
                ).joinToString("\n")
            } else if (serveMode) {
                accountStrings.heroLoginPrompt
            } else {
                accountStrings.profileOpenSettings
            }
            val heroTags = if (demo != null) {
                listOfNotNull(
                    demo.academy.takeIf { it.isNotBlank() },
                    demo.className.takeIf { it.isNotBlank() },
                )
            } else emptyList()
            val logout = if (demo != null) accountStrings.profileExitDemo else accountStrings.profileUnifiedLogout
            val canLogout = isLoggedIn && (demo != null || (serveMode && serveAuthorized))
            ProfileScreen(
                isLoggedIn = isLoggedIn,
                name = displayName,
                subtitle = heroSubtitle,
                tags = heroTags,
                onNavigate = { route -> onNavigate(WebTarget.App(route)) },
                onHeroClick = {
                    val route = if (demo != null || serveMode) AppRoute.Accounts else AppRoute.Settings
                    onNavigate(WebTarget.App(route))
                },
                accountCount = accountCount,
                showStudentInfo = false,
                showAccounts = demo != null || serveMode,
                showDownloads = demo == null && serveMode,
                showPlugins = false,
                showTips = true,
                showFeedback = demo != null || serveMode,
                showCommunity = demo == null,
                showSettings = true,
                showSponsor = false,
                logoutLabel = if (canLogout) logout else null,
                logoutDialog = ProfileLogoutDialogState(
                    title = if (demo != null) accountStrings.profileExitDemoTitle else accountStrings.profileUnifiedLogoutConfirmTitle,
                    summary = if (demo != null) accountStrings.profileExitDemoSummary else accountStrings.profileUnifiedLogoutConfirmBody,
                    confirmLabel = logout,
                ),
                onLogoutClick = if (canLogout) onLogout else null,
                bottomPadding = bottomPadding,
                useReadableWidth = true,
            )
        }
        else -> WebUnavailableScreen(title = WebStrings.current.pageUnavailableTitle, why = WebStrings.current.pageUnavailableWhy(id))
    }
}

@Composable
private fun WebRouteHistory(
    target: WebTarget,
    demo: DemoScheduleHost?,
    canNavigate: (WebTarget) -> Boolean,
    onNavigate: (WebTarget) -> Unit,
): (WebTarget) -> Unit {
    var poppedTarget by remember { mutableStateOf<WebTarget?>(null) }
    var currentIndex by remember { mutableIntStateOf(-1) }
    var syncedTarget by remember { mutableStateOf<WebTarget?>(null) }
    var restoring by remember { mutableStateOf(false) }
    var queuedTarget by remember(demo) { mutableStateOf<WebTarget?>(null) }
    val allowed by rememberUpdatedState(canNavigate)
    val navigate by rememberUpdatedState(onNavigate)
    val currentTarget by rememberUpdatedState(target)
    LaunchedEffect(restoring, demo) {
        if (restoring) {
            delay(1_000)
            val hadQueuedNavigation = queuedTarget != null
            queuedTarget = null
            // 超时不等于已回到原位置；不从被拒的历史项写入，也不补写等待期间的自动切页。
            syncedTarget = currentTarget
            poppedTarget = null
            restoring = false
            if (hadQueuedNavigation) showFailure(WebStrings.current.appHistoryRestoreFailed)
        }
    }
    LaunchedEffect(target, restoring) {
        if (restoring) return@LaunchedEffect
        // 恢复超时后浏览器可能仍停在被拒的历史项：回到已确认位置前不压栈也不改写，前进记录原样保留。
        if (syncedTarget != null && currentIndex >= 0 && browserRouteIndex() != currentIndex) return@LaunchedEffect
        when {
            syncedTarget == null -> browserReplaceRoute(target.routeParam())
            poppedTarget == target -> poppedTarget = null
            syncedTarget == target -> return@LaunchedEffect
            else -> {
                poppedTarget = null
                browserPushRoute(target.routeParam())
            }
        }
        syncedTarget = target
        currentIndex = browserRouteIndex()
    }
    DisposableEffect(demo) {
        browserListenPopState { raw, index ->
            if (restoring && index == currentIndex) {
                restoring = false
                val queued = queuedTarget
                queuedTarget = null
                if (queued != null && allowed(queued)) navigate(queued)
                return@browserListenPopState
            }
            val popped = webTargetOf(raw.ifEmpty { null })
            if (allowed(popped)) {
                // 用户去了另一个可用历史项，以新位置为准，不再补执行排队的切页。
                restoring = false
                queuedTarget = null
                currentIndex = index
                // 浏览器已停在这一项，地址就是它；与当前页相同时 effect 不会重跑，这里直接对齐
                syncedTarget = popped
                poppedTarget = popped.takeUnless { it == currentTarget }
                navigate(popped)
            } else if (!restoring && index >= 0 && currentIndex >= 0 && index != currentIndex) {
                // 退回上一个被接受的位置，而不是覆盖刚碰到的历史项。
                restoring = true
                browserGo(currentIndex - index)
            }
            // 旧版无索引历史项不猜方向，也不覆盖原地址。
        }
        onDispose { browserListenPopState(null) }
    }
    return { destination ->
        if (allowed(destination)) {
            if (restoring) queuedTarget = destination else navigate(destination)
        }
    }
}

private class WebBackendState {
    var mode by mutableStateOf<ApiMode?>(null)
    var developerOptions by mutableStateOf<Boolean?>(null)
    var failed by mutableStateOf(false)
    var attempt by mutableIntStateOf(0)
}

@Composable
private fun rememberWebBackend(client: HttpClient, session: WebServeSession): WebBackendState {
    val state = remember(client) { WebBackendState() }
    LaunchedEffect(state.attempt) {
        if (state.mode != null) return@LaunchedEffect
        if (state.attempt == 0) {
            browserSearchParam("token")?.let {
                session.setToken(it)
                browserStripTokenParam()
            }
        }
        state.failed = false
        val mode = withTimeoutOrNull(BACKEND_DETECT_TIMEOUT_MS) { detectApiMode(client) }
        state.failed = mode == null
        if (mode == ApiMode.SERVE) {
            state.developerOptions = withTimeoutOrNull(BACKEND_DETECT_TIMEOUT_MS) {
                readBackendStatus(client)?.get("developerOptions").toString() == "true"
            } == true
        }
        state.mode = mode
    }
    return state
}

@Composable
private fun WebLocalPage(
    route: AppRoute?, accounts: WebAccountPages,
    settings: SettingsStore, settingsHost: com.xjtu.toolbox.settings.SettingsHost,
    backend: WebBackendState, banner: io.github.dzhz.ui.overlay.BannerState,
    onOpenSettings: () -> Unit, onOpenAccounts: () -> Unit, onBack: () -> Unit,
) {
    CompositionLocalProvider(LocalIsWideLayout provides calculateIsWideLayout()) {
        Box(Modifier.fillMaxSize()) {
            when {
                route == AppRoute.Settings -> SettingsScreen(settings, settingsHost, onOpenAccounts = onOpenAccounts, onBack = onBack)
                route == AppRoute.Accounts -> accounts.Content(onBack, onOpenSettings)
                else -> WebConnectionScreen(backend.failed, onRetry = { backend.attempt++ }, onOpenSettings, onOpenAccounts)
            }
            io.github.dzhz.ui.overlay.BannerHost(banner, bottomPadding = 24.dp)
        }
    }
}

/** 探测后端最多等多久（serve 冷启动或校园网慢时 3 秒不够）。 */
private const val BACKEND_DETECT_TIMEOUT_MS = 10_000L

/**
 * 规范化默认启动落点 → 这一端开场那一页（三张映射表之一：另两张是 `:app` 的 `bottomTabOf()`
 * 与 `:desktop` 的 `desktopStartTarget()`）。
 *
 * 本端五格与 `:app` 逐字同构（`WebShell.WEB_SHELL_TABS`），所以这里是一一对应：
 * `home → Main`、`schedule → Schedule`、`agent → Agent`、`services → WebTarget.Services`、
 * `profile → WebTarget.Profile`。认不出（老文件、手工改过的值）退日程：与
 * `SettingsStore.TAB_KEY_DEFAULT` 同一档。
 */
internal fun webStartTarget(defaultTab: String): WebTarget =
    when (SettingsStore.normalizeDefaultTab(defaultTab)) {
        SettingsStore.TAB_KEY_HOME -> WebTarget.App(AppRoute.Main)
        SettingsStore.TAB_KEY_AGENT -> WebTarget.App(AppRoute.Agent)
        SettingsStore.TAB_KEY_SERVICES -> WebTarget.Services
        SettingsStore.TAB_KEY_PROFILE -> WebTarget.Profile
        else -> WebTarget.App(AppRoute.Schedule)
    }

/** `?route=<id>`。 */
internal fun initialWebTarget(): WebTarget = webTargetOf(browserRouteParam())

/** `?route=` 的值 → 这一端的页（浏览器返回键读回来的也走这里）。 */
internal fun webTargetOf(raw: String?): WebTarget = when (raw) {
    // 没给 `?route=` 时落到设置里那格「默认启动 Tab」。
    null -> webStartTarget(SettingsStore().defaultTab)
    WebRoutes.PROBE -> WebTarget.Probe
    WebRoutes.EULA -> WebTarget.Eula
    // `?route=serve`：serve 模式的会话屏（登录 / 短信二验 / 登出）。
    WebRoutes.SERVE -> WebTarget.Serve
    WebRoutes.SERVICES -> WebTarget.Services
    WebRoutes.PROFILE -> WebTarget.Profile
    else -> when (val route = appRouteOf(raw)) {
        // 拒绝通过 URL 参数直接落到 Browser，防止开放重定向与 javascript: 等协议注入。
        null, is AppRoute.Browser -> WebTarget.App(AppRoute.Schedule)
        else -> WebTarget.App(route)
    }
}

/** 这一页写进地址栏的 `?route=` 值（[webTargetOf] 的反向）。 */
private fun isDemoTargetAvailable(target: WebTarget): Boolean = when (target) {
    is WebTarget.App -> target.route.isAvailableInDemo()
    WebTarget.Profile, WebTarget.Services -> true
    else -> false
}

internal fun WebTarget.routeParam(): String = when (this) {
    is WebTarget.App -> route.id
    WebTarget.Probe -> WebRoutes.PROBE
    WebTarget.Eula -> WebRoutes.EULA
    WebTarget.Serve -> WebRoutes.SERVE
    WebTarget.Services -> WebRoutes.SERVICES
    WebTarget.Profile -> WebRoutes.PROFILE
}

/** 一屏共享页（或本端的那几张页）。 */
@Composable
private fun AppPage(
    route: AppRoute,
    client: HttpClient,
    /** 这一份 `:web` 在对谁说话（见 [ApiMode]）：所有 `Campus*Api` 都按它选解析形状与基址。 */
    mode: ApiMode,
    serveAuthorized: Boolean,
    demo: DemoScheduleHost?,
    visibleRouteIds: Set<String>,
    session: WebGithubSession,
    agent: WebAgent,
    /** 壳算给当前页的留白（经典 / 侧栏形态下都是 0，见 `ShellPageInsets`）。 */
    insets: ShellPageInsets,
    accountsPage: @Composable () -> Unit,
    settingsPage: @Composable () -> Unit,
    onNavigate: (WebTarget) -> Unit,
) {
    val back = { onNavigate(WebTarget.App(AppRoute.Schedule)) }
    when (route) {
        AppRoute.Accounts -> accountsPage()
        AppRoute.Settings -> settingsPage()
        AppRoute.Schedule -> WebSchedulePage(client, mode, serveAuthorized, demo) { host ->
            Box(Modifier.weight(1f)) {
                ScheduleScreen(
                    host = host,
                    // 这一屏在底栏第二格（不是压栈进来的）⇒ 与 `:app` 同一写法：不画返回动作。
                    onBack = {},
                    contentBottomPadding = insets.bottomBarReserve,
                    onNavigate = { r ->
                        when (r) {
                            // 只认 url：then 这一端丢掉（没有内置浏览器那层就做不了第二跳）——
                            // 见 `WebSupport` 文件头那条「如实说明」。
                            is AppRoute.Browser -> if (demo != null) onNavigate(WebTarget.App(r))
                                else if (r.url.isNotBlank()) navigateSameTab(r.url)
                            else -> onNavigate(WebTarget.App(r))
                        }
                    },
                )
            }
        }

        AppRoute.Main -> WebHomeScreen(
            client = client,
            serveAuthorized = serveAuthorized,
            mode = mode,
            demo = demo,
            insets = insets,
            visibleRouteIds = visibleRouteIds,
            onNavigate = onNavigate,
        )

        AppRoute.Agent -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.agentScreenTitle)
        } else {
            WebAgentScreen(
                agent = agent,
                demo = demo != null,
                bottomPadding = insets.bottomBarReserve,
                onNavigate = onNavigate,
            )
        }

        AppRoute.Community -> CommunityScreen(
            session = session,
            // Web 端只有「粘贴 token」这一条登录路（设备码流程在浏览器里拿不到 device code）；
            // 登录页本身是共享屏，输入框由 supportsManualToken 长出来，:app 那边不会出现。
            deviceAuth = remember(session) { WebGithubDeviceAuth(session) },
            onBack = back,
        )
        is AppRoute.CommunityPost -> CommunityScreen(
            session = session,
            deviceAuth = remember(session) { WebGithubDeviceAuth(session) },
            onBack = back,
            discussionNumber = route.number,
        )
        AppRoute.Tips -> com.xjtu.toolbox.tips.TipsScreen(onBack = back, onRoute = { onNavigate(WebTarget.App(it)) },
            openableRouteIds = demo?.let { demoTipRouteIds().intersect(visibleRouteIds) })
        else -> WebToolsPage(route, client, mode, demo, back, onNavigate)
    }
}

/** 浏览器外链、校历、黄页、校车与小游戏这类路由；认不得的交给下一组。 */
@Composable
private fun WebToolsPage(
    route: AppRoute,
    client: HttpClient,
    mode: ApiMode,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (WebTarget) -> Unit,
) {
    when (route) {
        // 内置浏览器：Web 端不做自动跳转（防止开放重定向与外部参数注入）；仅展示合法 http(s) 链接由用户手动打开。
        // ⚠️ 必须写 `is`：裸写会被当成构造默认实例再比相等。
        is AppRoute.Browser -> {
            val safeUrl = sanitizeExternalUrl(route.url)
            val strings = WebStrings.current
            if (safeUrl != null) {
                WebUnavailableScreen(
                    title = strings.appExternalLinkTitle,
                    why = safeUrl,
                ) {
                    PillButton(
                        text = strings.appExternalLinkOpen,
                        onClick = { openInNewTab(safeUrl) },
                        primary = true,
                    )
                }
            } else {
                WebUnavailableScreen(
                    title = strings.appUnsupportedLinkTitle,
                    why = strings.appUnsupportedLinkWhy,
                ) {
                    PillButton(
                        text = strings.appBackSchedule,
                        onClick = back,
                        primary = true,
                    )
                }
            }
        }
        // 校历：与 Android 同一个屏、同一份模型与算法（:core/calendar），只换取数——
        // 浏览器不能直连 workflow.xjtu.edu.cn（无 CORS 头），走 campus-api 同源反代。
        AppRoute.SchoolCalendar -> SchoolCalendarScreen(
            source = demo?.schoolCalendar ?: remember(client, mode) { CampusSchoolCalendarApi(client, API_BASE, mode) },
            onBack = back,
        )
        AppRoute.Fitness -> FitnessScreen(
            source = remember(client, mode) { CampusFitnessApi(client, API_BASE, mode) },
            onBack = back,
        )
        AppRoute.YellowPage -> YellowPageScreen(
            api = remember(client, mode) { CampusYellowPageApi(client, API_BASE, mode) },
            onBack = back,
            errorText = { FriendlyError.of(it, WebStrings.current.appYellowPageLoad) },
        )
        is AppRoute.CampusMap -> com.xjtu.toolbox.campusmap.CampusMapScreen(initialPlace = route.place, onBack = back)
        AppRoute.CampusBus -> if (demo != null) {
            com.xjtu.toolbox.bus.BusScreen(source = DemoBusSource, onBack = back)
        } else if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appBusTitle)
        } else {
            com.xjtu.toolbox.bus.BusScreen(
                source = remember(client) { com.xjtu.toolbox.bus.CampusBusApi(client, API_BASE) },
                onBack = back,
            )
        }
        AppRoute.Games -> GamesScreen(
            onBack = back,
            onNavigate = { onNavigate(WebTarget.App(it)) },
            // 浏览器没有 BLE ⇒ 棋类那几行不显示「联机」标签，也不许诺一个点了会失败的模式。
            supportsOnline = false,
        )
        AppRoute.Game2048 -> Gpa2048Screen(onBack = back)
        AppRoute.GameBlocks -> BlocksScreen(onBack = back)
        // 五子棋：与 Android 同一个屏（:core/game/gomoku）。联机那一格不出现 ——
        // 浏览器没有 BLE，onlineLobby 传 null（不是做一个假大厅）。
        AppRoute.GameGomoku -> GomokuScreen(onBack = back)
        // 围棋：与 Android 同一个屏（:core/game/go）。同样没有联机那一格（无 BLE）。
        AppRoute.GameGo -> GoScreen(onBack = back)
        AppRoute.GameXiangqi -> XiangqiScreen(onBack = back)
        // 跳一跳：与 Android 同一个屏（:core/game/hop）。9 张地标图按端注入：Android 用
        // R.drawable、Web 用 :web 的 composeResources（同一份 webp 字节，见 WebHopLandmarks.kt）。
        AppRoute.GameHop -> HopScreen(
            onBack = back,
            landmarkImages = rememberWebHopLandmarkImages(),
        )
        AppRoute.GameMerge -> WebGameMergeScreen(onBack = back)
        else -> WebCampusPage(route, client, mode, demo, back, onNavigate)
    }
}

/** 通知、教师、课表、校园卡、场馆、图书馆这类路由；认不得的交给下一组。 */
@Composable
private fun WebCampusPage(
    route: AppRoute,
    client: HttpClient,
    mode: ApiMode,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (WebTarget) -> Unit,
) {
    when (route) {
        // 通知公告：与 Android 同一个屏与模型（:core/notification），取数换成 campus-api ——
        // 它覆盖同样 29 个源，两端拿到的是同一批通知（差别只在「谁去爬」）。
        AppRoute.Notification -> NotificationScreen(
            source = remember(client, mode) { CampusNoticeApi(client, API_BASE, mode) },
            onBack = back,
            preferences = demo?.let { remember { keyValueStore("notification_sources_demo") } },
            onNavigate = { route ->
                if (demo != null && route is AppRoute.Browser) {
                    route.url.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.let(::openInNewTab)
                } else onNavigate(WebTarget.App(route))
            },
        )
        // 教师主页检索：取数是 campus-api 的 `/api/info/faculty`（降级见 CampusFacultyApi 的 KDoc）。
        AppRoute.Faculty -> FacultyScreen(
            source = remember(client, mode) { CampusFacultyApi(client, API_BASE, mode) },
            onBack = back,
            onOpenUrl = { openInNewTab(it) },
        )
        AppRoute.SchoolCourse -> SchoolCourseScreen(
            source = demo?.student?.schoolCourses ?: remember(client, mode) { CampusSchoolCourseApi(client, API_BASE, mode) },
            onBack = back,
        )
        AppRoute.Judge -> WebJudgeScreen(client, mode, onBack = back)
        AppRoute.Inbox -> InboxScreen(
            source = remember(client, mode) { CampusInboxApi(client, API_BASE, mode) },
            onBack = back,
            onOpen = { id ->
                when (val r = appRouteOf(id)) {
                    is AppRoute.Browser -> openInNewTab(r.url)
                    null -> Unit
                    else -> onNavigate(WebTarget.App(r))
                }
            },
        )
        AppRoute.EmptyRoom -> {
            val prefs = remember { keyValueStore("empty_room") }
            EmptyRoomScreen(
                source = demo?.emptyRooms ?: remember(client, mode) { CampusEmptyRoomApi(client, API_BASE, mode) },
                accountType = null,
                onBack = back,
                showCdnTip = demo == null && !prefs.getBoolean("empty_room_cdn_tip", false),
                onCdnTipRead = { prefs.putBoolean("empty_room_cdn_tip", true) },
            )
        }
        AppRoute.CampusCard -> CampusCardScreen(
            source = demo?.student?.campusCard ?: remember(client, mode) { CampusCardNetApi(client, API_BASE, mode) },
            onBack = back,
        )
        // 体育场馆：campus-api 只读；serve 下能下单，滑块在本端画，自动识别在 wasm 上没有。
        AppRoute.Venue -> WebVenueScreen(client = client, mode = mode, onBack = back)
        // 图书馆座位：campus-api 只读；serve 下能写；没有平面图端点 ⇒ 不画平面图。
        AppRoute.Library -> {
            val hintPrefs = remember { keyValueStore("feature_hints") }
            LibraryScreen(
                demo = demo != null,
                source = demo?.library ?: remember(client, mode) { CampusLibraryApi(client, API_BASE, mode) },
                onBack = back,
                showFirstUseHint = demo == null && !hintPrefs.getBoolean("library_hint_shown", false),
                onFirstUseHintRead = { hintPrefs.putBoolean("library_hint_shown", true) },
            )
        }
        else -> WebAcademicPage(route, client, mode, demo, back, onNavigate)
    }
}

/** 成绩单、考勤、思源学堂、教材这类路由（多数只在 serve 形态有）；认不得的交给下一组。 */
@Composable
private fun WebAcademicPage(
    route: AppRoute,
    client: HttpClient,
    mode: ApiMode,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (WebTarget) -> Unit,
) {
    when (route) {
        // ── 只在 serve 形态有的四域：非 serve 形态画 `WebServeOnlyScreen` ──
        AppRoute.Transcript -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appTranscriptTitle)
        } else {
            // serve 那边两段式：submit 建申请单（真会在教务留待审批记录）→ preview 签章取票 → download 换 PDF
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    // saveSink：浏览器的实现（Blob + 下载锚点，存到浏览器自己的下载目录）——
                    // 与 Android 的 MediaStore / 桌面的文件选择框同一个槽位，见 `WebTranscriptSaveSink`。
                    TranscriptScreen(
                        source = remember(client, mode) { CampusTranscriptApi(client, API_BASE, mode) },
                        onBack = back,
                        saveSink = WebTranscriptSaveSink,
                    )
                }
            }
        }

        AppRoute.Attendance -> if (demo == null && mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appAttendanceTitle)
        } else {
            // 契约不投影流水里的上课教师名与本人姓名（隐私红线）
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    AttendanceScreen(
                        source = demo?.student?.attendance ?: remember(client, mode) { CampusAttendanceApi(client, API_BASE, mode) },
                        onBack = back,
                        onOpenIclassface = null,
                    )
                }
            }
        }

        AppRoute.Coupon -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appCouponTitle)
        } else {
            // 券封面图要带 egc 的 Authorization，契约没有图片代理 ⇒ 券卡退化成图标
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    CouponScreen(
                        source = remember(client, mode) { CampusCouponApi(client, API_BASE, mode) },
                        onBack = back,
                    )
                }
            }
        }


        // ── 第二批只读域：非 serve 形态画 `WebServeOnlyScreen` ── ⚠️ 必须写 `is AppRoute.Lms`。
        is AppRoute.Lms -> WebLmsPage(route, client, mode, demo, back)

        AppRoute.Jiaocai -> if (demo != null) {
            val textbooks = remember(demo) { DemoTextbooks(demo) }
            TextbookScreen(
                source = textbooks, termTextbooks = textbooks, onBack = back,
                onOpenBook = { ssno, title -> onNavigate(WebTarget.App(AppRoute.Jiaocai1Reader(ssno, title))) },
                onUnavailableLibrary = { showBriefMessage(DEMO_UNAVAILABLE) },
            )
        } else if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appJiaocaiTitle)
        } else {
            // 检索只有关键词、没有翻页；页图与封面逐张同源 fetch（见 `WebJiaocai1Source`）
            Column(Modifier.fillMaxSize()) {
                val api = remember(client, mode) { ServeJiaocai1Api(client, API_BASE, mode) }
                Box(Modifier.weight(1f)) {
                    TextbookScreen(
                        source = remember(client, mode) { CampusJiaocaiApi(client, API_BASE, mode) },
                        termTextbooks = remember(client, mode) {
                            WebJiaocaiTermTextbooks(CampusJwxtScheduleApi(client, API_BASE, mode))
                        },
                        jiaocai1Source = remember(api) { WebJiaocai1Source(api) },
                        jiaocai1Shelf = remember(api) { WebJiaocai1ShelfStore(api) },
                        jiaocai1Cache = null,
                        onBack = back,
                        onOpenBook = { ssno, title ->
                            onNavigate(WebTarget.App(AppRoute.Jiaocai1Reader(ssno, title)))
                        },
                    )
                }
            }
        }

        AppRoute.Jiaocai1 -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appJiaocai1Title)
        } else {
            val api = remember(client, mode) { ServeJiaocai1Api(client, API_BASE, mode) }
            val source = remember(api) { WebJiaocai1Source(api) }
            val shelf = remember(api) { WebJiaocai1ShelfStore(api) }
            // ⚠️ key 与 `TextbookScreen` 内部那个（`jiaocai1-library`）**刻意不同**：两屏可能前后脚都进过，
            // 共用一个 key 会让后进来的那一屏拿到先前那个 VM（工厂不会再跑），而两边的装配并不等价
            //（`TextbookScreen` 那一份是三栏共用、还带着「查教材」那一半）。
            val vm: Jiaocai1ViewModel = viewModel(key = "jiaocai1-library-web") { Jiaocai1ViewModel(source, shelf) }
            vm.bind()
            Jiaocai1LibraryScreen(
                vm = vm,
                images = remember(source) { Jiaocai1PageImages(source) },
                onBack = back,
                onOpenBook = { ssno, title ->
                    onNavigate(WebTarget.App(AppRoute.Jiaocai1Reader(ssno, title)))
                },
            )
        }

        // 阅读器：同一个取数宿主、同一份书架（屏内部自己起它的 VM，与 Android / 桌面同一份）。
        is AppRoute.Jiaocai1Reader -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appJiaocai1ReaderTitle)
        } else {
            val api = remember(client, mode) { ServeJiaocai1Api(client, API_BASE, mode) }
            Jiaocai1ReaderScreen(
                source = remember(api) { WebJiaocai1Source(api) },
                shelfStore = remember(api) { WebJiaocai1ShelfStore(api) },
                ssno = route.ssno,
                fallbackTitle = route.title,
                onBack = back,
            )
        }
        else -> WebMiscPage(route, client, mode, demo, back, onNavigate)
    }
}

/** 成绩、学业进度、付款码、反馈、下载管理等剩下的路由；其余显示「没搬过来」。 */
@Composable
private fun WebMiscPage(
    route: AppRoute,
    client: HttpClient,
    mode: ApiMode,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (WebTarget) -> Unit,
) {
    when (route) {
        AppRoute.JwappScore -> if (demo == null && mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appScoreTitle)
        } else {
            // 移动教务粗分 + 教务精确成绩两份拼；后者拿不到时只出前一份。未评教名单不调
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    val scoreSource = if (demo == null) remember(client, mode) { CampusJwappScoreApi(client, API_BASE, mode) } else null
                    JwappScoreScreen(
                        source = demo?.student?.scores ?: scoreSource,
                        onBack = back,
                        // 成绩单只有本科生的流程，而「是不是本科生」要身份才知道（本端没有那条链）
                        // ⇒ 不画那个入口（成绩单在首页宫格里本来就有入口，见 WebSupport）。
                        onOpenTranscript = null,
                        // 第二、三条上游在**教务**那一站：同一个实例把两个端口都实现了
                        // （与 `:data` 的 `AppJwappScoreSource` 同一条分工）。
                        jwxt = if (demo != null) remember(demo) { DemoScoreSupplement(demo.student) } else scoreSource,
                        sampleReport = demo != null,
                        // 落盘缓存不传：浏览器这边没有 `DataCache` 的等价物（不假装有首屏秒开）
                        cache = null,
                    )
                }
            }
        }

        AppRoute.DegreeProgress -> if (demo != null) {
            com.xjtu.toolbox.degree.DegreeScreen(source = demo.degree, onBack = back)
        } else if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appDegreeTitle)
        } else {
            val degreeSource = remember(client, mode) { com.xjtu.toolbox.core.net.CampusDegreeApi(client, API_BASE, mode) }
            com.xjtu.toolbox.degree.DegreeScreen(source = degreeSource, onBack = back)
        }

        AppRoute.Iclassface -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appIclassfaceTitle)
        } else {
            // 时间是服务端时区的墙上时间（上游原文），不做时区转换
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    IclassfaceScreen(
                        source = remember(client, mode) { CampusIclassfaceApi(client, API_BASE, mode) },
                        onBack = back,
                    )
                }
            }
        }

        AppRoute.PaymentCode -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appPaymentCodeTitle)
        } else {
            // ⚠️ 能付钱的东西：`--host 0.0.0.0` 部署要先解决鉴权（用 --https 或反代）
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    PaymentCodeScreen(
                        source = remember(client, mode) { CampusPayApi(client, API_BASE, mode) },
                        // 勾选的落盘存储：与 Android 同一个存储名、同一批键（wasm 上是 localStorage）。
                        // 上游那一份勾选走 `POST /api/pay/vouchers/select`；本机这一份就是它。
                        // 按账号分开存（#1027）：全局一份会在切号后把上一个人的勾选同步到新账号
                        selections = remember(com.xjtu.toolbox.account.AccountContext.safeSuffix()) {
                            PaymentSelectionStore(keyValueStore("payment_code" + com.xjtu.toolbox.account.AccountContext.safeSuffix()))
                        },
                        // 这一屏在 `:app` 是个弹窗，"关掉"就是退出；本端的等价物是回日程（与其它屏的返回同一条）。
                        onDismiss = back,
                    )
                }
            }
        }

        // 匹配交友：共享屏 + `WebMatchHost`，只读本机缓存；扫码走 `WebMatchScanner`。
        AppRoute.Match -> MatchScreen(
            host = remember { WebMatchHost() },
            onBack = back,
            scanner = remember { WebMatchScanner() },
        )

        AppRoute.WebVpnConverter -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appWebvpnTitle)
        } else {
            // 转换在服务端算（浏览器只在安全上下文里有 crypto.subtle）；「用 WebVPN 打开」要过网关自己的登录页
            Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    WebVpnConverterScreen(
                        codec = remember(client, mode) { CampusWebVpnApi(client, API_BASE, mode) },
                        onOpenWithWebVpn = { openInNewTab(it) },
                        onBack = back,
                        onOpenApply = { openInNewTab(com.xjtu.toolbox.webvpn.WebVpnDenied.APPLY_URL) },
                    )
                }
            }
        }

        // 反馈凭据在 serve 进程（FEEDBACK_* 环境变量），campus-api 形态没有这一屏
        AppRoute.Zyxf -> {
            val strings = WebStrings.current
            WebUnavailableScreen(title = strings.appZyxfTitle, why = strings.appZyxfWhy) {
                PillButton(strings.appZyxfOpen, onClick = { openInNewTab("https://zyxf.top") })
            }
        }
        AppRoute.Feedback -> if (mode != ApiMode.SERVE && demo != null) {
            val strings = WebStrings.current
            WebUnavailableScreen(title = strings.appFeedbackTitle, why = strings.appFeedbackWhy) {
                PillButton(strings.appFeedbackOpen, onClick = { openInNewTab("https://github.com/xjtu-dzhz/dzhz/discussions") })
            }
        } else if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appFeedbackTitle)
        } else {
            Column(Modifier.fillMaxSize()) {
                WebGapNote(WebStrings.current.appFeedbackGapNote)
                Box(Modifier.weight(1f)) {
                    FeedbackScreen(
                        source = remember(client, mode) { CampusFeedbackApi(client, API_BASE, mode) },
                        store = if (demo != null) com.xjtu.toolbox.feedback.FeedbackStore.demo else com.xjtu.toolbox.feedback.FeedbackStore,
                        onOpenUrl = { openInNewTab(it) },
                        onBack = back,
                        onOpenCommunity = if (demo == null) ({ onNavigate(WebTarget.App(AppRoute.Community)) }) else null,
                    )
                }
            }
        }

        // 下载管理：屏是 `:core` 那份 `DownloadManagerScreen`，宿主走 `/api/downloads`
        // —— 队列 / 进度 / 落盘都真的发生在**运行 serve 那台机器**上（会议 #9 = 丙「做法①」）。
        // 三处如实差异（见 `WebDownloadsHost` 的 KDoc）：没有推送（轮询）、目录那一格要等第一次列表、
        // **不画播放按钮**（文件在那台机器上，浏览器打不开它 ⇒ 传 `onPlayTask = null`）。
        is AppRoute.DownloadManager -> if (mode != ApiMode.SERVE) {
            WebServeOnlyScreen(title = WebStrings.current.appDownloadManagerTitle)
        } else {
            val host = remember(client, mode) {
                WebDownloadsHost(ServeDownloadsApi(client, API_BASE, mode))
            }
            DownloadManagerScreen(
                host = host,
                onBack = back,
                dirInfo = host.dirInfo,
                // 文件那一组不画：浏览器没有「本机下载目录」这一回事（那边是 serve 那台机器的）
                files = null,
            )
        }

        // 兜底：清单说能开却没有分支 ⇒ 本端 bug，画指名道姓的页；其余路由显示「没搬过来」。
        else -> if (WebSupport.isOpenable(route)) WebSupportMismatchScreen(route, onNavigate)
        else NotPortedScreen(onNavigate)
    }
}

/** 思源学堂：serve 契约 `/api/lms*`。 */
@Composable
private fun WebLmsPage(
    route: AppRoute.Lms,
    client: HttpClient,
    mode: ApiMode,
    demo: DemoScheduleHost?,
    back: () -> Unit,
) {
    if (demo != null) {
        LmsScreen(
            source = demo.lms, initialCourseId = route.courseId, initialActivityId = route.activityId,
            initialBulletinId = route.bulletinId, initialMessages = route.messages, onBack = back,
        )
    } else if (mode != ApiMode.SERVE) {
        WebServeOnlyScreen(title = WebStrings.current.appLmsTitle)
    } else {
        val hintPrefs = remember { keyValueStore("feature_hints") }
        // 契约不投影教师姓名、附件地址、回放地址与提交记录；详情正文按纯文本近似显示
        Column(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f)) {
                LmsScreen(
                    source = remember(client, mode) { CampusLmsApi(client, API_BASE, mode) },
                    onBack = back,
                    // 深链 `?route=lms?courseId=` 带的课程：一到课程列表就直接翻到那门课的活动页
                    initialCourseId = route.courseId,
                    initialActivityId = route.activityId,
                    initialBulletinId = route.bulletinId,
                    initialMessages = route.messages,
                    // 课表缓存那一格不传（null = 不缓存，取数照常）：浏览器里的 localStorage 与
                    // `LmsCacheStore` 的语义对不上，本端不假装有一份首屏秒开。
                    cacheStore = null,
                    // 「功能说明」弹过了没：与 App 同一个 pref 文件、同一个键（本端存 localStorage）
                    showFirstUseHint = !hintPrefs.getBoolean("lms_hint_shown", false),
                    onFirstUseHintRead = { hintPrefs.putBoolean("lms_hint_shown", true) },
                    // 播放器槽位不传：serve 形态下回放/直播的地址不投影 ⇒ 屏上没有可点的播放动作，
                    // 那条「本端没有播放器」的说明页也走不到（地址不在，那一档不出现）。
                    videoPlayer = null,
                    // 「去提交作业」：学堂官方 h5 提交页，同标签页打开（浏览器里有统一认证会话就直通，
                    // 没有就在那一页按统一认证登一次 —— 与「等一个平台」的取舍一致）。
                    onOpenUrl = { url -> navigateSameTab(url) },
                )
            }
        }
    }
}

/** 网页版还没有的那一屏。 */
@Composable
private fun NotPortedScreen(onNavigate: (WebTarget) -> Unit) {
    val strings = WebStrings.current
    WebUnavailableScreen(title = strings.appNotPortedTitle, why = strings.appNotPortedWhy) {
        PillButton(
            text = strings.appBack,
            onClick = { onNavigate(WebTarget.App(AppRoute.Schedule)) },
            primary = true,
        )
    }
}
