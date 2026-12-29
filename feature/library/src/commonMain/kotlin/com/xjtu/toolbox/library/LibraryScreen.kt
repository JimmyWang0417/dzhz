package com.xjtu.toolbox.library

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.SeatState
import io.github.dzhz.ui.controls.SeatCell
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.LoadingArc
import com.xjtu.toolbox.platform.showFailure
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.glass.GlassIconMenu
import io.github.dzhz.ui.glass.GlassToolbarActionButton
import io.github.dzhz.ui.glass.ReportScrollPosition
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.glass.PageScaffold


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import io.github.dzhz.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.error.FriendlyError
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.feedback.overScrollVertical

import io.github.dzhz.ui.platform.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.feedback.LoadingState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.library.l10n.LibraryStringsTable
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import androidx.lifecycle.viewmodel.compose.viewModel

private const val SCOPE_AVAILABLE = "available"
private const val SCOPE_FAVORITE = "favorite"
private const val SCOPE_ALL = "all"

private fun viewModeLabel(mode: String, strings: LibraryStringsTable): String = when (mode) {
    VIEW_PLAN -> strings.viewPlan
    else -> strings.viewList
}

/** 图书馆座位主页面：校区→ 楼层→ 区域→ 座位（列表 / 平面图），外加预约、换座与「我的预约」上的那几个动作。 */
@Composable
fun LibraryScreen(
    /** 本端的取数 + 落盘 + 写操作（Android = `AppLibrarySource`，Web = [com.xjtu.toolbox.core.net.CampusLibraryApi]）。 */
    source: LibrarySource,
    onBack: () -> Unit,
    /**
     * 拿到一份新的「我的预约」就往外发（`:app` = `LibraryStatus.publish`：后台提醒 + 首页信号 + 收纳待办）。
     * 第二个参数 = 这张是**在座位前扫码**约上的（人已在馆，只是还没签到），宿主用来判断要不要开自动勿扰。
     */
    onBookingChanged: ((MyBookingInfo?, bookedAtDesk: Boolean) -> Unit)? = null,
    /** 「重新认证」这一枪（`:app` = 读 App 的凭据 + `site.ensureLogin(force = true, userInitiated = true)`）。 */
    reAuthenticate: (suspend () -> Unit)? = null,
    /** 「首次使用提示」还没读过吗。 */
    showFirstUseHint: Boolean = false,
    onFirstUseHintRead: () -> Unit = {},
    /** 顶栏「扫一扫」：宿主打开扫码层，扫到座位码时调传进去的回调。`null` = 这一端扫不了码。 */
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)? = null,
    /** 宿主持久化的倒计时锚点初值（跨进出页面 / 首页 / 通知栏共用）。 */
    initialTimer: LibraryBookingTimer? = null,
    /** 本 App 操作或刷新导致倒计时锚点变化时回调宿主落盘与同步通知。 */
    onTimerChanged: ((LibraryBookingTimer?) -> Unit)? = null,
    demo: Boolean = false,
    onDeskBookingConfirmed: ((MyBookingInfo, confirmedAtMs: Long) -> Unit)? = null,
    seatRequests: LibraryFocus.Inbox? = null,
) {
    val strings = LibraryStrings.current
    val appAuthExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val seatPlanUi = remember { SeatPlanUiState() }
    // 换会话 = 换 source ⇒ 换 ViewModel。
    val vm: LibraryViewModel = viewModel(key = "library-${source.hashCode()}") {
        LibraryViewModel(source, demo, initialTimer = initialTimer, onTimerChanged = onTimerChanged)
    }
    com.xjtu.toolbox.ui.components.ReportToPidai(strings.pidaiTitle, hint = strings.pidaiHint) {
        val pidaiStrings = LibraryStrings.current
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter(pidaiStrings.pidaiFilterCampus, vm.campus.localizedName(pidaiStrings))
            filter(pidaiStrings.pidaiFilterArea, vm.selectedAreaCode)
            vm.myBooking?.let { note(pidaiStrings.pidaiNoteBooking(it.area.orEmpty(), it.seatId.orEmpty(), it.statusText.orEmpty())) }
            section(pidaiStrings.pidaiSectionAreaFree, vm.areaStatsMap.entries.filter { it.value.isOpen }.toList(), max = 40) { (area, st) ->
                pidaiStrings.pidaiAreaFreeItem(area, st.label)
            }
            if (vm.selectedAreaCode.isNotEmpty() && vm.seats.isNotEmpty()) {
                section(pidaiStrings.pidaiSectionFreeSeats, vm.seats.filter { it.available }, max = 40) { it.seatId }
            }
        }
    }
    LaunchedEffect(vm) {
        vm.events.collect { appAuthExpiry.onAuthExpired(AppRoute.Library, onBack) }
    }

    LaunchedEffect(vm.bookingResult) {
        val result = vm.bookingResult ?: return@LaunchedEffect
        if (result.success) showBriefMessage(result.message) else showFailure(result.message)
        vm.bookingResult = null
    }

    // 预约状态一变就往外发（提醒、首页信号、收纳）：预约 / 换座 / 中途离开 / 签到最后都会刷新 myBooking，盯结果比盯动作少漏。
    // 第三个参数是「这张是在座位前扫码约上的」——宿主据此决定算不算人已在馆（自动勿扰）。
    LaunchedEffect(vm.myBookingKnown, vm.myBooking?.actionUrls?.keys, vm.myBooking?.seatId, vm.myBooking?.statusText, vm.bookedAtDesk) {
        if (vm.myBookingKnown) onBookingChanged?.invoke(vm.myBooking, vm.bookedAtDesk)
    }
    // 底栏上的图书馆页不重建 ViewModel：首页推荐等别处放进信箱的定位在这里接
    val page = io.github.dzhz.ui.page.LocalPageVisible.current
    if (page.value && vm.bootstrapped) {
        LaunchedEffect(vm, seatRequests, page) {
            vm.takeFocus()
            seatRequests?.let { vm.observeSeats(it) { page.value } }
        }
    }
    LaunchedEffect(vm.myBookingKnown, vm.myBooking, vm.campus) { vm.refreshLastSeat() }

    val seatScope = rememberSaveable { mutableStateOf(SCOPE_AVAILABLE) }
    val deskConfirmation = rememberUpdatedState(onDeskBookingConfirmed)
    val s = remember(vm) {
        LibraryPageState(vm, source, seatPlanUi, seatScope, scope, showFirstUseHint) { booking, at ->
            deskConfirmation.value?.invoke(booking, at)
        }
    }
    // 换区域：选中清空，朝向回到自动
    LaunchedEffect(vm.selectedAreaCode) {
        seatPlanUi.selected.value = null
        seatPlanUi.manualTurns.value = null
    }

    // ══════ UI ══════
    // 顶栏钉在收起态（不传折叠行为）：地图要的是高度，大标题只会把它往下挤
    PageScaffold(
        title = strings.screenTitle(s.campus.localizedName(strings)),
        onBack = onBack,
        actions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LibraryToolbarActions(s, onScan)
            }
        },
    ) { page ->
        LibraryPageContent(
            s = s,
            topPadding = page.top,
            onFirstUseHintRead = onFirstUseHintRead,
            reAuthenticate = reAuthenticate,
        )
    }
}

