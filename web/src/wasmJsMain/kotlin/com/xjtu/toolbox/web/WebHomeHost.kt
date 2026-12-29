package com.xjtu.toolbox.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.attendance.l10n.AttendanceStrings
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.core.net.ApiMode
import com.xjtu.toolbox.core.net.CampusInboxApi
import com.xjtu.toolbox.home.HomeCard
import com.xjtu.toolbox.home.HomeCards
import com.xjtu.toolbox.home.HomeHero
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.home.HomeWeatherDay
import com.xjtu.toolbox.home.HomeInboxSummary
import com.xjtu.toolbox.home.HomeNextUp
import com.xjtu.toolbox.home.HomeScheduleStats
import com.xjtu.toolbox.home.HomeScreen
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.homeDateLabel
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.l10n.L10nTbdSource
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.demo.homeStats
import com.xjtu.toolbox.demo.nextUp
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.settings.SettingsStore
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.web.l10n.WebStrings
import io.ktor.client.HttpClient
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

/** Web 这一端的首页（`AppRoute.Main`，也就是底栏第一格）—— 屏是 `:feature:home` 的 [HomeScreen]，本端只交宿主面。 */
@Composable
internal fun WebHomeScreen(
    client: HttpClient,
    mode: ApiMode,
    serveAuthorized: Boolean,
    demo: DemoScheduleHost? = null,
    insets: ShellPageInsets,
    visibleRouteIds: Set<String> = WebSupport.usableRouteIds(mode == ApiMode.SERVE),
    onNavigate: (WebTarget) -> Unit,
) {
    // 课表族那一份缓存：与日程屏**同一个宿主实现、同一组键**（`schedule_cache` 命名空间）。
    // 首页与日程读的是同一份 localStorage，所以日程同步过之后首页立刻算得出「下一项安排」。
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val scheduleHost = demo ?: remember(client, mode) { WebScheduleHost(client, mode) }
    val cache = remember(scheduleHost) { scheduleHost.cache(null) }
    val state = remember(scheduleHost, serveIdentityGeneration) { WebHomeState() }

    val demoBooking = demo?.library?.currentBooking?.collectAsState(initial = demo.library.bookingInfo())?.value
    LaunchedEffect(state, demo?.scheduleRevision, campusNow, demoBooking) {
        // wasm 是单线程、localStorage 是同步的 ⇒ 这一段不需要切线程（桌面那一份要 withContext，
        // 因为它的键值缝是文件）。读的还是「进这一屏」这一下，不发请求。
        val today = todayOnCampus()
        val term = ScheduleCache.readCurrentTerm(cache)
        val schedule = ScheduleCache.readCurrentTermSchedule(cache, scheduleHost.rememberCourseNames)
        val start = schedule?.start
        // 「课表还没同步 / 缓存里缺开学日期」与「接下来两周真没课」不是一件事：屏上那两句说法不同。
        // 判据与桌面那份、以及 `:app` 的 `AppHomeHost` 逐条一致。
        val missing = schedule == null || start == null
        val holidays = if (demo == null && !missing) scheduleHost.holidays.peekCached(cache).keys else emptySet()
        state.nextUp = if (demo != null) demo.nextUp(campusNow) else if (missing) null else HomeHero.find(
            courses = schedule.courses,
            startOfTerm = start,
            holidayDates = holidays,
            route = AppRoute.Schedule,
        )
        state.scheduleDataMissing = missing
        state.weekNumber = demo?.schoolCalendar?.currentTerm?.currentWeek(today) ?: HomeHero.weekNumber(start, today)
        // 各功能此刻的状态：本端只有「课表族缓存本地推算」那几格（见文件头那张表）
        state.stats = demo?.homeStats(today) ?: HomeScheduleStats.of(cache, term, today)
        state.isLoaded = true
    }

    val inboxVersion = InboxStore.version
    val inbox = if (demo == null) remember(inboxVersion) {
        HomeCards.inboxSummary(InboxStore.load(), Clock.System.now().toEpochMilliseconds())
            .takeUnless { it.isEmpty }
    } else null

    // 见文件头第 1 条：只在「该刷了」时发一发，而且失败**不算错**（那一格不画就是了）。
    // 换了人（serveIdentityGeneration 变了）也立刻重拉：缓存刚被清空，isDue 必然成立
    if (demo == null) LaunchedEffect(mode, serveIdentityGeneration) {
        val account = AccountContext.activeAccountId
        val source = CampusInboxApi(client, API_BASE, mode)
        val now = Clock.System.now().toEpochMilliseconds()
        if (source.isDue(account, now)) runCatching { source.refresh(account) }
    }

    val settings = remember { SettingsStore() }
    HomeScreen(
        host = WebHomeHost(
            openableRouteIds = visibleRouteIds,
            state = state,
            greetingName = demo?.student?.name.orEmpty(),
            showsCampusWeather = demo == null,
            sheetDay = { rememberWebWeatherDay(client, mode, serveAuthorized, cache, campusNow.date) },
            inboxSummary = inbox,
            // 「今天」每次重组现取：跨零点还开着的页面，日期那一行自己就跟上了
            today = { todayOnCampus() },
            onNavigate = onNavigate,
        ),
        // 底栏浮在内容之上（壳的 `ShellPageInsets.bottomBarReserve`），页面末尾得自己留出来。
        // 玻璃顶栏那一段本端恒为 0（`glassStyle = false`），所以 `contentTopPadding` 跟着壳走。
        extraBottomPadding = insets.bottomBarReserve,
        contentTopPadding = insets.contentTopPadding,
    )
}

