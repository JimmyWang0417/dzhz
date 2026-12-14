package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.auth.SiteSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.RequestBody
import okio.BufferedSink

/** OkHttp HTTP follow-ups must not replay a mutation, even with Retry-After: 0. */
internal class SportsWriteBody(internal val delegate: RequestBody) : RequestBody() {
    override fun contentType() = delegate.contentType()
    override fun contentLength() = delegate.contentLength()
    override fun writeTo(sink: BufferedSink) = delegate.writeTo(sink)
    override fun isOneShot() = true
}

internal fun interface CampusSportsTransport {
    suspend fun moduleUrl(module: SportsFitnessModule): String = throw CampusSportsFailure("当前环境无法打开学校页面")
    suspend fun request(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement
}

internal class CampusSportsFailure(message: String) :
    Exception(message), com.xjtu.toolbox.error.UserFacingFailure

internal class CampusSportsHttp(private val site: SiteSession) : CampusSportsTransport {
    private val accountEpoch = AccountContext.switchEpoch

    override suspend fun moduleUrl(module: SportsFitnessModule): String {
        checkAccount()
        return FitnessProtocol.buildModuleUrl(site.localToken.toMap(), module.url)
    }

    override suspend fun request(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement = withContext(Dispatchers.IO) {
        checkAccount()
        val loginEpoch = site.loginEpoch
        try {
            execute(path, fields, legacy, write)
        } catch (e: AuthExpiredException) {
            if (write) throw e
            val credentials = site.manager?.credentials ?: throw e
            checkAccount()
            site.ensureLogin(credentials.first, credentials.second, force = true, staleEpoch = loginEpoch)
            checkAccount()
            // Rebuild the encrypted payload using the NEW token, rather than replaying old ciphertext.
            execute(path, fields, legacy, write = false)
        }
    }

    private suspend fun execute(
        path: String,
        fields: Map<String, Any>,
        legacy: Boolean,
        write: Boolean,
    ): JsonElement {
        checkAccount()
        val client = site.client
        val tokens = site.localToken.toMap()
        val session = FitnessProtocol.sessionFromTokens(tokens)
            ?: throw AuthExpiredException("校园体育", "体育会话未初始化")
        val body = FormBody.Builder().apply {
            if (legacy) {
                val form = if (path.startsWith("extracurricular_activity/")) {
                    FitnessProtocol.buildRunScoreFields(tokens, fields.mapValues { it.value.toString() })
                } else {
                    fields.mapValues { it.value.toString() }
                }
                form.forEach { (key, value) -> add(key, value) }
            } else {
                val payload = FitnessProtocol.buildApiPayload(session, fields)
                add("ostype", "5")
                add("data", FitnessProtocol.encryptPayload(payload))
            }
        }.build()
        val url = if (legacy) "${FitnessProtocol.LEGACY_API_ROOT}/$path" else "${FitnessProtocol.API_V3}/$path"
        val request = Request.Builder().url(url)
            .header("Origin", FitnessProtocol.ORIGIN)
            .header("Referer", FitnessProtocol.H5_HOME_URL)
            .header("X-Requested-With", "XMLHttpRequest")
            .post(if (write) SportsWriteBody(body) else body).build()
        checkAccount()
        val response = try {
            if (write) {
                // An enrollment/booking is never retried, redirected or replayed after login.
                client.newBuilder().retryOnConnectionFailure(false)
                    .followRedirects(false).followSslRedirects(false).build()
                    .newCall(site.decorateRequest(request.newBuilder()).build()).execute()
            } else {
                // Keep the captured backend/cookies paired with the captured token across account changes.
                // Authentication recovery is performed above, rebuilding this request after login.
                client.newCall(site.decorateRequest(request.newBuilder()).build()).execute()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: java.io.IOException) {
            if (write) throw SportsWriteUncertainException(e)
            throw e
        }
        response.use {
            val text = try {
                it.body.string()
            } catch (e: java.io.IOException) {
                if (write) throw SportsWriteUncertainException(e)
                throw e
            }
            checkAccount()
            if (site.isAuthFailureResponse(it, text) || sportsAuthFailure(text)) {
                throw AuthExpiredException("校园体育")
            }
            if (!it.isSuccessful) {
                if (write) throw SportsWriteUncertainException(java.io.IOException("HTTP ${it.code}"))
                FitnessProtocol.checkNotServerError(it.code)
                throw CampusSportsFailure("学校体育服务响应 ${it.code}")
            }
            return try {
                decodeSportsResponse(text, requireAcknowledgement = write,
                    keepEnvelope = path == "fitness/getGraduationScore")
            } catch (e: CampusSportsFailure) {
                throw e
            } catch (e: Exception) {
                if (write) throw SportsWriteUncertainException(e)
                throw CampusSportsFailure("学校体育服务返回的数据无法解析")
            }
        }
    }

    private fun checkAccount() {
        if (AccountContext.switchEpoch != accountEpoch) throw AccountSwitchedException("校园体育")
    }
}

internal fun sportsAuthFailure(text: String): Boolean {
    val root = FitnessProtocol.decryptPayload(text.trim()) as? JsonObject
        ?: runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return false
    val status = (root["status"] as? JsonPrimitive)?.content
    val info = root.sportsText("info").trim().trimEnd('!', '！', '。')
    return status in setOf("-1", "101", "102", "103") ||
        info in setOf("获取登录信息失败", "登录信息失效") || FitnessProtocol.isLegacySessionLost(text)
}

/** Unlike the old score decoder, sports endpoints also return arrays and direct legacy objects. */
internal fun decodeSportsResponse(text: String, requireAcknowledgement: Boolean = false, keepEnvelope: Boolean = false): JsonElement {
    val decoded = FitnessProtocol.decryptPayload(text.trim()) as? JsonElement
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
        return FitnessProtocol.decryptPayload(data.content) as? JsonElement ?: data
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