/** 页面各块 UI 共用的本地状态，以及由 ViewModel 派生出来的量。 */
@Stable
private class LibraryPageState(
    val vm: LibraryViewModel,
    val source: LibrarySource,
    val seatPlanUi: SeatPlanUiState,
    seatScopeState: MutableState<String>,
    val scope: kotlinx.coroutines.CoroutineScope,
    showFirstUseHint: Boolean,
    val onDeskBookingConfirmed: (MyBookingInfo, Long) -> Unit,
) {
    // ── 首次使用提示 ──
    //
    // 本地再记一份「读过了」：传进来的 showFirstUseHint 是组合那一刻的快照（宿主那份存储不是 State，
    // 用户点掉后它不会自己变），所以「切走了再切回来要不要再弹」以本地这份为准。
    var showHint by mutableStateOf(showFirstUseHint)
    // 下面的属性初始化要读它，必须先声明
    private val prefs = com.xjtu.toolbox.platform.keyValueStore("library_favorites")
    var seatScope by seatScopeState
    var confirmDialog by mutableStateOf<ConfirmAction?>(null)
    var menuOpen by mutableStateOf(false)
    /** 下拉指示器只跟随真实的下拉手势，见 [LibraryPageContent]。 */
    var pullRefreshing by mutableStateOf(false)
    /** 「切换区域」弹窗。 */
    var areaSheetOpen by mutableStateOf(false)
    /** 「我的图书馆」弹窗。 */
    var habitsOpen by mutableStateOf(false)
    /** 弹窗里看整层图还是看列表：记住上次的选择。 */
    var floorPlanInSheet by mutableStateOf(prefs.getBoolean(KEY_FLOOR_PLAN_IN_SHEET, false))
        private set

    fun toggleFloorPlanInSheet() {
        floorPlanInSheet = !floorPlanInSheet
        prefs.putBoolean(KEY_FLOOR_PLAN_IN_SHEET, floorPlanInSheet)
    }

    /** 当前选中的座位（平面图和列表共用一份，换区域清空）。 */
    var selectedSeat: String?
        get() = seatPlanUi.selected.value
        set(value) { seatPlanUi.selected.value = value }

    val campus get() = vm.campus
    val selectedArea get() = vm.floorAreas[vm.selectedAreaCode] ?: source.areaNameOf(vm.selectedAreaCode)

    // 只滤掉明确关闭（有统计且 total=0）的区域；统计没到或学校没给的照常列出
    val areaCodes by derivedStateOf {
        vm.floorAreas.keys.filter { code -> vm.areaStatsMap[code]?.isOpen != false }
    }

    // 平面图模式的座位状态来自平面图数据，不再另查一份座位列表。
    // hasSeatPlan=false 的端（Web）连这一档都不存在 —— ViewModel 也不会把 viewMode 切过去，
    // 这里再兜一层：拿不到布局/底图的端永远走列表。
    val planMode get() = vm.viewMode == VIEW_PLAN && source.hasSeatPlan
    private val planSeats get() = vm.planLayout?.seats.orEmpty()
    val availableCount get() = if (planMode) planSeats.count { it.available } else vm.seats.count { it.available }
    val totalCount get() = if (planMode) planSeats.size else vm.seats.size
    val freeText get() = if (totalCount > 0) LibraryStrings.current.freeCountSummary(availableCount, totalCount) else null

    // 收藏的排在最前面
    val visibleSeats by derivedStateOf {
        val favorites = vm.favorites
        when (seatScope) {
            SCOPE_FAVORITE -> vm.seats.filter { it.seatId in favorites }
            SCOPE_ALL -> vm.seats
            else -> vm.seats.filter { it.available }
        }.sortedByDescending { it.seatId in favorites }
    }

    // 整层图上能点区域时，就不再给一排区域标签；整层图拿不到才退回标签
    val floorAreasOnPlan by derivedStateOf {
        vm.floorPlan?.let { (fl, fi) ->
            fl.copy(seats = fl.seats.filter { it.seatId in areaCodes }).takeIf { it.seats.isNotEmpty() }?.let { it to fi }
        }
    }

    val isExpiredBooking get() = vm.myBooking?.statusText in INACTIVE_BOOKING_STATUSES
    val hasActiveBooking get() = vm.myBooking != null && !isExpiredBooking

    /** 已有的有效预约在别的校区：不能直接换座，只能先取消。 */
    val bookingIsForeign get() = hasActiveBooking && source.isForeignArea(vm.myBooking?.area)

    /** 仅当有效预约属于当前校区与当前区域时返回座号，防止跨区 / 跨校区同名座号误高亮。 */
    val mySeatId: String? by derivedStateOf {
        val b = vm.myBooking?.takeIf { hasActiveBooking } ?: return@derivedStateOf null
        val seatId = b.seatId?.takeIf { it.isNotBlank() } ?: return@derivedStateOf null
        if (bookingIsForeign) return@derivedStateOf null
        val areaName = b.area?.takeIf { it.isNotBlank() } ?: return@derivedStateOf null
        val matchesArea = areaName == vm.floorAreas[vm.selectedAreaCode] ||
            areaName == source.areaNameOf(vm.selectedAreaCode)
        if (matchesArea) seatId else null
    }

    /** 刷新座位状态和我的预约（下拉刷新、图上的刷新钮、横屏侧栏都走这里）。 */
    fun refreshAll() {
        vm.reload()
        vm.refreshMyBooking()
        vm.bookingResult = null
    }

    /**
     * 点了「预约 / 换座」：先弹确认摘要（校区 · 楼层 · 区域 · 座号，有预约时写明会退掉哪个），确认了才发请求。
     * 跨校区的预约不能直接换，改问要不要先取消。
     * [areaOverride]：扫码时二维码上的区域码，页面选中的区域可能还没加载到那个区。
     */
    fun requestBook(seatId: String, areaOverride: String? = null, atDesk: Boolean = false) {
        if (bookingIsForeign) {
            val strings = LibraryStrings.current
            val booking = vm.myBooking
            // 取消后 30 分钟内不能再约：取消了也约不上这边，得说在前面，免得白白丢掉原预约。
            // 取消之后能不能约，以学校接口的回答为准（本端不算倒计时）。
            val cancel = vm.myBooking?.actionUrls?.entries?.firstOrNull { "取消" in it.key } // l10n-ignore
            confirmDialog = ConfirmAction(
                text = strings.foreignBookingWarning(booking?.area.orEmpty(), booking?.seatId.orEmpty()),
                confirmLabel = strings.cancelOriginalBooking,
                destructive = true,
            ) {
                if (cancel != null) vm.executeAction(cancel.key, cancel.value)
                else vm.bookingResult = BookResult(false, LibraryStrings.current.cancelEntryMissing)
            }
            return
        }
        vm.seatConfirm = SeatConfirm(seatId, areaOverride ?: vm.selectedAreaCode, atDesk)
    }

    /** 确认框点了「确认」：有有效预约就换座，否则新约；扫码约的记下人在座位前（见 [LibraryViewModel.bookAtDesk]）。 */
    fun commitBook(c: SeatConfirm) {
        vm.seatConfirm = null
        val area = c.areaCode.ifEmpty { null }
        when {
            hasActiveBooking -> vm.swap(c.seatId, area, atDesk = c.atDesk, onDeskConfirmed = onDeskBookingConfirmed)
            c.atDesk -> vm.bookAtDesk(c.seatId, area, onDeskBookingConfirmed)
            else -> vm.book(c.seatId, area)
        }
    }

    /** 有有效预约时确认框里的那句「将退掉 X，改约 Y」。 */
    fun swapNote(seatId: String, strings: LibraryStringsTable = LibraryStrings.current): String? {
        val booking = vm.myBooking?.takeIf { hasActiveBooking } ?: return null
        val old = booking.seatId ?: return null
        val area = booking.area
        return if (!area.isNullOrBlank()) strings.swapNoteWithArea(old, area, seatId) else strings.swapNote(old, seatId)
    }

    /** 预约操作（底部卡、横屏侧栏）：取消、离开、退座这类先弹二级确认。 */
    fun runBookingAction(label: String, url: String) {
        if (LibraryDockRules.isLeaving(label)) {
            val strings = LibraryStrings.current
            val booking = vm.myBooking
            val isCancel = LibraryDockRules.isCancelAction(label)
            val isLeave = "离开" in label && !isCancel // l10n-ignore
            val isUncheckedIn = booking?.statusText == "已预约" || // l10n-ignore
                (booking?.statusText != "使用中" && booking?.statusText != "暂离" && // l10n-ignore
                    booking?.actionUrls?.keys?.any { it == "入馆签到" || it == "签到" } == true) // l10n-ignore
            val text = when {
                isLeave -> {
                    val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                    val minutes = LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(nowMs))
                    val deadlineText = com.xjtu.toolbox.util.campusClockText(nowMs + minutes * 60_000L)
                    strings.confirmLeaveMessage(label, minutes, deadlineText)
                }
                isCancel && isUncheckedIn -> strings.confirmCancelCooldownMessage(label)
                else -> strings.confirmActionMessage(label)
            }
            confirmDialog = ConfirmAction(
                text = text,
                title = strings.confirmActionNamedTitle(label),
                confirmLabel = label,
                destructive = true,
                leaveLabel = if (isLeave) label else null,
            ) { vm.executeAction(label, url) }
        } else {
            vm.executeAction(label, url)
        }
    }

    /** 底部主按钮。 */
    fun onDockAction(action: DockAction) {
        when (action) {
            is DockAction.Book -> requestBook(action.seatId)
            is DockAction.Swap -> requestBook(action.seatId)
            is DockAction.Foreign -> requestBook(action.seatId)
            is DockAction.BookingActions, is DockAction.Hint, DockAction.None -> Unit
        }
    }

    /** 推荐里点的座位：同一区域直接选中（平面图聚焦、列表滚到），别的区域交给 ViewModel 切过去。 */
    fun suggest(areaCode: String, seatId: String) {
        if (areaCode == vm.selectedAreaCode) vm.pendingPick = LibraryFocus.Target(campus.id, areaCode, seatId, pick = true)
        else vm.pickSeat(areaCode, seatId)
    }

    /** 「我的图书馆」里点了常坐的座位：记录里只有区域名，对得上区域码就过去选中它（不预约）。 */
    fun goToSeat(areaName: String, seatId: String) {
        val strings = LibraryStrings.current
        val known = LibraryQrArea.entries.firstOrNull { it.areaLabel == areaName }
        val code = vm.floorAreas.entries.firstOrNull { it.value == areaName }?.key ?: known?.takeIf { it.campus == campus }?.code
        when {
            code != null -> suggest(code, seatId)
            known != null -> showBriefMessage(strings.seatInOtherCampus(known.campus.localizedName(strings)))
            else -> showBriefMessage(strings.areaNotFound(areaName))
        }
    }

    private companion object {
        const val KEY_FLOOR_PLAN_IN_SHEET = "area_picker_floor_plan"
    }
}

