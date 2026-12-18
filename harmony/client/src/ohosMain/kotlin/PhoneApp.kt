package com.xjtu.toolbox.harmony

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.xjtu.toolbox.feedback.*
import com.xjtu.toolbox.nav.MobileJudge
import com.xjtu.toolbox.judge.judge
import com.xjtu.toolbox.game.MobileGame
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.game.OhosGameAudio
import com.xjtu.toolbox.game.board.LeaderboardApi
import com.xjtu.toolbox.game.board.LeaderboardHost
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.account.*
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.MobileBrowserToolbar
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.bulletin.MobileBulletinDetail
import com.xjtu.toolbox.calendar.SchoolCalendarImageSlot
import com.xjtu.toolbox.nav.MobileCard
import com.xjtu.toolbox.nav.MobileInbox
import com.xjtu.toolbox.home.*
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.officialservices.*
import com.xjtu.toolbox.webvpn.*
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.MobileLibraryPage
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.qrlogin.MobileQrLoginScreen
import com.xjtu.toolbox.lms.LmsFeatureHint
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.account.textbooks
import com.xjtu.toolbox.account.textbookLibrary
import com.xjtu.toolbox.main.*
import com.xjtu.toolbox.media.DownloadDirInfo
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.plugin.MobilePluginsPage
import com.xjtu.toolbox.plugin.MobilePluginDetailScreen
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileCampusPage
import com.xjtu.toolbox.nav.MobileScores
import com.xjtu.toolbox.nav.MobileFaculty
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyPhotoContent
import com.xjtu.toolbox.nav.mobileGateType
import com.xjtu.toolbox.nav.mobileTextbookInitialTab
import com.xjtu.toolbox.nav.showsBeforeLogin
import com.xjtu.toolbox.platform.decodeImageFull
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.rememberShareLink
import com.xjtu.toolbox.nav.MobileStudent
import com.xjtu.toolbox.nav.MobileMatch
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.settings.*
import com.xjtu.toolbox.shell.*
import com.xjtu.toolbox.termreport.SharedReportViewer
import com.xjtu.toolbox.termreport.TermReportPage
import kotlin.time.Instant
import com.xjtu.toolbox.ui.components.*
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.theme.*
import com.xjtu.toolbox.zyxf.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import top.yukonga.miuix.kmp.theme.MiuixTheme

internal fun CoroutineScope.action(block: suspend () -> Unit) = launch {
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: Expired) { Host.notify("学校登录尚未完成或已过期") }
    catch (e: HostError) { Host.notify(e.message ?: "操作失败") }
    catch (_: Exception) { Host.notify("操作失败，请稍后重试") }
}

private val signedOutTextbooks = object : com.xjtu.toolbox.jiaocai.JiaocaiSource {
    override suspend fun search(keyword: String): List<com.xjtu.toolbox.jiaocai.JiaocaiBook> =
        throw com.xjtu.toolbox.jiaocai1.Jiaocai1SignedOutException()
    override suspend fun fetchSsno(book: com.xjtu.toolbox.jiaocai.JiaocaiBook): String? = null
}

private val profile = ShellTarget.Custom("profile")
private val firstPage = ShellTarget.App(AppRoute.Main)
private fun ShellTarget.route() = when (this) {
    is ShellTarget.App -> route
    is ShellTarget.Custom -> if (id == "zyxf") AppRoute.Zyxf else AppRoute.Accounts
    ShellTarget.AllPages -> AppRoute.Main
}

// Give each route its own ViewModel lifetime, including a fresh store on account switches.
private class PageOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

@Composable
private fun rememberPageOwner(): PageOwner {
    val owner = remember { PageOwner() }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    return owner
}

