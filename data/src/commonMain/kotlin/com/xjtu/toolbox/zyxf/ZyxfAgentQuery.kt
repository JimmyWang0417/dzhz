// l10n-ignore-file: LLM agent tool output text
package com.xjtu.toolbox.zyxf

import com.xjtu.toolbox.agent.ScheduleAgentResult
import com.xjtu.toolbox.agent.ToolReply
import com.xjtu.toolbox.agent.ZyxfEntryRef
import com.xjtu.toolbox.agent.ZyxfWidget
import com.xjtu.toolbox.agent.argInt
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.auth.checkSessionGuard
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/** 学辅目录和搜索仅接收匿名元数据接口，不持有下载或文件读取能力。 */
internal class ZyxfAgentQuery(
    private val search: suspend (String) -> ZyxfApi.SearchResult,
    private val folder: suspend (Int, ZyxfApi.Sort, Boolean) -> List<ZyxfApi.Entry>,
    private val breadcrumb: suspend (Int) -> String,
) {
    /** The same anonymous transport as the materials browser, without exposing its download callback. */
    constructor(transfer: ZyxfTransfer) : this(
        search = { transfer.fetch(ZyxfApi.searchQuery(it)) },
        folder = { id, sort, desc -> transfer.fetch(ZyxfApi.folderQuery(id, sort, desc)) },
        breadcrumb = { transfer.fetch(ZyxfApi.breadcrumbQuery(it)) },
    )

    private suspend fun checkCurrent() {
        currentCoroutineContext().ensureActive()
        checkSessionGuard()
    }

    suspend fun query(
        args: JsonObject,
        canSave: Boolean = false,
        failure: (Exception) -> String = { ToolReply.failed("list_zyxf", "request_failed") },
    ): ScheduleAgentResult {
        checkCurrent()
        val keyword = args.argStr("keyword").orEmpty()
        val result = try {
            if (keyword.isNotBlank()) {
                searchResult(keyword, search(keyword), canSave)
            } else {
                browse((args.argInt("folder_id") ?: 0).coerceAtLeast(0), canSave)
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            checkCurrent()
            ScheduleAgentResult(failure(e))
        }
        checkCurrent()
        return result
    }

    private fun searchResult(keyword: String, r: ZyxfApi.SearchResult, canSave: Boolean): ScheduleAgentResult {
        if (r.entries.isEmpty()) return ScheduleAgentResult(ToolReply.empty("keyword: $keyword"))
        val text = buildString {
            append("仲英学辅资料站「$keyword」检索结果（共 ${r.entries.size} 条")
            if (r.truncated) append("，服务端已截断")
            append("）：\n")
            r.entries.take(25).forEach { append("• ${zyxfLine(it)}\n") }
            if (canSave) append("\ntap_to_download: true")
        }.trimEnd()
        return ScheduleAgentResult(text, zyxfWidgetOf(keyword, r.entries))
    }

    private suspend fun browse(folderId: Int, canSave: Boolean): ScheduleAgentResult {
        val entries = folder(folderId, ZyxfApi.Sort.MANUAL, false)
        checkCurrent()
        val where = if (folderId == 0) "根目录" else try {
            breadcrumb(folderId).ifBlank { "目录 $folderId" }
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            "目录 $folderId"
        }
        if (entries.isEmpty()) return ScheduleAgentResult("仲英学辅资料站 $where 是空的。")
        val text = buildString {
            append("仲英学辅资料站 · $where（${entries.size} 项）：\n")
            entries.take(40).forEach { append("• ${zyxfLine(it)}\n") }
            if (entries.size > 40) append("…（还有 ${entries.size - 40} 项）\n")
            if (canSave) append("\ntap_to_download: true")
        }.trimEnd()
        return ScheduleAgentResult(text, zyxfWidgetOf(where, entries))
    }

    /** 一行条目的统一写法，目录和文件在同一份列表里要能一眼分清。 */
    private fun zyxfLine(e: ZyxfApi.Entry): String = buildString {
        if (e.isFolder) {
            append("📁 ${e.name}（目录 ID ${e.id}）")
        } else {
            append("📄 ${e.name}（文件 ID ${e.id}")
            e.sizeText.takeIf { it.isNotBlank() }?.let { append("，$it") }
            if (!e.readable) append("，不可直接阅读")
            append("）")
        }
        e.path.takeIf { it.isNotBlank() }?.let { append("  ← $it") }
    }

    /** 把条目转成卡片。只带 UI 要用的字段，卡片得随会话一起存盘。 */
    private fun zyxfWidgetOf(
        query: String,
        entries: List<ZyxfApi.Entry>,
    ) = ZyxfWidget(
        query = query,
        items = entries.take(20).map {
            ZyxfEntryRef(
                id = it.id,
                name = it.name,
                path = it.path,
                sizeText = it.sizeText,
                isFolder = it.isFolder,
            )
        },
    )
}
