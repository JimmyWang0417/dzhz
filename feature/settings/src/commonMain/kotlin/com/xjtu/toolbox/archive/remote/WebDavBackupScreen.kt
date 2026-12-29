package com.xjtu.toolbox.archive.remote

import io.github.dzhz.ui.controls.Icon
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.background.pageBackgroundColor
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import io.github.dzhz.ui.glass.rememberReportedScrollState
import kotlinx.coroutines.CoroutineScope
import io.github.dzhz.ui.controls.PillButton

/** WebDAV 云端备份独立全屏二级页：未配置/编辑态展示表单，已配置态收起为摘要卡片并突出核心同步操作。 */
@Composable
fun WebDavBackupScreen(
    host: RemoteBackupHost,
    scope: CoroutineScope,
    onConfigChanged: () -> Unit,
    onRestored: () -> Unit = {},
    onBack: () -> Unit,
) {
    val configChangedNow by rememberUpdatedState(onConfigChanged)
    val restoredNow by rememberUpdatedState(onRestored)
    val controller = remember(host, scope) {
        WebDavBackupController(
            host = host,
            scope = scope,
            onConfigChanged = { configChangedNow() },
            onRestored = { restoredNow() },
        )
    }
    val proxyRevision = controller.proxy?.configRevision ?: 0
    val autoSyncState = controller.autoSyncState
    val destinationTested = controller.destinationTested
    val closeScreen = {
        controller.dispose()
        onBack()
    }

    BackHandler(
        enabled = !controller.confirmClear && controller.mergePlan == null && controller.importNote == null,
        onBack = closeScreen,
    )
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    LaunchedEffect(controller) { controller.initialize(proxyRevision) }
    LaunchedEffect(controller, proxyRevision) { controller.onProxyRevisionChanged(proxyRevision) }
    LaunchedEffect(controller) { controller.pollAutoSyncState() }
    LaunchedEffect(controller, proxyRevision, destinationTested, autoSyncState.lastRev) {
        controller.refreshRemoteProfilesIfNeeded()
    }

    val isConfigured = controller.isConfigured
    val canClear = controller.canClear
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = SettingsStrings.current.webdavTitle,
        onBack = closeScreen,
        scrollBehavior = scrollBehavior,
        actions = {
            if (isConfigured || canClear) {
                WebDavTopActionsMenu(controller)
            }
        },
    ) { page ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(pageBackgroundColor)
                .imePadding()
                .overScrollVertical()
                .verticalScroll(rememberReportedScrollState(scrollBehavior)),
        ) {
            Spacer(Modifier.height(page.top + 8.dp))
            Column(
                modifier = Modifier.readableWidth().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (controller.mode == WebDavScreenMode.CONFIGURED) {
                    WebDavConfiguredContent(controller)
                } else {
                    WebDavEditFormContent(controller)
                }
                WebDavBottomCaptions(
                    platformNotice = host.platformNotice,
                    persistCredentialsSupported = host.persistCredentialsSupported,
                )
            }
            Spacer(Modifier.height(16.dp))
            Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }

        if (controller.confirmClear) {
            WebDavClearConfirmDialog(
                onConfirm = controller::confirmClearConfig,
                onDismiss = { controller.confirmClear = false },
            )
        }
        WebDavImportDialogHost(controller)
    }
}

