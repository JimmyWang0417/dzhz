package com.xjtu.toolbox.notification

import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import kotlinx.datetime.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Background delivery has no live page owner. Only the latest public batch can be opened once. */
class NoticeHandoff(private val store: KeyValueStore) {
    @Serializable private data class Row(
        val title: String, val link: String, val source: String, val date: String, val tags: List<String>, val dated: Boolean = true,
    )
    @Serializable private data class Entry(val click: String, val ask: String, val rows: List<Row>)

    fun save(target: NoticeActions.Target) {
        val rows = target.batch.shown.map { Row(it.title, it.link, it.source.name, it.date.toString(), it.tags, it.dated) }
        val value = Json.encodeToString(Entry(target.click, target.ask, rows))
        store.withFreshSnapshot { store.putStringDurably(KEY, value) }
    }

    fun clear() = store.withFreshSnapshot { if (store.contains(KEY)) store.remove(KEY) }

    fun consume(uri: String): NoticeActions.Target? = store.withFreshSnapshot {
        val raw = store.getString(KEY) ?: return@withFreshSnapshot null
        val entry = runCatching { Json.decodeFromString<Entry>(raw) }.getOrNull() ?: return@withFreshSnapshot null
        if (entry.click != uri && entry.ask != uri) return@withFreshSnapshot null
        val items = runCatching {
            entry.rows.map { Notification(it.title, it.link, NotificationSource.valueOf(it.source),
                date = LocalDate.parse(it.date), tags = it.tags, dated = it.dated) }
        }.getOrNull() ?: return@withFreshSnapshot null
        val batch = NoticePresentation.from(items) ?: return@withFreshSnapshot null
        store.remove(KEY)
        NoticeActions.Target(batch, entry.click, entry.ask)
    }

    companion object {
        private const val KEY = "pending"
        fun forOwner(account: String?) = NoticeHandoff(
            keyValueStore("notice_handoff_${AccountContext.scheduleSuffix(account)}"),
        )
    }
}
