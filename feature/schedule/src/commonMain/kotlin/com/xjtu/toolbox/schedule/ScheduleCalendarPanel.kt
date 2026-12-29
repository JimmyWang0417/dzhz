package com.xjtu.toolbox.schedule

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.controls.ChoiceTile
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.feedback.NoticeTone
import io.github.dzhz.ui.feedback.NoticeBar
import io.github.dzhz.ui.feedback.LoadingState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Sync
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.controls.AppCheckRow
import io.github.dzhz.ui.lists.ArrowPreference
import io.github.dzhz.ui.lists.SettingsCard
import io.github.dzhz.ui.lists.SettingsIcon
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.lists.SmallTitle
import io.github.dzhz.ui.lists.SwitchPreference
import io.github.dzhz.ui.overlay.ElementSheet
import io.github.dzhz.ui.overlay.RoundSheet
import io.github.dzhz.ui.theme.TextSizes

/**
 * 「系统日历」管理面板（公共层）：
 * - 整学期课表同步、自动同步开关、目标日历选择与同步状态/最近结果；
 * - 通过 [platformContent] 嵌入各端特有的日历读取叠加与 ICS 导入项，导出 [onExport] 和导入放在一起；
 *   没有平台内容的端由这里单独画导出。
 */
@Composable
internal fun ScheduleCalendarSheet(
    sync: ScheduleCalendarSync,
    onDismiss: () -> Unit,
    onExport: (() -> Unit)? = null,
    platformContent: (@Composable (onDismissSheet: () -> Unit) -> Unit)? = null,
) {
    var visible by remember { mutableStateOf(true) }
    var showTargetPicker by remember { mutableStateOf(false) }
    var showReminders by remember { mutableStateOf(false) }
    var showColor by remember { mutableStateOf(false) }

    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    LaunchedEffect(Unit) { sync.refreshPreferences() }

    ElementSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = onDismiss,
        anchor = null,
        title = strings.calPanelTitle,
        // 设置卡片自带左右边距，弹层不再叠一层，否则内容被挤窄
        contentPadding = PaddingValues(top = 14.dp, bottom = 16.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (sync.supportsTermSync) {
                val p = sync.prefs
                val summary = sync.currentTermSummary()
                val statusPair = when {
                    sync.busy || sync.autoSyncRunning -> strings.calStatusSyncing to NoticeTone.Info
                    p.lastSyncStatus == CalendarSyncRunStatus.SUCCESS -> strings.calStatusSynced to NoticeTone.Success
                    p.lastSyncStatus == CalendarSyncRunStatus.NO_PERMISSION -> strings.calStatusNoPerm to NoticeTone.Warning
                    p.lastSyncStatus == CalendarSyncRunStatus.TARGET_MISSING -> strings.calStatusTargetMissing to NoticeTone.Danger
                    p.lastSyncStatus == CalendarSyncRunStatus.FAILED -> strings.calStatusFailed to NoticeTone.Danger
                    else -> strings.calStatusIdle to NoticeTone.Info
                }
                SmallTitle(strings.calSectionSync)
                SettingsCard {
                    SwitchPreference(
                        title = strings.calAutoSyncTitle,
                        summary = if (p.autoSyncEnabled) {
                            strings.calAutoSyncOnDesc
                        } else {
                            strings.calAutoSyncOffDesc
                        },
                        checked = p.autoSyncEnabled,
                        enabled = p.autoSyncEnabled || !sync.busy,
                        // 开着又正在同步：转圈，同步完才能关
                        loading = p.autoSyncEnabled && sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.Sync, DzhzTheme.colors.accent)
                        },
                        onCheckedChange = { on -> sync.setAutoSyncEnabled(on) },
                    )
                    ArrowPreference(
                        title = strings.calTargetTitle,
                        summary = sync.targetDisplayLabel(),
                        enabled = !sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.CalendarMonth, DzhzTheme.colors.accent)
                        },
                        onClick = {
                            sync.loadWritableCalendars(requestPermission = false)
                            showTargetPicker = true
                        },
                    )
                    if (sync.supportsReminders) ArrowPreference(
                        title = strings.calReminderTitle,
                        summary = reminderSummary(p.reminderMinutes, strings),
                        enabled = !sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.Notifications, DzhzTheme.colors.accent)
                        },
                        onClick = { showReminders = true },
                    )
                    // 只给应用自建的日历改色，不动用户自己的日历
                    if (sync.supportsColor && p.targetCalendarId == null) ArrowPreference(
                        title = strings.calColorTitle,
                        summary = p.calendarColor?.let { CourseColors.toHex(Color(it)) } ?: strings.calColorDefault,
                        enabled = !sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.Palette, Color(p.calendarColor ?: DEFAULT_SYNC_CALENDAR_COLOR))
                        },
                        onClick = { showColor = true },
                    )
                    ArrowPreference(
                        title = if (p.lastSyncAtMs != null) strings.calResyncTitle else strings.calSyncTitle,
                        summary = when {
                            summary != null -> strings.calTermSummary(summary.startWeek.toString(), summary.endWeek.toString(), summary.courseCount.toString(), summary.sessionCount.toString())
                            else -> strings.calSyncSummaryFallback
                        },
                        enabled = sync.hasTermTimetable(),
                        startAction = {
                            SettingsIcon(Icons.Default.Event, DzhzTheme.colors.accent)
                        },
                        onClick = { sync.prepareTermTimetable(enableAutoSyncOnConfirm = false) },
                    )
                    NoticeBar(
                        text = p.lastSyncError?.takeIf(String::isNotBlank)
                            ?: if (p.lastSyncSummary.isNotBlank()) {
                                // 日历名单独一行，备注长也不会从中间断开
                                val target = p.lastSyncTargetName?.takeIf(String::isNotBlank)?.let { strings.calNoticeTargetLine(it) }.orEmpty()
                                "${p.lastSyncSummary}$target"
                            } else {
                                strings.calNoticeDefault
                            },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        tone = statusPair.second,
                        title = strings.calStatusPrefix(statusPair.first),
                        trailing = {
                            p.lastSyncAtMs?.let { ts ->
                                Text(
                                    calendarSyncDateTime(ts),
                                    Modifier.padding(end = 10.dp),
                                    color = DzhzTheme.colors.muted,
                                    fontSize = TextSizes.Note,
                                )
                            }
                        },
                    )
                }
            }
            if (platformContent != null) {
                platformContent { visible = false }
            } else if (onExport != null) {
                SmallTitle(strings.calSectionExport)
                SettingsCard { ExportIcsPreference(onExport) }
            }
        }
    }

    if (showTargetPicker) {
        TargetCalendarPickerDialog(
            sync = sync,
            onDismiss = { showTargetPicker = false },
        )
    }
    if (showReminders) {
        ReminderPickerDialog(
            initial = sync.prefs.reminderMinutes,
            onDismiss = { showReminders = false },
            onConfirm = { showReminders = false; sync.setReminders(it) },
        )
    }
    if (showColor) {
        CourseColorPickerDialog(
            title = strings.calColorTitle,
            summary = strings.calColorDialogSummary,
            initial = Color(sync.prefs.calendarColor ?: DEFAULT_SYNC_CALENDAR_COLOR),
            onDismiss = { showColor = false },
            onConfirm = { picked -> showColor = false; sync.setCalendarColor(picked?.toArgb()) },
        )
    }
}

