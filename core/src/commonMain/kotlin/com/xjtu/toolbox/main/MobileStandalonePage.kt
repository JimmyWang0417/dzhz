package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.xjtu.toolbox.agent.AgentOverlays
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ScheduleHost
import com.xjtu.toolbox.schedule.ScheduleScreen
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.xjtu.toolbox.ui.components.AppPageScaffold
import com.xjtu.toolbox.ui.components.BackButton
import com.xjtu.toolbox.ui.glass.*

/**
 * 压栈页的骨架：玻璃顶栏 + 内容区（玻璃风格铺到顶栏下，顶部留白交给页面自己放进列表）。
 * 内容区已垫过的 inset 标成已消费，页面里再按导航条留白不会重复。
 */
@Composable
fun MobileStandalonePage(
    topBar: @Composable (glass: LayerBackdrop?) -> Unit,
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
                .then(if (com.xjtu.toolbox.agent.LocalAgentPanel.current?.collapsed == true) Modifier else Modifier.glassSource(glass)),
        ) {
            CompositionLocalProvider(LocalTabBottomPadding provides 0.dp) {
                content(glassTop, padding.calculateBottomPadding())
            }
        }
    }
}

/** One instance per chat surface. Never retain page actions in a different chat or account. */
class AgentPageHeader {
    var title by mutableStateOf("")
        private set
    var navIcon by mutableStateOf<(@Composable () -> Unit)?>(null)
        private set
    var actions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
        private set
    val overlays = AgentOverlays()
    val onTitleChange: (String) -> Unit = { title = it }
    val onNavIconChange: ((@Composable () -> Unit)?) -> Unit = { navIcon = it }
    val onActionsChange: ((@Composable RowScope.() -> Unit)?) -> Unit = { actions = it }
}

/** A tab uses the shell header and its full-window overlay slot. The standalone page owns both. */
@Composable
fun MobileAgentPage(
    scrollBehavior: CouiTopBarScrollBehavior,
    onBack: () -> Unit,
    inHoverPanel: Boolean = false,
    tabHeader: AgentPageHeader? = null,
    tabTopPadding: Dp = 0.dp,
    content: @Composable (AgentPageHeader, Dp) -> Unit,
) {
    if (tabHeader != null) {
        content(tabHeader, tabTopPadding)
        return
    }
    val header = remember { AgentPageHeader() }
    val panel = com.xjtu.toolbox.agent.LocalAgentPanel.current
    Box(Modifier.fillMaxSize()) {
        MobileStandalonePage(
            insets = if (panel != null) WindowInsets(0) else null,
            topBar = { glass ->
                if (panel?.collapsed != true) CouiPageTopAppBar(
                    title = header.title,
                    pinned = header.title.isBlank(),
                    color = glassBarColor(glass),
                    scrollBehavior = scrollBehavior,
                    pageBackdrop = couiPageBackdropFor(glass),
                    navigationIcon = {
                        val customNav = header.navIcon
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
                    actions = { header.actions?.invoke(this) },
                )
            },
        ) { topPadding, _ -> content(header, topPadding) }
        header.overlays.Content()
    }
}

class ScheduleHeader {
    var actions by mutableStateOf<(@Composable RowScope.() -> Unit)?>(null)
        internal set
    var bottomContent by mutableStateOf<(@Composable () -> Unit)?>(null)
        internal set
}

/** The tab borrows the shell header. A pushed schedule owns its header and back button. */
@Composable
fun MobileSchedulePage(
    host: ScheduleHost,
    scrollBehavior: CouiTopBarScrollBehavior,
    contentTopPadding: Dp,
    contentBottomPadding: Dp,
    onNavigate: (AppRoute) -> Unit,
    header: ScheduleHeader,
    wallpaperEditor: (@Composable (List<CourseItem>, Int, () -> Unit) -> Unit)?,
    systemCalendarPanel: (@Composable ((String) -> Unit, (() -> Unit)?, () -> Unit) -> Unit)?,
    onAuthExpiredBack: () -> Unit = {},
    standaloneBack: (() -> Unit)? = null,
) {
    val content: @Composable (Dp) -> Unit = { inset ->
        Box(Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection)) {
            ScheduleScreen(
                host = host, onBack = onAuthExpiredBack, onNavigate = onNavigate,
                contentTopPadding = inset, contentBottomPadding = contentBottomPadding,
                topAppBarScrollBehavior = scrollBehavior,
                onActionsChange = { header.actions = it }, onBottomContentChange = { header.bottomContent = it },
                wallpaperEditor = wallpaperEditor, systemCalendarPanel = systemCalendarPanel,
            )
        }
    }
    if (standaloneBack == null) content(contentTopPadding)
    else StandaloneSchedule(header.actions, header.bottomContent, scrollBehavior, standaloneBack, content)
}

@Composable
fun StandaloneSchedule(
    actions: (@Composable RowScope.() -> Unit)?,
    bottomContent: (@Composable () -> Unit)?,
    scrollBehavior: CouiTopBarScrollBehavior,
    onBack: () -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    MobileStandalonePage(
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
    ) { topPadding, _ -> content(topPadding) }
}
