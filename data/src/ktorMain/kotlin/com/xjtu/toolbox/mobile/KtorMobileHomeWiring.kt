package com.xjtu.toolbox.mobile

import com.xjtu.toolbox.data.l10n.DataStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.account.Account
import com.xjtu.toolbox.account.AccountSnapshot
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import com.xjtu.toolbox.account.ProfileLoginState
import com.xjtu.toolbox.account.ProfileTabContent
import com.xjtu.toolbox.account.mobileProfileAccount
import com.xjtu.toolbox.account.rememberProfileAvatar
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.bulletin.MobileBulletins
import com.xjtu.toolbox.card.KtorCampusCard
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.home.HomeChannelBadge
import com.xjtu.toolbox.home.HomePreview
import com.xjtu.toolbox.home.MobileHomePage
import com.xjtu.toolbox.home.MobileHomeRefresh
import com.xjtu.toolbox.home.MobileHomeSummaries
import com.xjtu.toolbox.home.homeChannel
import com.xjtu.toolbox.home.mobileHomeStatus
import com.xjtu.toolbox.home.rememberMobileDashboard
import com.xjtu.toolbox.home.rememberMobileHome
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.main.MainTabState
import com.xjtu.toolbox.main.MobileHomeSearch
import com.xjtu.toolbox.nav.AppNavigator
import com.xjtu.toolbox.lms.withLmsDue
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.platform.decodeImageFull
import com.xjtu.toolbox.platform.rememberPhoneDialer
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.plugin.homeServices
import com.xjtu.toolbox.schedule.KtorScheduleHost
import com.xjtu.toolbox.settings.SettingsStore
import io.github.dzhz.ui.page.VisiblePageEffect
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.webvpn.CampusWebVpnCodec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun KtorMobileProfileContent(
    platform: KtorMobilePlatform,
    identity: AccountSnapshot,
    active: Account?,
    homeAccount: Account?,
    hello: HelloProfile?,
    epoch: Long,
    profileLogin: ProfileLoginState,
    retryStorage: (() -> Unit)?,
    scrollBehavior: GlassTopBarScrollBehavior,
    top: Dp,
    bottom: Dp,
    onNavigate: (AppRoute) -> Unit,
    onLogin: (String, String) -> Unit,
    onLogout: () -> Unit,
) {
    val avatarOwner = homeAccount?.accountId?.takeUnless { identity.unavailable }
    val storage = remember(epoch, avatarOwner) {
        avatarOwner?.let { platform.profile.createAvatarStorage(epoch, it) }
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
                                    val selected = platform.pickSystemPhotos(
                                        1, platform.profile.profileAvatarDecodeEdge,
                                    ).singleOrNull()
                                    if (selected != null && storage.isCurrent()) onPicked(selected)
                                } catch (cancel: CancellationException) {
                                    throw cancel
                                } catch (_: Exception) {
                                    showBriefMessage(DataStrings.current.avatarCropperLoadFailed)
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
        onNavigate = onNavigate,
        onLogin = onLogin,
        onAvatarClick = avatar?.edit,
        onLogout = onLogout,
        scrollBehavior = scrollBehavior,
        contentTopPadding = top,
        extraBottomPadding = bottom,
        isLoggingIn = profileLogin.busy,
        loginProgress = profileLogin.progress,
        canLogin = identity.ready && !identity.unavailable,
        loginError = profileLogin.error,
        onLoginErrorChange = { profileLogin.error = it },
        onRetryStorage = retryStorage,
    )
}

