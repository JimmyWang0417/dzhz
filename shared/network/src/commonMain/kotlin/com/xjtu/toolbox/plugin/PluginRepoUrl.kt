package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.serialization.Serializable

/** Release API protocol family used to discover releases from a repository or static manifest URL. */
@Serializable
enum class RepoApiProtocol {
    GITHUB_REST,
    GITEA_V1,
    GITEE_V5,
    GITLAB_V4,
    DIRECT_MANIFEST,
    AUTO,
}

@Serializable
enum class RepoForge(val displayName: String) {
    GITHUB("GitHub"),
    GITEE("Gitee"),
    GITCODE("GitCode"),
    GITLAB("GitLab"),
    CODEBERG("Codeberg"),
    FORGEJO_GITEA("Forgejo/Gitea"),
    CUSTOM_FORGE("Git"),
    DIRECT_MANIFEST("Manifest"),
}

@Serializable
data class RepoSubscriptionTarget(
    val forge: RepoForge,
    val host: String,
    val projectPath: String,
    val canonicalUrl: String,
    val protocol: RepoApiProtocol = RepoApiProtocol.AUTO,
) {
    /** User-facing source badge: uses platform name for known public hosts, or hostname for self-hosted/static URLs. */
    val displayBadge: String
        get() = when (forge) {
            RepoForge.CUSTOM_FORGE, RepoForge.DIRECT_MANIFEST -> host
            else -> forge.displayName
        }
}

/**
 * Protocol-driven HTTPS repository and release-manifest URL parser.
 *
 * Accepts any valid public HTTPS Git repository (including self-hosted GitLab, Forgejo, Gitea,
 * GitHub Enterprise, and nested subgroups) as well as direct `*.json` release manifest URLs.
 * Known public hosts act only as single-request protocol presets, never as an allowlist.
 * Pure-Kotlin SSRF checks block loopback, private, link-local, CGNAT, and internal hosts.
 */
object PluginRepoUrlParser {
    private const val HEX = "0123456789ABCDEF"
    private val SINGLE_LEVEL_STRIP_SEGMENTS = setOf("releases", "tree", "blob", "tags", "tag", "-")
    private val MULTI_LEVEL_STRIP_SEGMENTS = setOf("releases", "tree", "blob", "tags")
    private val BLOCKED_HOST_SUFFIXES = listOf(".localhost", ".local", ".internal", ".arpa")

    private data class KnownHostPreset(
        val forge: RepoForge,
        val protocol: RepoApiProtocol,
        val supportsSubgroups: Boolean = false,
    )

    // Presets skip extra probing requests for popular public services without restricting other hosts.
    private val KNOWN_HOST_PRESETS: Map<String, KnownHostPreset> = mapOf(
        "github.com" to KnownHostPreset(RepoForge.GITHUB, RepoApiProtocol.GITHUB_REST),
        "gitee.com" to KnownHostPreset(RepoForge.GITEE, RepoApiProtocol.GITEE_V5),
        "gitcode.com" to KnownHostPreset(RepoForge.GITCODE, RepoApiProtocol.GITEE_V5),
        "gitlab.com" to KnownHostPreset(RepoForge.GITLAB, RepoApiProtocol.GITLAB_V4, supportsSubgroups = true),
        "codeberg.org" to KnownHostPreset(RepoForge.CODEBERG, RepoApiProtocol.GITEA_V1),
        "gitea.com" to KnownHostPreset(RepoForge.FORGEJO_GITEA, RepoApiProtocol.GITEA_V1),
    )

    fun parseOrNull(raw: String): RepoSubscriptionTarget? = runCatching { parse(raw) }.getOrNull()

    fun parse(raw: String): RepoSubscriptionTarget {
        val trimmed = raw.trim()
        requireSafeRawUrl(trimmed)
        val (authority, rawPath) = splitHttpsAuthorityAndPath(trimmed)
        val host = parseAndValidatePublicHost(authority)
        val trimmedPath = rawPath.trim('/')
        if (trimmedPath.isEmpty()) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
        }
        val rawSegments = trimmedPath.split('/')
        validateRawPathSegments(rawSegments)

