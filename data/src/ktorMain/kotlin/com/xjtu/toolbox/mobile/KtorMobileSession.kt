package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.foundation.background
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.ACCOUNT_STORAGE_UNAVAILABLE
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.AccountPhotoSource
import com.xjtu.toolbox.account.AccountSnapshot
import com.xjtu.toolbox.account.BrowserLoginScope
import com.xjtu.toolbox.account.BrowserSessionHandoff
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.MobileAccountManagerScreen
import com.xjtu.toolbox.account.ProfileLoginState
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.account.ktorFitnessSource
import com.xjtu.toolbox.account.textbookLibrary
import com.xjtu.toolbox.account.textbooks
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentInsightEngine
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.agent.AgentInsights
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.AgentShareInbox
import com.xjtu.toolbox.agent.ChatterFactsLoader
import com.xjtu.toolbox.agent.MobileAgentVoice
import com.xjtu.toolbox.agent.PidaiPokeState
import com.xjtu.toolbox.agent.rememberForegroundSession
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.remote.WebDavBackupPreference
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.CasGate
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.auth.PasswordInvalidatedException
import com.xjtu.toolbox.auth.helloProfile
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.auth.markLmsRead
import com.xjtu.toolbox.auth.requestLms
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.browser.BrowserDestination
import com.xjtu.toolbox.browser.BrowserReturnPositions
import com.xjtu.toolbox.browser.browserHost
import com.xjtu.toolbox.browser.isSchoolHost
import com.xjtu.toolbox.browser.isVenueBrowserFlow
import com.xjtu.toolbox.bulletin.MobileBulletinDetail
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.cache.SavedPagesHost
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.card.todaySummaryOf
import com.xjtu.toolbox.community.LocalCommunityDeviceDiagnostics
import com.xjtu.toolbox.community.MobileCommunityPage
import com.xjtu.toolbox.community.SecureGithubSession
import com.xjtu.toolbox.community.communityClient
import com.xjtu.toolbox.data.SiteUsageStore
import com.xjtu.toolbox.demo.MobileSettingsPage
import com.xjtu.toolbox.feedback.FeedbackDeviceDiagnostics
import com.xjtu.toolbox.feedback.FeedbackPromptSheet
import com.xjtu.toolbox.feedback.LocalFeedbackDeviceDiagnostics
import com.xjtu.toolbox.feedback.MobileFeedbackPolls
import com.xjtu.toolbox.fitness.SportsRunWeb
import com.xjtu.toolbox.game.board.LeaderboardApi
import com.xjtu.toolbox.game.board.LeaderboardHost
import com.xjtu.toolbox.game.net.MobileOnlineLobby
import com.xjtu.toolbox.home.AccountHomeFeeds
import com.xjtu.toolbox.home.BindMobileHomeSessionWarmup
import com.xjtu.toolbox.home.KtorHomeSources
import com.xjtu.toolbox.home.MobileHomeRefresh
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.home.loadFitnessHome
import com.xjtu.toolbox.home.refreshHomeCampusCard
import com.xjtu.toolbox.home.rememberHomePreview
import com.xjtu.toolbox.home.rememberPublicHomeStats
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.InboxWidgetHook
import com.xjtu.toolbox.jiaocai.JiaocaiTermTextbooks
import com.xjtu.toolbox.jiaocai.MobileTextbookPage
import com.xjtu.toolbox.jiaocai.MobileTextbookReader
import com.xjtu.toolbox.jiaocai.currentTermTextbooks
import com.xjtu.toolbox.jiaocai.importShelfPdf
import com.xjtu.toolbox.judge.judge
import com.xjtu.toolbox.library.KtorLibraryHost
import com.xjtu.toolbox.library.LibrarySeatQr
import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.lms.KtorLmsSource
import com.xjtu.toolbox.lms.KtorLmsTransport
import com.xjtu.toolbox.lms.MobileLmsPage
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.lms.collectLmsDeadlines
import com.xjtu.toolbox.lms.confirmLmsHomework
import com.xjtu.toolbox.lms.loadLmsHome
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.main.AgentAppearancePreferences
import com.xjtu.toolbox.main.AgentPageHeader
import com.xjtu.toolbox.main.BarTab
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MobileAgentPage
import com.xjtu.toolbox.main.MobileAgentScreen
import com.xjtu.toolbox.main.MobileBoundsSurface
import com.xjtu.toolbox.main.MobileContent
import com.xjtu.toolbox.main.MobileEmbeddedBrowser
import com.xjtu.toolbox.main.MobileEmbeddedBrowserPage
import com.xjtu.toolbox.main.MobileHoverAgentContent
import com.xjtu.toolbox.main.MobileLoginSession
import com.xjtu.toolbox.main.MobilePages
import com.xjtu.toolbox.main.MobilePaymentOverlay
import com.xjtu.toolbox.main.MobilePidaiPushPreferences
import com.xjtu.toolbox.main.MobilePidaiStageEnv
import com.xjtu.toolbox.main.MobileProactiveSource
import com.xjtu.toolbox.main.MobileSchedulePage
import com.xjtu.toolbox.main.MobileSession
import com.xjtu.toolbox.main.MobileWindowBindings
import com.xjtu.toolbox.main.openMobileRoute
import com.xjtu.toolbox.main.rememberMobileAgentImagePicker
import com.xjtu.toolbox.main.rememberMobileAuthExpiryHandler
import com.xjtu.toolbox.main.rememberMobilePageOwner
import com.xjtu.toolbox.main.sendToPidai
import com.xjtu.toolbox.media.DownloadManagerScreen
import com.xjtu.toolbox.media.VideoPlayRequest
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ExpandOrigins
import com.xjtu.toolbox.nav.XjtuDeepLink
import com.xjtu.toolbox.notification.KtorNoticeSource
import com.xjtu.toolbox.officialservices.KtorDirectory
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryScreen
import com.xjtu.toolbox.officialservices.OfficialServicesDirectoryViewModel
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.officialservices.visitOfficialServicesCache
import com.xjtu.toolbox.platform.FileStore
import com.xjtu.toolbox.platform.SecureStoreUnavailable
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.MobilePluginManagement
import com.xjtu.toolbox.qrlogin.MobileQrLoginScreen
import com.xjtu.toolbox.qrlogin.openScannedSeat
import com.xjtu.toolbox.schedule.BindForegroundScheduleNotice
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.schedule.DynamicScheduleNoticeSource
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.schedule.PrivateScheduleStorage
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleWallpaperEditor
import com.xjtu.toolbox.schedule.SystemCalendarOpener
import com.xjtu.toolbox.schedule.ensureScheduleCache
import com.xjtu.toolbox.settings.FullArchiveImportPreference
import com.xjtu.toolbox.settings.MobileCachePreference
import com.xjtu.toolbox.settings.MobileDataPrivacySection
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.settings.SystemCalendarPanelContent
import com.xjtu.toolbox.settings.SystemCalendarReadPreferences
import com.xjtu.toolbox.settings.cacheOwnerFilter
import com.xjtu.toolbox.settings.visitAppCache
import com.xjtu.toolbox.shell.ShellTarget
import com.xjtu.toolbox.sports.MobileCampusSportsScreen
import com.xjtu.toolbox.sports.MobileFitnessPage
import com.xjtu.toolbox.sports.MobileSportsLiveRunHost
import com.xjtu.toolbox.sports.ktorSportsWriteStore
import com.xjtu.toolbox.sports.publishFitness
import com.xjtu.toolbox.termreport.ReportMusic
import com.xjtu.toolbox.termreport.SharedReportViewer
import com.xjtu.toolbox.termreport.TermReportPage
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.page.LocalPageVisible
import com.xjtu.toolbox.ui.skin.AppSkins
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import com.xjtu.toolbox.widget.ScheduleCards
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.ZyxfStandalonePage
import com.xjtu.toolbox.zyxf.ZyxfTabContent
import com.xjtu.toolbox.zyxf.ZyxfTabHeader
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.toInstant

private val profileTarget = BarTab.of(BottomTab.PROFILE).shellTab().target
private val firstPageTarget = BarTab.of(BottomTab.HOME).shellTab().target

