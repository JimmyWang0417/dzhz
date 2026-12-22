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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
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
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import com.xjtu.toolbox.ui.components.AppCardColor
import com.xjtu.toolbox.ui.components.AppDropdownMenu
import com.xjtu.toolbox.ui.components.AppDropdownOption
import com.xjtu.toolbox.ui.components.AppSegmentedTabs
import com.xjtu.toolbox.ui.components.appTonalButtonColors
import com.xjtu.toolbox.util.campusClockText
import kotlin.time.Clock
import kotlinx.coroutines.delay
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
    /** 「我的预约」此刻平铺在底部的动作：主动作（签到 / 中途返回 / 中途离开）、取消动作（取消预约 / 退座），以及其余未能平铺的动作（收进 ⋯ 兜底菜单）。 */
    data class BookingActions(
        val primary: Pair<String, String>?,
        val cancel: Pair<String, String>?,
        val extra: List<Pair<String, String>> = emptyList(),
    ) : DockAction
    /** 没有能按的：在按钮的位置写一句提示。 */
    data class Hint(val text: String) : DockAction
    /** 什么都不放（本端只读、没有可用动作）。 */
    data object None : DockAction
}

internal object LibraryDockRules {

    fun isCancelAction(label: String) = "取消" in label || "退座" in label

    fun isLeaving(label: String) = "取消" in label || "离开" in label || "退座" in label

    /**
     * 学校给的预约操作（排除「换座」，换座由地图/列表选空座触发）：
     * - 主动作优先取 [URGENT_BOOKING_ACTIONS]（入馆签到、中途返回）或「签到」，否则取首个非取消/退座动作（如中途离开）；
     * - 取消动作取首个取消/退座动作；
     * - 其余未展示的动作（例如中途返回与中途离开同时存在时的中途离开）收进 [DockAction.BookingActions.extra]，避免丢失操作入口。
     */
    fun bookingActions(booking: MyBookingInfo?, expired: Boolean, canBook: Boolean): DockAction.BookingActions? {
        if (booking == null || expired || !canBook) return null
        val actions = booking.actionUrls.filter { (label, _) -> "换座" !in label }.toList()
        val nonCancel = actions.filter { (label, _) -> !isCancelAction(label) }
        val primary = nonCancel.firstOrNull { (label, _) -> label in URGENT_BOOKING_ACTIONS || label == "签到" }
            ?: nonCancel.firstOrNull()
        val cancel = actions.firstOrNull { (label, _) -> isCancelAction(label) }
        if (primary == null && cancel == null) return null
        val extra = actions.filter { it != primary && it != cancel }
        return DockAction.BookingActions(primary, cancel, extra)
    }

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
        if (active) return bookingActions(booking, expired = false, canBook = true) ?: DockAction.None
        return DockAction.Hint(if (planMode) "点地图上的空座选座" else "点一个空座选座")
    }
}

// ══════ 底部卡 ══════

/** 卡里那一行已选座位。 */
internal class DockSeat(val seatId: String, val detail: String, val available: Boolean, val favorite: Boolean)

/** 卡里「推荐」后面的一个胶囊：点了选中一个座位。 */
/** 推荐胶囊：[free] 决定颜色——空座主色、有人灰色（胶囊颜色就是状态，不另加圆点）。 */
internal class DockSuggestion(val label: String, val seatId: String, val free: Boolean = true, val onPick: () -> Unit)

/**
 * 页面底部那一张卡加一颗主按钮，平面图和列表两种模式共用。
 *
 * 卡里从上到下：我的预约（含常驻倒计时 / 上次查到时间）→ 当前楼层与区域 + 「切换区域」→ 已选座位或推荐。
 * 底部按钮按 [LibraryDockRules.action] 定：没点别的座位时平铺「我的预约」的主动作与取消动作，点了别的座位就是换座 / 预约。
 */
