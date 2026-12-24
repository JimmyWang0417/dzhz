package com.xjtu.toolbox.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.CourseArchiveExport
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import androidx.compose.runtime.*
import com.xjtu.toolbox.archive.PortablePreferences
import com.xjtu.toolbox.archive.AppearanceImport
import com.xjtu.toolbox.archive.CourseArchiveImport
import com.xjtu.toolbox.schedule.CustomCourseStore
import com.xjtu.toolbox.schedule.KeyValueCustomCourseStore
import com.xjtu.toolbox.archive.ArchiveImportDialog
import com.xjtu.toolbox.archive.ArchiveImportDiff
import com.xjtu.toolbox.archive.ArchiveImportLedger
import com.xjtu.toolbox.archive.ArchiveImportMode
import com.xjtu.toolbox.archive.ArchiveImportPrompt
import com.xjtu.toolbox.archive.ArchiveImportTarget
import com.xjtu.toolbox.archive.ArchiveManifest
import com.xjtu.toolbox.archive.ArchiveRowFamilies
import com.xjtu.toolbox.archive.SharedArchiveImport
import com.xjtu.toolbox.archive.SharedArchiveImportOutcome
import com.xjtu.toolbox.archive.SharedArchivePlanOutcome
import com.xjtu.toolbox.platform.ProcessSnapshotStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.showBriefMessage
import com.xjtu.toolbox.ui.components.ArrowPreference
import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.ErrorState
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.ui.components.TextLinkDefaults
import kotlinx.coroutines.*

@Composable
fun ArchiveImportPreference(
    summary: String = "从 zip 档案导入（默认不覆盖本机数据）",
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = "导入数据存档",
        summary = summary,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
        onClick = onClick,
    )
}

private fun preferenceStore(name: String) = keyValueStore(name) as ProcessSnapshotStore

/** The appearance file is atomic. Additional global stores commit individually. */
@Composable
fun AppearanceImportPreference(
    host: SettingsHost,
    current: () -> Boolean,
    pick: suspend (Set<String>) -> Map<String, String>?,
    onChanged: () -> Unit,
) {
    val accountType = host.accountType
    val rules = host.bottomBarRules
    val hasChannelBanner = SettingsRow.CHANNEL_BANNER in host.honoredRows
    val store = remember { keyValueStore(SettingsStore.APP_SETTINGS_FILE) as? ProcessSnapshotStore } ?: return
    MergePreference(
        title = "导入数据存档",
        summary = "从 ZIP 补入外观、首页、导航、课表显示、触感、教材阅读偏好和场馆收藏，导入前可预览",
        empty = "没有可补入的设置",
        current = current,
        pick = { pick(AppearanceImport.paths + PortablePreferences.paths) },
        preview = { entries ->
            val plan = AppearanceImport.preview(entries, store, accountType, rules, hasChannelBanner)
            val extra = PortablePreferences.preview(entries, ::preferenceStore)
            val count = plan.count + extra.size
            val labels = plan.labels + extra.map { it.label }
            if (count == 0) null else MergePreview(
                ArchiveImportDiff(keysAdded = count),
                "仅补入以下设置，保留已有设置和其他数据。\n" + labels.joinToString("\n"),
            ) { valid ->
                val written = PortablePreferences.apply(extra, plan.count, valid) { plan.applyTo(store, valid) }
                if (written == count) "已导入 $count 项设置"
                else "已导入 $written 项，另有 ${count - written} 项未导入，请重新预览后再试"
            }
        },
    ) {
        HomeLayoutRevision.bump()
        com.xjtu.toolbox.ui.components.HeroAppearanceRevision.bump()
        onChanged()
    }
}

