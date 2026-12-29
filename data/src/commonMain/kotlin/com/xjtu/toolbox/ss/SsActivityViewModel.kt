package com.xjtu.toolbox.ss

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
import com.xjtu.toolbox.nav.PendingBrowserReturn
import com.xjtu.toolbox.auth.AuthExpiredException
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** 详情回查可能仍是同一个活动，旧按钮和定位回调不能沿用上一次的确认。 */
internal fun ownsActivityAction(
    expected: SsActivityDetail, loaded: SsActivityDetail?, id: String?, current: Boolean, busy: Boolean,
) = current && !busy && expected === loaded && !id.isNullOrBlank() && expected.base.id == id

internal val SsActivityDetail.canSignOnSite: Boolean
    get() = applied && onsiteSignIn && base.status != SsActivityStatus.ENDED

internal class SsActivityViewModel(site: SsActivitySite, private val pages: SavedPages? = null) : ViewModel() {
    /** 正显示着上次的活动列表、报名记录，各是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set
    var mineSavedAt by mutableStateOf<Long?>(null); private set

    private val api = SsActivityApi(site)
    private val webReturn = PendingBrowserReturn()
    private var mineJob: Job? = null
    private var detailJob: Job? = null

    var keyword by mutableStateOf("")
    var order by mutableStateOf(SsActivityApi.Order.TIME); private set
    var activities by mutableStateOf<List<SsActivity>>(emptyList()); private set
    var loading by mutableStateOf(true); private set
    var refreshing by mutableStateOf(false); private set
    private var errorText by mutableStateOf<UiText?>(null)
    val error: String? get() = errorText?.resolve()
    var endReached by mutableStateOf(false); private set
    private var page = 1
    private var loadJob: Job? = null

    var mine by mutableStateOf<List<SsMyApply>?>(null); private set
    private var mineErrorText by mutableStateOf<UiText?>(null)
    val mineError: String? get() = mineErrorText?.resolve()

    // 同一帧重新打开内容相等的详情也要作废上次的验证码和定位协程。
    var detailRevision by mutableStateOf(0L); private set
    var detailId by mutableStateOf<String?>(null); private set
    var detail by mutableStateOf<SsActivityDetail?>(null); private set
    private var detailErrorText by mutableStateOf<UiText?>(null)
    val detailError: String? get() = detailErrorText?.resolve()
    var busy by mutableStateOf(false); private set
    private var toastText by mutableStateOf<UiText?>(null)
    var toast: String?
        get() = toastText?.resolve()
        set(value) { toastText = value?.let(UiText::raw) }

    private val expired = Channel<Unit>(Channel.CONFLATED)
    val authExpired = expired.receiveAsFlow()


    private fun ensureCurrentAccount() {
        if (!webReturn.isCurrent()) throw CancellationException(DataStrings.current.ssActivityViewModelAccountActivityPageHasChanged)
    }

    private suspend fun <T> io(block: suspend () -> T): T = try {
        withContext(Dispatchers.IO) {
            ensureCurrentAccount()
            block()
        }
    } finally {
        // 旧查询即使以普通异常收尾，也不能盖掉新查询或触发新账号的过期提示。
        currentCoroutineContext().ensureActive()
        ensureCurrentAccount()
    }

    private inline fun <T> attempt(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun message(e: Throwable): UiText {
        if (e is AuthExpiredException) expired.trySend(Unit)
        val msg = e.message?.takeIf { it.isNotBlank() }
        return if (msg != null) UiText.raw(msg) else UiText.dynamic { DataStrings.of(it).ssLoadFailed }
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
            errorText = null
            // 只存默认的那种排法，搜索和别的排法每次现查
            // 读上次那份要等一会儿，期间还能接着输入：这一轮查什么先定下来
            val groupProof = groupProof
            val keyword = keyword
            val order = order
            val plain = !groupProof && keyword.isBlank() && order == SsActivityApi.Order.TIME
            if (plain && activities.isEmpty()) pages?.read<List<SsActivity>>(LIST_PAGE)?.takeIf { it.value.isNotEmpty() }?.let {
                currentCoroutineContext().ensureActive()
                ensureCurrentAccount()
                activities = it.value
                savedAt = it.at
                endReached = true
            } else if (!plain) savedAt = null
            attempt { io { if (groupProof) api.groupProofCandidates() else api.list(keyword, order, 1, PAGE) } }
                .onSuccess {
                    activities = it.distinctBy { a -> a.id }; page = 1; endReached = groupProof || it.size < PAGE
                    savedAt = null
                    if (plain) pages?.write(LIST_PAGE, activities)
                }
                .onFailure { errorText = message(it) }
            loading = false; refreshing = false
        }
    }

    fun loadMore() {
        if (endReached || loadJob?.isActive == true) return
        loadJob = viewModelScope.launch {
            attempt { io { api.list(keyword, order, page + 1, PAGE) } }
                .onSuccess { more ->
                    page++
                    endReached = more.size < PAGE
                    val seen = activities.mapTo(HashSet()) { it.id }
                    activities = activities + more.filter { seen.add(it.id) }
                }
                .onFailure { toastText = message(it) }
        }
    }

    var mineRefreshing by mutableStateOf(false); private set

    /** [refresh] 为下拉刷新：已有列表时不清空，只转圈。 */
    fun loadMine(refresh: Boolean = false) {
        mineJob?.cancel()
        mineJob = viewModelScope.launch {
            if (refresh) mineRefreshing = true
            mineErrorText = null
            if (mine == null) pages?.read<List<SsMyApply>>(MINE_PAGE)?.takeIf { it.value.isNotEmpty() }?.let {
                currentCoroutineContext().ensureActive()
                ensureCurrentAccount()
                mine = it.value
                mineSavedAt = it.at
            }
            attempt { io { api.myApplies() } }
                .onSuccess { mine = it; mineSavedAt = null; pages?.write(MINE_PAGE, it) }
                .onFailure { mineErrorText = message(it) }
            mineRefreshing = false
        }
    }

