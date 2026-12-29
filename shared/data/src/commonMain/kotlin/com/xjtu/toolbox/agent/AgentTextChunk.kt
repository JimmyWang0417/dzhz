package com.xjtu.toolbox.agent

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
internal data class AgentTextChunk(val part: Int, val parts: Int, val body: String)

/** 按 UTF-16 单元数分段，代理对跨界时整体留给下一段。只截取请求的那一段，越界时返回首段或末段。 */
internal fun agentTextChunk(text: String, requested: Int, limit: Int): AgentTextChunk {
    require(limit >= 2) { SharedDataStrings.current.agentChunkLimitMin }
    val page = requested.coerceAtLeast(1)
    var start = 0
    var parts = 1
    var body: String? = null
    while (text.length - start > limit) {
        var end = start + limit
        if (text[end - 1].isHighSurrogate() && text[end].isLowSurrogate()) end--
        if (parts == page) body = text.substring(start, end)
        // 从实际边界继续计数，连续退让可能增加总段数。
        start = end
        parts++
    }
    return AgentTextChunk(minOf(page, parts), parts, body ?: text.substring(start))
}
