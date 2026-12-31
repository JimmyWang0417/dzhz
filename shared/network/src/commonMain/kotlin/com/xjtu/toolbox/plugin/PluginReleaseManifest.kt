package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

/** 纯 Kotlin SemVer 2.0.0 解析与比较器（匹配 CONTRIBUTING.md §1.4）。 */
object PluginSemVer {
    data class Version(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val prerelease: List<String> = emptyList(),
    ) : Comparable<Version> {
        val isPrerelease: Boolean get() = prerelease.isNotEmpty()

        override fun compareTo(other: Version): Int {
            major.compareTo(other.major).takeIf { it != 0 }?.let { return it }
            minor.compareTo(other.minor).takeIf { it != 0 }?.let { return it }
            patch.compareTo(other.patch).takeIf { it != 0 }?.let { return it }

            if (prerelease.isEmpty() && other.prerelease.isEmpty()) return 0
            if (prerelease.isEmpty()) return 1
            if (other.prerelease.isEmpty()) return -1

            val shared = minOf(prerelease.size, other.prerelease.size)
            for (i in 0 until shared) {
                val cmp = compareIdentifier(prerelease[i], other.prerelease[i])
                if (cmp != 0) return cmp
            }
            return prerelease.size.compareTo(other.prerelease.size)
        }

        private fun compareIdentifier(a: String, b: String): Int {
            val aNumeric = a.all { it in '0'..'9' }
            val bNumeric = b.all { it in '0'..'9' }
            return when {
                aNumeric && bNumeric -> compareNumericStrings(a, b)
                aNumeric -> -1
                bNumeric -> 1
                else -> a.compareTo(b)
            }
        }

        private fun compareNumericStrings(a: String, b: String): Int {
            val aTrimmed = a.trimStart('0').ifEmpty { "0" }
            val bTrimmed = b.trimStart('0').ifEmpty { "0" }
            aTrimmed.length.compareTo(bTrimmed.length).takeIf { it != 0 }?.let { return it }
            return aTrimmed.compareTo(bTrimmed)
        }
    }

    private val PRERELEASE_FALLBACK_REGEX = Regex("-(?:beta|dev|alpha|rc)(?:[.\\d]|$)", RegexOption.IGNORE_CASE)

    fun parseOrNull(raw: String): Version? {
        val cleaned = raw.trim().let { if (it.startsWith("v", ignoreCase = true)) it.substring(1) else it }
        if (cleaned.isEmpty()) return null
        val withoutBuild = cleaned.substringBefore('+')
        val dashIndex = withoutBuild.indexOf('-')
        val core = if (dashIndex >= 0) withoutBuild.substring(0, dashIndex) else withoutBuild
        val preRaw = if (dashIndex >= 0) withoutBuild.substring(dashIndex + 1) else null

        val (major, minor, patch) = parseCoreTriple(core) ?: return null
        val prerelease = parsePrerelease(preRaw) ?: return null
        return Version(major, minor, patch, prerelease)
    }

    private fun parseCoreTriple(core: String): Triple<Int, Int, Int>? {
        val coreParts = core.split('.')
        if (coreParts.size != 3) return null
        val major = parseNonNegativeNoLeadingZero(coreParts[0]) ?: return null
        val minor = parseNonNegativeNoLeadingZero(coreParts[1]) ?: return null
        val patch = parseNonNegativeNoLeadingZero(coreParts[2]) ?: return null
        return Triple(major, minor, patch)
    }

    private fun parsePrerelease(preRaw: String?): List<String>? {
        if (preRaw == null) return emptyList()
        if (preRaw.isEmpty()) return null
        val ids = preRaw.split('.')
        return ids.takeIf { list -> list.all(::isValidPrereleaseIdentifier) }
    }

    private fun isValidPrereleaseIdentifier(id: String): Boolean {
        if (id.isEmpty()) return false
        val validChars = id.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' || it == '-' }
        if (!validChars) return false
        val isNumeric = id.all { it in '0'..'9' }
        return !(isNumeric && id.length > 1 && id[0] == '0')
    }

