// l10n-ignore-file (LLM agent tool schema & result text)
package com.xjtu.toolbox.agent

import com.xjtu.toolbox.profile.StudentFieldLevel
import com.xjtu.toolbox.profile.StudentInfoDoc
import com.xjtu.toolbox.profile.StudentInfoField
import com.xjtu.toolbox.profile.StudentInfoPrivacy
import com.xjtu.toolbox.util.AppJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Shared KMP student profile agent tool (`student_info`, #721):
 * - [StudentFieldLevel.PUBLIC]: returned directly;
 * - [StudentFieldLevel.PERSONAL]: requires per-request user confirmation via [confirm] before returning,
 *   and registers plaintext->masked pairs in [StudentInfoMasking] so session archives never persist raw values;
 * - [StudentFieldLevel.SENSITIVE] (including restricted sections and unknown fields): NEVER returned.
 */
class SharedStudentInfoAgentTools(
    /** Fetches the student info doc live (sensitive fields are never cached on disk). */
    private val fetch: suspend () -> StudentInfoDoc?,
    /** Per-request confirmation callback for personal-level fields; false = declined. */
    private val confirm: suspend (fields: List<String>) -> Boolean,
) : AgentTools {

    private val description: String =
        "读取用户的学生基本信息（来自学校学工系统）。字段按隐私分三级：" +
            "公开：姓名、学号、学院（院系）、书院、专业、班级、年级、学制、校区、入学时间、入学类型、学籍状态、学生类别、培养层次、性别、在校邮政编码、导师、辅导员、班主任，可直接返回；" +
            "个人：手机号、联系电话、电子邮箱（信箱）、宿舍、生源地等，每次读取都要用户在弹窗里同意；" +
            "敏感：身份证号、家庭住址、家庭成员的姓名与电话、血型、政治面貌、民族、宗教、教育经历等，以及任何没有列出的字段——永远不返回。"

    override val toolDefinitions: String by lazy {
        val def = buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", TOOL)
                put("description", description)
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("fields", buildJsonObject {
                            put("type", "array")
                            put("items", buildJsonObject { put("type", "string") })
                            put("description", "要读的字段名列表，用个人档案页里的中文栏目名，如 [\"学院\",\"手机号\"]。")
                        })
                    })
                    put("required", JsonArray(listOf(JsonPrimitive("fields"))))
                })
            })
        }
        AppJson.encodeToString(JsonArray.serializer(), JsonArray(listOf(def)))
    }

    override fun rateLimitKeyOf(toolName: String): String? = if (toolName == TOOL) "ss_profile" else null

    override suspend fun execute(name: String, argsJson: String): String {
        if (name != TOOL) return ToolReply.notFound("tool", name)
        val requested = runCatching {
            AppJson.parseToJsonElement(argsJson).jsonObject["fields"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                .orEmpty()
        }.getOrDefault(emptyList())
        if (requested.isEmpty()) return ToolReply.missing("fields")

        val doc = fetch() ?: return ToolReply.failed(TOOL, "profile_unavailable")
        // Defense-in-depth: restricted parts always stay SENSITIVE, and classification can only escalate.
        val all = doc.parts.asSequence().flatMap { part ->
            part.rows.asSequence().flatten().map { field ->
                val effective = if (part.restricted) {
                    StudentFieldLevel.SENSITIVE
                } else {
                    maxLevel(field.level, StudentInfoPrivacy.levelOf(field.caption))
                }
                if (effective == field.level) field else field.copy(level = effective)
            }
        }.toList()

        val matched = mutableListOf<StudentInfoField>()
        val sensitive = mutableListOf<String>()
        for (q in requested) {
            // Exact match first; fuzzy match only when unambiguous so "姓名" never hits "辅导员姓名".
            val hit = all.firstOrNull { f -> f.caption == q || f.code.equals(q, ignoreCase = true) }
                ?: all.filter { f -> f.caption.contains(q) || q.contains(f.caption) }
                    .takeIf { it.size == 1 }
                    ?.single()
            when {
                hit == null -> sensitive.add(q)
                hit.level == StudentFieldLevel.SENSITIVE -> sensitive.add(hit.caption)
                else -> matched.add(hit)
            }
        }

        val public = matched.filter { it.level == StudentFieldLevel.PUBLIC }
        val personal = matched.filter { it.level == StudentFieldLevel.PERSONAL }

        if (public.isEmpty() && personal.isEmpty() && sensitive.isEmpty()) {
            return ToolReply.empty(TOOL)
        }

        if (personal.isNotEmpty()) {
            if (!confirm(personal.map { it.caption })) {
                return "user_declined: true; note: 用户拒绝了读取这些个人信息；未执行。不要自行重试。"
            }
        }

        return buildString {
            (public + personal).forEach { field ->
                append("${field.caption}：${field.value}\n")
                if (field.level == StudentFieldLevel.PERSONAL) {
                    StudentInfoMasking.record(field.value, StudentInfoPrivacy.maskValue(field.value), field.caption)
                }
            }
            if (personal.isNotEmpty()) {
                append("note: 以上${personal.size}项是个人级字段，本次读取已经用户确认。\n")
            }
            if (sensitive.isNotEmpty()) {
                append("sensitive: ${sensitive.joinToString("、")}; note: 敏感信息不提供给小岱，请到「我的 → 个人档案」自行查看。\n")
            }
        }.trim()
    }

    private fun maxLevel(a: StudentFieldLevel, b: StudentFieldLevel): StudentFieldLevel =
        if (a.ordinal >= b.ordinal) a else b

    companion object {
        const val TOOL = "student_info"
    }
}
