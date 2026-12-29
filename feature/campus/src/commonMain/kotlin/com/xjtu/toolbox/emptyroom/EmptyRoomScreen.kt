package com.xjtu.toolbox.emptyroom

import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.lists.ExpandBody
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.animateDpAsState
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.NoticeBar
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.controls.AppRangeSlider
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.xjtudzhz.pinyin.matchesSearch
import io.github.dzhz.ui.glass.tabContentBottomPadding
import io.github.dzhz.ui.feedback.DropRefresh
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dzhz.ui.motion.enterOnce
import androidx.compose.foundation.lazy.itemsIndexed
import io.github.dzhz.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.grid.itemsIndexed
import io.github.dzhz.ui.platform.BackHandler
import io.github.dzhz.ui.overlay.RoundSheet
import androidx.compose.material.icons.filled.Tune
import io.github.dzhz.ui.feedback.overScrollVertical

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apartment
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.outlined.MeetingRoom
import io.github.dzhz.ui.controls.AppSegmentedTabs
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.platform.rememberCopyText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.DEMO_ACCOUNT_ID
import kotlinx.datetime.LocalDateTime
import com.xjtu.toolbox.schedule.XjtuTime
import kotlin.math.roundToInt
import io.github.dzhz.ui.controls.AppChipTabRow
import io.github.dzhz.ui.fields.SearchField
import com.xjtu.toolbox.auth.AccountType
import com.xjtu.toolbox.util.campusClockText
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/** 实时状态的快捷筛选。第一个是默认。 */
private val LIVE_FILTERS = listOf("空闲", "其它使用", "上课中", "全部") // l10n-ignore

/** 空闲 → 其它使用 → 上课中 → 未知。 */
private fun liveStatusRank(status: Int): Int = when (status) {
    LiveRoomStatus.FREE -> 0
    LiveRoomStatus.IN_USE -> 1
    LiveRoomStatus.IN_CLASS -> 2
    else -> 3
}

/** 一天的节数。 */
private const val PERIOD_COUNT = 11

/** 此刻是第几节（0-based）：课间算下一节，第一节之前算第一节，最后一节之后返回 -1。冬夏作息按日期取。 */
private fun getCurrentPeriod(now: LocalDateTime): Int =
    XjtuTime.getAllTimes(XjtuTime.isSummerTime(now.month.ordinal + 1)).indexOfFirst { (_, time) -> now.time <= time.end }

/** 此刻综合按座位数分的教室类型。第一个是默认。 */
private val ROOM_TYPES = listOf("全部", "大教室", "中小教室") // l10n-ignore

/** 筛选卡左右内边距；分类胶囊行按它伸到卡片边缘。 */
private val FILTER_CARD_PADDING = 14.dp

/** 座位数未知（0）时只算进「全部」。 */
private fun roomTypeMatches(seats: Int, type: String): Boolean = when (type) {
    "大教室" -> seats >= 100 // l10n-ignore
    "中小教室" -> seats in 1 until 100 // l10n-ignore
    else -> true
}

/** 节次条的上午 / 下午 / 晚上分段；节数对不上时不分。 */
private fun slotBreaks(n: Int): Set<Int> =
    if (n == PERIOD_COUNT) DaySlotBreaks else emptySet()

/** 节次从 1 开始。缺少任一节的状态时，不能判为整段空闲。 */
internal fun RoomInfo.isFreeDuring(startPeriod: Int, endPeriod: Int): Boolean =
    startPeriod in 1..endPeriod && endPeriod <= PERIOD_COUNT &&
        (startPeriod..endPeriod).all { status.getOrNull(it - 1) == 0 }

/** 计算教室从 startPeriod 开始的连续空闲节数 */
private fun consecutiveFree(status: List<Int>, startPeriod: Int): Int {
    if (startPeriod < 0 || startPeriod >= status.size) return 0
    var count = 0
    for (i in startPeriod until status.size) {
        if (status[i] == 0) count++ else break
    }
    return count
}

/** 分析教室的智能标签 */
@Composable
private fun getSmartTags(room: RoomInfo, currentPeriod: Int): List<Pair<String, Color>> {
    val tags = mutableListOf<Pair<String, Color>>()
    if (currentPeriod < 0 || currentPeriod >= room.status.size) return tags

    val isNowFree = room.status[currentPeriod] == 0
    val wasBusy = currentPeriod > 0 && room.status[currentPeriod - 1] == 1

    if (isNowFree) {
        val strings = CampusStrings.current
        val freePeriods = consecutiveFree(room.status, currentPeriod)
        if (wasBusy) {
            tags.add(strings.emptyRoomSmartJustFreed to DzhzTheme.colors.accent)
        }
        when {
            freePeriods >= 4 -> tags.add(strings.emptyRoomTagFreeGe4 to DzhzTheme.colors.accent)
            freePeriods >= 2 -> tags.add(strings.emptyRoomTagFreeN(freePeriods) to DzhzTheme.colors.accent)
            else -> tags.add(strings.emptyRoomTagFreeThis to DzhzTheme.colors.accent)
        }
    }

    if (room.size >= 100) tags.add(CampusStrings.current.emptyRoomSmartLarge to Color.Unspecified)

    return tags
}

