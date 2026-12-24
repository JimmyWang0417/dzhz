package com.xjtu.toolbox.main

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.xjtu.toolbox.nav.ZoomOrigin
import com.xjtu.toolbox.shell.*
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior

/** 手机的顶栏、底栏、覆盖层和安全区只有一个装配点。独立页自行处理窗口边距。 */
@Composable
fun MobileMainShell(
    nav: ShellNavState,
    glassStyle: Boolean,
    agent: AgentPageHeader,
    schedule: ScheduleHeader,
    scrollFor: (ShellTab?) -> CouiTopBarScrollBehavior?,
    toolsSearchBar: @Composable () -> Unit,
    onScan: (ZoomOrigin) -> Unit,
    onSettings: () -> Unit,
    page: @Composable (ShellPage, ShellPageInsets) -> Unit,
    barAccessory: @Composable (ShellBarAccessoryForm) -> Unit,
    sheets: @Composable () -> Unit,
    rootModifier: Modifier = Modifier,
    tabArt: ShellTabArt = ShellTabArt.None,
    onBack: (() -> Unit)? = null,
    barBubble: (@Composable (ShellHandles) -> Unit)? = null,
    railOverlay: (@Composable (ShellHandles) -> Unit)? = null,
    overlays: (@Composable (ShellHandles) -> Unit)? = null,
    restoring: Boolean = false,
    restoreStep: String = "",
    barAnchor: com.xjtu.toolbox.ui.overlay.ElementAnchor? = null,
) {
    val insets = mobileShellWindowInsets()
    val showBar = nav.selected != null
    AppShell(
        nav = nav, page = page, pageHost = ShellPageHost.VISITED_TABS,
        glassStyle = glassStyle, rootModifier = rootModifier, tabArt = tabArt,
        showNavigation = showBar, bottomInset = insets.bottomBar,
        contentWindowInsets = if (showBar) insets.content else WindowInsets(0),
        topBar = if (!showBar) null else { tab, _ ->
            MainTopBar(
                selectedTab = BottomTab.of(tab?.id), glassStyle = glassStyle,
                couiScrollBehavior = scrollFor(tab), agent = agent, schedule = schedule,
                toolsSearchBar = toolsSearchBar, onScan = onScan, onSettings = onSettings,
            )
        },
        barAccessory = barAccessory, barAnchor = barAnchor, barBubble = barBubble, railOverlay = railOverlay,
        overlays = { handles ->
            if (BottomTab.of(nav.selected?.id) == BottomTab.PIDAI) agent.overlays.Content()
            overlays?.invoke(handles)
        },
        sheets = { if (showBar) sheets() },
        onBack = onBack, restoring = restoring, restoreStep = restoreStep,
    )
}