/** 二级确认：说明 + 确认键上写清楚要做什么，危险操作标红。 */
private class ConfirmAction(
    val text: String,
    val title: String? = null,
    val confirmLabel: String? = null,
    val destructive: Boolean = false,
    val leaveLabel: String? = null,
    val action: () -> Unit,
)

/** 顶栏的快捷工具区（扫一扫 + 校区 / 视图菜单）。 */
@Composable
private fun LibraryToolbarActions(
    s: LibraryPageState,
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)?,
) {
    val strings = LibraryStrings.current
    val vm = s.vm
    val source = s.source
    if (vm.campusSwitching) LoadingArc(size = 16.dp, strokeWidth = 2.dp)
    if (onScan != null && source.canBook) {
        io.github.dzhz.ui.glass.GlassToolbarActionButton(onClick = { onScan(vm::focusOn) }) {
            Icon(io.github.dzhz.ui.controls.ScanIcon, contentDescription = strings.scanSeatQrDesc)
        }
    }
    Box {
        io.github.dzhz.ui.glass.GlassIconMenu(
            expanded = s.menuOpen,
            onExpandedChange = { s.menuOpen = it },
            icon = { Icon(Icons.Default.MoreHoriz, contentDescription = strings.menuCampusAndViewDesc) },
        ) {
            if (source.canBook) {
                submenu(title = strings.menuCampus, summary = strings.campusWithSuffix(s.campus.localizedName(strings))) {
                    LibraryCampus.entries.forEach { c ->
                        option(strings.campusWithSuffix(c.localizedName(strings)), selected = s.campus == c, enabled = !vm.campusSwitching) {
                            vm.switchCampus(c)
                        }
                    }
                }
            }
            submenu(title = strings.menuView, summary = viewModeLabel(vm.viewMode, strings)) {
                listOf(VIEW_PLAN, VIEW_LIST)
                    .filter { it != VIEW_PLAN || source.hasSeatPlan }
                    .forEach { mode ->
                        option(viewModeLabel(mode, strings), selected = vm.viewMode == mode) { vm.changeViewMode(mode) }
                    }
            }
            if (source.keepsLog) option(strings.menuMyLibrary) { s.habitsOpen = true }
            // 有重绘标注的区域可以退回学校原图：低频的开关，收在菜单里，不占地图
            if (vm.viewMode == VIEW_PLAN && hasPlanMap(vm.selectedAreaCode)) {
                var redraw by s.seatPlanUi.redraw
                check(strings.menuShowOriginalPlan, checked = !redraw) { redraw = !redraw }
            }
        }
    }
}

