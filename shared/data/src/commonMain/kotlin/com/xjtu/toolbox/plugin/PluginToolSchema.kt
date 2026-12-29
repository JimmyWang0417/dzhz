// l10n-ignore-file
package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.*

fun PluginToolManifest.definitionError(): String? {
    if (!definition.isPluginJsonValue()) return "definition 包含无效的 JSON 值"
    val function = definition["function"] as? JsonObject ?: return "definition.function 必须是对象"
    if (definition["type"].pluginStringValue != "function") return "definition.type 必须是 function"
    if (function["name"].pluginStringValue != name) return "definition.function.name 必须与工具名一致"
    if ("description" in function && function["description"].pluginStringValue == null) return "description 必须是字符串"
    val parameters = function["parameters"] ?: return null
    if (parameters !is JsonObject || parameters["type"].pluginStringValue != "object") return "parameters 必须是 object schema"
    return parameters.schemaError("parameters")
}

private val schemaTypes = setOf("object", "array", "string", "integer", "number", "boolean", "null")
private val schemaKeys = setOf(
    "type", "properties", "required", "additionalProperties", "items", "enum", "const",
    "title", "description", "default", "examples", "\$comment",
)
val JsonElement?.pluginStringValue: String?
    get() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content
val JsonElement?.pluginBoolValue: Boolean?
    get() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

private val jsonNumber = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")

fun JsonElement.isPluginJsonValue(depth: Int = 0): Boolean {
    if (depth > 64) return false
    return when (this) {
        is JsonObject -> values.all { it.isPluginJsonValue(depth + 1) }
        is JsonArray -> all { it.isPluginJsonValue(depth + 1) }
        is JsonPrimitive -> isString || this == JsonNull || pluginBoolValue != null || jsonNumber.matches(content)
    }
}

private fun JsonObject.schemaError(path: String, depth: Int = 0): String? {
    if (depth > 32) return "$path 嵌套太深"
    keys.firstOrNull { it !in schemaKeys }?.let { return "$path.$it 暂不支持" }
    if ("type" in this && this["type"].pluginStringValue !in schemaTypes) return "$path.type 无效"
    return propertiesError(path, depth)
        ?: requiredError(path)
        ?: additionalPropertiesError(path, depth)
        ?: itemsError(path, depth)
        ?: enumError(path)
}

private fun JsonObject.propertiesError(path: String, depth: Int): String? {
    val properties = this["properties"] ?: return null
    if (properties !is JsonObject) return "$path.properties 必须是对象"
    for ((key, value) in properties) {
        val propertyPath = "$path.properties.$key"
        if (value !is JsonObject) return "$propertyPath 必须是 schema 对象"
        value.schemaError(propertyPath, depth + 1)?.let { return it }
    }
    return null
}

private fun JsonObject.requiredError(path: String): String? {
    val required = this["required"] ?: return null
    val invalid = required !is JsonArray || required.any { it.pluginStringValue == null } ||
        required.distinct().size != required.size
    return if (invalid) "$path.required 必须是无重复的字符串数组" else null
}

private fun JsonObject.additionalPropertiesError(path: String, depth: Int): String? {
    val additional = this["additionalProperties"] ?: return null
    return when {
        additional is JsonObject -> additional.schemaError("$path.additionalProperties", depth + 1)
        additional.pluginBoolValue == null -> "$path.additionalProperties 必须是布尔值或 schema 对象"
        else -> null
    }
}

private fun JsonObject.itemsError(path: String, depth: Int): String? {
    val items = this["items"] ?: return null
    return if (items is JsonObject) items.schemaError("$path.items", depth + 1)
    else "$path.items 必须是 schema 对象"
}

private fun JsonObject.enumError(path: String): String? {
    val allowed = this["enum"] ?: return null
    return if (allowed !is JsonArray || allowed.isEmpty()) "$path.enum 必须是非空数组" else null
}