@Composable
private fun WebDavConfiguredContent(controller: WebDavBackupController) {
    val autoSyncState = controller.autoSyncState
    WebDavConfigSummaryCard(
        record = controller.savedRecord,
        autoSyncState = autoSyncState,
        hasSyncEngine = controller.supportsSync,
        isBusy = controller.isBusy,
        onEdit = controller::enterEdit,
    )
    WebDavStatusRow(
        busy = controller.isBusy,
        busyLabel = controller.busyLabel,
        status = controller.status,
        onCancel = controller::cancelActiveTask,
    )
    WebDavCoreActionsSection(
        isProxy = controller.proxy != null,
        hasSyncEngine = controller.host.syncEngine != null,
        pendingConfirmReason = autoSyncState.pendingConfirmReason,
        canOperate = controller.canOperate,
        onUpload = controller::upload,
        onSyncNow = controller::syncNow,
        onPull = controller::pull,
    )
    if (controller.supportsSync) {
        WebDavAutoSyncSection(
            state = autoSyncState,
            destinationTested = controller.destinationTested,
            formFactor = controller.host.formFactor,
            supportsWifiOnly = controller.host.supportsWifiOnlyConstraint,
            supportsSessionSync = controller.host.supportsSessionSyncToggle,
            defaultExpanded = controller.proxy != null,
            canOperate = controller.canOperate,
            isBusy = controller.isBusy,
            canUndo = controller.canUndo,
            remoteProfiles = controller.remoteProfiles,
            onOptionsChange = controller::updateAutoSyncOptions,
            onTestConnection = controller::testConnection,
            onUndoLastSync = controller::undoLastSync,
            onCopyProfileFrom = controller::copyProfileFrom,
        )
    }
}

@Composable
private fun WebDavEditFormContent(controller: WebDavBackupController) {
    WebDavFormFields(
        serverUrl = controller.serverUrl,
        remoteDir = controller.remoteDir,
        username = controller.username,
        password = controller.password,
        enabled = !controller.isBusy,
        hasSavedPassword = controller.hasSavedPassword,
        serverUrlError = controller.serverUrlError,
        remoteDirError = controller.remoteDirError,
        onServerUrl = controller::updateServerUrl,
        onRemoteDir = controller::updateRemoteDir,
        onUsername = controller::updateUsername,
        onPassword = controller::updatePassword,
    )
    WebDavStatusRow(
        busy = controller.isBusy,
        busyLabel = controller.busyLabel,
        status = controller.status,
        onCancel = controller::cancelActiveTask,
    )
    val strings = SettingsStrings.current
    PillButton(
        text = strings.webdavSaveAndTest,
        onClick = controller::saveAndTest,
        modifier = Modifier.fillMaxWidth(),
        enabled = controller.canOperate,
        primary = true,
    )
    if (controller.mode == WebDavScreenMode.EDITING) {
        PillButton(
            text = strings.webdavCancelEdit,
            onClick = controller::cancelEdit,
            modifier = Modifier.fillMaxWidth(),
            enabled = !controller.isBusy,
            primary = true, tonal = true,
        )
    }
}

@Composable
private fun WebDavImportDialogHost(controller: WebDavBackupController) {
    if (controller.mergePlan == null && controller.importNote == null) return
    ArchiveImportDialog(
        mergeDiff = controller.mergePlan?.diff,
        mirrorDiff = controller.mirrorPlan?.diff,
        note = controller.importNote,
        busy = controller.importBusy,
        onNeedMirror = controller::loadMirrorPreview,
        onImport = controller::applyImport,
        onCancel = { if (!controller.importBusy) controller.clearPreview() },
    )
}

@Composable
private fun WebDavTopActionsMenu(controller: WebDavBackupController) {
    val strings = SettingsStrings.current
    val isConfigured = controller.isConfigured
    val editingConfig = controller.mode == WebDavScreenMode.EDITING
    GlassIconMenu(
        expanded = controller.menuExpanded,
        onExpandedChange = { controller.menuExpanded = it },
        icon = { Icon(Icons.Default.MoreVert, contentDescription = strings.webdavMoreActions) },
    ) {
        if (isConfigured) {
            option(
                strings.webdavTestConnection,
                enabled = controller.canOperate,
                icon = Icons.Default.Sync,
                onClick = controller::testConnection,
            )
            if (!editingConfig) {
                option(
                    strings.webdavEditConfig,
                    enabled = !controller.isBusy,
                    icon = Icons.Default.Edit,
                    onClick = controller::enterEdit,
                )
            }
            divider()
        }
        option(
            text = strings.webdavClearConfig,
            enabled = controller.canClear,
            icon = Icons.Default.DeleteOutline,
            danger = true,
            onClick = { controller.confirmClear = true },
        )
    }
}
