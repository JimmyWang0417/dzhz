package com.xjtu.toolbox.home

import android.app.Activity
import com.xjtu.toolbox.notification.AutoDndScheduler
import com.xjtu.toolbox.plugin.rememberPluginServices
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.homeStats
import com.xjtu.toolbox.demo.nextUp
import com.xjtu.toolbox.auth.AccountType
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.sharedview.seamlessOpener
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.RoomCustomCourseStore
import com.xjtu.toolbox.util.toJavaTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 首页在 `:app` 这一端：宿主面（[host]）+ 主页设置抽屉的开关。 */
@Stable
internal class AppHome(
    val host: HomeHost,
    /** 「主页设置」抽屉的开关（首页编辑态里点「设置」）。 */
    val showSettingsSheet: MutableState<Boolean>,
)

/** 首页的宿主面（`:app` 这一端）—— 把「首页要的数据从哪来」收成一个对象。 */
@Composable
internal fun rememberAppHome(
    loginState: AppLoginState,
    demo: DemoScheduleHost? = null,
    isRestoring: Boolean = false,
    showQuickActions: Boolean = true,
    /** 预览包（beta/dev）的版本 Badge 开关（外观 | 频道 Badge）；stable 包没有 Badge。 */
    showChannelBadge: Boolean = false,
    bulletinItems: List<Bulletin> = emptyList(),
    onNavigate: (AppRoute) -> Unit,
    /** 这一页在底栏上：点了切 tab，不走一镜到底另开窗口。 */
    onBar: (AppRoute) -> Boolean = { false },
    onNavigateToProfile: () -> Unit = {},
    onNavigateToCourses: () -> Unit = {},
    onBulletinTap: (Bulletin) -> Unit = {},
    onBulletinDismiss: (Bulletin) -> Unit = {},
): AppHome {
    val context = LocalContext.current
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val account = AccountContext.activeAccountId
    val epoch = AccountContext.switchEpoch
    val cardPrefs = if (demo == null) remember(account) { CampusCardCache.cardPrefs(context, account) } else null
    val revision = Triple(HomeSignals.scheduleVersion, HomeSignals.statsVersion, loginState.campusCardCacheVersion)
    val card = remember(cardPrefs, demo, revision, campusNow) {
        MobileHomeCardCache(
            cardPrefs?.getFloat("card_balance_cache", -1f) ?: demo?.student?.cardInfo?.balance?.toFloat() ?: -1f,
            cardPrefs?.getFloat("card_daily_rate_cache", -1f) ?: -1f,
        )
    }
    val dashboard = if (demo != null) {
        val booking = demo.library.currentBooking.collectAsState(initial = demo.library.bookingInfo()).value
        var next by remember(demo) { mutableStateOf<HomeNextUp?>(null) }
        LaunchedEffect(demo, demo.scheduleRevision, campusNow) { next = demo.nextUp(campusNow) }
        remember(demo, booking, demo.scheduleRevision, campusNow, next, com.xjtu.toolbox.game.GameStore.version) {
            MobileDashboard(
                schedule = MobileHomeSchedule(
                    weekNumber = demo.schoolCalendar.currentTerm.currentWeek(campusNow.date),
                    next = next, loaded = true,
                ),
                stats = demo.homeStats(),
            )
        }
    } else {
        val first = remember(account, epoch) { HomeStats.snapshot(context, account) }
        val data = rememberMobileDashboard(
            owner = epoch, accountId = account, now = campusNow,
            revision = revision, calendarRevision = campusNow, io = Dispatchers.IO,
            cache = { DataCache(context, account) },
            custom = { RoomCustomCourseStore(com.xjtu.toolbox.data.AppDatabase.getInstance(context).customCourseDao()) },
            calendar = { from, to -> com.xjtu.toolbox.calendar.SystemCalendar.events(context, from, to) },
            holidays = { HolidayApi.peekCached(it) },
            snapshot = { CampusCardCache.load(context, account) },
            notices = { com.xjtu.toolbox.widget.NoticeWidgetStore.read(context).entries },
            shelf = { com.xjtu.toolbox.jiaocai1.AppJiaocai1ShelfStore(context).observeAll() },
            initialStats = { first },
            current = { AccountContext.activeAccountId == account && AccountContext.switchEpoch == epoch },
        )
        LaunchedEffect(epoch, account, data.schedule.next) {
            val focus = data.schedule.next
            HomeSignals.scheduleReminder = focus?.startAt?.let { HomeSignals.ScheduleFocus(focus.title, it.toJavaTime()) }
        }
        var saved by remember(account, epoch) { mutableStateOf(first) }
        LaunchedEffect(epoch, account, data.stats) {
            if (saved != data.stats && AccountContext.switchEpoch == epoch && AccountContext.activeAccountId == account) {
                withContext(Dispatchers.IO) { HomeStats.saveSnapshot(context, data.stats, account) }
                saved = data.stats
            }
        }
        data
    }

    val audience = if (demo != null) AccountType.UNDERGRADUATE else loginState.accountType
    val isLoggedIn = demo != null || loginState.isLoggedIn
    val showSettingsSheet = remember { mutableStateOf(false) }
    val quickSuggestions = if (demo == null) remember { mobileHomeQuickSuggestions() } else null

    // 一行要放在右上角插画旁边，写短：「校外 · 12/14 就绪」。走不走 WebVPN、哪些子系统没连上，点开看明细
    val heroStatus: HomeStatusLine? = if (demo == null && isLoggedIn) {
        // 写「怎么连」而不只是「在哪」：手动指定了连接模式的直接写模式；自动检测在校外又开着「全部经 WebVPN」的，
        // 写成全经网关（这时 App 里所有站点都走网关，和只有部分站点走网关的普通校外不一样）
        val (netLabel, netTone) = when {
            !loginState.hasNetwork -> "无网络连接" to HomeTone.ALERT
            loginState.networkModeSetting == com.xjtu.toolbox.data.CredentialStore.NETWORK_VPN -> "强制 WebVPN" to HomeTone.ACCENT
            loginState.networkModeSetting == com.xjtu.toolbox.data.CredentialStore.NETWORK_DIRECT -> "强制直连" to HomeTone.NORMAL
            loginState.isOnCampus == true -> "校园网" to HomeTone.NORMAL
            loginState.isOnCampus == false && loginState.allSitesViaWebVpn -> "全经 WebVPN" to HomeTone.ACCENT
            loginState.isOnCampus == false -> "非校园网" to HomeTone.ACCENT
            else -> "检测中" to HomeTone.MUTED
        }
        val types = LoginType.entries
        val ok = types.count { loginState.sessionManager?.getSiteOrNull(it.siteKey())?.hasLogin == true }
        HomeStatusLine(
            subsystems = types.map { HomeSubsystem(it.label, loginState.sessionManager?.getSiteOrNull(it.siteKey())?.hasLogin == true) },
            label = netLabel,
            detail = when {
                isRestoring -> "连接中…"
                ok > 0 -> "$ok/${types.size} 就绪"
                else -> "未连接"
            },
            tone = netTone,
        )
    } else null

    val mobile = key(context, loginState, demo) {
        rememberMobileHome(
            refresh = HomeSignals.refresh,
            paymentCode = {
                loginState.sessionManager?.let { manager ->
                    val site = manager.ensureSite("campus_card", silent = true)
                    com.xjtu.toolbox.pay.PaymentCodeApi(site).getBarCode()
                }
            },
            today = campusNow.date,
            audience = audience,
            nickname = loginState.cachedNickname,
            fullName = loginState.ywtbUserInfo?.userName,
            fallbackName = loginState.activeUsername,
            inboxAccountId = AccountContext.activeAccountId,
            loggedIn = isLoggedIn,
            schedule = dashboard.schedule,
            mealHint = dashboard.mealHint,
            classDndEnabled = { AutoDndScheduler.isEnabled(context) },
            stats = dashboard.stats,
            card = card,
            bulletins = bulletinItems,
            navigate = onNavigate,
            courses = onNavigateToCourses,
            profile = onNavigateToProfile,
            settings = { showSettingsSheet.value = true },
            dial = { number ->
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + number))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            },
            onBulletinDismiss = onBulletinDismiss,
            onBulletinTap = onBulletinTap,
            quickActionsEnabled = showQuickActions,
            quickSuggestions = quickSuggestions,
            demo = demo != null,
            demoName = demo?.student?.name,
            formatBalance = { "%.2f".format(it) },
        )
    }

    val statusNow = rememberUpdatedState(heroStatus)
    val channelBadgeNow = rememberUpdatedState(showChannelBadge)
    // 插件公开页：装/卸、启用/停用会让 records 变，首页目录跟着重组
    val pluginExtrasNow = rememberUpdatedState(rememberPluginServices())
    val navigateNow = rememberUpdatedState(onNavigate)
    val onBarNow = rememberUpdatedState(onBar)

    val host = remember(mobile) { object : HomeHost by mobile {
        override val extraServices: List<AppService> get() = pluginExtrasNow.value
        override val statusLine: HomeStatusLine? get() = statusNow.value
        override val channelBadge: HomeChannelBadge?
            get() = if (channelBadgeNow.value) {
                com.xjtu.toolbox.main.appChannel?.let { HomeChannelBadge(it, com.xjtu.toolbox.BuildConfig.VERSION_NAME) }
            } else {
                null
            }
        override val onChannelBadgeTap: () -> Unit
            get() = { com.xjtu.toolbox.platform.showBriefMessage("可在「设置 › 外观」中关闭版本角标") }
        // 「查看详情」走站内公告详情页：ROM 支持金标联盟一镜到底时由 KitOneTake 换成独立 Activity，
        // 否则压 AppRoute.NoticeDetail，走同一条 Compose 放大转场（BulletinNoticePanel 已登记起点）。
        override fun onBulletinDetail(bulletin: Bulletin, source: SeamlessCardSource?) =
            seamlessOpener(context, loginState, { onBarNow.value(it) }) { navigateNow.value(it) }(AppRoute.NoticeDetail.of(bulletin), source)

        // 首页常用功能 / 功能小组件 / 分类入口行：判断规则与全应用一致（见 seamlessOpener）
        override fun onRouteSeamless(route: AppRoute, source: SeamlessCardSource?) =
            seamlessOpener(context, loginState, { onBarNow.value(it) }, ::onRoute)(route, source)
    } }

    return AppHome(host, showSettingsSheet)
}
