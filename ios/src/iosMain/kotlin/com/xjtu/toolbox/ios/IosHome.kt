package com.xjtu.toolbox.ios

import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.TermWeeks
import com.xjtu.toolbox.schedule.weekCalendar
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.card.MealFacts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.demo.homeStats
import com.xjtu.toolbox.demo.nextUp
import com.xjtu.toolbox.home.AppService
import com.xjtu.toolbox.home.EXAM_KEY
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeGlanceItem
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeWeatherDay
import com.xjtu.toolbox.home.HomeIcons
import com.xjtu.toolbox.home.HomeNextUp
import com.xjtu.toolbox.home.HomeQuickRoutes
import com.xjtu.toolbox.home.HomeSchedule
import com.xjtu.toolbox.game.GameStore
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeStatRoutes
import com.xjtu.toolbox.home.HomeStatStore
import com.xjtu.toolbox.home.HomeStatsRefresher
import com.xjtu.toolbox.home.collectHomeStats
import com.xjtu.toolbox.home.HomeTone
import com.xjtu.toolbox.home.homeDateLabel
import com.xjtu.toolbox.home.openHomeLink
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.awaitHomeSettled
import com.xjtu.toolbox.plugin.homeServices
import com.xjtu.toolbox.ui.rememberCampusNow
import com.xjtu.toolbox.platform.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.home.MobileHomeTab
import com.xjtu.toolbox.main.HomeTabFrame
import io.github.dzhz.ui.page.LocalPageVisible
import kotlinx.coroutines.flow.filter
import com.xjtu.toolbox.ios.l10n.IosStrings

/** iOS 的首页：界面在公共层。先画本机缓存里的，露出来时再静默刷新到期的几格。 */
@Composable
internal fun IosHomeScreen(context: IosPageContext, frame: HomeTabFrame, openProfile: () -> Unit) {
    val workspace = context.workspace
    val scope = rememberCoroutineScope()
    val now = rememberCampusNow()
    val state = remember(workspace) { IosHomeState(iosSettings.pinnedQuickRoutes) }
    val pluginHost = remember(workspace) { ensureIosPluginHost(workspace) }
    val pluginServices = pluginHost.homeServices()
    val homePinsRev by IosPluginSignals.homePinsRevision.collectAsState()
    LaunchedEffect(homePinsRev) {
        state.pinnedQuick = iosSettings.pinnedQuickRoutes
    }
    val revision by IosSignals.scheduleRevision.collectAsState()
    val demo = workspace.demo
    val demoBooking = demo?.library?.currentBooking?.collectAsState(demo.library.bookingInfo())?.value

    LaunchedEffect(workspace, revision, demo?.scheduleRevision, demoBooking, now) {
        val data = withContext(Dispatchers.Default) { readIosHome(workspace, now) }
        awaitHomeSettled()
        state.show(data)
    }
    // 后台取到新流水后跟着重读
    LaunchedEffect(workspace, now, state.statsRevision) {
        if (demo == null) state.meals = withContext(Dispatchers.Default) { iosMealFacts(workspace, now.date) }
    }
    val gameVersion = GameStore.version
    LaunchedEffect(workspace, revision, demo?.scheduleRevision, demoBooking, now, state.statsRevision, gameVersion) {
        // 一轮里会接连变好几次，合在一起读
        if (state.stats.isNotEmpty()) delay(REREAD_DELAY_MS)
        val stats = demo?.homeStats(now.date) ?: collectHomeStats(IosHomeLocal(workspace), HomeStatStore(workspace.cache))
        awaitHomeSettled()
        state.stats = stats
    }
    // 从别的格、别的页回来，切回前台，都算露出来一次；该不该查由各自的间隔定
    val visible = LocalPageVisible.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(workspace, visible, lifecycle) {
        if (demo != null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { visible.value }.filter { it }.collect {
                state.reread()
                val from = state.takeOpened()
                // 另起一路：一轮可能要半分钟，期间又离开、又回来也要接得住
                launch { state.refresh(workspace, focus = from) }
            }
        }
    }

    val settingsOpen = remember { mutableStateOf(false) }
    MobileHomeTab(
        host = IosHomeHost(context, state, scope, now.date, pluginHost, pluginServices, openProfile) { settingsOpen.value = true },
        showSettingsSheet = settingsOpen,
        frame = frame,
    )
}

private const val REREAD_DELAY_MS = 300L

internal class IosHomeData(
    val nextUp: HomeNextUp?,
    val scheduleMissing: Boolean,
    val weekNumber: Int,
    val weatherDay: HomeWeatherDay? = null,
)

