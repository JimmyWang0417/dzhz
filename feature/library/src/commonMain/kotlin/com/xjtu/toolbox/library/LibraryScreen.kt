package com.xjtu.toolbox.library

import com.xjtu.toolbox.ui.glass.PageScaffold


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import com.xjtu.toolbox.ui.glass.tabContentPadding
import com.xjtu.toolbox.ui.glass.tabContentBottomPadding
import com.xjtu.toolbox.error.FriendlyError
import com.xjtu.toolbox.ui.components.AppPullToRefresh
import com.xjtu.toolbox.ui.components.pressScale
import com.xjtu.toolbox.ui.components.enterOnce
import androidx.compose.foundation.verticalScroll
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.LinearProgressIndicator
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.squircle.squircleSurface
import top.yukonga.miuix.kmp.utils.overScrollVertical

import com.xjtu.toolbox.platform.BackHandler
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.ui.graphics.lerp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.appCardShadow
import com.xjtu.toolbox.ui.theme.LocalIsDarkTheme
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Refresh
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import top.yukonga.miuix.kmp.basic.IconButton
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Star
import androidx.compose.runtime.*
import com.xjtu.toolbox.auth.LocalAuthExpiry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.platform.smallestScreenWidthDp
import top.yukonga.miuix.kmp.utils.SinkFeedback
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.LoadingState
import com.xjtu.toolbox.ui.glass.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.glass.rememberCouiTopAppBarScrollBehavior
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
    /** 手机端平面图方向策略控制（`:app` = 调整 Activity 方向并在离开时恢复；平板/桌面/Web 为 null）。 */
    orientationControl: (@Composable (PlanOrientation) -> Unit)? = null,
    /** 「首次使用提示」还没读过吗。 */
    showFirstUseHint: Boolean = false,
    onFirstUseHintRead: () -> Unit = {},
    /** 顶栏「扫一扫」：宿主打开扫码层，扫到座位码时调传进去的回调。`null` = 这一端扫不了码。 */
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)? = null,
    loans: List<Pair<String, String>> = emptyList(),
    demo: Boolean = false,
) {
    val appAuthExpiry = LocalAuthExpiry.current
    val scope = rememberCoroutineScope()
    val seatPlanUi = remember { SeatPlanUiState() }
    // 换会话 = 换 source ⇒ 换 ViewModel。
    val vm: LibraryViewModel = viewModel(key = "library-${source.hashCode()}") {
        LibraryViewModel(source, demo)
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
    LaunchedEffect(vm.myBookingKnown, vm.myBooking?.actionUrls?.keys, vm.myBooking?.seatId, vm.bookedAtDesk) {
        if (vm.myBookingKnown) onBookingChanged?.invoke(vm.myBooking, vm.bookedAtDesk)
    }
    // 底栏上的图书馆页不重建 ViewModel：首页推荐等别处放进信箱的定位在这里接
    LaunchedEffect(Unit) { vm.takeFocus() }
    LaunchedEffect(vm.myBookingKnown, vm.myBooking, vm.campus) { vm.refreshLastSeat() }

    val seatScope = rememberSaveable { mutableStateOf("可用") }
    val s = remember(vm) { LibraryPageState(vm, source, seatPlanUi, seatScope, scope, showFirstUseHint) }
    LaunchedEffect(vm.selectedAreaCode) { seatPlanUi.selected.value = null; s.highlightedSeat = null }

    // ══════ 横屏工作台与方向策略 ══════
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    val isPhone = smallestScreenWidthDp() < 600
    val windowInfo = LocalWindowInfo.current
    val isLandscapeWindow = with(LocalDensity.current) {
        val w = windowInfo.containerSize.width.toDp()
        val h = windowInfo.containerSize.height.toDp()
        w > h && w >= 560.dp
    }
    val planLandscape = s.planMode && isLandscapeWindow
    // 手机横屏工作台激活时隐藏底部导航栏（图书馆挂在底栏 Tab 时避免底栏遮住座位图）
    val hideBottomBar = pageVisible.value && planLandscape && isPhone
    SeatPlanOrientationEffects(seatPlanUi, s.planMode, pageVisible.value, isPhone, hideBottomBar, orientationControl)

    // ══════ UI ══════
    val scrollBehavior = rememberCouiTopAppBarScrollBehavior()
    // 玻璃顶栏（经典风格下为 null，一切照旧），用法见 ui/glass/GlassTopBar.kt
    PageScaffold(
        title = "${s.campus.displayName}图书馆",
        showTopBar = !planLandscape,
        onBack = onBack,
        scrollBehavior = scrollBehavior,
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
            scrollBehavior = scrollBehavior,
            planLandscape = planLandscape,
            hideBottomBar = hideBottomBar,
            canRotate = isPhone && orientationControl != null,
            onScan = onScan,
            loans = loans,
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
) {
    // ── 首次使用提示 ──
    //
    // 本地再记一份「读过了」：传进来的 showFirstUseHint 是组合那一刻的快照（宿主那份存储不是 State，
    // 用户点掉后它不会自己变），所以「切走了再切回来要不要再弹」以本地这份为准。
    var showHint by mutableStateOf(showFirstUseHint)
    var seatScope by seatScopeState
    var confirmDialog by mutableStateOf<Pair<String, () -> Unit>?>(null)
    var menuOpen by mutableStateOf(false)
    /** 下拉指示器只跟随真实的下拉手势，见 [LibraryPageContent]。 */
    var pullRefreshing by mutableStateOf(false)
    /** 推荐里点过的座位在列表里描一圈，换区域就不描了 */
    var highlightedSeat by mutableStateOf<String?>(null)
    /** 平面图上盖着的整层图（位置栏上的「整层」按钮开关）。 */
    var floorMapOpen by mutableStateOf(false)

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
    private val bookingIsForeign get() = hasActiveBooking && source.isForeignArea(vm.myBooking?.area)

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
            // 取消后 30 分钟内不能再约：取消了也约不上这边，得说在前面，免得白白丢掉原预约
            confirmDialog = "你在「${booking?.area}」有预约（${booking?.seatId}），不在${campus.displayName}，跨校区不能直接换座。\n" +
                "取消原预约后 30 分钟内不能再预约，这边的座位现在也约不上。\n仍要取消原预约吗？" to {
                val cancelUrl = vm.myBooking?.actionUrls?.get("取消预约")
                if (cancelUrl != null) vm.executeAction("取消预约", cancelUrl)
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
            hasActiveBooking -> vm.swap(c.seatId, area, atDesk = c.atDesk)
            c.atDesk -> vm.bookAtDesk(c.seatId, area)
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

    /** 预约卡 / 横屏侧栏上的操作按钮：取消、离开这类危险操作先弹二级确认。 */
    fun runBookingAction(label: String, url: String) {
        if ("取消" in label || "离开" in label) {
            val tail = if ("取消" in label) "\n取消后 30 分钟内不能再预约。" else ""
            confirmDialog = "确定要「$label」吗？$tail" to { vm.executeAction(label, url) }
        } else {
            vm.executeAction(label, url)
        }
    }
}

/** 切离平面图或切走底栏 Tab 时清除手动方向覆盖，并按需锁定方向、隐藏底栏、接管返回键。 */
@Composable
private fun SeatPlanOrientationEffects(
    ui: SeatPlanUiState,
    planMode: Boolean,
    pageVisible: Boolean,
    isPhone: Boolean,
    hideBottomBar: Boolean,
    orientationControl: (@Composable (PlanOrientation) -> Unit)?,
) {
    // 切离平面图或切走底栏 Tab 时清除手动方向覆盖，恢复默认方向策略
    LaunchedEffect(planMode, pageVisible) {
        if (!planMode || !pageVisible) {
            ui.orientationOverride.value = null
        }
    }
    if (isPhone && orientationControl != null) {
        val desiredOrientation = when {
            !pageVisible || !planMode -> PlanOrientation.Default
            else -> ui.orientationOverride.value ?: PlanOrientation.Auto
        }
        orientationControl(desiredOrientation)
    }

    val shellChromeHidden = com.xjtu.toolbox.ui.LocalShellChromeHidden.current
    DisposableEffect(shellChromeHidden, hideBottomBar) {
        if (shellChromeHidden != null && hideBottomBar) {
            shellChromeHidden.value = true
        }
        onDispose {
            if (shellChromeHidden != null && hideBottomBar) {
                shellChromeHidden.value = false
            }
        }
    }
    // 手机端手动点的横屏：按系统返回键先切回竖屏，而不是直接退出图书馆页。
    // 不看 `planLandscape`：窗口太窄、工作台没起来时（强制横屏还在）返回键也要能解除它。
    BackHandler(
        enabled = pageVisible && isPhone &&
            ui.orientationOverride.value == PlanOrientation.ForceLandscape,
    ) {
        ui.orientationOverride.value = PlanOrientation.ForcePortrait
    }
}

/** 顶栏与横屏侧边栏共用的快捷工具区（扫一扫 + 校区/视图菜单）。 */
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
        }
    }
}

