package com.xjtu.toolbox.home

import android.app.Activity
import android.content.Context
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
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.sharedview.seamlessOpener
import com.xjtu.toolbox.schedule.HolidayApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.toCustomCourse
import com.xjtu.toolbox.schedule.weekCalendar
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.notification.freeGapHint
import com.xjtu.toolbox.notification.todayScheduleItems
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 首页在 `:app` 这一端：宿主面（[host]）+ 主页设置抽屉的开关。 */
@Stable
internal class AppHome(
    val host: HomeHost,
    /** 「主页设置」抽屉的开关（首页编辑态里点「设置」）。 */
    val showSettingsSheet: MutableState<Boolean>,
)

/**
 * 「下一项」的副行：饭点时换成食堂推荐（[meal]）；上课自动勿扰开着时末尾带一句状态。
 * 只改有路由的项（即日程、饭点相关），登录、加载等占位不动。
 */
private fun withHomeHints(context: Context, up: HomeNextUp?, meal: String?, gap: String?): HomeNextUp? {
    val dnd = AutoDndScheduler.isEnabled(context)
    if (up?.route == null || (meal == null && gap == null && !dnd)) return up
    val detail = listOfNotNull(meal ?: gap ?: up.detail, "上课勿扰已开".takeIf { dnd }).joinToString(" · ")
    return up.copy(detail = detail)
}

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
    var reminderAccount by remember { mutableStateOf<String?>(null) }
    // ── 仪表盘数据：下一节日程 + 校园卡余额缓存（供 Hero 重点信息区使用）──
    var scheduleFocus by remember { mutableStateOf(MobileHomeSchedule()) }
    var mealHint by remember { mutableStateOf<String?>(null) }
    var freeGap by remember { mutableStateOf<String?>(null) }
    val cardPrefs = if (demo == null) remember(AccountContext.activeAccountId) { CampusCardCache.cardPrefs(context) } else null
    var cachedBalance by remember { mutableStateOf(cardPrefs?.getFloat("card_balance_cache", -1f) ?: demo?.student?.cardInfo?.balance?.toFloat() ?: -1f) }
    var cachedDailyRate by remember { mutableStateOf(cardPrefs?.getFloat("card_daily_rate_cache", -1f) ?: -1f) }

    if (cardPrefs != null) LaunchedEffect(loginState.campusCardCacheVersion) {
        cachedBalance = cardPrefs.getFloat("card_balance_cache", -1f)
        cachedDailyRate = cardPrefs.getFloat("card_daily_rate_cache", -1f)
    }

    // key 上 HomeSignals.scheduleVersion：日程页同步/下拉刷新落了新课后会 bump 它，
    // 这里跟着重读课表缓存，Hero 的「下一项安排」不用退出重登才更新。
    LaunchedEffect(loginState.accountId, demo?.scheduleRevision ?: HomeSignals.scheduleVersion, campusNow) {
        if (demo != null) {
            scheduleFocus = scheduleFocus.copy(
                weekNumber = demo.schoolCalendar.currentTerm.currentWeek(campusNow.date),
                next = demo.nextUp(campusNow),
                loaded = true,
            )
            return@LaunchedEffect
        }
        if (reminderAccount != loginState.accountId) {
            reminderAccount = loginState.accountId
            scheduleFocus = MobileHomeSchedule()
            mealHint = null
        }
        if (loginState.accountId.isEmpty()) return@LaunchedEffect
        // 账号切换：先清旧账号的提醒与校园卡缓存内存态，再从新账号命名空间重读
        cachedBalance = cardPrefs?.getFloat("card_balance_cache", -1f) ?: -1f
        cachedDailyRate = cardPrefs?.getFloat("card_daily_rate_cache", -1f) ?: -1f
        var gapText: String? = null
        val loadedFocus = withContext(Dispatchers.IO) {
            try {
                val dataCache = DataCache(context)
                // 本学期统一认 readCurrentTerm：学期列表第一个可能是教务已挂出的下学期
                val schedule = ScheduleCache.readCurrentTermSchedule(dataCache)
                    ?: return@withContext MobileHomeSchedule(loaded = true, missing = true)
                val termCode = schedule.code
                val apiCourses = schedule.courses
                val savedCourses = try {
                    com.xjtu.toolbox.data.AppDatabase.getInstance(context)
                        .customCourseDao().getByTerm(AccountContext.activeAccountId ?: "", termCode)
                        .map { it.toCustomCourse() }
                } catch (_: Exception) { emptyList() }
                val customCourses = savedCourses.map { it.toCourseItem() }
                val allSchedules = apiCourses + customCourses
                val startDate = schedule.start
                val today = com.xjtu.toolbox.util.todayOnCampus()
                if (startDate == null) {
                    return@withContext MobileHomeSchedule(loaded = true, missing = true)
                }
                // 只读缓存：首页不该为了节假日去发网络请求，日程页会负责拉取
                val holidayDates = HolidayApi.peekCached(dataCache).keys
                // 系统日历（设置里打开才有）只参与「下一项」，空堂建议仍按课表算
                val (calendarFrom, calendarTo) = SystemCalendarRules.queryWindow(today, 14)
                val calendarEvents = com.xjtu.toolbox.calendar.SystemCalendar.events(context, calendarFrom, calendarTo)
                    .withoutSaved(savedCourses, startDate)
                val thisWeek = TermWeeks.weekOf(startDate, today)
                val calendar = if (calendarEvents.isEmpty()) emptyList() else (thisWeek..thisWeek + 2).flatMap { week ->
                    weekCalendar((1..7).map { TermWeeks.dateOf(startDate, week, it) }, week, calendarEvents).slots
                }
                val focus = HomeHero.mobileSchedule(
                    courses = allSchedules + calendar,
                    startOfTerm = startDate,
                    today = today,
                    holidayDates = holidayDates,
                )
                // 空堂建议也在这里算：只看今天的课，失败就不给
                gapText = runCatching {
                    val holidaySet = holidayDates.map { it.toJavaTime() }.toSet()
                    val items = todayScheduleItems(allSchedules, startDate.toJavaTime(), ZonedDateTime.now(CampusZoneId), holidaySet)
                    freeGapHint(items, System.currentTimeMillis())
                }.getOrNull()
                focus
            } catch (_: Exception) {
                MobileHomeSchedule(loaded = true, missing = true)
            }
        }
        freeGap = gapText
        scheduleFocus = loadedFocus
        // 饭点推荐只读本地校园卡流水，在 IO 线程算好，首页读的是结果
        mealHint = withContext(Dispatchers.IO) {
            runCatching {
                CampusCardCache.load(context)?.transactions?.let {
                    com.xjtu.toolbox.card.mealHomeHint(it, com.xjtu.toolbox.util.todayOnCampus(), campusNow.hour)
                }
            }.getOrNull()
        }
        // 提醒评估在 MainScreen 层跑，够不到这里的状态，用共享信号带过去。
        val focus = loadedFocus.next
        HomeSignals.scheduleReminder = focus?.startAt?.let { HomeSignals.ScheduleFocus(focus.title, it.toJavaTime()) }
    }

    // 首帧就显示上次的内容，不从空白跳过来；冷启动时已在后台读进内存（见 HomeStats.preloadSnapshot）
    val demoBooking = demo?.library?.currentBooking?.collectAsState(initial = demo.library.bookingInfo())?.value
    var homeStats by remember(loginState.accountId) { mutableStateOf(demo?.homeStats() ?: HomeStats.snapshot(context)) }
    LaunchedEffect(
        loginState.accountId,
        loginState.campusCardCacheVersion,
        HomeSignals.statsVersion,
        demoBooking,
        com.xjtu.toolbox.game.GameStore.version,
        campusNow.date,
        campusNow.hour,
        campusNow.minute,
    ) {
        if (demo != null) {
            homeStats = demo.homeStats()
            return@LaunchedEffect
        }
        val term = withContext(Dispatchers.IO) {
            runCatching { ScheduleCache.readCurrentTerm(DataCache(context)) }.getOrNull()
        }
        val fresh = HomeStats.collect(context, term)
        if (fresh != homeStats) {
            homeStats = fresh
            withContext(Dispatchers.IO) { HomeStats.saveSnapshot(context, fresh) }
        }
        // 校园卡由 refresher 写进 CampusCardCache 的 prefs，不经过 homeStats，单独重读一次。
        cachedBalance = cardPrefs?.getFloat("card_balance_cache", -1f) ?: -1f
        cachedDailyRate = cardPrefs?.getFloat("card_daily_rate_cache", -1f) ?: -1f
    }

    val audience = if (demo != null) AccountType.UNDERGRADUATE else loginState.accountType
    val isLoggedIn = demo != null || loginState.isLoggedIn
    val showSettingsSheet = remember { mutableStateOf(false) }
    val quickSuggestions = if (demo == null) remember { mobileHomeQuickSuggestions() } else null

    // 一行要放在右上角插画旁边，写短：「校外 · 12/14 就绪」。走不走 WebVPN、哪些子系统没连上，点开看明细
    val heroStatus: HomeStatusLine? = if (demo == null && isLoggedIn) {
        val settings = remember { SettingsStore() }
        val networkMode = settings.networkMode
        val (netLabel, netTone) = when {
            !loginState.hasNetwork -> "无网络连接" to HomeTone.ALERT
            networkMode == SettingsStore.NETWORK_VPN -> "强制 WebVPN" to HomeTone.ACCENT
            networkMode == SettingsStore.NETWORK_DIRECT -> "强制直连" to HomeTone.NORMAL
            loginState.isOnCampus == true -> "校园网" to HomeTone.NORMAL
            loginState.isOnCampus == false && settings.allSitesViaWebVpn -> "全经 WebVPN" to HomeTone.ACCENT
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
            today = campusNow.date,
            audience = audience,
            nickname = loginState.cachedNickname,
            fullName = loginState.ywtbUserInfo?.userName,
            fallbackName = loginState.activeUsername,
            inboxAccountId = AccountContext.activeAccountId,
            loggedIn = isLoggedIn,
            schedule = scheduleFocus,
            stats = homeStats,
            card = MobileHomeCardCache(cachedBalance, cachedDailyRate),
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
    val bulletinTapNow = rememberUpdatedState(onBulletinTap)

    val host = remember(mobile) { object : HomeHost by mobile {
        override val extraServices: List<AppService> get() = pluginExtrasNow.value
        override val statusLine: HomeStatusLine? get() = statusNow.value
        // 演示账号没有刷新循环（MainSessionRefresh 只在真实账号下挂），不给下拉
        override val canPullRefresh: Boolean get() = demo == null
        override val pullRefreshing: Boolean get() = HomeSignals.pullRefreshing
        override fun onPullRefresh() = HomeSignals.requestRefresh(force = true)
        override val channelBadge: HomeChannelBadge?
            get() = if (channelBadgeNow.value) {
                com.xjtu.toolbox.main.appChannel?.let { HomeChannelBadge(it, com.xjtu.toolbox.BuildConfig.VERSION_NAME) }
            } else {
                null
            }
        override val onChannelBadgeTap: () -> Unit
            get() = { com.xjtu.toolbox.platform.showBriefMessage("可在「设置 › 外观」中关闭版本角标") }
        override val nextUp: HomeNextUp?
            get() = if (demo == null) withHomeHints(context, mobile.nextUp, mealHint, freeGap) else mobile.nextUp

        override suspend fun paymentCode(): String? {
            if (demo != null) return null
            val manager = loginState.sessionManager ?: return null
            val site = manager.ensureSite("campus_card", silent = true)
            return com.xjtu.toolbox.pay.PaymentCodeApi(site).getBarCode()
        }
        override fun onBulletinTap(bulletin: Bulletin) = bulletinTapNow.value(bulletin)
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
