package com.xjtu.toolbox.server

import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

/**
 * Serve 进程对外连接 WebDAV 的目的地约束，独立于 API token：
 * 持有 token 的调用方不应能借 Serve 的网络位置访问回环 / 链路本地（含云元数据 169.254.169.254）/ 私网地址。
 * 操作者需显式设置环境变量 `DZHZ_SERVE_ALLOW_PRIVATE_WEBDAV=1`（或系统属性同名）才放行（例如自建局域网 NAS）。
 * 解析失败一律拒绝（fail closed）；解析出的任一地址命中即拒绝。
 */
class ServeWebDavDestinationGuard(
    private val allowPrivate: () -> Boolean = ::allowPrivateFromEnvironment,
    private val resolve: (String) -> List<InetAddress> = { host -> InetAddress.getAllByName(host).toList() },
) {
    /** 通过返回 success；否则 failure(IllegalArgumentException)，路由层映射为 400。 */
    fun check(serverUrl: String): Result<Unit> {
        if (serverUrl.isBlank() || allowPrivate()) return Result.success(Unit)
        val host = runCatching { URI(serverUrl.trim()).host }.getOrNull()?.trim('[', ']')
            ?: return Result.failure(IllegalArgumentException(MSG_INVALID))
        if (host.isEmpty()) return Result.failure(IllegalArgumentException(MSG_INVALID))
        val addrs = runCatching { resolve(host) }.getOrNull().orEmpty()
        if (addrs.isEmpty()) return Result.failure(IllegalArgumentException(MSG_UNRESOLVED))
        if (addrs.any(::isRestricted)) return Result.failure(IllegalArgumentException(MSG_PRIVATE))
        return Result.success(Unit)
    }

    companion object {
        const val ENV_ALLOW_PRIVATE = "DZHZ_SERVE_ALLOW_PRIVATE_WEBDAV"
        const val MSG_PRIVATE = "Serve 默认禁止连接回环、链路本地、私网或元数据地址；如确需使用，请由操作者设置 $ENV_ALLOW_PRIVATE 后重启"
        const val MSG_UNRESOLVED = "无法解析 WebDAV 服务器地址"
        const val MSG_INVALID = "WebDAV 服务器地址无效"

        fun allowPrivateFromEnvironment(): Boolean {
            val v = System.getProperty(ENV_ALLOW_PRIVATE) ?: System.getenv(ENV_ALLOW_PRIVATE)
            return v?.trim()?.lowercase() in setOf("1", "true", "yes")
        }

        internal fun isRestricted(a: InetAddress): Boolean {
            if (a.isAnyLocalAddress || a.isLoopbackAddress || a.isLinkLocalAddress ||
                a.isSiteLocalAddress || a.isMulticastAddress
            ) return true
            val b = a.address
            return when (a) {
                is Inet4Address -> {
                    val b0 = b[0].toInt() and 0xFF
                    val b1 = b[1].toInt() and 0xFF
                    b0 == 0 || (b0 == 100 && b1 in 64..127) || (b0 == 198 && b1 in 18..19) || b0 >= 240
                }
                is Inet6Address -> (b[0].toInt() and 0xFE) == 0xFC // fc00::/7 ULA
                else -> true
            }
        }
    }
}
