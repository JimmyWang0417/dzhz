package com.xjtu.toolbox.main

import androidx.lifecycle.repeatOnLifecycle
import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.runtime.Stable
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.shape.CircleShape
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.nav.rememberZoomOrigin
import com.xjtu.toolbox.ui.overlay.CoverWhile
import com.xjtu.toolbox.ui.overlay.OpenDrawers
import com.xjtu.toolbox.ui.overlay.anchorCompanion
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.clickable
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.account.AccountManager
import com.xjtu.toolbox.agent.AgentOverlays
import com.xjtu.toolbox.agent.AgentInsightEngine
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.AndroidAgentHost
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveBubbleView
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.bulletin.Bulletin
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.data.AppearanceSettings
import com.xjtu.toolbox.data.CredentialStore
import com.xjtu.toolbox.feedback.FeedbackPromptSheet
import com.xjtu.toolbox.home.GlobalSearchBody
import com.xjtu.toolbox.home.HomeSignals
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.home.HomeStatsRefresher
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.home.HomeTab
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.library.LibraryQrArea
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.plugin.rememberPluginServices
import com.xjtu.toolbox.nav.AppPageAsTab
import com.xjtu.toolbox.nav.AppPageDeps
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.inbox.InboxBell
import com.xjtu.toolbox.profile.ProfileTab
import com.xjtu.toolbox.qrlogin.QrLoginScreen
import com.xjtu.toolbox.schedule.ScheduleDiff
import com.xjtu.toolbox.schedule.cachedNextExam
import com.xjtu.toolbox.schedule.scheduleDiffStore
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.ShellAccountBadge
import com.xjtu.toolbox.shell.ShellHandles
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.LocalCouiGlassBarBackdrop
import com.xjtu.toolbox.ui.glass.LocalGlassHostTransform
import com.xjtu.toolbox.ui.glass.ProvideGlassHostTransform
import com.xjtu.toolbox.ui.glass.coui.CouiCollapsingAppBarState
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarButtonDefaults
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarSearchState
import com.xjtu.toolbox.ui.glass.coui.CouiToolbarStyle
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarDefaults
import com.xjtu.toolbox.ui.glass.coui.LocalCouiContentColor
import com.xjtu.toolbox.ui.glass.coui.TopAppBarSearch
import com.xjtu.toolbox.ui.glass.coui.TopAppBarSearchButton
import com.xjtu.toolbox.ui.glass.coui.rememberCouiCollapsingAppBarState
import com.xjtu.toolbox.ui.glass.coui.rememberCouiSearchBarState
import com.xjtu.toolbox.ui.glass.coui.rememberCouiTopAppBarSearchState
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import com.xjtu.toolbox.ui.glass.LocalCouiPageBackdrop
import com.xjtu.toolbox.ui.glass.LocalOnGlassBar
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.isWideLayout
import com.xjtu.toolbox.ui.rememberHaptics
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.androidZyxfHost
import com.xjtu.toolbox.zyxf.ZyxfTopBarSearch
import com.xjtu.toolbox.zyxf.ZyxfTopBarSortChips
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.time.Duration
import java.time.LocalDateTime