@Composable
internal fun KtorMobileHomeContent(
    platform: KtorMobilePlatform,
    settings: SettingsStore,
    scope: CoroutineScope,
    navigator: AppNavigator,
    mainTabs: MainTabState,
    search: MobileHomeSearch,
    vpn: CampusWebVpnCodec,
    epoch: Long,
    accountType: AccountType,
    homeAccount: Account?,
    homeReady: Boolean,
    hello: HelloProfile?,
    schedule: KtorScheduleHost,
    campusCard: KtorCampusCard,
    homePreview: HomePreview,
    publicStats: Map<String, com.xjtu.toolbox.home.HomeStat>,
    homeRefresh: MobileHomeRefresh,
    plugins: KtorPluginsHandle,
    announcements: MobileBulletins,
    notices: KtorNoticeDeliveryHandle,
    homeSettings: MutableState<Boolean>,
    top: Dp,
    bottom: Dp,
    onOpen: (AppRoute) -> Unit,
    onOpenExternal: (String) -> Unit,
    onOpenWeb: (String) -> Unit,
) {
    val accounts = platform.accounts
    val now = rememberCampusNow()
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
                VisiblePageEffect(mode to revision) {
                    online = platform.isOnline()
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
                mobileHomeStatus(
                    true, online, mode, onCampus, settings.allSitesViaWebVpn,
                    isReady = ready::contains,
                )
            }
        }
    }
    val cardState by campusCard.snapshotFlow.collectAsState()
    val snapshot = owner?.let { if (cardState != null) campusCard.homeSnapshot(it) else null }
    val revision = schedule.cacheRevision.collectAsState().value
    val preview = (if (owner == null) HomePreview.Empty else homePreview)
        .display(publicStats, snapshot, now.date, revision)
    val dashboard = rememberMobileDashboard(
        owner = schedule, accountId = owner, now = now,
        revision = revision to snapshot,
        calendarRevision = platform.calendar.changes.collectAsState().value,
        io = Dispatchers.Default,
        cache = { owner?.let { schedule.screenCache } },
        custom = { schedule.customCourses },
        calendar = schedule::systemCalendarEvents,
        holidays = schedule.holidays::peekCached,
        snapshot = { snapshot },
        notices = { notices.watchState.card().entries },
        shelf = { platform.textbooks.shelf.observeAll() },
        initialStats = preview.initialStats,
        publicStats = preview.publicStats,
        current = schedule.captureSession(),
    )
    // Keep the next cold start on the same account-bound snapshot as Android.
    LaunchedEffect(owner, epoch, dashboard.previewLoaded, dashboard.stats) {
        if (owner != null && dashboard.previewLoaded && schedule.captureSession()()) {
            withContext(Dispatchers.Default) {
                if (schedule.captureSession()()) {
                    MobileHomeSummaries.writeSnapshot(schedule.screenCache, dashboard.stats)
                }
            }
        }
    }
    // Keep relative deadlines in sync with the campus clock even when no new feed arrives.
    val displayedStats = remember(dashboard.stats, now) {
        val stats = dashboard.stats
        val key = AppRoute.Lms().id
        val lms = stats[key]
        if (lms?.dueAt == null) stats else stats + (key to lms.withLmsDue())
    }
    MobileHomePage(
        host = rememberMobileHome(
            appVersion = platform.appVersion,
            translationSources = listOf(com.xjtu.toolbox.attendance.l10n.AttendanceStrings),
            refresh = homeRefresh.takeIf { homeReady },
            statusLine = status,
            pluginServices = plugins.host.homeServices(),
            channelBadge = homeChannel(platform.appVersion)?.takeIf { settings.showChannelBanner }
                ?.let { HomeChannelBadge(it, platform.appVersion) },
            today = now.date, audience = accountType,
            nickname = homeAccount?.nickname, fullName = hello?.name,
            fallbackName = owner, inboxAccountId = owner, loggedIn = owner != null,
            studySeatAccount = if (!homeReady) DEMO_ACCOUNT_ID else owner,
            schedule = dashboard.schedule, mealHint = dashboard.mealHint,
            stats = displayedStats, card = preview.card,
            bulletins = announcements.visible, navigate = onOpen,
            courses = { navigator.selectTab(mainTabs, BottomTab.COURSES, onOpen) },
            profile = { navigator.selectTab(mainTabs, BottomTab.PROFILE, onOpen) },
            settings = { homeSettings.value = true },
            dial = rememberPhoneDialer(),
            onBulletinDismiss = announcements::dismiss,
            onBulletinTap = announcements::onHeroTap,
            paymentCode = {
                homeAccount?.takeIf { homeReady && accounts.canRefreshSilently(epoch, it.accountId) }
                    ?.let { accounts.paymentCode(epoch, interactive = false).getBarCode() }
            },
        ),
        extraBottomPadding = bottom,
        contentTopPadding = top,
        settings = homeSettings,
        search = search,
        accountType = accountType,
        onRoute = onOpen,
        onOpenUrl = onOpenExternal,
        onOpenWithWebVpn = { url ->
            scope.platformAction(platform) { onOpenWeb(vpn.toVpnUrl(url)) }
        },
        onAskAgent = {
            AgentPendingPrompt.set(it, draftOnly = true)
            onOpen(AppRoute.Agent)
        },
    )
}