@Composable
fun EmptyRoomScreen(
    /** 本端的三档取数（见 [EmptyRoomSource]）。 */
    source: EmptyRoomSource,
    /** 身份。 */
    accountType: AccountType?,
    onBack: () -> Unit,
    /**
     * 「Cloudflare CDN 查询说明」还没读过吗。**由宿主读自己那份持久化偏好**（Android = CredentialStore，
     * Web = localStorage）—— 屏不碰任何平台的存储实现，它只知道“该不该弹”与“弹过了要回写”。
     */
    showCdnTip: Boolean,
    onCdnTipRead: () -> Unit,
    /** 只有公开快照的宿主可提供校方查询入口。 */
    onOpenSchoolQuery: (() -> Unit)? = null,
    /** 「我坐这儿」的到点提醒，见 [SeatReminderRequest]。 */
    requestSeatReminder: SeatReminderRequest? = null,
) {
    val vm: EmptyRoomViewModel = viewModel { EmptyRoomViewModel(source, accountType) }
    val strings = CampusStrings.current
    val common = CommonStrings.current
    val rooms = vm.rooms
    val sourceKind = vm.sourceKind
    val isLive = vm.isLive
    // 本地再记一份“读过了”：传进来的 showCdnTip 是组合那一刻的快照（宿主那份存储不是 State，
    // 用户点掉后它不会自己变），所以“切走了再切回来要不要再弹”以本地这份为准。
    var cdnTipRead by remember { mutableStateOf(!showCdnTip) }
    var tipVisible by remember { mutableStateOf(!cdnTipRead && sourceKind == RoomSource.CDN) }
    val campusNames = vm.campusNames
    val selectedCampus = vm.campus
    val selectedCampusIndex = campusNames.indexOf(selectedCampus)
    val liveEffective = vm.liveEffective
    val sheetBuildings = vm.sheetBuildings
    val sheetSelected = vm.sheetSelected
    val availableDates = vm.availableDates
    val selectedDate = vm.selectedDate

    // 智能筛选
    var smartFilter by rememberSaveable { mutableStateOf("现在空闲") } // l10n-ignore
    // 按节查与「此刻综合」各自记住节次区间，切模式互不覆盖
    var periodStart by rememberSaveable { mutableIntStateOf(1) }
    var periodEnd by rememberSaveable { mutableIntStateOf(11) }
    var combinedStart by rememberSaveable { mutableIntStateOf(0) }
    var combinedEnd by rememberSaveable { mutableIntStateOf(0) }
    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val currentPeriod = remember(campusNow) { getCurrentPeriod(campusNow) }
    LaunchedEffect(campusNow.date) { vm.rollToToday() }
    // 「我坐这儿」：现在坐哪间、能坐到几点。演示数据记在演示账号名下，不动真账号的
    val today = campusNow.date.toString()
    val seatUi = rememberStudySeatUi(
        account = if (source is com.xjtu.toolbox.demo.DemoEmptyRoomSource) DEMO_ACCOUNT_ID else AccountContext.activeAccountId,
        now = campusNow,
        requestReminder = requestSeatReminder,
    )
    // 两天的课表可能一模一样，光看内容认不出换了日期或数据源
    LaunchedEffect(vm.liveSchedule, vm.liveScheduleDate, rooms, vm.roomsDate, isLive, seatUi.seat?.room, today) {
        seatUi.refreshFrom { vm.statusOf(it, today) }
    }
    val combinedActive = isLive && vm.combined
    val defaultCombinedStart = if (currentPeriod >= 0) (currentPeriod + 2).coerceIn(1, 11) else 1
    val defaultCombinedEnd = (defaultCombinedStart + 1).coerceAtMost(11)
    val startPeriod = if (combinedActive) (if (combinedStart > 0) combinedStart else defaultCombinedStart) else periodStart
    val endPeriod = if (combinedActive) (if (combinedEnd > 0) combinedEnd else defaultCombinedEnd) else periodEnd
    fun updatePeriodRange(start: Int, end: Int) {
        val s = start.coerceIn(1, 11)
        val e = end.coerceIn(s, 11)
        if (combinedActive) {
            combinedStart = s
            combinedEnd = e
        } else {
            periodStart = s
            periodEnd = e
        }
    }

    val isToday = selectedDate == today
    val summer = XjtuTime.isSummerTime(((if (isLive) null else runCatching { LocalDate.parse(selectedDate) }.getOrNull()) ?: campusNow.date).month.ordinal + 1)
    val effectivePeriod = if (isToday) currentPeriod else -1
    val smartFilters = if (isToday) listOf("现在空闲", "刚解放", "大教室", "全部") else listOf("大教室", "全部") // l10n-ignore
    LaunchedEffect(isToday) {
        if (!isToday && smartFilter in listOf("现在空闲", "刚解放")) smartFilter = "全部" // l10n-ignore
    }

    // 智能排序 + 筛选
    val displayRooms = remember(rooms, smartFilter, effectivePeriod, startPeriod, endPeriod) {
        // 先按用户选定的节数区间过滤：所有选定节次均空闲
        val rangeFiltered = rooms.filter { it.isFreeDuring(startPeriod, endPeriod) }

        val filtered = when (smartFilter) {
            "现在空闲" -> if (effectivePeriod >= 0) rangeFiltered.filter { it.status.getOrNull(effectivePeriod) == 0 } else rangeFiltered // l10n-ignore
            "刚解放" -> if (effectivePeriod > 0) rangeFiltered.filter { // l10n-ignore
                it.status.getOrNull(effectivePeriod) == 0 && it.status.getOrNull(effectivePeriod - 1) == 1
            } else emptyList()
            "大教室" -> rangeFiltered.filter { it.size >= 100 } // l10n-ignore
            else -> rangeFiltered
        }
        if (effectivePeriod >= 0) {
            filtered.sortedByDescending { consecutiveFree(it.status, effectivePeriod) }
        } else {
            filtered.sortedBy { it.name }
        }
    }

    // 教室归到哪栋楼：按选中的楼名前缀匹配，长的优先
    val buildingOf: (RoomInfo) -> String = remember(vm.selectedBuildings) {
        val prefixes = vm.selectedBuildings.sortedByDescending { it.length }
        val of: (RoomInfo) -> String = { room ->
            prefixes.firstOrNull { room.name.startsWith(it) } ?: room.name.substringBefore("-").substringBefore(" ")
        }
        of
    }
    // 不受节次区间影响的全量统计，给柱状图和热力图用
    val periodFree = remember(rooms) { List(PERIOD_COUNT) { i -> rooms.count { it.status.getOrNull(i) == 0 } } }
    val buildingFree = remember(rooms, buildingOf) {
        rooms.groupBy(buildingOf).map { (name, list) ->
            BuildingFree(name, list.size, List(PERIOD_COUNT) { i -> list.count { it.status.getOrNull(i) == 0 } })
        }
    }
    // 点柱子或热力格：只看这一节；「现在空闲」「刚解放」跟别的节次叠不到一起，换回全部
    val pickPeriod: (Int) -> Unit = { i ->
        updatePeriodRange(i + 1, i + 1)
        if (smartFilter == "现在空闲" || smartFilter == "刚解放") smartFilter = "全部" // l10n-ignore
    }

    // 实时状态的筛选与排序。楼的顺序跟平台一致（groupBy 保留首次出现顺序）。
    var liveFilter by rememberSaveable { mutableStateOf(LIVE_FILTERS.first()) }
    val liveInScope = remember(vm.liveSnapshot, liveEffective, selectedCampus) {
        val snap = vm.liveSnapshot?.takeIf { it.campus == selectedCampus } ?: return@remember emptyList()
        if (liveEffective.isEmpty()) snap.rooms else snap.rooms.filter { it.building in liveEffective }
    }
    val liveCounts = remember(liveInScope) {
        if (liveInScope.isEmpty()) emptyMap() else mapOf(
            "空闲" to liveInScope.count { it.isFree }, // l10n-ignore
            "其它使用" to liveInScope.count { it.isInUse }, // l10n-ignore
            "上课中" to liveInScope.count { it.isInClass }, // l10n-ignore
            "全部" to liveInScope.size, // l10n-ignore
        )
    }
    // 此刻综合的教室类型（按座位数）与状态筛选
    var combinedType by rememberSaveable { mutableStateOf(ROOM_TYPES.first()) }
    var combinedFilter by rememberSaveable { mutableStateOf(COMBINED_ALL) }
    fun seatsOf(room: LiveRoom) = room.seats.takeIf { it > 0 } ?: vm.liveSchedule[room.name]?.size ?: 0
    // 此刻综合的两段，都按选的节次区间与类型筛（和按节查同一套口径：选中的节次都要空）：
    // 此刻空着、且区间里此刻之后的节次也空的；此刻被占、但区间里此刻之后的节次都空的
    val combinedNow = remember(liveInScope, vm.liveSchedule, currentPeriod, startPeriod, endPeriod, combinedType) {
        // 末节课后（currentPeriod = -1）当天没有节次可看了，只按此刻空不空，别拿早上的节次去筛
        val span = if (currentPeriod < 0) emptyList() else ((startPeriod - 1)..(endPeriod - 1)).filter { it >= currentPeriod }
        liveInScope.filter { room ->
            val status = vm.liveSchedule[room.name]?.status
            room.isFree && roomTypeMatches(seatsOf(room), combinedType) &&
                (status == null || span.all { status.getOrNull(it) == 0 })
        }.sortedWith(
            compareByDescending<LiveRoom> { vm.liveSchedule[it.name]?.status?.let { s -> consecutiveFree(s, currentPeriod) } ?: 0 }
                .thenBy { it.name },
        )
    }
    val combinedLater = remember(liveInScope, vm.liveSchedule, currentPeriod, startPeriod, endPeriod, combinedType) {
        val span = ((startPeriod - 1)..(endPeriod - 1)).filter { it > currentPeriod }
        if (currentPeriod < 0 || span.isEmpty()) emptyList() else liveInScope.filter { !it.isFree }.mapNotNull { room ->
            val status = vm.liveSchedule[room.name]?.status ?: return@mapNotNull null
            if (!roomTypeMatches(seatsOf(room), combinedType) || span.any { status.getOrNull(it) != 0 }) return@mapNotNull null
            // 从区间起点往前倒，找它最早空出来的那一节（不早于下一节）
            var from = span.first()
            while (from - 1 > currentPeriod && status.getOrNull(from - 1) == 0) from--
            // 此刻没课却有人（自习、借用、活动）：这种占用常常比一节课拖得久，两节以内空出来的要标出来
            UpcomingRoom(room, from, consecutiveFree(status, from), lingering = room.isInUse && from - currentPeriod <= 2)
        }.sortedWith(compareBy<UpcomingRoom> { it.from }.thenByDescending { it.run }.thenBy { it.room.name })
    }
    // 综合模式下柱状图的数：当天课表里每节空着的间数
    val combinedPeriodFree = remember(vm.liveSchedule, combinedType) {
        val schedule = vm.liveSchedule.values.filter { roomTypeMatches(it.size, combinedType) }
        List(PERIOD_COUNT) { i -> schedule.count { it.status.getOrNull(i) == 0 } }
    }
    val liveGrouped = remember(liveInScope, liveFilter) {
        val picked = when (liveFilter) {
            "空闲" -> liveInScope.filter { it.isFree } // l10n-ignore
            "其它使用" -> liveInScope.filter { it.isInUse } // l10n-ignore
            "上课中" -> liveInScope.filter { it.isInClass } // l10n-ignore
            else -> liveInScope
        }
        // 空闲的排前面；其它使用的按人数从少到多
        picked.groupBy { it.building }.mapValues { (_, list) ->
            list.sortedWith(compareBy<LiveRoom>({ liveStatusRank(it.status) }, { if (it.isInUse) it.people else 0 }, { it.name }))
        }
    }

    // 报给小岱：读的是上面这些页面上现算的列表和筛选，和用户眼前看到的一致
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.emptyRoomTitle, hint = strings.emptyRoomPidaiHint) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            fun periods(from: Int, to: Int) = if (from == 1 && to == PERIOD_COUNT) null else if (from == to) strings.emptyRoomPidaiPeriodSingle(from) else strings.emptyRoomPidaiPeriodRange(from, to)
            fun free(r: RoomInfo) = r.status.mapIndexedNotNull { i, s -> (i + 1).takeIf { s == 0 } }.joinToString(",").ifEmpty { strings.emptyRoomPidaiFreeNone }
            filter("校区", selectedCampus) // l10n-ignore
            filter(strings.busPidaiFilterDate, if (!isToday) selectedDate else if (currentPeriod >= 0) strings.emptyRoomPidaiTodayPeriod(currentPeriod + 1) else strings.emptyRoomPidaiTodayOff)
            if (isLive) {
                filter("模式", if (vm.combined) strings.emptyRoomPidaiModeCombined else strings.emptyRoomPidaiModeLive) // l10n-ignore
                filter("楼", if (liveEffective.isEmpty()) strings.emptyRoomPidaiAllBuildings else vm.liveBuildings.filter { it in liveEffective }.joinToString("、")) // l10n-ignore
                if (vm.combined) {
                    filter("节次", periods(startPeriod, endPeriod)) // l10n-ignore
                    filter("教室类型", roomTypeLabel(combinedType, strings, common)) // l10n-ignore
                    section(strings.emptyRoomCombinedNow, combinedNow) { r ->
                        "${r.name}｜${strings.emptyRoomPidaiSeats(seatsOf(r))}" + (vm.liveSchedule[r.name]?.let { "｜${strings.emptyRoomPidaiFreePeriods(free(it))}" } ?: "")
                    }
                    section(strings.emptyRoomCombinedLater, combinedLater) { u -> strings.emptyRoomPidaiLaterLine(u.room.name, u.from + 1, u.run, seatsOf(u.room)) }
                } else {
                    filter("状态", liveFilterLabel(liveFilter, strings, common)) // l10n-ignore
                    note(liveCounts.entries.joinToString("，") { (k, v) -> "$k $v 间" }) // l10n-ignore
                    section("教室", liveGrouped.values.flatten()) { r -> // l10n-ignore
                        val state = when {
                            r.isFree -> strings.emptyRoomPidaiStateFree
                            r.isInClass -> strings.emptyRoomPidaiStateInClass(r.course?.let { "（$it）" }.orEmpty())
                            r.isInUse -> strings.emptyRoomPidaiStateInUse(r.people)
                            else -> strings.emptyRoomPidaiStateUnknown
                        }
                        "${r.name}｜$state｜${strings.emptyRoomPidaiSeats(r.seats)}"
                    }
                }
            } else {
                filter("数据", if (sourceKind == RoomSource.DIRECT) strings.emptyRoomPidaiSrcDirect else strings.emptyRoomPidaiSrcCdn) // l10n-ignore
                filter("楼", vm.selectedBuildings.joinToString("、")) // l10n-ignore
                filter("快捷筛选", smartFilterLabel(smartFilter, strings, common)) // l10n-ignore
                filter("节次", periods(startPeriod, endPeriod)) // l10n-ignore
                section("教室", displayRooms) { r -> "${r.name}｜${strings.emptyRoomPidaiSeats(r.size)}｜${strings.emptyRoomPidaiFreePeriods(free(r))}" } // l10n-ignore
            }
        }
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    PageScaffold(
        title = strings.emptyRoomTitle,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
                actions = {
                    val sources = vm.availableSources
                    if (sources.size > 1) {
                        var menuOpen by remember { mutableStateOf(false) }
                        fun pick(target: RoomSource) {
                            menuOpen = false
                            vm.selectSource(target)
                            if (target == RoomSource.CDN && !cdnTipRead) tipVisible = true
                        }
                        val periodSources = sources.filter { it != RoomSource.LIVE }
                        fun label(it: RoomSource) = if (it == RoomSource.CDN) strings.emptyRoomModeCdn else strings.emptyRoomModeDirect
                        io.github.dzhz.ui.glass.GlassIconMenu(
                            expanded = menuOpen,
                            onExpandedChange = { menuOpen = it },
                            icon = { Icon(Icons.Default.Tune, contentDescription = strings.emptyRoomModeMenuDesc) },
                        ) {
                            if (RoomSource.LIVE in sources) {
                                // 此刻综合：实况 + 当天课表，此刻能用的和接下来会空的一起给；保留按节模式的区间
                                option(strings.emptyRoomPidaiModeCombined, selected = isLive && vm.combined) {
                                    menuOpen = false
                                    if (combinedStart == 0 && currentPeriod >= 0) {
                                        combinedStart = (currentPeriod + 2).coerceIn(1, 11)
                                        combinedEnd = (combinedStart + 1).coerceAtMost(11)
                                    }
                                    vm.selectCombined()
                                }
                                option(strings.emptyRoomPidaiModeLive, selected = isLive && !vm.combined) { pick(RoomSource.LIVE) }
                            }
                            // 只有一种按节来源时不用再选，直接叫「按节找空闲」
                            periodSources.singleOrNull()?.let { only ->
                                option(strings.emptyRoomModeByPeriod, selected = sourceKind == only) { pick(only) }
                            }
                            if (periodSources.size > 1) {
                                submenu(
                                    title = strings.emptyRoomModeByPeriod,
                                    summary = if (isLive) null else label(sourceKind),
                                ) {
                                    periodSources.forEach { source ->
                                        option(label(source), selected = sourceKind == source) { pick(source) }
                                    }
                                }
                            }
                        }
                    }
                },
    ) { page ->
        val showFilterSheet = remember { mutableStateOf(false) }
        var buildingQuery by rememberSaveable { mutableStateOf("") }
        val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
        BackHandler(enabled = pageVisible.value && showFilterSheet.value) {
            showFilterSheet.value = false
        }

            RoundSheet(
                halfFirst = false,
                show = showFilterSheet.value,
                // 弹窗里实际只有"选校区 + 选教学楼"两件事（下面注释自己也写明了），
                // "筛选空闲教室"这个标题范围太大、容易让人以为还能选时间/节次，改成准确的"选择教学楼"
                title = strings.emptyRoomSheetTitle,
                onDismissRequest = { showFilterSheet.value = false }
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .heightIn(max = 520.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    AppSegmentedTabs(
                        tabs = campusNames.map { campusShortName(it, strings) },
                        selectedTabIndex = selectedCampusIndex,
                        onTabSelected = vm::selectCampus,
                        embedded = true,
                    )

                    Text(
                        strings.emptyRoomSheetLabel,
                        style = DzhzTheme.type.small.strong,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
                    )
                    SearchField(
                        query = buildingQuery,
                        onQueryChange = { buildingQuery = it },
                        label = strings.emptyRoomSheetSearch,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                    )
                    if (isLive && sheetBuildings.isEmpty()) {
                        Text(
                            if (vm.isLoading) strings.emptyRoomSheetLoading else strings.emptyRoomSheetUnavailable,
                            style = DzhzTheme.type.small,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 12.dp),
                        )
                    }
                    // 全选/取消全选
                    val allSelected = sheetBuildings.isNotEmpty() && sheetSelected.size == sheetBuildings.size
                    val visibleBuildings = sheetBuildings
                        .filter { buildingQuery.isBlank() || it.matchesSearch(buildingQuery) }
                    if (sheetBuildings.isNotEmpty()) io.github.dzhz.ui.controls.AppOptionGroup(Modifier.padding(top = 4.dp)) {
                        io.github.dzhz.ui.controls.AppCheckRow(strings.emptyRoomSheetAllBuildings, allSelected) {
                            vm.setSheetSelected(if (allSelected) setOf(sheetBuildings.firstOrNull() ?: "") else sheetBuildings.toSet())
                        }
                        visibleBuildings.forEach { building ->
                            val isSelected = building in sheetSelected
                            io.github.dzhz.ui.controls.AppCheckRow(building, isSelected) {
                                // 至少留一栋：全取消后列表就没东西可查了
                                val next = if (isSelected) sheetSelected - building else sheetSelected + building
                                if (next.isNotEmpty()) vm.setSheetSelected(next)
                            }
                        }
                    }
                    if (isLive) {
                        val byPeriod = if (vm.availableSources.count { it != RoomSource.LIVE } > 1) strings.emptyRoomSheetSourcesBoth else strings.emptyRoomSheetSourcesSingle
                        Text(
                            strings.emptyRoomSheetLiveTip(byPeriod),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                        )
                    }

                    // 日期 / 空闲节次 / 快捷筛选已在主页面卡片提供，弹窗内不再重复（避免与页面控件重叠）。
                    // 本弹窗只负责「选校区 + 选教学楼」。
                    // 底部"查看 x 间教室"按钮已删——弹窗本身支持拖拽关闭和点外部关闭，
                    // 选完即生效（结果实时反映在下面的列表），这个按钮不点开也照样生效，纯粹多余。
                    Spacer(Modifier.height(12.dp))
                }
            }


        // 重排（2026-09-21）：原来列表上面叠着楼栋卡、「什么时候有空」卡、统计行三大块，固定不动，
        // 占了半屏，真正要看的教室只剩下半截。现在：
        // - 筛选压成一张紧凑的卡：第一行楼栋胶囊 + 日期，第二行节次和时间，下面一根滑条，最后一行快捷筛选；
        // - 整块筛选区作为列表的前几项跟着滚，往上一推，教室列表就占满整屏（也才能从玻璃顶栏下面滚过去）。
        // 滑条是横向拖动，放进纵向列表里不会和滚动、下拉刷新抢手势。
        DropRefresh(
            refreshing = vm.isLoading && (if (isLive) vm.liveSnapshot != null else rooms.isNotEmpty()),
            onRefresh = { vm.refresh() },
            scrollBehavior = scrollBehavior,
            topPadding = page.top,
            modifier = Modifier.fillMaxSize(),
        ) {
            val groupedRooms = remember(displayRooms, buildingOf) { displayRooms.groupBy(buildingOf) }
            val liveByBuilding = remember(liveInScope) { liveInScope.groupBy { it.building } }
            // 两栋楼以上才有得比
            val heatmapCard: (@Composable () -> Unit)? = if (!isLive && buildingFree.size >= 2) {
                {
                    BuildingHeatmap(
                        buildings = buildingFree,
                        selected = (startPeriod - 1)..(endPeriod - 1),
                        current = effectivePeriod,
                        onPick = pickPeriod,
                    )
                }
            } else null
            // 宽屏两栏：左边固定一张筛选卡（楼栋、日期、节次、智能筛选），右边教室卡片分两三列，按行对齐（AdaptiveRowGrid）：展开一间看节次时别的卡不会换列。
            // 以前整页限宽 720 居中，筛选卡占掉小半屏、教室一行一张，平板横屏两边各空一大块。
            // 窄屏照旧：筛选卡是列表的第一项，跟着教室一起滚。
            // 选节次：要空的节次与时间、每节空闲柱状图（有数时）、区间滑条。按节查与此刻综合共用
            val periodPicker: @Composable (counts: List<Int>?, showNow: Boolean) -> Unit = { counts, showNow ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(strings.emptyRoomPeriodRangeLabel(startPeriod, endPeriod), style = DzhzTheme.type.small, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        XjtuTime.getTimeRangeStr(startPeriod, endPeriod, summer),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                    )
                    Spacer(Modifier.weight(1f))
                    if (showNow && currentPeriod >= 0) {
                        Tag(strings.emptyRoomNowPeriod(currentPeriod + 1), color = DzhzTheme.colors.accent)
                    }
                }
                if (counts != null) {
                    Spacer(Modifier.height(8.dp))
                    PeriodFreeBars(
                        counts = counts,
                        selected = (startPeriod - 1)..(endPeriod - 1),
                        current = if (showNow) currentPeriod else -1,
                        onPick = pickPeriod,
                    )
                }
                AppRangeSlider(
                    value = startPeriod.toFloat()..endPeriod.toFloat(),
                    onValueChange = { range ->
                        val s = range.start.roundToInt().coerceIn(1, 11)
                        val e = range.endInclusive.roundToInt().coerceIn(s, 11)
                        updatePeriodRange(s, e)
                    },
                    valueRange = 1f..11f,
                    steps = 9,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
            val filtersCard: @Composable () -> Unit = {
                    SolidCard(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = FILTER_CARD_PADDING, vertical = 12.dp)) {
                            // 第一行：楼栋（点开选校区、选楼）+ 日期
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PillButton({ showFilterSheet.value = true }, Modifier.weight(1f), primary = true, tonal = true, small = true) {
                                    Icon(Icons.Default.Apartment, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(5.dp))
                                    Text(
                                        if (isLive) {
                                            if (liveEffective.isEmpty()) strings.emptyRoomSheetAllBuildings
                                            else vm.liveBuildings.filter { it in liveEffective }.joinToString("、") // l10n-ignore
                                        } else {
                                            vm.selectedBuildings.joinToString("、").ifEmpty { strings.emptyRoomChooseBuilding } // l10n-ignore
                                        },
                                        Modifier.weight(1f, fill = false), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(" · ${campusShortName(selectedCampus, strings)}", style = DzhzTheme.type.note, maxLines = 1)
                                    Icon(Icons.Default.KeyboardArrowDown, strings.emptyRoomAdjustBuildingDesc, Modifier.size(16.dp))
                                }
                                if (isLive) {
                                    val snap = vm.liveSnapshot?.takeIf { it.campus == selectedCampus }
                                    Tag(if (snap == null) strings.emptyRoomLiveBadge else strings.emptyRoomLiveBadgeTime(campusClockText(snap.fetchedAt)), Modifier.padding(start = 6.dp), color = DzhzTheme.colors.accent)
                                }
                                if (!isLive && availableDates.isNotEmpty()) io.github.dzhz.ui.controls.AppSegmentedTabs(
                                    tabs = availableDates.mapIndexed { index, date ->
                                        when (index) {
                                            0 -> strings.dayToday
                                            1 -> strings.dayTomorrow
                                            else -> date.takeLast(5).replace("-", "/")
                                        }
                                    },
                                    selectedTabIndex = availableDates.indexOf(selectedDate).coerceAtLeast(0),
                                    onTabSelected = { vm.selectDate(availableDates[it]) },
                                    modifier = Modifier.padding(start = 8.dp).width(56.dp * availableDates.size),
                                    compact = true,
                                )
                            }
                            Spacer(Modifier.height(12.dp))
                            if (isLive) {
                                // 实时状态只有"此刻"，没有节次可选；按状态分段，点一段就是筛选
                                val counts = liveCounts
                                if (vm.combined) {
                                    vm.scheduleNote?.let { note ->
                                        Text(
                                            note,
                                            style = DzhzTheme.type.note,
                                            color = DzhzTheme.colors.accent,
                                            modifier = Modifier.padding(bottom = 8.dp),
                                        )
                                    }
                                    // 和按节查同一套：选要空的节次、选教室类型
                                    periodPicker(combinedPeriodFree.takeIf { vm.liveSchedule.isNotEmpty() }, true)
                                    AppChipTabRow(
                                        options = ROOM_TYPES,
                                        selected = combinedType,
                                        onSelect = { combinedType = it },
                                        label = { roomTypeLabel(it, strings, common) },
                                        containerColor = io.github.dzhz.ui.surface.AppCardColor,
                                        bleed = FILTER_CARD_PADDING,
                                    )
                                    // 按状态筛：每格带间数，一眼看出此刻有多少、稍后有多少
                                    val combinedCounts = mapOf(
                                        COMBINED_ALL to combinedNow.size + combinedLater.size,
                                        COMBINED_NOW to combinedNow.size,
                                        COMBINED_LATER to combinedLater.size,
                                    )
                                    AppChipTabRow(
                                        options = combinedCounts.keys.toList(),
                                        selected = combinedFilter,
                                        onSelect = { combinedFilter = it },
                                        label = { "${combinedFilterLabel(it, strings, common)} ${combinedCounts[it]}" },
                                        containerColor = io.github.dzhz.ui.surface.AppCardColor,
                                        bleed = FILTER_CARD_PADDING,
                                    )
                                    // 「有人在用」的含义只在这里说一次，不在每张卡上重复
                                    if (combinedFilter != COMBINED_NOW && combinedLater.any { it.lingering }) {
                                        Text(
                                            strings.emptyRoomLingeringTip,
                                            style = DzhzTheme.type.note,
                                            color = DzhzTheme.colors.muted,
                                            modifier = Modifier.padding(top = 8.dp),
                                        )
                                    }
                                } else {
                                    if (counts.isNotEmpty()) LiveStatusBar(
                                        free = counts.getValue("空闲"), // l10n-ignore
                                        inUse = counts.getValue("其它使用"), // l10n-ignore
                                        inClass = counts.getValue("上课中"), // l10n-ignore
                                        total = counts.getValue("全部"), // l10n-ignore
                                        selected = liveFilter,
                                        onSelect = { liveFilter = it },
                                    )
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        strings.emptyRoomInUseTip,
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted,
                                    )
                                }
                                // 刷新中不在这里再挂一行「正在更新」：下拉刷新的指示器条件相同，已经在转了
                            } else {
                            periodPicker(periodFree.takeIf { rooms.isNotEmpty() }, isToday)
                            // 第三行：快捷筛选
                            AppChipTabRow(
                                options = smartFilters,
                                selected = smartFilter,
                                onSelect = { smartFilter = it },
                                label = { smartFilterLabel(it, strings, common) },
                                containerColor = io.github.dzhz.ui.surface.AppCardColor,
                                bleed = FILTER_CARD_PADDING,
                            )
                            // 「正在更新」交给下拉刷新的指示器；只有直查教务这种慢查询才多报一句进度
                            val progress = vm.directProgress
                            if (vm.isLoading && rooms.isNotEmpty() && progress != null) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    strings.emptyRoomDirectProgress(progress.first, progress.second),
                                    style = DzhzTheme.type.note,
                                    color = DzhzTheme.colors.muted,
                                )
                            }
                            } // 课表数据源的节次/日期筛选
                        }
                    }
            }
            // 左边筛选卡常驻与否按本页实际宽度定：导航占掉一截后教室栏不够 320dp，就把筛选卡放回列表最前面（#1040）
            io.github.dzhz.ui.adaptive.AdaptivePanes(
                paneWidth = 400.dp,
                minMainWidth = 320.dp,
                modifier = Modifier.fillMaxSize(),
            ) { wideRooms ->
            Row(Modifier.fillMaxSize()) {
            if (wideRooms) {
                Column(
                    Modifier
                        .width(400.dp)
                        .fillMaxHeight()
                        .overScrollVertical()
                        .verticalScroll(rememberScrollState()).tabContentBottomPadding()
                        .padding(start = 12.dp, top = page.top + 4.dp, bottom = 16.dp),
                ) {
                    filtersCard()
                    heatmapCard?.let {
                        Spacer(Modifier.height(8.dp))
                        it()
                    }
                }
            }
            val roomGridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            // 查询失败退回缓存时，黄条插在筛选卡前面，不处理会藏到顶栏底下
            io.github.dzhz.ui.lists.KeepTopOnInsert(roomGridState, (vm.staleNote != null) to (seatUi.seat != null))
            io.github.dzhz.ui.adaptive.AdaptiveRowGrid(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                state = roomGridState,
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = page.top + 4.dp, bottom = 16.dp),
                spacing = 7.dp,
                minColumnWidth = 320.dp,
            ) {
                // 网络失败兜底提示：展示磁盘缓存 + 「缓存于 HH:mm」标识。
                // 与下面 vm.errorMessage 的区别：vm.errorMessage 是红字无数据；vm.staleNote 是黄底有数据可看。
                vm.staleNote?.let { note ->
                    fullLineItem(key = "stale") {
                        NoticeBar(note, Modifier.padding(horizontal = 4.dp), tone = NoticeTone.Warning)
                    }
                }

                seatUi.seat?.let { seat ->
                    fullLineItem(key = "my_seat") {
                        Box(Modifier.padding(horizontal = 4.dp)) { MySeatCard(seatUi, seat) }
                    }
                }

                if (tipVisible && sourceKind == RoomSource.CDN) {
                    fullLineItem(key = "cdn_tip") {
                        NoticeBar(
                            visible = true,
                            title = CampusStrings.current.emptyRoomCdnTipTitle,
                            text = CampusStrings.current.emptyRoomScreenNoSignNeededBasedTimetable +
                                when {
                                    RoomSource.DIRECT in vm.availableSources -> CampusStrings.current.emptyRoomScreenNoResultsAppearTryAcademic
                                    onOpenSchoolQuery != null -> CampusStrings.current.emptyRoomScreenLoadingFailsSignAcademicPortal
                                    else -> "。"
                                },
                            onClose = {
                                onCdnTipRead()
                                cdnTipRead = true
                                tipVisible = false
                            },
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
                if (!wideRooms) {
                    fullLineItem(key = "filters") { filtersCard() }
                    heatmapCard?.let { fullLineItem(key = "heatmap") { it() } }
                }

                // 加载中、出错、空：列表里没有「剩余高度」可以撑满，给个最小高度居中
                val stateBox: (@Composable () -> Unit) -> Unit = { content ->
                    fullLineItem(key = "state") {
                        Box(Modifier.fillMaxWidth().heightIn(min = 320.dp), contentAlignment = Alignment.Center) { content() }
                    }
                }
                val switchToCdn: () -> Unit = {
                    vm.selectSource(RoomSource.CDN)
                    if (!cdnTipRead) tipVisible = true
                }
                if (isLive) when {
                    vm.isLoading && liveInScope.isEmpty() -> stateBox {
                        io.github.dzhz.ui.feedback.LoadingState(strings.emptyRoomLiveLoading)
                    }

                    vm.errorMessage != null -> stateBox {
                        ErrorState(
                            title = strings.emptyRoomLiveErrorTitle,
                            message = vm.errorMessage.orEmpty(),
                            onRetry = { vm.refresh() },
                            secondaryAction = { TextLink(strings.emptyRoomUseCdn, onClick = switchToCdn) },
                        )
                    }

                    // 此刻综合：按楼分组，楼里先列此刻空着的、再列按课表接下来会空的；每间自带状态标签
                    vm.combined && liveInScope.isNotEmpty() -> {
                        val shown: List<Pair<LiveRoom, UpcomingRoom?>> = when (combinedFilter) {
                            COMBINED_NOW -> combinedNow.map { it to null }
                            COMBINED_LATER -> combinedLater.map { it.room to it }
                            else -> combinedNow.map { it to null } + combinedLater.map { it.room to it }
                        }
                        if (shown.isEmpty()) stateBox {
                            EmptyState(
                                icon = Icons.Outlined.MeetingRoom,
                                title = when (combinedFilter) {
                                    COMBINED_NOW -> strings.emptyRoomCombinedEmptyNow
                                    COMBINED_LATER -> strings.emptyRoomCombinedEmptyLater
                                    else -> strings.emptyRoomCombinedEmptyAll
                                },
                                action = showAll(combinedFilter != COMBINED_ALL) { combinedFilter = COMBINED_ALL },
                            )
                        } else {
                            // 楼的顺序跟楼栋胶囊里一致
                            val order = vm.liveBuildings
                            shown.groupBy { it.first.building }.entries
                                .sortedBy { order.indexOf(it.key).let { i -> if (i < 0) Int.MAX_VALUE else i } }
                                .forEach { (building, entries) ->
                                    fullLineItem(key = "cmb_h_$building") {
                                        CombinedBuildingHeader(
                                            building = building,
                                            freeNow = entries.count { it.second == null },
                                            freeLater = entries.count { it.second != null },
                                        )
                                    }
                                    itemsIndexed(entries, key = { _, e -> "cmb_${e.first.name}" }) { i, (room, upcoming) ->
                                        Box(Modifier.animateItem().enterOnce()) {
                                            if (upcoming == null) LiveRoomCard(room, vm.liveSchedule[room.name], currentPeriod, seatUi) { vm.statusOf(room.name, today) }
                                            else UpcomingRoomCard(upcoming, vm.liveSchedule[room.name], currentPeriod, seatUi) { vm.statusOf(room.name, today) }
                                        }
                                    }
                                }
                        }
                    }

                    liveGrouped.isEmpty() -> stateBox {
                        EmptyState(
                            icon = Icons.Outlined.MeetingRoom,
                            title = if (liveFilter == "空闲") strings.emptyRoomLiveEmptyFree else strings.emptyRoomLiveEmptyMatch, // l10n-ignore
                            action = showAll(liveFilter != "全部") { liveFilter = "全部" }, // l10n-ignore
                        )
                    }

                    else -> {
                        val nowPeriod = currentPeriod
                        liveGrouped.forEach { (building, buildingRooms) ->
                            fullLineItem(key = "live_header_$building") {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconTile(Icons.Default.Apartment, DzhzTheme.colors.accent, size = 32.dp)
                                    Spacer(Modifier.width(9.dp))
                                    Text(building, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    LiveMiniBar(liveByBuilding[building].orEmpty(), Modifier.padding(end = 8.dp))
                                    Text(
                                        strings.emptyRoomRoomCount(buildingRooms.size),
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted
                                    )
                                }
                            }
                            itemsIndexed(buildingRooms, key = { _, it -> "live_${it.name}" }) { i, room ->
                                Box(Modifier.animateItem().enterOnce()) { LiveRoomCard(room, vm.liveSchedule[room.name], nowPeriod, seatUi) { vm.statusOf(room.name, today) } }
                            }
                        }
                    }
                } else when {
                    vm.isLoading && rooms.isEmpty() -> stateBox {
                        val pg = vm.directProgress
                        io.github.dzhz.ui.feedback.LoadingState(
                            if (pg != null) strings.emptyRoomDirectLoadingProgress(pg.first, pg.second) else strings.emptyRoomLoading,
                        )
                    }

                    vm.errorMessage != null -> stateBox {
                        // CDN 源只是上游每天生成的快照，缺了就给一条能自己查的路
                        val fallback = if (sourceKind == RoomSource.CDN) {
                            listOf(RoomSource.DIRECT, RoomSource.LIVE).firstOrNull { it in vm.availableSources }
                        } else {
                            null
                        }
                        ErrorState(
                            title = if (sourceKind == RoomSource.DIRECT) strings.emptyRoomDirectErrorTitle else strings.emptyRoomCdnErrorTitle,
                            message = vm.errorMessage.orEmpty(),
                            onRetry = { vm.refresh() },
                            secondaryAction = when {
                                fallback != null -> {
                                    { TextLink(if (fallback == RoomSource.DIRECT) CampusStrings.current.emptyRoomUseDirect else CampusStrings.current.emptyRoomUseLive, onClick = { vm.selectSource(fallback) }) }
                                }
                                sourceKind == RoomSource.CDN && onOpenSchoolQuery != null -> {
                                    { TextLink(CampusStrings.current.emptyRoomScreenOpenAcademicPortal, onClick = onOpenSchoolQuery) }
                                }
                                else -> null
                            },
                        )
                    }

                    rooms.isEmpty() && vm.selectedBuildings.all { it.isEmpty() } -> stateBox {
                        EmptyState(
                            icon = Icons.Default.Apartment,
                            title = strings.emptyRoomPickBuildingEmpty,
                            action = {
                                PillButton(
                                    text = strings.emptyRoomChooseBuilding,
                                    onClick = { showFilterSheet.value = true },
                                    primary = true,
                                    modifier = Modifier.widthIn(min = 160.dp),
                                )
                            },
                        )
                    }

                    displayRooms.isEmpty() -> stateBox {
                        EmptyState(
                            icon = Icons.Outlined.MeetingRoom,
                            title = strings.emptyRoomEmptyTitle,
                            subtitle = strings.emptyRoomEmptySubtitle,
                            action = showAll(smartFilter != "全部") { smartFilter = "全部" }, // l10n-ignore
                        )
                    }

                    else -> {
                        fullLineItem(key = "count") {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    strings.emptyRoomResultCount(displayRooms.size),
                                    style = DzhzTheme.type.small,
                                    color = DzhzTheme.colors.muted,
                                )
                                if (rooms.size != displayRooms.size) {
                                    Text(
                                        strings.emptyRoomResultTotal(rooms.size),
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted.copy(alpha = 0.6f),
                                    )
                                }
                            }
                        }
                        groupedRooms.forEach { (building, buildingRooms) ->
                            fullLineItem(key = "header_$building") {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 4.dp, top = 10.dp, bottom = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    IconTile(Icons.Default.Apartment, DzhzTheme.colors.accent, size = 32.dp)
                                    Spacer(Modifier.width(9.dp))
                                    Text(building, style = DzhzTheme.type.small.strong, fontWeight = FontWeight.Bold)
                                    Spacer(Modifier.weight(1f))
                                    Text(
                                        strings.emptyRoomRoomCount(buildingRooms.size),
                                        style = DzhzTheme.type.note,
                                        color = DzhzTheme.colors.muted
                                    )
                                }
                            }
                            itemsIndexed(buildingRooms, key = { _, it -> it.name }) { i, room ->
                                Box(Modifier.animateItem().enterOnce()) { SmartRoomCard(room, effectivePeriod, seatUi.takeIf { vm.roomsDate == today }) }
                            }
                        }
                    }
                }
            }
            }
            } // Row（宽屏：左筛选、右教室）
        }
    }
}

