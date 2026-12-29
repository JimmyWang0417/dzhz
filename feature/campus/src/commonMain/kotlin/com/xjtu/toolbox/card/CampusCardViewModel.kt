package com.xjtu.toolbox.card

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.util.LatestRequest
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.yearMonth
import kotlin.time.Clock

internal enum class TimeRange(val label: String, val months: Int?) {
    ONE_MONTH("1个月", 1), // l10n-ignore
    THREE_MONTHS("3个月", 3), // l10n-ignore
    SIX_MONTHS("半年", 6), // l10n-ignore
    ONE_YEAR("1年", 12), // l10n-ignore
    CUSTOM("自定义", null); // l10n-ignore

    fun localizedLabel(strings: CampusStringsTable): String = when (this) {
        ONE_MONTH -> strings.cardRange1m
        THREE_MONTHS -> strings.cardRange3m
        SIX_MONTHS -> strings.cardRange6m
        ONE_YEAR -> strings.cardRange1y
        CUSTOM -> strings.cardRangeCustom
    }

    fun resolve(customStart: LocalDate, customEnd: LocalDate): Pair<LocalDate, LocalDate> {
        // `java.time` 的 `LocalDate.now().minusMonths(n)` → kotlinx-datetime 的
        // `todayOnCampus().minus(n, DateTimeUnit.MONTH)`（按学校时区的今天、日历减法）
        if (this == CUSTOM) return if (customStart > customEnd) customEnd to customStart else customStart to customEnd
        val today = todayOnCampus()
        return today.minus(months ?: 1, DateTimeUnit.MONTH) to today
    }
}

/**
 * 「自定义」子菜单里的常用区间。学期按学年对半分（9–2 月秋季、3–8 月春季）：
 * 假期不刷卡，多算进来的几周不影响统计。
 */
internal fun quickRanges(today: LocalDate): List<Pair<String, Pair<LocalDate, LocalDate>>> {
    val month = today.yearMonth
    val last = month.minus(1, DateTimeUnit.MONTH)
    val m = today.month.number
    val termStart = when {
        m >= 9 -> LocalDate(today.year, 9, 1)
        m <= 2 -> LocalDate(today.year - 1, 9, 1)
        else -> LocalDate(today.year, 3, 1)
    }
    val strings = CampusStrings.current
    return listOf(
        strings.cardQuickThisMonth to (month.firstDay to today),
        strings.cardQuickLastMonth to (last.firstDay to last.lastDay),
        strings.cardQuickThisTerm to (termStart to today),
        strings.cardQuickLastTerm to (termStart.minus(6, DateTimeUnit.MONTH) to termStart.minus(1, DateTimeUnit.DAY)),
    )
}

/** 按当前流水算出的各项统计；流水一变整份重算。 */
internal data class CardStats(
    val monthly: List<MonthlyStats> = emptyList(),
    val categories: Map<String, Double> = emptyMap(),
    /** 餐饮内部的主食构成：顶层分类里餐饮常年 95%+，真正能看出差别的是这一层。 */
    val food: Map<String, Double> = emptyMap(),
    val mealTimes: Map<String, MealTimeStats> = emptyMap(),
    val activeDays: Int = 0,
    val hourly: List<Int> = emptyList(),
    /** 近 30 天在校日均，「约够几天」用。 */
    val dailyRate: Double? = null,
    val weekdayWeekend: Pair<DayTypeStats, DayTypeStats>? = null,
    /** 干饭人账单，按当前选的时间范围算。 */
    val mealReport: MealReport? = null,
    /** 吃饭画像标签，见 [CampusCardAnalysis.personaTags]。 */
    val tags: List<Pair<String, String>> = emptyList(),
)

internal sealed interface CampusCardEvent {
    data object AuthExpired : CampusCardEvent
    /** 余额和今日消费已落盘，首页要重读。 */
    data object CacheUpdated : CampusCardEvent
    data class Message(val text: String, val long: Boolean = false) : CampusCardEvent
}