/** 主界面（返回栈栈底）：底栏 / 宽屏侧栏 + 用户选的那几格（见 BottomBarTabs）。 */
@Composable
internal fun MainScreen(
    router: AppRouter,
    tabs: MainTabState,
    onQrLoginOverlayChanged: (Boolean) -> Unit,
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
    // 顶栏扫一扫也是「从这一块打开某页」的起点：能走一镜到底就走系统转场，否则从圆钮长出整屏浮层。
    val seamlessOpener = remember(loginState, router) {
        com.xjtu.toolbox.sharedview.SeamlessOpener(context, loginState, router::landsOnBar)
    }
    val density = LocalDensity.current
    val appearance = AppearanceSettings.get(context)
    val navBarStyle by appearance.navBarStyle.collectAsStateWithLifecycle()
    val showQuickActions by appearance.showQuickActions.collectAsStateWithLifecycle()
    val showChannelBanner by appearance.showChannelBanner.collectAsStateWithLifecycle()
    val barIds by appearance.bottomTabs.collectAsStateWithLifecycle()
    // 放上来的功能的图标跟着主题走
    val bar = remember(barIds, com.xjtu.toolbox.ui.skin.AppSkins.current) { BarTab.barOf(barIds) }
    val shellTabs = remember(bar) { androidShellTabs(bar) }
    val pidaiInBar = bar.any { it.core == BottomTab.PIDAI }
    LaunchedEffect(bar) { tabs.bar = bar }

    if (demo == null) MainAgentInsights(loginState, router)

    // 选中格一律在用到它的地方现读（导航状态、回调、气泡与浮层插槽），不在这一层读：
    // 这一层一重组，这里定义的每个插槽都会失效，常驻的几页连同顶栏全部重跑一遍。
    val selectedBarTab: () -> BarTab = { bar.selectedOf(tabs.selectedId) }
    /** 选中的原生格；选中的是放上来的子页时为 null。 */
    val selectedTab: () -> BottomTab? = { selectedBarTab().core }
    if (demo == null) MainSessionPrewarm(bar, loginState)
    // 刚把当前这格移出底栏时回首页（画面先按首页画，状态随后跟上）
    LaunchedEffect(bar) {
        snapshotFlow { bar.selectedOf(tabs.selectedId).id }.collect { tabs.selectedId = it }
    }
    // 学辅的搜索在顶栏里，ViewModel 提到这一层和页面共用；第一次上屏才发请求（见 ensureStarted）
    val zyxfVm: ZyxfBrowseViewModel? = viewModel(key = "zyxf-${demo != null}") { ZyxfBrowseViewModel(androidZyxfHost(context, demo != null)) }
    val zyxfSearchState = rememberCouiSearchBarState(expanded = true)
    // 在宿主层读：顶栏是子组合，这样排序胶囊不会拿到旧的选中态
    val zyxfSearching = zyxfVm?.searching == true
    val navAccountCount = remember(loginState.accountId, com.xjtu.toolbox.dev.DemoOptions.added) { accountManager.accountList().size + if (com.xjtu.toolbox.dev.DemoOptions.added) 1 else 0 }
    val lastBackPressTime = remember { mutableLongStateOf(0L) }
    val qr = remember { QrReveal() }
    val search = rememberHomeSearch()
    val homeSearchContent: @Composable () -> Unit = {
        MainHomeSearchBar(search.state, search.style, search.query, { search.query = it },
            search.expanded, { search.keyboard?.hide() }, search::cancel)
    }
    val homeSearchBody: @Composable (Dp) -> Unit = { top -> HomeSearchResults(top, search, router, pageDeps, loginState) }
    // 只在首页自己在最上面时拦返回：搜索页留在下面时，返回归上面那一页
    BackHandler(enabled = search.expanded && com.xjtu.toolbox.ui.components.LocalPageVisible.current.value) { search.cancel() }
    LaunchedEffect(bar) {
        snapshotFlow { selectedTab() }.collect { if (it != BottomTab.HOME) search.expanded = false }
    }

    // ── 各 Tab 独立的滚动折叠状态 ──
    // 主 tab 的大字顶栏是 COUI 原版 LargeTopAppBar，折叠状态就是 COUI 的
    // CouiCollapsingAppBarState（弹簧、吸附、反向展开全在原厂代码里）。
    val coursesScrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 学辅和日程/我的共用同一个大标题顶栏，折叠状态由这里持有（搜索框的阴影进度要读它），
    // 行为照样走统一的位置上报。列表为空时松手要把标题放回来，否则只剩一块收起的顶栏。
    val toolsAppBarState = rememberCouiCollapsingAppBarState(canScroll = { zyxfVm?.entries?.isNotEmpty() == true })
    val toolsScrollBehavior = rememberCouiTopAppBarScrollBehavior(toolsAppBarState)
    val profileScrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val agentScrollBehavior = rememberCouiTopAppBarScrollBehavior()

    val isWide = isWideLayout()

    // 界面风格：玻璃（默认）或经典；经典下所有玻璃效果一起关掉，兼作性能模式
    val glassStyle = navBarStyle == CredentialStore.NAV_STYLE_FLOATING

    // COURSES / PIDAI tab 的标题与顶栏按钮，由各自的页面反向送上来
    val headers = remember { HeaderSlots() }
    val agentOverlays = remember { AgentOverlays() }

    if (demo == null) MainSessionRefresh(loginState)

    // 小岱球的大半屏和语音是全局一份（子页悬浮球也用，见 PidaiStage）；切 tab 时收起大半屏
    val pidaiStage = LocalPidaiStage.current
    LaunchedEffect(Unit) { snapshotFlow { tabs.selectedId }.collect { pidaiStage.hover = false } }

    // 在小岱页（大半屏也算）、或任意半屏抽屉盖着底栏时不自动冒泡（会遮输入框 / 被抽屉盖住看不见）。
    // 只拦「还没冒出来的」主动提醒；已经冒出来的剪贴板气泡由 ClipboardLinkWatcher 在抽屉开着时换成底部消息条。
    LaunchedEffect(bar) {
        snapshotFlow {
            selectedTab() == BottomTab.PIDAI || pidaiStage.hover || OpenDrawers.anyOpen
        }.collect { ProactiveBubbleHost.autoSuppressed = it }
    }

    // 只有手动点 tab 才震动，程序切 tab 不震
    val haptics = rememberHaptics()

    val pidai = rememberPidaiActions(router, tabs, bar, selectedBarTab, pidaiStage, haptics, demo != null)
    val onSelectTab = pidai.onSelectTab

    val titleSwipeStep = rememberTitleSwipeStep(bar, selectedBarTab().id, onSelectTab)

    // 小岱那一格的自绘（会动的机器人 + 气泡的锚点）；小岱不在栏上时锚点作废
    var pidaiAnchor by remember { mutableStateOf<Rect?>(null) }
    val tabArt = remember(shellTabs) {
        AndroidShellTabArt(
            tabs = shellTabs,
            pidai = PIDAI_TAB,
            onPidaiBoundsChange = { pidaiAnchor = it },
        )
    }

    val isLoggedIn = demo != null || loginState.isLoggedIn
    val navState = remember(shellTabs, onSelectTab, navAccountCount, isLoggedIn) {
        ShellNavState(
            tabs = shellTabs,
            // 当前页 = 选中的那一格指向的那一页（每格与一屏一一对应，见 BarTab.shellTab）
            targetOf = { selectedBarTab().shellTab().target },
            onSelect = onSelectTab,
            accountBadge = ShellAccountBadge.of(navAccountCount, isLoggedIn),
            returningOf = { tabs.returning },
        )
    }

    // 新气泡出现时轻震一下
    // 在副作用里读：气泡一出一收（切 tab 也会收）不该让这一层跟着重组
    LaunchedEffect(Unit) {
        snapshotFlow { ProactiveBubbleHost.message?.id }.collect { if (demo == null && it != null) haptics.lowTick() }
    }

    // 小岱提醒气泡，底栏版和侧栏版共用这一份，各自只管定位。玻璃采样层从共享壳手里拿
    // （见 `ShellHandles` 与 `LocalCouiGlassBarBackdrop`）：COUI 面板采的就是页面内容那层。
    val bubbleView: @Composable (ShellHandles, ProactiveMessage, Dp, TransformOrigin) -> Unit =
        { handles, msg, maxWidth, pivot -> MainProactiveBubble(handles, msg, maxWidth, pivot, router) }

    // 宽屏气泡定位用：侧栏小岱的根坐标，减去覆盖层自己的根坐标（转场平移时两者会不同）
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    // 学辅 tab 顶栏里的搜索槽。搜索框和排序胶囊绑在一起，都在 COUI 顶栏表面里；
    // 上滑后标题收起，搜索 + 排序一起悬浮在页面顶部。检索中排序让位给结果。
    val toolsSearchBar: @Composable () -> Unit = tools@{
        if (zyxfVm == null) return@tools
        Column {
            ZyxfTopBarSearch(
                vm = zyxfVm,
                searchState = zyxfSearchState,
                shadowProgress = toolsAppBarState.collapsedFraction,
            )
            if (!zyxfSearching) {
                ZyxfTopBarSortChips(
                    sort = zyxfVm.sort,
                    desc = zyxfVm.desc,
                    onPick = zyxfVm::pickSort,
                )
            }
        }
    }

    // 标题上左右滑切模块这一档只在这几格之间成立，宿主把「怎么走」交给它们（见 LocalTitleSwipeStep）
    CompositionLocalProvider(com.xjtu.toolbox.ui.components.LocalTitleSwipeStep provides titleSwipeStep) {
    AppShell(
        nav = navState,
        rootModifier = Modifier
            .onGloballyPositioned { overlayOrigin = it.positionInRoot() },
        glassStyle = glassStyle,
        // 系统导航条那一格：玻璃底栏的空隙与浮空占位都按它算（见 ShellLayout）
        bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        // 窗口 chrome 是各端自己的事：宽屏时起始侧 inset 已被侧栏吃掉，手机则把内容铺到屏幕底边
        contentWindowInsets = if (isWide) {
            WindowInsets.systemBars.union(
                WindowInsets.displayCutout.exclude(WindowInsets.displayCutout.only(WindowInsetsSides.Start)),
            )
        } else {
            // 手机：内容铺到屏幕底边，从小白条和玻璃底栏下面滚过；末尾净空由各 tab 自己补
            WindowInsets.systemBars
                .union(WindowInsets.displayCutout)
                .only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        },
        tabArt = tabArt,
        // 小岱：站在底栏上沿靠右，宽屏放在侧栏最底下（#557）
        barAccessory = { form ->
            // 搜索打开时收起
            val shown = androidx.compose.animation.core.animateFloatAsState(if (search.expanded) 0f else 1f, label = "orbShown")
            com.xjtu.toolbox.agent.PidaiOrb(
                modifier = if (search.expanded) Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial).changes.forEach { it.consume() } }
                } else Modifier,
                shown = { shown.value },
                // 子页上的悬浮球接手时由锚点把这颗整颗藏起（同一帧硬切，见 PidaiStageHost）
                anchor = pidaiStage.barAnchor,
                form = form,
                motion = pidaiStage.barMotion,
                strolls = form != com.xjtu.toolbox.shell.ShellBarAccessoryForm.RAIL && !search.expanded && !pidaiStage.hover,
                voice = pidaiStage.voice,
                onTap = pidai.onTap,
                onHoldStart = pidai.onHoldStart,
                onHoldEnd = pidaiStage::holdEnd,
                onBoundsChange = { pidaiAnchor = it },
            )
        },
        barAnchor = pidaiStage.dockAnchor,
        topBar = { shellTab, handles ->
            // 顶栏留在这一端：它有 Android 的扫一扫图标（`R.drawable.ic_scan`）与每格自己的表头槽位。
            // 每页一份，按这一页自己的格子画，不看当前选中项
            val barTab = shellTab?.id?.let(BottomTab::of)
            MainTopBar(
                selectedTab = barTab,
                glassStyle = glassStyle,
                couiScrollBehavior = when (barTab) {
                    BottomTab.PIDAI -> agentScrollBehavior
                    BottomTab.COURSES -> coursesScrollBehavior
                    BottomTab.TOOLS -> toolsScrollBehavior
                    BottomTab.PROFILE -> profileScrollBehavior
                    else -> null
                },
                agentTitle = headers.agentTitle,
                agentNavIcon = headers.agentNavIcon,
                agentActions = headers.agentActions,
                courseActions = headers.courseActions,
                courseBottomContent = headers.courseBottomContent,
                toolsSearchBar = toolsSearchBar,
                onScan = { source -> openQrScan(source, router, qr, seamlessOpener, density) },
                onSettings = { router.open(AppRoute.Settings) },
            )
        },
        barBubble = { handles ->
            val msg = if (demo == null) ProactiveBubbleHost.message else null
            if (msg != null && selectedTab() != BottomTab.PIDAI) {
                val screenWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
                // 气泡对准小岱球（它常驻在底栏右边），从球那一点吐出来
                BarBubbleSlot(anchorX = (pidaiStage.barAnchor.boundsInWindow ?: pidaiAnchor)?.center?.x) { pivot ->
                    bubbleView(handles, msg, (screenWidth - 32.dp).coerceAtLeast(200.dp), pivot)
                }
            }
        },
        // 宽屏侧栏小岱旁的气泡（侧栏内部会裁掉溢出内容，所以做成并列的覆盖层）
        railOverlay = { handles ->
            if (demo == null) RailProactiveBubble(
                anchor = { pidaiAnchor },
                overlayOrigin = { overlayOrigin },
                bubbleView = { msg, maxWidth -> bubbleView(handles, msg, maxWidth, TransformOrigin(0.5f, 1f)) },
            )
        },
        // 搜索、扫一扫是盖满整屏的浮层：共享壳把它们放在最外层，不放进 Scaffold 的内容区
        overlays = { handles ->
            // 小岱的历史对话侧栏和设置页：盖住顶栏和底栏
            if (selectedTab() == BottomTab.PIDAI) agentOverlays.Content()
            QrLoginReveal(qr, accountManager, router, onQrLoginOverlayChanged)
        },
        // 壳级弹层：反馈邀请与「密码可能已变更」
        sheets = {
            if (demo == null) FeedbackPromptSheet(
                source = com.xjtu.toolbox.feedback.AppFeedbackSource,
                versionCode = com.xjtu.toolbox.BuildConfig.VERSION_CODE,
                versionName = com.xjtu.toolbox.BuildConfig.VERSION_NAME,
            )
            if (demo == null) PasswordInvalidatedDialog(loginState, AppWindow.MAIN, onUpdatePassword = { router.open(AppRoute.Settings) })
        },
        onBack = { onMainBack(qr, search, tabs, bar, selectedTab, context, lastBackPressTime) },
        restoring = isRestoring,
        restoreStep = restoreStep,
        page = { shellPage, insets ->
            androidx.compose.runtime.SideEffect { BriefMessageDock.clearance = insets.messageClearance }
            Box(Modifier.fillMaxSize().graphicsLayer {
                // 扫一扫覆盖层放大时，底下的页面慢慢往后退（搜索页只做淡入，不后退）
                val reveal = qr.progress.value
                val s = androidx.compose.ui.util.lerp(1f, com.xjtu.toolbox.nav.ButtonZoom.RECEDE_SCALE, reveal)
                scaleX = s
                scaleY = s
            }.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(androidx.compose.ui.input.pointer.PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) ProactiveBubbleHost.clear()
                    }
                }
            }) {
                // 原生五格各一个分支（判据是格 id：BottomTab 是存盘与启动意图按它认的那个名字），
                // 其余是用户放上来的子页（`else`）。`shellPage.tab` 在 Android 上不会为 null
                when (shellPage.tab?.id) {
                    BottomTab.HOME.name -> HomeTab(
                        loginState,
                        demo = demo,
                        isRestoring = isRestoring,
                        onNavigate = router::open,
                        onBar = router::landsOnBar,
                        onNavigateToProfile = { tabs.select(BottomTab.PROFILE) },
                        onNavigateToCourses = { router.selectTab(BottomTab.COURSES) },
                        // 首页不要顶栏，也就没有大标题的展开折叠
                        scrollBehavior = null,
                        extraBottomPadding = insets.bottomBarReserve,
                        showQuickActions = showQuickActions,
                        showChannelBadge = showChannelBanner,
                        bulletins = heroBulletins,
                        onBulletinTap = onHeroBulletinTap,
                        onBulletinDismiss = onHeroBulletinDismiss,
                        contentTopPadding = insets.contentTopPadding,
                        contentTopShift = insets.contentTopShift,
                        topBarSearch = homeSearchContent,
                        searching = search.expanded,
                        searchContent = homeSearchBody,
                        topActions = {
                            HomeTopActions(
                                onInbox = { source -> openMainInbox(router, source) },
                                // 搜索钮展开时，右侧铃铛按同一进度渐小、渐淡让位；
                                // 收起时反过来长回来。
                                searchState = search.state,
                                searchStyle = search.style,
                                onSearchExpand = search::open,
                                searching = search.expanded,
                                showInboxBadge = demo == null,
                            )
                        },
                    )

                    BottomTab.PIDAI.name -> AndroidAgentScreen(
                        demo = demo,
                        loginState = loginState,
                        onNavigate = router::open,
                        // 输入栏钉在底边，要让开浮在上面的底栏
                        extraBottomPadding = insets.bottomBarReserve,
                        contentTopPadding = insets.contentTopPadding,
                        scrollBehavior = agentScrollBehavior,
                        onTitleChange = { headers.agentTitle = it },
                        onActionsChange = { headers.agentActions = it },
                        onNavIconChange = { headers.agentNavIcon = it },
                        overlays = agentOverlays,
                    )

                    BottomTab.COURSES.name -> CoursesTab(
                        loginState = loginState,
                        demo = demo,
                        onNavigate = router::open,
                        scrollBehavior = coursesScrollBehavior,
                        extraBottomPadding = insets.bottomBarReserve,
                        contentTopPadding = insets.contentTopPadding,
                        onActionsChange = { headers.courseActions = it },
                        onBottomContentChange = { headers.courseBottomContent = it },
                    )

                    BottomTab.TOOLS.name -> if (zyxfVm != null) ZyxfBrowseScreen(
                        vm = zyxfVm,
                        contentPadding = PaddingValues(bottom = insets.bottomBarReserve),
                        scrollBehavior = toolsScrollBehavior,
                        contentTopPadding = insets.contentTopPadding,
                        searchInTopBar = true,
                        onLocateDownload = { router.open(AppRoute.DownloadManager(focusFileUri = it)) },
                    )

                    BottomTab.PROFILE.name -> ProfileTab(
                        loginState,
                        credentialStore,
                        accountManager,
                        onNavigate = router::open,
                        demo = demo?.student,
                        scrollBehavior = profileScrollBehavior,
                        extraBottomPadding = insets.bottomBarReserve,
                        onWarmupRequest = onWarmupRequest,
                        contentTopPadding = insets.contentTopPadding,
                    )

                    else -> bar.firstOrNull { it.id == shellPage.tab?.id && (demo == null || isDemoTabAvailable(it)) }?.route?.let { route ->
                        RouteTabPage(route, insets, loginState, demo = demo != null) {
                            AppPageAsTab(route, pageDeps, onBack = { tabs.select(BottomTab.HOME) })
                        }
                    }
                }
            }
        },
    )
    }
}

