package com.xjtu.toolbox.auth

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
     * 开放平台带着 `?token=` 跳回移动教务（直连或经 WebVPN）：凭证已经到手，
     * 不再加载那一页——它在学校那边会整页卡住几十秒，登录跟着超时、成绩打不开（2026-12-14 实测）。
     */
    override fun isLanding(url: CasUrl): Boolean = landingToken(url) != null

    override fun postLogin(response: CasResponse) {
        authToken = response.casLandingUrls().firstNotNullOfOrNull(::landingToken)
            ?: throw RuntimeException(SharedDataStrings.current.authJwappLoginIncomplete)
    }

    companion object {
        internal const val TOKEN_HEADER = "Authorization"
        private const val CALLBACK = "http://jwapp.xjtu.edu.cn/app/index"

        /** OkHttp 看到网关包装地址，Ktor 看到逻辑目标地址；保留原始编码令牌。 */
        internal fun landingToken(url: CasUrl): String? =
            landingCredential(url, host = "jwapp.xjtu.edu.cn", name = "token", secure = false)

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