// ══════ 智能教室卡片 ══════

@Suppress("DEPRECATION")
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SmartRoomCard(
    room: RoomInfo,
    currentPeriod: Int,
    /** 看的不是今天时为 null：「我坐这儿」只管今天。 */
    seatUi: StudySeatUi?,
) {
    val tags = getSmartTags(room, currentPeriod)
    val isNowFree = currentPeriod >= 0 && room.status.getOrNull(currentPeriod) == 0
    val freePeriods = if (isNowFree) consecutiveFree(room.status, currentPeriod) else 0
    val nextBusy = if (isNowFree) {
        room.status.indices.firstOrNull { it > currentPeriod && room.status[it] != 0 }
    } else {
        null
    }
    var expanded by rememberSaveable(room.name) { mutableStateOf(false) }
    val copy = rememberCopyText()

    SolidCard(
        Modifier.fillMaxWidth().animateContentSize(), onClick = { expanded = !expanded }, onLongPress = { copy(room.name) },
        color = if (isNowFree) io.github.dzhz.ui.surface.AppCardColor
            else androidx.compose.ui.graphics.lerp(io.github.dzhz.ui.surface.AppCardColor, DzhzTheme.colors.page, 0.35f)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        room.name,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(3.dp))
                    val strings = CampusStrings.current
                    Text(
                        // 空几节由右边的标签说，这里只补座位数和下一节课在哪
                        when {
                            isNowFree && nextBusy != null -> strings.emptyRoomNextBusy(room.size, nextBusy + 1)
                            isNowFree -> strings.emptyRoomFreeRest(room.size)
                            else -> strings.emptyRoomSeatsOnly(room.size)
                        },
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                }
                tags.firstOrNull()?.let { (label, color) ->
                    Tag(label, color = color)
                }
            }

            // 一条全天的节次条，不用点开就看得出哪几节空；点开变粗，下面标出节次
            if (room.status.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                val thick by animateDpAsState(if (expanded) 14.dp else 5.dp, spring(1f, 420f))
                io.github.dzhz.ui.media.SegmentStripe(
                    lit = room.status.map { it == 0 }, color = DzhzTheme.colors.accent, currentIndex = currentPeriod,
                    offColor = DzhzTheme.colors.outline.copy(alpha = 0.14f), height = thick, breaks = slotBreaks(room.status.size),
                )
                ExpandBody(expanded) {
                    Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                        for (i in room.status.indices) Text(
                            "${i + 1}", Modifier.weight(1f), if (i == currentPeriod) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                            style = DzhzTheme.type.note, fontWeight = if (i == currentPeriod) FontWeight.SemiBold else FontWeight.Normal, textAlign = TextAlign.Center,
                        )
                    }
                }
            }
            if (seatUi != null && (expanded || seatUi.seat?.room == room.name)) SeatRow(seatUi, room.name, room.status)
        }
    }
}


