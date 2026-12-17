package com.xjtu.toolbox.webvpn

/** WebVPN 地址的纯判据（代理包裹后的 URL 长什么样）。 */
object WebVpnUrl {

    internal const val INSTITUTION = "webvpn.xjtu.edu.cn"
    internal const val LOGIN_URL = "https://$INSTITUTION/login?cas_login=true"

    internal fun isLoginLanding(host: String, path: String, login: String?, ticket: String?): Boolean =
        host == INSTITUTION && path.trimEnd('/') == "/login" && login == null && ticket == null

    internal fun isLoginLanding(url: io.ktor.http.Url): Boolean =
        isLoginLanding(url.host, url.encodedPath, url.parameters["cas_login"], url.parameters["ticket"])

    /** 这个地址是不是 `webvpn.xjtu.edu.cn` 上的（即经网关转发过的）。 */
    private val gateway = Regex(
        """^https?://webvpn\.xjtu\.edu\.cn(?=[/?#]|$)""", RegexOption.IGNORE_CASE,
    )

    fun isWebVpnUrl(url: String): Boolean = gateway.containsMatchIn(url.trim())
}
