package com.xjtu.toolbox.harmony

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.account.*
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.calendar.SchoolCalendarScreen
import com.xjtu.toolbox.card.CampusCardScreen
import com.xjtu.toolbox.home.*
import com.xjtu.toolbox.jwapp.JwappScoreScreen
import com.xjtu.toolbox.lms.LmsScreen
import com.xjtu.toolbox.main.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.schedule.*
import com.xjtu.toolbox.settings.*
import com.xjtu.toolbox.shell.*
import com.xjtu.toolbox.tips.TipsScreen
import com.xjtu.toolbox.ui.components.*
import com.xjtu.toolbox.ui.glass.*
import com.xjtu.toolbox.ui.theme.*
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.*
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.theme.MiuixTheme

private val sites = mapOf(
    AppRoute.Accounts to "$JW/homeapp/index.do",
    AppRoute.Schedule to "$JW/wdkb/*default/index.do",
    AppRoute.JwappScore to "$JW/cjcx/*default/index.do",
    AppRoute.SchoolCourse to "$JW/kcbcx/*default/index.do",
    AppRoute.CampusCard to "$CARD/berserker-base/redirect?type=login&loginFrom=h5&synAccessSource=h5",
    AppRoute.Lms() to "$LMS/",
    AppRoute.Library to "https://www.lib.xjtu.edu.cn/",
    AppRoute.Notification to "https://oa.xjtu.edu.cn/zxgg_index.jsp",
    AppRoute.Certificates to "https://dzpz.xjtu.edu.cn/",
    AppRoute.Transcript to "https://dzpz.xjtu.edu.cn/",
    AppRoute.Attendance to "https://kq.xjtu.edu.cn/",
    AppRoute.Faculty to "https://faculty.xjtu.edu.cn/",
    AppRoute.Judge to "https://qms.xjtu.edu.cn/quality-client/my/tasks",
    AppRoute.Jiaocai to "https://jiaocai.lib.xjtu.edu.cn/entry/login",
    AppRoute.Jiaocai1 to "https://jiaocai1.lib.xjtu.edu.cn/",
    AppRoute.Fitness to "https://tyxylp.xjtu.edu.cn/bdlp_h5_fitness_test/view/h5xajt/#/pages/index/index",
    AppRoute.WebVpnConverter to "https://webvpn.xjtu.edu.cn/",
    AppRoute.OfficialServices to "https://ywtb.xjtu.edu.cn/",
    AppRoute.SsActivity to "https://ss.xjtu.edu.cn/",
    AppRoute.Community to "https://github.com/xjtu-dzhz/dzhz/discussions",
    AppRoute.Feedback to "https://github.com/xjtu-dzhz/dzhz/issues",
    AppServices.XJTU_LINKS to "https://xjtu-links.com/",
)

internal fun CoroutineScope.action(block: suspend () -> Unit) = launch {
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: Expired) { Host.notify("学校登录尚未完成或已过期") }
    catch (e: HostError) { Host.notify(e.message ?: "操作失败") }
    catch (_: Exception) { Host.notify("操作失败，请稍后重试") }
}

private val nativePages = setOf(
    AppRoute.Main, AppRoute.Schedule, AppRoute.Agent, AppRoute.SchoolCalendar,
    AppRoute.JwappScore, AppRoute.CampusCard, AppRoute.Lms(), AppRoute.Accounts,
    AppRoute.Settings, AppRoute.Tips,
) + moreRoutes
private val supported = (nativePages + sites.keys).mapTo(mutableSetOf()) { it.id }
private val rules = BottomBarRules(openableRouteIds = supported, agentTab = false)
private val http = Transport { url, body -> Host.call("http", url, body) }
private val profile = ShellTarget.Custom("profile")
private val firstPage = ShellTarget.App(AppRoute.Main)
private fun ShellTarget.route() = when (this) {
    is ShellTarget.App -> route
    is ShellTarget.Custom -> if (id == "zyxf") AppRoute.Zyxf else AppRoute.Accounts
    ShellTarget.AllPages -> AppRoute.Main
}

// Give each route its own ViewModel lifetime, including a fresh store on account switches.
private class PageOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}

