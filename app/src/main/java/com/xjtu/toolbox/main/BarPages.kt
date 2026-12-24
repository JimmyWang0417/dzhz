package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.ui.glass.LocalTabBottomPadding
import com.xjtu.toolbox.agent.AndroidAgentHost
import com.xjtu.toolbox.agent.ProactiveBubbleHost
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.agent.rememberAndroidAgentImagePicker
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.zyxf.ZyxfStandalonePage
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.CouiZyxfSearchHeader
import com.xjtu.toolbox.zyxf.androidZyxfHost
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior

/*
 * 底栏那几格的页，在两种宿主里画：挂在底栏上（MainScreen，顶栏由主界面画），
 * 或被用户移出底栏后作为普通页压栈（下面的 *RoutePage，自带顶栏和返回键）。
 */

/** 小岱页（两种宿主共用）：Android 这一端的端装配与形象那几块。 */
@Composable
internal fun AndroidAgentScreen(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    extraBottomPadding: Dp,
    contentTopPadding: Dp,
    /** 宿主 COUI 大标题顶栏的折叠行为，挂到对话列表上。 */
    scrollBehavior: CouiTopBarScrollBehavior? = null,
    header: AgentPageHeader,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
    localPromptInbox: com.xjtu.toolbox.agent.AgentPendingPrompt.LocalInbox? = null,
) {
    val context = LocalContext.current
    MobileAgentScreen(
        // 端装配与端上资源：`:core` 的小岱只认这条缝（见 AgentHost）
        host = remember(demo) { AndroidAgentHost(context, loginState, demo) },
        // 系统相册挑图（`:app` 的适配器）：`:core` 拿不到 ActivityResultLauncher
        imagePicker = rememberAndroidAgentImagePicker(demo),
        voiceInput = com.xjtu.toolbox.agent.rememberAndroidAgentVoiceInput(),
        contentModifier = if (demo == null) com.xjtu.toolbox.agent.rememberAgentDropTarget() else Modifier,
        heroLine = ProactiveBubbleHost.heroLine, heroPokes = ProactiveBubbleHost.heroPokes,
        appearanceSection = if (demo == null) ({ PidaiAppearancePanel { com.xjtu.toolbox.agent.PidaiPushPreferences() } }) else null,
        pushPreferences = if (demo == null) ({ com.xjtu.toolbox.agent.PidaiPushPreferences() }) else null,
        extraBottomPadding = extraBottomPadding,
        scrollBehavior = scrollBehavior,
        header = header,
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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    MobileAgentPage(scrollBehavior, onBack, inHoverPanel) { header, topPadding ->
        AndroidAgentScreen(
            loginState = loginState,
            onNavigate = onNavigate,
            extraBottomPadding = tabBottomPadding,
            contentTopPadding = topPadding,
            scrollBehavior = scrollBehavior,
            header = header,
            demo = demo,
            localPromptInbox = localPromptInbox,
        )
    }
}

/** 移出底栏的日程：按钮、标签行照样由日程页送上来，挂到自己的顶栏上。 */
@Composable
internal fun ScheduleRoutePage(loginState: AppLoginState, onNavigate: (AppRoute) -> Unit, onBack: () -> Unit,
    demo: com.xjtu.toolbox.demo.DemoScheduleHost? = null,
) {
    val tabBottomPadding = LocalTabBottomPadding.current
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    CoursesTab(
        loginState = loginState, demo = demo, onNavigate = onNavigate,
        scrollBehavior = scrollBehavior, extraBottomPadding = tabBottomPadding,
        contentTopPadding = 0.dp,
        header = remember { ScheduleHeader() }, standaloneBack = onBack,
    )
}

/** 移出底栏的学辅资料站。 */
@Composable
internal fun ZyxfRoutePage(onBack: () -> Unit, onLocateDownload: (String) -> Unit, demo: Boolean = false) {
    val context = LocalContext.current
    val vm: ZyxfBrowseViewModel = viewModel { ZyxfBrowseViewModel(androidZyxfHost(context, demo)) }
    ZyxfStandalonePage(vm, onBack, onLocateDownload) { q, change, submit ->
        CouiZyxfSearchHeader(q, change, submit)
    }
}
