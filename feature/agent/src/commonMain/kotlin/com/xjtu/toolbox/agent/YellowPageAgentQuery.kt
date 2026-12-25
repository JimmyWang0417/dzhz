package com.xjtu.toolbox.agent

import com.xjtu.toolbox.yellowpage.YellowPageSource
import kotlinx.serialization.json.JsonObject

suspend fun yellowPageAgentQuery(source: YellowPageSource, args: JsonObject): String =
    yellowPageAgentQuery(source, args.argStr("query"), args.argStr("category"), args.argInt("limit") ?: 10)

suspend fun yellowPageAgentQuery(
    source: YellowPageSource,
    query: String?,
    category: String?,
    limit: Int,
): String {
    val data = source.getData()
    val categoryId = category?.takeIf { it.isNotBlank() }?.let { name ->
        data.categories.firstOrNull {
            it.name == name || it.name.contains(name) || name.contains(it.name)
        }?.id ?: return ToolReply.notFound("category", name, data.categories.map { it.name })
    }
    val keyword = query.orEmpty().trim()
    val result = data.departments.asSequence()
        .filter { categoryId == null || it.categoryId == categoryId }
        .filter {
            keyword.isBlank() ||
                it.name.contains(keyword, ignoreCase = true) ||
                it.phone.contains(keyword, ignoreCase = true)
        }
        .take(limit.coerceIn(1, 20))
        .toList()
    if (result.isEmpty()) return ToolReply.empty("yellow_page")
    return buildString {
        append("校园黄页")
        if (data.updateTime.isNotBlank()) append("（更新于${data.updateTime}）")
        append("：\n")
        result.forEach { department ->
            val categoryName = data.categories.firstOrNull { it.id == department.categoryId }?.name
            append("${department.name}｜${department.phone}")
            categoryName?.let { append("｜$it") }
            append("\n")
        }
        if (result.size == limit.coerceIn(1, 20)) append("（已按 limit 截断）")
    }.trimEnd()
}
