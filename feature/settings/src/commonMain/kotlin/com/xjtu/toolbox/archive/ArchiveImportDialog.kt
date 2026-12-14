package com.xjtu.toolbox.archive

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.theme.MiuixTheme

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
) {
    var mirrorStep by remember { mutableStateOf(false) }
    val summary = when {
        note != null -> note
        mirrorStep -> mirrorDiff?.let(ArchiveImportPrompt::mirrorSummary) ?: "正在比对…"
        else -> mergeDiff?.let(ArchiveImportPrompt::mergeSummary) ?: "正在读这份备份…"
    }
    OverlayDialog(
        show = true,
        title = if (mirrorStep) ArchiveImportPrompt.MIRROR_TITLE else ArchiveImportPrompt.TITLE,
        summary = summary,
        onDismissRequest = onCancel,
        modifier = modifier,
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (mirrorStep && note == null) {
                Text(
                    ArchiveImportPrompt.NO_BACKUP,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.error,
                    modifier = Modifier.padding(bottom = 12.dp),
                )
            }
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = if (mirrorStep) ArchiveImportPrompt.BACK else ArchiveImportPrompt.CANCEL,
                    onClick = { if (mirrorStep) mirrorStep = false else onCancel() },
                    enabled = !busy,
                    modifier = Modifier.weight(1f),
                )
                val diff = if (mirrorStep) mirrorDiff else mergeDiff
                if (note == null && diff != null && !diff.quiet) {
                    Spacer(Modifier.width(20.dp))
                    TextButton(
                        text = if (mirrorStep) ArchiveImportPrompt.MIRROR_CONFIRM else ArchiveImportPrompt.CONFIRM,
                        onClick = { onImport(if (mirrorStep) ArchiveImportMode.MIRROR else ArchiveImportMode.MERGE) },
                        enabled = !busy,
                        colors = if (mirrorStep) ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error)
                        else ButtonDefaults.textButtonColorsPrimary(),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            if (!mirrorStep && note == null && mergeDiff != null) {
                TextButton(
                    text = ArchiveImportPrompt.MIRROR_ENTRY,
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
