package com.xjtu.toolbox.ios

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.mutableStateMapOf
import io.github.dzhz.ui.platform.decodeImage
import io.github.dzhz.ui.platform.decodeImageSize
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.ss.SsActivity
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivityDetail
import com.xjtu.toolbox.ss.SsActivitySite
import com.xjtu.toolbox.ss.SsMyApply
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.xjtu.toolbox.ios.l10n.IosStrings

internal class IosSsActivityViewModel(site: SsActivitySite, private val pages: SavedPages? = null) : ViewModel() {
    /** 正显示着上次的活动列表、报名记录，各是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set
    var mineSavedAt by mutableStateOf<Long?>(null); private set

    private val api = SsActivityApi(site)

    var keyword by mutableStateOf("")
    var order by mutableStateOf(SsActivityApi.Order.TIME); private set
    var activities by mutableStateOf<List<SsActivity>>(emptyList()); private set
    var loading by mutableStateOf(true); private set
    var refreshing by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var endReached by mutableStateOf(false); private set
    private var page = 1
    private var loadJob: Job? = null

    var mine by mutableStateOf<List<SsMyApply>?>(null); private set
    var mineError by mutableStateOf<String?>(null); private set

    /** 打开着的详情；[detailLoading] 时详情还在拉。 */
    var detailId by mutableStateOf<String?>(null); private set
    var detail by mutableStateOf<SsActivityDetail?>(null); private set
    var detailError by mutableStateOf<String?>(null); private set
    var busy by mutableStateOf(false); private set
    var toast by mutableStateOf<String?>(null)

    private val expired = Channel<Unit>(Channel.CONFLATED)
    val authExpired = expired.receiveAsFlow()

    private suspend fun <T> io(block: suspend () -> T): T = withContext(Dispatchers.IO) { block() }

    private fun message(e: Throwable): String {
        if (e is AuthExpiredException) expired.trySend(Unit)
        return e.message?.takeIf { it.isNotBlank() } ?: IosStrings.current.commonLoadFailed
    }

    /** 「集体活动」：按讲座类关键词合并搜出未结束的活动（#465 的本意），一次给全、不分页。 */
    var groupProof by mutableStateOf(false); private set

    fun sortBy(o: SsActivityApi.Order) { if (o != order || groupProof) { order = o; groupProof = false; reload() } }

    fun showGroupProof() { if (!groupProof) { groupProof = true; keyword = ""; reload() } }

    fun search() { groupProof = false; reload() }