/** 脚手架里的全部内容：扫码预约框、确认框、横屏工作台或竖屏主体，以及底部结果条。 */
@Composable
private fun LibraryPageContent(
    s: LibraryPageState,
    topPadding: androidx.compose.ui.unit.Dp,
    onFirstUseHintRead: () -> Unit,
    reAuthenticate: (suspend () -> Unit)?,
) {
    val vm = s.vm
    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    ScanSeatDialog(s, pageVisible.value)
    SeatConfirmDialog(s, pageVisible.value)
    ConfirmActionDialog(s, pageVisible.value)
    LibraryAreaSheet(s, pageVisible.value)
    LibraryHabitsSheet(
        show = pageVisible.value && s.habitsOpen,
        cards = { LibraryLog.readCards(com.xjtu.toolbox.account.AccountContext.activeAccountId) },
        onDismiss = { s.habitsOpen = false },
        onSeat = { area, seat -> s.habitsOpen = false; s.goToSeat(area, seat) },
    )

    // 下拉指示器只跟随真实的下拉手势：进入页面 / 切换区域等程序触发的加载
    // 由内容区的 LoadingState 呈现，避免页面自己"演"一次下拉刷新动画。
    LaunchedEffect(vm.isLoading, vm.planLoading, vm.isLoadingBooking) {
        if (!vm.isLoading && !vm.planLoading && !vm.isLoadingBooking) s.pullRefreshing = false
    }
    // 内容铺到顶栏下面，顶部留白放进列表；下拉指示器也从顶栏下面出来
    Box(Modifier.fillMaxSize()) {
        LibraryBody(s, topPadding, onFirstUseHintRead, reAuthenticate)
    }
}

/**
 * 扫桌面二维码进来的预约确认。校区定下来就弹，状态查到前「预约」也能点：
 * 真被占了服务端会拒，失败原因照常显示在页面上。
 * 只读端（canBook=false）不给这个框：它只有一个「预约」按钮，那按钮必失败。
 */
@Composable
private fun ScanSeatDialog(s: LibraryPageState, pageVisible: Boolean) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val vm = s.vm
    val ss = vm.scanSeat
    BackHandler(enabled = pageVisible && ss != null) { vm.scanSeat = null }
    RoundDialog(
        ss?.takeIf { s.source.canBook },
        onDismissRequest = { vm.scanSeat = null },
        title = { if (s.hasActiveBooking) strings.titleConfirmSwap else strings.titleConfirmBook },
        summary = { vm.confirmSummary(SeatConfirm(it.qr.seat, it.qr.areaCode, atDesk = true), strings) },
    ) { shown ->
        val status = shown.status
        val blocked = status is LibrarySeatStatus.NotFound ||
            (status is LibrarySeatStatus.Known && !status.isFree)
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = when {
                    shown.checking -> strings.checkingSeatStatus
                    status is LibrarySeatStatus.Known && status.isFree -> status.statusText
                    status is LibrarySeatStatus.Known -> strings.seatTakenChooseOther(status.statusText)
                    status is LibrarySeatStatus.NotFound -> strings.qrSeatNotFound
                    else -> strings.seatStatusUnknownCanBook
                },
                style = DzhzTheme.type.small,
                color = when {
                    blocked -> DzhzTheme.colors.danger
                    status is LibrarySeatStatus.Known -> DzhzTheme.colors.accent
                    else -> DzhzTheme.colors.muted
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            val confirm = SeatConfirm(shown.qr.seat, shown.qr.areaCode, atDesk = true)
            s.swapNote(confirm.seatId, strings)?.let { SwapNoteText(it) }
            Spacer(Modifier.height(8.dp))
            DialogButtons(
                if (s.hasActiveBooking) strings.actionSwap else strings.actionBook,
                confirmScan@{
                        if (vm.scanSeat == null) return@confirmScan
                        vm.scanSeat = null
                        // 这个框本身就是确认摘要，不再弹第二个；跨校区的预约 requestBook 会改问要不要先取消
                        if (s.hasActiveBooking && s.source.isForeignArea(vm.myBooking?.area)) {
                            s.requestBook(confirm.seatId, confirm.areaCode, atDesk = true)
                        } else s.commitBook(confirm)
                    },
                cancel = common.cancel,
                onCancel = { vm.scanSeat = null },
                enabled = !blocked && !shown.checking && !vm.isBooking && !vm.campusSwitching,
            )
        }
    }
}

