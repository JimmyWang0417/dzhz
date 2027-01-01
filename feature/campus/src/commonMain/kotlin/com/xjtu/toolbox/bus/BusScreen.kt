package com.xjtu.toolbox.bus

import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Stable
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import io.github.dzhz.ui.controls.AppCheckRow
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.controls.NumberGrid
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.overlay.ElementAnchor
import io.github.dzhz.ui.overlay.ElementSheet
import io.github.dzhz.ui.overlay.morphSource
import io.github.dzhz.ui.overlay.rememberElementAnchor
import io.github.dzhz.ui.surface.AppCardColor
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.cache.DemoData
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.emptyroom.SeatReminderRequest
import com.xjtu.toolbox.ui.components.SearchFromTop
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.ExpandRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.lists.StationLine
import io.github.dzhz.ui.lists.Station
import io.github.dzhz.ui.lists.ExpandBody
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.PageScaffold
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.outlined.Info
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.error.FriendlyError
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.fields.SearchField
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.motion.RollingNumberText
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.motion.enterOnce
import com.xjtu.toolbox.util.CampusTimeZone
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlin.time.Clock
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toLocalDateTime

/** 宽度够、又是横着的（手机横屏、平板）：筛选放左栏，时刻表占右边。 */
private val TWO_PANE_MIN_WIDTH = 600.dp
private val SIDE_PANE_WIDTH = 300.dp
private val CARD_SHAPE = RoundedCornerShape(18.dp)

/**
 * 校车查询：今明后三天的时刻表。时间打头，一眼看到下一班和余量；字都放在卡片里，换日期时整表重新入场。
 * [requestReminder] 向系统要通知权限，发不了通知的端不传，只能加入日程；[cardPin] 见 [BusCardPin]。
 */
