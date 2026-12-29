package com.xjtu.toolbox.venue

import androidx.compose.ui.graphics.Color
import com.xjtu.toolbox.campus.l10n.CampusStrings
import com.xjtu.toolbox.campus.l10n.CampusStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.Tag
import io.github.dzhz.ui.feedback.LoadingArc
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.adaptive.AdaptiveCardGrid
import io.github.dzhz.ui.adaptive.fullLineItem
import io.github.dzhz.ui.surface.AppCardColor
import io.github.dzhz.ui.feedback.DropRefresh
import io.github.dzhz.ui.feedback.EmptyState
import io.github.dzhz.ui.feedback.ErrorState
import io.github.dzhz.ui.feedback.FullPageState
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.motion.SkeletonList
import io.github.dzhz.ui.glass.GlassTopBarScrollBehavior
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.theme.SemanticColors

/**
 * 「我的订单」页。
 *
 * 列表本身只负责呈现和分页触发，详情、取消确认、支付引导由父页面统一持有，
 * 这样从场馆页切换 Tab 时不会丢失弹窗状态，也能复用同一套认证错误处理。
 *
 * [canPay] / [canCancel] 是「这一端做不做得到」，与订单模型自己的同名字段（服务端允不允许）是两回事。
 *
 * 订单字段缺失时这块 UI 会如实留白：campus-api 的订单明细没有场地名与场馆名
 *（见 `CampusVenueApi` 的 KDoc），于是 [OrderCard] 的行摘要落到「暂无场地明细」、
 * 标题落到「体育场馆订单」——这是 :app 原本就有的兜底，不是新编出来的内容。
 */
