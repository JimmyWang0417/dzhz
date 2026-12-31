package com.xjtu.toolbox.card


import io.github.dzhz.ui.lists.PageList
import io.github.dzhz.ui.surface.ContinuousRoundedShape
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.Brights
import io.github.dzhz.ui.motion.RollText
import io.github.dzhz.ui.media.MiniBars
import io.github.dzhz.ui.media.MiniBar
import io.github.dzhz.ui.controls.CountBadge
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.ProgressLine
import io.github.dzhz.ui.media.RingPart
import io.github.dzhz.ui.media.RingChart
import io.github.dzhz.ui.lists.LegendItem
import io.github.dzhz.ui.lists.Legend
import androidx.compose.runtime.mutableIntStateOf
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.LoadingArc
import com.xjtu.toolbox.ui.PrivateThings
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.effect.PrivateContent
import io.github.dzhz.ui.controls.TextLink
import com.xjtu.toolbox.platform.showBriefMessage
import androidx.compose.material.icons.automirrored.filled.MenuBook
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.controls.BackButton
import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.produceState
import androidx.compose.material.icons.automirrored.filled.TrendingDown
import androidx.compose.material.icons.automirrored.filled.TrendingUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.filled.AccountBalanceWallet
import androidx.compose.material.icons.filled.Restaurant
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import io.github.dzhz.ui.overlay.anchorCompanion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.adaptive.readableWidth
import io.github.dzhz.ui.controls.AppDatePickerDialog
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.background.MeshBackground
import io.github.dzhz.ui.surface.appCardShadow
import io.github.dzhz.ui.motion.enterOnce
import io.github.dzhz.ui.glass.PageScaffold
import com.xjtu.toolbox.util.todayOnCampus
import kotlin.math.abs
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import com.xjtu.toolbox.nav.AppRoute
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.util.CampusTimeZone
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

// ==================== 时间范围枚举 ====================

// 年不补零，月、日也**不补零**（`2026/9/1`，不是 `2026/09/01`）。
private fun slashDate(date: LocalDate): String = "${date.year}/${date.month.number}/${date.day}"

private fun slashMonthDay(date: LocalDate): String = "${date.month.number}/${date.day}"

internal fun formatRangeChip(start: LocalDate, end: LocalDate): String {
    return if (start.year == end.year) {
        "${slashMonthDay(start)}–${slashMonthDay(end)}"
    } else {
        "${slashDate(start)}–${slashDate(end)}"
    }
}

/** 加餐券入口的状态：值 + 说明 + 待领与待用的总张数（右上角按钮的数字气泡）。 */
data class CouponEntryStat(val value: String = "", val detail: String? = null, val badge: Int = 0)

