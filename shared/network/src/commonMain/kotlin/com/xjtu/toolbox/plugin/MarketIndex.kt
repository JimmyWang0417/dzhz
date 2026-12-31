package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.io.IOException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

/** 单个可安装的插件发布产物，供多端按平台与运行时筛选。 */
@Serializable
data class MarketArtifact(
    val platform: String = "all",
    val runtime: String = "dex",
    val minHostVersionCode: Int = 0,
    val requiredCapabilities: List<String> = emptyList(),
    val optionalCapabilities: List<String> = emptyList(),
    val download: String,
    val mirrors: List<String> = emptyList(),
    val sha256: String,
    val size: Long = 0L,
)

/** 市场目录里的一条，格式见 docs/plugins.md「在线市场」。 */
@Serializable
data class MarketEntry(
    val id: String,
    val name: String,
    val summary: String,
    val isWeb: Boolean,
    val version: String,
    val author: String,
    val versionCode: Int = 0,
    val minAppVersionCode: Int = 0,
    val authorUrl: String = "",
    val projectUrl: String = "",
    /** 插件包下载地址；[mirrors] 是同一个包的备用地址，按顺序试。 */
    val download: String = "",
    val mirrors: List<String> = emptyList(),
    /** 插件包整包的 sha256（小写十六进制）。 */
    val sha256: String = "",
    val size: Long = 0,
    /** 进顶部横滑精选。 */
    val featured: Boolean = false,
    val tags: List<String> = emptyList(),
    val iconName: String = "",
    /** 这一版的更新说明（纯文本）与原文链接，没有就是空串。 */
    val notes: String = "",
    val notesUrl: String = "",
    val isWebUi: Boolean = false,
    val downloadCount: Long? = null,
    val downloadCountUpdatedAt: String? = null,
    val rawType: String = "",
    val channel: String = "stable",
    val requiredCapabilities: List<String> = emptyList(),
    val optionalCapabilities: List<String> = emptyList(),
    val artifacts: List<MarketArtifact> = emptyList(),
) {
    val type: String
        get() = when {
            rawType == "js" || rawType == "js-v1" || rawType == "declarative" -> rawType
            isWebUi -> "web-ui"
            isWeb -> "web"
            rawType.isNotBlank() -> rawType
            else -> "dex"
        }

    fun toLegacyArtifact(): MarketArtifact? {
        if (!PluginRepoUrlParser.isSafePublicHttpsUrl(download)) return null
        val runtime = when {
            isWeb -> "web"
            isWebUi -> "web-ui"
            rawType == "js" || rawType == "js-v1" -> "js-v1"
            rawType == "declarative" -> "declarative"
            else -> "dex"
        }
        return MarketArtifact(
            platform = "all",
            runtime = runtime,
            minHostVersionCode = minAppVersionCode,
            requiredCapabilities = requiredCapabilities,
            optionalCapabilities = optionalCapabilities,
            download = download,
            mirrors = mirrors.filter { PluginRepoUrlParser.isSafePublicHttpsUrl(it) },
            sha256 = sha256,
            size = size,
        )
    }

    fun effectiveArtifacts(): List<MarketArtifact> =
        if (artifacts.isNotEmpty()) artifacts else listOfNotNull(toLegacyArtifact())
}

data class MarketIndex(
    val schema: Int,
    val updatedAt: String,
    val tags: List<String>,
    val entries: List<MarketEntry>,
)

/** 目录解析：认不出的条目跳过，整份不是目录（比如站点回了 HTML）就抛错。 */
object MarketIndexParser {
    const val SCHEMA = 1
    internal val SUPPORTED_TYPES = setOf("dex", "js", "js-v1", "web", "web-ui", "declarative")
    internal val SUPPORTED_CHANNELS = setOf("stable", "beta")
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(text: String): MarketIndex {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
            ?: throw IOException(NetworkStrings.current.marketIndexNotJson)
        val schema = root.int("schema") ?: throw IOException(NetworkStrings.current.marketIndexMissingSchema)
        if (schema > SCHEMA) throw IOException(NetworkStrings.current.marketIndexNewerSchema(schema))
        val plugins = root["plugins"] as? JsonArray ?: throw IOException(NetworkStrings.current.marketIndexMissingPlugins)
        val entries = plugins.mapNotNull { (it as? JsonObject)?.let(::entry) }.distinctBy { it.id }
        return MarketIndex(
            schema = schema,
            updatedAt = root.str("updatedAt"),
            tags = root.strings("tags").ifEmpty { entries.flatMap { it.tags }.distinct() },
            entries = entries,
        )
    }

