package com.xjtu.toolbox.jwapp

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.platform.Log
import com.xjtu.toolbox.score.ReportedGrade
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** 成绩屏上飘过的一句话（`long = true` 走 SnackbarDuration.Long）。 */
data class ScoreMessage(val text: String, val long: Boolean = false)

/**
 * 成绩：jwapp 的学期成绩为底，教务的 xscjcx 替换成精确的总评和绩点，
 * 再用成绩报表补最新学期看不到的成绩（见 [ScoreReportFill]）。加工后的结果整份缓存，下次先秒显。
 *
 * @param source 传 null = 这一端没有 jwapp 会话（`canRefresh` 为 false，只读缓存）；
 * @param jwxt 传 null = 这一端没有教务会话（只出 jwapp 那一份）；
 * @param cache 传 null = 这一端不落盘（每次都真拉）。
 */
class JwappScoreViewModel(
    private val source: JwappScoreSource?,
    private val jwxt: JwxtPreciseScores?,
    private val cache: JwappScoreCache? = null,
) : ViewModel() {
    private val messageChannel = Channel<ScoreMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    var isLoading by mutableStateOf(true); private set
    /** 缓存已显示，后台刷新中。 */
    var isRefreshing by mutableStateOf(false); private set
    var errorMessage by mutableStateOf<String?>(null); private set
    var allTermScores by mutableStateOf<List<TermScore>>(emptyList()); private set
    val termList: List<Pair<String, String>> get() = allTermScores.map { it.termCode to it.termName }
    var courseDetails by mutableStateOf<Map<String, ScoreDetail>>(emptyMap()); private set
    /** 正在拉分项的课（成绩行 id）：各课各管自己的标志，先回来的不替别人收起。 */
    var detailLoading by mutableStateOf<Set<String>>(emptySet()); private set
    /** 最新学期看不到成绩、从报表补了几门的提示。 */
    var reportHint by mutableStateOf<String?>(null); private set

    /**
     * 报表那一套（抽屉内容、补全标记、加载与失败态）都属于某一个学期：最新学期一变整套清掉，
     * 旧学期的请求晚到也落不进来。
     */
    private var reportTerm by mutableStateOf<String?>(null)
    /** 成绩报表里最新学期的全部课（抽屉用）；null = 还没拉。 */
    var reportGrades by mutableStateOf<List<ReportedGrade>?>(null); private set
    private var reportLoadingTerm by mutableStateOf<String?>(null)
    val reportLoading: Boolean get() = reportLoadingTerm != null && reportLoadingTerm == reportTerm
    var reportFailed by mutableStateOf(false); private set
    /** 补全了哪几行：成绩行 id → 报表那门。 */
    var reportFilled by mutableStateOf<Map<String, ReportedGrade>>(emptyMap()); private set
    private val loads = LatestRequest(viewModelScope)
    /** 有教务会话才能拉报表。 */
    val canOpenReport get() = jwxt is JwxtScoreSupplement
    val canRefresh get() = source != null

    init { load() }

    fun load(silent: Boolean = false) {
        if (silent) isRefreshing = true else { isLoading = true; isRefreshing = false }
        errorMessage = null
        loads.restart {
            // 先用缓存秒显，再联网刷新。缓存不按 TTL 丢：成绩一学期才变几次，过了 7 天断网时
            // 宁可显示本机已有的（失败会提示「显示的可能不是最新」），也不整页报错（#1026）
            var cachedCount = -1
            val cache = cache
            if (!silent && cache != null) {
                cache.read(Long.MAX_VALUE)
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { cached ->
                        allTermScores = cached
                        cachedCount = cached.sumOf { it.scoreList.size }
                        isLoading = false
                        isRefreshing = source != null
                    }
            }
            val source = source
            if (source == null) {
                if (allTermScores.isEmpty()) errorMessage = "暂无成绩缓存"
                isLoading = false
                isRefreshing = false
                return@restart
            }
            try {
                val grades = fetch(source)
                // 又发了一轮（连拉两次刷新）：这份让给新的那轮落地
                if (!isCurrent) return@restart
                if (cache != null) {
                    runCatching { cache.write(grades) }.onFailure { if (it is CancellationException) throw it }
                }
                allTermScores = grades
                val freshCount = grades.sumOf { it.scoreList.size }
                when {
                    cachedCount < 0 -> Unit
                    freshCount > cachedCount -> messageChannel.send(ScoreMessage("有 ${freshCount - cachedCount} 门新成绩"))
                    freshCount != cachedCount -> messageChannel.send(ScoreMessage("成绩数据已更新"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@restart
                if (e is SessionExpiredFailure) {
                    // 不弹回主页：jwapp 拒绝 token 时和自动重登会形成「进-退-进」死循环；停在这页给提示
                    if (allTermScores.isNotEmpty()) messageChannel.send(ScoreMessage("成绩同步暂不可用，显示缓存数据。下拉刷新可重试", long = true))
                    else errorMessage = "成绩查询服务暂不可用：${FriendlyError.of(e, "查询成绩")}"
                } else {
                    if (allTermScores.isNotEmpty()) messageChannel.send(ScoreMessage("网络异常，显示的可能不是最新数据", long = true))
                    else errorMessage = FriendlyError.of(e, "加载成绩")
                }
            } finally {
                if (isCurrent) {
                    isLoading = false
                    isRefreshing = false
                }
            }
        }
    }

    /** 错误页重试：先强制重新认证一次。 */
    fun retry() {
        isLoading = true
        errorMessage = null
        viewModelScope.launch {
            runCatching {
                source?.reAuthenticate()
            }
            load()
        }
    }

    /** jwapp 成绩和 xscjcx 精确成绩互不依赖，并行拉；最后用报表补最新学期看不到的成绩。 */
    private suspend fun fetch(source: JwappScoreSource): List<TermScore> = coroutineScope {
        val jwxt = jwxt ?: return@coroutineScope source.getGrade(null)
        val precise = async { preciseScores(jwxt) }
        val grades = source.getGrade(null).withPreciseScores(precise.await())
        if (canOpenReport) withReportFill(grades) else grades
    }

    private suspend fun preciseScores(jwxt: JwxtPreciseScores): List<CjcxScore>? = try {
        jwxt.preciseScores()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "xscjcx 失败，用 jwapp 的数: ${e.message}")
        null
    }

    /**
     * 最新学期里成绩看不到的行（多半没评教），用成绩报表补上；匹配拿不准的留着，
     * 用户可在最新学期的「报表」抽屉里看全。旧学期不补：往后不评教也能看，补了只会误配。
     */
    private suspend fun withReportFill(grades: List<TermScore>): List<TermScore> {
        val latest = ScoreReportFill.latestTerm(grades) ?: return grades
        reportFor(latest)
        val (hidden, visible) = grades.first { it.termCode == latest }.scoreList.partition { ScoreReportFill.isHidden(it.score) }
        reportHint = null
        reportFilled = emptyMap()
        if (hidden.isEmpty()) return grades
        val report = fetchReport(latest) ?: return grades.also {
            reportHint = "最新学期有 ${hidden.size} 门看不到成绩，成绩报表暂时拉不到，可点学期右侧「报表」重试"
        }
        val fills = ScoreReportFill.match(hidden, visible, report)
        if (reportTerm != latest) return grades
        reportFilled = fills
        reportHint = buildString {
            append("最新学期有 ${hidden.size} 门看不到成绩")
            if (fills.isNotEmpty()) append("，已从成绩报表补上 ${fills.size} 门")
            if (fills.size < hidden.size) append("；其余可点学期右侧「报表」查看")
        }
        return grades.map { ts ->
            if (ts.termCode != latest) ts
            else ts.copy(scoreList = ts.scoreList.map { item -> fills[item.id]?.let { ScoreReportFill.fill(item, it) } ?: item })
        }
    }

    /** 报表状态换到 [term] 名下：最新学期变了就把上一学期的抽屉内容、补全标记、失败态一起清掉。 */
    private fun reportFor(term: String) {
        if (reportTerm == term) return
        reportTerm = term
        reportGrades = null
        reportFailed = false
        reportFilled = emptyMap()
        reportHint = null
    }

    /** 最新学期的报表成绩；失败返回 null，抽屉里显示重试。期间最新学期变了，结果不落地。 */
    private suspend fun fetchReport(term: String): List<ReportedGrade>? {
        val jwxt = jwxt as? JwxtScoreSupplement ?: return null
        reportLoadingTerm = term
        return try {
            jwxt.reportedGrades().filter { it.term == term }.also { if (reportTerm == term) reportGrades = it }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "报表加载失败: ${e.message}")
            if (reportTerm == term) reportFailed = true
            null
        } finally {
            if (reportLoadingTerm == term) reportLoadingTerm = null
        }
    }

    /** 打开报表抽屉时：还没拉过（最新学期没有看不到的成绩时不会自动拉）就现拉。 */
    fun loadReport(force: Boolean = false) {
        val term = ScoreReportFill.latestTerm(allTermScores) ?: return
        reportFor(term)
        if (reportLoading || (!force && reportGrades != null)) return
        reportFailed = false
        viewModelScope.launch { fetchReport(term) }
    }

    /** 分项成绩：没有分项的课也记一份空的，免得每次展开都再问。 */
    fun loadDetail(item: ScoreItem) {
        if (courseDetails.containsKey(item.id) || item.id in detailLoading) return
        val source = source ?: return
        detailLoading = detailLoading + item.id
        viewModelScope.launch {
            try {
                val detail = source.getScoreDetail(item.id)
                courseDetails = courseDetails + (item.id to detail)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NoScoreDetailException) {
                courseDetails = courseDetails + (item.id to item.asEmptyDetail())
            } catch (e: Exception) {
                Log.w(TAG, "getDetail ${item.courseName}: ${e.message}")
                if (isNoScoreDetailMessage(e.message)) courseDetails = courseDetails + (item.id to item.asEmptyDetail())
                else messageChannel.send(ScoreMessage("加载分项成绩失败，请重试"))
            } finally {
                detailLoading = detailLoading - item.id
            }
        }
    }

    /**
     * 静默预取：学期面板进了屏幕，就把这学期各门课的分项排队一门一门拉下来，点开时直接展开成最终高度，
     * 不必先撑出加载圈再撑第二次。失败不弹提示（点开时会按 [loadDetail] 正常重试并提示）。
     */
    private val prefetchQueue = ArrayDeque<ScoreItem>()
    private val prefetchQueued = mutableSetOf<String>()
    private var prefetching = false

    fun prefetchDetails(items: List<ScoreItem>) {
        val source = source?.takeIf { it.canFetchScoreDetail } ?: return
        items.filter { it.source == ScoreSource.JWAPP && it.id !in prefetchQueued && !courseDetails.containsKey(it.id) }
            .forEach { prefetchQueued += it.id; prefetchQueue.addLast(it) }
        if (prefetching || prefetchQueue.isEmpty()) return
        prefetching = true
        viewModelScope.launch {
            try {
                while (prefetchQueue.isNotEmpty()) {
                    val item = prefetchQueue.removeFirst()
                    if (courseDetails.containsKey(item.id) || item.id in detailLoading) continue
                    detailLoading = detailLoading + item.id
                    try {
                        courseDetails = courseDetails + (item.id to source.getScoreDetail(item.id))
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: NoScoreDetailException) {
                        courseDetails = courseDetails + (item.id to item.asEmptyDetail())
                    } catch (e: Exception) {
                        if (isNoScoreDetailMessage(e.message)) courseDetails = courseDetails + (item.id to item.asEmptyDetail())
                        else Log.w(TAG, "prefetch ${item.courseName}: ${e.message}")
                    } finally {
                        detailLoading = detailLoading - item.id
                    }
                }
            } finally {
                prefetching = false
            }
        }
    }

    private companion object {
        const val TAG = "JwappScore"
    }
}