/** 横屏工作台没有下拉刷新容器：侧栏头部单独放一颗刷新，走与下拉刷新同一条链。 */
@Composable
private fun LibrarySidebarActions(
    s: LibraryPageState,
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)?,
) {
    val vm = s.vm
    com.xjtu.toolbox.ui.glass.CouiToolbarActionButton(onClick = s::refreshAll) {
        Icon(Icons.Default.Refresh, contentDescription = "刷新")
    }
    LibraryToolbarActions(s, onScan)
}

/** 脚手架里的全部内容：扫码预约框、确认框、横屏工作台或竖屏主体，以及底部结果条。 */
@Composable
private fun LibraryPageContent(
    s: LibraryPageState,
    topPadding: androidx.compose.ui.unit.Dp,
    scrollBehavior: CouiTopBarScrollBehavior,
    planLandscape: Boolean,
    hideBottomBar: Boolean,
    canRotate: Boolean,
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)?,
    loans: List<Pair<String, String>>,
    onFirstUseHintRead: () -> Unit,
    reAuthenticate: (suspend () -> Unit)?,
) {
    val vm = s.vm
    val pageVisible = com.xjtu.toolbox.ui.components.LocalPageVisible.current
    // Overlay* 必须放在 Scaffold content 内：miuix 弹窗靠 Scaffold 提供的
    // MiuixPopupHost(LocalPopupStates) 渲染；放在 Scaffold 外（且 App 根无 popup host）会永不显示，
    // 正是"换座/取消点了没反应、请求从未发出"的真因。
    // 本页 Scaffold 里的弹窗和底部结果条，在底栏上作子页时会被悬浮底栏盖住（#476）：
    // 一律垫出底栏那一截；独立页或横屏隐藏底栏时这截是 0
    val aboveTabBar = if (hideBottomBar) Modifier else Modifier.tabContentBottomPadding()
    ScanSeatDialog(s, pageVisible.value, aboveTabBar)
    SeatConfirmDialog(s, pageVisible.value, aboveTabBar)
    ConfirmActionDialog(s, pageVisible.value, aboveTabBar)

    // 下拉指示器只跟随真实的下拉手势：进入页面 / 切换区域等程序触发的加载
    // 由内容区的 LoadingState 呈现，避免页面自己"演"一次下拉刷新动画。
    LaunchedEffect(vm.isLoading, vm.planLoading, vm.isLoadingBooking) {
        if (!vm.isLoading && !vm.planLoading && !vm.isLoadingBooking) s.pullRefreshing = false
    }
    // 内容铺到顶栏下面，顶部留白放进列表；下拉指示器也从顶栏下面出来
    Box(Modifier.fillMaxSize()) {
        if (planLandscape) {
            LibraryLandscapeWorkspace(s, canRotate, onScan)
        } else {
            LibraryPortraitBody(s, topPadding, scrollBehavior, canRotate, loans, onFirstUseHintRead, reAuthenticate)
        }
        // 预约 / 操作结果只在这里出一次，点一下收起。竖屏平面图底部有座位条，结果改从地图顶上出
        val fromTop = s.planMode && !planLandscape
        ResultBanner(
            result = vm.bookingResult,
            onDismiss = { vm.bookingResult = null },
            fromTop = fromTop,
            modifier = if (fromTop) Modifier.align(Alignment.TopCenter).padding(top = topPadding + LocationBarHeight)
            else Modifier.align(Alignment.BottomCenter).then(aboveTabBar),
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
                    enabled = state == ConfirmState.Ready,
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
    BackHandler(enabled = pageVisible && cd != null) { s.confirmDialog = null }
    OverlayDialog(
        show = cd != null,
        title = "确认操作",
        summary = cd?.first,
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
                text = "确认",
                onClick = {
                    val act = cd?.second
                    s.confirmDialog = null
                    act?.invoke()
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary()
            )
        }
    }
}

/** 横屏工作台：座位图铺满主区域，筛选与已选座位放右侧边栏。 */
@Composable
private fun LibraryLandscapeWorkspace(
    s: LibraryPageState,
    canRotate: Boolean,
    onScan: ((onSeat: (LibraryFocus.Target) -> Unit) -> Unit)?,
) {
    val vm = s.vm
    val seatPlanUi = s.seatPlanUi
    val floorPairs = remember(s.campus) { s.campus.floorCodes.map { it to s.campus.floorLabel(it) } }
    // 推荐/扫码选座在横屏工作台下：直接选中并平滑聚焦到该座位
    val pick = vm.pendingPick
    LaunchedEffect(pick, vm.selectedAreaCode, vm.planLayout) {
        val seatId = pick?.seatId ?: return@LaunchedEffect
        if (vm.selectedAreaCode != pick.areaCode) return@LaunchedEffect
        val target = vm.planLayout?.seats?.firstOrNull { it.seatId == seatId } ?: return@LaunchedEffect
        seatPlanUi.selected.value = seatId
        seatPlanUi.sidebarCollapsed.value = false
        seatPlanUi.transform.focusOn(Offset(target.left + target.width / 2f, target.top + target.height / 2f))
        vm.pendingPick = null
    }
    SeatPlanLandscapeWorkspace(
        state = seatPlanUi,
        floors = floorPairs,
        selectedFloorCode = vm.selectedFloorCode,
        onSelectFloor = { vm.loadFloor(it) },
        floor = if (s.floorAreasOnPlan != null) vm.floorPlan else null,
        pickableAreas = s.areaCodes.toSet(),
        areaNames = vm.floorAreas,
        selectedAreaCode = vm.selectedAreaCode,
        areaName = s.selectedArea,
        freeText = s.freeText,
        onPickArea = vm::selectArea,
        layout = vm.planLayout,
        images = vm.planImages,
        loading = vm.planLoading || vm.isLoading,
        error = vm.planError ?: vm.errorMessage,
        onRetry = {
            // 楼层返回空区域时 selectedAreaCode 是空串，loadPlan 会直接返回、点了没反应；
            // 那种情况要和普通页面一样重新拉楼层
            if (vm.selectedAreaCode.isEmpty()) vm.reload()
            else vm.loadPlan(vm.selectedAreaCode, force = true)
        },
        onShowList = { vm.changeViewMode(VIEW_LIST) },
        favorites = vm.favorites,
        onToggleFavorite = vm::toggleFavorite,
        canBook = s.source.canBook,
        hasExistingBooking = s.hasActiveBooking,
        isBooking = vm.isBooking,
        onBook = { s.requestBook(it) },
        myBooking = vm.myBooking,
        isExpiredBooking = s.isExpiredBooking,
        onBookingAction = s::runBookingAction,
        onExitLandscape = if (canRotate) {
            { seatPlanUi.orientationOverride.value = PlanOrientation.ForcePortrait }
        } else null,
        sidebarHeaderActions = { LibrarySidebarActions(s, onScan) },
        modifier = Modifier.fillMaxSize(),
    )
}

/** 位置栏（楼层 + 区域）的大致高度：结果条从这下面出来。 */
private val LocationBarHeight = 104.dp

/**
 * 竖屏 / 宽屏的主体，从上到下：预约条（有预约才有）→ 位置栏（楼层 + 一行可横滑的区域）→ 内容。
 * 平面图模式下内容就是地图，铺满剩下的高度，页面本身不滚；预约按钮浮在地图底部，一直在屏幕上。
 * 列表模式下内容是可下拉刷新的座位网格。
 */
@Composable
private fun LibraryPortraitBody(
    s: LibraryPageState,
    topPadding: androidx.compose.ui.unit.Dp,
    scrollBehavior: CouiTopBarScrollBehavior,
    canRotate: Boolean,
    loans: List<Pair<String, String>>,
    onFirstUseHintRead: () -> Unit,
    reAuthenticate: (suspend () -> Unit)?,
) {
    val vm = s.vm
    Column(Modifier.fillMaxSize().padding(top = topPadding)) {
        LibraryStatusStrips(s, loans, onFirstUseHintRead)
        LibraryLocationBar(s)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                vm.errorMessage != null -> LibraryErrorBlock(s, reAuthenticate)
                s.planMode -> LibraryPlanArea(s, canRotate)
                else -> LibraryListArea(s, scrollBehavior)
            }
        }
    }
}

