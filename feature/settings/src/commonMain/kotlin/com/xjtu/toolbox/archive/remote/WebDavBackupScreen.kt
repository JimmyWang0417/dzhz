package com.xjtu.toolbox.archive.remote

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
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.adaptive.readableWidth
import com.xjtu.toolbox.ui.components.appTonalTextButtonColors
import com.xjtu.toolbox.ui.components.overScrollVertical
import com.xjtu.toolbox.ui.components.pageBackgroundColor
import com.xjtu.toolbox.ui.glass.CouiIconMenu
import com.xjtu.toolbox.ui.glass.PageScaffold
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
import com.xjtu.toolbox.ui.glass.rememberReportedScrollState
import com.xjtu.toolbox.ui.theme.SemanticColors
import kotlinx.coroutines.CoroutineScope
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton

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
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    PageScaffold(
        title = "WebDAV 云端备份",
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
    TextButton(
        text = "保存并测试连接",
        onClick = controller::saveAndTest,
        modifier = Modifier.fillMaxWidth(),
        enabled = controller.canOperate,
        colors = ButtonDefaults.textButtonColorsPrimary(),
    )
    if (controller.mode == WebDavScreenMode.EDITING) {
        TextButton(
            text = "取消编辑",
            onClick = controller::cancelEdit,
            modifier = Modifier.fillMaxWidth(),
            enabled = !controller.isBusy,
            colors = appTonalTextButtonColors(),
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
    val dangerColor = SemanticColors.current.danger.foreground
    val isConfigured = controller.isConfigured
    val editingConfig = controller.mode == WebDavScreenMode.EDITING
    CouiIconMenu(
        expanded = controller.menuExpanded,
        onExpandedChange = { controller.menuExpanded = it },
        icon = { Icon(Icons.Default.MoreVert, contentDescription = "更多操作") },
    ) {
        if (isConfigured) {
            option(
                "测试连接",
                enabled = controller.canOperate,
                icon = Icons.Default.Sync,
                onClick = controller::testConnection,
            )
            if (!editingConfig) {
                option(
                    "编辑配置",
                    enabled = !controller.isBusy,
                    icon = Icons.Default.Edit,
                    onClick = controller::enterEdit,
                )
            }
            divider()
        }
        option(
            text = "清除配置",
            enabled = controller.canClear,
            icon = Icons.Default.DeleteOutline,
            iconTint = dangerColor,
            onClick = { controller.confirmClear = true },
        )
    }
}
