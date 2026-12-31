package com.xjtu.toolbox.ios

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.ArchiveImportDiff
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPlan
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchivePlanOutcome
import com.xjtu.toolbox.archive.CourseArchiveExport
import com.xjtu.toolbox.archive.CourseArchiveImport
import com.xjtu.toolbox.archive.ImportResult
import com.xjtu.toolbox.archive.remote.WebDavBackupPreference
import com.xjtu.toolbox.campus.iosCachesDirectory
import com.xjtu.toolbox.community.ConfirmDialog
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.settings.DataPrivacySections
import com.xjtu.toolbox.settings.SettingsColors
import com.xjtu.toolbox.settings.SettingsIcon
import com.xjtu.toolbox.settings.visitAppCache
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SwitchPreference
import com.xjtu.toolbox.util.campusDateTimeOf
import com.xjtu.toolbox.util.formatByteSize
import com.xjtu.toolbox.widget.ScheduleCards
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.ios.l10n.IosStrings

/**
 * 设置里「数据与隐私」一组。[workspace] 为空是还没登录：只能恢复和导出，没有跟账号走的几行。
 * 演示账号没有这一组。
 */
@Composable
internal fun IosDataPrivacySection(workspace: IosWorkspace?, onRestored: () -> Unit) {
    val pageScope = rememberCoroutineScope()
    // 导入写到一半离开设置页也要做完，界面照样刷新
    val scope = workspace?.scope ?: pageScope
    val changed = { refreshAfterIosArchive(onRestored) }
    val examPlace: @Composable () -> Unit = { ExamPlaceRow() }
    SideEffect { IosSync.refreshAppearance = onRestored }

    DataPrivacySections(
        localData = {
            CacheRow(scope)
            ExportRow(scope, IosStrings.current.dataExportArchiveTitle, IosStrings.current.dataExportArchiveSummary, Icons.Default.Upload, SettingsColors.Teal, "dzhz-archive") {
                IosArchive.export()
            }
            ArchiveImportRow(workspace, scope, changed)
        },
        individual = {
            ExportRow(scope, IosStrings.current.dataExportPrefsTitle, IosStrings.current.dataExportPrefsSummary, Icons.Default.Palette, SettingsColors.Purple, "dzhz-preferences") {
                IosArchive.exportPreferences()
            }
            PreferenceImportRow(workspace, scope, changed)
            if (workspace != null) {
                val courses = remember { KeyValueCustomCourseStore(keyValueStore(IOS_CUSTOM_COURSE_STORE)) }
                ExportRow(
                    scope, IosStrings.current.dataExportCoursesTitle, IosStrings.current.dataExportCoursesSummary,
                    Icons.Default.CalendarMonth, SettingsColors.Green, "dzhz-courses",
                ) {
                    CourseArchiveExport.prepare(
                        workspace.accountId, workspace.accountType.name, IosArchive.CREATED_BY, IosArchive.appVersion,
                        courses, workspace::isCurrent,
                    )
                }
                CourseImportRow(workspace, courses, changed)
            }
        },
        cloudBackup = {
            val remote = remember(workspace) { IosSync.host(workspace, changed) }
            WebDavBackupPreference(remote, scope, onRestored = changed)
        },
        privacy = if (workspace == null) null else examPlace,
    )
}

/** 点一次做一件事：忙的时候再点不理，失败弹一句话。 */
private class RowTask(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set

    fun run(action: String, block: suspend () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                showFailure(FriendlyError.of(e, action))
            } finally {
                busy = false
            }
        }
    }
}

/** [prepare] 在后台线程执行，返回 null 是没有东西可导。 */
@Composable
private fun ExportRow(
    scope: CoroutineScope,
    title: String,
    summary: String,
    icon: ImageVector,
    color: Color,
    fileName: String,
    prepare: suspend () -> ByteArray?,
) {
    val task = remember(scope) { RowTask(scope) }
    ArrowPreference(
        title = title,
        summary = if (task.busy) IosStrings.current.commonLoadingExporting else summary,
        startAction = { SettingsIcon(icon, color) },
        onClick = {
            task.run(IosStrings.current.commonActionExport) {
                val zip = withContext(Dispatchers.IO) { prepare() }
                when {
                    zip == null -> showBriefMessage(IosStrings.current.dataNothingToExport)
                    !shareIosBytes("$fileName-${dateStamp()}.zip", zip) -> showFailure(IosStrings.current.commonSharePanelFailed)
                }
            }
        },
    )
}