/** 校园卡：概览 / 流水 / 分析三栏（宽屏左概览右「流水 / 分析」）。 */
@Composable
fun CampusCardScreen(
    /** 本端的取数 + 落盘（Android = `AppCampusCardSource`，Web = `CampusCardNetApi`）。 */
    source: CampusCardSource,
    onBack: () -> Unit,
    // 「界面风格：经典」时传 false，顶栏退回不透明——玻璃开关接口
    // 第 5 条。默认 false，和 agent/ProactiveBubble.kt 的 glass 参数一个约定：
    // 接上设置项之前先按「经典」的不透明样式来，不在没接设置项的分支里提前显示玻璃。
    glass: Boolean = false,
    onOpenCoupon: () -> Unit = {},
    /** 「余额和今日消费已落盘」——Android 用它给首页 tab 的缓存版本号 +1（首页 tab 一直留在组合里，只认这个版本号：不递增的话充值后回到首页还是旧余额）；Web 没有那个首页缓存⇒ 空实现。 */
    onCacheUpdated: () -> Unit = {},
    /** 桌面小组件刷新（Android = `CampusCardWidgetUpdater.requestUpdate`）；Web 没有小组件 ⇒ 空。 */
    onBalanceChanged: () -> Unit = {},
    /** 「加餐券」那条二级入口的两行状态（值 + 说明），由宿主读自己那份首页摘要（Android = `HomeStats.pushed(context, AppRoute.Coupon)`，读的是 DataCache/SharedPreferences）。 */
    couponStat: (suspend () -> CouponEntryStat?)? = null,
    /** 宿主的 saved state（「选的时间范围」在进程被回收后要还在）。 */
    savedState: CreationExtras.() -> SavedStateHandle = { SavedStateHandle() },
    /** 「干饭人账单」海报怎么存图（Android 分享、桌面存 PNG）；null（Web）就不显示这个入口。 */
    mealReportExport: MealReportExport? = null,
    /** 宿主前台刷新得到的实时余额，保留本页当前的流水范围、分页位置与卡面状态。 */
    cachedBalance: Double? = null,
) {
    val authExpiry = LocalAuthExpiry.current
    val strings = CampusStrings.current
    val common = CommonStrings.current
    val owner = CardPageOwner()
    val vm: CampusCardViewModel = viewModel(key = owner.key) {
        CampusCardViewModel(source, savedState(), onBalanceChanged, owner = owner)
    }
    if (!owner.isCurrent()) return
    val cardInfo = vm.cardInfo?.let { if (cachedBalance == null) it else it.copy(balance = cachedBalance) }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.cardTitle, hint = strings.cardPidaiHint) {
        val info = cardInfo ?: return@ReportToPidai null
        val list = vm.transactions
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(strings.cardPidaiFilterRange, vm.timeRange.localizedLabel(strings))
            note(
                strings.cardPidaiBalance(info.balance) +
                    (if (info.pendingAmount != 0.0) strings.cardPidaiPending(info.pendingAmount) else "") +
                    (if (info.lostFlag) strings.cardPidaiLost else "") + (if (info.frozenFlag) strings.cardPidaiFrozen else "") +
                    strings.cardPidaiSpend(kotlin.math.round(-list.filter { it.amount < 0 }.sumOf { it.amount } * 100) / 100),
            )
            vm.stats.categories.takeIf { it.isNotEmpty() }?.let { cats ->
                note(strings.cardPidaiCategories(cats.entries.sortedByDescending { it.value }.joinToString("，") { (k, v) -> strings.cardPidaiCatItem(categoryLabel(k, strings), kotlin.math.round(v * 100) / 100) })) // l10n-ignore
            }
            section(strings.cardPidaiSectionTx, list, max = 30) { strings.cardPidaiTxLine(it.time, it.displayMerchant, it.amount) }
        }
    }
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            if (!owner.isCurrent()) return@collect
            when (event) {
                // 会话失效：与校历/体测/成绩同一条缝（:app 注入 AppLoginState.handleAuthExpired）
                CampusCardEvent.AuthExpired -> authExpiry.onAuthExpired(
                    AppRoute.CampusCard, hasContent = { vm.transactions.isNotEmpty() || vm.cardInfo != null }, onBack,
                )
                CampusCardEvent.CacheUpdated -> onCacheUpdated()
                is CampusCardEvent.Message -> showBriefMessage(event.text)
            }
        }
    }
    val transactions = vm.transactions
    val stats = vm.stats
    // 选的范围不含今天（上月、上学期）时，这段流水说不出今天刷没刷
    val todaySummary = remember(transactions, vm.shown) {
        todaySummaryOf(transactions).takeIf { vm.shown.let { it == null || it.end >= com.xjtu.toolbox.util.todayOnCampus() } }
    }

    // 选项卡: 0=概览 1=流水 2=分析
    var selectedTab by rememberSaveable(vm) { mutableIntStateOf(0) }
    var showCustomRange by remember { mutableStateOf(false) }
    var searchQuery by rememberSaveable(vm) { mutableStateOf("") }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var showRangeMenu by remember { mutableStateOf(false) }
    // 菜单里选中的范围（请求的）：只给菜单用
    val menuRangeLabel = if (vm.timeRange == TimeRange.CUSTOM) {
        vm.range.let { (start, end) -> formatRangeChip(start, end) }
    } else {
        strings.cardRangeRecent(vm.timeRange.localizedLabel(strings))
    }
    // 页面上这份数据实际的范围：副标题、流水和分析栏的小字都说它，换范围没成功之前不变
    val shown = vm.shown
    val rangeLabel = shown?.localizedLabel(strings).orEmpty()
    // 宽屏「流水 / 分析」两栏的选中项。标签行在顶栏里，所以提到 Scaffold 外面
    val isWideTop = io.github.dzhz.ui.adaptive.isWideLayout()
    var wideTab by rememberSaveable(vm) { mutableIntStateOf(0) }
    PageScaffold(
        title = strings.cardTitle,
        largeTitle = strings.cardTitle,
        subtitle = shown?.localizedLabel(strings),
        navigationIcon = {
            BackButton(onBack)
        },
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (couponStat != null) {
                    val stat by produceState<CouponEntryStat?>(null, vm) { value = couponStat.invoke() }
                    CouponTopAction(badge = stat?.badge ?: 0, onOpen = onOpenCoupon)
                }
                Box {
                io.github.dzhz.ui.glass.GlassIconMenu(
                    expanded = showRangeMenu,
                    onExpandedChange = { showRangeMenu = it },
                    icon = { Icon(Icons.Default.DateRange, contentDescription = strings.cardMenuRangeDesc(menuRangeLabel)) },
                ) {
                    TimeRange.entries.filter { it != TimeRange.CUSTOM }.forEach { range ->
                        option(strings.cardRangeRecent(range.localizedLabel(strings)), selected = range == vm.timeRange) { vm.selectRange(range) }
                    }
                    divider()
                    val custom = vm.timeRange == TimeRange.CUSTOM
                    submenu(strings.cardRangeCustom, summary = menuRangeLabel.takeIf { custom }) {
                        quickRanges(todayOnCampus()).forEach { (label, dates) ->
                            option(label, selected = custom && vm.range == dates) {
                                vm.selectCustomRange(dates.first, dates.second)
                            }
                        }
                        divider()
                        option(strings.cardMenuPickDates) { showCustomRange = true }
                    }
                }
            }
            }
        },
        bottomContent = {
            val showTabs = !(cardInfo == null && transactions.isEmpty() &&
                (vm.isLoading || vm.errorMessage != null))
            if (showTabs) io.github.dzhz.ui.page.DockedPageTabs(
                tabs = if (isWideTop) listOf(strings.cardTabTransactions, strings.cardTabAnalytics) else listOf(strings.cardTabOverview, strings.cardTabTransactions, strings.cardTabAnalytics),
                selectedTabIndex = if (isWideTop) wideTab else selectedTab,
                onTabSelected = { if (isWideTop) wideTab = it else selectedTab = it },
            )
            if (vm.isReloadingRange) {
                ProgressLine(
                progress = null,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    height = 2.dp,
                )
            }
            vm.transactionsError?.takeIf { showTabs && !vm.isReloadingRange }?.let { error ->
                StaleTransactionsBar(shown = shown, error = error, onRetry = { vm.load(silent = true) })
            }
        },
        scrollBehavior = scrollBehavior,
    ) { page ->
        val rangeDates = shown?.let { it.start to it.end } ?: vm.range
        CustomRangeDialog(
            show = showCustomRange,
            initialStart = vm.range.first,
            initialEnd = vm.range.second,
            onDismiss = { showCustomRange = false },
            onConfirm = { start, end ->
                showCustomRange = false
                vm.selectCustomRange(start, end)
            }
        )
        when {
            // 骨架外层已经扣过「横向 + 底部」，这里只要顶栏那一截，别再 padding(page.scaffold)
            vm.isLoading && cardInfo == null && transactions.isEmpty() ->
                LoadingState(strings.cardLoading, Modifier.fillMaxSize().padding(top = page.top))
            vm.errorMessage != null && transactions.isEmpty() && cardInfo == null ->
                ErrorState(vm.errorMessage.orEmpty(), { vm.load() }, Modifier.fillMaxSize().padding(top = page.top))
            else -> {
                // 内容改成从顶栏下面穿过：不再用 Scaffold 的 padding 把整页
                // 往下推，而是让横滑翻页器铺满整个 Box（从 y=0 开始），列表用
                // contentPadding.top 把「顶栏 + 标签行 + 时间选择器」的高度让出来。这样
                // 初始状态和以前看着一样，往上滚动时余额卡才能真的滚到顶栏下面、透出玻璃。
                // 标签行挂在顶栏里（bottomContent），和顶栏一起是一整块玻璃，
                // 所以 Scaffold 的 padding 顶部已经连标签行一起算进去了。
                // page.top 就是 glassTop 的结果 —— 骨架里那次 glassTop 返回的是「见过的最高顶栏」
                // （follow.stable），本身已经是稳定值，折叠时不会每帧变，直接用就行。
                // 千万别再拿 page.scaffold 去算：那是原始测量值，列表首项会平白多空一段。
                val topInset = page.top
                val topContentPadding = topInset

                var isPullRefreshing by remember { mutableStateOf(false) }
                LaunchedEffect(vm.isLoading, vm.isReloadingRange) {
                    if (!vm.isLoading && !vm.isReloadingRange) isPullRefreshing = false
                }

                // 平板横屏：左栏概览、右栏「流水 / 分析」，一屏同时看到余额、汇总和明细。
                // 三栏是同一份数据的三种看法，经常要对照着看，所以宽屏下并排摆，而不是像设置页那样
                // 做成左侧目录一次只看一栏。宽屏不再用 readableWidth 限宽，否则左右各空出四分之一。
                val isWide = isWideTop
                // 分栏标签（宽屏只有右栏的「流水 / 分析」）
                Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(if (isWide) Modifier else Modifier.readableWidth())
                ) {
                    DropRefresh(
                        refreshing = isPullRefreshing,
                        onRefresh = {
                            isPullRefreshing = true
                            vm.load(silent = true)
                        },
                        scrollBehavior = scrollBehavior,
                        // 内容从顶栏下面穿过以后，这一层铺满整页、从屏幕顶边算起；
                        // 不告诉它顶栏和标签行有多高，指示器就会从屏幕顶边拉出来，而不是大标题下面。
                        topPadding = topContentPadding,
                        // 采样层和页面底色挂在刷新层外面：挂在内容上的话，内容排在刷新头后面、
                        // 底色会把刷新头盖住，只从顶栏下沿露出一截。
                        // 不要在这里再补顶栏位移：骨架的 glassSource 在布局阶段已经补过，
                        // 再补一次就是两倍，折叠后内容会顶到顶栏底下。
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        // 横滑切栏（概览/流水/分析），用契约组件 AppTabPager；标签行仍由下面的
                        // AppSegmentedTabs 负责点击切换，两者共用同一个 selectedTab。
                        if (isWide) {
                            Row(Modifier.fillMaxSize()) {
                                Box(Modifier.weight(0.42f).fillMaxHeight()) {
                                    // 右栏就是完整的流水，左栏不再重复「最近交易」
                                    OverviewTab(
                                        cardInfo, stats.monthly, emptyList(), todaySummary, stats.dailyRate,
                                        stats.activeDays, rangeDates.first, rangeDates.second, topInset,
                                        allTransactions = vm.transactions,
                                        onOpenAnalytics = { wideTab = 1 },
                                    )
                                }
                                Box(Modifier.weight(0.58f).fillMaxHeight()) {
                                    AppTabPager(
                                        pageCount = 2,
                                        selectedTabIndex = wideTab,
                                        onTabSelected = { wideTab = it },
                                        modifier = Modifier.fillMaxSize(),
                                    ) { tab ->
                                        when (tab) {
                                            0 -> TransactionTab(
                                                transactions, transactions.size, vm.isLoadingMore, searchQuery,
                                                onSearchChange = { searchQuery = it }, onLoadMore = vm::loadMore,
                                                topContentPadding = topContentPadding, rangeLabel = rangeLabel,
                                                error = vm.transactionsError.takeIf { shown == null },
                                                onRetry = { vm.load(silent = true) },
                                            )
                                            else -> AnalyticsTab(
                                                stats.monthly, stats.categories, stats.mealTimes, stats.weekdayWeekend,
                                                stats.activeDays, rangeDates.first, rangeDates.second,
                                                cardInfo?.balance ?: 0.0, stats.dailyRate, stats.food, stats.hourly,
                                                topContentPadding = topContentPadding, rangeLabel = rangeLabel,
                                                mealReport = stats.mealReport.takeIf { mealReportExport != null }, mealReportExport = mealReportExport,
                                                tags = stats.tags,
                                            )
                                        }
                                    }
                                }
                            }
                        } else AppTabPager(
                            pageCount = 3,
                            selectedTabIndex = selectedTab,
                            onTabSelected = { selectedTab = it },
                            modifier = Modifier.fillMaxSize(),
                        ) { tab ->
                            when (tab) {
                                0 -> OverviewTab(
                                    cardInfo, stats.monthly, transactions.take(5), todaySummary, stats.dailyRate,
                                    stats.activeDays, rangeDates.first, rangeDates.second, topContentPadding,
                                    allTransactions = vm.transactions,
                                    onOpenAnalytics = { selectedTab = 2 },
                                    onOpenTransactions = { selectedTab = 1 },
                                )
                                1 -> TransactionTab(
                                    transactions, transactions.size, vm.isLoadingMore, searchQuery,
                                    onSearchChange = { searchQuery = it }, onLoadMore = vm::loadMore,
                                    topContentPadding = topContentPadding, rangeLabel = rangeLabel,
                                    error = vm.transactionsError.takeIf { shown == null },
                                    onRetry = { vm.load(silent = true) },
                                )
                                2 -> AnalyticsTab(
                                    stats.monthly, stats.categories, stats.mealTimes, stats.weekdayWeekend,
                                    stats.activeDays, rangeDates.first, rangeDates.second,
                                    cardInfo?.balance ?: 0.0, stats.dailyRate, stats.food, stats.hourly,
                                    topContentPadding = topContentPadding, rangeLabel = rangeLabel,
                                    mealReport = stats.mealReport.takeIf { mealReportExport != null }, mealReportExport = mealReportExport,
                                    tags = stats.tags,
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }
}

/**
 * 顶栏右上角的加餐券按钮：点开从这颗按钮长成加餐券页（[io.github.dzhz.ui.nav.ExpandOrigins]，同首页右上角圆钮），
 * 右上角气泡是待领 + 待用的张数，转场时跟按钮一起藏起来。
 */
@Composable
private fun CouponTopAction(badge: Int, onOpen: () -> Unit) {
    val zoom = io.github.dzhz.ui.nav.rememberZoomOrigin(20.dp, round = true)
    val tint = DzhzTheme.colors.ink
    // 不再额外留 4dp：多钮间距统一由外层 Row(2dp) + 每颗钮 4dp 内边距给出 10dp（对齐小布记忆）
    val seamless = com.xjtu.toolbox.nav.rememberSeamlessOpen()
    Box {
        androidx.compose.runtime.CompositionLocalProvider(io.github.dzhz.ui.overlay.LocalElementAnchor provides zoom.anchor) { io.github.dzhz.ui.glass.GlassToolbarActionButton(
            // 宿主提供了「从这一块打开某页」时先问它：ROM 支持金标联盟一镜到底就走系统级转场，
            // 否则用登记的 Compose 起点放大。一镜到底的独立宿主里没有它，直接走 onOpen。
            onClick = { seamless(zoom, AppRoute.Coupon, fallback = onOpen) },
            modifier = Modifier
                .then(zoom.modifier)
                .semantics(mergeDescendants = true) {
                    val strings = CampusStrings.current
                    contentDescription = if (badge > 0) strings.cardCouponDescBadge(badge) else strings.cardCouponDesc
                },
        ) {
            Icon(Icons.Default.Restaurant, contentDescription = null, tint = tint, modifier = Modifier.size(24.dp))
        } }
        if (badge > 0) {
            // 圆钮视觉直径还是 40dp，但交互区 48dp，角标按内圈往外让 4dp
            CountBadge(badge, Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = 6.dp).anchorCompanion(zoom.anchor), accent = DzhzTheme.colors.danger)
        }
    }
}

/**
 * 流水没更新成功时挂在标签行下面的常驻提示：页面上仍是哪段、什么时候的数据，旁边重试。
 * 一笔流水都没有时（余额成功、流水失败）只说失败。
 */
@Composable
private fun StaleTransactionsBar(shown: ShownRange?, error: String, onRetry: () -> Unit) {
    val strings = CampusStrings.current
    val text = if (shown == null) {
        strings.cardStaleTxNoData(error)
    } else {
        val at = Instant.fromEpochMilliseconds(shown.updatedAt).toLocalDateTime(CampusTimeZone)
        val time = "${at.month.number}/${at.day} ${at.hour.toString().padStart(2, '0')}:${at.minute.toString().padStart(2, '0')}"
        strings.cardStaleTxBanner(shown.localizedLabel(strings), time)
    }
    NoticeBar(text, Modifier.padding(horizontal = 16.dp), tone = NoticeTone.Warning, trailing = { PillButton(CommonStrings.current.retry, onRetry, small = true) })
}

// ==================== 概览 Tab ====================

@Composable
private fun OverviewTab(
    cardInfo: CardInfo?,
    monthlyStats: List<MonthlyStats>,
    recentTransactions: List<Transaction>,
    /** null = 选的范围不含今天，说不出今天刷了多少。 */
    today: TodaySpendSummary?,
    dailyRate: Double?,
    activeCampusDays: Int,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    // 顶栏 + 标签行 + 时间选择器的高度，给列表让出来。
    topContentPadding: Dp = 0.dp,
    /** 全部已加载流水，「今天吃啥」按它算就餐习惯。 */
    allTransactions: List<Transaction> = emptyList(),
    onOpenAnalytics: () -> Unit = {},
    onOpenTransactions: () -> Unit = {},
) {
    // 近三周没吃过饭时「今天吃啥」自己什么都不画，先在这里判掉：留个空项，列表间距照算，会多出一截空白
    PageList(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topContentPadding + 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 现在（余额 + 今天）→ 这段时间 → 最近交易；后两块是流水、分析两栏的入口
        cardInfo?.let { info ->
            item { Box(Modifier.enterOnce()) { BalanceCard(info, runwayDays(info.balance, dailyRate), dailyRate, today) } }
        }
        item {
            Box(Modifier.enterOnce()) {
                RangeSpendCard(CampusCardAnalysis.summarizeRange(monthlyStats, rangeStart, rangeEnd), activeCampusDays, onOpenAnalytics)
            }
        }
        if (recentTransactions.isNotEmpty()) {
            item {
                OverviewCard(Modifier.enterOnce()) {
                    OverviewHeader(CampusStrings.current.cardOverviewRecentTx, Modifier.padding(start = 16.dp, end = 4.dp, top = 8.dp)) {
                        io.github.dzhz.ui.controls.TextLink(
                            text = CommonStrings.current.all,
                            onClick = onOpenTransactions,
                            chevron = true,
                        )
                    }
                    TransactionRows(recentTransactions)
                    Spacer(Modifier.height(6.dp))
                }
            }
        }
    }
}

@Composable
private fun OverviewCard(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    SolidCard(modifier.fillMaxWidth(), onClick, padding = PaddingValues(), content = content)
}

/** 概览各块统一的标题行。 */
@Composable
private fun OverviewHeader(title: String, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        trailing()
    }
}

// 余额卡的 Mesh 顶点颜色：按当前主题主色与 AppCardColor 混合，跟随主题换色且与页面白色/深色卡片统一。
@Composable
private fun rememberBalanceMeshVertices(accent: Color): Pair<List<List<Color>>, List<List<Color>>> {
    val card = io.github.dzhz.ui.surface.AppCardColor
    return remember(card, accent) {
        val grid: (Float, Float, Float) -> List<List<Color>> = { edge, mid, center ->
            listOf(
                listOf(androidx.compose.ui.graphics.lerp(card, accent, edge), androidx.compose.ui.graphics.lerp(card, accent, mid), androidx.compose.ui.graphics.lerp(card, accent, edge * 1.3f)),
                listOf(androidx.compose.ui.graphics.lerp(card, accent, mid), androidx.compose.ui.graphics.lerp(card, accent, center), androidx.compose.ui.graphics.lerp(card, accent, mid)),
                listOf(androidx.compose.ui.graphics.lerp(card, accent, edge * 1.2f), card, androidx.compose.ui.graphics.lerp(card, accent, edge * 1.5f)),
            )
        }
        grid(0.08f, 0.04f, 0.17f) to grid(0.12f, 0.06f, 0.24f)
    }
}

@Composable
private fun BalanceCard(info: CardInfo, runway: Int?, dailyRate: Double?, today: TodaySpendSummary?) {
    // 浅色卡：余额和图标用主题色，其余文字用常规的正文 / 次要文字颜色
    val strings = CampusStrings.current
    val accent = DzhzTheme.colors.accent
    val secondary = DzhzTheme.colors.muted
    val (lightVertices, darkVertices) = rememberBalanceMeshVertices(accent)
    SolidCard(modifier = Modifier
            .fillMaxWidth()
            .then(Modifier.appCardShadow(shape = ContinuousRoundedShape(Corners.Card), strong = true)),
        color = Color.Transparent) {
        Box(Modifier.fillMaxWidth()) {
            MeshBackground(
                modifier = Modifier.matchParentSize(),
                lightVertexColors = lightVertices,
                darkVertexColors = darkVertices,
                // 这张卡在玻璃顶栏的取样范围里：一直流动的话，静止时顶栏也在持续重新模糊
                runForMillis = 6_000L,
            )
            Column(Modifier.fillMaxWidth().padding(20.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(strings.cardBalanceLabel, style = DzhzTheme.type.small,
                            color = secondary)
                        Spacer(Modifier.height(6.dp))
                        PrivateContent(PrivateThings.Amounts, strings.cardBalanceLabel, color = accent) {
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text("¥", style = DzhzTheme.type.title,
                                    fontWeight = FontWeight.Medium,
                                    color = accent,
                                    modifier = Modifier.padding(bottom = 4.dp))
                                Spacer(Modifier.width(2.dp))
                                // 进页面时从 0 滚到余额，刷新后从旧值滚到新值
                                io.github.dzhz.ui.motion.RollingNumberText(
                                    value = info.balance,
                                    format = { money2(it) },
                                    style = DzhzTheme.type.large,
                                    fontWeight = FontWeight.Bold,
                                    color = accent,
                                )
                            }
                        }
                    }
                    IconTile(Icons.Default.CreditCard, accent, size = 48.dp)
                }
                val identity = listOf(info.name, info.cardType, info.account.takeIf { it.isNotBlank() }?.let { strings.cardAccountNo(it) })
                    .filter { !it.isNullOrBlank() }.joinToString(" · ")
                val pending = if (info.pendingAmount > 0) strings.cardPendingAmount(money2(info.pendingAmount)) else null
                listOfNotNull(pending, identity.ifBlank { null }).joinToString("　").takeIf { it.isNotEmpty() }?.let {
                    Spacer(Modifier.height(4.dp))
                    PrivateContent(PrivateThings.Identity, strings.cardIdentityPrivacy, color = secondary) {
                        Text(it, style = DzhzTheme.type.note, color = secondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (info.lostFlag || info.frozenFlag) {
                    val error = DzhzTheme.colors.danger
                    Spacer(Modifier.height(12.dp))
                    NoticeBar(
                    strings.cardStatusWarning(listOfNotNull(strings.cardStatusLost.takeIf { info.lostFlag }, strings.cardStatusFrozen.takeIf { info.frozenFlag }).joinToString("、")), // l10n-ignore
                    tone = NoticeTone.Danger,
                )
                }
                if (runway != null && dailyRate != null) {
                    // 油表：满格按 30 天算，三天以内变红
                    val low = runway <= 3
                    val gauge = if (low) DzhzTheme.colors.danger else accent
                    Spacer(Modifier.height(14.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.HourglassBottom, null, tint = gauge, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(runwayText(runway), style = DzhzTheme.type.small,
                            fontWeight = FontWeight.Medium, color = gauge, modifier = Modifier.weight(1f))
                        Text(strings.cardDailyRate30d(money1(dailyRate)),
                            style = DzhzTheme.type.note, color = secondary)
                    }
                    Spacer(Modifier.height(6.dp))
                    io.github.dzhz.ui.motion.AnimatedBar(
                        progress = (runway / 30f).coerceIn(0.03f, 1f),
                        color = gauge,
                        trackColor = gauge.copy(alpha = 0.14f),
                        height = 6.dp,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (today != null) {
                    Spacer(Modifier.height(16.dp))
                    TodayMealsStrip(today, secondary)
                }
            }
        }
    }
}

/** 余额卡底部的今天三餐：「现在」的另一半，和余额放一起看。 */
@Composable
private fun TodayMealsStrip(today: TodaySpendSummary, secondary: Color) {
    val strings = CampusStrings.current
    val hour = Clock.System.now().toLocalDateTime(CampusTimeZone).hour
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(strings.dayToday, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f))
        Text(if (today.total > 0) strings.cardTodayTotal(money2(today.total)) else strings.cardTodayNone,
            style = DzhzTheme.type.note, color = secondary)
    }
    Spacer(Modifier.height(8.dp))
    run {
        val palette = campusCardPalette()
        StatTiles(
            listOf(
                Triple(strings.cardMealBreakfast, today.breakfast, 5..10) to palette[3],
                Triple(strings.cardMealLunch, today.lunch, 11..14) to palette[7],
                Triple(strings.cardMealDinner, today.dinner, 17..21) to palette[2],
            ).map { (meal, color) ->
                val (name, amount, hours) = meal
                StatItem(
                    name,
                    when {
                        amount > 0 -> "¥" + money1(amount)
                        hour > hours.last -> strings.cardTodayNoSwipe
                        hour >= hours.first -> strings.cardTodayInMeal
                        else -> "—"
                    },
                    color,
                )
            }, plain = true,
        )
    }
}

/** 这段时间的总账；明细在分析栏，整卡点进去。 */
@Composable
private fun RangeSpendCard(summary: RangeSpendSummary, activeDays: Int, onOpen: () -> Unit) {
    val strings = CampusStrings.current
    val secondary = DzhzTheme.colors.muted
    OverviewCard(onClick = onOpen) {
        Column(Modifier.padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 18.dp)) {
            OverviewHeader(summary.title) {
                summary.subtitle?.let { Text(it, style = DzhzTheme.type.note, color = secondary) }
                Icon(Icons.Default.ChevronRight, null, tint = secondary, modifier = Modifier.size(20.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("¥" + money0(summary.totalSpend), style = DzhzTheme.type.title,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                if (summary.changePercent != null && summary.changeCaption != null) {
                    val change = summary.changePercent
                    val isUp = change > 0
                    Text(strings.cardRangeVsCaption(summary.changeCaption, if (isUp) strings.cardRangeUp else strings.cardRangeDown, percent0(abs(change))), style = DzhzTheme.type.note, color = secondary)
                }
            }
            Spacer(Modifier.height(14.dp))
            // 按刷过卡的天数摊，和分析页头卡同一口径；放假的日子不算进分母
            val daily = if (activeDays > 0) StatItem(strings.cardStatCampusDaily, "¥" + money1(summary.totalSpend / activeDays)) else StatItem(strings.cardStatDaily, "¥" + money1(summary.avgDailySpend))
            StatTiles(listOf(StatItem(strings.cardStatIncome, "¥" + money0(summary.totalIncome)), StatItem(strings.cardStatTxCount, "${summary.transactionCount}"), daily), plain = true)
        }
    }
}

// ==================== 流水 Tab ====================

@Composable
private fun TransactionTab(
    transactions: List<Transaction>,
    total: Int,
    isLoadingMore: Boolean,
    searchQuery: String,
    onSearchChange: (String) -> Unit,
    onLoadMore: () -> Unit,
    topContentPadding: Dp = 0.dp,
    /** 这份流水实际的时间范围（如「近1个月」）。时间范围在顶栏菜单里，这里用小字交代一句。 */
    rangeLabel: String = "",
    /** 一笔流水都还没拿到、而且拉失败了（余额可能已经有了）：显示失败和重试，不说成「共 0 笔」。 */
    error: String? = null,
    onRetry: () -> Unit = {},
) {
    if (error != null && transactions.isEmpty()) {
        ErrorState(error, onRetry, Modifier.fillMaxSize().padding(top = topContentPadding))
        return
    }
    val filtered = remember(transactions, searchQuery) {
        if (searchQuery.isBlank()) transactions
        else transactions.filter { tx ->
            tx.displayMerchant.matchesSearch(searchQuery) ||
                tx.type.matchesSearch(searchQuery) ||
                tx.description.contains(searchQuery, ignoreCase = true)
        }
    }
    // 按日期倒序排好的 entries 列表；下面 forEachIndexed 直接解构 `(date, txList)`。
    val grouped = remember(filtered) {
        filtered.groupBy { it.time.substringBefore(" ") }
            .entries
            .sortedByDescending { it.key }
    }

    val strings = CampusStrings.current
    PageList(
        modifier = Modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = topContentPadding + 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            SolidCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(vertical = 8.dp)) {
                    io.github.dzhz.ui.fields.SearchField(
                        query = searchQuery,
                        onQueryChange = onSearchChange,
                        label = strings.cardTxSearchLabel,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            if (searchQuery.isNotBlank()) strings.cardTxSearchCount(filtered.size)
                            else if (rangeLabel.isNotEmpty()) strings.cardTxRangeCount(rangeLabel, total)
                            else strings.cardTxTotalCount(total),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted)
                        val totalSpend = filtered.filter { it.amount < 0 }.sumOf { -it.amount }
                        val totalIncome = filtered.filter { it.amount > 0 }.sumOf { it.amount }
                        Text(strings.cardTxSpendIncome(money0(totalSpend), money0(totalIncome)),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted)
                    }
                }
            }
        }
        grouped.forEachIndexed { dayIndex, (date, txList) ->
            item(key = "day_$date") {
                SolidCard(Modifier.fillMaxWidth().enterOnce()) {
                    Column {
                        val dayTotal = -txList.filter { it.amount < 0 }.sumOf { it.amount }
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(formatDateHeader(date, strings),
                                style = DzhzTheme.type.small,
                                fontWeight = FontWeight.Medium,
                                color = DzhzTheme.colors.muted)
                            if (dayTotal > 0) {
                                Text("−¥" + money2(dayTotal),
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted)
                            }
                        }
                        TransactionRows(txList)
                    }
                }
            }
        }
        if (searchQuery.isBlank() && transactions.size < total) {
            item {
                Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                    if (isLoadingMore) LoadingArc(size = 24.dp)
                    else PillButton(strings.cardLoadMore, onLoadMore, small = true)
                }
            }
        }
        if (filtered.isEmpty() && searchQuery.isNotBlank()) {
            item {
                io.github.dzhz.ui.feedback.EmptyState(strings.cardTxSearchEmpty, icon = Icons.Default.SearchOff)
            }
        }
    }
}

@Composable
private fun TransactionRows(list: List<Transaction>) { for (tx in list) TransactionItem(tx) }

@Composable
private fun TransactionItem(tx: Transaction) {
    val isExpense = tx.amount < 0
    val icon = getTransactionIcon(tx)
    val strings = CampusStrings.current

    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            IconTile(icon, Brights.of(icon.name), size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(tx.displayMerchant.ifBlank { tx.type.ifBlank { tx.description.ifBlank { strings.cardTxUnknown } } },
                    style = DzhzTheme.type.small,
                    fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(tx.time.substringAfter(" ").substringBeforeLast(":"),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text((if (isExpense) "-" else "+") + "¥" + money2(abs(tx.amount)),
                    style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold,
                    // 支出是常态，用正文色；进账才上色
                    color = if (isExpense) DzhzTheme.colors.ink else DzhzTheme.colors.accent)
                val faint = DzhzTheme.colors.muted.copy(alpha = 0.6f)
                PrivateContent(PrivateThings.Amounts, strings.cardTxBalancePrivacy, color = faint) {
                    Text(strings.cardTxBalance(money2(tx.balance)), style = DzhzTheme.type.note, color = faint)
                }
            }
        }
}

// ==================== 分析 Tab ====================

@Composable
private fun AnalyticsTab(
    monthlyStats: List<MonthlyStats>,
    categorySpending: Map<String, Double>,
    mealTimeStats: Map<String, MealTimeStats>,
    weekdayWeekend: Pair<DayTypeStats, DayTypeStats>?,
    activeCampusDays: Int,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    /** 当前余额，用来估「还能撑几天」；取不到传 0 就不给这条。 */
    balance: Double,
    dailyRate: Double?,
    foodBreakdown: Map<String, Double>,
    hourlyMeals: List<Int>,
    topContentPadding: Dp = 0.dp,
    /** 当前时间范围（如「近1个月」），见 [TransactionTab] 同名参数。 */
    rangeLabel: String = "",
    mealReport: MealReport? = null,
    mealReportExport: MealReportExport? = null,
    tags: List<Pair<String, String>> = emptyList(),
) {
    var showReport by remember { mutableStateOf(false) }
    if (showReport && mealReport != null && mealReportExport != null) {
        MealReportDialog(mealReport, mealReportExport) { showReport = false }
    }
    val meals = mealTimeStats.values.sumOf { it.count }
    val totalSpend = monthlyStats.sumOf { it.totalSpend }
    val strings = CampusStrings.current
    PageList(
        modifier = Modifier.padding(horizontal = 16.dp),
        contentPadding = PaddingValues(top = topContentPadding + 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (categorySpending.isEmpty() && monthlyStats.isEmpty() && mealTimeStats.isEmpty()) {
            item {
                EmptyState(
                    title = strings.cardAnalyticsEmpty,
                    modifier = Modifier.fillParentMaxSize()
                )
            }
        } else {
            // 各统计卡依次登场，卡里的条形图随后从左边长出来
            item {
                Box(Modifier.enterOnce()) {
                    SpendingHeroCard(totalSpend, activeCampusDays, CampusCardAnalysis.perMeal(mealTimeStats), tags, rangeLabel)
                }
            }
            if (mealReport != null) {
                item { Box(Modifier.enterOnce()) { MealReportEntry(mealReport) { showReport = true } } }
            }
            // 主食构成排在顶层类别之前：食堂党的钱 95% 以上都在「餐饮」那一块里
            if (foodBreakdown.isNotEmpty()) {
                item { Box(Modifier.enterOnce()) { FoodBreakdownCard(foodBreakdown, meals) } }
            }
            // 某一类独占九成时这张卡只剩一根满条，主食构成已经说完了，不再单独占一屏
            val catTotal = categorySpending.values.sum()
            val catSpread = catTotal > 0 && (categorySpending.values.maxOrNull() ?: 0.0) / catTotal < 0.9
            if (catSpread) { item { Box(Modifier.enterOnce()) { CategoryCard(categorySpending) } } }
            if (hourlyMeals.any { it > 0 }) { item { Box(Modifier.enterOnce()) { MealRhythmCard(hourlyMeals, mealTimeStats) } } }
            if (monthlyStats.isNotEmpty()) { item { Box(Modifier.enterOnce()) { TopMerchantsCard(monthlyStats) } } }
            // 只有一个月时趋势就是一根条，概览页的区间卡已经写了这个数
            if (monthlyStats.count { it.totalSpend > 0 } >= 2) { item { Box(Modifier.enterOnce()) { MonthlyTrendCard(monthlyStats, rangeStart, rangeEnd) } } }
            item { Box(Modifier.enterOnce()) { SpendingInsightsCard(monthlyStats, categorySpending, mealTimeStats, weekdayWeekend, activeCampusDays, rangeStart, rangeEnd, balance, dailyRate) } }
        }
    }
}


@Composable
private fun CustomRangeDialog(
    show: Boolean,
    initialStart: LocalDate,
    initialEnd: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate, LocalDate) -> Unit,
) {
    var draftStart by remember(show, initialStart) { mutableStateOf(initialStart) }
    var draftEnd by remember(show, initialEnd) { mutableStateOf(initialEnd) }
    var picking by remember(show) { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    val today = remember { todayOnCampus() }
    val earliest = remember { today.minus(6, DateTimeUnit.YEAR) }

    val strings = CampusStrings.current
    val common = CommonStrings.current
    BackHandler(enabled = show && !picking) { onDismiss() }
    RoundDialog(
        show = show && !picking,
        title = strings.cardCustomRangeTitle,
        onDismissRequest = onDismiss
    ) {
        ArrowPreference(
            title = strings.cardCustomStart,
            summary = slashDate(draftStart),
            onClick = { pickingEnd = false; picking = true }
        )
        ArrowPreference(
            title = strings.cardCustomEnd,
            summary = slashDate(draftEnd),
            onClick = { pickingEnd = true; picking = true }
        )
        if (draftStart > draftEnd) {
            Text(
                strings.cardCustomSwapHint,
                style = DzhzTheme.type.note,
                color = DzhzTheme.colors.muted
            )
        }
        DialogButtons(
            common.ok,
            {
                if (draftStart > draftEnd) onConfirm(draftEnd, draftStart)
                else onConfirm(draftStart, draftEnd)
            },
            cancel = common.cancel,
            onCancel = onDismiss,
        )
    }
    AppDatePickerDialog(
        show = picking,
        title = if (pickingEnd) strings.cardCustomEndTitle else strings.cardCustomStartTitle,
        date = if (pickingEnd) draftEnd else draftStart,
        minDate = earliest,
        maxDate = today,
        onDismiss = { picking = false },
        onConfirm = { picked ->
            if (pickingEnd) draftEnd = picked else draftStart = picked
            picking = false
        }
    )
}

@Composable
private fun CategoryCard(categories: Map<String, Double>) {
    val strings = CampusStrings.current
    val total = categories.values.sum()
    val categoryIcons = mapOf(
        "餐饮" to Icons.Default.Restaurant, "超市" to Icons.Default.ShoppingCart, // l10n-ignore
        "洗浴" to Icons.Default.Shower, "水电" to Icons.Default.ElectricBolt, // l10n-ignore
        "学习" to Icons.AutoMirrored.Filled.MenuBook, "洗衣" to Icons.Default.LocalLaundryService, // l10n-ignore
        "交通" to Icons.Default.DirectionsBus, "医疗" to Icons.Default.LocalHospital, // l10n-ignore
        "充值" to Icons.Default.AddCard, "其他" to Icons.Default.MoreHoriz) // l10n-ignore
    val categoryColors = categoryIcons.keys.zip(campusCardPalette()).toMap()

    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.PieChart, strings.cardCategoryTitle, strings.cardCategoryTotal(money0(total)))
            Spacer(Modifier.height(16.dp))
            categories.entries.forEach { (category, amount) ->
                val percent = if (total > 0) amount / total else 0.0
                val color = categoryColors[category] ?: DzhzTheme.colors.outline
                val icon = categoryIcons[category] ?: Icons.Default.MoreHoriz
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Icon(icon, null, modifier = Modifier.size(20.dp), tint = color)
                    Spacer(Modifier.width(8.dp))
                    Text(categoryLabel(category, strings), style = DzhzTheme.type.small,
                        modifier = Modifier.width(48.dp))
                    io.github.dzhz.ui.motion.AnimatedBar(
                            progress = percent.toFloat().coerceIn(0f, 1f),
                            color = color,
                            modifier = Modifier.weight(1f),
                            trackColor = color.copy(alpha = 0.12f),
                            height = 8.dp,
                        )
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text("¥" + money0(amount), style = DzhzTheme.type.note,
                            fontWeight = FontWeight.Medium)
                        Text(percent0(percent * 100), style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted)
                    }
                }
            }
        }
    }
}

