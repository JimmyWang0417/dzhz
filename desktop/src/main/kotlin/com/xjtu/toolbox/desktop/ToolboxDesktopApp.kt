package com.xjtu.toolbox.desktop

import io.github.dzhz.ui.theme.TextSizes
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.glass.glassBarSupported
import com.xjtu.toolbox.ui.show
import com.xjtu.toolbox.settings.SettingsStore
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentConfig
import com.xjtu.toolbox.agent.AgentHost
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.LocalAgentPanel
import com.xjtu.toolbox.agent.PidaiHero
import com.xjtu.toolbox.agent.PokeWhisper
import com.xjtu.toolbox.agent.agentWelcomePlainHero
import com.xjtu.toolbox.agent.feedPidaiTouch
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiryHandler
import com.xjtu.toolbox.auth.AutoReopenGuard
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.main.StayOnAuthExpiry
import com.xjtu.toolbox.auth.LoginScreen
import com.xjtu.toolbox.demo.*
import com.xjtu.toolbox.auth.MfaCodeDialog
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinLaunchDialog
import com.xjtu.toolbox.bulletin.NoticeDetailScreen
import com.xjtu.toolbox.calendar.SchoolCalendarApi
import com.xjtu.toolbox.card.AppCampusCardSource
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.emptyroom.AppEmptyRoomSource
import com.xjtu.toolbox.emptyroom.EmptyRoomScreen
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.faculty.FacultyApiSource
import com.xjtu.toolbox.feedback.AppFeedbackSource
import com.xjtu.toolbox.feedback.FeedbackScreen
import com.xjtu.toolbox.faculty.FacultyScreen
import com.xjtu.toolbox.fitness.FitnessApi
import com.xjtu.toolbox.fitness.FitnessScreen
import com.xjtu.toolbox.judge.GraduateJudgeSource
import com.xjtu.toolbox.judge.GraduateQuestionnaire
import com.xjtu.toolbox.judge.JudgeListScreen
import com.xjtu.toolbox.judge.JudgeViewModel
import com.xjtu.toolbox.judge.QmsJudgeSource
import com.xjtu.toolbox.judge.QmsQuestionnaire
import com.xjtu.toolbox.game.GamesScreen
import com.xjtu.toolbox.game.blocks.BlocksScreen
import com.xjtu.toolbox.game.g2048.Gpa2048Screen
import com.xjtu.toolbox.game.go.GoScreen
import com.xjtu.toolbox.game.gomoku.GomokuScreen
import com.xjtu.toolbox.game.hop.HopScreen
import com.xjtu.toolbox.shell.ProvideBottomPadding
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityScreen
import com.xjtu.toolbox.schedule.AppSchoolCourseSource
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.schedule.SchoolCourseScreen
import com.xjtu.toolbox.game.xiangqi.XiangqiScreen
import com.xjtu.toolbox.inbox.AppInboxSource
import com.xjtu.toolbox.inbox.InboxScreen
import com.xjtu.toolbox.jiaocai.AppJiaocaiSource
import com.xjtu.toolbox.jiaocai.TextbookScreen
import com.xjtu.toolbox.desktop.jiaocai.DesktopJiaocaiTermTextbooks
import com.xjtu.toolbox.jiaocai1.StoreJiaocai1Cache
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.jiaocai1.AppJiaocai1Source
import com.xjtu.toolbox.jiaocai1.Jiaocai1LibraryScreen
import com.xjtu.toolbox.jiaocai1.Jiaocai1PageImages
import com.xjtu.toolbox.jiaocai1.Jiaocai1ReaderScreen
import com.xjtu.toolbox.jiaocai1.Jiaocai1ViewModel
import com.xjtu.toolbox.desktop.jiaocai1.DesktopJiaocai1ShelfStore
import com.xjtu.toolbox.desktop.jiaocai1.desktopCacheRoot
import com.xjtu.toolbox.social.MatchScreen
import com.xjtu.toolbox.coupon.CouponApi
import com.xjtu.toolbox.coupon.CouponScreen
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.LmsDueCollector
import com.xjtu.toolbox.lms.requeryForUser
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.desktop.lms.DesktopLmsSaver
import com.xjtu.toolbox.desktop.media.DesktopDownloadedFilesHost
import com.xjtu.toolbox.desktop.media.DesktopDownloads
import com.xjtu.toolbox.desktop.media.DesktopVideoPlayerHost
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.jwapp.AppJwappScoreSource
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.iclassface.AppIclassfaceSource
import com.xjtu.toolbox.iclassface.IclassfaceScreen
import com.xjtu.toolbox.community.CommunityRepo
import com.xjtu.toolbox.community.CommunityScreen
import com.xjtu.toolbox.community.GithubNetwork
import com.xjtu.toolbox.community.GithubOAuthDeviceAuthRepository
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.attendance.AppAttendanceSource
import com.xjtu.toolbox.attendance.AttendanceScreen
import com.xjtu.toolbox.dzpz.TranscriptApi
import com.xjtu.toolbox.dzpz.TranscriptScreen
import com.xjtu.toolbox.desktop.dzpz.DesktopTranscriptSaver
import com.xjtu.toolbox.pay.PaymentCodeApi
import com.xjtu.toolbox.pay.PaymentCodeScreen
import com.xjtu.toolbox.pay.PaymentSelectionStore
import com.xjtu.toolbox.platform.secureKeyValueStore
import com.xjtu.toolbox.settings.SettingsScreen
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellPidaiAccessory
import com.xjtu.toolbox.shell.ShellPidaiBarBubble
import com.xjtu.toolbox.shell.ShellPidaiHost
import com.xjtu.toolbox.shell.ShellPidaiSideBubble
import com.xjtu.toolbox.agent.AgentSettingsStandalone
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.shell.ShellPidaiReminderSection
import com.xjtu.toolbox.shell.ShellPidaiSettings
import com.xjtu.toolbox.shell.ShellProactiveLoop
import com.xjtu.toolbox.shell.ShellProactiveSource
import com.xjtu.toolbox.shell.rememberShellPidaiStage
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.glass.LocalContainerTopInset
import com.xjtu.toolbox.shell.ShellPageHost
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.calculateIsWideLayout
import io.github.dzhz.ui.glass.GlassWindow
import io.github.dzhz.ui.theme.ThemeReveal
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import com.xjtu.toolbox.library.LibraryScreen
import com.xjtu.toolbox.account.AccountManagerScreen
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.notification.AppNoticeSource
import com.xjtu.toolbox.notification.NotificationScreen
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.desktop.venue.DesktopSlideCaptchaHost
import com.xjtu.toolbox.venue.AppVenueSource
import com.xjtu.toolbox.venue.VenueScreen
import com.xjtu.toolbox.yellowpage.YellowPageApi
import com.xjtu.toolbox.yellowpage.YellowPageScreen
import com.xjtu.toolbox.webvpn.WebVpnConverterScreen
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.desktop.l10n.DesktopStrings
import com.xjtu.toolbox.platform.BriefMessages
import com.xjtu.toolbox.ui.l10n.CommonStrings