@Composable
internal fun LibraryDock(
    booking: MyBookingInfo?,
    bookingActive: Boolean,
    bookingTimer: LibraryBookingTimer?,
    bookingFailed: Boolean,
    bookingLoading: Boolean,
    onRetryBooking: () -> Unit,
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
    onBookingAction: (label: String, url: String) -> Unit,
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
            // 我的预约那一行：出现、消失都展开 / 收起，不硬切（收起时还画着原来那份）
            val bookingShown = booking != null || bookingFailed
            var lastBooking by remember { mutableStateOf(booking) }
            if (booking != null) lastBooking = booking
            androidx.compose.animation.AnimatedVisibility(
                visible = bookingShown,
                enter = androidx.compose.animation.expandVertically(DOCK_SIZE_SPEC) + androidx.compose.animation.fadeIn(DOCK_FADE_IN),
                exit = androidx.compose.animation.shrinkVertically(DOCK_SIZE_SPEC) + androidx.compose.animation.fadeOut(DOCK_FADE_OUT),
            ) {
                Column {
                    val shownBooking = booking ?: lastBooking.takeIf { !bookingFailed }
                    if (shownBooking != null) {
                        val extraActions = (action as? DockAction.BookingActions)?.extra.orEmpty()
                        BookingRow(shownBooking, bookingActive, bookingTimer, extraActions, busy, onBookingAction)
                    } else {
                        Row(
                            Modifier.fillMaxWidth().clickable(onClick = onRetryBooking).padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("预约状态没查到，点一下重试", style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.error, modifier = Modifier.weight(1f))
                            if (bookingLoading) CircularProgressIndicator(size = 14.dp, strokeWidth = 2.dp)
                        }
                    }
                    HorizontalDivider()
                }
            }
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
            // 已选座位 ⇄ 推荐 ⇄ 都没有：互换时淡入淡出，卡片高度跟着平滑变
            androidx.compose.animation.AnimatedContent(
                targetState = selected to suggestions,
                contentKey = { (sel, sugs) -> sel?.seatId ?: if (sugs.isEmpty()) "none" else "suggest" },
                transitionSpec = {
                    androidx.compose.animation.fadeIn(DOCK_FADE_IN) togetherWith androidx.compose.animation.fadeOut(DOCK_FADE_OUT) using
                        androidx.compose.animation.SizeTransform(clip = false) { _, _ -> DOCK_SIZE_SPEC }
                },
                label = "dockBottomRow",
            ) { (sel, sugs) ->
                Column {
                    if (sel != null) {
                        HorizontalDivider()
                        SelectedSeatRow(sel, onToggleFavorite, onClearSelected)
                    } else if (sugs.isNotEmpty()) {
                        HorizontalDivider()
                        SuggestionRow(sugs)
                    }
                }
            }
        }
        // 主按钮换了说法（预约 ⇄ 换座 ⇄ 签到 ⇄ 提示）时淡入淡出，不硬切
        androidx.compose.animation.AnimatedContent(
            targetState = action,
            contentKey = { dockLabelOf(it) },
            transitionSpec = {
                androidx.compose.animation.fadeIn(DOCK_FADE_IN) togetherWith androidx.compose.animation.fadeOut(DOCK_FADE_OUT) using
                    androidx.compose.animation.SizeTransform(clip = false) { _, _ -> DOCK_SIZE_SPEC }
            },
            label = "dockButton",
        ) { a -> DockButton(a, busy, onAction, onBookingAction) }
    }
}

private val DOCK_SIZE_SPEC = androidx.compose.animation.core.tween<IntSize>(260, easing = androidx.compose.animation.core.FastOutSlowInEasing)
private val DOCK_FADE_IN = androidx.compose.animation.core.tween<Float>(200, delayMillis = 60)
private val DOCK_FADE_OUT = androidx.compose.animation.core.tween<Float>(120)

private fun dockLabelOf(a: DockAction): String = when (a) {
    is DockAction.Book -> "book:${a.seatId}"
    is DockAction.Swap -> "swap:${a.seatId}"
    is DockAction.Foreign -> "foreign:${a.where}"
    is DockAction.BookingActions -> "actions:${a.primary?.first.orEmpty()}|${a.cancel?.first.orEmpty()}|${a.extra.joinToString(",") { it.first }}"
    is DockAction.Hint -> "hint:${a.text}"
    DockAction.None -> "none"
}

