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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.sharedview.SeamlessOpener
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.util.Locale
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.app.l10n.AppStrings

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
    var reminderAccount by remember { mutableStateOf<String?>(null) }
    // ── 仪表盘数据：下一节日程 + 校园卡余额缓存（供 Hero 重点信息区使用）──
    var scheduleReminder by remember { mutableStateOf<HomeNextUp?>(null) }
    var isScheduleReminderLoaded by remember { mutableStateOf(false) }
    // true 表示「下一项安排」算不出来是因为课表数据不可用（学期代码 / 开学日期缺失、
    // 读缓存抛异常），而不是真的未来两周没课——两种情况在 Hero 卡上要分开说话。
    var scheduleDataMissing by remember { mutableStateOf(false) }
    var mealHint by remember { mutableStateOf<String?>(null) }
    var loadedWeatherDay by remember { mutableStateOf<HomeWeatherDay?>(null) }
    var freeGap by remember { mutableStateOf<String?>(null) }
    var currentWeekNumber by remember { mutableIntStateOf(0) }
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
            currentWeekNumber = demo.schoolCalendar.currentTerm.currentWeek(campusNow.date)
            scheduleReminder = demo.nextUp(campusNow)
            isScheduleReminderLoaded = true
            return@LaunchedEffect
        }
        if (reminderAccount != loginState.accountId) {
            reminderAccount = loginState.accountId
            isScheduleReminderLoaded = false
            scheduleReminder = null
            scheduleDataMissing = false
            mealHint = null
            freeGap = null
            loadedWeatherDay = null
            currentWeekNumber = 0
        }
        if (loginState.accountId.isEmpty()) return@LaunchedEffect
        // 账号切换：先清旧账号的提醒与校园卡缓存内存态，再从新账号命名空间重读
        cachedBalance = cardPrefs?.getFloat("card_balance_cache", -1f) ?: -1f
        cachedDailyRate = cardPrefs?.getFloat("card_daily_rate_cache", -1f) ?: -1f
        val owner = loginState.accountId
        val snapshot = withContext(Dispatchers.IO) { readHomeSchedule(context, owner) }
        if (loginState.accountId != owner) return@LaunchedEffect
        loadedWeatherDay = snapshot.weatherDay
        scheduleReminder = snapshot.nextUp
        freeGap = snapshot.freeGap
        currentWeekNumber = snapshot.week
        scheduleDataMissing = snapshot.missing
        isScheduleReminderLoaded = true
        // 饭点推荐只读本地校园卡流水，在 IO 线程算好，首页读的是结果
        mealHint = withContext(Dispatchers.IO) {
            runCatching {
                CampusCardCache.load(context)?.transactions?.let {
                    com.xjtu.toolbox.card.mealHomeHint(it, com.xjtu.toolbox.util.todayOnCampus(), campusNow.hour)
                }
            }.getOrNull()
        }
        // 提醒评估在 MainScreen 层跑，够不到这里的状态，用共享信号带过去。
        val focus = snapshot.nextUp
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

    // 常用入口：用户置顶过就按置顶的来，否则按使用频率取 4 个。它是**额外**的入口，分类里照常保留。
    val settings = remember { com.xjtu.toolbox.settings.SettingsStore() }
    var pinnedQuick by remember { mutableStateOf(settings.pinnedQuickRoutes) }
    val quickCandidateKeys = HomeQuickRoutes.CANDIDATE_KEYS
    val usageQuick = if (demo != null) HomeQuickRoutes.FALLBACK_KEYS else remember {
        ServiceUsageTracker.topKeys(
            context,
            quickCandidateKeys,
            n = HomeQuickRoutes.MAX,
            fallback = HomeQuickRoutes.FALLBACK_KEYS,
        ).filter { it in quickCandidateKeys }.distinct().take(HomeQuickRoutes.MAX)
    }
    val quickRoutes = if (showQuickActions) {
        HomeQuickRoutes.resolve(pinnedQuick ?: usageQuick, audience)
    } else {
        emptyList()
    }

    val heroStatus: HomeStatusLine? = if (demo == null && isLoggedIn) homeConnectionStatus(
        hasNetwork = loginState.hasNetwork,
        networkMode = loginState.networkModeSetting,
        onCampus = loginState.isOnCampus,
        allSitesViaWebVpn = loginState.allSitesViaWebVpn,
        restoring = isRestoring,
        login = loginState,
    ) else null

    val today = campusNow.date.toJavaTime()
    val weekDay = today.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, Locale.CHINESE)

    // 待办与消息摘要放进首页头卡。
    val inboxVersion = com.xjtu.toolbox.inbox.InboxStore.version
    // 键里带分钟：作业过了截止，这里也要跟着变
    val inboxSummary = if (demo == null) remember(inboxVersion, loginState.accountId, campusNow.hour, campusNow.minute) {
        HomeCards.inboxSummary(com.xjtu.toolbox.inbox.InboxStore.load(), System.currentTimeMillis())
            .takeUnless { it.isEmpty }
    } else null

    // 宿主对象只建一次：每次重组都新建的话，HomeScreen 拿到的总是新对象，整页（几十张卡）跟着重组。
    // 组合里算出的值经 rememberUpdatedState 交进去，读到它的地方各自跟着更新。
    val inboxNow = rememberUpdatedState(inboxSummary)
    val audienceNow = rememberUpdatedState(audience)
    val greetingNow = rememberUpdatedState(
        demo?.student?.name ?: loginState.cachedNickname.orEmpty()
            .ifBlank { loginState.ywtbUserInfo?.userName.orEmpty() }
            .ifBlank { loginState.activeUsername },
    )
    val dateNow = rememberUpdatedState("${today.monthOfMonth()} $weekDay")
    val statusNow = rememberUpdatedState(heroStatus)
    val bulletinsNow = rememberUpdatedState(bulletinItems)
    val channelBadgeNow = rememberUpdatedState(showChannelBadge)
    val statsNow = rememberUpdatedState(homeStats)
    val quickNow = rememberUpdatedState(quickRoutes)
    val editableNow = rememberUpdatedState(showQuickActions)
    // 插件公开页：装/卸、启用/停用会让 records 变，首页目录跟着重组
    val pluginExtrasNow = rememberUpdatedState(rememberPluginServices())
    val loggedInNow = rememberUpdatedState(isLoggedIn)
    val navigateNow = rememberUpdatedState(onNavigate)
    val onBarNow = rememberUpdatedState(onBar)
    val profileNow = rememberUpdatedState(onNavigateToProfile)
    val coursesNow = rememberUpdatedState(onNavigateToCourses)
    val bulletinTapNow = rememberUpdatedState(onBulletinTap)
    val bulletinDismissNow = rememberUpdatedState(onBulletinDismiss)

    val host = remember(context, loginState) { object : HomeHost {
        override val honoredCards: Set<HomeCard> = buildSet {
            add(HomeCard.BULLETIN_BAR)
            add(HomeCard.TIPS)
            add(HomeCard.GREETING)
            add(HomeCard.WEEK_NUMBER)
            add(HomeCard.NEXT_UP)
            add(HomeCard.GLANCE)
            add(HomeCard.QUICK_ACTIONS)
            add(HomeCard.CATEGORY_STATS)
            add(HomeCard.SERVICE_GRID)
            add(HomeCard.INBOX)
        }
        override val inbox: HomeInboxSummary? get() = inboxNow.value
        override val extraServices: List<AppService> get() = pluginExtrasNow.value

        override val audience get() = audienceNow.value
        override val greetingName: String get() = greetingNow.value
        override val showsCampusWeather: Boolean get() = demo == null
        @Composable
        override fun weatherDay(): HomeWeatherDay? =
            if (loggedInNow.value && reminderAccount == loginState.accountId) loadedWeatherDay else null
        override val dateLabel: String get() = dateNow.value
        override val weekNumber: Int get() = currentWeekNumber
        override val statusLine: HomeStatusLine? get() = statusNow.value
        // 演示账号没有刷新循环（MainSessionRefresh 只在真实账号下挂），不给下拉
        override val canPullRefresh: Boolean get() = demo == null
        override val pullRefreshing: Boolean get() = HomeSignals.pullRefreshing
        override fun onPullRefresh() = HomeSignals.requestRefresh(force = true)
        override val channelBadge: HomeChannelBadge?
            get() = if (channelBadgeNow.value) {
                com.xjtu.toolbox.main.appChannel?.let {
                    HomeChannelBadge(it, com.xjtu.toolbox.BuildConfig.VERSION_NAME, com.xjtu.toolbox.update.PrBuild.current?.let { pr -> "PR #${pr.number}" })
                }
            } else {
                null
            }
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
        override val bulletins: List<Bulletin> get() = bulletinsNow.value
        override val stats: Map<String, HomeStat> get() = statsNow.value
        override val quickRoutes: List<AppRoute> get() = quickNow.value
        override val quickEditable get() = editableNow.value
        override fun onQuickRoutesChange(routes: List<AppRoute>) {
            pinnedQuick = routes.map { it.id }
            settings.pinnedQuickRoutes = pinnedQuick
        }

        override val studySeatAccount: String? get() = if (demo != null) com.xjtu.toolbox.account.DEMO_ACCOUNT_ID else AccountContext.activeAccountId

        override val nextUp: HomeNextUp?
            get() {
                val next = scheduleReminder ?: when {
                    !loggedInNow.value -> HomeNextUp(
                        icon = HomeHero.LOGIN_ICON,
                        title = AppStrings.current.homeLoginForScheduleBalance,
                    )
                    else -> HomeHero.placeholder(
                        loaded = isScheduleReminderLoaded,
                        scheduleMissing = scheduleDataMissing,
                        loadingTitle = AppStrings.current.homeLoadingToday,
                    )
                }
                // 上课勿扰开着时大卡上画个小月亮；只标真有时刻的日程，登录、加载等占位不标
                return if (demo == null && next.startAt != null && AutoDndScheduler.isEnabled(context)) next.copy(quiet = true) else next
            }

        // 饭点推荐优先于空堂建议，只在头部小行空着时出
        override val hint: String? get() = if (loggedInNow.value) mealHint ?: freeGap else null

        override val exam: HomeExam? get() = if (loggedInNow.value) super.exam else null

        override val glances: List<HomeGlanceItem>
            get() = if (loggedInNow.value) homeGlances(cachedBalance, cachedDailyRate, statsNow.value[EXAM_KEY]) else emptyList()

        /** 「常用功能」按这个次数排，见 ServiceUsageTracker。 */
        private fun recordUse(route: AppRoute) {
            if (demo == null) ServiceUsageTracker.record(context, route.id)
        }

        override fun onRoute(route: AppRoute) {
            recordUse(route)
            // 日程格子直接切 tab，不先登教务：日程页自己有缓存，也会自己登
            if (route == AppRoute.Schedule) coursesNow.value() else navigateNow.value(route)
        }

        override fun onProfile() = profileNow.value()

        override fun onOpenLink(link: String) {
            if (demo != null && !link.startsWith("app:")) {
                com.xjtu.toolbox.platform.showBriefMessage(com.xjtu.toolbox.demo.DEMO_UNAVAILABLE)
                return
            }
            if (link.startsWith("app:")) {
                com.xjtu.toolbox.nav.appRouteOf(link.removePrefix("app:"))?.let(::onRoute)
            } else if (link.startsWith(com.xjtu.toolbox.library.LibraryLastSeat.LINK_PREFIX)) {
                // 上次预约推荐里的座位：进图书馆页选中它，预约要用户自己点
                com.xjtu.toolbox.library.LibraryLastSeat.parseLink(link)?.let(com.xjtu.toolbox.library.LibraryFocus::request)
                onRoute(AppRoute.Library)
            } else if (link.startsWith("agent:")) {
                com.xjtu.toolbox.agent.AgentPendingPrompt.set(link.removePrefix("agent:"), draftOnly = true)
                onRoute(AppRoute.Agent)
            } else if (link.startsWith("tel:")) {
                runCatching {
                    context.startActivity(
                        android.content.Intent(android.content.Intent.ACTION_DIAL, android.net.Uri.parse(link))
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                }
            } else {
                navigateNow.value(AppRoute.Browser(link))
            }
        }

        override val paymentAccount: String? get() = loginState.accountId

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
            SeamlessOpener(context, loginState, { onBarNow.value(it) }, ::recordUse).open(route, source, ::onRoute)

        override fun onBulletinDismiss(bulletin: Bulletin) = bulletinDismissNow.value(bulletin)
        override fun onOpenHomeSettings() {
            showSettingsSheet.value = true
        }
        override val hasHomeSettings get() = true
    } }

    return AppHome(host, showSettingsSheet)
}

