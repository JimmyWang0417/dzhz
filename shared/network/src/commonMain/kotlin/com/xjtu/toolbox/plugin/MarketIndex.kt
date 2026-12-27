package com.xjtu.toolbox.plugin

import com.xjtu.toolbox.network.l10n.NetworkStrings
import kotlinx.io.IOException
import kotlinx.serialization.json.*

/** 市场目录里的一条，格式见 docs/plugins.md「在线市场」。 */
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
) {
    val type: String get() = if (isWebUi) "web-ui" else if (isWeb) "web" else "dex"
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
        val type = o.str("type")
        val download = o.str("download")
        if (id.isBlank() || name.isBlank() || type !in setOf("dex", "web", "web-ui") || !download.startsWith("https://")) return null
        return MarketEntry(
            id = id,
            name = name,
            summary = o.str("summary"),
            isWeb = type == "web",
            isWebUi = type == "web-ui",
            version = o.str("version"),
            author = o.str("author"),
            versionCode = o.int("versionCode") ?: 0,
            minAppVersionCode = o.int("minAppVersionCode") ?: 0,
            authorUrl = o.str("authorUrl"),
            projectUrl = o.str("projectUrl"),
            download = download,
            mirrors = o.strings("mirrors").filter { it.startsWith("https://") },
            sha256 = o.str("sha256").removePrefix("sha256:").lowercase(),
            size = (o["size"] as? JsonPrimitive)?.longOrNull ?: 0L,
            featured = (o["featured"] as? JsonPrimitive)?.booleanOrNull ?: false,
            tags = o.strings("tags"),
            iconName = o.str("iconName"),
            notes = o.str("notes").take(2000),
            notesUrl = o.str("notesUrl").takeIf { it.startsWith("https://") }.orEmpty(),
            downloadCount = (o["downloadCount"] as? JsonPrimitive)
                ?.takeUnless { it.isString }?.longOrNull?.takeIf { it >= 0 },
            downloadCountUpdatedAt = o.str("downloadCountUpdatedAt").takeIf { it.isNotEmpty() },
        )
    }

    private fun JsonObject.str(key: String): String =
        (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull

    private fun JsonObject.strings(key: String): List<String> =
        (this[key] as? JsonArray)?.mapNotNull { runCatching { it.jsonPrimitive.contentOrNull?.trim() }.getOrNull() }
            ?.filter { it.isNotEmpty() }.orEmpty()
}
