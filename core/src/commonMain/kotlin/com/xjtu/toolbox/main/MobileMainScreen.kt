package com.xjtu.toolbox.main

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableLongState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import com.xjtu.toolbox.agent.PidaiOrb
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.library.LibraryFocus
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.nav.ButtonZoom
import com.xjtu.toolbox.nav.MobilePageHost
import com.xjtu.toolbox.nav.SeamlessCardSource
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.BarBubbleSlot
import com.xjtu.toolbox.shell.RailProactiveBubble
import com.xjtu.toolbox.shell.ShellAccountBadge
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import com.xjtu.toolbox.shell.ShellHandles
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.shell.ShellProactiveBubble
import com.xjtu.toolbox.shell.ShellTab
import com.xjtu.toolbox.ui.HapticsController
import com.xjtu.toolbox.ui.components.LocalPageVisible
import com.xjtu.toolbox.ui.components.LocalTitleSwipeStep
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior
import com.xjtu.toolbox.ui.glass.coui.rememberCouiCollapsingAppBarState
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.isWideLayout
import com.xjtu.toolbox.ui.overlay.OpenDrawers
import com.xjtu.toolbox.ui.rememberHaptics
import kotlin.time.Clock

/** 首页那一格要画进自己内容里的几样：首页没有主顶栏，搜索框和右上角的圆钮都在页面里。 */
class HomeTabFrame(
    val insets: ShellPageInsets,
    /** 搜索是不是打开着。 */
    val searching: Boolean,
    val searchBar: @Composable () -> Unit,
    val searchResults: @Composable (topPadding: Dp) -> Unit,
    val topActions: @Composable () -> Unit,
)

/** 学辅那一格。搜索框和排序胶囊在主顶栏里，和页面共用一份数据。 */
class StudyTab(
    /** 标题下面的搜索框和排序；参数是标题收起的进度，搜索框的阴影按它渐显。 */
    val searchBar: @Composable (collapsed: Float) -> Unit,
    /** 有东西可滚。列表为空时松手要把标题放回来，否则只剩一块收起的顶栏。 */
    val canScroll: () -> Boolean,
    val page: @Composable (PageFrame) -> Unit,
)

/** 主界面每一格的内容，由各端给。 */
class MobileTabPages(
    val home: @Composable (HomeTabFrame) -> Unit,
    val agent: @Composable (PageFrame, AgentPageHeader) -> Unit,
    val schedule: @Composable (PageFrame, SchedulePageHeader) -> Unit,
    /** null = 数据还没准备好，这一格先空着。 */
    val study: StudyTab?,
    val profile: @Composable (PageFrame) -> Unit,
    /** 用户放到底栏上的子页。 */
    val route: @Composable (route: AppRoute, onBack: () -> Unit) -> Unit,
)

/** 「我的」右上角的扫一扫，由各端给。 */
class MobileScan(
    /** 扫码页本身：扫登录码，或扫图书馆座位码。 */
    val page: @Composable (onBack: () -> Unit, onLibrarySeat: (LibraryFocus.Target) -> Unit) -> Unit,
    /** 有没有别的开法（安卓一镜到底的独立窗口）；开不了就调 fallback，从圆钮长出整屏浮层。 */
    val open: (source: SeamlessCardSource?, fallback: () -> Unit) -> Unit = { _, fallback -> fallback() },
    /** 浮层在不在画面上，退出动画播完才算不在。 */
    val onOverlayChanged: (Boolean) -> Unit = {},
)

