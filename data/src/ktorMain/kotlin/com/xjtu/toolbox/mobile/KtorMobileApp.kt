package com.xjtu.toolbox.mobile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.agent.AcademicQueries
import com.xjtu.toolbox.agent.AgentMfaRequest
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.CalendarAgentQueries
import com.xjtu.toolbox.agent.CardAgentQuery
import com.xjtu.toolbox.agent.LmsAgentQueries
import com.xjtu.toolbox.agent.RoomAgentQueries
import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.advisorContactText
import com.xjtu.toolbox.agent.agentGrades
import com.xjtu.toolbox.agent.agentScheduleQuery
import com.xjtu.toolbox.agent.agentTextbooksQuery
import com.xjtu.toolbox.agent.readAgentAttendance
import com.xjtu.toolbox.agent.readAgentCoupons
import com.xjtu.toolbox.agent.readAgentFaculty
import com.xjtu.toolbox.agent.readAgentFitnessScore
import com.xjtu.toolbox.agent.readAgentSchoolCourses
import com.xjtu.toolbox.agent.readAgentZyxf
import com.xjtu.toolbox.agent.yellowPageAgentQuery
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.scores
import com.xjtu.toolbox.account.siteChannel
import com.xjtu.toolbox.account.timetable
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.SilentReAuth
import com.xjtu.toolbox.auth.MfaDialogHost
import com.xjtu.toolbox.auth.ktorCampusPublicClient
import com.xjtu.toolbox.lms.AppLmsSource
import com.xjtu.toolbox.lms.KtorLmsIdentity
import com.xjtu.toolbox.lms.LMS_NON_DEADLINE_TYPES
import com.xjtu.toolbox.lms.LmsApi
import com.xjtu.toolbox.lms.LmsBulletin
import com.xjtu.toolbox.lms.LmsDownloadJob
import com.xjtu.toolbox.lms.LmsDownloadResult
import com.xjtu.toolbox.lms.LmsFiles
import com.xjtu.toolbox.lms.LmsReplayVideo
import com.xjtu.toolbox.lms.LmsUpload
import com.xjtu.toolbox.lms.readLmsReplay
import com.xjtu.toolbox.auth.webVpnAesCfb128
import com.xjtu.toolbox.browser.BrowserReturnPositions
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.BulletinApi
import com.xjtu.toolbox.bulletin.BulletinHistorySource
import com.xjtu.toolbox.bulletin.MobileUpdates
import com.xjtu.toolbox.bulletin.isAndroidPackageLink
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.card.todaySummaryOf
import com.xjtu.toolbox.demo.AccountPageScope
import com.xjtu.toolbox.demo.DemoAccountSettings
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.LocalDemoAccountSettings
import com.xjtu.toolbox.feedback.FeedbackApi
import com.xjtu.toolbox.feedback.FeedbackStore
import com.xjtu.toolbox.game.board.LeaderboardHost
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.legal.EulaScreen
import com.xjtu.toolbox.library.KtorLibraryHost
import com.xjtu.toolbox.lms.LmsDueStore
import com.xjtu.toolbox.lms.LmsSource
import com.xjtu.toolbox.lms.StoreLmsCache
import com.xjtu.toolbox.main.LaunchBulletins
import com.xjtu.toolbox.main.LaunchUpdateHost
import com.xjtu.toolbox.media.ExportedFileHistory
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.officialservices.KtorDirectory
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.schedule.KeyValueScheduleCacheStore
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.profile.CallNames
import com.xjtu.toolbox.profile.UsualCampus
import com.xjtu.toolbox.schedule.PrivateScheduleStorage
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.ThemedLoader
import io.github.dzhz.ui.glass.GlassWindow
import io.github.dzhz.ui.glass.glassBarSupported
import com.xjtu.toolbox.ui.theme.XJTUToolBoxTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Ktor 移动外壳共享的设置存储（进程一份）。 */
internal val ktorSettings: SettingsStore by lazy { SettingsStore(keyValueStore(SettingsStore.APP_SETTINGS_FILE)) }

