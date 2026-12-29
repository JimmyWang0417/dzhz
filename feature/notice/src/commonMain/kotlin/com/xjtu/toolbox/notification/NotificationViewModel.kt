package com.xjtu.toolbox.notification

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
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.localizedName
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore

/**
 * 通知：来源多选、合并分页与站内搜索。
 * 选择项由界面直接改，这里监听变化：来源变了重新加载，搜索词停手 0.5 秒后查全站。
 */
internal class NotificationViewModel(
    private val api: NoticeSource,
    private val preferences: KeyValueStore = keyValueStore("notification_sources" + AccountContext.safeSuffix()),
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
        tagPagesLoaded = 0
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

    suspend fun keywordSuggestions(title: String): List<String> {
        val cachedTitles = cache.values.flatten().map { it.title } + searchResults.orEmpty().map { it.title }
        return withContext(Dispatchers.Default) { suggestNoticeKeywords(title, cachedTitles) }
    }

    /**
     * 顶部来源条里点中的那一个：只在已加载的合并结果里筛，不重新拉（#544）。null = 全部来源。
     * 不落盘：下次进来回到「全部」。
     */
    var focusedSource by mutableStateOf<NotificationSource?>(null); private set

    fun focusSource(source: NotificationSource?) {
        focusedSource = source?.takeIf { it in selectedSources }
        tagPagesLoaded = 0
    }

    fun passesRules(n: Notification): Boolean = rules[n.source]?.accepts(n.title) ?: true
    fun inFocus(n: Notification): Boolean = focusedSource.let { it == null || n.source == it }
    fun visibleInList(n: Notification): Boolean = passesRules(n) && inFocus(n) && selectedTag.let { it == null || it in n.tags }

    /**
     * 有分类或规则在筛时，连续自动翻了几页都没翻出能显示的。
     * 冷门分类、严格的规则可能翻遍全站都凑不满一屏，要有个头。
     */
    private var tagPagesLoaded by mutableIntStateOf(0)
    private val filtering: Boolean get() = selectedTag != null || rulesActive || focusedSource != null
    val tagAutoLoad: Boolean get() = !loadMoreFailed && (!filtering || tagPagesLoaded < MAX_TAG_PAGES)
    /** 上一次翻页没拉到：停下自动翻页，列表末尾给「重试」，不当成翻到底了。 */
    var loadMoreFailed by mutableStateOf(false); private set

    fun selectTag(tag: String?) {
        selectedTag = tag
        tagPagesLoaded = 0
    }

    /** 自动翻页到头后，用户点「继续往前找」。 */
    fun keepLookingForTag() {
        tagPagesLoaded = 0
    }

    var notifications by mutableStateOf<List<Notification>>(emptyList()); private set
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

    /** 按来源组合缓存：切回去时先显示上次的内容。 */
    private val cache = mutableMapOf<String, List<Notification>>()
    /** 与 [cache] 同步：缓存里那份列表翻到了第几页。一条都没拉到、退回缓存时页码跟着退回，翻页才接得上。 */
    private val cachedPages = mutableMapOf<String, Int>()
    /** 与 [cache] 同步：缓存里那份还是本机存的上次的，它是什么时候的；取到新的就去掉。 */
    private val cachedSavedAt = mutableMapOf<String, Long>()
    // 枚举的自然序就是 ordinal 序，只当缓存 map 的键用。
    private val cacheKey: String get() = selectedSources.sorted().joinToString(",")
    val searching get() = searchQuery.isNotBlank()

    /** 首屏、刷新、翻页同属一轮：换来源或刷新就整轮作废，旧来源的页回来既不混进列表、也不写缓存、不改页码。 */
    private val requests = LatestRequest(viewModelScope)

    init {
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
        isLoadingMore = false
        val key = cacheKey
        cache[key]?.let { notifications = it }
        savedAt = cachedSavedAt[key]
        // 屏上还是上一组来源的：读本机、等第一页期间不能接着翻页，不然两组会混在一起
        if (cache[key] == null) isLoading = true
        requests.restart {
            if (cache[key] == null) pages?.read<List<Notification>>(PAGE_KEY + key)?.let { last ->
                if (!isCurrent || last.value.isEmpty()) return@let
                cache[key] = last.value
                cachedPages[key] = 1
                cachedSavedAt[key] = last.at
                notifications = last.value
                savedAt = last.at
                isLoading = false
            }
            load(page = 1, append = false, showLoading = showLoading)
            if (isCurrent) reloadGeneration++
        }
    }

    fun retryLoadMore() {
        loadMoreFailed = false
        loadMore()
    }

    fun loadMore() {
        if (searching || isLoading || isLoadingMore || savedAt != null || !hasMorePages || notifications.isEmpty() || !tagAutoLoad) return
        isLoadingMore = true
        if (filtering) tagPagesLoaded++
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
            if (append && fetched.nothingFetched()) {
                loadMoreFailed = true
                return
            }
            if (append) {
                val seen = notifications.mapTo(HashSet()) { it.link }
                val fresh = fetched.items.filter { it.link !in seen }
                if (fresh.isEmpty()) {
                    hasMorePages = false
                } else {
                    notifications = notifications + fresh
                    hasMorePages = fetched.hasMore
                    if (fresh.any(::visibleInList)) tagPagesLoaded = 0
                }
            } else if (fetched.nothingFetched()) {
                // 一条都没拉到、又有来源失败（多半断网）：别拿空页把列表和缓存冲掉，有上次的就留着
                val kept = cache[key]
                notifications = kept.orEmpty()
                if (kept == null) {
                    errorMessage = skippedSourceNotice ?: UiText.dynamic { lang -> NoticeStrings.of(lang).errorLoadNoticesFallback }
                } else {
                    this@NotificationViewModel.page = cachedPages[key] ?: 1
                }
                hasMorePages = kept != null
                return
            } else {
                notifications = fetched.items
                hasMorePages = fetched.hasMore
            }
            cache[key] = notifications
            cachedPages[key] = page
            this@NotificationViewModel.page = page
            if (!append) {
                savedAt = null
                cachedSavedAt.remove(key)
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
            searchResults = r.items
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

/** 筛选时连续几页没翻出能显示的就停下自动翻页。 */
private const val MAX_TAG_PAGES = 5

/** 当前已加载通知里出现过的分类，多的排前面。 */
internal fun noticeTagOptions(notices: List<Notification>): List<String> =
    notices.flatMap { it.tags }.groupingBy { it }.eachCount().entries
        .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
        .map { it.key }

private const val PAGE_KEY = "notices_"
private const val MAX_SAVED = 60
