package com.xjtu.toolbox.harmony

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import kotlinx.datetime.toInstant
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Icon as MiuixIcon
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.community.MobileCommunityPage
import com.xjtu.toolbox.feedback.*
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.sports.MobileSportsRunWebScreen
import com.xjtu.toolbox.sports.publishFitness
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
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.buildPhoneSettingsArchiveZip
import com.xjtu.toolbox.archive.phoneArchiveImportLedger
import com.xjtu.toolbox.archive.phoneArchiveImportTarget
import com.xjtu.toolbox.archive.pickPhoneArchiveEntries
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.attendance.attendance
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.MobileBrowserToolbar
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.bulletin.MobileBulletinDetail
import com.xjtu.toolbox.calendar.SchoolCalendarImageSlot
import com.xjtu.toolbox.nav.MobileCard
import com.xjtu.toolbox.inbox.refreshInboxBooking
import com.xjtu.toolbox.nav.MobileInbox
import com.xjtu.toolbox.home.*
import com.xjtu.toolbox.jwapp.StoreJwappScoreCache
import com.xjtu.toolbox.officialservices.*
import com.xjtu.toolbox.webvpn.*
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.library.MobileLibrary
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
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.plugin.MobilePluginManagement
import com.xjtu.toolbox.plugin.webTarget
import com.xjtu.toolbox.plugin.webVpnEnabled
import com.xjtu.toolbox.plugin.PluginWebStatusPage
import com.xjtu.toolbox.browser.BrowserReturnPositions
import com.xjtu.toolbox.plugin.homeServices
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
    val vpn = remember { CampusWebVpnCodec(::webVpnAesCfb128) }
    val identity by accounts.state.collectAsState()
    LaunchedEffect(accounts) { accounts.restore() }
    val active = identity.active
    DisposableEffect(accounts) {
        com.xjtu.toolbox.inbox.InboxWidgetHook.onTodosChanged = {
            Host.post("updateForms", "TodoCard")
            Host.post("updateForms", "SmartCard")
        }
        com.xjtu.toolbox.cache.SavedPagesHost.open = { accountId ->
            val epoch = AccountContext.switchEpoch
            val owner = accountId.orEmpty()
            val files = PrivateScheduleStorage(owner) {
                val snapshot = mobileAccounts.state.value
                snapshot.ready && !snapshot.unavailable &&
                    AccountContext.switchEpoch == epoch &&
                    owner != com.xjtu.toolbox.account.DEMO_ACCOUNT_ID &&
                    if (owner.isEmpty()) snapshot.active == null && AccountContext.activeAccountId == null
                    else mobileAccounts.ownsSession(epoch, owner)
            }
            KeyValueScheduleCacheStore(com.xjtu.toolbox.platform.FileStore(), timetable = files)
        }
        installStudySeatHooks()
        onDispose {
            com.xjtu.toolbox.cache.SavedPagesHost.open = null
            com.xjtu.toolbox.inbox.InboxWidgetHook.onTodosChanged = null
            clearStudySeatHooks()
        }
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
        val remindersReady = identity.ready && !identity.unavailable && (active == null || committedEpoch == epoch)
        LaunchedEffect(lifecycle, epoch, active?.accountId, remindersReady) {
            if (remindersReady) bindLocalReminders(lifecycle, epoch, active?.accountId)
        }
        val homeAccount = active?.takeIf { committedEpoch == epoch && epoch == AccountContext.switchEpoch && it.accountId == AccountContext.activeAccountId }
        homeAccount?.let { owner ->
            BindMobileHomeSessionWarmup(
                epoch, owner.accountId, mainTabs.bar, siteUsage, lifecycle,
                online = ::defaultNetworkOnline,
                canRefresh = { accounts.canRefreshSilently(epoch, owner.accountId) },
                probe = { site ->
                    accounts.withAccount(epoch) {
                        it.warmExistingSite(site, renewOnMiss = true)
                        it.keepAliveWebVpn()
                    }
                },
            )
        }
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
        val coupon = remember(epoch) { accounts.coupons(epoch, interactive = true) }
        val lmsIdentity = remember(epoch) { LmsIdentity() }
        fun lmsSource(
            interactive: Boolean, files: HarmonyLmsFiles? = null, replays: HarmonyReplayDownloads? = null,
        ) = PhoneLms(Transport { url, body ->
            accounts.withAccount(epoch) { it.requestLms(url, body, interactive) }
        }, lmsIdentity, files, replays, postReceipt = { receipt ->
            accounts.withAccount(epoch) { it.markLmsRead(receipt) }
        }) { request ->
            accounts.withAccount(epoch) { campusPublicClient.readLmsReplay(request) }
        }
        val lms = remember(epoch) { lmsSource(interactive = false) }
        val lmsPlayer = remember(epoch, active?.accountId) {
            val owner = active?.accountId
            HarmonyVideoPlayer { owner != null && accounts.ownsSession(epoch, owner) }
        }
        val library = remember(epoch, active?.accountId, windowScope) {
            PhoneLibrary(accounts, epoch, active?.accountId, windowScope)
        }
        val quietEnabled by bulletinQuietChanges.collectAsState()
        LaunchedEffect(library, lifecycle, quietEnabled, homeAccount?.accountId, identity.unavailable) {
            if (quietEnabled && homeAccount != null && !identity.unavailable) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    withContext(Dispatchers.IO) { library.refreshQuietSeatWhileActive() }
                }
            }
        }
        val teaching = remember(epoch, active?.accountId) { accounts.timetable(epoch, interactive = false) }
        val agent = remember(epoch, active?.accountId, identity.ready && !identity.unavailable) {
            PhoneAgent(epoch, active?.accountId.orEmpty())
        }
        SideEffect {
            agent.greetingName = homeAccount?.nickname.orEmpty().ifBlank { hello?.name.orEmpty() }
        }
        val notices = remember(agent, windowScope) { NoticeDelivery(agent, windowScope) }
        LaunchedEffect(notices, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { notices.observeCommunity() }
                launch { notices.campus.reconcile() }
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
        val campusCard = remember(accounts, epoch, active?.accountId) { PhoneCard(accounts, epoch, active?.accountId) }
        val noticeSource = remember(schedule) { com.xjtu.toolbox.notification.KtorNoticeSource(campusPublicClient) }
        val foreground = com.xjtu.toolbox.agent.rememberForegroundSession(lifecycle)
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
        key(scheduleNotifications.settingsRevision) {
            BindForegroundScheduleNotice(
                scheduleNotifications.controls.enabled, scheduleNotifications.controls.walkHint, scheduleNoticeSource,
                scheduleNotifications::refreshAccess, scheduleNotifications::show,
            )
        }
        LaunchedEffect(
            lifecycle, schedule, scheduleNotifications.settingsRevision,
            scheduleNotifications.controls.enabled, scheduleNoticeSource,
            active?.accountId, identity.ready, identity.unavailable,
        ) {
            val source = scheduleNoticeSource
            val enabled = scheduleNotifications.controls.enabled
            val isCurrent = { accounts.ownsSession(epoch, schedule.accountId) }
            if (source == null) {
                if (active == null && identity.ready && !identity.unavailable) {
                    scheduleNotifications.syncProxyReminders(
                        events = emptyList(),
                        nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                        enabled = false,
                        current = { AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == null },
                    )
                }
                return@LaunchedEffect
            }
            if (!enabled) {
                scheduleNotifications.syncProxyReminders(
                    events = emptyList(),
                    nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                    enabled = false,
                    current = isCurrent,
                )
                return@LaunchedEffect
            }
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val canPost = scheduleNotifications.refreshAccess()
                if (!canPost || !isCurrent()) {
                    scheduleNotifications.syncProxyReminders(
                        events = emptyList(),
                        nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds(),
                        enabled = false,
                        current = isCurrent,
                    )
                    return@repeatOnLifecycle
                }
                combine(schedule.cacheRevision, com.xjtu.toolbox.schedule.KeyValueCustomCourseStore.revisions) { a, b -> a to b }
                    .collect {
                        if (!isCurrent()) return@collect
                        val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                        val term = ScheduleCache.readCurrentTerm(schedule.screenCache)
                        if (term == null) {
                            scheduleNotifications.syncProxyReminders(emptyList(), nowMs, enabled = false, current = isCurrent)
                            return@collect
                        }
                        val termStart = ScheduleCache.readStartDate(schedule.screenCache, term)
                        val baseCourses = ScheduleCache.readOptimizedCourses(schedule.screenCache, term, Long.MAX_VALUE)
                            ?: ScheduleCache.readRawCourses(schedule.screenCache, term, Long.MAX_VALUE).orEmpty()
                        val custom = schedule.customCourses.observeByTerm(schedule.accountId, term).first()
                        val exams = ScheduleCache.readExams(schedule.screenCache, term).orEmpty()
                        val holidays = schedule.holidays.peekCached(schedule.screenCache).keys
                        val events = ScheduleProxyReminderPlan.eventsFromSchedule(
                            courses = baseCourses + custom.map { it.toCourseItem() },
                            termStart = termStart,
                            exams = exams,
                            holidays = holidays,
                            nowMs = nowMs,
                            digest = { casSha256(it.encodeToByteArray()).toHexString().lowercase() },
                        )
                        scheduleNotifications.syncProxyReminders(events, nowMs, enabled = true, current = isCurrent)
                    }
            }
        }
        val couponPage = remember(schedule) { MobileHomeSummaries.coupons(schedule.screenCache) }
        val publicFeeds = schedule.publicFeeds
        val homeReady = identity.ready && !identity.unavailable && (!loggedIn || homeAccount != null)
        val homeRefresh = remember(schedule, homeReady) { MobileHomeRefresh() }
        LaunchedEffect(schedule, homeReady) {
            val owner = homeAccount?.accountId ?: return@LaunchedEffect
            if (!homeReady || defaultNetworkOnline() == false) return@LaunchedEffect
            val current = schedule.captureSession()
            withContext(Dispatchers.IO) {
                if (!accounts.canRefreshSilently(epoch, owner) ||
                    ScheduleCache.isComplete(schedule.screenCache)
                ) return@withContext
                try {
                    ensureScheduleCache(
                        schedule.screenCache, teaching, term = null, studentId = owner,
                        isCurrent = current,
                        fetchCourses = { schedule.fetchSchedule(teaching, it, userInitiated = false).courses },
                        holidays = { schedule.holidays.peekCached(schedule.screenCache) },
                    )
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // The schedule page can retry through its existing login gate.
                }
            }
        }
        val reports = remember(schedule, homeAccount?.accountId, publicFeeds.calendar) {
            PhoneReportArchives(homeAccount?.accountId, publicFeeds.calendar, schedule.captureSession())
        }
        val accountFeeds = remember(schedule, homeReady) {
            homeAccount?.takeIf { homeReady }?.let { owner ->
                val current = { accounts.ownsSession(epoch, owner.accountId) }
                val publish: (() -> Unit) -> Unit = { write ->
                    accounts.withIdentityLock { if (current()) write() }
                }
                val sources = PhoneHomeSources(accounts, epoch, owner.accountId, schedule.screenCache)
                val fitnessSource = phoneFitnessSource(accounts, epoch, interactive = false)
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
                    attendance = sources::attendance,
                    cachedAttendance = sources::cachedAttendance,
                    scores = sources::scores,
                    degree = sources::degree,
                    library = sources::library,
                    cachedLibrary = sources::cachedLibrary,
                    cachedTermReport = reports::cachedHomeStat,
                    fitness = { loadFitnessHome(fitnessSource) },
                    campusCard = { refreshHomeCampusCard(campusCard.homeSource(), owner.accountId, current) },
                )
            }
        }
        val homePreview = rememberHomePreview(
            schedule, homeAccount?.accountId?.takeIf { homeReady && schedule.isLoggedIn },
            schedule.screenCache, schedule.cacheRevision, schedule.captureSession(),
            accountType = accountType,
        )
        val publicStats = rememberPublicHomeStats(
            community = remember(homeReady, navigator.current == AppRoute.Main) {
                if (homeReady) com.xjtu.toolbox.community.SecureGithubSession.available() else null
            },
            accountFeeds = accountFeeds,
            termReport = reports::homeStat,
            accountType = accountType,
            validated = { accounts.recentlyValidated(epoch, it) },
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
                    withContext(Dispatchers.Main.immediate) { lmsSource(interactive = true).activityDetail(activity) }
                }
            }
        }
        val foregroundLms = remember(studyHost, epoch, replayDownloads) {
            val files = active?.accountId?.let { HarmonyLmsFiles(accounts, epoch, it, studyHost.files) }
            lmsSource(interactive = true, files, replayDownloads)
        }
        val installedOnState = produceState<kotlinx.datetime.LocalDate?>(null) { value = loadInstallDate() }
        LaunchedEffect(agent, homeAccount?.accountId) {
            val id = homeAccount?.accountId
            syncWebDavDeferredSchedule(id, agent::isCurrentAccount)
            if (id != null) syncPidaiDeferredSchedule(id, agent::isCurrentAccount)
        }
        DisposableEffect(accounts, scope) {
            val callback: () -> Unit = { scope.action { accounts.applyNetworkMode() } }
            Host.onNetworkChanged = callback
            onDispose { if (Host.onNetworkChanged === callback) Host.onNetworkChanged = null }
        }
        DisposableEffect(agent, schedule, library, homeAccount?.accountId, loggedIn, profileData, accountType, campusCard, lms, foreground, studyHost, foregroundLms) {
            if (homeAccount != null && agent.isCurrentAccount()) {
                val docReader = HarmonyAgentDocReader(config = agent::loadConfig, current = agent::isCurrentAccount)
                val docCache = com.xjtu.toolbox.agent.AgentDocumentCache()
                agent.onPidaiTasksChanged = {
                    scope.launch { syncPidaiDeferredSchedule(homeAccount.accountId, agent::isCurrentAccount) }
                }
                agent.termWeekProvider = {
                    runCatching { ScheduleCache.currentWeek(schedule.screenCache) }.getOrNull()
                }
                agent.loginKeyValue = "$loggedIn|${homeAccount.accountId}"
                agent.mfaSource = accounts.mfa.activeMfaRequest.let { flow ->
                    kotlinx.coroutines.flow.flow {
                        flow.collect { req -> emit(req?.let { com.xjtu.toolbox.agent.AgentMfaRequest(it.siteName) }) }
                    }
                }
                val agentLocate: suspend () -> Pair<Double, Double>? = {
                    if (!agent.isCurrentAccount()) null
                    else foregroundFix(500)?.takeIf { agent.isCurrentAccount() }
                }
                val appSettings = com.xjtu.toolbox.agent.AgentAppSettings(
                    settings, accountType, refreshAppearance,
                    networkChanged = { scope.action { accounts.applyNetworkMode() } },
                )
                val lmsQueries = com.xjtu.toolbox.agent.LmsAgentQueries(
                    lms, schedule.screenCache,
                    storedDues = { com.xjtu.toolbox.lms.LmsDeadlineCache.load(homeAccount.accountId) },
                    readAttachment = { name, bytes, args ->
                        val doc = docReader.read(
                            name = name,
                            bytes = bytes,
                            pages = args.argStr("pages"),
                            mode = args.argStr("mode") ?: "auto",
                            textOffset = args.argInt("text_offset") ?: 0,
                            query = args.argStr("query"),
                        )
                        doc.text to doc.images
                    },
                )
                val lmsSaveQueries = com.xjtu.toolbox.agent.LmsAgentQueries(
                    foregroundLms, schedule.screenCache,
                    storedDues = { com.xjtu.toolbox.lms.LmsDeadlineCache.load(homeAccount.accountId) },
                )
                agent.academicQueries = com.xjtu.toolbox.agent.AcademicQueries(
                    modules = com.xjtu.toolbox.agent.mobileAgentModules(
                        schedule.publicFeeds.bus,
                        accounts.degree(epoch, teaching, schedule.screenCache, interactive = false),
                        homeAccount.accountId, agent::isCurrentAccount,
                        locate = agentLocate,
                        venue = { accounts.venues(epoch, ::decodeCampusText) },
                        isVenueLoginFailure = { it is Expired || it is AuthExpiredException },
                    ) + CommunityPostAgentTools,
                    appGuide = { com.xjtu.toolbox.agent.APP_GUIDE },
                    advisor = { com.xjtu.toolbox.agent.advisorContactText(profileData?.value) },
                    publicProfile = { if (agent.isCurrentAccount()) profileData?.value else null },
                    cachedStudentInfo = {
                        accounts.withIdentityLock {
                            val owner = homeAccount.accountId
                            if (!agent.isCurrentAccount() || !accounts.ownsSession(epoch, owner)) {
                                throw com.xjtu.toolbox.auth.StaleSessionOperation()
                            }
                            if (owner.isBlank() || owner == com.xjtu.toolbox.account.DEMO_ACCOUNT_ID) null
                            else com.xjtu.toolbox.profile.StudentInfoCache.cachedPublic(
                                KeyValueScheduleCacheStore(com.xjtu.toolbox.profile.StudentInfoCache.publicStore(owner))
                            )
                        }
                    },
                    todoAccount = homeAccount.accountId,
                    allowTodoWrite = true,
                    memory = agent.memory(),
                    settings = { args ->
                        accounts.withIdentityLock {
                            if (!agent.isCurrentAccount()) throw com.xjtu.toolbox.auth.StaleSessionOperation()
                            appSettings.query(args)
                        }
                    },
                    calendarSharing = PhoneCalendar.supportsAgentCalendar,
                    schedule = { name, args -> schedule.agentScheduleQuery(name, args, foreground) },
                    addScheduleEvent = { args ->
                        mobileAddScheduleEvent(
                            args = args,
                            accountId = homeAccount.accountId,
                            cache = schedule.screenCache,
                            customCourses = schedule.customCourses,
                            current = agent::isCurrentAccount,
                            ensureSchedule = {
                                val currentTerm = ScheduleCache.readCurrentTerm(schedule.screenCache)
                                if (currentTerm == null || ScheduleCache.readStartDate(schedule.screenCache, currentTerm) == null) {
                                    val api = schedule.source
                                    if (api != null && schedule.isOnline() && agent.isCurrentAccount()) {
                                        try {
                                            ensureScheduleCache(
                                                schedule.screenCache, api, term = null, studentId = homeAccount.accountId,
                                                isCurrent = agent::isCurrentAccount,
                                                fetchCourses = { schedule.fetchSchedule(api, it, userInitiated = false).courses },
                                                holidays = { schedule.holidays.peekCached(schedule.screenCache) },
                                            )
                                        } catch (e: Exception) {
                                            if (e is CancellationException || e is AccountSwitchedFailure) throw e
                                            // Fall through to existing cache check / error reply.
                                        }
                                    }
                                }
                                null
                            },
                            onAdded = schedule::onScheduleSynced,
                        )
                    },
                    readCurrentPage = { args ->
                        readAgentCurrentPage(
                            args,
                            imageDataUri = agent::imageDataUri,
                            captureScreenshot = {
                                val entry = com.xjtu.toolbox.ui.components.PidaiPageContext.current()
                                val allowed = (entry?.screenshotAllowed() ?: true) && navigator.current !is AppRoute.Accounts
                                if (!allowed || !agent.isCurrentAccount()) null else agentPageSnapshot(privacyBlocked = false)
                            },
                        )
                    },
                    saveFile = { args ->
                        if (!agent.isCurrentAccount()) throw StaleSessionOperation()
                        when (args.argStr("source")) {
                            "zyxf" -> {
                                val id = args.argInt("file_id")?.takeIf { it > 0 }
                                if (id == null) {
                                    ToolReply.missing("file_id")
                                } else {
                                    try {
                                        val ref = studyHost.saver.save(id)
                                        if (ref != null) "ok: saved; file_id: $id; where: 我的 → 下载管理"
                                        else ToolReply.failed("save_file", "download")
                                    } catch (e: Exception) {
                                        if (e is CancellationException || e is SessionExpiredFailure || e is AccountSwitchedFailure) throw e
                                        ToolReply.failed("save_file", "download")
                                    }
                                }
                            }
                            "lms" -> lmsSaveQueries.saveAttachment(args, foregroundLms::saveDownload)
                            else -> ToolReply.badValue("source", "zyxf/lms")
                        }
                    },
                    grades = { term -> readAgentGrades(accounts, epoch, term) },
                    calendar = { args ->
                        kotlinx.coroutines.withContext(Dispatchers.IO) {
                            com.xjtu.toolbox.agent.CalendarAgentQueries(schedule.screenCache, schedule.publicFeeds.calendar).query(args)
                        }
                    },
                    textbooks = schedule::agentTextbooksQuery,
                    notices = com.xjtu.toolbox.agent.AgentNoticeQueries(
                        schedule.screenCache,
                        { com.xjtu.toolbox.agent.AgentNoticeQueries.profileSources(accountType, profileData?.value) },
                        { sites, deadline -> noticeSource.mergedWithin(sites, 1, deadline) },
                        noticeSource::search,
                    )::query,
                    liveRoomStatus = com.xjtu.toolbox.emptyroom.RoomSource.LIVE in schedule.roomTools.availableSources,
                    hasRoomLocation = true,
                    rooms = { args -> com.xjtu.toolbox.agent.RoomAgentQueries.query(
                        schedule.roomTools, args,
                        preferredCampus = agent.memory().all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() },
                        profileCampus = profileData?.value?.campusName,
                        here = agentLocate,
                        reasonOf = { com.xjtu.toolbox.error.FriendlyError.of(it, "查询") },
                    ) },
                    yellowPage = { query, category, limit -> com.xjtu.toolbox.agent.yellowPageAgentQuery(
                        schedule.publicFeeds.yellowPage, query, category, limit,
                    ) },
                    schoolCourses = { args -> readAgentSchoolCourses(accounts, epoch, homeAccount.accountId, args) },
                    attendance = { limit -> readAgentAttendance(accounts, epoch, homeAccount.accountId, schedule.screenCache, limit) },
                    fitness = { year -> readAgentFitnessScore(accounts, epoch, homeAccount.accountId, year) },
                    coupons = { status -> readAgentCoupons(accounts, epoch, homeAccount.accountId, schedule.screenCache, status) },
                    switchLibraryCampus = true,
                    library = { args ->
                        library.agentAvailabilityWithCampusSwitch(
                            args,
                            preferredCampus = agent.memory().all().firstOrNull { (k, _) -> "校区" in k }?.second?.takeIf { it.isNotBlank() },
                        )
                    },
                    card = { days, detail -> com.xjtu.toolbox.agent.CardAgentQuery.query(
                        campusCard.homeSource(), schedule.screenCache, days, detail, agent::isCurrentAccount,
                    ) },
                    activity = { args -> readAgentActivities(accounts, epoch, homeAccount.accountId, args) },
                    activityWrite = { action, id ->
                        writeAgentActivity(accounts, epoch, homeAccount.accountId, action, id, isCurrent = agent::isCurrentAccount)
                    },
                    materials = ::readAgentZyxf,
                    readZyxfFile = { args ->
                        val fileId = args.argInt("file_id")?.takeIf { it > 0 }
                            ?: return@AcademicQueries com.xjtu.toolbox.agent.ScheduleAgentResult(ToolReply.missing("file_id"))
                        val loaded = docCache.getOrLoad("zyxf:$fileId") {
                            readAgentZyxfBytes(fileId)?.let { (name, bytes) ->
                                com.xjtu.toolbox.agent.AgentDocumentCache.Document(name, bytes)
                            }
                        } ?: return@AcademicQueries com.xjtu.toolbox.agent.ScheduleAgentResult(ToolReply.failed("read_zyxf_file", "download_or_too_large"))
                        val doc = docReader.read(
                            name = loaded.name,
                            bytes = loaded.bytes,
                            pages = args.argStr("pages"),
                            mode = args.argStr("mode") ?: "auto",
                            textOffset = args.argInt("text_offset") ?: 0,
                            query = args.argStr("query"),
                        )
                        if (doc.images.isNotEmpty()) {
                            kotlinx.coroutines.currentCoroutineContext()[com.xjtu.toolbox.agent.AgentCallSink]?.images?.addAll(doc.images)
                        }
                        com.xjtu.toolbox.agent.ScheduleAgentResult(doc.text)
                    },
                    canReadFiles = true,
                    faculty = ::readAgentFaculty,
                    lms = lmsQueries::query,
                    welcome = { now ->
                        val p = profileData?.value?.takeIf { agent.isCurrentAccount() }
                        val chatterProfile = p?.let { info ->
                            fun date(raw: String) = raw.take(10).takeIf { it.length == 10 }
                                ?.let { runCatching { kotlinx.datetime.LocalDate.parse(it) }.getOrNull() }
                            val birth = date(info.birthdate)
                            val stage = if (info.grade in 1990..2100 && info.schoolingLen in 1..10) {
                                val year = now.date.year - info.grade + if (now.date.month.ordinal + 1 >= 9) 1 else 0
                                ChatterFacts.Stage(year, info.schoolingLen, graduate = info.academyName.isBlank())
                            } else null
                            ChatterFactsLoader.Profile(
                                birthday = birth,
                                zodiac = birth?.let { com.xjtu.toolbox.termreport.zodiacOf(it.month.ordinal + 1, it.dayOfMonth) },
                                stage = stage,
                                enrolledOn = date(info.enterSchoolDate),
                            )
                        }
                        cachedWelcomeFacts(
                            now, agent.accountId, schedule.screenCache, schedule.customCourses,
                            schedule.holidays, agent::isCurrentAccount,
                            installedOn = installedOnState.value,
                            profile = chatterProfile,
                        )
                    },
                )
            }
            onDispose {
                agent.academicQueries = null
                agent.termWeekProvider = null
                agent.loginKeyValue = ""
                agent.mfaSource = null
            }
        }
        val study: ZyxfBrowseViewModel = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = studyOwner) {
            ZyxfBrowseViewModel(studyHost)
        }
        var showPaymentCode by remember(epoch, active?.accountId, identity.unavailable) { mutableStateOf(false) }
        val homeSettings = remember(epoch, active?.accountId) { mutableStateOf(false) }
        fun back() {
            mainTabs.pageBack(navigator::popBackStack)
        }
        fun external(url: String) { scope.action { val ignored = openExternalBrowser(url); if (!ignored) Unit } }
        val links = remember(scope) {
            object : androidx.compose.ui.platform.UriHandler {
                override fun openUri(uri: String) = external(uri)
            }
        }
        val bulletinScope = key(agent) { rememberCoroutineScope() }
        val updates = remember(agent) { phoneUpdates(PHONE_VERSION, PHONE_CODE, marketEnabled = APPGALLERY_CHANNEL, current = agent::isCurrentAccount) }
        val announcements = remember(agent, bulletinScope) {
            MobileBulletins(PHONE_VERSION, PHONE_CODE, bulletinScope, openUrl = ::external, updates = updates,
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
        val directory = remember(schedule, accounts) {
            KtorDirectory(accounts, epoch, active?.accountId, schedule.screenCache)
        }
        // Return from a child page without saving URLs in navigation state or restoring a revoked plugin.
        val pluginPositions = remember(epoch, active?.accountId, identity.ready, identity.unavailable) {
            BrowserReturnPositions()
        }
        SideEffect {
            pluginPositions.retain(navigator.backStack)
        }
        val browserPage = AppRoute.Browser()
        var browser by remember(epoch, active?.accountId) { mutableStateOf<PhoneBrowser?>(null) }
        LaunchedEffect(navigator.current, navigator.backStack.size, browser) {
            if (navigator.current == browserPage && browser == null) navigator.popBackStack()
            if (browserPage !in navigator.backStack) browser = null
        }
        fun openBrowser(
            route: AppRoute.Browser,
            staticLink: Boolean = false,
            handoff: BrowserSessionHandoff? = null,
            parent: PhoneBrowser? = null,
            followLinks: Boolean = false,
            publicEntry: String? = null,
            sessionScope: BrowserLoginScope? = null,
            onOpened: () -> Unit = {},
        ) {
            if (route.url.isBlank()) return
            val destination = BrowserDestination(route.url, route.then)
            // An explicitly handed-off URL has already been selected by its source.
            val gateway = sessionScope?.forceGateway == true || !staticLink && handoff == null &&
                accounts.browserUsesGateway(epoch, active?.accountId, destination.site)
            val targets = runCatching { destination.resolve(gateway, vpn) }.getOrElse {
                showBriefMessage(BrowserDestination.CONVERSION_ERROR)
                return
            }
            val defaultScope = if (
                parent == null && sessionScope == null && handoff == null && !staticLink && active != null &&
                com.xjtu.toolbox.browser.isSchoolHost(com.xjtu.toolbox.browser.browserHost(targets.url)) &&
                !com.xjtu.toolbox.browser.isVenueBrowserFlow(destination.initialHost, destination.destinationHost)
            ) BrowserLoginScope.SCHOOL_WHITELIST else sessionScope
            val session = if (parent != null && active != null) {
                directory.browserSession(targets.url, BrowserLoginScope.DIRECTORY_TAP)
            } else defaultScope?.let { directory.browserSession(targets.url, it) } ?: handoff
            val originRect = if (parent == null) {
                com.xjtu.toolbox.nav.ExpandOrigins.originOf(AppRoute.Browser::class)?.let { origin ->
                    val bounds = origin.bounds
                    OverlayOriginRect(bounds.left, bounds.top, bounds.width, bounds.height, origin.cornerPx).sanitized()
                }
            } else null
            browser = PhoneBrowser(targets.url, targets.then, staticLink, epoch, active?.accountId,
                handoff = session, exports = studyHost.files, parentPage = parent, publicEntry = publicEntry,
                followLinks = followLinks, originRect = originRect, canContinue = targets::canContinue)
            if (parent == null) navigator.land(mainTabs, browserPage, asPage = true) { }
            onOpened()
        }
        fun navigate(
            route: AppRoute,
            handoff: BrowserSessionHandoff? = null,
            sessionScope: BrowserLoginScope? = null,
            asPage: Boolean = false,
            scannedSeat: com.xjtu.toolbox.library.LibraryFocus.Request? = null,
            onLanding: () -> Unit,
        ) {
            navigator.openMobileRoute(
                mainTabs, route, demo = false, demoActive = false,
                isOnline = ::defaultNetworkOnline, hasCredentials = { loggedIn },
                recordSiteUse = siteUsage::recordSiteUse, notify = ::showBriefMessage,
                search = search, asPage = asPage, onLanding = onLanding, scannedSeat = scannedSeat, showPayment = { showPaymentCode = true },
                browser = { page, directory -> openBrowser(page, directory, handoff, followLinks = directory, sessionScope = sessionScope, onOpened = onLanding) },
                dexUnavailable = { Host.notify("此插件需要 Android DEX 运行环境") },
            )
        }
        fun open(route: AppRoute) = navigate(route) {}
        fun openAsPage(route: AppRoute) = navigate(route, asPage = true) {}
        var pendingLmsNoticeAck by remember { mutableStateOf<Triple<AppRoute.Lms, String, List<String>>?>(null) }
        val lmsNoticeAckState = remember { com.xjtu.toolbox.notification.LmsNoticeAckState() }
        LaunchedEffect(navigator.current, active?.accountId) {
            val pending = pendingLmsNoticeAck
            if (pending != null && (pending.first != navigator.current || pending.second != active?.accountId)) {
                pendingLmsNoticeAck = null
            }
            lmsNoticeAckState.retainOnly(navigator.current, active?.accountId)
        }
        val pluginNavigate by rememberUpdatedState<(AppRoute) -> Unit>(::open)
        val plugins = remember {
            OhosPluginHost(
                navigate = { pluginNavigate(it) },
                onSitesInvalidated = { accounts.unregisterPluginSites(it) },
            )
        }
        LaunchedEffect(plugins) { plugins.reconcileInactive() }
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
        val openAgentLatest by rememberUpdatedState<(AppRoute) -> Unit>(::open)
        DisposableEffect(agent, homeAccount?.accountId) {
            val engine = if (homeAccount != null && agent.isCurrentAccount()) {
                AgentInsightEngine(agent) { prompt, snapshot ->
                    if (agent.isCurrentAccount()) {
                        AgentPendingPrompt.offer(
                            AgentPendingPrompt.Pending(prompt, snapshot, isCurrent = agent::isCurrentAccount),
                        )
                        openAgentLatest(AppRoute.Agent)
                    }
                }
            } else {
                AgentInsights.None
            }
            AgentInsightHub.insights = engine
            onDispose {
                if (AgentInsightHub.insights === engine) AgentInsightHub.insights = AgentInsights.None
            }
        }
        fun locateDownload(uri: String) = open(AppRoute.DownloadManager(focusFileUri = uri))
        val handleIntent: (Host.Intent) -> Unit = { intent ->
            if (agent.isCurrentAccount() && intent.generation == Host.launches.generation()) {
                if (intent.shared) {
                    if (intent.images.isEmpty()) {
                        if (agent.receiveSharedText(intent.text)) open(AppRoute.Agent)
                    } else {
                        scope.launch {
                            if (agent.receiveShared(intent.text, intent.images)) open(AppRoute.Agent)
                        }
                    }
                } else if (com.xjtu.toolbox.notification.LmsNoticeHandoff.tokenFromUri(intent.text) != null) {
                    val token = checkNotNull(com.xjtu.toolbox.notification.LmsNoticeHandoff.tokenFromUri(intent.text))
                    val owner = active?.accountId
                    val target = com.xjtu.toolbox.notification.LmsNoticeHandoff.forOwner(owner).consume(token)
                    val route = target?.route ?: AppRoute.Lms(messages = true)
                    if (target != null && owner != null) {
                        if (navigator.current == route && lmsNoticeAckState.isResolved(route, owner) && agent.isCurrentAccount()) {
                            com.xjtu.toolbox.inbox.InboxStore.markRead(target.inboxIds, owner)
                        } else {
                            pendingLmsNoticeAck = Triple(route, owner, target.inboxIds)
                        }
                    }
                    open(route)
                } else if (!notices.handle(intent.text, ::open, ::forwardToAgent)) {
                    val link = com.xjtu.toolbox.nav.XjtuDeepLink.parse(intent.text)
                    if (link == null) {
                        val shortcut = intent.text.takeIf { it.startsWith("xjtu://") }
                            ?.let { uri -> LauncherShortcutPreferences.candidates().firstOrNull { it.route.id == uri.removePrefix("xjtu://") }?.route }
                        if (shortcut != null) open(shortcut) else Host.notify("无法识别该链接")
                    } else {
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
            if (composedIdentity.ready && !composedIdentity.unavailable) Host.launches.restored(composedIdentity.epoch)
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
        val renderBrowser: @Composable (PhoneBrowser, () -> Boolean) -> Unit = { page, isVisible ->
            val visible = isVisible() && identity.ready && !identity.unavailable
            fun ownsPage() = isVisible() && page.current()
            val darkTheme = LocalIsDarkTheme.current
            // Compose owns Back while the child is mounting or hidden behind an error.
            if (page.parentPage != null) {
                com.xjtu.toolbox.platform.BackHandler(visible && !page.menuOpen) {
                    if (ownsPage()) {
                        browser = page.parentPage
                    }
                }
            }
            LaunchedEffect(page, visible, page.attempt) {
                if (!visible) return@LaunchedEffect
                snapshotFlow { page.bounds }.first { !it.isEmpty }
                if (ownsPage() && page.show(lmsIdentity) && ownsPage()) {
                    if (page.parentPage != null) browser = page.parentPage else back()
                }
            }
            LaunchedEffect(page, page.requestedLink, visible) {
                val link = page.takeLink() ?: return@LaunchedEffect
                if (visible && ownsPage()) {
                    openBrowser(AppRoute.Browser(link), parent = page)
                }
            }
            SideEffect { page.updateArea(darkTheme) }
            val share = rememberShareLink()
            val openOriginal: (() -> Unit)? = page.publicEntry?.let { entry ->
                { if (ownsPage()) external(entry) }
            }
            val displayedUrl = page.actionLocation
            fun useLink(action: (String) -> Unit) {
                if (!ownsPage() || displayedUrl != page.actionLocation) return
                val link = page.actionUrl(vpn)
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
                    onClose = { if (ownsPage()) back() },
                    onRefresh = page::retry,
                    onToggleDesktop = page::toggleDesktop,
                    onToggleSiteDark = page::toggleDark,
                    onShare = { useLink { share(page.shareTitle(it), it) } },
                    onAskAgent = {
                        useLink { link ->
                            AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
                                AgentForward.webPageQuestion(page.shareTitle(link), link, includeLink = true),
                                draftOnly = true, isCurrent = agent::isCurrentAccount,
                            ))
                            open(AppRoute.Agent)
                        }
                    },
                    onUseWebVpn = if (page.canUseVpn && !inVpn) {
                        {
                            useLink { url ->
                                openBrowser(
                                    AppRoute.Browser(vpn.toVpnUrl(url)),
                                    sessionScope = BrowserLoginScope.SCHOOL_WHITELIST,
                                )
                            }
                        }
                    } else null,
                    onExternal = openOriginal ?: { useLink(::external) },
                    opensOriginalEntry = openOriginal != null,
                    onMenuExpandedChange = { page.menuOpen = it },
                )
                Box(Modifier.fillMaxWidth().weight(1f).onGloballyPositioned {
                    page.bounds = it.boundsInWindow()
                }) {
                    page.failure?.let { message ->
                        com.xjtu.toolbox.browser.MobileBrowserError(message, page::retry, openOriginal, Modifier.fillMaxSize())
                    }
                }
            }
        }
        val pokes = remember(agent) { PidaiPokeState() }
        val rejectedAccounts by CasGate.rejectedAccounts.collectAsState()
        val authReopenAt = remember(epoch, active?.accountId) { mutableMapOf<String, Long>() }
        val onAuthExpired: (AppRoute, () -> Unit) -> Unit = { route, onBack ->
            val type = route.loginType
            val owner = homeAccount?.accountId
            val now = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val last = authReopenAt[route.id]
            when {
                type == null || owner == null -> onBack()
                last != null && now - last <= 2_000L -> onBack()
                last != null && now - last <= 30_000L -> {
                    scope.launch { accounts.invalidateSite(epoch, type) }
                    showBriefMessage("重新登录后仍然无法访问，请稍后再试")
                    onBack()
                }
                else -> {
                    authReopenAt[route.id] = now
                    onBack()
                    scope.launch {
                        accounts.invalidateSite(epoch, type)
                        if (accounts.ownsSession(epoch, owner)) {
                            delay(250L)
                            if (accounts.ownsSession(epoch, owner)) open(route)
                        }
                    }
                }
            }
        }
        val proactiveSource = remember(agent, schedule, homeAccount?.accountId) {
            com.xjtu.toolbox.main.MobileProactiveSource(
                isCurrent = agent::isCurrentAccount,
                schedule = schedule,
                accountId = homeAccount?.accountId,
                installedOn = { installedOnState.value },
                libraryPendingAction = { owner, now ->
                    val timer = loadLibraryTimer(owner) ?: return@MobileProactiveSource null
                    val remaining = timer.deadlineEpochMs?.let {
                        ((it - kotlinx.datetime.LocalDateTime(now.date, now.time)
                            .toInstant(com.xjtu.toolbox.util.CampusTimeZone).toEpochMilliseconds()) / 60_000L)
                            .coerceAtLeast(0L)
                    }
                    if (remaining != null && remaining <= 10L) "${timer.kind.label}即将到期（${timer.seatId}）" else null
                },
            )
        }
        val pidaiEnv = remember(agent, proactiveSource) {
            com.xjtu.toolbox.main.MobilePidaiStageEnv(
                captureSessionFn = { agent::isCurrentAccount },
                voiceKeyFn = { agent.loadConfig().voiceKey },
                voiceAvailableFn = { agent.voiceAvailable(agent.loadConfig()) },
                proactive = proactiveSource,
            )
        }
        val agentPushPreferences: @Composable () -> Unit = {
            com.xjtu.toolbox.main.MobilePidaiPushPreferences(
                onScheduleSync = {
                    homeAccount?.accountId?.let { id ->
                        scope.launch { syncPidaiDeferredSchedule(id, agent::isCurrentAccount) }
                    }
                },
            )
        }
        MobileWindowBindings(
            pokes = pokes,
            open = ::open, login = ::loginSession, online = ::defaultNetworkOnline,
            scheduleKey = schedule, voice = voice,
            holdStart = { (::beginAgentVoice).takeIf { agent.voiceAvailable(agent.loadConfig()) } },
            accountId = homeAccount?.accountId,
            passwordRejected = homeAccount?.accountId?.let { it in rejectedAccounts } == true,
            onAuthExpired = onAuthExpired,
            pidaiEnv = pidaiEnv,
            proactiveSource = proactiveSource,
            hoverAgent = { onNavigate, onClose ->
                val hoverHeader = remember { AgentPageHeader() }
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
                MobileAgentScreen(
                    heroLine = com.xjtu.toolbox.agent.ProactiveBubbleHost.heroLine,
                    heroPokes = com.xjtu.toolbox.agent.ProactiveBubbleHost.heroPokes,
                    host = agent,
                    onNavigate = { route -> onClose(); onNavigate(route) },
                    extraBottomPadding = 0.dp,
                    onToolNavigate = { route ->
                        var accepted = false
                        navigate(route) { accepted = true }
                        accepted
                    },
                    imagePicker = picker,
                    voiceInput = voice,
                    header = hoverHeader,
                    scrollBehavior = null,
                    session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                    contentTopPadding = 0.dp,
                    appearanceSection = { com.xjtu.toolbox.main.AgentAppearancePreferences(agent, pushPreferences = agentPushPreferences) },
                    pushPreferences = agentPushPreferences,
                )
            },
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
                        val status = owner?.let { id ->
                            accounts.readySites(epoch, id)?.let { sites ->
                                key(sites) {
                                    val ready by sites.collectAsState()
                                    val mode = settings.networkMode
                                    var online by remember { mutableStateOf<Boolean?>(null) }
                                    var onCampus by remember(mode) { mutableStateOf<Boolean?>(null) }
                                    val revision = homeRefresh.manualRevision
                                    var checked by remember(homeRefresh) { mutableLongStateOf(0L) }
                                    com.xjtu.toolbox.ui.VisiblePageEffect(mode to revision) {
                                        online = defaultNetworkOnline()
                                        onCampus = try {
                                            accounts.withAccount(epoch) { it.displayOnCampus(mode, online, force = checked != revision) }
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: AccountSwitchedException) {
                                            null
                                        } catch (_: AuthExpiredException) {
                                            null
                                        }
                                        checked = revision
                                    }
                                    mobileHomeStatus(true, online, mode, onCampus, settings.allSitesViaWebVpn,
                                        isReady = ready::contains)
                                }
                            }
                        }
                        val snapshot = owner?.let { campusCard.homeSnapshot(it) }
                        val revision = schedule.cacheRevision.collectAsState().value
                        val preview = (if (owner == null) HomePreview.Empty else homePreview)
                            .display(publicStats, snapshot, now.date, revision)
                        val dashboard = rememberMobileDashboard(
                            owner = schedule, accountId = owner, now = now,
                            revision = revision to snapshot,
                            calendarRevision = PhoneCalendar.changes.collectAsState().value,
                            io = Dispatchers.Default,
                            cache = { owner?.let { schedule.screenCache } },
                            custom = { schedule.customCourses },
                            calendar = schedule::systemCalendarEvents,
                            holidays = schedule.holidays::peekCached,
                            snapshot = { snapshot },
                            notices = { NoticeWatchBinding.state.card().entries },
                            shelf = { textbookShelf.observeAll() },
                            initialStats = preview.initialStats,
                            publicStats = preview.publicStats,
                            current = schedule.captureSession(),
                        )
                        // Keep the next cold start on the same account-bound snapshot as Android.
                        // This is a shared cache contract, not a site-specific Harmony branch.
                        LaunchedEffect(owner, epoch, dashboard.previewLoaded, dashboard.stats) {
                            if (owner != null && dashboard.previewLoaded && schedule.captureSession()()) {
                                withContext(Dispatchers.Default) {
                                    if (schedule.captureSession()()) {
                                        MobileHomeSummaries.writeSnapshot(schedule.screenCache, dashboard.stats)
                                    }
                                }
                            }
                        }
                        MobileHomePage(
                            host = rememberMobileHome(
                                refresh = homeRefresh.takeIf { homeReady },
                                statusLine = status,
                                pluginServices = plugins.homeServices(),
                                channelBadge = homeChannel(PHONE_VERSION)?.takeIf { settings.showChannelBanner }
                                    ?.let { HomeChannelBadge(it, PHONE_VERSION) },
                                today = now.date, audience = accountType,
                                nickname = homeAccount?.nickname, fullName = hello?.name,
                                fallbackName = owner, inboxAccountId = owner, loggedIn = owner != null,
                                studySeatAccount = if (!homeReady) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else owner,
                                schedule = dashboard.schedule, mealHint = dashboard.mealHint,
                                stats = dashboard.stats, card = preview.card,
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
                        webPlugin = { route ->
                            val signal = LocalPageVisible.current
                            val visible = { navigator.isVisibleRoute(mainTabs, route, tab?.id, signal.value) }
                            if (visible() && identity.ready && !identity.unavailable) {
                                key(route, epoch, active?.accountId) {
                                    var page by remember { mutableStateOf<PhoneBrowser?>(null) }
                                    var failure by remember { mutableStateOf<String?>(null) }
                                    var pluginName by remember { mutableStateOf("插件") }
                                    LaunchedEffect(Unit) {
                                        try {
                                            val session = webRecord(route.pluginId)
                                            if (!visible()) return@LaunchedEffect
                                            pluginName = session.record.manifest.name
                                            check(session.current())
                                            if (active == null && (session.record.manifest.webVpn == "required" ||
                                                    WebVpnUrl.isWebVpnUrl(session.record.manifest.webStartUrl))) {
                                                failure = "这个插件需要先登录校园账号才能使用 WebVPN。"
                                                return@LaunchedEffect
                                            }
                                            val useVpn = active != null && session.record.webVpnEnabled()
                                            val declaredSites = session.record.manifest.casSites.filter {
                                                it.id in session.record.manifest.webCasSites
                                            }
                                            val entry = session.record.webTarget(
                                                WebVpnUrl.GATEWAY_ORIGIN, vpn::toVpnUrl, demo = active == null,
                                            )
                                            val previous = pluginPositions.take(route, session.record)
                                            val startUrl = previous ?: entry.url
                                            val pluginHandoff = if (active != null && (useVpn || declaredSites.isNotEmpty())) {
                                                try {
                                                    accounts.preparePluginWebSession(
                                                        epoch, active.accountId, session.record, throughVpn = useVpn,
                                                    )
                                                } catch (cancel: CancellationException) {
                                                    throw cancel
                                                } catch (_: Exception) {
                                                    if (useVpn) {
                                                        failure = "WebVPN 没登录上，校园账号可能过期了"
                                                        return@LaunchedEffect
                                                    }
                                                }
                                                if (!visible() || !session.current() ||
                                                    !accounts.ownsSession(epoch, active.accountId)) {
                                                    return@LaunchedEffect
                                                }
                                                val allowedCookieHosts = if (useVpn) {
                                                    listOf(WebVpnUrl.INSTITUTION)
                                                } else {
                                                    declaredSites
                                                        .flatMap { site ->
                                                            site.domains.ifEmpty {
                                                                listOfNotNull(casUrlOrNull(site.entryUrl)?.host)
                                                            }
                                                        }
                                                        .map { it.lowercase().removePrefix(".").removeSuffix(".") }
                                                        .filter { host ->
                                                            host.isNotEmpty() &&
                                                                host != "login.xjtu.edu.cn" &&
                                                                host != "cas.xjtu.edu.cn" &&
                                                                isSchoolCookieSubdomain(host)
                                                        }
                                                        .distinct()
                                                        .take(32)
                                                }
                                                if (allowedCookieHosts.isNotEmpty()) {
                                                    allowedCookieHosts to BrowserSessionHandoff(
                                                        destination = startUrl,
                                                        current = {
                                                            visible() && session.current() &&
                                                                accounts.ownsSession(epoch, active.accountId)
                                                        },
                                                    ) {
                                                        accounts.pluginWebBrowserCookies(
                                                            epoch,
                                                            active.accountId,
                                                            session.record,
                                                            startUrl,
                                                            useVpn,
                                                            allowedCookieHosts.toSet(),
                                                        )
                                                    }
                                                } else {
                                                    null
                                                }
                                            } else {
                                                null
                                            }
                                            val opened = PhoneBrowser(
                                                startUrl, "", true, epoch, active?.accountId,
                                                target = entry,
                                                plugin = session,
                                                pluginVisible = visible,
                                                handoff = pluginHandoff?.second,
                                                pluginCookieHosts = pluginHandoff?.first,
                                            )
                                            page = opened
                                            try {
                                                session.awaitRemoval()
                                            } finally {
                                                if (session.current() && navigator.backStack.any { it === route } &&
                                                    opened.actionUrl(vpn) != null) {
                                                    pluginPositions.save(route, session.record, opened.url)
                                                }
                                            }
                                            page = null
                                            failure = "插件已变更，请重新打开"
                                        } catch (cancel: CancellationException) {
                                            throw cancel
                                        } catch (_: Exception) {
                                            failure = "请检查插件是否已安装、已启用且文件完整"
                                        }
                                    }
                                    val current = page
                                    if (current == null) PluginWebStatusPage(pluginName, failure, ::back)
                                    else renderBrowser(current, visible)
                                }
                            }
                        },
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
                                renderBrowser(page) { navigator.current == browserPage && browser === page }
                            }
                        },
                        bulletin = { current ->
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides links) {
                                MobileBulletinDetail(
                                    current, PHONE_VERSION, PHONE_CODE, updates = updates,
                                    onBack = ::back, onOpenUrl = { openBrowser(AppRoute.Browser(it), staticLink = true) },
                                )
                            }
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
                                    systemCalendarPanel = { load, export, dismiss ->
                                        com.xjtu.toolbox.settings.SystemCalendarPanelContent(
                                            load, dismiss,
                                            rememberPicker = { phoneIcsPicker(it) },
                                            onExport = export,
                                            preferences = { SystemCalendarReadPreferences(PhoneCalendar) },
                                        )
                                    },
                                )
                            }
                        },
                        scan = {
                            scanner(::back) { qr ->
                                if (navigator.current == AppRoute.QrScan && AccountContext.switchEpoch == epoch) {
                                    com.xjtu.toolbox.qrlogin.openScannedSeat(qr, ::back) { request ->
                                        if (!accounts.state.value.unavailable && AccountContext.activeAccountId == active?.accountId) {
                                            navigate(AppRoute.Library, scannedSeat = request) {}
                                        }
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
                                MobileAgentScreen(
                                    heroLine = pokes.heroLine, heroPokes = pokes.heroPokes,
                                    host = agent, onNavigate = ::open, extraBottomPadding = bottom,
                                    onToolNavigate = { route ->
                                        var accepted = false
                                        navigate(route) { accepted = true }
                                        accepted
                                    },
                                    imagePicker = picker, voiceInput = voice,
                                    header = header, scrollBehavior = scrollBehavior,
                                    session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                    contentTopPadding = inset,
                                    appearanceSection = { com.xjtu.toolbox.main.AgentAppearancePreferences(agent, pushPreferences = agentPushPreferences) },
                                    pushPreferences = agentPushPreferences,
                                )
                            }
                        },
                        settings = {
                            CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides links) {
                                com.xjtu.toolbox.demo.MobileSettingsPage(
                                    store = settings, versionName = PHONE_VERSION,
                                    hasCredentials = loggedIn, demo = false,
                                    onBack = ::back, onAppearanceChanged = { refreshAppearance() },
                                    dataPrivacySection = {
                                        MobileDataPrivacySection(
                                            archive = {
                                                val archiveSession = agent.captureSession()
                                                val restoreScope = rememberCoroutineScope()
                                                com.xjtu.toolbox.settings.FullArchiveImportPreference(
                                                    current = archiveSession,
                                                    pick = ::pickPhoneArchiveEntries,
                                                    ledger = phoneArchiveImportLedger(),
                                                    skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
                                                    skipCredentialStores = true,
                                                    targetOf = { manifest -> phoneArchiveImportTarget(manifest, archiveSession) },
                                                ) {
                                                    com.xjtu.toolbox.ui.skin.AppSkins.reload()
                                                    schedule.onScheduleSynced()
                                                    refreshAppearance()
                                                }
                                                val remoteHost = remember(archiveSession) {
                                                    createHarmonyRemoteBackupHost(allowCredentials = false)
                                                }
                                                com.xjtu.toolbox.archive.remote.WebDavBackupPreference(remoteHost, restoreScope) {
                                                    com.xjtu.toolbox.ui.skin.AppSkins.reload()
                                                    schedule.onScheduleSynced()
                                                    refreshAppearance()
                                                }
                                            },
                                            cacheAndDiagnostics = {
                                                androidx.compose.runtime.key(schedule) {
                                                    MobileCachePreference(
                                                        visit = { clear -> withContext(Dispatchers.IO) { schedule.visitCache(clear) } },
                                                        refresh = { Host.post("updateForms", "") },
                                                    )
                                                }
                                            },
                                            readExamPlace = { com.xjtu.toolbox.widget.ScheduleCards.showExamPlace() },
                                            writeExamPlace = {
                                                com.xjtu.toolbox.widget.ScheduleCards.setShowExamPlace(it)
                                                Host.post("updateForms", "schedule")
                                            },
                                        )
                                    },
                                ) {
                                    remember(agent, notices, scheduleNotifications, plugins, schedule) {
                                        PhoneSettings(agent, updates, notices, { openSettingsWeb(it) }, scheduleNotifications, plugins, schedule::visitCache, schedule,
                                            onNetworkModeChanged = { scope.action { accounts.applyNetworkMode() } },
                                            syncWebDavSchedule = { scope.launch { syncWebDavDeferredSchedule(agent.accountId, agent::isCurrentAccount) } },
                                            syncPidaiSchedule = { scope.launch { syncPidaiDeferredSchedule(agent.accountId, agent::isCurrentAccount) } },
                                        ) { refreshAppearance() }
                                    }
                                }
                            }
                        },
                        game = { game ->
                            game.Content(
                                back = ::back, navigate = ::open,
                                lobby = {
                                    val ble = remember { OhosBleGatt() }
                                    val nearLink = remember { OhosNearLink() }
                                    val foreground = LocalPageVisible.current.value
                                    DisposableEffect(ble, nearLink, foreground) {
                                        onDispose {
                                            nearLink.close()
                                            ble.close()
                                        }
                                    }
                                    remember(ble, nearLink) {
                                        com.xjtu.toolbox.game.net.MobileOnlineLobby(
                                            ble = ble,
                                            camera = phoneQrCamera,
                                            permission = { result ->
                                                LaunchedEffect(ble, nearLink) {
                                                    val bleGranted = ble.requestPermission()
                                                    if (bleGranted) nearLink.requestPermission()
                                                    result(bleGranted)
                                                }
                                            },
                                            nearLink = nearLink,
                                        )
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
                                com.xjtu.toolbox.community.LocalCommunityDeviceDiagnostics provides diagnostics,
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
                            val installed by produceState<kotlinx.datetime.LocalDate?>(null) { value = loadInstallDate() }
                            val env = remember(epoch, active?.accountId, schedule, reports) {
                                HarmonyReportEnvironment(active?.accountId, accountType, schedule, campusCard,
                                    accounts, epoch, reports) { installed }
                            }
                            TermReportPage(env, onBack = ::back, onNavigate = ::openAsPage,
                                logoDataUri = ::loadReportLogo, showDebugExamples = false) { report, busy, refresh, load ->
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
                                val page = com.xjtu.toolbox.sports.MobileFitnessPage(
                                    accountId, epoch, schedule.screenCache, teaching = { teaching },
                                    current = { accounts.ownsSession(epoch, accountId) }, navigate = ::open,
                                ) { stat ->
                                    scope.action {
                                        accountFeeds?.refreshState?.publishFitness(schedule.screenCache, stat,
                                            publishIfCurrent = { write ->
                                                accounts.withIdentityLock {
                                                    if (accounts.ownsSession(epoch, accountId)) write()
                                                }
                                            })
                                    }
                                }
                                com.xjtu.toolbox.sports.MobileCampusSportsScreen(
                                    services.sports, services.fitness, page.accountKey,
                                    onBack = ::back,
                                    onOpenWeb = page::openWeb,
                                    onScoreLoaded = page::scoreLoaded,
                                    loadTermStart = page.calendar::start,
                                    writeStore = writes,
                                    enrollYear = { accounts.studentYearsFor(epoch, accountId)?.grade },
                                    liveRunScreen = { onClose ->
                                        val visible = LocalPageVisible.current.value && identity.ready && !identity.unavailable
                                        if (visible && accounts.ownsSession(epoch, accountId)) key(epoch, accountId) {
                                            val launch by produceState<Result<String>?>(null, services) {
                                                value = services.runEntry(accountId)
                                            }
                                            var webUi by remember(accountId) { mutableStateOf<com.xjtu.toolbox.plugin.VerifiedWebUiScript?>(null) }
                                            var webUiLoaded by remember(accountId) { mutableStateOf(false) }
                                            LaunchedEffect(accountId) {
                                                webUi = plugins.readSportsRunUi()
                                                webUiLoaded = true
                                            }
                                            var darkScreenActive by remember(accountId) { mutableStateOf(true) }
                                            var bgLocationEnabled by remember(accountId) {
                                                mutableStateOf(SportsRunPreferences.bgLocationBridgeEnabled())
                                            }
                                            var showBgBridgeConfirm by remember { mutableStateOf(false) }
                                            var runFailed by remember(accountId) { mutableStateOf(false) }
                                            val result = launch
                                            if (result == null || !webUiLoaded) LoadingState(modifier = Modifier.fillMaxSize())
                                            else MobileSportsRunWebScreen(
                                                entry = { result.getOrThrow() },
                                                onClose = onClose,
                                                darkScreenActive = darkScreenActive && !runFailed,
                                                onUnlockDarkScreen = { darkScreenActive = false },
                                            ) { entry ->
                                                val close by rememberUpdatedState(onClose)
                                                val colors = MiuixTheme.colorScheme
                                                val bgArgb = colors.background.toArgb()
                                                val fgArgb = colors.onSurface.toArgb()
                                                val primaryArgb = colors.primary.toArgb()
                                                val dark = LocalIsDarkTheme.current
                                                val latestBg by rememberUpdatedState(bgArgb)
                                                val latestFg by rememberUpdatedState(fgArgb)
                                                val latestPrimary by rememberUpdatedState(primaryArgb)
                                                val latestDark by rememberUpdatedState(dark)
                                                val run = remember {
                                                    RunWindow(accounts, epoch, accountId) { close(it) }
                                                }
                                                val page = remember {
                                                    PhoneBrowser(
                                                        entry, "", true, epoch, accountId,
                                                        runWindow = run,
                                                        pageScript = webUi?.let { ext ->
                                                            { url ->
                                                                ext.buildInvocation(
                                                                    url,
                                                                    latestBg,
                                                                    latestFg,
                                                                    latestPrimary,
                                                                    latestDark,
                                                                )
                                                            }
                                                        },
                                                    ).apply {
                                                        darkCover = darkScreenActive
                                                        bgLocationBridge = bgLocationEnabled
                                                    }
                                                }
                                                com.xjtu.toolbox.platform.KeepScreenOn(run.running && page.failure == null)
                                                com.xjtu.toolbox.platform.BackHandler { page.guardedBack() }
                                                LaunchedEffect(page, page.attempt) {
                                                    snapshotFlow { page.bounds }.first { !it.isEmpty }
                                                    if (page.show()) run.leave()
                                                }
                                                LaunchedEffect(page, page.failure) {
                                                    runFailed = page.failure != null
                                                }
                                                LaunchedEffect(page, dark, page.pendingLeave, page.bounds, page.failure, darkScreenActive, bgLocationEnabled) {
                                                    page.darkCover = darkScreenActive && page.failure == null
                                                    page.bgLocationBridge = bgLocationEnabled
                                                    page.updateArea(dark)
                                                }
                                                LaunchedEffect(page, bgArgb, fgArgb, primaryArgb, dark, page.failure) {
                                                    if (page.failure == null) page.syncPageScript()
                                                }
                                                PageScaffold(
                                                    title = "实时乐跑",
                                                    subtitle = if (bgLocationEnabled) "后台定位（实验）已开启" else null,
                                                    onBack = { page.guardedBack() },
                                                    actions = {
                                                        com.xjtu.toolbox.sports.SportsRunToolbarActions(
                                                            bgLocationEnabled = bgLocationEnabled,
                                                            onEnableDarkScreen = { darkScreenActive = true },
                                                            onToggleBgLocation = {
                                                                if (bgLocationEnabled) {
                                                                    bgLocationEnabled = false
                                                                    SportsRunPreferences.setBgLocationBridgeEnabled(false)
                                                                } else {
                                                                    showBgBridgeConfirm = true
                                                                }
                                                            },
                                                        )
                                                    },
                                                ) { padding ->
                                                    Box(Modifier.fillMaxSize().padding(padding.toPaddingValues())
                                                        .onGloballyPositioned { page.bounds = it.boundsInWindow() }) {
                                                        page.failure?.let { ErrorState(it, page::retry, modifier = Modifier.fillMaxSize()) }
                                                    }
                                                }
                                                com.xjtu.toolbox.sports.SportsBgLocationConfirmDialog(
                                                    show = showBgBridgeConfirm,
                                                    onDismiss = { showBgBridgeConfirm = false },
                                                    onConfirm = {
                                                        showBgBridgeConfirm = false
                                                        bgLocationEnabled = true
                                                        SportsRunPreferences.setBgLocationBridgeEnabled(true)
                                                    },
                                                )
                                                com.xjtu.toolbox.browser.BrowserLeaveDialog(
                                                    page.pendingLeave != null, SportsRunWeb.LEAVE_MESSAGE,
                                                    page::dismissLeave, page::confirmLeave,
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        },
                        official = {
                            val visible = LocalPageVisible.current
                            OfficialServicesDirectoryScreen(
                                vm = androidx.lifecycle.viewmodel.compose.viewModel {
                                    OfficialServicesDirectoryViewModel(directory)
                                },
                                onBack = ::back,
                                onOpen = { url ->
                                    directory.openInBrowser(url, { visible.value }) { destination ->
                                        navigate(
                                            AppRoute.Browser(destination),
                                            directory.browserSession(destination, BrowserLoginScope.DIRECTORY_TAP),
                                        ) {}
                                    }
                                },
                                warmUpKey = directory,
                                warmUpSso = directory::warmUpSso,
                                resolveOffCampus = { directory.offCampus(settings.networkMode) },
                                toVpnUrl = vpn::toVpnUrl, cleartextAllowed = { false },
                                showMessage = Host::notify,
                                renderIcon = { url, tint, modifier, loaded ->
                                    val icon by produceState(directory.cachedIcon(url), url, directory) {
                                        if (value == null) value = directory.icon(url)
                                    }
                                    SideEffect { loaded(icon != null) }
                                    icon?.let { androidx.compose.foundation.Image(it, null, modifier, colorFilter = tint) }
                                },
                                onOpenSuperApp = {
                                    val superAppUrl = com.xjtu.toolbox.officialservices.OfficialServicesQuery.ORIGIN
                                    directory.openInBrowser(superAppUrl, { visible.value }) { destination ->
                                        navigate(
                                            AppRoute.Browser(destination),
                                            directory.browserSession(destination, BrowserLoginScope.DIRECTORY_TAP),
                                        ) {}
                                    }
                                },
                            )
                        },
                        lms = { current ->
                            MobileLmsPage(
                                route = current, source = foregroundLms, sessionCurrent = schedule.captureSession(),
                                onBack = ::back,
                                navigate = { route ->
                                    if (active != null && route is AppRoute.Browser &&
                                        BrowserDestination(
                                            vpn.fromVpnUrl(route.url) ?: route.url,
                                            vpn.fromVpnUrl(route.then) ?: route.then,
                                        ).site == LoginType.LMS
                                    ) {
                                        navigate(route, sessionScope = BrowserLoginScope.LMS_WEB) {}
                                    } else {
                                        open(route)
                                    }
                                },
                                onAskAgent = ::forwardToAgent,
                                videoPlayer = lmsPlayer, cacheStore = lmsCache, files = studyHost.files,
                                warmUpSso = active?.accountId?.let { accountId ->
                                    suspend { accounts.prepareLmsBrowserSso(epoch, accountId) }
                                },
                                onInitialRouteResolved = {
                                    active?.accountId?.takeIf { agent.isCurrentAccount() }?.let {
                                        lmsNoticeAckState.markResolved(current, it)
                                    }
                                    val pending = pendingLmsNoticeAck
                                    if (pending?.first == current && pending.second == active?.accountId && agent.isCurrentAccount()) {
                                        com.xjtu.toolbox.inbox.InboxStore.markRead(pending.third, pending.second)
                                        pendingLmsNoticeAck = null
                                    }
                                },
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
                                    dirInfo = harmonyDownloadDirInfo(replayDownloads != null),
                                    onPlayTask = replayDownloads?.let { downloads -> { task ->
                                        playing = downloads.playback(task)
                                    } },
                                )
                            }
                        },
                        campus = { current ->
                            val visible = LocalPageVisible.current
                            val pageVisible = { navigator.isVisibleRoute(mainTabs, current, tab?.id, visible.value) }
                            MobileCampusPage.pages.getValue(current).Content(
                                bulletinHistory = announcements.history,
                                requestSeatReminder = if (!homeReady) null else {
                                    val seatEpoch = epoch
                                    val seatAccount = active?.accountId
                                    phoneSeatReminderRequest(scope) {
                                        AccountContext.switchEpoch == seatEpoch && AccountContext.activeAccountId == seatAccount &&
                                            (seatAccount == null || accounts.ownsSession(seatEpoch, seatAccount))
                                    }
                                },
                                onBack = ::back, onNavigate = ::open, onAskAgent = ::forwardToAgent,
                                library = { provide ->
                                    val timerOwner = homeAccount?.accountId
                                    provide(MobileLibrary(
                                        seatRequests = navigator.seatRequests,
                                        source = library.source,
                                        onBookingChanged = library::publishBooking,
                                        onDeskBookingConfirmed = library::confirmDeskBooking,
                                        reAuthenticate = { accounts.withAccount(epoch) { it.refreshLibraryLogin() } },
                                        scanner = scanner,
                                        initialTimer = remember(epoch, timerOwner) { loadLibraryTimer(timerOwner) },
                                        onTimerChanged = { timer ->
                                            if (timerOwner != null && accounts.ownsSession(epoch, timerOwner)) {
                                                saveLibraryTimer(timerOwner, timer)
                                            }
                                        },
                                    ))
                                },
                                accountType = { accountType }, rooms = { schedule.roomPage },
                                notices = { noticeSource }, bus = { publicFeeds.bus },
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
                                    val source = remember(account, epoch, library) {
                                        accounts.schoolInbox(epoch, account, silent = false) {
                                            refreshInboxBooking(library.source::myBooking) {
                                                library.publishBooking(it, desk = false)
                                            }
                                        }
                                    }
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
                                    render(MobileCard(
                                        campusCard,
                                        couponStat = { couponPage.entry() },
                                        export = export,
                                        balanceChanged = {
                                            Host.post("updateForms", "BalanceCard")
                                            Host.post("updateForms", "SmartCard")
                                        },
                                    ))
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
                                    remember(epoch, active?.accountId) { com.xjtu.toolbox.ss.KtorSsActivitySite(accounts, epoch) }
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
                                openVenueOrder = { page ->
                                    if (pageVisible() && active != null &&
                                        accounts.ownsSession(epoch, active.accountId)) {
                                        navigate(page, sessionScope = BrowserLoginScope.VENUE_ORDER) {}
                                    }
                                },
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
                                openCertificateLink = {
                                    openBrowser(it, staticLink = true, publicEntry = com.xjtu.toolbox.profile.publicCertificateUrl(it))
                                },
                                openPublicCertificate = ::external,
                                openSchoolSession = if (active == null) null else { page ->
                                    directory.openInBrowser(page.url, pageVisible) {
                                        navigate(page, sessionScope = BrowserLoginScope.SCHOOL_LINK) {}
                                    }
                                },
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
    private val updates: com.xjtu.toolbox.bulletin.MobileUpdates,
    private val notices: NoticeDelivery,
    override val onOpenUrl: (String) -> Unit,
    private val scheduleNotifications: ScheduleNotifications,
    private val plugins: OhosPluginHost,
    private val visitCache: suspend (Boolean) -> Long,
    private val schedule: PhoneScheduleHost,
    override val onNetworkModeChanged: () -> Unit,
    private val syncWebDavSchedule: () -> Unit = {},
    private val syncPidaiSchedule: () -> Unit = {},
    private val refresh: () -> Unit,
) : MobileSettingsHost {
    override val pluginsPage: @Composable (() -> Unit) -> Unit = { onBack ->
        MobilePluginManagement(AppRoute.Plugins, plugins, onBack, plugins::open)
    }
    override val versionText = mobileVersionText(PHONE_VERSION, PHONE_CODE, PHONE_PREVIEW)
    override val hasChannelBanner = homeChannel(PHONE_VERSION) != null
    override val hasSystemPalette = true
    override val serviceIcon = { route: AppRoute -> HomeIcons.of(route) }
    override val launcherShortcutPreference: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val candidates = remember { LauncherShortcutPreferences.candidates() }
        var supported by remember { mutableStateOf(false) }
        var editing by remember { mutableStateOf(false) }
        var selectedIds by remember { mutableStateOf(LauncherShortcutPreferences.selectedIds(catalog = candidates)) }
        LaunchedEffect(lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val ok = try {
                    Host.call("shortcutsSupported", "") == "1"
                } catch (_: HostError) {
                    false
                }
                supported = ok
                if (ok) {
                    val current = LauncherShortcutPreferences.selectedIds(catalog = candidates)
                    selectedIds = current
                    try {
                        Host.call("shortcutsSync", LauncherShortcutPreferences.toShortcutIdsCsv(current))
                    } catch (_: HostError) {
                    }
                }
            }
        }
        LauncherPreference(edit = if (supported) ({ editing = true }) else null)
        if (editing && supported) {
            LauncherShortcutEditor(
                services = candidates,
                selectedIds = selectedIds.toSet(),
                onSave = { next ->
                    editing = false
                    val saved = LauncherShortcutPreferences.saveIds(next, catalog = candidates)
                    selectedIds = saved
                    scope.launch {
                        try {
                            val result = Host.call("shortcutsSync", LauncherShortcutPreferences.toShortcutIdsCsv(saved))
                            if (result == "ok") showBriefMessage("已更新桌面快捷方式")
                            else if (result != "unsupported") showBriefMessage("桌面快捷方式同步失败，下次打开时重试")
                        } catch (_: HostError) {
                            showBriefMessage("桌面快捷方式同步失败，下次打开时重试")
                        }
                    }
                },
                onDismiss = { editing = false },
            )
        }
    }
    override val noticeSection: @Composable () -> Unit = {
        val scope = rememberCoroutineScope()
        val supported = scheduleNotifications.access != "unsupported"
        val quietEnabled by bulletinQuietChanges.collectAsState()
        val subscriptions by notices.subscriptions.collectAsState()
        val checks by notices.campus.switches.collectAsState()
        MobileNotificationPreferences(
            state = NoticeWatchBinding.state,
            configured = { agent.loadConfig().isConfigured },
            labelsUseIdentity = false,
            onApply = notices::apply,
            permissionLauncher = { result ->
                val request: () -> Unit = { scope.launch { notices.requestPermission(result) } }
                request
            },
            dynamicSchedule = {
                DynamicSchedulePreferenceContent(
                    controls = scheduleNotifications.controls,
                    canPost = scheduleNotifications.access == "enabled",
                    requestPermission = { finish ->
                        scope.launch {
                            finish(scheduleNotifications.requestPermission())
                        }.invokeOnCompletion { if (it != null) finish(null) }
                    },
                    openNotificationSettings = { scope.launch { scheduleNotifications.openSettings() } },
                    timing = if (supported) ScheduleTiming.PROXY else ScheduleTiming.FOREGROUND,
                    available = supported,
                    bulletinQuiet = BulletinQuietPreference(
                        checked = quietEnabled,
                        available = supported,
                        onCheckedChange = ::setBulletinQuietEnabled,
                        openSceneSettings = { scope.launch { scheduleNotifications.openSceneSettings() } },
                    ),
                )
            },
            calendar = { SystemCalendarReadPreferences(PhoneCalendar) },
            subscribed = subscriptions::contains,
            subscribe = notices::subscribe,
            backgroundChecks = { launcher ->
                MobileBackgroundCheckPreferences(
                    ready = checks != null && com.xjtu.toolbox.notification.CampusWatch.eligible(agent.accountId),
                    restoresPermissionResult = false,
                    checked = { kind -> checks?.contains(kind) == true },
                    permissionLauncher = launcher,
                    onCheckedChange = { kind, enabled ->
                        scope.launch { notices.campus.reconcile(kind, enabled) }
                    },
                )
            },
        )
    }
    override var appearanceRevision by mutableStateOf(0)
        private set
    override val dataPrivacySection: @Composable () -> Unit = {
        MobileDataPrivacySection(
            archive = {
                com.xjtu.toolbox.settings.AppearanceImportPreference(this, agent.captureSession(), ::pickZipText) {
                    com.xjtu.toolbox.ui.skin.AppSkins.reload()
                    appearanceRevision++
                    refresh()
                }
                com.xjtu.toolbox.settings.PortablePreferenceExport(
                    "harmony", PHONE_VERSION, agent.captureSession(), ::saveZip,
                )
                com.xjtu.toolbox.settings.FullArchiveExportPreference(
                    current = agent.captureSession(),
                    save = ::saveZip,
                    prepare = { buildPhoneSettingsArchiveZip() },
                )
                val archiveSession = agent.captureSession()
                com.xjtu.toolbox.settings.FullArchiveImportPreference(
                    current = archiveSession,
                    pick = ::pickPhoneArchiveEntries,
                    ledger = phoneArchiveImportLedger(),
                    skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
                    skipCredentialStores = true,
                    targetOf = { manifest -> phoneArchiveImportTarget(manifest, archiveSession) },
                ) {
                    com.xjtu.toolbox.ui.skin.AppSkins.reload()
                    appearanceRevision++
                    schedule.onScheduleSynced()
                    refresh()
                }
                val remoteScope = rememberCoroutineScope()
                val remoteHost = remember(archiveSession) {
                    createHarmonyRemoteBackupHost(
                        allowCredentials = false,
                        onScheduleChanged = syncWebDavSchedule,
                    )
                }
                com.xjtu.toolbox.archive.remote.WebDavBackupPreference(remoteHost, remoteScope) {
                    com.xjtu.toolbox.ui.skin.AppSkins.reload()
                    appearanceRevision++
                    schedule.onScheduleSynced()
                    refresh()
                }
                com.xjtu.toolbox.settings.CourseExportPreference(
                    schedule.accountId, accountType.name, schedule.customCourses, schedule.captureSession(),
                    "harmony", PHONE_VERSION, ::saveZip,
                )
                com.xjtu.toolbox.settings.CourseImportPreference(
                    schedule.accountId, schedule.customCourses, schedule.captureSession(), ::pickZipText, schedule::onScheduleSynced,
                )
            },
            cacheAndDiagnostics = {
                androidx.compose.runtime.key(visitCache) {
                    MobileCachePreference(
                        visit = { clear -> withContext(Dispatchers.IO) { visitCache(clear) } },
                        refresh = { Host.post("updateForms", "") },
                    )
                }
            },
            readExamPlace = { com.xjtu.toolbox.widget.ScheduleCards.showExamPlace() },
            writeExamPlace = {
                com.xjtu.toolbox.widget.ScheduleCards.setShowExamPlace(it)
                Host.post("updateForms", "schedule")
            },
        )
    }
    override val updateSection: @Composable () -> Unit = {
        com.xjtu.toolbox.settings.MobileUpdateSection(updates)
    }
    override val projectStoryPage: @Composable () -> Unit = {
        val installed by produceState<kotlinx.datetime.LocalDate?>(null) { value = loadInstallDate() }
        com.xjtu.toolbox.termreport.ProjectStoryBody(onOpenUrl, installed) { loadProjectStory(refresh = true) }
    }
    override val agentPage: @Composable (() -> Unit) -> Unit = {
        AgentSettingsStandalone(
            agent,
            it,
            appearanceSection = {
                com.xjtu.toolbox.main.AgentAppearancePreferences(
                    agent,
                    pushPreferences = {
                        com.xjtu.toolbox.main.MobilePidaiPushPreferences(
                            onScheduleSync = { syncPidaiSchedule() },
                        )
                    },
                )
            },
        )
    }
    override fun onAppearanceChanged() = refresh()
}
