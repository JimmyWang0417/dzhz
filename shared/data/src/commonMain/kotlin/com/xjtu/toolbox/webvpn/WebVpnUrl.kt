package com.xjtu.toolbox.webvpn

/** WebVPN 地址的纯判据（代理包裹后的 URL 长什么样）。 */
object WebVpnUrl {

    internal const val INSTITUTION = "webvpn.xjtu.edu.cn"
    internal const val GATEWAY_ORIGIN = "https://$INSTITUTION"
    private const val LOGIN_PATH = "/login"
    internal const val LOGIN_URL = "$GATEWAY_ORIGIN$LOGIN_PATH?cas_login=true"

    internal fun isLoginPath(path: String) = path == LOGIN_PATH || path == "$LOGIN_PATH/"
    internal fun isGatewayRoot(path: String) = path == "/" || isLoginPath(path)

    internal fun isLoginLanding(host: String, path: String, login: String?, ticket: String?): Boolean =
        host == INSTITUTION && path.trimEnd('/') == LOGIN_PATH && login == null && ticket == null

    internal fun isLoginLanding(url: io.ktor.http.Url): Boolean =
        isLoginLanding(url.host, url.encodedPath, url.parameters["cas_login"], url.parameters["ticket"])

    /** 这个地址是不是 `webvpn.xjtu.edu.cn` 上的（兼容显式默认端口，拒绝域名后缀与非默认端口）。 */
    private val gateway = Regex(
        """^(?:https://${Regex.escape(INSTITUTION)}(?::443)?|http://${Regex.escape(INSTITUTION)}(?::80)?)(?=[/?#]|$)""",
        RegexOption.IGNORE_CASE,
    )

    fun isWebVpnUrl(url: String): Boolean = gateway.containsMatchIn(url.trim())
}