/**
 * 主食构成：环形图 + 图例。
 *
 * 顶层「消费类别」那张卡在食堂党身上基本失效——餐饮常年 95% 以上，一张只有一块的饼。
 * 这张把餐饮内部拆开（面食 / 米饭 / 自选 / 汤粥 / 小吃 / 饺包 / 饮品），才看得出口味。
 */
@Composable
private fun FoodBreakdownCard(breakdown: Map<String, Double>, mealCount: Int) {
    if (breakdown.isEmpty()) return
    val total = breakdown.values.sum()
    if (total <= 0) return
    val entries = breakdown.entries.toList()
    val strings = CampusStrings.current
    val foodColors = listOf("面食", "米饭", "自选", "汤粥", "小吃", "饺包", "饮品").zip(campusCardPalette()).toMap() // l10n-ignore

    val otherColor = DzhzTheme.colors.muted.copy(alpha = 0.4f)

    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.Restaurant, strings.cardFoodTitle, "¥" + money0(total))
            Spacer(Modifier.height(18.dp))
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                var picked by remember(breakdown) { mutableIntStateOf(-1) }
                var looked by remember(breakdown) { mutableIntStateOf(-1) }
                val mealsText = strings.cardFoodMeals(mealCount)
                RingChart(
                    entries.map { (name, amount) -> RingPart(amount.toFloat(), foodColors[name] ?: otherColor, foodLabel(name, strings)) },
                    description = strings.cardFoodDesc(mealsText, entries.joinToString("，") { (name, amount) -> "${foodLabel(name, strings)} " + percent0(amount / total * 100) }), // l10n-ignore
                    title = mealsText, format = { "¥" + money0(it.toDouble()) }, size = 168.dp,
                    picked = picked, onPick = { picked = it }, onLook = { looked = it },
                )
                Legend(
                    entries.map { (name, amount) -> LegendItem(foodLabel(name, strings), foodColors[name] ?: otherColor, "¥" + money0(amount) + " · " + percent0(amount / total * 100)) },
                    picked = if (looked >= 0) looked else picked, onPick = { picked = if (picked == it) -1 else it },
                )
            }
        }
    }
}

