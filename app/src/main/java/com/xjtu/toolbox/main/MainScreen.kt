package com.xjtu.toolbox.main

import io.github.dzhz.ui.glass.glassBarSupported
import kotlinx.coroutines.flow.map
import io.github.dzhz.ui.adaptive.isWideLayout
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.FoldingFeature
import androidx.compose.ui.geometry.Rect
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.agent.ProactiveReminderLoop
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.feedback.FeedbackPromptSheet
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.home.HomeTab
import com.xjtu.toolbox.nav.AppPageAsTab
import com.xjtu.toolbox.nav.AppPageDeps
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.rememberScreenCornerPx
import com.xjtu.toolbox.plugin.rememberPluginServices
import com.xjtu.toolbox.profile.ProfileTab
import io.github.dzhz.ui.glass.live.rememberGlassSearchBarState
import com.xjtu.toolbox.officialservices.OfficialServicesQuery
import com.xjtu.toolbox.search.campusDirectories
import com.xjtu.toolbox.webvpn.WebVpnUtil
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.ZyxfTopBarSearch
import com.xjtu.toolbox.zyxf.ZyxfTopBarSortChips
import com.xjtu.toolbox.zyxf.androidZyxfHost
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 主界面在安卓上的接线：五格的内容、扫码、会话预热与刷新。界面本身在公共层的 [MobileMainScreen]。 */
@Composable
internal fun MainScreen(
    router: AppRouter,
    tabs: MainTabState,
    /** 放到底栏上的子页用它画（见 AppPageAsTab）。 */
    pageDeps: AppPageDeps,
    loginState: AppLoginState,
    credentialStore: CredentialStore,
    accountManager: AccountManager,
    isRestoring: Boolean,
    restoreStep: String,
    onWarmupRequest: () -> Unit,
    heroBulletins: List<Bulletin>,
    onHeroBulletinTap: (Bulletin) -> Unit,
    onHeroBulletinDismiss: (Bulletin) -> Unit,
) {
    val demo = pageDeps.demo
    val context = LocalContext.current
    val appearance = AppearanceSettings.get(context)
    val wideNavigationOnRight by appearance.wideNavigationOnRight.collectAsStateWithLifecycle()
    val showQuickActions by appearance.showQuickActions.collectAsStateWithLifecycle()
    val showChannelBanner by appearance.showChannelBanner.collectAsStateWithLifecycle()
    val barIds by appearance.bottomTabs.collectAsStateWithLifecycle()
    // 放上来的功能的图标跟着主题走
    val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
    val bar = remember(barIds, agentEnabled, com.xjtu.toolbox.ui.skin.AppSkins.current) {
        BarTab.barOf(barIds, agentEnabled)
    }

    if (demo == null) {
        MainSessionPrewarm(bar, loginState, agentEnabled)
        MainSessionRefresh(loginState)
    }

    val addedDemo = com.xjtu.toolbox.dev.DemoOptions.added
    val accountCount = remember(loginState.accountId, addedDemo) { accountManager.accountList().size + if (addedDemo) 1 else 0 }

    MobileMainScreen(
        router = router,
        tabs = tabs,
        bar = bar,
        host = pageDeps,
        pages = MobileTabPages(
            home = { frame ->
                HomeTab(
                    loginState,
                    frame,
                    demo = demo,
                    isRestoring = isRestoring,
                    onNavigate = router::open,
                    onBar = router::landsOnBar,
                    onNavigateToProfile = { tabs.select(BottomTab.PROFILE) },
                    onNavigateToCourses = { router.selectTab(BottomTab.COURSES) },
                    showQuickActions = showQuickActions,
                    showChannelBadge = showChannelBanner,
                    bulletins = heroBulletins,
                    onBulletinTap = onHeroBulletinTap,
                    onBulletinDismiss = onHeroBulletinDismiss,
                )
            },
            agent = { frame, header -> AndroidAgentScreen(loginState, router::open, frame, header, demo) },
            schedule = { frame, header -> CoursesTab(loginState, demo, router::open, frame, header) },
            study = rememberStudyTab(demo != null) { router.open(AppRoute.DownloadManager(focusFileUri = it)) },
            profile = { frame ->
                ProfileTab(
                    loginState,
                    credentialStore,
                    accountManager,
                    onNavigate = router::open,
                    demo = demo?.student,
                    scrollBehavior = frame.scrollBehavior,
                    extraBottomPadding = frame.bottomPadding,
                    onWarmupRequest = onWarmupRequest,
                    contentTopPadding = frame.topPadding,
                )
            },
            route = { route, onBack -> AppPageAsTab(route, pageDeps, onBack) },
        ),
        searchHost = MobileSearchHost(
            accountType = if (demo != null) AccountType.UNDERGRADUATE else loginState.accountType,
            extraServices = { rememberPluginServices() },
            directories = remember(loginState.accountId, demo) {
                val cache = if (demo == null) DataCache(context, loginState.accountId.ifBlank { null }) else null
                campusDirectories(cache, cache?.let { { it.getStale(OfficialServicesQuery.CACHE_KEY) } })
            },
            openWithWebVpn = { pageDeps.onOpenWithWebVpn(WebVpnUtil.toVpnUrl(it)) },
        ),
        isLoggedIn = demo != null || loginState.isLoggedIn,
        accountCount = accountCount,
        // 界面风格：玻璃（默认）或经典；经典下所有玻璃效果一起关掉，兼作性能模式
        glassStyle = glassBarSupported,
        sideOnRight = wideNavigationOnRight,
        fold = if (isWideLayout()) rememberSeparatingFold() else null,
        screenCornerPx = rememberScreenCornerPx(),
        isRestoring = isRestoring,
        restoreStep = restoreStep,
        canExit = true,
        // 反馈邀请与「密码可能已变更」
        sheets = {
            if (demo == null) {
                FeedbackPromptSheet(
                    source = com.xjtu.toolbox.feedback.AppFeedbackSource,
                    versionCode = com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                    versionName = com.xjtu.toolbox.BuildConfig.VERSION_NAME,
                )
                WindowPasswordInvalidatedDialog(loginState, AppWindow.MAIN, onUpdatePassword = { router.open(AppRoute.Settings) })
            }
        },
    )
}

