package com.xjtu.toolbox.coupon

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** 加餐券：按分类分页，领取；换分类时取消上一个分类还没回来的请求。 */
internal class CouponViewModel(
    private val source: CouponSource,
    private val pages: SavedPages? = null,
    /**
     * 首页摘要回写（值 + 说明 + 待处理张数）：Android = `HomeStats.push(appContext, AppRoute.Coupon, …)`；
     * 桌面/Web 没有那份首页摘要⇒ 默认空实现。张数只在「待领」「待用」两类都查过时才给，否则 null。
     */
    private val onSummary: (summary: String, detail: String?, count: Int?) -> Unit = { _, _, _ -> },
) : ViewModel() {
    /** 正显示着这一类上次的第一页，它是什么时候的。券可能已经用掉或领走，这时不能领、不翻页。 */
    var savedAt by mutableStateOf<Long?>(null); private set

    private val authExpiredChannel = Channel<Unit>(Channel.CONFLATED)
    val authExpired = authExpiredChannel.receiveAsFlow()

    var filter by mutableStateOf(CouponFilter.USABLE); private set
    var records by mutableStateOf<List<CouponRecord>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    private var page = 1
    var isLoading by mutableStateOf(true); private set
    var isLoadingMore by mutableStateOf(false); private set
    var isRefreshing by mutableStateOf(false); private set
    /** 正在从第一页重新拉（打开、换分类、下拉、领券之后）。这期间不翻页：两边会互相顶掉，接出来的页就跳了。 */
    var isReloading by mutableStateOf(false); private set
    var errorMessage by mutableStateOf<String?>(null); private set
    /** 翻页失败只提示、停止自动翻页，保住已加载的列表。 */
    var loadMoreError by mutableStateOf<String?>(null); private set
    var statusMessage by mutableStateOf<String?>(null); private set
    var receivingIds by mutableStateOf<Set<String>>(emptySet()); private set

    // 首页摘要用：-1 表示本次还没查过该分类
    private var pendingCount = -1
    private var usableCount = -1
    private var job: Job? = null

    init { load() }

    fun selectFilter(value: CouponFilter) {
        if (value == filter) return
        filter = value
        records = emptyList()
        savedAt = null
        total = 0
        load()
    }

    fun refresh() {
        isRefreshing = true
        load(silent = true)
    }

    fun loadMore() {
        if (isLoadingMore || isReloading || savedAt != null) return
        load(page = page + 1, append = true)
    }

    fun load(page: Int = 1, append: Boolean = false, silent: Boolean = false) {
        if (!append) job?.cancel()
        isLoadingMore = append
        isReloading = !append
        if (!append && !silent) isLoading = true
        errorMessage = null
        loadMoreError = null
        val filter = filter
        // 先建后启动：协程同步跑完时 job 也已经指向它，收尾的「是不是当前请求」判断才可靠
        val current = viewModelScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                if (!append && records.isEmpty()) pages?.read<List<CouponRecord>>(PAGE_KEY + filter.name)?.let { last ->
                    coroutineContext.ensureActive()
                    records = last.value
                    total = last.value.size
                    savedAt = last.at
                }
                val data = source.queryCoupons(filter = filter, page = page, pageSize = 20)
                coroutineContext.ensureActive()
                this@CouponViewModel.page = page
                savedAt = null
                records = if (append) records + data.records else data.records
                // 翻到空页就是到底了：总数偏大时不按总数接着翻，不然会一直请求
                total = if (append && data.records.isEmpty()) records.size else data.total
                if (!append) {
                    pushHomeStat(filter, data.total)
                    pages?.write(PAGE_KEY + filter.name, data.records)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                if (e is SessionExpiredFailure) {
                    authExpiredChannel.send(Unit)
                } else if (append) {
                    loadMoreError = FriendlyError.of(e, CampusStrings.current.couponActionLoadMore)
                } else {
                    errorMessage = FriendlyError.of(e, CampusStrings.current.couponActionLoad)
                }
            } finally {
                // 被新请求（切分类）顶掉的旧任务不收尾：不然新请求还在路上就把加载态清了，先闪一下「暂无」（#1028）
                if (job === coroutineContext[kotlinx.coroutines.Job]) {
                    isLoading = false
                    isLoadingMore = false
                    isReloading = false
                    isRefreshing = false
                }
            }
        }
        job = current
        current.start()
    }

    /** 把摘要留给首页：只记「可领取 / 可使用」。 */
    private fun pushHomeStat(filter: CouponFilter, count: Int) {
        if (filter == CouponFilter.AVAILABLE) pendingCount = count
        if (filter == CouponFilter.USABLE) usableCount = count
        if (pendingCount < 0 && usableCount < 0) return
        val summary = CouponSummary.fromPageCounts(pendingCount.takeIf { it >= 0 }, usableCount.takeIf { it >= 0 })
        onSummary(summary.value, summary.detail, summary.count)
    }

    fun receive(coupon: CouponRecord) {
        val id = coupon.showCardId
        if (!viewModelScope.isActive || !source.canActivate || filter != CouponFilter.AVAILABLE ||
            id.isBlank() || id in receivingIds || savedAt != null || coupon !in records
        ) return
        receivingIds = receivingIds + id
        statusMessage = null
        viewModelScope.launch {
            try {
                val detail = try {
                    source.getCouponDetail(id)
                } catch (e: Exception) {
                    if (e is CancellationException || e is SessionExpiredFailure) throw e
                    null
                }
                coroutineContext.ensureActive()
                source.activateCoupon(id)
                coroutineContext.ensureActive()
                statusMessage = detail?.title?.takeIf { it.isNotBlank() } ?: CampusStrings.current.couponClaimedFallback(coupon.voucherName)
                load(silent = true)
                // Keep this card disabled until the refresh has replaced the pre-claim list.
                job?.join()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                coroutineContext.ensureActive()
                if (e is SessionExpiredFailure) {
                    authExpiredChannel.send(Unit)
                } else {
                    statusMessage = FriendlyError.of(e, CampusStrings.current.couponActionClaim)
                }
            } finally {
                receivingIds = receivingIds - id
            }
        }
    }
}

private const val PAGE_KEY = "coupon_"