@Composable
fun CourseImportPreference(
    account: String,
    courses: CustomCourseStore,
    current: () -> Boolean,
    pick: suspend (Set<String>) -> Map<String, String>?,
    onChanged: () -> Unit,
) {
    if (account.isBlank() || courses !is KeyValueCustomCourseStore) return
    key(account, courses) {
        MergePreference(
            title = "从存档导入自建日程",
            summary = "默认只补入缺少的日程，也可预览后替换匹配项。不修改系统日历",
            empty = "没有可补入的自建日程",
            current = current,
            pick = { pick(CourseArchiveImport.paths) },
            preview = { entries ->
                CourseArchiveImport.preview(entries, account, courses)?.let { plan ->
                    MergePreview(
                        plan.diff, plan.summary,
                        replacement = plan.mirrorDiff?.let { diff ->
                            MergePreview(diff, requireNotNull(plan.mirrorSummary)) { valid ->
                                plan.replaceMatching(courses, valid)
                                "自建日程已按备份更新"
                            }
                        },
                    ) { valid ->
                        plan.applyTo(courses, valid)
                        "已导入 ${plan.diff.rows.single().added} 条自建日程"
                    }
                }
            },
            onChanged = onChanged,
        )
    }
}

private class MergePreview(
    val diff: ArchiveImportDiff,
    val summary: String,
    val replacement: MergePreview? = null,
    val apply: suspend (() -> Boolean) -> String,
)

