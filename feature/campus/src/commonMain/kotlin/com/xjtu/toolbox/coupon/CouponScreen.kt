package com.xjtu.toolbox.coupon

import androidx.compose.foundation.layout.Arrangement
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.controls.IconTile
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.media.PictureState
import io.github.dzhz.ui.media.PictureBox
import io.github.dzhz.ui.feedback.LoadingArc
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.glass.PageScaffold
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.FullPageState
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.dzhz.ui.adaptive.fullLineItem
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ConfirmationNumber
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.outlined.ConfirmationNumber
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.xjtu.toolbox.auth.LocalAuthExpiry
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.platform.decodeImageFull
import com.xjtu.toolbox.nav.AppRoute
import io.github.dzhz.ui.glass.rememberGlassTopAppBarScrollBehavior

/** 加餐券：四个分类的分段页签 + 瀑布流券卡 + 领取，翻页触底自动加载。 */
@Composable
fun CouponScreen(
    /** 本端的取数（Android / 桌面 = `:data` 的 `AppCouponSource`；serve 模式 = `:shared:network` 的 `CampusCouponApi`）。 */
    source: CouponSource,
    onBack: () -> Unit,
    /** 首页摘要回写（见 [CouponViewModel.onSummary]）：Android = `HomeStats.push(…, AppRoute.Coupon, …)` ；桌面/Web 没有那份首页摘要⇒ 默认空实现。 */
    onSummary: (summary: String, detail: String?, count: Int?) -> Unit = { _, _, _ -> },
) {
    val authExpiry = LocalAuthExpiry.current
    val vm: CouponViewModel = viewModel(key = "coupon") { CouponViewModel(source, com.xjtu.toolbox.cache.savedPages(source), onSummary) }
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.Coupon, hasContent = { vm.records.isNotEmpty() }, onBack) } }
    val scrollBehavior = rememberGlassTopAppBarScrollBehavior()
    val selectedFilter = vm.filter

    val strings = CampusStrings.current
    val common = CommonStrings.current
    PageScaffold(
        title = strings.couponTitle,
        subtitle = com.xjtu.toolbox.cache.savedSubtitle(vm.savedAt, updating = vm.isLoading || vm.isRefreshing),
        onBack = onBack,
        scrollBehavior = scrollBehavior,
        bottomContent = {
            io.github.dzhz.ui.page.DockedPageTabs(
                tabs = CouponFilter.entries.map { it.localizedLabel(strings) },
                selectedTabIndex = CouponFilter.entries.indexOf(selectedFilter),
                onTabSelected = { vm.selectFilter(CouponFilter.entries[it]) },
            )
        },
    ) { page ->
        // 分类切换
        Box(Modifier.fillMaxSize()) {
        // 宽屏不再整页限宽 720：券卡分两三列铺开，只有标签行还限宽居中
        Column(
            Modifier
                
                
                .fillMaxSize()
        ) {
            DropRefresh(
                refreshing = vm.isRefreshing,
                onRefresh = vm::refresh,
                scrollBehavior = scrollBehavior,
                // 下拉指示器从玻璃顶栏（含标签行）下面出来
                topPadding = page.top,
                modifier = Modifier.fillMaxSize(),
            ) {
                // 四个分类左右滑动切换，和别的分段标签页一样用 AppTabPager。
                // 列表只有当前分类那一份（切分类时重新请求），所以滑动途中露出来的相邻页先显示加载中，
                // 停稳、定下分类以后 LaunchedEffect(selectedFilter) 去拉它的数据。
                val filterIndex = CouponFilter.entries.indexOf(selectedFilter)
                io.github.dzhz.ui.page.AppTabPager(
                    pageCount = CouponFilter.entries.size,
                    selectedTabIndex = filterIndex,
                    onTabSelected = { vm.selectFilter(CouponFilter.entries[it]) },
                    modifier = Modifier.fillMaxSize(),
                ) { tabPage ->
                when {
                    tabPage != filterIndex -> SkeletonList(Modifier.fillMaxSize().padding(top = page.top), rowHeight = 96.dp)
                    vm.isLoading && vm.savedAt == null -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) {
                        SkeletonList(Modifier.fillMaxSize(), rowHeight = 96.dp)
                    }
                    vm.errorMessage != null && vm.savedAt == null -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) {
                        ErrorState(
                            message = vm.errorMessage ?: common.loadFailed,
                            onRetry = { vm.load() },
                            modifier = Modifier.fillMaxSize(),
                            icon = Icons.Default.ErrorOutline
                        )
                    }
                    vm.records.isEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = page.top)) {
                        EmptyState(
                            title = selectedFilter.localizedEmptyTitle(strings),
                            subtitle = strings.couponEmptySubtitle,
                            icon = Icons.Outlined.ConfirmationNumber,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    else -> CouponList(
                        source = source,
                        records = vm.records,
                        canReceive = source.canActivate,
                        // 显示着上次的时先占着位置、不能点：取到新的以后按钮不会突然冒出来把卡片撑高
                        receiveEnabled = vm.savedAt == null,
                        total = vm.total,
                        filter = selectedFilter,
                        statusMessage = vm.statusMessage,
                        receivingIds = vm.receivingIds,
                        onReceive = vm::receive,
                        isLoadingMore = vm.isLoadingMore,
                        isReloading = vm.isReloading,
                        // 翻页失败时停止自动加载，否则会对着挂掉的接口无限重试
                        loadMoreError = vm.loadMoreError,
                        onLoadMore = vm::loadMore,
                        topPadding = page.top,
                    )
                }
                }
            }
        }
        }
    }
}