// ══════ 实时状态教室卡片 ══════

/**
 * @param schedule 当天课表（CDN）里的同名教室，可能没有（平台多出来的教室、CDN 拿不到）。
 * 有的话画节次条，并告诉用户这间空教室能用到什么时候。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LiveRoomCard(
    room: LiveRoom,
    schedule: RoomInfo?,
    currentPeriod: Int,
    seatUi: StudySeatUi,
    /** 今天的课表；[schedule] 可能还是昨天的（页面开着过了零点），算能坐到几点用这个。 */
    todayStatus: () -> List<Int>?,
) {
    val copy = rememberCopyText()
    val strings = CampusStrings.current
    var expanded by rememberSaveable(room.name) { mutableStateOf(false) }
    val mine = seatUi.seat?.room == room.name
    val seats = room.seats.takeIf { it > 0 } ?: schedule?.size ?: 0
    val seatText = if (seats > 0) strings.emptyRoomSeatsOnly(seats) else ""
    val status = schedule?.status.orEmpty()
    val nextBusy = if (currentPeriod >= 0) {
        status.indices.firstOrNull { it > currentPeriod && status[it] != 0 }
    } else null
    val (badge, badgeColor) = when {
        room.isFree -> strings.emptyRoomFilterFree to DzhzTheme.colors.accent
        room.isInUse -> strings.emptyRoomPeopleCount(room.people) to IN_USE_COLOR
        room.isInClass -> strings.emptyRoomFilterInClass to DzhzTheme.colors.danger
        else -> null to DzhzTheme.colors.muted
    }
    // 状态与人数已在右边的标签里，这里只补座位数、下一节课或正在上的课
    val summary = when {
        room.isFree && status.isNotEmpty() && currentPeriod >= 0 ->
            listOf(seatText, if (nextBusy != null) "第${nextBusy + 1}节有课" else "之后没课") // l10n-ignore
        room.isInClass -> listOfNotNull(room.course, room.teacher)
        else -> listOf(seatText)
    }.filter { it.isNotBlank() }.joinToString(" · ")

    SolidCard(
        Modifier.fillMaxWidth().animateContentSize(), onClick = { expanded = !expanded }, onLongPress = { copy(room.name) },
        color = if (room.isFree) io.github.dzhz.ui.surface.AppCardColor
            else androidx.compose.ui.graphics.lerp(io.github.dzhz.ui.surface.AppCardColor, DzhzTheme.colors.page, 0.35f)) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        room.name,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (summary.isNotEmpty()) {
                        Spacer(Modifier.height(3.dp))
                        Text(
                            summary,
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (badge != null) {
                    Tag(badge, color = badgeColor)
                }
            }
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                io.github.dzhz.ui.media.SegmentStripe(
                    lit = status.map { it == 0 },
                    color = DzhzTheme.colors.accent,
                    currentIndex = currentPeriod,
                    offColor = DzhzTheme.colors.outline.copy(alpha = 0.14f),
                    height = 5.dp,
                    breaks = slotBreaks(status.size),
                )
            }
            // 平台说正在上课的坐不了
            if (mine || (expanded && !room.isInClass)) SeatRow(seatUi, room.name, todayStatus())
        }
    }
}

