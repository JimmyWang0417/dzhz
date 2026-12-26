package com.xjtu.toolbox.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.datetime.LocalDate
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.NumberPicker
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

private fun isLeapYear(year: Int): Boolean =
    (year % 4 == 0 && year % 100 != 0) || year % 400 == 0

private fun daysInMonth(year: Int, month: Int): Int = when (month) {
    1, 3, 5, 7, 8, 10, 12 -> 31
    4, 6, 9, 11 -> 30
    2 -> if (isLeapYear(year)) 29 else 28
    else -> 30
}

private fun pad2(value: Int): String = if (value < 10) "0$value" else value.toString()

/** JVM/Skiko/HarmonyOS MIUIX three-wheel date picker dialog clamped strictly to [minDate]..[maxDate]. */
@Composable
actual fun AppDatePickerDialog(
    show: Boolean,
    title: String,
    date: LocalDate,
    minDate: LocalDate,
    maxDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
) {
    if (!show) return
    val lower = minOf(minDate, maxDate)
    val upper = maxOf(minDate, maxDate)
    val initial = maxOf(lower, minOf(upper, date))
    var year by remember(lower, upper, initial) { mutableIntStateOf(initial.year) }
    var month by remember(lower, upper, initial) { mutableIntStateOf(initial.month.ordinal + 1) }
    var day by remember(lower, upper, initial) { mutableIntStateOf(initial.day) }

    val minMonth = if (year == lower.year) lower.month.ordinal + 1 else 1
    val maxMonth = if (year == upper.year) upper.month.ordinal + 1 else 12
    val clampedMonth = month.coerceIn(minMonth, maxMonth)
    if (clampedMonth != month) month = clampedMonth

    val minDay = if (year == lower.year && clampedMonth == lower.month.ordinal + 1) lower.day else 1
    val maxDay = minOf(
        daysInMonth(year, clampedMonth),
        if (year == upper.year && clampedMonth == upper.month.ordinal + 1) upper.day else 31,
    )
    val clampedDay = day.coerceIn(minDay, maxDay)
    if (clampedDay != day) day = clampedDay

    val selected = LocalDate(year, clampedMonth, clampedDay)
    val summary = "${selected.year}-${pad2(clampedMonth)}-${pad2(clampedDay)}"

    WindowDialog(
        show = true,
        title = title.ifBlank { "选择日期" },
        summary = summary,
        onDismissRequest = onDismiss,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NumberPicker(
                    value = year,
                    onValueChange = { year = it.coerceIn(lower.year, upper.year) },
                    range = lower.year..upper.year,
                    label = { "${it}年" },
                    visibleItemCount = 5,
                    modifier = Modifier.weight(1.25f),
                    textStyle = MiuixTheme.textStyles.body1,
                )
                NumberPicker(
                    value = clampedMonth,
                    onValueChange = { month = it.coerceIn(minMonth, maxMonth) },
                    range = minMonth..maxMonth,
                    label = { "${it}月" },
                    visibleItemCount = 5,
                    modifier = Modifier.weight(1f),
                    textStyle = MiuixTheme.textStyles.body1,
                )
                NumberPicker(
                    value = clampedDay,
                    onValueChange = { day = it.coerceIn(minDay, maxDay) },
                    range = minDay..maxDay,
                    label = { "${it}日" },
                    visibleItemCount = 5,
                    modifier = Modifier.weight(1f),
                    textStyle = MiuixTheme.textStyles.body1,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row {
                TextButton(text = "取消", onClick = onDismiss, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                TextButton(
                    text = "确定",
                    onClick = { onConfirm(selected) },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.textButtonColorsPrimary(),
                )
            }
        }
    }
}
