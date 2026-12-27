package com.xjtu.toolbox.core.net.webdav

import com.xjtu.toolbox.network.l10n.NetworkStrings
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.encodeURLPathPart
import io.ktor.http.takeFrom

/** WebDAV 传输层安全策略。 */
enum class UrlTransportPolicy {
    HTTPS,
    LOCAL_HTTP,
    INSECURE_PUBLIC_HTTP,
}

/** 经校验与标准化后的 WebDAV 基础地址。 */
data class ValidatedWebDavUrl(
    val baseUrl: String,
    val host: String,
    val policy: UrlTransportPolicy,
)

/** 纯 Kotlin WebDAV URL 与路径安全策略（兼容 Android/JVM/WasmJs/iOS/鸿蒙）。 */
object WebDavUrlPolicy {
    const val DEFAULT_FILE_NAME: String = "dzhz-archive.zip"

    /** 判断主机名或 IP 字面量是否为本机、链路本地或私网地址。 */
    fun isLocalOrPrivateHost(host: String): Boolean {
        if (host.isEmpty() || hasUnsafeHostChar(host)) return false
        val bracketed = host.startsWith('[') && host.endsWith(']')
        if (!bracketed && ('[' in host || ']' in host)) return false
        val raw = if (bracketed) host.substring(1, host.length - 1) else host
        if (raw.isEmpty()) return false
        val normalized = stripTrailingDot(raw, allow = !bracketed && ':' !in raw).lowercase()
        if (normalized.isEmpty()) return false
        if (':' in normalized) return isLocalOrPrivateIpv6(normalized)
        if (bracketed) return false
        parseIpv4(normalized)?.let { return isLocalOrPrivateIpv4(it) }
        return isLocalDomain(normalized)
    }

    /** 校验并标准化 WebDAV 服务器根地址。 */
    fun validateServerUrl(raw: String): Result<ValidatedWebDavUrl> {
        val trimmed = raw.trim()
        precheckServerUrl(trimmed)?.let { return fail(it) }
        val parsed = runCatching { URLBuilder().takeFrom(trimmed).build() }
            .getOrElse { return fail(NetworkStrings.current.webdavUrlPolicyAddressFormatInvalid) }
        checkParsedUrl(
            parsed.protocol, parsed.user, parsed.password,
            parsed.encodedQuery, parsed.encodedFragment, parsed.host, parsed.port,
        )?.let { return fail(it) }
        return Result.success(buildValidatedUrl(parsed.protocol, parsed.host, parsed.specifiedPort, parsed.encodedPath))
    }

    private fun precheckServerUrl(trimmed: String): String? {
        if (trimmed.isEmpty()) return NetworkStrings.current.webdavUrlPolicyInputRequired
        if (trimmed.any { it.isISOControl() || it == '\\' || it.isWhitespace() }) return NetworkStrings.current.webdavUrlPolicyAddressContainsInvalidChars
        if ('?' in trimmed || '#' in trimmed) return NetworkStrings.current.webdavUrlPolicyNoQueryOrFragment
        val schemeEnd = trimmed.indexOf("://")
        if (schemeEnd <= 0) return NetworkStrings.current.webdavUrlPolicyMustStartWithHttp
        val scheme = trimmed.substring(0, schemeEnd).lowercase()
        if (scheme != "http" && scheme != "https") return NetworkStrings.current.webdavUrlPolicyOnlyHttpHttpsSupported
        val afterScheme = trimmed.substring(schemeEnd + 3)
        val pathStart = afterScheme.indexOf('/')
        val authority = if (pathStart == -1) afterScheme else afterScheme.substring(0, pathStart)
        return validateAuthority(authority)
    }

    private fun buildValidatedUrl(
        protocol: URLProtocol,
        rawHost: String,
        specifiedPort: Int,
        encodedPath: String,
    ): ValidatedWebDavUrl {
        val host = stripTrailingDot(rawHost.removePrefix("[").removeSuffix("]"), allow = ':' !in rawHost).lowercase()
        val displayHost = if (':' in host) "[$host]" else host
        val portPart = if (specifiedPort != 0 && specifiedPort != protocol.defaultPort) ":$specifiedPort" else ""
        val baseUrl = "${protocol.name}://$displayHost$portPart${encodedPath.trimEnd('/')}"
        val policy = when {
            protocol == URLProtocol.HTTPS -> UrlTransportPolicy.HTTPS
            isLocalOrPrivateHost(rawHost) -> UrlTransportPolicy.LOCAL_HTTP
            else -> UrlTransportPolicy.INSECURE_PUBLIC_HTTP
        }
        return ValidatedWebDavUrl(baseUrl = baseUrl, host = host, policy = policy)
    }

