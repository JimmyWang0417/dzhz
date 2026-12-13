package com.xjtu.toolbox.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ViewList
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EventSeat
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import com.xjtu.toolbox.ui.components.AppDropdownOption
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.appTonalButtonColors
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.CircularProgressIndicator
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.overlay.OverlayBottomSheet
import top.yukonga.miuix.kmp.theme.MiuixTheme

// ══════ 主按钮的规则（纯函数，见 LibraryDockRulesTest） ══════

/** 底部主按钮要做的事。 */
internal sealed interface DockAction {
    data class Book(val seatId: String) : DockAction
    data class Swap(val seatId: String) : DockAction
    /** 预约在别的校区、选了这边的座位：不能直接换，点了说明原因。 */
    data class Foreign(val seatId: String, val where: String) : DockAction
    /** 「我的预约」此刻该做的那件事（签到、中途返回）：标签和地址都是学校接口给的。 */
    data class BookingStep(val label: String, val url: String) : DockAction
    /** 没有能按的：在按钮的位置写一句提示。 */
    data class Hint(val text: String) : DockAction
    /** 什么都不放（使用中没选别的座、本端只读）。 */
    data object None : DockAction
}

internal object LibraryDockRules {

    /** 学校给的预约操作，分成「正事」（签到、中途返回）和收进 ⋯ 的离开类（取消、中途离开、退座）。换座走主按钮，不在这里。 */
    fun bookingSteps(booking: MyBookingInfo?, expired: Boolean, canBook: Boolean): Pair<Pair<String, String>?, List<Pair<String, String>>> {
        if (booking == null || expired || !canBook) return null to emptyList()
        val actions = booking.actionUrls.filter { (label, _) -> "换座" !in label }.toList()
        val main = actions.firstOrNull { (label, _) -> !isLeaving(label) }
        return main to (actions - listOfNotNull(main).toSet())
    }

    fun isLeaving(label: String) = "取消" in label || "离开" in label || "退座" in label

    /**
     * @param selectedFree 选中的、现在空着的座位；没选或选的不空 ⇒ null
     * @param active 有有效预约（不含已过期 / 已完成）
     * @param foreign 有效预约在别的校区
     */
    fun action(
        selectedFree: String?,
        booking: MyBookingInfo?,
        active: Boolean,
        foreign: Boolean,
        canBook: Boolean,
        planMode: Boolean,
    ): DockAction {
        if (!canBook) return DockAction.None
        if (selectedFree != null) return when {
            active && foreign -> DockAction.Foreign(selectedFree, booking?.area?.takeIf { it.isNotBlank() } ?: "别的校区")
            active -> DockAction.Swap(selectedFree)
            else -> DockAction.Book(selectedFree)
        }
        if (active) {
            val main = bookingSteps(booking, expired = false, canBook = true).first ?: return DockAction.None
            return DockAction.BookingStep(main.first, main.second)
        }
        return DockAction.Hint(if (planMode) "点地图上的空座选座" else "点一个空座选座")
    }
}

// ══════ 底部卡 ══════

/** 卡里那一行已选座位。 */
internal class DockSeat(val seatId: String, val detail: String, val available: Boolean, val favorite: Boolean)

/** 卡里「推荐」后面的一个胶囊：点了选中一个座位。 */
internal class DockSuggestion(val label: String, val onPick: () -> Unit)

/**
 * 页面底部那一张卡加一颗主按钮，平面图和列表两种模式共用。
 *
 * 卡里从上到下：我的预约（有才有，离开类操作在 ⋯ 里）→ 当前楼层与区域 + 「切换区域」→ 已选座位或推荐。
 * 主按钮按 [LibraryDockRules.action] 定：没点别的座位时做「我的预约」的正事，点了别的座位就是换座 / 预约。
 */
