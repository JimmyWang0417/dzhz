package com.xjtu.toolbox.agent

import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentInfoPrivacy
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Restricted student_info for hosts that can only supply an already cached academic profile. */
internal object PublicStudentInfoQuery {
    const val NAME = "student_info"

    // Explicit selectors, never serialization of the profile or fuzzy matching on user input.
    private val fields = mapOf<String, (HelloProfile) -> String>(
        "学院" to { it.departmentName },
        "书院" to { it.academyName },
        "专业" to { it.professionName },
        "班级" to { it.className },
        "校区" to { it.campusName },
        "年级" to { it.grade.takeIf { year -> year > 0 }?.toString().orEmpty() },
        "学制" to { it.schoolingLen.takeIf { years -> years > 0 }?.let { years -> "${years}年" }.orEmpty() },
    ).filterKeys { StudentInfoPrivacy.levelOf(it) == StudentFieldLevel.PUBLIC }

    val definition = agentTool(
        NAME, "从当前账号的本机缓存读取指定的公开学籍字段：${fields.keys.joinToString("、")}。不联网刷新。",
        agentParams("fields" to buildJsonObject {
            put("type", "array")
            put("items", agentEnumProp("栏目名", *fields.keys.toTypedArray()))
        }, required = listOf("fields")),
    )

    fun query(args: JsonObject, cached: () -> HelloProfile?, fallback: (() -> StudentInfoDoc?)?): String {
        val requested = args["fields"] as? JsonArray ?: return ToolReply.missing("fields")
        if (requested.isEmpty()) return ToolReply.missing("fields")
        val names = linkedSetOf<String>()
        for (item in requested) {
            val key = (item as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            if (key == null || key !in fields) return ToolReply.badValue("fields", fields.keys.joinToString("/"))
            names += key
        }
        val profile = cached()
        // Never combine two snapshots. The public cache also includes names, IDs and advisor contacts.
        val basic = if (profile != null) emptyList() else {
            val doc = fallback?.invoke() ?: return ToolReply.failed(NAME, "profile_unavailable")
            doc.parts.filterNot { it.restricted }.flatMap { it.rows.flatten() }
                .filter { it.level == StudentFieldLevel.PUBLIC && it.caption.trim() in names }
        }
        return names.mapNotNull { name ->
            val value = if (profile != null) fields.getValue(name)(profile)
                else basic.firstOrNull { it.caption.trim() == name && it.value.isNotBlank() }?.value
            value?.trim()?.takeIf { it.isNotEmpty() }?.let { "$name：$it" }
        }.joinToString("\n").ifEmpty { ToolReply.empty(NAME) }
    }
}
