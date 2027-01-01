package com.xjtu.toolbox.main

import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.AndroidAgentHost
import com.xjtu.toolbox.agent.PidaiAppearancePanel
import com.xjtu.toolbox.agent.rememberAndroidAgentImagePicker
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.demo.DemoScheduleHost
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleScreen
import com.xjtu.toolbox.zyxf.ZyxfSearchHeader
import com.xjtu.toolbox.zyxf.ZyxfBrowseScreen
import com.xjtu.toolbox.zyxf.ZyxfBrowseViewModel
import com.xjtu.toolbox.zyxf.androidZyxfHost

/*
 * 底栏那几格的页在安卓上的内容。外面的骨架（顶栏、返回键、留白）在公共层：
 * 挂在底栏上见 MobileMainScreen，被用户移出底栏后压栈见 StandalonePages。
 */

/** 小岱页（底栏上、压栈、小岱卡片里共用）：Android 这一端的端装配与形象那几块。 */
@Composable
internal fun AndroidAgentScreen(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    frame: PageFrame,
    header: AgentPageHeader,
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
            if (inPanel) com.xjtu.toolbox.agent.agentWelcomePlainHero(title, facts, now) else com.xjtu.toolbox.agent.PidaiHero(title, facts, now)
        },
        // 卡片里它的话从站着的那只身上冒出来，这里不再冒一次
        pokeWhisper = { if (!inPanel) com.xjtu.toolbox.agent.PokeWhisper(it) },
        appearanceSection = if (demo == null) ({ PidaiAppearancePanel { com.xjtu.toolbox.agent.PidaiPushPreferences(inset = 16.dp) } }) else null,
        pushPreferences = if (demo == null) ({ com.xjtu.toolbox.agent.PidaiPushPreferences() }) else null,
        extraBottomPadding = frame.bottomPadding,
        scrollBehavior = frame.scrollBehavior,
        onTitleChange = { header.title = it },
        onActionsChange = { header.actions = it },
        onNavIconChange = { header.navIcon = it },
        overlays = header.overlays,
        onNavigate = onNavigate,
        contentTopPadding = frame.topPadding,
        localPromptInbox = localPromptInbox,
    )
}

/** 移出底栏的小岱。 */
@Composable
internal fun AndroidAgentRoutePage(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
    inHoverPanel: Boolean = false,
    demo: DemoScheduleHost? = null,
    localPromptInbox: com.xjtu.toolbox.agent.AgentPendingPrompt.LocalInbox? = null,
) = AgentRoutePage(onBack, inHoverPanel) { frame, header ->
    AndroidAgentScreen(loginState, onNavigate, frame, header, demo, localPromptInbox)
}

/** 日程页：按钮、标签行由日程页送上来，挂到宿主的顶栏（主顶栏或压栈页自己的）。 */
@Composable
internal fun CoursesTab(
    loginState: AppLoginState,
    demo: DemoScheduleHost? = null,
    onNavigate: (AppRoute) -> Unit,
    frame: PageFrame,
    header: SchedulePageHeader,
) {
    // 日程页的宿主面（本地落盘 / 教务会话 / 分享面板 / 考勤与思源那几档）—— 屏在 `:core`，
    // 这一端只把它认得的那些能力接上去。见 `AppScheduleHost` 那张表。
    val context = androidx.compose.ui.platform.LocalContext.current
    val calendarWriter = com.xjtu.toolbox.calendar.rememberAndroidCalendarWriter()
    val scheduleHost = demo ?: remember(loginState, context, calendarWriter) {
        com.xjtu.toolbox.schedule.AppScheduleHost(context, loginState, calendarWriter)
    }
    Box(Modifier.fillMaxSize().nestedScroll(frame.scrollBehavior.nestedScrollConnection)) {
        ScheduleScreen(
            host = scheduleHost,
            onBack = {},
            onActionsChange = { header.actions = it },
            onBottomContentChange = { header.bottomContent = it },
            contentBottomPadding = frame.bottomPadding,
            contentTopPadding = frame.topPadding,
            topAppBarScrollBehavior = frame.scrollBehavior,
            onNavigate = onNavigate,
            wallpaperEditor = if (demo == null) { courses, week, onDismiss ->
                com.xjtu.toolbox.schedule.ScheduleWallpaperEditor(courses, week, onDismiss)
            } else null,
            systemCalendarPanel = if (demo == null) { onIcs, onExport, onDismiss ->
                val context = LocalContext.current
                val calendar = remember(context) { com.xjtu.toolbox.calendar.SystemCalendar.access(context) }
                com.xjtu.toolbox.schedule.SystemCalendarExtras(calendar, onIcs, onExport, onDismiss)
            } else null,
        )
    }
}

/** 移出底栏的日程。 */
@Composable
internal fun AndroidScheduleRoutePage(
    loginState: AppLoginState,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
    demo: DemoScheduleHost? = null,
) = ScheduleRoutePage(onBack) { frame, header -> CoursesTab(loginState, demo, onNavigate, frame, header) }

/** 移出底栏的学辅资料站。 */
@Composable
internal fun AndroidZyxfRoutePage(onBack: () -> Unit, onLocateDownload: (String) -> Unit, demo: Boolean = false) {
    val context = LocalContext.current
    // 搜索框画在页面顶部的列表里，ViewModel 提到这里只是为了和 tab 共用同一份数据与包名。
    val vm: ZyxfBrowseViewModel = viewModel { ZyxfBrowseViewModel(androidZyxfHost(context, demo)) }
    ZyxfRoutePage(onBack) { frame ->
        ZyxfBrowseScreen(
            vm = vm,
            searchField = { q, change, search -> ZyxfSearchHeader(q, change, search) },
            contentPadding = PaddingValues(bottom = frame.bottomPadding),
            scrollBehavior = frame.scrollBehavior,
            contentTopPadding = frame.topPadding,
            onLocateDownload = onLocateDownload,
        )
    }
}
