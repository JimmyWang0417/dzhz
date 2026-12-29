// l10n-ignore-file
package com.xjtu.toolbox.lms

import kotlinx.serialization.json.*

internal class LmsCourseToolsResponseException(message: String) : Exception(message)

internal class LmsCourseToolsApi(private val get: suspend (String) -> JsonElement) : LmsCourseTools {
    private suspend fun read(id: Int, path: LmsPath): JsonElement {
        require(id > 0)
        return get(path.path(id))
    }

    override suspend fun aiCapabilities(courseId: Int) =
        courseCapabilities(read(courseId, LmsPath.COURSE_AI_CAPABILITIES), courseId)

    override suspend fun assistant(courseId: Int) =
        read(courseId, LmsPath.COURSE_ASSISTANT).summary("persona", "course_id", courseId, "name", "introduction", "description")

    override suspend fun nodes(courseId: Int) =
        toolEntries(read(courseId, LmsPath.COURSE_KNOWLEDGE_NODES), "knowledge_nodes", courseId)

    override suspend fun nodeDetail(id: Int) =
        read(id, LmsPath.KNOWLEDGE_NODE).summary("knowledge_node", "id", id, "name", "description", "content")

    override suspend fun corrections(courseId: Int) =
        toolEntries(read(courseId, LmsPath.COURSE_CORRECTIONS), "correction_books", courseId)

    override suspend fun subject(id: Int) =
        read(id, LmsPath.CORRECTION_SUBJECT).summary("subject", "correction_book_id", id, "title", "stem", "content")

    override suspend fun notebook(id: Int) =
        read(id, LmsPath.COURSE_NOTEBOOK).summary("notebook", "id", id, "title", "name", "description")
}

private fun invalidToolResponse(): Nothing = throw LmsCourseToolsResponseException("无法识别学堂课程数据")
private fun JsonObject.id(key: String) = (get(key) as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
private fun JsonObject.label(key: String) =
    (get(key) as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf { it.isNotEmpty() }

internal fun JsonElement.summary(wrapper: String, idField: String, expected: Int, vararg fields: String): String {
    val root = this as? JsonObject ?: invalidToolResponse()
    val obj = root[wrapper] as? JsonObject ?: root
    if (idField in obj && obj.id(idField) != expected) invalidToolResponse()
    return fields.mapNotNull(obj::label).distinct().joinToString("\n").ifBlank { invalidToolResponse() }
}

internal fun toolEntries(data: JsonElement, key: String, courseId: Int): List<LmsToolEntry> {
    val rows = data as? JsonArray ?: (data as? JsonObject)?.get(key) as? JsonArray ?: invalidToolResponse()
    return rows.mapIndexed { index, row ->
        val obj = row as? JsonObject ?: invalidToolResponse()
        if ("course_id" in obj && obj.id("course_id") != courseId) invalidToolResponse()
        val id = obj.id("id") ?: invalidToolResponse()
        val title = obj.label("name") ?: obj.label("title") ?:
            if (key == "correction_books") "错题 ${index + 1}" else invalidToolResponse()
        LmsToolEntry(id, title, obj.id("notebook_id"))
    }.distinctBy { it.id }
}

private val capabilityLabels = mapOf(
    "airChatbot" to "AI 对话", "airSolver" to "AI 答疑", "knowledgeGraph" to "知识图谱",
    "videoAiCaption" to "视频智能字幕", "videoAiTopic" to "视频智能章节",
)

internal fun courseCapabilities(data: JsonElement, courseId: Int): List<String> {
    val root = data as? JsonObject
    val rows = data as? JsonArray ?: root?.get("courses") as? JsonArray
    val row = if (rows != null) {
        if (rows.isEmpty()) return emptyList()
        val entries = rows.map { it as? JsonObject ?: invalidToolResponse() }
        if (entries.any { it.id("course_id") == null }) invalidToolResponse()
        entries.firstOrNull { it.id("course_id") == courseId } ?: return emptyList()
    } else {
        root ?: invalidToolResponse()
        root[courseId.toString()] ?: root.takeIf { it.id("course_id") == courseId } ?: run {
            // 仅在能确认其余各项都是有效课程能力时，才把缺项当作当前课程无能力。
            if (root.isEmpty()) invalidToolResponse()
            for ((key, value) in root) {
                val id = key.toIntOrNull()?.takeIf { it > 0 && it.toString() == key } ?: invalidToolResponse()
                capabilityNames(value, id)
            }
            return emptyList()
        }
    }
    return capabilityNames(row, courseId)
}

private fun capabilityNames(row: JsonElement, courseId: Int): List<String> {
    if (row is JsonObject && "course_id" in row && row.id("course_id") != courseId) invalidToolResponse()
    val flags = (row as? JsonObject)?.get("abilities") ?: row
    if (flags is JsonArray) {
        return flags.map { capabilityLabels[(it as? JsonPrimitive)?.content] ?: invalidToolResponse() }.distinct()
    }
    if (flags !is JsonObject || flags.keys.none { it in capabilityLabels }) invalidToolResponse()
    return capabilityLabels.mapNotNull { (key, label) ->
        if (key !in flags) return@mapNotNull null
        val enabled = (flags[key] as? JsonPrimitive)?.booleanOrNull ?: invalidToolResponse()
        label.takeIf { enabled }
    }
}