/** 桌面外壳（窗口模式）。 */
@Composable
internal fun ToolboxDesktopApp(
    auth: DesktopAuth,
    // 开场那一页 = 设置里那格「默认启动 Tab」（映射见 [desktopStartTarget]）
    initialTarget: DesktopTarget = desktopStartTarget(
        desktopSettings.defaultTab,
        desktopTabs(desktopSettings.bottomBar, AccountContext.activeAccountType),
    ),
    /** 公告取数那一枪（[DesktopBulletins.fetch]）。 */
    bulletinFetch: suspend (String) -> BulletinApi.FetchResult? = { BulletinApi.fetch(it) },
    /** 小岱的宿主面（`:feature:agent` 的 [AgentHost]）。 */
    agentHost: AgentHost? = null,
    /**
     * 单实例锁没抢到时的原因（见 `:shared:model` 的 `InstanceLock`）：非 `null` 就在顶上映一条横幅，
     * 如实说明这一端只读。`null` = 本进程就是写者（正常那一档）。
     */
    readOnlyReason: String? = null,
    /**
     * 激活通道送来的深链目标（点系统通知、或命令行带 `xjtu://…`）：非 `null` 就跳到那一屏，
     * 处理完调用 [onActivationConsumed]。登录页期间先记着，登录成功后自动补跳。
     */
    activationRoute: AppRoute? = null,
    onActivationConsumed: () -> Unit = {},
) {
    val options = remember { LocalDemoAccountSettings() }
    val demo = remember(options.demo) { if (options.demo) DemoScheduleHost() else null }
    val account = if (demo != null) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else auth.activeAccountId
    val realAccounts = rememberDesktopAccounts(auth)
    val accounts = remember(options, realAccounts) { options.accounts(realAccounts) }
    val audience = if (demo == null) AccountContext.activeAccountType else AccountType.UNDERGRADUATE
    val agentEnabled = desktopSettings.agentEnabled
    val agentTarget = DesktopTarget.App(AppRoute.Agent)
    val start = (if (demo == null) initialTarget else desktopDemoStartTarget(audience))
        .takeUnless { !agentEnabled && it == agentTarget } ?: DesktopTarget.App(AppRoute.Main)
    var target by remember(account) { mutableStateOf(start) }
    var backTarget: DesktopTarget by remember(account) { mutableStateOf(DesktopTarget.App(AppRoute.Main)) }
    val scope = rememberCoroutineScope()

    fun navigate(destination: DesktopTarget, returnTo: DesktopTarget = backTarget) {
        if (options.demo != (demo != null)) return
        if (destination == agentTarget && !desktopSettings.agentEnabled) return
        if (demo != null && destination is DesktopTarget.App &&
            !destination.route.isAvailableInDemo() &&
            !destination.route.isDesktopPluginRoute()
        ) {
            com.xjtu.toolbox.platform.showBriefMessage(DEMO_UNAVAILABLE)
            return
        }
        target = destination
        backTarget = returnTo
    }
    LaunchedEffect(activationRoute, auth.loggedIn, demo, auth.identityChanging) {
        val route = activationRoute ?: return@LaunchedEffect
        if (demo == null && (!auth.loggedIn || auth.identityChanging)) return@LaunchedEffect
        navigate(DesktopTarget.App(route))
        onActivationConsumed()
    }

    // 小岱的宿主面：进程内一份（与 `:app` 把小岱挂在导航项上同位 —— 切页不丢会话）。
    LaunchedEffect(agentEnabled) {
        if (!agentEnabled) {
            if (target == agentTarget) target = DesktopTarget.App(AppRoute.Main)
            if (backTarget == agentTarget) backTarget = DesktopTarget.App(AppRoute.Main)
        }
    }
    val agent = if (demo == null) agentHost ?: remember(auth) { DesktopAgentHost(auth) }
    else remember(auth, demo) { DesktopAgentHost(auth, demo = demo, current = { options.demo }) }


    val bulletins = remember { DesktopBulletins(scope, fetch = bulletinFetch) }
    LaunchedEffect(bulletins, demo) { if (demo == null) bulletins.check() }

    var appearanceTick by remember { mutableIntStateOf(0) }
    // 小岱改了设置（深色、底栏……）：外壳照设置页同一条路重读
    val darkModeOverride = remember(appearanceTick) { desktopSettings.darkMode }
    SideEffect {
        (agent as? DesktopAgentHost)?.onSettingsChanged = {
            ThemeReveal.change(fromTouch = false, animate = desktopSettings.darkMode != darkModeOverride) { appearanceTick++ }
        }
    }
    val dynamicColor = remember(appearanceTick) { desktopSettings.dynamicColor }

    val customColorHex = remember(appearanceTick) { desktopSettings.themeSeedHex(dark = false) }
    val customDarkColorHex = remember(appearanceTick) { desktopSettings.themeSeedHex(dark = true) }
    XJTUToolBoxTheme(
        useHomeWallpaperSeed = true,
        darkModeOverride = darkModeOverride,
        dynamicColor = dynamicColor,
        customColorHex = customColorHex,
        customDarkColorHex = customDarkColorHex,
    ) {
    GlassWindow(glass = glassBarSupported, reducedEffects = remember(appearanceTick) { desktopSettings.reducedEffects }) {

    // 共享屏的 showBriefMessage 在桌面落到这里（没挂时只打到标准输出，用户看不到）
    val banner = remember { io.github.dzhz.ui.overlay.BannerState() }
    // 撤销条要落在浮着的底栏上方；登录页没有底栏，页面离开时清零
    val messageClearance = remember { mutableStateOf(0.dp) }
    DisposableEffect(banner) {
        BriefMessages.sink = { brief -> scope.launch { banner.show(brief) } }
        onDispose { BriefMessages.sink = null }
    }
    var eulaAccepted by remember { mutableStateOf(desktopSettings.eulaAccepted) }
    val guestRoute = remember(auth, demo, auth.loggedIn) { mutableStateOf<AppRoute?>(null) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize()) {
        // 只读横幅：锁被别人拿走了就在最上面说一句（不遮不盖，也不假装写得了）
        readOnlyReason?.let { DesktopReadOnlyBar(it) }

    // 冷启动：有落盘凭据就直接进主界面（幂等，重复组合无害）
    LaunchedEffect(auth, demo) { if (demo == null) auth.restore() }

    if (!eulaAccepted) {
        EulaScreen(onAccept = {
            desktopSettings.eulaAccepted = true
            eulaAccepted = true
        })
    } else if (demo == null && auth.identityChanging) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { io.github.dzhz.ui.feedback.ThemedLoader() }
    } else if (demo == null && !auth.loggedIn) {
        DesktopGuestContent(auth, options, accounts, guestRoute) { appearanceTick++ }
    // 站点对象跟着会话走：同一个账号重新接回会话（删除没删成）时，页面也要换成新的那批
    } else AccountPageScope(account to com.xjtu.toolbox.account.AccountContext.switchEpoch, demo != null) {
        DesktopMainShell(auth, options, demo, audience, appearanceTick, target, backTarget,
            bulletins, agent, messageClearance, { appearanceTick++ }, ::navigate, { target = it })
    }

    if (demo == null) DesktopSessionDialogs(auth, bulletins)
    }
    io.github.dzhz.ui.overlay.BannerHost(banner, bottomPadding = messageClearance.value + 24.dp)
    }
}
}
}


private fun desktopDemoStartTarget(audience: AccountType): DesktopTarget =
    desktopStartTarget(desktopSettings.defaultTab, desktopTabs(desktopSettings.bottomBar, audience))
        .takeIf { it !is DesktopTarget.App || it.route.isAvailableInDemo() } ?: DesktopTarget.App(AppRoute.Main)

@Composable
private fun DesktopSessionDialogs(auth: DesktopAuth, bulletins: DesktopBulletins) {
    // 登录页与主界面都要挂：登录本身就可能要短信二验
    DesktopMfaDialog(auth)

    // 小游戏排行榜的弹窗（榜单、改名），同 MFA 一样挂在壳上；上榜询问由各游戏页自己挂
    com.xjtu.toolbox.game.board.LeaderboardHost()

    // 冷启动公告挂在壳上（登录页与主界面都要能弹）；⚠️ 它是独立 AWT 窗口，离屏证据图里画不到。
    bulletins.launchBulletin?.let { bulletin ->
        BulletinLaunchDialog(
            bulletin = bulletin,
            show = bulletins.showLaunchDialog,
            onDismiss = { bulletins.dismissDialog(bulletin) },
            onPrimary = { bulletins.confirmDialog(bulletin) },
            onSubmitPoll = { bulletins.submitPoll(bulletin, it) },
        )
    }
}