private fun dateStamp(): String = campusDateTimeOf(iosNowMs()).date.toString().replace("-", "")

/** 完整存档：先比对，用户确认才写。 */
@Composable
private fun ArchiveImportRow(workspace: IosWorkspace?, scope: CoroutineScope, onChanged: () -> Unit) {
    val task = remember(scope) { RowTask(scope) }
    var opened by remember { mutableStateOf<IosArchiveImport?>(null) }
    var merge by remember { mutableStateOf<ArchiveImportPlan?>(null) }
    var mirror by remember { mutableStateOf<ArchiveImportPlan?>(null) }
    val close = {
        opened = null
        merge = null
        mirror = null
    }
    ArrowPreference(
        title = IosStrings.current.dataImportArchiveTitle,
        summary = if (task.busy && opened == null) IosStrings.current.commonLoadingReading else IosStrings.current.dataImportArchiveSummary,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
        onClick = {
            task.run(IosStrings.current.commonActionImport) {
                val zip = pickIosZip() ?: return@run
                val (archive, plan) = withContext(Dispatchers.IO) {
                    IosArchive.open(zip, workspace).let { it to it.requirePlan(ArchiveImportMode.MERGE) }
                }
                mirror = null
                merge = plan
                opened = archive
            }
        },
    )
    val archive = opened ?: return
    ArchiveImportDialog(
        mergeDiff = merge?.diff,
        mirrorDiff = mirror?.diff,
        note = null,
        busy = task.busy,
        onNeedMirror = {
            if (mirror == null) task.run(IosStrings.current.commonActionCompare) {
                mirror = withContext(Dispatchers.IO) { archive.requirePlan(ArchiveImportMode.MIRROR) }
            }
        },
        onImport = { mode ->
            val plan = if (mode == ArchiveImportMode.MIRROR) mirror else merge
            if (plan != null) task.run(IosStrings.current.commonActionImport) {
                try {
                    val result = withContext(Dispatchers.IO) { archive.apply(plan) }
                    // 没有完全撤回时本机也可能变了，成败都让界面重读
                    onChanged()
                    showFailure(
                        when (result) {
                            is ImportResult.Ok -> ArchiveImportPrompt.resultMessage(result)
                            is ImportResult.Failed -> IosStrings.current.dataImportFailed(result.reason)
                        },
                    )
                } finally {
                    close()
                }
            }
        },
        onCancel = { if (!task.busy) close() },
    )
}

private fun IosArchiveImport.requirePlan(mode: ArchiveImportMode): ArchiveImportPlan = when (val planned = plan(mode)) {
    is ArchivePlanOutcome.Ok -> planned.plan
    is ArchivePlanOutcome.Failed -> throw IllegalArgumentException(IosStrings.current.archiveUnrecognized(planned.reason))
}

@Composable
private fun PreferenceImportRow(workspace: IosWorkspace?, scope: CoroutineScope, onChanged: () -> Unit) {
    val task = remember(scope) { RowTask(scope) }
    var opened by remember { mutableStateOf<IosPreferenceImport?>(null) }
    ArrowPreference(
        title = IosStrings.current.dataImportPrefsTitle,
        summary = if (task.busy) IosStrings.current.commonLoadingReading else IosStrings.current.dataImportPrefsSummary,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Purple) },
        onClick = {
            task.run(IosStrings.current.commonActionImport) {
                val zip = pickIosZip() ?: return@run
                val loaded = withContext(Dispatchers.IO) { IosArchive.openPreferences(zip, workspace) }
                if (loaded.count == 0) showBriefMessage(IosStrings.current.dataNoPrefsToImport) else opened = loaded
            }
        },
    )
    opened?.let { loaded ->
        ConfirmDialog(
            title = IosStrings.current.dataImportPrefsTitle,
            summary = IosStrings.current.dataImportPrefsConfirm(loaded.summary),
            confirm = IosStrings.current.commonActionImport,
            onConfirm = {
                opened = null
                task.run(IosStrings.current.commonActionImport) {
                    loaded.apply()
                    onChanged()
                    showBriefMessage(IosStrings.current.dataImportedPrefsCount(loaded.count))
                }
            },
            onDismiss = { opened = null },
        )
    }
}

