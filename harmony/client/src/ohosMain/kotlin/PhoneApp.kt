package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.xjtu.toolbox.community.MobileCommunityPage
import com.xjtu.toolbox.feedback.*
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.sports.MobileSportsRunWebScreen
import com.xjtu.toolbox.nav.MobileJudge
import com.xjtu.toolbox.judge.judge
import com.xjtu.toolbox.game.OhosGameAudio
import com.xjtu.toolbox.game.board.LeaderboardApi
import com.xjtu.toolbox.game.board.LeaderboardHost
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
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
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.MobileLibrary
import com.xjtu.toolbox.library.focusTarget
import com.xjtu.toolbox.qrlogin.MobileQrLoginScreen
import com.xjtu.toolbox.lms.MobileLmsPage
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.jiaocai.MobileTextbookPage
import com.xjtu.toolbox.jiaocai.MobileTextbookReader
import com.xjtu.toolbox.jiaocai.importShelfPdf
import com.xjtu.toolbox.account.venues
import com.xjtu.toolbox.account.textbooks
import com.xjtu.toolbox.account.textbookLibrary
import com.xjtu.toolbox.main.*
import com.xjtu.toolbox.media.DownloadDirInfo
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.plugin.MobilePluginManagement
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.MobileCampusPage
import com.xjtu.toolbox.nav.MobileScores
import com.xjtu.toolbox.nav.MobileFaculty
import com.xjtu.toolbox.faculty.FacultyKtor
import com.xjtu.toolbox.faculty.FacultyDirectSource
import com.xjtu.toolbox.faculty.FacultyPhotoContent
import com.xjtu.toolbox.nav.MobileTextbookEntry
import com.xjtu.toolbox.platform.decodeImageFull
import com.xjtu.toolbox.platform.showBriefMessage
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

internal fun CoroutineScope.action(block: suspend () -> Unit) = launch {
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: Expired) { Host.notify("学校登录尚未完成或已过期") }
    catch (e: HostError) { Host.notify(e.message ?: "操作失败") }
    catch (_: Exception) { Host.notify("操作失败，请稍后重试") }
}

private val profile = BarTab.of(BottomTab.PROFILE).shellTab().target
private val firstPage = BarTab.of(BottomTab.HOME).shellTab().target

/** 只向共享应用提供窗口与账号服务。根布局、页面查找、返回和保存状态由 core 持有。 */
internal val phoneSession: @Composable (SettingsStore, () -> Unit) -> MobileSession = { settings, refreshAppearance ->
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
    bindPhoneAccount(
        identity, settings, refreshAppearance, lifecycle, vpn, handlers,
        rememberCoroutineScope(), remember { ScheduleNotifications() },
    )
}

