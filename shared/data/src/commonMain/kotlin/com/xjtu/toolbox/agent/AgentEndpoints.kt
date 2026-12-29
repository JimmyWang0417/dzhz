package com.xjtu.toolbox.agent

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.arr
import com.xjtu.toolbox.util.stringValue
import kotlinx.serialization.json.jsonObject

fun AgentConfig.streamPath(): String = when (effectiveApiFormat) {
    AgentConfig.API_ANTHROPIC -> "/anthropic/v1/messages"
    AgentConfig.API_RESPONSES -> "/responses"
    else -> "/chat/completions"
}

fun parseAgentModels(body: String): List<String> {
    val data = runCatching {
        AppJson.parseToJsonElement(body).jsonObject.arr("data")
    }.getOrNull() ?: throw RuntimeException(SharedDataStrings.current.agentResponseUnparseable)

    return data.mapNotNull { it.jsonObject.get("id")?.stringValue }
        .distinct()
        .sorted()
        .ifEmpty { throw RuntimeException(SharedDataStrings.current.agentNoModelsReturned) }
}