@Composable
private fun CourseImportRow(workspace: IosWorkspace, courses: KeyValueCustomCourseStore, onChanged: () -> Unit) {
    val task = remember(workspace) { RowTask(workspace.scope) }
    var opened by remember { mutableStateOf<CourseArchiveImport?>(null) }
    ArrowPreference(
        title = IosStrings.current.dataImportCoursesTitle,
        summary = if (task.busy && opened == null) IosStrings.current.commonLoadingReading else IosStrings.current.dataImportCoursesSummary,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Green) },
        onClick = {
            task.run(IosStrings.current.commonActionImport) {
                val zip = pickIosZip() ?: return@run
                val loaded = withContext(Dispatchers.IO) {
                    CourseArchiveImport.preview(IosArchive.courseEntries(zip), workspace.accountId, courses)
                }
                if (loaded == null) showBriefMessage(IosStrings.current.dataNoCoursesToImport) else opened = loaded
            }
        },
    )
    opened?.let { loaded ->
        ArchiveImportDialog(
            mergeDiff = loaded.diff,
            // 没有要替换的就给一份空的差异，不然会一直显示「正在比对」
            mirrorDiff = loaded.mirrorDiff ?: ArchiveImportDiff(),
            note = null,
            busy = task.busy,
            onNeedMirror = {},
            onImport = { mode ->
                task.run(IosStrings.current.commonActionImport) {
                    try {
                        withContext(Dispatchers.IO) {
                            if (mode == ArchiveImportMode.MIRROR) loaded.replaceMatching(courses, workspace::isCurrent)
                            else loaded.applyTo(courses, workspace::isCurrent)
                        }
                        onChanged()
                        showBriefMessage(if (mode == ArchiveImportMode.MIRROR) IosStrings.current.dataCoursesMirrored else IosStrings.current.dataCoursesImported)
                    } finally {
                        opened = null
                    }
                }
            },
            onCancel = { if (!task.busy) opened = null },
        )
    }
}

@Composable
private fun ExamPlaceRow() {
    var shown by remember { mutableStateOf(ScheduleCards.showExamPlace()) }
    SwitchPreference(
        title = IosStrings.current.dataWidgetExamPlaceTitle,
        summary = IosStrings.current.dataWidgetExamPlaceSummary,
        checked = shown,
        startAction = { SettingsIcon(Icons.Default.EventSeat, SettingsColors.Teal) },
        onCheckedChange = {
            shown = it
            ScheduleCards.setShowExamPlace(it)
            // 小组件跟着课表的变动信号重画
            IosSignals.scheduleChanged()
        },
    )
}

@Composable
private fun CacheRow(scope: CoroutineScope) {
    val task = remember(scope) { RowTask(scope) }
    var bytes by remember { mutableStateOf<Long?>(null) }
    var confirming by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { bytes = runCatching { visitCaches(clear = false) }.getOrNull() }
    ArrowPreference(
        title = IosStrings.current.dataClearCacheTitle,
        summary = bytes?.let(::formatByteSize),
        startAction = { SettingsIcon(Icons.Default.Refresh, SettingsColors.BlueGray) },
        onClick = { confirming = true },
    )
    if (confirming) ConfirmDialog(
        title = IosStrings.current.dataClearCacheTitle,
        summary = IosStrings.current.dataClearCacheSummary,
        confirm = IosStrings.current.commonActionClear,
        onConfirm = {
            confirming = false
            task.run(IosStrings.current.dataClearCacheTitle) {
                visitCaches(clear = true)
                bytes = visitCaches(clear = false)
                showBriefMessage(IosStrings.current.dataCacheCleared)
            }
        },
        onDismiss = { confirming = false },
    )
}

/** 系统的 Caches 目录。系统组件自己管的那几个目录不动：正在用，删了网页会出错。 */
private suspend fun visitCaches(clear: Boolean): Long = withContext(Dispatchers.IO) {
    visitAppCache(iosCachesDirectory(), clear) { path ->
        val top = path.first()
        top != "WebKit" && top != "Snapshots" && !top.startsWith("com.apple.")
    }
}