@Composable
internal fun LibraryDock(
    booking: MyBookingInfo?,
    bookingActive: Boolean,
    bookingFailed: Boolean,
    bookingLoading: Boolean,
    onRetryBooking: () -> Unit,
    leavingActions: List<Pair<String, String>>,
    onBookingAction: (label: String, url: String) -> Unit,
    location: String,
    freeText: String?,
    onSwitchArea: () -> Unit,
    selected: DockSeat?,
    onClearSelected: () -> Unit,
    onToggleFavorite: (String) -> Unit,
    suggestions: List<DockSuggestion>,
    action: DockAction,
    busy: Boolean,
    onAction: (DockAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val shape = RoundedCornerShape(20.dp)
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(
            Modifier.fillMaxWidth().shadow(6.dp, shape).clip(shape).background(AppCardColor)
                .padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            var dividers = 0
            @Composable
            fun divider() {
                if (dividers++ > 0) HorizontalDivider()
            }
            when {
                booking != null -> {
                    divider()
                    BookingRow(booking, bookingActive, leavingActions, busy, onBookingAction)
                }
                bookingFailed -> {
                    divider()
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onRetryBooking).padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("预约状态没查到，点一下重试", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error, modifier = Modifier.weight(1f))
                        if (bookingLoading) CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
                    }
                }
            }
            divider()
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(location, style = MiuixTheme.textStyles.body1, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (freeText != null) Text(freeText, style = MiuixTheme.textStyles.footnote1, color = muted, maxLines = 1)
                }
                Text(
                    "切换区域",
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Medium,
                    color = primary,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onSwitchArea).padding(horizontal = 8.dp, vertical = 6.dp),
                )
            }
            if (selected != null) {
                divider()
                SelectedSeatRow(selected, onToggleFavorite, onClearSelected)
            } else if (suggestions.isNotEmpty()) {
                divider()
                Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("推荐", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.width(10.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        suggestions.forEach { sug ->
                            Text(
                                sug.label,
                                style = MiuixTheme.textStyles.footnote1,
                                maxLines = 1,
                                modifier = Modifier.clip(RoundedCornerShape(10.dp))
                                    .background(MiuixTheme.colorScheme.secondaryContainer)
                                    .clickable(onClick = sug.onPick)
                                    .padding(horizontal = 12.dp, vertical = 7.dp),
                            )
                        }
                    }
                }
            }
        }
        DockButton(action, busy, onAction)
    }
}

/** 我的预约：座号 · 区域 · 状态（都是学校给的原文），离开类操作在 ⋯ 里，点了先确认。 */
@Composable
private fun BookingRow(
    booking: MyBookingInfo,
    active: Boolean,
    leaving: List<Pair<String, String>>,
    busy: Boolean,
    onBookingAction: (String, String) -> Unit,
) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.EventSeat, null, tint = if (active) MiuixTheme.colorScheme.primary else muted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("我的预约 ", style = MiuixTheme.textStyles.footnote1, color = muted, maxLines = 1)
        Text(booking.seatId ?: "", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(
            listOfNotNull(booking.area, booking.statusText).joinToString(" · ", prefix = "  "),
            style = MiuixTheme.textStyles.footnote1,
            color = muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (leaving.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }, enabled = !busy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = "预约的其他操作", tint = muted)
                }
                AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    leaving.forEach { (label, url) ->
                        AppDropdownOption(text = label, selected = false, onClick = { open = false; onBookingAction(label, url) })
                    }
                }
            }
        }
    }
}

/** 已选座位：座号、状态与设施，收藏和取消选中。 */
@Composable
private fun SelectedSeatRow(seat: DockSeat, onToggleFavorite: (String) -> Unit, onClear: () -> Unit) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(seat.seatId, style = MiuixTheme.textStyles.title3, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Text(
            seat.detail,
            style = MiuixTheme.textStyles.footnote1,
            color = if (seat.available) MiuixTheme.colorScheme.primary else muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = { onToggleFavorite(seat.seatId) }, modifier = Modifier.size(40.dp)) {
            Icon(
                if (seat.favorite) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (seat.favorite) "取消收藏" else "收藏座位",
                tint = if (seat.favorite) MiuixTheme.colorScheme.primaryVariant else muted,
                modifier = Modifier.size(22.dp),
            )
        }
        IconButton(onClick = onClear, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.Close, contentDescription = "取消选中", tint = muted)
        }
    }
}