@Composable
private fun MonthlyTrendCard(stats: List<MonthlyStats>, rangeStart: LocalDate, rangeEnd: LocalDate) {
    // 掐掉首尾的空月（还没办卡、整段假期）；中间的空月留着，那是真的一个月没消费
    val months = stats.sortedBy { it.month }
        .dropWhile { it.totalSpend <= 0 }
        .dropLastWhile { it.totalSpend <= 0 }
    if (months.isEmpty()) return
    val strings = CampusStrings.current
    val spanYears = CampusCardAnalysis.spansYears(rangeStart, rangeEnd)
    fun label(m: MonthlyStats) =
        if (spanYears) "${m.month.year % 100}/${m.month.month.number}" else strings.cardMonthShort(m.month.month.number)
    val max = months.maxOf { it.totalSpend }
    // 刷卡不足 5 天的月份多半是假期，画浅色，也不进月均
    val inSchool = months.filter { it.spendDays >= 5 }
    val avg = if (inSchool.isEmpty()) null else inSchool.sumOf { it.totalSpend } / inSchool.size
    val peak = months.maxBy { it.totalSpend }
    val accent = DzhzTheme.colors.accent
    val quiet = accent.copy(alpha = 0.4f)
    // 月份多时隔几个标一次，最多 8 个
    val labelEvery = (months.size + 7) / 8
    var picked by remember(months) { mutableIntStateOf(-1) }
    val shown = months.getOrNull(picked)

    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.BarChart, strings.cardTrendTitle, avg?.let { strings.cardTrendMonthlyAvg(money0(it)) })
            Spacer(Modifier.height(18.dp))
            MiniBars(
                months.mapIndexed { i, m ->
                    MiniBar(listOf(m.totalSpend.toFloat() to if (m.spendDays >= 5) accent else quiet), if (i % labelEvery == 0) label(m) else "", "${label(m)} ¥${money0(m.totalSpend)}")
                },
                max.toFloat(), height = 120.dp, isPicked = { it == picked }, onPick = { picked = if (it == picked) -1 else it },
            )
            Spacer(Modifier.height(12.dp))
            RollText(
                if (shown != null) strings.cardTrendSelected(label(shown), money0(shown.totalSpend), shown.spendDays)
                else strings.cardTrendPeak(label(peak), money0(peak.totalSpend)) + if (inSchool.size < months.size) strings.cardTrendHolidayNote else "",
                style = DzhzTheme.type.note, color = if (shown != null) DzhzTheme.colors.ink else DzhzTheme.colors.muted,
            )
        }
    }
}