/** 扫一扫覆盖层：是否显示、从哪颗圆钮长出来（null = 直接淡入）、展开进度（底下的页面跟着往后退）。 */
private class QrReveal {
    var show by mutableStateOf(false)
    var source by mutableStateOf<ZoomOrigin?>(null)
    val progress = androidx.compose.animation.core.Animatable(0f)
}

/** 各 tab 把自己的标题与顶栏按钮反向送给顶栏：PIDAI 的标题与按钮、COURSES 的副标题与表头槽位。 */
private class HeaderSlots {
    var agentTitle by mutableStateOf("")
    var agentActions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
    var agentNavIcon by mutableStateOf<(@Composable () -> Unit)?>(null)
    var courseActions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
    var courseBottomContent by mutableStateOf<(@Composable () -> Unit)?>(null)
}

/** 首页搜索：顶栏是 COUI 搜索组件这一层，下面是搜索结果内容层，两者分开。 */
private class HomeSearch(
    expandedState: androidx.compose.runtime.MutableState<Boolean>,
    queryState: androidx.compose.runtime.MutableState<String>,
    cancelledState: androidx.compose.runtime.MutableState<Boolean>,
    val state: CouiTopAppBarSearchState,
    val style: CouiToolbarStyle,
    val keyboard: androidx.compose.ui.platform.SoftwareKeyboardController?,
) {
    var expanded by expandedState
    var query by queryState

    private var cancelled by cancelledState

    /** 上次是主动取消的就从空白开始；点结果切去底栏那一格再回来，输入还在。 */
    fun open() {
        if (cancelled) query = ""
        cancelled = false
        expanded = true
    }

    /** 点「取消」或按返回：放弃这次搜索。输入留到下次打开再清，结果层淡出那一下还看得见，这时清会闪一下默认页。 */
    fun cancel() {
        cancelled = true
        expanded = false
    }
}

