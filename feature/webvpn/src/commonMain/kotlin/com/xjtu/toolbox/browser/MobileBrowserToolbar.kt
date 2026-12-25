package com.xjtu.toolbox.browser

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.xjtu.toolbox.ui.glass.CouiIconMenu
import com.xjtu.toolbox.ui.glass.CouiToolbarActionButton
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.basic.ProgressIndicatorDefaults
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
    Surface(color = MiuixTheme.colorScheme.surface) {
        Column(Modifier.statusBarsPadding()) {
            Row(
                Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CouiToolbarActionButton(onClick = onClose) {
                    Icon(Icons.Default.Close, contentDescription = "关闭")
                }
                Column(
                    Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        title,
                        style = MiuixTheme.textStyles.body1,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (host.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                        if (currentUrl.startsWith("https://")) {
                            Icon(
                                Icons.Default.Lock, contentDescription = null,
                                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                                modifier = Modifier.size(11.dp),
                            )
                            Spacer(Modifier.width(3.dp))
                        }
                        Text(
                            host,
                            style = MiuixTheme.textStyles.footnote2,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                            maxLines = 1,
                        )
                        if (isWebVpn) {
                            Spacer(Modifier.width(4.dp))
                            Text(
                                "WebVPN",
                                style = MiuixTheme.textStyles.footnote2,
                                color = MiuixTheme.colorScheme.primary,
                                modifier = Modifier
                                    .background(MiuixTheme.colorScheme.primary.copy(alpha = 0.1f), RoundedCornerShape(4.dp))
                                    .padding(horizontal = 4.dp),
                            )
                        }
                    }
                }
                Box {
                    CouiIconMenu(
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
                    LinearProgressIndicator(
                        progress = progress.coerceIn(0f, 1f),
                        modifier = Modifier.fillMaxWidth(),
                        height = 2.dp,
                        colors = ProgressIndicatorDefaults.progressIndicatorColors(backgroundColor = Color.Transparent),
                    )
                }
            }
        }
    }
}

@Composable
fun BrowserLeaveDialog(show: Boolean, message: String?, stay: () -> Unit, leave: () -> Unit) {
    top.yukonga.miuix.kmp.overlay.OverlayDialog(
        show = show, title = "确认离开？", summary = message, onDismissRequest = stay,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            top.yukonga.miuix.kmp.basic.TextButton("留在页面", { stay() }, modifier = Modifier.fillMaxWidth())
            top.yukonga.miuix.kmp.basic.TextButton("仍要离开", { leave() }, modifier = Modifier.fillMaxWidth())
        }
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
    com.xjtu.toolbox.ui.components.ErrorState(
        message, retry, modifier,
        secondaryAction = if (openOriginal == null) null else {
            { top.yukonga.miuix.kmp.basic.Button(onClick = openOriginal) { Text(OPEN_ORIGINAL) } }
        },
    )
}
