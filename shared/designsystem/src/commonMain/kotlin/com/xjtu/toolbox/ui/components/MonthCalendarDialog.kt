package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.util.todayOnCampus
import com.xjtu.toolbox.util.weekdayZh
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.minus
import kotlinx.datetime.number
import kotlinx.datetime.plus
import kotlinx.datetime.yearMonth
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * 小月历：桌面、Web、iOS 选日期用。
 *
 * 键盘：方向键挪一天、一周，Home / End 到这周的头尾，PageUp / PageDown 翻月（按住 Shift 翻年），回车确定，Esc 关掉。
 */
@Composable
internal fun MonthCalendarDialog(
    show: Boolean,
    title: String,
    date: LocalDate,
    minDate: LocalDate,
    maxDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    if (!show) return
    var chosen by remember { mutableStateOf(date) }
    // 开着跨过零点时上下界会变：每次都按当前的界限收住
    val picked = chosen.coerceIn(minDate, maxDate)
    // 翻月时选中的日期跟着走，「确定」的总是屏上看得见的这一天
    val month = picked.yearMonth
    WindowDialog(
        show = true,
        title = title.ifBlank { "选择日期" },
        onDismissRequest = onDismiss,
    ) {
        Column {
            MonthHeader(month, minDate, maxDate) { chosen = picked.plus(it, DateTimeUnit.MONTH) }
            MonthGrid(
                month = month,
                picked = picked,
                range = minDate..maxDate,
                onPick = { chosen = it },
                // 窗口很矮（横屏的手机浏览器）时只滚日期，月份和按钮留在原处
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).calendarKeys(
                    onMove = { chosen = it(picked) },
                    onEnter = { onConfirm(picked) },
                ),
            )
            Spacer(Modifier.height(16.dp))
            Row {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                TextButton(
                    text = "确定",
                    onClick = { onConfirm(picked) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}

@Composable
private fun MonthHeader(month: YearMonth, minDate: LocalDate, maxDate: LocalDate, onMove: (months: Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        MonthArrow(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "上个月", month > minDate.yearMonth) { onMove(-1) }
        Text(
            "${month.year} 年 ${month.month.number} 月",
            modifier = Modifier.weight(1f),
            textAlign = TextAlign.Center,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Medium,
        )
        MonthArrow(Icons.AutoMirrored.Filled.KeyboardArrowRight, "下个月", month < maxDate.yearMonth) { onMove(1) }
    }
}

@Composable
private fun MonthArrow(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val color = MiuixTheme.colorScheme.onSurface
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(icon, contentDescription = label, tint = if (enabled) color else color.copy(alpha = DISABLED_ALPHA))
    }
}

/** 恒画六行：翻月时弹窗高度不变。 */
@Composable
private fun MonthGrid(
    month: YearMonth,
    picked: LocalDate,
    range: ClosedRange<LocalDate>,
    onPick: (LocalDate) -> Unit,
    modifier: Modifier,
) {
    val today = remember { todayOnCampus() }
    val source = remember { MutableInteractionSource() }
    val focused by source.collectIsFocusedAsState()
    val focus = remember { FocusRequester() }
    // 弹窗内容第一帧才挂上焦点树，早一帧要不到
    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { focus.requestFocus() } }
    Column(modifier.focusRequester(focus).focusable(interactionSource = source)) {
        Row(Modifier.clearAndSetSemantics { }) {
            for (name in WEEK) {
                Text(
                    name,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        for (week in monthWeeks(month)) {
            Row {
                for (day in week) {
                    Box(Modifier.weight(1f).height(CELL), contentAlignment = Alignment.Center) {
                        if (day != null) {
                            DayCell(day, day == picked, day == today, focused, enabled = day in range) { onPick(day) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: LocalDate, selected: Boolean, today: Boolean, gridFocused: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    Box(
        Modifier
            .size(CELL)
            // 键盘焦点整张月历一个：Tab 不必一天一天过，方向键来挑
            .focusProperties { canFocus = false }
            .then(if (selected && gridFocused) Modifier.border(2.dp, cs.primary.copy(alpha = 0.35f), CircleShape) else Modifier)
            .clip(CircleShape)
            .selectable(selected = selected, enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "${day.month.number} 月 ${day.day} 日 ${weekdayZh(day.dayOfWeek.isoDayNumber)}" + if (today) "，今天" else "" },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(CELL - 6.dp).background(if (selected) cs.primary else Color.Transparent, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                day.day.toString(),
                modifier = Modifier.clearAndSetSemantics { },
                style = MiuixTheme.textStyles.body2,
                fontWeight = if (selected || today) FontWeight.SemiBold else FontWeight.Normal,
                color = when {
                    !enabled -> cs.onSurface.copy(alpha = DISABLED_ALPHA)
                    selected -> cs.onPrimary
                    today -> cs.primary
                    else -> cs.onSurface
                },
            )
        }
    }
}

private fun Modifier.calendarKeys(onMove: ((LocalDate) -> LocalDate) -> Unit, onEnter: () -> Unit): Modifier = onKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
    if (event.key == Key.Enter || event.key == Key.NumPadEnter) {
        onEnter()
        return@onKeyEvent true
    }
    val move = calendarMove(event.key, event.isShiftPressed) ?: return@onKeyEvent false
    onMove(move)
    true
}

/** 这个键把选中的日期挪到哪；和月历无关的键是 null。 */
internal fun calendarMove(key: Key, shift: Boolean): ((LocalDate) -> LocalDate)? {
    val page = if (shift) DateTimeUnit.YEAR else DateTimeUnit.MONTH
    return when (key) {
        Key.DirectionLeft -> { { it.minus(1, DateTimeUnit.DAY) } }
        Key.DirectionRight -> { { it.plus(1, DateTimeUnit.DAY) } }
        Key.DirectionUp -> { { it.minus(1, DateTimeUnit.WEEK) } }
        Key.DirectionDown -> { { it.plus(1, DateTimeUnit.WEEK) } }
        Key.MoveHome -> { { it.minus(it.dayOfWeek.isoDayNumber - 1, DateTimeUnit.DAY) } }
        Key.MoveEnd -> { { it.plus(7 - it.dayOfWeek.isoDayNumber, DateTimeUnit.DAY) } }
        Key.PageUp -> { { it.minus(1, page) } }
        Key.PageDown -> { { it.plus(1, page) } }
        else -> null
    }
}

/** 六周，每周从周一起；不属于这个月的格子是 null。 */
internal fun monthWeeks(month: YearMonth): List<List<LocalDate?>> {
    val lead = month.firstDay.dayOfWeek.isoDayNumber - 1
    return List(6) { week ->
        List(7) { weekday ->
            val day = week * 7 + weekday - lead + 1
            if (day in 1..month.numberOfDays) LocalDate(month.year, month.month, day) else null
        }
    }
}

private val WEEK = listOf("一", "二", "三", "四", "五", "六", "日")
private val CELL = 40.dp
private const val DISABLED_ALPHA = 0.28f
