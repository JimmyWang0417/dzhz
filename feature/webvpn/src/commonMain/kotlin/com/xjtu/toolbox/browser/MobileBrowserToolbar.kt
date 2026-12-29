package com.xjtu.toolbox.browser

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.webvpn.l10n.WebVpnStrings
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassToolbarActionButton

/** The browser chrome stays in Compose. The host handles renderer and system operations. */
@Composable
fun MobileBrowserToolbar(
    currentUrl: String,
    title: String,
    vpn: com.xjtu.toolbox.webvpn.WebVpnCodec,
    isWebVpn: Boolean,
    progress: Float?,
    desktop: Boolean,
    siteDark: Boolean?,
    onClose: () -> Unit,
    onRefresh: () -> Unit,
    onToggleDesktop: () -> Unit,
    onToggleSiteDark: (() -> Unit)?,
    onShare: () -> Unit,
    onAskAgent: (() -> Unit)?,
    onUseWebVpn: (() -> Unit)?,
    onExternal: () -> Unit,
    onMenuExpandedChange: (Boolean) -> Unit = {},
    opensOriginalEntry: Boolean = false,
) {
    val strings = WebVpnStrings.current
    val common = CommonStrings.current
    val host = remember(currentUrl, vpn) { browserDisplayHost(currentUrl, vpn) }
    var menuOpen by remember { mutableStateOf(false) }
    Box(Modifier.background(DzhzTheme.colors.page), propagateMinConstraints = true) {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassToolbarActionButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = common.close)
                }
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (host.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (currentUrl.startsWith("https://")) {
                            Icon(
                                Icons.Default.Lock, contentDescription = null,
                                tint = DzhzTheme.colors.muted,
                                modifier = Modifier.size(11.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            host,
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            maxLines = 1,
                        )
                        if (isWebVpn) {
                            Spacer(Modifier.width(4.dp))
                            Tag("WebVPN")
                        }
                    }
                }
                Box {
                    GlassIconMenu(
                        expanded = menuOpen,
                        onExpandedChange = { menuOpen = it; onMenuExpandedChange(it) },
                        icon = { Icon(Icons.Default.MoreHoriz, contentDescription = common.more) },
                    ) {
                        option(common.refresh, icon = Icons.Default.Refresh, onClick = onRefresh)
                        option(
                            if (desktop) strings.switchToMobile else strings.desktopSite,
                            icon = Icons.Default.DesktopWindows,
                            onClick = onToggleDesktop,
                        )
                        val isWeb = currentUrl.startsWith("http")
                        if (isWeb && siteDark != null && onToggleSiteDark != null) {
                            option(
                                if (siteDark) strings.siteDarkOff else strings.siteDarkOn,
                                icon = if (siteDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                onClick = onToggleSiteDark,
                            )
                        }
                        if (isWeb) {
                            option(strings.actionShare, icon = Icons.Default.Share, onClick = onShare)
                            if (onAskAgent != null) option(strings.askAgent, icon = Icons.Default.SmartToy, onClick = onAskAgent)
                            if (onUseWebVpn != null) option(strings.openViaWebvpn, icon = Icons.Default.VpnKey, onClick = onUseWebVpn)
                            option(
                                if (opensOriginalEntry) strings.openOriginalInSystemBrowser else strings.openInExternalBrowser,
                                icon = Icons.AutoMirrored.Filled.OpenInNew,
                                onClick = onExternal,
                            )
                        }
                    }
                }
            }
            // Reserve the same height when loading finishes to avoid shifting the webpage.
            Box(Modifier.fillMaxWidth().height(2.dp)) {
                if (progress != null) {
                    ProgressLine(progress.coerceIn(0f, 1f), Modifier.fillMaxWidth(), height = 2.dp, trackColor = Color.Transparent)
                }
            }
        }
    }
}

@Composable
fun BrowserLeaveDialog(show: Boolean, message: String?, stay: () -> Unit, leave: () -> Unit) {
    val strings = WebVpnStrings.current
    io.github.dzhz.ui.overlay.RoundDialog(
        show = show, title = strings.leaveDialogTitle, summary = message, onDismissRequest = stay,
    ) {
        DialogButtons(strings.leaveDialogConfirm, leave, cancel = strings.leaveDialogStay, onCancel = stay, danger = true)
    }
}

@Composable
fun MobileBrowserError(
    message: String,
    retry: () -> Unit,
    openOriginal: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val strings = WebVpnStrings.current
    io.github.dzhz.ui.feedback.ErrorState(
        message, retry, modifier,
        secondaryAction = if (openOriginal == null) null else {
            { PillButton(strings.openOriginalInSystemBrowser, openOriginal) }
        },
    )
}