internal fun reminderSummary(
    minutes: List<Int>?,
    strings: com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current,
): String = when {
    minutes == null -> strings.calReminderNoneSet
    minutes.isEmpty() -> strings.calReminderOff
    else -> strings.calReminderSummary(minutes.joinToString(strings.weeksListSep))
}

private val reminderChoices = listOf(5, 10, 15, 20, 30, 60)

@Composable
private fun ReminderPickerDialog(initial: List<Int>?, onDismiss: () -> Unit, onConfirm: (List<Int>?) -> Unit) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    var picked by remember { mutableStateOf(initial) }
    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.calReminderTitle,
        summary = strings.calReminderDialogSummary(MAX_CALENDAR_REMINDERS.toString()),
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    ChoiceTile(strings.calReminderOptKeep, picked == null, multiple = false, { picked = null }, Modifier.weight(1f))
                    ChoiceTile(strings.calReminderOptOff, picked?.isEmpty() == true, multiple = false, { picked = emptyList() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                AppOptionGroup(Modifier.fillMaxWidth()) {
                    reminderChoices.forEach { minutes ->
                        val selected = picked.orEmpty().contains(minutes)
                        AppCheckRow(strings.calReminderOptMin(minutes.toString()), selected) {
                            val now = picked.orEmpty()
                            picked = when {
                                selected -> now - minutes
                                now.size < MAX_CALENDAR_REMINDERS -> (now + minutes).sorted()
                                else -> now
                            }
                        }
                    }
                }
            }
            DialogButtons(strings.actionConfirm, { onConfirm(picked) }, cancel = strings.customActionCancel, onCancel = onDismiss)
        }
    }
}

/** 「导出日历 (ICS)」一行，和导入并排放在日历面板里。 */
@Composable
fun ExportIcsPreference(onClick: () -> Unit) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    ArrowPreference(
        title = strings.calExportIcsTitle,
        summary = strings.calExportIcsSummary,
        startAction = { SettingsIcon(Icons.Default.Download, DzhzTheme.colors.accent) },
        onClick = onClick,
    )
}

@Composable
private fun TargetCalendarPickerDialog(
    sync: ScheduleCalendarSync,
    onDismiss: () -> Unit,
) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    val selectedId = sync.prefs.targetCalendarId
    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.calTargetPickerTitle,
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ChoiceTile(
                    text = strings.calTargetAppOwnedName,
                    note = strings.calTargetAppOwnedNote,
                    selected = selectedId == null,
                    multiple = false,
                    onClick = {
                        sync.selectTargetCalendar(null)
                        onDismiss()
                    },
                )
                if (sync.loadingCalendars) {
                    LoadingState(strings.calTargetLoading, compact = true)
                } else if (sync.calendarsNeedPermission) {
                    Text(
                        strings.calTargetPermHint,
                        color = DzhzTheme.colors.muted,
                        fontSize = TextSizes.Note,
                        modifier = Modifier.padding(vertical = 4.dp, horizontal = 4.dp),
                    )
                    PillButton(
                        text = strings.calTargetGrantBtn,
                        onClick = { sync.loadWritableCalendars(requestPermission = true) },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                } else {
                    sync.writableCalendars.filter { !it.isAppOwned }.forEach { cal ->
                        ChoiceTile(
                            text = cal.displayName,
                            note = cal.accountName.ifBlank { strings.calTargetWritableFallback },
                            selected = cal.calendarId != null && cal.calendarId == selectedId,
                            multiple = false,
                            onClick = {
                                sync.selectTargetCalendar(cal)
                                onDismiss()
                            },
                        )
                    }
                }
            }
            PillButton(
                text = strings.customActionCancel,
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
