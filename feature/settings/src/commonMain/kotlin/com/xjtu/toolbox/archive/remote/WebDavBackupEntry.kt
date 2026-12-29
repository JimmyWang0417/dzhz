package com.xjtu.toolbox.archive.remote

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.settings.LocalSettingsOverlayHost
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.lists.ArrowPreference
import kotlinx.coroutines.CoroutineScope

/**
 * 设置页的「WebDAV 云端备份」入口。
 *
 * 在设置页内通过 [LocalSettingsOverlayHost] 推入独立全屏二级页 [WebDavBackupScreen]。
 */
@Composable
fun WebDavBackupPreference(
    host: RemoteBackupHost,
    scope: CoroutineScope,
    onRestored: () -> Unit = {},
) {
    var localTick by remember(host) { mutableIntStateOf(0) }
    val proxyRevision = host.proxySyncActions?.configRevision ?: 0
    val record = remember(host, proxyRevision, localTick) { host.store.load() }
    val overlayHost = LocalSettingsOverlayHost.current
    val overlayKey = remember { "webdav_backup" }
    var fallbackOpen by remember { mutableStateOf(false) }

    val hostNow by rememberUpdatedState(host)
    val scopeNow by rememberUpdatedState(scope)
    val restoredNow by rememberUpdatedState(onRestored)

    val pageContent: @Composable (onBack: () -> Unit) -> Unit = remember {
        { onBack ->
            WebDavBackupScreen(
                host = hostNow,
                scope = scopeNow,
                onConfigChanged = { localTick++ },
                onRestored = { restoredNow() },
                onBack = onBack,
            )
        }
    }

    LaunchedEffect(overlayHost, overlayKey, pageContent) {
        overlayHost?.updateIfOpen(overlayKey, pageContent)
    }
    DisposableEffect(overlayHost, overlayKey) {
        onDispose { overlayHost?.close(overlayKey) }
    }

    ArrowPreference(
        title = SettingsStrings.current.webdavTitle,
        summary = backupPreferenceSummary(record),
        startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
        onClick = {
            localTick++
            if (overlayHost != null) overlayHost.open(overlayKey, pageContent)
            else fallbackOpen = true
        },
    )

    if (overlayHost == null && fallbackOpen) {
        BackHandler(enabled = true) { fallbackOpen = false }
        pageContent { fallbackOpen = false }
    }
}
