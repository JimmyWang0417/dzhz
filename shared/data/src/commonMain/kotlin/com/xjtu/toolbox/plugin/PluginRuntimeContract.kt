// l10n-ignore-file
package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.auth.casSha256
import com.xjtu.toolbox.hello.HelloProfile
import com.xjtu.toolbox.jiaocai1.LocalPdfPolicy
import com.xjtu.toolbox.platform.synchronizedBlock
import com.xjtu.toolbox.util.toHex
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val RFC8259_NUMBER_PATTERN = Regex("^-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?$")

/**
 * Pure-KMP canonical decimal representation of an RFC 8259 JSON number.
 * Equal numeric values always produce structurally equal instances without floating-point loss.
 */
internal data class CanonicalJsonNumber(
    val negative: Boolean,
    val digits: String,
    val exponent: Long,
) {
    val isInteger: Boolean get() = digits == "0" || exponent >= 0L
}

internal fun parseJsonNumber(raw: String): CanonicalJsonNumber? {
    if (!RFC8259_NUMBER_PATTERN.matches(raw)) return null
    val negative = raw.startsWith('-')
    val unsigned = if (negative) raw.substring(1) else raw
    val expIndex = unsigned.indexOfAny(charArrayOf('e', 'E'))
    val significand = if (expIndex >= 0) unsigned.substring(0, expIndex) else unsigned
    val expStr = if (expIndex >= 0) unsigned.substring(expIndex + 1) else null

    val dotIndex = significand.indexOf('.')
    val intPart = if (dotIndex >= 0) significand.substring(0, dotIndex) else significand
    val fracPart = if (dotIndex >= 0) significand.substring(dotIndex + 1) else ""
    val combined = intPart + fracPart
    val firstNonZero = combined.indexOfFirst { it != '0' }
    if (firstNonZero < 0) return CanonicalJsonNumber(negative = false, digits = "0", exponent = 0L)

    val lastNonZero = combined.indexOfLast { it != '0' }
    val digits = combined.substring(firstNonZero, lastNonZero + 1)
    val trailingZeros = (combined.length - 1 - lastNonZero).toLong()
    val rawExponent = if (expStr != null) expStr.toLongOrNull() ?: return null else 0L
    val adjusted = safeAddLong(rawExponent, trailingZeros - fracPart.length.toLong()) ?: return null
    return CanonicalJsonNumber(negative = negative, digits = digits, exponent = adjusted)
}

private fun safeAddLong(a: Long, b: Long): Long? {
    if (b > 0L && a > Long.MAX_VALUE - b) return null
    if (b < 0L && a < Long.MIN_VALUE - b) return null
    return a + b
}