@Composable
internal fun PhoneApp() {
    val settings = remember { SettingsStore() }
    var accepted by remember { mutableStateOf(settings.eulaAccepted) }
    var onboard by remember { mutableStateOf(false) }
    if (!accepted) {
        // No launch intent, model service or campus request before the first-run screen.
        XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
            settings.themeSeedHex(true), useHomeWallpaperSeed = settings.colorFromHomeWallpaper) {
            Box(Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).safeDrawingPadding()) {
                com.xjtu.toolbox.legal.EulaScreen {
                    settings.eulaAccepted = true
                    onboard = true
                    accepted = true
                }
            }
        }
        return
    }
    var appearance by remember { mutableIntStateOf(0) }
    val tabs = remember(appearance) {
        androidShellTabs(BarTab.barOf(BottomBarTabs.barIds(settings.bottomBar, AccountType.UNDERGRADUATE, rules)))
    }
    val stack = remember { mutableStateListOf<ShellTarget>(firstPage).apply {
        val start = tabs.byId(BottomBarTabs.defaultTab(settings.defaultTab, tabs.ids))?.target
        if (onboard) add(ShellTarget.App(AppRoute.Accounts))
        else if (start != null && start != firstPage) add(start)
    } }
    val target = stack.last()
    val current = target.route()
    val scope = rememberCoroutineScope()
    var epoch by remember { mutableLongStateOf(AccountContext.switchEpoch) }
    var busy by remember { mutableStateOf(false) }
    val sessions = remember(epoch) { mutableStateListOf<AppRoute>() }
    val loggedIn = AppRoute.Accounts in sessions
    val teaching = remember(epoch) { Teaching(http) }
    val schedule = remember(epoch, loggedIn) { PhoneScheduleHost(teaching.takeIf { loggedIn }, http) }
    val agent = remember(epoch) { PhoneAgent() }
    val agentOwner = remember(epoch) { PageOwner() }
    DisposableEffect(agentOwner) { onDispose { agentOwner.viewModelStore.clear() } }
    var homeSettings by remember { mutableStateOf(false) }
    var search by remember { mutableStateOf(false) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun select(tab: ShellTab) {
        stack.clear()
        stack.add(firstPage)
        if (tab.target != firstPage) stack.add(tab.target)
    }
    fun web(url: String) { scope.action { Host.call("web", url) } }
    fun open(route: AppRoute) {
        search = false
        val tab = tabs.tabs.firstOrNull { it.target != profile && it.target.route() == route }
        when {
            tab != null -> select(tab)
            route in nativePages || route is AppRoute.Lms -> {
                val next = ShellTarget.App(route)
                if (next != target) stack.add(next)
            }
            route is AppRoute.Browser -> web(route.url)
            route in sites -> web(sites.getValue(route))
            route is AppRoute.DownloadManager -> scope.action { Host.call("downloads", "") }
            else -> Host.notify("此功能暂未适配鸿蒙")
        }
    }
    val handleIntent by rememberUpdatedState<(Pair<Boolean, String>) -> Unit> { (shared, value) ->
        val link = if (shared) null else com.xjtu.toolbox.nav.XjtuDeepLink.parse(value)
        val draft = if (shared) value else link?.prompt
        if (!draft.isNullOrBlank()) AgentPendingPrompt.set(draft, draftOnly = true)
        if (shared) open(AppRoute.Agent)
        else if (link != null) open(link.route)
        else Host.notify("无法识别该链接")
    }
    LaunchedEffect(Unit) { while (isActive) handleIntent(Host.nextIntent()) }
    fun reset(expired: Boolean = false) {
        if (busy) return
        busy = true
        AccountContext.activeAccountId = null
        epoch = AccountContext.advanceSwitchEpoch()
        if (!expired) select(tabs.first)
        scope.action {
            try {
                Host.call("reset", "")
                Host.notify(if (expired) "会话已过期，请重新登录" else "已清除校园会话")
            }
            finally { busy = false }
        }
    }
    fun login(site: AppRoute) {
        if (busy) return
        busy = true
        scope.action {
            try {
                Host.call("login", if (site == AppRoute.Library) LIBRARY_LOGIN else sites.getValue(site))
                when (site) {
                    AppRoute.Accounts -> {
                        teaching.currentTerm()
                        AccountContext.activeAccountId = "session-$epoch"
                    }
                    AppRoute.Library -> PhoneLibrary().campus()
                    AppRoute.CampusCard -> PhoneCard(http).card()
                    is AppRoute.Lms -> PhoneLms(http).myCourses()
                    else -> error("Unknown login target")
                }
                sessions.add(site)
                Host.notify("登录成功")
            } catch (error: Exception) {
                if (sessions.isEmpty()) withContext(NonCancellable) { Host.call("reset", "") }
                throw error
            } finally { busy = false }
        }
    }
    val site = when (current) {
        AppRoute.JwappScore, AppRoute.Accounts -> AppRoute.Accounts
        AppRoute.CampusCard, AppRoute.Library -> current
        is AppRoute.Lms -> AppRoute.Lms()
        else -> null
    }
    val host = remember(agent) { PhoneSettings(agent, ::web) { appearance++ } }
    val nav = ShellNavState(tabs, { target }, ::select)
    BackHandler(stack.size > 1 || search) { if (search) search = false else back() }
    XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
        settings.themeSeedHex(true), useHomeWallpaperSeed = settings.colorFromHomeWallpaper) {
        val owner = remember(epoch, target, loggedIn) { PageOwner() }
        DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
        CompositionLocalProvider(
            LocalViewModelStoreOwner provides owner,
            LocalAuthExpiry provides AuthExpiryHandler { _, _ ->
                if ((site != null && site in sessions) || (current == AppRoute.Schedule && loggedIn)) reset(expired = true)
            },
        ) {
            // Keep sheets and menus above the entire shell, outside its glass sampling layer.
            com.xjtu.toolbox.ui.overlay.OverlayHost(
                modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface).safeDrawingPadding(),
                predictiveBack = false,
            ) {
                key(epoch, target) {
                    var actions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
                    var leading by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    var below by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
                    AppShell(
                        nav = nav,
                        pageHost = ShellPageHost.CURRENT_ONLY,
                        contentWindowInsets = WindowInsets(0),
                        bottomInset = 0.dp,
                        glassStyle = settings.navBarStyle == SettingsStore.NAV_STYLE_FLOATING,
                        barAccessory = { form ->
                            // Use the same shared animated glyph and accessory slot as Android.
                            val diameter = if (form == ShellBarAccessoryForm.CLASSIC) 38.dp else 40.dp
                            val label = PIDAI_TAB.label
                            // As in Android's PidaiNavButton, constrain the drawing to the
                            // inner diameter while keeping the whole accessory tappable.
                            Box(
                                Modifier.size(diameter * 1.5f)
                                    .semantics { contentDescription = label }
                                    .clickable(role = Role.Button) { open(AppRoute.Agent) },
                                contentAlignment = androidx.compose.ui.Alignment.Center,
                            ) {
                                BloubBotIcon(
                                    beat = PidaiBeat.REST,
                                    ink = MiuixTheme.colorScheme.onSurface,
                                    paper = MiuixTheme.colorScheme.surface,
                                    modifier = Modifier.size(diameter),
                                )
                            }
                        },
                        topBar = { selected, _ ->
                            val tab = if (current == AppRoute.Agent) PIDAI_TAB else selected
                            if (tab != null && !tab.drawsOwnTopBar && current != AppRoute.Zyxf) {
                                CouiPageTopAppBar(
                                    title = tab.label,
                                    scrollBehavior = scrollBehavior,
                                    navigationIcon = {
                                        if (current == AppRoute.Agent && leading == null) {
                                            BackButton(::back)
                                        } else leading?.invoke()
                                    },
                                    actions = {
                                        if (target == profile) {
                                            CouiToolbarActionButton({ open(AppRoute.Settings) }) { Icon(Icons.Default.Settings, "设置") }
                                        }
                                        actions?.invoke(this)
                                    },
                                    bottomContent = { below?.invoke() },
                                )
                            }
                        },
                        page = { _, insets ->
                            val chrome = com.xjtu.toolbox.ui.LocalShellChromeHidden.current
                            if (tabs.tabs.none { it.target == target }) {
                                DisposableEffect(chrome) {
                                    chrome?.value = true
                                    onDispose { chrome?.value = false }
                                }
                            }
                            val top = insets.contentTopPadding
                            val bottom = insets.bottomBarReserve
                            when {
                                target == profile -> AccountProfileContent(
                                    name = if (loggedIn) "交大人" else "未登录",
                                    accountId = if (loggedIn) "教务已登录" else "",
                                    subtitle = null, accountCount = if (loggedIn) 1 else 0,
                                    bottomPadding = bottom, onNavigate = ::open, topPadding = top,
                                )
                                site != null && (site !in sessions || current == AppRoute.Accounts) ->
                                    BrowserSessionContent(site in sessions, site == AppRoute.Accounts || sessions.isNotEmpty(), busy,
                                        label = when (site) {
                                            AppRoute.Library -> "图书馆"
                                            AppRoute.CampusCard -> "校园卡"
                                            is AppRoute.Lms -> "思源学堂"
                                            else -> "教务"
                                        },
                                        padding = PaddingValues(top = top, bottom = bottom),
                                        login = { login(site) }, logout = { reset() }, onBack = ::back,
                                        website = { web(sites.getValue(site)) },
                                    )
                                // HomeTopBar collapses from HomeScreen's own scroll state.
                                // Without a measured MIUIX TopAppBar its nested connection
                                // has no collapse limit and consumes every upward drag.
                                current == AppRoute.Main -> HomeScreen(
                                    host = PhoneHome(schedule.takeIf { loggedIn }, ::open, { select(tabs.tabs.last()) }, { homeSettings = true }),
                                    extraBottomPadding = bottom, contentTopPadding = top,
                                    contentTopShift = insets.contentTopShift,
                                    topActions = {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            CouiToolbarActionButton({ search = true }) { Icon(Icons.Default.Search, "搜索") }
                                            CouiToolbarActionButton({ open(AppRoute.Notification) }) {
                                                Icon(Icons.Default.Notifications, "通知公告")
                                            }
                                        }
                                    },
                                )
                                current == AppRoute.Schedule -> {
                                    Box(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
                                        ScheduleScreen(
                                            host = schedule, onBack = ::back, onNavigate = ::open,
                                            contentTopPadding = top, contentBottomPadding = bottom,
                                            topAppBarScrollBehavior = scrollBehavior,
                                            onActionsChange = { actions = it }, onBottomContentChange = { below = it },
                                            systemCalendarPanel = { load, dismiss -> schedule.calendar.Panel(load, dismiss) },
                                        )
                                        schedule.calendar.ExportSheet()
                                    }
                                }
                                current == AppRoute.Agent -> AgentScreen(
                                    host = agent, onNavigate = ::open, extraBottomPadding = bottom,
                                    session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                    contentTopPadding = top, onActionsChange = { actions = it }, onNavIconChange = { leading = it },
                                )
                                current == AppRoute.Settings -> SettingsScreen(settings, host, onBack = ::back,
                                    onOpenAccounts = { open(AppRoute.Accounts) })
                                current == AppRoute.Tips -> TipsScreen(::back, ::open, supported)
                                current == AppRoute.SchoolCalendar -> SchoolCalendarScreen(
                                    remember { CalendarSource(http, keyValueStore("phone")) }, ::back)
                                current == AppRoute.JwappScore -> JwappScoreScreen(remember { PhoneScores(http) }, ::back,
                                    onOpenTranscript = { open(AppRoute.Transcript) })
                                current == AppRoute.CampusCard -> CampusCardScreen(remember { PhoneCard(http) }, ::back)
                                current is AppRoute.Lms -> LmsScreen(remember { PhoneLms(http) }, ::back, onOpenUrl = ::web)
                                current in moreRoutes -> MorePage(current, ::back, ::open)
                            }
                        },
                    )
                }
                HomeSettingsSheet(homeSettings, { homeSettings = false }, showTips = true)
                if (search) ServiceSearchContent(supported, ::open) { search = false }
            }
        }
    }
}

