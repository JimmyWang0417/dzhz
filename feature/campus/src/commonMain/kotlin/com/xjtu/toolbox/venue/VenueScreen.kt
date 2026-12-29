package com.xjtu.toolbox.venue

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.controls.StripDay
import io.github.dzhz.ui.controls.DayStrip
import io.github.dzhz.ui.controls.SoftIcons
import io.github.dzhz.ui.controls.FillIcon
import io.github.dzhz.ui.controls.AppIconButton
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.SlotPicker
import io.github.dzhz.ui.theme.Corners
import io.github.dzhz.ui.surface.AppInsetColor
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.Box
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.animation.*
import io.github.dzhz.ui.motion.drillTransform
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.platform.showBriefMessage
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.page.AppTabPager
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.feedback.LoadingState
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.glass.LocalOnGlassBar
import io.github.dzhz.ui.glass.LocalPageGlassPresent
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.util.formatFixed
import com.xjtu.toolbox.util.todayOnCampus
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
/** 「功能说明」里支付那一句的默认值（`:app` 的内置浏览器写法）。 */
const val VENUE_PAY_HINT = "支付在内置浏览器里完成，登录一般自动通过" // l10n-ignore

/**
 * 体育场馆预订主页面。
 *
 * 流程：场馆列表 → 选择场馆 → 日期选择 + 时段网格 → 确认 → 滑动验证码 → 预订结果。
 *
 * 写路径（下单、验证码、支付、取消）由 [VenueSource.canBook] / `canCancel` 与 [SlideCaptchaHost]（null = 本端没有）封着，只读端整条不出现。
 */
