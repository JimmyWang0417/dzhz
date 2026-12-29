package com.xjtu.toolbox.jiaocai1

import io.github.dzhz.ui.lists.VerticalSectionDivider
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.agent.attachTextbookPageImage
import com.xjtu.toolbox.auth.AppLoginState
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.main.AndroidAgentRoutePage
import com.xjtu.toolbox.main.AppRouter
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.plugin.PluginReaderAssistant
import com.xjtu.toolbox.plugin.PluginReaderPresentation
import io.github.dzhz.ui.adaptive.LocalIsWideLayout
import io.github.dzhz.ui.adaptive.isWideLayout
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.app.l10n.AppStrings

@Composable
internal fun AndroidTextbookAgentLayout(
    assistant: PluginReaderAssistant?,
    loginState: AppLoginState,
    router: AppRouter,
    reader: @Composable (Jiaocai1AskAgent?) -> Unit,
) {
    val context = LocalContext.current
    val epoch = AccountContext.switchEpoch
    val inbox = remember(epoch) { AgentPendingPrompt.LocalInbox() }
    val savedPane = rememberSaveableStateHolder()
    var sidebarOpen by rememberSaveable(epoch) { mutableStateOf(false) }
    val currentAssistant by rememberUpdatedState(assistant)
    DisposableEffect(inbox) { onDispose { inbox.clear() } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = isWideLayout() && maxWidth >= 840.dp
        val wideNow by rememberUpdatedState(wide)
        val showSidebar = assistant != null && wide && sidebarOpen
        val sidebarWidth = (maxWidth * 0.42f).coerceIn(340.dp, 520.dp)
        BackHandler(enabled = showSidebar) { sidebarOpen = false }

        val ask: Jiaocai1AskAgent? = if (assistant != null) ask@{ label, loadPage ->
            val account = AccountContext.activeAccountId
            val generation = DemoOptions.generation
            val current = {
                assistant == currentAssistant && epoch == AccountContext.switchEpoch && account == AccountContext.activeAccountId &&
                    generation == DemoOptions.generation && !DemoOptions.isActive()
            }
            val canOpenAgent = { current() && router.canOpen(AppRoute.Agent) }
            if (!canOpenAgent()) return@ask
            val path = prepareTextbookPage(context, account, current, loadPage)
            if (!canOpenAgent()) {
                path?.let { File(it).delete() }
                return@ask
            }
            if (path == null) {
                showFailure(AppStrings.current.jiaocaiPageImageFailed)
                return@ask
            }
            val useSidebar = wideNow && assistant.presentation == PluginReaderPresentation.SidebarOnWide
            val draft = textbookPageDraft(label, path, useSidebar, assistant.prompt, current)
            if (useSidebar) {
                inbox.offer(draft)
                sidebarOpen = true
            } else {
                AgentPendingPrompt.offer(draft)
                router.open(AppRoute.Agent)
            }
        } else null

        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { reader(ask) }
            if (showSidebar) {
                VerticalSectionDivider()
                Box(Modifier.width(sidebarWidth).fillMaxHeight()) {
                    savedPane.SaveableStateProvider(epoch) {
                        CompositionLocalProvider(LocalIsWideLayout provides false) {
                            AndroidAgentRoutePage(
                                loginState = loginState,
                                onNavigate = router::open,
                                onBack = { sidebarOpen = false },
                                localPromptInbox = inbox,
                            )
                        }
                    }
                }
            }
        }
    }
}

private suspend fun prepareTextbookPage(
    context: Context,
    account: String?,
    isCurrent: () -> Boolean,
    loadPage: suspend () -> ByteArray?,
): String? {
    val bytes = loadPage() ?: return null
    currentCoroutineContext().ensureActive()
    if (!isCurrent()) return null

    var path: String? = null
    var ready = false
    try {
        withContext(Dispatchers.IO) {
            path = attachTextbookPageImage(context, bytes, account, isCurrent)
        }
        currentCoroutineContext().ensureActive()
        ready = isCurrent()
        return path.takeIf { ready }
    } finally {
        if (!ready) path?.let { File(it).delete() }
    }
}

internal fun textbookPageDraft(
    pageLabel: String,
    path: String,
    keepSession: Boolean,
    prompt: String = PluginReaderAssistant().prompt,
    isCurrent: () -> Boolean,
): AgentPendingPrompt.Pending = AgentPendingPrompt.Pending(
    text = prompt.replace("{page}", pageLabel),
    draftOnly = true,
    images = listOf(path),
    label = AppStrings.current.jiaocaiPageImageLabel,
    keepSession = keepSession,
    isCurrent = isCurrent,
    abandon = { File(path).delete() },
)
