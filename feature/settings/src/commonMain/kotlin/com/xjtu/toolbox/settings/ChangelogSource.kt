package com.xjtu.toolbox.settings

import com.xjtu.toolbox.settings.l10n.SettingsStrings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** 各平台同步读取随包 `content/changelog.json` 原文；缺失时返回 null。 */
internal expect fun loadBundledChangelogText(): String?

/** `content/changelog.json` 解析出的一条原始版本日志。 */
data class ParsedChangelogVersion(
    val version: String,
    val items: List<Pair<String, String>>,
    val issues: List<String> = emptyList(),
)

/**
 * 更新日志的唯一数据源是 `shared/model/src/commonMain/resources/content/changelog.json`
 * （CI 也解析同一份 JSON）。这里负责严格解析并统一转为设置页要的 [ChangelogEntry]。
 */
object ChangelogSource {
    val entries: List<ChangelogEntry> by lazy {
        loadBundledChangelogText()?.let(::parse).orEmpty()
    }

    /** 一条日志在设置页里的样子：条目前缀 emoji，「已知问题」前缀警示符。 */
    fun entry(version: String, items: List<Pair<String, String>>, issues: List<String>): ChangelogEntry =
        ChangelogEntry(
            version = "v$version",
            items = items.map { (emoji, text) -> "$emoji $text" } +
                issues.map { SettingsStrings.current.changelogKnownIssue(it) },
        )

    /** 严格解析 `content/changelog.json`，保持文件里的顺序（最新在前）；结构不合法时抛异常。 */
    fun parseVersions(source: String): List<ParsedChangelogVersion> {
        val root = Json.parseToJsonElement(source)
        require(root is JsonArray) { "changelog.json 根节点必须是数组" } // l10n-ignore
        return root.mapIndexed { index, element ->
            require(element is JsonObject) { "changelog[$index] 必须是对象" } // l10n-ignore
            val version = requireString(element["version"], "changelog[$index].version")
            require(version.isNotBlank()) { "changelog[$index].version 不能为空" } // l10n-ignore

            val rawItems = element["items"]
            require(rawItems is JsonArray) { "changelog[$index].items 必须是数组" } // l10n-ignore
            val items = rawItems.mapIndexed { itemIndex, itemEl ->
                require(itemEl is JsonArray && itemEl.size == 2) {
                    "changelog[$index].items[$itemIndex] 必须是长度为 2 的 [emoji, text] 数组" // l10n-ignore
                }
                val emoji = requireString(itemEl[0], "changelog[$index].items[$itemIndex][0]")
                val text = requireString(itemEl[1], "changelog[$index].items[$itemIndex][1]")
                emoji to text
            }

            val issues = if (element.containsKey("issues")) {
                val rawIssues = element["issues"]
                require(rawIssues is JsonArray) { "changelog[$index].issues 必须是数组" } // l10n-ignore
                rawIssues.mapIndexed { issueIndex, issueEl ->
                    requireString(issueEl, "changelog[$index].issues[$issueIndex]")
                }
            } else {
                emptyList()
            }

            ParsedChangelogVersion(version = version, items = items, issues = issues)
        }
    }

    private fun requireString(element: JsonElement?, name: String): String {
        require(element is JsonPrimitive && element.isString) { "$name 必须是字符串" } // l10n-ignore
        return element.content
    }

    /** 解析 `content/changelog.json` 的全文，保持文件里的顺序（最新在前）；认不出的文本得到空表。 */
    fun parse(source: String): List<ChangelogEntry> =
        runCatching { parseVersions(source) }
            .getOrDefault(emptyList())
            .map { entry(it.version, it.items, it.issues) }
}
