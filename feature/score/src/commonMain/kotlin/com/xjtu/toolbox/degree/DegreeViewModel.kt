package com.xjtu.toolbox.degree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** 用户自己确认的抵扣（`课程号 -> 课组 id`），按账号存本机。教务并不知道。 */
object DegreeConfirmations {
    private const val KEY = "confirmed"
    private fun store(demo: Boolean) = keyValueStore("degree" + if (demo) {
        AccountContext.suffixFor(com.xjtu.toolbox.account.DEMO_ACCOUNT_ID)
    } else AccountContext.safeSuffix())

    fun load(demo: Boolean = false): Map<String, String> = decode { store(demo).getString(KEY) }

    /** 工具查询可能跨越切号，读取发起时绑定的账号，不依赖全局活动账号。 */
    fun loadForAccount(accountId: String): Map<String, String> {
        // 上游历史后缀把非字母数字字符折叠为下划线，此时不能确认归属。
        if (accountId.isBlank() || accountId.any { it !in '0'..'9' && it !in 'A'..'Z' && it !in 'a'..'z' }) return emptyMap()
        return decode { keyValueStore("degree" + AccountContext.suffixFor(accountId)).getString(KEY) }
    }

    private fun decode(read: () -> String?): Map<String, String> = runCatching {
        AppJson.parseToJsonElement(read() ?: "{}").jsonObject
            .mapNotNull { (k, v) -> v.safeStringOrNull()?.let { k to it } }.toMap()
    }.getOrDefault(emptyMap())

    fun save(value: Map<String, String>, demo: Boolean = false) {
        store(demo).putString(KEY, JsonObject(value.mapValues { JsonPrimitive(it.value) }).toString())
    }
}

/** 自己的方案先显示上次的、再现查；别的方案每次现查。 */
internal class DegreeViewModel(private val source: DegreeSource, private val pages: SavedPages? = null) : ViewModel() {
    private val demo = source is com.xjtu.toolbox.demo.DemoDegreeSource
    private var raw: DegreeRaw? = null
    private var mine: DegreeRaw? = null
    private var browsingPlan: DegreePlanSummary? = null

    var progress by mutableStateOf<DegreeProgress?>(null); private set
    var isLoading by mutableStateOf(true); private set
    var error by mutableStateOf<Throwable?>(null); private set

    /** 正显示着上次存下来的那份，它是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set
    var recalculating by mutableStateOf(false); private set
    var notice by mutableStateOf<String?>(null); private set
    var confirmed by mutableStateOf(DegreeConfirmations.load(demo)); private set

    /** 正在看别的方案：用成绩对照估算，不读教务报告，也不套用个人抵扣。 */
    var browsing by mutableStateOf(false); private set

    var planResults by mutableStateOf<List<DegreePlanSummary>>(emptyList()); private set
    var planHasMore by mutableStateOf(false); private set
    var planLoading by mutableStateOf(false); private set
    var planError by mutableStateOf<String?>(null); private set
    private var planJob: Job? = null
    private var loadJob: Job? = null

    /** 换方案时默认看自己这一级：转专业基本是看同级的方案。 */
    val defaultGrade: String get() = mine?.grade ?: todayOnCampus().year.toString()

    val gradeChoices: List<String>
        get() {
            val own = defaultGrade.toIntOrNull() ?: return listOf(defaultGrade)
            return (own + 2 downTo own - 2).map { it.toString() }
        }

    init {
        load()
    }

    fun load() {
        loadJob?.cancel()
        isLoading = true
        error = null
        val plan = browsingPlan
        loadJob = viewModelScope.launch {
            try {
                if (plan != null) {
                    val fresh = source.fetchPlan(plan)
                    raw = fresh
                    rebuild(fresh)
                } else {
                    if (mine == null) pages?.read<DegreeRaw>(PAGE_KEY)?.let { last ->
                        raw = last.value
                        mine = last.value
                        savedAt = last.at
                        rebuild(last.value)
                    }
                    val fresh = source.fetch()
                    // 成绩这次没取到：上次的更全，留着上次的
                    if (fresh.gradesMissing && savedAt != null) throw IllegalStateException("成绩暂时没取到")
                    raw = fresh
                    mine = fresh
                    savedAt = null
                    rebuild(fresh)
                    isLoading = false
                    if (!fresh.gradesMissing) pages?.write(PAGE_KEY, fresh)
                }
                isLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                isLoading = false
                if (plan != null) notice = "这个方案没打开"
            }
        }
    }

    private fun rebuild(data: DegreeRaw) {
        // 别的方案不套用个人抵扣：那些是对自己方案的确认
        progress = DegreeBuilder.build(data, if (browsingPlan == null) confirmed else emptyMap())
    }

    fun browse(plan: DegreePlanSummary) {
        browsingPlan = plan
        browsing = true
        notice = null
        progress = null
        load()
    }

    fun backToMine() {
        browsingPlan = null
        browsing = false
        notice = null
        val own = mine
        if (own != null) {
            loadJob?.cancel()
            raw = own
            isLoading = false
            error = null
            rebuild(own)
        } else {
            progress = null
            load()
        }
    }

    fun searchPlans(keyword: String, grade: String) {
        planJob?.cancel()
        planLoading = true
        planError = null
        planJob = viewModelScope.launch {
            try {
                val page = source.searchPlans(keyword.trim(), grade)
                planResults = page.plans
                planHasMore = page.total > page.plans.size
                planLoading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                planResults = emptyList()
                planHasMore = false
                planError = "没查到方案，稍后再试"
                planLoading = false
            }
        }
    }

    /** 用户点了「重新计算」才走教务那边算，算完再读一遍。 */
    fun recalculate() {
        if (recalculating) return
        recalculating = true
        notice = null
        viewModelScope.launch {
            try {
                if (!source.recalculate()) notice = "教务还在计算，稍后下拉刷新看看"
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notice = "重新计算没成功，下面还是上次的结果"
            } finally {
                recalculating = false
            }
        }
    }

    fun confirm(course: DegreeLooseCourse, nodeId: String) = update(confirmed + (course.code.trim().uppercase() to nodeId))

    fun reassign(code: String, nodeId: String) = update(confirmed + (code.trim().uppercase() to nodeId))

    fun undoConfirm(code: String) = update(confirmed - code.trim().uppercase())

    private fun update(value: Map<String, String>) {
        confirmed = value
        DegreeConfirmations.save(value, demo)
        raw?.let(::rebuild)
    }

    private companion object {
        const val PAGE_KEY = "degree"
    }
}