/**
 * 鸿蒙 / Ktor 移动客户端根入口（零 MIUIX，挂载 `origin/dev` 共享手机外壳）。
 */
@Composable
internal fun KtorMobileApp(
    platform: KtorMobilePlatform,
    systemPaletteSeed: () -> Color?,
    bindBack: ((() -> Boolean) -> Unit),
) {
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    val scope = rememberCoroutineScope()
    val links = remember(platform, scope) {
        object : UriHandler {
            override fun openUri(uri: String) {
                scope.launch { platform.openExternalBrowser(uri) }
            }
        }
    }
    var appearanceTick by remember { mutableIntStateOf(0) }
    val refreshAppearance: () -> Unit = remember { { appearanceTick++ } }
    val look = remember(appearanceTick) { KtorLook() }
    // Keep parameter referenced for host contract compatibility; system seed is supplied via ProvideOhosWindow.
    @Suppress("UNUSED_VARIABLE")
    val seedProvider = systemPaletteSeed

    var rootBackAction by remember { mutableStateOf<(() -> Boolean)?>(null) }
    DisposableEffect(bindBack) {
        bindBack { rootBackAction?.invoke() == true }
        onDispose { bindBack { false } }
    }

    CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalUriHandler provides links) {
        XJTUToolBoxTheme(
            useHomeWallpaperSeed = true,
            darkModeOverride = look.darkMode,
            dynamicColor = look.dynamicColor,
            customColorHex = look.colorHex,
            customDarkColorHex = look.darkColorHex,
        ) {
            GlassWindow(glass = glassBarSupported, reducedEffects = look.reducedEffects) {
                KtorWindow(platform, appearanceTick, look, refreshAppearance) { action ->
                    rootBackAction = action
                }
            }
        }
    }
}

/** 一次读齐外观设置，设置页改完整份重读。 */
internal class KtorLook {
    val darkMode = ktorSettings.darkMode
    val dynamicColor = ktorSettings.dynamicColor
    val wideNavigationOnRight = ktorSettings.wideNavigationOnRight
    val reducedEffects = ktorSettings.reducedEffects
    val colorHex = ktorSettings.themeSeedHex(dark = false)
    val darkColorHex = ktorSettings.themeSeedHex(dark = true)
}

/** 跨页面的轻量信号。 */
internal object KtorSignals {
    private val schedule = MutableStateFlow(0)
    val scheduleRevision: StateFlow<Int> = schedule.asStateFlow()
    fun scheduleChanged() = schedule.update { it + 1 }

    private val homeRefresh = MutableStateFlow(0)
    val homeRefreshRevision: StateFlow<Int> = homeRefresh.asStateFlow()
    fun requestHomeRefresh() = homeRefresh.update { it + 1 }
}