/** 「10月12日」那一段。`:app` 这一端读的是 `java.time` 的月份与日。 */
private fun LocalDate.monthOfMonth(): String = AppStrings.current.homeMonthDay(monthValue, dayOfMonth)

/** 下一项、天气时间线和空堂建议共用同一账号的一次课表读取。 */
private data class HomeScheduleSnapshot(
    val nextUp: HomeNextUp? = null,
    val week: Int = 0,
    val missing: Boolean = true,
    val freeGap: String? = null,
    val weatherDay: HomeWeatherDay? = null,
)

private suspend fun readHomeSchedule(context: Context, owner: String): HomeScheduleSnapshot {
    try {
        val dataCache = DataCache(context, owner)
        // 本学期统一认 readCurrentTerm：学期列表第一个可能是教务已挂出的下学期
        val schedule = ScheduleCache.readCurrentTermSchedule(dataCache)
            ?: return HomeScheduleSnapshot()
        val termCode = schedule.code
        val apiCourses = schedule.courses
        val savedCourses = try {
            com.xjtu.toolbox.data.AppDatabase.getInstance(context)
                .customCourseDao().getByTerm(owner, termCode)
                .map { it.toCustomCourse() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) { emptyList() }
        val customCourses = savedCourses.map { it.toCourseItem() }
        val allSchedules = apiCourses + customCourses
        val startDate = schedule.start
        val today = com.xjtu.toolbox.util.todayOnCampus()
        val weekNumber = HomeHero.weekNumber(startDate, today)
        if (startDate == null) {
            return HomeScheduleSnapshot(week = weekNumber)
        }
        // 只读缓存：首页不该为了节假日去发网络请求，日程页会负责拉取
        val holidayDates = HolidayApi.peekCached(dataCache).keys
        val lessons = HomeWeatherDay.from(today, startDate, allSchedules, holidayDates)
        // 系统日历（设置里打开才有）只参与「下一项」，空堂建议仍按课表算
        val (calendarFrom, calendarTo) = SystemCalendarRules.queryWindow(today, 14)
        val calendarEvents = com.xjtu.toolbox.calendar.SystemCalendar.events(context, calendarFrom, calendarTo)
            .withoutSaved(savedCourses, startDate)
        val thisWeek = TermWeeks.weekOf(startDate, today)
        val calendar = if (calendarEvents.isEmpty()) emptyList() else (thisWeek..thisWeek + 2).flatMap { week ->
            weekCalendar((1..7).map { TermWeeks.dateOf(startDate, week, it) }, week, calendarEvents).slots
        }
        val nextUp = HomeHero.find(
            courses = allSchedules + calendar,
            startOfTerm = startDate,
            holidayDates = holidayDates,
            route = AppRoute.Schedule,
        )
        // 空堂建议也在这里算：只看今天的课，失败就不给
        val gapText = runCatching {
            val holidaySet = holidayDates.map { it.toJavaTime() }.toSet()
            val items = todayScheduleItems(allSchedules, startDate.toJavaTime(), ZonedDateTime.now(CampusZoneId), holidaySet)
            freeGapHint(items, System.currentTimeMillis())
        }.getOrNull()
        return HomeScheduleSnapshot(nextUp, weekNumber, missing = false, freeGap = gapText, weatherDay = lessons)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return HomeScheduleSnapshot()
    }
}
