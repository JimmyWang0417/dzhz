package com.xjtu.toolbox.agent

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

/**
 * 工具分两层（#749）：常驻工具每次请求都带，其余（低频内置、插件、MCP）进可检索目录，
 * 模型用 [SEARCH] 找到 schema，再用 [CALL] 调用（Anthropic 线原生放出后按名字直调）。插件和 MCP 变化只改目录，不改工具表，前缀缓存不断。
 */
class AgentToolDeck(definitions: List<JsonObject>, scopeOf: (String) -> String = { "" }) {

    val resident: List<JsonObject>
    val deferred: List<JsonObject>
    private val byName: Map<String, JsonObject>
    private val scopes: Map<String, String>

    init {
        val (hot, cold) = definitions.partition { nameOf(it) in RESIDENT }
        resident = hot
        deferred = cold.filter { nameOf(it) != null }
        byName = definitions.mapNotNull { d -> nameOf(d)?.let { it to d } }.toMap()
        scopes = deferred.associate { d -> nameOf(d)!!.let { it to scopeOf(it) } }
    }

    fun find(name: String): JsonObject? = byName[name]

    fun isDeferred(name: String): Boolean = name in byName && name !in RESIDENT

    class DiscoveryReply(val text: String, val released: JsonObject = JsonObject(emptyMap()))

    /** The first new definition is always returned whole, even if it exceeds the combined budget. */
    fun discoveryReply(found: List<JsonObject>, surfaced: Set<String>): DiscoveryReply {
        if (found.isEmpty()) return DiscoveryReply(formatResults(found))
        val lines = mutableListOf<String>()
        val released = linkedMapOf<String, JsonPrimitive>()
        var used = 0
        var omitted = 0
        for (definition in found) {
            val name = nameOf(definition) ?: continue
            val known = name in surfaced
            val entry = if (known) "$NAME_LINE$name$REFERENCE_SUFFIX" else formatDefinition(definition)
            if (used + entry.length + 1 > DISCOVERY_BODY_CHARS && (known || released.isNotEmpty())) { omitted++; continue }
            lines += entry
            used += entry.length + 1
            if (!known) released[name] = JsonPrimitive(scopes.getValue(name))
        }
        val text = (listOf("tools: ${lines.size}") + lines +
            listOfNotNull("$omitted 个工具未放出，请用更具体的关键词检索。".takeIf { omitted > 0 })).joinToString("\n")
        return DiscoveryReply(text, JsonObject(released))
    }

    /** Require both the local owner scope and the exact schema text originally sent to the model. */
    fun releasedBy(message: JsonObject): Set<String> {
        if ((message["role"] as? JsonPrimitive)?.content != "tool") return emptySet()
        val record = message[DISCOVERY_KEY] as? JsonObject ?: return emptySet()
        val text = (message["content"] as? JsonPrimitive)?.content ?: return emptySet()
        val entries = text.lineSequence().windowed(3).filter { it.first().startsWith(NAME_LINE) }
            .associate { it.first().removePrefix(NAME_LINE) to it.joinToString("\n") }
        return record.keys.filterTo(linkedSetOf()) { name ->
            val scope = scopes[name] ?: return@filterTo false
            (record[name] as? JsonPrimitive)?.content == scope &&
                byName[name]?.let(::formatDefinition) == entries[name]
        }
    }

    fun surfacedIn(messages: List<JsonElement>): Set<String> =
        messages.filterIsInstance<JsonObject>().flatMapTo(linkedSetOf(), ::releasedBy)

    /**
     * 按工具名、描述做关键词匹配：查询词按非字母数字切开，连续汉字另取相邻两字，统一小写。
     * 名字命中计 3 分，描述命中计 1 分，取前 [SEARCH_LIMIT] 个。
     */
    fun search(query: String): List<JsonObject> {
        val terms = termsOf(query)
        if (terms.isEmpty()) return emptyList()
        return deferred.map { d ->
            val name = nameOf(d).orEmpty().lowercase()
            val desc = descriptionOf(d).lowercase()
            d to terms.sumOf { t -> (if (t in name) 3 else 0) + if (t in desc) 1 else 0 }
        }.filter { it.second > 0 }.sortedByDescending { it.second }.take(SEARCH_LIMIT).map { it.first }
    }