    fun canAct(expected: SsActivityDetail) =
        ownsActivityAction(expected, detail, detailId, webReturn.isCurrent(), busy)

    fun markWebPending(expected: SsActivityDetail) =
        canAct(expected) && webReturn.mark(expected.base.id, detailId)

    fun refreshAfterWeb(visible: Boolean, resumed: Boolean) {
        val id = webReturn.take(visible, resumed) ?: return
        if (mineJob != null) loadMine(refresh = true)
        // 先移除旧报名状态，避免回查期间再次提交或取消。
        if (detailId == id) open(id)
    }

    fun open(id: String) {
        detailJob?.cancel()
        detailRevision++
        detailId = id; detail = null; detailErrorText = null
        detailJob = viewModelScope.launch {
            attempt { io { api.detail(id) } }
                .onSuccess { record(it); if (detailId == id) detail = it }
                .onFailure { if (detailId == id) detailErrorText = message(it) }
        }
    }

    fun close() {
        detailJob?.cancel()
        detailId = null; detail = null
    }

    private fun act(expected: SsActivityDetail, done: String, block: suspend (String) -> Unit) {
        if (!canAct(expected)) return
        val id = expected.base.id
        busy = true
        viewModelScope.launch {
            try {
                attempt { io { block(id) } }
                    .onSuccess {
                        toast = done
                        if (detailId == id) open(id)
                        loadMine()
                    }
                    .onFailure { toastText = message(it) }
            } finally {
                busy = false
            }
        }
    }

    fun apply(d: SsActivityDetail) {
        if (!canAct(d)) return
        d.applyBlocker(nowOnCampus())?.let { toast = it; return }
        act(d, DataStrings.current.ssActivityViewModelRegisteredSuccessfully(if (d.needReview) DataStrings.current.ssActivityViewModelPendingReview else "")) { api.apply(it, ::ensureCurrentAccount) }
    }

    fun cancel(d: SsActivityDetail) {
        if (d.applied && d.canCancel) act(d, DataStrings.current.ssCancelSuccess) { api.cancel(it) }
    }

    fun signIn(d: SsActivityDetail, code: String) {
        if (!d.canSignOnSite || code.length != 6 || !code.all(Char::isLetterOrDigit)) return
        act(d, DataStrings.current.ssSignSuccess) { api.signIn(it, code) }
    }

    /** 封面缩略图：按地址缓存解码结果（含取不到的 null），最多留 120 张。 */
    private val covers = linkedMapOf<String, ImageBitmap?>()

    /** 列表卡片按详情补的信息：列表接口不带正文，明写的标签和是否要报名只能从详情拿。 */
    data class CardInfo(val explicitTags: List<String>, val needApply: Boolean)

    val cardInfo = mutableStateMapOf<String, CardInfo>()
    private val prefetchGate = Semaphore(3)
    private val prefetching = HashSet<String>()

    // 要放在所有属性后面：主线程上 launch 会当场跑到第一个挂起点，提前读到还没初始化的属性就崩
    init { reload() }

    /** 卡片出现时调：后台拉一次详情（不调浏览记分接口），最多同时 3 个。 */
    fun prefetch(id: String) {
        if (id in cardInfo || !prefetching.add(id)) return
        viewModelScope.launch {
            prefetchGate.withPermit {
                attempt { io { api.detail(id) } }.onSuccess { record(it) }
            }
            prefetching.remove(id)
        }
    }

    private fun record(d: SsActivityDetail) {
        cardInfo[d.base.id] = CardInfo(d.explicitTags, d.needApply)
    }

    fun cachedCover(url: String): ImageBitmap? {
        if (url !in covers) return null
        val hit = covers.remove(url)
        covers[url] = hit
        return hit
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

    companion object { const val PAGE = 20 }
}

private const val LIST_PAGE = "ss_activities"
private const val MINE_PAGE = "ss_mine"
