package com.xjtu.toolbox.library

import com.xjtu.toolbox.ui.input.appSinkFeedback
import com.xjtu.toolbox.ui.input.appCombinedClickable
import com.xjtu.toolbox.ui.glass.PageScaffold


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.pressScale
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.utils.overScrollVertical

import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.glass.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.xjtu.toolbox.nav.AppRoute
import androidx.lifecycle.viewmodel.compose.viewModel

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
    val appAuthExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val seatPlanUi = remember { SeatPlanUiState() }
    // 换会话 = 换 source ⇒ 换 ViewModel。
    val vm: LibraryViewModel = viewModel(key = "library-${source.hashCode()}") {
        LibraryViewModel(source, demo, initialTimer = initialTimer, onTimerChanged = onTimerChanged)
    }
    com.xjtu.toolbox.ui.components.ReportToPidai("图书馆", hint = "要我帮你找个空座多的区域吗？") {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            filter("校区", vm.campus.displayName)
            filter("正在看的区域", vm.selectedAreaCode)
            vm.myBooking?.let { note("我的预约：${it.area.orEmpty()} ${it.seatId.orEmpty()} ${it.statusText.orEmpty()}") }
            section("各区域空座", vm.areaStatsMap.entries.filter { it.value.isOpen }.toList(), max = 40) { (area, s) -> "$area｜空 ${s.label}" }
            if (vm.selectedAreaCode.isNotEmpty() && vm.seats.isNotEmpty()) {
                section("这个区域的空座号", vm.seats.filter { it.available }, max = 40) { it.seatId }
            }
        }
    }
    LaunchedEffect(vm) {
        vm.events.collect { appAuthExpiry.onAuthExpired(AppRoute.Library, onBack) }
    }

    // 预约结果自动消失
    LaunchedEffect(vm.bookingResult) {
        val result = vm.bookingResult ?: return@LaunchedEffect
        kotlinx.coroutines.delay(if (result.success) 4000L else 6000L)
        vm.bookingResult = null
    }

    // 预约状态一变就往外发（提醒、首页信号、收纳）：预约 / 换座 / 中途离开 / 签到最后都会刷新 myBooking，盯结果比盯动作少漏。
    // 第三个参数是「这张是在座位前扫码约上的」——宿主据此决定算不算人已在馆（自动勿扰）。
    LaunchedEffect(vm.myBookingKnown, vm.myBooking?.actionUrls?.keys, vm.myBooking?.seatId, vm.myBooking?.statusText, vm.bookedAtDesk) {
        if (vm.myBookingKnown) onBookingChanged?.invoke(vm.myBooking, vm.bookedAtDesk)
    }
    // 底栏上的图书馆页不重建 ViewModel：首页推荐等别处放进信箱的定位在这里接
    val page = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    if (page.value && vm.bootstrapped) {
        LaunchedEffect(vm, seatRequests, page) {
            vm.takeFocus()
            seatRequests?.let { vm.observeSeats(it) { page.value } }
        }
    }
    LaunchedEffect(vm.myBookingKnown, vm.myBooking, vm.campus) { vm.refreshLastSeat() }

    val seatScope = rememberSaveable { mutableStateOf("可用") }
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
        title = "${s.campus.displayName}图书馆",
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
    val freeText get() = if (totalCount > 0) "空闲 $availableCount / $totalCount" else null

    // 收藏的排在最前面
    val visibleSeats by derivedStateOf {
        val favorites = vm.favorites
        when (seatScope) {
            "收藏" -> vm.seats.filter { it.seatId in favorites }
            "全部" -> vm.seats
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
            val booking = vm.myBooking
            // 取消后 30 分钟内不能再约：取消了也约不上这边，得说在前面，免得白白丢掉原预约。
            // 取消之后能不能约，以学校接口的回答为准（本端不算倒计时）。
            val cancel = vm.myBooking?.actionUrls?.entries?.firstOrNull { "取消" in it.key }
            confirmDialog = ConfirmAction(
                text = "你在「${booking?.area}」有预约（${booking?.seatId}），跨校区不能直接换座。\n" +
                    "取消原预约后 30 分钟内不能再预约，这边的座位现在也约不上。",
                confirmLabel = "取消原预约",
                destructive = true,
            ) {
                if (cancel != null) vm.executeAction(cancel.key, cancel.value)
                else vm.bookingResult = BookResult(false, "没找到取消入口，请到「我的预约」里手动取消")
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
    fun swapNote(seatId: String): String? {
        val booking = vm.myBooking?.takeIf { hasActiveBooking } ?: return null
        val old = booking.seatId ?: return null
        val where = booking.area?.let { "（$it）" }.orEmpty()
        return "将退掉 $old$where，改约 $seatId"
    }

    /** 预约操作（底部卡、横屏侧栏）：取消、离开、退座这类先弹二级确认。 */
    fun runBookingAction(label: String, url: String) {
        if (LibraryDockRules.isLeaving(label)) {
            val booking = vm.myBooking
            val isCancel = LibraryDockRules.isCancelAction(label)
            val isLeave = "离开" in label && !isCancel
            val isUncheckedIn = booking?.statusText == "已预约" ||
                (booking?.statusText != "使用中" && booking?.statusText != "暂离" &&
                    booking?.actionUrls?.keys?.any { it == "入馆签到" || it == "签到" } == true)
            val text = when {
                isLeave -> {
                    val nowMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                    val minutes = LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(nowMs))
                    val deadlineText = com.xjtu.toolbox.util.campusClockText(nowMs + minutes * 60_000L)
                    "确定要「$label」吗？\n本次可离座约 $minutes 分钟，最晚请在 $deadlineText 前回馆（以学校系统为准）。"
                }
                isCancel && isUncheckedIn -> "确定要「$label」吗？\n取消后 30 分钟内不能再预约。"
                else -> "确定要「$label」吗？"
            }
            confirmDialog = ConfirmAction(
                text = text,
                title = "确认$label",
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

    private companion object {
        const val KEY_FLOOR_PLAN_IN_SHEET = "area_picker_floor_plan"
    }
}

/** 二级确认：说明 + 确认键上写清楚要做什么，危险操作标红。 */
private class ConfirmAction(
    val text: String,
    val title: String = "确认操作",
    val confirmLabel: String = "确认",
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
    val vm = s.vm
    val source = s.source
    if (vm.campusSwitching) CircularProgressIndicator(size = 16.dp, strokeWidth = 2.dp)
    if (onScan != null && source.canBook) {
        com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onClick = { onScan(vm::focusOn) }) {
            Icon(com.xjtu.toolbox.ui.components.ScanIcon, contentDescription = "扫座位码")
        }
    }
    Box {
        com.xjtu.toolbox.ui.glass.CouiIconMenu(
            expanded = s.menuOpen,
            onExpandedChange = { s.menuOpen = it },
            icon = { Icon(Icons.Default.MoreHoriz, contentDescription = "校区与视图") },
        ) {
            if (source.canBook) {
                submenu(title = "校区", summary = "${s.campus.displayName}校区") {
                    LibraryCampus.entries.forEach { c ->
                        option("${c.displayName}校区", selected = s.campus == c, enabled = !vm.campusSwitching) {
                            vm.switchCampus(c)
                        }
                    }
                }
            }
            submenu(title = "视图", summary = vm.viewMode) {
                listOf(VIEW_PLAN, VIEW_LIST)
                    .filter { it != VIEW_PLAN || source.hasSeatPlan }
                    .forEach { mode ->
                        option(mode, selected = vm.viewMode == mode) { vm.changeViewMode(mode) }
                    }
            }
            // 有重绘标注的区域可以退回学校原图：低频的开关，收在菜单里，不占地图
            if (vm.viewMode == VIEW_PLAN && planMapOf(vm.selectedAreaCode) != null) {
                var redraw by s.seatPlanUi.redraw
                check("显示学校原图", checked = !redraw) { redraw = !redraw }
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
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    // Overlay* 必须放在 Scaffold content 内：miuix 弹窗靠 Scaffold 提供的
    // MiuixPopupHost(LocalPopupStates) 渲染；放在 Scaffold 外（且 App 根无 popup host）会永不显示，
    // 正是"换座/取消点了没反应、请求从未发出"的真因。
    // 本页 Scaffold 里的弹窗，在底栏上作子页时会被悬浮底栏盖住（#476）：一律垫出底栏那一截
    val aboveTabBar = Modifier.tabContentBottomPadding()
    ScanSeatDialog(s, pageVisible.value, aboveTabBar)
    SeatConfirmDialog(s, pageVisible.value, aboveTabBar)
    ConfirmActionDialog(s, pageVisible.value, aboveTabBar)
    LibraryAreaSheet(s, pageVisible.value)

    // 下拉指示器只跟随真实的下拉手势：进入页面 / 切换区域等程序触发的加载
    // 由内容区的 LoadingState 呈现，避免页面自己"演"一次下拉刷新动画。
    LaunchedEffect(vm.isLoading, vm.planLoading, vm.isLoadingBooking) {
        if (!vm.isLoading && !vm.planLoading && !vm.isLoadingBooking) s.pullRefreshing = false
    }
    // 内容铺到顶栏下面，顶部留白放进列表；下拉指示器也从顶栏下面出来
    Box(Modifier.fillMaxSize()) {
        LibraryBody(s, topPadding, onFirstUseHintRead, reAuthenticate)
        // 预约 / 操作结果只在这里出一次，点一下收起。底部（或右侧）是那张卡，结果从顶栏下面出
        ResultBanner(
            result = vm.bookingResult,
            onDismiss = { vm.bookingResult = null },
            fromTop = true,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = topPadding),
        )
    }
}

/**
 * 扫桌面二维码进来的预约确认。校区定下来就弹，状态查到前「预约」也能点：
 * 真被占了服务端会拒，失败原因照常显示在页面上。
 * 只读端（canBook=false）不给这个框：它只有一个「预约」按钮，那按钮必失败。
 */
@Composable
private fun ScanSeatDialog(s: LibraryPageState, pageVisible: Boolean, modifier: Modifier) {
    val vm = s.vm
    val ss = vm.scanSeat
    BackHandler(enabled = pageVisible && ss != null) { vm.scanSeat = null }
    val confirm = ss?.let { SeatConfirm(it.qr.seat, it.qr.areaCode, atDesk = true) }
    OverlayDialog(
        show = ss != null && s.source.canBook,
        title = if (s.hasActiveBooking) "确认换座" else "确认预约",
        summary = confirm?.let(vm::confirmSummary),
        modifier = modifier,
        renderInRootScaffold = false,
        onDismissRequest = { vm.scanSeat = null },
    ) {
        val status = ss?.status
        val blocked = status is LibrarySeatStatus.NotFound ||
            (status is LibrarySeatStatus.Known && !status.isFree)
        Column(Modifier.fillMaxWidth()) {
            Text(
                text = when {
                    ss == null -> ""
                    ss.checking -> "正在查看座位状态…"
                    status is LibrarySeatStatus.Known && status.isFree -> status.statusText
                    status is LibrarySeatStatus.Known -> "${status.statusText}，可以关掉后在平面图里另选"
                    status is LibrarySeatStatus.NotFound -> "图书馆系统里查不到这个座位，二维码可能已失效"
                    else -> "暂时查不到座位状态，可以直接预约"
                },
                style = MiuixTheme.textStyles.body2,
                color = when {
                    blocked -> MiuixTheme.colorScheme.error
                    status is LibrarySeatStatus.Known -> MiuixTheme.colorScheme.primary
                    else -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            confirm?.let { s.swapNote(it.seatId) }?.let { SwapNoteText(it) }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { vm.scanSeat = null },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = if (s.hasActiveBooking) "换座" else "预约",
                    // 座位状态查完再放开；查不到（status 为空）照样能约，服务端会拒
                    enabled = !blocked && ss?.checking != true && !vm.isBooking && !vm.campusSwitching,
                    onClick = {
                        vm.scanSeat = null
                        // 这个框本身就是确认摘要，不再弹第二个；跨校区的预约 requestBook 会改问要不要先取消
                        if (confirm != null) {
                            if (s.hasActiveBooking && s.source.isForeignArea(vm.myBooking?.area)) {
                                s.requestBook(confirm.seatId, confirm.areaCode, atDesk = true)
                            } else s.commitBook(confirm)
                        }
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary()
                )
            }
        }
    }
}

/** 「将退掉 X，改约 Y」：换座会退掉原来的座，写在确认框里最显眼的地方。 */
@Composable
private fun SwapNoteText(note: String) {
    Text(
        note,
        style = MiuixTheme.textStyles.body2,
        fontWeight = FontWeight.Medium,
        color = MiuixTheme.colorScheme.error,
        modifier = Modifier.fillMaxWidth(),
    )
}

/**
 * 约座确认：一行摘要（校区 · 楼层 · 区域 · 座号），换座时写明会退掉哪个。
 * 座位在当前数据里核对上之前「确认」不能点；核对发现已被占就直说，免得白跑一趟请求。
 */
@Composable
private fun SeatConfirmDialog(s: LibraryPageState, pageVisible: Boolean, modifier: Modifier) {
    val vm = s.vm
    val c = vm.seatConfirm
    BackHandler(enabled = pageVisible && c != null) { vm.seatConfirm = null }
    OverlayDialog(
        show = c != null,
        title = if (s.hasActiveBooking) "确认换座" else "确认预约",
        summary = c?.let(vm::confirmSummary),
        modifier = modifier,
        renderInRootScaffold = false,
        onDismissRequest = { vm.seatConfirm = null },
    ) {
        val state = c?.let(vm::confirmState) ?: ConfirmState.Checking
        Column(Modifier.fillMaxWidth()) {
            c?.let { s.swapNote(it.seatId) }?.let { SwapNoteText(it) }
            Text(
                when (state) {
                    ConfirmState.Checking -> "正在核对座位状态…"
                    ConfirmState.Taken -> "这个座位刚被占了，换一个吧"
                    ConfirmState.Ready -> "约上后请在 30 分钟内入馆签到"
                    ConfirmState.Unverified -> "没核对到最新状态，提交后以学校为准"
                },
                style = MiuixTheme.textStyles.footnote1,
                color = if (state == ConfirmState.Taken) MiuixTheme.colorScheme.error else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 16.dp),
            )
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { vm.seatConfirm = null },
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = if (s.hasActiveBooking) "换座" else "预约",
                    enabled = state == ConfirmState.Ready || state == ConfirmState.Unverified,
                    onClick = { c?.let(s::commitBook) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
private fun ConfirmActionDialog(s: LibraryPageState, pageVisible: Boolean, modifier: Modifier) {
    val cd = s.confirmDialog
    // 退出动画期间 cd 已经是 null：标题与键上的字沿用最后一次
    var last by remember { mutableStateOf(cd) }
    if (cd != null) last = cd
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
    val summary = if (cd != null && leaveLabel != null && shownLeaveMinutes != null) {
        val deadlineText = com.xjtu.toolbox.util.campusClockText(nowMs + shownLeaveMinutes!! * 60_000L)
        val note = if (reconfirmNotice) "\n时段已切换，可离座时长已更新，请再次确认。" else ""
        "确定要「$leaveLabel」吗？\n本次可离座约 $shownLeaveMinutes 分钟，最晚请在 $deadlineText 前回馆（以学校系统为准）。$note"
    } else {
        cd?.text
    }
    BackHandler(enabled = pageVisible && cd != null) { s.confirmDialog = null }
    OverlayDialog(
        show = cd != null,
        title = last?.title ?: "确认操作",
        summary = summary,
        modifier = modifier,
        renderInRootScaffold = false,
        onDismissRequest = { s.confirmDialog = null }
    ) {
        Row(Modifier.fillMaxWidth()) {
            TextButton(
                text = "取消",
                onClick = { s.confirmDialog = null },
                modifier = Modifier.weight(1f)
            )
            Spacer(Modifier.width(20.dp))
            TextButton(
                text = last?.confirmLabel ?: "确认",
                onClick = {
                    val current = cd ?: return@TextButton
                    if (current.leaveLabel != null) {
                        val submitMs = kotlin.time.Clock.System.now().toEpochMilliseconds()
                        val submitMinutes = LibraryCountdownRules.leaveDurationMinutes(LibraryCountdownRules.campusMinuteOfDay(submitMs))
                        if (submitMinutes != shownLeaveMinutes) {
                            nowMs = submitMs
                            shownLeaveMinutes = submitMinutes
                            reconfirmNotice = true
                            return@TextButton
                        }
                    }
                    val act = current.action
                    s.confirmDialog = null
                    act.invoke()
                },
                modifier = Modifier.weight(1f),
                colors = if (last?.destructive == true) ButtonDefaults.textButtonColors(textColor = MiuixTheme.colorScheme.error)
                else ButtonDefaults.textButtonColorsPrimary(),
            )
        }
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
    val vm = s.vm
    DockedContent(s, aside) { dockHeight ->
        AppPullToRefresh(
            isRefreshing = s.pullRefreshing,
            onRefresh = {
                s.pullRefreshing = true
                s.refreshAll()
            },
            topPadding = 0.dp,
            modifier = Modifier.fillMaxSize(),
        ) {
            val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
            com.xjtu.toolbox.ui.glass.ReportScrollPosition(gridState)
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
                        "可用" to s.availableCount,
                        "收藏" to vm.seats.count { it.seatId in vm.favorites },
                        "全部" to s.totalCount,
                    )
                    AppSegmentedTabs(
                        tabs = scopes.map { (label, count) -> "$label $count" },
                        selectedTabIndex = scopes.indexOfFirst { it.first == s.seatScope }.coerceAtLeast(0),
                        onTabSelected = { s.seatScope = scopes[it].first },
                        modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                    )
                }
                when {
                    vm.isLoading && vm.seats.isEmpty() -> fullSpan("loading") {
                        LoadingState(message = "正在查询座位…", modifier = Modifier.heightIn(min = 280.dp))
                    }
                    vm.seats.isEmpty() -> fullSpan("empty") {
                        Box(Modifier.fillMaxWidth().padding(vertical = 64.dp), contentAlignment = Alignment.Center) {
                            Text("该区域暂无座位数据", style = MiuixTheme.textStyles.body1,
                                color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                        }
                    }
                    // 切「可用 / 收藏 / 全部」：留下的座位挪到新位置，新出现的淡入、消失的淡出
                    else -> items(s.visibleSeats, key = { it.seatId }) { seat ->
                        Box(Modifier.animateItem()) {
                        SeatChip(
                            seat = seat,
                            isBooking = vm.isBooking,
                            isFavorite = seat.seatId in vm.favorites,
                            selected = seat.seatId == s.selectedSeat,
                            isMine = seat.seatId == s.mySeatId,
                            myStatusText = vm.myBooking?.statusText,
                            onClick = {
                                if (seat.available) s.selectedSeat = if (s.selectedSeat == seat.seatId) null else seat.seatId
                            },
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
        else { s.seatScope = "全部"; seats.sortedByDescending { it.seatId in favorites } }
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
    val vm = s.vm
    val source = s.source
    val booking = vm.myBooking
    val favorites = vm.favorites
    val selectedId = s.selectedSeat
    val selected: DockSeat? = when {
        selectedId == null -> null
        plan != null && !plan.fresh -> plan.selected?.let { DockSeat(it.seatId, "正在更新状态…", available = false, favorite = it.seatId in favorites) }
        plan != null -> plan.selected?.let { seat ->
            val detail = listOfNotNull(
                planStatusLabel(seat.status),
                "有插座".takeIf { plan.hasSocket(seat) },
                plan.comfort[seat.seatId]?.label?.takeIf { seat.available },
            ).joinToString(" · ")
            DockSeat(seat.seatId, detail, seat.available, seat.seatId in favorites)
        }
        else -> vm.seats.firstOrNull { it.seatId == selectedId }?.let { seat ->
            DockSeat(seat.seatId, if (seat.available) "空闲" else "不可预约", seat.available, seat.seatId in favorites)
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
        location = listOfNotNull(s.campus.floorLabel(vm.selectedFloorCode), area ?: "选个区域").joinToString(" · "),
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
            best?.let { seat -> add(DockSuggestion("好坐 ${seat.seatId}", seat.seatId) { pick(seat.seatId) }) }
            free.filter { plan.hasSocket(it) && it.seatId != best?.seatId }
                .maxByOrNull { plan.comfort[it.seatId]?.score ?: 0f }
                ?.let { seat -> add(DockSuggestion("有插座 ${seat.seatId}", seat.seatId) { pick(seat.seatId) }) }
        }
        // 这个区域的收藏全列：空的在前；被占的也列（灰），点了照样定位过去看看
        val here = plan?.seats ?: vm.seats.map { PlanSeat(it.seatId, status = if (it.available) PlanSeat.FREE else PlanSeat.INSIDE) }
        here.filter { it.seatId in favorites && it.seatId != mine }
            .sortedBy { if (it.available) 0 else 1 }
            .forEach { seat -> add(DockSuggestion("收藏 ${seat.seatId}", seat.seatId, free = seat.available) { pick(seat.seatId) }) }
        // 没有有效预约时才推「上次的座」：被占了也照样给（灰），旁边再给一个附近的空座
        if (!s.hasActiveBooking) when (val hint = vm.lastSeatHint) {
            is SeatSuggestion.Free -> {
                // 在本区域时以当前数据为准：查的时候空着、后来被占了，胶囊要跟着变灰
                val nowFree = hint.seat.areaCode != vm.selectedAreaCode ||
                    here.firstOrNull { it.seatId == hint.seat.seatId }?.available != false
                add(DockSuggestion("上次 ${hint.seat.seatId}", hint.seat.seatId, free = nowFree) { s.suggest(hint.seat.areaCode, hint.seat.seatId) })
            }
            is SeatSuggestion.Taken -> {
                // 在本区域时以当前数据为准：刚被占后又空出来，胶囊要跟着变回空座
                val nowFree = hint.seat.areaCode == vm.selectedAreaCode &&
                    here.firstOrNull { it.seatId == hint.seat.seatId }?.available == true
                add(DockSuggestion("上次 ${hint.seat.seatId}", hint.seat.seatId, free = nowFree) { s.suggest(hint.seat.areaCode, hint.seat.seatId) })
                if (!nowFree) hint.nearby.firstOrNull()?.let { near -> add(DockSuggestion("附近 $near", near) { s.suggest(hint.seat.areaCode, near) }) }
            }
            else -> Unit
        }
    }.distinctBy { it.seatId }
}

/** 「切换区域」弹窗的数据：这一校区的楼层、各层开放的区域和空座、整层图（各层预取，弹窗里切楼层不动页面）。 */
@Composable
private fun LibraryAreaSheet(s: LibraryPageState, pageVisible: Boolean) {
    val vm = s.vm
    BackHandler(enabled = pageVisible && s.areaSheetOpen) { s.areaSheetOpen = false }
    LaunchedEffect(s.areaSheetOpen) { if (s.areaSheetOpen) vm.prefetchFloors() }
    val campus = s.campus
    val floors = remember(campus) { campus.floorCodes.map { it to campus.floorLabel(it) } }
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
    val vm = s.vm
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(vm.errorMessage!!, color = MiuixTheme.colorScheme.error,
            textAlign = TextAlign.Center, style = MiuixTheme.textStyles.body2)
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // 区域都没拉到时（这一层为空、楼层接口出错）重拉楼层；拉座位没用，那时还没有区域可拉
            Button(onClick = {
                vm.reload()
            }, colors = ButtonDefaults.buttonColorsPrimary()) { Text("重试", color = MiuixTheme.colorScheme.onPrimary) }
            // 认证相关错误 → 提供重新认证。本端没有可重登的会话时（Web）这条不画：
            // 它只会让人点了看见同一个错误。
            val reAuth = reAuthenticate
            if (reAuth != null &&
                ("认证" in (vm.errorMessage ?: "") || "登录" in (vm.errorMessage ?: "") || "VPN" in (vm.errorMessage ?: ""))
            ) {
                var isReAuth by remember { mutableStateOf(false) }
                Button(
                    onClick = {
                        isReAuth = true
                        s.scope.launch {
                            try {
                                reAuth.invoke()
                                vm.reload()
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { vm.errorMessage = FriendlyError.of(e, "重新认证") }
                            isReAuth = false
                        }
                    },
                    enabled = !isReAuth,
                    colors = com.xjtu.toolbox.ui.components.appTonalButtonColors(),
                ) {
                    if (isReAuth) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("重新认证")
                }
            }
        }
    }
}

/** 首次使用提示：读过就不再出现。 */
@Composable
private fun LibraryFirstUseHint(s: LibraryPageState, onFirstUseHintRead: () -> Unit) {
    val hintTips = buildList {
        if (s.source.canBook) add("预约成功后请在 30 分钟内入馆签到，否则当日将被禁止线上预约。")
        if (s.source.hasSeatPlan) add("状态说明：使用中 = 已签到；已预约 = 待签到；暂离 = 保留中。")
    }
    com.xjtu.toolbox.ui.components.DismissibleTipBanner(
        visible = s.showHint && hintTips.isNotEmpty(),
        title = "图书馆使用提示",
        text = hintTips.joinToString("\n"),
        onDismiss = {
            s.showHint = false
            onFirstUseHintRead()
        },
        modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 4.dp),
    )
}

@Composable
private fun ResultBanner(result: BookResult?, onDismiss: () -> Unit, modifier: Modifier = Modifier, fromTop: Boolean = false) {
    // 退场动画期间 result 已经是 null，文字和颜色沿用最后一次的
    var last by remember { mutableStateOf(result) }
    if (result != null) last = result
    AnimatedVisibility(
        visible = result != null,
        enter = slideInVertically { if (fromTop) -it else it } + fadeIn(),
        exit = slideOutVertically { if (fromTop) -it else it } + fadeOut(),
        modifier = modifier.then(if (fromTop) Modifier else Modifier.navigationBarsPadding()).padding(16.dp).widthIn(max = 480.dp),
    ) {
        val r = last ?: return@AnimatedVisibility
        Text(
            r.message,
            style = MiuixTheme.textStyles.body2,
            color = if (r.success) MiuixTheme.colorScheme.onSurface else MiuixTheme.colorScheme.onErrorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .squircleSurface(
                    color = if (r.success) MiuixTheme.colorScheme.secondaryContainer else MiuixTheme.colorScheme.errorContainer,
                    cornerRadius = 16.dp,
                )
                .clip(RoundedCornerShape(16.dp))
                .clickable(onClick = onDismiss)
                .padding(horizontal = 16.dp, vertical = 12.dp),
        )
    }
}

// ══════ SeatChip ══════

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SeatChip(
    seat: SeatInfo, isBooking: Boolean, isFavorite: Boolean,
    /** 选中的座位：描一圈主色，预约看底部的按钮。 */
    selected: Boolean,
    isMine: Boolean = false,
    myStatusText: String? = null,
    onClick: () -> Unit, onLongClick: () -> Unit,
) {
    val palette = rememberPlanPalette()
    val mineActive = isMine && !selected
    val bgColor = when {
        mineActive -> palette.mineFill
        isFavorite && seat.available -> MiuixTheme.colorScheme.primaryVariant.copy(alpha = 0.15f)
        seat.available -> MiuixTheme.colorScheme.primary.copy(alpha = 0.08f)
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.08f)
    }
    val textColor = when {
        mineActive -> palette.mineText
        isFavorite && seat.available -> MiuixTheme.colorScheme.primaryVariant
        seat.available -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
    }
    val borderMod = when {
        selected -> Modifier.border(2.dp, MiuixTheme.colorScheme.primary, RoundedCornerShape(10.dp))
        mineActive && myStatusText == "暂离" -> Modifier.drawBehind {
            val strokePx = 1.5.dp.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx()))
            drawRoundRect(
                color = palette.booked,
                cornerRadius = CornerRadius(10.dp.toPx()),
                style = Stroke(width = strokePx, pathEffect = dash),
            )
        }
        mineActive && myStatusText == "已预约" -> Modifier.border(1.5.dp, palette.booked, RoundedCornerShape(10.dp))
        else -> Modifier
    }

    val press = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .pressScale(press, pressed = 0.9f)   // 按下缩一点再弹回，座位格摸起来是软的
            .squircleSurface(color = bgColor, cornerRadius = 10.dp)
            .then(borderMod)
            .then(
                if (!isBooking)
                    Modifier.appCombinedClickable(
                        interactionSource = press,
                        indication = appSinkFeedback(),
                        onClick = onClick,
                        onLongClick = onLongClick
                    )
                else Modifier
            )
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .animateContentSize(),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (isFavorite) {
                Icon(Icons.Default.Star, null, Modifier.size(10.dp),
                    tint = MiuixTheme.colorScheme.primaryVariant)
            }
            Text(
                seat.seatId,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = if (seat.available) FontWeight.Bold else FontWeight.Normal,
                color = textColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}