private class BrowserOriginRectData(
    override val x: Float,
    override val y: Float,
    override val width: Float,
    override val height: Float,
    override val cornerPx: Float,
) : KtorBrowserOriginRect

/** 只向共享应用提供窗口与账号服务。根布局、页面查找、返回和保存状态由 core 持有。 */
@Composable
internal fun ktorMobileSession(
    platform: KtorMobilePlatform,
    settings: SettingsStore,
    refreshAppearance: () -> Unit,
): MobileSession {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, platform) {
        LeaderboardApi.install(LeaderboardApi.DEFAULT_BASE_URL)
        val observer = LifecycleEventObserver { _, _ ->
            platform.game.setAudioForeground(lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            platform.game.setAudioForeground(false)
            LeaderboardApi.install("")
        }
    }
    val accounts = platform.accounts
    val vpn = remember { CampusWebVpnCodec(::webVpnAesCfb128) }
    val identity by accounts.state.collectAsState()
    LaunchedEffect(accounts) { accounts.restore() }
    val active = identity.active
    DisposableEffect(accounts, platform) {
        InboxWidgetHook.onTodosChanged = {
            platform.refreshWidgets("TodoCard")
            platform.refreshWidgets("SmartCard")
        }
        SavedPagesHost.open = { accountId ->
            val epoch = AccountContext.switchEpoch
            val owner = accountId.orEmpty()
            val files = PrivateScheduleStorage(owner) {
                val snapshot = accounts.state.value
                snapshot.ready && !snapshot.unavailable &&
                    AccountContext.switchEpoch == epoch &&
                    owner != DEMO_ACCOUNT_ID &&
                    if (owner.isEmpty()) snapshot.active == null && AccountContext.activeAccountId == null
                    else accounts.ownsSession(epoch, owner)
            }
            KeyValueScheduleCacheStore(FileStore(), timetable = files)
        }
        platform.notifications.installStudySeatHooks()
        onDispose {
            SavedPagesHost.open = null
            InboxWidgetHook.onTodosChanged = null
            platform.notifications.clearStudySeatHooks()
        }
    }
    LaunchedEffect(
        identity.ready, identity.unavailable, identity.epoch,
        active?.accountId, active?.accountType, CourseColors.revision,
    ) {
        if (identity.ready && !identity.unavailable) active?.let {
            runCatching { platform.notifications.publishAttendancePartition(it.accountId, it.accountType) }
        }
        if (identity.ready) platform.refreshWidgets("")
    }
    val handlers = remember {
        MutableStateFlow<Pair<AccountSnapshot, (KtorLaunchIntent) -> Unit>?>(null)
    }
    LaunchedEffect(accounts, platform) {
        while (isActive) {
            val intent = platform.nextLaunchIntent()
            val destination = handlers.combine(accounts.state) { applied, live ->
                applied?.takeIf {
                    it.first == live && live.ready && !live.unavailable &&
                        live.epoch == AccountContext.switchEpoch
                }
            }.first { it != null }
            checkNotNull(destination).second(intent)
        }
    }
    return bindKtorAccount(
        platform = platform,
        identity = identity,
        settings = settings,
        refreshAppearance = refreshAppearance,
        lifecycle = lifecycle,
        vpn = vpn,
        handlers = handlers,
        windowScope = rememberCoroutineScope(),
        scheduleNotifications = remember { platform.notifications.createScheduleNotifications() },
    )
}