/** 公告与版本历史，复用公共 `LaunchBulletins` 和 `BulletinHistorySource`。 */
internal class KtorBulletins(
    private val platform: KtorMobilePlatform,
    private val scope: CoroutineScope,
) {
    val updates: MobileUpdates = platform.createUpdates { true }
    private val updatePrefs by lazy { keyValueStore(UPDATE_NOTICES_STORE) }

    val launch = LaunchBulletins(
        versionName = platform.appVersion,
        versionCode = platform.appVersionCode,
        scope = scope,
        updates = object : LaunchUpdateHost {
            override fun heroNotice(): Bulletin? = resolveKtorHeroNotice(
                candidate = updates.synthetic(),
                dismissedIds = dismissedUpdateIds(),
            )

            override fun dismissHeroNotice(id: String) {
                val next = dismissedUpdateIds() + id
                updatePrefs.putStringSet(UPDATE_DISMISSED_KEY, next)
            }

            override fun openUpdate(fallbackUrl: String?) {
                scope.launch {
                    val opened = if (platform.marketChannelEnabled) updates.open() else false
                    if (!opened) {
                        val target = resolveKtorUpdateFallbackUrl(
                            fallbackUrl = fallbackUrl,
                            marketChannelEnabled = platform.marketChannelEnabled,
                        )
                        if (target != null) platform.openExternalBrowser(target)
                    }
                }
            }
        },
        fetch = ::fetchFeed,
        vote = { pollId, selected -> FeedbackApi.vote(pollId = pollId, selected = selected, anonId = FeedbackStore.anonId()) },
        openUrl = { url -> scope.launch { platform.openExternalBrowser(url) } },
    )
    val history = BulletinHistorySource(platform.appVersion, platform.appVersionCode, ::fetchFeed)

    suspend fun check() {
        launch.showCached()
        if (platform.marketChannelEnabled) {
            runCatching { updates.check(onlyIfUnchecked = true) }
        }
        launch.present(launch.refresh())
        snapshotFlow { InboxStore.version }.collect { launch.onInboxChanged() }
    }

    private fun dismissedUpdateIds(): Set<String> =
        updatePrefs.getStringSet(UPDATE_DISMISSED_KEY).orEmpty()

    private suspend fun fetchFeed(): String? = BulletinApi.fetch(platform.appVersion)?.rawJson
}

internal fun resolveKtorHeroNotice(candidate: Bulletin?, dismissedIds: Set<String>): Bulletin? =
    candidate?.takeUnless { it.id in dismissedIds }

internal fun resolveKtorUpdateFallbackUrl(
    fallbackUrl: String?,
    marketChannelEnabled: Boolean,
): String? {
    val cleaned = fallbackUrl?.trim()?.takeIf { it.isNotEmpty() && !it.isAndroidPackageLink() }
    return cleaned ?: if (!marketChannelEnabled) KTOR_RELEASES_URL else null
}

private const val UPDATE_NOTICES_STORE = "update_notices"
private const val UPDATE_DISMISSED_KEY = "dismissed_ids"

internal const val KTOR_RELEASES_URL = "https://github.com/xjtu-dzhz/dzhz/releases/latest"

private const val ONBOARDING_STORE = "onboarding"
private const val FIRST_RUN_LOGIN_DONE_KEY = "first_run_login_done"

/** 未登录访客模式用的纯内存键值存储，避免触碰空账号的私有磁盘分区。 */
internal class GuestKeyValueStore : KeyValueStore {
    private val data = mutableMapOf<String, Any>()
    override fun getString(key: String): String? = data[key] as? String
    override fun putString(key: String, value: String?) {
        if (value == null) data.remove(key) else data[key] = value
    }
    override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
    override fun putBoolean(key: String, value: Boolean) { data[key] = value }
    override fun getInt(key: String, default: Int): Int = data[key] as? Int ?: default
    override fun putInt(key: String, value: Int) { data[key] = value }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String): Set<String>? = (data[key] as? Set<String>)?.toSet()
    override fun putStringSet(key: String, value: Set<String>) { data[key] = value.toSet() }
    override fun remove(key: String) { data.remove(key) }
    override fun contains(key: String): Boolean = key in data
    override fun keys(): Set<String> = data.keys.toSet()
    override fun clear() = data.clear()
}

internal fun needsKtorFirstRunLogin(): Boolean =
    !keyValueStore(ONBOARDING_STORE).getBoolean(FIRST_RUN_LOGIN_DONE_KEY, false)

internal fun markKtorFirstRunLoginDone() {
    keyValueStore(ONBOARDING_STORE).putBoolean(FIRST_RUN_LOGIN_DONE_KEY, true)
}

