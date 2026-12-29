package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.controls.AppSegmentedTabs
import io.github.dzhz.ui.theme.strong
import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.overlay.DialogButtons
import io.github.dzhz.ui.lists.Dot
import io.github.dzhz.ui.controls.AppIconButton
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.PaddingValues
import io.github.dzhz.ui.controls.NumberGrid
import io.github.dzhz.ui.surface.SolidCard
import io.github.dzhz.ui.controls.AppWheelPicker
import io.github.dzhz.ui.controls.PillButton
import io.github.dzhz.ui.controls.TextLinkDefaults
import io.github.dzhz.ui.controls.TextLink
import io.github.dzhz.ui.overlay.RoundDialog
import io.github.dzhz.ui.overlay.RoundSheet
import com.xjtu.toolbox.util.WEEKDAY_CHARS_ZH
import com.xjtu.toolbox.util.formatTwoDigits
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.dzhz.ui.feedback.overScrollVertical
import io.github.dzhz.ui.fields.TextField
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor

/** 日程能选的时段：一整天，结束最晚 24:00。周视图、桌面卡片按真实钟点画，早晚都有位置。 */
private const val PICK_START_HOUR = 0
private const val PICK_END_HOUR = 24

data class CustomCourseDraft(
    val courseName: String = "",
    val location: String = "",
    val note: String = "",
    val dayOfWeek: Int = 1,
    val startHour: Int = 8,
    val startMinute: Int = 0,
    val endHour: Int = 9,
    val endMinute: Int = 0,
    val selectedWeeks: Set<Int> = emptySet(),  // 默认空，由 Dialog 用 totalWeeks 填充
    val colorHex: String? = null,
    val slots: List<CustomCourseSlot> = emptyList(),
    val activeSlotIndex: Int = 0,
    val preferredDuration: Int? = null,
)

data class CustomCourseSlot(
    val location: String,
    val dayOfWeek: Int,
    val startMinute: Int,
    val endMinute: Int,
    val weeks: Set<Int>,
    val duration: Int,
)

internal fun shiftedScheduleEnd(startMinute: Int, duration: Int): Int =
    (startMinute + duration).coerceAtMost(PICK_END_HOUR * 60)

/**
 * 自定义日程编辑弹窗
 * @param existing 编辑已有课程时传入，为 null 表示新增
 * @param termCode 当前学期代码
 * @param onSave 保存回调
 * @param onDelete 删除回调（仅编辑模式）
 * @param onDismiss 关闭回调
 */