    companion object {
        const val SEARCH = "tool_search"
        const val CALL = "call_tool"
        const val DISCOVERY_KEY = "local_tool_discovery"
        private const val SEARCH_LIMIT = 5
        private const val DISCOVERY_BODY_CHARS = 12_000
        private const val NAME_LINE = "- name: "
        private const val REFERENCE_SUFFIX = " (见前文 input_schema)"

        /**
         * 每次请求都带的工具：天天会问的校园查询、联网、偏好，以及提示里直接提到的（当前页面）。
         * 多一件，每次请求就多一段说明让模型权衡；偶尔用的一律进检索目录，并在 [searchDefinition] 里写上类别。
         */
        val RESIDENT = setOf(
            "get_calendar", "get_schedule", "get_exam_schedule", "get_empty_rooms", "get_grades",
            "get_notifications", "get_library", "get_card_info", "get_attendance",
            "get_campus_bus", "get_campus_weather", "campus_map", "add_schedule_event", "todo", "preference",
            "web_search", "web_fetch", "open_page", "read_current_page", "app_guide", "search_campus_guide",
        )

        fun nameOf(definition: JsonObject): String? =
            ((definition["function"] as? JsonObject)?.get("name") as? JsonPrimitive)?.content

        fun descriptionOf(definition: JsonObject): String =
            ((definition["function"] as? JsonObject)?.get("description") as? JsonPrimitive)?.content.orEmpty()

        fun parametersOf(definition: JsonObject): JsonObject =
            (definition["function"] as? JsonObject)?.get("parameters") as? JsonObject ?: JsonObject(emptyMap())

        fun termsOf(query: String): List<String> {
            val out = LinkedHashSet<String>()
            for (word in query.lowercase().split(Regex("[^\\p{L}\\p{N}_]+"))) {
                if (word.isEmpty()) continue
                out += word
                val han = word.filter { it.code in 0x4E00..0x9FFF }
                if (han.length > 2) han.windowed(2).forEach { out += it }
            }
            return out.toList()
        }

        /** 检索结果：每个工具一段，首行 `- name: x`，[surfacedNames] 据此从历史里认回已放出的工具。 */
        fun formatResults(found: List<JsonObject>): String =
            if (found.isEmpty()) "tools: 0; 换个关键词再试。"
            else "tools: ${found.size}\n" + found.joinToString("\n", transform = ::formatDefinition)

        private fun formatDefinition(d: JsonObject): String =
            "$NAME_LINE${nameOf(d)}\n  description: ${descriptionOf(d).lineSequence().joinToString(" ")}\n  input_schema: ${parametersOf(d)}"

        /**
         * Anthropic 线发请求时：[names] 已经由 tool_addition 原生放出，结果里它们的 description / input_schema
         * 两行去掉，只留名字，免得同一份 schema 发两遍。历史原文不动，[releasedBy] 仍按原文核对。
         */
        fun withoutReleasedSchemas(text: String, names: Set<String>): String {
            if (names.isEmpty()) return text
            val out = mutableListOf<String>()
            var skip = 0
            for (line in text.lines()) {
                if (skip > 0) { skip--; continue }
                if (line.startsWith(NAME_LINE) && line.removePrefix(NAME_LINE) in names) {
                    out += "$line$RELEASED_SUFFIX"
                    skip = 2
                } else out += line
            }
            return out.joinToString("\n")
        }

        private const val RELEASED_SUFFIX = " (已放出，按名字直接调用)"

        fun surfacedNames(result: String): List<String> =
            result.lineSequence().filter { it.startsWith(NAME_LINE) && !it.endsWith(REFERENCE_SUFFIX) }
                .map { it.removePrefix(NAME_LINE).trim() }.toList()

        /** 退回 schema、没执行的 [CALL] 结果以它开头；这种结果也算放出过。 */
        const val NOT_EXECUTED = "status: not_executed"

        /** [direct]：Anthropic 线检索后原生放出、按真实名字调用，没有 [CALL]。 */
        fun searchDefinition(direct: Boolean = false): JsonObject = function(SEARCH,
            "检索这里没列出的工具：思源学堂的作业和课件、学辅资料、教材、全校开课、培养方案、体测、社区活动、体育场馆、加餐券、" +
                "教师主页、校园黄页、学籍信息、公众号文章、闹钟、定时任务、社区发帖、App 设置、计算器、已安装插件、MCP 服务。返回命中工具的名字、描述和 input_schema；" +
                if (direct) "检索到的工具按名字直接调用。" else "检索到的工具经 $CALL 调用。",
            properties = mapOf("query" to prop("string", "关键词，空格分隔，如「体测 成绩」「闹钟」「插件名」。")),
            required = listOf("query"),
        )

        fun callDefinition(): JsonObject = function(CALL,
            "调用经 $SEARCH 检索到的工具。input 按该工具的 input_schema 填。",
            properties = mapOf(
                "name" to prop("string", "工具名，取自 $SEARCH 的结果。"),
                "input" to JsonObject(mapOf("type" to JsonPrimitive("object"), "description" to JsonPrimitive("该工具的参数。"))),
            ),
            required = listOf("name"),
        )

        private fun prop(type: String, description: String) =
            JsonObject(mapOf("type" to JsonPrimitive(type), "description" to JsonPrimitive(description)))

        private fun function(name: String, description: String, properties: Map<String, JsonObject>, required: List<String>) =
            JsonObject(mapOf(
                "type" to JsonPrimitive("function"),
                "function" to JsonObject(mapOf(
                    "name" to JsonPrimitive(name),
                    "description" to JsonPrimitive(description),
                    "parameters" to JsonObject(mapOf(
                        "type" to JsonPrimitive("object"),
                        "properties" to JsonObject(properties),
                        "required" to JsonArray(required.map { JsonPrimitive(it) }),
                    )),
                )),
            ))
    }
}

