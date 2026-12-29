// l10n-ignore-file
package com.xjtu.toolbox.auth

import kotlinx.coroutines.sync.Mutex
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

/**
 * 插件声明的统一认证站点会话（#631）：与内置站点同一套 CAS 状态机，
 * 登录只需从入口地址跟完 CAS 跳转落到本站（[LandingCasLogin]）。
 *
 * siteKey 带插件前缀（宿主侧 `pluginSiteKey`），由宿主在插件启用时注册、
 * 停用/卸载时经 [SessionManager.unregister] 注销并清快照。
 * 不纳入后台预热（[SessionManager.warmUp] 只碰凭据里记录过的常用站点）。
 *
 * 登录排队走 [LoginGate]，密码提交受 [CasGate] 限速；MFA、失效重登、账号切换与内置站点行为一致。
 *
 * [requestMutex] 串行化该站点上插件发起的请求：请求发起方靠会话上的
 * [SiteSession.reAuthSilent] 区分静默/可弹窗两条重认证路径，串行才不会互相踩。
 */
class PluginCasSiteSession(
    siteKey: String,
    siteName: String,
    /** 入口地址；更新清单换了入口时宿主据此注销重建会话。 */
    val entryUrl: String,
    mustUseWebVpn: Boolean,
) : CasSiteSession(siteKey, siteName, mustUseWebVpn) {

    /** CAS 跳完必须落回入口地址的这个主机上，才算登录成功。 */
    private val targetHost: String = entryUrl.toHttpUrlOrNull()?.host
        ?: throw IllegalArgumentException("插件站点入口地址不合法：$entryUrl")

    /** 该站点上插件请求的串行闸门（宿主侧 PluginRuntime 用：reAuthSilent 的切换要互斥）。 */
    val requestMutex = Mutex()

    override fun createLogin(
        client: OkHttpClient,
        visitorId: String?,
        cachedRsaKey: String?,
    ): XJTULogin = LandingCasLogin(
        entryUrl, targetHost, client, visitorId, cachedRsaKey,
        // 插件入口由清单指定（CodeRabbit 六轮）：凭据提交路径强制 HTTPS，降级重定向 fail-closed
        requireHttpsCredentials = true,
    )

    /**
     * `siteRequest` 出口不跟随重定向（安全边界），落到这里的 3xx 要区分对待：
     * Location 指向 CAS 登录页 / 网关登录落地页 = 会话失效，按认证失效重登后重放；
     * 其余 3xx 是站点自己的跳转，原样回给插件（CodeRabbit 二轮）。
     */
    override fun isAuthFailureResponse(response: okhttp3.Response, bodyPreview: String?): Boolean {
        if (super.isAuthFailureResponse(response, bodyPreview)) return true
        if (!response.isRedirect) return false
        val location = response.header("Location") ?: return false
        val target = runCatching { response.request.url.resolve(location) }.getOrNull() ?: return false
        return XJTULogin.isCasLoginUrl(target) || com.xjtu.toolbox.webvpn.WebVpnUtil.isLoginLanding(target)
    }
}
