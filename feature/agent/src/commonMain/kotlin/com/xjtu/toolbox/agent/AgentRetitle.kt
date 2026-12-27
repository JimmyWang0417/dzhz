package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 改对话标题（#484）：用户明确要求时照改；话题明显换了时主代理也可以自己改。
 *
 * 工具一直交给模型（推送会话除外），当前标题写在用户消息开头的实时标签里（[tag]），和上一次带的一样就不重复。
 * 用户手动改过名的会话，模型自发改名会被拒（[AgentSessionPersistence.canAiRetitle]）；
 * 用户在对话里明确要改则照改，并当作用户自己的选择，之后不再自动改。
 */
internal object AgentRetitle {
    const val TOOL = "rename_conversation"

    fun definition(): JsonObject = agentTool(TOOL,
        "改本对话标题。",
        agentParams(
            "title" to agentStrProp("新标题，8 字以内。"),
            "requested_by_user" to agentBoolProp("用户要求改的为 true，自己改的为 false。"),
            required = listOf("title"),
        ))

    /** 注进用户消息实时标签里的那一段。 */
    fun tag(title: String): String = " · 对话标题：$title"

    /** 历史里最近一次告诉模型的标题；没带过为 null。标题只会在消息的第一行。 */
    fun lastIn(history: List<JsonElement>): String? = AgentNowTag.userTextsBackward(history).firstNotNullOfOrNull { text ->
        text.substringBefore('\n').takeIf { it.startsWith("[") && it.endsWith("]") && MARK in it }
            ?.substringAfter(MARK)?.removeSuffix("]")
    }

    private const val MARK = "对话标题："
}