@Composable
private fun DesktopMainShell(
    auth: DesktopAuth,
    options: DemoAccountSettings,
    demo: DemoScheduleHost?,
    audience: AccountType,
    appearanceTick: Int,
    target: DesktopTarget,
    backTarget: DesktopTarget,
    bulletins: DesktopBulletins,
    agent: AgentHost,
    messageClearance: MutableState<Dp>,
    onAppearanceChanged: () -> Unit,
    navigate: (DesktopTarget, DesktopTarget) -> Unit,
    setTarget: (DesktopTarget) -> Unit,
) {
    val reopenExpired = rememberDesktopAuthExpiry(auth) { setTarget(DesktopTarget.App(it)) }
    val authExpiry = remember(auth, reopenExpired) { DesktopAuthExpiry(auth, reopenExpired) }

    // 共享壳（`:core` 的 AppShell）：底栏 / 侧栏 / 当前页那一层 / 形态学全在它里面，
    // 与 `:app` 是同一份代码。这一端只交三样：五格、当前页、以及「留下谁」那一档。
    val agentEnabled = desktopSettings.agentEnabled
    val tabs = remember(appearanceTick, audience, agentEnabled) {
        desktopTabs(desktopSettings.bottomBar, audience, agentEnabled)
    }
    val navState = desktopNavState(tabs, target, backTarget) { navigate(it, DesktopTarget.App(AppRoute.Main)) }
    // 窗口形状喂给共享壳（`:app` 那边由 `AppNavigation` 算好往下提供）：窗口够宽时底栏换侧栏，
    // 判据就是 `:core` 那条 `calculateIsWideLayout` —— 与 Android 在宽屏 / 折叠屏上同一套。
    val wideLayout = calculateIsWideLayout()
    CompositionLocalProvider(
        LocalIsWideLayout provides wideLayout,
        LocalAuthExpiry provides authExpiry,
        com.xjtu.toolbox.nav.LocalOpenAgentSettings provides {
                // 小岱卡未配置提示的跳转（#728）：先挂上「进设置页」的请求，再切到小岱格
                com.xjtu.toolbox.nav.AgentSettingsRequest.request()
                navigate(DesktopTarget.App(AppRoute.Agent), backTarget)
        },
    ) {
        val account = AccountContext.activeAccountId
        val source = remember(auth, account) { ShellProactiveSource(DesktopScheduleHost(auth), account) }
        val pidai = if (agentEnabled) rememberShellPidaiStage(navState, source) else null
        val openRoute: (AppRoute) -> Unit = { navigate(DesktopTarget.App(it), backTarget) }
        if (pidai != null && demo == null) ShellProactiveLoop(pidai, navState, source, account)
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
            // 这一端的导航模型是**路由表**⇒ 只画当前这一页，
            // 不做「进过的 tab 常驻」（那是 `:app` 五格的形态，见 ShellPageHost）。
            pageHost = ShellPageHost.CURRENT_ONLY,
                // 真读设置里的界面风格（与 `:app` 同一个键）：不宽屏时是玻璃胶囊底栏，选「经典」就是今天这一套
                glassStyle = glassBarSupported,
                sideOnRight = remember(appearanceTick) { SettingsStore().wideNavigationOnRight },
            // 没有系统栏、没有刘海：窗口 chrome 全是 0（壳那边于是只剩底栏本体）
            bottomInset = 0.dp,
            contentWindowInsets = WindowInsets(0),
            page = { opened, insets ->
                DisposableEffect(insets.messageClearance) {
                    messageClearance.value = insets.messageClearance
                    onDispose { messageClearance.value = 0.dp }
                }
                DesktopShellPage(
                    destination = opened.target.toDesktop(),
                    insets = insets,
                    auth = auth,
                    options = options,
                    demo = demo,
                    bulletins = bulletins,
                    agent = agent,
                    onAppearanceChanged = onAppearanceChanged,
                    onBack = { setTarget(backTarget) },
                    onNavigate = { navigate(it, backTarget) },
                    onProfileNavigate = { navigate(DesktopTarget.App(it), DesktopTarget.Profile) },
                )
            },
        )
        if (pidai != null) ShellPidaiHost(pidai, navState, demo != null, open = openRoute) { open ->
            DesktopAgentScreen(agent, demo != null, bottomPadding = 0.dp) { (it as? DesktopTarget.App)?.let { to -> open(to.route) } }
        }
        }
    }
}

