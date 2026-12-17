package com.xjtu.toolbox.auth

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
    override fun isLanding(url: CasUrl): Boolean =
        url.casEncodedPath.endsWith("/app/index") && !url.casParameter("token").isNullOrEmpty() &&
            (url.host == "jwapp.xjtu.edu.cn" || url.host == "webvpn.xjtu.edu.cn")

    override fun postLogin(response: CasResponse) {
        val url = response.casUrl
        if (!isLanding(url)) throw RuntimeException("移动教务登录没有完成，请稍后重试")
        // Preserve the encoded value used by the original Authorization header.
        authToken = url.toString().substringBefore('#').substringAfter('?', "")
            .split('&').firstOrNull { it.startsWith("token=") }?.removePrefix("token=")
            ?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) }
            ?: throw RuntimeException("移动教务登录没有完成，请稍后重试")
    }

    companion object {
        internal fun isAuthFailureBody(body: String): Boolean {
            // 分项成绩接口对「这门课没有细则」也会给 JSON code=401，不能单凭数字当掉登录。
            return body.contains("Authentication error", ignoreCase = true) ||
                (body.contains("token", ignoreCase = true) && body.contains("过期")) ||
                (""""code"\s*:\s*401""".toRegex().containsMatchIn(body) &&
                    (body.contains("authentication", ignoreCase = true) ||
                        body.contains("未登录") ||
                        body.contains("过期")))
        }

        const val JWAPP_URL =
            "https://org.xjtu.edu.cn/openplatform/oauth/authorize?appId=1370&redirectUri=http://jwapp.xjtu.edu.cn/app/index&responseType=code&scope=user_info&state=1234"
    }
}