/** 绑定到单个账号会话（或未登录访客态）的共享状态，换账号时整体重建。 */
@Stable
internal class KtorWorkspace(
    val platform: KtorMobilePlatform,
    val accounts: KtorAccounts,
    val options: DemoAccountSettings,
    val accountId: String,
    val accountType: AccountType,
    val epoch: Long,
    val demo: DemoScheduleHost?,
    val scope: CoroutineScope,
    val refreshAppearance: () -> Unit,
    val bulletins: KtorBulletins,
    val launches: KtorLaunchReceiver,
) {
    val isDemo: Boolean get() = demo != null
    val isGuest: Boolean get() = demo == null && accountId.isEmpty()
    val isLoggedIn: Boolean get() = !isGuest && isCurrent()
    val nickname: String?
        get() = if (isGuest) null else accounts.state.value.active?.takeIf { it.accountId == accountId }?.nickname?.ifBlank { null }

    val fullName: String
        get() = demo?.student?.name ?: accounts.profileFor(epoch, accountId)?.value?.name?.ifBlank { null }
            ?: nickname.orEmpty()

    fun isCurrent(): Boolean {
        if (!scope.isActive || options.demo != isDemo) return false
        if (isDemo) return true
        return if (isGuest) accounts.ownsGuestSession(epoch) else accounts.ownsSession(epoch, accountId)
    }

    fun isCurrentAgentSession(): Boolean = isCurrent() && (!isGuest || agent.isCurrentAccount())

    /** 小岱在页面真正可见时才会取走内容，写入和取出时都要核对来源会话。 */
    fun openAgentPrompt(
        text: String,
        snapshot: String? = null,
        draftOnly: Boolean = false,
        label: String? = null,
        images: List<String> = emptyList(),
        open: () -> Unit,
    ) {
        if (!isCurrentAgentSession()) return
        AgentPendingPrompt.offer(
            AgentPendingPrompt.Pending(text, snapshot, draftOnly, images, label, isCurrent = ::isCurrentAgentSession),
        )
        open()
    }

    fun publishIfCurrent(block: () -> Unit) {
        accounts.withIdentityLock {
            if (isCurrent()) block()
        }
    }

    val vpn: CampusWebVpnCodec by lazy { CampusWebVpnCodec(::webVpnAesCfb128) }
    val lmsIdentity = accounts.sessionFor(epoch, accountId)?.lmsIdentity ?: KtorLmsIdentity()
    val pluginPositions = BrowserReturnPositions()

    internal val privateStorage by lazy {
        check(!isGuest) { "Guest workspace has no private storage" }
        PrivateScheduleStorage(accountId, ::isCurrent)
    }
    val cache: ScheduleCacheStore by lazy {
        when {
            demo != null -> demo.cache(null)
            isGuest -> KeyValueScheduleCacheStore(GuestKeyValueStore())
            else -> KeyValueScheduleCacheStore(privateStorage.cacheStore())
        }
    }

    val agent: KtorMobileAgentHandle by lazy {
        platform.createAgent(epoch, accountId).apply {
            greetingNameProvider = {
                if (isCurrent()) CallNames.of(accountId, this@KtorWorkspace.fullName) else ""
            }
            loginKeyValue = when {
                demo != null -> DEMO_ACCOUNT_ID
                isGuest -> ""
                else -> "true|$accountId"
            }
            onPidaiTasksChanged = {
                if (!isGuest && demo == null) {
                    scope.launch {
                        platform.notifications.syncPidaiDeferredSchedule(accountId, ::isCurrent)
                    }
                }
            }
            termWeekProvider = {
                if (demo != null || isGuest) null
                else runCatching { ScheduleCache.currentWeek(cache) }.getOrNull()
            }
            mfaSource = if (demo != null || isGuest) null else {
                accounts.mfa.activeMfaRequest.map { req -> req?.let { AgentMfaRequest(it.siteName) } }
            }
            academicQueries = if (demo != null || isGuest) null else buildAcademicQueries()
        }
    }

    private fun buildAcademicQueries(): AcademicQueries = AcademicQueries(
        schedule = { name, args ->
            checkNotNull(ktorSchedule).agentScheduleQuery(
                name = name,
                args = args,
                foreground = { if (isCurrent()) this@KtorWorkspace else null },
                calendarPreferences = platform.calendar.preferences,
                calendarVersion = { platform.calendar.changes.value },
                calendarReadScope = platform.calendar::readScope,
                readCalendarEvents = { from, to -> platform.calendar.events(from, to, accountId) },
            )
        },
        grades = { term ->
            val all = withContext(Dispatchers.IO) {
                accounts.scores(epoch, accountId, interactive = false, preciseInteractive = false).reportedGrades()
            }
            agentGrades(all, term)
        },
        calendar = { args ->
            CalendarAgentQueries(cache, checkNotNull(ktorSchedule).publicFeeds.calendar).query(args)
        },
        textbooks = { course, term ->
            checkNotNull(ktorSchedule).agentTextbooksQuery(course, term)
        },
        rooms = { args ->
            val room = RoomAgentQueries.query(
                source = checkNotNull(ktorSchedule).roomTools,
                args = args,
                usualCampus = UsualCampus.of(accountId, cache),
            )
            ScheduleAgentResult(room.text, room.widget)
        },
        yellowPage = { query, category, limit ->
            yellowPageAgentQuery(checkNotNull(ktorSchedule).publicFeeds.yellowPage, query, category, limit)
        },
        schoolCourses = { args ->
            readAgentSchoolCourses(accounts, epoch, accountId, args)
        },
        attendance = { limit ->
            readAgentAttendance(accounts, epoch, accountId, cache, limit)
        },
        fitness = { year ->
            readAgentFitnessScore(accounts, epoch, accountId, year)
        },
        coupons = { status ->
            readAgentCoupons(accounts, epoch, accountId, cache, status)
        },
        library = { args ->
            library?.agentAvailability(args) ?: ScheduleAgentResult(ToolReply.empty("library"))
        },
        card = { days, detail ->
            CardAgentQuery.query(card.homeSource(), cache, days, detail, ::isCurrent)
        },
        materials = { args ->
            readAgentZyxf(args)
        },
        faculty = { args ->
            readAgentFaculty(args)
        },
        lms = lms?.let { source ->
            { name, args ->
                LmsAgentQueries(source, cache, { LmsDueStore.load(accountId) }).query(name, args)
            }
        },
        advisor = {
            advisorContactText(accounts.profileFor(epoch, accountId)?.value)
        },
        publicProfile = {
            accounts.profileFor(epoch, accountId)?.value
        },
        todoAccount = accountId,
    )

    val card: KtorCampusCard by lazy {
        KtorCampusCard(
            accounts = accounts,
            epoch = epoch,
            owner = if (demo != null || isGuest) null else accountId,
            summarizeToday = ::todaySummaryOf,
            onWidgetUpdated = { if (!isGuest) platform.refreshWidgets("card") },
        )
    }

    val exportedFiles: ExportedFileHistory by lazy {
        platform.media.exportedFileHistory(accountId)
    }

    val lmsCache: StoreLmsCache by lazy {
        StoreLmsCache(cache, Dispatchers.IO)
    }

    // The queue belongs to the authenticated workspace, not to a page composition.
    val replayDownloads: KtorReplayDownloadsHandle? by lazy {
        if (isDemo || isGuest) null
        else platform.media.createReplayDownloads(epoch, accountId, scope) { id ->
            checkNotNull(lms).activityDetail(id)
        }
    }

    private fun createLms(interactive: Boolean): LmsSource {
        val delegate = platform.media.createLmsFiles(epoch, accountId, exportedFiles)
        return AppLmsSource(
            siteProvider = { accounts.siteChannel(epoch, LoginType.LMS, interactive = interactive) },
            files = object : LmsFiles {
                override suspend fun image(url: String): ByteArray? = delegate.image(url)
                override suspend fun upload(upload: LmsUpload): ByteArray? = delegate.preview(upload)
                override val canSave: Boolean = interactive
                override suspend fun save(job: LmsDownloadJob): LmsDownloadResult {
                    check(interactive && isCurrent())
                    return delegate.save(job)
                }
                override fun publicPathLabel(): String = ""
                override val supportsVideoQueue: Boolean = interactive
                override val replayQueueChanges get() = if (interactive) replayDownloads?.delegate?.changes else null
                override fun replayQueueKey(activityId: Int, video: LmsReplayVideo) =
                    com.xjtu.toolbox.lms.lmsReplayTaskKey(activityId, video)
                override suspend fun queueReplayVideos(
                    courseName: String,
                    activityTitle: String,
                    activityId: Int,
                    videos: List<LmsReplayVideo>,
                ): Int {
                    if (!interactive || !isCurrent()) return 0
                    return replayDownloads?.delegate?.enqueue(courseName, activityTitle, activityId, videos) ?: 0
                }
                override suspend fun replayDownloadStates(activityId: Int): Map<String, String> =
                    if (interactive && isCurrent()) replayDownloads?.delegate?.states(activityId).orEmpty() else emptyMap()
            },
            canAnswerRollcall = false,
            createApi = { site ->
                LmsApi(site) { request -> ktorCampusPublicClient.readLmsReplay(request) }
            },
        )
    }

    val lms: LmsSource? by lazy {
        when {
            demo != null -> demo.lms
            isGuest -> null
            else -> object : LmsSource by createLms(interactive = false) {
                override suspend fun markBulletinRead(bulletin: LmsBulletin) = false
                override suspend fun markNotificationsRead() = false
                override suspend fun markNonDeadlineNotificationsRead() = false
            }
        }
    }

    val foregroundLms: LmsSource? by lazy {
        if (isDemo || isGuest) return@lazy lms
        val reads = createLms(interactive = true)
        object : LmsSource by reads {
            // Mobile export prompts for a destination per file. The batch queue
            // serializes these requests instead of opening concurrent pickers.
            override val chooseDownloadLocation = true

            private fun requireOwner() {
                if (!scope.isActive || !isCurrent() || accounts.state.value.active?.accountType != accountType) {
                    throw AccountSwitchedException(LoginType.LMS.label)
                }
            }

            private suspend fun receipt(send: suspend (LmsApi) -> Boolean): Boolean =
                withContext(Dispatchers.IO + SilentReAuth()) {
                    requireOwner()
                    val site = accounts.siteChannel(epoch, LoginType.LMS, interactive = true)
                    send(LmsApi(site)).also { requireOwner() }
                }

            override suspend fun markBulletinRead(bulletin: LmsBulletin) = receipt { it.markBulletinRead(bulletin) }
            override suspend fun markNotificationsRead() = receipt { it.markNotificationsRead() }
            override suspend fun markNonDeadlineNotificationsRead() =
                receipt { it.markNotificationsRead(LMS_NON_DEADLINE_TYPES) }
        }
    }

    val ktorSchedule: KtorScheduleHost? by lazy {
        if (demo != null) null
        else KtorScheduleHost(
            accounts = accounts,
            source = if (isGuest) null else accounts.timetable(epoch, interactive = false),
            publicRequest = platform::publicRequest,
            scope = scope,
            epoch = epoch,
            accountId = if (isGuest) "" else accountId,
            accountType = accountType,
            lms = lms,
            online = { platform.isOnline() != false },
            noticesSummary = { cards, current ->
                if (isGuest) null else noticeDelivery.refreshHomeNotices(accountId, cards, current)
            },
            onShareIcs = platform.calendar::shareIcs,
            onScheduleChanged = {
                if (!isGuest) {
                    KtorSignals.scheduleChanged()
                    KtorCampusLiveActivity.notifyChanged()
                    platform.refreshWidgets("schedule")
                }
            },
            systemCalendarWriter = if (isGuest) null else platform.calendar.createWriter(::isCurrent),
            onOpenSystemCalendar = { event ->
                if (!isGuest) {
                    scope.launch { platform.calendar.openEvent(event, ::isCurrent) }
                    true
                } else false
            },
            readSystemCalendarEvents = { from, to, _ ->
                if (isGuest) emptyList() else platform.calendar.events(from, to, accountId)
            },
            systemCalendarChangeFlow = { platform.calendar.changes.map { } },
            onSystemCalendarMutated = { if (!isGuest) platform.calendar.bumpChanges() },
            enrollYearOf = platform::enrollYearOf,
        )
    }

    val schedule: ScheduleHost get() = demo ?: checkNotNull(ktorSchedule)

    val library: KtorLibraryHost? by lazy {
        if (demo != null || isGuest) null
        else KtorLibraryHost(
            accounts = accounts,
            epoch = epoch,
            account = accountId,
            scope = scope,
            cacheDirectory = platform::appCacheDirectory,
            lastModifiedMillis = platform::lastModifiedMillis,
            readTimer = { platform.notifications.loadLibraryTimer(accountId) },
            writeTimer = { timer ->
                platform.notifications.saveLibraryTimer(accountId, timer)
                KtorCampusLiveActivity.notifyChanged()
            },
            invalidateHome = {
                try {
                    cache.dropJson(MobileHomeSummaries.summaryKey(AppRoute.Library.id))
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    // The in-memory invalidation still wins when disk cleanup fails.
                }
                KtorSignals.requestHomeRefresh()
            },
            onMyPageSeatCard = platform.notifications::updateSeatCard,
            onDeskBookingConfirmed = platform.notifications::confirmQuietSeatAtDesk,
            bulletinQuietEnabled = platform.notifications::bulletinQuietEnabled,
            claimQuietSeatRefresh = platform.notifications::claimQuietSeatRefresh,
            onQuietSeatRefreshed = { owner, booking, expectedSeat ->
                platform.notifications.updateSeatCard(owner, booking, expectedSeat)
            },
        )
    }

    val directory: KtorDirectory? by lazy {
        if (demo != null || isGuest) null
        else KtorDirectory(
            accounts = accounts,
            epoch = epoch,
            owner = accountId,
            cache = cache,
            cacheDirectory = platform::appCacheDirectory,
            lastModifiedMillis = platform::lastModifiedMillis,
            isOnline = platform::isOnline,
        )
    }

    val noticeDelivery: KtorNoticeDeliveryHandle by lazy {
        platform.notifications.createNoticeDelivery(agent, scope)
    }

    val scheduleNotifications: KtorScheduleNotificationsHandle by lazy {
        platform.notifications.createScheduleNotifications()
    }

    val reportArchives: KtorReportArchivesHandle by lazy {
        platform.report.createArchives(
            accountId = if (demo != null || isGuest) null else accountId,
            calendarSource = demo?.schoolCalendar ?: checkNotNull(ktorSchedule).publicFeeds.calendar,
            isCurrent = ::isCurrent,
        )
    }
}