@Composable
fun VenueScreen(
    /** 本端的取数 + 收藏（Android = `AppVenueSource`，Web = `CampusVenueApi`）。 */
    source: VenueSource,
    onBack: () -> Unit,
    /** 打开内置浏览器/浏览器：[url] 是第一站（站点登录页），[then] 是它之后要去的那一页（支付页）。 */
    onOpenBrowser: (url: String, then: String) -> Unit = { _, _ -> },
    /** 滑块验证码宿主槽位（见类 KDoc）：Android/桌面 = 各端宿主，只读端 = null。 */
    captchaHost: SlideCaptchaHost? = null,
    /**
     * 「功能说明」里支付那一句（正文，不带 `• ` 与换行）：默认值 = [VENUE_PAY_HINT]。
     *
     * 桌面实际用**系统浏览器**开、web 用**新标签页**开，两者都收不到回调 ⇒ 都不能说
     * 「内置浏览器」「登录自动通过」（那是 `:app` 的 WebView 才有的事）。
     */
    payHint: String = VENUE_PAY_HINT,
    /** 「功能说明」还没读过吗。 */
    showFirstUseHint: Boolean = false,
    onFirstUseHintRead: () -> Unit = {},
) {
    val authExpiry = LocalAuthExpiry.current
    val strings = CampusStrings.current
    val common = CommonStrings.current
    val vm: VenueViewModel = viewModel { VenueViewModel(source, pages = com.xjtu.toolbox.cache.savedPages(source)) }
    LaunchedEffect(vm) {
        vm.events.collect { event ->
            when (event) {
                // 会话失效：与校历/体测/成绩/校园卡同一条缝（:app 注入 AppLoginState.handleAuthExpired）
                VenueEvent.AuthExpired -> authExpiry.onAuthExpired(AppRoute.Venue, onBack)
                is VenueEvent.Message -> showBriefMessage(event.text)
            }
        }
    }

    val favoriteIds = vm.favoriteIds
    val canBook = source.canBook

    // 本地再记一份「读过了」：传进来的 showFirstUseHint 是组合那一刻的快照（宿主那份存储不是 State，
    // 用户点掉后它不会自己变），所以「切走了再切回来要不要再弹」以本地这份为准。
    var showHint by remember { mutableStateOf(showFirstUseHint) }

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var orderDetail by remember { mutableStateOf<OrderInfo?>(null) }
    var detailFromSaved by remember { mutableStateOf(false) }
    var cancelTarget by remember { mutableStateOf<OrderInfo?>(null) }
    com.xjtu.toolbox.ui.components.ReportToPidai(
        strings.venueTitle,
        hint = strings.venuePidaiHint,
        orbBottomClearance = {
            if (selectedTab == 0 && vm.page == VenuePage.SlotSelection && canBook && vm.selectedSlots.isNotEmpty()) 84.dp else 0.dp
        },
    ) {
        com.xjtu.toolbox.ui.components.pidaiSnapshot {
            if (selectedTab == 1) {
                filter(strings.venuePidaiFilterPage, strings.venueOrdersTitle)
                section(strings.venuePidaiSectionOrders, vm.orders.orEmpty(), max = 20) {
                    val first = it.details.firstOrNull()
                    strings.venuePidaiOrderLine(
                        it.venueName.ifBlank { strings.venuePidaiOrderFallback },
                        first?.date.orEmpty(),
                        first?.timeSlot.orEmpty(),
                        it.localizedStatusText(strings),
                        it.price,
                    )
                }
            } else if (vm.page == VenuePage.SlotSelection && vm.selectedVenue != null) {
                filter(strings.venuePidaiFilterVenue, vm.selectedVenue?.name)
                filter(strings.busPidaiFilterDate, vm.selectedDate.toString())
                val free = vm.availableSlots.filter { it.isAvailable }
                section(strings.venuePidaiSectionSlots, free, max = 30) {
                    strings.venuePidaiSlotLine(it.timeSlot, it.areaName, it.surplus, it.allCount, it.price)
                }
            } else {
                filter(strings.venuePidaiFilterPage, strings.venueTitle)
                section(strings.venuePidaiSectionVenues, vm.venues, max = 25) {
                    val fav = if (it.id in vm.favoriteIds) strings.venuePidaiFavTag else ""
                    "${it.name}$fav${it.address?.let { a -> "｜$a" }.orEmpty()}"
                }
            }
        }
    }

    fun pay(orderId: String) {
        if (vm.beginPayment(orderId)) onOpenBrowser(source.browserLoginUrl, source.paymentUrl(orderId))
    }

    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    // 和顶栏同级：选时段时场馆列表离开组合，返回后列表位置要和仍折叠着的顶栏对得上
    val venueGridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
    // 「场馆预订」「我的订单」两个顶层标签共用的选中回调：标签行点击、
    // 翻页器滑动停稳都会走这里，切到「我的订单」时顺带首次拉一页。
    val onSelectTab: (Int) -> Unit = { index ->
        selectedTab = index
        if (index == 1) vm.loadOrdersOnce()
    }
    val navigateBack: () -> Unit = {
        when {
            selectedTab == 1 -> selectedTab = 0
            vm.page == VenuePage.SlotSelection -> vm.closeVenue()
            else -> onBack()
        }
    }
    val pageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
    val resumed = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateAsState().value ==
        androidx.lifecycle.Lifecycle.State.RESUMED
    val visible = pageVisible.value
    LaunchedEffect(vm, visible, resumed) { vm.refreshAfterPayment(visible, resumed) }
    BackHandler(enabled = visible && (selectedTab == 1 || vm.page == VenuePage.SlotSelection), onBack = navigateBack)
    PageScaffold(
        title = if (selectedTab == 1) strings.venueOrdersTitle else when (vm.page) {
            VenuePage.VenueList -> strings.venueTitle
            VenuePage.SlotSelection -> vm.selectedVenue?.name ?: strings.venueSelectSlotTitle
        },
        largeTitle = if (selectedTab == 1) strings.venueOrdersTitle else when (vm.page) {
            VenuePage.VenueList -> strings.venueTitle
            VenuePage.SlotSelection -> vm.selectedVenue?.name ?: strings.venueSelectSlotTitle
        },
        subtitle = when {
            selectedTab == 1 -> com.xjtu.toolbox.cache.savedSubtitle(vm.ordersSavedAt, updating = vm.ordersLoading)
            vm.page == VenuePage.VenueList -> com.xjtu.toolbox.cache.savedSubtitle(vm.venuesSavedAt, updating = vm.venueLoading || vm.venueRefreshing)
            else -> null
        },
        scrollBehavior = scrollBehavior,
        onBack = navigateBack,
        // 选日期挂在顶栏里，和顶栏一起做一整块玻璃，列表从它下面滚过去；
        // 「场馆预订 / 我的订单」
        bottomContent = {
            CompositionLocalProvider(LocalOnGlassBar provides LocalPageGlassPresent.current) {
                Column {
                    io.github.dzhz.ui.page.DockedPageTabs(
                        tabs = listOf(strings.venueTitle, strings.venueOrdersTitle),
                        selectedTabIndex = selectedTab,
                        onTabSelected = onSelectTab,
                    )
                    // 选时段时的日期条。放在下拉刷新外面，避免和横向选日抢手势
                    val venue = vm.selectedVenue
                    AnimatedVisibility(
                        visible = selectedTab == 0 && vm.page == VenuePage.SlotSelection && venue != null,
                    ) {
                        if (venue != null) {
                            DateSelector(
                                selectedDate = vm.selectedDate,
                                onDateChange = vm::selectDate,
                                bookableDays = venue.bookableDays,
                            )
                        }
                    }
                }
            }
        },
    ) { body ->

        // 首次使用改为列表内非阻塞提示横幅，不再弹窗拦截首屏
        val effectivePayHint = if (payHint == VENUE_PAY_HINT) strings.venuePayHint else payHint
        val hintSummary = remember(canBook, source.canCancel, effectivePayHint, strings) {
            if (canBook) {
                strings.venueHintBookable(effectivePayHint)
            } else {
                strings.venueHintReadonly(if (source.canCancel) strings.venueHintReadonlyCancel else "")
            }
        }
        // 选时段时底部是确认预订的操作条，切换条先收起
        Box(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                
                
        ) {
            // 列表各自把 body.top 放进 contentPadding，底部让出悬浮切换条（tabContentPadding）
            AppTabPager(
                pageCount = 2,
                selectedTabIndex = selectedTab,
                onTabSelected = onSelectTab,
                modifier = Modifier.weight(1f).fillMaxWidth(),
                // 「场馆预订」栏内部还有一层「场馆列表 → 选时段」的子导航；
                // 只在停在场馆列表时允许横滑切顶层标签，选时段中途横滑容易和
                // 返回按钮的语义（回到场馆列表）打架，所以关掉。
                swipeEnabled = vm.page == VenuePage.VenueList,
            ) { tabPage ->
                if (tabPage == 1) {
                    VenueOrdersContent(
                        orders = vm.orders,
                        isLoading = vm.ordersLoading,
                        isLoadingMore = vm.ordersLoadingMore,
                        error = vm.ordersError,
                        hasMore = vm.ordersHasMore,
                        onRetry = { vm.loadOrders(reset = true) },
                        onRefresh = { vm.loadOrders(reset = true) },
                        onLoadMore = { vm.loadOrders(reset = false) },
                        onDetail = { orderDetail = it; detailFromSaved = vm.ordersSavedAt != null },
                        onCancel = { cancelTarget = it },
                        onPay = { pay(it.orderId) },
                        // 只读端不画这两个按钮（点了必然失败）：见 :core VenueSource 的 KDoc
                        // 显示着上次的订单时也不画：可能已经付了、取消了
                        canPay = canBook && vm.ordersSavedAt == null,
                        canCancel = source.canCancel && vm.ordersSavedAt == null,
                        modifier = Modifier.fillMaxSize(),
                        scrollBehavior = scrollBehavior,
                        topPadding = body.top,
                    )
                } else {
                    val seeThrough = io.github.dzhz.ui.motion.drillSeeThrough()
                    io.github.dzhz.ui.motion.SharedAnimatedContent(
                        targetState = vm.page,
                        modifier = Modifier.fillMaxSize(),
                        // 场馆列表 → 选时段是进下一层：和 App 子页面同一套标准推入
                        transitionSpec = {
                            drillTransform(
                                if (initialState == VenuePage.SlotSelection) 1 else 0,
                                if (targetState == VenuePage.SlotSelection) 1 else 0,
                                seeThrough,
                            )
                        },
                        onBack = if (vm.page == VenuePage.SlotSelection) vm::closeVenue else null,
                        label = "VenuePage"
                    ) { page ->
                        when (page) {
                            VenuePage.VenueList -> VenueListContent(
                                venues = vm.venues,
                                isLoading = vm.venueLoading,
                                isRefreshing = vm.venueRefreshing,
                                error = vm.venueError,
                                onRetry = { vm.loadVenues() },
                                onRefresh = { vm.loadVenues(silent = true) },
                                onVenueSelected = vm::openVenue,
                                favoriteIds = favoriteIds,
                                onToggleFavorite = vm::toggleFavorite,
                                gridState = venueGridState,
                                showHint = showHint,
                                hintText = hintSummary,
                                onDismissHint = {
                                    showHint = false
                                    onFirstUseHintRead()
                                },
                                modifier = Modifier.fillMaxSize(),
                                scrollBehavior = scrollBehavior,
                                topPadding = body.top,
                            )

                            VenuePage.SlotSelection -> SlotSelectionContent(
                                availableSlots = vm.availableSlots,
                                selectedSlots = vm.selectedSlots,
                                onToggleSlot = vm::toggleSlot,
                                isLoading = vm.slotsLoading,
                                isRefreshing = vm.slotsRefreshing,
                                error = vm.slotsError,
                                onRetry = { vm.loadSlots() },
                                onRefresh = { vm.loadSlots(silent = true) },
                                onConfirm = vm::startBooking,
                                // 只读端时段格子一律不可选（见类 KDoc）
                                selectable = canBook,
                                modifier = Modifier.fillMaxSize(),
                                scrollBehavior = scrollBehavior,
                                topPadding = body.top,
                            )
                        }
                    }
                }
            }
        }
        }


        // ─── 确认并滑动验证（合并原“确认预订”与“滑动验证”两步弹窗）───
        val host = captchaHost
        if (vm.showCaptcha && canBook && host != null) {
            val captchaPageVisible = io.github.dzhz.ui.page.LocalPageVisible.current
            BackHandler(enabled = captchaPageVisible.value, onBack = vm::closeCaptcha)
            RoundDialog(
                title = strings.venueCaptchaDialogTitle,
                summary = if (vm.selectedSlots.isNotEmpty()) {
                    strings.venueCaptchaSummary(vm.selectedSlots.size, money2(vm.selectedSlots.sumOf { it.price }))
                } else null,
                show = true,
                onDismissRequest = vm::closeCaptcha,
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    when {
                        vm.bookingInProgress || vm.bookingSubmitted -> LoadingState(strings.venueBookingProgress)
                        vm.captchaLoading -> LoadingState(strings.venueCaptchaLoading)
                        vm.captchaError != null -> {
                            ErrorState(vm.captchaError.orEmpty(), onRetry = vm::startBooking, compact = true)
                        }
                        vm.captchaData != null -> {
                            val captcha = vm.captchaData!!
                            vm.captchaNotice?.let { notice ->
                                Text(
                                    notice,
                                    color = DzhzTheme.colors.muted,
                                    style = DzhzTheme.type.note
                                )
                                Spacer(Modifier.height(8.dp))
                            }
                            // 滑块宿主槽位：Android 传 `VenueSlideCaptchaHost`（画滑块、拖动产出
                            // 一条 SliderResult），桌面传 `DesktopSlideCaptchaHost`（同一条路径）
                            host.CaptchaView(captcha, vm::submitBooking)
                            Spacer(Modifier.height(8.dp))
                            io.github.dzhz.ui.controls.TextLink(text = strings.venueCaptchaReload, onClick = vm::reloadCaptcha)
                        }
                    }
                }
            }
        }

        // ─── 预订结果弹窗（只读端进不来：没有可用的下单入口）───
        vm.bookingResult?.let { result ->
            BackHandler { vm.dismissResult() }
            RoundDialog(
                title = when {
                    result.success -> CampusStrings.current.venueResultSuccess
                    result.outcomeUnknown -> CampusStrings.current.venueScreenBookingStatusPending
                    else -> CampusStrings.current.venueResultFailed
                },
                show = true,
                onDismissRequest = { vm.dismissResult() },
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (result.success) {
                        io.github.dzhz.ui.motion.DrawCheckmark(size = 56.dp)
                        Text(result.message, style = DzhzTheme.type.small, textAlign = TextAlign.Center)
                        if (result.orderId != null) {
                            Text(strings.venueResultOrderId(result.orderId!!), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
                        }
                        if (result.price > 0) {
                            Text(strings.venueResultAmount(money1(result.price)), style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, color = DzhzTheme.colors.accent)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (result.price > 0) strings.venueResultNeedPay else strings.venueResultSubmitted,
                            style = DzhzTheme.type.note,
                            color = if (result.price > 0) DzhzTheme.colors.danger
                                    else DzhzTheme.colors.muted,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                    } else {
                        Icon(
                            Icons.Default.Warning,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp),
                            tint = DzhzTheme.colors.danger
                        )
                        Text(result.message, style = DzhzTheme.type.small, textAlign = TextAlign.Center, color = DzhzTheme.colors.danger)
                    }
                    Spacer(Modifier.height(8.dp))
                    if (canBook && result.success && result.orderId != null && result.price > 0) {
                        PillButton(
                            text = CampusStrings.current.venueGoPay,
                            onClick = { pay(result.orderId!!) },
                            modifier = Modifier.fillMaxWidth(),
                            primary = true
                        )
                    }
                    PillButton(
                        text = if (result.outcomeUnknown) CampusStrings.current.venueScreenViewOrders else CampusStrings.current.ok,
                        onClick = {
                            vm.dismissResult()
                            if (result.outcomeUnknown) onSelectTab(1)
                        },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // ─── 订单详情 ───
        orderDetail?.let { order ->
            // 本端能不能支付/取消：只读端这两条都不画（订单模型自己的 canPay/canCancel 只说明
            // 「服务端允不允许」，不代表「这一端做得到」）
            // 从上次的列表点开的也一样：等订单更新了，按更新后的状态决定
            // 刚取到的列表点开的，刷新后不在第一页里也还按它自己的
            val fresh = vm.orders?.firstOrNull { it.orderId == order.orderId }.takeIf { vm.ordersSavedAt == null }
                ?: order.takeIf { !detailFromSaved }
            val canPay = canBook && fresh?.canPay == true
            val canCancel = source.canCancel && fresh?.canCancel == true &&
                !order.hasStarted(com.xjtu.toolbox.ui.rememberCampusNow())
            BackHandler { orderDetail = null }
            RoundSheet(
                halfFirst = false,
                title = strings.venueOrderDetailTitle,
                show = true,
                onDismissRequest = { orderDetail = null }
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val cs = DzhzTheme.colors
                    // 场馆 + 状态
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            order.venueName.ifBlank { strings.venueOrderDefaultTitle },
                            modifier = Modifier.weight(1f),
                            style = DzhzTheme.type.body,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        )
                        VenueOrderStatus(order)
                    }
                    // 场地明细一块：每行「日期 时段 场地」+ 价格，合计压在下面
                    SolidCard(Modifier.fillMaxWidth(), color = AppInsetColor, corner = Corners.Block, padding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (order.details.isEmpty()) {
                            Text(strings.venueOrderNoDetails, style = DzhzTheme.type.note, color = cs.muted)
                        } else {
                            order.details.forEach { detail ->
                                val line = listOf(detail.date, detail.timeSlot, detail.areaName)
                                    .filter { it.isNotBlank() }.joinToString("  ")
                                Row(Modifier.fillMaxWidth()) {
                                    Text(line.ifBlank { strings.venueOrderDetailFallback }, modifier = Modifier.weight(1f), style = DzhzTheme.type.small)
                                    Text("¥${money2(detail.price)}", style = DzhzTheme.type.small, color = cs.muted)
                                }
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(strings.venueOrderTotal, modifier = Modifier.weight(1f), style = DzhzTheme.type.small, color = cs.muted)
                            Text("¥${money2(order.price)}", style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
                        }
    }
}
                    // 订单号、下单时间是备查信息，放小字
                    Text(
                        strings.venueOrderMeta(order.orderId, if (order.createdAt.isNotBlank()) strings.venueOrderCreatedLine(order.createdAt) else ""),
                        style = DzhzTheme.type.note,
                        color = cs.muted,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (canCancel) PillButton(CampusStrings.current.venueCancelOrder, { orderDetail = null; cancelTarget = order }, Modifier.weight(1f), danger = true, tonal = true)
                        if (canPay) PillButton(CampusStrings.current.venueGoPay, { orderDetail = null; pay(order.orderId) }, Modifier.weight(1f), primary = true)
                    }
                }
            }
        }

        // ─── 取消确认 ───
        cancelTarget?.let { order ->
            RoundDialog(
                show = true, title = strings.venueCancelDialogTitle(order.orderId), summary = strings.venueCancelDialogSummary,
                onDismissRequest = { if (!vm.orderActionLoading) cancelTarget = null },
            ) {
                DialogButtons(strings.venueCancelOrder, { cancelTarget = null; vm.cancelOrder(order) }, cancel = common.back, onCancel = { cancelTarget = null }, danger = true)
            }
        }
    }
}

