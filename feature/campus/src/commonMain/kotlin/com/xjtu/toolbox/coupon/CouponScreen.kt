package com.xjtu.toolbox.coupon

import androidx.compose.foundation.layout.Arrangement
import io.github.dzhz.ui.lists.StatTiles
import io.github.dzhz.ui.lists.StatItem
import io.github.dzhz.ui.controls.ButtonPhase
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
import androidx.compose.foundation.layout.width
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
    LaunchedEffect(vm) { vm.authExpired.collect { authExpiry.onAuthExpired(AppRoute.Coupon, onBack) } }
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
                        canReceive = source.canActivate && vm.savedAt == null,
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
        StatTiles(listOf(StatItem(strings.couponStatCount, "$total"), StatItem(strings.couponStatLeftAmount, formatYuan(leftAmountFen))))
        if (!statusMessage.isNullOrBlank()) Text(statusMessage, Modifier.padding(horizontal = 4.dp), DzhzTheme.colors.muted, style = DzhzTheme.type.note)
    }
}

@Composable
private fun CouponRecordCard(
    source: CouponSource,
    coupon: CouponRecord,
    /** 本端能不能真领取（见 [CouponSource.canActivate]）：只读来源禁用领取按钮。 */
    canReceive: Boolean,
    filter: CouponFilter,
    isReceiving: Boolean,
    onReceive: (CouponRecord) -> Unit
) {
    val strings = CampusStrings.current
    SolidCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CouponImage(source = source, url = coupon.imageUrl)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        coupon.voucherName,
                        style = DzhzTheme.type.body,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    coupon.typeName,
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted
                )
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        formatYuan(coupon.leftAmountFen),
                        style = DzhzTheme.type.body,
                        color = DzhzTheme.colors.ink,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        strings.couponLeftOfTotal(formatYuan(coupon.amountFen)),
                        style = DzhzTheme.type.note,
                        color = DzhzTheme.colors.muted
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    strings.couponValidRange(coupon.startDate, coupon.endDate),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (filter == CouponFilter.AVAILABLE) {
                    Spacer(Modifier.height(10.dp))
                    PillButton(
                        CampusStrings.current.couponClaim, { onReceive(coupon) }, Modifier.align(Alignment.End), small = true, tonal = true, enabled = canReceive && !isReceiving && coupon.showCardId.isNotBlank(),
                        phase = if (isReceiving) ButtonPhase.Busy else ButtonPhase.Idle, busyText = CampusStrings.current.couponClaiming,
                    )
                }
            }
        }
    }
}

@Composable
private fun CouponImage(source: CouponSource, url: String) {
    var imageBytes by remember(url) { mutableStateOf<ByteArray?>(null) }
    LaunchedEffect(url) {
        imageBytes = null
        if (url.isBlank()) return@LaunchedEffect
        imageBytes = source.loadImage(url)
    }

    // 解码那半用 `:core` 的图片缝（Android = BitmapFactory，桌面 = skiko），与 `:app` 原实现同一条路
    val bitmap = remember(imageBytes) { imageBytes?.let { decodeImageFull(it) } }
    PictureBox(if (bitmap != null) PictureState.Ready else PictureState.Loading, Modifier.size(74.dp)) {
        if (bitmap != null) Image(bitmap = bitmap, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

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
