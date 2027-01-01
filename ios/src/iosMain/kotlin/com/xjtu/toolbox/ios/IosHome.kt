package com.xjtu.toolbox.ios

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
import com.xjtu.toolbox.home.HomeScheduleStats
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeTone
import com.xjtu.toolbox.home.homeDateLabel
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.appRouteOf
import com.xjtu.toolbox.nav.awaitHomeSettled
import com.xjtu.toolbox.plugin.homeServices
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.ui.rememberCampusNow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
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

/** iOS 的首页：界面在公共层。先画本机缓存里的，露出来时再静默刷新余额、预约这几格。 */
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
    // 从别的格、别的页回来，切回前台，都算露出来一次；该不该查由各自的间隔定
    val visible = LocalPageVisible.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(workspace, visible, lifecycle) {
        if (demo != null) return@LaunchedEffect
        state.showSaved(iosSavedCampusStats(workspace))
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { visible.value }.filter { it }.collect { state.refresh(workspace) }
        }
    }

    val settingsOpen = remember { mutableStateOf(false) }
    MobileHomeTab(
        host = IosHomeHost(context, state, scope, now.date, pluginHost, pluginServices, openProfile) { settingsOpen.value = true },
        showSettingsSheet = settingsOpen,
        frame = frame,
    )
}

internal class IosHomeData(
    val nextUp: HomeNextUp?,
    val scheduleMissing: Boolean,
    val weekNumber: Int,
    val stats: Map<String, HomeStat>,
    val weatherDay: HomeWeatherDay? = null,
)

/** 只读本机缓存，一个请求都不发。 */
private suspend fun readIosHome(workspace: IosWorkspace, now: LocalDateTime): IosHomeData {
    val today = now.date
    workspace.demo?.let { demo ->
        return IosHomeData(demo.nextUp(now), false, demo.schoolCalendar.currentTerm.currentWeek(today), demo.homeStats(today))
    }
    val cache = workspace.cache
    val host = workspace.schedule
    val schedule = HomeSchedule.read(cache, now, { host.holidays.peekCached(it).keys }, host.rememberCourseNames) { term ->
        host.customCourses.getByTerm(workspace.accountId, term)
    }
    return IosHomeData(
        weatherDay = schedule.weatherDay,
        nextUp = schedule.nextUp(),
        scheduleMissing = schedule.missing,
        weekNumber = schedule.weekNumber,
        stats = HomeScheduleStats.of(cache, ScheduleCache.readCurrentTerm(cache), today),
    )
}

@Stable
internal class IosHomeState(pinned: List<String>?) {
    var nextUp by mutableStateOf<HomeNextUp?>(null)
    var weatherDay by mutableStateOf<HomeWeatherDay?>(null)
    var loaded by mutableStateOf(false)
    var scheduleMissing by mutableStateOf(false)
    var weekNumber by mutableIntStateOf(0)
    private var local by mutableStateOf<Map<String, HomeStat>>(emptyMap())

    /** 联网才有的几格：余额、图书馆预约。 */
    private var remote by mutableStateOf<Map<String, HomeStat>>(emptyMap())
    val stats: Map<String, HomeStat> get() = remote + local
    var refreshing by mutableStateOf(false)
        private set

    /** 用户置顶的常用入口（路由 id）；null = 没编辑过。 */
    var pinnedQuick by mutableStateOf(pinned)

    fun show(data: IosHomeData) {
        nextUp = data.nextUp
        weatherDay = data.weatherDay
        scheduleMissing = data.scheduleMissing
        weekNumber = data.weekNumber
        local = data.stats
        loaded = true
    }

    fun showSaved(saved: Map<String, HomeStat>) {
        if (remote.isEmpty()) remote = saved
    }

    private var scheduleFilled = false

    /** 静默刷新：不弹登录，取不到就留着原来的。 */
    suspend fun refresh(workspace: IosWorkspace, force: Boolean = false) {
        if (workspace.demo != null || refreshing) return
        refreshing = true
        try {
            val latest = loadIosHomeCampusStats(workspace, force)
            awaitHomeSettled()
            // 每次都是当下全部的格子：预约取消了，那一格要跟着消失
            if (workspace.isCurrent()) remote = latest
        } finally {
            refreshing = false
        }
        if (scheduleFilled) return
        scheduleFilled = true // 补的途中再露出来一次，不重复补
        var filled = false
        try {
            filled = fillIosSchedule(workspace)
        } finally {
            scheduleFilled = filled // 切到后台会取消，也算没补上
        }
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
    override val greetingName: String =
        demo?.student?.name ?: workspace.session?.cachedProfile()?.name?.ifBlank { null } ?: workspace.nickname.orEmpty()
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
    override val pullRefreshing: Boolean get() = state.refreshing

    override fun onPullRefresh() {
        scope.launch { state.refresh(workspace, force = true) }
    }

    override fun onRoute(route: AppRoute) = context.open(route)

    override fun onProfile() = openProfile()
    override fun onOpenLink(link: String) = if (link.startsWith("tel:")) openInSafari(link) else context.openWeb(link)
    override fun onBulletinTap(bulletin: Bulletin) = context.bulletins.launch.onHeroTap(bulletin)
    override fun onBulletinDetail(bulletin: Bulletin, source: SeamlessCardSource?) =
        context.open(AppRoute.NoticeDetail.of(bulletin))
    override fun onBulletinDismiss(bulletin: Bulletin) = context.bulletins.launch.dismissHero(bulletin)
    override val hasHomeSettings: Boolean get() = true
    override fun onOpenHomeSettings() = openHomeSettings()
}