/** 主界面（返回栈栈底）：底栏 / 宽屏侧栏 + 用户选的那几格（见 [BottomBarTabs]）。 */
@Composable
fun MobileMainScreen(
    router: AppRouter,
    tabs: MainTabState,
    /** 底栏从左到右的格子。 */
    bar: List<BarTab>,
    /** 放到底栏上的子页套登录门禁用。 */
    host: MobilePageHost,
    pages: MobileTabPages,
    searchHost: MobileSearchHost,
    scan: MobileScan,
    isLoggedIn: Boolean,
    accountCount: Int,
    glassStyle: Boolean,
    screenCornerPx: Float,
    isRestoring: Boolean,
    restoreStep: String,
    /** 首页上按第二次返回；null = 这一端的应用不能自己退出，在首页按返回不做事。 */
    onExit: (() -> Unit)?,
    /** 壳级弹层（反馈邀请、密码失效提示）。 */
    sheets: @Composable () -> Unit,
) {
    val demo = host.isDemo
    val density = LocalDensity.current
    val shellTabs = remember(bar) { mobileShellTabs(bar) }
    LaunchedEffect(bar) { tabs.bar = bar }

    // 选中格一律在用到它的地方现读（导航状态、回调、气泡与浮层插槽），不在这一层读：
    // 这一层一重组，这里定义的每个插槽都会失效，常驻的几页连同顶栏全部重跑一遍。
    val selectedBarTab: () -> BarTab = { bar.selectedOf(tabs.selectedId) }
    /** 选中的原生格；选中的是放上来的子页时为 null。 */
    val selectedTab: () -> BottomTab? = { selectedBarTab().core }
    // 刚把当前这格移出底栏时回首页（画面先按首页画，状态随后跟上）
    LaunchedEffect(bar) {
        snapshotFlow { bar.selectedOf(tabs.selectedId).id }.collect { tabs.selectedId = it }
    }
    val lastBackPressTime = remember { mutableLongStateOf(0L) }
    val qr = remember { QrReveal() }
    val search = rememberHomeSearch()
    val homeSearchContent: @Composable () -> Unit = {
        MainHomeSearchBar(search.state, search.style, search.query, { search.query = it },
            search.expanded, { search.keyboard?.hide() }, search::cancel)
    }
    val homeSearchBody: @Composable (Dp) -> Unit = { top -> HomeSearchResults(top, search, router, searchHost) }
    // 只在首页自己在最上面时拦返回：搜索页留在下面时，返回归上面那一页
    BackHandler(enabled = search.expanded && LocalPageVisible.current.value) { search.cancel() }
    LaunchedEffect(bar) {
        snapshotFlow { selectedTab() }.collect { if (it != BottomTab.HOME) search.expanded = false }
    }

    // ── 各 Tab 独立的滚动折叠状态 ──
    // 主 tab 的大字顶栏是 COUI 原版 LargeTopAppBar，折叠状态就是 COUI 的
    // CouiCollapsingAppBarState（弹簧、吸附、反向展开全在原厂代码里）。
    val coursesScrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 学辅和日程/我的共用同一个大标题顶栏，折叠状态由这里持有（搜索框的阴影进度要读它），
    // 行为照样走统一的位置上报。
    val studyNow by rememberUpdatedState(pages.study)
    val toolsAppBarState = rememberCouiCollapsingAppBarState(canScroll = { studyNow?.canScroll?.invoke() == true })
    val toolsScrollBehavior = rememberCouiTopAppBarScrollBehavior(toolsAppBarState)
    val profileScrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val agentScrollBehavior = rememberCouiTopAppBarScrollBehavior()

    val isWide = isWideLayout()

    // COURSES / PIDAI tab 的标题与顶栏按钮，由各自的页面反向送上来
    val agentHeader = remember { AgentPageHeader() }
    val scheduleHeader = remember { SchedulePageHeader() }

    // 小岱球的大半屏和语音是全局一份（子页悬浮球也用，见 PidaiStage）；切 tab 时收起大半屏
    val pidaiStage = LocalPidaiStage.current
    LaunchedEffect(Unit) { snapshotFlow { tabs.selectedId }.collect { pidaiStage.hover = false } }

    // 在小岱页（大半屏也算）、或任意半屏抽屉盖着底栏时不自动冒泡（会遮输入框 / 被抽屉盖住看不见）。
    // 只拦「还没冒出来的」主动提醒；已经冒出来的剪贴板气泡由安卓的 ClipboardLinkWatcher 在抽屉开着时换成底部消息条。
    LaunchedEffect(bar) {
        snapshotFlow {
            selectedTab() == BottomTab.PIDAI || pidaiStage.hover || OpenDrawers.anyOpen
        }.collect { ProactiveBubbleHost.autoSuppressed = it }
    }

    // 只有手动点 tab 才震动，程序切 tab 不震
    val haptics = rememberHaptics()

    val pidai = rememberPidaiActions(router, tabs, bar, selectedBarTab, pidaiStage, haptics, demo)
    val onSelectTab = pidai.onSelectTab

    val titleSwipeStep = rememberTitleSwipeStep(bar, selectedBarTab().id, onSelectTab)

    // 小岱那一格的自绘（会动的机器人 + 气泡的锚点）；小岱不在栏上时锚点作废
    var pidaiAnchor by remember { mutableStateOf<Rect?>(null) }
    val tabArt = remember(shellTabs) {
        PidaiShellTabArt(
            tabs = shellTabs,
            pidai = PIDAI_TAB,
            onPidaiBoundsChange = { pidaiAnchor = it },
        )
    }

    val navState = remember(shellTabs, onSelectTab, accountCount, isLoggedIn) {
        ShellNavState(
            tabs = shellTabs,
            // 当前页 = 选中的那一格指向的那一页（每格与一屏一一对应，见 BarTab.shellTab）
            targetOf = { selectedBarTab().shellTab().target },
            onSelect = onSelectTab,
            accountBadge = ShellAccountBadge.of(accountCount, isLoggedIn),
            returningOf = { tabs.returning },
        )
    }

    // 新气泡出现时轻震一下
    // 在副作用里读：气泡一出一收（切 tab 也会收）不该让这一层跟着重组
    LaunchedEffect(Unit) {
        snapshotFlow { ProactiveBubbleHost.message?.id }.collect { if (!demo && it != null) haptics.lowTick() }
    }

    // 小岱提醒气泡，底栏版和侧栏版共用这一份，各自只管定位。玻璃采样层从共享壳手里拿
    // （见 `ShellHandles` 与 `LocalCouiGlassBarBackdrop`）：COUI 面板采的就是页面内容那层。
    val bubbleView: @Composable (ShellHandles, ProactiveMessage, Dp, TransformOrigin) -> Unit =
        { handles, msg, maxWidth, pivot ->
            ShellProactiveBubble(handles, msg, maxWidth, pivot, open = router::open, openAgent = { router.selectTab(BottomTab.PIDAI) })
        }

    // 宽屏气泡定位用：侧栏小岱的根坐标，减去覆盖层自己的根坐标（转场平移时两者会不同）
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    // 学辅 tab 顶栏里的搜索槽。搜索框和排序胶囊绑在一起，都在 COUI 顶栏表面里；
    // 上滑后标题收起，搜索 + 排序一起悬浮在页面顶部。
    val toolsSearchBar: @Composable () -> Unit = { pages.study?.searchBar?.invoke(toolsAppBarState.collapsedFraction) }

    // 标题上左右滑切模块这一档只在这几格之间成立，宿主把「怎么走」交给它们（见 LocalTitleSwipeStep）
    CompositionLocalProvider(LocalTitleSwipeStep provides titleSwipeStep) {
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
            val shown = animateFloatAsState(if (search.expanded) 0f else 1f, label = "orbShown")
            PidaiOrb(
                modifier = if (search.expanded) Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                } else Modifier,
                shown = { shown.value },
                // 子页上的悬浮球接手时由锚点把这颗整颗藏起（同一帧硬切，见 PidaiStageHost）
                anchor = pidaiStage.barAnchor,
                inRail = form == ShellBarAccessoryForm.RAIL,
                motion = pidaiStage.barMotion,
                strolls = form != ShellBarAccessoryForm.RAIL && !search.expanded && !pidaiStage.hover,
                voice = pidaiStage.voice,
                onTap = pidai.onTap,
                onHoldStart = pidai.onHoldStart,
                onHoldEnd = pidaiStage::holdEnd,
                onBoundsChange = { pidaiAnchor = it },
            )
        },
        barAnchor = pidaiStage.dockAnchor,
        topBar = { shellTab, handles ->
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
                agent = agentHeader,
                schedule = scheduleHeader,
                toolsSearchBar = toolsSearchBar,
                onScan = { source -> openQrScan(source, router, qr, scan, density) },
                onSettings = { router.open(AppRoute.Settings) },
            )
        },
        barBubble = { handles ->
            val msg = if (!demo) ProactiveBubbleHost.message else null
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
            if (!demo) RailProactiveBubble(
                anchor = { pidaiAnchor },
                overlayOrigin = { overlayOrigin },
                bubbleView = { msg, maxWidth -> bubbleView(handles, msg, maxWidth, TransformOrigin(0.5f, 1f)) },
            )
        },
        // 搜索、扫一扫是盖满整屏的浮层：共享壳把它们放在最外层，不放进 Scaffold 的内容区
        overlays = { handles ->
            // 小岱的历史对话侧栏和设置页：盖住顶栏和底栏
            if (selectedTab() == BottomTab.PIDAI) agentHeader.overlays.Content()
            QrLoginReveal(qr, scan, router, screenCornerPx)
        },
        sheets = sheets,
        onBack = { onMainBack(qr, search, tabs, bar, selectedTab, lastBackPressTime, onExit) },
        restoring = isRestoring,
        restoreStep = restoreStep,
        page = { shellPage, insets ->
            SideEffect { MobileBriefMessageDock.clearance = insets.messageClearance }
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) ProactiveBubbleHost.clear()
                    }
                }
            }) {
                val frame = { scroll: CouiTopBarScrollBehavior -> PageFrame(insets.contentTopPadding, insets.bottomBarReserve, scroll) }
                // 原生五格各一个分支（判据是格 id：BottomTab 是存盘与启动意图按它认的那个名字），
                // 其余是用户放上来的子页（`else`）。手机端的 `shellPage.tab` 不会为 null
                when (shellPage.tab?.id) {
                    BottomTab.HOME.name -> pages.home(
                        HomeTabFrame(
                            insets = insets,
                            searching = search.expanded,
                            searchBar = homeSearchContent,
                            searchResults = homeSearchBody,
                            topActions = {
                                HomeTopActions(
                                    onInbox = { source -> openMainInbox(router, source) },
                                    // 搜索钮展开时，右侧铃铛按同一进度渐小、渐淡让位；
                                    // 收起时反过来长回来。
                                    progress = { search.state.progress },
                                    searchButton = {
                                        com.xjtu.toolbox.ui.glass.coui.TopAppBarSearchButton(
                                            state = search.state,
                                            style = search.style,
                                            onClick = search::open,
                                            contentDescription = "搜索",
                                        )
                                    },
                                    searching = search.expanded,
                                    showInboxBadge = !demo,
                                )
                            },
                        ),
                    )
                    BottomTab.PIDAI.name -> pages.agent(frame(agentScrollBehavior), agentHeader)
                    BottomTab.COURSES.name -> pages.schedule(frame(coursesScrollBehavior), scheduleHeader)
                    BottomTab.TOOLS.name -> pages.study?.page?.invoke(frame(toolsScrollBehavior))
                    // 只有“我的”打开扫一扫。避免缩放其他页面的玻璃按钮和投影。
                    BottomTab.PROFILE.name -> Box(Modifier.fillMaxSize().graphicsLayer {
                        val scale = lerp(1f, ButtonZoom.RECEDE_SCALE, qr.progress.value)
                        scaleX = scale
                        scaleY = scale
                    }) {
                        pages.profile(frame(profileScrollBehavior))
                    }
                    else -> bar.firstOrNull { it.id == shellPage.tab?.id && (!demo || isDemoTabAvailable(it)) }?.route?.let { route ->
                        RouteTabPage(route, insets, host) { pages.route(route) { tabs.select(BottomTab.HOME) } }
                    }
                }
            }
        },
    )
    }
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
    haptics: HapticsController,
    demo: Boolean,
): PidaiActions {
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
        haptics.click()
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
                haptics.click()
                ProactiveBubbleHost.clear()
                tabs.selectedId = tab.id
            }
        } else {
            if (tab.id != selectedBarTab().id) haptics.click()
            ProactiveBubbleHost.clear()
            tabs.selectedId = tab.id
        }
    }
    return PidaiActions(onTap, onHoldStart, onSelectTab)
}

