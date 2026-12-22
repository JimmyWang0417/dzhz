package com.xjtu.toolbox.notification

import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.platform.keyValueStore
import kotlinx.datetime.LocalDate
import kotlinx.serialization.json.Json
import kotlinx.coroutines.CancellationException

/**
 * 教务通知「盯梢」偏好：开关、来源、已见链接（存储文件 `notice_watch`，键名不变）。
 *
 * 系统通知与 Android 桌面小组件共用这一份。已见链接不进备份：重装后第一次抓取当基线，
 * 避免把旧公告当新的推一遍。
 */
class NoticeWatchState(private val store: KeyValueStore = keyValueStore(PREFS)) {

    var enabled: Boolean
        get() = store.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)
        set(value) = store.withFreshSnapshot { store.putBoolean(KEY_ENABLED, value) }

    fun sources(): Set<NotificationSource> {
        if (!store.getBoolean(KEY_SOURCES_SET, false)) return DEFAULT_SOURCES
        return store.getStringSet(KEY_SOURCES).orEmpty()
            .mapNotNull { name -> runCatching { NotificationSource.valueOf(name) }.getOrNull() }.toSet()
    }

    fun configure(sources: Set<NotificationSource>, keywords: String, aiTags: Boolean) {
        store.withFreshSnapshot {
            setSources(sources)
            setKeywords(keywords)
            aiTagsEnabled = aiTags
        }
    }

    fun setSources(sources: Set<NotificationSource>) {
        // 来源改变后，旧标题和上次同步时间不能阻止新订阅立即建立基线。
        // 保留各来源的已见链接和日期水位，切回原来源时仍能识别新通知。
        if (this.sources() != sources) {
            store.remove("last_sync_at")
            store.remove("last_titles")
            store.remove("notice_card")
        }
        store.putBoolean(KEY_SOURCES_SET, true)
        store.putStringSet(KEY_SOURCES, sources.map { it.name }.toSet())
    }

    fun sourceSummary(): String {
        val names = sources().map { it.displayName }
        return when {
            names.isEmpty() -> "未选择来源"
            names.size == 1 -> names.first()
            names.size <= 3 -> names.joinToString("、")
            else -> names.take(2).joinToString("、") + " 等 ${names.size} 个"
        }
    }

    fun card(): NoticeCard = store.withFreshSnapshot {
        val selection = sources()
        val cached = store.getString("notice_card")?.let {
            runCatching { Json.decodeFromString<NoticeCard>(it) }.getOrNull()
        }
        cached?.takeIf { it.sources == selection && it.entries.size <= NoticeCard.MAX_ROWS }
            ?: NoticeCard(emptyList(), 0, selection, "")
    }

    internal fun saveCard(card: NoticeCard) = store.putString("notice_card", Json.encodeToString(card))

    fun cachedTitles(): List<String> =
        store.getString("last_titles").orEmpty().lines().filter { it.isNotBlank() }

    fun saveTitles(titles: List<String>) = store.putString("last_titles", titles.joinToString("\n"))

    fun seenLinks(): List<String> = lines(KEY_SEEN)

    /**
     * 只留最近的 [MAX_SEEN] 条，但至少留下 [keepAtLeast] 条：本轮各来源第一页加起来可能超过上限，
     * 截掉的话那些链接下一轮又成了「没见过」，会被重推。
     */
    fun setSeenLinks(links: List<String>, keepAtLeast: Int = 0) =
        store.putString(
            KEY_SEEN,
            links.filter { it.isNotBlank() }.distinct().takeLast(maxOf(MAX_SEEN, keepAtLeast)).joinToString("\n"),
        )

    fun baselinedSources(): Set<String> = store.getStringSet(KEY_BASELINED).orEmpty()

    fun setBaselinedSources(names: Set<String>) = store.putStringSet(KEY_BASELINED, names)

    fun latestDates(): Map<NotificationSource, LocalDate> =
        store.getStringSet(KEY_LATEST_DATES).orEmpty().mapNotNull { entry ->
            val parts = entry.split('=', limit = 2)
            if (parts.size != 2) null
            else runCatching { NotificationSource.valueOf(parts[0]) to LocalDate.parse(parts[1]) }.getOrNull()
        }.toMap()

    fun setLatestDates(dates: Map<NotificationSource, LocalDate>) =
        store.putStringSet(KEY_LATEST_DATES, dates.map { "${it.key.name}=${it.value}" }.toSet())

    /**
     * 推送关键词，逗号 / 空格 / 顿号分隔，留空 = 全推。只过滤**推送**，不过滤列表与小组件，
     * 不匹配的公告照样记为「已见过」，免得关掉过滤时一次性糊用户一脸。
     */
    fun keywords(): List<String> = keywordsRaw().split(Regex("""[,，、\s]+""")).map { it.trim() }.filter { it.isNotEmpty() }

    fun keywordsRaw(): String = store.getString(KEY_KEYWORDS).orEmpty()

    fun setKeywords(raw: String) = store.putString(KEY_KEYWORDS, raw)

    /** 推送时让小岱打标签（#343）。默认关：每批新通知都会调一次用户自己配的模型。 */
    var aiTagsEnabled: Boolean
        get() = store.getBoolean(KEY_AI_TAGS, false)
        set(value) = store.putBoolean(KEY_AI_TAGS, value)

    /** [fresh] 里要推送的那几条（关键词过滤）。 */
    fun pushable(fresh: List<Notification>): List<Notification> {
        val words = keywords()
        return if (words.isEmpty()) fresh else fresh.filter { n -> words.any { n.title.contains(it, ignoreCase = true) } }
    }

    /**
     * 抓 [selected] 各来源的第一页，去重并算出增量；**不动游标**（见 [commit]）。一个来源都没抓到返回 null。
     * 抓取串行：通知站不要登录，并发二十几个域名既费电又容易被站点当爬虫。由调用方提供阻塞或挂起的取数入口。
     */
    inline fun pollPages(
        selected: Set<NotificationSource>, today: LocalDate,
        onFailure: (NotificationSource, Throwable) -> Unit = { _, _ -> },
        read: (NotificationSource) -> NotificationPage,
    ): Poll? {
        val collected = mutableListOf<Notification>()
        val ok = mutableSetOf<NotificationSource>()
        for (source in selected) {
            val page = try {
                read(source)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (e: Exception) {
                onFailure(source, e)
                continue
            }
            // 爬虫抓不到页面时返回空页而不抛；当成功会把这个来源的日期水位推到今天，失败期间发的通知就再也推不出来
            if (page.failed) {
                onFailure(source, IllegalStateException("${source.displayName} 抓取失败"))
                continue
            }
            collected += page.items
            ok += source
        }
        if (ok.isEmpty()) return null
        val items = collected.filter { it.link.isNotBlank() }.sortedByDescending { it.date }
        val delta = noticeDelta(items, ok, seenLinks(), baselinedSources(), latestDates(), today)
        return Poll(items, delta.fresh, pushable(delta.fresh), delta)
    }

    /**
     * 把这一轮抓取的结果落成「已见链接 / 基线来源 / 日期水位」。
     *
     * 必须由调用方在**写完收件箱之后**调用：`pollPages` 与写收件箱之间被取消时，游标不该先走，
     * 否则这批公告既不会进收件箱、下次也不会再算作新的。
     */
    fun commit(poll: Poll) {
        // delta.seen 里本轮看到的都在末尾，留够这些就不会把当前页上的链接截掉
        setSeenLinks(poll.delta.seen, keepAtLeast = poll.items.map { it.link }.distinct().size)
        setBaselinedSources(poll.delta.baselined)
        setLatestDates(poll.delta.latestDates)
    }

    /** [items] 本轮看到的全部，[fresh] 新出的，[toPush] 过了关键词、该推送的。 */
    class Poll(
        val items: List<Notification>,
        val fresh: List<Notification>,
        val toPush: List<Notification>,
        internal val delta: NoticeDelta,
    )

    private fun lines(key: String): List<String> = store.getString(key).orEmpty().split('\n').filter { it.isNotBlank() }

    companion object {
        const val PREFS = "notice_watch"
        const val DEFAULT_ENABLED = true
        val DEFAULT_SOURCES: Set<NotificationSource> = setOf(NotificationSource.JWC)

        /** 已见链接上限，超出从最久没再看到的丢掉。 */
        private const val MAX_SEEN = 300
        private const val KEY_ENABLED = "enabled"
        private const val KEY_SOURCES = "sources"
        private const val KEY_SOURCES_SET = "sources_configured"
        private const val KEY_SEEN = "seen_links"
        private const val KEY_BASELINED = "baselined_sources"
        private const val KEY_LATEST_DATES = "latest_dates"
        private const val KEY_KEYWORDS = "push_keywords"
        private const val KEY_AI_TAGS = "ai_tags"
    }
}
