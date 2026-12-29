package com.xjtu.toolbox.lms

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.auth.*
import com.xjtu.toolbox.platform.base64UrlEncode
import com.xjtu.toolbox.platform.secureRandomInt
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 思源学堂（2.0，`lms-new.xjtu.edu.cn`）登录，见 #825。旧站 `lms.xjtu.edu.cn` 已不再接入。
 *
 * 接口与旧站同一套 `/api/`，只有登录不同：identity1 Keycloak 的 PKCE 授权码流程（client `lms-web`）
 * → 统一认证 → 回调 `/auth/callback?code=…` → 拿 code 换 `access_token` → `POST /next/api/login`
 * 换学堂会话。会话在响应头 `x-session-id`，它的值就是 `session` cookie 的值。
 */
class LmsLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
    private val pkce: Pkce = Pkce.create(),
) : XJTULogin(
    loginUrl = pkce.authorizeUrl(),
    existingClient = session,
    visitorId = visitorId,
    cachedRsaKey = cachedRsaKey,
) {
    /** 一次登录用的 PKCE 参数；每次 [com.xjtu.toolbox.auth.LmsSession.createLogin] 新建一份。 */
    class Pkce(val verifier: String, val state: String) {
        val challenge: String = base64UrlEncode(casSha256(verifier.encodeToByteArray()))

        fun authorizeUrl(): String = listOf(
            "response_type" to "code",
            "client_id" to CLIENT_ID,
            "redirect_uri" to REDIRECT_URI,
            "scope" to "openid",
            "state" to state,
            "code_challenge" to challenge,
            "code_challenge_method" to "S256",
        ).joinToString("&", prefix = "$AUTH_URL?") { (name, value) ->
            "$name=${casUrlEncoded(value)}"
        }

        companion object {
            private fun randomToken(bytes: Int) =
                base64UrlEncode(ByteArray(bytes) { secureRandomInt(256).toByte() })

            fun create() = Pkce(verifier = randomToken(32), state = randomToken(16))
        }
    }

    override fun postLogin(response: CasResponse) {
        val url = casPlainUrl(response.casUrl)
        val code = url.takeIf { isCallback(it, strictLocale = false) }
            ?.casParameter("code")
            ?: throw RuntimeException(SharedDataStrings.current.authLmsNoAuthCode)
        if (url.casParameter("state") != pkce.state) throw RuntimeException(SharedDataStrings.current.authLmsStateMismatch)

        val tokenRequest = CasRequest(
            TOKEN_URL,
            form = listOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "client_id" to CLIENT_ID,
                "redirect_uri" to REDIRECT_URI,
                "code_verifier" to pkce.verifier,
            ),
        )
        val accessToken = client.casCall(tokenRequest).casUse { result ->
            val body = result.casText()
            if (result.code !in 200..299) {
                throw RuntimeException(SharedDataStrings.current.authLmsTokenHttpFailed(result.code))
            }
            // 解析异常可能带响应片段。只向 CAS 调用方报告固定错误。
            val json = runCatching { body.safeParseJsonObject() }.getOrNull()
                ?: throw RuntimeException(SharedDataStrings.current.authLmsTokenBadFormat)
            json["access_token"].safeString().ifBlank { null }
        } ?: throw RuntimeException(SharedDataStrings.current.authLmsNoToken)

        val loginRequest = CasRequest(
            SESSION_URL,
            headers = mapOf("Accept" to "application/json", "Referer" to "$BASE_URL/"),
            json = buildJsonObject { put("access_token", accessToken) }.toString(),
        )
        val sessionId = client.casCall(loginRequest).casUse { result ->
            if (result.code !in 200..299) {
                throw RuntimeException(SharedDataStrings.current.authLmsSessionHttpFailed(result.code))
            }
            result.casHeader(SESSION_HEADER)?.takeIf { it.isNotBlank() }
        } ?: throw RuntimeException(SharedDataStrings.current.authLmsNoSession)

        // 响应头里的会话即 `session` cookie；之后的 `/api/` 接口照旧带 cookie。
        client.casSaveSessionCookie(BASE_URL, sessionId)
    }

    companion object {
        const val HOST = LMS_SITE_HOST

        /** 思源学堂基础地址。 */
        const val BASE_URL = LMS_SITE_URL
        internal const val COURSES_PATH = "/user/courses"
        internal const val COURSES_URL = "$BASE_URL$COURSES_PATH"
        internal val API_HEADERS = mapOf("Referer" to COURSES_URL, "Accept" to "application/json, text/plain, */*")
        const val CLIENT_ID = "lms-web"
        private const val CALLBACK_PATH = "/auth/callback"
        const val REDIRECT_URI = "$BASE_URL$CALLBACK_PATH"
        private const val OIDC = "https://identity1.xjtu.edu.cn/auth/realms/xjtu/protocol/openid-connect"
        const val AUTH_URL = "$OIDC/auth"
        const val TOKEN_URL = "$OIDC/token"
        internal const val SESSION_URL = "$BASE_URL/next/api/login"
        const val SESSION_HEADER = "x-session-id"

        // 原版客户端在跳转后校验回调后缀；发起网关请求前仅允许空前缀或单个语言标签。
        private val localePrefix = Regex("/[a-z]{2}(?:-[a-zA-Z]{2})?")

        internal fun isCallback(url: CasUrl, strictLocale: Boolean): Boolean {
            val path = url.casEncodedPath
            if (!url.host.equals(HOST, true) || !path.endsWith(CALLBACK_PATH)) return false
            return !strictLocale || path == CALLBACK_PATH || localePrefix.matches(path.removeSuffix(CALLBACK_PATH))
        }
    }
}
