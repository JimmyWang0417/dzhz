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
    val host = remember(currentUrl, vpn) { browserDisplayHost(currentUrl, vpn) }
    var menuOpen by remember { mutableStateOf(false) }
    Box(Modifier.background(DzhzTheme.colors.page), propagateMinConstraints = true) {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GlassToolbarActionButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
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
                        icon = { Icon(Icons.Default.MoreHoriz, contentDescription = "更多") },
                    ) {
                        option("刷新", icon = Icons.Default.Refresh, onClick = onRefresh)
                        option(
                            if (desktop) "切回手机版" else "桌面版",
                            icon = Icons.Default.DesktopWindows,
                            onClick = onToggleDesktop,
                        )
                        val isWeb = currentUrl.startsWith("http")
                        if (isWeb && siteDark != null && onToggleSiteDark != null) {
                            option(
                                if (siteDark) "此网站不用深色" else "此网站使用深色",
                                icon = if (siteDark) Icons.Default.LightMode else Icons.Default.DarkMode,
                                onClick = onToggleSiteDark,
                            )
                        }
                        if (isWeb) {
                            option("分享", icon = Icons.Default.Share, onClick = onShare)
                            if (onAskAgent != null) option("问小岱", icon = Icons.Default.SmartToy, onClick = onAskAgent)
                            if (onUseWebVpn != null) option("通过 WebVPN 打开", icon = Icons.Default.VpnKey, onClick = onUseWebVpn)
                            option(if (opensOriginalEntry) OPEN_ORIGINAL else "在外部浏览器打开", icon = Icons.AutoMirrored.Filled.OpenInNew, onClick = onExternal)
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
    io.github.dzhz.ui.overlay.RoundDialog(
        show = show, title = "确认离开？", summary = message, onDismissRequest = stay,
    ) {
        DialogButtons("离开", leave, cancel = "留在页面", onCancel = stay, danger = true)
    }
}

private const val OPEN_ORIGINAL = "用系统浏览器打开原入口"

@Composable
fun MobileBrowserError(
    message: String,
    retry: () -> Unit,
    openOriginal: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    io.github.dzhz.ui.feedback.ErrorState(
        message, retry, modifier,
        secondaryAction = if (openOriginal == null) null else {
            { PillButton(OPEN_ORIGINAL, openOriginal) }
        },
    )
}
