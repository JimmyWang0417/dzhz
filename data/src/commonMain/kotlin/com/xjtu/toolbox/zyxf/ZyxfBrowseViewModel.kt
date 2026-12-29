package com.xjtu.toolbox.zyxf

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.agent.AgentInsightHub
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.SelfTodoStore
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.ZyxfUsage
import kotlinx.coroutines.*

data class Crumb(val id: Int, val name: String)

const val DOWNLOADING = "downloading"
internal const val ZYXF_DOWNLOAD_FAILED = "failed"
const val ZYXF_DOWNLOADED = "downloaded"
private const val TAG = "ZyxfBrowse"

/** 学辅页在各端的差异：下载落哪儿、有没有系统分享。 */
interface ZyxfBrowseHost {

    val saver: ZyxfSaver
    fun saverFor(entry: ZyxfApi.Entry): ZyxfSaver = saver
    /** null 表示无法读取下载列表。 */
    fun downloadedFiles(): List<ZyxfLocalFile>? = emptyList()
    fun openDownloaded(ref: String): Boolean = false
    /** 等待系统打开结果，同步宿主直接复用原接口。 */
    suspend fun awaitOpenDownloaded(ref: String): Boolean = openDownloaded(ref)
    /** 账号绑定的宿主可在切号后拒绝继续处理打开结果。 */
    fun isCurrent(): Boolean = true
    fun notifyDownloadComplete() = Unit

    /** 把一份已下载的资料（[ref] 见 [ZyxfSaver.save]）交给系统分享；null = 这一端没有「分享」。 */
    val share: ((entry: ZyxfApi.Entry, ref: String) -> Unit)?
}

data class ZyxfLocalFile(val id: Int?, val name: String, val size: Long, val ref: String)

internal enum class ZyxfLocalOpenResult { OPENED, NO_VERIFIED_COPY, FAILED, IGNORED }

/** 仲英学辅资料站：目录栈浏览、检索、排序、下载。每次只跑一个加载，新的顶掉旧的。 */
class ZyxfBrowseViewModel(private val host: ZyxfBrowseHost) : ViewModel() {

    /** 这一端有没有「分享」（长按菜单据此画那一行）。 */
    val canShare: Boolean get() = host.share != null

    /** 目录栈。栈底是根目录，用于面包屑和返回。 */
    val stack = mutableStateListOf(Crumb(0, DataStrings.current.zyxfRootName))
    var entries by mutableStateOf<List<ZyxfApi.Entry>>(emptyList()); private set

    /** 各目录上次拉到的内容（目录 ID → 列表）：进出文件夹时两页同时在画，退出的那页和退回去的那页都从这里取，不用等网络。 */
    private val listings = mutableStateMapOf<Int, List<ZyxfApi.Entry>>()

    fun listingOf(folder: Int): List<ZyxfApi.Entry>? = listings[folder]
    var loading by mutableStateOf(true); private set
    var error by mutableStateOf<String?>(null); private set

    var query by mutableStateOf(""); private set
    var searching by mutableStateOf(false); private set
    var truncated by mutableStateOf(false); private set

    // 排序跟网页版一致：默认是管理员手工排的顺序，再点同一项翻转升降序
    var sort by mutableStateOf(ZyxfApi.Sort.MANUAL); private set
    var desc by mutableStateOf(false); private set

    /** 每个文件的下载状态，key 是文件 ID。 */
    private val downloadState = mutableStateMapOf<Int, String>()
    private val savedInSession = mutableStateMapOf<Int, String>()
    private var localFiles by mutableStateOf(emptyList<ZyxfLocalFile>())
    private val openingDownloads = mutableSetOf<Int>()

    suspend fun refreshDownloadedFiles() {
        val beforeRefresh = savedInSession.toMap()
        localFiles = withContext(Dispatchers.IO) { host.downloadedFiles() } ?: return
        for ((id, ref) in beforeRefresh) {
            if (savedInSession[id] == ref) savedInSession.remove(id)
        }
    }

    private fun verifiedDownloadRef(entry: ZyxfApi.Entry): String? =
        savedInSession[entry.id] ?: localFiles.firstOrNull { it.id == entry.id }?.ref

