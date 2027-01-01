package com.xjtu.toolbox.ios

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.xjtu.toolbox.agent.AgentScreen
import com.xjtu.toolbox.agent.AgentSettingsStandalone
import com.xjtu.toolbox.agent.LocalAgentPanel
import com.xjtu.toolbox.agent.PidaiHero
import com.xjtu.toolbox.agent.PokeWhisper
import com.xjtu.toolbox.agent.agentWelcomePlainHero
import com.xjtu.toolbox.main.AgentPageHeader
import com.xjtu.toolbox.main.PageFrame
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.shell.ShellPidaiSettings

/** 小岱。底栏、压栈的整页、小岱卡片里共用，标题和按钮送给宿主的顶栏画。 */
@Composable
internal fun IosAgentContent(
    workspace: IosWorkspace,
    onNavigate: (AppRoute) -> Unit,
    frame: PageFrame,
    header: AgentPageHeader,
) {
    val host = workspace.agent
    val handoffRev by IosPluginSignals.agentHandoffRevision.collectAsState()
    LaunchedEffect(workspace, handoffRev) {
        ensureIosPluginHost(workspace).consumePendingAgentHandoff()
    }
    // 卡片上沿已经站着一只小岱，首屏不再画第二只
    val inPanel = LocalAgentPanel.current != null
    AgentScreen(
        host = host,
        imagePicker = rememberIosAgentImagePicker(host),
        voiceInput = rememberIosAgentVoice(host),
        extraBottomPadding = frame.bottomPadding,
        scrollBehavior = frame.scrollBehavior,
        onNavigate = onNavigate,
        onTitleChange = { header.title = it },
        onActionsChange = { header.actions = it },
        onNavIconChange = { header.navIcon = it },
        overlays = header.overlays,
        hero = { heading, facts, now ->
            if (inPanel) agentWelcomePlainHero(heading, facts, now) else PidaiHero(heading, facts, now)
        },
        pokeWhisper = { if (!inPanel) PokeWhisper(it) },
        appearanceSection = if (workspace.demo != null) null else ({ ShellPidaiSettings() }),
        contentTopPadding = frame.topPadding,
    )
}

/** 设置里的「小岱」一页。形象是整台设备一份，演示账号不显示。 */
@Composable
internal fun IosAgentSettings(workspace: IosWorkspace, onBack: () -> Unit) {
    AgentSettingsStandalone(
        host = workspace.agent,
        onBack = onBack,
        appearanceSection = if (workspace.demo != null) null else ({ ShellPidaiSettings() }),
    )
}