/**
 * 按 JSON Schema 的常用子集校验参数：type、required、enum、properties、additionalProperties: false、items。
 * 返回出错的路径和期望值，空表示通过。
 */
object AgentSchemaCheck {

    fun errors(schema: JsonObject, value: JsonElement, path: String = "input"): List<String> {
        val out = mutableListOf<String>()
        check(schema, value, path, out)
        return out
    }

    private fun check(schema: JsonObject, value: JsonElement, path: String, out: MutableList<String>) {
        val type = (schema["type"] as? JsonPrimitive)?.content
        if (type != null && !matches(type, value)) {
            out += "$path: 期望 $type"
            return
        }
        (schema["enum"] as? JsonArray)?.let { allowed ->
            if (allowed.none { enumMatches(type, it, value) }) {
                out += "$path: 取值须为 ${allowed.joinToString("/") { (it as? JsonPrimitive)?.content ?: it.toString() }}"
            }
        }
        if (value is JsonObject) {
            val props = schema["properties"] as? JsonObject ?: JsonObject(emptyMap())
            // 只看键在不在；值能不能是 null 由属性自己的 schema 判
            (schema["required"] as? JsonArray)?.forEach { r ->
                val key = (r as? JsonPrimitive)?.content ?: return@forEach
                if (key !in value) out += "$path.$key: 必填"
            }
            for ((key, v) in value) {
                val sub = props[key] as? JsonObject
                if (sub != null) check(sub, v, "$path.$key", out)
                else if ((schema["additionalProperties"] as? JsonPrimitive)?.booleanOrNull == false) out += "$path.$key: 不认的字段"
            }
        }
        if (value is JsonArray) {
            val items = schema["items"] as? JsonObject ?: return
            value.forEachIndexed { i, v -> check(items, v, "$path[$i]", out) }
        }
    }

    private fun enumMatches(type: String?, allowed: JsonElement, value: JsonElement): Boolean {
        if (allowed == value) return true
        val expected = allowed as? JsonPrimitive ?: return false
        val actual = value as? JsonPrimitive ?: return false
        if (expected.content == actual.content) return true
        if (type != "number" || expected.isString) return false
        val number = expected.doubleOrNull?.takeIf { it.isFinite() } ?: return false
        return number == actual.doubleOrNull
    }