// ─── 金额格式 ───
// 不跨切片 import `card` 包的同名金额助手，这里留三行本地包装。

/** `"%.2f".format(value)` —— 金额两位小数（`VenueOrders.kt` 的订单卡也用，所以是 internal）。 */
internal fun money2(value: Double): String = formatFixed(value, 2)

/** `"%.1f".format(value)` —— 金额一位小数。 */
internal fun money1(value: Double): String = formatFixed(value, 1)

/** `"%.0f".format(value)` —— 金额取整（时段那一行的「¥9」）。 */
internal fun money0(value: Double): String = formatFixed(value, 0)

// ─── 场馆列表页 ───
@Composable
private fun VenueListContent(
    venues: List<Venue>,
    isLoading: Boolean,
    isRefreshing: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onVenueSelected: (Venue) -> Unit,
    favoriteIds: Set<Int>,
    onToggleFavorite: (Venue) -> Unit,
    gridState: androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridState,
    showHint: Boolean,
    hintText: String,
    onDismissHint: () -> Unit,
    modifier: Modifier = Modifier,
    scrollBehavior: GlassTopBarScrollBehavior,
    /** 玻璃顶栏（含标签行）的高度，放进列表顶部留白。 */
    topPadding: Dp = 0.dp,
) {
    val strings = CampusStrings.current
    val sortedVenues = remember(venues, favoriteIds) {
        venues.sortedByDescending { it.id in favoriteIds }
    }

    DropRefresh(
        refreshing = isRefreshing,
        onRefresh = onRefresh,
        scrollBehavior = scrollBehavior,
        topPadding = topPadding,
        modifier = modifier.fillMaxSize(),
    ) {
    when {
        isLoading && venues.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { SkeletonList(Modifier.fillMaxSize(), rowHeight = 112.dp) }
        error != null && venues.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { ErrorState(message = error, onRetry = onRetry, modifier = Modifier.fillMaxSize()) }
        sortedVenues.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { EmptyState(title = strings.venueEmptyVenues, modifier = Modifier.fillMaxSize()) }
        // 宽屏场馆卡分两三列（见 AdaptiveCardGrid）
        else -> AdaptiveCardGrid(
            state = gridState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + topPadding, bottom = 8.dp),
            spacing = 8.dp,
        ) {
            if (showHint) {
                fullLineItem(key = "venue_hint") {
                    NoticeBar(
                        visible = true,
                        title = strings.venueHintTitle,
                        text = hintText,
                        onClose = onDismissHint,
                    )
                }
            }
            items(sortedVenues, key = { it.id }) { venue ->
                VenueCard(
                    venue = venue,
                    isFavorite = venue.id in favoriteIds,
                    onClick = { onVenueSelected(venue) },
                    onToggleFavorite = { onToggleFavorite(venue) }
                )
            }
        }
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VenueCard(
    venue: Venue,
    isFavorite: Boolean,
    onClick: () -> Unit,
    onToggleFavorite: () -> Unit,
) {
    SolidCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val primary = DzhzTheme.colors.accent
            IconTile(Icons.Default.Place, primary, size = 40.dp)
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    venue.name,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val address = venue.address
                if (!address.isNullOrBlank()) {
                    Text(
                        address,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
            AppIconButton(onToggleFavorite) { FillIcon(SoftIcons.Star, isFavorite, if (isFavorite) CampusStrings.current.venueFavRemove else CampusStrings.current.venueFavAdd) }
        }
    }
}

// ─── 时段选择页 ───
@Composable
private fun SlotSelectionContent(
    availableSlots: List<AreaSlot>,
    selectedSlots: Set<AreaSlot>,
    onToggleSlot: (AreaSlot) -> Unit,
    isLoading: Boolean,
    isRefreshing: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onConfirm: () -> Unit,
    /** 本端能不能勾选时段（[VenueSource.canBook]）。 */
    selectable: Boolean,
    modifier: Modifier = Modifier,
    scrollBehavior: GlassTopBarScrollBehavior,
    /** 玻璃顶栏（含标签行、日期条）的高度，放进列表顶部留白。日期条在顶栏里，见 VenueScreen。 */
    topPadding: Dp = 0.dp,
) {
    val strings = CampusStrings.current
    Column(modifier = modifier.fillMaxSize()) {
        DropRefresh(
            refreshing = isRefreshing,
            onRefresh = onRefresh,
            scrollBehavior = scrollBehavior,
            topPadding = topPadding,
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
        when {
            isLoading -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { LoadingState(message = strings.venueSlotsLoading, modifier = Modifier.fillMaxSize()) }
            error != null && availableSlots.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { ErrorState(message = error, onRetry = onRetry, modifier = Modifier.fillMaxSize()) }
            availableSlots.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { EmptyState(title = strings.venueSlotsEmptyTitle, subtitle = strings.venueSlotsEmptySubtitle, modifier = Modifier.fillMaxSize()) }
            else -> {
                // 按时段分组（同一时段可能有多个场地）
                val slotsByTime = remember(availableSlots) {
                    // 按时段字符串排序
                    availableSlots.groupBy { it.timeSlot }.toList().sortedBy { it.first }
                }

                // 宽屏一个时间段一张卡，分两三列（见 AdaptiveCardGrid）
                AdaptiveCardGrid(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp + topPadding, bottom = 8.dp),
                    spacing = 12.dp,
                ) {
                    slotsByTime.forEach { (timeSlot, slots) ->
                        item(key = timeSlot) {
                            TimeSlotGroup(
                                timeSlot = timeSlot,
                                slots = slots,
                                selectedSlots = selectedSlots,
                                onToggleSlot = onToggleSlot,
                                selectable = selectable,
                            )
                        }
                    }
                    // 底部留白给确认按钮
                    fullLineItem { Spacer(Modifier.height(72.dp)) }
                }
            }
        }
        }

        // 底部确认栏（只读端整条不出现：既然一个格子都勾不上，这栏也永远没有内容可确认）
        AnimatedVisibility(
            visible = selectable && selectedSlots.isNotEmpty(),
            enter = slideInVertically(initialOffsetY = { it }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it }) + fadeOut()
        ) {
            SolidCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            strings.venueSelectedCount(selectedSlots.size),
                            style = DzhzTheme.type.small,
                            fontWeight = FontWeight.Medium
                        )
                        val totalPrice = selectedSlots.sumOf { it.price }
                        Text(
                            "${strings.venueOrderTotal} ¥${money1(totalPrice)}",
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.accent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    PillButton(strings.venueConfirmBooking, onClick = onConfirm, primary = true)
                }
            }
        }
    }
}

