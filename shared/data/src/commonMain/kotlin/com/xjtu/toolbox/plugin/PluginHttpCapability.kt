package com.xjtu.toolbox.plugin

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Normalized HTTPS request passed to a host-supplied HTTP transport delegate. */
data class PluginHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val maxResponseBytes: Int = PluginHttpCapability.MAX_TEXT_RESPONSE_BYTES,
    val followRedirects: Boolean = false,
)

/** Raw HTTP response returned by a host-supplied HTTP transport delegate. */
data class PluginHttpResponse(
    val status: Int,
    val headers: Map<String, String> = emptyMap(),
    val bodyBytes: ByteArray = ByteArray(0),
    val mimeType: String = "",
)

/**
 * Pure-`commonMain` validation and execution guard for `cap.http`, `cap.bg_download`, and
 * `cap.http_wifi_bind`.
 *
 * Delegates actual socket I/O to a platform transport lambda so `:shared:data` stays compatible
 * across JVM, Android, iOS, Desktop, HarmonyOS, and Web without introducing Ktor/OkHttp in
 * `commonMain`.
 */
object PluginHttpCapability {
    const val MAX_TEXT_RESPONSE_BYTES: Int = 2 * 1024 * 1024
    const val MAX_BLOB_RESPONSE_BYTES: Int = 16 * 1024 * 1024
    const val MAX_HEADER_COUNT: Int = 32
    private const val MAX_DNS_HOST_LENGTH: Int = 253

    val ALLOWED_METHODS: Set<String> = setOf("GET", "POST", "PUT", "DELETE", "PATCH", "HEAD")
    internal val BODYLESS_METHODS: Set<String> = setOf("GET", "HEAD")
    val FORBIDDEN_HEADERS: Set<String> = setOf(
        "cookie",
        "host",
        "content-length",
        "transfer-encoding",
    )
    internal val CAS_SITE_FORBIDDEN_HEADERS: Set<String> = FORBIDDEN_HEADERS + setOf(
        "authorization",
        "origin",
        "referer",
    )

    private val BLOCKED_HOST_SUFFIXES = listOf(".localhost", ".local", ".internal", ".arpa")
    private val RANGE_PATTERN = Regex("^bytes=(\\d*)-(\\d*)$")
    private val SCHEME_PATTERN = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

    /** Parsed minimal HTTPS URL metadata (pure Kotlin, no `java.net.*`). */
    internal data class ParsedHttpsUrl(val host: String, val normalizedUrl: String)

    private fun isHexLiteral(label: String): Boolean =
        label.length > 2 &&
            label.startsWith("0x") &&
            label.substring(2).all { it in '0'..'9' || it in 'a'..'f' }

    private fun isNumericOrHexLiteral(label: String): Boolean =
        label.all { it in '0'..'9' } || isHexLiteral(label)

    /** Returns true only for non-numeric, non-reserved DNS hostnames (rejects raw IPv4, hex/octal/shorthand IP, IPv6, localhost). */
    internal fun isAllowedDomainHostname(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase()
        if (host.isEmpty() || host.length > MAX_DNS_HOST_LENGTH) return false
        if (!DOMAIN_PATTERN.matches(host)) return false
        if (host == "localhost" || BLOCKED_HOST_SUFFIXES.any(host::endsWith)) return false
        val labels = host.split('.')
        if (labels.last().first() in '0'..'9' || labels.all(::isNumericOrHexLiteral)) return false
        return true
    }

    /** Validates every allowlist pattern in [domains]; returns an error reason or `null` if valid. */
    fun validateHttpDomains(domains: Set<String>): String? {
        for (raw in domains) {
            val pattern = raw.trim().lowercase()
            if (pattern.isEmpty()) return "empty_domain"
            val hostPart = if (pattern.startsWith("*.")) pattern.removePrefix("*.") else pattern
            if (!isAllowedDomainHostname(hostPart)) {
                return "invalid_domain:$raw"
            }
        }
        return null
    }

    /** Returns true if [host] matches an exact domain or `*.example.com` entry in [allowedDomains]. */
    fun isHostAllowed(host: String, allowedDomains: Set<String>): Boolean {
        val h = host.trim().lowercase()
        if (!isAllowedDomainHostname(h)) return false
        for (raw in allowedDomains) {
            val pattern = raw.trim().lowercase()
            if (pattern.startsWith("*.")) {
                val suffix = pattern.removePrefix("*.")
                if (isAllowedDomainHostname(suffix) &&
                    h.endsWith(".$suffix") &&
                    h.length > suffix.length + 1
                ) {
                    return true
                }
            } else if (isAllowedDomainHostname(pattern) && h == pattern) {
                return true
            }
        }
        return false
    }