/** 只读本机缓存，一个请求都不发。 */
private suspend fun readIosHome(workspace: IosWorkspace, now: LocalDateTime): IosHomeData {
    workspace.demo?.let { demo ->
        return IosHomeData(demo.nextUp(now), false, demo.schoolCalendar.currentTerm.currentWeek(now.date))
    }
    val cache = workspace.cache
    val host = workspace.schedule
    val schedule = HomeSchedule.read(cache, now, { host.holidays.peekCached(it).keys }, host.rememberCourseNames) { term ->
        host.customCourses.getByTerm(workspace.accountId, term)
    }
    return IosHomeData(
        weatherDay = schedule.start?.let { start -> schedule.weatherDay?.alsoBusy(todayCalendar(host, schedule, start, now.date), start) },
        nextUp = schedule.nextUp(),
        scheduleMissing = schedule.missing,
        weekNumber = schedule.weekNumber,
    )
}

/** 系统日历里今天这周的日程，没授权、没打开时是空的。只用来判断此刻有没有事。 */
private suspend fun todayCalendar(host: ScheduleHost, schedule: HomeSchedule, start: LocalDate, today: LocalDate): List<CourseItem> {
    val (from, to) = SystemCalendarRules.queryWindow(today, 1)
    val events = host.systemCalendarEvents(from, to).withoutSaved(schedule.custom, start)
    if (events.isEmpty()) return emptyList()
    val week = TermWeeks.weekOf(start, today)
    return weekCalendar((1..7).map { TermWeeks.dateOf(start, week, it) }, week, events).slots
}

/** 只读本机存着的流水。 */
private fun iosMealFacts(workspace: IosWorkspace, today: LocalDate): MealFacts? {
    val cache = IosCardCache(workspace)
    return cache.mealLog.facts(cache.current()?.transactions.orEmpty(), today)
}

@Stable
internal class IosHomeState(pinned: List<String>?) {
    var nextUp by mutableStateOf<HomeNextUp?>(null)
    var weatherDay by mutableStateOf<HomeWeatherDay?>(null)
    var meals by mutableStateOf<MealFacts?>(null)
    var loaded by mutableStateOf(false)
    var scheduleMissing by mutableStateOf(false)
    var weekNumber by mutableIntStateOf(0)
    var stats by mutableStateOf<Map<String, HomeStat>>(emptyMap())

    /** 有一格取到了新的就加一，首页重读一遍本机。 */
    var statsRevision by mutableIntStateOf(0)
        private set

    /** 刚离开的那一页可能已经写了新的，重读一遍本机。 */
    fun reread() {
        statsRevision++
    }

    /** 用户下拉的那一轮还没完。 */
    var pulling by mutableStateOf(false)
        private set

    /** 刚从首页打开的功能，回来时它那张卡提前取一次。 */
    var opened: AppRoute? = null

    fun takeOpened(): AppRoute? = opened?.takeIf(HomeStatRoutes::has).also { opened = null }

    /** 用户置顶的常用入口（路由 id）；null = 没编辑过。 */
    var pinnedQuick by mutableStateOf(pinned)

    fun show(data: IosHomeData) {
        nextUp = data.nextUp
        weatherDay = data.weatherDay
        scheduleMissing = data.scheduleMissing
        weekNumber = data.weekNumber
        loaded = true
    }

    private var scheduleFilled = false
    private val filling = Mutex()

    /** 静默刷新：不弹登录，取不到就留着原来的。课表没有时先补课表，那是首页最要紧的。 */
    suspend fun refresh(workspace: IosWorkspace, force: Boolean = false, focus: AppRoute? = null) {
        val session = workspace.session ?: return
        if (force && pulling) return
        if (force) pulling = true
        try {
            fillSchedule(workspace)
            HomeStatsRefresher.refreshDue(IosHomeStatsHost(workspace, session) { statsRevision++ }, force, focus)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w("IosHome", "首页刷新失败", failure) // l10n-ignore
        } finally {
            if (force) pulling = false
        }
    }

    /** 补的途中再露出来一次就等前一次补完：两边不能同时登录。切到后台会取消，下次再补。 */
    private suspend fun fillSchedule(workspace: IosWorkspace) = filling.withLock {
        if (!scheduleFilled) scheduleFilled = fillIosSchedule(workspace)
    }
}

internal data class IosHomePinEdit(val ids: List<String>, val removedIds: Set<String>)

/** 经典首页只提交当前可见的入口。保留暂时不可打开的插件页原有位置，移除操作只作用于可见项。 */
internal fun mergeIosHomePins(
    saved: List<String>,
    visible: List<AppRoute>,
    edited: List<AppRoute>,
): IosHomePinEdit {
    val visibleIds = visible.mapTo(mutableSetOf()) { it.id }
    val kept = edited.mapTo(linkedSetOf()) { it.id }
    val removedIds = visibleIds - kept
    val ids = kept.toMutableList()
    saved.forEachIndexed { index, id ->
        if (id !in visibleIds && id !in kept) {
            val route = appRouteOf(id)
            if (route is AppRoute.Plugin || route is AppRoute.PluginWeb) {
                ids.add(index.coerceAtMost(ids.size), id)
                kept.add(id)
            }
        }
    }
    return IosHomePinEdit(ids, removedIds)
}

