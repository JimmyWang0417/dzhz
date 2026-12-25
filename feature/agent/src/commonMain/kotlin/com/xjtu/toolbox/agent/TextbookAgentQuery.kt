package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.JwxtScheduleSource
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleTermStore
import com.xjtu.toolbox.schedule.TextbookItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 日程中的课程教材清单。只读教务报表，不打开在线教材或读取书页。 */
object TextbookAgentQuery {
    suspend fun load(
        course: String?,
        term: String?,
        cache: ScheduleCacheStore,
        studentId: String,
        source: suspend () -> JwxtScheduleSource?,
        isCurrent: () -> Boolean,
        online: Boolean = true,
        unavailable: suspend () -> String = { ToolReply.failed("get_textbooks", "unavailable") },
        failure: (Exception) -> String = { ToolReply.failed("get_textbooks", "request_failed") },
    ): String {
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (!isCurrent()) throw StaleSessionOperation()
        }
        checkOwner()
        val requestedTerm = term?.takeIf { it.isNotBlank() } ?: ScheduleCache.readCurrentTerm(cache)
        fun fallback(): String? {
            checkOwner()
            val code = requestedTerm?.takeIf { it.isNotBlank() } ?: return null
            return ScheduleCache.readTextbooks(cache, code)?.let { textbooksReply(course, code, it, cached = true) }
        }
        val result = try {
            val api = if (online) source() else null
            checkOwner()
            if (!online) {
                fallback() ?: ToolReply.noCache(ToolReply.failed("get_textbooks", "offline"))
            } else if (api == null) {
                unavailable()
            } else {
                val code = requestedTerm ?: api.currentTerm()
                checkOwner()
                try {
                    ScheduleTermStore.merge(cache, api.termNames())
                } catch (e: Exception) {
                    if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
                }
                if (studentId.isBlank()) return ToolReply.failed("lookup", "no_student_id")
                val books = api.textbooks(studentId, code)
                checkOwner()
                ScheduleCache.writeTextbooks(cache, code, books)
                textbooksReply(course, code, books, cached = false)
            }
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            fallback() ?: failure(e)
        }
        checkOwner()
        return result
    }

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