    /** 规范化远端目录路径；允许为空串（根目录），拒绝路径穿越段。 */
    fun normalizeRemoteDir(raw: String): Result<String> {
        if (hasControlOrBackslash(raw)) return fail(NetworkStrings.current.webdavUrlPolicyRemoteDirContainsInvalidChars)
        val trimmed = raw.trim().trim('/')
        if (trimmed.isEmpty()) return Result.success("")
        val segments = trimmed.split('/')
        segments.forEach { validateDirSegment(it)?.let { msg -> return fail(msg) } }
        return Result.success(segments.joinToString("/"))
    }

    /** 校验单段安全备份文件名。 */
    fun normalizeFileName(raw: String = DEFAULT_FILE_NAME): Result<String> {
        if (hasControlOrBackslash(raw) || '/' in raw) return fail(NetworkStrings.current.webdavUrlPolicyFilenameContainsPathSepOrControl)
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return fail(NetworkStrings.current.webdavUrlPolicyFilenameInvalid)
        return Result.success(trimmed)
    }

    /** 构造集合目录 URL（以 `/` 结尾，逐段 URL 编码）。 */
    fun buildDirUrl(base: ValidatedWebDavUrl, remoteDir: String): String {
        val dir = normalizeRemoteDir(remoteDir).getOrThrow()
        return buildDirUrlFromSegments(base, if (dir.isEmpty()) emptyList() else dir.split('/'))
    }

    /** 按分段构造集合目录 URL（保留段内空格，逐段编码）。 */
    fun buildDirUrlFromSegments(base: ValidatedWebDavUrl, segments: List<String>): String {
        val root = base.baseUrl.trimEnd('/')
        if (segments.isEmpty()) return "$root/"
        segments.forEach { validateDirSegment(it)?.let { msg -> throw IllegalArgumentException(msg) } }
        return "$root/" + segments.joinToString("/") { it.encodeURLPathPart() } + "/"
    }

    /** 构造备份文件 URL（目录段与文件名逐段编码）。 */
    fun buildFileUrl(base: ValidatedWebDavUrl, remoteDir: String, fileName: String): String =
        buildDirUrl(base, remoteDir) + normalizeFileName(fileName).getOrThrow().encodeURLPathPart()

    private fun validateDirSegment(segment: String): String? = when {
        hasControlOrBackslash(segment) || '/' in segment -> NetworkStrings.current.webdavUrlPolicyRemoteDirContainsInvalidChars
        segment.isBlank() -> NetworkStrings.current.webdavUrlPolicyRemoteDirEmptySegment
        segment == "." || segment == ".." -> NetworkStrings.current.webdavUrlPolicyRemoteDirDotDot
        else -> null
    }

    private fun fail(message: String): Result<Nothing> = Result.failure(IllegalArgumentException(message))

    private fun hasControlOrBackslash(text: String): Boolean = text.any { it.isISOControl() || it == '\\' }

    private fun hasUnsafeHostChar(host: String): Boolean =
        host.any { it <= ' ' || it == '\u007f' || it.isISOControl() || it.code >= 0x80 || it == '%' }

    private fun stripTrailingDot(host: String, allow: Boolean): String =
        if (allow && host.endsWith('.')) host.substring(0, host.length - 1) else host

    private fun checkParsedUrl(
        protocol: URLProtocol,
        user: String?,
        password: String?,
        query: String,
        fragment: String,
        host: String,
        port: Int,
    ): String? = when {
        protocol != URLProtocol.HTTPS && protocol != URLProtocol.HTTP -> NetworkStrings.current.webdavUrlPolicyOnlyHttpHttpsSupported
        user != null || password != null -> NetworkStrings.current.webdavUrlPolicyNoUserPassInAddress
        query.isNotEmpty() || fragment.isNotEmpty() -> NetworkStrings.current.webdavUrlPolicyNoQueryOrFragment
        host.isBlank() || hasControlOrBackslash(host) -> NetworkStrings.current.webdavUrlPolicyMissingValidHostname
        port !in 1..65535 -> NetworkStrings.current.webdavUrlPolicyPortInvalid
        else -> null
    }

