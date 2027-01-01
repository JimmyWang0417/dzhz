package com.xjtu.toolbox.main

import com.xjtu.toolbox.platform.Brief
import com.xjtu.toolbox.platform.showBrief
import androidx.compose.ui.layout.positionInWindow
import io.github.dzhz.ui.overlay.LocalOverlayHost
import com.xjtu.toolbox.nav.rememberSeamlessOpen
import com.xjtu.toolbox.nav.SeamlessOpen
import com.xjtu.toolbox.shell.SideBubble
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.PidaiOrb
import com.xjtu.toolbox.agent.PidaiStage
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.ProactiveMessage
import com.xjtu.toolbox.agent.ProactiveRules
import com.xjtu.toolbox.core.l10n.CoreStrings
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.home.HomeHost
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.nav.ButtonZoom
import com.xjtu.toolbox.nav.MobilePageHost
import io.github.dzhz.ui.nav.ZoomOrigin
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.shell.AppShell
import com.xjtu.toolbox.shell.BarBubbleSlot
import com.xjtu.toolbox.shell.ShellBarAccessoryForm
import com.xjtu.toolbox.shell.ShellHandles
import com.xjtu.toolbox.shell.ShellNavState
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.shell.ShellProactiveBubble
import com.xjtu.toolbox.shell.ShellTab
import io.github.dzhz.ui.HapticsController
import io.github.dzhz.ui.page.LocalPageVisible
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.live.rememberGlassCollapsingAppBarState
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.adaptive.isWideLayout
import io.github.dzhz.ui.rememberHaptics
import kotlinx.coroutines.delay

