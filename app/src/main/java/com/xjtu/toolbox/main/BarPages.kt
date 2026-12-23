package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.auth.LoginType
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.auth.siteKey
import com.xjtu.toolbox.sharedview.isOnline
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.home.BottomBarTabs
import com.xjtu.toolbox.ui.components.MorphingLoader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.xjtu.toolbox.agent.AgentOverlays
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.AndroidAgentHost
import com.xjtu.toolbox.agent.AndroidPidaiHero
import com.xjtu.toolbox.agent.AndroidPokeWhisper
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.agent.rememberAndroidAgentImagePicker
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.ShellPageInsets
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.glass.LocalOnGlassBar
import com.xjtu.toolbox.ui.glass.LocalTabRoot
import com.xjtu.toolbox.ui.glass.CouiPageTopAppBar
import com.xjtu.toolbox.ui.glass.coui.CouiTopAppBarDefaults
import com.xjtu.toolbox.ui.glass.couiPageBackdropFor
import com.xjtu.toolbox.ui.glass.glassBarColor
import com.xjtu.toolbox.ui.glass.glassSource
import com.xjtu.toolbox.ui.glass.glassTop
import com.xjtu.toolbox.ui.glass.rememberPageGlass
import com.xjtu.toolbox.ui.glass.withoutTop
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.CouiZyxfSearchHeader
import com.xjtu.toolbox.zyxf.androidZyxfHost
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior

/*
 * 底栏那几格的页，在两种宿主里画：挂在底栏上（MainScreen，顶栏由主界面画），
 * 或被用户移出底栏后作为普通页压栈（下面的 *RoutePage，自带顶栏和返回键）。
 */

/**
 * 子页挂到底栏上。子页原本是全屏页：顶栏自带状态栏留白、底部自己让导航条。
 * 底栏占位交给页面的滚动内容，页面继续铺到玻璃底栏下；已由壳处理的 inset 标成已消费。
 * 顶部：壳不画主顶栏、
 * 也不给这一格做跟随位移（`ShellTab.drawsOwnTopBar`），两种风格下页面都从屏幕顶边画起、自己让状态栏。
 *
 * 要登录站点的页先过 [LoginGate]（和压栈的页面同一份门禁）。
 */
@Composable
internal fun RouteTabPage(
    route: AppRoute,
    insets: ShellPageInsets,
    loginState: AppLoginState,
    demo: Boolean = false,
    content: @Composable () -> Unit,
) {
    // 壳的内容区垫了横向 inset；顶部不垫（页面铺到状态栏下，由自己的顶栏让开）；
    // 底部由底栏或 bottomBarReserve 盖住
    val handled = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        .only(WindowInsetsSides.Horizontal)
        .union(WindowInsets.navigationBars)
    Box(
        Modifier
            .fillMaxSize()
            .consumeWindowInsets(handled),
    ) {
        CompositionLocalProvider(
            LocalTabRoot provides true,
            LocalTabBottomPadding provides if (insets.bottomBarReserve > 0.dp) insets.bottomBarReserve + 12.dp else 0.dp,
        ) {
            val type = route.loginType
            val context = androidx.compose.ui.platform.LocalContext.current
            if (demo || type == null) content() else LoginGate(type, BottomBarTabs.label(route),
                cached = route.showsBeforeLogin(loginState.hasCredentials, context.isOnline()),
                loginState = loginState, content = content)
        }
    }
}