private class PhoneHome(
    schedule: PhoneScheduleHost?,
    private val open: (AppRoute) -> Unit,
    private val profile: () -> Unit,
    private val settings: () -> Unit,
) : HomeHost {
    override val honoredCards = setOf(HomeCard.GREETING, HomeCard.WEEK_NUMBER, HomeCard.NEXT_UP,
        HomeCard.QUICK_ACTIONS, HomeCard.SERVICE_GRID, HomeCard.CATEGORY_STATS, HomeCard.TIPS)
    override val audience = AccountType.UNDERGRADUATE
    override val greetingName = ""
    override val dateLabel = homeDateLabel(todayOnCampus())
    override val openableRouteIds = supported
    override val quickRoutes = HomeQuickRoutes.resolve(HomeQuickRoutes.defaults(supported), audience)
    private val cache = schedule?.cache(schedule.accountId)
    private val term = cache?.let(ScheduleCache::readCurrentTerm)
    private val start = if (cache != null && term != null) ScheduleCache.readStartDate(cache, term) else null
    private val courses = if (cache != null && term != null) ScheduleCache.readCourses(cache, term) else null
    override val weekNumber = HomeHero.weekNumber(start)
    override val nextUp = HomeHero.find(courses.orEmpty(), start, route = AppRoute.Schedule)
        ?: HomeHero.placeholder(loaded = true, scheduleMissing = courses == null)
    override val hasHomeSettings = true
    override fun onOpenHomeSettings() = settings()
    override fun onProfile() = profile()
    override fun onRoute(route: AppRoute) = open(route)
}

private class PhoneSettings(
    private val agent: AgentHost,
    override val onOpenUrl: (String) -> Unit,
    private val refresh: () -> Unit,
) : SettingsHost {
    override val versionText = "HarmonyOS"
    override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.HOME_HERO, SettingsRow.HOME_SETTINGS,
        SettingsRow.HOME_TIPS, SettingsRow.NAV_STYLE, SettingsRow.DEFAULT_TAB, SettingsRow.BOTTOM_TABS)
    override val bottomBarRules = rules
    override val serviceIcon = { route: AppRoute -> HomeIcons.of(route) }
    override val changelog = emptyList<ChangelogEntry>()
    override val scheduleSourceOptions = emptyList<ScheduleSourceOption>()
    override val noticeSection = null
    override val dataPrivacySection = null
    override val updateSection = null
    override val onNetworkModeChanged = null
    override val agentPage: @Composable (() -> Unit) -> Unit = { AgentSettingsStandalone(agent, it) }
    override fun onAppearanceChanged() = refresh()
}