/** 首页那一格要画进自己内容里的几样：首页没有主顶栏，搜索框和右上角的圆钮都在页面里。 */
class HomeTabFrame(
    val insets: ShellPageInsets,
    /** 搜索是不是打开着。 */
    val searching: Boolean,
    val searchBar: @Composable () -> Unit,
    val searchResults: @Composable (topPadding: Dp, home: HomeHost) -> Unit,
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

/** 主界面（返回栈栈底）：底栏或宽屏的竖向胶囊，加上用户选的那几格（见 [BottomBarTabs]）。 */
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
    isLoggedIn: Boolean,
    accountCount: Int,
    glassStyle: Boolean,
    /** 宽屏的竖向胶囊停在右边，否则左边。 */
    sideOnRight: Boolean = false,
    /** 把屏幕隔开的折痕、铰链，窗口坐标。 */
    fold: Rect? = null,
    screenCornerPx: Float,
    isRestoring: Boolean,
    restoreStep: String,
    /** 在首页再按一次返回能不能离开应用；iOS 不能，在首页按返回不做事。 */
    canExit: Boolean,
    /** 壳级弹层（反馈邀请、密码失效提示）。 */
    sheets: @Composable () -> Unit,
) {
    val agentEnabled = com.xjtu.toolbox.settings.SettingsStore().agentEnabled
    val demo = host.isDemo
    val density = LocalDensity.current
    val language = AppLocale.current
    val shellTabs = remember(bar, language) { mobileShellTabs(bar) }
    LaunchedEffect(bar) { tabs.bar = bar }

    // 选中格一律在用到它的地方现读（导航状态、回调、气泡与浮层插槽），不在这一层读：
    // 这一层一重组，这里定义的每个插槽都会失效，常驻的几页连同顶栏全部重跑一遍。
    val selectedBarTab: () -> BarTab = { bar.selectedOf(tabs.selectedId) }
    /** 选中的原生格；选中的是放上来的子页时为 null。 */
    val selectedTab: () -> BottomTab? = { selectedBarTab().core }
    // 刚把当前这格移出底栏时回首页（画面先按首页画，状态随后跟上）
    LaunchedEffect(bar) {
        snapshotFlow { bar.selectedOf(tabs.selectedId).id }.collect { if (it != tabs.selectedId) tabs.select(it) }
    }
    val search = rememberHomeSearch()
    val homeSearchContent: @Composable () -> Unit = {
        MainHomeSearchBar(search.state, search.style, search.query, { search.query = it },
            search.expanded, { search.keyboard?.hide() }, search::cancel)
    }
    val homeSearchBody: @Composable (Dp, HomeHost) -> Unit = { top, home -> HomeSearchResults(top, search, router, searchHost, home) }
    // 只在首页自己在最上面时拦返回：搜索页留在下面时，返回归上面那一页
    BackHandler(enabled = search.expanded && LocalPageVisible.current.value) { search.cancel() }
    LaunchedEffect(bar) {
        snapshotFlow { selectedTab() }.collect { if (it != BottomTab.HOME) search.expanded = false }
    }

    // ── 各 Tab 独立的滚动折叠状态 ──
    val coursesScrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 学辅和日程/我的共用同一个大标题顶栏，折叠状态由这里持有（搜索框的阴影进度要读它），
    // 行为照样走统一的位置上报。
    val studyNow by rememberUpdatedState(pages.study)
    val toolsAppBarState = rememberGlassCollapsingAppBarState(canScroll = { studyNow?.canScroll?.invoke() == true })
    val toolsScrollBehavior = rememberGlassTopAppBarScrollBehavior(toolsAppBarState)
    val profileScrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val agentScrollBehavior = rememberGlassTopAppBarScrollBehavior()

    val isWide = isWideLayout()

    // COURSES / PIDAI tab 的标题与顶栏按钮，由各自的页面反向送上来
    val agentHeader = remember { AgentPageHeader() }
    val scheduleHeader = remember { SchedulePageHeader() }

    // 小岱球的大半屏和语音是全局一份（子页悬浮球也用，见 PidaiStage）；切 tab 时收起大半屏
    val pidaiStage = LocalPidaiStage.current
    LaunchedEffect(Unit) { snapshotFlow { tabs.selectedId }.collect { pidaiStage.hover = false } }

    // 在小岱页（大半屏也算）、或任意半屏抽屉盖着底栏时不自动冒泡（会遮输入框 / 被抽屉盖住看不见）。
    // 只拦「还没冒出来的」主动提醒；已经冒出来的剪贴板气泡由安卓的 ClipboardLinkWatcher 在抽屉开着时换成底部消息条。
    val openSheets = LocalOverlayHost.current?.sheets
    LaunchedEffect(bar, openSheets) {
        snapshotFlow {
            selectedTab() == BottomTab.PIDAI || pidaiStage.hover || openSheets?.anyOpen == true
        }.collect { ProactiveBubbleHost.autoSuppressed = it }
    }

    // 只有手动点 tab 才震动，程序切 tab 不震
    val haptics = rememberHaptics()
    val seamless = rememberSeamlessOpen()

    val pidai = rememberPidaiActions(router, tabs, selectedBarTab, pidaiStage, haptics, demo)
    val onSelectTab = pidai.onSelectTab

    // 小岱那一格的自绘（会动的机器人 + 气泡的锚点）；小岱不在栏上时锚点作废
    var pidaiAnchor by remember { mutableStateOf<Rect?>(null) }
    val tabArt = remember(shellTabs) {
        PidaiShellTabArt(
            tabs = shellTabs,
            pidai = PIDAI_TAB,
            onPidaiBoundsChange = { pidaiAnchor = it },
        )
    }

    val navState = remember(shellTabs, router, onSelectTab, accountCount, isLoggedIn) {
        ShellNavState(
            tabs = shellTabs,
            // 当前页 = 选中的那一格指向的那一页（每格与一屏一一对应，见 BarTab.shellTab）
            targetOf = { selectedBarTab().shellTab().target },
            canSelect = { tab -> bar.firstOrNull { it.id == tab.id }?.let(router::canSelect) == true },
            onSelect = onSelectTab,
            signedOut = !isLoggedIn,
        )
    }

    // 新气泡出现时轻震一下
    // 在副作用里读：气泡一出一收（切 tab 也会收）不该让这一层跟着重组
    LaunchedEffect(Unit) {
        snapshotFlow { ProactiveBubbleHost.message?.id }.collect { if (!demo && it != null) haptics.lowTick() }
    }

    // 小岱提醒气泡，底栏版和侧栏版共用这一份，各自只管定位。玻璃采样层从共享壳手里拿
    // （见 `ShellHandles` 与 `LocalGlassBarBackdrop`）。
    val bubbleView: @Composable (ShellHandles, ProactiveMessage, Dp, TransformOrigin) -> Unit =
        { handles, msg, maxWidth, pivot ->
            ShellProactiveBubble(handles, msg, maxWidth, pivot, open = router::open, openAgent = { router.selectTab(BottomTab.PIDAI) })
        }

    // 宽屏气泡定位用：小岱的坐标减去外壳自己的坐标
    var overlayOrigin by remember { mutableStateOf(Offset.Zero) }

    // 学辅 tab 顶栏里的搜索槽。搜索框和排序胶囊绑在一起，都在 COUI 顶栏表面里；
    // 上滑后标题收起，搜索 + 排序一起悬浮在页面顶部。
    val toolsSearchBar: @Composable () -> Unit = { pages.study?.searchBar?.invoke(toolsAppBarState.collapsedFraction) }

    // 写在外壳前面：外壳和页面里的返回（侧栏、编辑态、面板）后注册，先轮到它们
    MainBackHandler(search, tabs, canExit)
    AppShell(
        nav = navState,
        rootModifier = Modifier
            .onGloballyPositioned { overlayOrigin = it.positionInWindow() },
        glassStyle = glassStyle,
        // 系统导航条那一格：玻璃底栏的空隙与浮空占位都按它算（见 ShellLayout）
        bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding(),
        contentWindowInsets = if (isWide) WindowInsets.systemBars.union(WindowInsets.displayCutout) else {
            // 手机：内容铺到屏幕底边，从小白条和玻璃底栏下面滚过；末尾净空由各 tab 自己补
            WindowInsets.systemBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        },
        tabArt = tabArt,
        // 小岱：站在底栏上沿靠右（#557），宽屏从竖向胶囊后面探出来
        barAccessory = { form ->
            if (!agentEnabled) return@AppShell
            // 搜索打开时收起
            val shown = animateFloatAsState(if (search.expanded) 0f else 1f, label = "orbShown")
            PidaiOrb(
                modifier = if (search.expanded) Modifier.pointerInput(Unit) {
                    awaitPointerEventScope { while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() } }
                } else Modifier,
                shown = { shown.value },
                // 子页上的悬浮球接手时由锚点把这颗整颗藏起（同一帧硬切，见 PidaiStageHost）
                anchor = pidaiStage.barAnchor,
                inRail = form == ShellBarAccessoryForm.SIDE,
                motion = pidaiStage.barMotion,
                strolls = form != ShellBarAccessoryForm.SIDE && !search.expanded && !pidaiStage.hover,
                voice = pidaiStage.voice,
                onTap = pidai.onTap,
                onHoldStart = pidai.onHoldStart,
                onHoldEnd = pidaiStage::holdEnd,
                onBoundsChange = { pidaiAnchor = it },
            )
        },
        barAnchor = pidaiStage.dockAnchor.takeIf { agentEnabled },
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
                onScan = { source ->
                    ProactiveBubbleHost.clear()
                    seamless(source, AppRoute.QrScan) { router.open(AppRoute.QrScan) }
                },
                onSettings = { router.open(AppRoute.Settings) },
            )
        },
        barBubble = { handles ->
            if (!agentEnabled) return@AppShell
            val msg = if (!demo) ProactiveBubbleHost.message else null
            if (msg != null && selectedTab() != BottomTab.PIDAI) {
                val screenWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
                // 气泡对准小岱球（它常驻在底栏右边），从球那一点吐出来
                BarBubbleSlot(anchorX = (pidaiStage.barAnchor.boundsInWindow ?: pidaiAnchor)?.center?.x) { pivot ->
                    bubbleView(handles, msg, (screenWidth - 32.dp).coerceAtLeast(200.dp), pivot)
                }
            }
        },
        // 竖向胶囊旁边的气泡
        sideOverlay = { handles ->
            if (!agentEnabled) return@AppShell
            if (!demo && selectedTab() != BottomTab.PIDAI) SideBubble(
                anchor = { pidaiStage.barAnchor.boundsInWindow ?: pidaiAnchor },
                overlayOrigin = { overlayOrigin },
                bubbleView = { msg, maxWidth, pivot -> bubbleView(handles, msg, maxWidth, pivot) },
            )
        },
        sideOnRight = sideOnRight,
        fold = fold,
        // 搜索是盖满整屏的浮层：共享壳把它放在最外层，不放进 Scaffold 的内容区
        overlays = { handles ->
            // 小岱的历史对话侧栏和设置页：盖住顶栏和底栏
            if (selectedTab() == BottomTab.PIDAI) agentHeader.overlays.Content()
        },
        sheets = sheets,
        restoring = isRestoring,
        restoreStep = restoreStep,
        page = { shellPage, insets ->
            SideEffect { BriefMessageDock.clearance = insets.messageClearance }
            Box(Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.changes.any { it.pressed && !it.previousPressed }) ProactiveBubbleHost.clear()
                    }
                }
            }) {
                val frame = { scroll: GlassTopBarScrollBehavior -> PageFrame(insets.contentTopPadding, insets.bottomBarReserve, scroll) }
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
                                    onInbox = { source -> openMainInbox(router, source, seamless) },
                                    // 搜索钮展开时，右侧铃铛按同一进度渐小、渐淡让位；
                                    // 收起时反过来长回来。
                                    searchState = search.state,
                                    searchStyle = search.style,
                                    onSearchExpand = search::open,
                                    searching = search.expanded,
                                    showInboxBadge = !demo,
                                )
                            },
                        ),
                    )
                    BottomTab.PIDAI.name -> pages.agent(frame(agentScrollBehavior), agentHeader)
                    BottomTab.COURSES.name -> pages.schedule(frame(coursesScrollBehavior), scheduleHeader)
                    BottomTab.TOOLS.name -> pages.study?.page?.invoke(frame(toolsScrollBehavior))
                    BottomTab.PROFILE.name -> pages.profile(frame(profileScrollBehavior))
                    else -> bar.firstOrNull { it.id == shellPage.tab?.id && (!demo || isDemoTabAvailable(it)) }?.route?.let { route ->
                        RouteTabPage(route, insets, host) { pages.route(route) { tabs.select(BottomTab.HOME) } }
                    }
                }
            }
        },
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
    val onSelectTab: (ShellTab) -> Unit = { tab ->
        if (tab.id == BottomTab.PIDAI.name) {
            // 底栏上的小岱格是去那一页；已经在那儿就当戳了它一下
            if (selectedBarTab().core == BottomTab.PIDAI) onTap() else {
                haptics.click()
                ProactiveBubbleHost.clear()
                tabs.select(tab.id)
            }
        } else {
            if (tab.id != selectedBarTab().id) haptics.click()
            ProactiveBubbleHost.clear()
            tabs.select(tab.id)
        }
    }
    return PidaiActions(onTap, onHoldStart, onSelectTab)
}

