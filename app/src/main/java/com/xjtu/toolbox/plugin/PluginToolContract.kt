// l10n-ignore-file (LLM tool JSON schema validation messages)
package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class RegisteredPluginTool(val record: PluginRecord, val tool: PluginToolManifest) {
    // IDs only contain lowercase letters, digits, underscores and dots. Length separates the two names.
    val name = "plugin_${record.id.length}_${record.id.replace('.', 'D')}_${tool.name}"
    private val function = tool.definition["function"] as JsonObject
    private val parameters = function["parameters"] as? JsonObject

    fun definition(): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", JsonObject(function + mapOf(
            "name" to JsonPrimitive(name),
            "description" to JsonPrimitive("插件「${record.manifest.name}」：${function["description"].pluginStringValue.orEmpty()}"),
        )))
    }

    fun execute(argsJson: String, call: (String) -> String): String {
        // The v2 SDK allows empty arguments. Keep forwarding them as-is for older implementations.
        val empty = argsJson.isBlank()
        val args = if (empty) JsonObject(emptyMap()) else {
            runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull()
                ?: return "error: invalid_arguments; tool: $name; reason: expected a JSON object"
        }
        if (!args.isPluginJsonValue()) return "error: invalid_arguments; tool: $name; reason: invalid JSON literal"
        parameters?.argumentError(args, "arguments")?.let {
            return "error: invalid_arguments; tool: $name; reason: $it"
        }
        // Forward the validated object, including when the input contained duplicate keys.
        return call(if (empty) argsJson else args.toString())
    }
}

internal fun List<PluginRecord>.registeredTools(): Sequence<RegisteredPluginTool> = asSequence()
    .filter {
        it.enabled && it.toolsEnabled && it.manifest.type == "dex" &&
            it.manifest.apiVersionError() == null && it.manifest.hostVersionError() == null
    }
    .flatMap { record ->
        record.manifest.tools.asSequence()
            .filter { it.name !in record.disabledTools && it.definitionError() == null }
            .map { RegisteredPluginTool(record, it) }
    }

private fun JsonObject.argumentError(value: JsonElement, path: String): String? {
    val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.content?.toBigDecimalOrNull()
    val matchesType = when (this["type"].pluginStringValue) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value.pluginStringValue != null
        "integer" -> number != null && (number.scale() <= 0 || number.stripTrailingZeros().scale() <= 0)
        "number" -> number != null
        "boolean" -> value.pluginBoolValue != null
        "null" -> value == JsonNull
        else -> true
    }
    if (!matchesType) return "$path must be ${this["type"].pluginStringValue}"
    val allowed = this["enum"] as? JsonArray
    if (allowed != null && allowed.none { it.sameJsonValue(value) }) return "$path is not an allowed value"
    this["const"]?.let { if (!it.sameJsonValue(value)) return "$path does not match const" }
    if (value is JsonObject) {
        val required = this["required"] as? JsonArray
        required?.firstOrNull { it.pluginStringValue !in value.keys }?.let { return "$path.${it.pluginStringValue} is required" }
        val properties = this["properties"] as? JsonObject
        val additional = this["additionalProperties"]
        for ((key, argument) in value) {
            val known = properties?.get(key) as? JsonObject
            if (known == null && additional.pluginBoolValue == false) return "$path.$key is not allowed"
            val schema = known ?: additional as? JsonObject
            schema?.argumentError(argument, "$path.$key")?.let { return it }
        }
    }
    if (value is JsonArray) {
        val items = this["items"] as? JsonObject
        if (items != null) value.forEachIndexed { index, item ->
            items.argumentError(item, "$path[$index]")?.let { return it }
        }
    }
    return null
}

private fun JsonElement.sameJsonValue(other: JsonElement): Boolean = when {
    this == other -> true
    this is JsonObject && other is JsonObject -> keys == other.keys && all { (key, value) -> value.sameJsonValue(other.getValue(key)) }
    this is JsonArray && other is JsonArray -> size == other.size && indices.all { this[it].sameJsonValue(other[it]) }
    this is JsonPrimitive && other is JsonPrimitive && !isString && !other.isString ->
        content.toBigDecimalOrNull()?.let { a -> other.content.toBigDecimalOrNull()?.let { b -> a.compareTo(b) == 0 } } == true
    else -> false
}
