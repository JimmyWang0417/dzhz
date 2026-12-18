package com.xjtu.toolbox.settings

import com.xjtu.toolbox.update.ReleaseHistory

/** 设置直接使用发布条目。parse 仅用于校验既有发布格式。 */
object ChangelogSource {
    val entries: List<ChangelogEntry> by lazy {
        ReleaseHistory.ENTRIES.map { (version, log) -> entry(version, log.items, log.issues) }
    }

    /** 一条日志在设置页里的样子：条目前缀 emoji，「已知问题」前缀警示符。 */
    fun entry(version: String, items: List<Pair<String, String>>, issues: List<String>): ChangelogEntry =
        ChangelogEntry(
            version = "v$version",
            items = items.map { (emoji, text) -> "$emoji $text" } + issues.map { "⚠️ 已知问题：$it" },
        )

    private val VERSION_HEAD = Regex("\"(\\d[^\"]*)\"\\s*to\\s*VersionChangelog\\(")
    private val PAIR = Regex("\"([^\"]+)\"\\s*to\\s*\"([^\"]+)\"")
    private val STRING = Regex("\"([^\"]+)\"")

    /** 解析 `AppChangelog.kt` 的全文，保持文件里的顺序（最新在前）；认不出的文本得到空表。 */
    fun parse(source: String): List<ChangelogEntry> {
        val heads = VERSION_HEAD.findAll(source).toList()
        return heads.mapIndexed { i, head ->
            val block = source.substring(head.range.last, heads.getOrNull(i + 1)?.range?.first ?: source.length)
            val issuesAt = block.indexOf("issues")
            val itemsPart = if (issuesAt >= 0) block.substring(0, issuesAt) else block
            val issuesPart = if (issuesAt >= 0) block.substring(issuesAt) else ""
            entry(
                version = head.groupValues[1],
                items = PAIR.findAll(itemsPart).map { it.groupValues[1] to it.groupValues[2] }.toList(),
                issues = STRING.findAll(issuesPart.substringAfter("listOf(", "")).map { it.groupValues[1] }.toList(),
            )
        }
    }
}