    /** Parses an `https://` URL with no userinfo, control chars, or backslashes. */
    internal fun parseHttpsUrl(rawUrl: String): ParsedHttpsUrl? {
        val url = rawUrl.trim()
        if (url.length <= 8 || hasUnsafeUrlChars(url)) return null
        if (!url.substring(0, 8).equals("https://", ignoreCase = true)) return null
        val rest = url.substring(8)
        val authorityEnd = rest.indexOfFirst { it == '/' || it == '?' || it == '#' }
            .let { if (it < 0) rest.length else it }
        val authority = rest.substring(0, authorityEnd)
        val host = parseAuthorityHost(authority) ?: return null
        return ParsedHttpsUrl(host = host, normalizedUrl = "https://$authority${rest.substring(authorityEnd)}")
    }

    private fun hasUnsafeUrlChars(url: String): Boolean =
        url.any { it.isISOControl() || it.isWhitespace() || it == '\\' }

    private fun parseAuthorityHost(authority: String): String? {
        if (authority.isEmpty() || authority.length > MAX_DNS_HOST_LENGTH + 6 || authority.any { it in "@%[]" }) {
            return null
        }
        val colon = authority.indexOf(':')
        val host = if (colon >= 0) {
            if (!isValidPortSuffix(authority, colon)) return null
            authority.substring(0, colon).lowercase()
        } else {
            authority.lowercase()
        }
        if (host.isEmpty() || host.length > MAX_DNS_HOST_LENGTH) return null
        return host.takeIf(::isAllowedDomainHostname)
    }

    private fun isValidPortSuffix(authority: String, colon: Int): Boolean {
        if (authority.indexOf(':', colon + 1) >= 0) return false
        val portStr = authority.substring(colon + 1)
        if (portStr.isEmpty() || portStr.any { !it.isDigit() }) return false
        val port = portStr.toIntOrNull() ?: return false
        return port in 1..65535
    }

    private sealed class PreparedHttpRequest {
        data class Ready(val request: PluginHttpRequest, val limit: Int) : PreparedHttpRequest()
        data class Rejected(val reason: String) : PreparedHttpRequest()
    }

    /** Validates and executes an HTTPS request, returning a protocol JSON envelope string. */
    suspend fun execute(
        pluginId: String,
        allowedDomains: Set<String>,
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        responseToBlob: Boolean,
        fileName: String,
        blobCache: PluginBlobCache,
        transport: suspend (PluginHttpRequest) -> PluginHttpResponse,
        storeBlob: (data: ByteArray, mimeType: String, name: String) -> BlobStat? =
            { data, mimeType, name -> blobCache.put(pluginId, data, mimeType = mimeType, name = name) },
    ): String {
        val ready = when (val prepared = prepareRequest(allowedDomains, method, url, headers, body, responseToBlob, fileName)) {
            is PreparedHttpRequest.Rejected -> return errorJson(prepared.reason)
            is PreparedHttpRequest.Ready -> prepared
        }
        val response = invokeTransport(ready.request, transport) ?: return errorJson("network_error")
        if (isDisallowedResponseRedirect(response, allowedDomains)) return errorJson("redirect_not_allowed")
        if (response.bodyBytes.size > ready.limit) return errorJson("response_too_large")
        return formatResponse(response, responseToBlob, fileName, storeBlob)
    }

    private fun prepareRequest(
        allowedDomains: Set<String>,
        method: String,
        url: String,
        headers: Map<String, String>,
        body: String?,
        responseToBlob: Boolean,
        fileName: String,
    ): PreparedHttpRequest {
        val parsed = parseHttpsUrl(url) ?: return PreparedHttpRequest.Rejected("bad_url")
        if (!isHostAllowed(parsed.host, allowedDomains)) return PreparedHttpRequest.Rejected("domain_not_allowed")
        val methodUpper = method.trim().uppercase()
        if (methodUpper !in ALLOWED_METHODS) return PreparedHttpRequest.Rejected("bad_method")
        if (body != null && methodUpper in BODYLESS_METHODS) return PreparedHttpRequest.Rejected("bad_request")
        if (responseToBlob && !PluginBlobCache.isValidMetadata("application/octet-stream", fileName)) {
            return PreparedHttpRequest.Rejected("invalid_arguments")
        }
        val normalizedHeaders = validateHeaders(headers) ?: return PreparedHttpRequest.Rejected("bad_headers")
        val limit = if (responseToBlob) MAX_BLOB_RESPONSE_BYTES else MAX_TEXT_RESPONSE_BYTES
        val request = PluginHttpRequest(
            method = methodUpper,
            url = parsed.normalizedUrl,
            headers = normalizedHeaders,
            body = body,
            maxResponseBytes = limit,
            followRedirects = false,
        )
        return PreparedHttpRequest.Ready(request, limit)
    }

