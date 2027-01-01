package com.xjtu.toolbox.bus

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.cache.SavedPages
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import kotlinx.serialization.Serializable
import kotlin.time.Clock

/** 余量一直在变，切日期、下拉都现查。班次变得少：先显示上次的，里面的座位数抹掉，等现查的来了再显示。 */
internal class BusViewModel(
    private val source: BusSource,
    today: LocalDate = todayOnCampus(),
    private val pages: SavedPages? = null,
    /** 现查到了哪天的时刻表。 */
    private val onLoaded: (LocalDate, List<BusRun>) -> Unit = { _, _ -> },
) : ViewModel() {
    /** 正显示着上次的班次（没有座位数），它是什么时候的。 */
    var savedAt by mutableStateOf<Long?>(null); private set

    var dates: List<LocalDate> by mutableStateOf(datesFrom(today)); private set

    private fun datesFrom(day: LocalDate) = List(DAY_COUNT) { day.plus(DatePeriod(days = it)) }

    /**
     * 页面开着跨过零点（或留在返回栈里第二天才回来）时，把「今天」往后挪：不挪的话第一个日期还是昨天、
     * 却标着「今天」（#1028）。原来选的是「今天」就跟着换到新的今天。
     */
    fun rollToToday(today: LocalDate = todayOnCampus()) {
        if (dates.first() == today) return
        val wasToday = date == dates.first()
        dates = datesFrom(today)
        if (wasToday || date !in dates) {
            date = today
            runs = null
            savedAt = null
            load()
        }
    }

    var date by mutableStateOf(today); private set
    /** 所选那天的班次。null = 还没拉到；空列表 = 那天没有校车。 */
    var runs by mutableStateOf<List<BusRun>?>(null); private set
    var isLoading by mutableStateOf(true); private set
    var error by mutableStateOf<Throwable?>(null); private set
    var query by mutableStateOf("")
    var category by mutableStateOf<String?>(null)

    val categories: List<String> get() = runs.orEmpty().map { it.category }.filter { it.isNotEmpty() }.distinct()
    val shown: List<BusRun>
        get() = BusRules.search(runs.orEmpty(), query).filter { run -> category.let { it == null || run.category == it } }

    private var job: Job? = null
    private var checkJob: Job? = null

    /** 线路名 → 分类，从带标签的那几天学来。 */
    private val lineCategories = mutableMapOf<String, String>()

    init {
        load()
    }

    fun selectDate(value: LocalDate) {
        if (value == date) return
        date = value
        runs = null
        savedAt = null
        load()
    }

    /** [day] 的班次，不换掉正在看的那天；没查到是 null。 */
    suspend fun runsOn(day: LocalDate): List<BusRun>? = runs.takeIf { day == date && savedAt == null } ?: try {
        source.runs(day)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 改了重复的日子后就地核对一次时刻表；连着点几下只查最后一次。没查成的等每天那次。 */
    fun checkSoon(check: suspend (BusSource) -> Unit) {
        checkJob?.cancel()
        checkJob = viewModelScope.launch {
            delay(CHECK_DELAY_MS)
            try {
                check(source)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    fun load() {
        job?.cancel()
        isLoading = true
        error = null
        val target = date
        job = viewModelScope.launch {
            try {
                if (runs == null) showSaved(target)
                val loaded = source.runs(target)
                savedAt = null
                onLoaded(target, loaded)
                loaded.forEach { if (it.category.isNotEmpty()) lineCategories[it.lineName] = it.category }
                // 明后天的班次上游常常还没打分类标签：按线路名补上已知的分类，补不上就拿线路名当分类，
                // 不然这两天整排筛选都不出来
                runs = loaded.map { run ->
                    if (run.category.isNotEmpty()) run
                    else run.copy(category = lineCategories[run.lineName] ?: run.lineName)
                }
                // 兴庆班车不是天天有：换天后选中的分类可能没了，别留一个空列表
                if (category !in categories) category = null
                isLoading = false
                remember(target, runs.orEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                isLoading = false
            }
        }
    }

    private suspend fun showSaved(target: LocalDate) {
        val saved = pages?.read<Map<String, SavedDay>>(PAGE_KEY)?.value?.get(target.toString()) ?: return
        if (date != target) return
        saved.runs.forEach { if (it.category != it.lineName) lineCategories[it.lineName] = it.category }
        runs = saved.runs.map { it.copy(seats = 0, usedSeats = 0) }
        if (category !in categories) category = null
        savedAt = saved.at
    }

    /** 只留今天起的几天。 */
    private suspend fun remember(target: LocalDate, value: List<BusRun>) {
        val keep = dates.mapTo(HashSet()) { it.toString() }
        val old = pages?.read<Map<String, SavedDay>>(PAGE_KEY)?.value.orEmpty()
        pages?.write(PAGE_KEY, old.filterKeys { it in keep } + (target.toString() to SavedDay(value, Clock.System.now().toEpochMilliseconds())))
    }

    /** 几天存在一起，各记各的时间：刷新今天不会让明天那份显得也是新的。 */
    @Serializable
    private data class SavedDay(val runs: List<BusRun>, val at: Long)

    private companion object {
        const val PAGE_KEY = "bus"
        const val DAY_COUNT = 3
        const val CHECK_DELAY_MS = 600L
    }
}