/** 学辅那一格：搜索在主顶栏里，ViewModel 提到主界面这一层和页面共用；第一次上屏才发请求（见 ensureStarted）。 */
@Composable
private fun rememberStudyTab(demo: Boolean, onLocateDownload: (String) -> Unit): StudyTab {
    val context = LocalContext.current
    val vm: ZyxfBrowseViewModel = viewModel(key = "zyxf-$demo") { ZyxfBrowseViewModel(androidZyxfHost(context, demo)) }
    val searchState = rememberGlassSearchBarState(expanded = true)
    // 在宿主层读：顶栏是子组合，这样排序胶囊不会拿到旧的选中态
    val searching = vm.searching
    return StudyTab(
        searchBar = { collapsed ->
            Column {
                ZyxfTopBarSearch(vm = vm, searchState = searchState, shadowProgress = collapsed)
                // 检索中排序让位给结果
                if (!searching) ZyxfTopBarSortChips(sort = vm.sort, desc = vm.desc, onPick = vm::pickSort)
            }
        },
        canScroll = { vm.entries.isNotEmpty() },
        page = { frame ->
            ZyxfBrowseScreen(
                vm = vm,
                contentPadding = PaddingValues(bottom = frame.bottomPadding),
                scrollBehavior = frame.scrollBehavior,
                contentTopPadding = frame.topPadding,
                searchInTopBar = true,
                onLocateDownload = onLocateDownload,
            )
        },
    )
}

@Composable
private fun MainSessionPrewarm(bar: List<BarTab>, loginState: AppLoginState, agentEnabled: Boolean) {
    // 小岱配置的密钥那一半在加密存储里，第一次打开要向 keystore 取密钥（几十毫秒的跨进程调用）。
    // 账号一定就在后台先打开，进小岱页时直接命中进程级缓存（见 SecurePrefs），不卡切页那一帧
    if (agentEnabled) LaunchedEffect(loginState.accountId) {
        withContext(Dispatchers.IO) { runCatching { com.xjtu.toolbox.agent.AgentConfigStore().load() } }
    }
    // 底栏上要登站点的子页（校园卡等）：后台静默续上会话（只续已有统一认证票据的，不弹登录、不输密码）。
    // 后台预组合到这一格时 TabLoginGate 就直接放行，切过来是现成的页面，而不是先转圈等登录
    val barSites = remember(bar) { bar.mapNotNull { it.route?.loginType?.siteKey() }.distinct() }
    LaunchedEffect(barSites, loginState.accountId) {
        if (barSites.isEmpty()) return@LaunchedEffect
        // 恢复身份时 accountId 先于凭据和 manager 写入，这两样不可观察：短轮询等它们到位，最多 10 秒
        repeat(34) {
            val manager = loginState.sessionManager
            if (manager != null && loginState.hasCredentials) {
                com.xjtu.toolbox.dev.DemoOptions.normalOperation { manager.warmUp(barSites) }
                return@LaunchedEffect
            }
            kotlinx.coroutines.delay(300)
        }
    }
}