@Composable
internal fun PhoneApp(rootBack: RootBack) {
    val settings = remember { SettingsStore() }
    var appearance by remember { mutableIntStateOf(0) }
    // Read the revision here so preference writes also recompose the theme itself.
    val revision = appearance
    val onboarding = remember { com.xjtu.toolbox.onboarding.FirstRunOnboarding(settings) }
    XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
        settings.themeSeedHex(true), useHomeWallpaperSeed = settings.colorFromHomeWallpaper,
        systemPaletteSeed = { Host.brandColor.value }) {
        if (!mobileAgreementAccepted({ settings.eulaAccepted }, onboarding::acceptEula)) return@XJTUToolBoxTheme
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        DisposableEffect(lifecycle) {
            LeaderboardApi.install(LeaderboardApi.DEFAULT_BASE_URL)
            val observer = LifecycleEventObserver { _, _ ->
                OhosGameAudio.foreground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            }
            lifecycle.addObserver(observer)
            onDispose {
                lifecycle.removeObserver(observer)
                OhosGameAudio.foreground(false)
                LeaderboardApi.install("")
            }
        }
        val accounts = mobileAccounts
        val vpn = remember { CampusWebVpnCodec(::aesCfb128) }
        val identity by accounts.state.collectAsState()
        LaunchedEffect(accounts) { accounts.restore() }
        val active = identity.active
        DisposableEffect(accounts) {
            com.xjtu.toolbox.inbox.InboxWidgetHook.onTodosChanged = { Host.post("updateForms", "TodoCard") }
            onDispose { com.xjtu.toolbox.inbox.InboxWidgetHook.onTodosChanged = null }
        }
        LaunchedEffect(identity.ready, identity.unavailable, identity.epoch, active?.accountId, active?.accountType,
            com.xjtu.toolbox.schedule.CourseColors.revision) {
            if (identity.ready && !identity.unavailable) active?.let {
                runCatching { publishAttendancePartition(it.accountId, it.accountType) }
            }
            if (identity.ready) Host.post("updateForms", "")
        }
        val accountType = active?.accountType ?: AccountType.UNDERGRADUATE
        val bar = remember(revision, accountType) {
            BarTab.barOf(BottomBarTabs.barIds(settings.bottomBar, accountType))
        }
        val tabs = remember(bar) { androidShellTabs(bar) }
        // The receiver belongs to the window. A switch may replace every page while a
        // cold-start intent is waiting for the first committed, usable account snapshot.
        val handlers = remember {
            MutableStateFlow<Pair<AccountSnapshot, (Host.Intent) -> Unit>?>(null)
        }
        LaunchedEffect(accounts) {
            while (isActive) {
                val intent = Host.nextIntent()
                val destination = handlers.combine(accounts.state) { applied, live ->
                    applied?.takeIf {
                        it.first == live && live.ready && !live.unavailable &&
                            live.epoch == AccountContext.switchEpoch
                    }
                }.first { it != null }
                checkNotNull(destination).second(intent)
            }
        }
        val epoch = identity.epoch
        val windowScope = rememberCoroutineScope()
        val scheduleNotifications = remember { ScheduleNotifications() }
        MobileAppRoot(
            session = epoch to active?.accountId,
            initialTab = { BottomBarTabs.defaultTab(settings.defaultTab, tabs.ids) },
            initialBar = { bar },
        ) { navigator, mainTabs ->
            BindMobileTabs(mainTabs, bar)
            val scope = rememberCoroutineScope()
            val target = if (navigator.current == AppRoute.Main) bar.selectedOf(mainTabs.selectedId).shellTab().target
                else ShellTarget.App(navigator.current)
            val siteUsage = remember { com.xjtu.toolbox.data.SiteUsageStore() }
            var busy by remember { mutableStateOf(false) }
            var loginError by remember { mutableStateOf<String?>(null) }
            val retryStorage: (() -> Unit)? = if (identity.unavailable) {
                { windowScope.action { accounts.restore() } }
            } else null
            val loggedIn = active != null
            val committedEpoch by accounts.committedEpoch.collectAsState()
            val homeAccount = active?.takeIf { committedEpoch == epoch && epoch == AccountContext.switchEpoch && it.accountId == AccountContext.activeAccountId }
            LaunchedEffect(epoch, active?.accountId, identity.ready, identity.unavailable) {
                if (loggedIn && identity.ready && !identity.unavailable) {
                    try {
                        accounts.refreshProfile(epoch)
                    } catch (_: com.xjtu.toolbox.platform.SecureStoreUnavailable) {
                        // The shared account notice exposes the retry.
                    }
                }
            }
            LaunchedEffect(epoch, homeAccount?.accountId, target == firstPage, identity.unavailable) {
                val id = homeAccount?.accountId ?: return@LaunchedEffect
                if (target != firstPage || identity.unavailable || defaultNetworkOnline() == false) return@LaunchedEffect
                try {
                    accounts.schoolInbox(epoch, id, silent = true).refresh(id)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // Home refresh is silent. Manual refresh remains available in the inbox.
                }
            }
            val profileData = homeAccount?.takeUnless { identity.unavailable }?.let {
                accounts.profileFor(epoch, it.accountId)
            }
            val hello = key(profileData) { profileData?.collectAsState()?.value }
            LaunchedEffect(profileData, target == profile) {
                val owner = homeAccount ?: return@LaunchedEffect
                if (profileData == null || defaultNetworkOnline() == false) return@LaunchedEffect
                try {
                    withContext(Dispatchers.IO) {
                        if (accounts.canRefreshSilently(epoch, owner.accountId)) {
                            accounts.withAccount(epoch) { it.helloProfile() }
                        }
                    }
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // 静默预热失败时沿用当前账号的档案，档案页仍可主动加载。
                }
            }
            val http = remember(epoch) { campusTransport(epoch, interactive = false) }
            val foreground = remember(epoch) { campusTransport(epoch, interactive = true) }
            val coupon = remember(epoch) { accounts.coupons(epoch, interactive = true) }
            val lmsIdentity = remember(epoch) { LmsIdentity() }
            fun lmsSource(
                transport: Transport, files: HarmonyLmsFiles? = null, replays: HarmonyReplayDownloads? = null,
            ) = PhoneLms(transport, lmsIdentity, files, replays, postReceipt = { receipt ->
                accounts.withAccount(epoch) { it.markLmsRead(receipt) }
            }) { request ->
                accounts.withAccount(epoch) { campusPublicClient.readLmsReplay(request) }
            }
            val lms = remember(epoch) { lmsSource(http) }
            val lmsPlayer = remember(epoch, active?.accountId) {
                val owner = active?.accountId
                HarmonyVideoPlayer { owner != null && accounts.ownsSession(epoch, owner) }
            }
            val library = remember(epoch, active?.accountId, windowScope) {
                PhoneLibrary(accounts, epoch, active?.accountId, windowScope)
            }
            val inboxFeeds = remember(epoch, active?.accountId) { InboxFeedState() }
            val teaching = remember(epoch, active?.accountId) { accounts.timetable(epoch, interactive = false) }
            val agent = remember(epoch, active?.accountId, identity.ready && !identity.unavailable) {
                PhoneAgent(epoch, active?.accountId.orEmpty())
            }
            val notices = remember(agent, windowScope) { NoticeDelivery(agent, windowScope) }
            LaunchedEffect(notices, lifecycle) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    notices.schedule(report = false)
                    if (agent.isCurrentAccount() && agent.accountId.isNotEmpty()) {
                        withContext(Dispatchers.IO) { runCatching { com.xjtu.toolbox.inbox.InboxStore.reloadExternal(agent.accountId) } }
                    }
                }
            }
            val schedule = key(epoch, active?.accountId, accountType, identity.ready, identity.unavailable) {
                val scheduleScope = rememberCoroutineScope()
                remember {
                    PhoneScheduleHost(
                        teaching.takeIf { loggedIn }, Transport(::publicRequest),
                        scheduleScope, epoch, active?.accountId.orEmpty(), accountType, lms, notices,
                    )
                }
            }
            LaunchedEffect(schedule) {
                combine(schedule.cacheRevision, com.xjtu.toolbox.schedule.KeyValueCustomCourseStore.revisions) { a, b -> a to b }
                    .collect { if (it.first != 0L || it.second != 0L) Host.post("updateForms", "schedule") }
            }
            val lmsCache = remember(schedule, loggedIn) {
                if (loggedIn) StoreLmsCache(schedule.screenCache, Dispatchers.IO) else null
            }
            val scheduleNoticeSource = remember(schedule, homeAccount != null, identity.unavailable) {
                if (homeAccount == null || identity.unavailable) null else DynamicScheduleNoticeSource(
                    schedule.screenCache, schedule.cacheRevision, schedule.customCourses, schedule.accountId,
                    holidays = { schedule.holidays.peekCached(schedule.screenCache).keys },
                    isCurrent = { accounts.ownsSession(epoch, schedule.accountId) },
                )
            }
            BindForegroundScheduleNotice(
                scheduleNotifications.enabled, scheduleNotifications.walkHint, scheduleNoticeSource,
                scheduleNotifications::refreshAccess, scheduleNotifications::show,
            )
            val couponPage = remember(schedule) { MobileHomeSummaries.coupons(schedule.screenCache) }
            val publicFeeds = schedule.publicFeeds
            val homeReady = identity.ready && !identity.unavailable && (!loggedIn || homeAccount != null)
            val homeRefresh = remember(schedule, homeReady) { MobileHomeRefresh() }
            val accountFeeds = remember(schedule, homeReady) {
                homeAccount?.takeIf { homeReady }?.let { owner ->
                    val current = { accounts.ownsSession(epoch, owner.accountId) }
                    val publish: (() -> Unit) -> Unit = { write ->
                        accounts.withIdentityLock { if (current()) write() }
                    }
                    AccountHomeFeeds(
                        owner.accountId, schedule.screenCache, accounts.coupons(epoch, interactive = false),
                        canQuery = { accounts.canRefreshSilently(epoch, owner.accountId) },
                        publishIfCurrent = publish,
                        lms = {
                            com.xjtu.toolbox.lms.loadLmsHome(lms::myCourses, lms::courseActivities, current) {
                                com.xjtu.toolbox.lms.collectLmsDeadlines(owner.accountId, lms::todos, publish, current)
                            }
                        },
                        checkins = accounts.checkins(epoch, interactive = false),
                        judge = accounts.judge(epoch, interactive = false),
                    )
                }
            }
            val publicStats = rememberPublicHomeStats(
                community = remember(homeReady, navigator.current == AppRoute.Main) {
                    if (homeReady) com.xjtu.toolbox.community.SecureGithubSession.available() else null
                },
                accountFeeds = accountFeeds,
                accountType = accountType,
                validated = { accounts.isSiteReady(epoch, it) },
                feeds = publicFeeds,
                requests = homeRefresh,
                enabled = homeReady,
                isCurrent = schedule.captureSession(),
                isOnline = ::defaultNetworkOnline,
                currentRoute = { navigator.current },
            )
            val voice = remember(agent, lifecycle) {
                MobileAgentVoice(
                    scope, ::microphonePermission, systemSpeechCapture, ::transcribeSpeech,
                    available = {
                        lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && agent.isCurrentAccount()
                    },
                    notify = ::showBriefMessage,
                    autoSendTranscript = false,
                )
            }
            DisposableEffect(voice, lifecycle) {
                val observer = LifecycleEventObserver { _, _ ->
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) voice.discard()
                }
                lifecycle.addObserver(observer)
                onDispose {
                    lifecycle.removeObserver(observer)
                    voice.discard()
                }
            }
            DisposableEffect(voice, target) { onDispose { voice.discard() } }
            val agentOwner = remember(agent) { PageOwner() }
            DisposableEffect(epoch, active?.accountId) { onDispose { LibraryFocus.take() } }
            DisposableEffect(agentOwner) {
                onDispose {
                    // Compose and incoming intents own these signals on main. Never race them
                    // against cleanup in the credential store's IO dispatcher.
                    AgentShareInbox.consumeOpen()
                    AgentPendingPrompt.consume()?.abandon?.invoke()
                    agentOwner.viewModelStore.clear()
                }
            }
            val studyOwner = remember(epoch, active?.accountId) { PageOwner() }
            DisposableEffect(studyOwner) { onDispose { studyOwner.viewModelStore.clear() } }
            val studyScope = key(studyOwner) { rememberCoroutineScope() }
            val studyHost = remember(studyOwner) { HarmonyStudyHost(epoch, active?.accountId, studyScope) }
            val replayScope = key(studyOwner, loggedIn, identity.unavailable) { rememberCoroutineScope() }
            val replayDownloads = remember(replayScope) {
                val owner = active?.accountId
                if (owner == null || !loggedIn || identity.unavailable) null else {
                    HarmonyReplayDownloads(accounts, epoch, owner, replayScope) { activity ->
                        withContext(Dispatchers.Main.immediate) { lmsSource(foreground).activityDetail(activity) }
                    }
                }
            }
            val foregroundLms = remember(studyHost, foreground, replayDownloads) {
                val files = active?.accountId?.let { HarmonyLmsFiles(accounts, epoch, it, studyHost.files) }
                lmsSource(foreground, files, replayDownloads)
            }
            val study: ZyxfBrowseViewModel = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = studyOwner) {
                ZyxfBrowseViewModel(studyHost)
            }
            var showPaymentCode by remember(epoch, active?.accountId, identity.unavailable) { mutableStateOf(false) }
            val homeSettings = remember(epoch, active?.accountId) { mutableStateOf(false) }
            val search = key(epoch) { rememberMobileHomeSearch() }
            fun back() {
                if (!navigator.popBackStack()) mainTabs.select(BottomTab.HOME)
            }
            fun select(tab: ShellTab) {
                if (tab.target != firstPage) {
                    search.expanded = false
                    search.keyboard?.hide()
                }
                navigator.selectBarTab(mainTabs, tab.id)
            }
            fun external(url: String) { scope.action { Host.call("external", url) } }
            val bulletinScope = key(agent) { rememberCoroutineScope() }
            val announcements = remember(agent, bulletinScope) {
                MobileBulletins(PHONE_VERSION, PHONE_CODE, bulletinScope, openUrl = ::external,
                    commit = { write -> accounts.withIdentityLock { if (agent.isCurrentAccount()) write() } })
            }
            LaunchedEffect(announcements, homeReady) {
                if (!homeReady) return@LaunchedEffect
                announcements.refresh()
                if (!agent.isCurrentAccount()) return@LaunchedEffect
                announcements.finishLaunch()
                announcements.observeInbox()
            }
            // Persist only a browser marker in the navigation stack. The URL can hold a one-use ticket.
            val browserPage = AppRoute.Browser()
            var browser by remember(epoch, active?.accountId) { mutableStateOf<PhoneBrowser?>(null) }
            LaunchedEffect(navigator.current, navigator.backStack.size, browser) {
                if (navigator.current == browserPage && browser == null) navigator.popBackStack()
                if (browserPage !in navigator.backStack) browser = null
            }
            fun openBrowser(route: AppRoute.Browser, staticLink: Boolean = false) {
                if (route.url.isBlank()) return
                browser = PhoneBrowser(route.url, route.then, staticLink, epoch, active?.accountId)
                navigator.land(mainTabs, browserPage, asPage = true) { }
            }
            fun navigate(route: AppRoute, onLanding: () -> Unit) {
                search.keyboard?.hide()
                mobileRoutePolicy.open(
                    route, demo = false, demoActive = false,
                    isOnline = ::defaultNetworkOnline,
                    hasCredentials = { loggedIn },
                    recordOpenUsage = ::recordMobileOpen,
                    recordSiteUse = siteUsage::recordSiteUse,
                    recordLanded = ::recordLanded,
                    notify = { com.xjtu.toolbox.platform.showBriefMessage(it) },
                ) { destination ->
                    when (destination) {
                        is AppRoute.Browser -> openBrowser(destination, staticLink = destination == AppServices.XJTU_LINKS)
                        is AppRoute.Plugin, is AppRoute.PluginTools -> Host.notify("此插件需要 Android DEX 运行环境")
                        is AppRoute.PluginWeb -> {
                            val source = navigator.current
                            scope.action {
                                val record = webRecord(destination.pluginId)
                                val webTarget = record.webTarget("https://" + WebVpnUrl.INSTITUTION, vpn::toVpnUrl)
                                val page = PhoneBrowser(webTarget.url, "", true, epoch, active?.accountId, webTarget)
                                if (page.current() && navigator.current == source && !identity.unavailable) {
                                    browser = page
                                    onLanding()
                                    navigator.land(mainTabs, browserPage, asPage = true) { }
                                }
                            }
                        }
                        else -> {
                            if (destination != AppRoute.Main && mainTabs.bar.any { it.route == destination }) {
                                search.expanded = false
                            }
                            onLanding()
                            navigator.land(mainTabs, destination) { showPaymentCode = true }
                        }
                    }
                }
            }
            fun open(route: AppRoute) = navigate(route) {}
            val pluginNavigate by rememberUpdatedState<(AppRoute) -> Unit>(::open)
            val plugins = remember { OhosPluginHost { pluginNavigate(it) } }
            fun beginAgentVoice() {
                voice.begin(agent.loadConfig().voiceKey) { text ->
                    AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
                        text, draftOnly = true, isCurrent = agent::isCurrentAccount,
                    ))
                    open(AppRoute.Agent)
                }
            }
            fun web(url: String) = open(AppRoute.Browser(url))
            fun forwardToAgent(forward: AgentForward) = sendToPidai(forward, ::open, agent::isCurrentAccount)
            FirstRunLogin(onboarding, identity.ready && !identity.unavailable, { loggedIn }, ::open)
            fun locateDownload(uri: String) = open(AppRoute.DownloadManager(focusFileUri = uri))
            val handleIntent: (Host.Intent) -> Unit = { intent ->
                if (agent.isCurrentAccount() && (intent.epoch == null || intent.epoch == epoch)) {
                    if (intent.shared) {
                        if (agent.receiveSharedText(intent.text)) open(AppRoute.Agent)
                    } else if (!notices.handle(intent.text, ::open, ::forwardToAgent)) {
                        val link = com.xjtu.toolbox.nav.XjtuDeepLink.parse(intent.text)
                        if (link == null) Host.notify("无法识别该链接")
                        else {
                            link.prompt?.takeIf { it.isNotBlank() }?.let {
                                AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
                                    it, draftOnly = true, isCurrent = agent::isCurrentAccount,
                                ))
                            }
                            open(link.route)
                        }
                    }
                }
            }
            // Publish only after old page owners have disposed and cleared their signals.
            val composedIdentity = identity
            SideEffect {
                if (composedIdentity.ready && !composedIdentity.unavailable) Host.restored = true
                handlers.value = composedIdentity to handleIntent
            }
            fun login(username: String, password: String) {
                if (busy || !identity.ready || identity.unavailable) return
                busy = true
                loginError = null
                windowScope.launch {
                    try {
                        accounts.loginFromProfile(username, password, accountType)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        loginError = when (error) {
                            is PasswordInvalidatedException -> "学号或密码错误，请检查后再试"
                            else -> com.xjtu.toolbox.error.FriendlyError.of(error, "登录")
                        }
                    } finally { busy = false }
                }
            }
            val host = remember(agent) { PhoneSettings(agent, notices, ::web, scheduleNotifications, plugins) { appearance++ } }
            val nav = ShellNavState(tabs, { target }, ::select,
                accountBadge = ShellAccountBadge.of(identity.accounts.size, loggedIn),
                returningOf = { mainTabs.returning })
            val searchingHome = target == firstPage && search.expanded
            val exit = remember { MobileExit() }
            val backAction by rememberUpdatedState<() -> Boolean> {
                mainTabs.consumeBack(bar, exit, search.takeIf { target == firstPage }, navigator::popBackStack)
            }
            DisposableEffect(rootBack) {
                rootBack.action = { backAction() }
                onDispose { rootBack.action = null }
            }
            MobileWindow(settings.navBarStyle, settings.reducedEffects) {
                val glass = LocalGlassStyle.current
                // Keep sheets and menus above the entire shell, outside its glass sampling layer.
                com.xjtu.toolbox.ui.overlay.OverlayHost(
                    modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
                    predictiveBack = false,
                ) {
                    if (homeReady) announcements.Dialog()
                    if (showPaymentCode && homeReady) {
                        val type = requireNotNull(AppRoute.PaymentCode.loginType)
                        val close = { showPaymentCode = false }
                        MobilePaymentOverlay(
                            onDismiss = close, sessionKey = epoch, accountId = homeAccount?.accountId,
                            hasCredentials = { loggedIn },
                            isSiteReady = { accounts.isSiteReady(epoch, type) },
                            awaitingMfaInput = accounts.mfa.awaitingMfaInput,
                            startLogin = {
                                val job = accounts.siteLogin(epoch, homeAccount?.accountId.orEmpty(), type)
                                job::await
                            },
                        ) {
                            DisposableEffect(Unit) {
                                val owner = acquireWindowBrightness()
                                onDispose { owner() }
                            }
                            com.xjtu.toolbox.pay.MobilePaymentCode(
                                remember(epoch) { accounts.paymentCode(epoch, interactive = true) },
                                homeAccount?.accountId, close,
                            )
                        }
                    }
                    MfaDialogHost(accounts.mfa)
                    LeaderboardHost()
                    // The shared shell keeps visited tabs composed. Detail routes temporarily
                    // replace that host, so keep each tab's store and saveable state above it.
                    val campusCard = remember { PhoneCard(accounts, epoch, active?.accountId) }
                    val directory = remember { KtorDirectory(accounts, epoch, active?.accountId) }
                    val savedTabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    val owners = tabs.tabs.associate { tab -> tab.id to key(tab.id) { rememberPageOwner() } }
                    val detail = target.takeIf { nav.selected == null }
                    val detailOwner = key(detail) { rememberPageOwner() }
                    val scrolls = tabs.tabs.associate { tab ->
                        tab.id to key(tab.id) { rememberCouiTopAppBarScrollBehavior() }
                    }
                    val detailScroll = key(detail) { rememberCouiTopAppBarScrollBehavior() }
                    fun scrollFor(tab: ShellTab?) = scrolls[tab?.id] ?: detailScroll
                    var scheduleActions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
                    var below by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    var agentActions by remember(detail) { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
                    var leading by remember(detail) { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    var agentTitle by remember(detail) { mutableStateOf("") }
                    val shellInsets = mobileShellWindowInsets()
                    AppShell(
                        nav = nav,
                        sheets = {
                            if (nav.selected != null) FeedbackPromptSheet(AppFeedbackSource, PHONE_CODE, PHONE_VERSION)
                        },
                        pageHost = ShellPageHost.VISITED_TABS,
                        showNavigation = nav.selected != null,
                        // 独立页由自己的 Scaffold 处理窗口边距。
                        contentWindowInsets = if (detail == null) shellInsets.content else WindowInsets(0),
                        bottomInset = shellInsets.bottomBar,
                        glassStyle = glass,
                        barAccessory = { form ->
                            val diameter = form.mobileOrbDiameter
                            // Keep the accessory slot in place while searching, as on Android.
                            val shown = androidx.compose.animation.core.animateFloatAsState(
                                if (searchingHome) 0f else 1f, label = "orbShown",
                            )
                            val slot = Modifier.size(diameter * 1.5f).graphicsLayer {
                                alpha = shown.value
                                scaleX = 0.6f + shown.value * 0.4f
                                scaleY = scaleX
                            }
                            if (searchingHome) Spacer(slot.clearAndSetSemantics {})
                            else MobilePidaiNavButton(
                                onClick = { open(AppRoute.Agent) }, modifier = slot, diameter = diameter,
                                voicePhase = voice.phase, voiceLevel = { voice.level },
                                onHoldStart = (::beginAgentVoice).takeIf { agent.loadConfig().voiceKey.isNotBlank() },
                                onHoldEnd = voice::end,
                            )
                        },
                        topBar = if (nav.selected == null) null else { selected, _ ->
                            MainTopBar(
                                selectedTab = BottomTab.of(selected?.id),
                                glassStyle = glass,
                                couiScrollBehavior = scrollFor(selected),
                                agentTitle = agentTitle,
                                agentNavIcon = leading ?: { BackButton(::back) },
                                agentActions = agentActions,
                                courseActions = scheduleActions,
                                courseBottomContent = below,
                                toolsSearchBar = { ZyxfTabHeader(study) },
                                onScan = { open(AppRoute.QrScan) },
                                onSettings = { open(AppRoute.Settings) },
                            )
                        },
                        page = { page, insets ->
                            val target = page.target
                            val current = target.route()
                            val tab = page.tab
                            val scrollBehavior = scrollFor(tab)
                            val top = insets.contentTopPadding
                            val bottom = insets.bottomBarReserve
                            val routeTab = tab?.drawsOwnTopBar == true && target != firstPage
                            val pageContent: @Composable () -> Unit = {
                                CompositionLocalProvider(
                                    LocalViewModelStoreOwner provides (owners[tab?.id] ?: detailOwner),
                                    LocalTabRoot provides routeTab,
                                    LocalTabBottomPadding provides if (routeTab) mobileRouteTabPadding(bottom) else 0.dp,
                                ) {
                                    when {
                                        target == profile -> {
                                            val avatarOwner = homeAccount?.accountId?.takeUnless { identity.unavailable }
                                            val storage = remember(epoch, avatarOwner) {
                                                avatarOwner?.let { ProfileAvatarStorage(epoch, it) }
                                            }
                                            val visible = LocalPageVisible.current.value
                                            val pictureUrl = hello?.pictureUrl.orEmpty()
                                            val avatar = key(storage) {
                                                if (storage == null) null else {
                                                    val portrait by produceState<ImageBitmap?>(null, visible, pictureUrl) {
                                                        if (visible) value = storage.schoolPortrait(pictureUrl)
                                                    }
                                                    rememberProfileAvatar<ByteArray>(
                                                        defaultPortrait = portrait,
                                                        isCurrent = storage::isCurrent,
                                                        rememberPicker = { picked ->
                                                            val pickerScope = rememberCoroutineScope()
                                                            val onPicked by rememberUpdatedState(picked)
                                                            var choosing by remember { mutableStateOf(false) }
                                                            val pick: () -> Unit = {
                                                                if (!choosing && storage.isCurrent()) {
                                                                    choosing = true
                                                                    pickerScope.launch {
                                                                        try {
                                                                            val selected = pickSystemPhotos(1, PROFILE_AVATAR_DECODE_EDGE).singleOrNull()
                                                                            if (selected != null && storage.isCurrent()) onPicked(selected)
                                                                        } catch (_: HostError) {
                                                                            showBriefMessage("这张图片读不出来，换一张试试")
                                                                        } finally {
                                                                            choosing = false
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            pick
                                                        },
                                                        decode = { bytes -> withContext(Dispatchers.Default) { decodeImageFull(bytes) } },
                                                        readCustom = storage::readCustom,
                                                        writeCustom = storage::writeCustom,
                                                        removeCustom = storage::removeCustom,
                                                    )
                                                }
                                            }
                                            ProfileTabContent(
                                                active?.let {
                                                    mobileProfileAccount(
                                                        it.accountId, it.nickname ?: it.accountId, hello, identity.accounts.size,
                                                    ).copy(avatar = avatar?.image, avatarVersion = avatar?.version ?: 0)
                                                },
                                                onNavigate = ::open, onLogin = ::login, onAvatarClick = avatar?.edit,
                                                onLogout = { windowScope.action { accounts.logout() } },
                                                scrollBehavior = scrollBehavior, contentTopPadding = top,
                                                extraBottomPadding = bottom, isLoggingIn = busy,
                                                canLogin = identity.ready && !identity.unavailable,
                                                loginError = loginError, onLoginErrorChange = { loginError = it },
                                                onRetryStorage = retryStorage,
                                            )
                                        }
                                        current == AppRoute.Plugins -> MobilePluginsPage(
                                            plugins, ::back, { open(AppRoute.PluginDetail(it)) },
                                        )
                                        current is AppRoute.PluginDetail -> key(current.pluginId) {
                                            MobilePluginDetailScreen(plugins, current.pluginId, ::back)
                                        }
                                        current == AppRoute.Accounts -> AccountManagerScreen(
                                            accountManager = accounts, activeAccountId = active?.accountId,
                                            accountPhoto = if (identity.unavailable) null else AccountPhotoSource { id ->
                                                val allowed = {
                                                    val live = accounts.state.value
                                                    live.ready && !live.unavailable && live.accounts.any { it.accountId == id }
                                                }
                                                key(id, identity.epoch) {
                                                    val thumbnail by produceState<ImageBitmap?>(null, identity) {
                                                        value = cachedAccountAvatar(id, allowed)
                                                    }
                                                    thumbnail.takeIf { allowed() }
                                                }
                                            },
                                            canAddAccount = identity.ready && !identity.unavailable,
                                            canManageRealAccounts = identity.ready && !identity.unavailable,
                                            accountsRevision = identity,
                                            onOpenSettings = if (!loggedIn) { { open(AppRoute.Settings) } } else null,
                                            notice = if (identity.unavailable) ACCOUNT_STORAGE_UNAVAILABLE else null,
                                            onRetryNotice = retryStorage,
                                            onBack = ::back,
                                        )
                                        // HomeTopBar collapses from HomeScreen's own scroll state.
                                        // Without a measured MIUIX TopAppBar its nested connection
                                        // has no collapse limit and consumes every upward drag.
                                        current == AppRoute.Main -> MobileHomePage(
                                            host = PhoneHome(
                                                publicStats, homeRefresh.takeIf { homeReady },
                                                homeAccount?.accountType ?: AccountType.UNDERGRADUATE,
                                                homeAccount?.nickname,
                                                schedule.takeIf { homeAccount != null }, campusCard, announcements, ::open,
                                                { navigator.selectTab(mainTabs, BottomTab.COURSES, ::open) },
                                                { navigator.selectTab(mainTabs, BottomTab.PROFILE, ::open) },
                                                { homeSettings.value = true },
                                                paymentCode = {
                                                    homeAccount?.takeIf { homeReady && accounts.canRefreshSilently(epoch, it.accountId) }
                                                        ?.let { accounts.paymentCode(epoch, interactive = false).getBarCode() }
                                                },
                                            ),
                                            extraBottomPadding = bottom, contentTopPadding = top,
                                            contentTopShift = insets.contentTopShift,
                                            settings = homeSettings,
                                            search = search,
                                            accountType = accountType,
                                            onRoute = ::open,
                                            onInbox = { open(AppRoute.Inbox) },
                                            onOpenUrl = ::external,
                                            onOpenWithWebVpn = { url ->
                                                scope.action { web(vpn.toVpnUrl(url)) }
                                            },
                                            onAskAgent = {
                                                AgentPendingPrompt.set(it, draftOnly = true)
                                                open(AppRoute.Agent)
                                            },
                                        )
                                        current == browserPage -> browser?.let { page ->
                                            val visible = navigator.current == browserPage && identity.ready && !identity.unavailable
                                            val darkTheme = LocalIsDarkTheme.current
                                            LaunchedEffect(page, visible, page.attempt) {
                                                if (!visible) return@LaunchedEffect
                                                snapshotFlow { page.bounds }.first { !it.isEmpty }
                                                if (page.show(lmsIdentity) && browser === page && navigator.current == browserPage) back()
                                            }
                                            SideEffect { page.updateArea(darkTheme) }
                                            val share = rememberShareLink()
                                            val link = page.actionUrl(vpn)
                                            fun useLink(action: (String) -> Unit) {
                                                if (link != null) action(link)
                                                else showBriefMessage("当前网页地址无法转发")
                                            }
                                            Column(Modifier.fillMaxSize()) {
                                                val inVpn = vpn.fromVpnUrl(page.url) != null
                                                MobileBrowserToolbar(
                                                    currentUrl = page.url,
                                                    title = page.title,
                                                    host = page.displayHost(vpn),
                                                    isWebVpn = inVpn,
                                                    progress = page.progress,
                                                    desktop = page.desktop,
                                                    siteDark = page.siteDark.takeIf { darkTheme && !BrowserPreferences.shouldSkip(page.url) },
                                                    onClose = ::back,
                                                    onRefresh = page::retry,
                                                    onToggleDesktop = page::toggleDesktop,
                                                    onToggleSiteDark = page::toggleDark,
                                                    onShare = { useLink { share(page.title.takeUnless { it == "浏览器" }.orEmpty(), it) } },
                                                    onAskAgent = {
                                                        useLink { forwardToAgent(AgentForward.webPage(page.title, it, "", inVpn)) }
                                                    },
                                                    onUseWebVpn = if (page.canUseVpn && !inVpn) {
                                                        { useLink { url -> scope.action { page.load(vpn.toVpnUrl(url)) } } }
                                                    } else null,
                                                    onExternal = { useLink(::external) },
                                                    onMenuExpandedChange = { page.menuOpen = it },
                                                )
                                                Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned {
                                                    page.bounds = it.boundsInWindow()
                                                }) {
                                                    page.failure?.let { message ->
                                                        ErrorState(message, page::retry, modifier = Modifier.fillMaxSize())
                                                    }
                                                }
                                            }
                                        }
                                        current is AppRoute.NoticeDetail -> MobileBulletinDetail(
                                            current, PHONE_VERSION, PHONE_CODE, hasUpdater = false,
                                            onBack = ::back, onOpenUrl = ::external,
                                        )
                                        current == AppRoute.Schedule -> {
                                            val content: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { inset ->
                                                Box(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
                                                    val owner = key(schedule) { rememberPageOwner() }
                                                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                                        ScheduleScreen(
                                                            host = schedule, onBack = ::back, onNavigate = ::open,
                                                            contentTopPadding = inset, contentBottomPadding = bottom,
                                                            topAppBarScrollBehavior = scrollBehavior,
                                                            onActionsChange = { scheduleActions = it }, onBottomContentChange = { below = it },
                                                            wallpaperEditor = { courses, week, dismiss ->
                                                                val current = remember(schedule) { schedule.captureSession() }
                                                                ScheduleWallpaperEditor(courses, week, dismiss,
                                                                    androidx.compose.ui.platform.LocalWindowInfo.current.containerSize,
                                                                    saveImage = { image, name -> savePngToAlbum(image, name, current) },
                                                                    saveAndViewImage = { image, name -> saveAndViewPng(image, name, current) })
                                                            },
                                                            systemCalendarPanel = { load, dismiss ->
                                                                SystemCalendarPanel(
                                                                    load, dismiss,
                                                                    rememberPicker = { phoneIcsPicker(it) },
                                                                    preferences = { SystemCalendarReadPreferences(PhoneCalendar) },
                                                                )
                                                            },
                                                        )
                                                    }
                                                }
                                            }
                                            if (tab == null) StandaloneSchedule(scheduleActions, below, scrollBehavior, ::back, content)
                                            else content(top)
                                        }
                                        current == AppRoute.QrScan -> key(epoch, active?.accountId, identity.unavailable) {
                                            MobileQrLoginScreen(
                                                transport = if (active != null && identity.ready && !identity.unavailable) {
                                                    remember(epoch, active.accountId) { accounts.qrTransport(epoch, active.accountId) }
                                                } else null,
                                                nickname = active?.nickname, username = active?.accountId.orEmpty(),
                                                camera = phoneQrCamera, onBack = ::back,
                                                onLibrarySeat = { qr ->
                                                    if (navigator.current == AppRoute.QrScan && AccountContext.switchEpoch == epoch) {
                                                        back()
                                                        if (!accounts.state.value.unavailable && AccountContext.activeAccountId == active?.accountId) {
                                                            navigate(AppRoute.Library) { LibraryFocus.request(qr.focusTarget()) }
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        current == AppRoute.Agent -> StandaloneAgent(
                                            agentTitle, leading, agentActions, scrollBehavior, ::back,
                                        ) { inset ->
                                            val pickerScope = rememberCoroutineScope()
                                            var choosing by remember(agent) { mutableStateOf(false) }
                                            val picker = AgentImagePicker { room, onPicked ->
                                                if (!choosing && agent.isCurrentAccount()) {
                                                    choosing = true
                                                    pickerScope.launch {
                                                        try {
                                                            agent.pickImages(room, onPicked)
                                                        } catch (_: HostError) {
                                                            onPicked(emptyList())
                                                        } finally {
                                                            choosing = false
                                                        }
                                                    }
                                                }
                                            }
                                            AgentScreen(
                                                host = agent, onNavigate = ::open, extraBottomPadding = bottom,
                                                imagePicker = picker, voiceInput = voice,
                                                onTitleChange = { agentTitle = it }, scrollBehavior = scrollBehavior,
                                                session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                                contentTopPadding = inset, onActionsChange = { agentActions = it }, onNavIconChange = { leading = it },
                                            )
                                        }
                                        current == AppRoute.Settings -> SettingsScreen(settings, host, onBack = ::back)
                                        current in MobileGame.pages -> MobileGame.pages.getValue(current).Content(
                                            back = ::back, navigate = ::open,
                                            lobby = {
                                                val ble = remember { OhosBleGatt() }
                                                val foreground = LocalPageVisible.current.value
                                                DisposableEffect(ble, foreground) { onDispose { ble.close() } }
                                                remember(ble) {
                                                    com.xjtu.toolbox.game.net.MobileOnlineLobby(ble, phoneQrCamera) { result ->
                                                        LaunchedEffect(ble) { result(ble.requestPermission()) }
                                                    }
                                                }
                                            },
                                            landmarks = {
                                                produceState<List<androidx.compose.ui.graphics.ImageBitmap>>(emptyList()) {
                                                    value = hopLandmarks()
                                                }.value
                                            },
                                        ) { session, display, modifier ->
                                            val leave by rememberUpdatedState { com.xjtu.toolbox.game.onMergeRendererLost(::back) }
                                            val surface = remember(session) { GameSurface(session) { leave() } }
                                            var bounds by remember(surface) { mutableStateOf(Rect.Zero) }
                                            val visible = LocalPageVisible.current.value
                                            Box(modifier.onGloballyPositioned { bounds = it.boundsInWindow() })
                                            SideEffect { surface.display(bounds, display.copy(paused = display.paused || !visible)) }
                                            DisposableEffect(surface) { onDispose { surface.close() } }
                                        }
                                        current == AppRoute.Community || current is AppRoute.CommunityPost -> {
                                            val links = remember {
                                                object : androidx.compose.ui.platform.UriHandler {
                                                    override fun openUri(uri: String) = external(uri)
                                                }
                                            }
                                            CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides links) {
                                                com.xjtu.toolbox.community.MobileCommunityScreen(
                                                    client = checkNotNull(com.xjtu.toolbox.community.communityClient),
                                                    onBack = ::back,
                                                    discussionNumber = (current as? AppRoute.CommunityPost)?.number,
                                                )
                                            }
                                        }
                                        current == AppRoute.Feedback -> {
                                            val diagnostics = remember { FeedbackDeviceDiagnostics(feedbackVersionLabel, ::readFeedbackDevice) }
                                            val polls = remember {
                                                // Keep raw update notices out of the in-app announcement cache.
                                                MobileFeedbackPolls(PHONE_VERSION, PHONE_CODE, separateFeed = true)
                                            }
                                            CompositionLocalProvider(LocalFeedbackDeviceDiagnostics provides diagnostics) {
                                                FeedbackScreen(
                                                    source = AppFeedbackSource, onOpenUrl = ::external, onBack = ::back,
                                                    onOpenCommunity = { open(AppRoute.Community) }, polls = polls,
                                                )
                                            }
                                        }
                                        current == AppRoute.Jiaocai || current == AppRoute.Jiaocai1 -> {
                                            val accountId = active?.accountId
                                            val source = remember(epoch, accountId) {
                                                com.xjtu.toolbox.jiaocai1.LocalPdfJiaocai1Source(
                                                    delegate = accountId?.let {
                                                        accounts.textbookLibrary(epoch, it, textbookDisk(it), vpn::fromVpnUrl, ::decodeCampusText)
                                                    },
                                                    localPdf = HarmonyLocalPdfStore(),
                                                )
                                            }
                                            DisposableEffect(source) { onDispose { source.closePages() } }
                                            val shelf = remember(accountId) {
                                                if (accountId == null) com.xjtu.toolbox.jiaocai1.LocalOnlyShelf(textbookShelf) else textbookShelf
                                            }
                                            val importScope = rememberCoroutineScope()
                                            val termBooks = remember(schedule) {
                                                object : com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks {
                                                    override suspend fun currentTerm() = schedule.screenCache.currentTermTextbooks()
                                                }
                                            }
                                            com.xjtu.toolbox.jiaocai.TextbookScreen(
                                                source = remember(epoch, accountId) {
                                                    if (accountId == null) signedOutTextbooks
                                                    else accounts.textbooks(epoch, ::decodeCampusText)
                                                },
                                                termTextbooks = termBooks,
                                                jiaocai1Source = source, jiaocai1Shelf = shelf,
                                                jiaocai1Cache = remember(schedule) {
                                                    com.xjtu.toolbox.jiaocai1.StoreJiaocai1Cache(schedule.screenCache)
                                                },
                                                onBack = ::back,
                                                onOpenBook = { ssno, title -> open(AppRoute.Jiaocai1Reader(ssno, title)) },
                                                initialTab = current.mobileTextbookInitialTab(accountId != null),
                                                authExpiredRoute = current, libraryKey = ":$epoch:${accountId.orEmpty()}",
                                                onImportPdf = {
                                                    importScope.launch {
                                                        try {
                                                            val book = importLocalPdf(shelf)
                                                            if (book != null) Host.notify("已将「${book.title}」加入书架")
                                                        } catch (cancelled: CancellationException) {
                                                            throw cancelled
                                                        } catch (failure: HostError) {
                                                            Host.notify(failure.message ?: "导入 PDF 失败")
                                                        } catch (_: Exception) {
                                                            Host.notify("导入 PDF 失败")
                                                        }
                                                    }
                                                },
                                            )
                                        }
                                        current is AppRoute.Jiaocai1Reader -> {
                                            val accountId = active?.accountId
                                            val local = com.xjtu.toolbox.jiaocai1.isLocalPdfSsno(current.ssno)
                                            val source = remember(current.ssno, epoch, accountId) {
                                                com.xjtu.toolbox.jiaocai1.LocalPdfJiaocai1Source(
                                                    delegate = if (local || accountId == null) null
                                                    else accounts.textbookLibrary(epoch, accountId, textbookDisk(accountId), vpn::fromVpnUrl, ::decodeCampusText),
                                                    localPdf = HarmonyLocalPdfStore(),
                                                )
                                            }
                                            com.xjtu.toolbox.jiaocai1.Jiaocai1ReaderScreen(
                                                source = source, shelfStore = textbookShelf, ssno = current.ssno,
                                                fallbackTitle = current.title, onBack = ::back,
                                            )
                                        }
                                        current == AppRoute.TermReport -> {
                                            var installed by remember { mutableStateOf<Instant?>(null) }
                                            LaunchedEffect(Unit) {
                                                runCatching { Host.call("reportInstalled", "") }
                                                    .onFailure { if (it is CancellationException) throw it }
                                                    .getOrNull()?.toLongOrNull()?.takeIf { it > 0 }
                                                    ?.let { installed = Instant.fromEpochMilliseconds(it) }
                                            }
                                            val env = remember(epoch, active?.accountId, schedule) {
                                                HarmonyReportEnvironment(active?.accountId, accountType, schedule, campusCard,
                                                    accounts, epoch, publicFeeds.calendar) { installed }
                                            }
                                            TermReportPage(env, onBack = ::back, onNavigate = ::open,
                                                logoDataUri = { null }, showDebugExamples = false) { report, busy, refresh, load ->
                                                val viewerScope = rememberCoroutineScope()
                                                val viewer = remember(viewerScope, report.html) {
                                                    HarmonyReportViewer(viewerScope, schedule.captureSession())
                                                }
                                                val ownsReport = remember(schedule) { schedule.captureSession() }
                                                SharedReportViewer(report, busy, refresh, load, viewer) { id, playing, state, failed ->
                                                    com.xjtu.toolbox.termreport.ReportMusic(id, playing, state, failed,
                                                        ::publicRedirect) { HarmonyMusicOutput(ownsReport) }
                                                }
                                            }
                                        }
                                        current == AppRoute.Fitness && active != null -> {
                                            val accountId = active.accountId
                                            val services = remember(epoch, accountId) { HarmonySports(accounts, epoch) }
                                            val writes = remember(accountId) { sportsWriteStore(accountId) }
                                            val calendar = remember(epoch, accountId, schedule) {
                                                com.xjtu.toolbox.sports.SportsScheduleCalendar(
                                                    schedule.screenCache, { teaching },
                                                    { accounts.ownsSession(epoch, accountId) },
                                                )
                                            }
                                            com.xjtu.toolbox.sports.MobileCampusSportsScreen(
                                                services.sports, services.fitness, "${accountId}_$epoch",
                                                onBack = ::back,
                                                onOpenWeb = { open(AppRoute.Browser(it)) },
                                                onScoreLoaded = { year, score ->
                                                    scope.launch {
                                                        accounts.withIdentityLock {
                                                            if (accounts.ownsSession(epoch, accountId)) {
                                                                val stat = com.xjtu.toolbox.home.fitnessHomeStat(year.name, score)
                                                                MobileHomeSummaries.push(schedule.screenCache, AppRoute.Fitness,
                                                                    stat.value, stat.detail, stat.lines)
                                                            }
                                                        }
                                                    }
                                                },
                                                loadTermStart = calendar::start,
                                                writeStore = writes,
                                                enrollYear = {
                                                    hello?.takeIf { it.grade in 1990..2100 && it.schoolingLen > 0 }?.grade
                                                        ?: com.xjtu.toolbox.profile.StudentInfoCache.cachedPublic(
                                                            KeyValueScheduleCacheStore(com.xjtu.toolbox.profile.StudentInfoCache.publicStore(accountId)),
                                                        )?.parts?.flatMap { it.rows.flatten() }
                                                            ?.firstOrNull { "年级" in it.caption }?.value
                                                            ?.let { Regex("""\d{4}""").find(it)?.value?.toIntOrNull() }
                                                            ?.takeIf { it in 1990..2100 }
                                                },
                                            )
                                        }
                                        current == AppRoute.OfficialServices -> OfficialServicesDirectoryScreen(
                                            vm = androidx.lifecycle.viewmodel.compose.viewModel {
                                                OfficialServicesDirectoryViewModel(directory)
                                            },
                                            onBack = ::back, onOpen = ::web, offCampus = false,
                                            toVpnUrl = vpn::toVpnUrl, cleartextAllowed = { false },
                                            showMessage = Host::notify,
                                            renderIcon = { url, tint, modifier, loaded ->
                                                val icon by produceState(directory.icons[url], url, directory) {
                                                    if (value == null) value = directory.icon(url)
                                                }
                                                SideEffect { loaded(icon != null) }
                                                icon?.let { androidx.compose.foundation.Image(it, null, modifier, colorFilter = tint) }
                                            },
                                        )
                                        current is AppRoute.Lms -> CompositionLocalProvider(
                                            com.xjtu.toolbox.lms.LocalLmsRoute provides current,
                                        ) {
                                            val hint = remember { LmsFeatureHint() }
                                            LmsScreen(
                                                foregroundLms, ::back, onOpenUrl = ::web,
                                                initialCourseId = current.courseId, initialActivityId = current.activityId,
                                                onAskAgent = ::forwardToAgent,
                                                videoPlayer = lmsPlayer,
                                                cacheStore = lmsCache,
                                                files = studyHost.files,
                                                showFirstUseHint = hint.shouldShow,
                                                onFirstUseHintRead = hint::acknowledge,
                                            )
                                        }
                                        current == AppRoute.Zyxf && tab != null ->
                                            ZyxfTabContent(study, scrollBehavior, top, bottom, ::locateDownload)
                                        current == AppRoute.Zyxf -> ZyxfStandalonePage(study, ::back, ::locateDownload)
                                        current is AppRoute.DownloadManager -> {
                                            var playing by remember(replayDownloads) { mutableStateOf<VideoPlayRequest?>(null) }
                                            val localPlayer = remember(replayDownloads) {
                                                HarmonyVideoPlayer(
                                                    allowLocalReplay = { replayDownloads?.canPlayLocal(it) == true },
                                                    ownsAccount = { replayDownloads != null &&
                                                        active?.accountId?.let { accounts.ownsSession(epoch, it) } == true },
                                                )
                                            }
                                            val playback = playing
                                            if (playback != null) {
                                                localPlayer.Play(playback) { playing = null }
                                            } else {
                                                DownloadManagerScreen(
                                                    host = replayDownloads?.manager, files = studyHost.files, onBack = ::back,
                                                    focusFileUri = current.focusFileUri,
                                                    dirInfo = replayDownloads?.directoryInfo
                                                        ?: DownloadDirInfo("在系统文件选择器中指定的位置", emptyList()),
                                                    onPlayTask = replayDownloads?.let { downloads -> { task ->
                                                        scope.action {
                                                            val request = downloads.playback(task)
                                                            if (request != null) playing = request else Host.notify("本机没有这个回放文件")
                                                        }
                                                    } },
                                                )
                                            }
                                        }
                                        current == AppRoute.Library -> {
                                            val hints = remember { keyValueStore("feature_hints") }
                                            val previousHints = remember { keyValueStore("campus_hints") }
                                            MobileLibraryPage(
                                                source = library.source, onBack = ::back,
                                                onBookingChanged = library::publishBooking,
                                                reAuthenticate = { accounts.withAccount(epoch) { it.refreshLibraryLogin() } },
                                                showFirstUseHint = !hints.getBoolean("library_hint_shown", false) &&
                                                    !previousHints.getBoolean("library", false),
                                                onFirstUseHintRead = { hints.putBoolean("library_hint_shown", true) },
                                                scanner = { dismiss, onSeat ->
                                                    MobileQrLoginScreen(
                                                        transport = if (active == null) null else remember(epoch, active.accountId) {
                                                            accounts.qrTransport(epoch, active.accountId)
                                                        },
                                                        nickname = active?.nickname, username = active?.accountId.orEmpty(),
                                                        camera = phoneQrCamera, onBack = dismiss, onLibrarySeat = onSeat,
                                                    )
                                                },
                                            )
                                        }
                                        current in MobileCampusPage.pages -> MobileCampusPage.pages.getValue(current).Content(
                                            onBack = ::back, onNavigate = ::open, onAskAgent = ::forwardToAgent,
                                            accountType = { accountType }, rooms = { publicFeeds.rooms },
                                            notices = { remember { com.xjtu.toolbox.notification.KtorNoticeSource(campusPublicClient) } }, bus = { publicFeeds.bus },
                                            directory = { publicFeeds.yellowPage },
                                            courses = { remember(epoch) { accounts.schoolCourses(epoch) } },
                                            calendar = { publicFeeds.calendar },
                                            calendarImage = { year ->
                                                SchoolCalendarImageSlot(year, PhoneCalendarImages) { image, bytes ->
                                                    exportCalendarImage(image, bytes, studyHost.files, studyHost::isCurrent)
                                                }
                                            },
                                            certificateAccount = { accountType },
                                            student = {
                                                MobileStudent(
                                                    epoch = epoch,
                                                    accountId = active?.accountId.orEmpty(),
                                                    cachedProfile = { profileData?.value },
                                                    refreshProfile = { accounts.withAccount(epoch) { it.helloProfile() } },
                                                    cache = remember(epoch, homeAccount?.accountId, profileData) {
                                                        homeAccount?.takeIf { profileData != null }?.let {
                                                            KeyValueScheduleCacheStore(com.xjtu.toolbox.profile.StudentInfoCache.publicStore(it.accountId))
                                                        }
                                                    },
                                                    fetch = { accounts.withAccount(epoch) { it.studentInfo() } },
                                                    isCurrent = {
                                                        homeAccount != null && accounts.ownsSession(epoch, homeAccount.accountId)
                                                    },
                                                    verify = ::verifyDevice,
                                                )
                                            },
                                            match = {
                                                val profileState = rememberUpdatedState(hello)
                                                val match = remember(epoch, schedule, campusCard) {
                                                    HarmonyMatchHost(schedule, campusCard) { profileState.value }
                                                }
                                                MobileMatch(
                                                    host = match, camera = phoneQrCamera, epoch = epoch,
                                                    isCurrent = agent::isCurrentAccount,
                                                    pickCodeFromImage = ::scanMatchImage,
                                                )
                                            },
                                            inbox = {
                                                val account = active?.accountId
                                                val expiry = LocalAuthExpiry.current
                                                val expired = rememberUpdatedState { expiry.onAuthExpired(AppRoute.Lms(), ::back) }
                                                val source = remember(account, epoch, loggedIn, lms, inboxFeeds, library) {
                                                    phoneInboxSource(account, epoch, lms.takeIf { loggedIn }, inboxFeeds, library) {
                                                        expired.value()
                                                    }
                                                }
                                                LaunchedEffect(source) { source.refreshMessagesOnEntry() }
                                                val version by schedule.cacheRevision.collectAsState()
                                                MobileInbox(source, account, cache = {
                                                    if (homeAccount != null && schedule.captureSession()()) schedule.screenCache else null
                                                }, revision = version, isCurrent = agent::isCurrentAccount)
                                            },
                                            card = { render ->
                                                val export = remember(epoch, active?.accountId) {
                                                    val owner = active?.accountId
                                                    harmonyMealReportExport { owner != null && accounts.ownsSession(epoch, owner) }
                                                }
                                                render(MobileCard(campusCard, couponStat = { couponPage.entry() }, export = export))
                                            },
                                            attendance = {
                                                remember(epoch, active?.accountId) {
                                                    accounts.attendance(epoch, active?.accountId.orEmpty()) { Host.post("updateForms", "SmartCard") }
                                                }
                                            },
                                            judge = {
                                                val source = remember(epoch, active?.accountId) { accounts.judge(epoch, interactive = true) }
                                                MobileJudge(source, active?.accountId, schedule.screenCache) { publish ->
                                                    accounts.withIdentityLock {
                                                        if (homeAccount != null && accounts.ownsSession(epoch, homeAccount.accountId)) publish()
                                                    }
                                                }
                                            },
                                            activitySite = {
                                                remember(epoch, active?.accountId) { com.xjtu.toolbox.ss.SsActivitySite(accounts, epoch) }
                                            },
                                            locate = { radius ->
                                                val account = active?.accountId
                                                if (account == null || !accounts.ownsSession(epoch, account)) null
                                                else foregroundFix(radius)?.takeIf { accounts.ownsSession(epoch, account) }
                                            },
                                            checkins = { remember(epoch) { accounts.checkins(epoch, interactive = true) } },
                                            venue = {
                                                remember(epoch, active?.accountId) { accounts.venues(epoch, ::decodeCampusText) }
                                            },
                                            venueUrl = vpn::toVpnUrl,
                                            scores = {
                                                val source = remember(accounts, epoch) { KtorScores(accounts, epoch) }
                                                MobileScores(source, source, remember(schedule) {
                                                    StoreJwappScoreCache(schedule.screenCache)
                                                })
                                            },
                                            transcript = { remember(epoch) { accounts.transcript(epoch) } },
                                            saveTranscript = {
                                                val saveScope = rememberCoroutineScope()
                                                remember(epoch, active?.accountId, saveScope, studyHost.files) {
                                                    HarmonyTranscriptSaver(epoch, active?.accountId, saveScope, studyHost.files)
                                                }
                                            },
                                            degree = { remember(schedule) { accounts.degree(epoch, teaching, schedule.screenCache) } },
                                            coupon = { coupon },
                                            couponSummary = { couponPage },
                                            openCertificateLink = { openBrowser(it, staticLink = true) },
                                            vpn = vpn, openVpn = ::web,
                                            legacyRoomTipRead = { keyValueStore("campus_hints").getBoolean("rooms", false) },
                                            faculty = {
                                                val transport = remember { FacultyKtor(campusPublicClient.engine) }
                                                DisposableEffect(transport) { onDispose { transport.close() } }
                                                val photos = remember(transport) { FacultyImages(transport) }
                                                MobileFaculty(remember(transport) { FacultyDirectSource(transport) }) { member, modifier ->
                                                    FacultyPhotoContent(
                                                        member, modifier, FacultyDirectSource.absoluteUrl(member.picUrl),
                                                        photos::cached, photos::load,
                                                    )
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                            val render: @Composable () -> Unit = {
                                val type =
                                    current.mobileGateType(false, nativeTab = tab != null && !routeTab, pinnedTab = routeTab)
                                if (type == null) pageContent() else {
                                    val online = type != LoginType.JIAOCAI || defaultNetworkOnline() != false
                                    SharedLoginGate(
                                        type = type,
                                        title = if (routeTab) BottomBarTabs.label(current) else
                                            AppServices.all.firstOrNull { it.route == current }?.title ?: type.label,
                                        cached = current.showsBeforeLogin(loggedIn, online),
                                        sessionKey = epoch, accountId = active?.accountId,
                                        hasCredentials = { loggedIn },
                                        isSiteReady = { accounts.isSiteReady(epoch, type) },
                                        awaitingMfaInput = accounts.mfa.awaitingMfaInput,
                                        startLogin = {
                                            val job = accounts.siteLogin(epoch, active?.accountId.orEmpty(), type)
                                            job::await
                                        },
                                        onBack = if (tab == null) ::back else null,
                                        content = pageContent,
                                    )
                                }
                            }
                            if (target == ShellTarget.App(AppRoute.Agent)) savedTabs.SaveableStateProvider("page:agent", render)
                            else if (tab == null) key(target) { render() }
                            else savedTabs.SaveableStateProvider(tab.id, render)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneHome(
    publicStats: Map<String, HomeStat>,
    refresh: MobileHomeRefresh?,
    audience: AccountType,
    nickname: String?,
    schedule: PhoneScheduleHost?,
    campusCard: PhoneCard,
    announcements: MobileBulletins,
    open: (AppRoute) -> Unit,
    courses: () -> Unit,
    profile: () -> Unit,
    settings: () -> Unit,
    paymentCode: suspend () -> String?,
): HomeHost {
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val visible = LocalPageVisible.current.value
    // 只读当前教务会话的内存缓存。回到首页时重读，不为首页额外请求教务。
    val cacheRevision = schedule?.cacheRevision?.collectAsState()?.value
    val sessionReady = schedule?.isLoggedIn == true
    val term = remember(schedule, sessionReady, visible, now, cacheRevision) {
        schedule?.takeIf { sessionReady }?.let {
            ScheduleCache.readCurrentTermSchedule(it.screenCache)
        }
    }
    val custom = if (schedule != null && term != null) {
        remember(schedule, term.code) {
            schedule.customCourses.observeByTerm(schedule.accountId, term.code)
        }.collectAsState(initial = emptyList()).value
    } else emptyList()
    val calendarRevision by PhoneCalendar.changes.collectAsState()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val calendarEvents = key(schedule, visible, now.date, calendarRevision) {
        produceState(emptyList<SystemCalendarEvent>(), lifecycle, term?.start) {
            if (visible && schedule != null && term?.start != null) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    try {
                        val (from, to) = SystemCalendarRules.queryWindow(now.date, 14)
                        value = schedule.systemCalendarEvents(from, to)
                        awaitCancellation()
                    } finally {
                        value = emptyList()
                    }
                }
            }
        }.value
    }
    val focus = remember(now, schedule, term, custom, calendarEvents, visible, cacheRevision) {
        val calendar = term?.start?.let { HomeHero.calendarSlots(calendarEvents, custom, it, now.date) }.orEmpty()

        HomeHero.mobileSchedule(
            courses = term?.courses.orEmpty() + custom.map { it.toCourseItem() },
            calendar = calendar,
            startOfTerm = term?.start,
            today = now.date,
            holidayDates = schedule?.takeIf { term?.start != null }?.let {
                runCatching { it.holidays.peekCached(it.screenCache).keys }.getOrDefault(emptySet())
            }.orEmpty(),
            now = now,
        )
    }
    val snapshot = schedule?.takeIf { sessionReady }?.let { campusCard.homeSnapshot(it.accountId) }
    val games = remember(GameStore.version) { MobileHomeSummaries.recentGames() }
    val stats = remember(schedule, sessionReady, snapshot, now, visible, cacheRevision, publicStats, games) {
        buildMap {
            games?.let { put(AppRoute.Games.id, it) }
            if (schedule == null || !sessionReady) {
                putAll(publicStats)
                return@buildMap
            }
            val cache = schedule.screenCache
            putAll(MobileHomeSummaries.collect(cache))
            putAll(publicStats)
            putAll(HomeScheduleStats.of(cache, ScheduleCache.readCurrentTerm(cache), now.date))
            if (snapshot != null) put(AppRoute.CampusCard.id, MobileHomeSummary.cardStat(snapshot))
        }
    }
    val card = remember(snapshot, now.date) { MobileHomeCardCache.fromSnapshot(snapshot, now.date) }
    val dial = com.xjtu.toolbox.platform.rememberPhoneDialer()
    return key(schedule, dial) {
        rememberMobileHome(
            refresh = refresh,
            paymentCode = paymentCode,
            today = now.date,
            audience = audience,
            nickname = nickname,
            fullName = null,
            fallbackName = schedule?.accountId,
            inboxAccountId = schedule?.accountId,
            loggedIn = schedule != null,
            schedule = focus,
            mealHint = remember(snapshot, now.date, now.hour) {
                mobileMealHint(snapshot, now)
            },
            stats = stats,
            card = card,
            bulletins = announcements.visible,
            navigate = open,
            courses = courses,
            profile = profile,
            settings = settings,
            dial = dial,
            onBulletinDismiss = announcements::dismiss,
            onBulletinTap = announcements::onHeroTap,
            showGlances = sessionReady,
        )
    }
}

private class PhoneSettings(
    private val agent: AgentHost,
    private val notices: NoticeDelivery,
    override val onOpenUrl: (String) -> Unit,
    private val scheduleNotifications: ScheduleNotifications,
    private val plugins: OhosPluginHost,
    private val refresh: () -> Unit,
) : MobileSettingsHost {
    override val pluginsPage: @Composable (() -> Unit) -> Unit = { onBack ->
        MobilePluginsPage(plugins, onBack, { plugins.open(AppRoute.PluginDetail(it)) })
    }
    override val versionText = "$PHONE_VERSION · HarmonyOS"
    override val hasChannelBanner = false
    override val hasSystemPalette = true
    override val serviceIcon = { route: AppRoute -> HomeIcons.of(route) }
    override val changelog = emptyList<ChangelogEntry>()
    override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
    override val launcherShortcutPreference: @Composable () -> Unit = {
        CouiPreferenceItem(
            title = "桌面快捷方式",
            summary = "长按桌面图标可打开付款码、小岱、日程和校园卡。长按菜单不支持重新排序。",
            icon = { SettingsIcon(Icons.Default.Apps, SettingsColors.Blue) },
        )
    }
    override val noticeSection: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val supported = scheduleNotifications.access != "unsupported"
        NoticeWatchPreferenceContent(
            state = NoticeWatchBinding.state,
            configured = { agent.loadConfig().isConfigured },
            labelsUseIdentity = false,
            onApply = notices::apply,
        ) { result ->
            val request: () -> Unit = { scope.launch { notices.requestPermission(result) } }
            request
        }
        DynamicSchedulePreferenceContent(
            enabled = scheduleNotifications.enabled,
            canPost = scheduleNotifications.access == "enabled",
            walkHint = scheduleNotifications.walkHint,
            onEnabledChange = { on -> scope.launch { scheduleNotifications.changeEnabled(on) } },
            onWalkHintChange = scheduleNotifications::changeWalkHint,
            openNotificationSettings = { scope.launch { scheduleNotifications.openSettings() } },
            timingSummary = "应用在前台时按课程时间切换，离开应用后系统会收起过期通知",
            grantedSettingsSummary = "可以在系统中管理应用通知",
            available = supported,
            unavailableSummary = if (supported) null else "当前系统无法隐藏锁屏课程详情，暂无法启用",
        )
        SystemCalendarReadPreferences(PhoneCalendar)
    }
    override val dataPrivacySection: @Composable () -> Unit = {
        MobileDataPrivacySection(
            readExamPlace = { com.xjtu.toolbox.widget.ScheduleCards.showExamPlace() },
            writeExamPlace = {
                com.xjtu.toolbox.widget.ScheduleCards.setShowExamPlace(it)
                Host.post("updateForms", "schedule")
            },
        )
    }
    override val updateSection = null
    override val onNetworkModeChanged = null
    override val agentPage: @Composable (() -> Unit) -> Unit = { AgentSettingsStandalone(agent, it) }
    override fun onAppearanceChanged() = refresh()
}
