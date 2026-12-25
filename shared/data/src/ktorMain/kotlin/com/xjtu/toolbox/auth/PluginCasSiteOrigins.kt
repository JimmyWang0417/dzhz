package com.xjtu.toolbox.auth

import com.xjtu.toolbox.plugin.PluginCasSite
import com.xjtu.toolbox.webvpn.WebVpnCodec
import com.xjtu.toolbox.webvpn.WebVpnUrl
import io.ktor.http.Url
import io.ktor.http.encodedPath

/** 插件声明的统一认证站点白名单（#631）：按站点隔离来源与 WebVPN 代理边界。 */
internal class PluginCasSiteOrigins(
    val site: PluginCasSite,
    vpn: WebVpnCodec?,
) : RestrictedCasOrigins(vpn) {
    val entryHost: String = casUrlOrNull(site.entryUrl)
        ?.takeIf {
            it.isCasOrigin() &&
                it.casEncodedPath == "/" &&
                it.host.lowercase() != WebVpnUrl.INSTITUTION &&
                it.host.lowercase() != XJTULogin.CAS_HOST &&
                it.host.lowercase() != "cas.xjtu.edu.cn"
        }
        ?.host?.lowercase()
        ?: throw IllegalArgumentException("插件站点入口地址无效：${site.id}")

    val allowedHosts: Set<String> = (
        site.domains
            .map { it.trim().lowercase().removePrefix(".").removeSuffix(".") }
            .filter {
                it.isNotEmpty() &&
                    it != WebVpnUrl.INSTITUTION &&
                    it != XJTULogin.CAS_HOST &&
                    it != "cas.xjtu.edu.cn"
            } + entryHost
        ).toSet()

    override fun acceptsSite(url: Url): Boolean {
        if (url.fragment.isNotEmpty()) return false
        val host = url.host.lowercase()
        if (host == WebVpnUrl.INSTITUTION || host == "cas.xjtu.edu.cn") return false
        // 与 AcademicOrigins.kt:37 一致：RestrictedCasOrigins 仅对 CAS_HOST 调用 acceptsExtraCas，故在此放行 OAuth GET。
        if (host == CampusOAuth.HOST) return CampusOAuth.isAuthorization(url.encodedPath)
        return allowedHosts.any { d -> host == d || host.endsWith(".$d") }
    }

    override fun canPostSite(url: Url): Boolean {
        if (url.host.equals(CampusOAuth.HOST, ignoreCase = true)) return false
        return acceptsSite(url)
    }
}

/** 仅用于网关根路径登录与保活的隔离策略（未声明 webCasSites 的 WebVPN 插件也能独立登录网关）。 */
internal class PluginWebVpnOrigins(vpn: WebVpnCodec) : RestrictedCasOrigins(vpn) {
    override fun acceptsSite(url: Url): Boolean = false
    override fun canPostSite(url: Url): Boolean = false
}