/** 只在面板展开时确认课表归属。切号、跨标签失效或返回窗口时先撤下旧结果。 */
@Composable
private fun rememberWebWeatherDay(
    client: HttpClient,
    mode: ApiMode,
    serveAuthorized: Boolean,
    cache: ScheduleCacheStore,
    today: LocalDate,
): HomeWeatherDay? {
    val generation = serveIdentityGeneration
    var revision by remember { mutableIntStateOf(0) }
    val attempt = revision
    DisposableEffect(Unit) {
        val stop = watchScheduleTabs { revision++ }
        onDispose { unwatchScheduleTabs(stop) }
    }
    var day by remember(client, mode, serveAuthorized, cache, today, generation, attempt) {
        mutableStateOf<HomeWeatherDay?>(null)
    }
    LaunchedEffect(client, mode, serveAuthorized, cache, today, generation, attempt) {
        if (mode == ApiMode.SERVE && !serveAuthorized) return@LaunchedEffect
        if (ScheduleCache.readCurrentTerm(cache) == null) return@LaunchedEffect
        val owner = resolveScheduleOwner { readScheduleOwner(client, mode) } ?: return@LaunchedEffect
        if (generation != serveIdentityGeneration || attempt != revision) return@LaunchedEffect
        if (!ownsScheduleCache(owner)) return@LaunchedEffect
        val host = WebScheduleHost(client, mode, owner, cacheOnly = true)
        val schedule = ScheduleCache.readCurrentTermSchedule(cache, rememberCourseNames = false)
        val result = HomeWeatherDay.fromCache(
            today, schedule, host.holidays.peekCached(cache).keys, owner.key, host.customCourses::getByTerm,
        )
        if (host.access.current() && attempt == revision && ownsScheduleCache(owner)) day = result
    }
    return day
}

/** 首页那一次读盘的落点：屏（[WebHomeScreen]）往里写，宿主面（[WebHomeHost]）读。 */
@Stable
internal class WebHomeState {
    /** 下一项安排；null = 还没算出来或真没有（由 [scheduleDataMissing] / [isLoaded] 分开说）。 */
    var nextUp by mutableStateOf<HomeNextUp?>(null)

    /** 第一次读盘回来了没有（没回来时说「正在读取本机课表…」）。 */
    var isLoaded by mutableStateOf(false)

    /** true = 课表数据不可用（没同步过、或缓存里缺开学日期），不是「真没课」。 */
    var scheduleDataMissing by mutableStateOf(false)

    /** 教学周；0 = 算不出来。 */
    var weekNumber by mutableIntStateOf(0)

    /** 各功能此刻的状态（键 = `AppRoute.id`），只含课表族缓存算得出来的那几格。 */
    var stats by mutableStateOf<Map<String, HomeStat>>(emptyMap())
}

/** Web 这一端的首页宿主面。 */
internal class WebHomeHost(
    override val openableRouteIds: Set<String>,
    private val state: WebHomeState,
    private val inboxSummary: HomeInboxSummary?,
    private val today: () -> LocalDate,
    private val onNavigate: (WebTarget) -> Unit,
    override val greetingName: String = "",
    override val showsCampusWeather: Boolean = false,
    private val sheetDay: @Composable () -> HomeWeatherDay? = { null },
) : HomeHost {
    @Composable
    override fun weatherDay() = sheetDay()

    override val appVersion: String = WebBuildConfig.VERSION_NAME
    override val translationSources: List<L10nTbdSource> get() = listOf(AttendanceStrings)

    /** 六块（九块里不列 `BULLETIN_BAR` / `GLANCE` / `QUICK_ACTIONS`）。 */
    override val honoredCards: Set<HomeCard> = setOf(
        HomeCard.GREETING,
        HomeCard.WEEK_NUMBER,
        HomeCard.NEXT_UP,
        HomeCard.INBOX,
        HomeCard.CATEGORY_STATS,
        HomeCard.SERVICE_GRID,
    )

    /**
     * 首页底部那一句（见 `HomeHost.gapNote`）：少的两块合成一句。
     *
     * 不列 QUICK_ACTIONS（常用功能）：那是丁批要做的事，做完这句自然过时——与其手改文案，不如不说。
     */
    override val gapNote: String get() = WebStrings.current.homeGapNote

    /** 目录按本科生那一份筛。 */
    override val audience: AccountType = AccountType.UNDERGRADUATE


    /** 问候里不写名字：本端没有账号与昵称这回事（`:app` 那一位来自登录态）。 */

    override val dateLabel: String get() = homeDateLabel(today())

    override val weekNumber: Int get() = state.weekNumber

    /** 「下一项安排」：真算得出就给真的，算不出就给三种说法之一（三端同一份 [HomeHero.placeholder]） */
    override val nextUp: HomeNextUp?
        get() = state.nextUp ?: HomeHero.placeholder(loaded = state.isLoaded, scheduleMissing = state.scheduleDataMissing)

    override val stats: Map<String, HomeStat> get() = state.stats

    override val inbox: HomeInboxSummary? get() = inboxSummary


    override fun onRoute(route: AppRoute) {
        onNavigate(WebTarget.App(route))
    }

    /** 「我的」那一屏：本端是底栏第五格（共享设置屏）。 */
    override fun onProfile() {
        onNavigate(WebTarget.Profile)
    }
}