/** 退回重开照 [reopen]；页面要求留在原地时，清掉站点登录再登一次。 */
private class DesktopAuthExpiry(private val auth: DesktopAuth, reopen: AuthExpiryHandler) : AuthExpiryHandler by reopen {
    override suspend fun relogin(route: AppRoute): Boolean {
        val site = route.loginType?.siteKey() ?: return false
        auth.sessionManager.getSiteOrNull(site)?.invalidateLogin()
        return try {
            auth.ensureSession(site)
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }
}

@Composable
private fun DesktopShellPage(
    destination: DesktopTarget?,
    insets: ShellPageInsets,
    auth: DesktopAuth,
    options: DemoAccountSettings,
    demo: DemoScheduleHost?,
    bulletins: DesktopBulletins,
    agent: AgentHost,
    onAppearanceChanged: () -> Unit,
    onBack: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
    onProfileNavigate: (AppRoute) -> Unit,
) {
    when (destination) {
        is DesktopTarget.App -> insets.ProvideBottomPadding(destination.route) {
            val route = destination.route
            val content: @Composable () -> Unit = {
                DesktopPage(
                    auth = auth,
                    options = options,
                    demo = demo,
                    route = route,
                    bulletins = bulletins,
                    agentHost = agent,
                    insets = insets,
                    onAppearanceChanged = onAppearanceChanged,
                    onBack = onBack,
                    onNavigate = onNavigate,
                )
            }
            // 进了页面才失效的，留在原地重登，规则与手机同一份
            if (demo != null || route.loginType == null) content()
            else StayOnAuthExpiry(route, outlivesPage = true, content = content)
        }
        DesktopTarget.Profile -> DesktopProfileScreen(
            auth = auth,
            demo = demo?.student,
            bottomPadding = insets.bottomBarReserve,
            onNavigate = onProfileNavigate,
            onLogout = {
                if (demo == null) auth.accountTransactionScope.launch { auth.logout() }
                else if (!options.leave()) com.xjtu.toolbox.platform.showFailure(DesktopStrings.current.saveFailedRetry)
            },
        )
        null -> Unit
    }
}

@Composable
private fun rememberDesktopAuthExpiry(auth: DesktopAuth, reopen: (AppRoute) -> Unit): AuthExpiryHandler {
    // 页面判定登录失效：作废该站点的登录、退回首页，再重新打开它（进门时 DesktopSiteGate 重登，
    // 要短信验证就弹 MFA）。同一页短时间内只自动重开一次，重登后仍失效就停在首页，规则见 AutoReopenGuard。
    var retryRoute by remember { mutableStateOf<AppRoute?>(null) }
    val guard = remember { AutoReopenGuard() }
    val authExpiry = remember(auth) {
        AuthExpiryHandler { route, onBack ->
            val decision = guard.decide(route.id, System.currentTimeMillis())
            // 同一次失效的其他请求：重开那边可能已经重登上了，不能再清一次登录
            if (decision != AutoReopenGuard.Decision.DUPLICATE) {
                route.loginType?.let { auth.sessionManager.getSiteOrNull(it.siteKey())?.invalidateLogin() }
            }
            onBack()
            if (decision == AutoReopenGuard.Decision.REOPEN) retryRoute = route
        }
    }
    LaunchedEffect(retryRoute) {
        val route = retryRoute ?: return@LaunchedEffect
        retryRoute = null
        // 先让首页落一帧：旧页面整个拆掉，重开时站点闸门与 ViewModel 才是新的
        withFrameNanos { }
        withFrameNanos { }
        reopen(route)
    }
    return authExpiry
}

@Composable
private fun DesktopGuestContent(
    auth: DesktopAuth,
    options: DemoAccountSettings,
    accounts: com.xjtu.toolbox.account.AccountsController,
    route: androidx.compose.runtime.MutableState<AppRoute?>,
    onAppearanceChanged: () -> Unit,
) {
    var guestSettingsFromAccounts by remember { mutableStateOf(false) }
    var guestRoute by route
    val scope = rememberCoroutineScope()
    val back = {
        guestRoute = if (guestRoute == AppRoute.Settings && guestSettingsFromAccounts) AppRoute.Accounts else null
    }
    when (guestRoute) {
        AppRoute.Settings -> SettingsScreen(desktopSettings,
            rememberGuestSettingsHost(
                "v${DesktopBuildConfig.VERSION_NAME} (desktop)",
                onAppearanceChanged,
                dataPrivacySection = { DesktopDataPrivacySection(allowCredentials = false, onRestored = onAppearanceChanged) },
            ).withDeveloperOptions(options), onBack = back)
        AppRoute.Accounts -> AccountManagerScreen(accounts, auth.activeAccountId,
            accountsRevision = options.added, onOpenSettings = { guestSettingsFromAccounts = true; guestRoute = AppRoute.Settings }, onBack = back)
        else -> {
            val strings = DesktopStrings.current
            LoginScreen(
                title = strings.appTitle,
                subtitle = strings.loginSubtitle,
                username = auth.username,
                onUsernameChange = { auth.username = it; auth.onLoginInputChanged() },
                password = auth.password,
                onPasswordChange = { auth.password = it; auth.onLoginInputChanged() },
                state = auth.loginState,
                onSubmit = { scope.launch { auth.login() } },
                accountType = auth.loginAccountType,
                onAccountTypeChange = { auth.loginAccountType = it },
                onOpenSettings = { guestSettingsFromAccounts = false; guestRoute = AppRoute.Settings },
                onOpenAccounts = { guestRoute = AppRoute.Accounts },
            )
        }
    }
}

/** 这一端真能画的路由（`:core` 里有屏 + 取数在 `:data`，两者缺一不可）。 */
internal val DESKTOP_SUPPORTED_ROUTES: List<Pair<AppRoute, String>>
    get() {
        val s = DesktopStrings.current
        return listOf(
            AppRoute.Main to s.routeMain,
            AppRoute.SchoolCalendar to s.routeSchoolCalendar,
            AppRoute.Library to s.routeLibrary,
            AppRoute.Fitness to s.routeFitness,
            AppRoute.SchoolCourse to s.routeSchoolCourse,

            AppRoute.Schedule to s.routeSchedule,
            AppRoute.Judge to s.routeJudge,
            AppRoute.CampusCard to s.routeCampusCard,
            AppRoute.EmptyRoom to s.routeEmptyRoom,
            AppRoute.Venue to s.routeVenue,
            AppRoute.Inbox to s.routeInbox,
            AppRoute.Notification to s.routeNotification,
            AppRoute.YellowPage to s.routeYellowPage,
            AppRoute.CampusBus to s.routeCampusBus,
            AppRoute.CampusMap() to s.routeCampusMap,
            AppRoute.Faculty to s.routeFaculty,
            AppRoute.Transcript to s.routeTranscript,
            AppRoute.Coupon to s.routeCoupon,

            AppRoute.DownloadManager() to s.routeDownloadManager,

            AppRoute.Attendance to s.routeAttendance,
            // `Lms` 是带 `courseId` 的 data class（其余多数是 data object）⇒ 这一栏要用**默认实例**
            // `AppRoute.Lms()`（`id` = "lms"，与 :app 服务表里那一条同一个 id）。
            AppRoute.Lms() to s.routeLms,

            // 三域的名字照 `:app` 服务表里的叫法（`AppServices.kt`）：「成绩」（jwapp）/
            // 「快速考勤流水」（iclassface） / 「社区」。桌面索引页上这一栏就是同名同 id。
            AppRoute.JwappScore to s.routeJwappScore,
            AppRoute.Iclassface to s.routeIclassface,
            AppRoute.Community to s.routeCommunity,
            AppRoute.Feedback to s.routeFeedback,

            AppRoute.Jiaocai to s.routeJiaocai,

            AppRoute.Jiaocai1 to s.routeJiaocai1,
            AppRoute.Games to s.routeGames,
            AppRoute.Game2048 to "GPA 2048",
            AppRoute.GameBlocks to s.routeGameBlocks,
            AppRoute.GameGomoku to s.routeGameGomoku,
            AppRoute.GameHop to s.routeGameHop,
            AppRoute.GameGo to s.routeGameGo,
            AppRoute.GameXiangqi to s.routeGameXiangqi,
            AppRoute.GameMerge to s.routeGameMerge,

            AppRoute.PaymentCode to s.routePaymentCode,

            AppRoute.WebVpnConverter to s.routeWebvpnConverter,
            com.xjtu.toolbox.home.AppServices.XJTU_LINKS to s.routeXjtuLinks,

            AppRoute.DegreeProgress to s.routeDegreeProgress,

            AppRoute.Settings to s.routeSettings,
            AppRoute.Tips to s.routeTips,
            AppRoute.SsActivity to s.routeSsActivity,
            AppRoute.TermReport to s.routeTermReport,
            AppRoute.Zyxf to s.routeZyxf,

            AppRoute.Accounts to s.routeAccounts,

            AppRoute.Agent to s.routeAgent,

            AppRoute.Match to s.routeMatch,
        )
    }

/** 一屏共享页。 */

/** 「进这一屏之前先把它的站点会话建起来」。 */
@Composable
private fun DesktopSiteGate(
    auth: DesktopAuth,
    siteKey: String,
    siteName: String,
    content: @Composable (SiteSession) -> Unit,
) {
    val site = auth.sessionManager.getSiteOrNull(siteKey)
    var attempt by remember(siteKey) { mutableIntStateOf(0) }
    var failure by remember(siteKey) { mutableStateOf<String?>(null) }
    var ready by remember(siteKey) { mutableStateOf(site?.hasLogin == true) }

    val strings = DesktopStrings.current
    LaunchedEffect(siteKey, attempt) {
        if (ready) return@LaunchedEffect
        failure = null
        ready = runCatching { auth.ensureSession(siteKey) }.fold(
            onSuccess = { true },
            onFailure = { failure = FriendlyError.of(it, strings.actionOpenSiteSession(siteName)); false },
        )
    }

    when {
        ready && site != null -> content(site)
        failure != null -> io.github.dzhz.ui.feedback.ErrorState(
            title = strings.siteLoginFailed(siteName), message = failure.orEmpty(), onRetry = { attempt++ }, modifier = Modifier.fillMaxSize(),
        )
        else -> io.github.dzhz.ui.feedback.LoadingState(strings.siteLoggingIn(siteName), Modifier.fillMaxSize())
    }
}

/** 一屏共享页 —— 见文件上方那段 KDoc（「每个屏只注入这一端能提供的东西」）。 */
@Composable
private fun DesktopPage(
    auth: DesktopAuth,
    options: DemoAccountSettings,
    demo: DemoScheduleHost?,
    route: AppRoute,
    /** 公告宿主面，供首页与小贴士历史通知使用。 */
    bulletins: DesktopBulletins,
    /** 小岱的宿主面（只有 `AppRoute.Agent` 用得上；外壳持有，切页不丢会话）。 */
    agentHost: AgentHost,
    /** 悬浮的玻璃底栏占掉多少，内容、输入框、底部操作条都要让开。 */
    insets: ShellPageInsets,
    /** 外观设置改完之后戳一下外壳（设置屏通过 `DesktopSettingsHost` 回调过来，见 `ToolboxDesktopApp`）。 */
    onAppearanceChanged: () -> Unit,
    onBack: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    val back = onBack
    when (route) {
        AppRoute.Main -> DesktopHomeScreen(
            auth = auth,
            demo = demo,
            bulletins = bulletins,
            bottomPadding = insets.bottomBarReserve,
            onNavigate = onNavigate,
        )

        AppRoute.Agent -> DesktopAgentScreen(agentHost, demo != null, insets.bottomBarReserve, onNavigate)
        AppRoute.Zyxf -> DesktopZyxfPage(auth, insets.bottomBarReserve)
        AppRoute.Schedule -> DesktopSchedulePage(auth, demo, insets.bottomBarReserve, back, onNavigate)
        // 设置：屏与手机同一份，这一端只给偏好存储与宿主槽位（声明真会照着办的行，见 DesktopSettingsHost）
        AppRoute.Settings -> SettingsScreen(
            store = desktopSettings,
            host = remember(demo) {
                val agentAppearance: @Composable () -> Unit = { PidaiAppearancePanel() }
                val agentReminders: @Composable () -> Unit = { ShellPidaiReminderSection() }
                DesktopSettingsHost(
                    notifyAppearanceChanged = onAppearanceChanged,
                    notifyNetworkModeChanged = { auth.detectAccessMode() },
                    agentModelPage = { title, close -> AgentSettingsStandalone(agentHost, title, close) },
                    agentAppearanceSection = agentAppearance.takeIf { demo == null },
                    agentReminderSection = agentReminders.takeIf { demo == null },
                    readFullName = auth::savedFullName,
                ).withDeveloperOptions(options).let { if (demo != null) it.withDemoCapabilities() else it }
            },
            onBack = back,
        )
        AppRoute.Accounts -> AccountManagerScreen(
            accountManager = options.accounts(rememberDesktopAccounts(auth)),
            accountsRevision = options.added,
            activeAccountId = if (demo == null) auth.activeAccountId else com.xjtu.toolbox.account.DEMO_ACCOUNT_ID,
            canAddAccount = demo == null,
            canManageRealAccounts = demo == null,
            onBack = back,
        )
        AppRoute.Tips -> DesktopTipsPage(demo, bulletins, back, onNavigate)
        else -> DesktopCampusPage(auth, demo, route, back, onNavigate)
    }
}

/** 桌面壳仅保留一级返回目标。历史详情留在小贴士页内，避免丢掉历史列表和原入口。 */
internal class DesktopTipsNavigation {
    var notice by mutableStateOf<AppRoute.NoticeDetail?>(null)
        private set

    fun open(route: AppRoute, navigate: (DesktopTarget) -> Unit) {
        if (route is AppRoute.NoticeDetail) notice = route else navigate(DesktopTarget.App(route))
    }

