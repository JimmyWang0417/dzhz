package com.xjtu.toolbox.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.glass.CouiTopBarScrollBehavior

@Composable
fun AgentAppearancePreferences(host: AgentHost) {
    MobilePidaiAppearancePanel(supportsPersona = host.visibleChatTransport == null || host.supportsPersona)
}

@Composable
fun MobileAgentScreen(
    host: AgentHost,
    header: AgentPageHeader,
    heroLine: String?,
    heroPokes: Int,
    onNavigate: (AppRoute) -> Unit,
    extraBottomPadding: Dp,
    contentTopPadding: Dp,
    scrollBehavior: CouiTopBarScrollBehavior?,
    imagePicker: AgentImagePicker,
    voiceInput: AgentVoiceInput?,
    contentModifier: Modifier = Modifier,
    session: AgentChatSession? = null,
    localPromptInbox: AgentPendingPrompt.LocalInbox? = null,
    onToolNavigate: ((AppRoute) -> Boolean)? = null,
    appearanceSection: (@Composable () -> Unit)? = { AgentAppearancePreferences(host) },
    pushPreferences: (@Composable () -> Unit)? = null,
) {
    val inPanel = LocalAgentPanel.current != null
    AgentScreen(
        host = host, session = session, imagePicker = imagePicker, voiceInput = voiceInput,
        contentModifier = contentModifier, onNavigate = onNavigate, onToolNavigate = onToolNavigate,
        extraBottomPadding = extraBottomPadding, contentTopPadding = contentTopPadding,
        scrollBehavior = scrollBehavior, localPromptInbox = localPromptInbox,
        onTitleChange = header.onTitleChange, onActionsChange = header.onActionsChange,
        onNavIconChange = header.onNavIconChange, overlays = header.overlays,
        hero = { title, facts, now ->
            if (inPanel) agentWelcomePlainHero(title, facts, now)
            else PidaiHero(title, facts, now, heroLine, heroPokes)
        },
        pokeWhisper = { if (!inPanel) PokeWhisper(heroLine, heroPokes, it) },
        appearanceSection = appearanceSection, pushPreferences = pushPreferences,
    )
}