internal class IosHomeHost(
    private val context: IosPageContext,
    private val state: IosHomeState,
    private val scope: CoroutineScope,
    today: LocalDate,
    private val pluginHost: IosPluginHost,
    override val extraServices: List<AppService>,
    private val openProfile: () -> Unit,
    private val openHomeSettings: () -> Unit,
) : HomeHost {
    private val workspace get() = context.workspace
    private val demo get() = workspace.demo
    private val showQuickActions = iosSettings.showQuickActions

    override val appVersion: String get() = IOS_VERSION
    override val translationSources: List<L10nTbdSource> get() = listOf(AttendanceStrings)

    override val honoredCards: Set<HomeCard> =
        if (showQuickActions) HomeCard.entries.toSet() else HomeCard.entries.toSet() - HomeCard.QUICK_ACTIONS

    override val openableRouteIds: Set<String>
        get() {
            val routes = IOS_OPENABLE_ROUTE_IDS + extraServices.map { it.route.id }
            return if (com.xjtu.toolbox.settings.SettingsStore().agentEnabled) routes else routes - AppRoute.Agent.id
        }
    override val fitCardGroups: Boolean get() = true

    override val quickRoutes: List<AppRoute>
        get() = if (!showQuickActions) emptyList() else {
            val keys = state.pinnedQuick ?: HomeQuickRoutes.defaults(openableRouteIds)
            val builtin = HomeQuickRoutes.resolve(keys, audience)
            val byId = builtin.associateBy { it.id } + extraServices.associate { it.route.id to it.route }
            keys.mapNotNull { byId[it] }.filter { it.id in openableRouteIds }
        }

    override val quickEditable: Boolean get() = showQuickActions

    override fun onQuickRoutesChange(routes: List<AppRoute>) {
        val edit = mergeIosHomePins(iosSettings.pinnedQuickRoutes.orEmpty(), quickRoutes, routes)
        state.pinnedQuick = edit.ids
        iosSettings.pinnedQuickRoutes = edit.ids
        pluginHost.onHomePinsEdited(edit.removedIds)
    }

    override val audience: AccountType get() = workspace.accountType
    override val showsCampusWeather: Boolean get() = demo == null
    @Composable
    override fun weatherDay() = state.weatherDay
    override val meals: MealFacts? get() = state.meals
    override val fullName: String get() = workspace.fullName
    override val dateLabel: String = homeDateLabel(today)
    override val weekNumber: Int get() = state.weekNumber
    override val studySeatAccount: String get() = workspace.accountId
    override val bulletins: List<Bulletin> get() = if (demo == null) context.bulletins.launch.hero else emptyList()

    override val nextUp: HomeNextUp?
        get() = state.nextUp ?: HomeHero.placeholder(loaded = state.loaded, scheduleMissing = state.scheduleMissing)

    override val glances: List<HomeGlanceItem>
        get() = buildList {
            state.stats[AppRoute.CampusCard.id]?.let { card ->
                add(HomeGlanceItem(HomeIcons.of(AppRoute.CampusCard), IosStrings.current.homeCardBalance, card.value, card.detail, route = AppRoute.CampusCard))
            }
            state.stats[EXAM_KEY]?.let { exam ->
                add(
                    HomeGlanceItem(
                        icon = HomeHero.EXAM_ICON,
                        label = exam.detail?.substringBefore(" · ")?.ifBlank { null } ?: IosStrings.current.homeNextExam,
                        value = exam.value,
                        caption = exam.detail?.substringAfter(" · ", "")?.ifBlank { null },
                        tone = HomeTone.ACCENT,
                        route = AppRoute.Schedule,
                    ),
                )
            }
        }

    override val stats: Map<String, HomeStat> get() = state.stats

    override val canPullRefresh: Boolean get() = demo == null
    override val pullRefreshing: Boolean get() = state.pulling

    override fun onPullRefresh() {
        scope.launch { state.refresh(workspace, force = true) }
    }

    override fun onRoute(route: AppRoute) {
        state.opened = route
        context.open(route)
    }

    override fun onProfile() = openProfile()
    override fun onOpenLink(link: String) {
        if (link.startsWith("tel:")) return openInSafari(link)
        val route = openHomeLink(link) ?: return
        if (route is AppRoute.Browser) context.openWeb(link) else onRoute(route)
    }
    override fun onBulletinTap(bulletin: Bulletin) = context.bulletins.launch.onHeroTap(bulletin)
    override fun onBulletinDetail(bulletin: Bulletin, source: SeamlessCardSource?) =
        context.open(AppRoute.NoticeDetail.of(bulletin))
    override fun onBulletinDismiss(bulletin: Bulletin) = context.bulletins.launch.dismissHero(bulletin)
    override val hasHomeSettings: Boolean get() = true
    override fun onOpenHomeSettings() = openHomeSettings()
}