@Composable
private fun SpendingInsightsCard(
    stats: List<MonthlyStats>,
    categories: Map<String, Double>,
    mealStats: Map<String, MealTimeStats>,
    weekdayWeekend: Pair<DayTypeStats, DayTypeStats>?,
    activeCampusDays: Int,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    balance: Double,
    dailyRate: Double?,
) {
    val strings = CampusStrings.current
    val insights = remember(stats, categories, mealStats, weekdayWeekend, activeCampusDays, rangeStart, rangeEnd, balance, dailyRate, strings) {
        generateInsights(stats, categories, mealStats, weekdayWeekend, activeCampusDays, rangeStart, rangeEnd, balance, dailyRate, strings)
    }
    if (insights.isEmpty()) return
    val tints = campusCardPalette()

    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp)) {
            AnalyticsHeader(Icons.Default.Lightbulb, strings.cardInsightsTitle)
            Spacer(Modifier.height(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                insights.forEach { (icon, text) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, Modifier.size(20.dp), tint = DzhzTheme.colors.muted)
                        Spacer(Modifier.width(12.dp))
                        if (text.startsWith(strings.cardInsightBalancePrivacy)) PrivateContent(PrivateThings.Amounts, strings.cardInsightBalancePrivacy) { Text(text, style = DzhzTheme.type.small) }
                        else Text(text, style = DzhzTheme.type.small)
                    }
                }
            }
        }
    }
}

