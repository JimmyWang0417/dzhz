package com.xjtu.toolbox.auth

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
import com.xjtu.toolbox.util.stringValue
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.util.safeParseJsonObject
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath
import kotlin.io.encoding.Base64

private const val TAG = "YwtbLogin"

/**
 * 新师生综合服务大厅 (ywtb.xjtu.edu.cn) 专用登录
 * 登录后从重定向 URL 中提取 CAS ticket（JWT），解码提取 idToken。
 * 过期后由站点会话层（[SiteSession.executeWithReAuth]）整体重登。
 *
 */
class YwtbLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null
) : XJTULogin(YWTB_LOGIN_URL, session, visitorId, cachedRsaKey) {

    var idToken: String? = null
        private set

    override fun postLogin(response: CasResponse) {
        val ticketJwt = response.casLandingUrls().firstNotNullOfOrNull(::landingTicket)
            ?: retryForTicket(response)
            ?: throw RuntimeException(SharedDataStrings.current.authYwtbTicketMissing)

        val parts = ticketJwt.split(".")
        if (parts.size < 2) throw RuntimeException(SharedDataStrings.current.authYwtbInvalidLoginInfo)

        // JWT payload 使用 Base64url 编码（可能有或无 padding）
        // 先补齐 padding 再解码，兼容所有格式
        val payload64 = parts[1].let { p ->
            when (p.length % 4) {
                2 -> p + "=="
                3 -> p + "="
                else -> p
            }
        }
        val payloadJson = Base64.UrlSafe.decode(payload64).decodeToString()
        val payload = payloadJson.safeParseJsonObject()
        idToken = payload.get("idToken")?.stringValue
            ?: throw RuntimeException(SharedDataStrings.current.authYwtbIdTokenMissing)

        Log.d(TAG, "postLogin: idToken obtained")
    }

    /**
     * 门户回跳偶发停在 200 中转页或未带 ticket：先检查 Safety Verify 并上抛，
     * 否则携带已建立的 TGC 重访一次入口地址（与 JwxtLogin / JsLogin 一致）。
     */
    private fun retryForTicket(response: CasResponse): String? {
        if (XJTULogin.isSafetyVerifyPage(lastResponseBody)) {
            throw SafetyVerifyRequiredException(response, lastResponseBody)
        }
        Log.w(TAG, "postLogin: missing YWTB ticket, retrying YWTB_LOGIN_URL with TGC")
        return client.casCall(CasRequest(YWTB_LOGIN_URL)).casUse { retry ->
            val body = retry.casText()
            if (XJTULogin.isSafetyVerifyPage(body)) {
                throw SafetyVerifyRequiredException(retry, body)
            }
            retry.casLandingUrls().firstNotNullOfOrNull(::landingTicket)
        }
    }

    companion object {
        /** 仅允许登录请求中指定的服务地址返回门户 ticket。 */
        internal fun landingTicket(url: CasUrl): String? {
            val target = Url(casPlainUrl(url).toString())
            if (target.protocol != URLProtocol.HTTPS || target.port != 443 ||
                target.user != null || target.password != null || target.fragment.isNotEmpty() ||
                target.host != service.host || target.encodedPath != service.encodedPath ||
                target.parameters.names().any { it != "ticket" && it != "path" && it != "redirect" }
            ) return null
            // 门户有时在原服务参数和 ticket 之间插入 redirect=true。它只是一项标记。
            val path = target.parameters.getAll("path")
            val redirect = target.parameters.getAll("redirect")
            if (path != null && path != service.parameters.getAll("path")) return null
            if (redirect != null && (redirect != listOf("true") || path == null)) return null
            return target.parameters.getAll("ticket")?.singleOrNull()?.takeIf { it.isNotBlank() }
        }

        internal fun webSsoFresh(at: Long, now: Long): Boolean = now - at in 0 until WEB_SSO_TTL_MS
        internal fun webSsoAlive(url: CasUrl): Boolean = XJTULogin.casPath(url) == null
        private const val WEB_SSO_TTL_MS = 5 * 60_000L

        const val YWTB_LOGIN_URL =
            "${XJTULogin.LOGIN_URL}?service=https%3A%2F%2Fywtb.xjtu.edu.cn%2F%3Fpath%3Dhttps%253A%252F%252Fywtb.xjtu.edu.cn%252Fmain.html%2523%252FIndex"
        private val service = Url(requireNotNull(Url(YWTB_LOGIN_URL).parameters["service"]))
    }
}