    fun closeNotice() {
        notice = null
    }
}

@Composable
private fun DesktopTipsPage(
    demo: DemoScheduleHost?,
    bulletins: DesktopBulletins,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    val navigation = remember(demo) { DesktopTipsNavigation() }
    val pages = rememberSaveableStateHolder()
    val notice = navigation.notice
    if (notice == null) {
        pages.SaveableStateProvider("tips") {
            com.xjtu.toolbox.tips.TipsScreen(
                onBack = back,
                history = if (demo == null) bulletins.history else null,
                onRoute = { navigation.open(it, onNavigate) },
                openableRouteIds = if (demo != null) demoTipRouteIds() else DESKTOP_OPENABLE_ROUTE_IDS,
            )
        }
    } else {
        io.github.dzhz.ui.platform.BackHandler(onBack = navigation::closeNotice)
        NoticeDetailScreen(
            notice = notice,
            onBack = navigation::closeNotice,
            onOpenUrl = { url -> desktopBrowserTarget(url)?.let { openInBrowser(it) } },
        )
    }
}

/** 校园服务类路由（日历、图书馆、课表、校园卡、场馆……）；认不得的交给下一组。 */
@Composable
private fun DesktopCampusPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    val strings = DesktopStrings.current
    when (route) {
        AppRoute.SchoolCalendar -> SchoolCalendarScreen(
            source = demo?.schoolCalendar ?: remember { SchoolCalendarApi() },
            onBack = back,
        )
        AppRoute.Faculty -> FacultyScreen(
            source = remember { FacultyApiSource() },
            onBack = back,
            onOpenUrl = { openInBrowser(it) },
        )
        AppRoute.YellowPage -> YellowPageScreen(
            api = remember { YellowPageApi(yellowPageClient) },
            onBack = back,
            errorText = { FriendlyError.of(it, strings.actionLoadYellowPage) },
        )
        is AppRoute.CampusMap -> com.xjtu.toolbox.campusmap.CampusMapScreen(initialPlace = route.place, onBack = back)
        AppRoute.CampusBus -> com.xjtu.toolbox.bus.BusScreen(
            source = if (demo != null) DemoBusSource
            else remember { com.xjtu.toolbox.bus.BusApi(yellowPageClient) },
            onBack = back,
        )
        // 与 `:app` 的 WithSite("library") 同位：先建会话再进屏；每次进门新建取数，ViewModel 跟着换新
        AppRoute.Library -> if (demo != null) {
            LibraryScreen(source = demo.library, onBack = back, demo = true)
        } else DesktopSiteGate(auth, DesktopAuth.LIBRARY_SITE_KEY, strings.siteLibrary) { site ->
            val hintPrefs = remember { keyValueStore("feature_hints") }
            LibraryScreen(
                source = remember(site) { auth.librarySource },
                onBack = back,
                reAuthenticate = { auth.reAuthenticate(DesktopAuth.LIBRARY_SITE_KEY) },
                showFirstUseHint = !hintPrefs.getBoolean("library_hint_shown", false),
                onFirstUseHintRead = { hintPrefs.putBoolean("library_hint_shown", true) },
            )
        }
        // 体测：v3 加密协议优先、失败退回 legacy PHP；会话进门时才建（体测会 502）。
        AppRoute.Fitness -> DesktopSiteGate(auth, DesktopAuth.FITNESS_SITE_KEY, strings.siteFitness) { site ->
            FitnessScreen(
                source = remember(site) { FitnessApi(site) },
                onBack = back,
            )
        }
        AppRoute.SchoolCourse -> DesktopSchoolCoursePage(auth, demo, back)

        AppRoute.Judge -> if (AccountContext.activeAccountType == AccountType.POSTGRADUATE) {
            val source = remember { GraduateJudgeSource(auth.sessionManager) }
            val vm: JudgeViewModel<GraduateQuestionnaire> =
                viewModel(key = "judge-postgraduate") { JudgeViewModel(source) }
            JudgeListScreen(strings.routeJudge, vm, back)
        } else {
            DesktopSiteGate(auth, DesktopAuth.QMS_SITE_KEY, strings.siteJudge) { site ->
                val source = remember(site) { QmsJudgeSource(site) }
                val vm: JudgeViewModel<QmsQuestionnaire> =
                    viewModel(key = "judge-qms") { JudgeViewModel(source) }
                JudgeListScreen(strings.routeJudge, vm, back)
            }
        }

        AppRoute.CampusCard -> DesktopCampusCardPage(auth, demo, back)

        AppRoute.PaymentCode -> DesktopSiteGate(auth, DesktopAuth.CAMPUS_CARD_SITE_KEY, strings.siteCampusCard) { site ->
            PaymentCodeScreen(
                source = remember(site) { PaymentCodeApi(site) },
                // 券是各人自己的，按账号分开存（与 Android 同一做法）：全局一份会在切号后把上一个人的勾选同步到新账号（#1027）
                selections = remember(com.xjtu.toolbox.account.AccountContext.safeSuffix()) {
                    PaymentSelectionStore(secureKeyValueStore("payment_code" + com.xjtu.toolbox.account.AccountContext.safeSuffix()))
                },
                onDismiss = back,
            )
        }

        AppRoute.EmptyRoom -> {
            val prefs = remember { keyValueStore("empty_room") }
            EmptyRoomScreen(
                source = demo?.emptyRooms ?: remember { AppEmptyRoomSource(auth.sessionManager) },
                // 身份证：与其余端一样传当前账号类型（研究生在屏上不提供直查教务那一档）
                accountType = AccountContext.activeAccountType,
                onBack = back,
                showCdnTip = demo == null && !prefs.getBoolean("empty_room_cdn_tip", false),
                onCdnTipRead = { prefs.putBoolean("empty_room_cdn_tip", true) },
            )
        }

        AppRoute.Venue -> DesktopSiteGate(auth, DesktopAuth.VENUE_SITE_KEY, strings.siteVenue) { site ->
            val hintPrefs = remember { keyValueStore("feature_hints") }
            VenueScreen(
                source = remember(site) { AppVenueSource(site, canBook = true) },
                onBack = back,
                onOpenBrowser = { url, then ->
                        // 见 `DesktopBrowser.kt` 的 `desktopBrowserTarget`：桌面收不到回调 ⇒ **只交第一跳**
                        //（url 是 OAuth 入口，then 是登录后那一站；直开 then 等于跳过登录）。两个都空时不替它编一个地址。
                        // `then` 只用来在屏上如实说明「跳不过去」（`DesktopBrowserScreen`）。
                        desktopBrowserTarget(url)?.let { openInBrowser(it) }
                },
                captchaHost = remember { DesktopSlideCaptchaHost },
                    // 桌面没有内置浏览器，支付交给系统浏览器，收不到回调。
                    payHint = strings.venuePayHint,
                showFirstUseHint = !hintPrefs.getBoolean("venue_hint_shown", false),
                onFirstUseHintRead = { hintPrefs.putBoolean("venue_hint_shown", true) },
            )
        }
        else -> DesktopAffairsPage(auth, demo, route, back, onNavigate)
    }
}

/** 消息、凭证、考勤、思源学堂、成绩这类路由；认不得的交给下一组。 */
@Composable
private fun DesktopAffairsPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    when (route) {
        AppRoute.Inbox -> DesktopInboxPage(auth, back, onNavigate)
        AppRoute.Notification -> NotificationScreen(
            source = remember { AppNoticeSource() },
            preferences = demo?.let { remember { keyValueStore("notification_sources_demo") } },
            onBack = back,
            onNavigate = { r ->
                when (r) {
                        is AppRoute.Browser -> desktopBrowserTarget(r.url)?.let { openInBrowser(it) }
                    else -> onNavigate(DesktopTarget.App(r))
                }
            },
        )
        AppRoute.Coupon -> DesktopSiteGate(auth, DesktopAuth.COUPON_SITE_KEY, DesktopStrings.current.siteCoupon) { site ->
            CouponScreen(
                source = remember(site) { CouponApi(site) },
                onBack = back,
            )
        }
        AppRoute.Transcript -> DesktopSiteGate(auth, DesktopAuth.DZPZ_SITE_KEY, DesktopStrings.current.siteTranscript) { site ->
            TranscriptScreen(
                source = remember(site) { TranscriptApi(site) },
                onBack = back,
                saveSink = DesktopTranscriptSaver,
            )
        }
        // #720：证明材料聚合页在 `:app`（安卓专属），桌面端暂无对应屏
        AppRoute.Certificates -> NotPortedScreen(onNavigate)
        // #857：学籍信息页在 `:app`（学工档案的系统锁屏验证是安卓专属），桌面端暂无对应屏
        AppRoute.StudentInfo -> NotPortedScreen(onNavigate)


        // 考勤：有自己的独立登录入口，会话进门时才建
        AppRoute.Attendance -> DesktopAttendancePage(auth, demo, back, onNavigate)

        is AppRoute.Lms -> DesktopLmsPage(auth, demo, route, back)

        AppRoute.JwappScore -> DesktopJwappScorePage(auth, demo, back, onNavigate)

        AppRoute.Iclassface -> DesktopSiteGate(auth, DesktopAuth.ICLASSFACE_SITE_KEY, DesktopStrings.current.siteIclassface) { site ->
            IclassfaceScreen(
                source = remember(site) { AppIclassfaceSource(site) },
                onBack = back,
            )
        }
        else -> DesktopCommunityPage(auth, demo, route, back, onNavigate)
    }
}

