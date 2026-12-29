package com.xjtu.toolbox.community

// 改编自 JoyinJoester/Etoile（GPL-3.0）：github/feature/discussions/DiscussionsViewModel.kt

import androidx.lifecycle.ViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.community.l10n.CommunityStrings
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

data class DiscussionsUiState(
    val items: List<GithubDiscussion> = emptyList(),
    val categories: List<GithubDiscussionCategory> = emptyList(),
    val repositoryId: String? = null,
    val nextCursor: String? = null,
    val loading: Boolean = false,
    /** 当前筛选条件下拉到过一次了，没有帖子也算。 */
    val loaded: Boolean = false,
    val loadError: Boolean = false,
    val categoriesError: Boolean = false,
    val submitting: Boolean = false,
    val submitError: Boolean = false,
    val title: String = "",
    val body: String = "",
    val categoryId: String? = null,
    /** 选中的分区，空为全部讨论。 */
    val sections: Set<DiscussionSection> = emptySet(),
    /** 在所选分区里再按哪个分类筛选，null 为不限。 */
    val filter: String? = null,
    val stateFilter: DiscussionStateFilter = DiscussionStateFilter.OPEN,
    val sort: DiscussionSort = DiscussionSort.UPDATED,
    /** 只看这个作者的帖子，null 为不限。 */
    val author: String? = null,
    /** 当前用户对仓库的权限，列表加载后才知道；未知时按普通用户处理。 */
    val viewerPermission: String? = null,
    /** 刚发布失败时 GitHub 给的原因（例如该分类只有维护者能发帖）。 */
    val submitMessage: String? = null,
    val submitMessageText: UiText? = null,
    val composing: Boolean = false,
    val created: GithubDiscussion? = null
) {
    val resolvedSubmitMessage: String? get() = submitMessageText?.resolve() ?: submitMessage
    /** 列表限定在哪些分类里，空为不限。 */
    internal fun scope(): List<GithubDiscussionCategory> {
        if (filter != null) return categories.filter { it.id == filter }
        if (sections.isEmpty()) return emptyList()
        val selected = discussionSections(categories).filterKeys { it in sections }.values.flatten()
        return if (selected.size == categories.distinctBy { it.id }.size) emptyList() else selected
    }
}

/** 讨论分类本地缓存：进页先读缓存立刻可用，后台静默拉取后覆盖（#1018）。 */
interface DiscussionCategoryCache {
    fun load(owner: String, name: String): List<GithubDiscussionCategory>
    fun save(owner: String, name: String, categories: List<GithubDiscussionCategory>)
}

/** 不落盘的空缓存，测试默认使用。 */
object NoopDiscussionCategoryCache : DiscussionCategoryCache {
    override fun load(owner: String, name: String): List<GithubDiscussionCategory> = emptyList()
    override fun save(owner: String, name: String, categories: List<GithubDiscussionCategory>) = Unit
}

/** 基于 [KeyValueStore] 的分类缓存实现，按 `owner/name` 分键存为 JSON 数组。 */
class KeyValueDiscussionCategoryCache(
    private val store: KeyValueStore = keyValueStore("community_categories"),
) : DiscussionCategoryCache {
    override fun load(owner: String, name: String): List<GithubDiscussionCategory> {
        val raw = store.getString(key(owner, name)) ?: return emptyList()
        val arr = runCatching { AppJson.parseToJsonElement(raw).jsonArray }.getOrNull() ?: return emptyList()
        return arr.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val id = obj["id"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val title = obj["name"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank) ?: return@mapNotNull null
            val acceptsAnswers = obj["acceptsAnswers"]?.jsonPrimitive?.booleanOrNull ?: false
            val slug = obj["slug"]?.jsonPrimitive?.content.orEmpty()
            GithubDiscussionCategory(id = id, name = title, acceptsAnswers = acceptsAnswers, slug = slug)
        }
    }

    override fun save(owner: String, name: String, categories: List<GithubDiscussionCategory>) {
        if (categories.isEmpty()) return
        val arr = buildJsonArray {
            categories.forEach { category ->
                add(buildJsonObject {
                    put("id", category.id)
                    put("name", category.name)
                    put("acceptsAnswers", category.acceptsAnswers)
                    put("slug", category.slug)
                })
            }
        }
        store.putString(key(owner, name), arr.toString())
    }

    private fun key(owner: String, name: String) = "categories:$owner/$name"
}

