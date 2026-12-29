package com.xjtu.toolbox.auth

import io.ktor.http.URLProtocol
import io.ktor.http.Url
import io.ktor.http.encodedPath

import com.xjtu.toolbox.shared.data.l10n.SharedDataStrings
/**
 * 移动教务系统 (jwapp) 专用登录
 * 登录后自动提取 Authorization token 并注入到 session headers
 *
 * token 从 CAS 重定向 URL 中提取；失效后由站点会话层（[SiteSession.executeWithReAuth]）整体重登。
 */
class JwappLogin(
    session: CasClient? = null,
    visitorId: String? = null,
    cachedRsaKey: String? = null
) : XJTULogin(JWAPP_URL, session, visitorId, cachedRsaKey) {

    var authToken: String? = null
        private set

    /**
     * 开放平台带着 `?token=` 跳到移动教务的 `app/index`（直连或经 WebVPN）：凭证已经到手，
     * 不再加载那一页——它在学校那边会整页卡住几十秒，登录跟着超时、成绩打不开（2026-12-14 实测）。
     */
    override fun isLanding(url: CasUrl): Boolean = landingToken(url) != null

    override fun postLogin(response: CasResponse) {
        authToken = response.casLandingUrls().firstNotNullOfOrNull(::landingToken)
            ?: throw RuntimeException(SharedDataStrings.current.authJwappLoginIncomplete)
    }

    companion object {
        internal const val HOST = "jwapp.xjtu.edu.cn"
        internal const val TOKEN_HEADER = "Authorization"
        private const val CALLBACK = "http://$HOST/app/index"
        private val callback = Url(CALLBACK)

        /** 开放平台 authorizesw 回调 http://jwapp.xjtu.edu.cn/app/index?code=...，安全升级为 HTTPS 换取 token。 */
        internal fun codeCallbackHttps(url: CasUrl): CasUrl? {
            val plain = casPlainUrl(url)
            if (plain.host != callback.host || plain.casEncodedPath != callback.encodedPath) return null
            val target = Url(plain.toString())
            if (target.user != null || target.password != null || target.fragment.isNotEmpty() ||
                (target.protocol != URLProtocol.HTTP && target.protocol != URLProtocol.HTTPS) ||
                target.port != target.protocol.defaultPort ||
                target.parameters.getAll("code")?.singleOrNull().isNullOrBlank()
            ) return null
            return if (target.protocol == URLProtocol.HTTPS) plain else plain.casHttpsHost(callback.host)
        }

        /** OkHttp 看到网关包装地址，Ktor 看到逻辑目标地址；保留原始编码令牌。 */
        internal fun landingToken(url: CasUrl): String? {
            val plain = casPlainUrl(url)
            if (plain.host != callback.host) return null
            // 学校也会将最终 token 发往 /app/mobile，换取 token 的 code 回调仍限 /app/index。
            if (plain.casEncodedPath != callback.encodedPath && plain.casEncodedPath != "/app/mobile") return null
            val target = Url(plain.toString())
            if (target.user != null || target.password != null || target.fragment.isNotEmpty() ||
                target.protocol != URLProtocol.HTTP && target.protocol != URLProtocol.HTTPS ||
                target.port != target.protocol.defaultPort ||
                target.parameters.getAll("token")?.singleOrNull().isNullOrBlank()
            ) return null
            return plain.toString().substringAfter('?', "").substringBefore('#').split('&')
                .singleOrNull { it.startsWith("token=") }?.removePrefix("token=")
                ?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
        }

        internal fun isAuthFailureBody(body: String): Boolean {
            // 分项成绩接口对「这门课没有细则」也会给 JSON code=401，不能单凭数字当掉登录。
            return body.contains("Authentication error", ignoreCase = true) ||
                (body.contains("token", ignoreCase = true) && body.contains("过期")) || // l10n-ignore
                (""""code"\s*:\s*401""".toRegex().containsMatchIn(body) &&
                    (body.contains("authentication", ignoreCase = true) ||
                        body.contains("未登录") || // l10n-ignore
                        body.contains("过期"))) // l10n-ignore
        }

        const val JWAPP_URL =
            "${CampusOAuth.URL}?appId=1370&redirectUri=$CALLBACK&responseType=code&scope=user_info&state=1234"
    }
}