    fun downloadLocation(entry: ZyxfApi.Entry): String? =
        verifiedDownloadRef(entry) ?: localFiles.singleOrNull {
            it.id == null && it.size > 0 && it.size == entry.sizeBytes && it.name == entry.name
        }?.ref

    fun stateFor(entry: ZyxfApi.Entry): String? =
        downloadState[entry.id] ?: downloadLocation(entry)?.let { ZYXF_DOWNLOADED }

    internal fun isOpeningDownloaded(entry: ZyxfApi.Entry): Boolean = entry.id in openingDownloads

    internal suspend fun openDownloaded(entry: ZyxfApi.Entry): ZyxfLocalOpenResult {
        currentCoroutineContext().ensureActive()
        if (!host.isCurrent() || !openingDownloads.add(entry.id)) return ZyxfLocalOpenResult.IGNORED
        try {
            val ref = verifiedDownloadRef(entry) ?: return ZyxfLocalOpenResult.NO_VERIFIED_COPY
            val opened = host.awaitOpenDownloaded(ref)
            currentCoroutineContext().ensureActive()
            if (!host.isCurrent()) return ZyxfLocalOpenResult.IGNORED
            if (opened) return ZyxfLocalOpenResult.OPENED
            if (savedInSession[entry.id] == ref) savedInSession.remove(entry.id)
            localFiles = localFiles.filterNot { it.ref == ref }
            return ZyxfLocalOpenResult.FAILED
        } finally {
            openingDownloads.remove(entry.id)
        }
    }