@Composable
fun VenueOrdersContent(
    /** null = 还没拉到过。 */
    orders: List<OrderInfo>?,
    isLoading: Boolean,
    isLoadingMore: Boolean,
    error: String?,
    hasMore: Boolean,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onDetail: (OrderInfo) -> Unit,
    onCancel: (OrderInfo) -> Unit,
    onPay: (OrderInfo) -> Unit,
    /** 本端能不能支付（[VenueSource.canBook]）。false ⇒ 订单卡上没有「去支付」。 */
    canPay: Boolean = true,
    /** 本端能不能取消（[VenueSource.canCancel]）。false ⇒ 订单卡上没有「取消」。 */
    canCancel: Boolean = true,
    modifier: Modifier = Modifier,
    scrollBehavior: GlassTopBarScrollBehavior? = null,
    /** 玻璃顶栏（含标签行）的高度，放进列表顶部留白。 */
    topPadding: Dp = 0.dp,
) {
    val strings = CampusStrings.current
    val common = CommonStrings.current
    DropRefresh(
        refreshing = isLoading && orders != null,
        onRefresh = onRefresh,
        scrollBehavior = scrollBehavior,
        topPadding = topPadding,
        modifier = modifier.fillMaxSize(),
    ) {
    when {
        orders == null && error == null -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { SkeletonList(Modifier.fillMaxSize(), rowHeight = 88.dp) }

        error != null && orders.isNullOrEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { ErrorState(message = error, onRetry = onRetry, modifier = Modifier.fillMaxSize()) }

        orders.isNullOrEmpty() -> FullPageState(Modifier.fillMaxSize().padding(top = topPadding)) { EmptyState(title = strings.venueOrdersEmpty, modifier = Modifier.fillMaxSize()) }

        else -> {
            val gridState = androidx.compose.foundation.lazy.staggeredgrid.rememberLazyStaggeredGridState()
            // 新单、刷新失败条都插在最前面
            io.github.dzhz.ui.lists.KeepTopOnInsert(gridState, (error != null) to orders.firstOrNull()?.orderId)
            // 宽屏订单卡分两三列（见 AdaptiveCardGrid）
            AdaptiveCardGrid(
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 10.dp + topPadding, bottom = 10.dp),
                spacing = 10.dp,
            ) {
                if (error != null) {
                    fullLineItem(key = "refresh-error") {
                        NoticeBar(error, tone = NoticeTone.Danger, trailing = { PillButton(common.retry, onRetry, small = true) })
                    }
                }

                items(orders, key = { it.orderId }) { order ->
                    OrderCard(
                        order = order,
                        onDetail = { onDetail(order) },
                        onCancel = { onCancel(order) },
                        onPay = { onPay(order) },
                        canPay = canPay,
                        canCancel = canCancel,
                    )
                }

                fullLineItem(key = "pagination") {
                    if (hasMore) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.Center
                        ) {
                            if (isLoadingMore) {
                                LoadingArc(size = 20.dp, strokeWidth = 2.dp)
                            } else {
                                TextLink(text = strings.venueOrdersLoadMore, onClick = onLoadMore)
                            }
                        }
                    } else {
                        Text(
                            strings.venueOrdersAllShown,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                            style = DzhzTheme.type.note,
                            color = DzhzTheme.colors.muted,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun OrderCard(
    order: OrderInfo,
    onDetail: () -> Unit,
    onCancel: () -> Unit,
    onPay: () -> Unit,
    /** 见 [VenueOrdersContent]：本端做不做得到（在订单自己的 `canPay`/`canCancel` 之上再与一次）。 */
    canPay: Boolean,
    canCancel: Boolean,
) {
    val strings = CampusStrings.current
    SolidCard(
        onClick = onDetail,
        modifier = Modifier.fillMaxWidth(),
        color = AppCardColor,
        padding = PaddingValues(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            // 标题 + 状态胶囊
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    order.venueName.ifBlank { strings.venueOrderDefaultTitle },
                    modifier = Modifier.weight(1f),
                    style = DzhzTheme.type.body,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(8.dp))
                VenueOrderStatus(order)
            }

            // 场地明细：空的明细行不参与拼接，字段缺失时不要把空串冒充成一条明细
            //（campus-api 的订单没有 areaName，不过滤会画出一个光秃秃的「、」）
            val summary = order.details
                .map { detail ->
                    listOf(detail.date, detail.timeSlot, detail.areaName)
                        .filter { it.isNotBlank() }
                        .joinToString(" ")
                }
                .filter { it.isNotBlank() }
                .joinToString("、") // l10n-ignore
            Spacer(Modifier.height(6.dp))
            Text(
                summary.ifBlank { strings.venueOrderNoDetails },
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            // 下单时间（订单号放详情里）+ 金额
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Bottom
            ) {
                Text(
                    order.createdAt,
                    modifier = Modifier.weight(1f),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                    maxLines = 1,
                )
                Text(
                    "¥${money2(order.price)}",
                    style = DzhzTheme.type.body,
                    color = DzhzTheme.colors.accent,
                    fontWeight = FontWeight.Bold
                )
            }

            // 整张卡点开就是详情，底下只放真正的操作
            val pay = canPay && order.canPay
            // 订单已经到了起效时间就不再给取消
            val cancel = canCancel && order.canCancel && !order.hasStarted(com.xjtu.toolbox.ui.rememberCampusNow())
            if (pay || cancel) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    if (cancel) PillButton(strings.venueCancelOrder, onCancel, small = true, danger = true, tonal = true)
                    if (pay) PillButton(strings.venueGoPay, onPay, small = true, primary = true)
                }
            }
        }
    }
}

/** 订单状态：待付款黄、已完成绿，其余不给颜色。 */
@Composable
internal fun VenueOrderStatus(order: OrderInfo) {
    val colors = SemanticColors.current
    val strings = CampusStrings.current
    Tag(order.localizedStatusText(strings), color = when (order.status) { 0 -> colors.warning.foreground; 1 -> colors.success.foreground; else -> Color.Unspecified })
}

internal fun OrderInfo.localizedStatusText(strings: CampusStringsTable): String = when (status) {
    0 -> strings.venueOrderStatusPending
    1 -> strings.venueOrderStatusSuccess
    2 -> strings.venueOrderStatusCancelled
    else -> strings.venueOrderStatusUnknown(status)
}