@Composable
fun BusScreen(source: BusSource, onBack: () -> Unit, requestReminder: SeatReminderRequest? = null, cardPin: BusCardPin? = null) {
    val account = AccountContext.activeAccountId
    // 要坐的车有增减就换一份，展开的那班随之重读
    val tripsRevision by BusTrips.revision.collectAsState()
    val trips = remember(account, source, requestReminder, tripsRevision) {
        if (account.isNullOrBlank() || source is DemoData) null else BusTripUi(account, requestReminder)
    }
    val vm: BusViewModel = viewModel {
        BusViewModel(source, pages = com.xjtu.toolbox.cache.savedPages(source)) { date, runs ->
            val owner = AccountContext.activeAccountId
            if (!owner.isNullOrBlank() && source !is DemoData) BusTrips.check(owner, date, runs)
        }
    }
    val sheet = remember { TripSheetState() }
    val listState = rememberLazyStaggeredGridState()
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    var expanded by rememberSaveable { mutableStateOf<String?>(null) }
    var showDeparted by rememberSaveable { mutableStateOf(false) }
    val today = vm.dates.first()
    // 「下一班 / 已发车」跟着钟走：每半分钟重取一次当前时刻，过了零点顺带把日期往后挪（#1028）
    val nowHhmm by androidx.compose.runtime.produceState(
        Clock.System.now().toLocalDateTime(CampusTimeZone).time.toString().take(5),
    ) {
        while (true) {
            value = Clock.System.now().toLocalDateTime(CampusTimeZone).time.toString().take(5)
            vm.rollToToday()
            kotlinx.coroutines.delay(30_000)
        }
    }

    LaunchedEffect(vm.date) {
        showDeparted = false
        runCatching { listState.scrollToItem(0) }
    }

    val isToday = vm.date == today
    val shown = vm.shown
    // 宽屏时搜索框在左栏，不随班次滚动
    SearchFromTop(listState, vm.query, shown)
    val departed = if (isToday) shown.filter { BusRules.hasDeparted(it, nowHhmm) } else emptyList()
    val upcoming = shown - departed.toSet()
    val nextKey = if (isToday) upcoming.firstOrNull()?.let(::runKey) else null
    val groups = upcoming.groupBy { BusRules.periodOf(it.time) }.toList()
    val strings = CampusStrings.current
    val toggle = { key: String -> expanded = if (expanded == key) null else key }
    val mine = remember(trips, nowHhmm) { trips?.upcoming().orEmpty() }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.busTitle, hint = strings.busPidaiHint) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(strings.busPidaiFilterDate, if (isToday) strings.busPidaiTodayNow(nowHhmm) else vm.date)
            filter(strings.busPidaiFilterLine, vm.category)
            filter(strings.busPidaiFilterSearch, vm.query)
            section(if (isToday) strings.busPidaiSectionUpcoming else strings.busPidaiSectionRuns, upcoming) { r ->
                val seats = if (r.seats == 0) strings.busPidaiSeatsUnknown else strings.busPidaiSeatsLeft(r.seats - r.usedSeats, r.seats)
                strings.busPidaiRunLine(r.time, r.lineName, r.from, r.to, seats)
            }
            if (departed.isNotEmpty()) note(strings.busPidaiDepartedNote(departed.size))
        }
    }

    PageScaffold(
        title = strings.busTitle,
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(vm.savedAt, updating = vm.isLoading),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
    ) { page ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val twoPane = maxWidth >= TWO_PANE_MIN_WIDTH && maxWidth > maxHeight
            Row(Modifier.fillMaxSize()) {
                if (twoPane) {
                    Column(
                        Modifier.width(SIDE_PANE_WIDTH).fillMaxHeight().verticalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 8.dp, top = 8.dp + page.top, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) { BusFilters(vm, today, cardPin, narrowSearch = true) }
                }
                DropRefresh(
                    refreshing = vm.isLoading && vm.runs != null,
                    // 先显示着上次的时不自己转圈，没更新成副标题会说
                    showLoading = vm.savedAt == null,
                    onRefresh = vm::load,
                    scrollBehavior = scrollBehavior,
                    topPadding = page.top,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                ) {
                    AdaptiveCardGrid(
                        modifier = Modifier.fillMaxSize(),
                        state = listState,
                        contentPadding = PaddingValues(start = if (twoPane) 8.dp else 16.dp, end = 16.dp, top = 8.dp + page.top, bottom = 16.dp),
                        spacing = 10.dp,
                    ) {
                        if (!twoPane) {
                            fullLineItem(key = "filters") {
                                Column(Modifier.enterOnce(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    BusFilters(vm, today, cardPin, narrowSearch = false)
                                }
                            }
                        }
                        if (trips != null && mine.isNotEmpty()) fullLineItem(key = "my_trips") {
                            Box(Modifier.enterOnce()) { MyTripsCard(trips, mine, today, sheet) }
                        }
                        when {
                            vm.runs == null && vm.error == null -> fullLineItem(key = "loading") {
                                SkeletonList(Modifier.fillMaxWidth().height(480.dp), rows = 6, rowHeight = 72.dp, slowMessage = strings.busLoadingSlow)
                            }
                            vm.error != null && vm.runs.isNullOrEmpty() -> fullLineItem(key = "error") {
                                ErrorState(
                                    message = FriendlyError.of(vm.error!!, strings.busActionLoad),
                                    onRetry = vm::load,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp),
                                )
                            }
                            shown.isEmpty() -> fullLineItem(key = "empty") {
                                EmptyState(
                                    title = if (vm.runs.isNullOrEmpty()) strings.busEmptyNoBusTitle else strings.busEmptyNoMatchTitle,
                                    subtitle = if (vm.runs.isNullOrEmpty()) strings.busEmptyNoBusSubtitle else strings.busEmptyNoMatchSubtitle,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp),
                                )
                            }
                            else -> {
                                // key 带上日期和分类：换了就是新的一组，错峰重新入场
                                items(groups.size, key = { "${vm.date}_${vm.category}_${groups[it].first}" }) { index ->
                                    val (period, runs) = groups[index]
                                    Box(Modifier.enterOnce()) {
                                        RunGroup(period, runs, nextKey, expanded, vm.date, trips, toggle)
                                    }
                                }
                                if (departed.isNotEmpty()) {
                                    fullLineItem(key = "departed_${vm.date}") {
                                        Box(Modifier.enterOnce()) {
                                            DepartedGroup(departed, showDeparted, { showDeparted = !showDeparted }, expanded, vm.date, toggle)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (trips != null) TripSheet(sheet, trips, vm, today)
}

/** 同一线路同一时刻可能发两辆车，要带上车牌才唯一。 */
private fun runKey(run: BusRun) = "${run.time}_${run.lineName}_${run.plate}"

@Composable
private fun BusFilters(vm: BusViewModel, today: LocalDate, cardPin: BusCardPin?, narrowSearch: Boolean) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    SearchField(
        query = vm.query,
        onQueryChange = { vm.query = it },
        label = if (narrowSearch) strings.busSearchLabelNarrow else strings.busSearchLabelWide,
        modifier = Modifier.fillMaxWidth(),
    )
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(bottom = 12.dp)) {
            AppSegmentedTabs(
                tabs = vm.dates.map { dayLabel(it, today, strings) },
                selectedTabIndex = vm.dates.indexOf(vm.date).coerceAtLeast(0),
                onTabSelected = { vm.selectDate(vm.dates[it]) },
                embedded = true,
            )
            if (vm.categories.size > 1) AppChipTabRow(
                listOf("") + vm.categories, vm.category.orEmpty(), { vm.category = it.ifEmpty { null } }, label = { it.removeSuffix("班车").ifEmpty { common.all } }, // l10n-ignore
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            val current = BusCardFilter(vm.query.trim(), vm.category)
            // 搜不到车的筛选不给放，免得卡片一直空着
            if (cardPin != null && cardPin.filter != current && (current.isEmpty || vm.shown.isNotEmpty())) TextLink(
                if (current.isEmpty) strings.busPinAll else strings.busPinFiltered(current.label),
                onClick = { cardPin.pin(current) },
                modifier = Modifier.padding(horizontal = 16.dp).padding(top = 8.dp),
            )
            NoticeBar(BusRules.BOARDING_TIP, Modifier.padding(horizontal = 12.dp).padding(top = 6.dp), tone = NoticeTone.Info)
        }
    }
}

/** 一个时段一张卡，标题在卡片里，一行一班。 */
@Composable
private fun RunGroup(
    period: String, runs: List<BusRun>, nextKey: String?, expanded: String?, date: LocalDate, trips: BusTripUi?, onToggle: (String) -> Unit,
) {
    val cs = DzhzTheme.colors
    val strings = CampusStrings.current
    val localizedPeriod = when (period) {
        "上午" -> strings.busPeriodMorning // l10n-ignore
        "下午" -> strings.busPeriodAfternoon // l10n-ignore
        "晚上" -> strings.busPeriodEvening // l10n-ignore
        else -> period
    }
    SolidCard(Modifier.fillMaxWidth()) {
        // 不套 animateContentSize：行内展开自己会长高，外层再追一层动画，下面的卡就会慢半拍才挪
        Column {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(localizedPeriod, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = cs.muted, modifier = Modifier.weight(1f))
                Text(strings.busRunCount(runs.size), style = DzhzTheme.type.note, color = cs.muted)
            }
            Rows(runs, nextKey, expanded, departed = false, date, trips, onToggle)
        }
    }
}

@Composable
private fun Rows(
    runs: List<BusRun>, nextKey: String?, expanded: String?, departed: Boolean, date: LocalDate, trips: BusTripUi?, onToggle: (String) -> Unit,
) {
    runs.forEachIndexed { i, run ->
        val key = runKey(run)
        val state = trips?.stateOf(date, run)
        RunRow(
            run, isNext = key == nextKey, departed = departed, isExpanded = expanded == key, joined = state?.joined == true,
            onJoin = if (trips == null || state == null || state.joined) null else ({ trips.join(date, run) }),
        ) { onToggle(key) }
    }
}

/** 时刻表最前面那张：要坐的车，一班一行，设置和取消都在点开的面板里。 */
@Composable
private fun MyTripsCard(ui: BusTripUi, trips: List<BusTrip>, today: LocalDate, sheet: TripSheetState) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Text(
            strings.busTripMine, Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
            style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = DzhzTheme.colors.muted,
        )
        trips.forEach { trip ->
            key(trip.repeatId ?: trip.id) {
                val own = rememberElementAnchor()
                // 面板开着时设成重复、换了班次，这一行是新的编号：锚点跟过来，面板才收得回原处
                val anchor = sheet.anchorOf(trip) ?: own
                ListRow(
                    "${dayLabel(trip.date, today, strings)} ${trip.run.time} · ${BusRules.shortLineName(trip.run.lineName)}",
                    Modifier.morphSource(anchor, containerColor = AppCardColor),
                    note = listOf("${trip.run.from} → ${trip.run.to}", repeatLabel(ui.repeat(trip)?.days.orEmpty(), strings)).joinToString(" · "),
                    titleLines = 1, chevron = true,
                ) { sheet.open(trip, anchor) }
            }
        }
    }
}

/** 点开的是哪一班。面板收起时那一行可能已经不在了，所以放在整页这一层。 */
@Stable
private class TripSheetState {
    /** 收起后也留着，锚点要跟着那一行走完落地的动画。 */
    private var row by mutableStateOf<BusTrip?>(null)
    var opened by mutableStateOf(false)
        private set
    var shown by mutableStateOf(false)
    var anchor by mutableStateOf<ElementAnchor?>(null)
        private set

    val trip: BusTrip? get() = row.takeIf { opened }

    /** 打开时坐的那一班，前后班次以它为中心列，换了班次列表不跟着挪。 */
    var base: BusRun? = null
        private set

    fun open(trip: BusTrip, anchor: ElementAnchor) {
        row = trip
        this.anchor = anchor
        base = trip.run
        opened = true
        shown = true
    }

    /** 在面板里改过之后，这一班现在的样子。 */
    fun update(trip: BusTrip) {
        row = trip
    }

    fun closed() {
        opened = false
    }

    fun anchorOf(trip: BusTrip): ElementAnchor? =
        anchor.takeIf { row?.let { if (it.repeatId == null) it.id == trip.id else it.repeatId == trip.repeatId } == true }
}

/** 一班要坐的车：每周重复、当日班次、提醒和取消。 */
@Composable
private fun TripSheet(state: TripSheetState, ui: BusTripUi, vm: BusViewModel, today: LocalDate) {
    val trip = state.trip ?: return
    val strings = CampusStrings.current
    val repeat = ui.repeat(trip)
    val days = repeat?.days.orEmpty()
    val dayRuns by produceState<List<BusRun>?>(null, trip.date) {
        value = null
        value = vm.runsOn(trip.date)
    }
    val choices = remember(dayRuns, trip) {
        val center = repeat?.run ?: state.base ?: trip.run
        // 能换的只有当天时刻表里还没发的；正坐着的那班总是列出来
        val day = dayRuns.orEmpty()
        val others = (BusRules.nearby(day, center) + day.filter { BusRules.sameDeparture(it, center) })
            .filter { !BusRules.sameDeparture(it, trip.run) && ui.stateOf(trip.date, it) != null }
        if (others.isEmpty()) emptyList() else (others + trip.run).distinctBy { it.time to it.lineName }.sortedBy { it.time }
    }
    ElementSheet(
        visible = state.shown,
        onDismissRequest = { state.shown = false },
        onDismissed = state::closed,
        anchor = state.anchor,
        title = "${dayLabel(trip.date, today, strings)} ${trip.run.time}",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${BusRules.shortLineName(trip.run.lineName)} · ${trip.run.from} → ${trip.run.to}",
                Modifier.padding(horizontal = 4.dp), style = DzhzTheme.type.small, color = DzhzTheme.colors.muted,
            )
            SheetLabel(strings.busTripRepeat)
            SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp)) {
                NumberGrid(
                    weekdayChars(strings), { it + 1 in days },
                    {
                        state.update(ui.setDays(trip, if (it + 1 in days) days - (it + 1) else days + (it + 1)))
                        vm.checkSoon(ui::checkNearDays)
                    },
                )
            }
            if (choices.isNotEmpty()) {
                SheetLabel(strings.busTripRuns)
                AppOptionGroup(Modifier.selectableGroup()) {
                    choices.forEach { run ->
                        AppCheckRow(run.time, BusRules.sameDeparture(run, trip.run), note = BusRules.shortLineName(run.lineName), multiple = false) {
                            if (!BusRules.sameDeparture(run, trip.run)) state.update(ui.change(trip, run))
                        }
                    }
                }
            }
            ui.stateOf(trip.date, trip.run)?.let { now ->
                // 已经选着的那一档来不及了也留着，不然看不出原来选的是什么
                val options = (listOf(0) + now.choices + listOfNotNull(now.aheadMinutes)).distinct().sorted()
                if (options.size > 1) SettingsCard(Modifier.fillMaxWidth()) {
                    AppDropdownPreference(
                        title = strings.busRemindTitle,
                        items = options.map { if (it == 0) strings.busRemindNone else strings.busRemindAhead(it) },
                        selectedIndex = options.indexOf(now.aheadMinutes ?: 0),
                        onSelectedIndexChange = { ui.setAhead(trip.date, trip.run, options[it].takeIf { minutes -> minutes > 0 }) },
                    )
                }
            }
            PillButton(
                if (repeat == null) strings.busTripLeave else strings.busTripCancelDay,
                {
                    ui.leave(trip.date, trip.run)
                    state.shown = false
                },
                Modifier.fillMaxWidth().padding(top = 8.dp), danger = true, tonal = true,
            )
        }
    }
}

