package com.xjtu.toolbox.archive

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import com.xjtu.toolbox.ui.l10n.CommonStrings

/**
 * 导入弹窗的话术 —— **三端逐字同一句**（弹窗本身见 [ArchiveImportDialog]）。
 *
 * 说结果，不说机制：「将新增 3 条日程、补上 12 项设置」，而不是「写入 N 个键」。
 * 默认就是合并（本机已有的不动）；用备份替换本机是单独一步，按钮直接写「替换并删除」。
 */
object ArchiveImportPrompt {

    val TITLE: String get() = SettingsStrings.current.archiveImportTitle
    val CONFIRM: String get() = SettingsStrings.current.archiveImportConfirm
    val CANCEL: String get() = CommonStrings.current.cancel

    /** 第一屏底下那个入口：进第二屏看替换会删掉什么。 */
    val MIRROR_ENTRY: String get() = SettingsStrings.current.archiveMirrorEntry
    val MIRROR_TITLE: String get() = SettingsStrings.current.archiveMirrorTitle
    val MIRROR_CONFIRM: String get() = SettingsStrings.current.archiveMirrorConfirm
    val BACK: String get() = CommonStrings.current.back

    /** 替换前的交代（用户已明确接受：覆盖前不自动备份）。 */
    val NO_BACKUP: String get() = SettingsStrings.current.archiveMirrorNoBackupWarning

    /** 合并会发生什么：只写本机没有的。 */
    fun mergeSummary(diff: ArchiveImportDiff): String {
        val strings = SettingsStrings.current
        val parts = rowParts(diff.rows, replaced = false) + settingParts(added = diff.keysAdded + diff.keysOverwritten, files = diff.filesAdded + diff.filesOverwritten)
        if (parts.isEmpty()) return strings.archiveMergeNoop
        return strings.archiveMergeSummary(parts.joinToString(strings.archiveListSeparator), skippedTail(diff))
    }

    /** 替换会发生什么：删掉、改写、新增各多少。 */
    fun mirrorSummary(diff: ArchiveImportDiff): String {
        val strings = SettingsStrings.current
        val parts = buildList {
            if (diff.deletes > 0) add(strings.archiveMirrorDeleteItems(diff.deletes))
            if (diff.overwrites > 0) add(strings.archiveMirrorOverwriteItems(diff.overwrites))
            addAll(rowParts(diff.rows, replaced = true))
            if (diff.keysAdded + diff.filesAdded > 0) add(strings.archiveMirrorAddItems(diff.keysAdded + diff.filesAdded))
        }
        if (parts.isEmpty()) return strings.archiveMirrorNoop
        return strings.archiveMirrorSummary(
            parts = parts.joinToString(strings.archiveListSeparator),
            protected = if (diff.keysProtected > 0) strings.archiveMirrorProtected(diff.keysProtected) else "",
            tail = skippedTail(diff),
        )
    }

    /** 导入做完之后那一句。 */
    fun resultMessage(result: ImportResult.Ok): String {
        val strings = SettingsStrings.current
        val parts = buildList {
            result.rows.forEach { r ->
                if (r.added > 0) add(strings.archiveResultAddRow(r.added, r.family.label))
                if (r.replaced > 0) add(strings.archiveResultReplaceRow(r.replaced, r.family.label))
            }
            if (result.keysDeleted + result.filesDeleted > 0) add(strings.archiveResultDeleteItems(result.keysDeleted + result.filesDeleted))
            val settings = result.keysWritten + result.filesWritten
            if (settings > 0) add(strings.archiveResultWriteSettings(settings))
        }
        val head = if (parts.isEmpty()) strings.archiveResultNoop else strings.archiveResultSummary(parts.joinToString(strings.archiveListSeparator))
        val failed = result.rowsFailed.takeIf { it.isNotEmpty() }
            ?.joinToString(strings.archiveListSeparator) { it.title }
            ?.let { strings.archiveResultRowsFailed(it) }.orEmpty()
        return head + failed
    }

    private fun rowParts(rows: List<RowFamilyChange>, replaced: Boolean): List<String> {
        val strings = SettingsStrings.current
        return buildList {
            rows.forEach { r ->
                if (r.added > 0) add(strings.archiveResultAddRow(r.added, r.family.label))
                if (replaced && r.replaced > 0) add(strings.archiveResultReplaceRow(r.replaced, r.family.label))
            }
        }
    }

    private fun settingParts(added: Int, files: Int): List<String> {
        val strings = SettingsStrings.current
        return buildList {
            if (added > 0) add(strings.archiveSettingAddItems(added))
            if (files > 0) add(strings.archiveSettingFiles(files))
        }
    }

    private fun skippedTail(diff: ArchiveImportDiff): String {
        val skipped = diff.filesSkipped + diff.rows.sumOf { it.skipped }
        return if (skipped > 0) SettingsStrings.current.archiveSkippedTail(skipped) else ""
    }

    // ── 按档位给出差异摘要（[ArchiveImportPlan.summary] 与网页换档位时都用它）──
    fun diffSummary(mode: ArchiveImportMode, diff: ArchiveImportDiff): String =
        if (mode == ArchiveImportMode.MIRROR) mirrorSummary(diff) else mergeSummary(diff)
}