// ══════ 此刻综合 ══════

/** 此刻被占、按课表第 [from] 节（0 起）起空、连空 [run] 节的教室；[lingering] 见 combinedLater 的说明。 */
private class UpcomingRoom(val room: LiveRoom, val from: Int, val run: Int, val lingering: Boolean)

/** 此刻综合的状态筛选。 */
private const val COMBINED_ALL = "全部" // l10n-ignore
private const val COMBINED_NOW = "此刻空闲" // l10n-ignore
private const val COMBINED_LATER = "稍后空闲" // l10n-ignore

/** 此刻综合里每栋楼的小标题：楼名，右边两枚计数（此刻空几间、稍后空几间），没有的那枚不画。 */
@Composable
private fun CombinedBuildingHeader(building: String, freeNow: Int, freeLater: Int) {
    val strings = CampusStrings.current
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconTile(Icons.Default.Apartment, DzhzTheme.colors.accent, size = 32.dp)
        Spacer(Modifier.width(9.dp))
        Text(
            building,
            style = DzhzTheme.type.small.strong,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (freeNow > 0) CountTag(strings.emptyRoomCombinedFreeNowTag(freeNow), DzhzTheme.colors.accent)
        if (freeLater > 0) {
            if (freeNow > 0) Spacer(Modifier.width(6.dp))
            CountTag(strings.emptyRoomCombinedFreeLaterTag(freeLater), IN_USE_COLOR)
        }
    }
}