@Composable
private fun MergePreference(
    title: String, summary: String, empty: String,
    current: () -> Boolean,
    pick: suspend () -> Map<String, String>?,
    preview: suspend (Map<String, String>) -> MergePreview?,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var plan by remember { mutableStateOf<MergePreview?>(null) }
    var busy by remember { mutableStateOf(false) }
    ArrowPreference(
        title = title,
        summary = if (busy) "正在处理…" else summary,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
        onClick = {
            if (!busy && plan == null && current()) {
                busy = true
                scope.launch {
                    try {
                        val entries = pick() ?: return@launch
                        if (!current()) return@launch
                        val result = withContext(Dispatchers.Default) { preview(entries) }
                        if (current()) {
                            if (result == null) showBriefMessage(empty) else plan = result
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (current()) showBriefMessage("无法读取存档，请检查文件格式和大小")
                    } finally {
                        busy = false
                    }
                }
            }
        },
    )
    val shown = plan ?: return
    ArchiveImportDialog(
        mergeDiff = shown.diff,
        mergeOnlySummary = shown.summary,
        mirrorDiff = shown.replacement?.diff,
        rowReplacementSummary = shown.replacement?.summary,
        note = null,
        busy = busy,
        onNeedMirror = {},
        onImport = { mode ->
            val selected = if (mode == ArchiveImportMode.MIRROR) shown.replacement else shown
            if (!busy && plan === shown && selected != null && !selected.diff.quiet) {
                busy = true
                scope.launch {
                    try {
                        val message = withContext(Dispatchers.Default) {
                            ensureActive()
                            check(current())
                            val task = currentCoroutineContext()
                            selected.apply { task.isActive && current() }
                        }
                        if (current()) {
                            showBriefMessage(message)
                            onChanged()
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (current()) showBriefMessage("未能导入，请重新预览后再试")
                    } finally {
                        plan = null
                        busy = false
                    }
                }
            }
        },
        onCancel = { if (!busy) plan = null },
    )
}

@Composable
fun CourseExportPreference(
    account: String, accountType: String, courses: CustomCourseStore, current: () -> Boolean,
    platform: String, version: String, save: suspend (String, ByteArray, () -> Boolean) -> Boolean,
) {
    if (account.isBlank() || courses !is KeyValueCustomCourseStore) return
    key(account, courses) {
        ExportPreference(
            "自建日程", "将当前账号各学期的自建日程另存为 ZIP",
            "文件未经加密，含账号标识、日程时间、地点和备注。请保存在可信位置。仅包含应用内自建日程。",
            current, save,
        ) { CourseArchiveExport.prepare(account, accountType, platform, version, courses, current) }
    }
}

@Composable
fun PortablePreferenceExport(
    platform: String, version: String, current: () -> Boolean,
    save: suspend (String, ByteArray, () -> Boolean) -> Boolean,
) {
    ExportPreference(
        "偏好与场馆收藏", "将外观、触感反馈、教材纵向滚动和场馆收藏另存为 ZIP",
        "文件未经加密，包含可迁移的显示设置、触感和阅读偏好及场馆收藏。旧版会忽略外观设置。不含账号、图片、预约记录、书目或阅读进度。",
        current, save,
    ) { PortablePreferences.export(platform, version, preferenceStore(SettingsStore.APP_SETTINGS_FILE), ::preferenceStore) }
}

/** Export the platform's shared archive projection. The caller owns platform
 * file picking and must keep the session/epoch predicate current. */
@Composable
fun FullArchiveExportPreference(
    current: () -> Boolean,
    save: suspend (String, ByteArray, () -> Boolean) -> Boolean,
    prepare: suspend () -> ByteArray?,
) {
    ExportPreference(
        "共享数据存档",
        "导出共享存档 ZIP（账号清单、偏好、收纳/课表数据和小岱会话）",
        "文件未经加密。包含账号标识、偏好、收纳、课表缓存、小岱会话、成绩文件、自建日程和非本地教材书架。出于安全原因不包含密码、Cookie、模型密钥、临时签名地址、本机文件路径或下载任务，因此这份存档属于部分导出。请保存到可信位置。",
        current,
        save,
        prepare,
    )
}

private sealed interface FullImportDialogState {
    data object Hidden : FullImportDialogState
    data object Loading : FullImportDialogState
    data class Ready(
        val entries: Map<String, String>,
        val merge: SharedArchivePlanOutcome.Planned,
        val mirror: SharedArchivePlanOutcome.Planned? = null,
        val mirrorLoading: Boolean = false,
    ) : FullImportDialogState
    data class Empty(val title: String, val subtitle: String) : FullImportDialogState
    data class Error(val title: String, val message: String, val retryable: Boolean) : FullImportDialogState
}

/** Import the platform's shared archive ZIP with two-step preview (MERGE by default, optional MIRROR). */
@Composable
fun FullArchiveImportPreference(
    current: () -> Boolean,
    pick: suspend () -> Map<String, String>?,
    ledger: ArchiveImportLedger? = null,
    skippedRowFamilies: Set<ArchiveRowFamilies.Family> = emptySet(),
    skipCredentialStores: Boolean = false,
    targetOf: (ArchiveManifest) -> ArchiveImportTarget,
    onChanged: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val latestCurrent by rememberUpdatedState(current)
    val latestPick by rememberUpdatedState(pick)
    val latestLedger by rememberUpdatedState(ledger)
    val latestSkippedFamilies by rememberUpdatedState(skippedRowFamilies)
    val latestTargetOf by rememberUpdatedState(targetOf)
    val latestOnChanged by rememberUpdatedState(onChanged)
    var state by remember { mutableStateOf<FullImportDialogState>(FullImportDialogState.Hidden) }
    var busy by remember { mutableStateOf(false) }

    fun startPick() {
        if (busy || !latestCurrent()) return
        state = FullImportDialogState.Hidden
        busy = true
        scope.launch {
            try {
                val entries = latestPick() ?: return@launch
                if (!latestCurrent()) return@launch
                state = FullImportDialogState.Loading
                val outcome = withContext(Dispatchers.Default) {
                    SharedArchiveImport.plan(
                        entries = entries,
                        mode = ArchiveImportMode.MERGE,
                        ledger = latestLedger,
                        skippedRowFamilies = latestSkippedFamilies,
                        skipCredentialStores = skipCredentialStores,
                        targetOf = latestTargetOf,
                    )
                }
                if (!latestCurrent()) {
                    state = FullImportDialogState.Hidden
                    return@launch
                }
                state = when (outcome) {
                    is SharedArchivePlanOutcome.Planned -> FullImportDialogState.Ready(entries, outcome)
                    is SharedArchivePlanOutcome.AlreadyImported ->
                        FullImportDialogState.Empty("这份存档已经导入过了", "无需重复导入。")
                    is SharedArchivePlanOutcome.Failed ->
                        FullImportDialogState.Error("无法读取存档", outcome.reason, retryable = true)
                }
            } catch (cancel: CancellationException) {
                if (state is FullImportDialogState.Loading) state = FullImportDialogState.Hidden
                throw cancel
            } catch (_: Exception) {
                if (latestCurrent()) {
                    state = FullImportDialogState.Error("无法读取存档", "请检查文件格式和大小", retryable = true)
                } else {
                    state = FullImportDialogState.Hidden
                }
            } finally {
                busy = false
            }
        }
    }

    ArrowPreference(
        title = "导入共享数据存档",
        summary = if (busy) "正在处理…" else "从共享存档 ZIP 导入账号偏好、课表、自建日程、教材书架和小岱会话（默认合并，可预览后替换）",
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
        onClick = { if (!busy && state is FullImportDialogState.Hidden) startPick() },
    )

    when (val shown = state) {
        FullImportDialogState.Hidden -> Unit
        FullImportDialogState.Loading -> OverlayDialog(
            show = true,
            title = ArchiveImportPrompt.TITLE,
            onDismissRequest = {},
        ) {
            LoadingState(message = "正在解析共享存档…", compact = true)
        }
        is FullImportDialogState.Empty -> OverlayDialog(
            show = true,
            title = ArchiveImportPrompt.TITLE,
            onDismissRequest = { state = FullImportDialogState.Hidden },
        ) {
            EmptyState(
                title = shown.title,
                subtitle = shown.subtitle,
                compact = true,
                action = {
                    TextLink(
                        text = "关闭",
                        onClick = { state = FullImportDialogState.Hidden },
                        contentPadding = TextLinkDefaults.TouchPadding,
                    )
                },
            )
        }
        is FullImportDialogState.Error -> OverlayDialog(
            show = true,
            title = ArchiveImportPrompt.TITLE,
            onDismissRequest = { state = FullImportDialogState.Hidden },
        ) {
            ErrorState(
                title = shown.title,
                message = shown.message,
                onRetry = if (shown.retryable) ::startPick else null,
                compact = true,
                secondaryAction = {
                    TextLink(
                        text = "关闭",
                        onClick = { state = FullImportDialogState.Hidden },
                        contentPadding = TextLinkDefaults.TouchPadding,
                    )
                },
            )
        }
        is FullImportDialogState.Ready -> ArchiveImportDialog(
            mergeDiff = shown.merge.plan.diff,
            mirrorDiff = shown.mirror?.plan?.diff,
            note = null,
            busy = busy || shown.mirrorLoading,
            onNeedMirror = {
                if (!busy && state === shown && shown.mirror == null && !shown.mirrorLoading && latestCurrent()) {
                    val loading = shown.copy(mirrorLoading = true)
                    state = loading
                    busy = true
                    scope.launch {
                        try {
                            val outcome = withContext(Dispatchers.Default) {
                                SharedArchiveImport.plan(
                                    entries = loading.entries,
                                    mode = ArchiveImportMode.MIRROR,
                                    ledger = null,
                                    skippedRowFamilies = latestSkippedFamilies,
                                    skipCredentialStores = skipCredentialStores,
                                    targetOf = latestTargetOf,
                                )
                            }
                            if (!latestCurrent()) {
                                state = FullImportDialogState.Hidden
                                return@launch
                            }
                            if (state !== loading) return@launch
                            state = when (outcome) {
                                is SharedArchivePlanOutcome.Planned -> loading.copy(mirror = outcome, mirrorLoading = false)
                                is SharedArchivePlanOutcome.AlreadyImported ->
                                    FullImportDialogState.Empty("这份存档已经导入过了", "无需重复导入。")
                                is SharedArchivePlanOutcome.Failed ->
                                    FullImportDialogState.Error("无法计算替换差异", outcome.reason, retryable = false)
                            }
                        } catch (cancel: CancellationException) {
                            if (state === loading) state = loading.copy(mirrorLoading = false)
                            throw cancel
                        } catch (_: Exception) {
                            if (latestCurrent() && state === loading) {
                                state = FullImportDialogState.Error("无法计算替换差异", "请重新预览后再试", retryable = false)
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onImport = { mode ->
                val selected = if (mode == ArchiveImportMode.MIRROR) shown.mirror else shown.merge
                if (!busy && state === shown && selected != null && !selected.plan.diff.quiet && latestCurrent()) {
                    busy = true
                    scope.launch {
                        try {
                            val outcome = withContext(Dispatchers.Default) {
                                ensureActive()
                                val task = currentCoroutineContext()
                                SharedArchiveImport.apply(selected) { task.isActive && latestCurrent() }
                            }
                            if (!latestCurrent()) {
                                state = FullImportDialogState.Hidden
                                return@launch
                            }
                            when (outcome) {
                                is SharedArchiveImportOutcome.Imported -> {
                                    HomeLayoutRevision.bump()
                                    HeroAppearanceRevision.bump()
                                    state = FullImportDialogState.Hidden
                                    showBriefMessage(ArchiveImportPrompt.resultMessage(outcome.result))
                                    latestOnChanged()
                                }
                                is SharedArchiveImportOutcome.AlreadyImported ->
                                    state = FullImportDialogState.Empty("这份存档已经导入过了", "无需重复导入。")
                                is SharedArchiveImportOutcome.Failed ->
                                    state = FullImportDialogState.Error("未能完成导入", outcome.reason, retryable = false)
                            }
                        } catch (cancel: CancellationException) {
                            if (state === shown) state = FullImportDialogState.Hidden
                            throw cancel
                        } catch (_: Exception) {
                            if (latestCurrent()) {
                                state = FullImportDialogState.Error("未能完成导入", "请重新预览后再试", retryable = false)
                            } else {
                                state = FullImportDialogState.Hidden
                            }
                        } finally {
                            busy = false
                        }
                    }
                }
            },
            onCancel = { if (!busy) state = FullImportDialogState.Hidden },
        )
    }
}

@Composable
private fun ExportPreference(
    title: String, summary: String, confirmation: String, current: () -> Boolean,
    save: suspend (String, ByteArray, () -> Boolean) -> Boolean, prepare: suspend () -> ByteArray?,
) {
    val scope = rememberCoroutineScope()
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    ArrowPreference(
        title = "导出$title",
        summary = if (busy) "正在导出…" else summary,
        startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
        onClick = { if (!busy && current()) confirm = true },
    )
    if (confirm) OverlayDialog(
        show = true, title = "导出$title？",
        summary = confirmation,
        onDismissRequest = { confirm = false },
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(text = "取消", onClick = { confirm = false }, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            TextButton(text = "选择保存位置", modifier = Modifier.weight(1f), onClick = {
                confirm = false
                if (busy || !current()) return@TextButton
                busy = true
                scope.launch {
                    try {
                        val zip = withContext(Dispatchers.Default) {
                            if (current()) prepare() else null
                        }
                        if (zip == null) {
                            if (current()) showBriefMessage("没有可导出的$title")
                        } else try {
                            if (current() && save("$title.zip", zip, current) && current()) {
                                showBriefMessage("${title}已导出")
                            }
                        } finally {
                            zip.fill(0)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (current()) showBriefMessage("导出失败，请检查本机数据和保存位置")
                    } finally {
                        busy = false
                    }
                }
            })
        }
    }
}
