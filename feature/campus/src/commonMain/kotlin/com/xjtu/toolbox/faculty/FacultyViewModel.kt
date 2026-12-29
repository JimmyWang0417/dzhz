package com.xjtu.toolbox.faculty

import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.platform.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import com.xjtu.toolbox.util.LatestRequest
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 教师主页检索。跳去浏览器看主页再返回时本页还在栈里，条件、结果、打开的详情都原样保留。 */
internal class FacultyViewModel(val source: FacultySource) : ViewModel() {

    var nameQuery by mutableStateOf(""); private set
    var college by mutableStateOf<FacultyOption?>(null); private set
    var discipline by mutableStateOf<FacultyOption?>(null); private set
    var proRank by mutableStateOf(""); private set

    var filters by mutableStateOf(FacultyFilters()); private set
    /**
     * 职称候选：上游没有职称表，只能从查到的老师里攒。**只增不减**——选了「教授」后列表里只剩教授，
     * 若照当前结果取，弹窗里就只剩「教授」，想换「副教授」得先清掉条件。
     */
    var proRanks by mutableStateOf<List<String>>(emptyList()); private set
    private val proRankCounts = mutableMapOf<String, Int>()
    var members by mutableStateOf<List<FacultyMember>>(emptyList()); private set
    var total by mutableIntStateOf(0); private set
    /** [members] 是按哪组条件查出来的：翻页接着它往下翻，而不是接着输入框里还没查的新条件。 */
    private var listedQuery: FacultySearchQuery? = null
    private var page = 1
    private var totalPage = 1
    val hasMore get() = page < totalPage
    var loading by mutableStateOf(true); private set
    var loadingMore by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    /** 每完成一次新查询自增，界面据此把列表滚回顶部。 */
    var searchGeneration by mutableIntStateOf(0); private set
    /** 正在查看的教师。 */
    var detail by mutableStateOf<FacultyMember?>(null)

    /** 读过的主页按老师缓存：一次要抓主页加好几个栏目页，来回点同一位老师不必重抓。出错的不缓存，下次重试。 */
    private val homepages = HashMap<Long, HomepageResult>()

    fun cachedHomepage(member: FacultyMember): HomepageResult? = homepages[member.teacherId]

    suspend fun homepage(member: FacultyMember): HomepageResult =
        homepages[member.teacherId] ?: source.homepage(member).also {
            if (it !is HomepageResult.Error) homepages[member.teacherId] = it
        }

    /** 首屏和翻页同属一轮：条件一变整轮作废，旧条件的页回来也落不了地（不混进新结果、不跳页）。 */
    private val requests = LatestRequest(viewModelScope)

    init {
        loadFilters()
        search(debounce = false)
    }

    private fun query() = FacultySearchQuery(
        name = nameQuery.trim(),
        collegeId = college?.id ?: 0,
        disciplineId = discipline?.id ?: 0,
        proRank = proRank,
    )

    /** 筛选表只拉一次：页面 400 KB，学院 / 学科一年也变不了几次。失败要留日志。 */
    private fun loadFilters() = viewModelScope.launch {
        runCatching { source.filters() }
            .onSuccess { filters = it }
            .onFailure { Log.w(TAG, "筛选项加载失败", it) } // l10n-ignore
    }

    fun changeName(value: String) { nameQuery = value; search() }
    fun pickCollege(value: FacultyOption?) { college = value; search() }
    fun pickDiscipline(value: FacultyOption?) { discipline = value; search() }
    fun pickProRank(value: String) { proRank = value; search() }
    fun clearFilters() { college = null; discipline = null; proRank = ""; search() }
    fun retry() = search(debounce = false)

    /** 条件变化后防抖重查：350ms 照着输入法上屏节奏定，再短每个拼音都是一次请求。 */
    private fun search(debounce: Boolean = true) {
        loadingMore = false
        requests.restart {
            if (debounce) delay(350)
            loading = true
            error = null
            val q = query()
            try {
                val result = source.search(q, page = 1)
                if (!isCurrent) return@restart
                listedQuery = q
                members = result.members
                learnProRanks(result.members)
                total = result.total
                page = 1
                totalPage = result.totalPage
                searchGeneration++
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent) return@restart
                Log.w(TAG, "教师检索失败", e) // l10n-ignore
                error = FriendlyError.of(e, CampusStrings.current.actionLoad)
            }
            loading = false
        }
    }

    fun loadMore() {
        if (loading || loadingMore || !hasMore) return
        val q = listedQuery ?: return
        loadingMore = true
        val next = page + 1
        requests.current.launch {
            try {
                val result = source.search(q, page = next)
                if (!isCurrent || listedQuery != q || page != next - 1) return@launch
                val seen = members.mapTo(mutableSetOf()) { it.teacherId }
                val fresh = result.members.filter { seen.add(it.teacherId) }
                members = members + fresh
                learnProRanks(fresh)
                page = next
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "加载下一页失败", e) // l10n-ignore
            } finally {
                if (isCurrent) loadingMore = false
            }
        }
    }

    private fun learnProRanks(batch: List<FacultyMember>) {
        batch.forEach { m -> m.proRank.trim().takeIf { it.isNotEmpty() }?.let { proRankCounts[it] = (proRankCounts[it] ?: 0) + 1 } }
        proRanks = proRankCounts.entries.sortedByDescending { it.value }.map { it.key }
    }

    private companion object {
        const val TAG = "FacultyViewModel"
    }
}