class DiscussionsViewModel(
    private val owner: String,
    private val name: String,
    private val repository: GithubDiscussionsRepository,
    private val savedState: SavedStateHandle = SavedStateHandle(),
    accountId: Long? = null,
    private val categoryCache: DiscussionCategoryCache = NoopDiscussionCategoryCache,
) : ViewModel() {
    private val draftScope = "$accountId:$owner/$name"
    private val mutable = MutableStateFlow(restoreDraft())
    val state = mutable.asStateFlow()
    private var loadJob: Job? = null
    /** Only edits received since the current page request started. null marks removal. */
    private val duringLoad = mutableMapOf<String, GithubDiscussion?>()
    private var categoriesJob: Job? = null
    private var createJob: Job? = null
    /** 正在提交点赞请求的帖子 ID，避免连点造成并发翻转。 */
    private val reactingIds = mutableSetOf<String>()

    init { load(); loadCategories() }

    private fun restoreDraft(): DiscussionsUiState {
        val cachedCategories = categoryCache.load(owner, name)
        if (savedState.get<String>("discussion.scope") != draftScope) {
            savedState["discussion.draft"] = arrayListOf<String>()
            savedState["discussion.composing"] = false
            savedState["discussion.scope"] = draftScope
            return DiscussionsUiState(categories = cachedCategories)
        }
        val draft = savedState.get<ArrayList<String>>("discussion.draft").orEmpty()
        return DiscussionsUiState(
            categories = cachedCategories,
            title = draft.getOrNull(0).orEmpty().take(256),
            body = draft.getOrNull(1).orEmpty().take(65536),
            categoryId = draft.getOrNull(2)?.takeIf(String::isNotEmpty),
            composing = savedState["discussion.composing"] ?: false
        )
    }

    private fun saveDraft() {
        val current = mutable.value
        savedState["discussion.scope"] = draftScope
        savedState["discussion.draft"] = arrayListOf(current.title, current.body, current.categoryId.orEmpty())
        savedState["discussion.composing"] = current.composing
    }

    fun setComposing(value: Boolean) {
        if (mutable.value.submitting) return
        mutable.update { it.copy(composing = value) }
        saveDraft()
    }

    private fun DiscussionsUiState.listQuery(): DiscussionQuery {
        val scope = scope()
        // 单个分类的普通列表按 ID 查，按作者或多个分类查要走搜索，用分类名称
        val search = author != null || scope.size > 1
        return DiscussionQuery(
            categoryId = scope.singleOrNull()?.id?.takeUnless { search },
            categoryNames = if (search) scope.map { it.name } else emptyList(),
            state = stateFilter,
            sort = sort,
            author = author,
        )
    }

    /**
     * 新帖会不会出现在当前这份列表里：分类范围、作者、开启/关闭三样都要对得上。
     * 两种排序（最近更新、最新发布）下新帖都排在置顶之后的第一位，不用再看排序。
     */
    private fun DiscussionsUiState.admits(post: GithubDiscussion): Boolean {
        val scope = scope()
        return (scope.isEmpty() || scope.any { it.id == post.category.id }) &&
            (author == null || author.equals(post.author, ignoreCase = true)) &&
            when (stateFilter) {
                DiscussionStateFilter.OPEN -> !post.closed
                DiscussionStateFilter.CLOSED -> post.closed
                DiscussionStateFilter.ALL -> true
            }
    }

    fun load(more: Boolean = false) {
        val current = mutable.value
        if (current.loading || (more && current.nextCursor == null)) return
        val cursor = if (more) current.nextCursor else null
        duringLoad.clear()
        mutable.update { it.copy(loading = true, loadError = false) }
        loadJob = viewModelScope.launch {
            val result = repository.list(owner, name, cursor, current.listQuery())
            if (!isActive) return@launch
            result.fold(onSuccess = { page ->
                val incoming = page.items.mapNotNull { item ->
                    if (item.id !in duringLoad) item
                    else duringLoad[item.id]?.copy(pinned = item.pinned)
                }
                mutable.update { it.copy(loading = false, loaded = true, repositoryId = page.repositoryId,
                    viewerPermission = page.viewerPermission ?: it.viewerPermission,
                    items = (if (more) it.items + incoming else incoming).distinctBy(GithubDiscussion::id),
                    nextCursor = page.nextCursor?.takeUnless { next -> next == cursor }) }
            }, onFailure = { mutable.update { it.copy(loading = false, loadError = true) } })
            duringLoad.clear()
        }
    }

    /** 改了任一筛选条件：丢掉旧结果，从头加载。 */
    private fun refilter(change: (DiscussionsUiState) -> DiscussionsUiState) {
        loadJob?.cancel()
        mutable.update { change(it).copy(items = emptyList(), nextCursor = null, loading = false, loaded = false) }
        load()
    }

    /** 选分类；还没选分区时顺带进入该分类所在的分区。 */
    fun selectFilter(categoryId: String?) {
        val state = mutable.value
        if (state.filter == categoryId) return
        val sections = state.sections.ifEmpty {
            discussionSections(state.categories).filterValues { list -> list.any { it.id == categoryId } }.keys
        }
        navigate(state.copy(sections = sections, filter = categoryId))
    }

    fun selectSections(value: Set<DiscussionSection>) {
        val state = mutable.value
        if (state.sections != value) navigate(state.copy(sections = value, filter = null))
    }

    /** 查询没变（如勾满所有分区等于全部）就只换选中态，不重新加载。 */
    private fun navigate(updated: DiscussionsUiState) {
        if (updated.listQuery() != mutable.value.listQuery()) refilter { updated } else mutable.value = updated
    }

    fun selectState(value: DiscussionStateFilter) {
        if (mutable.value.stateFilter != value) refilter { it.copy(stateFilter = value) }
    }

    fun selectSort(value: DiscussionSort) {
        if (mutable.value.sort != value) refilter { it.copy(sort = value) }
    }

    fun selectAuthor(login: String?) {
        if (mutable.value.author != login) refilter { it.copy(author = login) }
    }

    /** 帖子被删了：从列表里拿掉。 */
    fun remove(id: String) {
        if (mutable.value.loading) duringLoad[id] = null
        mutable.update { state -> state.copy(items = state.items.filterNot { it.id == id }) }
    }

    /** 详情页里点赞、回复、编辑后，把最新的帖子写回列表。 */
    fun replace(discussion: GithubDiscussion) {
        if (!mutable.value.admits(discussion)) return remove(discussion.id)
        if (mutable.value.loading) duringLoad[discussion.id] = discussion
        // 详情接口不提供置顶状态，由列表接口决定帖子所在的分组。
        mutable.update { state ->
            state.copy(items = state.items.map { item ->
                if (item.id == discussion.id) discussion.copy(pinned = item.pinned) else item
            })
        }
    }

    /** 列表页直接点赞 / 取消赞：先本地乐观更新，请求失败再回滚。 */
    fun toggleLike(discussionId: String) {
        if (discussionId in reactingIds) return
        val target = mutable.value.items.firstOrNull { it.id == discussionId } ?: return
        if (!target.canReact) return
        val add = !target.reactions.mine(LIKE)
        val previous = target.reactions
        val optimistic = previous.toggled(LIKE)
        reactingIds += discussionId
        replace(target.copy(reactions = optimistic))
        viewModelScope.launch {
            try {
                val result = repository.react(discussionId, LIKE, add)
                if (result.isFailure && isActive) {
                    val item = mutable.value.items.firstOrNull { it.id == discussionId }
                    if (item != null && item.reactions == optimistic) replace(item.copy(reactions = previous))
                }
            } finally {
                reactingIds -= discussionId
            }
        }
    }

    fun loadCategories() {
        if (categoriesJob?.isActive == true) return
        categoriesJob = viewModelScope.launch {
            val result = repository.categories(owner, name)
            if (!isActive) return@launch
            result.fold(onSuccess = { categories ->
                categoryCache.save(owner, name, categories)
                val current = mutable.value
                val filter = current.filter?.takeIf { id -> categories.any { it.id == id } }
                val available = discussionSections(categories).keys
                navigate(current.copy(
                    categories = categories, categoriesError = false, filter = filter,
                    sections = current.sections.filterTo(linkedSetOf()) { it in available },
                ))
            }, onFailure = {
                // 有缓存时后台静默刷新失败不标错，继续使用缓存分类
                mutable.update { it.copy(categoriesError = it.categories.isEmpty()) }
            })
        }
    }

    fun edit(title: String, body: String, categoryId: String?) {
        if (mutable.value.submitting || title.length > 256 || body.length > 65536) return
        mutable.update { it.copy(title = title, body = body, categoryId = categoryId, submitError = false, submitMessage = null, submitMessageText = null) }
        saveDraft()
    }

    fun create(attachment: CommunityDeviceAttachment? = null) {
        val current = mutable.value
        if (current.submitting) return
        val repositoryId = current.repositoryId ?: return
        val category = postableCategories(current.categories, current.viewerPermission).firstOrNull { it.id == current.categoryId }
        if (category == null || current.title.isBlank() || current.body.isBlank()) {
            val denied = current.categories.any { it.id == current.categoryId } && category == null
            mutable.update {
                it.copy(
                    submitError = true,
                    submitMessage = null,
                    submitMessageText = if (denied) UiText.dynamic { lang -> CommunityStrings.of(lang).categoryAdminOnly } else null,
                )
            }
            return
        }
        mutable.update { it.copy(submitting = true, submitError = false, submitMessage = null) }
        val body = attachment?.forPublication(category.id, current.body) ?: current.body
        createJob = viewModelScope.launch {
            val result = repository.create(repositoryId, category.id, current.title, body)
            if (!isActive) return@launch
            result.fold(onSuccess = { created ->
                mutable.update { state ->
                    val items = if (state.admits(created)) {
                        val (pinned, rest) = state.items.partition(GithubDiscussion::pinned)
                        pinned + created + rest
                    } else {
                        state.items
                    }
                    state.copy(
                        submitting = false, items = items, created = created,
                        title = "", body = "", categoryId = null, composing = false,
                    )
                }
                saveDraft()
            },
                onFailure = { error -> mutable.update { it.copy(submitting = false, submitError = true,
                    submitMessage = (error as? GithubDiscussionException)?.message) } })
        }
    }

    fun consumeCreated() { mutable.update { it.copy(created = null) } }
}
