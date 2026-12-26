package com.xjtu.toolbox.ui.components

import androidx.compose.runtime.Composable
import kotlinx.datetime.LocalDate

/** 选一个日期：Android 上调系统的月历；没有系统月历的端用 [MonthCalendarDialog]。 */
@Composable
expect fun AppDatePickerDialog(
    show: Boolean,
    title: String,
    date: LocalDate,
    minDate: LocalDate,
    maxDate: LocalDate,
    onDismiss: () -> Unit,
    onConfirm: (LocalDate) -> Unit,
)