@Composable
private fun CouponList(
    source: CouponSource,
    records: List<CouponRecord>,
    total: Int,
    isLoadingMore: Boolean,
    isReloading: Boolean,
    loadMoreError: String?,
    onLoadMore: () -> Unit,
    filter: CouponFilter,
    statusMessage: String?,
    /** 本端能不能真领取（见 [CouponSource.canActivate]）；透给券卡。 */
    canReceive: Boolean,
    receiveEnabled: Boolean,
    receivingIds: Set<String>,
    onReceive: (CouponRecord) -> Unit,
    /** 玻璃顶栏（含标签行）的高度，放进列表顶部留白。 */
    topPadding: androidx.compose.ui.unit.Dp = 0.dp,
) {
    val leftAmount = records.sumOf { it.leftAmountFen }
    val hasMore = records.size < total && loadMoreError == null
    val listState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()

    // 接近底部（还剩 3 项可见）时自动取下一页，避免用户反复点按钮。
    // hasMore 是普通局部值而非 State，必须作为 key，否则闭包会一直读到首次组合时的旧值。
    val shouldLoadMore by remember(hasMore) {
        derivedStateOf {
            if (!hasMore) return@derivedStateOf false
            // 瀑布流里可见项不一定按下标排好，取最大的下标
            val lastVisible = listState.layoutInfo.visibleItemsInfo.maxOfOrNull { it.index } ?: return@derivedStateOf false
            lastVisible >= listState.layoutInfo.totalItemsCount - 3
        }
    }
    // 重新拉第一页期间不翻页，拉完还在底部就接着翻
    LaunchedEffect(shouldLoadMore, isLoadingMore, isReloading) {
        if (shouldLoadMore && !isLoadingMore && !isReloading) onLoadMore()
    }

    // 宽屏券卡分两三列（见 AdaptiveCardGrid），汇总卡和翻页提示横跨全宽
    io.github.dzhz.ui.adaptive.AdaptiveCardGrid(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        spacing = 10.dp,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp + topPadding, bottom = 12.dp)
    ) {
        fullLineItem {
            CouponSummaryCard(
                total = total,
                filter = filter,
                leftAmountFen = leftAmount,
                statusMessage = statusMessage
            )
        }
        items(records, key = { it.showCardId.ifBlank { it.sendId } }) { coupon ->
            CouponRecordCard(
                source = source,
                coupon = coupon,
                canReceive = canReceive,
                receiveEnabled = receiveEnabled,
                filter = filter,
                isReceiving = coupon.showCardId in receivingIds,
                onReceive = onReceive
            )
        }
        // 触底自动加载，不再让用户一页一页点"加载更多"。
        // 正常情况只显示一个轻量指示器；只有翻页失败时才需要用户介入重试。
        if (hasMore) {
            fullLineItem {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingArc(size = 20.dp, strokeWidth = 2.dp)
                }
            }
        } else if (loadMoreError != null) {
            fullLineItem {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        loadMoreError,
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                    Spacer(Modifier.height(8.dp))
                    PillButton(CommonStrings.current.retry, onClick = onLoadMore, enabled = !isLoadingMore, primary = true)
                }
            }
        }
    }
}

@Composable
private fun CouponSummaryCard(
    total: Int,
    filter: CouponFilter,
    leftAmountFen: Long,
    statusMessage: String?
) {
    val strings = CampusStrings.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        StatTiles(
            listOf(
                StatItem(strings.couponStatCount, "$total", emphasized = filter.live),
                StatItem(strings.couponStatLeftAmount, formatYuan(leftAmountFen), emphasized = filter.live),
            ),
        )
        if (!statusMessage.isNullOrBlank()) Text(statusMessage, Modifier.padding(horizontal = 4.dp), DzhzTheme.colors.muted, style = DzhzTheme.type.note)
    }
}