// ─── 日期选择器 ───
@Composable
private fun DateSelector(
    selectedDate: LocalDate,
    onDateChange: (LocalDate) -> Unit,
    // 含今天的总天数，不同场馆并不一样
    bookableDays: Int,
) {
    val strings = CampusStrings.current
    val today = remember { todayOnCampus() }
    val dates = remember(bookableDays) { (0 until bookableDays).map { today.plus(it, DateTimeUnit.DAY) } }
    val dayNames = remember(bookableDays, strings) {
        (0 until bookableDays).map { offset ->
            when (offset) {
                0 -> strings.dayToday
                1 -> strings.dayTomorrow
                2 -> strings.dayDayAfterTomorrow
                else -> com.xjtu.toolbox.util.weekdayZh(today.plus(offset, DateTimeUnit.DAY).dayOfWeek.ordinal + 1)
            }
        }
    }

    val days = remember(dayNames, dates) { dates.mapIndexed { i, d -> StripDay(dayNames[i], "${d.day}", if (i == 0 || d.day == 1) "${d.month.ordinal + 1} 月" else "") } } // l10n-ignore
    DayStrip(days, dates.indexOf(selectedDate).coerceAtLeast(0), { onDateChange(dates[it]) }, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
}


// ─── 时段分组卡片 ───
@Composable
private fun TimeSlotGroup(
    timeSlot: String,
    slots: List<AreaSlot>,
    selectedSlots: Set<AreaSlot>,
    onToggleSlot: (AreaSlot) -> Unit,
    /** 见 [SlotSelectionContent] 的 `selectable`。 */
    selectable: Boolean,
) {
    SolidCard(Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            // 时段 + 剩几块场地 + 价格
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    timeSlot,
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    color = DzhzTheme.colors.ink
                )
                Spacer(Modifier.width(8.dp))
                val ended = slots.firstOrNull()?.hasEnded(com.xjtu.toolbox.ui.rememberCampusNow()) == true
                val free = slots.count { it.isAvailable }
                val strings = CampusStrings.current
                Text(
                    if (ended) strings.venueSlotEnded else if (free > 0) strings.venueSlotFree(free) else strings.venueSlotFull,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    modifier = Modifier.weight(1f),
                )
                val price = slots.firstOrNull()?.price ?: 0.0
                Tag("¥${money0(price)}")
            }
            Spacer(Modifier.height(12.dp))

            // 场地网格
            val now = com.xjtu.toolbox.ui.rememberCampusNow()
            @OptIn(ExperimentalLayoutApi::class)
            SlotPicker(
                slots.map { it.areaName }, { slots[it] in selectedSlots }, { onToggleSlot(slots[it]) },
                // 结束时间不晚于此刻的时段不再允许预订
                isTaken = { !(selectable && slots[it].isAvailable && !slots[it].hasEnded(now)) },
            )
        }
    }
}