    fun reload(silent: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            if (silent) refreshing = true else loading = true
            error = null
            // 只存默认的那种排法，搜索和别的排法每次现查
            // 读上次那份要等一会儿，期间还能接着输入：这一轮查什么先定下来
            val groupProof = groupProof
            val keyword = keyword
            val order = order
            val plain = !groupProof && keyword.isBlank() && order == SsActivityApi.Order.TIME
            if (plain && activities.isEmpty()) pages?.read<List<SsActivity>>(LIST_PAGE)?.takeIf { it.value.isNotEmpty() }?.let {
                activities = it.value
                savedAt = it.at
                endReached = true
            } else if (!plain) savedAt = null
            runCatching { io { if (groupProof) api.groupProofCandidates() else api.list(keyword, order, 1, PAGE) } }
                .onSuccess {
                    activities = it.distinctBy { a -> a.id }; page = 1; endReached = groupProof || it.size < PAGE
                    savedAt = null
                    if (plain) pages?.write(LIST_PAGE, activities)
                }
                .onFailure { error = message(it) }
            loading = false; refreshing = false
        }
    }

    fun loadMore() {
        if (endReached || loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            runCatching { io { api.list(keyword, order, page + 1, PAGE) } }
                .onSuccess { more ->
                    page++
                    endReached = more.size < PAGE
                    val seen = activities.mapTo(HashSet()) { it.id }
                    activities = activities + more.filter { seen.add(it.id) }
                }
                .onFailure { toast = message(it) }
        }
    }

    var mineRefreshing by mutableStateOf(false); private set

    /** [refresh] 为下拉刷新：已有列表时不清空，只转圈。 */
    fun loadMine(refresh: Boolean = false) {
        viewModelScope.launch {
            if (refresh) mineRefreshing = true
            mineError = null
            if (mine == null) pages?.read<List<SsMyApply>>(MINE_PAGE)?.takeIf { it.value.isNotEmpty() }?.let {
                mine = it.value
                mineSavedAt = it.at
            }
            runCatching { io { api.myApplies() } }
                .onSuccess { mine = it; mineSavedAt = null; pages?.write(MINE_PAGE, it) }
                .onFailure { mineError = message(it) }
            mineRefreshing = false
        }
    }

    /** 去网页办理（团体报名、附件报名，或在网页上取消）的活动；回到本页时据此重拉状态（#553）。 */
    private var webPendingId: String? = null

    fun markWebPending() {
        webPendingId = detailId
    }

    fun refreshAfterWeb() {
        val id = webPendingId ?: return
        webPendingId = null
        if (mine != null) loadMine(refresh = true)
        viewModelScope.launch {
            runCatching { io { api.detail(id) } }.onSuccess { record(it); if (detailId == id) detail = it }
        }
    }

    fun open(id: String) {
        detailId = id; detail = null; detailError = null
        viewModelScope.launch {
            runCatching { io { api.detail(id) } }
                .onSuccess { record(it); if (detailId == id) detail = it }
                .onFailure { if (detailId == id) detailError = message(it) }
        }
    }

    fun close() { detailId = null; detail = null }

    private fun act(done: String, block: suspend (String) -> Unit) {
        val id = detailId ?: return
        viewModelScope.launch {
            busy = true
            runCatching { io { block(id) } }
                .onSuccess {
                    toast = done
                    runCatching { io { api.detail(id) } }.onSuccess { if (detailId == id) detail = it }
                    loadMine()
                }
                .onFailure { toast = message(it) }
            busy = false
        }
    }

    fun apply() {
        val d = detail ?: return
        d.applyBlocker(nowOnCampus())?.let { toast = it; return }
        act(if (d.needReview) IosStrings.current.ssApplySuccessReview else IosStrings.current.ssApplySuccess) { api.apply(it) }
    }

    fun cancel() = act(IosStrings.current.ssCancelSuccess) { api.cancel(it) }

    fun signIn(code: String) = act(IosStrings.current.ssSignSuccess) { api.signIn(it, code) }

    /** 封面缩略图：按地址缓存解码结果（含取不到的 null），最多留 120 张。 */
    private val covers = LinkedHashMap<String, ImageBitmap?>()

    /** 列表卡片按详情补的信息：列表接口不带正文，明写的标签和是否要报名只能从详情拿。 */
    data class CardInfo(val explicitTags: List<String>, val needApply: Boolean)

    val cardInfo = mutableStateMapOf<String, CardInfo>()
    private val prefetchGate = Semaphore(3)
    private val prefetching = HashSet<String>()

    /** 卡片出现时调：后台拉一次详情（不调浏览记分接口），最多同时 3 个。 */
    fun prefetch(id: String) {
        if (id in cardInfo || !prefetching.add(id)) return
        viewModelScope.launch {
            prefetchGate.withPermit {
                runCatching { io { api.detail(id) } }.onSuccess { record(it) }
            }
            prefetching.remove(id)
        }
    }

    private fun record(d: SsActivityDetail) {
        cardInfo[d.base.id] = CardInfo(d.explicitTags, d.needApply)
    }

    /** 取一次就挪到最后，淘汰时从最久没看的开始。 */
    fun cachedCover(url: String): ImageBitmap? {
        if (url !in covers) return null
        return covers.remove(url).also { covers[url] = it }
    }

    suspend fun cover(url: String): ImageBitmap? {
        if (url in covers) return cachedCover(url)
        val bitmap = io { api.image(url)?.let(::decodeThumb) }
        covers[url] = bitmap
        if (covers.size > 120) covers.remove(covers.keys.first())
        return bitmap
    }

    /** 按长边约 480px 降采样，列表里的小图不必解整张原图。 */
    private fun decodeThumb(bytes: ByteArray): ImageBitmap? =
        decodeImageSize(bytes)?.let { decodeImage(bytes, it, maxDim = 480) }

    // 放在所有属性后面：viewModelScope 会当场开始执行，写在前面会读到还没初始化的属性
    init { reload() }

    companion object { const val PAGE = 20 }
}

private const val LIST_PAGE = "ss_activities"
private const val MINE_PAGE = "ss_mine"
