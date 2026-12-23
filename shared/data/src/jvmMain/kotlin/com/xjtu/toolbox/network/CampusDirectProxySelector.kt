package com.xjtu.toolbox.network

import java.io.IOException
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.URI

/**
 * 交大域名与已知校园服务 IP 强制直连（[Proxy.NO_PROXY]），其余外网请求（GitHub 更新、AI 接口等）
 * 照常交给原系统代理。
 *
 * macOS 上的 OpenJDK 启动时会直接读取系统代理设置并写入 `http.proxyHost` / `https.proxyHost` /
 * `socksProxyHost`。若用户本机开了 Clash 等代理软件且
 * 未将 `*.xjtu.edu.cn` 写入系统代理忽略列表，统一认证、教务、校内外探针等所有校园请求都会被送进代理，
 * 轻则校内外误判，重则 TLS 握手卡满超时无法登录。
 *
 * 在桌面端与 serve 入口的 `main()` 最早阶段调用 [install]（早于任何 `OkHttpClient` / Ktor 客户端创建），
 * 不影响单测里的 `FakeUpstreamProxySelector`。如需显式让校园网也走代理，可传
 * `-Dxjtu.toolbox.proxyCampus=true`。
 */
class CampusDirectProxySelector(
    private val delegate: ProxySelector?,
) : ProxySelector() {

    override fun select(uri: URI?): List<Proxy> {
        if (isCampusHost(uri?.host)) return DIRECT
        return delegate?.select(uri) ?: DIRECT
    }

    override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: IOException?) {
        if (!isCampusHost(uri?.host)) {
            delegate?.connectFailed(uri, sa, ioe)
        }
    }

    companion object {
        const val PROP_PROXY_CAMPUS = "xjtu.toolbox.proxyCampus"
        private val DIRECT = listOf(Proxy.NO_PROXY)

        /** 幂等安装到进程默认 [ProxySelector]。须早于首次创建 `HttpClients.base` / Ktor 客户端调用。 */
        fun install() {
            if (System.getProperty(PROP_PROXY_CAMPUS).equals("true", ignoreCase = true)) return
            val current = getDefault()
            if (current is CampusDirectProxySelector) return
            setDefault(CampusDirectProxySelector(current))
        }

        // 只匹配已知的校园服务地址：前者是体测和场馆预订，后者是考勤。避免绕过其他 202.117.*.* 主机的系统代理。
        private val campusAddresses = setOf("202.117.17.144", "202.117.22.36")

        fun isCampusHost(host: String?): Boolean {
            val normalized = host?.trimEnd('.')?.lowercase() ?: return false
            return normalized == "xjtu.edu.cn" || normalized.endsWith(".xjtu.edu.cn") ||
                normalized in campusAddresses
        }
    }
}
