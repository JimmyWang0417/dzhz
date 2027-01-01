package com.xjtu.toolbox.notification

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import com.xjtu.toolbox.error.FriendlyError
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.localizedName
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.util.todayOnCampus

/**
 * 通知：来源多选、合并分页与站内搜索。
 * 选择项由界面直接改，这里监听变化：来源变了重新加载，搜索词停手 0.5 秒后查全站。
 */
internal class NotificationViewModel(
    private val api: NoticeSource,
    private val preferences: KeyValueStore = noticePreferences(),
    private val pages: com.xjtu.toolbox.cache.SavedPages? = null,
) : ViewModel() {

    var selectedSources by mutableStateOf(
        preferences.getStringSet("sources").orEmpty().mapNotNull { name -> NotificationSource.entries.firstOrNull { it.name == name } }
            .toSet().ifEmpty { setOf(NotificationSource.JWC) }
    ); private set
    var searchQuery by mutableStateOf("")

    /** 通知自带的分类（教务、OA 那行灰字）筛选，只筛列表（#357）。 */
    var selectedTag by mutableStateOf<String?>(null); private set
    private val ruleStore = NoticeRuleStore(preferences)
    /** 各来源的标题规则（只看 / 屏蔽），列表和站内搜索都按它过滤。 */
    var rules by mutableStateOf(ruleStore.load()); private set
    val rulesActive: Boolean get() = selectedSources.any { it in rules }

    fun saveRules(newRules: Map<NotificationSource, NoticeRule>) {
        ruleStore.save(newRules)
        rules = newRules.filterValues { !it.isEmpty }
        idlePages = 0
    }

    fun blockWords(source: NotificationSource, words: List<String>): NoticeBlockAddition? {
        val saved = ruleStore.load()
        val current = saved[source] ?: NoticeRule()
        val addition = current.addBlockedWords(source, words) ?: return null
        saveRules(saved + (source to current.copy(block = addition.updated)))
        return addition
    }

    fun undoBlockedWords(addition: NoticeBlockAddition) {
        val saved = ruleStore.load()
        val current = saved[addition.source] ?: return
        saveRules(saved + (addition.source to addition.undo(current)))
    }

    private val readStore = NoticeReadStore(preferences)
    /** 看过哪些，列表里没看过的标题前有圆点。 */
    val reads: NoticeReads by derivedStateOf { readStore.load(todayOnCampus()) }

    fun markRead(notice: Notification) {
        if (!reads.isUnread(notice)) return
        val today = todayOnCampus()
        readStore.update(today) { it.open(notice.link, maxOf(today, notice.date)) }
    }

    /** 只知道网址的（通知盘点）。 */
    fun markRead(link: String) {
        val today = todayOnCampus()
        readStore.update(today) { it.open(link, today) }
    }

    suspend fun keywordSuggestions(title: String): List<String> {
        val cachedTitles = cache.values.flatMap { it.items }.map { it.title } + searchResults.orEmpty().map { it.title }
        return withContext(Dispatchers.Default) { suggestNoticeKeywords(title, cachedTitles) }
    }

    /**
     * 顶部来源条里点中的那一个：只在已加载的合并结果里筛，不重新拉（#544）。null = 全部来源。
     * 不落盘：下次进来回到「全部」。
     */
    var focusedSource by mutableStateOf<NotificationSource?>(null); private set

    fun focusSource(source: NotificationSource?) {
        focusedSource = source?.takeIf { it in selectedSources }
        idlePages = 0
    }

    fun passesRules(n: Notification): Boolean = rules[n.source]?.accepts(n.title) ?: true
    fun inFocus(n: Notification): Boolean = focusedSource.let { it == null || n.source == it }
    fun visibleInList(n: Notification): Boolean = passesRules(n) && inFocus(n) && selectedTag.let { it == null || it in n.tags }

    /**
     * 连续自动翻了几页，列表末尾都没有变长。
     * 冷门分类、严格的规则、更新快慢差得多的来源，可能翻遍全站都凑不满一屏，要有个头。
     */
    private var idlePages by mutableIntStateOf(0)
    val autoLoad: Boolean get() = !loadMoreFailed && idlePages < MAX_IDLE_PAGES
    /** 上一次翻页没拉到：停下自动翻页，列表末尾给「重试」，不当成翻到底了。 */
    var loadMoreFailed by mutableStateOf(false); private set

    fun selectTag(tag: String?) {
        selectedTag = tag
        idlePages = 0
    }

    /** 自动翻页到头后，用户点「继续往前找」。 */
    fun keepLooking() {
        idlePages = 0
    }

    var notifications by mutableStateOf<List<Notification>>(emptyList()); private set
    /** 见 [settledNotices]：还有下一页的来源各翻到了哪天。 */
    private var reached by mutableStateOf<Map<NotificationSource, LocalDate>>(emptyMap())
    /** 上一页没取到的来源。 */
    private var missed = emptySet<NotificationSource>()
    /** 点中的来源（或全部）里，各来源都翻到了的部分。 */
    private val aligned: List<Notification> by derivedStateOf {
        settledNotices(notifications.filter(::inFocus), reached.filterKeys { focusedSource == null || it == focusedSource })
    }
    /** 列表里显示的，还没按分类和规则筛。只有一个来源时不用等别的，全部显示，置顶的旧通知也在。 */
    val settled: List<Notification> by derivedStateOf {
        if (focusedSource != null || selectedSources.size == 1) settledNotices(notifications.filter(::inFocus), emptyMap()) else aligned
    }
    /** 翻到的末尾那条：翻一页后没变，就是没翻出能接着看的。 */
    private fun lastShown(): String? = aligned.lastOrNull(::visibleInList)?.link
    var isLoading by mutableStateOf(true); private set
    var isLoadingMore by mutableStateOf(false); private set
    var errorMessage by mutableStateOf<UiText?>(null); private set
    /** 本轮被静默跳过的来源（域名级失败）：告诉用户可能没拉到，不是没人发通知。 */
    var skippedSourceNotice by mutableStateOf<UiText?>(null); private set
    var hasMorePages by mutableStateOf(true); private set
    private var page = 1

    /** 正显示着这组来源上次的第一页，它是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set

    var searchResults by mutableStateOf<List<Notification>?>(null); private set
    var searchLoading by mutableStateOf(false); private set
    var searchNotice by mutableStateOf<UiText?>(null); private set

    /** 每次换来源后的重新加载完成就加一，界面据此滚回顶部。 */
    var reloadGeneration by mutableIntStateOf(0); private set

    /** 一组来源翻到了哪儿。[savedAt] 非空时这份是本机存的上次的，是它的时间。 */
    private class Feed(
        val items: List<Notification>,
        val page: Int,
        val reached: Map<NotificationSource, LocalDate>,
        val savedAt: Long? = null,
    )

    /** 按来源组合缓存：切回去时先显示上次的内容，一条都没拉到时也退回它。 */
    private val cache = mutableMapOf<String, Feed>()
    // 枚举的自然序就是 ordinal 序，只当缓存 map 的键用。
    private val cacheKey: String get() = selectedSources.sorted().joinToString(",")
    val searching get() = searchQuery.isNotBlank()

    /** 首屏、刷新、翻页同属一轮：换来源或刷新就整轮作废，旧来源的页回来既不混进列表、也不写缓存、不改页码。 */
    private val requests = LatestRequest(viewModelScope)

    init {
        readStore.update(todayOnCampus()) { it }
        viewModelScope.launch {
            snapshotFlow { selectedSources }.distinctUntilChanged().collectLatest {
                reload()
            }
        }
        viewModelScope.launch {
            snapshotFlow { searchQuery to cacheKey }.distinctUntilChanged().drop(1).collectLatest { (query, _) -> search(query) }
        }
    }

    fun selectSources(sources: Set<NotificationSource>) {
        if (sources.isNotEmpty()) {
            val added = sources - selectedSources
            if (added.isNotEmpty()) todayOnCampus().let { today -> readStore.update(today) { it.join(added, today) } }
            preferences.putStringSet("sources", sources.map { it.name }.toSet())
            selectedSources = sources.toSet()
            if (focusedSource !in selectedSources) focusedSource = null
            // 分类是各来源自己的，换来源后旧分类大概率没有了
            selectTag(null)
        }
    }

    /**
     * 下拉刷新：照样显示加载态重拉。缓存不先丢——这一轮一条都没拉到（多半断网）时，要靠它把列表留住。
     */
    fun refresh() = restart(showLoading = true)

    fun reload() = restart(showLoading = false)

    private fun restart(showLoading: Boolean) {
        page = 1
        hasMorePages = true
        loadMoreFailed = false
        idlePages = 0
        missed = emptySet()
        isLoadingMore = false
        val key = cacheKey
        cache[key]?.let(::show)
        savedAt = cache[key]?.savedAt
        // 屏上还是上一组来源的：读本机、等第一页期间不能接着翻页，不然两组会混在一起
        if (cache[key] == null) isLoading = true
        requests.restart {
            if (cache[key] == null) pages?.read<List<Notification>>(PAGE_KEY + key)?.let { last ->
                if (!isCurrent || last.value.isEmpty()) return@let
                val feed = Feed(placeUndated(last.value), page = 1, reached = emptyMap(), savedAt = last.at)
                cache[key] = feed
                show(feed)
                savedAt = last.at
                isLoading = false
            }
            load(page = 1, append = false, showLoading = showLoading)
            if (isCurrent) reloadGeneration++
        }
    }

    private fun show(feed: Feed) {
        notifications = feed.items
        reached = feed.reached
    }

    fun retryLoadMore() {
        loadMoreFailed = false
        idlePages = 0
        loadMore()
    }

    fun loadMore() {
        if (searching || isLoading || isLoadingMore || savedAt != null || !hasMorePages || notifications.isEmpty() || !autoLoad) return
        isLoadingMore = true
        idlePages++
        requests.current.launch { load(page = page + 1, append = true) }
    }

    private suspend fun LatestRequest.Round.load(page: Int, append: Boolean, showLoading: Boolean = false) {
        val key = cacheKey
        if (!append && (showLoading || cache[key] == null)) isLoading = true
        errorMessage = null
        // Compose 状态在主线程取好再进 IO：init 里就会走到这里，那时状态还在组合的快照里没提交
        val sources = selectedSources.toList()
        try {
            val fetched = api.merged(sources, page)
            // 换了来源 / 刷新了：这一页属于旧的那一轮，整份丢掉
            if (!isCurrent) return
            skippedSourceNotice = fetched.skipped.takeIf { it.isNotEmpty() }?.let { skipped ->
                UiText.dynamic { lang ->
                    val s = NoticeStrings.of(lang)
                    s.skippedSourcesNotice(skipped.joinToString(s.listSeparator) { it.localizedName(s) })
                }
            }
            if (append) {
                val end = lastShown()
                val before = reached
                // 还在等的几个来源全没取到，多半是断网，不算哪一个的
                if (before.size <= 1 || !fetched.skipped.containsAll(before.keys)) {
                    reached = advanceReached(before, fetched, missed)
                    missed = fetched.skipped
                }
                if (fetched.nothingFetched()) {
                    loadMoreFailed = true
                    return
                }
                val seen = notifications.mapTo(HashSet()) { it.link }
                val fresh = placeUndated(fetched.items, before).filter { it.link !in seen }
                notifications = notifications + fresh
                // 还在等的来源这一页没取到，不算翻完
                hasMorePages = (fetched.hasMore && fresh.isNotEmpty()) || fetched.skipped.any { it in reached }
                if (!hasMorePages) reached = emptyMap()
                if (lastShown() != end) idlePages = 0
            } else if (fetched.nothingFetched()) {
                // 一条都没拉到、又有来源失败（多半断网）：别拿空页把列表和缓存冲掉，有上次的就留着
                val kept = cache[key]
                notifications = kept?.items.orEmpty()
                reached = kept?.reached.orEmpty()
                if (kept == null) {
                    errorMessage = skippedSourceNotice ?: UiText.dynamic { lang -> NoticeStrings.of(lang).errorLoadNoticesFallback }
                } else {
                    this@NotificationViewModel.page = kept.page
                }
                hasMorePages = kept != null
                return
            } else {
                notifications = placeUndated(fetched.items)
                reached = fetched.reached
                hasMorePages = fetched.hasMore
            }
            cache[key] = Feed(notifications, page, reached)
            this@NotificationViewModel.page = page
            if (!append) {
                savedAt = null
                pages?.write(PAGE_KEY + key, notifications.take(MAX_SAVED))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isCurrent) return
            if (append) loadMoreFailed = true else errorMessage = FriendlyError.uiText(e) { NoticeStrings.of(it).actionLoadNotices }
        } finally {
            // 只有当前这一轮能收起加载态：旧轮结束时新轮可能还在加载
            if (isCurrent) {
                isLoading = false
                isLoadingMore = false
            }
        }
    }

    /** 各站自己的检索查全站；结果回来之前界面先用本地已加载里的匹配顶着。 */
    private suspend fun search(query: String) {
        searchResults = null
        searchNotice = null
        val kw = query.trim()
        if (kw.isEmpty()) { searchLoading = false; return }
        searchLoading = true
        delay(500)
        try {
            val sources = selectedSources.toList()
            val r = api.search(sources, kw)
            searchResults = placeUndated(r.items)
            searchNotice = r.skipped.takeIf { it.isNotEmpty() }?.let { skipped ->
                UiText.dynamic { lang ->
                    val s = NoticeStrings.of(lang)
                    s.searchSkippedSourcesNotice(skipped.joinToString(s.listSeparator) { it.localizedName(s) })
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            searchNotice = UiText.dynamic { lang ->
                val s = NoticeStrings.of(lang)
                s.searchFailedLocalFallback(FriendlyError.of(e, s.actionSiteSearch, lang))
            }
        } finally {
            searchLoading = false
        }
    }
}

/** 连续几页没让列表末尾变长就停下自动翻页。 */
private const val MAX_IDLE_PAGES = 5

/** 当前已加载通知里出现过的分类，多的排前面。 */
internal fun noticeTagOptions(notices: List<Notification>): List<String> =
    notices.flatMap { it.tags }.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }

private const val PAGE_KEY = "notices_"
private const val MAX_SAVED = 60