/** 页面上这份流水和统计实际对应的范围：和数据一起换上，换失败就不动。 */
internal data class ShownRange(
    val kind: TimeRange,
    val start: LocalDate,
    val end: LocalDate,
    /** 这份流水取到的时刻（epoch ms）；来自缓存时是缓存写入时刻。 */
    val updatedAt: Long,
) {
    val label: String get() = localizedLabel(CampusStrings.current)
    fun localizedLabel(strings: CampusStringsTable): String =
        if (kind == TimeRange.CUSTOM) formatRangeChip(start, end) else strings.cardRangeRecent(kind.localizedLabel(strings))
}

/** 页面、ViewModel 和缓存使用同一代账号。即使切回同一个账号也不会命中已失效的页面。 */
internal data class CardPageOwner(
    val accountId: String? = AccountContext.activeAccountId,
    val epoch: Long = AccountContext.switchEpoch,
) {
    val key: String get() = "campus_card:$epoch:$accountId"
    fun isCurrent(): Boolean = AccountContext.activeAccountId == accountId && AccountContext.switchEpoch == epoch
}

/** 校园卡的 ViewModel。 */
internal class CampusCardViewModel(
    /** 本端的取数 + 落盘实现（Android = `AppCampusCardSource`，Web = `CampusCardNetApi`）。 */
    private val source: CampusCardSource,
    private val saved: SavedStateHandle,
    /** 见类 KDoc：Android = 刷新桌面小组件；Web = 空。 */
    private val onBalanceChanged: () -> Unit = {},
    private val now: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val owner: CardPageOwner = CardPageOwner(),
) : ViewModel() {
    // A → B → A 也是新会话。通知可能在写完缓存之后才被首页接收。
    private val eventChannel = Channel<CampusCardEvent>(Channel.BUFFERED)
    // 事件可能在切回同一账号后才出队，仍须核对原页面的会话代次。
    val events = eventChannel.receiveAsFlow().mapNotNull { it.takeIf { owner.isCurrent() } }

    var isLoading by mutableStateOf(true); private set
    /** 已有内容时换范围 / 刷新：不挡整页，只在标签行下面显示细进度条。 */
    var isReloadingRange by mutableStateOf(false); private set
    var isLoadingMore by mutableStateOf(false); private set
    /** 余额和流水都没有时的整页错误。 */
    var errorMessage by mutableStateOf<String?>(null); private set
    /** 流水这一份没取到（余额可能已经更新）：页面常驻提示「仍是哪段、什么时候的数据」和重试。 */
    var transactionsError by mutableStateOf<String?>(null); private set
    var cardInfo by mutableStateOf<CardInfo?>(null); private set
    var transactions by mutableStateOf<List<Transaction>>(emptyList()); private set
    var stats by mutableStateOf(CardStats()); private set
    /** [transactions]、[stats] 对应的范围；还没有任何流水时为空。 */
    var shown by mutableStateOf<ShownRange?>(null); private set

    /** 菜单里选中的范围（请求的）；数据到了才成为 [shown]，失败退回 [shown]。 */
    var timeRange by mutableStateOf(saved[KEY_RANGE] ?: TimeRange.ONE_MONTH); private set
    private var customStart: LocalDate = saved.get<String>(KEY_START)?.let(LocalDate::parse) ?: todayOnCampus().minus(1, DateTimeUnit.MONTH)
    private var customEnd: LocalDate = saved.get<String>(KEY_END)?.let(LocalDate::parse) ?: todayOnCampus()
    private val requests = LatestRequest(viewModelScope)
    private val accountId = owner.accountId
    private fun switched() = !owner.isCurrent()

    val range: Pair<LocalDate, LocalDate> get() = timeRange.resolve(customStart, customEnd)

    init {
        val initial = requests.current
        viewModelScope.launch {
            if (switched()) return@launch
            // 缓存覆盖的区间可能比当前范围宽：先裁到当前范围，首屏与网络结果一致，不会闪一下多出来的面板
            //（裁剪由端口做：`snapshot(from, to)` 返回的就是这一段）
            val (start, end) = range
            val cached = source.snapshot(start, end, accountId)
            if (!initial.isCurrent || switched()) return@launch
            if (cached != null) {
                if (!initial.show(cached.transactions, ShownRange(timeRange, start, end, cached.savedAt))) return@launch
                cardInfo = cached.cardInfo
                isLoading = false
            }
            load(silent = transactions.isNotEmpty())
        }
    }

    fun selectRange(value: TimeRange) {
        if (value == timeRange) return
        choose(value, customStart, customEnd)
        load(silent = true)
    }

    fun selectCustomRange(start: LocalDate, end: LocalDate) {
        choose(TimeRange.CUSTOM, start, end)
        load(silent = true)
    }

    private fun choose(kind: TimeRange, start: LocalDate, end: LocalDate) {
        customStart = start
        customEnd = end
        saved[KEY_START] = start.toString()
        saved[KEY_END] = end.toString()
        timeRange = kind
        saved[KEY_RANGE] = kind
    }

    /** 换上新流水：统计在后台算好，再连同它的范围一次性换上。 */
    private suspend fun LatestRequest.Round.show(all: List<Transaction>, range: ShownRange): Boolean {
        val computed = withContext(Dispatchers.Default) { computeStats(all, range.start, range.end, accountId) }
        if (!isCurrent || switched()) return false
        transactions = all
        stats = computed
        shown = range
        return true
    }

    private fun computeStats(all: List<Transaction>, start: LocalDate, end: LocalDate, accountId: String?): CardStats {
        val (meals, days) = analyzeMealTimes(all)
        val food = breakdownFood(all)
        val hourly = hourlyMeals(all)
        return CardStats(
            monthly = calculateMonthlyStats(all, start, end),
            categories = categorizeSpending(all),
            food = food,
            mealTimes = meals,
            activeDays = days,
            hourly = hourly,
            dailyRate = dailySpendRate(all),
            weekdayWeekend = analyzeWeekdayVsWeekend(all),
            mealReport = MealReport.build(all) { categoryOf(it) == "餐饮" }, // l10n-ignore
            tags = CampusCardAnalysis.personaTags(
                food, meals, days, hourly, slotRegular(all),
                // 家乡口味：生源地从学号推（见 ProvinceCode），和手账星盘页同一份判据（HometownTaste）
                taste = HometownTaste.profile(
                    accountId?.let { com.xjtu.toolbox.account.ProvinceCode.of(it) }, all,
                ),
            ),
        )
    }

    /**
     * 余额和流水各取各的：余额成了就先换上并落盘；流水成了才连同范围换上。
     * 流水失败时页面留在原来那段（菜单也退回去），常驻提示和重试；两样都没有才给整页错误。
     */
    fun load(silent: Boolean = false) {
        if (switched()) return
        val hasContent = transactions.isNotEmpty() || cardInfo != null
        if (silent || hasContent) isReloadingRange = true else isLoading = true
        errorMessage = null
        // 发请求前定下账号和范围，缓存读写都落在它名下；中途切了账号，结果直接丢弃
        val kind = timeRange
        val (start, end) = range
        requests.restart {
            try {
                val (info, all) = coroutineScope {
                    // 阻塞式 IO 由端口实现自己包，这里只剩合并/去重/排序的纯计算。
                    val txs = async(Dispatchers.Default) { attempt { fetchRange(start, end, accountId) } }
                    val info = attempt { source.card() }
                    info.onSuccess {
                        if (isCurrent && !switched()) {
                            cardInfo = it
                            // 余额先写：流水失败时它照样落盘。
                            source.persistCard(it, accountId)
                        }
                    }
                    info to txs.await()
                }
                if (!isCurrent || switched()) return@restart
                val expired = listOf(info, all).any { it.exceptionOrNull() is SessionExpiredFailure }
                if (expired) {
                    eventChannel.send(CampusCardEvent.AuthExpired)
                    return@restart
                }
                all.onSuccess { list ->
                    if (!show(list, ShownRange(kind, start, end, now()))) return@restart
                    transactionsError = null
                    // 失败时页面上的旧余额可能已落后于磁盘，只把新流水交给存储层。
                    val card = info.getOrNull()
                    if (card == null) source.persistTransactions(list, start, end, accountId)
                    else source.persist(card, list, start, end, accountId)
                }
                if (!isCurrent || switched()) return@restart
                if (info.isSuccess) {
                    onBalanceChanged()
                    eventChannel.send(CampusCardEvent.CacheUpdated)
                }
                info.exceptionOrNull()?.takeIf { all.isSuccess && cardInfo != null }?.let {
                    val strings = CampusStrings.current
                    eventChannel.send(CampusCardEvent.Message(strings.cardBalanceUpdateFailed(FriendlyError.of(it, strings.cardActionLoadBalance))))
                }
                all.exceptionOrNull()?.let { failure -> onTransactionsFailed(FriendlyError.of(failure, CampusStrings.current.cardActionLoadTx)) }
            } finally {
                if (isCurrent) {
                    isLoading = false
                    isReloadingRange = false
                }
            }
        }
    }

    private suspend fun onTransactionsFailed(message: String) {
        val kept = shown
        if (kept == null && cardInfo == null) {
            errorMessage = message
            return
        }
        transactionsError = message
        if (kept != null && (kept.kind != timeRange || (kept.start to kept.end) != range)) {
            // 换范围没成：菜单退回页面上那段，免得勾着新范围、显示旧数据
            val strings = CampusStrings.current
            val wanted = if (timeRange == TimeRange.CUSTOM) formatRangeChip(range.first, range.second) else strings.cardRangeRecent(timeRange.localizedLabel(strings))
            choose(kept.kind, kept.start, kept.end)
            eventChannel.send(CampusCardEvent.Message(strings.cardSwitchRangeFailed(wanted, message)))
        }
    }

    /**
     * 缓存覆盖了这段范围就从最新往回拉，接上缓存为止（平时一页）；否则整段拉。
     * 以前固定补最近 7 天，隔了一周以上没打开，中间那段就漏了。
     */
    private suspend fun fetchRange(start: LocalDate, end: LocalDate, accountId: String?): List<Transaction> {
        val cached = source.snapshot(start, end, accountId)
        val cachedStart = cached?.rangeStart?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        // 旧版本最多缓存 12 页，却标记整段已覆盖；完整拉取后再覆盖快照，修复这类旧缓存。
        if (cached == null || !cached.transactionsComplete || cachedStart == null || cachedStart > start || cached.transactions.isEmpty()) {
            return source.allTransactions(start, end, maxPages = 400)
        }
        val known = cached.transactions.mapTo(HashSet()) { it.uniqueKey() }
        val fresh = source.transactionsUntilKnown(start, end, maxPages = 400, pageSize = PAGE_SIZE) { it.uniqueKey() in known }
        return (fresh + cached.transactions.filter { tx -> tx.date()?.let { it in start..end } == true })
            .distinctBy { it.uniqueKey() }
            .sortedByDescending { it.time }
    }

    fun loadMore() {
        val range = shown ?: return
        if (isLoadingMore || switched()) return
        isLoadingMore = true
        val held = transactions
        requests.current.launch {
            try {
                // 服务端按 50 条一页排。已有列表可能是缓存合并出来的，条数不一定正好落在页边界：
                // 从已有条数所在的那一页接着拉，重叠的几条靠唯一键去掉，既不跳页也不重复。
                val (_, more) = source.transactions(
                    from = range.start,
                    to = range.end,
                    page = held.size / PAGE_SIZE + 1,
                    pageSize = PAGE_SIZE,
                )
                val known = held.mapTo(HashSet()) { it.uniqueKey() }
                val fresh = more.filter { known.add(it.uniqueKey()) }
                // 拉的过程中换了范围或刷新过列表：这批结果对不上了，丢掉
                if (fresh.isNotEmpty() && isCurrent && !switched() && transactions === held) {
                    val all = held + fresh
                    val computed = withContext(Dispatchers.Default) { computeStats(all, range.start, range.end, accountId) }
                    if (!isCurrent || switched() || transactions !== held) return@launch
                    stats = computed
                    transactions = all
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (!isCurrent || switched()) return@launch
                if (e is SessionExpiredFailure) {
                    eventChannel.send(CampusCardEvent.AuthExpired)
                } else {
                    eventChannel.send(CampusCardEvent.Message(CampusStrings.current.cardLoadMoreFailed))
                }
            } finally {
                if (isCurrent) isLoadingMore = false
            }
        }
    }

    private companion object {
        const val PAGE_SIZE = 50
        const val KEY_RANGE = "range"
        const val KEY_START = "customStart"
        const val KEY_END = "customEnd"
    }
}

/** 把失败收成 [Result]，但取消照样往外抛（`runCatching` 会把取消也吞掉）。 */
private suspend inline fun <T> attempt(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    Result.failure(e)
}

private fun Transaction.date(): LocalDate? = runCatching { LocalDate.parse(time.substringBefore(" ")) }.getOrNull()