/** 「将退掉 X，改约 Y」：换座会退掉原来的座，写在确认框里最显眼的地方。 */
@Composable
private fun SwapNoteText(note: String) {
    Text(
        note,
        style = DzhzTheme.type.small,
        fontWeight = FontWeight.Medium,
        color = DzhzTheme.colors.danger,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 约座确认：一行摘要（校区 · 楼层 · 区域 · 座号），换座时写明会退掉哪个。
 * 座位在当前数据里核对上之前「确认」不能点；核对发现已被占就直说，免得白跑一趟请求。
 */
@Composable
private fun SeatConfirmDialog(s: LibraryPageState, pageVisible: Boolean) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val vm = s.vm
    val c = vm.seatConfirm
    BackHandler(enabled = pageVisible && c != null) { vm.seatConfirm = null }
    RoundDialog(
        c,
        onDismissRequest = { vm.seatConfirm = null },
        title = { if (s.hasActiveBooking) strings.titleConfirmSwap else strings.titleConfirmBook },
        summary = { vm.confirmSummary(it, strings) },
    ) { shown ->
        val state = vm.confirmState(shown)
        Column(Modifier.fillMaxWidth()) {
            s.swapNote(shown.seatId, strings)?.let { SwapNoteText(it) }
            Text(
                when (state) {
                    ConfirmState.Checking -> strings.confirmChecking
                    ConfirmState.Taken -> strings.confirmTaken
                    ConfirmState.Ready -> strings.confirmReady
                    ConfirmState.Unverified -> strings.confirmUnverified
                },
                style = DzhzTheme.type.note,
                color = if (state == ConfirmState.Taken) DzhzTheme.colors.danger else DzhzTheme.colors.muted,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 16.dp),
            )
            DialogButtons(
                if (s.hasActiveBooking) strings.actionSwap else strings.actionBook,
                { if (vm.seatConfirm != null) s.commitBook(shown) },
                cancel = common.cancel,
                onCancel = { vm.seatConfirm = null },
                enabled = state == ConfirmState.Ready || state == ConfirmState.Unverified,
            )
        }
    }
}

@Composable
private fun ConfirmActionDialog(s: LibraryPageState, pageVisible: Boolean) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val cd = s.confirmDialog
    BackHandler(enabled = pageVisible && cd != null) { s.confirmDialog = null }
    val leaveLabel = cd?.leaveLabel
    var nowMs by remember(cd) { mutableStateOf(kotlin.time.Clock.System.now().toEpochMilliseconds()) }
    var shownLeaveMinutes by remember(cd) {
        mutableStateOf(
            if (leaveLabel != null) LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(nowMs)) else null,
        )
    }
    var reconfirmNotice by remember(cd) { mutableStateOf(false) }
    LaunchedEffect(cd, leaveLabel) {
        if (cd == null || leaveLabel == null) return@LaunchedEffect
        while (true) {
            kotlinx.coroutines.delay(5_000L)
            val tick = kotlin.time.Clock.System.now().toEpochMilliseconds()
            val nextMinutes = LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(tick))
            nowMs = tick
            if (shownLeaveMinutes != nextMinutes) {
                shownLeaveMinutes = nextMinutes
                reconfirmNotice = true
            }
        }
    }
    fun summaryOf(dialog: ConfirmAction): String {
        val minutes = shownLeaveMinutes
        val label = dialog.leaveLabel
        if (label == null || minutes == null) return dialog.text
        val deadlineText = com.xjtu.toolbox.util.campusClockText(nowMs + minutes * 60_000L)
        val note = if (reconfirmNotice) strings.confirmLeaveWindowUpdated else ""
        return strings.confirmLeaveMessage(label, minutes, deadlineText) + note
    }
    RoundDialog(cd?.let { it to summaryOf(it) }, onDismissRequest = { s.confirmDialog = null }, title = { it.first.title ?: strings.confirmActionTitle }, summary = { it.second }) { (shown, _) ->
        DialogButtons(
            shown.confirmLabel ?: common.confirm,
            {
                val current = cd ?: return@DialogButtons
                if (current.leaveLabel != null) {
                    val submitMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                    val submitMinutes = LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(submitMs))
                    if (submitMinutes != shownLeaveMinutes) {
                        nowMs = submitMs
                        shownLeaveMinutes = submitMinutes
                        reconfirmNotice = true
                        return@DialogButtons
                    }
                }
                val act = current.action
                s.confirmDialog = null
                act.invoke()
            },
            cancel = common.cancel,
            onCancel = { s.confirmDialog = null },
            danger = shown.destructive,
        )
    }
}

/**
 * 页面主体：顶上只有首次使用提示（读过就没了），下面是内容。
 * 平面图模式下内容就是地图，铺满剩下的地方；列表模式是可下拉刷新的座位网格。
 * 两种模式都配同一张卡加一颗主按钮（[PageDock]），楼层、区域、我的预约都在那里：
 * 窄屏浮在底部，宽屏（平板横放、桌面）放在右侧一栏，地图和座位不被盖住。
 */
@Composable
private fun LibraryBody(
    s: LibraryPageState,
    topPadding: androidx.compose.ui.unit.Dp,
    onFirstUseHintRead: () -> Unit,
    reAuthenticate: (suspend () -> Unit)?,
) {
    val vm = s.vm
    Column(Modifier.fillMaxSize().padding(top = topPadding)) {
        LibraryFirstUseHint(s, onFirstUseHintRead)
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            // 右侧一栏放得下、且留给内容的宽度不比手机窄时才分栏
            val aside = maxWidth >= DOCK_ASIDE_WIDTH + 480.dp
            when {
                vm.errorMessage != null -> DockedContent(s, aside) { LibraryErrorBlock(s, reAuthenticate) }
                s.planMode -> LibraryPlanArea(s, aside)
                else -> LibraryListArea(s, aside)
            }
        }
    }
}