/** 小岱页（两种宿主共用）：Android 这一端的端装配与形象那几块。 */
@Composable
internal fun AndroidAgentScreen(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    extraBottomPadding: Dp,
    contentTopPadding: Dp,
    /** 宿主 COUI 大标题顶栏的折叠行为，挂到对话列表上。 */
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    onTitleChange: (String) -> Unit,
    onActionsChange: ((@Composable RowScope.() -> Unit)?) -> Unit,
    onNavIconChange: ((@Composable () -> Unit)?) -> Unit,
    overlays: AgentOverlays,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
    localPromptInbox: com.xjtu.toolbox.agent.AgentPendingPrompt.LocalInbox? = null,
) {
    val context = LocalContext.current
    // 卡片上沿已经站着一只小岱，首屏不再画第二只
    val inPanel = com.xjtu.toolbox.agent.LocalAgentPanel.current != null
    AgentScreen(
        // 端装配与端上资源：`:core` 的小岱只认这条缝（见 AgentHost）
        host = remember(demo) { AndroidAgentHost(context, loginState, demo) },
        // 系统相册挑图（`:app` 的适配器）：`:core` 拿不到 ActivityResultLauncher
        imagePicker = rememberAndroidAgentImagePicker(demo),
        voiceInput = com.xjtu.toolbox.agent.rememberAndroidAgentVoiceInput(),
        contentModifier = if (demo == null) com.xjtu.toolbox.agent.rememberAgentDropTarget() else Modifier,
        // 小岱形象那三块（首屏问候头、戳一下的回应气泡、形象选择）认 `ProactiveBubbleHost` / 形象设置 / `PidaiPokes`
        hero = { title, facts, now ->
            if (inPanel) com.xjtu.toolbox.agent.agentWelcomePlainHero(title, facts, now) else AndroidPidaiHero(title, facts, now)
        },
        // 卡片里它的话从站着的那只身上冒出来，这里不再冒一次
        pokeWhisper = { if (!inPanel) AndroidPokeWhisper(it) },
        appearanceSection = if (demo == null) ({ PidaiAppearancePanel() }) else null,
        pushPreferences = if (demo == null) ({ com.xjtu.toolbox.agent.PidaiPushPreferences() }) else null,
        extraBottomPadding = extraBottomPadding,
        scrollBehavior = scrollBehavior,
        onTitleChange = onTitleChange,
        onActionsChange = onActionsChange,
        onNavIconChange = onNavIconChange,
        overlays = overlays,
        onNavigate = onNavigate,
        contentTopPadding = contentTopPadding,
        localPromptInbox = localPromptInbox,
    )
}

/** 移出底栏的小岱：自带小标题顶栏，屏送上来的导航钮排在返回键后面；半屏面板模式省略重复返回箭头。 */
@Composable
internal fun AgentRoutePage(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
    inHoverPanel: Boolean = false,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
    localPromptInbox: com.xjtu.toolbox.agent.AgentPendingPrompt.LocalInbox? = null,
) {
    val tabBottomPadding = LocalTabBottomPadding.current
    var title by remember { mutableStateOf("") }
    var actions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
    var navIcon by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val overlays = remember { AgentOverlays() }
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val panel = com.xjtu.toolbox.agent.LocalAgentPanel.current
    Box(Modifier.fillMaxSize()) {
    StandalonePage(
        // 小岱卡片自己让开了系统栏；只剩输入栏时不要顶栏
        insets = if (panel != null) WindowInsets(0) else null,
        topBar = { glass ->
            if (panel?.collapsed != true) CouiPageTopAppBar(
                title = title,
                pinned = title.isBlank(),
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = {
                    val customNav = navIcon
                    if (!inHoverPanel || customNav != null) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!inHoverPanel) BackButton(onBack)
                            customNav?.invoke()
                        }
                    }
                },
                actions = { actions?.invoke(this) },
            )
        },
    ) { topPadding, _ ->
        AndroidAgentScreen(
            loginState = loginState,
            onNavigate = onNavigate,
            extraBottomPadding = tabBottomPadding,
            contentTopPadding = topPadding,
            scrollBehavior = scrollBehavior,
            onTitleChange = { title = it },
            onActionsChange = { actions = it },
            onNavIconChange = { navIcon = it },
            overlays = overlays,
            demo = demo,
            localPromptInbox = localPromptInbox,
        )
    }
    overlays.Content()
    }
}