@Composable
private fun MainSessionRefresh(loginState: AppLoginState) {
    val context = LocalContext.current
    // 首页数据拉取挂在这里而不是 HomeTab：tab 懒加载，默认启动 tab 不是首页时也要拉
    // 校园卡余额变更只让界面重读缓存，避免打断正在拉取的其他首页数据源。
    LaunchedEffect(loginState.accountId, loginState.isLoggedIn) {
        launch { refreshHomeStats(context, loginState) }
        if (loginState.accountId.isEmpty()) return@LaunchedEffect
        // 校内外判定和刷新并行：跟随全局模式的站点在 SessionManager 里等判定落定，直连站点（教务等）不必等
        launch { runCatching { loginState.ensureCampusDetected() } }
        // 装新包会清掉课表缓存：首页「下一项安排」、考试倒计时要靠它，不等用户进日程页
        val manager = loginState.sessionManager
        if (manager != null) withContext(Dispatchers.IO) {
            val cache = com.xjtu.toolbox.data.DataCache(context)
            if (com.xjtu.toolbox.schedule.ScheduleCache.isComplete(cache)) return@withContext
            try {
                com.xjtu.toolbox.dev.DemoOptions.normalOperation {
                    val site = manager.ensureSite(com.xjtu.toolbox.auth.LoginType.JWXT, silent = true)
                    com.xjtu.toolbox.schedule.ScheduleSourceRouter.ensureCached(
                        cache, com.xjtu.toolbox.schedule.JwxtScheduleApi(site), manager,
                        studentId = loginState.activeUsername,
                    )
                    com.xjtu.toolbox.auth.checkSessionGuard()
                    HomeSignals.scheduleVersion++
                    com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false)
                    com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
                    com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(context)
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainScreen", "补课表缓存失败", e) // l10n-ignore
            }
        }
    }
    // 切回前台也跑一轮：各源按 TTL 决定拉不拉，图书馆签到这类有时效的状态不会停在上次打开时。
    // 和上面撞车时 refreshDue 自己会跳过后到的那次
    val resumeScope = rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestForegroundRefresh(context)
        // 可能刚从系统设置里打开通知权限或渠道回来
        com.xjtu.toolbox.notification.TimedReminderAlarms.requestSync(context)
        com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false)
        resumeScope.launch {
            launch { runCatching { loginState.ensureCampusDetected() } }
            refreshHomeStats(context, loginState)
        }
    }

    // 首页下拉（#950）、从某页回到首页（#951）：一条一条按顺序处理
    com.xjtu.toolbox.home.ConsumeHomeRefresh(
        requests = HomeSignals.refreshes,
        onError = { android.util.Log.w("MainScreen", "首页刷新失败", it) }, // l10n-ignore
    ) { req ->
        // 不清那张卡的时间戳：失败退避要留着，提前取不取由刷新器按会话状态定
        refreshHomeStats(context, loginState, force = req.force, focus = req.from)
    }

    ProactiveReminderLoop(
        source = remember(context) { com.xjtu.toolbox.agent.AndroidProactiveSource(context.applicationContext) },
        account = loginState.accountId to loginState.isLoggedIn,
    )
}

private suspend fun refreshHomeStats(
    context: android.content.Context,
    loginState: AppLoginState,
    force: Boolean = false,
    focus: com.xjtu.toolbox.nav.AppRoute? = null,
) {
    com.xjtu.toolbox.dev.DemoOptions.normalOperation {
        HomeStats.refreshDue(context, loginState.sessionManager, loginState.accountType, force = force, focus = focus)
        com.xjtu.toolbox.auth.checkSessionGuard()
        HomeSignals.bumpStatsVersion()
    }
}

/** 会话层的「密码可能已变更」熔断：一亮就把弹窗状态置上（弹在哪个窗口由 [WindowPasswordInvalidatedDialog] 决定）。 */
@Composable
internal fun WatchPasswordInvalidated(loginState: AppLoginState) {
    // 会话层一熔断（且已登录）就弹一次；还没登录时是登录页输错，登录页自己会报。
    // 熔断是 StateFlow，新挂上的收集者一上来就拿到 true：只认「熔断新亮起」这一下（按会话记），
    // 不然点了「稍后」之后，每开一个独立窗口它都会再弹一遍
    val manager = loginState.sessionManager
    LaunchedEffect(manager) {
        manager ?: return@LaunchedEffect
        manager.passwordInvalidated.collect { latched ->
            if (loginState.notePasswordLatch(manager, latched) && loginState.isLoggedIn) {
                loginState.passwordInvalidatedDialogVisible = true
            }
        }
    }
}

/** 「密码可能已变更」：熔断状态是进程里同一份，主界面和一镜到底的独立页各挂一个，只在前台那个窗口里弹。 */
@Composable
internal fun WindowPasswordInvalidatedDialog(loginState: AppLoginState, window: String, onUpdatePassword: () -> Unit) {
    WatchPasswordInvalidated(loginState)
    if (!loginState.passwordInvalidatedDialogVisible || !AppWindows.isActive(window)) return
    PasswordInvalidatedDialog(
        siteName = loginState.passwordInvalidatedSiteName,
        onDismiss = { loginState.passwordInvalidatedDialogVisible = false },
        onUpdatePassword = onUpdatePassword,
    )
}

/** 把屏幕隔开或挡住一条的折痕、铰链，窗口坐标；没有时为 null。 */
@Composable
private fun rememberSeparatingFold(): Rect? {
    val activity = LocalActivity.current ?: return null
    val folds = remember(activity) {
        WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity).map { info ->
            info.displayFeatures.filterIsInstance<FoldingFeature>()
                .firstOrNull { it.isSeparating || it.occlusionType == FoldingFeature.OcclusionType.FULL }
                ?.bounds?.let { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) }
        }
    }
    return folds.collectAsStateWithLifecycle(initialValue = null).value
}
