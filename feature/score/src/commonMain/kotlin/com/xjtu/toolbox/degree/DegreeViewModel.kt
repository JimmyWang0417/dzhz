package com.xjtu.toolbox.degree

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.cache.DemoData
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.platform.KeyValueStore
import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.l10n.UiText
import com.xjtu.toolbox.score.l10n.ScoreStrings
import com.xjtu.toolbox.util.AppJson
import com.xjtu.toolbox.util.safeStringOrNull
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

internal class DegreePlanNotFoundException : IllegalStateException(ScoreStrings.current.degreePlanNotFound)
internal class DegreeGradesMissingException : IllegalStateException(ScoreStrings.current.degreeGradesUnavailable)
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
internal class DegreeViewModel(
    private val source: DegreeSource,
    pages: SavedPages? = null,
    planStore: (String) -> KeyValueStore = { keyValueStore(it) },
) : ViewModel() {
    private val demo = source is DemoData
    private val epoch = AccountContext.switchEpoch
    private val account = degreeAccount(source)
    private val preference = account?.let { DegreePlanPreference(it, planStore) }
    private val pages = pages.takeIf { account != null && !demo }
    private var mine: DegreeRaw? = null
    private var recalculateJob: Job? = null

    private fun current() = epoch == AccountContext.switchEpoch && account == degreeAccount(source)

    var defaultPlan by mutableStateOf(preference?.load()); private set
    var viewingPlan by mutableStateOf(defaultPlan); private set
    val browsing: Boolean get() = viewingPlan != null
    val isDefaultPlan: Boolean get() = browsing && viewingPlan?.code == defaultPlan?.code
    val canPersist: Boolean get() = preference != null && current()
    val canSaveDefault: Boolean get() = canPersist && browsing && !isDefaultPlan && !isLoading &&
        error == null && progress != null && viewingPlan?.name?.isNotBlank() == true
    var gradesMissing by mutableStateOf(false); private set

    var progress by mutableStateOf<DegreeProgress?>(null); private set
    var isLoading by mutableStateOf(true); private set
    var error by mutableStateOf<Throwable?>(null); private set

    /** 正显示着上次存下来的那份，它是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set
    var recalculating by mutableStateOf(false); private set
    var noticeText by mutableStateOf<UiText?>(null); private set
    val notice: String? get() = noticeText?.resolve()
    private var confirmed = if (account == null) emptyMap() else DegreeConfirmations.load(demo)

    var planResults by mutableStateOf<List<DegreePlanSummary>>(emptyList()); private set
    var planHasMore by mutableStateOf(false); private set
    var planLoading by mutableStateOf(false); private set
    var planErrorText by mutableStateOf<UiText?>(null); private set
    val planError: String? get() = planErrorText?.resolve()
    private var planJob: Job? = null
    private var loadJob: Job? = null

    /** 直接打开保存的方案时，尚未请求个人报告，年级来自目录项。 */
    val defaultGrade: String
        get() = listOf(viewingPlan?.grade, mine?.grade, defaultPlan?.grade)
            .firstOrNull { it?.length == 4 && it.toIntOrNull() != null } ?: todayOnCampus().year.toString()

    val gradeChoices: List<String>
        get() {
            val own = defaultGrade.toIntOrNull() ?: return listOf(defaultGrade)
            return (own + 2 downTo own - 2).map { it.toString() }
        }

    init {
        load()
    }

    fun load() {
        if (!current()) return
        loadJob?.cancel()
        isLoading = true
        error = null
        val plan = viewingPlan
        if (plan != null) noticeText = null
        loadJob = viewModelScope.launch {
            try {
                if (plan != null) {
                    val fresh = source.fetchPlan(plan)
                    if (!isActive || !current()) return@launch
                    if (!(plan.code.isNotBlank() && fresh.planCode == plan.code &&
                        (fresh.groups.isNotEmpty() || fresh.courses.isNotEmpty()))) {
                        throw DegreePlanNotFoundException()
                    }
                    // 即使取数端意外附带了个人报告，也不能用来评估其他方案。
                    progress = DegreeBuilder.build(fresh.copy(report = null))
                    gradesMissing = fresh.gradesMissing
                } else {
                    if (mine == null) pages?.read<DegreeRaw>(PAGE_KEY)?.let { last ->
                        if (!isActive || !current()) return@launch
                        savedAt = last.at
                        showMine(last.value)
                    }
                    if (!isActive || !current()) return@launch
                    val fresh = source.fetch()
                    if (!isActive || !current()) return@launch
                    // 成绩这次没取到：上次的更全，留着上次的
                    if (fresh.gradesMissing && savedAt != null) throw DegreeGradesMissingException()
                    savedAt = null
                    showMine(fresh)
                    isLoading = false
                    if (!fresh.gradesMissing) pages?.write(PAGE_KEY, fresh)
                }
                if (isActive && current()) isLoading = false
            } catch (e: Exception) {
                ensureActive()
                if (!current()) return@launch
                error = e
                isLoading = false
                if (plan != null && progress != null) noticeText = UiText.dynamic { ScoreStrings.of(it).degreeRefreshFallbackNotice }
            }
        }
    }

    private fun showMine(data: DegreeRaw) {
        mine = data
        progress = DegreeBuilder.build(data, confirmed)
        gradesMissing = data.gradesMissing
    }

    fun saveAsDefault() {
        if (canSaveDefault) persist(viewingPlan)
    }

    private fun persist(plan: DegreePlanSummary?): Boolean {
        if (preference == null || !current()) return false
        if (!preference.save(plan)) {
            // 回滚本身也可能失败，以实际能读回的选择为准。
            defaultPlan = preference.load(fallback = defaultPlan)
            noticeText = UiText.dynamic { lang ->
                val s = ScoreStrings.of(lang)
                if (defaultPlan == plan) s.degreeStorageErrorConfirm else s.degreeSaveDefaultFailed
            }
            return false
        }
        defaultPlan = plan
        noticeText = null
        return true
    }

    fun clearDefault() {
        if (persist(null) && browsing) backToMine()
    }

    /** 桌面端换页会复用账号下的 ViewModel。重进时结束临时预览，首次进入避免重复请求。 */
    fun onPageEntered() {
        if (!current()) return
        val saved = preference?.load(fallback = defaultPlan)
        defaultPlan = saved
        if (viewingPlan == saved) return
        if (saved != null) browse(saved) else backToMine()
    }

    fun openDefault() {
        defaultPlan?.let(::browse)
    }

    fun browse(plan: DegreePlanSummary) {
        if (!current()) return
        recalculateJob?.cancel()
        recalculating = false
        viewingPlan = plan
        progress = null
        gradesMissing = false
        load()
    }

    /** 临时查看教务方案不修改下次打开的默认项。 */
    fun backToMine() {
        if (!current()) return
        loadJob?.cancel()
        viewingPlan = null
        noticeText = null
        val own = mine
        if (own != null && savedAt == null) {
            isLoading = false
            error = null
            showMine(own)
        } else {
            progress = null
            gradesMissing = false
            mine = null
            load()
        }
    }

    fun searchPlans(keyword: String, grade: String) {
        if (!current()) return
        planJob?.cancel()
        planLoading = true
        planErrorText = null
        planJob = viewModelScope.launch {
            try {
                val page = source.searchPlans(keyword.trim(), grade)
                if (!isActive || !current()) return@launch
                planResults = page.plans
                planHasMore = page.total > page.plans.size
                planLoading = false
            } catch (e: Exception) {
                ensureActive()
                if (!current()) return@launch
                planResults = emptyList()
                planHasMore = false
                planErrorText = UiText.dynamic { ScoreStrings.of(it).degreePlanSearchError }
                planLoading = false
            }
        }
    }

    /** 用户点了「重新计算」才走教务那边算，算完再读一遍。 */
    fun recalculate() {
        if (recalculating || browsing || !current()) return
        recalculating = true
        noticeText = null
        recalculateJob = viewModelScope.launch {
            try {
                val done = source.recalculate()
                if (!isActive || !current()) return@launch
                if (!done) noticeText = UiText.dynamic { ScoreStrings.of(it).degreeRecalculatePending }
                load()
            } catch (e: Exception) {
                ensureActive()
                if (!current()) return@launch
                noticeText = UiText.dynamic { ScoreStrings.of(it).degreeRecalculateFailed }
            } finally {
                if (isActive) recalculating = false
            }
        }
    }

    fun confirm(course: DegreeLooseCourse, nodeId: String) = update(confirmed + (course.code.trim().uppercase() to nodeId))

    fun reassign(code: String, nodeId: String) = update(confirmed + (code.trim().uppercase() to nodeId))

    fun undoConfirm(code: String) = update(confirmed - code.trim().uppercase())

    private fun update(value: Map<String, String>) {
        if (browsing || !current()) return
        confirmed = value
        if (account != null) DegreeConfirmations.save(value, demo)
        mine?.let(::showMine)
    }

    private companion object {
        const val PAGE_KEY = "degree"
    }
}
