package com.xjtu.toolbox.inbox

import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.SwatchRow
import io.github.dzhz.ui.lists.PreferenceItem
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import io.github.dzhz.ui.platform.BackHandler
import com.xjtu.toolbox.schedule.CourseColorPickerDialog
import com.xjtu.toolbox.schedule.CourseColors
import com.xjtu.toolbox.schedule.TermWeeks
import io.github.dzhz.ui.controls.AppWheelPicker
import io.github.dzhz.ui.controls.AppDatePickerDialog
import io.github.dzhz.ui.overlay.AppDropdownPreference
import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.controls.AppOptionGroup
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.l10n.L10nFormat
import com.xjtu.toolbox.notice.l10n.NoticeStrings
import com.xjtu.toolbox.notice.l10n.NoticeStringsTable
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant
import io.github.dzhz.ui.fields.TextField
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.overlay.RoundDialog

/** 新待办默认几点截止：当天结束。用户只改日期时不用再动时间。 */
private const val DEFAULT_DUE_HOUR = 23
private const val DEFAULT_DUE_MINUTE = 59

/** 日期最多往后挑这么久（AppDatePickerDialog 要上下界）。 */
private const val MAX_DAYS_AHEAD = 365

/**
 * 新建一条自建待办：两个输入框 + 一组设置行（截止、时间、重要程度、颜色），各行点开就地选。
 *
 * 待办**不占时段**，只要一个截止；提醒不在这里问，由 [SelfTodoRules.reminderAt] 推算
 * （截止前 48 小时，撞上 0–7 点顺延到 7 点）。
 */