@Composable
private fun CountTag(text: String, color: androidx.compose.ui.graphics.Color) = Tag(text, color = color)

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UpcomingRoomCard(
    upcoming: UpcomingRoom,
    schedule: RoomInfo?,
    currentPeriod: Int,
    seatUi: StudySeatUi,
    todayStatus: () -> List<Int>?,
) {
    val copy = rememberCopyText()
    val strings = CampusStrings.current
    val room = upcoming.room
    var expanded by rememberSaveable(room.name) { mutableStateOf(false) }
    val mine = seatUi.seat?.room == room.name
    val status = schedule?.status.orEmpty()
    val start = XjtuTime.getClassStartStr(upcoming.from + 1)
    // 标签只说最要紧的「几点起空」；此刻被谁占着放到下面一行
    val badge = strings.emptyRoomFreeAt(start)
    val badgeColor = IN_USE_COLOR
    val occupancy = when {
        upcoming.lingering -> strings.emptyRoomOccupancyLingering
        room.isInClass -> strings.emptyRoomFilterInClass
        room.isInUse -> strings.emptyRoomOccupancyInUse(room.people)
        else -> strings.emptyRoomOccupancyBusy
    }
    val seats = room.seats.takeIf { it > 0 } ?: schedule?.size ?: 0
    SolidCard(Modifier.fillMaxWidth().animateContentSize(), onClick = { expanded = !expanded }, onLongPress = { copy(room.name) }) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(room.name, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        listOfNotNull(
                            strings.emptyRoomSeatsOnly(seats).takeIf { seats > 0 },
                            occupancy,
                            strings.emptyRoomConsecutiveFree(upcoming.run),
                        ).joinToString(" · "),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Tag(badge, color = badgeColor)
            }
            if (status.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                io.github.dzhz.ui.media.SegmentStripe(
                    lit = status.map { it == 0 },
                    color = DzhzTheme.colors.accent,
                    currentIndex = currentPeriod,
                    offColor = DzhzTheme.colors.outline.copy(alpha = 0.14f),
                    height = 5.dp,
                    breaks = slotBreaks(status.size),
                )
            }
            // 平台说正在上课的坐不了
            if (mine || (expanded && !room.isInClass)) SeatRow(seatUi, room.name, todayStatus())
        }
    }
}

