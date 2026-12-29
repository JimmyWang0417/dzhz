package com.xjtu.toolbox.home

import com.xjtu.toolbox.app.l10n.AppStrings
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
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.card.CampusCardSnapshot
import com.xjtu.toolbox.card.CardInfo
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
    val amounts = if (demo == null) com.xjtu.toolbox.card.rememberCardAmounts(loginState.accountId)
    else com.xjtu.toolbox.card.CardAmounts(demo.student.cardInfo.balance.toFloat())
    val revision = Triple(HomeSignals.scheduleVersion, HomeSignals.statsVersion, loginState.campusCardCacheVersion)
    val card = MobileHomeCardCache(
        amounts.balance ?: -1f,
        amounts.dailyRate,
        hasBalance = amounts.balance != null,
    )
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
            revision = revision to amounts.balance, calendarRevision = campusNow, io = Dispatchers.IO,
            cache = { DataCache(context, account) },
            custom = { RoomCustomCourseStore(com.xjtu.toolbox.data.AppDatabase.getInstance(context).customCourseDao()) },
            calendar = { from, to -> com.xjtu.toolbox.calendar.SystemCalendar.events(context, from, to) },
            holidays = { HolidayApi.peekCached(it) },
            snapshot = {
                val cached = CampusCardCache.load(context, account)
                val balance = amounts.balance?.takeIf { loginState.accountId == account }?.toDouble()
                when {
                    balance == null -> cached
                    cached == null -> CampusCardSnapshot(CardInfo(balance = balance))
                    else -> cached.copy(cardInfo = cached.cardInfo.copy(balance = balance))
                }
            },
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

    val mobile = key(context, loginState, demo) {
        rememberMobileHome(
            refresh = HomeSignals.refreshes,
            pluginServices = rememberPluginServices(),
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
            statusLine = mobileHomeStatus(
                loggedIn = isLoggedIn, demo = demo != null,
                hasNetwork = loginState.hasNetwork,
                networkMode = loginState.networkModeSetting,
                onCampus = loginState.isOnCampus,
                allSitesViaWebVpn = loginState.allSitesViaWebVpn,
                isRestoring = isRestoring,
            ) { loginState.sessionManager?.getSiteOrNull(it.siteKey())?.hasLogin == true },
            schedule = dashboard.schedule,
            // 饭点推荐/空堂建议与上课勿扰已改走 HomeHost.hint 与 HomeNextUp.quiet，不在 nextUp.detail 里拼接
            mealHint = null,
            classDndEnabled = { false },
            stats = dashboard.stats,
            card = card,
            bulletins = bulletinItems,
            channelBadge = com.xjtu.toolbox.main.appChannel?.takeIf { showChannelBadge }
                ?.let {
                    HomeChannelBadge(
                        it,
                        com.xjtu.toolbox.BuildConfig.VERSION_NAME,
                        com.xjtu.toolbox.update.PrBuild.current?.let { pr -> "PR #${pr.number}" },
                    )
                },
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

    val scheduleNow = rememberUpdatedState(dashboard.schedule)
    val mealHintNow = rememberUpdatedState(dashboard.mealHint)
    val loggedInNow = rememberUpdatedState(isLoggedIn)
    val navigateNow = rememberUpdatedState(onNavigate)
    val onBarNow = rememberUpdatedState(onBar)

    val host = remember(mobile, context, demo) { object : HomeHost by mobile {
        override val appVersion: String get() = com.xjtu.toolbox.BuildConfig.VERSION_NAME
        override val translationSources: List<com.xjtu.toolbox.l10n.L10nTbdSource>
            get() = listOf(com.xjtu.toolbox.attendance.l10n.AttendanceStrings)
        override val onChannelBadgeTap: () -> Unit
            get() = {
                when (val pr = com.xjtu.toolbox.update.PrBuild.current) {
                    null -> com.xjtu.toolbox.platform.showBriefMessage(AppStrings.current.homeBadgeSettingsTip)
                    else -> com.xjtu.toolbox.update.PrBuild.open(context, com.xjtu.toolbox.prwatch.PullRequest.pageUrl(pr.number))
                }
            }

        override val nextUp: HomeNextUp?
            get() {
                val schedule = scheduleNow.value
                val next = schedule.next ?: HomeHero.mobilePlaceholder(loggedInNow.value, schedule.loaded, schedule.missing)
                // 上课勿扰开着时大卡上画个小月亮；只标真有时刻的日程，登录、加载等占位不标
                return if (demo == null && next.startAt != null && AutoDndScheduler.isEnabled(context)) next.copy(quiet = true) else next
            }

        // 饭点推荐优先于空堂建议，只在头部小行空着时出
        override val hint: String? get() = mealHintNow.value ?: scheduleNow.value.freeGap

        override val exam: HomeExam? get() = if (loggedInNow.value) mobile.exam else null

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
