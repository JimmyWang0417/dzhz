package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 一个来源的通知规则，按标题过滤，列表和站内搜索都生效。
 * [only] 非空时标题须含其中任一词；含 [block] 任一词的一律不要。词用逗号、顿号或空格隔开，存原文方便回填编辑。
 */
internal data class NoticeRule(val only: String = "", val block: String = "") {
    val onlyWords: List<String> get() = noticeRuleWords(only)
    val blockWords: List<String> get() = noticeRuleWords(block)
    val isEmpty: Boolean get() = onlyWords.isEmpty() && blockWords.isEmpty()

    fun accepts(title: String): Boolean =
        blockWords.none { title.contains(it, ignoreCase = true) } &&
            onlyWords.let { words -> words.isEmpty() || words.any { title.contains(it, ignoreCase = true) } }
}

internal fun noticeRuleWords(raw: String): List<String> =
    raw.split(Regex("""[,，、;；\s]+""")).map { it.trim() }.filter { it.isNotEmpty() }.distinct()

internal data class NoticeBlockAddition(
    val source: NotificationSource,
    val previous: String,
    val updated: String,
    val added: List<String>,
) {
    fun undo(rule: NoticeRule): NoticeRule = rule.copy(
        block = if (rule.block == updated) previous else rule.blockWords
            .filterNot { word -> added.any { it.equals(word, ignoreCase = true) } }
            .joinToString("，"),
    )
}

internal fun NoticeRule.addBlockedWords(source: NotificationSource, words: List<String>): NoticeBlockAddition? {
    val existing = blockWords.toMutableList()
    val added = words.flatMap(::noticeRuleWords).filter { word ->
        existing.none { it.equals(word, ignoreCase = true) } && existing.add(word)
    }
    if (added.isEmpty()) return null
    val updated = listOf(block.trim(), added.joinToString("，")).filter(String::isNotBlank).joinToString("，")
    return NoticeBlockAddition(source, block, updated, added)
}

internal fun noticePreferences(account: String?) = keyValueStore("notification_sources" + AccountContext.suffixFor(account))

internal fun Map<NotificationSource, NoticeRule>.passesNoticeRules(item: Notification): Boolean =
    this[item.source]?.accepts(item.title) ?: true

/** 规则和来源选择存在同一个按账号分开的偏好里，每个来源两个键。 */
internal class NoticeRuleStore(private val preferences: KeyValueStore) {
    fun sources(): Set<NotificationSource> = preferences.getStringSet("sources").orEmpty()
        .mapNotNull { name -> NotificationSource.entries.firstOrNull { it.name == name } }
        .toSet().ifEmpty { setOf(NotificationSource.JWC) }

    fun saveSources(sources: Set<NotificationSource>) {
        preferences.putStringSet("sources", sources.map { it.name }.toSet())
    }

    fun load(): Map<NotificationSource, NoticeRule> = NotificationSource.entries.mapNotNull { source ->
        NoticeRule(
            preferences.getString(onlyKey(source)).orEmpty(),
            preferences.getString(blockKey(source)).orEmpty(),
        ).takeUnless { it.isEmpty }?.let { source to it }
    }.toMap()

    fun save(rules: Map<NotificationSource, NoticeRule>) {
        NotificationSource.entries.forEach { source ->
            val rule = rules[source]?.takeUnless { it.isEmpty }
            preferences.putString(onlyKey(source), rule?.only?.trim())
            preferences.putString(blockKey(source), rule?.block?.trim())
        }
    }

    private fun onlyKey(source: NotificationSource) = "rule_only_${source.name}"
    private fun blockKey(source: NotificationSource) = "rule_block_${source.name}"
}
