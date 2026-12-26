package com.xjtu.toolbox.agent

internal fun isToolRole(role: String) = role == "tool_event"

internal sealed class AgentRow {
    abstract val key: String
    data class User(val msg: ChatMessage, override val key: String) : AgentRow()
    data class Assistant(val msg: ChatMessage, override val key: String, val tools: List<ChatMessage> = emptyList()) : AgentRow()
}

/** 只有正文才分段；思考与工具记录在同一段内更新，等待分片时也保留原来的行。 */
internal fun groupAgentRows(
    messages: List<ChatMessage>,
    showReasoning: Boolean,
    loading: Boolean = false,
    startIndex: Int = 0,
): List<AgentRow> {
    val out = mutableListOf<AgentRow>()
    var i = startIndex
    while (i < messages.size) {
        val message = messages[i]
        if (message.role == "user") {
            out += AgentRow.User(message, "u-${message.timestamp}-$i")
            i++
            if (loading && i == messages.size) {
                out += AgentRow.Assistant(ChatMessage("assistant", "", timestamp = message.timestamp), "a-${message.timestamp}-$i-0")
            }
            continue
        }
        val start = i
        while (i < messages.size && messages[i].role != "user") i++
        val block = messages.subList(start, i)
        val turnStamp = messages.getOrNull(start - 1)?.timestamp ?: message.timestamp
        val rows = mutableListOf<AgentRow.Assistant>()
        val reasoning = mutableListOf<String>()
        val tools = mutableListOf<ChatMessage>()
        var assistant: ChatMessage? = null
        var segmentStarted = false
        fun emit(content: String) {
            val source = assistant ?: ChatMessage("assistant", "", timestamp = block.last().timestamp)
            rows += AgentRow.Assistant(
                source.copy(content = content, reasoningContent = if (showReasoning) reasoning.joinToString("\n\n") else "",
                    widgets = emptyList(), navSuggestions = emptyList()),
                "a-$turnStamp-$start-${rows.size}", tools.toList(),
            )
            reasoning.clear()
            tools.clear()
            assistant = null
            segmentStarted = false
        }
        for (entry in block) {
            segmentStarted = true
            if (isToolRole(entry.role)) tools += entry
            else {
                assistant = entry
                if (entry.reasoningContent.isNotBlank()) reasoning += entry.reasoningContent.trim()
                if (entry.content.isNotBlank()) emit(entry.content)
            }
        }
        val widgets = block.flatMap { it.widgets }
        val nav = block.flatMap { it.navSuggestions }.distinctBy { it.second }
        if (segmentStarted && (showReasoning && reasoning.isNotEmpty() || tools.isNotEmpty() || loading && i == messages.size)) emit("")
        if (rows.isEmpty() && (widgets.isNotEmpty() || nav.isNotEmpty())) emit("")
        if (rows.isNotEmpty()) {
            val last = rows.last()
            rows[rows.lastIndex] = last.copy(msg = last.msg.copy(widgets = widgets, navSuggestions = nav))
            out += rows
        }
    }
    return out
}

/**
 * 每个会话各持一份，只传 SnapshotStateList.toList() 的不可变快照。
 * 流式回复只重分最后一轮。逐条核对前缀引用，防止历史工具更新、推送插入或重新载入后沿用旧行。
 */
internal class AgentRowCache(private val showReasoning: Boolean) {
    private var previous: List<ChatMessage> = emptyList()
    private var wasLoading = false
    private var historyEnd = 0
    private var history: List<AgentRow> = emptyList()
    private var rows: List<AgentRow> = emptyList()

    fun group(messages: List<ChatMessage>, loading: Boolean): List<AgentRow> {
        if (messages === previous && loading == wasLoading) return rows
        // 最后一轮从 user 起算，保留等待占位行；纯推送会话没有 user，整段一起分组。
        val start = messages.indexOfLast { it.role == "user" }.coerceAtLeast(0)
        if (start != historyEnd || !sameHistory(messages)) {
            history = groupAgentRows(messages.subList(0, start), showReasoning)
            historyEnd = start
        }
        // 用原消息的绝对下标生成行键，避免切片后与历史行重名。
        val tail = groupAgentRows(messages, showReasoning, loading, startIndex = start)
        rows = if (history.isEmpty()) tail else JoinedRows(history, tail)
        previous = messages
        wasLoading = loading
        return rows
    }

    private fun sameHistory(messages: List<ChatMessage>): Boolean {
        if (messages === previous || historyEnd == 0) return true
        val old = previous.iterator()
        val current = messages.iterator()
        repeat(historyEnd) { if (old.next() !== current.next()) return false }
        return true
    }

    // LazyColumn 按下标取行，每个分片不必再拷贝整段历史。
    private class JoinedRows(
        private val history: List<AgentRow>,
        private val tail: List<AgentRow>,
    ) : AbstractList<AgentRow>(), RandomAccess {
        override val size = history.size + tail.size
        override fun get(index: Int) = if (index < history.size) history[index] else tail[index - history.size]
    }
}