@Composable
private fun SheetLabel(text: String) =
    Text(text, Modifier.padding(start = 4.dp, top = 6.dp), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, color = DzhzTheme.colors.muted)

private fun weekdayChars(strings: CampusStringsTable): List<String> = listOf(
    strings.busWeekday1, strings.busWeekday2, strings.busWeekday3, strings.busWeekday4, strings.busWeekday5, strings.busWeekday6, strings.busWeekday7,
)

internal fun repeatLabel(days: List<Int>, strings: CampusStringsTable): String = when (days) {
    emptyList<Int>() -> strings.busRepeatNone
    (1..7).toList() -> strings.busRepeatDaily
    (1..5).toList() -> strings.busRepeatWorkdays
    else -> strings.busRepeatWeekly(days.joinToString(strings.busRepeatSeparator) { weekdayChars(strings)[it - 1] })
}

/** 今天已发车的收在一张卡里，默认折叠。 */
@Composable
private fun DepartedGroup(
    runs: List<BusRun>, open: Boolean, onToggleOpen: () -> Unit, expanded: String?, date: LocalDate, onToggle: (String) -> Unit,
) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        ExpandRow(strings.busDepartedGroup(runs.size), open, onToggleOpen) { Column { Rows(runs, null, expanded, departed = true, date, trips = null, onToggle) } }
    }
}