/** 社区、反馈、教材、下载管理这类路由；认不得的交给下一组。 */
@Composable
private fun DesktopCommunityPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    when (route) {
        // 社区：上游是 GitHub，不套 `DesktopSiteGate`；登录态存储名与键不能改。
        AppRoute.Community -> CommunityScreen(
            session = remember { SecureGithubSession.get() },
            deviceAuth = remember {
                GithubOAuthDeviceAuthRepository(GithubNetwork.client, CommunityRepo.CLIENT_ID)
            },
            onBack = back,
        )
        // 反馈：上游是自家反馈后端（api.dzhz.top/feedback），不套 `DesktopSiteGate`；地址置空时表单隐藏、只剩外链。
        AppRoute.Feedback -> FeedbackScreen(
            source = remember { AppFeedbackSource },
            store = if (demo != null) com.xjtu.toolbox.feedback.FeedbackStore.demo else com.xjtu.toolbox.feedback.FeedbackStore,
            onOpenUrl = { url -> if (url.isNotBlank()) openInBrowser(url) },
            onBack = back,
            onOpenCommunity = if (demo == null) ({ onNavigate(DesktopTarget.App(AppRoute.Community)) }) else null,
        )
        is AppRoute.CommunityPost -> CommunityScreen(
            session = remember { SecureGithubSession.get() },
            deviceAuth = remember {
                GithubOAuthDeviceAuthRepository(GithubNetwork.client, CommunityRepo.CLIENT_ID)
            },
            onBack = back,
            discussionNumber = route.number,
        )

        AppRoute.Jiaocai1 -> DesktopSiteGate(auth, DesktopAuth.JIAOCAI_SITE_KEY, DesktopStrings.current.siteJiaocai) { site ->
            val source = remember(site) { AppJiaocai1Source(site, desktopCacheRoot()) }
            val shelf = remember { DesktopJiaocai1ShelfStore() }
            val vm: Jiaocai1ViewModel = viewModel(key = "jiaocai1-library") {
                Jiaocai1ViewModel(source, shelf)
            }
            vm.bind()
            Jiaocai1LibraryScreen(
                vm = vm,
                images = remember(source) { Jiaocai1PageImages(source) },
                onBack = back,
                onOpenBook = { ssno, title ->
                    onNavigate(DesktopTarget.App(AppRoute.Jiaocai1Reader(ssno, title)))
                },
            )
        }
        AppRoute.Jiaocai -> DesktopJiaocaiPage(auth, demo, back, onNavigate)

        // 阅读器：同一个站点、同一个取数（页面字节与磁盘缓存都在 `AppJiaocai1Source` 里），
        // 解码与内存 LRU 在 `:feature:jiaocai` 的 `Jiaocai1PageImages`。书架那份存储与上面共用一个文件。
        is AppRoute.Jiaocai1Reader -> DesktopSiteGate(auth, DesktopAuth.JIAOCAI_SITE_KEY, DesktopStrings.current.siteJiaocai) { site ->
            Jiaocai1ReaderScreen(
                source = remember(site) { AppJiaocai1Source(site, desktopCacheRoot()) },
                shelfStore = remember { DesktopJiaocai1ShelfStore() },
                ssno = route.ssno,
                fallbackTitle = route.title,
                onBack = back,
            )
        }
        is AppRoute.DownloadManager -> DownloadManagerScreen(
            host = DesktopDownloads.manager,
            onBack = back,
            dirInfo = DesktopDownloads.dirInfo,
            // 文件那一组：桌面的「登记表」就是 ~/Downloads 这个目录本身（见那个 object 的 KDoc）
            files = DesktopDownloadedFilesHost,
            onPlayTask = { task -> DesktopDownloads.openDownloadedFile(task.filePath) },
            focusFileUri = route.focusFileUri,
        )
        else -> DesktopToolsPage(auth, demo, route, back, onNavigate)
    }
}

/** 游戏、网址转换、内置浏览器、匹配这类路由；认不得的交给下一组。 */
@Composable
private fun DesktopToolsPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    when (route) {
        AppRoute.Games -> GamesScreen(
            onBack = back,
            onNavigate = { onNavigate(DesktopTarget.App(it)) },
            // 桌面没有 BLE ⇒ 棋类那几行不显示「联机」，也不许诺一个点了会失败的模式
            supportsOnline = false,
            canOpen = { it.id in DESKTOP_OPENABLE_ROUTE_IDS },
        )
        AppRoute.Game2048 -> Gpa2048Screen(onBack = back)
        AppRoute.GameBlocks -> BlocksScreen(onBack = back)
        AppRoute.GameGomoku -> GomokuScreen(onBack = back)
        AppRoute.GameHop -> HopScreen(onBack = back)
        AppRoute.GameGo -> GoScreen(onBack = back)
        AppRoute.WebVpnConverter -> WebVpnConverterScreen(
            codec = WebVpnUtil,
            onBack = back,
            onOpenWithWebVpn = { url -> openInBrowser(url) },
            onOpenApply = { openInBrowser(com.xjtu.toolbox.webvpn.WebVpnDenied.APPLY_URL) },
        )

        is AppRoute.Browser -> DesktopBrowserScreen(
            url = route.url,
            then = route.then,
            codec = WebVpnUtil,
            onNavigate = onNavigate,
        )
        AppRoute.GameXiangqi -> XiangqiScreen(onBack = back)

        // 合成西交大：游戏页在本机回环服务里跑，显示在独立的浏览器窗口（见 DesktopMergeGame）
        AppRoute.GameMerge -> DesktopMergeGameScreen(onBack = back)

        // 匹配交友（`AppRoute.Match`，也是最后一条从「说明页」变真屏的路由）。
        //
        // 它一条请求都不发（KDoc：「全程离线……算契合度这一步在本机完成」）：把自己的档案压成一段码、
        // 把对方的码解回来，交集全从**本机已有的缓存**里算。本轮它按五步法搬进了共享层：
        // 算法与模型（`MatchProfile` / `MatchData` / `DiningHabit`）与屏都进了 `:core`，
        // deflate/inflate 与 URL-safe Base64 切成了 `:core` 的平台缝（Android/jvm 是原来那两份实现；
        // wasmJs 的 D12 ② 之后是 commonMain 里那两份纯 Kotlin 实现），扫码与相册那两条长在平台类型上的路
        // 收成了 `MatchScanner`。
        //
        // 这一端真交出来的是 [DesktopMatchHost]（课表族缓存 = 与「我的课表」「首页」同一份 0600 键值文件）
        // ⇒ **离线算交集这一件事在这一端是真算的**：自己的课表/考试从本端缓存来，对方的码用
        // `:core` 的算法解出来比。另外两维（学工档案 / 校园卡消费）在这一端**没有**（见那份 KDoc 的表），
        // 界面上照旧是禁用 + 写明原因，不拿空数据凑一维。
        //
        // `scanner = null`：桌面没有相机，也没有相册 ⇒ 那一档一个字都不画，屏上直说这一端只能粘
        // 文字码（那颗按钮真能用）。TODO：要么接一个桌面端的相机/截图取码面（`MatchScanner` 的第三份实现），
        // 要么把「选一张图」接到系统文件选择器 + `:core` 的图片缝上去 —— 两者都不在本轮。
        AppRoute.Match -> MatchScreen(
            host = remember(auth) { DesktopMatchHost(auth) },
            onBack = back,
            scanner = null,
            // 那两颗扫码按钮不画（桌面没有相机/相册），但"为什么没有"得说一句：
            // 否则用户会以为这一端坏了，或以为码只能手打。
            gapNote = DesktopStrings.current.matchDesktopGapNote,
        )
        else -> DesktopMiscPage(auth, demo, route, back, onNavigate)
    }
}