@Composable
fun CustomCourseDialog(
    show: MutableState<Boolean> = mutableStateOf(true),
    existing: CustomCourse? = null,
    termCode: String,
    totalWeeks: Int = 20,
    draft: CustomCourseDraft = CustomCourseDraft(),
    onAutoSave: ((CustomCourseDraft) -> Unit)? = null,
    onSave: (List<CustomCourse>) -> Unit,
    onDelete: ((CustomCourse) -> Unit)? = null,
    onDismiss: () -> Unit
) {
    val isEdit = existing != null
    val dayMinutes = PICK_END_HOUR * 60

    // 已有日程的起止和周视图、桌面卡片同一个算法（老日程没存钟点的也按同一规则还原）
    val existingClock = remember(existing) { existing?.toCourseItem()?.clockMinutes(XjtuTime.isSummerTime()) }
    val initialStartMinuteOfDay = remember(existing, draft) {
        existingClock?.first
            ?: (draft.startHour.coerceIn(PICK_START_HOUR, PICK_END_HOUR - 1) * 60 + draft.startMinute.coerceIn(0, 59))
    }
    val initialEndMinuteOfDay = remember(existing, draft, initialStartMinuteOfDay) {
        existingClock?.second ?: run {
            val draftMinutes = draft.endHour.coerceIn(PICK_START_HOUR, PICK_END_HOUR) * 60 + draft.endMinute.coerceIn(0, 59)
            (if (draftMinutes > initialStartMinuteOfDay) draftMinutes else initialStartMinuteOfDay + 60)
                .coerceAtMost(dayMinutes)
        }
    }
    var courseName by remember(existing, draft) {
        mutableStateOf(if (existing != null) existing.courseName else draft.courseName)
    }
    val teacher = existing?.teacher.orEmpty()
    val useSavedColors = LocalUseSavedCourseColors.current
    val colorOwner = remember { CourseColorOwner.current() }
    var color by remember(existing, draft, useSavedColors) {
        mutableStateOf(existing?.takeIf { useSavedColors }?.let { CourseColors.of(it.courseName) }
            ?: draft.colorHex?.let(CourseColors::parseHex))
    }
    var location by remember(existing, draft) {
        mutableStateOf(if (existing != null) existing.location else draft.location)
    }
    var note by remember(existing, draft) {
        mutableStateOf(if (existing != null) decodeAgendaNote(existing.note) else draft.note)
    }
    var dayOfWeek by remember(existing, draft) {
        mutableIntStateOf((if (existing != null) existing.dayOfWeek else draft.dayOfWeek).coerceIn(1, 7))
    }
    var startHour by remember { mutableIntStateOf((initialStartMinuteOfDay / 60).coerceIn(PICK_START_HOUR, PICK_END_HOUR - 1)) }
    var startMinute by remember { mutableIntStateOf((initialStartMinuteOfDay % 60).coerceIn(0, 59)) }
    var endHour by remember { mutableIntStateOf((initialEndMinuteOfDay / 60).coerceIn(PICK_START_HOUR, PICK_END_HOUR)) }
    var endMinute by remember { mutableIntStateOf((initialEndMinuteOfDay % 60).coerceIn(0, 59)) }
    // 原有日程里超出本学期周数的周（比如教务后来缩了学期）：界面上选不到，保存时原样带回，不悄悄丢掉
    val beyondWeeks = remember(existing, totalWeeks) {
        existing?.weekBits.orEmpty().mapIndexedNotNull { i, c -> if (c == '1' && i + 1 > totalWeeks) i + 1 else null }.toSet()
    }
    var selectedWeeks by remember(existing, draft) {
        mutableStateOf(
            if (existing != null) {
                existing.weekBits
                    .mapIndexedNotNull { i, c -> if (c == '1') i + 1 else null }
                    .filter { it in 1..totalWeeks }
                    .toSet()
            } else {
                val filtered = draft.selectedWeeks.filter { it in 1..totalWeeks }.toSet()
                if (filtered.isEmpty() && draft.slots.isEmpty()) (1..totalWeeks).toSet() else filtered
            }
        )
    }

    var slots by remember(existing, draft) { mutableStateOf(draft.slots.map { slot -> slot.copy(weeks = slot.weeks.filter { it in 1..totalWeeks }.toSet()) }) }
    var activeSlotIndex by remember(existing, draft) { mutableIntStateOf(draft.activeSlotIndex) }
    var duration by remember { mutableIntStateOf(draft.preferredDuration ?: (initialEndMinuteOfDay - initialStartMinuteOfDay).coerceAtLeast(1)) }

    fun currentSlot() = CustomCourseSlot(
        location, dayOfWeek, startHour * 60 + startMinute,
        endHour * 60 + if (endHour == PICK_END_HOUR) 0 else endMinute,
        selectedWeeks, duration,
    )

    fun allSlots(): List<CustomCourseSlot> =
        if (slots.isEmpty()) listOf(currentSlot())
        else slots.toMutableList().apply { this[activeSlotIndex] = currentSlot() }

    fun buildDraft(): CustomCourseDraft {
        val draftSafeEndMinute = if (endHour == PICK_END_HOUR) 0 else endMinute
        return CustomCourseDraft(
            courseName = courseName,
            location = location,
            note = note,
            dayOfWeek = dayOfWeek,
            startHour = startHour,
            startMinute = startMinute,
            endHour = endHour,
            endMinute = draftSafeEndMinute,
            selectedWeeks = selectedWeeks,
            colorHex = color?.let(CourseColors::toHex),
            slots = if (slots.size > 1) allSlots() else emptyList(),
            activeSlotIndex = if (slots.size > 1) activeSlotIndex else 0,
            preferredDuration = duration,
        )
    }

    val safeEndMinute = if (endHour == PICK_END_HOUR) 0 else endMinute
    val startTotalMinutes = startHour * 60 + startMinute
    val endTotalMinutes = endHour * 60 + safeEndMinute
    val isTimeValid = endTotalMinutes > startTotalMinutes

    // 正在调哪一端的钟点（null = 滚轮收起）
    var editingTime by remember { mutableStateOf<Int?>(null) }
    // 周次不是全部 / 单周 / 双周时一打开就展开格子，免得看不出选了哪几周
    var customWeeks by remember(existing, draft) {
        val all = (1..totalWeeks).toSet()
        mutableStateOf(selectedWeeks != all && selectedWeeks != all.filter { it % 2 == 1 }.toSet() && selectedWeeks != all.filter { it % 2 == 0 }.toSet())
    }

    var singleWeek by remember { mutableStateOf(selectedWeeks.size == 1) }

    fun openSlot(index: Int) {
        val slot = slots[index]
        activeSlotIndex = index
        location = slot.location
        dayOfWeek = slot.dayOfWeek
        startHour = slot.startMinute / 60
        startMinute = slot.startMinute % 60
        endHour = slot.endMinute / 60
        endMinute = slot.endMinute % 60
        duration = slot.duration
        selectedWeeks = slot.weeks
        val all = (1..totalWeeks).toSet()
        customWeeks = slot.weeks != all && slot.weeks != all.filter { it % 2 == 1 }.toSet() &&
            slot.weeks != all.filter { it % 2 == 0 }.toSet()
        singleWeek = slot.weeks.size == 1
        editingTime = null
    }

    fun updateEndFromStart() {
        val end = shiftedScheduleEnd(startHour * 60 + startMinute, duration)
        endHour = end / 60
        endMinute = end % 60
    }

    fun updateDuration() {
        val minutes = endHour * 60 + endMinute - (startHour * 60 + startMinute)
        if (minutes > 0) duration = minutes
    }

    val showDeleteConfirm = remember { mutableStateOf(false) }
    // 选色面板：主抽屉里只放入口，色板和 Hex 在面板里（和课程颜色共用同一块面板）
    var showColorPicker by remember { mutableStateOf(false) }

    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    if (showColorPicker) {
        CourseColorPickerDialog(
            title = strings.customColorTitle,
            summary = strings.customColorSummary,
            initial = color ?: defaultCourseColor(courseName),
            onDismiss = { showColorPicker = false },
            onConfirm = { picked ->
                color = picked
                showColorPicker = false
            },
        )
    }

    // ── 删除确认 ──
    if (existing != null && showDeleteConfirm.value) {
        RoundDialog(
            show = showDeleteConfirm.value,
            title = strings.customDeleteTitle,
            summary = strings.customDeleteConfirm(existing.courseName),
            onDismissRequest = { showDeleteConfirm.value = false }
        ) {
            DialogButtons(
                strings.customActionDelete, { onDelete?.invoke(existing); onDismiss() },
                cancel = strings.customActionCancel, onCancel = { showDeleteConfirm.value = false }, danger = true,
            )
        }
    }

    // ── 主编辑面板 ──
    RoundSheet(
        halfFirst = false,
        show = show.value,
        title = if (isEdit) strings.customTitleEdit else strings.customTitleAdd,
        onDismissRequest = {
            if (!isEdit) onAutoSave?.invoke(buildDraft())
            show.value = false
            onDismiss()
        }
    ) {
        // 面板本身是一个限高（窗口高 − 状态栏）的 Column。可滚动区必须用 weight(fill = false)：
        // 不限高的 verticalScroll 会把剩余高度吃光，底部的保存 / 删除按钮就被挤出面板。
        // 这样内容少时面板贴合内容高度，内容多时中间滚动、按钮始终钉在底部。
        Column(Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .weight(1f, fill = false)
                .overScrollVertical()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ── 名称（右侧色点就是颜色入口）/ 地点 / 备注 ──
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextField(
                    value = courseName,
                    onValueChange = { courseName = it },
                    label = strings.customFieldName,
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                // 当前生效的颜色；没单独设过时是按名称哈希出来的默认色。点开选色面板（与课程颜色同一个）
                AppIconButton(
                    {
                        if (useSavedColors) showColorPicker = true
                        else com.xjtu.toolbox.platform.showBriefMessage(strings.errDemoUnavailable)
                    },
                    Modifier.size(48.dp).semantics { contentDescription = strings.customCdColor },
                ) {
                    Dot(color ?: defaultCourseColor(courseName), size = 22.dp)
                }
            }
            if (!isEdit) {
                if (slots.size > 1) {
                    val selected = activeSlotIndex
                    SectionHeader(strings.customSlotHeader((selected + 1).toString(), slots.size.toString()))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton(strings.customSlotPrev, { slots = allSlots(); openSlot(selected - 1) }, Modifier.weight(1f), small = true, enabled = selected > 0)
                        PillButton(strings.customSlotNext, { slots = allSlots(); openSlot(selected + 1) }, Modifier.weight(1f), small = true, enabled = selected < slots.lastIndex)
                        PillButton(strings.customSlotRemove, {
                            slots = allSlots().filterIndexed { index, _ -> index != selected }
                            openSlot(selected.coerceAtMost(slots.lastIndex))
                        }, Modifier.weight(1f), danger = true, tonal = true, small = true)
                    }
                }
                TextLink(
                    text = strings.customSlotAdd,
                    onClick = {
                        slots = allSlots() + currentSlot().copy(location = "")
                        openSlot(slots.lastIndex)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = TextLinkDefaults.TouchPadding,
                )
            }
            TextField(
                value = location,
                onValueChange = { location = it },
                label = strings.customFieldLocation,
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            TextField(
                value = note,
                onValueChange = { note = it },
                label = strings.customFieldNote,
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            SectionHeader(strings.customSectionWeekday)
            WeekdaySelectorRow(
                dayOfWeek = dayOfWeek,
                onDaySelect = { dayOfWeek = it }
            )

            // ── 时间：平时两块显示钟点，点哪块才在下面展开那一块的滚轮 ──
            val durationMinutes = endTotalMinutes - startTotalMinutes
            SectionHeader(
                title = strings.customSectionTime,
                trailing = if (isTimeValid) formatDuration(durationMinutes, strings) else strings.customTimeInvalid,
                trailingColor = if (isTimeValid) DzhzTheme.colors.muted
                else DzhzTheme.colors.danger
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TimeChip(
                    strings.customTimeStart, "${formatTwoDigits(startHour)}:${formatTwoDigits(startMinute)}",
                    editingTime == TIME_START, Modifier.weight(1f),
                ) { editingTime = if (editingTime == TIME_START) null else TIME_START }
                TimeChip(
                    strings.customTimeEnd, "${formatTwoDigits(endHour)}:${formatTwoDigits(safeEndMinute)}",
                    editingTime == TIME_END, Modifier.weight(1f), error = !isTimeValid,
                ) { editingTime = if (editingTime == TIME_END) null else TIME_END }
            }
            androidx.compose.animation.AnimatedVisibility(editingTime != null) {
                GroupCard {
                    if (editingTime == TIME_END) {
                        TimeWheels(
                            hour = endHour,
                            minute = safeEndMinute,
                            hourRange = PICK_START_HOUR..PICK_END_HOUR,
                            minuteRange = if (endHour == PICK_END_HOUR) 0..0 else 0..59,
                            onHour = {
                                endHour = it
                                if (endHour == PICK_END_HOUR) endMinute = 0
                                updateDuration()
                            },
                            onMinute = {
                                endMinute = if (endHour == PICK_END_HOUR) 0 else it
                                updateDuration()
                            },
                        )
                    } else {
                        TimeWheels(
                            hour = startHour,
                            minute = startMinute,
                            hourRange = PICK_START_HOUR until PICK_END_HOUR,
                            minuteRange = 0..59,
                            onHour = { startHour = it; updateEndFromStart() },
                            onMinute = { startMinute = it; updateEndFromStart() },
                        )
                    }
                }
            }

            // ── 生效周次：常用的三种一点即可，「自选」才展开周次格子 ──
            val all = (1..totalWeeks).toSet()
            val odd = all.filter { it % 2 == 1 }.toSet()
            val even = all.filter { it % 2 == 0 }.toSet()
            SectionHeader(
                title = strings.customSectionWeeks,
                trailing = when {
                    selectedWeeks.isEmpty() -> strings.customWeeksNone
                    selectedWeeks == all -> strings.customWeeksAllRange(totalWeeks.toString())
                    selectedWeeks.size == 1 -> strings.customWeeksSingle(selectedWeeks.first().toString())
                    else -> strings.customWeeksSelectedCount(selectedWeeks.size)
                },
                trailingColor = if (selectedWeeks.isEmpty()) DzhzTheme.colors.danger
                else DzhzTheme.colors.muted
            )
            if (beyondWeeks.isNotEmpty()) {
                Text(
                    strings.customWeeksBeyondNote(beyondWeeks.sorted().joinToString(strings.weeksListSep), totalWeeks.toString()),
                    style = DzhzTheme.type.note,
                    color = DzhzTheme.colors.muted,
                )
            }
            AppSegmentedTabs(
                listOf(strings.customWeeksTabAll, strings.customWeeksTabOdd, strings.customWeeksTabEven, strings.customWeeksTabCustom, strings.customWeeksTabSingle),
                when {
                    customWeeks -> if (singleWeek) 4 else 3
                    selectedWeeks == odd && odd.isNotEmpty() && odd != all -> 1
                    selectedWeeks == even && even.isNotEmpty() && even != all -> 2
                    else -> 0
                },
                { pick ->
                    customWeeks = pick >= 3
                    singleWeek = pick == 4
                    when (pick) {
                        0 -> selectedWeeks = all
                        1 -> selectedWeeks = odd
                        2 -> selectedWeeks = even
                        // 只留一周：原来选着好几周时收成最早那周，免得显示「一周」却按多周保存
                        4 -> selectedWeeks = selectedWeeks.minOrNull()?.let(::setOf) ?: emptySet()
                    }
                },
                Modifier.fillMaxWidth(), embedded = true, compact = true,
            )
            androidx.compose.animation.AnimatedVisibility(customWeeks) {
                GroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 只排某几周时先清空再点，省得从全选里一个个去掉
                        if (!singleWeek) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextLink(strings.customActionClear, { selectedWeeks = emptySet() }, enabled = selectedWeeks.isNotEmpty())
                            TextLink(strings.customActionSelectAll, { selectedWeeks = all }, enabled = selectedWeeks != all)
                        }
                        WeekCheckboxGrid(totalWeeks = totalWeeks, selectedWeeks = selectedWeeks, onToggle = { week ->
                            selectedWeeks = when {
                                singleWeek -> setOf(week)
                                week in selectedWeeks -> selectedWeeks - week
                                else -> selectedWeeks + week
                            }
                        })
                    }
                }
            }
        }

        // ── 底部操作区（不随内容滚动）──
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
        if (isEdit) {
            PillButton(
                text = strings.customActionDelete,
                onClick = { showDeleteConfirm.value = true },
                danger = true, tonal = true,
                modifier = Modifier.weight(1f)
            )
        }
        PillButton(
            text = if (isEdit) strings.customActionSave else if (slots.size > 1) strings.customBtnAddMulti(slots.size.toString()) else strings.customTitleAdd,
            primary = true,
            onClick = {
                val summer = XjtuTime.isSummerTime()
                // 按真正决定日程的字段去重：duration 只是时间轮的辅助值（结束被夹到 24:00 时不跟着变），不该让两段一样的时段都存下
                val entities = allSlots().distinctBy { listOf(it.location.trim(), it.dayOfWeek, it.startMinute, it.endMinute, it.weeks) }.map { slot ->
                    val startScale = XjtuTime.sectionScaleOf(slot.startMinute, summer)
                    val endScale = XjtuTime.sectionScaleOf(slot.endMinute, summer)
                    val startSection = floor(startScale).toInt().coerceIn(1, MAX_SECTIONS)
                    val endSection = (ceil(endScale).toInt() - 1).coerceIn(startSection, MAX_SECTIONS)
                    (existing ?: CustomCourse(
                        courseName = "", weekBits = "", dayOfWeek = 1,
                        startSection = 1, endSection = 1, termCode = termCode,
                    )).copy(
                        courseName = courseName.trim(),
                        teacher = teacher.trim(),
                        location = slot.location.trim(),
                        weekBits = (slot.weeks + beyondWeeks).let { weeks ->
                            (1..maxOf(totalWeeks, weeks.maxOrNull() ?: 0)).joinToString("") { if (it in weeks) "1" else "0" }
                        },
                        dayOfWeek = slot.dayOfWeek,
                        startSection = startSection,
                        endSection = endSection,
                        startMinuteOfDay = slot.startMinute,
                        endMinuteOfDay = slot.endMinute,
                        termCode = termCode,
                        note = encodeAgendaNote(note),
                    )
                }
                if (useSavedColors) CourseColors.set(entities.first().courseName, color, colorOwner)
                if (!isEdit) onAutoSave?.invoke(buildDraft())
                onSave(entities)
                show.value = false
                onDismiss()
            },
            enabled = courseName.isNotBlank() && allSlots().all {
                it.weeks.isNotEmpty() && it.endMinute > it.startMinute
            },
            modifier = Modifier.weight(if (isEdit) 1.6f else 1f)
        )
        }

        Spacer(Modifier.height(8.dp))
        Spacer(Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}