/** 平面图模式的内容区：地图铺满，推荐 / 扫码点过来的座位在这里选中并聚焦。 */
@Composable
private fun LibraryPlanArea(s: LibraryPageState, canRotate: Boolean) {
    val vm = s.vm
    val pick = vm.pendingPick
    LaunchedEffect(pick, vm.selectedAreaCode, vm.planLayout) {
        val seatId = pick?.seatId ?: return@LaunchedEffect
        if (vm.selectedAreaCode != pick.areaCode) return@LaunchedEffect
        val target = vm.planLayout?.seats?.firstOrNull { it.seatId == seatId } ?: return@LaunchedEffect
        s.seatPlanUi.selected.value = seatId
        s.seatPlanUi.transform.focusOn(target.center)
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
        isBooking = vm.isBooking,
        onBook = { s.requestBook(it) },
        canBook = s.source.canBook,
        hasExistingBooking = s.hasActiveBooking,
        // 整层图照全部矩形取景，只有开放的区域能点，楼梯、出口按钮不响应
        floor = if (s.floorAreasOnPlan != null) vm.floorPlan else null,
        pickableAreas = s.areaCodes.toSet(),
        showFloor = s.floorMapOpen,
        onPickArea = vm::selectArea,
        onDismissFloor = { s.floorMapOpen = false },
        onRefresh = s::refreshAll,
        onRequestLandscape = if (canRotate) {
            {
                // 再点一次退出横屏：窄横屏时工作台起不来，这里是唯一的返回入口
                s.seatPlanUi.orientationOverride.value =
                    if (s.seatPlanUi.orientationOverride.value == PlanOrientation.ForceLandscape) PlanOrientation.ForcePortrait
                    else PlanOrientation.ForceLandscape
            }
        } else null,
        state = s.seatPlanUi,
        barModifier = Modifier.tabContentBottomPadding().navigationBarsPadding(),
        modifier = Modifier.fillMaxSize(),
    )
}