/** 学业进度、公告详情、智慧社区等剩下的路由；其余一律显示「没搬过来」。 */
@Composable
private fun DesktopMiscPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
    when (route) {
        // 学业进度：取数与课表缓存都是本机的，在修课程读日程屏写的那份缓存。
        AppRoute.DegreeProgress -> if (demo != null) {
            com.xjtu.toolbox.degree.DegreeScreen(source = demo.degree, onBack = back)
        } else DesktopSiteGate(auth, DesktopAuth.JWXT_SITE_KEY, DesktopStrings.current.siteJwxt) { _ ->
            val source = remember(auth) {
                com.xjtu.toolbox.degree.AppDegreeSource(auth.sessionManager) {
                    com.xjtu.toolbox.degree.degreeCurrentCourses(
                        auth.sessionManager,
                        DesktopScheduleHost(auth).cache(AccountContext.activeAccountId),
                    )
                }
            }
            com.xjtu.toolbox.degree.DegreeScreen(source = source, onBack = back)
        }
        // 首页公告条「查看详情」的落点（只有正文、没有链接的公告也靠它看）
        is AppRoute.NoticeDetail -> NoticeDetailScreen(
            notice = route,
            onBack = back,
            onOpenUrl = { url -> desktopBrowserTarget(url)?.let { openInBrowser(it) } },
        )
        // 扫一扫是 Android 顶栏的相机入口，桌面端没有这一屏。
        AppRoute.QrScan -> NotPortedScreen(onNavigate)
        AppRoute.FaceCheckIn -> HostUnavailableScreen(
            DesktopStrings.current.faceCheckInDesktopTitle,
            listOf(DesktopStrings.current.faceCheckInDesktopBody),
            onNavigate,
        )
        AppRoute.SsActivity -> DesktopSiteGate(auth, DesktopAuth.SS_SITE_KEY, DesktopStrings.current.siteSs) { site ->
            SsActivityScreen(
                source = remember(site) { SsActivityApi(site) },
                onBack = back,
                onOpenWeb = { url -> desktopBrowserTarget(url)?.let { openInBrowser(it) } },
            )
        }
        AppRoute.TermReport -> DesktopTermReportScreen(auth, back)

        // 官方服务的屏在 :feature:campus，本端没接：免密靠内置浏览器注入统一认证的 TGC，桌面端没有这一套。
        is AppRoute.OfficialServices -> NotPortedScreen(onNavigate)
        // 学校链接（#1056）是 Android 专属：域名接管靠清单声明与系统「打开支持的链接」，桌面端没有这一套。
        AppRoute.SchoolLinks -> NotPortedScreen(onNavigate)

        AppRoute.Plugins,
        is AppRoute.PluginDetail,
        is AppRoute.PluginTools,
        is AppRoute.PluginWeb,
        is AppRoute.Plugin -> DesktopPluginNavigation(route) { page ->
            DesktopPluginsPage(
                route = page,
                onBack = back,
                onNavigate = { onNavigate(DesktopTarget.App(it)) },
                onOpenUrl = { url -> desktopBrowserTarget(url)?.let { openInBrowser(it) } },
            )
        }

        // 其余路由显示「没搬过来」，不拿有数据的屏冒充。
        else -> NotPortedScreen(onNavigate)
    }
}

/** 五个插件路由共用这一层。进入详情时保留管理页状态，离开插件后释放。 */
@Composable
internal fun DesktopPluginNavigation(route: AppRoute, page: @Composable (AppRoute) -> Unit) {
    val pages = rememberSaveableStateHolder()
    if (route == AppRoute.Plugins) {
        pages.SaveableStateProvider(AppRoute.Plugins.id) { page(route) }
    } else {
        page(route)
    }
}

// 消息收纳：源自己 ensure 会话，不套 `DesktopSiteGate`；屏没有 VM，进门由外壳拉一轮（`isDue` 判 TTL）。
@Composable
private fun DesktopInboxPage(auth: DesktopAuth, back: () -> Unit, onNavigate: (DesktopTarget) -> Unit) {
    val source = remember {
        AppInboxSource(auth.sessionManager, requeryHomework = {
            AccountContext.activeAccountId?.let { LmsDueCollector.requeryForUser(it, auth.sessionManager) }
        })
    }
    // 收纳按账号分命名空间（`:app` 传的是登录账号）：桌面端就是登录时写进
    // `AccountContext.activeAccountId` 的那个，与 `InboxStore` 的默认读法是同一个。
    val account = AccountContext.activeAccountId?.takeIf { it.isNotBlank() }
    var failure by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(source) {
        failure = runCatching {
            if (source.isDue(account, System.currentTimeMillis())) source.refresh(account)
        }.exceptionOrNull()?.let { FriendlyError.of(it, DesktopStrings.current.actionRefreshInbox) }
    }
    Column(Modifier.fillMaxSize()) {
        failure?.let { msg ->
            Text(
                msg,
                color = DzhzTheme.colors.danger,
                fontSize = TextSizes.Note,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        Box(Modifier.weight(1f)) {
            InboxScreen(
                source = source,
                onBack = back,
                onOpen = { id ->
                    when (val r = appRouteOf(id)) {
                        is AppRoute.Browser -> desktopBrowserTarget(r.url)?.let { openInBrowser(it) }
                        null -> Unit
                        else -> onNavigate(DesktopTarget.App(r))
                    }
                },
                account = account,
            )
        }
    }
}

@Composable
private fun DesktopSchoolCoursePage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    back: () -> Unit,
) = if (demo != null) {
        SchoolCourseScreen(source = demo.student.schoolCourses, onBack = back)
    } else DesktopSiteGate(auth, DesktopAuth.JWXT_SITE_KEY, DesktopStrings.current.siteJwxt) { site ->
        SchoolCourseScreen(
            source = remember(site) { AppSchoolCourseSource(site) },
            onBack = back,
        )
    }

@Composable
private fun DesktopSchedulePage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    bottomPadding: Dp,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) {
        val screen: @Composable (com.xjtu.toolbox.schedule.ScheduleHost) -> Unit = { host ->
            ScheduleScreen(
                host = host,
                onBack = back,
                contentBottomPadding = bottomPadding,
                onNavigate = { r ->
                    if (demo != null) onNavigate(DesktopTarget.App(r))
                    else when (r) {
                        is AppRoute.Browser -> desktopBrowserTarget(r.url)?.let { openInBrowser(it) }
                        else -> onNavigate(DesktopTarget.App(r))
                    }
                },
            )
        }
        if (demo != null) screen(demo)
        else DesktopSiteGate(auth, DesktopAuth.JWXT_SITE_KEY, DesktopStrings.current.siteJwxt) {
            screen(remember(auth) { DesktopScheduleHost(auth) })
        }
    }

@Composable
private fun DesktopCampusCardPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    back: () -> Unit,
) = if (demo != null) {
        CampusCardScreen(source = demo.student.campusCard, onBack = back)
    } else DesktopSiteGate(auth, DesktopAuth.CAMPUS_CARD_SITE_KEY, DesktopStrings.current.siteCampusCard) { site ->
        CampusCardScreen(
            source = remember(site) { AppCampusCardSource(site) },
            onBack = back,
            mealReportExport = DesktopMealReportExport,
        )
    }

/** 思源学堂。 */
@Composable
private fun DesktopLmsPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    route: AppRoute.Lms,
    back: () -> Unit,
) = if (demo != null) {
    LmsScreen(
        source = demo.lms, initialCourseId = route.courseId, initialActivityId = route.activityId,
        initialBulletinId = route.bulletinId, initialMessages = route.messages, onBack = back,
    )
} else DesktopSiteGate(auth, DesktopAuth.LMS_SITE_KEY, DesktopStrings.current.siteLms) { site ->
    val hintPrefs = remember { keyValueStore("feature_hints") }
    // 入口路由带着深链参数往下传：会话过期重新登录后回到同一门课、同一个活动（与 :app 同一条做法）
    androidx.compose.runtime.CompositionLocalProvider(
        com.xjtu.toolbox.lms.LocalLmsRoute provides route,
    ) { LmsScreen(
        source = remember(site) { AppLmsSource(site, DesktopLmsSaver) },
        initialCourseId = route.courseId,
        initialActivityId = route.activityId,
        initialBulletinId = route.bulletinId,
        initialMessages = route.messages,
        onBack = back,
        cacheStore = remember(auth.activeAccountId) {
            StoreLmsCache(desktopAccountCache(auth.activeAccountId), Dispatchers.IO)
        },
        showFirstUseHint = !hintPrefs.getBoolean("lms_hint_shown", false),
        onFirstUseHintRead = { hintPrefs.putBoolean("lms_hint_shown", true) },
        videoPlayer = DesktopVideoPlayerHost,
        // 「去提交作业」：桌面端没有内置浏览器（见 `DesktopBrowser.kt` 那段说明），
        // 把学堂官方 h5 提交页交给系统浏览器 —— 那里没有本 App 的统一认证会话，要自己登一次。
        onOpenUrl = { url -> desktopBrowserTarget(url)?.let { openInBrowser(it) } },
        // 附件「已经下过就不再重复下载、点一下打开」用的登记表 —— 桌面这一端的登记表
        // 就是 ~/Downloads 这个目录本身（与下载管理那一屏同一份实现）
        files = DesktopDownloadedFilesHost,
    ) }
}