// ==================== 辅助函数 ====================

private fun getTransactionIcon(tx: Transaction): ImageVector {
    val m = tx.displayMerchant.lowercase()
    val d = tx.description.lowercase()
    return when {
        m.contains("浴室") || m.contains("澡堂") -> Icons.Default.Shower // l10n-ignore
        m.contains("能源") || d.contains("电费") || m.contains("电控") -> Icons.Default.ElectricBolt // l10n-ignore
        m.contains("超市") || m.contains("超级市场") || m.contains("商店") || m.contains("便利") || m.contains("卖场") -> Icons.Default.ShoppingCart // l10n-ignore
        m.contains("图书") || m.contains("打印") || m.contains("复印") -> Icons.AutoMirrored.Filled.MenuBook // l10n-ignore
        m.contains("洗衣") || m.contains("洗涤") -> Icons.Default.LocalLaundryService // l10n-ignore
        m.contains("医院") || m.contains("药") -> Icons.Default.LocalHospital // l10n-ignore
        tx.type.contains("充值") || tx.type.contains("圈存") -> Icons.Default.AddCard // l10n-ignore
        tx.amount > 0 -> Icons.Default.AddCard
        else -> Icons.Default.Restaurant
    }
}

private fun formatDateHeader(dateStr: String, strings: CampusStringsTable): String {
    return try {
        val date = LocalDate.parse(dateStr)
        val today = todayOnCampus()
        when {
            date == today -> strings.dayToday
            date == today.minus(1, DateTimeUnit.DAY) -> strings.dayYesterday
            date == today.minus(2, DateTimeUnit.DAY) -> strings.dayBeforeYesterday
            date.year == today.year -> "${date.month.number}月${date.day}日" // l10n-ignore
            else -> "${date.year}年${date.month.number}月${date.day}日" // l10n-ignore
        }
    } catch (_: Exception) { dateStr }
}