/** 移出底栏的日程：按钮、标签行照样由日程页送上来，挂到自己的顶栏上。 */
@Composable
internal fun ScheduleRoutePage(loginState: AppLoginState, onNavigate: (AppRoute) -> Unit, onBack: () -> Unit,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
) {
    val tabBottomPadding = LocalTabBottomPadding.current
    var actions by remember { mutableStateOf<(@Composable RowScope.() -> Unit)?>(null) }
    var bottomContent by remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    StandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = "日程",
                largeTitle = "日程",
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = { BackButton(onBack) },
                actions = { actions?.invoke(this) },
                bottomContent = {
                    // 分段条和顶栏是一整块玻璃
                    CompositionLocalProvider(com.xjtu.toolbox.ui.glass.LocalOnGlassBar provides (glass != null)) {
                        bottomContent?.invoke()
                    }
                },
            )
        },
    ) { topPadding, _ ->
        CoursesTab(
            loginState = loginState,
            demo = demo,
            onNavigate = onNavigate,
            scrollBehavior = scrollBehavior,
            extraBottomPadding = tabBottomPadding,
            contentTopPadding = topPadding,
            onActionsChange = { actions = it },
            onBottomContentChange = { bottomContent = it },
        )
    }
}

/** 移出底栏的学辅资料站。 */
@Composable
internal fun ZyxfRoutePage(onBack: () -> Unit, onLocateDownload: (String) -> Unit, demo: Boolean = false) {
    val tabBottomPadding = LocalTabBottomPadding.current
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    val context = LocalContext.current
    // 搜索框画在页面顶部的列表里（压栈页没有学辅 tab 那条带搜索的顶栏），
    // ViewModel 提到这里只是为了和 tab 共用同一份数据与包名。
    val vm: ZyxfBrowseViewModel = viewModel { ZyxfBrowseViewModel(androidZyxfHost(context, demo)) }
    StandalonePage(
        topBar = { glass ->
            CouiPageTopAppBar(
                title = ZYXF_TITLE,
                largeTitle = ZYXF_TITLE,
                color = glassBarColor(glass),
                scrollBehavior = scrollBehavior,
                pageBackdrop = couiPageBackdropFor(glass),
                navigationIcon = { BackButton(onBack) },
            )
        },
    ) { topPadding, _ ->
        ZyxfBrowseScreen(
            vm = vm,
            searchField = { q, change, search -> CouiZyxfSearchHeader(q, change, search) },
            contentPadding = PaddingValues(bottom = tabBottomPadding),
            scrollBehavior = scrollBehavior,
            contentTopPadding = topPadding,
            onLocateDownload = onLocateDownload,
        )
    }
}

internal const val ZYXF_TITLE = "仲英学辅资料站"

/**
 * 压栈页的骨架：玻璃顶栏 + 内容区（玻璃风格铺到顶栏下，顶部留白交给页面自己放进列表）。
 * 内容区已垫过的 inset 标成已消费，页面里再按导航条留白不会重复。
 */
@Composable
private fun StandalonePage(
    topBar: @Composable (glass: LayerBackdrop?) -> Unit,
    /** 非空 = 画在别的容器里：系统栏按它让，底色也由容器给。 */
    insets: WindowInsets? = null,
    content: @Composable (topPadding: Dp, bottomPadding: Dp) -> Unit,
) {
    val glass = rememberPageGlass()
    AppPageScaffold(
        topBar = { topBar(glass) },
        containerColor = if (insets != null) androidx.compose.ui.graphics.Color.Transparent else com.xjtu.toolbox.ui.components.pageBackgroundColor,
        contentWindowInsets = insets ?: WindowInsets.systemBars.union(WindowInsets.displayCutout),
    ) { padding ->
        val glassTop = padding.glassTop(glass)
        Box(
            Modifier
                .fillMaxSize()
                .padding(padding.withoutTop(glass))
                .consumeWindowInsets(padding)
                // 小岱卡片只剩输入栏时没有顶栏要采它，也不能铺页面的底色
                .then(if (com.xjtu.toolbox.agent.LocalAgentPanel.current?.collapsed == true) Modifier else Modifier.glassSource(glass)),
        ) {
            CompositionLocalProvider(LocalTabBottomPadding provides 0.dp) {
                content(glassTop, padding.calculateBottomPadding())
            }
        }
    }
}
