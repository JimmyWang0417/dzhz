package com.xjtu.toolbox.main

import com.xjtu.toolbox.core.l10n.CoreStrings
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import com.xjtu.toolbox.agent.AgentForward
import com.xjtu.toolbox.agent.AgentPendingPrompt
import com.xjtu.toolbox.browser.BrowserPreferences
import com.xjtu.toolbox.browser.MobileBrowserError
import com.xjtu.toolbox.browser.MobileBrowserToolbar
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.rememberShareLink
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.theme.LocalIsDarkTheme
import com.xjtu.toolbox.webvpn.WebVpnCodec
import kotlinx.coroutines.flow.first

interface MobileEmbeddedBrowserPage {
    val url: String
    val title: String
    val progress: Float?
    val desktop: Boolean
    val siteDark: Boolean
    val canUseVpn: Boolean
    val publicEntry: String?
    val parent: MobileEmbeddedBrowserPage? get() = null
    val hasParent: Boolean get() = parent != null
    var menuOpen: Boolean
    val failure: String?
    var bounds: Rect
    val attempt: Int
    val requestedLink: String?
    val actionLocation: String

    fun current(): Boolean
    suspend fun show(): Boolean
    fun takeLink(): String?
    fun updateArea(darkTheme: Boolean)
    fun actionUrl(vpn: WebVpnCodec): String?
    fun shareTitle(url: String): String
    fun retry()
    fun toggleDesktop()
    fun toggleDark()
}

@Composable
fun MobileEmbeddedBrowser(
    page: MobileEmbeddedBrowserPage,
    isVisible: () -> Boolean,
    ready: Boolean,
    vpn: WebVpnCodec,
    isCurrentAccount: () -> Boolean,
    onBack: () -> Unit,
    onCloseParent: () -> Unit,
    onOpenChild: (String) -> Unit,
    onOpenWithWebVpn: (String) -> Unit,
    onOpenAgent: () -> Unit,
    onExternal: (String) -> Unit,
) {
    val visible = isVisible() && ready
    fun ownsPage() = isVisible() && page.current()
    val darkTheme = LocalIsDarkTheme.current
    // Compose owns Back while the child is mounting or hidden behind an error.
    if (page.hasParent) {
        BackHandler(visible && !page.menuOpen) {
            if (ownsPage()) onCloseParent()
        }
    }
    LaunchedEffect(page, visible, page.attempt) {
        if (!visible) return@LaunchedEffect
        snapshotFlow { page.bounds }.first { !it.isEmpty }
        if (ownsPage() && page.show() && ownsPage()) {
            if (page.hasParent) onCloseParent() else onBack()
        }
    }
    LaunchedEffect(page, page.requestedLink, visible) {
        val link = page.takeLink() ?: return@LaunchedEffect
        if (visible && ownsPage()) onOpenChild(link)
    }
    SideEffect { page.updateArea(darkTheme) }
    val share = rememberShareLink()
    val openOriginal: (() -> Unit)? = page.publicEntry?.let { entry ->
        { if (ownsPage()) onExternal(entry) }
    }
    val displayedUrl = page.actionLocation
    fun useLink(action: (String) -> Unit) {
        if (!ownsPage() || displayedUrl != page.actionLocation) return
        val link = page.actionUrl(vpn)
        if (link != null) action(link)
        else showBriefMessage(CoreStrings.current.browserLinkNotForwardable)
    }
    Column(Modifier.fillMaxSize()) {
        val inVpn = vpn.fromVpnUrl(page.url) != null
        MobileBrowserToolbar(
            currentUrl = page.url,
            title = page.title,
            vpn = vpn,
            isWebVpn = inVpn,
            progress = page.progress,
            desktop = page.desktop,
            siteDark = BrowserPreferences.darkChoice(page.url, darkTheme, page.siteDark),
            onClose = { if (ownsPage()) onBack() },
            onRefresh = page::retry,
            onToggleDesktop = page::toggleDesktop,
            onToggleSiteDark = page::toggleDark,
            onShare = { useLink { share(page.shareTitle(it), it) } },
            onAskAgent = {
                useLink { link ->
                    AgentPendingPrompt.offer(AgentPendingPrompt.Pending(
                        AgentForward.webPageQuestion(page.shareTitle(link), link, includeLink = true),
                        draftOnly = true, isCurrent = isCurrentAccount,
                    ))
                    onOpenAgent()
                }
            },
            onUseWebVpn = if (page.canUseVpn && !inVpn) {
                { useLink { url -> onOpenWithWebVpn(vpn.toVpnUrl(url)) } }
            } else null,
            onExternal = openOriginal ?: { useLink(onExternal) },
            opensOriginalEntry = openOriginal != null,
            onMenuExpandedChange = { page.menuOpen = it },
        )
        Box(
            Modifier.fillMaxWidth().weight(1f).onGloballyPositioned {
                page.bounds = it.boundsInWindow()
            },
        ) {
            page.failure?.let { message ->
                MobileBrowserError(message, page::retry, openOriginal, Modifier.fillMaxSize())
            }
        }
    }
}

/** Reserves a Compose layout box and forwards window bounds + visibility to a native overlay surface. */
@Composable
fun MobileBoundsSurface(
    modifier: Modifier,
    visible: Boolean,
    onBoundsAndVisibility: (Rect, Boolean) -> Unit,
    onDisposeSurface: () -> Unit,
) {
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Box(modifier.onGloballyPositioned { bounds = it.boundsInWindow() })
    SideEffect { onBoundsAndVisibility(bounds, visible) }
    DisposableEffect(Unit) { onDispose { onDisposeSurface() } }
}