/** 下一班直接露出「坐这班车」，别的班次点开才有；加进日程的只留标记。 */
@Composable
private fun RunRow(
    run: BusRun, isNext: Boolean, departed: Boolean, isExpanded: Boolean, joined: Boolean, onJoin: (() -> Unit)?, onClick: () -> Unit,
) {
    val cs = DzhzTheme.colors
    val strings = CampusStrings.current
    val faded = if (departed) cs.muted else cs.ink
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.width(60.dp)) {
                Text(run.time, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold, color = if (isNext) cs.accent else faded)
                if (isNext) Text(strings.busNextRun, style = DzhzTheme.type.note, color = cs.accent)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(BusRules.shortLineName(run.lineName), style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, color = faded, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (BusRules.isDirect(run)) {
                        Spacer(Modifier.width(6.dp))
                        Text(strings.busDirect, style = DzhzTheme.type.note, color = cs.muted)
                    }
                    if (joined) Tag(strings.busTripAdded, Modifier.padding(start = 8.dp), color = cs.accent)
                }
                Text(
                    "${run.from} → ${run.to}",
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    maxLines = if (isExpanded) 3 else 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            SeatBadge(run, departed)
        }
        if (isNext && onJoin != null) PillButton(strings.busTripJoin, onJoin, Modifier.padding(start = 60.dp, top = 10.dp), small = true)
        ExpandBody(isExpanded) {
            Column(Modifier.padding(start = 60.dp, top = 12.dp)) {
                if (!isNext && onJoin != null) PillButton(strings.busTripJoin, onJoin, Modifier.padding(bottom = 10.dp), small = true)
                StationLine(run.stops.map { Station(it.name, it.time.orEmpty(), it.remark) }, color = if (departed) cs.muted else cs.accent)
                Text(
                    listOfNotNull(run.plate.takeIf { it.isNotEmpty() }, strings.busTotalSeats(run.seats)).joinToString(" · "),
                    style = DzhzTheme.type.note,
                    color = cs.muted,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
        }
    }
}

/** 右侧只放一个数字：这页最该看的就是还剩几个座。 */
@Composable
private fun SeatBadge(run: BusRun, departed: Boolean) {
    val cs = DzhzTheme.colors
    val strings = CampusStrings.current
    val color = when {
        departed -> cs.muted
        run.isFull || run.isTight -> cs.danger
        else -> cs.ink
    }
    Column(horizontalAlignment = Alignment.End) {
        when {
            departed -> Text(strings.busDeparted, style = DzhzTheme.type.note, color = color)
            // 上次存的班次，座位数还没查到：不显示旧的
            run.seats == 0 -> {
                Text("—", style = DzhzTheme.type.body, color = cs.muted)
                Text(strings.busSeatsLeftLabel, style = DzhzTheme.type.note, color = cs.muted)
            }
            run.isFull -> Text(strings.busFull, style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold, color = color)
            else -> {
                RollingNumberText(
                    value = run.seatsLeft.toDouble(),
                    format = { it.toInt().toString() },
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = color,
                )
                Text(if (run.isTight) strings.busTight else strings.busSeatsLeftLabel, style = DzhzTheme.type.note, color = if (run.isTight) cs.danger else cs.muted)
            }
        }
    }
}

private fun dayLabel(date: LocalDate, today: LocalDate, strings: CampusStringsTable): String {
    val name = when ((date.toEpochDays() - today.toEpochDays()).toInt()) {
        0 -> strings.dayToday
        1 -> strings.dayTomorrow
        2 -> strings.dayDayAfterTomorrow
        else -> strings.busWeekdayName(weekdayChars(strings)[date.dayOfWeek.ordinal])
    }
    return "$name ${date.month.ordinal + 1}/${date.day}"
}