/**
 * 主界面的返回键：先收浮层与搜索，再回原来那格或首页（见 [MainTabState.back]），最后才离开应用。
 *
 * 首页上第一次按只提示；提示的那两秒里不拦返回，第二次交给系统：安卓把应用退到后台、带回桌面的预览，
 * 再打开还在原处。不自己关界面。
 *
 * 单独一个函数：它读选中格和提示状态，变了只重组这里，不带着主界面的插槽重跑。
 */
@Composable
private fun MainBackHandler(search: HomeSearch, tabs: MainTabState, canExit: Boolean) {
    var prompted by remember { mutableStateOf(false) }
    val idleAtHome = tabs.selectedId == BottomTab.HOME.name && !search.expanded
    BackHandler(enabled = !(prompted && idleAtHome)) {
        when {
            search.expanded -> search.cancel()
            tabs.back() -> Unit
            canExit -> {
                prompted = true
                showBrief(Brief.Countdown(CoreStrings.current.exitPromptAgain, EXIT_PROMPT_MS))
            }
        }
    }
    // 过了两秒，或中途去了别处，下一次重新提示
    if (prompted) LaunchedEffect(idleAtHome) {
        if (idleAtHome) delay(EXIT_PROMPT_MS)
        prompted = false
    }
}

private const val EXIT_PROMPT_MS = 2_000L

private fun openMainInbox(router: AppRouter, inbox: ZoomOrigin, seamless: SeamlessOpen) {
    if (!router.canOpen(AppRoute.Inbox)) return
    // 收纳页以这颗圆钮为支点放大（转场按圆形起点走 ButtonZoom，面板上画的是圆钮每帧的真实画面）；
    // 交给宿主决定走 KIT 还是 Compose 放大，两条路都以这颗圆钮为起点
    seamless(inbox, AppRoute.Inbox) { router.open(AppRoute.Inbox) }
}