    private suspend fun invokeTransport(
        request: PluginHttpRequest,
        transport: suspend (PluginHttpRequest) -> PluginHttpResponse,
    ): PluginHttpResponse? = try {
        transport(request)
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private fun isDisallowedResponseRedirect(
        response: PluginHttpResponse,
        allowedDomains: Set<String>,
    ): Boolean {
        if (response.status !in 300..399) return false
        val location = headerValueIgnoreCase(response.headers, "location")?.trim()
        return !location.isNullOrEmpty() && isDisallowedRedirect(location, allowedDomains)
    }

    private fun formatResponse(
        response: PluginHttpResponse,
        responseToBlob: Boolean,
        fileName: String,
        storeBlob: (data: ByteArray, mimeType: String, name: String) -> BlobStat?,
    ): String {
        val responseHeadersJson = buildJsonObject {
            for ((k, v) in response.headers) {
                put(k, v)
            }
        }
        return if (responseToBlob) {
            formatBlobResponse(response, responseHeadersJson, fileName, storeBlob)
        } else {
            buildJsonObject {
                put("ok", true)
                put("status", response.status)
                put("headers", responseHeadersJson)
                put("body", response.bodyBytes.decodeToString())
            }.toString()
        }
    }

    private fun formatBlobResponse(
        response: PluginHttpResponse,
        responseHeadersJson: kotlinx.serialization.json.JsonObject,
        fileName: String,
        storeBlob: (data: ByteArray, mimeType: String, name: String) -> BlobStat?,
    ): String {
        val rawMime = resolveMimeType(response)
        val mime = if (PluginBlobCache.isValidMetadata(rawMime, "")) rawMime else "application/octet-stream"
        val stat = try {
            storeBlob(response.bodyBytes, mime, fileName) ?: return errorJson("plugin_retired")
        } catch (_: IllegalArgumentException) {
            return errorJson("quota_exceeded")
        }
        return buildJsonObject {
            put("ok", true)
            put("status", response.status)
            put("headers", responseHeadersJson)
            put("blobId", stat.blobId)
            put("size", stat.size)
            put("mimeType", stat.mimeType)
        }.toString()
    }

    private fun resolveMimeType(response: PluginHttpResponse): String =
        response.mimeType.ifBlank {
            headerValueIgnoreCase(response.headers, "content-type")
                ?.substringBefore(';')
                ?.trim()
                .orEmpty()
                .ifBlank { "application/octet-stream" }
        }

    private fun headerValueIgnoreCase(headers: Map<String, String>, name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value

    internal fun validateRequestHeaders(
        headers: Map<String, String>,
        forbiddenHeaders: Set<String> = FORBIDDEN_HEADERS,
    ): Map<String, String>? {
        if (headers.size > MAX_HEADER_COUNT) return null
        val out = LinkedHashMap<String, String>(headers.size)
        for ((rawName, rawValue) in headers) {
            val name = rawName.trim()
            if (!isValidHeaderEntry(name, rawValue, forbiddenHeaders)) return null
            out[name] = rawValue
        }
        return out
    }

    private fun validateHeaders(headers: Map<String, String>): Map<String, String>? =
        validateRequestHeaders(headers, FORBIDDEN_HEADERS)

    private fun isValidHeaderEntry(
        name: String,
        rawValue: String,
        forbiddenHeaders: Set<String>,
    ): Boolean {
        if (name.isEmpty()) return false
        if (name.any { it.isISOControl() || it.isWhitespace() || it == ':' }) return false
        if (rawValue.any { it == '\r' || it == '\n' || it == '\u0000' }) return false
        val lower = name.lowercase()
        if (lower in forbiddenHeaders || lower.startsWith("proxy-")) return false
        return lower != "range" || isValidRangeHeader(rawValue.trim())
    }

    private fun isValidRangeHeader(value: String): Boolean {
        val match = RANGE_PATTERN.matchEntire(value) ?: return false
        val startStr = match.groupValues[1]
        val endStr = match.groupValues[2]
        if (startStr.isEmpty() && endStr.isEmpty()) return false
        val start = startStr.takeIf { it.isNotEmpty() }?.toLongOrNull()
        val end = endStr.takeIf { it.isNotEmpty() }?.toLongOrNull()
        if (startStr.isNotEmpty() && start == null) return false
        if (endStr.isNotEmpty() && end == null) return false
        if (start != null && end != null && start > end) return false
        return true
    }

    private fun isDisallowedRedirect(location: String, allowedDomains: Set<String>): Boolean {
        if (location.startsWith("//")) {
            val target = parseHttpsUrl("https:$location") ?: return true
            return !isHostAllowed(target.host, allowedDomains)
        }
        if (SCHEME_PATTERN.containsMatchIn(location)) {
            val target = parseHttpsUrl(location) ?: return true
            return !isHostAllowed(target.host, allowedDomains)
        }
        return false
    }

    private fun errorJson(reason: String): String = buildJsonObject {
        put("ok", false)
        put("error", reason)
    }.toString()
}