private fun generateInsights(
    stats: List<MonthlyStats>,
    categories: Map<String, Double>,
    mealStats: Map<String, MealTimeStats>,
    weekdayWeekend: Pair<DayTypeStats, DayTypeStats>?,
    activeCampusDays: Int,
    rangeStart: LocalDate,
    rangeEnd: LocalDate,
    balance: Double = 0.0,
    dailyRate: Double? = null,
    strings: CampusStringsTable,
): List<Pair<ImageVector, String>> {
    val insights = mutableListOf<Pair<ImageVector, String>>()
    val total = categories.values.sum()
    val spanYears = CampusCardAnalysis.spansYears(rangeStart, rangeEnd)

    // 上面几张卡已经画出来的（餐饮占比、最常去的商户、每月高低、水电）这里不再复述，
    // 只留图上看不出来、要算一下才知道的结论。

    CampusCardAnalysis.monthChangeInsight(stats, rangeEnd)?.let { line ->
        val up = strings.cardChangeUp in line
        insights.add(
            (if (up) Icons.AutoMirrored.Filled.TrendingUp else Icons.AutoMirrored.Filled.TrendingDown) to line
        )
    }

    val lunchStats = mealStats["午餐"] // l10n-ignore
    val dinnerStats = mealStats["晚餐"] // l10n-ignore
    if (lunchStats != null && dinnerStats != null) {
        val diff = dinnerStats.avgAmount - lunchStats.avgAmount
        if (abs(diff) > 1.0) {
            insights.add(Icons.Default.Compare to
                    if (diff > 0) strings.cardInsightDinnerPricier(money1(abs(diff))) else strings.cardInsightLunchPricier(money1(abs(diff))))
        }
    }

    // 工作日和周末单笔差个几毛钱是噪声，差出一成半才值得提
    if (weekdayWeekend != null) {
        val (wd, we) = weekdayWeekend
        val wdAvg = wd.avgPerTransaction
        val weAvg = we.avgPerTransaction
        if (wd.count > 0 && we.count > 0 && minOf(wdAvg, weAvg) > 0 &&
            maxOf(wdAvg, weAvg) / minOf(wdAvg, weAvg) >= 1.15
        ) {
            val high = money1(maxOf(wdAvg, weAvg))
            val low = money1(minOf(wdAvg, weAvg))
            insights.add(Icons.Default.CalendarMonth to
                    if (weAvg > wdAvg) strings.cardInsightWeekendHigher(high, low) else strings.cardInsightWeekdayHigher(high, low))
        }
    }

    // 早餐频率（用"在校天数"做分母，即至少有一顿正餐的自然日）
    val breakfast = mealStats["早餐"] // l10n-ignore
    val calendarDays = CampusCardAnalysis.calendarDays(rangeStart, rangeEnd)
    val denominator = if (activeCampusDays > 3) activeCampusDays else calendarDays
    if (breakfast != null && denominator > 3) {
        val breakfastRate = (breakfast.count.toDouble() / denominator * 100).coerceAtMost(100.0)
        insights.add(Icons.Default.WbSunny to strings.cardInsightBreakfastRate(percent0(breakfastRate)))
    }

    val peakMonth = stats.maxByOrNull { it.peakDayAmount }
    if (peakMonth != null && peakMonth.peakDayAmount > 0) {
        insights.add(Icons.Default.LocalFireDepartment to
                strings.cardInsightPeakDay(CampusCardAnalysis.formatPeakDay(peakMonth.peakDay, spanYears), money0(peakMonth.peakDayAmount)))
    }

    runwayDays(balance, dailyRate)?.let { days ->
        insights.add(Icons.Default.AccountBalanceWallet to strings.cardInsightRunway(money0(balance), runwayText(days)))
    }

    return insights
}