    private fun matches(type: String, value: JsonElement): Boolean {
        val p = value as? JsonPrimitive
        return when (type) {
            "object" -> value is JsonObject
            "array" -> value is JsonArray
            "string" -> p != null && p.isString
            // 模型常把数字写成字符串或带 .0 的整数：[coerce] 先换成原生类型，这里兜底放行
            "integer" -> p != null && p.toExactLongOrNull() != null
            "number" -> p != null && p !is JsonNull && (p.doubleOrNull != null || p.content.toDoubleOrNull() != null)
            "boolean" -> p != null && p !is JsonNull && (p.booleanOrNull != null || p.content.lowercase() in setOf("true", "false"))
            "null" -> value is JsonNull
            else -> true
        }
    }

    /**
     * 按 schema 把写成字符串的整数、数字、布尔换成原生类型（递归进对象和数组）。插件侧校验不收字符串，
     * 内置工具用 argInt 等按内容解析，两边都认原生类型。换不了的原样留给 [errors] 报。
     */
    fun coerce(schema: JsonObject, value: JsonElement): JsonElement {
        val type = (schema["type"] as? JsonPrimitive)?.content
        return when {
            value is JsonObject -> {
                val props = schema["properties"] as? JsonObject ?: return value
                JsonObject(value.mapValues { (k, v) -> (props[k] as? JsonObject)?.let { coerce(it, v) } ?: v })
            }
            value is JsonArray -> {
                val items = schema["items"] as? JsonObject ?: return value
                JsonArray(value.map { coerce(items, it) })
            }
            value !is JsonPrimitive || value is JsonNull -> value
            type == "integer" -> if (value.longOrNull != null && !value.isString) value else value.toExactLongOrNull()?.let(::JsonPrimitive) ?: value
            !value.isString -> value
            type == "number" -> value.content.trim().toDoubleOrNull()?.let(::JsonPrimitive) ?: value
            type == "boolean" -> value.content.trim().lowercase().toBooleanStrictOrNull()?.let(::JsonPrimitive) ?: value
            else -> value
        }
    }

    /** 将整数或无非零小数部分的十进制表示（如 7.0、"7.0"、1e2）转为 Long，拒绝含非零小数部分或溢出的值。 */
    private fun JsonPrimitive.toExactLongOrNull(): Long? {
        if (this is JsonNull) return null
        if (!isString) longOrNull?.let { return it }
        val raw = content.trim()
        raw.toLongOrNull()?.let { return it }
        if (raw.isEmpty()) return null
        val sign = if (raw[0] == '-') "-" else ""
        val body = if (raw[0] == '-' || raw[0] == '+') raw.substring(1) else raw
        val expIdx = body.indexOfAny(charArrayOf('e', 'E'))
        val mantissa = if (expIdx >= 0) body.substring(0, expIdx) else body
        val exp = if (expIdx >= 0) body.substring(expIdx + 1).toIntOrNull() ?: return null else 0
        val dotIdx = mantissa.indexOf('.')
        if (dotIdx >= 0 && mantissa.indexOf('.', dotIdx + 1) >= 0) return null
        val intPart = if (dotIdx >= 0) mantissa.substring(0, dotIdx) else mantissa
        val fracPart = if (dotIdx >= 0) mantissa.substring(dotIdx + 1) else ""
        if ((intPart.isEmpty() && fracPart.isEmpty()) ||
            !intPart.all { it in '0'..'9' } ||
            !fracPart.all { it in '0'..'9' }
        ) return null
        val digits = (intPart + fracPart).trimStart('0')
        if (digits.isEmpty()) return 0L
        val shift = exp - fracPart.length
        if (shift < 0) {
            val cut = digits.length + shift
            if (cut <= 0 || digits.substring(cut).any { it != '0' }) return null
            return (sign + digits.substring(0, cut)).toLongOrNull()
        }
        if (shift > 19) return null
        return (sign + digits + "0".repeat(shift)).toLongOrNull()
    }

    fun coerce(schema: JsonObject, value: JsonObject): JsonObject = coerce(schema, value as JsonElement) as JsonObject

    fun parseObject(raw: String): JsonObject? =
        runCatching { com.xjtu.toolbox.util.AppJson.parseToJsonElement(raw.ifBlank { "{}" }).jsonObject }.getOrNull()
}
