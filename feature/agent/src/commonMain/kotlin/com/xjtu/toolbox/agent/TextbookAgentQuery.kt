package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleTermStore
import com.xjtu.toolbox.schedule.TextbookItem

/** 日程中的课程教材清单。只读教务报表，不打开在线教材或读取书页。 */
object TextbookAgentQuery {
    suspend fun load(
        course: String?,
        term: String?,
        cache: ScheduleCacheStore,
        studentId: String,
        source: suspend () -> JwxtScheduleSource?,
        isCurrent: () -> Boolean = { true },
        online: Boolean = true,
        unavailable: suspend () -> String = { ToolReply.failed("get_textbooks", "unavailable") },
    ): String {
        val requestedTerm = (term?.takeIf { it.isNotBlank() } ?: ScheduleCache.readCurrentTerm(cache))?.takeIf { it.isNotBlank() }
        fun cached(): String? = requestedTerm?.let { code ->
            ScheduleCache.readTextbooks(cache, code)?.let { textbooksReply(course, code, it, cached = true) }
        }
        if (!online) {
            checkAgentTurn(isCurrent)
            return cached() ?: ToolReply.noCache(ToolReply.failed("get_textbooks", "offline"))
        }
        return agentLiveQuery<Books?, String>(
            isCurrent,
            read = read@{
                val api = source() ?: return@read null
                val code = requestedTerm ?: api.currentTerm()
                val names = optionalRead { api.termNames() }.orEmpty()
                Books(code, names, if (studentId.isBlank()) null else api.textbooks(studentId, code))
            },
            onFailure = { cached() ?: agentFailure("get_textbooks", it) },
        ) { found ->
            if (found == null) return@agentLiveQuery unavailable()
            ScheduleTermStore.merge(cache, found.termNames)
            val books = found.items ?: return@agentLiveQuery ToolReply.failed("lookup", "no_student_id")
            ScheduleCache.writeTextbooks(cache, found.term, books)
            textbooksReply(course, found.term, books, cached = false)
        }
    }

    /** [items] 为 null：没有学号，查不了。 */
    private class Books(val term: String, val termNames: Map<String, String>, val items: List<TextbookItem>?)

    private fun textbooksReply(course: String?, termCode: String, items: List<TextbookItem>, cached: Boolean): String {
        val key = course?.trim().orEmpty()
        val filtered = if (key.isBlank()) items else items.filter {
            it.courseName.contains(key, ignoreCase = true) ||
                it.textbookName.contains(key, ignoreCase = true)
        }
        if (filtered.isEmpty()) {
            return ToolReply.empty("textbooks; term: $termCode" + if (key.isBlank()) "" else "; course: $key")
        }
        return buildString {
            if (cached) append("source: cache\n")
            append("${termCode}教材信息")
            if (key.isNotBlank()) append("（筛选：$key）")
            append("，共${filtered.size}条：\n")
            filtered.sortedBy { if (it.hasSubstantiveTextbook) 0 else 1 }.take(30).forEach { appendTextbook(it) }
            if (filtered.size > 30) append("shown: 30/${filtered.size}")
        }.trimEnd()
    }

    private fun StringBuilder.appendTextbook(item: TextbookItem) {
        append("• ${item.courseName.ifBlank { "未知课程" }}：")
        if (!item.hasSubstantiveTextbook) {
            append("无")
        } else {
            append("《${item.textbookName}》")
            val meta = buildList {
                if (item.author.isNotBlank()) add(item.author)
                if (item.publisher.isNotBlank()) add(item.publisher)
                if (item.edition.isNotBlank()) add(item.edition)
                if (item.isbn.isNotBlank() && !item.isbn.startsWith("978000000000")) add("ISBN ${item.isbn}")
                if (item.price.isNotBlank()) add("¥${item.price}")
            }
            if (meta.isNotEmpty()) append("（${meta.joinToString(" · ")}）")
        }
        append("\n")
    }
}
