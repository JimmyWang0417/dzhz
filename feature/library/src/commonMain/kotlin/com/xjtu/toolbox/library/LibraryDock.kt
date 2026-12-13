package com.xjtu.toolbox.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.graphics.graphicsLayer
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
 *
 * - 楼层只是**浏览**：切楼层不动页面，选中某个区域才真正换过去；
 * - 内容区固定高度，列表和整层图同一个框，换楼层、换视图都不跳；
 * - 那一层还在拉时旧内容淡着留在原处，顶上一道细进度线，不清空；
 * - 切换按钮常驻：这一层没有整层图时就在框里说一声，给「看列表」，不自己跳走。
 *
 * 必须放在 Scaffold 的内容 lambda 里（miuix 弹窗要在祖先里找到宿主）。
 */
@Composable
internal fun AreaPickerSheet(
    show: Boolean,
    onDismiss: () -> Unit,
    floors: List<Pair<String, String>>,
    /** 打开时停在哪一层（页面当前的楼层）。 */
    currentFloor: String,
    /** 某一层的区域行；null = 还在拉。 */
    rowsOf: (floor: String) -> List<AreaRow>?,
    /** 某一层的整层图；第二项为真 = 拉完了（第一项为 null 即没有整层图）。 */
    floorPlanOf: (floor: String) -> Pair<Pair<SeatLayout, PlanImages>?, Boolean>,
    /** 本端有没有整层图这一档（没有就不给切换按钮）。 */
    hasFloorPlans: Boolean,
    selectedArea: String,
    onPickArea: (floor: String, code: String) -> Unit,
    showFloorPlan: Boolean,
    onToggleFloorPlan: () -> Unit,
) {
    var floor by remember { mutableStateOf(currentFloor) }
    // 每次打开都从页面所在的那层看起
    androidx.compose.runtime.LaunchedEffect(show) { if (show) floor = currentFloor }
    OverlayBottomSheet(show = show, title = "切换区域", onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (floors.size > 1) AppSegmentedTabs(
                    tabs = floors.map { it.second },
                    selectedTabIndex = floors.indexOfFirst { it.first == floor }.coerceAtLeast(0),
                    onTabSelected = { i -> floors.getOrNull(i)?.let { floor = it.first } },
                    modifier = Modifier.weight(1f),
                ) else Spacer(Modifier.weight(1f))
                if (hasFloorPlans) {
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
            val rows = rowsOf(floor)
            // 这一层还在拉：上一屏的内容淡着留着，不清空、不换成转圈
            var lastRows by remember { mutableStateOf<List<AreaRow>>(emptyList()) }
            if (rows != null) lastRows = rows
            val (plan, planDone) = floorPlanOf(floor)
            val loading = rows == null || (showFloorPlan && hasFloorPlans && !planDone)
            Box(Modifier.fillMaxWidth().height(AREA_SHEET_BODY_HEIGHT)) {
                val shown = rows ?: lastRows
                val bounds = remember(plan) { plan?.first?.seats?.takeIf { it.isNotEmpty() }?.let(::paddedBounds) }
                Box(Modifier.fillMaxSize().graphicsLayer { alpha = if (loading) 0.45f else 1f }) {
                    when {
                        showFloorPlan && hasFloorPlans && plan != null && bounds != null -> FloorPlanView(
                            layout = plan.first,
                            images = plan.second,
                            bounds = bounds,
                            pickable = shown.mapTo(mutableSetOf()) { it.code },
                            selectedArea = selectedArea,
                            onPick = { code -> onPickArea(floor, code) },
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
                        )
                        showFloorPlan && hasFloorPlans && planDone -> AreaSheetNote("这一层没有整层图", "看列表", onToggleFloorPlan)
                        shown.isEmpty() && rows != null -> AreaSheetNote("这一层没有开放的区域")
                        else -> LazyColumn(Modifier.fillMaxSize()) {
                            items(shown, key = { it.code }) { row ->
                                AreaPickerRow(row, row.code == selectedArea) { onPickArea(floor, row.code) }
                            }
                        }
                    }
                }
                if (loading) top.yukonga.miuix.kmp.basic.LinearProgressIndicator(
                    progress = null,
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    height = 2.dp,
                )
            }
        }
    }
}

/** 弹窗内容区的固定高度：列表和整层图共用，换楼层、换视图都不跳。 */
private val AREA_SHEET_BODY_HEIGHT = 360.dp

@Composable
private fun AreaSheetNote(text: String, action: String? = null, onAction: () -> Unit = {}) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Text(text, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        if (action != null) Text(
            action,
            style = MiuixTheme.textStyles.body2,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.primary,
            modifier = Modifier.padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onAction).padding(horizontal = 10.dp, vertical = 6.dp),
        )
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
