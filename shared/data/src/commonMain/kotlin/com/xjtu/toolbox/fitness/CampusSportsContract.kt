package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.CasRequest
import kotlinx.serialization.json.*

internal fun interface CampusSportsTransport {
    suspend fun moduleUrl(module: SportsFitnessModule): String = throw CampusSportsFailure("当前环境无法打开学校页面")
    suspend fun request(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement
}

internal suspend fun CampusSportsTransport.read(
    endpoint: FitnessEndpoint, vararg fields: Pair<String, String>,
): JsonElement {
    require(!endpoint.write)
    return request(endpoint.path, fields.toMap(), endpoint.legacy, endpoint.write)
}

internal suspend fun CampusSportsTransport.write(endpoint: FitnessEndpoint, fields: Map<String, Any>): JsonElement {
    require(endpoint.write)
    return request(endpoint.path, fields, endpoint.legacy, endpoint.write)
}

internal class CampusSportsFailure(message: String) :
    Exception(message), com.xjtu.toolbox.error.UserFacingFailure

internal fun sportsAuthFailure(text: String): Boolean {
    val root = FitnessWire.decryptPayload(text.trim())
        ?: runCatching { Json.parseToJsonElement(text) }.getOrNull()
    if (root !is JsonObject) {
        val message = (root as? JsonPrimitive)?.content ?: text
        return message.trim().trimEnd('!', '！', '。') in setOf("登录信息失效", "获取登录信息失败")
    }
    val status = (root["status"] as? JsonPrimitive)?.content
    val info = root.sportsText("info").trim().trimEnd('!', '！', '。')
    return status in setOf("-1", "101", "102", "103") ||
        info in setOf("获取登录信息失败", "登录信息失效")
}

/** Unlike the old score decoder, sports endpoints also return arrays and direct legacy objects. */
internal fun decodeSportsResponse(text: String, requireAcknowledgement: Boolean = false, keepEnvelope: Boolean = false): JsonElement {
    val decoded = FitnessWire.decryptPayload(text.trim())
    val root = decoded ?: Json.parseToJsonElement(text)
    if (root !is JsonObject || !root.containsKey("status")) {
        if (requireAcknowledgement) throw SportsWriteUncertainException(IllegalStateException("学校未返回操作确认"))
        return root
    }
    if (root.sportsText("status") != "1") {
        val info = root.sportsText("info").ifBlank { "学校未允许此次操作" }
        throw CampusSportsFailure(info)
    }
    if (keepEnvelope) return root
    val data = root["data"] ?: return JsonObject(emptyMap())
    if (data is JsonPrimitive && data.isString) {
        return FitnessWire.decryptPayload(data.content) ?: data
    }
    return data
}

internal fun JsonObject.sportsText(key: String): String =
    (this[key] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty()

internal fun JsonElement.sportsObject(): JsonObject =
    this as? JsonObject ?: throw CampusSportsFailure("学校返回的数据格式已变化，请刷新后重试。")

internal fun JsonElement.sportsList(): List<JsonObject> =
    if (this is JsonNull) emptyList() else (this as? JsonArray)?.map { it.sportsObject() }
        ?: throw CampusSportsFailure("学校返回的列表格式已变化，请刷新后重试。")

internal fun sportsRequest(
    tokens: Map<String, String>,
    path: String,
    fields: Map<String, Any>,
    legacy: Boolean,
): CasRequest {
    val session = FitnessWire.sessionFromTokens(tokens)
        ?: throw AuthExpiredException("校园体育", "体育会话未初始化")
    if (!legacy) return FitnessWire.encryptedRequest(path, FitnessWire.buildApiPayload(session, fields), FitnessWire.H5_HOME_URL)
    val values = fields.mapValues { it.value.toString() }
    val form = if (path.startsWith("extracurricular_activity/")) FitnessWire.buildRunScoreFields(tokens, values) else values
    return FitnessWire.formRequest(path, form.toList(), legacy = true)
}
