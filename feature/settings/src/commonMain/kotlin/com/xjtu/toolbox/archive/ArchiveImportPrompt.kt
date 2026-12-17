package com.xjtu.toolbox.archive

/**
 * 导入弹窗的话术 —— **三端逐字同一句**（弹窗本身见 [ArchiveImportDialog]）。
 *
 * 说结果，不说机制：「将新增 3 条日程、补上 12 项设置」，而不是「写入 N 个键」。
 * 默认就是合并（本机已有的不动）；用备份替换本机是单独一步，按钮直接写「替换并删除」。
 */
object ArchiveImportPrompt {

    const val TITLE: String = "导入数据存档"
    const val CONFIRM: String = "导入"
    const val CANCEL: String = "取消"

    /** 第一屏底下那个入口：进第二屏看替换会删掉什么。 */
    const val MIRROR_ENTRY: String = "用备份替换本机…"
    const val MIRROR_TITLE: String = "用备份替换本机"
    const val MIRROR_CONFIRM: String = "替换并删除"
    const val BACK: String = "返回"

    /** 替换前的交代（用户已明确接受：覆盖前不自动备份）。 */
    const val NO_BACKUP: String = "替换前不会自动备份，删掉的数据在本机找不回来。登录信息、账号列表不会被删。"

    /** 合并会发生什么：只写本机没有的。 */
    fun mergeSummary(diff: ArchiveImportDiff): String {
        val parts = rowParts(diff.rows, replaced = false) + settingParts(added = diff.keysAdded + diff.keysOverwritten, files = diff.filesAdded + diff.filesOverwritten)
        if (parts.isEmpty()) return "本机已经有这份备份里的全部内容，导入不会改动什么。"
        return "将" + parts.joinToString("、") + "；本机已有的内容不动。" + skippedTail(diff)
    }

    /** 替换会发生什么：删掉、改写、新增各多少。 */
    fun mirrorSummary(diff: ArchiveImportDiff): String {
        val parts = buildList {
            if (diff.deletes > 0) add("删除本机 ${diff.deletes} 项备份里没有的设置和记录")
            if (diff.overwrites > 0) add("按备份改写 ${diff.overwrites} 项")
            addAll(rowParts(diff.rows, replaced = true))
            if (diff.keysAdded + diff.filesAdded > 0) add("补上 ${diff.keysAdded + diff.filesAdded} 项")
        }
        if (parts.isEmpty()) return "本机与这份备份已经一致，替换不会改动什么。"
        return "将" + parts.joinToString("、") + "。" +
            (if (diff.keysProtected > 0) "另有 ${diff.keysProtected} 项登录相关的设置保留不动。" else "") +
            skippedTail(diff)
    }

    /** 导入做完之后那一句。 */
    fun resultMessage(result: ImportResult.Ok): String {
        val parts = buildList {
            result.rows.forEach { r ->
                if (r.added > 0) add("新增 ${r.added} ${r.family.label}")
                if (r.replaced > 0) add("替换 ${r.replaced} ${r.family.label}")
            }
            if (result.keysDeleted + result.filesDeleted > 0) add("删除 ${result.keysDeleted + result.filesDeleted} 项")
            val settings = result.keysWritten + result.filesWritten
            if (settings > 0) add("写入 $settings 项设置和记录")
        }
        val head = if (parts.isEmpty()) "导入完成，本机没有需要改动的" else "导入完成：" + parts.joinToString("、")
        val failed = result.rowsFailed.takeIf { it.isNotEmpty() }
            ?.joinToString("、") { it.title }
            ?.let { "；$it 没写进去，可以再导一次" }.orEmpty()
        return head + failed
    }

    private fun rowParts(rows: List<RowFamilyChange>, replaced: Boolean): List<String> = buildList {
        rows.forEach { r ->
            if (r.added > 0) add("新增 ${r.added} ${r.family.label}")
            if (replaced && r.replaced > 0) add("替换 ${r.replaced} ${r.family.label}")
        }
    }

    private fun settingParts(added: Int, files: Int): List<String> = buildList {
        if (added > 0) add("补上 $added 项设置")
        if (files > 0) add("$files 份记录")
    }

    private fun skippedTail(diff: ArchiveImportDiff): String {
        val skipped = diff.filesSkipped + diff.rows.sumOf { it.skipped }
        return if (skipped > 0) "有 $skipped 条在本机用不上，会跳过。" else ""
    }

    // ── 按档位给出差异摘要（[ArchiveImportPlan.summary] 与网页换档位时都用它）──
    fun diffSummary(mode: ArchiveImportMode, diff: ArchiveImportDiff): String =
        if (mode == ArchiveImportMode.MIRROR) mirrorSummary(diff) else mergeSummary(diff)
}