private fun categoryLabel(category: String, strings: CampusStringsTable): String = when (category) {
    "餐饮" -> strings.cardCatFood // l10n-ignore
    "超市" -> strings.cardCatGrocery // l10n-ignore
    "洗浴" -> strings.cardCatShower // l10n-ignore
    "水电" -> strings.cardCatUtilities // l10n-ignore
    "学习" -> strings.cardCatStudy // l10n-ignore
    "洗衣" -> strings.cardCatLaundry // l10n-ignore
    "交通" -> strings.cardCatTransport // l10n-ignore
    "医疗" -> strings.cardCatMedical // l10n-ignore
    "充值" -> strings.cardCatTopup // l10n-ignore
    "其他" -> strings.cardCatOther // l10n-ignore
    else -> category
}

private fun foodLabel(food: String, strings: CampusStringsTable): String = when (food) {
    "面食" -> strings.cardFoodNoodle // l10n-ignore
    "米饭" -> strings.cardFoodRice // l10n-ignore
    "自选" -> strings.cardFoodBuffet // l10n-ignore
    "汤粥" -> strings.cardFoodSoup // l10n-ignore
    "小吃" -> strings.cardFoodSnack // l10n-ignore
    "饺包" -> strings.cardFoodDumpling // l10n-ignore
    "其他" -> strings.cardCatOther // l10n-ignore
    "饮品" -> strings.cardFoodDrink // l10n-ignore
    else -> food
}