/** 列表模式的内容区：下拉刷新 + 座位网格，第一行是「可用 / 收藏 / 全部」筛选。 */
@Composable
private fun LibraryListArea(s: LibraryPageState, scrollBehavior: CouiTopBarScrollBehavior) {
    val vm = s.vm
    AppPullToRefresh(
        isRefreshing = s.pullRefreshing,
        onRefresh = {
            s.pullRefreshing = true
            s.refreshAll()
        },
        scrollBehavior = scrollBehavior,
        topPadding = 0.dp,
        modifier = Modifier.fillMaxSize(),
    ) {
        val gridState = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
        com.xjtu.toolbox.ui.glass.ReportScrollPosition(gridState, scrollBehavior)
        val hasScopes = vm.seats.isNotEmpty()
        LibraryListPickEffect(s, gridState, header = if (hasScopes) 1 else 0)
        LazyVerticalGrid(
            state = gridState,
            columns = GridCells.Adaptive(minSize = 56.dp),
            contentPadding = tabContentPadding(PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp)),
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
                else -> items(s.visibleSeats, key = { it.seatId }) { seat ->
                    SeatChip(
                        seat = seat,
                        isBooking = vm.isBooking,
                        isFavorite = seat.seatId in vm.favorites,
                        highlighted = seat.seatId == s.highlightedSeat,
                        bookable = s.source.canBook,
                        onClick = { if (seat.available) s.requestBook(seat.seatId) },
                        onLongClick = { vm.toggleFavorite(seat.seatId) },
                    )
                }
            }
        }
    }
    // 下拉指示器只跟随真实的下拉手势；程序触发的加载由内容区自己呈现
    LaunchedEffect(vm.isLoading, vm.isLoadingBooking) {
        if (!vm.isLoading && !vm.isLoadingBooking) s.pullRefreshing = false
    }
}