/** 一张券：上面是什么券，中间金额当主角、右边领取，底下有效期。四个分类同一个排法，还能用的金额才上主题色。 */
@Composable
private fun CouponRecordCard(
    source: CouponSource,
    coupon: CouponRecord,
    /** 本端能不能真领取（见 [CouponSource.canActivate]）：`false` 时不画那个按钮。 */
    canReceive: Boolean,
    /** 按钮现在能不能点。 */
    receiveEnabled: Boolean,
    filter: CouponFilter,
    isReceiving: Boolean,
    onReceive: (CouponRecord) -> Unit
) {
    val strings = CampusStrings.current
    val colors = DzhzTheme.colors
    SolidCard(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CouponImage(source = source, url = coupon.imageUrl)
                Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
                    Text(coupon.voucherName, style = DzhzTheme.type.body, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (coupon.typeName != coupon.voucherName) {
                        Text(coupon.typeName, style = DzhzTheme.type.note, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
                    Text(
                        formatYuan(coupon.leftAmountFen),
                        Modifier.alignByBaseline(),
                        style = DzhzTheme.type.large,
                        color = if (filter.live) colors.accent else colors.muted,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                    Text(
                        // 一分没花过的，剩余就是面额，不重复写一遍
                        if (coupon.leftAmountFen == coupon.amountFen) strings.couponFaceValue else strings.couponLeftOfTotal(formatYuan(coupon.amountFen)),
                        Modifier.alignByBaseline(),
                        style = DzhzTheme.type.note,
                        color = colors.muted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (filter == CouponFilter.AVAILABLE && canReceive) PillButton(
                    strings.couponClaim, { onReceive(coupon) }, small = true, primary = true, tonal = true,
                    enabled = receiveEnabled && coupon.showCardId.isNotBlank(),
                    phase = if (isReceiving) ButtonPhase.Busy else ButtonPhase.Idle, busyText = strings.couponClaiming,
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                strings.couponValidRange(coupon.startDate, coupon.endDate),
                style = DzhzTheme.type.note,
                color = colors.muted,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 券封面；学校没给图、没取到时画一个券的图标。 */
@Composable
private fun CouponImage(source: CouponSource, url: String) {
    var imageBytes by remember(url) { mutableStateOf<ByteArray?>(null) }
    var settled by remember(url) { mutableStateOf(url.isBlank()) }
    LaunchedEffect(url) {
        if (url.isBlank()) return@LaunchedEffect
        imageBytes = source.loadImage(url)
        settled = true
    }

    // 解码那半用 `:core` 的图片缝（Android = BitmapFactory，桌面 = skiko），与 `:app` 原实现同一条路
    val bitmap = remember(imageBytes) { imageBytes?.let { decodeImageFull(it) } }
    if (settled && bitmap == null) {
        IconTile(Icons.Default.ConfirmationNumber, DzhzTheme.colors.accent, size = COVER_SIZE)
        return
    }
    PictureBox(if (bitmap != null) PictureState.Ready else PictureState.Loading, Modifier.size(COVER_SIZE)) {
        if (bitmap != null) Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

private val COVER_SIZE = 48.dp

/** 还能花的两类：没领的和没用完的。 */
private val CouponFilter.live: Boolean get() = this == CouponFilter.AVAILABLE || this == CouponFilter.USABLE

/** 分转元的显示口径（`pay/PaymentCodeScreen.kt` 的消费券也用，所以是 internal）。 */
internal fun formatYuan(fen: Long): String {
    val sign = if (fen < 0) "-" else ""
    val abs = if (fen < 0) -fen else fen
    return "$sign¥${abs / 100}.${(abs % 100).toString().padStart(2, '0')}"
}

private fun CouponFilter.localizedLabel(strings: CampusStringsTable): String = when (this) {
    CouponFilter.AVAILABLE -> strings.couponFilterAvailable
    CouponFilter.USABLE -> strings.couponFilterUsable
    CouponFilter.USED_UP -> strings.couponFilterUsedUp
    CouponFilter.EXPIRED -> strings.couponFilterExpired
}

private fun CouponFilter.localizedEmptyTitle(strings: CampusStringsTable): String = when (this) {
    CouponFilter.AVAILABLE -> strings.couponEmptyAvailable
    CouponFilter.USABLE -> strings.couponEmptyUsable
    CouponFilter.USED_UP -> strings.couponEmptyUsedUp
    CouponFilter.EXPIRED -> strings.couponEmptyExpired
}