/** 列表、出错这些不归平面图管的内容：宽屏卡在右侧一栏，窄屏浮在底部（[content] 拿到要垫出的底部高度）。 */
@Composable
private fun DockedContent(s: LibraryPageState, aside: Boolean, content: @Composable (bottomInset: androidx.compose.ui.unit.Dp) -> Unit) {
    if (aside) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxHeight()) { content(0.dp) }
            Box(Modifier.width(DOCK_ASIDE_WIDTH).fillMaxHeight().then(dockInsets())) { PageDock(s, plan = null) }
        }
        return
    }
    val density = LocalDensity.current
    var dockHeight by remember { mutableStateOf(0.dp) }
    Box(Modifier.fillMaxSize()) {
        content(dockHeight)
        PageDock(
            s,
            plan = null,
            modifier = Modifier.align(Alignment.BottomCenter).then(dockInsets())
                .onSizeChanged { dockHeight = with(density) { it.height.toDp() } },
        )
    }
}

/** 底部卡让出悬浮底栏和导航条。 */
@Composable
private fun dockInsets(): Modifier = Modifier.tabContentBottomPadding().navigationBarsPadding()

/** 平面图模式的内容区：地图铺满，推荐 / 扫码点过来的座位在这里选中并聚焦。 */
@Composable
private fun LibraryPlanArea(s: LibraryPageState, aside: Boolean) {
    val vm = s.vm
    val pick = vm.pendingPick
    LaunchedEffect(pick, vm.selectedAreaCode, vm.planLayout) {
        val seatId = pick?.seatId ?: return@LaunchedEffect
        if (vm.selectedAreaCode != pick.areaCode) return@LaunchedEffect
        if (vm.planLayout?.seats?.none { it.seatId == seatId } != false) return@LaunchedEffect
        // 交给平面图按画出来的位置聚焦（重绘图压过排布，不能拿学校原始坐标）
        s.seatPlanUi.focusRequest.value = seatId
        vm.pendingPick = null
    }
    SeatPlanPanel(
        layout = vm.planLayout,
        images = vm.planImages,
        selectedArea = vm.selectedAreaCode,
        loading = vm.planLoading || vm.isLoading,
        error = vm.planError,
        onRetry = { vm.loadPlan(vm.selectedAreaCode, force = true) },
        onShowList = { vm.changeViewMode(VIEW_LIST) },
        favorites = vm.favorites,
        onToggleFavorite = vm::toggleFavorite,
        onRefresh = s::refreshAll,
        state = s.seatPlanUi,
        barModifier = dockInsets(),
        dockAside = aside,
        statusFresh = vm.planStatusFresh,
        statusVersion = vm.statusVersion,
        mySeatId = s.mySeatId,
        dock = { ctx -> PageDock(s, plan = ctx) },
        modifier = Modifier.fillMaxSize(),
    )
}