private fun bindPhoneAccount(
    identity: AccountSnapshot,
    settings: SettingsStore,
    refreshAppearance: () -> Unit,
    lifecycle: Lifecycle,
    vpn: CampusWebVpnCodec,
    handlers: MutableStateFlow<Pair<AccountSnapshot, (Host.Intent) -> Unit>?>,
    windowScope: CoroutineScope,
    scheduleNotifications: ScheduleNotifications,
): MobileSession {
    val accounts = mobileAccounts
    val active = identity.active
    val accountType = active?.accountType ?: AccountType.UNDERGRADUATE
    val epoch = identity.epoch
    return MobileSession(
        key = epoch to active?.accountId, type = accountType,
        accountCount = identity.accounts.size, loggedIn = active != null,
        ready = identity.ready && !identity.unavailable,
    ) { navigator, mainTabs, target, search ->
        val scope = rememberCoroutineScope()
        val siteUsage = remember { com.xjtu.toolbox.data.SiteUsageStore() }
        val profileLogin = remember { ProfileLoginState() }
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
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && agent.isCurrentAccount() &&
                        agent.voiceAvailable(agent.loadConfig())
                },
                notify = ::showBriefMessage,
                autoSendTranscript = false,
                offlineRecognizer = {
                    if (agent.loadConfig().offlineVoice) ::transcribeOffline else null
                },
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
        val agentOwner = key(agent) { rememberMobilePageOwner() }
        DisposableEffect(epoch, active?.accountId) { onDispose { LibraryFocus.take() } }
        DisposableEffect(agentOwner) {
            onDispose {
                // Compose and incoming intents own these signals on main. Never race them
                // against cleanup in the credential store's IO dispatcher.
                AgentShareInbox.consumeOpen()
                AgentPendingPrompt.consume()?.abandon?.invoke()
            }
        }
        val studyOwner = key(epoch, active?.accountId) { rememberMobilePageOwner() }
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
        fun back() {
            if (!navigator.popBackStack()) mainTabs.select(BottomTab.HOME)
        }
        fun external(url: String) { scope.action { Host.call("external", url) } }
        val links = remember(scope) {
            object : androidx.compose.ui.platform.UriHandler {
                override fun openUri(uri: String) = external(uri)
            }
        }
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
            navigator.openMobileRoute(
                mainTabs, route, demo = false, demoActive = false,
                isOnline = ::defaultNetworkOnline, hasCredentials = { loggedIn },
                recordSiteUse = siteUsage::recordSiteUse, notify = ::showBriefMessage,
                search = search, onLanding = onLanding, showPayment = { showPaymentCode = true },
                browser = ::openBrowser,
                dexUnavailable = { Host.notify("此插件需要 Android DEX 运行环境") },
                webPlugin = { pluginId ->
                    val source = navigator.current
                    scope.action {
                        val record = webRecord(pluginId)
                        val webTarget = record.webTarget("https://" + WebVpnUrl.INSTITUTION, vpn::toVpnUrl)
                        val page = PhoneBrowser(webTarget.url, "", true, epoch, active?.accountId, webTarget)
                        if (page.current() && navigator.current == source && !identity.unavailable) {
                            browser = page
                            onLanding()
                            navigator.land(mainTabs, browserPage, asPage = true) { }
                        }
                    }
                },
            )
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
        val openSettingsWeb by rememberUpdatedState<(String) -> Unit>(::web)
        fun forwardToAgent(forward: AgentForward) = sendToPidai(forward, ::open, agent::isCurrentAccount)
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
            profileLogin.submit(windowScope, enabled = identity.ready && !identity.unavailable,
                rejected = { it is PasswordInvalidatedException },
            ) {
                accounts.loginFromProfile(username, password, accountType)
            }
        }
        fun loginSession() = MobileLoginSession(
            sessionKey = epoch, accountId = active?.accountId,
            hasCredentials = { loggedIn },
            isSiteReady = { type -> accounts.isSiteReady(epoch, type) },
            awaitingMfaInput = accounts.mfa.awaitingMfaInput,
            startLogin = { type ->
                val job = accounts.siteLogin(epoch, active?.accountId.orEmpty(), type)
                job::await
            },
        )
        val campusCard = remember { PhoneCard(accounts, epoch, active?.accountId) }
        val directory = remember { KtorDirectory(accounts, epoch, active?.accountId) }
        fun textbookLibraryFor(id: String) =
            accounts.textbookLibrary(epoch, id, textbookDisk(id), vpn::fromVpnUrl, ::decodeCampusText)

        val scanner: @Composable (() -> Unit, (LibrarySeatQr) -> Unit) -> Unit = { dismiss, onSeat ->
            val owner = homeAccount?.takeIf { homeReady }
            MobileQrLoginScreen(
                epoch = epoch, sessionKey = owner?.accountId,
                transport = { owner?.let { accounts.qrTransport(epoch, it.accountId) } },
                nickname = owner?.nickname, username = owner?.accountId.orEmpty(),
                camera = phoneQrCamera, onBack = dismiss, onLibrarySeat = onSeat,
            )
        }

        // 旧的已保存栈可能还包含运行时插件入口。只在该页真正位于栈顶时交回打开策略。
        val restorePlugin: @Composable (AppRoute) -> Unit = { route ->
            val visible = LocalPageVisible.current.value
            LaunchedEffect(route, visible) {
                if (visible && navigator.current == route && agent.isCurrentAccount()) {
                    back()
                    open(route)
                }
            }
        }
        MobileWindowBindings(
            open = ::open, login = ::loginSession, online = ::defaultNetworkOnline,
            scheduleKey = schedule, voice = voice,
            holdStart = { (::beginAgentVoice).takeIf { agent.voiceAvailable(agent.loadConfig()) } },
            overlays = {
                if (homeReady) announcements.Dialog()
                if (showPaymentCode && homeReady) {
                    val close = { showPaymentCode = false }
                    MobilePaymentOverlay(onDismiss = close, session = loginSession()) {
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
            },
            sheets = { FeedbackPromptSheet(AppFeedbackSource, PHONE_CODE, PHONE_VERSION) },
            toolsSearchBar = { ZyxfTabHeader(study) },
            content = {
                MobileContent(
                    profile = {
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
                            extraBottomPadding = bottom, isLoggingIn = profileLogin.busy,
                            loginProgress = profileLogin.progress,
                            canLogin = identity.ready && !identity.unavailable,
                            loginError = profileLogin.error, onLoginErrorChange = { profileLogin.error = it },
                            onRetryStorage = retryStorage,
                        )
                    },
                    home = {
                        val now = com.xjtu.toolbox.ui.rememberCampusNow()
                        val owner = homeAccount?.accountId?.takeIf { homeReady && schedule.isLoggedIn }
                        val snapshot = owner?.let { campusCard.homeSnapshot(it) }
                        val dashboard = rememberMobileDashboard(
                            owner = schedule, accountId = owner, now = now,
                            revision = schedule.cacheRevision.collectAsState().value to snapshot,
                            calendarRevision = PhoneCalendar.changes.collectAsState().value,
                            io = Dispatchers.Default,
                            cache = { owner?.let { schedule.screenCache } },
                            custom = { schedule.customCourses },
                            calendar = schedule::systemCalendarEvents,
                            holidays = schedule.holidays::peekCached,
                            snapshot = { snapshot },
                            notices = { NoticeWatchBinding.state.card().entries },
                            shelf = { textbookShelf.observeAll() },
                            publicStats = publicStats,
                            current = schedule.captureSession(),
                        )
                        MobileHomePage(
                            host = rememberMobileHome(
                                refresh = homeRefresh.takeIf { homeReady },
                                today = now.date, audience = accountType,
                                nickname = homeAccount?.nickname, fullName = null,
                                fallbackName = owner, inboxAccountId = owner, loggedIn = owner != null,
                                schedule = dashboard.schedule, mealHint = dashboard.mealHint,
                                stats = dashboard.stats, card = MobileHomeCardCache.fromSnapshot(snapshot, now.date),
                                bulletins = announcements.visible, navigate = ::open,
                                courses = { navigator.selectTab(mainTabs, BottomTab.COURSES, ::open) },
                                profile = { navigator.selectTab(mainTabs, BottomTab.PROFILE, ::open) },
                                settings = { homeSettings.value = true },
                                dial = com.xjtu.toolbox.platform.rememberPhoneDialer(),
                                onBulletinDismiss = announcements::dismiss,
                                onBulletinTap = announcements::onHeroTap,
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
                    },
                    pages = MobilePages(
                        plugins = { current -> MobilePluginManagement(current, plugins, ::back, ::open) },
                        plugin = restorePlugin,
                        pluginTools = restorePlugin,
                        webPlugin = restorePlugin,
                        accounts = {
                            MobileAccountManagerScreen(
                                accountManager = accounts, activeAccountId = active?.accountId,
                                accountPhoto = AccountPhotoSource { id ->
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
                                storageReady = identity.ready && !identity.unavailable,
                                hasCredentials = loggedIn,
                                accountsRevision = identity,
                                onOpenSettings = { open(AppRoute.Settings) },
                                notice = if (identity.unavailable) ACCOUNT_STORAGE_UNAVAILABLE else null,
                                onRetryNotice = retryStorage,
                                onBack = ::back,
                            )
                        },
                        browser = { _ ->
                            browser?.let { page ->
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
                                        vpn = vpn,
                                        isWebVpn = inVpn,
                                        progress = page.progress,
                                        desktop = page.desktop,
                                        siteDark = BrowserPreferences.darkChoice(page.url, darkTheme, page.siteDark),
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
                        },
                        bulletin = { current ->
                            MobileBulletinDetail(
                                current, PHONE_VERSION, PHONE_CODE, hasUpdater = false,
                                onBack = ::back, onOpenUrl = ::external,
                            )
                        },
                        schedule = {
                            val owner = key(schedule) { rememberMobilePageOwner() }
                            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                MobileSchedulePage(
                                    host = schedule, scrollBehavior = scrollBehavior, onNavigate = ::open,
                                    contentTopPadding = top, contentBottomPadding = bottom,
                                    header = scheduleHeader,
                                    onAuthExpiredBack = ::back, standaloneBack = if (tab == null) ::back else null,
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
                        },
                        scan = {
                            scanner(::back) { qr ->
                                if (navigator.current == AppRoute.QrScan && AccountContext.switchEpoch == epoch) {
                                    back()
                                    if (!accounts.state.value.unavailable && AccountContext.activeAccountId == active?.accountId) {
                                        navigate(AppRoute.Library) { LibraryFocus.request(qr.focusTarget()) }
                                    }
                                }
                            }
                        },
                        agent = {
                            MobileAgentPage(
                                scrollBehavior, ::back, tabHeader = agentHeader.takeIf { tab != null },
                                tabTopPadding = top,
                            ) { header, inset ->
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
                                    onTitleChange = header.onTitleChange, scrollBehavior = scrollBehavior,
                                    overlays = header.overlays,
                                    session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                    contentTopPadding = inset, onActionsChange = header.onActionsChange, onNavIconChange = header.onNavIconChange,
                                )
                            }
                        },
                        settings = {
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides links) {
                                com.xjtu.toolbox.demo.MobileSettingsPage(
                                    store = settings, versionName = PHONE_VERSION,
                                    hasCredentials = loggedIn, demo = false,
                                    onBack = ::back, onAppearanceChanged = { refreshAppearance() },
                                ) {
                                    remember(agent, notices, scheduleNotifications, plugins) {
                                        PhoneSettings(agent, notices, { openSettingsWeb(it) }, scheduleNotifications, plugins) { refreshAppearance() }
                                    }
                                }
                            }
                        },
                        game = { game ->
                            game.Content(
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
                        },
                        community = { current ->
                            val diagnostics = remember { FeedbackDeviceDiagnostics(feedbackVersionLabel, ::readFeedbackDevice) }
                            CompositionLocalProvider(
                                androidx.compose.ui.platform.LocalUriHandler provides links,
                                LocalFeedbackDeviceDiagnostics provides diagnostics,
                            ) {
                                MobileCommunityPage(
                                    route = current, demo = false,
                                    client = { checkNotNull(com.xjtu.toolbox.community.communityClient) },
                                    polls = { remember { MobileFeedbackPolls(PHONE_VERSION, PHONE_CODE, separateFeed = true) } },
                                    onBack = ::back, openUrl = ::external, navigate = ::open,
                                )
                            }
                        },
                        textbooks = { current ->
                            val accountId = active?.accountId
                            val entry = MobileTextbookEntry(current, accountId != null, ::open)
                            MobileTextbookPage(
                                catalog = remember(epoch, accountId) {
                                    accountId?.let { accounts.textbooks(epoch, ::decodeCampusText) }
                                },
                                library = remember(epoch, accountId) {
                                    accountId?.let(::textbookLibraryFor)
                                },
                                localPdf = remember(epoch, accountId) { HarmonyLocalPdfStore() },
                                shelf = textbookShelf,
                                cache = schedule.screenCache,
                                termTextbooks = remember(schedule) {
                                    object : com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks {
                                        override suspend fun currentTerm() = schedule.screenCache.currentTermTextbooks()
                                    }
                                },
                                onBack = ::back,
                                onOpenBook = entry.onOpenBook,
                                initialTab = entry.initialTab,
                                authExpiredRoute = entry.route, libraryKey = ":$epoch:${accountId.orEmpty()}",
                            ) { shelf ->
                                val importScope = rememberCoroutineScope()
                                val launch: () -> Unit = {
                                    importScope.launch {
                                        importShelfPdf(errorMessage = { (it as? HostError)?.message }) { importLocalPdf(shelf) }
                                    }
                                }
                                launch
                            }
                        },
                        reader = { current ->
                            val accountId = active?.accountId
                            MobileTextbookReader(
                                route = current, shelf = textbookShelf, onBack = ::back,
                                localPdf = remember(current.ssno, epoch, accountId) { HarmonyLocalPdfStore() },
                            ) { show ->
                                show(remember(current.ssno, epoch, accountId) {
                                    accountId?.let(::textbookLibraryFor)
                                })
                            }
                        },
                        report = {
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
                        },
                        fitness = {
                            if (active != null) {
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
                                    enrollYear = { accounts.studentYearsFor(epoch, accountId)?.grade },
                                    liveRunScreen = { onClose ->
                                        val launch by produceState<Result<String>?>(null, services) {
                                            value = services.runEntry(accountId)
                                        }
                                        val result = launch
                                        if (result == null) LoadingState(modifier = Modifier.fillMaxSize())
                                        else MobileSportsRunWebScreen(
                                            entry = { result.getOrThrow() }, onClose = onClose,
                                        ) { entry ->
                                            val close by rememberUpdatedState(onClose)
                                            val run = remember { RunWindow(accounts, epoch, accountId) { close(it) } }
                                            val page = remember { PhoneBrowser(entry, "", true, epoch, accountId, runWindow = run) }
                                            com.xjtu.toolbox.platform.KeepScreenOn(run.running && page.failure == null)
                                            com.xjtu.toolbox.platform.BackHandler { page.guardedBack() }
                                            LaunchedEffect(page, page.attempt) {
                                                snapshotFlow { page.bounds }.first { !it.isEmpty }
                                                if (page.show()) run.leave()
                                            }
                                            val dark = LocalIsDarkTheme.current
                                            LaunchedEffect(page, dark, page.pendingLeave, page.bounds, page.failure) {
                                                page.updateArea(dark)
                                            }
                                            PageScaffold(title = "实时乐跑", onBack = { page.guardedBack() }) { padding ->
                                                Box(Modifier.fillMaxSize().padding(padding.toPaddingValues())
                                                    .onGloballyPositioned { page.bounds = it.boundsInWindow() }) {
                                                    page.failure?.let { ErrorState(it, page::retry, modifier = Modifier.fillMaxSize()) }
                                                }
                                            }
                                            com.xjtu.toolbox.browser.BrowserLeaveDialog(
                                                page.pendingLeave != null, SportsRunWeb.LEAVE_MESSAGE,
                                                page::dismissLeave, page::confirmLeave,
                                            )
                                        }
                                    },
                                )
                            }
                        },
                        official = {
                            OfficialServicesDirectoryScreen(
                                vm = androidx.lifecycle.viewmodel.compose.viewModel {
                                    OfficialServicesDirectoryViewModel(directory)
                                },
                                onBack = ::back, onOpen = ::web, resolveOffCampus = { directory.offCampus(settings.networkMode) },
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
                        },
                        lms = { current ->
                            MobileLmsPage(
                                route = current, source = foregroundLms,
                                onBack = ::back, navigate = ::open, onAskAgent = ::forwardToAgent,
                                videoPlayer = lmsPlayer, cacheStore = lmsCache, files = studyHost.files,
                            )
                        },
                        study = {
                            if (tab != null) ZyxfTabContent(study, scrollBehavior, top, bottom, ::locateDownload)
                            else ZyxfStandalonePage(study, ::back, ::locateDownload)
                        },
                        downloads = { current ->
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
                        },
                        campus = { current ->
                            MobileCampusPage.pages.getValue(current).Content(
                                onBack = ::back, onNavigate = ::open, onAskAgent = ::forwardToAgent,
                                library = { provide ->
                                    provide(MobileLibrary(
                                        source = library.source,
                                        onBookingChanged = library::publishBooking,
                                        reAuthenticate = { accounts.withAccount(epoch) { it.refreshLibraryLogin() } },
                                        scanner = scanner,
                                    ))
                                },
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
                        },
                    ),
                )
            },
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
        MobilePluginManagement(AppRoute.Plugins, plugins, onBack, plugins::open)
    }
    override val versionText = "$PHONE_VERSION · HarmonyOS"
    override val hasChannelBanner = false
    override val hasSystemPalette = true
    override val serviceIcon = { route: AppRoute -> HomeIcons.of(route) }
    override val launcherShortcutPreference: @Composable () -> Unit = { LauncherPreference() }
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
            grantedSettingsSummary = "上课或最近半小时确认在馆时，普通教务通知静默，重要提醒保留。全局勿扰请在系统设置中搜索「勿扰模式」并自行配置情景。",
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