private fun formatDuration(minutes: Int, strings: com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> strings.durationMinutes(m.toString())
        m == 0 -> strings.durationHours(h)
        else -> strings.durationHoursMinutes(h.toString(), m.toString())
    }
}

/** 分区标题：左边名称，右边一句实时摘要（时长、已选周数或错误提示）。 */
@Composable
private fun SectionHeader(
    title: String,
    trailing: String? = null,
    trailingColor: Color = DzhzTheme.colors.muted
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = DzhzTheme.type.small.strong,
            fontWeight = FontWeight.SemiBold,
            color = DzhzTheme.colors.ink,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Text(trailing, style = DzhzTheme.type.note, color = trailingColor)
        }
    }
}

/**
 * 分组块。块里的格子再用 secondaryContainer，深浅两套主题都分得出三层。
 */
@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) =
    SolidCard(Modifier.fillMaxWidth(), padding = PaddingValues(12.dp), content = content)

private const val TIME_START = 0
private const val TIME_END = 1

/** 一端的钟点：小字标签 + 大号时刻；点开在下面展开滚轮，展开中的那块描主题色。 */
@Composable
private fun TimeChip(
    label: String,
    time: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    error: Boolean = false,
    onClick: () -> Unit,
) = PillButton(onClick, modifier, tonal = selected, small = true) {
    Text(label, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
    Spacer(Modifier.width(8.dp))
    Text(
        time,
        style = DzhzTheme.type.body,
        fontWeight = FontWeight.SemiBold,
        color = if (error) DzhzTheme.colors.danger else Color.Unspecified,
        maxLines = 1,
    )
}

/** 时、分两个滚轮。 */
@Composable
private fun TimeWheels(
    hour: Int,
    minute: Int,
    hourRange: IntRange,
    minuteRange: IntRange,
    onHour: (Int) -> Unit,
    onMinute: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = com.xjtu.toolbox.schedule.l10n.ScheduleStrings.current
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(0.7f), verticalAlignment = Alignment.CenterVertically) {
            AppWheelPicker(
                value = hour,
                range = hourRange,
                label = strings.customWheelHour,
                onValueChange = onHour,
                modifier = Modifier.weight(1f)
            )
            Text(
                ":",
                style = DzhzTheme.type.title,
                fontWeight = FontWeight.SemiBold,
                color = DzhzTheme.colors.muted,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            AppWheelPicker(
                value = minute,
                range = minuteRange,
                label = strings.customWheelMinute,
                onValueChange = onMinute,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WeekPresetChip(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) =
    PillButton(text, onClick, modifier, tonal = selected, small = true)

@Composable
private fun WeekdaySelectorRow(dayOfWeek: Int, onDaySelect: (Int) -> Unit) =
    NumberGrid(WEEKDAY_CHARS_ZH.map { "$it" }, { it + 1 == dayOfWeek }, { onDaySelect(it + 1) }, single = true, cellHeight = 44.dp)

@Composable
private fun WeekCheckboxGrid(totalWeeks: Int, selectedWeeks: Set<Int>, onToggle: (Int) -> Unit) =
    NumberGrid(List(totalWeeks) { "${it + 1}" }, { it + 1 in selectedWeeks }, { onToggle(it + 1) }, columns = 8)
