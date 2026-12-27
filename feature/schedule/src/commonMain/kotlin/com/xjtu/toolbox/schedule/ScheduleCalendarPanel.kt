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
import io.github.dzhz.ui.controls.ChoiceTile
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

    LaunchedEffect(Unit) { sync.refreshPreferences() }

    ElementSheet(
        visible = visible,
        onDismissRequest = { visible = false },
        onDismissed = onDismiss,
        anchor = null,
        title = "系统日历",
        // 设置卡片自带左右边距，弹层不再叠一层，否则内容被挤窄
        contentPadding = PaddingValues(top = 14.dp, bottom = 16.dp),
    ) {
        Column(Modifier.fillMaxWidth()) {
            if (sync.supportsTermSync) {
                val p = sync.prefs
                val summary = sync.currentTermSummary()
                val statusPair = when {
                    sync.busy || sync.autoSyncRunning -> "同步中…" to NoticeTone.Info
                    p.lastSyncStatus == CalendarSyncRunStatus.SUCCESS -> "已同步" to NoticeTone.Success
                    p.lastSyncStatus == CalendarSyncRunStatus.NO_PERMISSION -> "缺少权限" to NoticeTone.Warning
                    p.lastSyncStatus == CalendarSyncRunStatus.TARGET_MISSING -> "目标日历不可用" to NoticeTone.Danger
                    p.lastSyncStatus == CalendarSyncRunStatus.FAILED -> "同步失败" to NoticeTone.Danger
                    else -> "尚未同步" to NoticeTone.Info
                }
                SmallTitle("课表同步")
                SettingsCard {
                    SwitchPreference(
                        title = "自动同步课表",
                        summary = if (p.autoSyncEnabled) {
                            "本学期课表有变化时，自动同步到所选日历"
                        } else {
                            "首次开启会先预览并请求日历权限"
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
                        title = "目标日历",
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
                        title = "课前提醒",
                        summary = reminderSummary(p.reminderMinutes),
                        enabled = !sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.Notifications, DzhzTheme.colors.accent)
                        },
                        onClick = { showReminders = true },
                    )
                    // 只给应用自建的日历改色，不动用户自己的日历
                    if (sync.supportsColor && p.targetCalendarId == null) ArrowPreference(
                        title = "日历颜色",
                        summary = p.calendarColor?.let { CourseColors.toHex(Color(it)) } ?: "默认",
                        enabled = !sync.busy,
                        startAction = {
                            SettingsIcon(Icons.Default.Palette, Color(p.calendarColor ?: DEFAULT_SYNC_CALENDAR_COLOR))
                        },
                        onClick = { showColor = true },
                    )
                    ArrowPreference(
                        title = if (p.lastSyncAtMs != null) "重新同步整学期课表" else "同步整学期课表",
                        summary = when {
                            summary != null -> "第 ${summary.startWeek}–${summary.endWeek} 周 · ${summary.courseCount} 门课（${summary.sessionCount} 节）"
                            else -> "直接写入系统日历，无需导出 ICS"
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
                                val target = p.lastSyncTargetName?.takeIf(String::isNotBlank)?.let { "\n写入「$it」" }.orEmpty()
                                "${p.lastSyncSummary}$target"
                            } else {
                                "仅管理本应用创建的课表日程，不会修改你手动创建或编辑的日历事件。"
                            },
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                        tone = statusPair.second,
                        title = "状态：${statusPair.first}",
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
                SmallTitle("导出")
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
            title = "日历颜色",
            summary = "系统日历里课表日程的颜色",
            initial = Color(sync.prefs.calendarColor ?: DEFAULT_SYNC_CALENDAR_COLOR),
            onDismiss = { showColor = false },
            onConfirm = { picked -> showColor = false; sync.setCalendarColor(picked?.toArgb()) },
        )
    }
}

internal fun reminderSummary(minutes: List<Int>?): String = when {
    minutes == null -> "不设置，保留日程上已有的提醒"
    minutes.isEmpty() -> "不提醒"
    else -> "提前 ${minutes.joinToString("、")} 分钟"
}

private val reminderChoices = listOf(5, 10, 15, 20, 30, 60)

@Composable
private fun ReminderPickerDialog(initial: List<Int>?, onDismiss: () -> Unit, onConfirm: (List<Int>?) -> Unit) {
    var picked by remember { mutableStateOf(initial) }
    RoundSheet(
        halfFirst = false,
        show = true,
        title = "课前提醒",
        summary = "最多选 $MAX_CALENDAR_REMINDERS 个；在系统日历里单独改过提醒的课不受影响",
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
                    ChoiceTile("不设置", picked == null, multiple = false, { picked = null }, Modifier.weight(1f))
                    ChoiceTile("不提醒", picked?.isEmpty() == true, multiple = false, { picked = emptyList() }, Modifier.weight(1f))
                }
                Spacer(Modifier.height(10.dp))
                AppOptionGroup(Modifier.fillMaxWidth()) {
                    reminderChoices.forEach { minutes ->
                        val selected = picked.orEmpty().contains(minutes)
                        AppCheckRow("提前 $minutes 分钟", selected) {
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
            DialogButtons("确定", { onConfirm(picked) }, cancel = "取消", onCancel = onDismiss)
        }
    }
}

/** 「导出日历 (ICS)」一行，和导入并排放在日历面板里。 */
@Composable
fun ExportIcsPreference(onClick: () -> Unit) {
    ArrowPreference(
        title = "导出日历文件 (ICS)",
        summary = "把正在看的学期存成文件，可导入其他日历应用",
        startAction = { SettingsIcon(Icons.Default.Download, DzhzTheme.colors.accent) },
        onClick = onClick,
    )
}

@Composable
private fun TargetCalendarPickerDialog(
    sync: ScheduleCalendarSync,
    onDismiss: () -> Unit,
) {
    val selectedId = sync.prefs.targetCalendarId
    RoundSheet(
        halfFirst = false,
        show = true,
        title = "选择目标日历",
        onDismissRequest = onDismiss,
    ) {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                ChoiceTile(
                    text = "岱宗盒子课表（默认 · 应用专属）",
                    note = "独立本地日历，与个人其他日程分开管理",
                    selected = selectedId == null,
                    multiple = false,
                    onClick = {
                        sync.selectTargetCalendar(null)
                        onDismiss()
                    },
                )
                if (sync.loadingCalendars) {
                    LoadingState("正在读取系统日历…", compact = true)
                } else if (sync.calendarsNeedPermission) {
                    Text(
                        "授权读取日历后可选择设备上其他可写日历。",
                        color = DzhzTheme.colors.muted,
                        fontSize = TextSizes.Note,
                        modifier = Modifier.padding(vertical = 4.dp, horizontal = 4.dp),
                    )
                    PillButton(
                        text = "授权并读取日历",
                        onClick = { sync.loadWritableCalendars(requestPermission = true) },
                        modifier = Modifier.fillMaxWidth(),
                        primary = true,
                    )
                } else {
                    sync.writableCalendars.filter { !it.isAppOwned }.forEach { cal ->
                        ChoiceTile(
                            text = cal.displayName,
                            note = cal.accountName.ifBlank { "系统可写日历" },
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
                text = "取消",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}