@Composable
internal fun AddTodoSheet(termStart: LocalDate?, onDismiss: () -> Unit) {
    val strings = NoticeStrings.current
    val today = remember { todayOnCampus() }
    var title by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var colorArgb by remember { mutableStateOf<Int?>(null) }
    // 选了科目就是作业：显示和颜色都跟思源学堂作业一样走那门课。课名取自看过的课表
    var course by remember { mutableStateOf<String?>(null) }
    val courses = remember { com.xjtu.toolbox.schedule.ScheduleColorSeen.names().distinct().sorted() }
    var importance by remember { mutableIntStateOf(InboxRules.IMPORTANCE_NONE) }
    val due = remember { DueChoice(today, today, DEFAULT_DUE_HOUR, DEFAULT_DUE_MINUTE, none = false) }
    val importanceOptions = importanceChoices(strings)

    RoundSheet(
        halfFirst = false,
        show = true,
        title = strings.actionAddTodo,
        onDismissRequest = onDismiss,
    ) {
        // 面板是限高的 Column：滚动区用 weight(fill = false)，「添加」才不会被挤出去
        Column(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .overScrollVertical()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TextField(
                    value = title,
                    onValueChange = { title = it.take(80) },
                    label = strings.todoTitleLabel,
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextField(
                    value = note,
                    onValueChange = { note = it.take(500) },
                    label = strings.todoNoteLabel,
                    maxLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                AppOptionGroup {
                    DueRows(due, termStart)
                    AppDropdownPreference(
                        title = strings.menuImportance,
                        items = importanceOptions.map { it.first },
                        selectedIndex = importanceOptions.indexOfFirst { it.second == importance }.coerceAtLeast(0),
                        onSelectedIndexChange = { importance = importanceOptions[it].second },
                    )
                    if (courses.isNotEmpty()) {
                        AppDropdownPreference(
                            title = strings.todoCourseTitle,
                            summary = if (course == null) strings.todoCourseSummary else null,
                            items = listOf(strings.todoNotCourse) + courses,
                            selectedIndex = course?.let { courses.indexOf(it) + 1 } ?: 0,
                            onSelectedIndexChange = { course = if (it == 0) null else courses[it - 1] },
                        )
                    }
                    AnimatedVisibility(visible = course == null) {
                        TodoColorRow(current = colorArgb, onPick = { colorArgb = it })
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            PillButton(
                text = strings.actionAdd,
                onClick = {
                    val todo = SelfTodoStore.create(
                        title = title,
                        content = note,
                        dueDate = due.value,
                        colorArgb = colorArgb,
                        course = course,
                    )
                    // 重要程度按「收纳里那条」存（学校推来的待办也能标），所以建完再贴
                    if (todo != null && importance != InboxRules.IMPORTANCE_NONE) {
                        InboxStore.setImportance(SelfTodoRules.inboxId(todo.id), importance)
                    }
                    onDismiss()
                },
                enabled = title.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
                primary = true,
            )
        }
    }

    DueDatePicker(due)
}

/** 「11月20日 周五」：菜单里放得下的短日期。 */
private fun shortDate(date: LocalDate): String =
    "${L10nFormat.monthDay(date)} ${L10nFormat.weekdayShort(date.dayOfWeek)}"

/** 颜色一行：右边几个快捷色片 + 调色盘，点色片直接用。 */
@Composable
private fun TodoColorRow(current: Int?, onPick: (Int?) -> Unit) {
    PreferenceItem(title = NoticeStrings.current.todoColorTitle, below = { TodoSwatches(current, onPick) })
}

/** 待办能用的颜色：「自动」是待办自己的颜色，中间取课程用过的，最后那颗彩虹点开调色盘。 */
@Composable
private fun TodoSwatches(current: Int?, onPick: (Int?) -> Unit) {
    val strings = NoticeStrings.current
    var showPalette by remember { mutableStateOf(false) }
    // revision 变了说明课程颜色改过，跟着重读一遍。自选色不在课程颜色里时放在最前面，始终看得到现在用的是哪个
    val colors = remember(CourseColors.revision, current) {
        val quick = CourseColors.palette().map { it.toArgb() }
        (listOfNotNull(current?.takeIf { it !in quick }) + quick).distinct().map { Color(it) }
    }
    if (showPalette) {
        CourseColorPickerDialog(
            title = strings.todoColorPickerTitle,
            summary = strings.todoColorPickerSummary,
            initial = current?.let { Color(it) } ?: Color(InboxCategories.argb(InboxCategories.SELF)),
            onDismiss = { showPalette = false },
            onConfirm = { picked ->
                onPick(picked?.toArgb())
                showPalette = false
            },
        )
    }
    SwatchRow(
        colors = colors,
        selected = current?.let { Color(it) },
        onSelect = { onPick(it.toArgb()) },
        onAuto = { onPick(null) },
        more = { showPalette = true },
    )
}

/** 重要程度的四档；文案与 [InboxRules.importanceLabel] 一致，这里多一个「普通」。 */
private fun importanceChoices(strings: NoticeStringsTable): List<Pair<String, Int>> = listOf(
    strings.importanceNormal to InboxRules.IMPORTANCE_NONE,
    strings.importanceLow to InboxRules.IMPORTANCE_LOW,
    strings.importanceMedium to InboxRules.IMPORTANCE_MEDIUM,
    strings.importanceHigh to InboxRules.IMPORTANCE_HIGH,
)

/** 「10月30日 · 第9周周五」；不知道开学日期或不在学期内时只给「周五」。 */
internal fun dateText(date: LocalDate, termStart: LocalDate?, strings: NoticeStringsTable = NoticeStrings.current): String {
    val week = termStart?.let { TermWeeks.weekOf(it, date) }?.takeIf { it in 1..TermWeeks.MAX_REASONABLE }
    val dateStr = L10nFormat.monthDay(date)
    val weekdayStr = L10nFormat.weekdayShort(date.dayOfWeek)
    return if (week != null) {
        strings.todoDateWithWeek(dateStr, week, weekdayStr)
    } else {
        strings.todoDateNoWeek(dateStr, weekdayStr)
    }
}

/** 截止的选择，新建和修改共用一份。[value] 是存下去的写法，null 是不设截止。 */
private class DueChoice(val today: LocalDate, day: LocalDate, hour: Int, minute: Int, none: Boolean) {
    var day by mutableStateOf(day)
    var hour by mutableIntStateOf(hour)
    var minute by mutableIntStateOf(minute)
    var none by mutableStateOf(none)
    var picking by mutableStateOf(false)
    val value get() = if (none) null else SelfTodoRules.dueAt(day, hour, minute)
}

/** 截止两行：日期从下拉里挑（今天、明天、本周日、选择日期、不设截止），时间点开出滚轮。 */
@Composable
private fun DueRows(due: DueChoice, termStart: LocalDate?) {
    val strings = NoticeStrings.current
    var editingTime by remember { mutableStateOf(false) }
    val quickDays = remember(due.today, strings) {
        listOf(
            strings.dayToday to due.today,
            strings.dayTomorrow to due.today.plus(1, DateTimeUnit.DAY),
            strings.dayDayAfterTomorrow to due.today.plus(2, DateTimeUnit.DAY),
            strings.dayThisSunday to due.today.plus(7 - due.today.dayOfWeek.isoDayNumber, DateTimeUnit.DAY),
        ).distinctBy { it.second }
    }
    val choices = quickDays.map { it.first } +
        listOfNotNull(shortDate(due.day).takeIf { quickDays.none { q -> q.second == due.day } }) +
        listOf(strings.duePickDate, strings.dueNone)
    AppDropdownPreference(
        title = strings.dueLabel,
        summary = if (due.none) null else dateText(due.day, termStart, strings),
        items = choices,
        selectedIndex = if (due.none) choices.lastIndex else quickDays.indexOfFirst { it.second == due.day }.takeIf { it >= 0 } ?: quickDays.size,
        onSelectedIndexChange = { index ->
            when {
                index == choices.lastIndex -> due.none = true
                index == choices.lastIndex - 1 -> due.picking = true
                else -> {
                    due.none = false
                    quickDays.getOrNull(index)?.let { due.day = it.second }
                }
            }
        },
    )
    AnimatedVisibility(visible = !due.none) {
        Column {
            PreferenceItem(
                title = strings.dueTimeLabel,
                trailing = {
                    Text(
                        "${formatTwoDigits(due.hour)}:${formatTwoDigits(due.minute)}",
                        style = DzhzTheme.type.small,
                        color = if (editingTime) DzhzTheme.colors.accent else DzhzTheme.colors.muted,
                    )
                },
                onClick = { editingTime = !editingTime },
            )
            AnimatedVisibility(visible = editingTime) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 48.dp).padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppWheelPicker(due.hour, { due.hour = it }, 0..23, strings.unitHour, Modifier.weight(1f))
                    Text(":", style = DzhzTheme.type.title, color = DzhzTheme.colors.muted)
                    AppWheelPicker(due.minute, { due.minute = it }, 0..59, strings.unitMinute, Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DueDatePicker(due: DueChoice) = AppDatePickerDialog(
    show = due.picking,
    title = NoticeStrings.current.dueDateTitle,
    date = due.day,
    minDate = due.today,
    maxDate = due.today.plus(MAX_DAYS_AHEAD, DateTimeUnit.DAY),
    onDismiss = { due.picking = false },
    onConfirm = { picked ->
        due.day = picked
        due.none = false
        due.picking = false
    },
)

/**
 * 改一条自建待办的截止（长按抽屉里的「改截止」）。
 *
 * 改完之后这条会按新的截止**重新提醒一次**：[SelfTodoStore.setDue] 落盘后，宿主在
 * [SelfTodoHooks.onChanged] 里看到截止变了，就把「已提醒」的记录清掉再按新时间排期。
 */
@Composable
internal fun EditDueDialog(
    title: String,
    /** 现在的截止（毫秒）；null = 原来不设截止 */
    currentDue: Long?,
    termStart: LocalDate?,
    onDismiss: () -> Unit,
    onConfirm: (String?) -> Unit,
) {
    val strings = NoticeStrings.current
    val common = CommonStrings.current
    val today = remember { todayOnCampus() }
    val current = remember(currentDue) {
        currentDue?.let { Instant.fromEpochMilliseconds(it).toLocalDateTime(CampusTimeZone) }
    }
    // 原来的截止已经过了就不沿用那一天（日期选择器也不让选过去）
    val due = remember(current, today) {
        DueChoice(today, current?.date?.takeIf { it >= today } ?: today, current?.hour ?: DEFAULT_DUE_HOUR, current?.minute ?: DEFAULT_DUE_MINUTE, none = currentDue == null)
    }

    BackHandler { onDismiss() }
    RoundDialog(show = true, title = strings.menuEditDue, summary = title, onDismissRequest = onDismiss) {
        Column {
            AppOptionGroup { DueRows(due, termStart) }
            Spacer(Modifier.height(16.dp))
            DialogButtons(
                common.save,
                { onConfirm(due.value) },
                cancel = common.cancel,
                onCancel = onDismiss,
            )
        }
    }

    DueDatePicker(due)
}

/**
 * 待办颜色：一块显示当前色，右上角「调色盘」进完整面板（色板 + Hex，和课程颜色同一个面板），
 * 下面那排快捷色片取自「日程里出现过的颜色」——课表与自建日程里那些课的颜色，
 * 用户挑过的自选色和没挑过的默认色都算（见 `CourseColors.palette`）。
 *
 * 只负责「挑」，落盘交给 [onPick]：新建抽屉先记在本地状态里，长按抽屉直接写回那条待办。
 */
@Composable
internal fun TodoColorField(current: Int?, onPick: (Int?) -> Unit) {
    val strings = NoticeStrings.current
    val empty = remember(CourseColors.revision) { CourseColors.palette().isEmpty() }
    Text(strings.todoColorTitle, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    Spacer(Modifier.height(4.dp))
    TodoSwatches(current, onPick)
    Spacer(Modifier.height(4.dp))
    if (empty) Text(strings.todoNoCoursesColorHint, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
}

/** 长按抽屉里的重要程度：四档单选。只影响角标与通知措辞，不参与排序。 */
@Composable
internal fun ImportanceRow(level: Int, onPick: (Int) -> Unit) {
    val strings = NoticeStrings.current
    val choices = importanceChoices(strings)
    Text(strings.menuImportance, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    Spacer(Modifier.height(6.dp))
    AppSegmentedTabs(
        tabs = choices.map { it.first },
        selectedTabIndex = choices.indexOfFirst { it.second == level }.coerceAtLeast(0),
        onTabSelected = { onPick(choices[it].second) },
        compact = true,
    )
}