    private fun entry(o: JsonObject): MarketEntry? {
        val id = o.str("id")
        val name = o.str("name")
        val rawType = o.str("type").lowercase()
        if (id.isBlank() || name.isBlank() || rawType !in SUPPORTED_TYPES) return null
        val download = o.str("download").takeIf { PluginRepoUrlParser.isSafePublicHttpsUrl(it) }.orEmpty()
        val minAppVersionCode = o.int("minAppVersionCode") ?: o.int("minHostVersionCode") ?: 0
        val requiredCaps = o.strings("requiredCapabilities")
        val optionalCaps = o.strings("optionalCapabilities")
        val artifacts = parseArtifacts(
            array = o["artifacts"] as? JsonArray,
            defaultRuntime = normalizeRuntime(rawType),
            defaultMinHostVersionCode = minAppVersionCode,
            defaultRequiredCapabilities = requiredCaps,
            defaultOptionalCapabilities = optionalCaps,
        )
        if (download.isEmpty() && artifacts.isEmpty()) return null
        val channel = normalizeChannel(o.str("channel"))
        return MarketEntry(
            id = id,
            name = name,
            summary = o.str("summary"),
            isWeb = rawType == "web",
            isWebUi = rawType == "web-ui",
            version = o.str("version"),
            author = o.str("author"),
            versionCode = o.int("versionCode") ?: 0,
            minAppVersionCode = minAppVersionCode,
            authorUrl = o.str("authorUrl"),
            projectUrl = o.str("projectUrl"),
            download = download,
            mirrors = o.strings("mirrors").filter { PluginRepoUrlParser.isSafePublicHttpsUrl(it) },
            sha256 = normalizeSha256(o.str("sha256")),
            size = (o["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L } ?: 0L,
            featured = (o["featured"] as? JsonPrimitive)?.booleanOrNull ?: false,
            tags = o.strings("tags"),
            iconName = o.str("iconName"),
            notes = o.str("notes").take(2000),
            notesUrl = o.str("notesUrl").takeIf { PluginRepoUrlParser.isSafePublicHttpsUrl(it) }.orEmpty(),
            downloadCount = (o["downloadCount"] as? JsonPrimitive)
                ?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 },
            downloadCountUpdatedAt = o.str("downloadCountUpdatedAt").takeIf { it.isNotEmpty() },
            rawType = rawType,
            channel = channel,
            requiredCapabilities = requiredCaps,
            optionalCapabilities = optionalCaps,
            artifacts = artifacts,
        )
    }

    internal fun parseArtifacts(
        array: JsonArray?,
        defaultRuntime: String,
        defaultMinHostVersionCode: Int,
        defaultRequiredCapabilities: List<String>,
        defaultOptionalCapabilities: List<String>,
    ): List<MarketArtifact> {
        if (array == null) return emptyList()
        return array.mapNotNull { element ->
            val o = element as? JsonObject ?: return@mapNotNull null
            val download = o.str("download")
            if (!PluginRepoUrlParser.isSafePublicHttpsUrl(download)) return@mapNotNull null
            val sha256 = normalizeSha256(o.str("sha256"))
            if (!isValidSha256(sha256)) return@mapNotNull null
            val runtime = normalizeRuntime(o.str("runtime").ifBlank { defaultRuntime })
            if (runtime !in SUPPORTED_TYPES) return@mapNotNull null
            val platform = o.str("platform").lowercase().ifBlank { "all" }
            val minHost = o.int("minHostVersionCode") ?: o.int("minAppVersionCode") ?: defaultMinHostVersionCode
            val reqCaps = if (o["requiredCapabilities"] is JsonArray) o.strings("requiredCapabilities") else defaultRequiredCapabilities
            val optCaps = if (o["optionalCapabilities"] is JsonArray) o.strings("optionalCapabilities") else defaultOptionalCapabilities
            MarketArtifact(
                platform = platform,
                runtime = runtime,
                minHostVersionCode = minHost,
                requiredCapabilities = reqCaps,
                optionalCapabilities = optCaps,
                download = download,
                mirrors = o.strings("mirrors").filter { PluginRepoUrlParser.isSafePublicHttpsUrl(it) },
                sha256 = sha256,
                size = (o["size"] as? JsonPrimitive)?.longOrNull?.takeIf { it >= 0L } ?: 0L,
            )
        }
    }

    internal fun normalizeRuntime(raw: String): String = when (val value = raw.trim().lowercase()) {
        "js" -> "js-v1"
        else -> value
    }

    internal fun normalizeChannel(raw: String): String = when (val value = raw.trim().lowercase()) {
        "beta" -> "beta"
        else -> "stable"
    }

    internal fun normalizeSha256(raw: String): String {
        val trimmed = raw.trim()
        val hex = if (trimmed.startsWith("sha256:", ignoreCase = true)) trimmed.substring(7) else trimmed
        return hex.lowercase()
    }

    internal fun isValidSha256(sha256: String): Boolean =
        sha256.length == 64 && sha256.all { it in '0'..'9' || it in 'a'..'f' }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull?.trim() }.getOrNull() }
            ?.filter { it.isNotEmpty() }.orEmpty()
}
