package com.xjtu.toolbox.lms

import com.xjtu.toolbox.auth.XJTULogin
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.redactUrl
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.safeString
import com.xjtu.toolbox.webvpn.WebVpnUtil
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * 思源学堂（2.0，`lms-new.xjtu.edu.cn`）登录，见 #825。旧站 `lms.xjtu.edu.cn` 已不再接入。
 *
 * 接口与旧站同一套 `/api/`，只有登录不同：identity1 Keycloak 的 PKCE 授权码流程（client `lms-web`）
 * → 统一认证 → 回调 `/auth/callback?code=…` → 拿 code 换 `access_token` → `POST /next/api/login`
 * 换学堂会话。会话在响应头 `x-session-id`，它的值就是 `session` cookie 的值。
 */
class LmsLogin(
    session: OkHttpClient? = null,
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
        val challenge: String = b64(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        fun authorizeUrl(): String = AUTH_URL.toHttpUrl().newBuilder()
            .addQueryParameter("response_type", "code")
            .addQueryParameter("client_id", CLIENT_ID)
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("scope", "openid")
            .addQueryParameter("state", state)
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .build().toString()

        companion object {
            private val random = SecureRandom()
            private fun randomToken(bytes: Int) = b64(ByteArray(bytes).also(random::nextBytes))
            private fun b64(bytes: ByteArray) = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
            fun create() = Pkce(verifier = randomToken(32), state = randomToken(16))
        }
    }

    override fun postLogin(response: Response) {
        val raw = response.request.url.toString()
        val url = (WebVpnUtil.getOriginalUrl(raw) ?: raw).toHttpUrlOrNull()
        Log.d(TAG, "postLogin: finalUrl=${raw.redactUrl()}")
        // 学堂按语言把 /auth/callback 再重定向到 /en/auth/callback 之类，只认路径结尾
        val code = url?.takeIf { it.host == HOST && it.encodedPath.endsWith(CALLBACK_PATH) }?.queryParameter("code")
            ?: throw RuntimeException("登录失败：思源学堂没有返回授权码")
        if (url.queryParameter("state") != pkce.state) throw RuntimeException("登录失败：思源学堂授权状态不一致")

        val tokenForm = FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("client_id", CLIENT_ID)
            .add("redirect_uri", REDIRECT_URI)
            .add("code_verifier", pkce.verifier)
            .build()
        val accessToken = client.newCall(Request.Builder().url(TOKEN_URL).post(tokenForm).build()).execute().use { r ->
            val body = r.body.string()
            if (!r.isSuccessful) throw RuntimeException("登录失败：思源学堂换取令牌失败（HTTP ${r.code}）")
            body.safeParseJsonObject().get("access_token").safeString().ifBlank { null }
        } ?: throw RuntimeException("登录失败：思源学堂没有返回令牌")

        val loginBody = buildJsonObject { put("access_token", accessToken) }.toString()
            .toRequestBody("application/json".toMediaType())
        val sessionId = client.newCall(
            Request.Builder().url("$BASE_URL/next/api/login").post(loginBody)
                .header("Accept", "application/json")
                .header("Referer", "$BASE_URL/")
                .build()
        ).execute().use { r ->
            if (!r.isSuccessful) throw RuntimeException("登录失败：思源学堂会话建立失败（HTTP ${r.code}）")
            r.header(SESSION_HEADER)?.takeIf { it.isNotBlank() }
        } ?: throw RuntimeException("登录失败：思源学堂没有返回会话")

        // 响应头里的会话即 `session` cookie；之后的 `/api/` 接口照旧带 cookie，轮换也由 cookie 跟着走
        val base = BASE_URL.toHttpUrl()
        client.cookieJar.saveFromResponse(
            base,
            listOf(Cookie.Builder().hostOnlyDomain(HOST).path("/").name("session").value(sessionId).secure().httpOnly().build()),
        )
        Log.d(TAG, "postLogin: session established")
    }

    companion object {
        private const val TAG = "LmsLogin"
        const val HOST = "lms-new.xjtu.edu.cn"

        /** 思源学堂基础地址。 */
        const val BASE_URL = "https://$HOST"
        const val CLIENT_ID = "lms-web"
        private const val CALLBACK_PATH = "/auth/callback"
        const val REDIRECT_URI = "$BASE_URL$CALLBACK_PATH"
        private const val OIDC = "https://identity1.xjtu.edu.cn/auth/realms/xjtu/protocol/openid-connect"
        const val AUTH_URL = "$OIDC/auth"
        const val TOKEN_URL = "$OIDC/token"
        const val SESSION_HEADER = "x-session-id"
    }
}