    fun isPrereleaseTag(raw: String): Boolean {
        parseOrNull(raw)?.let { return it.isPrerelease }
        return PRERELEASE_FALLBACK_REGEX.containsMatchIn(raw.trim())
    }

    fun compare(a: String, b: String): Int {
        val va = parseOrNull(a)
        val vb = parseOrNull(b)
        return when {
            va != null && vb != null -> va.compareTo(vb)
            va != null -> 1
            vb != null -> -1
            else -> a.compareTo(b)
        }
    }

    /** 仅用于无清单兜底 Release 的单调版本号合成（保持 prerelease < stable 顺序）。 */
    internal fun syntheticVersionCode(version: String): Int {
        val parsed = parseOrNull(version) ?: return 0
        if (parsed.major > 200 || parsed.minor > 99 || parsed.patch > 99) return 0
        val preOffset = if (!parsed.isPrerelease) {
            999
        } else {
            val numericTail = parsed.prerelease.lastOrNull()?.toIntOrNull() ?: 0
            numericTail.coerceIn(0, 998)
        }
        return parsed.major * 10_000_000 + parsed.minor * 100_000 + parsed.patch * 1_000 + preOffset
    }

    private fun parseNonNegativeNoLeadingZero(part: String): Int? {
        if (part.isEmpty() || !part.all { it in '0'..'9' }) return null
        if (part.length > 1 && part[0] == '0') return null
        return part.toIntOrNull()
    }
}

/**
 * 解析 `SHA256SUMS` 与单文件 `.sha256` sidecar 文本。
 * 支持 `<hex>  <file>`、`<hex> *<file>`、`<hex> <file>`，以及纯 `<hex>`（键为空串 `""`）。
 */
fun parseSha256Sums(text: String): Map<String, String> {
    val result = linkedMapOf<String, String>()
    for (rawLine in text.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty() || line.startsWith("#")) continue
        val wsIndex = line.indexOfFirst { it == ' ' || it == '\t' }
        if (wsIndex < 0) {
            val hex = MarketIndexParser.normalizeSha256(line)
            if (MarketIndexParser.isValidSha256(hex) && "" !in result) {
                result[""] = hex
            }
            continue
        }
        val hex = MarketIndexParser.normalizeSha256(line.substring(0, wsIndex))
        if (!MarketIndexParser.isValidSha256(hex)) continue
        var filePart = line.substring(wsIndex).trimStart(' ', '\t')
        if (filePart.startsWith("*")) {
            filePart = filePart.substring(1).trimStart()
        }
        val normalizedName = filePart.removePrefix("./").trim()
        if (normalizedName.isNotEmpty()) {
            result[normalizedName] = hex
        }
    }
    return result
}

@Serializable
data class PluginReleaseManifest(
    val schema: Int = 1,
    val id: String,
    val name: String,
    val summary: String = "",
    val version: String,
    val versionCode: Int,
    val channel: String = "stable",
    val type: String = "dex",
    val author: String = "",
    val authorUrl: String = "",
    val projectUrl: String = "",
    val notes: String = "",
    val notesUrl: String = "",
    val download: String = "",
    val mirrors: List<String> = emptyList(),
    val sha256: String = "",
    val size: Long = 0L,
    val minAppVersionCode: Int = 0,
    val requiredCapabilities: List<String> = emptyList(),
    val optionalCapabilities: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val iconName: String = "",
    val artifacts: List<MarketArtifact> = emptyList(),
) {
    fun toMarketEntry(): MarketEntry {
        val rawType = type.lowercase()
        return MarketEntry(
            id = id,
            name = name,
            summary = summary,
            isWeb = rawType == "web",
            isWebUi = rawType == "web-ui",
            version = version,
            author = author,
            versionCode = versionCode,
            minAppVersionCode = minAppVersionCode,
            authorUrl = authorUrl,
            projectUrl = projectUrl,
            download = download,
            mirrors = mirrors,
            sha256 = sha256,
            size = size,
            tags = tags,
            iconName = iconName,
            notes = notes.take(2000),
            notesUrl = notesUrl,
            rawType = rawType,
            channel = channel,
            requiredCapabilities = requiredCapabilities,
            optionalCapabilities = optionalCapabilities,
            artifacts = artifacts,
        )
    }
}