/** 推荐里点的座位：区域加载出来后在列表里滚到并描边，预约仍要用户自己点。 */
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
        s.highlightedSeat = seatId
        gridState.animateScrollToItem(header + list.indexOfFirst { it.seatId == seatId })
        vm.pendingPick = null
    }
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

/**
 * 位置栏：楼层分段切换条 + 一行可横滑的区域按钮。区域按钮上直接写空座数，没空座的灰掉；
 * 平面图模式下有整层图时，行首多一个「整层」按钮，在地图上盖一层整层图点选。
 * 固定在内容上方不随内容滚，换区域不用先往上翻。
 */
@Composable
private fun LibraryLocationBar(s: LibraryPageState) {
    val vm = s.vm
    val campus = s.campus
    val floors = remember(campus) { campus.floorCodes.map { campus.floorLabel(it) } }
    Column(Modifier.fillMaxWidth()) {
        if (floors.size > 1) {
            AppSegmentedTabs(
                tabs = floors,
                selectedTabIndex = campus.floorCodes.indexOf(vm.selectedFloorCode).coerceAtLeast(0),
                onTabSelected = { index ->
                    s.floorMapOpen = false
                    campus.floorCodes.getOrNull(index)?.let { vm.loadFloor(it) }
                },
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
        }
        val codes = s.areaCodes
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val withFloorMap = s.planMode && s.floorAreasOnPlan != null
        // 选中的区域滚进视野（推荐、扫码、记忆恢复都可能选中排在后面的区域）；
        // 整层按钮晚到时也重算一次，不然新插在行首的它会被挤到屏幕外
        LaunchedEffect(vm.selectedAreaCode, codes, withFloorMap) {
            val i = codes.indexOf(vm.selectedAreaCode)
            if (i >= 0) listState.animateScrollToItem((i + (if (withFloorMap) 1 else 0) - 1).coerceAtLeast(0))
        }
        androidx.compose.foundation.lazy.LazyRow(
            state = listState,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            if (withFloorMap) item(key = "floor-map") {
                AreaChip(
                    text = "整层",
                    count = null,
                    selected = s.floorMapOpen,
                    empty = false,
                    icon = Icons.Default.Map,
                    onClick = { s.floorMapOpen = !s.floorMapOpen },
                )
            }
            items(codes.size, key = { codes[it] }) { i ->
                val code = codes[i]
                val stats = vm.areaStatsMap[code]
                AreaChip(
                    text = vm.floorAreas[code] ?: code,
                    count = stats?.available,
                    selected = code == vm.selectedAreaCode,
                    empty = stats != null && stats.available == 0,
                    onClick = {
                        s.floorMapOpen = false
                        vm.selectArea(code)
                    },
                )
            }
        }
    }
}

/** 区域按钮：名字 + 空座数；没空座写「满」并灰掉，选中的实心主色。 */
@Composable
private fun AreaChip(
    text: String,
    count: Int?,
    selected: Boolean,
    empty: Boolean,
    onClick: () -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector? = null,
) {
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val shape = RoundedCornerShape(50)
    Row(
        Modifier
            .clip(shape)
            .background(if (selected) primary else AppCardColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val fg = when {
            selected -> MiuixTheme.colorScheme.onPrimary
            empty -> muted
            else -> MiuixTheme.colorScheme.onSurface
        }
        if (icon != null) {
            Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(4.dp))
        }
        Text(text, style = MiuixTheme.textStyles.body2, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium, color = fg, maxLines = 1)
        if (count != null) {
            Spacer(Modifier.width(6.dp))
            Text(
                if (empty) "满" else "$count",
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Bold,
                color = when {
                    selected -> MiuixTheme.colorScheme.onPrimary.copy(alpha = 0.85f)
                    empty -> muted
                    else -> primary
                },
            )
        }
    }
}

/**
 * 地图上方的几条细条，都是有事才出现：首次使用提示、我的预约（带签到等操作）、上次座位推荐、当前借阅。
 * 每条一行高，不再是一叠大卡片把地图挤到屏幕外。
 */
@Composable
private fun LibraryStatusStrips(s: LibraryPageState, loans: List<Pair<String, String>>, onFirstUseHintRead: () -> Unit) {
    val vm = s.vm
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
    BookingStrip(s)
    if (loans.isNotEmpty()) LoansStrip(loans)
}

/** 一条细条的外形：圆角浅底，左图标，右边内容。 */
@Composable
private fun StripRow(
    tint: androidx.compose.ui.graphics.Color,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: (() -> Unit)? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val dark = LocalIsDarkTheme.current
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(lerp(AppCardColor, tint, if (dark) 0.16f else 0.08f))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .heightIn(min = 44.dp)
            .padding(start = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(10.dp))
        content()
    }
}