@Composable
private fun rememberHomeSearch(): HomeSearch {
    val expandedState = rememberSaveable { mutableStateOf(false) }
    val queryState = rememberSaveable { mutableStateOf("") }
    val cancelledState = rememberSaveable { mutableStateOf(false) }
    return HomeSearch(
        expandedState,
        queryState,
        cancelledState,
        rememberCouiTopAppBarSearchState(expandedState.value),
        CouiTopAppBarButtonDefaults.style(dark = LocalIsDarkTheme.current, search = true),
        LocalSoftwareKeyboardController.current,
    )
}

@Composable
private fun HomeSearchResults(top: Dp, search: HomeSearch, router: AppRouter, pageDeps: AppPageDeps, loginState: AppLoginState) {
    GlobalSearchBody(
        topPadding = top,
        query = search.query,
        onQueryChange = { search.query = it },
        accountType = if (pageDeps.demo != null) com.xjtu.toolbox.auth.AccountType.UNDERGRADUATE else loginState.accountType,
        extraServices = rememberPluginServices(),
        // 跳进子页面时搜索页原样留着：先关搜索的话，底栏和小岱球会在新页面盖上来之前闪出来；
        // 返回时也正好回到搜索结果
        onNavigate = { route ->
            search.keyboard?.hide()
            router.open(route)
        },
        onAskAgent = { prompt ->
            search.expanded = false
            if (router.canOpen(AppRoute.Agent)) {
                AgentPendingPrompt.set(prompt)
                router.selectTab(BottomTab.PIDAI)
            }
        },
        onOpenUrl = { url ->
            search.keyboard?.hide()
            router.open(AppRoute.Browser(url))
        },
        onOpenWithWebVpn = { vpnUrl ->
            search.keyboard?.hide()
            pageDeps.onOpenWithWebVpn(vpnUrl)
        },
        modifier = Modifier.fillMaxSize(),
    )
}

/** 小岱球的点按 / 长按，以及共享壳点某一格的统一回调。 */
private class PidaiActions(
    val onTap: () -> Unit,
    val onHoldStart: () -> Unit,
    val onSelectTab: (ShellTab) -> Unit,
)

@Composable
private fun rememberPidaiActions(
    router: AppRouter,
    tabs: MainTabState,
    bar: List<BarTab>,
    selectedBarTab: () -> BarTab,
    pidaiStage: PidaiStage,
    haptics: com.xjtu.toolbox.ui.HapticsController,
    demo: Boolean,
): PidaiActions {
    val context = LocalContext.current
    // 打开小岱：每一格都一样，底栏就地变成输入框。小岱自己那一格上已经有输入框，不再叠一个；演示里没有这张卡片
    val openPidai: () -> Unit = {
        if (demo) router.selectTab(BottomTab.PIDAI) else if (selectedBarTab().core != BottomTab.PIDAI) {
            pidaiStage.hover = true
            pidaiStage.speak()
        }
    }
    // 点小岱：带上当前页打开；并让它在首屏说句闲话（闲话气泡收掉，正事气泡保留）
    val onTap: () -> Unit = tap@{
        if (!router.canOpen(AppRoute.Agent)) return@tap
        haptics.tick()
        pidaiStage.tap(openPidai)
        if (ProactiveBubbleHost.message?.id == ProactiveRules.CHATTER_ID) ProactiveBubbleHost.clear()
        // 有卡片时说在输入框里（打开要等截图，所以在 openPidai 里说），没有卡片的两种情况说在小岱页首屏
        if (demo || selectedBarTab().core == BottomTab.PIDAI) pidaiStage.speak()
    }
    // 按住小岱球：开始听；松手转写，识别出的话带着当前页直接交给小岱，打开方式同点击
    val onHoldStart: () -> Unit = { if (router.canOpen(AppRoute.Agent)) pidaiStage.holdStart(openPidai) }
    // 共享壳点某一格只走这一条回调（它不认哪一格是谁）：小岱那一格顺带冒气泡，其余格只切 + 震一下
    val onSelectTab: (ShellTab) -> Unit = select@{ tab ->
        val item = bar.firstOrNull { it.id == tab.id } ?: return@select
        if (!router.canSelect(item)) return@select
        if (tab.id == BottomTab.PIDAI.name) {
            // 底栏上的小岱格是去那一页；已经在那儿就当戳了它一下
            if (selectedBarTab().core == BottomTab.PIDAI) onTap() else {
                haptics.tick()
                ProactiveBubbleHost.clear()
                tabs.selectedId = tab.id
            }
        } else {
            if (tab.id != selectedBarTab().id) haptics.tick()
            ProactiveBubbleHost.clear()
            tabs.selectedId = tab.id
        }
    }
    return PidaiActions(onTap, onHoldStart, onSelectTab)
}

/** 顶栏扫一扫：能走一镜到底就从这颗圆钮长成独立的整屏扫码页，否则从圆钮长出整屏浮层。 */
private fun openQrScan(
    source: ZoomOrigin,
    router: AppRouter,
    qr: QrReveal,
    seamlessOpener: com.xjtu.toolbox.sharedview.SeamlessOpener,
    density: androidx.compose.ui.unit.Density,
) {
    if (!router.canOpen(AppRoute.QrScan)) return
    ProactiveBubbleHost.clear()
    val from = source.boundsInWindow()
    val card = from?.let { SeamlessCardSource(it, with(density) { (it.width / 2f).toDp() }) }
    // 不支持、关掉了、开不了、拿不到起点：都是原来那颗圆钮长出来的整屏浮层，不退成普通压栈
    seamlessOpener.open(AppRoute.QrScan, card) {
        qr.source = source
        qr.show = true
    }
}

@Composable
private fun QrLoginReveal(
    qr: QrReveal,
    accountManager: AccountManager,
    router: AppRouter,
    onQrLoginOverlayChanged: (Boolean) -> Unit,
) {
    RevealOverlay(
        visible = qr.show,
        source = qr.source,
        progress = qr.progress,
    ) {
        // 浮层退出动画播完才离开组合，期间继续暂停旧版系统壁纸。
        androidx.compose.runtime.DisposableEffect(Unit) {
            onQrLoginOverlayChanged(true)
            onDispose { onQrLoginOverlayChanged(false) }
        }
        QrLoginScreen(
            sessionManager = accountManager.sessionManager,
            onBack = { qr.show = false },
            // 图书馆座位码：进图书馆页并定位到这个座位
            onLibrarySeat = { seat ->
                qr.show = false
                LibraryFocus.request(
                    LibraryFocus.Target(
                        campusId = LibraryQrArea.campusOf(seat.areaCode).id,
                        areaCode = seat.areaCode,
                        seatId = seat.seat,
                    ),
                )
                router.open(AppRoute.Library)
            },
        )
    }
}