@Composable
private fun DesktopAttendancePage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) = if (demo != null) {
        AttendanceScreen(
            source = demo.student.attendance, onBack = back,
            onOpenIclassface = { onNavigate(DesktopTarget.App(AppRoute.Iclassface)) },
        )
    } else DesktopSiteGate(auth, DesktopAuth.ATTENDANCE_SITE_KEY, DesktopStrings.current.siteAttendance) { site ->
        AttendanceScreen(
            source = remember(site) { AppAttendanceSource(site) },
            onBack = back,
            onOpenIclassface = { onNavigate(DesktopTarget.App(AppRoute.Iclassface)) },
            replayLinks = remember(auth.sessionManager, auth.loginAccountType) {
                com.xjtu.toolbox.schedule.DataCourseLinkAccess(auth.sessionManager, auth.loginAccountType)
            },
            onNavigate = { onNavigate(DesktopTarget.App(it)) },
        )
    }

@Composable
private fun DesktopJwappScorePage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) = if (demo != null) {
        JwappScoreScreen(
            source = demo.student.scores, onBack = back,
            onOpenTranscript = { onNavigate(DesktopTarget.App(AppRoute.Transcript)) },
            jwxt = remember(demo) { DemoScoreSupplement(demo.student) }, sampleReport = true,
        )
    } else DesktopSiteGate(auth, DesktopAuth.JWAPP_SITE_KEY, DesktopStrings.current.siteJwapp) { _ ->
        val source = remember(auth) { AppJwappScoreSource(auth.sessionManager) }
        JwappScoreScreen(
            source = source,
            onBack = back,
            onOpenTranscript = if (AccountContext.activeAccountType == AccountType.UNDERGRADUATE) {
                { onNavigate(DesktopTarget.App(AppRoute.Transcript)) }
            } else null,
            jwxt = source,
            cache = remember(auth.activeAccountId) {
                StoreJwappScoreCache(desktopAccountCache(auth.activeAccountId), Dispatchers.IO)
            },
        )
    }

@Composable
private fun DesktopJiaocaiPage(
    auth: DesktopAuth,
    demo: DemoScheduleHost?,
    back: () -> Unit,
    onNavigate: (DesktopTarget) -> Unit,
) = if (demo != null) {
        val textbooks = remember(demo) { DemoTextbooks(demo) }
        TextbookScreen(
            source = textbooks, termTextbooks = textbooks, onBack = back,
            onOpenBook = { ssno, title -> onNavigate(DesktopTarget.App(AppRoute.Jiaocai1Reader(ssno, title))) },
            onUnavailableLibrary = { com.xjtu.toolbox.platform.showBriefMessage(DEMO_UNAVAILABLE) },
        )
    } else DesktopSiteGate(auth, DesktopAuth.JIAOCAI_SITE_KEY, DesktopStrings.current.siteJiaocai) { site ->
        TextbookScreen(
            source = remember(site) { AppJiaocaiSource(site) },
            termTextbooks = remember(auth) { DesktopJiaocaiTermTextbooks(auth) },
            jiaocai1Source = remember(site) { AppJiaocai1Source(site, desktopCacheRoot()) },
            jiaocai1Shelf = remember { DesktopJiaocai1ShelfStore() },
            jiaocai1Cache = remember(auth.activeAccountId) { StoreJiaocai1Cache(desktopAccountCache(auth.activeAccountId)) },
            onBack = back,
            onOpenBook = { ssno, title ->
                onNavigate(DesktopTarget.App(AppRoute.Jiaocai1Reader(ssno, title)))
            },
            initialTab = 0,
            authExpiredRoute = AppRoute.Jiaocai,
        )
    }

/** 小岱在桌面的宿主壳 —— `:feature:agent` 的 [AgentScreen] 自己不带顶栏。 */
@Composable
private fun DesktopAgentScreen(host: AgentHost, demo: Boolean, bottomPadding: Dp, onNavigate: (DesktopTarget) -> Unit) {
    // 画在小岱踩出来的卡片里：只剩输入栏时不要标题行，卡片上已经站着一只，首屏不再画
    val panel = LocalAgentPanel.current
    // 屏把这三格送上来（见 AgentScreen 的 KDoc）：标题跟着助手名走。
    var title by remember { mutableStateOf(AgentConfig.DEFAULT_ASSISTANT_NAME) }
    var actions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
    var navIcon by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }

    Column(Modifier.fillMaxSize()) {
        if (panel?.collapsed != true) Row(
            modifier = Modifier.fillMaxWidth().padding(top = LocalContainerTopInset.current, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            navIcon?.invoke()
            Text(
                title,
                color = DzhzTheme.colors.ink,
                fontSize = TextSizes.Body,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 12.dp),
            )
            Spacer(Modifier.weight(1f))
            actions?.invoke(this)
        }
        AgentScreen(
            host = host,
            // 挑图走系统文件对话框（`rememberDesktopAgentImagePicker`）；这一档由 honored 里
            // 的 IMAGE_INPUT 决定要不要给入口，两边同源。
            imagePicker = rememberDesktopAgentImagePicker(host.accountId.takeIf { it.isNotBlank() }),
            extraBottomPadding = bottomPadding,
            onNavigate = { route -> onNavigate(DesktopTarget.App(route)) },
            onTitleChange = { title = it },
            onActionsChange = { actions = it },
            onNavIconChange = { navIcon = it },
            hero = { t, facts, now -> if (panel != null) agentWelcomePlainHero(t, facts, now) else PidaiHero(t, facts, now) },
            pokeWhisper = { if (panel == null) PokeWhisper(it) },
            appearanceSection = if (demo) null else ({ ShellPidaiSettings() }),
        )
    }
}


/** 「这一屏还没搬到桌面」的占位页。 */
@Composable
private fun NotPortedScreen(onNavigate: (DesktopTarget) -> Unit) {
    val strings = DesktopStrings.current
    HostUnavailableScreen(strings.notPortedTitle, listOf(strings.notPortedSubtitle), onNavigate)
}

/** 桌面版做不了的功能。 */
@Composable
private fun HostUnavailableScreen(
    title: String,
    lines: List<String>,
    onNavigate: (DesktopTarget) -> Unit,
) {
    val cs = DzhzTheme.colors
    Column(
        // 自己画底：离屏渲染没有窗口底色，深色下会变成浅字透明底
        modifier = Modifier.fillMaxSize().background(cs.card).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, color = cs.ink, fontSize = TextSizes.Title, fontWeight = FontWeight.Bold)
        lines.forEach { line ->
            Text(line, color = cs.muted, fontSize = TextSizes.Note)
        }
        PillButton(
            text = CommonStrings.current.back,
            onClick = { onNavigate(DesktopTarget.App(AppRoute.Main)) },
            primary = true,
        )
    }
}

/** MFA（短信二验）弹窗宿主。 */
@Composable
private fun DesktopMfaDialog(auth: DesktopAuth) {
    val strings = DesktopStrings.current
    val manager = auth.sessionManager
    DisposableEffect(manager) {
        val detach = manager.attachMfaHost()
        onDispose { detach() }
    }

    val active by manager.activeMfaRequest.collectAsState()
    val request = active ?: return

    var phone by remember(request) { mutableStateOf<String?>(null) }
    var error by remember(request) { mutableStateOf<String?>(null) }
    val rejections by request.rejections.collectAsState()

    LaunchedEffect(request) {
        runCatching { withContext(Dispatchers.IO) { request.mfaContext.getPhoneNumber() } }
            .onSuccess { phone = it }
            .onFailure { error = FriendlyError.of(it, strings.actionFetchMfaPhone) }
    }
    LaunchedEffect(rejections) { if (rejections > 0) error = strings.mfaInvalidCode }

    MfaCodeDialog(
        siteName = request.siteName,
        phone = phone,
        error = error,
        // 被拒一次就换一个 attempt ⇒ 输入框自己清空（见 MfaCodeDialog 的 attempt 参数）
        attempt = rejections,
        onSubmit = { code -> if (!request.submit(code)) error = strings.mfaSubmitFailed },
        onCancel = { request.cancel() },
    )
}