    private fun validateAuthority(authority: String): String? {
        if (authority.isEmpty()) return NetworkStrings.current.webdavUrlPolicyMissingHostname
        if ('@' in authority) return NetworkStrings.current.webdavUrlPolicyNoUserPassInAddress
        val portText = if (authority.startsWith('[')) {
            val close = authority.indexOf(']')
            if (close <= 1) return NetworkStrings.current.webdavUrlPolicyIpv6FormatInvalid
            val rest = authority.substring(close + 1)
            when {
                rest.isEmpty() -> null
                rest.startsWith(':') -> rest.substring(1)
                else -> return NetworkStrings.current.webdavUrlPolicyPortFormatInvalid
            }
        } else {
            val colon = authority.indexOf(':')
            when {
                colon == -1 -> null
                authority.indexOf(':', colon + 1) != -1 -> return NetworkStrings.current.webdavUrlPolicyIpv6MustBeBracketed
                else -> authority.substring(colon + 1)
            }
        } ?: return null
        val port = portText.toIntOrNull()
        return if (portText.isEmpty() || !portText.all { it in '0'..'9' } || port == null || port !in 1..65535) {
            NetworkStrings.current.webdavUrlPolicyPortInvalid
        } else {
            null
        }
    }

    private fun isLocalDomain(host: String): Boolean =
        host == "localhost" ||
            (host.endsWith(".localhost") || host.endsWith(".local")) && host.split('.').all { it.isNotEmpty() }

    private fun isLocalOrPrivateIpv4(o: IntArray): Boolean =
        o[0] == 0 || o[0] == 10 || o[0] == 127 ||
            o[0] == 169 && o[1] == 254 ||
            o[0] == 172 && o[1] in 16..31 ||
            o[0] == 192 && o[1] == 168 ||
            o[0] == 100 && o[1] in 64..127

    private fun isLocalOrPrivateIpv6(text: String): Boolean {
        val g = parseIpv6(text) ?: return false
        if ((0..6).all { g[it] == 0 } && g[7] == 1) return true
        if (g[0] and 0xFE00 == 0xFC00 || g[0] and 0xFFC0 == 0xFE80) return true
        if (!(0..4).all { g[it] == 0 } || g[5] != 0xFFFF) return false
        return isLocalOrPrivateIpv4(intArrayOf(g[6] ushr 8, g[6] and 0xFF, g[7] ushr 8, g[7] and 0xFF))
    }

    private fun parseIpv4(text: String): IntArray? {
        val parts = text.split('.')
        if (parts.size != 4) return null
        val octets = IntArray(4)
        for (i in 0..3) {
            val part = parts[i]
            if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            octets[i] = part.toIntOrNull()?.takeIf { it in 0..255 } ?: return null
        }
        return octets
    }

    private fun parseIpv6(text: String): IntArray? {
        val dc = text.indexOf("::")
        if (dc == -1) return parseIpv6Side(text, true)?.takeIf { it.size == 8 }?.toIntArray()
        if (text.indexOf("::", dc + 2) != -1) return null
        val left = parseIpv6Side(text.substring(0, dc), false) ?: return null
        val right = parseIpv6Side(text.substring(dc + 2), true) ?: return null
        val missing = 8 - left.size - right.size
        if (missing < 1) return null
        return IntArray(8).also { out ->
            left.forEachIndexed { i, v -> out[i] = v }
            right.forEachIndexed { i, v -> out[left.size + missing + i] = v }
        }
    }

    private fun parseIpv6Side(side: String, allowIpv4Tail: Boolean): List<Int>? {
        if (side.isEmpty()) return emptyList()
        val parts = side.split(':')
        val groups = mutableListOf<Int>()
        for (i in parts.indices) {
            val part = parts[i]
            if (part.isEmpty()) return null
            if ('.' in part) {
                if (!allowIpv4Tail || i != parts.lastIndex) return null
                val o = parseIpv4(part) ?: return null
                groups.add((o[0] shl 8) or o[1])
                groups.add((o[2] shl 8) or o[3])
            } else {
                if (part.length > 4 || !part.all { it in '0'..'9' || it in 'a'..'f' }) return null
                groups.add(part.toInt(16))
            }
        }
        return groups
    }
}