/** 返回键：先收浮层与搜索，再退回上一格或回首页，最后才是「再按一次退出」。 */
private fun onMainBack(
    qr: QrReveal,
    search: HomeSearch,
    tabs: MainTabState,
    bar: List<BarTab>,
    selectedTab: () -> BottomTab?,
    context: android.content.Context,
    lastBackPressTime: androidx.compose.runtime.MutableLongState,
) {
    when {
        qr.show -> qr.show = false
        search.expanded -> search.cancel()
        // 先退回上一格（当前页缩回自己的按钮）；没有历史了再回首页
        tabs.back(bar.mapTo(HashSet()) { it.id }) -> Unit
        selectedTab() != BottomTab.HOME -> tabs.jumpHome()
        else -> {
            val now = System.currentTimeMillis()
            if (now - lastBackPressTime.longValue < 2000) {
                (context as? android.app.Activity)?.finishAffinity()
            } else {
                lastBackPressTime.longValue = now
                com.xjtu.toolbox.platform.showBriefMessage("再按一次返回退出")
            }
        }
    }
}

@Composable
private fun MainAgentInsights(loginState: AppLoginState, router: AppRouter) {
    val context = LocalContext.current
    // 各页的小岱卡（通知精选、今天吃啥……）都走这一个入口；「接着问小岱」切到小岱 tab
    androidx.compose.runtime.DisposableEffect(loginState) {
        AgentInsightHub.insights = AgentInsightEngine(AndroidAgentHost(context.applicationContext, loginState)) { prompt, snapshot ->
            AgentPendingPrompt.set(prompt, snapshot)
            router.selectTab(BottomTab.PIDAI)
        }
        onDispose { AgentInsightHub.insights = com.xjtu.toolbox.agent.AgentInsights.None }
    }
}

@Composable
private fun MainSessionPrewarm(bar: List<BarTab>, loginState: AppLoginState) {
    // 小岱配置的密钥那一半在加密存储里，第一次打开要向 keystore 取密钥（几十毫秒的跨进程调用）。
    // 账号一定就在后台先打开，进小岱页时直接命中进程级缓存（见 SecurePrefs），不卡切页那一帧
    LaunchedEffect(loginState.accountId) {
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
private fun rememberTitleSwipeStep(bar: List<BarTab>, selectedId: String, onSelectTab: (ShellTab) -> Unit): ((Int) -> Unit)? {
    /**
     * 标题上左右划切模块：`+1` = 去右边那一格，`-1` = 回左边那一格，到头了原地不动。
     *
     * 按**当前底栏的实际顺序**走（用户可以把格子移进移出、改顺序），不按 `BottomTab` 的枚举序：
     * 那样「往右划」在改过底栏之后会跳到看起来在左边的格子上去。选中的是放上来的子页时
     * （不在 `bar` 里）也按它的 id 找不到位置，就什么都不做——子页自带顶栏，没有这一档。
     *
     * 底下这个 lambda 的身份必须稳定（它进的是 `staticCompositionLocalOf`，一换就会让整页重组），
     * 所以闭包里读的一律是 `rememberUpdatedState` 的转发，**不直接捕获**任何非 state 的引用：
     * `bar` / 当前格 / [onSelectTab] 三者都会随底栏配置变化而变，只冻住前两个的话，
     * 划到某一格时跑的仍是旧回调（它内部判的是旧的当前格），打开的样子会和点底栏不一致。
     */
    val barNow by rememberUpdatedState(bar)
    val selectedIdNow by rememberUpdatedState(selectedId)
    val onSelectNow by rememberUpdatedState(onSelectTab)
    return if (bar.size > 1) {
        remember {
            { step: Int ->
                val ids = barNow.map { it.id }
                val from = ids.indexOf(selectedIdNow)
                val to = if (from < 0) -1 else (from + step).coerceIn(0, ids.lastIndex)
                // 走和点底栏那一格同一条回调（它收的是共享壳那边的格子），这里转一手
                if (to >= 0 && to != from) barNow.getOrNull(to)?.let { onSelectNow(it.shellTab()) }
            }
        }
    } else null
}

@Composable
private fun MainProactiveBubble(handles: ShellHandles, msg: ProactiveMessage, maxWidth: Dp, pivot: TransformOrigin, router: AppRouter) {
    val context = LocalContext.current
    ProactiveBubbleView(
        message = msg,
        maxWidth = maxWidth,
        pivot = pivot,
        pageBackdrop = if (handles.glassBarPresent) {
            LocalCouiGlassBarBackdrop.current?.asPageBackdrop()
        } else {
            null
        },
        onOpen = {
            ProactiveRules.markUseful(context, msg.id)
            ProactiveBubbleHost.clear()
            // 气泡说的事收纳里也有一份：点开就是看过，别让收纳的红点还挂着
            com.xjtu.toolbox.inbox.InboxStore.acknowledge(msg.inboxIds, msg.inboxCategory)
            val route = msg.openRoute
            // 去收纳的气泡说的是某一条消息：落到「消息」栏并打开它，不停在待办
            if (route == AppRoute.Inbox) msg.inboxIds.firstOrNull()?.let(com.xjtu.toolbox.inbox.InboxFocus::request)
            when {
                route != null -> router.open(route)
                msg.prompt.isNotBlank() -> {
                    AgentPendingPrompt.set(msg.prompt, msg.eventSnapshot)
                    router.selectTab(BottomTab.PIDAI)
                }
                else -> router.selectTab(BottomTab.PIDAI)
            }
        },
        onDismiss = {
            ProactiveRules.markDismissed(context, msg.id)
            ProactiveBubbleHost.clear()
        },
        onTimeout = { ProactiveBubbleHost.clear() },
    )
}

private fun openMainInbox(router: AppRouter, inbox: ZoomOrigin) {
    if (!router.canOpen(AppRoute.Inbox)) return
    // 收纳页以这颗圆钮为支点放大（转场按圆形起点走 ButtonZoom，面板上画的是圆钮每帧的真实画面）；
    // 交给宿主决定走 KIT 还是 Compose 放大，两条路都以这颗圆钮为起点
    inbox.openSeamless(AppRoute.Inbox) { router.open(AppRoute.Inbox) }
}

@Composable
private fun MainHomeSearchBar(
    state: CouiTopAppBarSearchState,
    style: CouiToolbarStyle,
    query: String,
    setQuery: (String) -> Unit,
    expanded: Boolean,
    onSearch: () -> Unit,
    onClose: () -> Unit,
) {
    TopAppBarSearch(
        modifier = Modifier.fillMaxWidth(),
        state = state,
        style = style,
        query = query,
        onQueryChange = setQuery,
        onSearch = onSearch,
        placeholder = "搜索功能",
        focusPending = expanded,
        onFocused = {},
        action = {
            Text(
                "取消",
                color = LocalCouiContentColor.current,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
        },
        onActionClick = onClose,
    ) { }
}

/** 选中的 id 已不在底栏上时按第一格算。 */
private fun List<BarTab>.selectedOf(id: String): BarTab = firstOrNull { it.id == id } ?: first()

/** 覆盖层长出 / 缩回的时长：和收纳圆钮打开子页同一个时钟。 */
private const val REVEAL_OPEN_MS = 460
private const val REVEAL_CLOSE_MS = 460

/**
 * 搜索、扫一扫这类整屏覆盖层的进出场：给了 [source] 就从那颗圆钮长成整页、收起时缩回去
 * （见 ButtonZoom）；没有起点就淡入淡出。
 *
 * 圆钮全程「挪进」覆盖层：覆盖层借走它的锚点（`CoverWhile`，和子页放大转场藏元素是同一个开关），
 * 面板里画的是它每帧的真实画面（[ZoomOrigin.content]，玻璃透出的底色、高光都在），收起落地那一帧再换回原位，前后像素一致。
 */
@Composable
private fun RevealOverlay(
    visible: Boolean,
    source: ZoomOrigin?,
    progress: androidx.compose.animation.core.Animatable<Float, androidx.compose.animation.core.AnimationVector1D>,
    content: @Composable () -> Unit,
) {
    var shown by remember { mutableStateOf(false) }
    if (visible) shown = true
    // 起点在打开那一下定死，收起时回到同一处
    val button = remember(shown) { source?.takeIf { shown } }
    val from = remember(button) { button?.boundsInWindow() }
    val screenCornerPx = com.xjtu.toolbox.nav.rememberScreenCornerPx()
    // 圆钮挪进覆盖层期间藏着、每帧把真实画面录进图层。覆盖层被直接移出组合时 CoverWhile 自动把圆钮还回去
    var lifting by remember { mutableStateOf(false) }
    if (button != null) button.anchor.CoverWhile {
        // 绘制阶段读一次进度：覆盖层每走一帧，圆钮就重录一次
        progress.value
        lifting
    }
    LaunchedEffect(visible) {
        if (visible) {
            if (from != null) lifting = true
            progress.animateTo(1f, tween(REVEAL_OPEN_MS, easing = com.xjtu.toolbox.nav.ButtonZoom.Easing))
        } else if (shown) {
            progress.animateTo(0f, tween(REVEAL_CLOSE_MS, easing = com.xjtu.toolbox.nav.ButtonZoom.Easing))
            // 同一帧：覆盖层撤走、圆钮回原位
            lifting = false
            shown = false
        }
    }
    if (!shown) return
    // 一层淡灰压住后面的内容（底栏也在覆盖层下面），和子页转场的变暗同一个意思
    Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Black.copy(alpha = com.xjtu.toolbox.nav.ButtonZoom.RECEDE_DIM * progress.value)) }) {
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val t = progress.value
                    if (from != null && size.width > 0f) {
                        com.xjtu.toolbox.nav.ButtonZoom.apply(this, from, size, t, screenCornerPx)
                        alpha = com.xjtu.toolbox.nav.ButtonZoom.contentAlpha(t)
                    } else {
                        alpha = t
                    }
                },
        ) { content() }
        if (from != null && button != null) {
            var full by remember { mutableStateOf(androidx.compose.ui.geometry.Size.Zero) }
            Box(Modifier.fillMaxSize().onSizeChanged { full = androidx.compose.ui.geometry.Size(it.width.toFloat(), it.height.toFloat()) }) {
                com.xjtu.toolbox.nav.ButtonMorphCover(
                    from, { full }, { progress.value }, screenCornerPx, MiuixTheme.colorScheme.surface,
                    // 圆钮本身是玻璃、只有一圈白色微光：面板从透明长起，贴近按钮时不带深色投影
                    restFill = Color.Transparent,
                    restShadow = false,
                ) { button.content(Modifier.fillMaxSize()) }
            }
        }
    }
}

