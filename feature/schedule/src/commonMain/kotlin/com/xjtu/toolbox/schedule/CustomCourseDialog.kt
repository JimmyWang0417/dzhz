package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.ui.components.TextLinkDefaults
import com.xjtu.toolbox.ui.components.TextLink
import com.xjtu.toolbox.util.WEEKDAY_CHARS_ZH
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.platform.BackHandler
import com.xjtu.toolbox.ui.overlay.TrackOpenDrawer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.window.WindowBottomSheet
import top.yukonga.miuix.kmp.window.WindowDialog
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
 * 自定义日程编辑弹窗 (MIUIX 风格)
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

    if (showColorPicker) {
        CourseColorPickerDialog(
            title = "日程颜色",
            summary = "同名日程一起生效",
            initial = color ?: defaultCourseColor(courseName),
            onDismiss = { showColorPicker = false },
            onConfirm = { picked ->
                color = picked
                showColorPicker = false
            },
        )
    }

    // ── 删除确认 ──
    //
    // 用 Window* 而不是 Overlay*：Overlay* 要靠 Scaffold 提供的 LocalDialogStates 宿主才会
    // 被渲染，而本组件的两个调用点（ScheduleScreen 的添加/编辑日程）都在该页 Scaffold **之前**，
    // 拿不到宿主 —— 注册进一个空列表，不报错也不崩溃，就是永远不显示，表现为「点添加日程没反应」。
    if (existing != null && showDeleteConfirm.value) {
        BackHandler { showDeleteConfirm.value = false }
        WindowDialog(
            show = showDeleteConfirm.value,
            title = "删除日程",
            summary = "确定要删除「${existing.courseName}」吗？此操作不可恢复。",
            onDismissRequest = { showDeleteConfirm.value = false }
        ) {
            Row(Modifier.fillMaxWidth()) {
                TextButton(
                    text = "取消",
                    onClick = { showDeleteConfirm.value = false },
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(20.dp))
                TextButton(
                    text = "删除",
                    onClick = { onDelete?.invoke(existing); onDismiss() },
                    modifier = Modifier.weight(1f),
                    colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors(),
                )
            }
        }
    }

    // ── 主编辑面板 ──
    BackHandler(enabled = show.value) {
        if (!isEdit) onAutoSave?.invoke(buildDraft())
        show.value = false
        onDismiss()
    }
    // 这条抽屉开着时剪贴板校园链接要让路（小岱气泡会被抽屉盖住），见 `OpenDrawers`。
    // 它是 WindowBottomSheet，自带独立窗口，主窗口里的消息条也被它挡住 → 登记成 separateWindow，提醒留到关了再出。
    TrackOpenDrawer(show.value, separateWindow = true)
    WindowBottomSheet(
        show = show.value,
        title = if (isEdit) "编辑日程" else "添加日程",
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
                    label = "活动名称",
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                Spacer(Modifier.width(8.dp))
                // 当前生效的颜色；没单独设过时是按名称哈希出来的默认色。点开选色面板（与课程颜色同一个）
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
                        .clickable {
                            if (useSavedColors) showColorPicker = true
                            else com.xjtu.toolbox.platform.showBriefMessage("演示模式下该功能暂不可用")
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(22.dp).clip(CircleShape).background(color ?: defaultCourseColor(courseName)))
                }
            }
            if (!isEdit) {
                if (slots.size > 1) {
                    val selected = activeSlotIndex
                    SectionHeader("时段 ${selected + 1} / ${slots.size}")
                    // 三个平分一行，宽度由 weight 给，左右内边距收窄免得「移除这段」折行
                    val slotActionPadding = PaddingValues(
                        horizontal = 4.dp,
                        vertical = TextLinkDefaults.TouchPadding.calculateTopPadding(),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextLink("上一段", onClick = { slots = allSlots(); openSlot(selected - 1) },
                            enabled = selected > 0, modifier = Modifier.weight(1f), contentPadding = slotActionPadding)
                        TextLink("下一段", onClick = { slots = allSlots(); openSlot(selected + 1) },
                            enabled = selected < slots.lastIndex, modifier = Modifier.weight(1f), contentPadding = slotActionPadding)
                        TextLink("移除这段", onClick = {
                            slots = allSlots().filterIndexed { index, _ -> index != selected }
                            openSlot(selected.coerceAtMost(slots.lastIndex))
                        }, modifier = Modifier.weight(1f), color = MiuixTheme.colorScheme.error, contentPadding = slotActionPadding)
                    }
                }
                TextLink(
                    text = "添加时段",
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
                label = "地点（可选）",
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            TextField(
                value = note,
                onValueChange = { note = it },
                label = "备注（可选）",
                maxLines = 3,
                modifier = Modifier.fillMaxWidth()
            )

            SectionHeader("星期")
            WeekdaySelectorRow(
                dayOfWeek = dayOfWeek,
                onDaySelect = { dayOfWeek = it }
            )

            // ── 时间：平时两块显示钟点，点哪块才在下面展开那一块的滚轮 ──
            val durationMinutes = endTotalMinutes - startTotalMinutes
            SectionHeader(
                title = "时间",
                trailing = if (isTimeValid) formatDuration(durationMinutes) else "结束需晚于开始",
                trailingColor = if (isTimeValid) MiuixTheme.colorScheme.onSurfaceVariantSummary
                else MiuixTheme.colorScheme.error
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                TimeChip(
                    "开始", "${formatTwoDigits(startHour)}:${formatTwoDigits(startMinute)}",
                    editingTime == TIME_START, Modifier.weight(1f),
                ) { editingTime = if (editingTime == TIME_START) null else TIME_START }
                TimeChip(
                    "结束", "${formatTwoDigits(endHour)}:${formatTwoDigits(safeEndMinute)}",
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
                title = "生效周次",
                trailing = when {
                    selectedWeeks.isEmpty() -> "至少选一周"
                    selectedWeeks == all -> "第 1–$totalWeeks 周"
                    selectedWeeks.size == 1 -> "第 ${selectedWeeks.first()} 周"
                    else -> "已选 ${selectedWeeks.size} 周"
                },
                trailingColor = if (selectedWeeks.isEmpty()) MiuixTheme.colorScheme.error
                else MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            if (beyondWeeks.isNotEmpty()) {
                Text(
                    "另有第 ${beyondWeeks.sorted().joinToString("、")} 周超出本学期的 $totalWeeks 周，保存时会保留",
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                )
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WeekPresetChip("全部", !customWeeks && selectedWeeks == all, Modifier.weight(1f)) { customWeeks = false; singleWeek = false; selectedWeeks = all }
                WeekPresetChip("单周", !customWeeks && selectedWeeks == odd && odd.isNotEmpty(), Modifier.weight(1f)) { customWeeks = false; singleWeek = false; selectedWeeks = odd }
                WeekPresetChip("双周", !customWeeks && selectedWeeks == even && even.isNotEmpty(), Modifier.weight(1f)) { customWeeks = false; singleWeek = false; selectedWeeks = even }
                WeekPresetChip("自选", customWeeks && !singleWeek, Modifier.weight(1f)) {
                    customWeeks = true
                    singleWeek = false
                }
                WeekPresetChip("选一周", customWeeks && singleWeek, Modifier.weight(1f)) {
                    customWeeks = true
                    singleWeek = true
                    // 只留一周：原来选着好几周时收成最早那周，免得显示「选一周」却按多周保存
                    selectedWeeks = selectedWeeks.minOrNull()?.let(::setOf) ?: emptySet()
                }
            }
            androidx.compose.animation.AnimatedVisibility(customWeeks) {
                GroupCard {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        // 只排某几周时先清空再点，省得从全选里一个个去掉
                        if (!singleWeek) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            WeekPresetChip("清空", false, Modifier.weight(1f)) { selectedWeeks = emptySet() }
                            WeekPresetChip("全选", false, Modifier.weight(1f)) { selectedWeeks = all }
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
            TextButton(
                text = "删除",
                onClick = { showDeleteConfirm.value = true },
                colors = com.xjtu.toolbox.ui.components.appDangerTextButtonColors(),
                modifier = Modifier.weight(1f)
            )
        }
        TextButton(
            text = if (isEdit) "保存" else if (slots.size > 1) "添加 ${slots.size} 段日程" else "添加日程",
            colors = ButtonDefaults.textButtonColorsPrimary(),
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

private fun formatDuration(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return when {
        h == 0 -> "$m 分钟"
        m == 0 -> "$h 小时"
        else -> "$h 小时 $m 分"
    }
}

/** 分区标题：左边名称，右边一句实时摘要（时长、已选周数或错误提示）。 */
@Composable
private fun SectionHeader(
    title: String,
    trailing: String? = null,
    trailingColor: Color = MiuixTheme.colorScheme.onSurfaceVariantSummary
) {
    Row(
        Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            title,
            style = MiuixTheme.textStyles.subtitle,
            fontWeight = FontWeight.SemiBold,
            color = MiuixTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f)
        )
        if (trailing != null) {
            Text(trailing, style = MiuixTheme.textStyles.footnote1, color = trailingColor)
        }
    }
}

/**
 * 面板底色是 background；miuix 深色主题里 surface / surfaceContainer / surfaceContainerHigh
 * 与它同为 #242424，卡片等于隐形。分组块用输入框同款的 secondaryContainer（半透明）分层，
 * 块里的格子再用不透明的 secondaryContainer，深浅两套主题都分得出三层。
 */
@Composable
private fun GroupCard(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        cornerRadius = 18.dp,
        colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            content = content
        )
    }
}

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
) {
    val primary = MiuixTheme.colorScheme.primary
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (selected) primary.copy(alpha = 0.12f) else MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
        Text(
            time,
            style = MiuixTheme.textStyles.title3,
            fontWeight = FontWeight.SemiBold,
            color = when {
                error -> MiuixTheme.colorScheme.error
                selected -> primary
                else -> MiuixTheme.colorScheme.onSurface
            },
        )
    }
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
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(0.7f), verticalAlignment = Alignment.CenterVertically) {
            WheelNumberPicker(
                value = hour,
                valueRange = hourRange,
                formatter = { formatTwoDigits(it) },
                onValueChange = onHour,
                modifier = Modifier.weight(1f)
            )
            Text(
                ":",
                style = MiuixTheme.textStyles.title3,
                fontWeight = FontWeight.SemiBold,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
            WheelNumberPicker(
                value = minute,
                valueRange = minuteRange,
                formatter = { formatTwoDigits(it) },
                onValueChange = onMinute,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun WeekPresetChip(text: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        modifier = modifier.heightIn(min = 34.dp).clip(RoundedCornerShape(12.dp)).clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        color = if (selected) MiuixTheme.colorScheme.primary.copy(alpha = 0.14f)
        else MiuixTheme.colorScheme.secondaryContainer
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text,
                style = MiuixTheme.textStyles.footnote1,
                color = if (selected) MiuixTheme.colorScheme.primary else MiuixTheme.colorScheme.onSurface,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

@Composable
private fun WheelNumberPicker(
    value: Int,
    valueRange: IntRange,
    formatter: (Int) -> String,
    onValueChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    top.yukonga.miuix.kmp.basic.NumberPicker(
        value = value.coerceIn(valueRange),
        onValueChange = onValueChange,
        modifier = modifier,
        range = valueRange,
        label = formatter,
        wrapAround = true,
        visibleItemCount = 3
    )
}

@Composable
private fun WeekdaySelectorRow(dayOfWeek: Int, onDaySelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        WEEKDAY_CHARS_ZH.forEachIndexed { index, label ->
            val day = index + 1
            val isSelected = day == dayOfWeek
            Surface(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .clickable { onDaySelect(day) },
                shape = RoundedCornerShape(14.dp),
                color = if (isSelected) MiuixTheme.colorScheme.primary
                else MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                contentColor = if (isSelected) MiuixTheme.colorScheme.onPrimary
                else MiuixTheme.colorScheme.onSurface
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        label,
                        style = MiuixTheme.textStyles.footnote1,
                        fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal
                    )
                }
            }
        }
    }
}

@Composable
private fun WeekCheckboxGrid(totalWeeks: Int, selectedWeeks: Set<Int>, onToggle: (Int) -> Unit) {
    val rows = (1..totalWeeks).toList().chunked(8)
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        for (row in rows) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                for (week in row) {
                    val isSelected = week in selectedWeeks
                    Surface(
                        modifier = Modifier.weight(1f).heightIn(min = 34.dp).clip(RoundedCornerShape(10.dp)).clickable { onToggle(week) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (isSelected) MiuixTheme.colorScheme.primary
                        else MiuixTheme.colorScheme.secondaryContainer,
                        contentColor = if (isSelected) MiuixTheme.colorScheme.onPrimary
                        else MiuixTheme.colorScheme.onSurfaceVariantSummary
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                "$week",
                                style = MiuixTheme.textStyles.footnote1,
                                fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal
                            )
                        }
                    }
                }
                if (row.size < 8) {
                    repeat(8 - row.size) {
                        Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
}
