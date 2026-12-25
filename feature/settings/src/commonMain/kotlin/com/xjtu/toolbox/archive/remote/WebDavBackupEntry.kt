package com.xjtu.toolbox.archive.remote

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.ui.components.ArrowPreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.time.Clock

/**
 * 设置页的「WebDAV 云端备份」入口。
 *
 * 拉取远端存档后先按合并模式预计算差异，再收起抽屉并在同层挂载共享 [ArchiveImportDialog]。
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
    var showSheet by remember { mutableStateOf(false) }
    var pendingZipBytes by remember { mutableStateOf<ByteArray?>(null) }
    var mergePlan by remember { mutableStateOf<ArchiveImportPlan?>(null) }
    var mirrorPlan by remember { mutableStateOf<ArchiveImportPlan?>(null) }
    var importNote by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    var mirrorLoading by remember { mutableStateOf(false) }
    val previewGuard = remember(host) { PreviewGuard() }

    val clearPreview: () -> Unit = {
        previewGuard.advanceAndCancel()
        pendingZipBytes = null
        mergePlan = null
        mirrorPlan = null
        importNote = null
        mirrorLoading = false
        host.discardRemotePreview()
    }

    ArrowPreference(
        title = "WebDAV 云端备份",
        summary = backupPreferenceSummary(record),
        startAction = { SettingsIcon(Icons.Default.CloudSync, SettingsColors.Blue) },
        onClick = {
            localTick++
            showSheet = true
        },
    )

    WebDavBackupSheet(
        show = showSheet,
        host = host,
        scope = scope,
        onConfigChanged = { localTick++ },
        onArchiveDownloaded = { bytes ->
            when (val outcome = runPlanSafely(host, bytes, ArchiveImportMode.MERGE)) {
                is ArchivePlanOutcome.Ok -> {
                    previewGuard.advanceAndCancel()
                    pendingZipBytes = bytes
                    mergePlan = outcome.plan
                    mirrorPlan = null
                    importNote = null
                    mirrorLoading = false
                    showSheet = false
                    null
                }
                is ArchivePlanOutcome.Failed -> {
                    val message = "备份包无效：${outcome.reason}"
                    clearPreview()
                    showBriefMessage(message)
                    message
                }
            }
        },
        onDismiss = { showSheet = false },
    )

    if (mergePlan != null || importNote != null) {
        ArchiveImportDialog(
            mergeDiff = mergePlan?.diff,
            mirrorDiff = mirrorPlan?.diff,
            note = importNote,
            busy = importBusy,
            onNeedMirror = {
                val bytes = pendingZipBytes ?: return@ArchiveImportDialog
                if (mirrorPlan != null || mirrorLoading) return@ArchiveImportDialog
                val token = previewGuard.token
                mirrorLoading = true
                var job: Job? = null
                job = scope.launch {
                    try {
                        when (val outcome = runPlanSafely(host, bytes, ArchiveImportMode.MIRROR)) {
                            is ArchivePlanOutcome.Ok ->
                                if (previewGuard.isCurrent(token)) mirrorPlan = outcome.plan
                            is ArchivePlanOutcome.Failed ->
                                if (previewGuard.isCurrent(token)) importNote = "无法比对替换差异：${outcome.reason}"
                        }
                    } finally {
                        if (previewGuard.isCurrent(token)) {
                            mirrorLoading = false
                            previewGuard.clearJobIfCurrent(token)
                        }
                    }
                }
                if (previewGuard.isCurrent(token) && job.isActive) {
                    previewGuard.mirrorJob = job
                }
            },
            onImport = { mode ->
                val plan = if (mode == ArchiveImportMode.MIRROR) mirrorPlan else mergePlan
                if (plan == null || importBusy) return@ArchiveImportDialog
                importBusy = true
                scope.launch {
                    try {
                        applyPlanAndNotify(host, plan) {
                            localTick++
                            onRestored()
                        }
                    } finally {
                        importBusy = false
                        clearPreview()
                    }
                }
            },
            onCancel = { if (!importBusy) clearPreview() },
        )
    }
}

private suspend fun runPlanSafely(
    host: RemoteBackupHost,
    zipBytes: ByteArray,
    mode: ArchiveImportMode,
): ArchivePlanOutcome = try {
    host.planRemoteZip(zipBytes, mode)
} catch (e: CancellationException) {
    throw e
} catch (e: Throwable) {
    ArchivePlanOutcome.Failed(e.message?.takeIf { it.isNotBlank() } ?: "解析未完成")
}

private suspend fun applyPlanAndNotify(
    host: RemoteBackupHost,
    plan: ArchiveImportPlan,
    onUpdated: () -> Unit,
) {
    val result = try {
        host.applyRemotePlan(plan)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        ImportResult.Failed(e.message?.takeIf { it.isNotBlank() } ?: "请稍后重试")
    }
    when (result) {
        is ImportResult.Ok -> {
            host.store.recordDownload(Clock.System.now().toEpochMilliseconds())
            onUpdated()
            showBriefMessage(ArchiveImportPrompt.resultMessage(result))
        }
        is ImportResult.Failed -> showBriefMessage("恢复未完成：${result.reason}")
    }
}