data class KmpRegisteredPluginTool(
    val record: PluginRecord,
    val tool: PluginToolManifest,
) {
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

fun List<PluginRecord>.registeredKmpTools(
    hostVersion: Int,
    supportedApi: Int,
): Sequence<KmpRegisteredPluginTool> = asSequence()
    .filter {
        it.enabled && it.toolsEnabled && (it.manifest.type == "dex" || it.manifest.type == "js") &&
            it.manifest.apiVersionError(supportedApi) == null &&
            it.manifest.hostVersionError(hostVersion) == null
    }
    .flatMap { record ->
        record.manifest.tools.asSequence()
            .filter { it.name !in record.disabledTools && it.definitionError() == null }
            .map { KmpRegisteredPluginTool(record, it) }
    }

private fun JsonObject.argumentError(value: JsonElement, path: String): String? {
    val number = (value as? JsonPrimitive)?.takeUnless { it.isString }?.let { parseJsonNumber(it.content) }
    val matchesType = when (this["type"].pluginStringValue) {
        "object" -> value is JsonObject
        "array" -> value is JsonArray
        "string" -> value.pluginStringValue != null
        "integer" -> number?.isInteger == true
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
    this is JsonObject && other is JsonObject ->
        keys == other.keys && all { (key, value) -> value.sameJsonValue(other.getValue(key)) }
    this is JsonArray && other is JsonArray ->
        size == other.size && indices.all { this[it].sameJsonValue(other[it]) }
    this is JsonPrimitive && other is JsonPrimitive && !isString && !other.isString -> {
        val a = parseJsonNumber(content)
        val b = parseJsonNumber(other.content)
        a != null && a == b
    }
    else -> false
}

/**
 * Redacted plugin-facing profile model. Do not serialize [HelloProfile] directly because it
 * contains birthdate, campus card ID, avatar URL, and teacher contact details.
 */
data class KmpPluginUserProfile(
    val name: String,
    val studentId: String,
    val organization: String,
    val grade: Int,
    val campus: String,
    val academy: String,
    val department: String,
    val major: String,
    val className: String,
) {
    fun hasContent(): Boolean = name.isNotBlank() || studentId.isNotBlank() ||
        organization.isNotBlank() || grade > 0 ||
        campus.isNotBlank() || academy.isNotBlank() || department.isNotBlank() ||
        major.isNotBlank() || className.isNotBlank()
}

fun kmpPluginUserProfile(hello: HelloProfile?): KmpPluginUserProfile =
    KmpPluginUserProfile(
        name = hello?.name.orEmpty().ifBlank { "" },
        studentId = hello?.sno.orEmpty(),
        organization = hello?.departmentName.orEmpty(),
        grade = hello?.grade ?: 0,
        campus = hello?.campusName.orEmpty(),
        academy = hello?.academyName.orEmpty(),
        department = hello?.departmentName.orEmpty(),
        major = hello?.professionName.orEmpty(),
        className = hello?.className.orEmpty(),
    )

fun kmpPluginUserProfileJson(hello: HelloProfile?, identityType: String = ""): String {
    val profile = kmpPluginUserProfile(hello)
    if (!profile.hasContent()) return kmpPluginUserProfileError("profile_unavailable")
    return buildJsonObject {
        put("ok", true)
        put("profile", buildJsonObject {
            put("name", profile.name)
            put("studentId", profile.studentId)
            put("identityType", identityType)
            put("organization", profile.organization)
            put("grade", profile.grade)
            put("campus", profile.campus)
            put("academy", profile.academy)
            put("department", profile.department)
            put("major", profile.major)
            put("className", profile.className)
        })
    }.toString()
}

fun kmpPluginUserProfileError(reason: String): String = buildJsonObject {
    put("ok", false)
    put("error", reason)
}.toString()

/**
 * Generic in-memory single-page reader handoff state machine.
 * Only the reader selects a page for an explicit plugin ID; that plugin's UI must authorize
 * the selection before an agent tool call can consume the page text once.
 */
class PluginReaderHandoff(
    private val sha256: (ByteArray) -> ByteArray = ::casSha256,
) {
    companion object {
        const val PAGE = "page"
        const val TOOL_INFO = "textbook_page_info"
        const val TOOL_AUTHORIZE = "textbook_page_authorize"
        const val TOOL_READ = "textbook_page_read"
        const val GRANT_MS = 3 * 60_000L
        const val SELECTION_MS = 30 * 60_000L
        const val MAX_PAGE_TEXT = 10_000

        fun handles(tool: String): Boolean =
            tool == TOOL_INFO || tool == TOOL_AUTHORIZE || tool == TOOL_READ
    }

    private data class Selection(
        val authorizedPluginId: String,
        val book: String,
        val title: String,
        val index: Int,
        val account: String?,
        val epoch: Long,
        val token: String,
        val selectedAtMs: Long,
        val expiresAtMs: Long,
    ) {
        fun isCurrent(account: String?, epoch: Long, nowMs: Long): Boolean =
            epoch == this.epoch && account == this.account &&
                nowMs >= selectedAtMs && nowMs < expiresAtMs
    }

    private data class Grant(
        val selection: Selection,
        val text: String,
        val expiresAtMs: Long,
    )

    private val lock = Any()
    private var selected: Selection? = null
    private var grant: Grant? = null

    @OptIn(ExperimentalUuidApi::class)
    fun select(
        pluginId: String,
        book: String,
        title: String,
        index: Int,
        account: String?,
        epoch: Long,
        nowMs: Long,
    ): Boolean {
        if (!PLUGIN_ID_PATTERN.matches(pluginId) || index < 0 || LocalPdfPolicy.idOf(book) == null) {
            return false
        }
        val expiresAtMs = safeAddLong(nowMs, SELECTION_MS) ?: return false
        val selection = Selection(
            authorizedPluginId = pluginId,
            book = book,
            title = title.take(240),
            index = index,
            account = account,
            epoch = epoch,
            token = Uuid.random().toString().replace("-", ""),
            selectedAtMs = nowMs,
            expiresAtMs = expiresAtMs,
        )
        return synchronizedBlock(lock) {
            selected = selection
            grant = null
            true
        }
    }

    fun clear() = synchronizedBlock(lock) {
        selected = null
        grant = null
    }

    fun info(
        pluginId: String,
        account: String?,
        epoch: Long,
        nowMs: Long,
        supportsText: Boolean = true,
        agentCall: Boolean = false,
    ): String {
        if (agentCall) return failure("not_allowed")
        val selection = synchronizedBlock(lock) { currentSelection(account, epoch, nowMs) }
            ?: return failure("no_selection")
        if (pluginId != selection.authorizedPluginId) return failure("not_allowed")
        val noteKeyJson = buildJsonObject {
            put("account", selection.account)
            put("book", selection.book)
            put("page", selection.index)
        }.toString()
        val noteKey = sha256(noteKeyJson.encodeToByteArray()).toHex()
        return buildJsonObject {
            put("ok", true)
            put("title", selection.title)
            put("page", selection.index + 1)
            put("selection", selection.token)
            put("noteKey", noteKey)
            put("supportsText", supportsText)
        }.toString()
    }

    fun authorize(
        pluginId: String,
        argsJson: String,
        account: String?,
        epoch: Long,
        nowMs: Long,
        agentCall: Boolean = false,
        readPage: (book: String, index: Int) -> String?,
    ): String {
        if (agentCall) return failure("not_allowed")
        val selection = synchronizedBlock(lock) { currentSelection(account, epoch, nowMs) }
            ?: return failure("no_selection")
        if (pluginId != selection.authorizedPluginId) return failure("not_allowed")
        val token = runCatching {
            (Json.parseToJsonElement(argsJson) as? JsonObject)?.get("selection").pluginStringValue
        }.getOrNull()
        if (token != selection.token) return failure("selection_changed")
        val cleared = synchronizedBlock(lock) {
            if (selected != selection || currentSelection(account, epoch, nowMs) != selection) {
                false
            } else {
                grant = null
                true
            }
        }
        if (!cleared) return failure("selection_changed")
        val text = readPage(selection.book, selection.index)
        if (text.isNullOrBlank()) return failure("no_text")
        val boundedText = text.take(MAX_PAGE_TEXT)
        val grantExpiresAtMs = safeAddLong(nowMs, GRANT_MS) ?: Long.MAX_VALUE
        return synchronizedBlock(lock) {
            if (selected != selection || currentSelection(account, epoch, nowMs) != selection) {
                return@synchronizedBlock failure("selection_changed")
            }
            grant = Grant(selection, boundedText, grantExpiresAtMs)
            buildJsonObject {
                put("ok", true)
                put("title", selection.title)
                put("page", selection.index + 1)
            }.toString()
        }
    }

    fun read(
        pluginId: String,
        account: String?,
        epoch: Long,
        nowMs: Long,
        agentCall: Boolean = true,
    ): String {
        if (!agentCall) return failure("not_allowed")
        return synchronizedBlock(lock) {
            val current = currentSelection(account, epoch, nowMs)
                ?: return@synchronizedBlock failure("no_selection")
            if (pluginId != current.authorizedPluginId) return@synchronizedBlock failure("not_allowed")
            val approved = grant
            if (approved == null || approved.selection != current) {
                return@synchronizedBlock failure("not_authorized")
            }
            grant = null
            if (nowMs >= approved.expiresAtMs) return@synchronizedBlock failure("not_authorized")
            buildJsonObject {
                put("ok", true)
                put("title", approved.selection.title)
                put("page", approved.selection.index + 1)
                put("text", approved.text)
            }.toString()
        }
    }

    fun call(
        pluginId: String,
        tool: String,
        argsJson: String,
        agentCall: Boolean,
        account: String?,
        epoch: Long,
        nowMs: Long,
        supportsText: Boolean = true,
        readPage: (book: String, index: Int) -> String?,
    ): String = when (tool) {
        TOOL_INFO -> info(pluginId, account, epoch, nowMs, supportsText, agentCall)
        TOOL_AUTHORIZE -> authorize(pluginId, argsJson, account, epoch, nowMs, agentCall, readPage)
        TOOL_READ -> read(pluginId, account, epoch, nowMs, agentCall)
        else -> failure("not_allowed")
    }

    private fun currentSelection(account: String?, epoch: Long, nowMs: Long): Selection? {
        if (selected?.isCurrent(account, epoch, nowMs) == true) return selected
        selected = null
        grant = null
        return null
    }

    private fun failure(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()
}
