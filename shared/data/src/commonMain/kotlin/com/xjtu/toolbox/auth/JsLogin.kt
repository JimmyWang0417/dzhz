package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.longValue
import kotlinx.serialization.json.put
import kotlinx.serialization.json.buildJsonObject
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.util.isNull
import com.xjtu.toolbox.util.isObject
import kotlinx.serialization.json.jsonObject
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.safeParseJsonObject
import kotlinx.io.IOException
import kotlin.time.Clock

/**
 * 智慧教室运维平台 js.xjtu.edu.cn 的登录。
 *
 * 链路（2026-09-22 抓包）：
 * 1. `login.xjtu.edu.cn/cas/login?service=https://js.xjtu.edu.cn/`，标准 CAS；
 * 2. 回跳 `https://js.xjtu.edu.cn/?ticket=ST-…`，落地页只是个 Vue 壳，**不验票**；
 * 3. 前端把票 POST 给 `/server/cas/loginCas`，body `{"ticket","serviceUrl"}`，
 *    serviceUrl 必须和第 1 步的 service 一字不差；
 * 4. 回 `{"code":200,"data":{"tokenName":"TOKEN-AUTH","tokenValue":"<JWT>","tokenTimeout":36000}}`。
 *    之后每个业务请求带请求头 `TOKEN-AUTH: <JWT>` 和 `X-System: WEB`，不认 cookie。
 *    没带或过期时是 HTTP 401 + `{"code":401,"message":"token不存在或者过期"}`。
 */
class JsLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null,
) : XJTULogin(LOGIN_URL, session, visitorId, cachedRsaKey) {

    /** 换到的令牌，[postLogin] 里写。 */
    var grantOrNull: JsGrant? = null
        private set

    override fun postLogin(response: CasResponse) {
        val ticket = findTicket(response) ?: retryForTicket()
        val grant = exchangeTicket(client, ticket)
        grantOrNull = grant
        Log.d(TAG, "postLogin: token ok, timeout=${grant.timeoutSeconds}s")
    }

    /**
     * CAS 回跳偶尔停在「200 + 自动提交表单」上，OkHttp 不会替你提交，落地地址里就没有票。
     * 这时 TGC 已经建好，重访一次入口 CAS 会直接 302 带票回来（同 JwxtLogin 的做法）。
     */
    private fun retryForTicket(): String {
        client.casCall(CasRequest(LOGIN_URL)).casUse { retry ->
            val body = retry.casText()
            if (XJTULogin.isSafetyVerifyPage(body)) throw SafetyVerifyRequiredException(retry, body)
            return findTicket(retry) ?: throw IOException(SharedDataStrings.current.authJsLoginIncomplete)
        }
    }

    companion object {
        private const val TAG = "JsLogin"

        internal const val HOST = "js.xjtu.edu.cn"
        const val BASE_URL = "https://$HOST"
        /** CAS service 与 loginCas 的 serviceUrl 必须是同一个字符串（带结尾斜杠）。 */
        const val SERVICE_URL = "$BASE_URL/"
        const val LOGIN_URL = "${XJTULogin.LOGIN_URL}?service=https%3A%2F%2Fjs.xjtu.edu.cn%2F"

        const val TOKEN_HEADER = "TOKEN-AUTH"
        const val SYSTEM_HEADER = "X-System"
        const val SYSTEM_VALUE = "WEB"

        internal const val JSON = "application/json;charset=UTF-8"
        internal const val SCHEDULE_URL = "$BASE_URL/server/onlineSchedule/dataList"
        internal const val EXCHANGE_URL = "$BASE_URL/server/cas/loginCas"

        internal fun validUntil(expiresAt: Long, now: Long) = now < expiresAt - 10 * 60_000L

        internal fun expiredBody(body: String): Boolean =
            """"code"\s*:\s*401""".toRegex().containsMatchIn(body) ||
                (body.contains("token", ignoreCase = true) && body.contains("过期")) // l10n-ignore

        /**
         * 从整条重定向链里找 `ticket=ST-…`：落地地址、每一跳的请求地址和 Location 都看。
         * 走 WebVPN 时地址是网关形式，先还原成原始地址再解析。
         */
        internal fun findTicket(response: CasResponse): String? {
            return response.casLandingUrls().firstNotNullOfOrNull { raw ->
                val url = casPlainUrl(raw)
                if (!url.isHttps || url.port != 443 || !url.host.equals(HOST, true)) null
                else url.casParameter("ticket")?.trim()?.takeIf { it.startsWith("ST-") }
            }
        }

        /** POST loginCas，把 service ticket 换成 TOKEN-AUTH。 */
        internal fun exchangeTicket(client: CasClient, ticket: String): JsGrant {
            val payload = buildJsonObject {
                put("ticket", ticket)
                put("serviceUrl", SERVICE_URL)
            }.toString()
            val request = CasRequest(EXCHANGE_URL, mapOf(
                "Content-Type" to JSON, "Accept" to "application/json, text/plain, */*",
                SYSTEM_HEADER to SYSTEM_VALUE, "Origin" to BASE_URL, "Referer" to SERVICE_URL,
            ), json = payload)
            client.casSingleHop(request).casUse { resp ->
                val text = resp.casText()
                if (resp.code !in 200..299) throw IOException(SharedDataStrings.current.authJsTokenHttpFailed(resp.code))
                val root = runCatching { text.safeParseJsonObject() }.getOrNull()
                    ?: throw IOException(SharedDataStrings.current.authJsBadResponse)
                val data = root.get("data")?.takeIf { it.isObject }?.jsonObject
                val token = data?.get("tokenValue")?.takeIf { !it.isNull }?.stringValue?.trim().orEmpty()
                if (token.isEmpty()) {
                    val msg = root.get("message")?.takeIf { !it.isNull }?.stringValue
                    throw IOException(SharedDataStrings.current.authJsTokenFailedDetail(msg ?: SharedDataStrings.current.authTokenNotReturned))
                }
                val timeout = data?.get("tokenTimeout")?.takeIf { !it.isNull }
                    ?.runCatching { longValue }?.getOrNull()
                    ?.takeIf { it > 0 } ?: DEFAULT_TIMEOUT_SECONDS
                return JsGrant(token, timeout, Clock.System.now().toEpochMilliseconds())
            }
        }

        /** 抓包里是 36000 秒（10 小时）；没给就按这个算。 */
        const val DEFAULT_TIMEOUT_SECONDS = 36_000L
    }
}

/** loginCas 换来的令牌。只在内存里，存进 SiteSession.localToken 时拆成字符串。 */
data class JsGrant(val token: String, val timeoutSeconds: Long, val obtainedAtMs: Long)
