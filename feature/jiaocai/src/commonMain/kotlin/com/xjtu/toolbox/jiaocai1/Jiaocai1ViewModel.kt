package com.xjtu.toolbox.jiaocai1

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.jiaocai.retryAfterRelogin
import com.xjtu.toolbox.jiaocai.textbookError
import com.xjtu.toolbox.jiaocai.l10n.JiaocaiStrings
import com.xjtu.toolbox.l10n.UiText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** 教材全文库的浏览态：检索 / 分类树 / 书架列表。 */
class Jiaocai1ViewModel(
    private val source: Jiaocai1Source,
    private val shelfStore: Jiaocai1ShelfStore,
    /** 分类树的落盘缓存；没有就传 null（每次都拉一遍）。 */
    private val cache: Jiaocai1Cache? = null,
) : ViewModel() {

    var keyword by mutableStateOf("")
    var field by mutableStateOf(Jiaocai1SearchField.BOOK_NAME)
    var result by mutableStateOf<Jiaocai1SearchResult?>(null)
    var books by mutableStateOf<List<Jiaocai1Book>>(emptyList())
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var moreFailed by mutableStateOf(false)
    var errorText by mutableStateOf<UiText?>(null)
    val error: String? get() = errorText?.resolve()
    var cls by mutableStateOf("")
    var clsName by mutableStateOf("")
    /** 限定分类的完整链路（从中图法大类到选中的那一类），检索框下面那颗胶囊整条显示。 */
    var clsPath by mutableStateOf<List<Jiaocai1Category>>(emptyList())

    var categoryRoots by mutableStateOf<List<Jiaocai1Category>>(emptyList())
    var categoryPath by mutableStateOf<List<Jiaocai1Category>>(emptyList())
    var categoryLoading by mutableStateOf(false)
    var categoryErrorText by mutableStateOf<UiText?>(null)
    val categoryError: String? get() = categoryErrorText?.resolve()

    /** 原地重新登录教材站点，登上了返回 true；由页面填。书架不需要登录，失效时不能连它一起退掉。 */
    var relogin: suspend () -> Boolean = { false }

    private val _shelf = MutableStateFlow<List<Jiaocai1ShelfRecord>>(emptyList())
    val shelf: StateFlow<List<Jiaocai1ShelfRecord>> = _shelf

    /**
     * 书架取数失败的一句话（见 [Jiaocai1ShelfStore.notices]）；读得回来时为 `null`。
     *
     * 书架栏据此画 `ErrorState` —— 空书架与「没读到」在屏上必须是两件事。
     */
    var shelfError by mutableStateOf<String?>(null)
    private var searchJob: Job? = null
    /** 当前列表的检索条件（关键词、字段、分类）：第 1 页时定下，翻页沿用，不读输入框里没提交的新词。 */
    private var listQuery = Triple("", Jiaocai1SearchField.BOOK_NAME, "")
    private var bound = false

    /** 订阅书架（`observeAll()` 是热流，屏幕上一直挂着）。 */
    fun bind() {
        if (bound) return
        bound = true
        viewModelScope.launch {
            shelfStore.observeAll().collect { _shelf.value = it }
        }
        // 失败通道（默认空流：Android / 桌面那一份从不发）
        viewModelScope.launch {
            shelfStore.notices.collect { shelfError = it.ifBlank { null } }
        }
    }

    fun search(page: Int) {
        if (page > 1 && loading) return   // 新检索还没回来，旧列表不再续页
        if (page == 1) listQuery = Triple(keyword.trim(), field, cls)
        val (kw, f, c) = listQuery
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            if (page == 1) {
                loading = true
                errorText = null
            } else {
                loadingMore = true
            }
            moreFailed = false
            try {
                val r = retryAfterRelogin(relogin) {
                    source.search(
                        keyword = kw,
                        field = f,
                        cls = c,
                        page = page,
                    )
                }
                ensureActive()
                if (page > 1 && r.books.isEmpty()) moreFailed = true
                result = r
                // 服务端翻页或同页偶发返回重复 ssno，去重以免 Lazy 列表 key 冲突闪退（#548）
                books = (if (page == 1) r.books else books + r.books).distinctBy { it.ssno }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 已被取消（新检索顶掉、回到分类树）时，阻塞请求迟到的网络错误不能再写状态盖掉浏览态
                ensureActive()
                if (page == 1) errorText = textbookError(e) { JiaocaiStrings.of(it).actionSearchLibrary }
                else {
                    moreFailed = true
                    // 列表末尾只有通用的重试，登不上的原因另外说一声
                    if (e is SessionExpiredFailure) {
                        com.xjtu.toolbox.platform.showFailure(textbookError(e) { JiaocaiStrings.of(it).actionSearchLibrary }.resolve())
                    }
                }
            } finally {
                // 被新检索顶掉时别把新检索的加载态清了
                if (isActive) {
                    loading = false
                    loadingMore = false
                }
            }
        }
    }

    fun loadCategories() {
        if (categoryRoots.isNotEmpty() || categoryLoading) return
        viewModelScope.launch {
            categoryLoading = true
            categoryErrorText = null
            try {
                val cached = cache?.readCategories(CATEGORY_TTL_MS)?.takeIf { it.isNotEmpty() }
                if (cached != null) {
                    categoryRoots = cached
                } else {
                    val fresh = retryAfterRelogin(relogin) { source.classifyTree() }
                    if (fresh.isNotEmpty()) cache?.writeCategories(fresh)
                    categoryRoots = fresh
                }
                if (categoryRoots.isEmpty()) {
                    categoryErrorText = UiText.dynamic { JiaocaiStrings.of(it).categoryUnavailable }
                }
            } catch (e: Exception) {
                categoryErrorText = textbookError(e) { JiaocaiStrings.of(it).actionLoadCategories }
            } finally {
                categoryLoading = false
            }
        }
    }

    fun reloadCategories() {
        categoryRoots = emptyList()
        loadCategories()
    }

    fun pickCategory(node: Jiaocai1Category) {
        cls = node.id
        clsName = node.name
        // 选的那一刻把整条链路记下：「查看本类图书」时 node 就是路径末尾，点叶子时 node 是路径的下一层
        clsPath = if (categoryPath.lastOrNull()?.id == node.id) categoryPath else categoryPath + node
        keyword = ""
        search(1)
    }

    /** 点限定胶囊的链路：取消限定，回到分类树里选中那一类所在的那一层，换个兄弟类看看。 */
    fun browseClsLevel() {
        val path = clsPath
        // 不走 clearCls()：那边关键词不空会再检索一次、也不清错误，分类树就出不来。这里只回到浏览态
        searchJob?.cancel()
        cls = ""
        clsName = ""
        clsPath = emptyList()
        keyword = ""
        result = null
        books = emptyList()
        errorText = null
        loading = false
        loadingMore = false
        moreFailed = false
        categoryPath = path.dropLast(1).let { parent -> if (path.lastOrNull()?.children?.isNotEmpty() == true) path else parent }
    }

    /** 取消分类限定。 */
    fun clearCls() {
        cls = ""
        clsName = ""
        clsPath = emptyList()
        if (keyword.isNotBlank()) {
            search(1)
        } else {
            result = null
            books = emptyList()
        }
    }

    fun changeField(next: Jiaocai1SearchField) {
        field = next
        if (books.isNotEmpty() || keyword.isNotBlank() || cls.isNotBlank()) search(1)
    }

    /** 移出书架：先丢本地数据再删行，中断时行还在、可以再移一次，不会留下没人认领的文件。 */
    suspend fun removeFromShelf(ssno: String) {
        if (!source.removeBook(ssno) { shelfStore.delete(ssno) }) {
            com.xjtu.toolbox.platform.showBriefMessage(JiaocaiStrings.current.removeBookFileFailed)
        }
    }

    /** 书架栏的「重试」：把那一句话清掉，再让存储那一端去取一份（见 [Jiaocai1ShelfStore.refresh]）。 */
    fun reloadShelf() {
        shelfError = null
        viewModelScope.launch { shelfStore.refresh() }
    }
}

/** 分类树的落盘缓存端口。 */
interface Jiaocai1Cache {

    /** 命中且未超过 [maxAgeMs] 就给分类树；否则 null。 */
    fun readCategories(maxAgeMs: Long): List<Jiaocai1Category>?

    /** 写回分类树（实现方自己决定落哪儿、怎么序列化）。 */
    fun writeCategories(items: List<Jiaocai1Category>)
}

private const val CATEGORY_TTL_MS = 30L * 24 * 60 * 60 * 1000L
