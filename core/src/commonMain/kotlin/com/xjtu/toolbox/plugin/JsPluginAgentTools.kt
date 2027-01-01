package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.agent.AgentTools
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Exposes enabled `js-v1` plugin tools to the shared [AgentTools] layer with strict
 * capability, host-version, API-version, and argument-schema checks before execution.
 *
 * Works directly with `:shared:model` types so `:core` keeps its dependency boundary clean.
 */
class JsPluginAgentTools(
    private val records: () -> List<PluginRecord>,
    private val hostVersion: Int,
    private val supportedApi: Int = 2,
    private val supportedCapabilities: () -> Set<String> = { emptySet() },
    private val runtime: () -> PluginJsRuntime?,
    private val maxToolResultChars: Int = DEFAULT_MAX_TOOL_RESULT_CHARS,
    private val ensureLoaded: (suspend (PluginRecord) -> Boolean)? = null,
) : AgentTools {

    private fun jsRuntimeOrNull(): PluginJsRuntime? = runtime()?.takeIf { it.isJsAllowed() }

    private fun eligibleTools(): Sequence<PluginToolCallTarget> {
        if (jsRuntimeOrNull() == null) return emptySequence()
        return records().asSequence()
            .filter { record ->
                record.enabled &&
                    record.toolsEnabled &&
                    record.manifest.isJs &&
                    record.manifest.jsRuntime == JS_RUNTIME_PROTOCOL_V1 &&
                    isApiCompatible(record.manifest.apiVersion, supportedApi) &&
                    record.manifest.minAppVersionCode <= hostVersion
            }
            .flatMap { record ->
                record.manifest.tools.asSequence()
                    .filter { it.name !in record.disabledTools && isValidToolDefinition(it) }
                    .map { PluginToolCallTarget(record, it) }
            }
    }

    override val toolDefinitions: String
        get() = JsonArray(
            eligibleTools()
                .filter { capabilityBlockReason(it.record) == null }
                .map { toolDefinitionJson(it) }
                .toList(),
        ).toString()

    override fun discoveryScopeOf(toolName: String): String =
        eligibleTools()
            .firstOrNull { it.name == toolName }
            ?.record
            ?.let { "${it.id}:${it.versionCode}:${it.installedAt}:${it.signerSha256}" }
            .orEmpty()

    override fun rateLimitKeyOf(toolName: String): String? = null

    /** 插件多半是替人取外面的内容。 */
    override fun isExternalSource(toolName: String): Boolean = true

    override suspend fun execute(name: String, argsJson: String): String {
        val rt = jsRuntimeOrNull() ?: return "error: js_runtime_unavailable; tool: $name"
        val registered = eligibleTools().firstOrNull { it.name == name }
            ?: return "error: not_found; tool: $name"
        capabilityBlockReason(registered.record)?.let { cap ->
            return "error: capability_denied; tool: $name; capability: $cap"
        }
        val validatedArgs = validateArgs(registered, argsJson)
            ?: return "error: invalid_arguments; tool: $name; reason: expected a JSON object"
        if (validatedArgs.startsWith("error: invalid_arguments;")) return validatedArgs

        // Re-verify the record and capability decision immediately before invoking JS.
        val current = eligibleTools().firstOrNull { it.name == name }
        if (current != registered) {
            return "error: plugin_unavailable; id: ${registered.record.id}"
        }
        capabilityBlockReason(current.record)?.let { cap ->
            return "error: capability_denied; tool: $name; capability: $cap"
        }
        if (rt.activeGeneration(current.record.id) == null) {
            val loaded = ensureLoaded?.let { loader ->
                try {
                    loader(current.record)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    false
                }
            } ?: false
            if (!loaded) {
                return "error: plugin_unavailable; id: ${current.record.id}"
            }
            val refreshed = eligibleTools().firstOrNull { it.name == name }
            if (refreshed != current) {
                return "error: plugin_unavailable; id: ${current.record.id}"
            }
            capabilityBlockReason(refreshed.record)?.let { cap ->
                return "error: capability_denied; tool: $name; capability: $cap"
            }
            if (rt.activeGeneration(refreshed.record.id) == null) {
                return "error: plugin_unavailable; id: ${refreshed.record.id}"
            }
        }
        return try {
            rt.executeTool(current.record.id, current.tool.name, validatedArgs).take(maxToolResultChars)
        } catch (e: CancellationException) {
            throw e
        } catch (_: PluginJsTimeoutException) {
            "error: plugin_timeout; tool: $name"
        } catch (e: PluginJsFaultException) {
            "error: plugin_failed; tool: $name; reason: ${e.reason.take(120)}"
        } catch (e: Exception) {
            "error: plugin_failed; tool: $name; reason: ${(e.message ?: e::class.simpleName ?: "error").take(120)}"
        }
    }

    private fun isApiCompatible(apiVersion: Int, supportedApi: Int): Boolean =
        apiVersion == 0 || apiVersion in 1..supportedApi

    private fun isValidToolDefinition(tool: PluginToolManifest): Boolean {
        val def = tool.definition
        if (def["type"].strOrNull() != "function") return false
        val fn = def["function"] as? JsonObject ?: return false
        if (fn["name"].strOrNull() != tool.name) return false
        if ("description" in fn && fn["description"].strOrNull() == null) return false
        val params = fn["parameters"] ?: return true
        return params is JsonObject && params["type"].strOrNull() == "object"
    }

    private fun toolDefinitionJson(target: PluginToolCallTarget): JsonObject {
        val function = target.tool.definition["function"] as JsonObject
        val desc = function["description"].strOrNull().orEmpty()
        return buildJsonObject {
            put("type", "function")
            put(
                "function",
                JsonObject(
                    function + mapOf(
                        "name" to JsonPrimitive(target.name),
                        "description" to JsonPrimitive("plugin ${target.record.manifest.name}: $desc"),
                    ),
                ),
            )
        }
    }

    private fun validateArgs(target: PluginToolCallTarget, argsJson: String): String? {
        val empty = argsJson.isBlank()
        val args = if (empty) {
            JsonObject(emptyMap())
        } else {
            runCatching { Json.parseToJsonElement(argsJson) as? JsonObject }.getOrNull() ?: return null
        }
        val params = (target.tool.definition["function"] as? JsonObject)?.get("parameters") as? JsonObject
        params?.schemaError(args, "arguments")?.let { reason ->
            return "error: invalid_arguments; tool: ${target.name}; reason: $reason"
        }
        return if (empty) argsJson else args.toString()
    }

    private fun JsonObject.schemaError(value: JsonElement, path: String): String? {
        val expectedType = this["type"].strOrNull()
        val matchesType = when (expectedType) {
            "object" -> value is JsonObject
            "array" -> value is JsonArray
            "string" -> value.strOrNull() != null
            "integer" -> value.isJsonInteger()
            "number" -> value.isJsonNumber()
            "boolean" -> value.boolOrNull() != null
            "null" -> value == JsonNull
            else -> true
        }
        if (!matchesType) return "$path must be $expectedType"
        val allowed = this["enum"] as? JsonArray
        if (allowed != null && value !in allowed) return "$path is not an allowed value"
        this["const"]?.let { if (it != value) return "$path does not match const" }
        if (value is JsonObject) {
            val required = this["required"] as? JsonArray
            required?.firstOrNull { it.strOrNull() !in value.keys }?.let {
                return "$path.${it.strOrNull()} is required"
            }
            val properties = this["properties"] as? JsonObject
            val additional = this["additionalProperties"]
            for ((key, argVal) in value) {
                val known = properties?.get(key) as? JsonObject
                if (known == null && additional.boolOrNull() == false) {
                    return "$path.$key is not allowed"
                }
                val schema = known ?: additional as? JsonObject
                schema?.schemaError(argVal, "$path.$key")?.let { return it }
            }
        }
        if (value is JsonArray) {
            val items = this["items"] as? JsonObject
            if (items != null) {
                value.forEachIndexed { idx, item ->
                    items.schemaError(item, "$path[$idx]")?.let { return it }
                }
            }
        }
        return null
    }

    private fun capabilityBlockReason(record: PluginRecord): String? {
        val supported = supportedCapabilities().map(PluginCapabilityMatrix::canonicalId).toSet()
        val granted = record.grantedCapabilities.map(PluginCapabilityMatrix::canonicalId).toSet()
        val denied = record.deniedCapabilities.map(PluginCapabilityMatrix::canonicalId).toSet()
        for (rawCap in record.manifest.requiredCapabilities) {
            val cap = PluginCapabilityMatrix.canonicalId(rawCap)
            if (cap in PluginCapabilityMatrix.HOST_RESERVED_CAPABILITIES) return cap
            if (supported.isNotEmpty() && cap !in supported) return cap
            if (cap in denied) return cap
            val spec = PluginCapabilityMatrix.specOf(cap)
            val isImplicitCore = spec?.auth == CapabilityAuthPolicy.IMPLICIT_CORE
            if (!isImplicitCore && cap !in granted) return cap
        }
        return null
    }

    private fun JsonElement?.strOrNull(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonElement?.boolOrNull(): Boolean? =
        (this as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

    private fun JsonElement.isJsonNumber(): Boolean {
        val p = (this as? JsonPrimitive)?.takeUnless { it.isString } ?: return false
        return JSON_NUMBER_REGEX.matches(p.content)
    }

    private fun JsonElement.isJsonInteger(): Boolean {
        if (!isJsonNumber()) return false
        val text = (this as JsonPrimitive).content
        return '.' !in text && 'e' !in text && 'E' !in text
    }

    companion object {
        const val DEFAULT_MAX_TOOL_RESULT_CHARS: Int = 16_000
        private const val JS_RUNTIME_PROTOCOL_V1: String = "js-v1"
        private val JSON_NUMBER_REGEX = Regex("-?(0|[1-9][0-9]*)(\\.[0-9]+)?([eE][+-]?[0-9]+)?")
    }
}
