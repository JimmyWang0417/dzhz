package com.xjtu.toolbox.webvpn

import com.xjtu.toolbox.util.toHex

/** The gateway format is shared. Only AES-128-CFB (IV = protocol key) depends on the platform. */
class CampusWebVpnCodec(
    private val cfb: (key: ByteArray, input: ByteArray, decrypt: Boolean) -> ByteArray,
) : WebVpnCodec {
    internal companion object {
        fun protocolKey() = "wrdvpnisthebest!".encodeToByteArray()
        private val prefix = protocolKey().toHex()
        private const val gateway = WebVpnUrl.INSTITUTION
        private val address = Regex("""^(https?)://(\[[0-9a-f:.]+]|[^:/?#@\\\s]+)(?::([0-9]+))?([/?#].*)?$""", RegexOption.IGNORE_CASE)
        private val gatewayKind = Regex("""^(https?)(?:-([0-9]+))?$""", RegexOption.IGNORE_CASE)
        private fun validPort(port: String) = port.isEmpty() || port.toIntOrNull()?.let { it in 1..65535 } == true
        private fun validHost(host: String): Boolean {
            if (host.startsWith('[') && host.endsWith(']')) {
                return ':' in host && host.substring(1, host.lastIndex).all { it in "0123456789abcdef:." }
            }
            return host.isNotBlank() && host.none {
                it.isWhitespace() || it.isISOControl() || it in "/?#@\\:[]%"
            }
        }
    }

    override fun toVpnUrl(url: String): String {
        val trimmed = url.trim()
        val (rawScheme, rawHost, port, tail) = requireNotNull(address.matchEntire(trimmed)) { "网址格式无效" }.destructured
        val host = rawHost.lowercase()
        val scheme = rawScheme.lowercase()
        require(validHost(host) && validPort(port) && trimmed.none { it.isISOControl() || it == '\\' }) { "网址格式无效" }
        if (WebVpnUrl.isWebVpnUrl(trimmed)) return "$scheme://$gateway$tail"
        val encrypted = cfb(protocolKey(), host.encodeToByteArray(), false).toHex()
        val kind = if (port.isEmpty()) scheme else "$scheme-$port"
        return "https://$gateway/$kind/$prefix$encrypted/" + tail.removePrefix("/")
    }

    override fun fromVpnUrl(vpnUrl: String): String? {
        val trimmed = vpnUrl.trim()
        if (!WebVpnUrl.isWebVpnUrl(trimmed) || trimmed.any { it.isISOControl() || it == '\\' }) return null
        val authority = trimmed.substringAfter("://")
        if (!authority.startsWith("$gateway/", ignoreCase = true)) return null
        val parts = authority.substringAfter('/').split('/', limit = 3)
        val (kind, port) = gatewayKind.matchEntire(parts.first())?.destructured ?: return null
        if (!validPort(port)) return null
        val protocol = kind.lowercase()
        val hex = parts.getOrNull(1)?.takeIf { it.startsWith(prefix) }?.drop(prefix.length) ?: return null
        if (hex.isEmpty() || hex.length % 2 != 0 || hex.any { it !in "0123456789abcdefABCDEF" }) return null
        return try {
            val bytes = hex.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
            val domain = cfb(protocolKey(), bytes, true).decodeToString(throwOnInvalidSequence = true)
            if (!validHost(domain.lowercase())) return null
            // An explicit root slash is significant for exact destination allowlists.
            val suffix = parts.getOrNull(2)
            "$protocol://$domain" + (if (port.isEmpty()) "" else ":$port") +
                (if (suffix == null) "" else "/$suffix")
        } catch (_: Exception) {
            null
        }
    }
}
