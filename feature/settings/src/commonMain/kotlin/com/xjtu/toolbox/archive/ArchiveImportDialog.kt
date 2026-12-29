package com.xjtu.toolbox.archive

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundDialog
import com.xjtu.toolbox.settings.l10n.SettingsStrings

/**
 * 导入存档的弹窗（三端同一个）。
 *
 * 第一屏直接说合并的结果（[ArchiveImportPrompt.mergeSummary]），按钮「取消 / 导入」；
 * 底下一个「用备份替换本机…」入口进第二屏，说清替换会删掉、改写多少（[ArchiveImportPrompt.mirrorSummary]），
 * 按钮「返回 / 替换并删除」。没有单选档位：默认就是合并，替换是一个单独的、写明后果的动作。
 *
 * @param mergeDiff 合并会发生什么；null = 还在读档案
 * @param mirrorDiff 替换会发生什么；null = 还没算（进第二屏时调 [onNeedMirror] 让宿主去算）
 * @param note 档案不可用、已经导过这类话；非空时只显示它和「取消」
 * @param busy 正在导入：按钮都不能点
 */
@Composable
fun ArchiveImportDialog(
    mergeDiff: ArchiveImportDiff?,
    mirrorDiff: ArchiveImportDiff?,
    note: String?,
    busy: Boolean,
    onNeedMirror: () -> Unit,
    onImport: (ArchiveImportMode) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    mergeOnlySummary: String? = null,
    rowReplacementSummary: String? = null,
) {
    var mirrorStep by remember { mutableStateOf(false) }
    val strings = SettingsStrings.current
    val summary = when {
        note != null -> note
        mirrorStep && rowReplacementSummary != null -> rowReplacementSummary
        mergeOnlySummary != null -> mergeOnlySummary
        mirrorStep -> mirrorDiff?.let(ArchiveImportPrompt::mirrorSummary) ?: SettingsStrings.current.archiveComparing
        else -> mergeDiff?.let(ArchiveImportPrompt::mergeSummary) ?: SettingsStrings.current.archiveReading
    }
    RoundDialog(
        show = true,
        title = when {
            !mirrorStep -> ArchiveImportPrompt.TITLE
            rowReplacementSummary != null -> SettingsStrings.current.archiveImportDialogReplaceMatchingEvents
            else -> ArchiveImportPrompt.MIRROR_TITLE
        },
        summary = summary.takeIf { mergeOnlySummary == null },
        onDismissRequest = onCancel,
    ) {
        Column(Modifier.fillMaxWidth()) {
            // Keep both actions reachable even for long lists of display preferences.
            if (mergeOnlySummary != null) {
                Text(
                    text = summary,
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                        .padding(bottom = 12.dp).verticalScroll(rememberScrollState()),
                    style = DzhzTheme.type.body,
                    color = DzhzTheme.colors.ink,
                )
            }
            if (mirrorStep && note == null) {
                Text(
                    if (rowReplacementSummary != null) SettingsStrings.current.archiveImportDialogExistingEntriesOverwrittenWithoutAutomatic else ArchiveImportPrompt.NO_BACKUP,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.danger,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            Row(Modifier.fillMaxWidth()) {
                PillButton(
                    text = if (mirrorStep) ArchiveImportPrompt.BACK else ArchiveImportPrompt.CANCEL,
                    onClick = { if (mirrorStep) mirrorStep = false else onCancel() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
                val diff = if (mirrorStep) mirrorDiff else mergeDiff
                if (note == null && diff != null && !diff.quiet) {
                    Spacer(Modifier.width(20.dp))
                    PillButton(
                        text = when {
                            !mirrorStep -> ArchiveImportPrompt.CONFIRM
                            rowReplacementSummary != null -> SettingsStrings.current.archiveImportDialogConfirmReplacement
                            else -> ArchiveImportPrompt.MIRROR_CONFIRM
                        },
                        onClick = { onImport(if (mirrorStep) ArchiveImportMode.MIRROR else ArchiveImportMode.MERGE) },
                        enabled = !busy,
                        primary = true, danger = mirrorStep,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if ((mergeOnlySummary == null || rowReplacementSummary != null) && !mirrorStep && note == null && mergeDiff != null) {
                PillButton(
                    text = if (rowReplacementSummary != null) SettingsStrings.current.archiveImportDialogReplaceMatchingEventsBackup else ArchiveImportPrompt.MIRROR_ENTRY,
                    onClick = {
                        mirrorStep = true
                        onNeedMirror()
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                )
            }
        }
    }
}
