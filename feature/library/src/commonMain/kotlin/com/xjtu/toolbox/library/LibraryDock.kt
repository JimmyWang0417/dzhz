package com.xjtu.toolbox.library

import androidx.compose.ui.graphics.Color
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.controls.ButtonPhase
import io.github.dzhz.ui.lists.ListRow
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Icon
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.surface.appCardShadow
import io.github.dzhz.ui.surface.SolidCard
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.lists.SectionDivider
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.animation.togetherWith
import androidx.compose.ui.unit.IntOffset
import io.github.dzhz.ui.overlay.AppDropdownMenu
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.page.ownsHorizontalDrag
import com.xjtu.toolbox.library.l10n.LibraryStrings
import com.xjtu.toolbox.library.l10n.LibraryStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.campusClockText
import kotlin.time.Clock
import kotlinx.coroutines.delay
import io.github.dzhz.ui.overlay.RoundSheet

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

    fun isCancelAction(label: String) = "取消" in label || "退座" in label // l10n-ignore

    fun isLeaving(label: String) = "取消" in label || "离开" in label || "退座" in label // l10n-ignore

    /**
     * 学校给的预约操作（排除「换座」，换座由地图/列表选空座触发）：
     * - 主动作优先取 [URGENT_BOOKING_ACTIONS]（入馆签到、中途返回）或「签到」，否则取首个非取消/退座动作（如中途离开）；
     * - 取消动作取首个取消/退座动作；
     * - 其余未展示的动作（例如中途返回与中途离开同时存在时的中途离开）收进 [DockAction.BookingActions.extra]，避免丢失操作入口。
     */
    fun bookingActions(booking: MyBookingInfo?, expired: Boolean, canBook: Boolean): DockAction.BookingActions? {
        if (booking == null || expired || !canBook) return null
        val actions = booking.actionUrls.filter { (label, _) -> "换座" !in label }.toList() // l10n-ignore
        val nonCancel = actions.filter { (label, _) -> !isCancelAction(label) }
        val primary = nonCancel.firstOrNull { (label, _) -> label in URGENT_BOOKING_ACTIONS || label == "签到" } // l10n-ignore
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
        strings: LibraryStringsTable = LibraryStrings.current,
    ): DockAction {
        if (!canBook) return DockAction.None
        if (selectedFree != null) return when {
            active && foreign -> DockAction.Foreign(selectedFree, booking?.area?.takeIf { it.isNotBlank() } ?: strings.otherCampusFallback)
            active -> DockAction.Swap(selectedFree)
            else -> DockAction.Book(selectedFree)
        }
        if (active) return bookingActions(booking, expired = false, canBook = true) ?: DockAction.None
        return DockAction.Hint(if (planMode) strings.hintSelectSeatOnPlan else strings.hintSelectSeatInList)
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
    val strings = LibraryStrings.current
    val common = CommonStrings.current
    val muted = DzhzTheme.colors.muted
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SolidCard(
            Modifier.fillMaxWidth().appCardShadow(strong = true),
            padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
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
                        NoticeBar(
                            strings.bookingStatusUnavailable, tone = NoticeTone.Danger,
                            trailing = { PillButton(common.retry, onRetryBooking, small = true, tonal = true, phase = if (bookingLoading) ButtonPhase.Busy else ButtonPhase.Idle) },
                        )
                    }
                    SectionDivider(0.dp, 0.dp)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(location, style = DzhzTheme.type.body, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (freeText != null) Text(freeText, style = DzhzTheme.type.note, color = muted, maxLines = 1)
                }
                TextLink(strings.switchArea, onSwitchArea)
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
                        SectionDivider(0.dp, 0.dp)
                        SelectedSeatRow(sel, onToggleFavorite, onClearSelected)
                    } else if (sugs.isNotEmpty()) {
                        SectionDivider(0.dp, 0.dp)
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
    val strings = LibraryStrings.current
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(strings.suggestionsLabel, style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
        Spacer(Modifier.width(10.dp))
        Row(Modifier.ownsHorizontalDrag().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { sug ->
                PillButton(sug.label, sug.onPick, primary = sug.free, tonal = sug.free, small = true)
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
    val strings = LibraryStrings.current
    val muted = DzhzTheme.colors.muted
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
    val overdue = deadline != null && nowMs >= deadline
    ListRow(
        listOfNotNull(booking.seatId, booking.statusText).joinToString(" · ").ifEmpty { strings.myBooking },
        note = listOfNotNull(booking.area, matchingTimer?.takeIf { deadline == null }?.let { strings.lastCheckedAt(campusClockText(it.observedAtEpochMs)) }, strings.mayHaveExpired.takeIf { overdue }).joinToString(" · "),
        noteColor = if (overdue) DzhzTheme.colors.danger else Color.Unspecified, titleLines = 1, noteLines = 1, contentPadding = PaddingValues(vertical = 6.dp),
        leading = { Icon(Icons.Default.EventSeat, null, tint = if (active) DzhzTheme.colors.accent else muted, modifier = Modifier.size(22.dp)) },
        trailing = {
        if (deadline != null && !overdue) Text(LibraryCountdownRules.formatRemainingClock(deadline - nowMs), style = DzhzTheme.type.body, fontWeight = FontWeight.SemiBold)
        if (extraActions.isNotEmpty()) {
            var open by remember { mutableStateOf(false) }
            Box {
                AppIconButton(onClick = { open = true }, enabled = !busy) {
                    Icon(Icons.Default.MoreHoriz, contentDescription = strings.moreBookingActionsDesc, tint = muted)
                }
                AppDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                    extraActions.forEach { (label, url) ->
                        option(label) { onBookingAction(label, url) }
                    }
                }
            }
        }
        },
    )
}

/** 已选座位：座号、状态与设施，收藏和取消选中。 */
@Composable
private fun SelectedSeatRow(seat: DockSeat, onToggleFavorite: (String) -> Unit, onClear: () -> Unit) {
    val strings = LibraryStrings.current
    val muted = DzhzTheme.colors.muted
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(seat.seatId, style = DzhzTheme.type.title, fontWeight = FontWeight.Bold, maxLines = 1)
        Spacer(Modifier.width(10.dp))
        Text(
            seat.detail,
            style = DzhzTheme.type.note,
            color = if (seat.available) DzhzTheme.colors.accent else muted,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        AppIconButton(onClick = { onToggleFavorite(seat.seatId) }, modifier = Modifier.size(40.dp)) {
            Icon(
                if (seat.favorite) Icons.Default.Star else Icons.Default.StarBorder,
                contentDescription = if (seat.favorite) strings.unfavoriteSeatDesc else strings.favoriteSeatDesc,
                tint = if (seat.favorite) DzhzTheme.colors.accent else muted,
                modifier = Modifier.size(22.dp),
            )
        }
        AppIconButton(onClick = onClear, modifier = Modifier.size(40.dp)) {
            Icon(Icons.Default.Close, contentDescription = strings.clearSelectionDesc, tint = muted)
        }
    }
}

@Composable
private fun BookingActionsRow(
    action: DockAction.BookingActions,
    busy: Boolean,
    onBookingAction: (label: String, url: String) -> Unit,
) {
    val strings = LibraryStrings.current
    val primary = action.primary
    val cancel = action.cancel
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (primary != null) {
            PillButton(
                text = primary.first,
                onClick = { onBookingAction(primary.first, primary.second) },
                modifier = Modifier.weight(if (cancel != null) 1.6f else 1f),
                primary = true,
                phase = if (busy) ButtonPhase.Busy else ButtonPhase.Idle,
                busyText = strings.submitting,
            )
        }
        if (cancel != null) {
            PillButton(
                text = cancel.first,
                onClick = { onBookingAction(cancel.first, cancel.second) },
                modifier = Modifier.weight(1f),
                danger = true, tonal = true,
                // 有主操作时进行中只显示在主操作上
                enabled = !busy || primary == null,
                phase = if (busy && primary == null) ButtonPhase.Busy else ButtonPhase.Idle,
                busyText = strings.submitting,
            )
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
    val strings = LibraryStrings.current
    if (action is DockAction.BookingActions) {
        BookingActionsRow(action, busy, onBookingAction)
        return
    }
    val label = when (action) {
        is DockAction.Book -> strings.bookSeatAction(action.seatId)
        is DockAction.Swap -> strings.swapToSeatAction(action.seatId)
        is DockAction.Foreign -> strings.alreadyBookedForeign(action.where)
        is DockAction.Hint -> {
            Text(
                action.text,
                style = DzhzTheme.type.small,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.fillMaxWidth().height(48.dp).padding(top = 14.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            return
        }
        DockAction.None -> return
    }
    PillButton(
        text = label,
        onClick = { onAction(action) },
        modifier = Modifier.fillMaxWidth(),
        primary = action !is DockAction.Foreign,
        phase = if (busy) ButtonPhase.Busy else ButtonPhase.Idle,
        busyText = strings.submitting,
    )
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
    val strings = LibraryStrings.current
    var floor by remember { mutableStateOf(currentFloor) }
    // 每次打开都从页面所在的那层看起
    androidx.compose.runtime.LaunchedEffect(show) { if (show) floor = currentFloor }
    RoundSheet(show = show, title = strings.switchArea, onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (floors.size > 1) AppSegmentedTabs(
                    tabs = floors.map { it.second },
                    selectedTabIndex = floors.indexOfFirst { it.first == floor }.coerceAtLeast(0),
                    onTabSelected = { i -> floors.getOrNull(i)?.let { floor = it.first } },
                    modifier = Modifier.weight(1f), compact = true,
                ) else Spacer(Modifier.weight(1f))
                if (hasFloorPlans) {
                    Spacer(Modifier.width(8.dp))
                    AppIconButton(onClick = onToggleFloorPlan, modifier = Modifier.size(40.dp)) {
                        Icon(
                            if (showFloorPlan) Icons.AutoMirrored.Filled.ViewList else Icons.Default.Map,
                            contentDescription = if (showFloorPlan) strings.showAreaListDesc else strings.showFloorPlanDesc,
                            tint = DzhzTheme.colors.muted,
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
    val strings = LibraryStrings.current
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
            wantPlan && planDone -> AreaSheetNote(strings.noFloorPlan, strings.viewListLink, onShowList)
            rows != null && shown.isEmpty() -> AreaSheetNote(strings.noOpenAreas)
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
        Text(text, style = DzhzTheme.type.small, color = DzhzTheme.colors.muted)
        if (action != null) TextLink(action, onAction, Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun AreaPickerRow(row: AreaRow, selected: Boolean, onClick: () -> Unit) {
    val strings = LibraryStrings.current
    val muted = DzhzTheme.colors.muted
    val primary = DzhzTheme.colors.accent
    val stats = row.stats
    val full = stats != null && stats.available == 0
    ListRow(
        row.name, titleLines = 1, titleWeight = if (selected) FontWeight.Bold else FontWeight.Medium, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
        trailing = {
            Text(
                when {
                    stats == null -> "—"
                    full -> strings.areaFull
                    else -> strings.areaFreeCount(stats.available, stats.total)
                },
                style = DzhzTheme.type.note, color = if (full) muted else DzhzTheme.colors.ink,
            )
            if (selected) Icon(Icons.Default.Check, strings.selectedDesc, tint = primary, modifier = Modifier.size(18.dp))
        },
        onClick = onClick,
    )
}