    /** 学期总结用的本机计数（后台写盘）：用了几次，这一份属于哪个顶层目录（课程或类别）。 */
    private fun recordUse(entry: ZyxfApi.Entry, kind: String) {
        val top = entry.path.ifBlank { location() }.substringBefore('/').trim()
        val account = com.xjtu.toolbox.account.AccountContext.activeAccountId
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                ZyxfUsage.add(kind, account = account)
                if (top.isNotEmpty()) ZyxfUsage.add("course:$top", account = account)
            }
        }
    }

    private var job: Job? = null
    private var searchJob: Job? = null
    private var searchedQuery: String? = null
    private var started = false

    /**
     * 第一次真正上屏时才拉目录。
     *
     * ViewModel 现在建在宿主层（学辅 tab 的顶栏要读 query），不能再在 `init` 里请求：
     * 应用启动/常驻 tab 里建了实例但用户没点进学辅时，不该白打一次按 IP 限流的资料站接口。
     */
    fun ensureStarted() {
        if (started) return
        started = true
        reload()
    }

    /** 重新拉当前目录（或重跑当前检索）。 */
    fun reload() {
        if (searching) return runSearch(force = true)
        // 参数在调用线程上取好再交给 IO：ViewModel 是在组合里建的，那一刻 stack 还只在组合的
        // 快照里，IO 线程读全局快照看到的是空列表，stack.last() 直接抛「List is empty.」
        val folder = stack.last().id
        val sort = sort
        val desc = desc
        load(folder) { ZyxfApi.listFolder(folder, sort, desc) to false }
    }

    private fun load(folder: Int? = null, fetch: suspend () -> Pair<List<ZyxfApi.Entry>, Boolean>) {
        job?.cancel()
        loading = true
        error = null
        job = viewModelScope.launch {
            try {
                val (list, cut) = withContext(Dispatchers.IO) { fetch() }
                entries = list
                truncated = cut
                if (folder != null) listings[folder] = list
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "load failed", e)
                // 服务端的 {"error": "..."} 是中文，原样给；其余异常的英文消息用户看不懂，换成人话
                error = if (e is ZyxfApi.ServerError) e.message else if (searching) DataStrings.current.zyxfSearchFailed else DataStrings.current.zyxfConnectFailed
            }
            loading = false
        }
    }

    fun openFolder(entry: ZyxfApi.Entry) {
        cancelPendingSearch()
        searchedQuery = null
        query = ""
        searching = false
        stack.add(Crumb(entry.id, entry.name))
        entries = listings[entry.id].orEmpty()
        reload()
    }

    fun goTo(index: Int) {
        if (index >= stack.lastIndex) return
        cancelPendingSearch()
        searchedQuery = null
        while (stack.lastIndex > index) stack.removeAt(stack.lastIndex)
        query = ""
        searching = false
        entries = listings[stack.last().id].orEmpty()
        reload()
    }

    fun updateQuery(value: String) {
        if (query == value) return
        query = value
        searchJob?.cancel()
        job?.cancel() // 输入已经变化，不让旧响应覆盖新查询。
        searchedQuery = null // 取消中的查询没有完整结果，重新输回同一词也必须可重试。
        loading = false
        if (value.isBlank()) { clearSearch(); return }
        searchJob = viewModelScope.launch {
            kotlinx.coroutines.delay(500)
            searchJob = null
            runSearch()
        }
    }

    fun cancelPendingSearch() { searchJob?.cancel(); searchJob = null }

    fun runSearch(force: Boolean = false) {
        cancelPendingSearch()
        val q = query.trim()
        if (q.isEmpty()) { clearSearch(); return }
        if (!force && searching && searchedQuery == q && error == null) return
        searching = true
        searchedQuery = q
        load { ZyxfApi.search(q).let { it.entries to it.truncated } }
    }

    fun clearSearch() {
        cancelPendingSearch()
        searchedQuery = null
        query = ""
        searching = false
        reload()
    }

    /** 再点当前项＝翻转方向，换一项＝切字段并回到默认方向（时间默认新的在前）。 */
    fun pickSort(picked: ZyxfApi.Sort) {
        if (picked == ZyxfApi.Sort.MANUAL) {
            // 「默认」没有方向：已经默认时再点不做事，也不白发一次目录请求
            if (sort == ZyxfApi.Sort.MANUAL) return
            sort = ZyxfApi.Sort.MANUAL
            desc = false
            reload()
            return
        }
        if (picked == sort) desc = !desc else { sort = picked; desc = picked == ZyxfApi.Sort.TIME }
        reload()
    }

    private val prefs = keyValueStore("zyxf_browse")

    /** 列表视图（#199）：一项一行，像官网；false = 文件夹两列卡片。记住用户的选择。 */
    var listView by mutableStateOf(prefs.getBoolean("list_view", false)); private set

    fun toggleView() {
        listView = !listView
        prefs.putBoolean("list_view", listView)
    }

    /** 长按菜单里「位置」一栏：浏览目录时取面包屑。 */
    fun location(): String = stack.drop(1).joinToString("/") { it.name }

    /** 下载这一份；[then] 在落盘成功后拿到引用（手机 uri / 桌面路径）。 */
    fun download(entry: ZyxfApi.Entry, then: ((ref: String) -> Unit)? = null) {
        viewModelScope.launch {
            if (downloadState[entry.id] == DOWNLOADING) return@launch
            downloadState[entry.id] = DOWNLOADING
            val saved = try {
                withContext(Dispatchers.IO) { ZyxfApi.download(host.saverFor(entry), entry.id) }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w(TAG, "Failed to download file ${entry.id}", error)
                null
            } finally {
                downloadState.remove(entry.id)
            }
            if (saved == null) {
                downloadState[entry.id] = ZYXF_DOWNLOAD_FAILED
            } else {
                savedInSession[entry.id] = saved.ref
                recordUse(entry, "download")
                host.notifyDownloadComplete()
                then?.invoke(saved.ref)
            }
        }
    }

    /** 长按「分享」：下载选中的资料，再交给系统分享。 */
    fun share(entry: ZyxfApi.Entry) {
        val send = host.share ?: return
        download(entry) { ref -> send(entry, ref) }
    }

    /** 长按「加入待办」：当收藏用，待办里写清在哪能找到。 */
    fun addTodo(entry: ZyxfApi.Entry): Boolean {
        val where = entry.path.ifBlank { location() }
        val s = DataStrings.current
        return SelfTodoStore.create(
            title = if (entry.isFolder) s.zyxfTodoFolderTitle(entry.name) else s.zyxfTodoFileTitle(entry.name),
            content = if (where.isNotEmpty()) s.zyxfTodoContentWhere(where) else s.zyxfTodoContentDefault,
        ) != null
    }

    /** 长按「小岱解读」：新开一个对话发给小岱。 */
    fun askPidai(entry: ZyxfApi.Entry) {
        val s = DataStrings.current
        AgentInsightHub.insights.ask(
            if (entry.isFolder) s.zyxfAskFolderPrompt(entry.name, entry.id)
            else s.zyxfAskFilePrompt(entry.name, entry.id),
            null,
        )
    }
}