/** 整宽的主按钮；[DockAction.Hint] 在同一位置写一句提示，[DockAction.None] 不占位。 */
@Composable
private fun DockButton(action: DockAction, busy: Boolean, onAction: (DockAction) -> Unit) {
    val label = when (action) {
        is DockAction.Book -> "预约 ${action.seatId}"
        is DockAction.Swap -> "换到 ${action.seatId}"
        is DockAction.Foreign -> "已在${action.where}有预约"
        is DockAction.BookingStep -> action.label
        is DockAction.Hint -> {
            Text(
                action.text,
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(top = 14.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            return
        }
        DockAction.None -> return
    }
    val tonal = action is DockAction.Foreign
    Button(
        onClick = { onAction(action) },
        enabled = !busy,
        colors = if (tonal) appTonalButtonColors() else ButtonDefaults.buttonColorsPrimary(),
        cornerRadius = 24.dp,
        minHeight = 48.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Text(
            if (busy) "提交中…" else label,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Bold,
            color = if (tonal) MiuixTheme.colorScheme.onSurfaceVariantSummary else MiuixTheme.colorScheme.onPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ══════ 切换区域 ══════

/** 弹窗里的一行区域。 */
internal class AreaRow(val code: String, val name: String, val stats: AreaStats?)

/**
 * 「切换区域」弹窗：顶上楼层切换，右边一颗按钮在「列表 / 整层图」之间换着看（只看一种，不重复）。
 * 列表每行写区域名和空座数；整层图上点哪块进哪块。选好就收起。
 *
 * 必须放在 Scaffold 的内容 lambda 里（miuix 弹窗要在祖先里找到宿主）。
 */
@Composable
internal fun AreaPickerSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    floors: List<Pair<String, String>>,
    selectedFloor: String,
    onSelectFloor: (String) -> Unit,
    areas: List<AreaRow>,
    selectedArea: String,
    onPickArea: (String) -> Unit,
    /** 这一层的整层图（区域矩形 + 底图）；拿不到 ⇒ null，不给切换按钮。 */
    floorPlan: Pair<SeatLayout, PlanImages>?,
    showFloorPlan: Boolean,
    onToggleFloorPlan: () -> Unit,
    loading: Boolean,
) {
    OverlayBottomSheet(show = show, title = "切换区域", onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (floors.size > 1) AppSegmentedTabs(
                    tabs = floors.map { it.second },
                    selectedTabIndex = floors.indexOfFirst { it.first == selectedFloor }.coerceAtLeast(0),
                    onTabSelected = { i -> floors.getOrNull(i)?.let { onSelectFloor(it.first) } },
                    modifier = Modifier.weight(1f),
                ) else Spacer(Modifier.weight(1f))
                if (floorPlan != null) {
                    Spacer(Modifier.width(8.dp))
                    IconButton(onClick = onToggleFloorPlan, modifier = Modifier.size(40.dp)) {
                        Icon(
                            if (showFloorPlan) Icons.AutoMirrored.Filled.ViewList else Icons.Default.Map,
                            contentDescription = if (showFloorPlan) "看区域列表" else "看整层图",
                            tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            val plan = floorPlan
            val bounds = remember(plan) { plan?.first?.seats?.takeIf { it.isNotEmpty() }?.let(::paddedBounds) }
            when {
                loading && areas.isEmpty() -> Box(Modifier.fillMaxWidth().height(160.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(size = 24.dp, strokeWidth = 2.dp)
                }
                showFloorPlan && plan != null && bounds != null -> FloorPlanView(
                    layout = plan.first,
                    images = plan.second,
                    bounds = bounds,
                    pickable = areas.mapTo(mutableSetOf()) { it.code },
                    selectedArea = selectedArea,
                    onPick = onPickArea,
                    modifier = Modifier.fillMaxWidth().height(320.dp).clip(RoundedCornerShape(16.dp)),
                )
                areas.isEmpty() -> Text(
                    "这一层没有开放的区域",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    modifier = Modifier.padding(vertical = 32.dp).fillMaxWidth(),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                else -> LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(areas, key = { it.code }) { row -> AreaPickerRow(row, row.code == selectedArea) { onPickArea(row.code) } }
                }
            }
        }
    }
}

@Composable
private fun AreaPickerRow(row: AreaRow, selected: Boolean, onClick: () -> Unit) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val stats = row.stats
    val full = stats != null && stats.available == 0
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                row.name,
                style = MiuixTheme.textStyles.body2,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) primary else MiuixTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Text(
                when {
                    stats == null -> "—"
                    full -> "满"
                    else -> "空 ${stats.available} / ${stats.total}"
                },
                style = MiuixTheme.textStyles.footnote1,
                color = if (full) muted else primary,
                fontWeight = FontWeight.Medium,
            )
            if (selected) {
                Spacer(Modifier.width(8.dp))
                Icon(Icons.Default.Check, null, tint = primary, modifier = Modifier.size(18.dp))
            }
        }
        if (stats != null && stats.total > 0) {
            Spacer(Modifier.height(6.dp))
            val share = stats.available.toFloat() / stats.total
            Box(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(muted.copy(alpha = 0.15f))) {
                Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(3.dp).background(if (full) muted else primary))
            }
        }
    }
}
