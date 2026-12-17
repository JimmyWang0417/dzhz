package com.xjtu.toolbox.auth

import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import com.xjtu.toolbox.util.isArray
import com.xjtu.toolbox.util.isPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonArray
import com.xjtu.toolbox.platform.Log
import kotlinx.serialization.json.JsonElement
import com.xjtu.toolbox.util.decodeUrlComponentOrNull
import com.xjtu.toolbox.util.encodeUrlComponent
import com.xjtu.toolbox.util.safeGet
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.coupon.CouponProtocol

// 加餐券有自己的独立登录链：CAS OAuth2 `client_id=1596` → `org.xjtu.edu.cn`（authorizesw）
// → `egc.xjtu.edu.cn/page/cas/receiveCas.html` → 再换 `auth_token`。
private const val COUPON_TAG = "CouponLogin"

class CouponLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null
) : XJTULogin(buildCouponOAuthUrl(), session, visitorId, cachedRsaKey) {

    companion object {
        private const val ORG_REDIRECT =
            "https://org.xjtu.edu.cn/openplatform/oauth/authorizesw?redirect_uri=base64aHR0cHM6Ly9lZ2MueGp0dS5lZHUuY24vcGFnZS9jYXMvcmVjZWl2ZUNhcy5odG1sP3ZlcnNpb249U0FGVF9WRVJTSU9O"

        internal fun isAuthFailureBody(body: String): Boolean =
            """"code"\s*:\s*401""".toRegex().containsMatchIn(body) ||
                body.contains("登录过期") || body.contains("未登录")

        fun buildCouponOAuthUrl(): String {
            return "https://login.xjtu.edu.cn/cas/oauth2.0/authorize" +
                "?response_type=code" +
                "&client_id=1596" +
                "&redirect_uri=${encodeUrlComponent(ORG_REDIRECT)}" +
                "&state=1995"
        }
    }

    var authToken: String? = null
        private set

    override fun postLogin(response: CasResponse) {
        if (response.code !in 200..299) {
            throw RuntimeException("登录失败：加餐券认证入口返回 HTTP ${response.code}")
        }
        val finalUrl = response.casUrl.toString()
        Log.d(COUPON_TAG, "postLogin: finalUrl=${finalUrl.redactCouponCallback()}")
        val params = extractCallbackParams(finalUrl)
            ?: extractCallbackParams(lastResponseBody)
            ?: throw RuntimeException("登录失败：无法获取加餐券授权码")
        exchangeCodeForToken(params)
    }

    private fun exchangeCodeForToken(params: CallbackParams) {
        Log.d(
            COUPON_TAG,
            "exchangeCodeForToken: start userType=${params.userType.isNotBlank()} employeeNo=${params.employeeNo.isNotBlank()}"
        )
        val url = "${CouponProtocol.BASE_URL}/sso/login?code=${encodeUrlComponent(params.code)}" +
            "&userType=${encodeUrlComponent(params.userType)}&employeeNo=${encodeUrlComponent(params.employeeNo)}"
        val request = CasRequest(
            url,
            CouponProtocol.headers + ("Accept-Language" to "zh-CN,zh;q=0.9,en;q=0.8"),
            json = """{"json":true}""",
        )

        client.casCall(request).casUse { response ->
            val text = response.casText()
            val headerToken = response.casHeader("Authorization")?.normalizeToken()
            authToken = (headerToken ?: extractToken(text))
                ?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
                ?: throw RuntimeException("登录失败：无法获取加餐券令牌")
        }
    }

    private data class CallbackParams(
        val code: String,
        val userType: String,
        val employeeNo: String
    )

    private fun extractCallbackParams(text: String): CallbackParams? {
        if (text.isBlank()) return null
        val decoded = decodeUrlComponentOrNull(text) ?: text
        val code = findParam(decoded, "code") ?: return null
        return CallbackParams(
            code = code,
            userType = findParam(decoded, "userType").orEmpty(),
            employeeNo = findParam(decoded, "employeeNo").orEmpty()
        )
    }

    private fun findParam(text: String, key: String): String? {
        val encoded = Regex("""[?&#]$key=([^&#"']*)""").find(text)?.groupValues?.getOrNull(1)
        if (!encoded.isNullOrBlank()) return requireNotNull(decodeUrlComponentOrNull(encoded))
        val jsonLike = Regex(""""$key"\s*:\s*"([^"]+)"""").find(text)?.groupValues?.getOrNull(1)
        return jsonLike?.takeIf { it.isNotBlank() }
    }

    private fun extractToken(text: String): String? {
        val root = runCatching { text.safeParseJsonObject() }.getOrNull()
        if (root != null) findTokenInJson(root)?.let { return it }
        return Regex("""eyJ[A-Za-z0-9_\-.]+""").find(text)?.value?.normalizeToken()
    }

    private fun findTokenInJson(element: JsonElement?): String? {
        if (element == null || element.isNull) return null
        if (element.isPrimitive) {
            val value = element.stringValue.normalizeToken()
            return value.takeIf { it.startsWith("eyJ") }
        }
        if (element.isObject) {
            val obj = element.jsonObject
            listOf("Authorization", "authorization", "token", "accessToken", "access_token", "jwt", "data").forEach { key ->
                findTokenInJson(obj.safeGet(key))?.let { return it }
            }
            obj.entries.forEach { (_, value) -> findTokenInJson(value)?.let { return it } }
        }
        if (element.isArray) {
            element.jsonArray.forEach { value -> findTokenInJson(value)?.let { return it } }
        }
        return null
    }
}

private fun String.normalizeToken(): String =
    trim().removePrefix("Bearer ").removePrefix("bearer ")

private fun String.redactCouponCallback(): String =
    replace(Regex("""code=[^&#]+"""), "code=<redacted>")
        .replace(Regex("""employeeNo=[^&#]+"""), "employeeNo=<redacted>")