/**
 * 我的预约：一行写座号 · 区域 · 状态，右边是最常用的那个操作（签到等），其余（取消、离开）收进「⋯」。
 * 没预约时不占地方；查询失败时给一行「没查到，点一下重试」；没预约但有上次座位推荐时给一行推荐。
 */
@Composable
private fun BookingStrip(s: LibraryPageState) {
    val vm = s.vm
    val booking = vm.myBooking
    val primary = MiuixTheme.colorScheme.primary
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    when {
        booking != null -> StripRow(if (s.hasActiveBooking) primary else muted, Icons.Default.EventSeat) {
            Text(
                booking.seatId ?: "当前预约",
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            Text(
                listOfNotNull(booking.area, booking.statusText).joinToString(" · ", prefix = "  "),
                style = MiuixTheme.textStyles.footnote1,
                color = muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 这些全是写操作（签到 / 中途离开 / 中途返回 / 退座），本端做不到就一条都不画
            val actions = if (s.isExpiredBooking || !s.source.canBook) emptyList()
            else booking.actionUrls.filter { (label, _) -> "换座" !in label }.toList()
            val main = actions.firstOrNull { (label, _) -> "取消" !in label && "离开" !in label }
            val rest = actions - listOfNotNull(main).toSet()
            if (main != null) Button(
                onClick = { s.runBookingAction(main.first, main.second) },
                enabled = !vm.isBooking,
                colors = ButtonDefaults.buttonColors(color = primary.copy(alpha = 0.14f)),
                insideMargin = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                modifier = Modifier.height(32.dp),
            ) { Text(main.first, style = MiuixTheme.textStyles.footnote1, color = primary, fontWeight = FontWeight.Bold) }
            if (rest.isNotEmpty()) {
                var open by remember { mutableStateOf(false) }
                Box {
                    IconButton(onClick = { open = true }, enabled = !vm.isBooking, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.MoreHoriz, contentDescription = "更多预约操作", tint = muted)
                    }
                    AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        rest.forEach { (label, url) ->
                            com.xjtu.toolbox.ui.components.AppDropdownOption(
                                text = label,
                                selected = false,
                                onClick = { open = false; s.runBookingAction(label, url) },
                            )
                        }
                    }
                }
            } else Spacer(Modifier.width(6.dp))
        }
        !vm.myBookingKnown && vm.myBookingFailed -> StripRow(MiuixTheme.colorScheme.error, Icons.Default.EventSeat, onClick = vm::refreshMyBooking) {
            Text("预约状态没查到，点一下重试", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error, modifier = Modifier.weight(1f))
            if (vm.isLoadingBooking) CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp, modifier = Modifier.padding(end = 8.dp))
        }
        else -> vm.lastSeatHint?.let { hint ->
            StripRow(primary, Icons.Default.EventSeat) {
                Box(Modifier.weight(1f).padding(vertical = 6.dp)) { LastSeatHint(hint, onPick = { vm.pickSeat(hint.seat.areaCode, it) }) }
            }
        }
    }
}

