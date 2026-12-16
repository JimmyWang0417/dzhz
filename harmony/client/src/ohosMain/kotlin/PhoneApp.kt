package com.xjtu.toolbox.harmony

import androidx.compose.foundation.background
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.xjtu.toolbox.account.*
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.bulletin.NoticeDetailScreen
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
import com.xjtu.toolbox.zyxf.*
import kotlinx.coroutines.*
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
    AppRoute.Settings, AppRoute.Tips, AppRoute.Inbox, AppRoute.Zyxf,
) + moreRoutes
private val supported = (nativePages + sites.keys).mapTo(mutableSetOf()) { it.id }
private val rules = BottomBarRules(openableRouteIds = nativePages.mapTo(mutableSetOf()) { it.id }, agentTab = false)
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

private fun loginSite(current: AppRoute) = when (current) {
    AppRoute.JwappScore, AppRoute.Accounts -> AppRoute.Accounts
    AppRoute.CampusCard, AppRoute.Library -> current
    is AppRoute.Lms -> AppRoute.Lms()
    else -> null
}

@Composable
private fun rememberPageOwner(): PageOwner {
    val owner = remember { PageOwner() }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    return owner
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
            com.xjtu.toolbox.legal.EulaScreen {
                settings.eulaAccepted = true
                onboard = true
                accepted = true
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
    val scope = rememberCoroutineScope()
    var epoch by remember { mutableLongStateOf(AccountContext.switchEpoch) }
    var busy by remember { mutableStateOf(false) }
    val session = remember(epoch) { PhoneSession<AppRoute>(epoch) }
    val sessions = session.sites.toList()
    var confirmReset by remember(epoch) { mutableStateOf(false) }
    val loggedIn = AppRoute.Accounts in sessions
    val announcements = remember { PhoneBulletins() }
    LaunchedEffect(announcements) { announcements.load() }
    val lmsIdentity = remember(epoch) { LmsIdentity() }
    val lms = remember(epoch) { PhoneLms(http, lmsIdentity) }
    val teaching = remember(epoch) { Teaching(http) }
    val schedule = remember(epoch, loggedIn) { PhoneScheduleHost(teaching.takeIf { loggedIn }, http, scope) }
    val agent = remember(epoch) { PhoneAgent() }
    val agentOwner = remember(epoch) { PageOwner() }
    DisposableEffect(agentOwner) { onDispose { agentOwner.viewModelStore.clear() } }
    val studyOwner = remember(epoch) { PageOwner() }
    DisposableEffect(studyOwner) { onDispose { studyOwner.viewModelStore.clear() } }
    val study: ZyxfBrowseViewModel = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = studyOwner) {
        ZyxfBrowseViewModel(HarmonyStudyHost)
    }
    var homeSettings by remember { mutableStateOf(false) }
    val search = key(epoch) { rememberMobileHomeSearch() }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun select(tab: ShellTab) {
        if (tab.target != firstPage) {
            search.expanded = false
            search.keyboard?.hide()
        }
        stack.clear()
        stack.add(firstPage)
        if (tab.target != firstPage) stack.add(tab.target)
    }
    fun external(url: String) { scope.action { Host.call("external", url) } }
    suspend fun browse(op: String, url: String) {
        lmsIdentity.beginWeb()
        try { Host.call(op, url) } finally { lmsIdentity.endWeb() }
    }
    fun web(url: String) { scope.action { browse("web", url) } }
    fun open(route: AppRoute) {
        search.keyboard?.hide()
        val tab = tabs.tabs.firstOrNull { it.target != profile && it.target.route() == route }
        when {
            tab != null -> select(tab)
            route in nativePages || route is AppRoute.Lms || route is AppRoute.NoticeDetail -> {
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
    fun reset() {
        if (busy || !session.current) return
        busy = true
        scope.action {
            try {
                Host.call("reset", "")
                if (!session.current) return@action
                epoch = resetPhoneAccount()
                select(tabs.first)
                Host.notify("已清除校园会话")
            } finally { busy = false }
        }
    }
    fun login(site: AppRoute) {
        if (busy || !session.current) return
        // Without a stable school identity, a fresh CAS login could belong to someone else.
        // Let the user keep local tasks until they explicitly clear the prior session.
        if (session.needsReset) {
            confirmReset = true
            return
        }
        busy = true
        scope.action {
            try {
                browse("login", if (site == AppRoute.Library) LIBRARY_LOGIN else sites.getValue(site))
                if (!session.current) return@action
                when (site) {
                    AppRoute.Accounts -> teaching.currentTerm()
                    AppRoute.Library -> PhoneLibrary().campus()
                    AppRoute.CampusCard -> PhoneCard(http).card()
                    is AppRoute.Lms -> lms.myCourses()
                    else -> error("Unknown login target")
                }
                if (session.verified(site)) Host.notify("登录成功")
            } catch (error: Exception) {
                if (session.current && !session.needsReset && sessions.isEmpty()) {
                    withContext(NonCancellable) { Host.call("reset", "") }
                }
                throw error
            } finally { busy = false }
        }
    }
    val host = remember(agent) { PhoneSettings(agent, ::web) { appearance++ } }
    val nav = ShellNavState(tabs, { target }, ::select,
        accountBadge = ShellAccountBadge.of(if (loggedIn) 1 else 0, loggedIn))
    val searchingHome = target == firstPage && search.expanded
    BackHandler(stack.size > 1 || searchingHome) { if (searchingHome) search.expanded = false else back() }
    XJTUToolBoxTheme(settings.darkMode, settings.dynamicColor, settings.themeSeedHex(false),
        settings.themeSeedHex(true), useHomeWallpaperSeed = settings.colorFromHomeWallpaper) {
        val glass = settings.navBarStyle == SettingsStore.NAV_STYLE_FLOATING
        CompositionLocalProvider(LocalGlassStyle provides glass) {
            // Keep sheets and menus above the entire shell, outside its glass sampling layer.
            com.xjtu.toolbox.ui.overlay.OverlayHost(
                modifier = Modifier.fillMaxSize().background(MiuixTheme.colorScheme.surface),
                predictiveBack = false,
            ) {
                key(epoch, AccountContext.activeAccountId, loggedIn) {
                    // The shared shell keeps visited tabs composed. Detail routes temporarily
                    // replace that host, so keep each tab's store and saveable state above it.
                    val savedTabs = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                    val owners = tabs.tabs.associate { tab -> tab.id to key(tab.id) { rememberPageOwner() } }
                    val detail = target.takeIf { nav.selected == null }
                    val detailOwner = key(detail) { rememberPageOwner() }
                    val scrolls = tabs.tabs.associate { tab ->
                        tab.id to key(tab.id) { rememberCouiTopAppBarScrollBehavior() }
                    }
                    val detailScroll = key(detail) { rememberCouiTopAppBarScrollBehavior() }
                    fun scrollFor(tab: ShellTab?) = scrolls[tab?.id] ?: detailScroll
                    var scheduleActions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
                    var below by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    var agentActions by remember(detail) { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
                    var leading by remember(detail) { mutableStateOf<(@Composable () -> Unit)?>(null) }
                    var agentTitle by remember(detail) { mutableStateOf("") }
                    val shellInsets = mobileShellWindowInsets()
                    AppShell(
                        nav = nav,
                        pageHost = ShellPageHost.VISITED_TABS,
                        showNavigation = nav.selected != null,
                        // 独立页由自己的 Scaffold 处理窗口边距。
                        contentWindowInsets = if (detail == null) shellInsets.content else WindowInsets(0),
                        bottomInset = shellInsets.bottomBar,
                        glassStyle = glass,
                        barAccessory = { form ->
                            val diameter = if (form == ShellBarAccessoryForm.CLASSIC) 38.dp else 40.dp
                            // Keep the accessory slot in place while searching, as on Android.
                            val shown = androidx.compose.animation.core.animateFloatAsState(
                                if (searchingHome) 0f else 1f, label = "orbShown",
                            )
                            val slot = Modifier.size(diameter * 1.5f).graphicsLayer {
                                alpha = shown.value
                                scaleX = 0.6f + shown.value * 0.4f
                                scaleY = scaleX
                            }
                            if (searchingHome) Spacer(slot.clearAndSetSemantics {})
                            else MobilePidaiNavButton(
                                onClick = { open(AppRoute.Agent) }, modifier = slot, diameter = diameter,
                            )
                        },
                        topBar = if (nav.selected == null) null else { selected, _ ->
                            MainTopBar(
                                selectedTab = BottomTab.of(selected?.id),
                                glassStyle = glass,
                                couiScrollBehavior = scrollFor(selected),
                                agentTitle = agentTitle,
                                agentNavIcon = leading ?: { BackButton(::back) },
                                agentActions = agentActions,
                                courseActions = scheduleActions,
                                courseBottomContent = below,
                                toolsSearchBar = { ZyxfTabHeader(study) },
                                onScan = null,
                                onSettings = { open(AppRoute.Settings) },
                            )
                        },
                        page = { page, insets ->
                            val target = page.target
                            val current = target.route()
                            val tab = page.tab
                            val site = loginSite(current)
                            val scrollBehavior = scrollFor(tab)
                            val top = insets.contentTopPadding
                            val bottom = insets.bottomBarReserve
                            val routeTab = tab?.drawsOwnTopBar == true && target != firstPage
                            val render: @Composable () -> Unit = {
                                CompositionLocalProvider(
                                    LocalViewModelStoreOwner provides (owners[tab?.id] ?: detailOwner),
                                    LocalAuthExpiry provides AuthExpiryHandler { _, _ ->
                                        val expired = when (current) {
                                            AppRoute.Schedule -> AppRoute.Accounts
                                            AppRoute.Inbox -> AppRoute.Lms()
                                            else -> site
                                        }
                                        if (expired != null && session.expire(expired)) {
                                            Host.notify(accountService(expired) + "登录已过期，本次待办仍保留")
                                        }
                                    },
                                    LocalTabRoot provides routeTab,
                                    LocalTabBottomPadding provides if (routeTab && bottom > 0.dp) bottom + 12.dp else 0.dp,
                                ) {
                                    when {
                                        target == profile -> PhoneProfile(
                                            loggedIn, busy, ::open, { login(AppRoute.Accounts) }, { reset() },
                                            scrollBehavior, top, bottom,
                                        )
                                        site != null && current == AppRoute.Accounts -> PhoneAccounts(
                                            site, sessions, busy, login = { login(site) }, logout = { reset() },
                                            onBack = ::back, onSettings = { open(AppRoute.Settings) },
                                            website = { web(sites.getValue(site)) },
                                        )
                                        site != null && site !in sessions -> SiteLoginGate(
                                            title = BottomBarTabs.label(current),
                                            service = accountService(site),
                                            failure = when {
                                                busy -> null
                                                site == AppRoute.Accounts -> "请先在「我的」里登录校园账号"
                                                else -> "请在校方页面完成认证"
                                            },
                                            onBack = if (tab == null) ::back else null,
                                            onRetry = if (site == AppRoute.Accounts) null else { { login(site) } },
                                            buttonLabel = "登录" + accountService(site), waiting = busy,
                                        )
                                        // HomeTopBar collapses from HomeScreen's own scroll state.
                                        // Without a measured MIUIX TopAppBar its nested connection
                                        // has no collapse limit and consumes every upward drag.
                                        current == AppRoute.Main -> HomeScreen(
                                            host = PhoneHome(schedule.takeIf { loggedIn }, announcements, ::external, ::open, { select(tabs.tabs.last()) }, { homeSettings = true }),
                                            extraBottomPadding = bottom, contentTopPadding = top,
                                            contentTopShift = insets.contentTopShift,
                                            topBarSearch = { MobileSearchField(search) },
                                            searching = search.expanded,
                                            searchContent = { inset ->
                                                ServiceSearchContent(
                                                    query = search.query, onQueryChange = { search.query = it },
                                                    topPadding = inset, openable = supported, onRoute = ::open,
                                                    onOpenUrl = ::external,
                                                    accountType = AccountType.UNDERGRADUATE,
                                                    modifier = Modifier.fillMaxSize(),
                                                    onAskAgent = {
                                                        search.expanded = false
                                                        AgentPendingPrompt.set(it, draftOnly = true)
                                                        open(AppRoute.Agent)
                                                    },
                                                )
                                            },
                                            topActions = {
                                                val progress by androidx.compose.animation.core.animateFloatAsState(
                                                    if (search.expanded) 1f else 0f, label = "homeSearch",
                                                )
                                                HomeTopActions(
                                                    onInbox = { open(AppRoute.Inbox) },
                                                    progress = { progress },
                                                    searchButton = { MobileSearchButton(search) },
                                                    searching = search.expanded,
                                                    showInboxBadge = true,
                                                )
                                            },
                                        )
                                        current is AppRoute.NoticeDetail -> NoticeDetailScreen(
                                            current, ::back, ::external, resolveBulletin = announcements::resolve,
                                        )
                                        current == AppRoute.Inbox -> PhoneInbox(lms.takeIf { AppRoute.Lms() in sessions }, ::back, ::open)
                                        current == AppRoute.Schedule -> {
                                            val content: @Composable (androidx.compose.ui.unit.Dp) -> Unit = { inset ->
                                                Box(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
                                                    ScheduleScreen(
                                                        host = schedule, onBack = ::back, onNavigate = ::open,
                                                        contentTopPadding = inset, contentBottomPadding = bottom,
                                                        topAppBarScrollBehavior = scrollBehavior,
                                                        onActionsChange = { scheduleActions = it }, onBottomContentChange = { below = it },
                                                        systemCalendarPanel = { load, dismiss ->
                                                            SystemCalendarPanel(load, dismiss, rememberPicker = { phoneIcsPicker(it) })
                                                        },
                                                    )
                                                }
                                            }
                                            if (tab == null) StandaloneSchedule(scheduleActions, below, scrollBehavior, ::back, content)
                                            else content(top)
                                        }
                                        current == AppRoute.Agent -> StandaloneAgent(
                                            agentTitle, leading, agentActions, scrollBehavior, ::back,
                                        ) { inset ->
                                            AgentScreen(
                                                host = agent, onNavigate = ::open, extraBottomPadding = bottom,
                                                onTitleChange = { agentTitle = it }, scrollBehavior = scrollBehavior,
                                                session = androidx.lifecycle.viewmodel.compose.viewModel(viewModelStoreOwner = agentOwner) { agent.createSession() },
                                                contentTopPadding = inset, onActionsChange = { agentActions = it }, onNavIconChange = { leading = it },
                                            )
                                        }
                                        current == AppRoute.Settings -> SettingsScreen(settings, host, onBack = ::back,
                                            onOpenAccounts = { open(AppRoute.Accounts) })
                                        current == AppRoute.Tips -> TipsScreen(::back, ::open, supported)
                                        current == AppRoute.SchoolCalendar -> SchoolCalendarScreen(
                                            remember { CalendarSource(http, keyValueStore("phone")) }, ::back)
                                        current == AppRoute.JwappScore -> JwappScoreScreen(remember { PhoneScores(http) }, ::back,
                                            onOpenTranscript = { open(AppRoute.Transcript) })
                                        current == AppRoute.CampusCard -> CampusCardScreen(remember { PhoneCard(http) }, ::back)
                                        current is AppRoute.Lms -> CompositionLocalProvider(
                                            com.xjtu.toolbox.lms.LocalLmsRoute provides current,
                                        ) {
                                            LmsScreen(
                                                lms, ::back, onOpenUrl = ::web,
                                                initialCourseId = current.courseId, initialActivityId = current.activityId,
                                            )
                                        }
                                        current == AppRoute.Zyxf && tab != null ->
                                            ZyxfTabContent(study, scrollBehavior, top, bottom)
                                        current == AppRoute.Zyxf -> ZyxfStandalonePage(study, ::back)
                                        current in moreRoutes -> MorePage(current, ::back, ::open)
                                    }
                                }
                            }
                            if (tab == null) key(target) { render() }
                            else savedTabs.SaveableStateProvider(tab.id, render)
                        },
                    )
                }
                if (confirmReset) AccountLogoutDialog(
                    title = "清除原会话后再登录？",
                    summary = "部分服务登录已过期。为避免混用账号，重新登录前需要清除原会话。" + PHONE_LOGOUT_SUMMARY,
                    confirmLabel = "清除会话",
                    onDismiss = { confirmReset = false },
                    onConfirm = { confirmReset = false; reset() },
                )
                HomeSettingsSheet(homeSettings, { homeSettings = false }, showTips = true)
            }
        }
    }
}

@Composable
private fun PhoneHome(
    schedule: PhoneScheduleHost?,
    announcements: PhoneBulletins,
    external: (String) -> Unit,
    open: (AppRoute) -> Unit,
    profile: () -> Unit,
    settings: () -> Unit,
): HomeHost {
    val now = com.xjtu.toolbox.ui.rememberCampusNow()
    val visible = LocalPageVisible.current.value
    // 只读当前教务会话的内存缓存。回到首页时重读，不为首页额外请求教务。
    val term = remember(schedule, visible, now) {
        schedule?.takeIf { it.isLoggedIn }?.let {
            ScheduleCache.readCurrentTermSchedule(it.cache(it.accountId), rememberCourseNames = false)
        }
    }
    val custom = if (schedule != null && term != null) {
        remember(schedule, term.code) {
            schedule.customCourses.observeByTerm(schedule.accountId, term.code)
        }.collectAsState(initial = emptyList()).value
    } else emptyList()
    val next = remember(now, schedule, term, custom) {
        HomeHero.find(
            courses = term?.courses.orEmpty() + custom.map { it.toCourseItem() },
            startOfTerm = term?.start, now = now, route = AppRoute.Schedule,
        ) ?: HomeHero.mobilePlaceholder(
            loggedIn = schedule != null, loaded = true, scheduleMissing = term?.start == null,
        )
    }
    val todayNow = rememberUpdatedState(now.date)
    val weekNow = rememberUpdatedState(HomeHero.weekNumber(term?.start, now.date))
    val nextNow = rememberUpdatedState(next)
    val inboxNow = rememberUpdatedState(rememberMobileInboxSummary(AccountContext.activeAccountId))
    val dial = com.xjtu.toolbox.platform.rememberPhoneDialer()
    val externalNow = rememberUpdatedState(external)
    val openNow = rememberUpdatedState(open)
    val profileNow = rememberUpdatedState(profile)
    val settingsNow = rememberUpdatedState(settings)
    return remember(schedule) { object : MobileHomeHost(
        today = { todayNow.value },
        extraCards = setOf(HomeCard.BULLETIN_BAR),
    ) {
        override val audience = AccountType.UNDERGRADUATE
        override val openableRouteIds = supported
        override val weekNumber get() = weekNow.value
        override val nextUp get() = nextNow.value
        override val inbox get() = inboxNow.value
        override val bulletins get() = announcements.visible
        override fun onBulletinDismiss(bulletin: Bulletin) = announcements.dismiss(bulletin)
        override fun onBulletinTap(bulletin: Bulletin) {
            val url = bulletin.url
            if (url.isNullOrBlank()) onRoute(AppRoute.NoticeDetail.of(bulletin)) else externalNow.value(url)
        }
        override fun onBulletinDetail(bulletin: Bulletin, source: com.xjtu.toolbox.nav.SeamlessCardSource?) =
            onRoute(AppRoute.NoticeDetail.of(bulletin))
        override val hasHomeSettings = true
        override fun onOpenHomeSettings() = settingsNow.value()
        override fun onProfile() = profileNow.value()
        override fun onRoute(route: AppRoute) = openNow.value(route)
        override fun onOpenLink(link: String) {
            when {
                link.startsWith("app:") -> com.xjtu.toolbox.nav.appRouteOf(link.removePrefix("app:"))?.let(::onRoute)
                link.startsWith("agent:") -> {
                    AgentPendingPrompt.set(link.removePrefix("agent:"), draftOnly = true)
                    onRoute(AppRoute.Agent)
                }
                link.startsWith("tel:") -> dial(link.removePrefix("tel:"))
                else -> externalNow.value(link)
            }
        }
    } }
}

private class PhoneSettings(
    private val agent: AgentHost,
    override val onOpenUrl: (String) -> Unit,
    private val refresh: () -> Unit,
) : SettingsHost {
    override val versionText = "$PHONE_VERSION · HarmonyOS"
    override val honoredRows = setOf(SettingsRow.DARK_MODE, SettingsRow.HOME_HERO, SettingsRow.HOME_SETTINGS,
        SettingsRow.HOME_TIPS, SettingsRow.QUICK_ACTIONS, SettingsRow.NAV_STYLE, SettingsRow.DEFAULT_TAB, SettingsRow.BOTTOM_TABS)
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