// ══════ 加载失败 / 空结果 ══════

/** 空教室页里所有报错的文案。 */
internal fun rawError(e: Throwable): String = com.xjtu.toolbox.error.FriendlyError.of(e, CampusStrings.current.actionQuery)

/** 筛选把结果筛没了时的「查看全部」；没在筛选就不画。 */
private fun showAll(filtering: Boolean, reset: () -> Unit): (@Composable () -> Unit)? =
    if (filtering) { { TextLink(text = CampusStrings.current.emptyRoomShowAll, onClick = reset) } } else null

private fun liveFilterLabel(filter: String, strings: CampusStringsTable, common: com.xjtu.toolbox.ui.l10n.CommonStringsTable): String = when (filter) {
    "空闲" -> strings.emptyRoomFilterFree // l10n-ignore
    "其它使用" -> strings.emptyRoomFilterInUse // l10n-ignore
    "上课中" -> strings.emptyRoomFilterInClass // l10n-ignore
    else -> common.all
}

private fun smartFilterLabel(filter: String, strings: CampusStringsTable, common: com.xjtu.toolbox.ui.l10n.CommonStringsTable): String = when (filter) {
    "现在空闲" -> strings.emptyRoomSmartFreeNow // l10n-ignore
    "刚解放" -> strings.emptyRoomSmartJustFreed // l10n-ignore
    "大教室" -> strings.emptyRoomSmartLarge // l10n-ignore
    else -> common.all
}

private fun roomTypeLabel(type: String, strings: CampusStringsTable, common: com.xjtu.toolbox.ui.l10n.CommonStringsTable): String = when (type) {
    "大教室" -> strings.emptyRoomTypeLarge // l10n-ignore
    "中小教室" -> strings.emptyRoomTypeSmallMedium // l10n-ignore
    else -> common.all
}

private fun combinedFilterLabel(filter: String, strings: CampusStringsTable, common: com.xjtu.toolbox.ui.l10n.CommonStringsTable): String = when (filter) {
    COMBINED_NOW -> strings.emptyRoomCombinedNow
    COMBINED_LATER -> strings.emptyRoomCombinedLater
    else -> common.all
}

private fun campusShortName(campus: String, strings: CampusStringsTable): String = when (campus) {
    "兴庆校区" -> strings.campusXingqingShort // l10n-ignore
    "雁塔校区" -> strings.campusYantaShort // l10n-ignore
    "创新港校区" -> strings.campusIharbourShort // l10n-ignore
    "曲江校区" -> strings.campusQujiangShort // l10n-ignore
    else -> campus.removeSuffix("校区") // l10n-ignore
}