/** 「推荐」那一行：胶囊颜色就是状态——空座主色、有人灰色；点哪个都在图上定位到那个座位。 */
@Composable
private fun SuggestionRow(suggestions: List<DockSuggestion>) {
    val primary = MiuixTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("推荐", style = MiuixTheme.textStyles.body2, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { sug ->
                Text(
                    sug.label,
                    style = MiuixTheme.textStyles.footnote1,
                    fontWeight = if (sug.free) FontWeight.Medium else FontWeight.Normal,
                    color = if (sug.free) primary else MiuixTheme.colorScheme.onSurfaceVariantSummary,
                    maxLines = 1,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp))
                        .background(if (sug.free) primary.copy(alpha = 0.12f) else MiuixTheme.colorScheme.secondaryContainer)
                        .clickable(onClick = sug.onPick)
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                )
            }
        }
    }
}

/** 我的预约：座号 · 区域 · 状态（都是学校给的原文），待签/暂离期间右侧常驻倒计时或「上次查到」。 */
@Composable
private fun BookingRow(
    booking: MyBookingInfo,
    active: Boolean,
    timer: LibraryBookingTimer?,
    extraActions: List<Pair<String, String>>,
    busy: Boolean,
    onBookingAction: (label: String, url: String) -> Unit,
) {
    val muted = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val matchingTimer = timer?.takeIf { active && it.seatId == booking.seatId }
    val deadline = matchingTimer?.deadlineEpochMs
    var nowMs by remember(deadline) { mutableLongStateOf(Clock.System.now().toEpochMilliseconds()) }
    LaunchedEffect(deadline) {
        if (deadline == null) return@LaunchedEffect
        while (true) {
            nowMs = Clock.System.now().toEpochMilliseconds()
            if (nowMs >= deadline) break
            delay(1000L)
        }
    }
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
        if (matchingTimer != null) {
            Spacer(Modifier.width(8.dp))
            val overdue = deadline != null && nowMs >= deadline
            val badgeText = when {
                deadline == null -> "上次查到 ${campusClockText(matchingTimer.observedAtEpochMs)}"
                overdue -> "可能已超时，请刷新确认"
                else -> "剩余 ${LibraryCountdownRules.formatRemainingClock(deadline - nowMs)}"
            }
            Text(
                badgeText,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = if (deadline != null) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    overdue -> MiuixTheme.colorScheme.error
                    deadline != null -> MiuixTheme.colorScheme.primary
                    else -> muted
                },
                maxLines = 1,
            )
        }
        if (extraActions.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                IconButton(onClick = { open = true }, enabled = !busy, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = "预约的其他操作", tint = muted)
                }
                AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    extraActions.forEach { (label, url) ->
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

@Composable
private fun BookingActionsRow(
    action: DockAction.BookingActions,
    busy: Boolean,
    onBookingAction: (label: String, url: String) -> Unit,
) {
    val primary = action.primary
    val cancel = action.cancel
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (primary != null) {
            Button(
                onClick = { onBookingAction(primary.first, primary.second) },
                enabled = !busy,
                colors = ButtonDefaults.buttonColorsPrimary(),
                cornerRadius = 24.dp,
                minHeight = 48.dp,
                modifier = Modifier.weight(if (cancel != null) 1.6f else 1f),
            ) {
                Text(
                    if (busy) "提交中…" else primary.first,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (cancel != null) {
            Button(
                onClick = { onBookingAction(cancel.first, cancel.second) },
                enabled = !busy,
                colors = appTonalButtonColors(),
                cornerRadius = 24.dp,
                minHeight = 48.dp,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    if (busy && primary == null) "提交中…" else cancel.first,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.SemiBold,
                    color = MiuixTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 整宽的主按钮；[DockAction.BookingActions] 支持双按钮水平平铺；[DockAction.Hint] 在同一位置写一句提示，[DockAction.None] 不占位。 */
@Composable
private fun DockButton(
    action: DockAction,
    busy: Boolean,
    onAction: (DockAction) -> Unit,
    onBookingAction: (label: String, url: String) -> Unit,
) {
    if (action is DockAction.BookingActions) {
        BookingActionsRow(action, busy, onBookingAction)
        return
    }
    val label = when (action) {
        is DockAction.Book -> "预约 ${action.seatId}"
        is DockAction.Swap -> "换到 ${action.seatId}"
        is DockAction.Foreign -> "已在${action.where}有预约"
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
 * - 那一层还在拉时旧内容淡着留在原处，不清空、也不加进度条；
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
            // 换楼层：内容按楼层先后左右滑；列表 / 整层图互换：淡入淡出。每一页只读自己那一层的数据
            val wantPlan = showFloorPlan && hasFloorPlans
            // 切到还在预取的楼层：先留着上一层的内容（淡着），那一层的区域到了再滑过去，不先换成一屏空白
            var shownFloor by remember { mutableStateOf(currentFloor) }
            if (rowsOf(floor) != null || floors.none { it.first == shownFloor }) shownFloor = floor
            androidx.compose.animation.AnimatedContent(
                targetState = shownFloor to wantPlan,
                transitionSpec = {
                    val from = floors.indexOfFirst { it.first == initialState.first }
                    val to = floors.indexOfFirst { it.first == targetState.first }
                    if (from == to) {
                        androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60)) togetherWith
                            androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
                    } else {
                        val dir = if (to > from) 1 else -1
                        val spec = androidx.compose.animation.core.tween<IntOffset>(300, easing = androidx.compose.animation.core.FastOutSlowInEasing)
                        androidx.compose.animation.slideInHorizontally(spec) { it / 3 * dir } + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(240, delayMillis = 40)) togetherWith
                            androidx.compose.animation.slideOutHorizontally(spec) { -it / 3 * dir } + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(160))
                    }
                },
                modifier = Modifier.fillMaxWidth().height(AREA_SHEET_BODY_HEIGHT),
                label = "areaSheetBody",
            ) { (pageFloor, pagePlan) ->
                AreaSheetBody(
                    rows = rowsOf(pageFloor),
                    floorPlan = floorPlanOf(pageFloor),
                    wantPlan = pagePlan,
                    // 这是替还没到的那一层占位的旧内容：淡着显示，选区回调仍绑在它自己那一层
                    waiting = pageFloor != floor,
                    selectedArea = selectedArea,
                    onPick = { code -> onPickArea(pageFloor, code) },
                    onShowList = onToggleFloorPlan,
                )
            }
        }
    }
}

/** 弹窗里一层的内容：区域列表或整层图。还在拉的那部分淡着显示，不加进度条。 */
@Composable
private fun AreaSheetBody(
    rows: List<AreaRow>?,
    floorPlan: Pair<Pair<SeatLayout, PlanImages>?, Boolean>,
    wantPlan: Boolean,
    selectedArea: String,
    onPick: (String) -> Unit,
    onShowList: () -> Unit,
    waiting: Boolean = false,
) {
    val (plan, planDone) = floorPlan
    val loading = waiting || rows == null || (wantPlan && !planDone)
    val dim by androidx.compose.animation.core.animateFloatAsState(if (loading) 0.45f else 1f, label = "areaSheetDim")
    val shown = rows.orEmpty()
    val bounds = remember(plan) { plan?.first?.seats?.takeIf { it.isNotEmpty() }?.let(::paddedBounds) }
    Box(Modifier.fillMaxSize().graphicsLayer { alpha = dim }) {
        when {
            wantPlan && plan != null && bounds != null -> FloorPlanView(
                layout = plan.first,
                images = plan.second,
                bounds = bounds,
                pickable = shown.mapTo(mutableSetOf()) { it.code },
                selectedArea = selectedArea,
                onPick = onPick,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp)),
            )
            wantPlan && planDone -> AreaSheetNote("这一层没有整层图", "看列表", onShowList)
            rows != null && shown.isEmpty() -> AreaSheetNote("这一层没有开放的区域")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.code }) { row ->
                    AreaPickerRow(row, row.code == selectedArea) { onPick(row.code) }
                }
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
