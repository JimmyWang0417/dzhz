package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Upload
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.archive.CourseArchiveExport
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
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import com.xjtu.toolbox.ui.components.HeroAppearanceRevision
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.controls.TextLinkDefaults
import kotlinx.coroutines.*

@Composable
fun ArchiveImportPreference(
    summary: String = SettingsStrings.current.settingsImportArchiveDesc,
    onClick: () -> Unit,
) {
    ArrowPreference(
        title = SettingsStrings.current.archiveImportTitle,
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
        title = SettingsStrings.current.archiveImportTitle,
        summary = SettingsStrings.current.mobileArchivePreferencePreviewImportMissingAppearanceHome,
        empty = SettingsStrings.current.dataNoPrefsToImport,
        current = current,
        pick = { pick(AppearanceImport.paths + PortablePreferences.paths) },
        preview = { entries ->
            val plan = AppearanceImport.preview(entries, store, accountType, rules, hasChannelBanner)
            val extra = PortablePreferences.preview(entries, ::preferenceStore)
            val count = plan.count + extra.size
            val labels = plan.labels + extra.map { it.label }
            if (count == 0) null else MergePreview(
                ArchiveImportDiff(keysAdded = count),
                SettingsStrings.current.mobileArchivePreferenceOnlyAddFollowingSettingsKeep + labels.joinToString("\n"),
            ) { valid ->
                val written = PortablePreferences.apply(extra, plan.count, valid) { plan.applyTo(store, valid) }
                if (written == count) SettingsStrings.current.mobileArchivePreferenceImportedSettings(count)
                else SettingsStrings.current.mobileArchivePreferenceImportedItemsPreviewAgainRetry(written, count - written)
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
            title = SettingsStrings.current.mobileArchivePreferenceImportCustomEventsArchive,
            summary = SettingsStrings.current.mobileArchivePreferenceAddMissingEventsDefaultReplace,
            empty = SettingsStrings.current.mobileArchivePreferenceNoCustomEventsAdd,
            current = current,
            pick = { pick(CourseArchiveImport.paths) },
            preview = { entries ->
                CourseArchiveImport.preview(entries, account, courses)?.let { plan ->
                    MergePreview(
                        plan.diff, plan.summary,
                        replacement = plan.mirrorDiff?.let { diff ->
                            MergePreview(diff, requireNotNull(plan.mirrorSummary)) { valid ->
                                plan.replaceMatching(courses, valid)
                                SettingsStrings.current.dataCoursesMirrored
                            }
                        },
                    ) { valid ->
                        plan.applyTo(courses, valid)
                        SettingsStrings.current.mobileArchivePreferenceImportedCustomEvents(plan.diff.rows.single().added)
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
        summary = if (busy) SettingsStrings.current.webdavBusyDefault else summary,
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
                        if (current()) showBriefMessage(SettingsStrings.current.mobileArchivePreferenceCannotReadArchiveCheckFile)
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
                        if (current()) showBriefMessage(SettingsStrings.current.mobileArchivePreferenceImportFailedPreviewAgainRetry)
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
            SettingsStrings.current.mobileArchivePreferenceCustomEvents, SettingsStrings.current.mobileArchivePreferenceSaveCustomEventsAllSemesters,
            SettingsStrings.current.mobileArchivePreferenceUnencryptedFileContainsAccountId,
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
        SettingsStrings.current.mobileArchivePreferencePreferencesFavoriteVenues, SettingsStrings.current.mobileArchivePreferenceSaveAppearanceHapticsTextbookScrolling,
        SettingsStrings.current.mobileArchivePreferenceUnencryptedFileContainsTransferableDisplay,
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
        SettingsStrings.current.archiveExportSharedTitle,
        SettingsStrings.current.mobileArchivePreferenceExportSharedZipContainingAccounts,
        SettingsStrings.current.archiveExportPartialWarning,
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
                        FullImportDialogState.Empty(SettingsStrings.current.mobileArchivePreferenceArchiveWasAlreadyImported, SettingsStrings.current.mobileArchivePreferenceNoNeedImportAgain)
                    is SharedArchivePlanOutcome.Failed ->
                        FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceCannotReadArchive, outcome.reason, retryable = true)
                }
            } catch (cancel: CancellationException) {
                if (state is FullImportDialogState.Loading) state = FullImportDialogState.Hidden
                throw cancel
            } catch (_: Exception) {
                if (latestCurrent()) {
                    state = FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceCannotReadArchive, SettingsStrings.current.mobileArchivePreferenceCheckFileFormatSize, retryable = true)
                } else {
                    state = FullImportDialogState.Hidden
                }
            } finally {
                busy = false
            }
        }
    }

    ArrowPreference(
        title = SettingsStrings.current.mobileArchivePreferenceImportSharedDataArchive,
        summary = if (busy) SettingsStrings.current.webdavBusyDefault else SettingsStrings.current.mobileArchivePreferenceImportAccountPreferencesTimetableCustom,
        startAction = { SettingsIcon(Icons.Default.Download, SettingsColors.Blue) },
        onClick = { if (!busy && state is FullImportDialogState.Hidden) startPick() },
    )

    when (val shown = state) {
        FullImportDialogState.Hidden -> Unit
        FullImportDialogState.Loading -> RoundDialog(
            show = true,
            title = ArchiveImportPrompt.TITLE,
            onDismissRequest = {},
        ) {
            LoadingState(message = SettingsStrings.current.mobileArchivePreferenceReadingSharedArchive, compact = true)
        }
        is FullImportDialogState.Empty -> RoundDialog(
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
                        text = SettingsStrings.current.optionOff,
                        onClick = { state = FullImportDialogState.Hidden },
                        contentPadding = TextLinkDefaults.TouchPadding,
                    )
                },
            )
        }
        is FullImportDialogState.Error -> RoundDialog(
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
                        text = SettingsStrings.current.optionOff,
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
                                    FullImportDialogState.Empty(SettingsStrings.current.mobileArchivePreferenceArchiveWasAlreadyImported, SettingsStrings.current.mobileArchivePreferenceNoNeedImportAgain)
                                is SharedArchivePlanOutcome.Failed ->
                                    FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceCouldNotCalculateReplacementChanges, outcome.reason, retryable = false)
                            }
                        } catch (cancel: CancellationException) {
                            if (state === loading) state = loading.copy(mirrorLoading = false)
                            throw cancel
                        } catch (_: Exception) {
                            if (latestCurrent() && state === loading) {
                                state = FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceCouldNotCalculateReplacementChanges, SettingsStrings.current.mobileArchivePreferencePreviewAgainRetry, retryable = false)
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
                                    state = FullImportDialogState.Empty(SettingsStrings.current.mobileArchivePreferenceArchiveWasAlreadyImported, SettingsStrings.current.mobileArchivePreferenceNoNeedImportAgain)
                                is SharedArchiveImportOutcome.Failed ->
                                    state = FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceImportIncomplete, outcome.reason, retryable = false)
                            }
                        } catch (cancel: CancellationException) {
                            if (state === shown) state = FullImportDialogState.Hidden
                            throw cancel
                        } catch (_: Exception) {
                            if (latestCurrent()) {
                                state = FullImportDialogState.Error(SettingsStrings.current.mobileArchivePreferenceImportIncomplete, SettingsStrings.current.mobileArchivePreferencePreviewAgainRetry, retryable = false)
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
        title = SettingsStrings.current.mobileArchivePreferenceExport(title),
        summary = if (busy) SettingsStrings.current.commonLoadingExporting else summary,
        startAction = { SettingsIcon(Icons.Default.Upload, SettingsColors.Teal) },
        onClick = { if (!busy && current()) confirm = true },
    )
    if (confirm) RoundDialog(
        show = true, title = SettingsStrings.current.mobileArchivePreferenceExportDetail(title),
        summary = confirmation,
        onDismissRequest = { confirm = false },
    ) {
        Row(Modifier.fillMaxWidth()) {
            PillButton(text = SettingsStrings.current.cancel, onClick = { confirm = false }, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(20.dp))
            PillButton(text = SettingsStrings.current.mobileArchivePreferenceChooseSaveLocation, modifier = Modifier.weight(1f), onClick = {
                confirm = false
                if (busy || !current()) return@PillButton
                busy = true
                scope.launch {
                    try {
                        val zip = withContext(Dispatchers.Default) {
                            if (current()) prepare() else null
                        }
                        if (zip == null) {
                            if (current()) showBriefMessage(SettingsStrings.current.mobileArchivePreferenceNoExport(title))
                        } else try {
                            if (current() && save("$title.zip", zip, current) && current()) {
                                showBriefMessage(SettingsStrings.current.mobileArchivePreferenceExported(title))
                            }
                        } finally {
                            zip.fill(0)
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        if (current()) showBriefMessage(SettingsStrings.current.mobileArchivePreferenceExportFailedCheckLocalData)
                    } finally {
                        busy = false
                    }
                }
            })
        }
    }
}