/** 顶栏扫一扫：能走一镜到底就从这颗圆钮长成独立的整屏扫码页，否则从圆钮长出整屏浮层。 */
private fun openQrScan(source: ZoomOrigin, router: AppRouter, qr: QrReveal, scan: MobileScan, density: Density) {
    if (!router.canOpen(AppRoute.QrScan)) return
    ProactiveBubbleHost.clear()
    val from = source.boundsInWindow()
    val card = from?.let { SeamlessCardSource(it, with(density) { (it.width / 2f).toDp() }) }
    // 不支持、关掉了、开不了、拿不到起点：都是原来那颗圆钮长出来的整屏浮层，不退成普通压栈
    scan.open(card) {
        qr.source = source
        qr.show = true
    }
}

@Composable
private fun QrLoginReveal(qr: QrReveal, scan: MobileScan, router: AppRouter, screenCornerPx: Float) {
    RevealOverlay(
        visible = qr.show,
        source = qr.source,
        progress = qr.progress,
        screenCornerPx = screenCornerPx,
    ) {
        // 浮层退出动画播完才离开组合，期间继续暂停旧版系统壁纸。
        DisposableEffect(Unit) {
            scan.onOverlayChanged(true)
            onDispose { scan.onOverlayChanged(false) }
        }
        scan.page(
            { qr.show = false },
            // 图书馆座位码：进图书馆页并定位到这个座位
            { seat ->
                qr.show = false
                LibraryFocus.request(seat)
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
    lastBackPressTime: MutableLongState,
    onExit: (() -> Unit)?,
) {
    when {
        qr.show -> qr.show = false
        search.expanded -> search.cancel()
        // 先退回上一格（当前页缩回自己的按钮）；没有历史了再回首页
        tabs.back(bar.mapTo(HashSet()) { it.id }) -> Unit
        selectedTab() != BottomTab.HOME -> tabs.jumpHome()
        onExit == null -> Unit
        else -> {
            val now = Clock.System.now().toEpochMilliseconds()
            if (now - lastBackPressTime.longValue < 2000) {
                onExit()
            } else {
                lastBackPressTime.longValue = now
                showBriefMessage("再按一次返回退出")
            }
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

private fun openMainInbox(router: AppRouter, inbox: ZoomOrigin) {
    if (!router.canOpen(AppRoute.Inbox)) return
    // 收纳页以这颗圆钮为支点放大（转场按圆形起点走 ButtonZoom，面板上画的是圆钮每帧的真实画面）；
    // 交给宿主决定走 KIT 还是 Compose 放大，两条路都以这颗圆钮为起点
    inbox.openSeamless(AppRoute.Inbox) { router.open(AppRoute.Inbox) }
}