/** 顶栏的「扫一扫」圆钮。[onScan] 收到这颗圆钮，覆盖层从它长出来。 */
@Composable
private fun ScanAction(onScan: (ZoomOrigin) -> Unit) {
    val tint = MiuixTheme.colorScheme.onSurface
    val source = rememberZoomOrigin(CircleShape, round = true)
    HomeRoundAction(onClick = { onScan(source) }, source = source) {
        // 图标与图书馆页顶栏那颗「扫座位码」是同一份矢量（`ScanIcon`）：同一件事不画两个样子
        Icon(
            com.xjtu.toolbox.ui.components.ScanIcon,
            contentDescription = "扫一扫",
            tint = tint,
            modifier = Modifier.size(24.dp),
        )
    }
}

/** 首页顶栏右上角那一排圆钮：可展开搜索、消息。 */
@Composable
private fun HomeTopActions(
    onInbox: (ZoomOrigin) -> Unit,
    searchState: CouiTopAppBarSearchState,
    searchStyle: CouiToolbarStyle,
    onSearchExpand: () -> Unit,
    /** 搜索是否处于展开态：动作区的布局宽度要在第一帧就让到位，见下面的注释。 */
    searching: Boolean,
    showInboxBadge: Boolean,
) {
    // 圆钮本身是玻璃、只有一圈白色微光：面板从透明长起，贴近按钮时不带深色投影
    val inboxSource = rememberZoomOrigin(CircleShape, round = true, restFill = Color.Transparent, restShadow = false)
    val density = LocalDensity.current
    val actionFullWidth = with(density) { 48.dp.roundToPx() }
    // 融球展开/收起同一条进度：0 = 圆钮，1 = 搜索框 + 取消胶囊。
    val searchProgress = searchState.progress.coerceIn(0f, 1f)
    Row(
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 搜索圆钮是融球的起点：展开时和头像一样**当帧**让出宽度。
        // 让位不能跟着 progress 慢慢来：搜索槽的终边如果还在动画里继续右移，
        // 搜索框的右边缘就会先向左再回来（宽度增长落后于左端点的左移）。
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val width = if (searching) 0 else (actionFullWidth * (1f - searchProgress)).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(width, constraints.maxHeight))
                    layout(width, placeable.height) { placeable.place(0, 0) }
                },
        ) {
            // 渐小、渐淡交给圆钮自己画（见 GlassHostTransform）：外面套图层透明度会把投影裁成矩形
            ProvideGlassHostTransform(scale = { 1f - searchState.progress.coerceIn(0f, 1f) }, alpha = { 1f - searchState.progress.coerceIn(0f, 1f) }) {
                TopAppBarSearchButton(
                    state = searchState,
                    style = searchStyle,
                    onClick = onSearchExpand,
                    contentDescription = "搜索",
                )
            }
        }
        // 右侧铃铛也给取消胶囊让位：布局宽度当帧交还（同搜索圆钮），
        // 缩放/透明度仍跟融球同一条进度。内容固定按 48dp 量、右边缘钉在动作区末端，
        // 所以布局让位时铃铛画在原位，不会跟着布局一起缩走。
        Box(
            Modifier
                .layout { measurable, constraints ->
                    val width = if (searching) 0 else (actionFullWidth * (1f - searchProgress)).roundToInt().coerceAtLeast(0)
                    val placeable = measurable.measure(Constraints.fixed(actionFullWidth, constraints.maxHeight))
                    // 渐小交给渲染器画，点击区不再跟着图层缩小：缩没了就不摆，免得看不见的铃铛压在取消胶囊上抢点击
                    layout(width, placeable.height) { if (searchProgress < 1f) placeable.place(width - placeable.width, 0) }
                },
        ) {
            // 视觉宽度始终不超过布局宽度，避免和分裂中的取消胶囊重叠。
            // 玻璃圆钮的渐小、渐淡交给它自己画（见 GlassHostTransform）。角标离铃铛中心有段距离，
            // 要绕铃铛中心缩，所以单独套一层、把外层（编辑态切换）交下来的宿主变换一并乘进去，里面不再重复乘
            val shrink = { 1f - searchState.progress.coerceIn(0f, 1f) }
            val outerHost = LocalGlassHostTransform.current
            Box {
                ProvideGlassHostTransform(scale = shrink, alpha = shrink) {
                    HomeRoundAction(
                        onClick = { onInbox(inboxSource) },
                        source = inboxSource,
                    ) {
                        InboxBell(
                            {},
                            clickable = false,
                            iconSize = 24.dp,
                            containerSize = HomeTopActionSize,
                            showBadge = false,
                        )
                    }
                }
                if (showInboxBadge) Box(
                    // 和圆钮同一块大小、同一个缩放中心
                    Modifier.matchParentSize().graphicsLayer {
                        val f = shrink()
                        val k = f * (outerHost?.scale?.invoke() ?: 1f)
                        alpha = f * (outerHost?.alpha?.invoke() ?: 1f)
                        scaleX = k
                        scaleY = k
                    },
                ) {
                    CompositionLocalProvider(LocalGlassHostTransform provides null) {
                        com.xjtu.toolbox.inbox.InboxUnreadBadge(
                            Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = (-2).dp, y = 8.dp)
                                .anchorCompanion(inboxSource.anchor),
                        )
                    }
                }
            }
        }
    }
}