/** 当前借阅：一行写本数和最近的到期日，点开看全部。 */
@Composable
private fun LoansStrip(loans: List<Pair<String, String>>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    StripRow(MiuixTheme.colorScheme.primary, Icons.AutoMirrored.Filled.MenuBook, onClick = { open = !open }) {
        Column(Modifier.weight(1f).padding(vertical = 8.dp).animateContentSize()) {
            Text(
                "在借 ${loans.size} 本 · ${loans.minByOrNull { it.second }?.second} 最先到期",
                style = MiuixTheme.textStyles.footnote1,
                color = muted,
                maxLines = 1,
            )
            if (open) loans.forEach { (title, due) ->
                Text("$title · $due 到期", style = MiuixTheme.textStyles.footnote1, maxLines = 2, modifier = Modifier.padding(top = 4.dp))
            }
        }
        Icon(Icons.Default.ExpandMore, contentDescription = if (open) "收起" else "展开", tint = muted, modifier = Modifier.padding(end = 6.dp).size(18.dp))
    }
}

/** 上次预约的座位推荐（#461）：可点的座位号点了在下方选中它。 */
@Composable
private fun LastSeatHint(hint: SeatSuggestion, onPick: (String) -> Unit) {
    val text = hint.hintText()
    val linkStyle = androidx.compose.ui.text.TextLinkStyles(
        androidx.compose.ui.text.SpanStyle(color = MiuixTheme.colorScheme.primary, fontWeight = FontWeight.Medium),
    )
    val annotated = androidx.compose.ui.text.buildAnnotatedString {
        append(text.summary)
        if (text.links.isNotEmpty() || text.tail.isNotEmpty()) append("，")
        append(text.lead)
        text.links.forEachIndexed { i, (label, seatId) ->
            if (i > 0) append("、")
            withLink(androidx.compose.ui.text.LinkAnnotation.Clickable(seatId, linkStyle) { onPick(seatId) }) { append(label) }
        }
        append(text.tail)
    }
    Text(
        annotated,
        style = MiuixTheme.textStyles.footnote1,
        color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
        modifier = Modifier.padding(top = 2.dp),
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
    /** 本端点一下能不能预约（见 [LibrarySource.canBook]）。 */
    bookable: Boolean,
    onClick: () -> Unit, onLongClick: () -> Unit,
    /** 从「上次预约」推荐里点过来的那个座位。 */
    highlighted: Boolean = false,
) {
    val bgColor = when {
        isFavorite && seat.available -> MiuixTheme.colorScheme.primaryVariant.copy(alpha = 0.15f)
        seat.available -> MiuixTheme.colorScheme.primary.copy(alpha = 0.08f)
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.08f)
    }
    val textColor = when {
        isFavorite && seat.available -> MiuixTheme.colorScheme.primaryVariant
        seat.available -> MiuixTheme.colorScheme.primary
        else -> MiuixTheme.colorScheme.onSurfaceVariantSummary.copy(alpha = 0.5f)
    }

    val press = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .pressScale(press, pressed = 0.9f)   // 按下缩一点再弹回，座位格摸起来是软的
            .squircleSurface(color = bgColor, cornerRadius = 10.dp)
            .then(if (highlighted) Modifier.border(1.5.dp, MiuixTheme.colorScheme.primary, RoundedCornerShape(10.dp)) else Modifier)
            .then(
                if (!isBooking)
                    Modifier.combinedClickable(
                        interactionSource = press,
                        indication = SinkFeedback(),
                        onClick = { if (bookable) onClick() },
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
