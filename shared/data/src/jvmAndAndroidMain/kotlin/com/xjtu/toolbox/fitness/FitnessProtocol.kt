// l10n-ignore-file
package com.xjtu.toolbox.fitness

import com.xjtu.toolbox.auth.CasRequest
import com.xjtu.toolbox.auth.SiteSession
import com.xjtu.toolbox.auth.executeQuery
import com.xjtu.toolbox.auth.casCall
import com.xjtu.toolbox.auth.toOkHttpRequest
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request

/** 共享校园体育与体测协议的 JVM 传输实现。 */
object FitnessProtocol {
    const val TARGET_HOST = FitnessWire.TARGET_HOST
    const val ORIGIN = FitnessWire.ORIGIN
    const val LOGIN_URL = FitnessWire.LOGIN_URL
    const val API_V3 = FitnessWire.API_V3
    const val USER_INFO_URL = FitnessWire.USER_INFO_URL
    const val H5_HOME_URL = FitnessWire.H5_HOME_URL
    const val LEGACY_API_ROOT = FitnessWire.LEGACY_API_ROOT
    const val SIGN_SALT = FitnessWire.SIGN_SALT

    val AES_KEY get() = FitnessWire.AES_KEY
    val AES_IV get() = FitnessWire.AES_IV
    val REQUIRED_LAUNCH_FIELDS get() = FitnessWire.REQUIRED_LAUNCH_FIELDS
    val SESSION_FIELDS get() = FitnessWire.SESSION_FIELDS
    val ROLE_BY_USER_TYPE get() = FitnessWire.ROLE_BY_USER_TYPE

    fun isFitnessCallback(url: String) = FitnessWire.isFitnessCallback(url)
    fun extractLaunch(url: String) = FitnessWire.extractLaunch(url)
    fun isLegacySessionLost(body: String) = FitnessWire.isLegacySessionLost(body)
    fun sessionFromTokens(tokens: Map<String, String>) = FitnessWire.sessionFromTokens(tokens)
    fun writeTokens(tokens: MutableMap<String, String>, launch: FitnessLaunch) = FitnessWire.writeTokens(tokens, launch)
    fun buildApiPayload(
        session: Map<String, Any>, extra: Map<String, Any> = emptyMap(),
        timestamp: Long = FitnessWire.timestamp(), nonce: String = FitnessWire.requestNonce(),
    ) = FitnessWire.buildApiPayload(session, extra, timestamp, nonce)

    internal fun buildRunScoreFields(
        tokens: Map<String, String>, extra: Map<String, String>,
        timestamp: Long = FitnessWire.timestamp(), nonce: String = FitnessWire.requestNonce(),
    ) = FitnessWire.buildRunScoreFields(tokens, extra, timestamp, nonce)

    internal fun buildModuleUrl(tokens: Map<String, String>, rawUrl: String) = FitnessWire.buildModuleUrl(tokens, rawUrl)

    fun encryptPayload(payload: Map<String, Any>) = FitnessWire.encryptPayload(payload)
    fun encryptText(plaintext: String) = FitnessWire.encryptText(plaintext)
    fun decryptPayload(value: String?): Any? = FitnessWire.decryptPayload(value)
    fun checkNotServerError(code: Int) = FitnessWire.checkNotServerError(code)
    fun unwrapUserInfo(body: String) = FitnessWire.unwrapUserInfo(body)
    fun parseEnvelope(body: String) = FitnessWire.parseEnvelope(body)

    fun checkLogin(client: OkHttpClient, tokens: Map<String, String>): Boolean =
        FitnessLoginFlow { client.casCall(it) }.checkLogin(tokens)

    fun requestUserInfo(client: OkHttpClient, session: Map<String, Any>, referer: String): JsonObject? =
        FitnessLoginFlow { client.casCall(it) }.userInfo(FitnessLaunch(LinkedHashMap(session), referer))

    suspend fun postEncrypted(site: SiteSession, path: String, extra: Map<String, Any>, referer: String): String {
        val session = sessionFromTokens(site.localToken) ?: throw RuntimeException("体测会话未初始化")
        val call = FitnessWire.encryptedRequest(path, buildApiPayload(session, extra), referer)
        return site.executeQuery(call.toFitnessRequest()).use {
            checkNotServerError(it.code)
            if (!it.isSuccessful) throw RuntimeException("体测服务响应 ${it.code}")
            it.body.string()
        }
    }
}

internal fun CasRequest.toFitnessRequest(write: Boolean = false): Request {
    requireNotNull(form)
    val request = toOkHttpRequest()
    if (!write) return request
    return request.newBuilder().post(SportsWriteBody(requireNotNull(request.body))).build()
}