/** 首页顶栏圆钮的视觉直径：COUI 顶栏按钮是 40dp 圆（外加 48dp 最小交互尺寸）。 */
private val HomeTopActionSize = 40.dp

/**
 * 顶栏圆钮：COUI-Kit `TopAppBarButton` 原样——40dp 圆形视觉 + 48dp 交互尺寸、AGSL 浮层材质
 * （边缘光、内光晕、轮廓投影、跟手形变与按压弹簧）。材质采的是首页顶栏表面录下的那一层
 * （`LocalCouiToolbarBackdrop`），**两套首页布局下是同一颗钮**，切换功能区不会换材质。
 *
 * [source] 只用于「覆盖层从这颗钮长出来」的一镜到底起点。
 */
@Composable
private fun HomeRoundAction(
    onClick: () -> Unit,
    /** 记下这颗圆钮的位置：点开的页面 / 覆盖层从它长出来。 */
    source: ZoomOrigin? = null,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(Modifier.then(source?.modifier ?: Modifier)) {
        CouiToolbarActionButton(onClick = onClick, content = content)
    }
}

/** 主界面顶栏：glass 风格下由 COUI 顶栏表面采样这一页正文（主 tab 大字、小岱钉死小标题）。 */
@Composable
private fun MainTopBar(
    /** null = 选中的是放上来的子页（自带顶栏）。 */
    selectedTab: BottomTab?,
    glassStyle: Boolean,
    /** COUI 折叠行为：主 tab 的 COUI 大字顶栏用它（首页/子页不用）。 */
    couiScrollBehavior: CouiTopBarScrollBehavior?,
    agentTitle: String,
    agentNavIcon: (@Composable () -> Unit)?,
    agentActions: (@Composable RowScope.() -> Unit)?,
    courseActions: (@Composable RowScope.() -> Unit)?,
    courseBottomContent: (@Composable () -> Unit)?,
    /** 学辅 tab：标题下面挂常驻搜索 + 排序胶囊（与日程的分段控件同一个槽位）。 */
    toolsSearchBar: (@Composable () -> Unit)?,
    onScan: (ZoomOrigin) -> Unit,
    onSettings: () -> Unit,
) {
    val color = if (glassStyle) Color.Transparent else MiuixTheme.colorScheme.surface
    // 标题上左右滑换模块不在这里挂：`CouiPageTopAppBar` 内部按 `LocalShellTabPage`
    // 自己判断（底栏上的一格才挂，压栈页不挂），见 `Modifier.tabTitleSwipe`。
    // 这样原生四格和用户从首页挑进底栏的任意子页走的是同一条路，不会漏。
    // 首页没有顶栏（标题「岱宗盒子」没有信息量）：按钮挪进首页内容里，状态栏留白由 Scaffold 的 insets 给；
    // 放到底栏上的子页自带顶栏
    if (selectedTab == null || selectedTab == BottomTab.HOME) return
    if (selectedTab == BottomTab.PIDAI) {
        CouiPageTopAppBar(
            title = agentTitle,
            // 没有标题（新对话）时钉成收起态：大标题那一行是空的，展开只是多一行空白
            pinned = agentTitle.isBlank(),
            scrollBehavior = couiScrollBehavior,
            color = color,
            pageBackdrop = LocalCouiPageBackdrop.current,
            navigationIcon = { agentNavIcon?.invoke() },
            actions = { agentActions?.invoke(this) },
        )
        return
    }
    val title = when (selectedTab) {
        BottomTab.PIDAI -> agentTitle
        BottomTab.TOOLS -> ZYXF_TITLE
        else -> selectedTab.label
    }
    // 学辅：和日程/我的同一个大标题顶栏，只是 bottomContent 里放的是常驻搜索 + 排序胶囊；
    // 上滑后标题收起，搜索和排序一起悬浮在页面顶部。
    if (selectedTab == BottomTab.TOOLS && toolsSearchBar != null) {
        CouiPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = LocalCouiPageBackdrop.current,
            bottomContent = {
                CompositionLocalProvider(LocalOnGlassBar provides glassStyle) {
                    toolsSearchBar()
                }
            },
        )
        return
    }
    // 日程：和其它主 tab 一样的可折叠大标题，COUI 分段切换条（今日 / 第N周 / 学期）挂在顶栏底槽里
    if (selectedTab == BottomTab.COURSES) {
        val pageBackdrop = LocalCouiPageBackdrop.current
        CouiPageTopAppBar(
            title = title,
            largeTitle = title,
            color = color,
            scrollBehavior = couiScrollBehavior,
            pageBackdrop = pageBackdrop,
            actions = { courseActions?.invoke(this) },
            bottomContent = {
                // 分段条和顶栏是一整块玻璃，走顶栏采样源
                CompositionLocalProvider(com.xjtu.toolbox.ui.glass.LocalOnGlassBar provides (pageBackdrop != null)) {
                    courseBottomContent?.invoke()
                }
            },
        )
        return
    }
    // 其余主 tab 的大字顶栏就是 COUI 原版 LargeTopAppBar：110dp → 52dp、原版 AppBarLayout 测量与
    // CouiTopAppBarSurface 渐变模糊；折叠进度由 COUI 自己的 scrollBehavior 驱动。
    // 「我的」右上角放扫一扫和设置：扫的是电脑端登录码 / 图书馆座位码，放在账号这一页更好找。
    CouiPageTopAppBar(
        color = color,
        title = title,
        largeTitle = title,
        scrollBehavior = couiScrollBehavior,
        pageBackdrop = LocalCouiPageBackdrop.current,
        actions = {
            if (selectedTab == BottomTab.PROFILE) {
                ScanAction(onScan = onScan)
                HomeRoundAction(onClick = onSettings) {
                    Icon(
                        Icons.Outlined.Settings,
                        contentDescription = "设置",
                        tint = MiuixTheme.colorScheme.onSurface,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        },
    )
}

/**
 * 小岱主动提醒：定时用本地缓存算一条提醒塞进 [ProactiveBubbleHost]，不发请求。
 * 节流由 [ProactiveRules.pick] 的冷却负责。
 */
@Composable
private fun MainSessionRefresh(loginState: AppLoginState) {
    val context = LocalContext.current
    // 首页数据拉取挂在这里而不是 HomeTab：tab 懒加载，默认启动 tab 不是首页时也要拉
    LaunchedEffect(loginState.accountId, loginState.campusCardCacheVersion) {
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
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("MainScreen", "补课表缓存失败", e)
            }
        }
    }
    // 切回前台也跑一轮：各源按 TTL 决定拉不拉，图书馆签到这类有时效的状态不会停在上次打开时。
    // 和上面撞车时 refreshDue 自己会跳过后到的那次
    val resumeScope = rememberCoroutineScope()
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
        com.xjtu.toolbox.notification.DynamicScheduleScheduler.requestRefresh(context)
        com.xjtu.toolbox.widget.ScheduleWidgetUpdater.requestUpdate(context, resetToToday = false)
        resumeScope.launch {
            launch { runCatching { loginState.ensureCampusDetected() } }
            refreshHomeStats(context, loginState)
        }
    }

    // 首页下拉（#950）、从某页回到首页（#951）：一条一条按顺序处理
    val loginNow = androidx.compose.runtime.rememberUpdatedState(loginState)
    LaunchedEffect(Unit) {
        androidx.compose.runtime.snapshotFlow { HomeSignals.refreshRequest }
            .collect { req ->
                if (req == null) return@collect
                try {
                    // 不清那张卡的时间戳：失败退避要留着，提前取不取由刷新器按会话状态定
                    refreshHomeStats(context, loginNow.value, force = req.force, focus = req.from)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("MainScreen", "首页刷新失败", e)
                } finally {
                    if (req.force) HomeSignals.pullRefreshing = false
                }
            }
    }

    ProactiveReminderLoop(loginState)
}