/** 列表模式的内容区：下拉刷新 + 座位网格（第一行「可用 / 收藏 / 全部」），点空座选中，底部同一张卡。 */
@Composable
private fun LibraryListArea(s: LibraryPageState, aside: Boolean) {
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val vm = s.vm
    DockedContent(s, aside) { dockHeight ->
        DropRefresh(
            refreshing = s.pullRefreshing,
            onRefresh = {
                s.pullRefreshing = true
                s.refreshAll()
            },
            topPadding = 0.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            io.github.dzhz.ui.glass.ReportScrollPosition(gridState)
            val hasScopes = vm.seats.isNotEmpty()
            LibraryListPickEffect(s, gridState, header = if (hasScopes) 1 else 0)
            LazyVerticalGrid(
                state = gridState,
                columns = GridCells.Adaptive(minSize = 56.dp),
                // 底部让出那张卡：最后一排座位能滚到卡上面
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = dockHeight + 16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.fillMaxSize().overScrollVertical(),
            ) {
                if (hasScopes) fullSpan("scopes") {
                    val scopes = listOf(
                        Triple(SCOPE_AVAILABLE, strings.scopeAvailable, s.availableCount),
                        Triple(SCOPE_FAVORITE, strings.scopeFavorite, vm.seats.count { it.seatId in vm.favorites }),
                        Triple(SCOPE_ALL, common.all, s.totalCount),
                    )
                    AppSegmentedTabs(
                        tabs = scopes.map { (_, label, count) -> "$label $count" },
                        selectedTabIndex = scopes.indexOfFirst { it.first == s.seatScope }.coerceAtLeast(0),
                        onTabSelected = { s.seatScope = scopes[it].first },
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                }
                when {
                    vm.isLoading && vm.seats.isEmpty() -> fullSpan("loading") {
                        LoadingState(message = strings.loadingSeats, modifier = Modifier.heightIn(min = 280.dp))
                    }
                    vm.seats.isEmpty() -> fullSpan("empty") {
                        EmptyState(title = strings.emptySeats)
                    }
                    // 切「可用 / 收藏 / 全部」：留下的座位挪到新位置，新出现的淡入、消失的淡出
                    else -> items(s.visibleSeats, key = { it.seatId }) { seat ->
                        Box(Modifier.animateItem()) {
                        SeatCell(
                            seat.seatId,
                            when {
                                seat.seatId != s.mySeatId -> if (seat.available) SeatState.Free else SeatState.Taken
                                vm.myBooking?.statusText == "暂离" -> SeatState.Away // l10n-ignore
                                vm.myBooking?.statusText == "已预约" -> SeatState.Booked // l10n-ignore
                                else -> SeatState.Mine
                            },
                            onClick = {
                                if (seat.available) s.selectedSeat = if (s.selectedSeat == seat.seatId) null else seat.seatId
                            },
                            selected = seat.seatId == s.selectedSeat, favorite = seat.seatId in vm.favorites, enabled = !vm.isBooking,
                            onLongClick = { vm.toggleFavorite(seat.seatId) },
                        )
                        }
                    }
                }
            }
        }
    }
    // 下拉指示器只跟随真实的下拉手势；程序触发的加载由内容区自己呈现
    LaunchedEffect(vm.isLoading, vm.isLoadingBooking) {
        if (!vm.isLoading && !vm.isLoadingBooking) s.pullRefreshing = false
    }
}

/** 推荐 / 扫码点过来的座位：区域加载出来后在列表里选中并滚到，预约仍要用户自己按。 */
@Composable
private fun LibraryListPickEffect(
    s: LibraryPageState,
    gridState: androidx.compose.foundation.lazy.grid.LazyGridState,
    header: Int,
) {
    val vm = s.vm
    val seats = vm.seats
    val pick = vm.pendingPick
    LaunchedEffect(pick, vm.selectedAreaCode, seats) {
        val seatId = pick?.seatId ?: return@LaunchedEffect
        if (vm.selectedAreaCode != pick.areaCode || seats.none { it.seatId == seatId }) return@LaunchedEffect
        val favorites = vm.favorites
        val list = if (s.visibleSeats.any { it.seatId == seatId }) s.visibleSeats
        else { s.seatScope = SCOPE_ALL; seats.sortedByDescending { it.seatId in favorites } }
        s.selectedSeat = seatId
        gridState.animateScrollToItem(header + list.indexOfFirst { it.seatId == seatId })
        vm.pendingPick = null
    }
}

/**
 * 页面底部那张卡（见 [LibraryDock]）的数据都在这里取：我的预约、当前位置、选中的座位或推荐、主按钮。
 * [plan] 是平面图给的上下文（座位、设施、舒适度、选中并聚焦）；列表模式为 null。
 */
@Composable
private fun PageDock(s: LibraryPageState, plan: PlanDockContext?, modifier: Modifier = Modifier) {
    val strings = LibraryStrings.current
    val vm = s.vm
    val source = s.source
    val booking = vm.myBooking
    val favorites = vm.favorites
    val selectedId = s.selectedSeat
    val selected: DockSeat? = when {
        selectedId == null -> null
        plan != null && !plan.fresh -> plan.selected?.let { DockSeat(it.seatId, strings.updatingStatus, available = false, favorite = it.seatId in favorites) }
        plan != null -> plan.selected?.let { seat ->
            val detail = listOfNotNull(
                planStatusLabel(seat.status, strings),
                strings.hasSocket.takeIf { plan.hasSocket(seat) },
                plan.comfort[seat.seatId]?.localizedLabel(strings)?.takeIf { seat.available },
            ).joinToString(" · ")
            DockSeat(seat.seatId, detail, seat.available, seat.seatId in favorites)
        }
        else -> vm.seats.firstOrNull { it.seatId == selectedId }?.let { seat ->
            DockSeat(seat.seatId, if (seat.available) strings.listSeatFree else strings.listSeatUnavailable, seat.available, seat.seatId in favorites)
        }
    }
    val suggestions = rememberDockSuggestions(s, plan)
    val area = s.selectedArea.takeIf { it.isNotBlank() }
    LibraryDock(
        booking = booking,
        bookingActive = s.hasActiveBooking,
        bookingTimer = vm.bookingTimer,
        bookingFailed = !vm.myBookingKnown && vm.myBookingFailed,
        bookingLoading = vm.isLoadingBooking,
        onRetryBooking = vm::refreshMyBooking,
        location = listOfNotNull(s.campus.localizedFloorLabel(vm.selectedFloorCode, strings), area ?: strings.pickAreaPlaceholder).joinToString(" · "),
        freeText = s.freeText,
        onSwitchArea = { s.areaSheetOpen = true },
        selected = selected,
        onClearSelected = { s.selectedSeat = null },
        onToggleFavorite = vm::toggleFavorite,
        suggestions = suggestions,
        action = LibraryDockRules.action(
            selectedFree = selected?.takeIf { it.available }?.seatId,
            booking = booking,
            active = s.hasActiveBooking,
            foreign = s.bookingIsForeign,
            canBook = source.canBook,
            planMode = plan != null,
            strings = strings,
        ),
        busy = vm.isBooking,
        onAction = s::onDockAction,
        onBookingAction = s::runBookingAction,
        modifier = modifier,
    )
}

/**
 * 「推荐」后面那几个胶囊，每个都落到一个具体的空座：最好坐的、有插座的（只有重绘图知道）、收藏的、上次坐的。
 * 拿不到依据的就不给，不编。
 */
@Composable
private fun rememberDockSuggestions(s: LibraryPageState, plan: PlanDockContext?): List<DockSuggestion> {
    val strings = LibraryStrings.current
    val vm = s.vm
    val here = vm.selectedAreaCode
    val favorites = vm.favorites
    val pick: (String) -> Unit = { seatId -> plan?.pick?.invoke(seatId) ?: s.suggest(here, seatId) }
    // 状态还没回来：缓存里的旧状态不拿来推荐
    if (plan != null && !plan.fresh) return emptyList()
    val mine = vm.myBooking?.seatId
    return buildList {
        if (plan != null) {
            // 自己已约的那个座不再推荐
            val free = plan.seats.filter { it.available && it.seatId != mine }
            val best = SeatComfort.best(free, plan.comfort, 1).firstOrNull()
            best?.let { seat -> add(DockSuggestion(strings.suggestionBest(seat.seatId), seat.seatId) { pick(seat.seatId) }) }
            free.filter { plan.hasSocket(it) && it.seatId != best?.seatId }
                .maxByOrNull { plan.comfort[it.seatId]?.score ?: 0f }
                ?.let { seat -> add(DockSuggestion(strings.suggestionSocket(seat.seatId), seat.seatId) { pick(seat.seatId) }) }
        }
        // 这个区域的收藏全列：空的在前；被占的也列（灰），点了照样定位过去看看
        val hereSeats = plan?.seats ?: vm.seats.map { PlanSeat(it.seatId, status = if (it.available) PlanSeat.FREE else PlanSeat.INSIDE) }
        hereSeats.filter { it.seatId in favorites && it.seatId != mine }
            .sortedBy { if (it.available) 0 else 1 }
            .forEach { seat -> add(DockSuggestion(strings.suggestionFavorite(seat.seatId), seat.seatId, free = seat.available) { pick(seat.seatId) }) }
        // 没有有效预约时才推「上次的座」：被占了也照样给（灰），旁边再给一个附近的空座
        if (!s.hasActiveBooking) when (val hint = vm.lastSeatHint) {
            is SeatSuggestion.Free -> {
                // 在本区域时以当前数据为准：查的时候空着、后来被占了，胶囊要跟着变灰
                val nowFree = hint.seat.areaCode != vm.selectedAreaCode ||
                    hereSeats.firstOrNull { it.seatId == hint.seat.seatId }?.available != false
                add(DockSuggestion(strings.suggestionLast(hint.seat.seatId), hint.seat.seatId, free = nowFree) { s.suggest(hint.seat.areaCode, hint.seat.seatId) })
            }
            is SeatSuggestion.Taken -> {
                // 在本区域时以当前数据为准：刚被占后又空出来，胶囊要跟着变回空座
                val nowFree = hint.seat.areaCode == vm.selectedAreaCode &&
                    hereSeats.firstOrNull { it.seatId == hint.seat.seatId }?.available == true
                add(DockSuggestion(strings.suggestionLast(hint.seat.seatId), hint.seat.seatId, free = nowFree) { s.suggest(hint.seat.areaCode, hint.seat.seatId) })
                if (!nowFree) hint.nearby.firstOrNull()?.let { near -> add(DockSuggestion(strings.suggestionNearby(near), near) { s.suggest(hint.seat.areaCode, near) }) }
            }
            else -> Unit
        }
    }.distinctBy { it.seatId }
}

/** 「切换区域」弹窗的数据：这一校区的楼层、各层开放的区域和空座、整层图（各层预取，弹窗里切楼层不动页面）。 */
@Composable
private fun LibraryAreaSheet(s: LibraryPageState, pageVisible: Boolean) {
    val strings = LibraryStrings.current
    val vm = s.vm
    BackHandler(enabled = pageVisible && s.areaSheetOpen) { s.areaSheetOpen = false }
    LaunchedEffect(s.areaSheetOpen) { if (s.areaSheetOpen) vm.prefetchFloors() }
    val campus = s.campus
    val floors = remember(campus, strings) { campus.floorCodes.map { it to campus.localizedFloorLabel(it, strings) } }
    fun rowsOf(floor: String): List<AreaRow>? {
        val names = if (floor == vm.selectedFloorCode && vm.floorAreas.isNotEmpty()) vm.floorAreas
        else vm.floorPreviews[floor]?.areas ?: return null
        // 只滤掉明确关闭的（有统计且 total=0）
        return names.filterKeys { vm.areaStatsMap[it]?.isOpen != false }
            .map { (code, name) -> AreaRow(code, name, vm.areaStatsMap[code]) }
    }
    fun planOf(floor: String): Pair<Pair<SeatLayout, PlanImages>?, Boolean> {
        if (floor == vm.selectedFloorCode && vm.floorPlan != null) return vm.floorPlan to true
        val p = vm.floorPreviews[floor] ?: return null to false
        return p.plan to p.planDone
    }
    AreaPickerSheet(
        show = s.areaSheetOpen,
        onDismiss = { s.areaSheetOpen = false },
        floors = floors,
        currentFloor = vm.selectedFloorCode,
        rowsOf = ::rowsOf,
        floorPlanOf = ::planOf,
        hasFloorPlans = s.source.hasSeatPlan,
        selectedArea = vm.selectedAreaCode,
        onPickArea = { floor, code ->
            s.areaSheetOpen = false
            if (floor == vm.selectedFloorCode) vm.selectArea(code) else vm.loadFloor(floor, preferArea = code)
        },
        showFloorPlan = s.floorPlanInSheet,
        onToggleFloorPlan = s::toggleFloorPlanInSheet,
    )
}

private fun LazyGridScope.fullSpan(key: String, content: @Composable () -> Unit) =
    item(span = { GridItemSpan(maxLineSpan) }, key = key, contentType = key) { content() }

/** 座位加载出错：错误文案 + 重试，认证类错误再给「重新认证」。 */
@Composable
private fun LibraryErrorBlock(s: LibraryPageState, reAuthenticate: (suspend () -> Unit)?) {
    val strings = LibraryStrings.current
    val vm = s.vm
    val error = vm.errorMessage.orEmpty()
    // 认证相关错误 → 提供重新认证。本端没有可重登的会话时（Web）这条不画：
    // 它只会让人点了看见同一个错误。
    val reAuth = reAuthenticate?.takeIf { listOf("认证", "登录", "VPN", "sign in", "auth", "login").any { kw -> error.contains(kw, ignoreCase = true) } } // l10n-ignore
    var isReAuth by remember { mutableStateOf(false) }
    ErrorState(
        message = error,
        // 区域都没拉到时（这一层为空、楼层接口出错）重拉楼层；拉座位没用，那时还没有区域可拉
        onRetry = { vm.reload() },
        secondaryAction = reAuth?.let {
            {
                TextLink(
                    text = if (isReAuth) strings.reAuthenticating else strings.reAuthenticate,
                    enabled = !isReAuth,
                    onClick = {
                        isReAuth = true
                        s.scope.launch {
                            try {
                                reAuth.invoke()
                                vm.reload()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { vm.errorText = FriendlyError.uiText(e) { LibraryStrings.of(it).actionReAuthenticate } }
                            isReAuth = false
                        }
                    },
                )
            }
        },
    )
}

/** 首次使用提示：读过就不再出现。 */
@Composable
private fun LibraryFirstUseHint(s: LibraryPageState, onFirstUseHintRead: () -> Unit) {
    val strings = LibraryStrings.current
    val hintTips = buildList {
        if (s.source.canBook) add(strings.firstUseTipCheckin)
        if (s.source.hasSeatPlan) add(strings.firstUseTipLegend)
    }
    NoticeBar(
        visible = s.showHint && hintTips.isNotEmpty(),
        title = strings.firstUseHintTitle,
        text = hintTips.joinToString("\n"),
        onClose = {
            s.showHint = false
            onFirstUseHintRead()
        },
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
    )
}