        val isDirectManifest = rawSegments.last().endsWith(".json", ignoreCase = true) &&
            (rawSegments.size != 2 || KNOWN_HOST_PRESETS[host] == null)
        if (isDirectManifest) {
            return buildDirectManifestTarget(host, rawSegments)
        }
        return buildRepositoryTarget(host, rawSegments)
    }

    fun isSafePublicHttpsUrl(rawUrl: String): Boolean =
        runCatching { requireSafePublicHttpsUrl(rawUrl) }.isSuccess

    /** Validates that [rawUrl] is a safe public HTTPS URL (implicit or explicit port 443, no userinfo/private hosts). */
    fun requireSafePublicHttpsUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim()
        requireSafeRawUrl(trimmed)
        val (authority, _) = splitHttpsAuthorityAndPath(trimmed)
        parseAndValidatePublicHost(authority)
        return trimmed
    }

    /** Resolves an HTTP `Location` header against [baseUrl] and validates the resulting public HTTPS URL. */
    fun resolveRedirectHttpsUrl(baseUrl: String, location: String): String {
        val safeBase = requireSafePublicHttpsUrl(baseUrl)
        val target = location.trim()
        requireSafeRawUrl(target)
        val resolved = when {
            "://" in target || hasSchemePrefixBeforeDelimiter(target) -> target
            target.startsWith("//") -> "https:$target"
            target.startsWith("/") -> extractHttpsOrigin(safeBase) + target
            else -> resolveRelativeRedirect(safeBase, target)
        }
        return requireSafePublicHttpsUrl(resolved)
    }

    private fun hasSchemePrefixBeforeDelimiter(url: String): Boolean {
        val colon = url.indexOf(':')
        if (colon < 0) return false
        val slash = url.indexOf('/')
        val query = url.indexOf('?')
        val hash = url.indexOf('#')
        val firstDelim = listOf(slash, query, hash).filter { it >= 0 }.minOrNull() ?: Int.MAX_VALUE
        return colon < firstDelim
    }

    private fun extractHttpsOrigin(httpsUrl: String): String {
        val (authority, _) = splitHttpsAuthorityAndPath(httpsUrl)
        return "https://$authority"
    }

    private fun resolveRelativeRedirect(baseUrl: String, relative: String): String {
        val (authority, rawPath) = splitHttpsAuthorityAndPath(baseUrl)
        val baseDir = rawPath.substringBeforeLast('/', missingDelimiterValue = "")
        val suffix = extractQueryAndFragment(relative)
        val relPath = relative.substringBefore('#').substringBefore('?')
        val combined = if (baseDir.isEmpty()) relPath else "$baseDir/$relPath"
        val normalized = normalizeRelativeSegments(combined)
        return "https://$authority/$normalized$suffix"
    }

    private fun extractQueryAndFragment(url: String): String {
        val query = url.indexOf('?')
        val hash = url.indexOf('#')
        val start = listOf(query, hash).filter { it >= 0 }.minOrNull() ?: return ""
        return url.substring(start)
    }

    private fun normalizeRelativeSegments(path: String): String {
        val stack = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> Unit
                ".." -> if (stack.isNotEmpty()) stack.removeLast()
                else -> stack.addLast(segment)
            }
        }
        return stack.joinToString("/")
    }

    /** Pure-Kotlin RFC 3986 UTF-8 byte percent-encoding (used for GitLab project paths). */
    fun percentEncodePath(path: String): String {
        val bytes = path.encodeToByteArray()
        val out = StringBuilder(bytes.size * 2)
        for (rawByte in bytes) {
            val b = rawByte.toInt() and 0xFF
            val isUnreserved = b in 'A'.code..'Z'.code ||
                b in 'a'.code..'z'.code ||
                b in '0'.code..'9'.code ||
                b == '-'.code || b == '.'.code || b == '_'.code || b == '~'.code
            if (isUnreserved) {
                out.append(b.toChar())
            } else {
                out.append('%')
                out.append(HEX[b ushr 4])
                out.append(HEX[b and 0x0F])
            }
        }
        return out.toString()
    }

    private fun requireSafeRawUrl(trimmed: String) {
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlEmpty)
        }
        if (trimmed.any { it <= ' ' || it == '\u007f' || it == '\\' }) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalid)
        }
    }

    private fun splitHttpsAuthorityAndPath(trimmed: String): Pair<String, String> {
        val schemeSep = trimmed.indexOf("://")
        if (schemeSep <= 0 || trimmed.substring(0, schemeSep).lowercase() != "https") {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlHttpsRequired)
        }
        val withoutQueryOrFragment = trimmed.substring(schemeSep + 3).substringBefore('#').substringBefore('?')
        val slashIndex = withoutQueryOrFragment.indexOf('/')
        val authority = if (slashIndex >= 0) withoutQueryOrFragment.substring(0, slashIndex) else withoutQueryOrFragment
        val rawPath = if (slashIndex >= 0) withoutQueryOrFragment.substring(slashIndex + 1) else ""
        if (authority.isEmpty()) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalid)
        }
        if ('@' in authority) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlUserinfoForbidden)
        }
        if ('[' in authority || ']' in authority) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlUnsupportedHost(authority))
        }
        return authority to rawPath
    }

    private fun buildDirectManifestTarget(host: String, rawSegments: List<String>): RepoSubscriptionTarget {
        for (segment in rawSegments) {
            if (!isSafeSegment(segment)) {
                throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
            }
        }
        val path = rawSegments.joinToString("/")
        return RepoSubscriptionTarget(
            forge = RepoForge.DIRECT_MANIFEST,
            host = host,
            projectPath = path,
            canonicalUrl = "https://$host/$path",
            protocol = RepoApiProtocol.DIRECT_MANIFEST,
        )
    }

    private fun buildRepositoryTarget(host: String, rawSegments: List<String>): RepoSubscriptionTarget {
        val preset = KNOWN_HOST_PRESETS[host]
        val forge = preset?.forge ?: RepoForge.CUSTOM_FORGE
        val protocol = preset?.protocol ?: RepoApiProtocol.AUTO
        val supportsSubgroups = preset?.supportsSubgroups ?: true
        val sliced = sliceProjectSegments(supportsSubgroups, rawSegments)
        if (sliced.size < 2) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
        }
        val projectPath = normalizeProjectSegments(sliced).joinToString("/")
        return RepoSubscriptionTarget(
            forge = forge,
            host = host,
            projectPath = projectPath,
            canonicalUrl = "https://$host/$projectPath",
            protocol = protocol,
        )
    }

    private fun parseAndValidatePublicHost(authority: String): String {
        val hostPart = extractHttpsHost(authority)
        if (!isValidPublicHostname(hostPart)) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlUnsupportedHost(authority))
        }
        return hostPart
    }

    private fun extractHttpsHost(authority: String): String {
        val colon = authority.indexOf(':')
        if (colon < 0) return authority.lowercase()
        val hostPart = authority.substring(0, colon).lowercase()
        val portPart = authority.substring(colon + 1)
        if (hostPart.isEmpty() || portPart != "443") {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlUnsupportedHost(authority))
        }
        return hostPart
    }

    private fun isValidPublicHostname(host: String): Boolean {
        if (host.isEmpty() || '.' !in host || host.startsWith('.') || host.endsWith('.')) return false
        if (host == "localhost" || BLOCKED_HOST_SUFFIXES.any(host::endsWith)) return false
        val labels = host.split('.')
        if (labels.any { !isValidDnsLabel(it) }) return false
        if (looksNumericHost(labels)) {
            val ipv4 = parseCanonicalIpv4Octets(labels) ?: return false
            return !isBlockedIpv4(ipv4)
        }
        return true
    }

    private fun looksNumericHost(labels: List<String>): Boolean =
        labels.last().first() in '0'..'9' || labels.all(::isNumericOrHexLiteral)

    private fun isNumericOrHexLiteral(label: String): Boolean =
        label.all { it in '0'..'9' } || isHexLiteral(label)

    private fun isHexLiteral(label: String): Boolean =
        label.length > 2 &&
            label.startsWith("0x") &&
            label.substring(2).all { it in '0'..'9' || it in 'a'..'f' }

    private fun isValidDnsLabel(label: String): Boolean =
        label.isNotEmpty() &&
            !label.startsWith('-') &&
            !label.endsWith('-') &&
            label.all { it in 'a'..'z' || it in '0'..'9' || it == '-' }

    private fun parseCanonicalIpv4Octets(labels: List<String>): IntArray? {
        if (labels.size != 4) return null
        val octets = IntArray(4)
        for (i in 0..3) {
            val part = labels[i]
            if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
            if (part.length > 1 && part[0] == '0') return null
            val value = part.toIntOrNull() ?: return null
            if (value !in 0..255) return null
            octets[i] = value
        }
        return octets
    }

    /** Network-order bytes from the platform resolver. Reject unknown families and special-use ranges. */
    fun isPublicAddress(bytes: ByteArray): Boolean {
        fun octet(i: Int) = bytes[i].toInt() and 0xff
        fun publicV4(offset: Int) = !isBlockedIpv4(IntArray(4) { octet(offset + it) })
        if (bytes.size == 4) return publicV4(0)
        if (bytes.size != 16) return false
        // The well-known NAT64 prefix and IPv4-mapped addresses carry the IPv4 endpoint.
        val mapped = (0..9).all { octet(it) == 0 } && octet(10) == 255 && octet(11) == 255
        val nat64 = octet(0) == 0 && octet(1) == 0x64 && octet(2) == 0xff && octet(3) == 0x9b &&
            (4..11).all { octet(it) == 0 }
        if (mapped || nat64) return publicV4(12)

        // Only global unicast 2000::/3, excluding protocol assignments, documentation and 6to4.
        val first = (octet(0) shl 8) or octet(1)
        val second = (octet(2) shl 8) or octet(3)
        if (first !in 0x2000..0x3fff || first == 0x2002) return false
        if (first == 0x2001 && (second <= 0x01ff || second == 0x0db8)) return false
        return first != 0x3fff || second >= 0x1000
    }

    private fun isBlockedIpv4(octets: IntArray): Boolean {
        val a = octets[0]
        val b = octets[1]
        val c = octets[2]
        return a == 0 ||
            a == 10 ||
            a == 127 ||
            a >= 224 ||
            isSharedOrPrivateIpv4(a, b, c)
    }

    private fun isSharedOrPrivateIpv4(a: Int, b: Int, c: Int): Boolean =
        isPrivateOrLinkLocalIpv4(a, b) || isReservedRangeIpv4(a, b, c)

    private fun isPrivateOrLinkLocalIpv4(a: Int, b: Int): Boolean =
        (a == 100 && b in 64..127) ||
            (a == 169 && b == 254) ||
            (a == 172 && b in 16..31) ||
            (a == 192 && b == 168)

    private fun isReservedRangeIpv4(a: Int, b: Int, c: Int): Boolean =
        (a == 192 && b == 0 && (c == 0 || c == 2)) ||
            (a == 192 && b == 88 && c == 99) ||
            (a == 198 && b in 18..19) ||
            (a == 198 && b == 51 && c == 100) ||
            (a == 203 && b == 0 && c == 113)

    private fun validateRawPathSegments(rawSegments: List<String>) {
        for (segment in rawSegments) {
            if (segment.isEmpty() || segment == "." || segment == "..") {
                throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
            }
            val lower = segment.lowercase()
            if (lower.contains("%2e") || lower.contains("%2f") || lower.contains("%5c")) {
                throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
            }
        }
    }

    private fun sliceProjectSegments(supportsSubgroups: Boolean, rawSegments: List<String>): List<String> {
        if (supportsSubgroups) {
            return sliceMultiLevelSegments(rawSegments)
        }
        if (rawSegments.size < 2) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
        }
        if (rawSegments.size > 2 && rawSegments[2].lowercase() !in SINGLE_LEVEL_STRIP_SEGMENTS) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
        }
        return rawSegments.subList(0, 2)
    }

    private fun sliceMultiLevelSegments(rawSegments: List<String>): List<String> {
        val dashIndex = rawSegments.indexOf("-")
        if (dashIndex in 0..1) {
            throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
        }
        if (dashIndex >= 2) {
            return rawSegments.subList(0, dashIndex)
        }
        val suffixIndex = rawSegments.indexOfFirst { it.lowercase() in MULTI_LEVEL_STRIP_SEGMENTS }
        return if (suffixIndex >= 2) rawSegments.subList(0, suffixIndex) else rawSegments
    }

    private fun normalizeProjectSegments(sliced: List<String>): List<String> {
        val normalized = sliced.toMutableList()
        val last = normalized.last()
        if (last.endsWith(".git", ignoreCase = true)) {
            val stripped = last.dropLast(4)
            if (stripped.isEmpty() || stripped == "." || stripped == "..") {
                throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
            }
            normalized[normalized.lastIndex] = stripped
        }
        for (segment in normalized) {
            if (!isSafeSegment(segment)) {
                throw IllegalArgumentException(NetworkStrings.current.repoUrlInvalidPath)
            }
        }
        return normalized
    }

    private fun isSafeSegment(segment: String): Boolean {
        if (segment.isEmpty() || segment == "." || segment == "..") return false
        return segment.all {
            it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '_' || it == '-'
        }
    }
}