@Composable
private fun ProactiveReminderLoop(loginState: AppLoginState) {
    val context = LocalContext.current
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(loginState.accountId, loginState.isLoggedIn, lifecycle) {
        // 首屏那句是按上一个账号的档案挑的（可能是生日、年级）：换了账号就作废，让新账号的首屏自己挑
        ProactiveBubbleHost.heroLine = null
        // 只在前台时评估：退到后台还在跑的话，「这个时段第一次打开」那句会冒在没人看的时候，
        // 回到前台再弹出一句早已过时的话。每次回到前台从头等 FIRST_DELAY_MS 再评估。
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
        delay(ProactiveRules.FIRST_DELAY_MS)
        val cardPrefs = CampusCardCache.cardPrefs(context)
        while (true) {
            val balance = cardPrefs.getFloat("card_balance_cache", -1f).takeIf { it >= 0f }?.toDouble()
            val focus = HomeSignals.scheduleReminder
            val minutes = focus?.let { Duration.between(LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId), it.startAt).toMinutes() }
            val pendingScores = HomeStats.pendingNewScores()
            val unseenNotice = HomeStats.unseenNoticeTitle(context)
            val unseenNoticeLink = HomeStats.unseenNoticeLink(context)
            val libraryTodo = HomeSignals.libraryUrgentAction
            val nextExam = withContext(Dispatchers.IO) { cachedNextExam(com.xjtu.toolbox.data.DataCache(context)) }
            val msg = ProactiveRules.pick(
                ctx = context,
                balance = balance,
                nextCourseName = focus?.name,
                minutesToClass = minutes,
                newGradeCount = pendingScores,
                latestNotice = unseenNotice,
                libraryPendingAction = libraryTodo,
                examCountdown = nextExam,
                latestNoticeLink = unseenNoticeLink,
                accountType = loginState.accountType,
            )
            android.util.Log.d(
                "Proactive",
                "evaluate: loggedIn=${loginState.isLoggedIn} balance=$balance " +
                    "nextCourse=${focus?.name} minutes=$minutes " +
                    "newScores=$pendingScores notice=${unseenNotice?.take(12)} " +
                    "libraryTodo=$libraryTodo exam=${nextExam?.exam?.courseName}/${nextExam?.daysLeft} " +
                    "-> ${msg?.text ?: "无"}",
            )
            if (msg != null && ProactiveBubbleHost.message == null && !ProactiveBubbleHost.autoSuppressed) {
                ProactiveRules.markShown(context, msg)
                // 说过就消费掉，否则冷却一过会重推同一条
                when (msg.id) {
                    "grade" -> HomeStats.setPendingNewScores(0)
                    "notice" -> HomeStats.clearUnseenNotice(context)
                    "schedule_change" -> ScheduleDiff.setPending(scheduleDiffStore(), null)
                    "attendance" -> HomeSignals.attendanceAlert = null
                    "coupon" -> HomeSignals.couponAlert = null
                    // 清空即可，下一轮刷新会按服务端状态重填
                    "library" -> HomeSignals.libraryUrgentAction = null
                }
                ProactiveBubbleHost.message = msg
            }
            delay(ProactiveRules.EVAL_INTERVAL_MS)
        }
        }
    }
}

/** 日程页：副标题、按钮、标签行由日程页送上来，挂到宿主的顶栏（主顶栏或压栈页自己的）。 */
private suspend fun refreshHomeStats(
    context: android.content.Context,
    loginState: AppLoginState,
    force: Boolean = false,
    focus: com.xjtu.toolbox.nav.AppRoute? = null,
) {
    com.xjtu.toolbox.dev.DemoOptions.normalOperation {
        HomeStatsRefresher.refreshDue(context, loginState.sessionManager, loginState.accountType, force = force, focus = focus)
        com.xjtu.toolbox.auth.checkSessionGuard()
        HomeSignals.bumpStatsVersion()
    }
}

@Composable
internal fun CoursesTab(
    loginState: AppLoginState,
    demo: DemoScheduleHost? = null,
    onNavigate: (AppRoute) -> Unit,
    scrollBehavior: CouiTopBarScrollBehavior,
    extraBottomPadding: Dp,
    contentTopPadding: Dp,
    onActionsChange: ((@Composable RowScope.() -> Unit)?) -> Unit,
    onBottomContentChange: ((@Composable () -> Unit)?) -> Unit,
) {
    // 日程页的宿主面（本地落盘 / 教务会话 / 分享面板 / 考勤与思源那几档）—— 屏在 `:core`，
    // 这一端只把它认得的那些能力接上去。见 `AppScheduleHost` 那张表。
    val context = androidx.compose.ui.platform.LocalContext.current
    val calendarWriter = com.xjtu.toolbox.calendar.rememberAndroidCalendarWriter()
    val scheduleHost = demo ?: remember(loginState, context, calendarWriter) {
        com.xjtu.toolbox.schedule.AppScheduleHost(context, loginState, calendarWriter)
    }
    Box(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
        ScheduleScreen(
            host = scheduleHost,
            onBack = {},
            onActionsChange = onActionsChange,
            onBottomContentChange = onBottomContentChange,
            contentBottomPadding = extraBottomPadding,
            contentTopPadding = contentTopPadding,
            topAppBarScrollBehavior = scrollBehavior,
            onNavigate = onNavigate,
            wallpaperEditor = if (demo == null) { courses, week, onDismiss ->
                com.xjtu.toolbox.schedule.ScheduleWallpaperEditor(courses, week, onDismiss)
            } else null,
            systemCalendarPanel = if (demo == null) { onIcs, onDismiss ->
                com.xjtu.toolbox.settings.SystemCalendarPanel(onIcs, onDismiss)
            } else null,
        )
    }
}

/** 会话层的「密码可能已变更」熔断：一亮就把弹窗状态置上（弹在哪个窗口由 [PasswordInvalidatedDialog] 决定）。 */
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

/** 某个站点登录失败、疑似密码已改：暂停其他系统的自动登录，提示去更新密码。 */
@Composable
internal fun PasswordInvalidatedDialog(
    loginState: AppLoginState,
    /** 只在前台那个窗口里弹（主界面和一镜到底的独立页各挂一个，状态是同一份）。 */
    window: String,
    onUpdatePassword: () -> Unit,
) {
    WatchPasswordInvalidated(loginState)
    if (!loginState.passwordInvalidatedDialogVisible || !AppWindows.isActive(window)) return
    val dismiss = { loginState.passwordInvalidatedDialogVisible = false }
    BackHandler(onBack = dismiss)
    OverlayDialog(
        show = true,
        title = "登录密码可能已变更",
        summary = "「${loginState.passwordInvalidatedSiteName}」登录失败，已暂停自动登录以免账号被锁，请更新密码。",
        onDismissRequest = dismiss,
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(text = "稍后", onClick = dismiss, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            TextButton(
                text = "去更新密码",
                onClick = {
                    dismiss()
                    onUpdatePassword()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary(),
            )
        }
    }
}