@Composable
private fun KtorWindow(
    platform: KtorMobilePlatform,
    appearanceTick: Int,
    look: KtorLook,
    refreshAppearance: () -> Unit,
    setBack: ((() -> Boolean)?) -> Unit,
) {
    var eulaAccepted by remember { mutableStateOf(ktorSettings.eulaAccepted) }
    var telemetryDecisionMade by remember(platform) { mutableStateOf(!KtorTelemetryReporter.needsConsent(platform)) }
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxSize()) {
        when {
            !eulaAccepted -> EulaScreen(onAccept = {
                ktorSettings.eulaAccepted = true
                eulaAccepted = true
            })
            !telemetryDecisionMade -> KtorTelemetryConsentDialog { allowed ->
                if (KtorTelemetryReporter.saveDecision(platform, allowed)) {
                    telemetryDecisionMade = true
                    scope.launch { KtorTelemetryReporter.onForeground(platform) }
                } else {
                    showBriefMessage(DataStrings.current.ktorSaveFailedRetry)
                }
            }
            else -> KtorAccountRoot(platform, appearanceTick, look, refreshAppearance, setBack)
        }
    }
}

@Composable
private fun KtorAccountRoot(
    platform: KtorMobilePlatform,
    appearanceTick: Int,
    look: KtorLook,
    refreshAppearance: () -> Unit,
    setBack: ((() -> Boolean)?) -> Unit,
) {
    val accounts = platform.accounts
    val options = remember { LocalDemoAccountSettings() }
    val state by accounts.state.collectAsState()
    val scope = rememberCoroutineScope()
    val bulletins = remember(platform, scope) { KtorBulletins(platform, scope) }
    val launches = remember(platform) { KtorLaunchReceiver(platform::nextLaunchIntent, platform::currentLaunchGeneration) }
    LaunchedEffect(launches) { launches.collect() }

    LaunchedEffect(accounts) {
        withContext(Dispatchers.Default) { accounts.restore() }
    }
    LaunchedEffect(platform) {
        runCatching { KtorTelemetryReporter.onForeground(platform) }
    }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        scope.launch { runCatching { KtorTelemetryReporter.onForeground(platform) } }
    }
    LaunchedEffect(options.demo) {
        if (!options.demo) bulletins.check()
    }

    val demo = remember(options.demo) { if (options.demo) DemoScheduleHost() else null }
    val active = if (demo == null) state.active else null
    val hasSession = active != null && accounts.ownsSession(state.epoch, active.accountId)
    val isLoggedIn = demo != null || hasSession
    var topRoute by remember { mutableStateOf<AppRoute?>(null) }

    when {
        !state.ready && demo == null -> KtorPageBox {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ThemedLoader() }
        }
        state.unavailable && demo == null -> KtorPageBox {
            val s = DataStrings.current
            ErrorState(
                title = s.ktorAccountLoadFailedTitle,
                message = s.ktorCredentialServiceRetry,
                onRetry = { scope.launch { accounts.restore() } },
                modifier = Modifier.fillMaxSize(),
            )
        }
        state.active != null && !hasSession && demo == null -> KtorPageBox {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { ThemedLoader() }
        }
        else -> {
            // 与 Android 主壳一致：未登录也直接进入主界面，首启自动打开一次账号管理页
            val id = if (isLoggedIn) (active?.accountId ?: DEMO_ACCOUNT_ID) else ""
            val type = active?.accountType ?: AccountType.UNDERGRADUATE
            // 演示不持有任何真实登录代次，不能借此申请站点会话或接收网页凭据。
            val epoch = if (demo != null) Long.MIN_VALUE else state.epoch
            // A corrected profile type can change the available routes without an epoch change.
            val session = Triple(id, epoch, type)
            AccountPageScope(session, demo != null) {
                val accountScope = rememberCoroutineScope()
                val workspace = remember(session, demo != null) {
                    KtorWorkspace(
                        platform = platform,
                        accounts = accounts,
                        options = options,
                        accountId = id,
                        accountType = type,
                        epoch = epoch,
                        demo = demo,
                        scope = accountScope,
                        refreshAppearance = refreshAppearance,
                        bulletins = bulletins,
                        launches = launches,
                    )
                }
                KtorMainShell(
                    workspace = workspace,
                    appearanceTick = appearanceTick,
                    look = look,
                    setBack = setBack,
                    onTopRouteChange = { topRoute = it },
                )
            }
        }
    }

    if (demo == null) KtorDialogs(accounts, bulletins, showBulletins = !(topRoute == AppRoute.Accounts && !isLoggedIn))
}

@Composable
private fun KtorDialogs(accounts: KtorAccounts, bulletins: KtorBulletins, showBulletins: Boolean) {
    MfaDialogHost(accounts.mfa)
    LeaderboardHost()
    if (showBulletins) bulletins.launch.Dialog()
}
