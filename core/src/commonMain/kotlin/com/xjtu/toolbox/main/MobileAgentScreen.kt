package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.*
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import kotlinx.coroutines.launch

@Composable
fun AgentAppearancePreferences(
    host: AgentHost,
    pushPreferences: (@Composable () -> Unit)? = null,
) {
    MobilePidaiAppearancePanel(
        supportsPersona = host.visibleChatTransport == null || host.supportsPersona,
        pushPreferences = pushPreferences,
    )
}

@Composable
fun MobilePidaiPushPreferences(
    onScheduleSync: () -> Unit = {},
    extra: (@Composable () -> Unit)? = null,
) {
    androidx.compose.foundation.layout.Column(
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(10.dp),
    ) {
        ProactiveLevelPicker(
            summary = {
                when (it) {
                    ProactiveLevel.OFF -> CoreStrings.current.agentProactiveOff
                    ProactiveLevel.LOW -> CoreStrings.current.agentProactiveLow
                    ProactiveLevel.STANDARD -> CoreStrings.current.agentProactiveStandard
                }
            },
            onPicked = { onScheduleSync() },
        )
        extra?.invoke()
        top.yukonga.miuix.kmp.basic.Text(
            CoreStrings.current.mobileAgentScreenBackgroundTasksUseApiKey(PidaiTaskBudget.DAILY_BUDGET),
            style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.footnote1,
            color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary,
        )
    }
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
    scrollBehavior: GlassTopBarScrollBehavior?,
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

@Composable
fun rememberMobileAgentImagePicker(
    key: Any?,
    isCurrent: () -> Boolean,
    pickImages: suspend (Int, (List<String>) -> Unit) -> Unit,
): AgentImagePicker {
    val pickerScope = androidx.compose.runtime.rememberCoroutineScope()
    var choosing by androidx.compose.runtime.remember(key) { androidx.compose.runtime.mutableStateOf(false) }
    return AgentImagePicker { room, onPicked ->
        if (!choosing && isCurrent()) {
            choosing = true
            pickerScope.launch {
                try {
                    pickImages(room, onPicked)
                } catch (cancel: kotlinx.coroutines.CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    onPicked(emptyList())
                } finally {
                    choosing = false
                }
            }
        }
    }
}

@Composable
fun MobileHoverAgentContent(
    host: AgentHost,
    imagePicker: AgentImagePicker,
    voiceInput: AgentVoiceInput?,
    session: AgentChatSession?,
    onNavigate: (AppRoute) -> Unit,
    onClose: () -> Unit,
    onToolNavigate: ((AppRoute) -> Boolean)?,
    appearanceSection: (@Composable () -> Unit)?,
    pushPreferences: (@Composable () -> Unit)?,
) {
    val hoverHeader = androidx.compose.runtime.remember { AgentPageHeader() }
    MobileAgentScreen(
        heroLine = ProactiveBubbleHost.heroLine,
        heroPokes = ProactiveBubbleHost.heroPokes,
        host = host,
        onNavigate = { route -> onClose(); onNavigate(route) },
        extraBottomPadding = 0.dp,
        onToolNavigate = onToolNavigate,
        imagePicker = imagePicker,
        voiceInput = voiceInput,
        header = hoverHeader,
        scrollBehavior = null,
        session = session,
        contentTopPadding = 0.dp,
        appearanceSection = appearanceSection,
        pushPreferences = pushPreferences,
    )
}

