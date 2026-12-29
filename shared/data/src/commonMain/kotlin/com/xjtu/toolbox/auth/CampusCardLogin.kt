package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.card.CampusCardContract
import com.xjtu.toolbox.util.obj
import com.xjtu.toolbox.util.safeParseJsonObject
import com.xjtu.toolbox.util.stringValue
import kotlinx.coroutines.CancellationException

/**
 * 校园卡系统登录 (ncard.xjtu.edu.cn)
 *
 * 认证链路：
 * 1. 访问 /berserker-base/redirect → 重定向到 org.xjtu.edu.cn/openplatform
 * 2. openplatform → login.xjtu.edu.cn（新 CAS）认证
 * 3. 新 CAS 认证后 → berserker-auth/cas/login → /plat/?ticket=...
 * 4. 从 URL 提取 ticket，POST /berserker-auth/oauth/token 获取 JWT
 * 5. 使用 JWT Bearer token 调用校园卡 API（synjones-auth: bearer <token>）
 */
class CampusCardLogin(
    existingClient: CasClient? = null,
    visitorId: String? = null
) : XJTULogin(
    loginUrl = LOGIN_URL,
    existingClient = existingClient,
    visitorId = visitorId
) {
    companion object {
        internal const val HOST = "ncard.xjtu.edu.cn"
        /** 校园卡登录入口（触发 SSO 重定向链到 login.xjtu.edu.cn） */
        const val LOGIN_URL =
            "https://ncard.xjtu.edu.cn/berserker-base/redirect?type=login&loginFrom=h5&synAccessSource=h5"
        const val BASE_URL = "https://$HOST"
        internal const val TOKEN_URL = "$BASE_URL/berserker-auth/oauth/token"
        /** OAuth2 客户端 Basic 鉴权凭据：mobile_service_platform:mobile_service_platform_secret */
        private const val TOKEN_BASIC_AUTH = "Basic bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm06bW9iaWxlX3NlcnZpY2VfcGxhdGZvcm1fc2VjcmV0"
        internal const val USER_URL = "$BASE_URL/berserker-base/user?synAccessSource=h5"
        internal fun isTokenAuthorization(value: String) = value == TOKEN_BASIC_AUTH
    }

    /** JWT Bearer 访问令牌 */
    var accessToken: String? = null
        private set

    /** 校园卡账号（非学号，如 "255798"） */
    var cardAccount: String? = null
        internal set

    var userName: String? = null
        private set

    var studentNo: String? = null
        private set

    override fun postLogin(response: CasResponse) {
        if (tryExtractTicketAndGetToken(response.casUrl)) return

        // CAS POST 可能停在中转页。拿到 TGC 后重访入口，让 CAS 走完跳转并返回校园卡 ticket。
        try {
            val retryUrl = client.casCall(CasRequest(LOGIN_URL)).casUse {
                it.casText()
                it.casUrl
            }
            if (tryExtractTicketAndGetToken(retryUrl)) return
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            // 重访失败时沿用统一的登录错误。
        }
        throw RuntimeException(SharedDataStrings.current.authCampusCardLoginIncomplete)
    }

    private fun tryExtractTicketAndGetToken(url: CasUrl): Boolean {
        val plain = casPlainUrl(url)
        if (!plain.host.equals(HOST, ignoreCase = true)) return false
        val ticket = plain.casLastParameter("ticket") ?: return false
        return exchangeTicketForToken(ticket) && fetchUserInfo()
    }

    private fun exchangeTicketForToken(ticket: String): Boolean {
        return try {
            val request = CasRequest(
                TOKEN_URL,
                headers = mapOf("Authorization" to TOKEN_BASIC_AUTH),
                form = listOf(
                    "username" to ticket,
                    "password" to ticket,
                    "grant_type" to "password",
                    "scope" to "all",
                    "loginFrom" to "h5",
                    "logintype" to "sso",
                    "device_token" to "h5",
                    "synAccessSource" to "h5",
                ),
            )
            val body = client.casCall(request).casUse { it.casText() }
            val token = body.safeParseJsonObject()["access_token"]?.stringValue ?: return false
            accessToken = token
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    private fun fetchUserInfo(): Boolean {
        return try {
            val json = client.casCall(makeAuthRequest(USER_URL)).casUse { response ->
                val body = response.casText()
                if (response.code !in 200..299) return false
                body.safeParseJsonObject()
            }
            val code = CampusCardContract.businessCode(json)
            if (code != null && code != "200") return false
            val data = json.obj("data") ?: return false
            cardAccount = CampusCardContract.requiredText(data, "cardAccount", SharedDataStrings.current.authCampusCardProfile)
            userName = CampusCardContract.requiredText(data, "name", SharedDataStrings.current.authCampusCardProfile)
            studentNo = CampusCardContract.requiredText(data, "sno", SharedDataStrings.current.authCampusCardProfile)
            true
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            false
        }
    }

    /** 创建带 JWT 鉴权的 GET 请求 */
    fun makeAuthRequest(url: String): CasAuthRequest = casAuthRequest(
        CasRequest(
            url,
            headers = mapOf(
                "synjones-auth" to "bearer ${accessToken.orEmpty()}",
                "synAccessSource" to "h5",
            ),
        ),
        host = HOST,
    )
}