private fun bindKtorAccount(
    platform: KtorMobilePlatform,
    identity: AccountSnapshot,
    settings: SettingsStore,
    refreshAppearance: () -> Unit,
    lifecycle: Lifecycle,
    vpn: CampusWebVpnCodec,
    handlers: MutableStateFlow<Pair<AccountSnapshot, (KtorLaunchIntent) -> Unit>?>,
    windowScope: CoroutineScope,
    scheduleNotifications: KtorScheduleNotificationsHandle,
): MobileSession {
    val accounts = platform.accounts
    val active = identity.active
    val accountType = active?.accountType ?: AccountType.UNDERGRADUATE
    val epoch = identity.epoch
    return MobileSession(
        key = epoch to active?.accountId,
        type = accountType,
        accountCount = identity.accounts.size,
        loggedIn = active != null,
        ready = identity.ready && !identity.unavailable,
    ) { navigator, mainTabs, target, search ->
        val scope = rememberCoroutineScope()
        val siteUsage = remember { SiteUsageStore() }
        val profileLogin = remember { ProfileLoginState() }
        val retryStorage: (() -> Unit)? = if (identity.unavailable) {
            { windowScope.platformAction(platform) { accounts.restore() } }
        } else null
        val loggedIn = active != null
        val committedEpoch by accounts.committedEpoch.collectAsState()
        val remindersReady = identity.ready && !identity.unavailable && (active == null || committedEpoch == epoch)
        LaunchedEffect(lifecycle, epoch, active?.accountId, remindersReady) {
            if (remindersReady) platform.notifications.bindLocalReminders(lifecycle, epoch, active?.accountId)
        }
        val homeAccount = active?.takeIf {
            committedEpoch == epoch && epoch == AccountContext.switchEpoch && it.accountId == AccountContext.activeAccountId
        }
        homeAccount?.let { owner ->
            BindMobileHomeSessionWarmup(
                epoch, owner.accountId, mainTabs.bar, siteUsage, lifecycle,
                online = platform::isOnline,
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
                } catch (_: SecureStoreUnavailable) {
                }
            }
        }
        LaunchedEffect(epoch, homeAccount?.accountId, target == firstPageTarget, identity.unavailable) {
            val id = homeAccount?.accountId ?: return@LaunchedEffect
            if (target != firstPageTarget || identity.unavailable || platform.isOnline() == false) return@LaunchedEffect
            try {
                accounts.schoolInbox(epoch, id, silent = true).refresh(id)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }
        val profileData = homeAccount?.takeUnless { identity.unavailable }?.let {
            accounts.profileFor(epoch, it.accountId)
        }
        val hello = key(profileData) { profileData?.collectAsState()?.value }
        LaunchedEffect(profileData, target == profileTarget) {
            val owner = homeAccount ?: return@LaunchedEffect
            if (profileData == null || platform.isOnline() == false) return@LaunchedEffect
            try {
                withContext(Dispatchers.IO) {
                    if (accounts.canRefreshSilently(epoch, owner.accountId)) {
                        accounts.withAccount(epoch) { it.helloProfile() }
                    }
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
            }
        }
        val coupon = remember(epoch) { accounts.coupons(epoch, interactive = true) }
        val lmsIdentity = remember(epoch) { KtorLmsIdentity() }
        fun lmsSource(
            interactive: Boolean,
            files: com.xjtu.toolbox.lms.KtorLmsFileDelegate? = null,
            replays: com.xjtu.toolbox.lms.KtorLmsReplayDelegate? = null,
        ) = KtorLmsSource(
            http = KtorLmsTransport { url, body ->
                accounts.withAccount(epoch) { it.requestLms(url, body, interactive) }
            },
            identity = lmsIdentity,
            files = files,
            replayDownloads = replays,
            postReceipt = { receipt -> accounts.withAccount(epoch) { it.markLmsRead(receipt) } },
            rmsRequest = { request -> accounts.withAccount(epoch) { ktorCampusPublicClient.readLmsReplay(request) } },
        )
        val lms = remember(epoch) { lmsSource(interactive = false) }
        val lmsPlayer = remember(epoch, active?.accountId) {
            val owner = active?.accountId
            platform.media.createVideoPlayer { owner != null && accounts.ownsSession(epoch, owner) }
        }
        val library = remember(epoch, active?.accountId, windowScope) {
            KtorLibraryHost(
                accounts = accounts,
                epoch = epoch,
                account = active?.accountId,
                scope = windowScope,
                cacheDirectory = platform::appCacheDirectory,
                lastModifiedMillis = platform::lastModifiedMillis,
                onMyPageSeatCard = { owner, booking -> platform.notifications.updateSeatCard(owner, booking) },
                onDeskBookingConfirmed = platform.notifications::confirmQuietSeatAtDesk,
                bulletinQuietEnabled = platform.notifications::bulletinQuietEnabled,
                claimQuietSeatRefresh = platform.notifications::claimQuietSeatRefresh,
                onQuietSeatRefreshed = { owner, booking, seat -> platform.notifications.updateSeatCard(owner, booking, seat) },
            )
        }
        val quietEnabled by platform.notifications.bulletinQuietChanges.collectAsState()
        LaunchedEffect(library, lifecycle, quietEnabled, homeAccount?.accountId, identity.unavailable) {
            if (quietEnabled && homeAccount != null && !identity.unavailable) {
                lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                    withContext(Dispatchers.IO) { library.refreshQuietSeatWhileActive() }
                }
            }
        }
        val teaching = remember(epoch, active?.accountId) { accounts.timetable(epoch, interactive = false) }
        val agent = remember(epoch, active?.accountId, identity.ready && !identity.unavailable) {
            platform.createAgent(epoch, active?.accountId.orEmpty())
        }
        SideEffect {
            agent.greetingName = homeAccount?.nickname.orEmpty().ifBlank { hello?.name.orEmpty() }
        }
        val notices = remember(agent, windowScope) { platform.notifications.createNoticeDelivery(agent, windowScope) }
        LaunchedEffect(notices, lifecycle) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { notices.observeCommunity() }
                launch { notices.campus.reconcile() }
                notices.schedule(report = false)
                if (agent.isCurrentAccount() && agent.accountId.isNotEmpty()) {
                    withContext(Dispatchers.IO) { runCatching { InboxStore.reloadExternal(agent.accountId) } }
                }
            }
        }
        val schedule = key(epoch, active?.accountId, accountType, identity.ready, identity.unavailable) {
            val scheduleScope = rememberCoroutineScope()
            remember {
                lateinit var hostRef: KtorScheduleHost
                val writer = platform.calendar.createWriter { hostRef.captureSession()() }
                hostRef = KtorScheduleHost(
                    accounts = accounts,
                    source = teaching.takeIf { loggedIn },
                    publicRequest = platform::publicRequest,
                    scope = scheduleScope,
                    epoch = epoch,
                    accountId = active?.accountId.orEmpty(),
                    accountType = accountType,
                    lms = lms,
                    online = { platform.isOnline() != false },
                    noticesSummary = { cards, isCurrent ->
                        notices.refreshHomeNotices(active?.accountId, cards, isCurrent)
                    },
                    onShareIcs = { content, fileName, enqueueWith ->
                        platform.calendar.shareIcs(content, fileName, enqueueWith)
                    },
                    onScheduleChanged = { platform.refreshWidgets("schedule") },
                    systemCalendarOpener = SystemCalendarOpener.Exact { event ->
                        platform.calendar.openEvent(event, hostRef.captureSession())
                    },
                    systemCalendarWriter = writer.takeIf { active?.accountId.orEmpty().isNotEmpty() },
                    readSystemCalendarEvents = { from, to, _ ->
                        platform.calendar.events(
                            from, to,
                            com.xjtu.toolbox.schedule.CalendarSyncIds.knownNamespace(active?.accountId.orEmpty()),
                        )
                    },
                    systemCalendarChangeFlow = { platform.calendar.changes.combine(MutableStateFlow(Unit)) { _, _ -> Unit } },
                    onSystemCalendarMutated = {
                        platform.calendar.bumpChanges()
                        platform.refreshWidgets("schedule")
                    },
                    visitExtraCaches = { id, clear, isCurrent ->
                        val directory = platform.appCacheDirectory()
                        val owned = cacheOwnerFilter(
                            listOf(platform.textbooks.textbookPageCacheDir, "online"),
                            platform.textbooks.partition(id),
                        )
                        val homeBytes = accounts.withIdentityLock {
                            if (!isCurrent()) throw CancellationException(DataStrings.current.authAccountSwitched)
                            com.xjtu.toolbox.home.HomeRefreshState.visitCache(id, clear)
                        }
                        val officialBytes = if (id.isNotBlank()) {
                            if (!isCurrent()) throw CancellationException(DataStrings.current.authAccountSwitched)
                            visitOfficialServicesCache(id, clear, platform::appCacheDirectory)
                        } else 0L
                        homeBytes + officialBytes + visitAppCache(
                            directory, clear,
                            setOf(com.xjtu.toolbox.library.LibraryPlanCache.DIRECTORY, platform.textbooks.textbookPageCacheDir),
                        ) { path ->
                            if (!isCurrent()) throw CancellationException(DataStrings.current.authAccountSwitched)
                            owned(path) && !(path.first() == platform.textbooks.textbookPageCacheDir &&
                                path.getOrNull(1)?.startsWith(platform.textbooks.pageTempPrefix) == true)
                        }
                    },
                    enrollYearOf = platform::enrollYearOf,
                )
                hostRef
            }
        }
        val campusCard = remember(accounts, epoch, active?.accountId) {
            KtorCampusCard(
                accounts = accounts,
                epoch = epoch,
                owner = active?.accountId,
                summarizeToday = ::todaySummaryOf,
                onWidgetUpdated = {
                    platform.refreshWidgets("BalanceCard")
                    platform.refreshWidgets("SmartCard")
                },
            )
        }
        val noticeSource = remember(schedule) { KtorNoticeSource(ktorCampusPublicClient) }
        val foreground = rememberForegroundSession(lifecycle)
        LaunchedEffect(schedule) {
            combine(schedule.cacheRevision, KeyValueCustomCourseStore.revisions) { a, b -> a to b }
                .collect { if (it.first != 0L || it.second != 0L) platform.refreshWidgets("schedule") }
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
                    scheduleNotifications.syncProxyRemindersFromSchedule(
                        emptyList(), null, emptyList(), emptySet(),
                        Clock.System.now().toEpochMilliseconds(), enabled = false,
                        current = { AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == null },
                    )
                }
                return@LaunchedEffect
            }
            if (!enabled) {
                scheduleNotifications.syncProxyRemindersFromSchedule(
                    emptyList(), null, emptyList(), emptySet(),
                    Clock.System.now().toEpochMilliseconds(), enabled = false,
                    current = isCurrent,
                )
                return@LaunchedEffect
            }
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val canPost = scheduleNotifications.refreshAccess()
                if (!canPost || !isCurrent()) {
                    scheduleNotifications.syncProxyRemindersFromSchedule(
                        emptyList(), null, emptyList(), emptySet(),
                        Clock.System.now().toEpochMilliseconds(), enabled = false,
                        current = isCurrent,
                    )
                    return@repeatOnLifecycle
                }
                combine(schedule.cacheRevision, KeyValueCustomCourseStore.revisions) { a, b -> a to b }
                    .collect {
                        if (!isCurrent()) return@collect
                        val nowMs = Clock.System.now().toEpochMilliseconds()
                        val term = ScheduleCache.readCurrentTerm(schedule.screenCache)
                        if (term == null) {
                            scheduleNotifications.syncProxyRemindersFromSchedule(
                                emptyList(), null, emptyList(), emptySet(), nowMs, enabled = false, current = isCurrent,
                            )
                            return@collect
                        }
                        val termStart = ScheduleCache.readStartDate(schedule.screenCache, term)
                        val baseCourses = ScheduleCache.readOptimizedCourses(schedule.screenCache, term, Long.MAX_VALUE)
                            ?: ScheduleCache.readRawCourses(schedule.screenCache, term, Long.MAX_VALUE).orEmpty()
                        val custom = schedule.customCourses.observeByTerm(schedule.accountId, term).first()
                        val exams = ScheduleCache.readExams(schedule.screenCache, term).orEmpty()
                        val holidays = schedule.holidays.peekCached(schedule.screenCache).keys
                        scheduleNotifications.syncProxyRemindersFromSchedule(
                            courses = baseCourses + custom.map { it.toCourseItem() },
                            termStart = termStart,
                            exams = exams,
                            holidays = holidays,
                            nowMs = nowMs,
                            enabled = true,
                            current = isCurrent,
                        )
                    }
            }
        }
        val couponPage = remember(schedule) { MobileHomeSummaries.coupons(schedule.screenCache) }
        val publicFeeds = schedule.publicFeeds
        val homeReady = identity.ready && !identity.unavailable && (!loggedIn || homeAccount != null)
        val homeRefresh = remember(schedule, homeReady) { MobileHomeRefresh() }
        LaunchedEffect(schedule, homeReady) {
            val owner = homeAccount?.accountId ?: return@LaunchedEffect
            if (!homeReady || platform.isOnline() == false) return@LaunchedEffect
            val current = schedule.captureSession()
            withContext(Dispatchers.IO) {
                if (!accounts.canRefreshSilently(epoch, owner) || ScheduleCache.isComplete(schedule.screenCache)) {
                    return@withContext
                }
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
                }
            }
        }
        val reports = remember(schedule, homeAccount?.accountId, publicFeeds.calendar) {
            platform.report.createArchives(homeAccount?.accountId, publicFeeds.calendar, schedule.captureSession())
        }
        val accountFeeds = remember(schedule, homeReady) {
            homeAccount?.takeIf { homeReady }?.let { owner ->
                val current = { accounts.ownsSession(epoch, owner.accountId) }
                val publish: (() -> Unit) -> Unit = { write ->
                    accounts.withIdentityLock { if (current()) write() }
                }
                val sources = KtorHomeSources(
                    accounts = accounts,
                    epoch = epoch,
                    account = owner.accountId,
                    cache = schedule.screenCache,
                    readSmartSeatFact = platform.notifications::readSmartSeatFact,
                    onSeatCardUpdated = { id, booking -> platform.notifications.updateSeatCard(id, booking) },
                )
                val fitnessSource = ktorFitnessSource(accounts, epoch, interactive = false)
                AccountHomeFeeds(
                    owner.accountId, schedule.screenCache, accounts.coupons(epoch, interactive = false),
                    canQuery = { accounts.canRefreshSilently(epoch, owner.accountId) },
                    publishIfCurrent = publish,
                    lms = {
                        loadLmsHome(lms::myCourses, lms::courseActivities, current) {
                            collectLmsDeadlines(owner.accountId, lms::todos, publish, current)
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
                if (homeReady) SecureGithubSession.available() else null
            },
            accountFeeds = accountFeeds,
            termReport = reports::homeStat,
            accountType = accountType,
            validated = { accounts.recentlyValidated(epoch, it) },
            feeds = publicFeeds,
            requests = homeRefresh,
            enabled = homeReady,
            isCurrent = schedule.captureSession(),
            isOnline = platform::isOnline,
            currentRoute = { navigator.current },
        )
        val voice = remember(agent, lifecycle) {
            MobileAgentVoice(
                scope, platform.voice::requestMicrophonePermission,
                platform.voice.systemSpeechCapture, platform.voice::transcribeSpeech,
                available = {
                    lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && agent.isCurrentAccount() &&
                        agent.voiceAvailable(agent.loadConfig())
                },
                notify = ::showBriefMessage,
                autoSendTranscript = false,
                offlineRecognizer = {
                    if (agent.loadConfig().offlineVoice) platform.voice::transcribeOffline else null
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
                AgentShareInbox.consumeOpen()
                AgentPendingPrompt.consume()?.abandon?.invoke()
            }
        }
        val studyOwner = key(epoch, active?.accountId) { rememberMobilePageOwner() }
        val studyScope = key(studyOwner) { rememberCoroutineScope() }
        val studyHost = remember(studyOwner) { platform.media.createStudyHost(epoch, active?.accountId, studyScope) }
        val replayScope = key(studyOwner, loggedIn, identity.unavailable) { rememberCoroutineScope() }
        val replayDownloads = remember(replayScope) {
            val owner = active?.accountId
            if (owner == null || !loggedIn || identity.unavailable) null else {
                platform.media.createReplayDownloads(epoch, owner, replayScope) { activity ->
                    withContext(Dispatchers.Main.immediate) { lmsSource(interactive = true).activityDetail(activity) }
                }
            }
        }
        val foregroundLms = remember(studyHost, epoch, replayDownloads) {
            val files = active?.accountId?.let { platform.media.createLmsFiles(epoch, it, studyHost.files) }
            lmsSource(interactive = true, files, replayDownloads?.delegate)
        }
        val installedOnState = produceState<LocalDate?>(null) { value = platform.report.loadInstallDate() }
        LaunchedEffect(agent, homeAccount?.accountId) {
            val id = homeAccount?.accountId
            platform.notifications.syncWebDavDeferredSchedule(id, agent::isCurrentAccount)
            if (id != null) platform.notifications.syncPidaiDeferredSchedule(id, agent::isCurrentAccount)
        }
        DisposableEffect(accounts, scope, platform) {
            var probe: kotlinx.coroutines.Job? = null
            val unregister = platform.setNetworkChangeListener {
                probe?.cancel()
                val epoch = accounts.committedEpoch.value ?: return@setNetworkChangeListener
                probe = scope.platformAction(platform) { accounts.onNetworkChanged(epoch, platform::isOnline) }
            }
            onDispose {
                unregister()
                probe?.cancel()
            }
        }
        BindKtorAcademicQueries(
            platform = platform,
            scope = scope,
            settings = settings,
            refreshAppearance = refreshAppearance,
            epoch = epoch,
            homeAccount = homeAccount,
            loggedIn = loggedIn,
            accountType = accountType,
            teaching = teaching,
            agent = agent,
            schedule = schedule,
            library = library,
            profileData = profileData,
            campusCard = campusCard,
            lms = lms,
            foregroundLms = foregroundLms,
            noticeSource = noticeSource,
            foreground = foreground,
            studyHost = studyHost,
            installedOn = { installedOnState.value },
            currentRoute = { navigator.current },
        )
        val study: ZyxfBrowseViewModel = viewModel(viewModelStoreOwner = studyOwner) {
            ZyxfBrowseViewModel(studyHost.host)
        }
        var showPaymentCode by remember(epoch, active?.accountId, identity.unavailable) { mutableStateOf(false) }
        val homeSettings = remember(epoch, active?.accountId) { mutableStateOf(false) }
        fun back() {
            mainTabs.pageBack(navigator::popBackStack)
        }
        fun external(url: String) {
            scope.platformAction(platform) { platform.openExternalBrowser(url) }
        }
        val links = remember(scope) {
            object : UriHandler {
                override fun openUri(uri: String) = external(uri)
            }
        }
        val bulletinScope = key(agent) { rememberCoroutineScope() }
        val updates = remember(agent) { platform.createUpdates(agent::isCurrentAccount) }
        val announcements = remember(agent, bulletinScope) {
            MobileBulletins(
                platform.appVersion, platform.appVersionCode, bulletinScope,
                openUrl = ::external, updates = updates,
                commit = { write -> accounts.withIdentityLock { if (agent.isCurrentAccount()) write() } },
            )
        }
        LaunchedEffect(announcements, homeReady) {
            if (!homeReady) return@LaunchedEffect
            announcements.refresh()
            if (!agent.isCurrentAccount()) return@LaunchedEffect
            announcements.finishLaunch()
            announcements.observeInbox()
        }
        val directory = remember(schedule, accounts) {
            KtorDirectory(
                accounts = accounts,
                epoch = epoch,
                owner = active?.accountId,
                cache = schedule.screenCache,
                cacheDirectory = platform::appCacheDirectory,
                lastModifiedMillis = platform::lastModifiedMillis,
                isOnline = platform::isOnline,
            )
        }
        val pluginPositions = remember(epoch, active?.accountId, identity.ready, identity.unavailable) {
            BrowserReturnPositions()
        }
        SideEffect { pluginPositions.retain(navigator.backStack) }
        val browserPage = AppRoute.Browser()
        var browser by remember(epoch, active?.accountId) { mutableStateOf<MobileEmbeddedBrowserPage?>(null) }
        LaunchedEffect(navigator.current, navigator.backStack.size, browser) {
            if (navigator.current == browserPage && browser == null) navigator.popBackStack()
            if (browserPage !in navigator.backStack) browser = null
        }
        fun openBrowser(
            route: AppRoute.Browser,
            staticLink: Boolean = false,
            handoff: BrowserSessionHandoff? = null,
            parent: MobileEmbeddedBrowserPage? = null,
            followLinks: Boolean = false,
            publicEntry: String? = null,
            sessionScope: BrowserLoginScope? = null,
            onOpened: () -> Unit = {},
        ) {
            if (route.url.isBlank()) return
            val destination = BrowserDestination(route.url, route.then)
            val gateway = sessionScope?.forceGateway == true || !staticLink && handoff == null &&
                accounts.browserUsesGateway(epoch, active?.accountId, destination.site)
            val targets = runCatching { destination.resolve(gateway, vpn) }.getOrElse {
                showBriefMessage(BrowserDestination.CONVERSION_ERROR)
                return
            }
            val defaultScope = if (
                parent == null && sessionScope == null && handoff == null && !staticLink && active != null &&
                isSchoolHost(browserHost(targets.url)) &&
                !isVenueBrowserFlow(destination.initialHost, destination.destinationHost)
            ) BrowserLoginScope.SCHOOL_WHITELIST else sessionScope
            val session = if (parent != null && active != null) {
                directory.browserSession(targets.url, BrowserLoginScope.DIRECTORY_TAP)
            } else defaultScope?.let { directory.browserSession(targets.url, it) } ?: handoff
            val originRect = if (parent == null) {
                ExpandOrigins.originOf(AppRoute.Browser::class)?.let { origin ->
                    val b = origin.bounds
                    BrowserOriginRectData(b.left, b.top, b.width, b.height, origin.cornerPx)
                }
            } else null
            browser = platform.browser.openPage(
                KtorBrowserOpenSpec(
                    startUrl = targets.url,
                    thenUrl = targets.then,
                    staticLink = staticLink,
                    epoch = epoch,
                    accountId = active?.accountId,
                    handoff = session,
                    parent = parent,
                    publicEntry = publicEntry,
                    followLinks = followLinks,
                    originRect = originRect,
                    canContinue = targets::canContinue,
                ),
                lmsIdentity,
            )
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
                isOnline = platform::isOnline, hasCredentials = { loggedIn },
                recordSiteUse = siteUsage::recordSiteUse, notify = ::showBriefMessage,
                search = search, asPage = asPage, onLanding = onLanding,
                scannedSeat = scannedSeat, showPayment = { showPaymentCode = true },
                browser = { page, isDir ->
                    openBrowser(page, isDir, handoff, followLinks = isDir, sessionScope = sessionScope, onOpened = onLanding)
                },
                dexUnavailable = { platform.notify(DataStrings.current.ktorMobileSessionPluginRequiresAndroidDexRuntime) },
            )
        }
        fun open(route: AppRoute) = navigate(route) {}
        fun openAsPage(route: AppRoute) = navigate(route, asPage = true) {}
        var pendingLmsNoticeAck by remember { mutableStateOf<Triple<AppRoute.Lms, String, List<String>>?>(null) }
        LaunchedEffect(navigator.current, active?.accountId) {
            val pending = pendingLmsNoticeAck
            if (pending != null && (pending.first != navigator.current || pending.second != active?.accountId)) {
                pendingLmsNoticeAck = null
            }
            platform.notifications.retainLmsNoticeState(navigator.current, active?.accountId)
        }
        val pluginNavigate by rememberUpdatedState<(AppRoute) -> Unit>(::open)
        val plugins = remember {
            platform.createPlugins(
                navigate = { pluginNavigate(it) },
                onSitesInvalidated = { accounts.unregisterPluginSites(it) },
            )
        }
        LaunchedEffect(plugins) { plugins.reconcileInactive() }
        fun beginAgentVoice() {
            voice.begin(agent.loadConfig().voiceKey) { text ->
                AgentPendingPrompt.offer(
                    AgentPendingPrompt.Pending(text, draftOnly = true, isCurrent = agent::isCurrentAccount),
                )
                open(AppRoute.Agent)
            }
        }
        fun web(url: String) = open(AppRoute.Browser(url))
        val openSettingsWeb by rememberUpdatedState<(String) -> Unit>(::web)
        fun forwardToAgent(forward: AgentForward) = sendToPidai(forward, ::open, agent::isCurrentAccount)
        val openAgentLatest by rememberUpdatedState<(AppRoute) -> Unit>(::open)
        DisposableEffect(agent, homeAccount?.accountId) {
            val engine = if (homeAccount != null && agent.isCurrentAccount()) {
                AgentInsightEngine(agent.host) { prompt, snapshot ->
                    if (agent.isCurrentAccount()) {
                        AgentPendingPrompt.offer(
                            AgentPendingPrompt.Pending(prompt, snapshot, isCurrent = agent::isCurrentAccount),
                        )
                        openAgentLatest(AppRoute.Agent)
                    }
                }
            } else AgentInsights.None
            AgentInsightHub.insights = engine
            onDispose {
                if (AgentInsightHub.insights === engine) AgentInsightHub.insights = AgentInsights.None
            }
        }
        fun locateDownload(uri: String) = open(AppRoute.DownloadManager(focusFileUri = uri))
        val handleIntent: (KtorLaunchIntent) -> Unit = { intent ->
            if (agent.isCurrentAccount() && intent.generation == platform.currentLaunchGeneration()) {
                if (intent.shared) {
                    if (intent.images.isEmpty()) {
                        if (agent.receiveSharedText(intent.text)) open(AppRoute.Agent)
                    } else {
                        scope.launch {
                            if (agent.receiveShared(intent.text, intent.images)) open(AppRoute.Agent)
                        }
                    }
                } else {
                    val tokenTarget = platform.notifications.consumeLmsNoticeToken(intent.text, active?.accountId)
                    if (tokenTarget != null) {
                        val owner = active?.accountId
                        val (route, inboxIds) = tokenTarget
                        if (owner != null) {
                            if (navigator.current == route &&
                                platform.notifications.isLmsNoticeResolved(route, owner) &&
                                agent.isCurrentAccount()
                            ) {
                                platform.notifications.onLmsNoticeAcknowledged(route, owner, inboxIds)
                            } else {
                                pendingLmsNoticeAck = Triple(route, owner, inboxIds)
                            }
                        }
                        open(route)
                    } else if (!notices.handleIntent(intent.text, ::open, ::forwardToAgent)) {
                        val link = XjtuDeepLink.parse(intent.text)
                        if (link == null) {
                            val shortcut = platform.shortcuts.resolveUri(intent.text)
                            if (shortcut != null) open(shortcut) else platform.notify(DataStrings.current.commonUnrecognizedLink)
                        } else {
                            link.prompt?.takeIf { it.isNotBlank() }?.let {
                                AgentPendingPrompt.offer(
                                    AgentPendingPrompt.Pending(it, draftOnly = true, isCurrent = agent::isCurrentAccount),
                                )
                            }
                            open(link.route)
                        }
                    }
                }
            }
        }
        val composedIdentity = identity
        SideEffect {
            if (composedIdentity.ready && !composedIdentity.unavailable) {
                platform.markLaunchRestored(composedIdentity.epoch)
            }
            handlers.value = composedIdentity to handleIntent
        }
        fun login(username: String, password: String) {
            profileLogin.submit(
                windowScope,
                enabled = identity.ready && !identity.unavailable,
                rejected = { it is PasswordInvalidatedException },
            ) {
                accounts.loginFromProfile(username, password, accountType)
            }
        }
        fun loginSession() = MobileLoginSession(
            sessionKey = epoch,
            accountId = active?.accountId,
            hasCredentials = { loggedIn },
            isSiteReady = { type -> accounts.isSiteReady(epoch, type) },
            awaitingMfaInput = accounts.mfa.awaitingMfaInput,
            startLogin = { type ->
                val job = accounts.siteLogin(epoch, active?.accountId.orEmpty(), type)
                job::await
            },
        )
        fun textbookLibraryFor(id: String) =
            accounts.textbookLibrary(epoch, id, platform.textbooks.disk(id), vpn::fromVpnUrl, platform::decodeCampusText)

        val scanner: @Composable (() -> Unit, (LibrarySeatQr) -> Unit) -> Unit = { dismiss, onSeat ->
            val owner = homeAccount?.takeIf { homeReady }
            MobileQrLoginScreen(
                epoch = epoch, sessionKey = owner?.accountId,
                transport = { owner?.let { accounts.qrTransport(epoch, it.accountId) } },
                nickname = owner?.nickname, username = owner?.accountId.orEmpty(),
                camera = platform.qrCamera, onBack = dismiss, onLibrarySeat = onSeat,
            )
        }
        val restorePlugin: @Composable (AppRoute) -> Unit = { route ->
            val visible = LocalPageVisible.current.value
            LaunchedEffect(route, visible) {
                if (visible && navigator.current == route && agent.isCurrentAccount()) {
                    back()
                    open(route)
                }
            }
        }
        val renderBrowser: @Composable (MobileEmbeddedBrowserPage, () -> Boolean) -> Unit = { page, isVisible ->
            MobileEmbeddedBrowser(
                page = page,
                isVisible = isVisible,
                ready = identity.ready && !identity.unavailable,
                vpn = vpn,
                isCurrentAccount = agent::isCurrentAccount,
                onBack = ::back,
                onCloseParent = { browser = page.parent },
                onOpenChild = { link -> openBrowser(AppRoute.Browser(link), parent = page) },
                onOpenWithWebVpn = { url ->
                    openBrowser(AppRoute.Browser(url), sessionScope = BrowserLoginScope.SCHOOL_WHITELIST)
                },
                onOpenAgent = { open(AppRoute.Agent) },
                onExternal = ::external,
            )
        }
        val pokes = remember(agent) { PidaiPokeState() }
        val rejectedAccounts by CasGate.rejectedAccounts.collectAsState()
        val onAuthExpired = rememberMobileAuthExpiryHandler(
            resetKey = epoch to active?.accountId,
            accountId = homeAccount?.accountId,
            isCurrent = { homeAccount != null && accounts.ownsSession(epoch, homeAccount.accountId) },
            invalidateSite = { type -> accounts.invalidateSite(epoch, type) },
            openRoute = ::open,
        )
        val proactiveSource = remember(agent, schedule, homeAccount?.accountId) {
            MobileProactiveSource(
                isCurrent = agent::isCurrentAccount,
                schedule = schedule,
                accountId = homeAccount?.accountId,
                installedOn = { installedOnState.value },
                libraryPendingAction = { owner, now ->
                    val timer = platform.notifications.loadLibraryTimer(owner) ?: return@MobileProactiveSource null
                    val remaining = timer.deadlineEpochMs?.let {
                        ((it - LocalDateTime(now.date, now.time)
                            .toInstant(CampusTimeZone).toEpochMilliseconds()) / 60_000L)
                            .coerceAtLeast(0L)
                    }
                    if (remaining != null && remaining <= 10L) DataStrings.current.ktorMobileSessionExpiresSoon(timer.kind.label, timer.seatId) else null
                },
            )
        }
        val pidaiEnv = remember(agent, proactiveSource) {
            MobilePidaiStageEnv(
                captureSessionFn = { agent::isCurrentAccount },
                voiceKeyFn = { agent.loadConfig().voiceKey },
                voiceAvailableFn = { agent.voiceAvailable(agent.loadConfig()) },
                proactive = proactiveSource,
            )
        }
        val agentPushPreferences: @Composable () -> Unit = {
            MobilePidaiPushPreferences(
                onScheduleSync = {
                    homeAccount?.accountId?.let { id ->
                        scope.launch { platform.notifications.syncPidaiDeferredSchedule(id, agent::isCurrentAccount) }
                    }
                },
            )
        }
        MobileWindowBindings(
            pokes = pokes,
            open = ::open,
            login = ::loginSession,
            online = platform::isOnline,
            scheduleKey = schedule,
            voice = voice,
            holdStart = { (::beginAgentVoice).takeIf { agent.voiceAvailable(agent.loadConfig()) } },
            accountId = homeAccount?.accountId,
            passwordRejected = homeAccount?.accountId?.let { it in rejectedAccounts } == true,
            onAuthExpired = onAuthExpired,
            pidaiEnv = pidaiEnv,
            proactiveSource = proactiveSource,
            hoverAgent = { onNavigate, onClose ->
                val picker = rememberMobileAgentImagePicker(agent, agent::isCurrentAccount, agent::pickImages)
                MobileHoverAgentContent(
                    host = agent.host,
                    imagePicker = picker,
                    voiceInput = voice,
                    session = viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                    onNavigate = onNavigate,
                    onClose = onClose,
                    onToolNavigate = { route ->
                        var accepted = false
                        navigate(route) { accepted = true }
                        accepted
                    },
                    appearanceSection = { AgentAppearancePreferences(agent.host, pushPreferences = agentPushPreferences) },
                    pushPreferences = agentPushPreferences,
                )
            },
            overlays = {
                if (homeReady) announcements.Dialog()
                if (showPaymentCode && homeReady) {
                    val close = { showPaymentCode = false }
                    MobilePaymentOverlay(onDismiss = close, session = loginSession()) {
                        DisposableEffect(Unit) {
                            val owner = platform.acquireWindowBrightness()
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
            sheets = { FeedbackPromptSheet(platform.profile.feedbackSource, platform.appVersionCode, platform.appVersion) },
            toolsSearchBar = { ZyxfTabHeader(study) },
            content = {
                MobileContent(
                    profile = {
                        KtorMobileProfileContent(
                            platform = platform, identity = identity, active = active,
                            homeAccount = homeAccount, hello = hello, epoch = epoch,
                            profileLogin = profileLogin, retryStorage = retryStorage,
                            scrollBehavior = scrollBehavior, top = top, bottom = bottom,
                            onNavigate = ::open, onLogin = ::login,
                            onLogout = { windowScope.platformAction(platform) { accounts.logout() } },
                        )
                    },
                    home = {
                        KtorMobileHomeContent(
                            platform = platform, settings = settings, scope = scope,
                            navigator = navigator, mainTabs = mainTabs, search = search,
                            vpn = vpn, epoch = epoch, accountType = accountType,
                            homeAccount = homeAccount, homeReady = homeReady, hello = hello,
                            schedule = schedule, campusCard = campusCard, homePreview = homePreview,
                            publicStats = publicStats, homeRefresh = homeRefresh, plugins = plugins,
                            announcements = announcements, notices = notices, homeSettings = homeSettings,
                            top = top, bottom = bottom,
                            onOpen = ::open, onOpenExternal = ::external, onOpenWeb = ::web,
                        )
                    },
                    pages = MobilePages(
                        plugins = { current -> MobilePluginManagement(current, plugins.host, ::back, ::open) },
                        plugin = restorePlugin,
                        pluginTools = restorePlugin,
                        webPlugin = { route ->
                            KtorWebPluginRoute(
                                platform = platform, route = route, navigator = navigator,
                                mainTabs = mainTabs, tabId = tab?.id, identity = identity,
                                active = active, epoch = epoch, vpn = vpn, plugins = plugins,
                                pluginPositions = pluginPositions, lmsIdentity = lmsIdentity,
                                onBack = ::back, renderBrowser = renderBrowser,
                            )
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
                                            value = platform.profile.cachedAccountAvatar(id, allowed)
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
                            CompositionLocalProvider(LocalUriHandler provides links) {
                                MobileBulletinDetail(
                                    current, platform.appVersion, platform.appVersionCode, updates = updates,
                                    onBack = ::back, onOpenUrl = { openBrowser(AppRoute.Browser(it), staticLink = true) },
                                )
                            }
                        },
                        schedule = {
                            // Restoring a guest can replace the host without changing the account ID.
                            // Restart bindings and header effects with their ViewModelStore.
                            key(schedule) {
                                val owner = rememberMobilePageOwner()
                                CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                                    MobileSchedulePage(
                                        host = schedule, scrollBehavior = scrollBehavior, onNavigate = ::open,
                                        contentTopPadding = top, contentBottomPadding = bottom,
                                        header = scheduleHeader,
                                        onAuthExpiredBack = ::back, standaloneBack = if (tab == null) ::back else null,
                                        wallpaperEditor = { courses, week, dismiss ->
                                            val current = remember(schedule) { schedule.captureSession() }
                                            ScheduleWallpaperEditor(
                                                courses, week, dismiss,
                                                LocalWindowInfo.current.containerSize,
                                                saveImage = { image, name -> platform.savePngToAlbum(image, name, current) },
                                                saveAndViewImage = { image, name -> platform.saveAndViewPng(image, name, current) },
                                            )
                                        },
                                        systemCalendarPanel = { load, export, dismiss ->
                                            SystemCalendarPanelContent(
                                                load, dismiss,
                                                rememberPicker = { platform.calendar.icsPicker(it) },
                                                onExport = export,
                                                preferences = { SystemCalendarReadPreferences(platform.calendar.readHost) },
                                            )
                                        },
                                    )
                                }
                            }
                        },
                        scan = {
                            scanner(::back) { qr ->
                                if (navigator.current == AppRoute.QrScan && AccountContext.switchEpoch == epoch) {
                                    openScannedSeat(qr, ::back) { request ->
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
                                val picker = rememberMobileAgentImagePicker(agent, agent::isCurrentAccount, agent::pickImages)
                                MobileAgentScreen(
                                    heroLine = pokes.heroLine, heroPokes = pokes.heroPokes,
                                    host = agent.host, onNavigate = ::open, extraBottomPadding = bottom,
                                    onToolNavigate = { route ->
                                        var accepted = false
                                        navigate(route) { accepted = true }
                                        accepted
                                    },
                                    imagePicker = picker, voiceInput = voice,
                                    header = header, scrollBehavior = scrollBehavior,
                                    session = viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                    contentTopPadding = inset,
                                    appearanceSection = { AgentAppearancePreferences(agent.host, pushPreferences = agentPushPreferences) },
                                    pushPreferences = agentPushPreferences,
                                )
                            }
                        },
                        settings = {
                            CompositionLocalProvider(LocalUriHandler provides links) {
                                MobileSettingsPage(
                                    store = settings, versionName = platform.appVersion,
                                    hasCredentials = loggedIn, demo = false,
                                    onBack = ::back, onAppearanceChanged = { refreshAppearance() },
                                    dataPrivacySection = {
                                        MobileDataPrivacySection(
                                            archive = {
                                                val archiveSession = agent.captureSession()
                                                val restoreScope = rememberCoroutineScope()
                                                FullArchiveImportPreference(
                                                    current = archiveSession,
                                                    pick = platform.archive::pickArchiveEntries,
                                                    ledger = platform.archive.importLedger(),
                                                    skippedRowFamilies = setOf(ArchiveRowFamilies.Family.DOWNLOAD_TASKS),
                                                    skipCredentialStores = true,
                                                    targetOf = { manifest -> platform.archive.importTarget(manifest, archiveSession) },
                                                ) {
                                                    AppSkins.reload()
                                                    schedule.onScheduleSynced()
                                                    refreshAppearance()
                                                }
                                                val remoteHost = remember(archiveSession) {
                                                    platform.archive.createRemoteBackupHost(allowCredentials = false)
                                                }
                                                WebDavBackupPreference(remoteHost, restoreScope) {
                                                    AppSkins.reload()
                                                    schedule.onScheduleSynced()
                                                    refreshAppearance()
                                                }
                                            },
                                            cacheAndDiagnostics = {
                                                key(schedule) {
                                                    MobileCachePreference(
                                                        visit = { clear -> withContext(Dispatchers.IO) { schedule.visitCache(clear) } },
                                                        refresh = { platform.refreshWidgets("") },
                                                    )
                                                }
                                            },
                                            readExamPlace = { ScheduleCards.showExamPlace() },
                                            writeExamPlace = {
                                                ScheduleCards.setShowExamPlace(it)
                                                platform.refreshWidgets("schedule")
                                            },
                                        )
                                    },
                                ) {
                                    remember(agent, notices, scheduleNotifications, plugins, schedule) {
                                        KtorMobileSettingsHost(
                                            platform, agent, updates, notices, { openSettingsWeb(it) },
                                            scheduleNotifications, plugins, schedule::visitCache, schedule,
                                            onNetworkModeChanged = { scope.platformAction(platform) { accounts.applyNetworkMode() } },
                                            syncWebDavSchedule = {
                                                scope.launch { platform.notifications.syncWebDavDeferredSchedule(agent.accountId, agent::isCurrentAccount) }
                                            },
                                            syncPidaiSchedule = {
                                                scope.launch { platform.notifications.syncPidaiDeferredSchedule(agent.accountId, agent::isCurrentAccount) }
                                            },
                                        ) { refreshAppearance() }
                                    }
                                }
                            }
                        },
                        game = { game ->
                            game.Content(
                                back = ::back, navigate = ::open,
                                lobby = {
                                    val ble = remember { platform.game.createBleGatt() }
                                    val nearLink = remember { platform.game.createNearLink() }
                                    val foregroundPage = LocalPageVisible.current.value
                                    DisposableEffect(ble, nearLink, foregroundPage) {
                                        onDispose {
                                            nearLink.close()
                                            ble.close()
                                        }
                                    }
                                    remember(ble, nearLink) {
                                        MobileOnlineLobby(
                                            ble = ble.gatt,
                                            camera = platform.qrCamera,
                                            permission = { result ->
                                                LaunchedEffect(ble, nearLink) {
                                                    val bleGranted = ble.requestPermission()
                                                    if (bleGranted) nearLink.requestPermission()
                                                    result(bleGranted)
                                                }
                                            },
                                            nearLink = nearLink.gatt,
                                        )
                                    }
                                },
                                landmarks = {
                                    produceState<List<ImageBitmap>>(emptyList()) {
                                        value = platform.game.hopLandmarks()
                                    }.value
                                },
                            ) { session, display, modifier ->
                                val leave by rememberUpdatedState { platform.game.onMergeRendererLost(::back) }
                                val surface = remember(session) { platform.game.createSurface(session) { leave() } }
                                val visible = LocalPageVisible.current.value
                                MobileBoundsSurface(
                                    modifier = modifier.background(display.background),
                                    visible = visible,
                                    onBoundsAndVisibility = { bounds, shown ->
                                        surface.display(bounds, display.copy(paused = display.paused || !shown))
                                    },
                                    onDisposeSurface = surface::close,
                                )
                                if (visible && !surface.ready) LoadingState(message = null, modifier = modifier)
                            }
                        },
                        community = { current ->
                            val diagnostics = remember {
                                FeedbackDeviceDiagnostics(
                                    platform.profile.deviceDiagnosticsLabel,
                                    platform.profile::readFeedbackDevice,
                                )
                            }
                            CompositionLocalProvider(
                                LocalUriHandler provides links,
                                LocalFeedbackDeviceDiagnostics provides diagnostics,
                                LocalCommunityDeviceDiagnostics provides diagnostics,
                            ) {
                                MobileCommunityPage(
                                    route = current, demo = false,
                                    client = { checkNotNull(communityClient) },
                                    polls = { remember { MobileFeedbackPolls(platform.appVersion, platform.appVersionCode, separateFeed = true) } },
                                    onBack = ::back, openUrl = ::external, navigate = ::open,
                                )
                            }
                        },
                        textbooks = { current ->
                            val accountId = active?.accountId
                            val entry = com.xjtu.toolbox.nav.MobileTextbookEntry(current, accountId != null, ::open)
                            MobileTextbookPage(
                                catalog = remember(epoch, accountId) {
                                    accountId?.let { accounts.textbooks(epoch, platform::decodeCampusText) }
                                },
                                library = remember(epoch, accountId) { accountId?.let(::textbookLibraryFor) },
                                localPdf = remember(epoch, accountId) { platform.textbooks.createLocalPdfStore() },
                                shelf = platform.textbooks.shelf,
                                cache = schedule.screenCache,
                                termTextbooks = remember(schedule) {
                                    object : JiaocaiTermTextbooks {
                                        override suspend fun currentTerm() = schedule.screenCache.currentTermTextbooks()
                                    }
                                },
                                onBack = ::back,
                                onOpenBook = entry.onOpenBook,
                                initialTab = entry.initialTab,
                                authExpiredRoute = entry.route,
                                libraryKey = ":$epoch:${accountId.orEmpty()}",
                            ) { shelf ->
                                val importScope = rememberCoroutineScope()
                                val launch: () -> Unit = {
                                    importScope.launch {
                                        importShelfPdf(errorMessage = { platform.errorMessage(it) }) {
                                            platform.textbooks.importLocalPdf(shelf)
                                        }
                                    }
                                }
                                launch
                            }
                        },
                        reader = { current ->
                            val accountId = active?.accountId
                            MobileTextbookReader(
                                route = current, shelf = platform.textbooks.shelf, onBack = ::back,
                                localPdf = remember(current.ssno, epoch, accountId) { platform.textbooks.createLocalPdfStore() },
                            ) { show ->
                                show(remember(current.ssno, epoch, accountId) { accountId?.let(::textbookLibraryFor) })
                            }
                        },
                        report = {
                            val installed by produceState<LocalDate?>(null) { value = platform.report.loadInstallDate() }
                            val env = remember(epoch, active?.accountId, schedule, reports) {
                                platform.report.createEnvironment(
                                    active?.accountId, accountType, schedule, campusCard,
                                    epoch, reports,
                                ) { installed }
                            }
                            TermReportPage(
                                env, onBack = ::back, onNavigate = ::openAsPage,
                                logoDataUri = platform.report::loadLogoDataUri, showDebugExamples = false,
                            ) { report, busy, refresh, load ->
                                val viewerScope = rememberCoroutineScope()
                                val viewer = remember(viewerScope, report.html) {
                                    platform.report.createViewer(viewerScope, schedule.captureSession())
                                }
                                val ownsReport = remember(schedule) { schedule.captureSession() }
                                SharedReportViewer(report, busy, refresh, load, viewer) { id, playing, state, failed ->
                                    ReportMusic(
                                        id, playing, state, failed,
                                        platform.report::publicRedirect,
                                    ) { platform.report.createMusicOutput(ownsReport) }
                                }
                            }
                        },
                        fitness = {
                            if (active != null) {
                                val accountId = active.accountId
                                val services = remember(epoch, accountId) { com.xjtu.toolbox.account.KtorSports(accounts, epoch) }
                                val writes = remember(accountId) { ktorSportsWriteStore(accountId) }
                                val page = MobileFitnessPage(
                                    accountId, epoch, schedule.screenCache, teaching = { teaching },
                                    current = { accounts.ownsSession(epoch, accountId) }, navigate = ::open,
                                ) { stat ->
                                    scope.platformAction(platform) {
                                        accountFeeds?.refreshState?.publishFitness(
                                            schedule.screenCache, stat,
                                            publishIfCurrent = { write ->
                                                accounts.withIdentityLock {
                                                    if (accounts.ownsSession(epoch, accountId)) write()
                                                }
                                            },
                                        )
                                    }
                                }
                                MobileCampusSportsScreen(
                                    services.sports, services.fitness, page.accountKey,
                                    onBack = ::back,
                                    onOpenWeb = page::openWeb,
                                    onScoreLoaded = page::scoreLoaded,
                                    loadTermStart = page.calendar::start,
                                    writeStore = writes,
                                    enrollYear = { platform.enrollYearOf(epoch, accountId) },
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
                                            MobileSportsLiveRunHost(
                                                entryResult = launch,
                                                webUiLoaded = webUiLoaded,
                                                initialBgLocationEnabled = platform.sportsBgLocationBridgeEnabled(),
                                                onBgLocationChanged = platform::setSportsBgLocationBridgeEnabled,
                                                leaveMessage = SportsRunWeb.LEAVE_MESSAGE,
                                                onClose = onClose,
                                                createController = { entry, themeSnapshot, close ->
                                                    platform.browser.createSportsRunController(
                                                        entry, epoch, accountId, webUi, themeSnapshot, close,
                                                    )
                                                },
                                            )
                                        }
                                    },
                                )
                            }
                        },
                        official = {
                            val visible = LocalPageVisible.current
                            OfficialServicesDirectoryScreen(
                                vm = viewModel { OfficialServicesDirectoryViewModel(directory) },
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
                                showMessage = platform::notify,
                                renderIcon = { url, tint, modifier, loaded ->
                                    val icon by produceState(directory.cachedIcon(url), url, directory) {
                                        if (value == null) value = directory.icon(url)
                                    }
                                    SideEffect { loaded(icon != null) }
                                    icon?.let { androidx.compose.foundation.Image(it, null, modifier, colorFilter = tint) }
                                },
                                onOpenSuperApp = {
                                    val superAppUrl = OfficialServicesQuery.ORIGIN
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
                                        ).site == com.xjtu.toolbox.auth.LoginType.LMS
                                    ) {
                                        navigate(route, sessionScope = BrowserLoginScope.LMS_WEB) {}
                                    } else open(route)
                                },
                                onAskAgent = ::forwardToAgent,
                                videoPlayer = lmsPlayer, cacheStore = lmsCache, files = studyHost.files,
                                homeworkScope = studyScope,
                                onHomeworkSubmitted = { courseId, activityId ->
                                    withContext(Dispatchers.IO) {
                                        accounts.withIdentityLock {
                                            if (active != null && accounts.ownsSession(epoch, active.accountId)) {
                                                confirmLmsHomework(active.accountId, courseId, activityId)
                                            }
                                        }
                                    }
                                },
                                warmUpSso = active?.accountId?.let { accountId ->
                                    suspend { accounts.prepareLmsBrowserSso(epoch, accountId) }
                                },
                                onInitialRouteResolved = {
                                    active?.accountId?.takeIf { agent.isCurrentAccount() }?.let {
                                        platform.notifications.markLmsNoticeResolved(current, it)
                                    }
                                    val pending = pendingLmsNoticeAck
                                    if (pending?.first == current && pending.second == active?.accountId && agent.isCurrentAccount()) {
                                        platform.notifications.onLmsNoticeAcknowledged(current, pending.second, pending.third)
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
                                platform.media.createVideoPlayer(
                                    allowLocalReplay = { replayDownloads?.canPlayLocal(it) == true },
                                    ownsAccount = {
                                        replayDownloads != null &&
                                            active?.accountId?.let { accounts.ownsSession(epoch, it) } == true
                                    },
                                )
                            }
                            val playback = playing
                            if (playback != null) {
                                localPlayer.Play(playback) { playing = null }
                            } else {
                                DownloadManagerScreen(
                                    host = replayDownloads?.manager, files = studyHost.files, onBack = ::back,
                                    focusFileUri = current.focusFileUri,
                                    dirInfo = platform.media.downloadDirInfo(replayDownloads != null),
                                    onPlayTask = replayDownloads?.let { downloads -> { task -> playing = downloads.playback(task) } },
                                )
                            }
                        },
                        campusMap = { route ->
                            com.xjtu.toolbox.campusmap.CampusMapScreen(route.place, ::back) {
                                platform.foregroundFix(100)
                            }
                        },
                        faceCheckIn = {
                            // Generic web views cannot provide the dedicated camera permission checks.
                            androidx.compose.runtime.LaunchedEffect(Unit) {
                                com.xjtu.toolbox.platform.showBriefMessage(DataStrings.current.ktorMobileSessionFaceCheckUnavailableAppDevice)
                                back()
                            }
                        },
                        campus = { current ->
                            KtorCampusRouteContent(
                                platform = platform, current = current, navigator = navigator,
                                mainTabs = mainTabs, tabId = tab?.id, scope = scope,
                                epoch = epoch, active = active, homeAccount = homeAccount,
                                homeReady = homeReady, accountType = accountType,
                                profileData = profileData, hello = hello, agent = agent,
                                schedule = schedule, library = library, campusCard = campusCard,
                                noticeSource = noticeSource, directory = directory,
                                teaching = teaching, coupon = coupon, couponPage = couponPage,
                                announcements = announcements, studyHost = studyHost, vpn = vpn,
                                scanner = scanner, onBack = ::back, onOpen = ::open,
                                onOpenWeb = ::web, onOpenExternal = ::external,
                                onForwardToAgent = ::forwardToAgent,
                                onOpenCertificateLink = {
                                    openBrowser(
                                        it, staticLink = true,
                                        publicEntry = com.xjtu.toolbox.profile.publicCertificateUrl(it),
                                    )
                                },
                                onNavigateWithScope = { page, loginScope ->
                                    navigate(page, sessionScope = loginScope) {}
                                },
                            )
                        },
                    ),
                )
            },
        )
    }
}