object PluginReleaseManifestParser {
    const val SCHEMA = 1
    val MANIFEST_ASSET_NAMES: List<String> = listOf(
        "dzhz.plugin-release.json",
        "plugin-release.json",
        "dzhz-release.json",
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun isManifestAssetName(name: String): Boolean {
        val lower = name.trim().lowercase()
        return MANIFEST_ASSET_NAMES.any { it.lowercase() == lower }
    }

    fun parse(text: String): PluginReleaseManifest {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: invalid("not a JSON object")
        val schema = root.int("schema") ?: invalid("missing schema")
        if (schema != SCHEMA) invalid("unsupported schema $schema")

        val id = root.str("id").takeIf { it.isNotBlank() } ?: invalid("missing id")
        val name = root.str("name").takeIf { it.isNotBlank() } ?: invalid("missing name")
        val version = root.str("version").takeIf { it.isNotBlank() } ?: invalid("missing version")
        val versionCode = root.int("versionCode")?.takeIf { it > 0 } ?: invalid("invalid versionCode")

        val channelRaw = root.str("channel").lowercase().ifBlank { "stable" }
        if (channelRaw !in MarketIndexParser.SUPPORTED_CHANNELS) {
            invalid("invalid channel $channelRaw")
        }

        val typeRaw = root.str("type").lowercase().ifBlank { "dex" }
        if (typeRaw !in MarketIndexParser.SUPPORTED_TYPES) {
            invalid("invalid type $typeRaw")
        }

        val rawDownload = root.str("download")
        if (rawDownload.isNotEmpty() && !PluginRepoUrlParser.isSafePublicHttpsUrl(rawDownload)) {
            invalid("download must be a safe public https URL")
        }
        val sha256 = MarketIndexParser.normalizeSha256(root.str("sha256"))
        if (rawDownload.isNotEmpty() && sha256.isNotEmpty() && !MarketIndexParser.isValidSha256(sha256)) {
            invalid("invalid sha256")
        }

        val minAppVersionCode = root.int("minAppVersionCode") ?: root.int("minHostVersionCode") ?: 0
        val requiredCapabilities = root.strings("requiredCapabilities")
        val optionalCapabilities = root.strings("optionalCapabilities")
        val artifacts = MarketIndexParser.parseArtifacts(
            array = root["artifacts"] as? JsonArray,
            defaultRuntime = MarketIndexParser.normalizeRuntime(typeRaw),
            defaultMinHostVersionCode = minAppVersionCode,
            defaultRequiredCapabilities = requiredCapabilities,
            defaultOptionalCapabilities = optionalCapabilities,
        )

        if (rawDownload.isEmpty() && artifacts.isEmpty()) {
            invalid("missing valid download or artifacts")
        }

        return PluginReleaseManifest(
            schema = schema,
            id = id,
            name = name,
            summary = root.str("summary"),
            version = version,
            versionCode = versionCode,
            channel = channelRaw,
            type = typeRaw,
            author = root.str("author"),
            authorUrl = root.str("authorUrl"),
            projectUrl = root.str("projectUrl"),
            notes = root.str("notes").take(2000),
            notesUrl = root.str("notesUrl").takeIf { PluginRepoUrlParser.isSafePublicHttpsUrl(it) }.orEmpty(),
            download = rawDownload,
            mirrors = root.strings("mirrors").filter { PluginRepoUrlParser.isSafePublicHttpsUrl(it) },
            sha256 = sha256,
            size = (root["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L } ?: 0L,
            minAppVersionCode = minAppVersionCode,
            requiredCapabilities = requiredCapabilities,
            optionalCapabilities = optionalCapabilities,
            tags = root.strings("tags"),
            iconName = root.str("iconName"),
            artifacts = artifacts,
        )
    }

    private fun invalid(reason: String): Nothing =
        throw IllegalArgumentException(NetworkStrings.current.repoReleaseManifestInvalid(reason))

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull?.trim() }.getOrNull() }
            ?.filter { it.isNotEmpty() }.orEmpty()
}
