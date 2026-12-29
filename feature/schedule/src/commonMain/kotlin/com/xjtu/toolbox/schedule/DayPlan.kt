package com.xjtu.toolbox.schedule

import io.github.dzhz.ui.theme.DzhzTheme
import io.github.dzhz.ui.controls.Text
import io.github.dzhz.ui.controls.PillButton
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddTask
import androidx.compose.material.icons.filled.EventAvailable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.xjtu.toolbox.agent.InsightSpec
import com.xjtu.toolbox.campusmap.CampusMaps
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import io.github.dzhz.ui.overlay.AppDropdownMenu
import com.xjtu.toolbox.ui.components.CampusMapView
import com.xjtu.toolbox.ui.components.MapMark
import io.github.dzhz.ui.overlay.MenuMorph
import io.github.dzhz.ui.lists.InsightComposer
import io.github.dzhz.ui.lists.InsightIconAction
import com.xjtu.toolbox.ui.components.PidaiInsightPanel
import com.xjtu.toolbox.ui.components.PidaiPanelScope
import io.github.dzhz.ui.lists.InsightSummary
import io.github.dzhz.ui.lists.InsightTip
import io.github.dzhz.ui.lists.InsightToken
import com.xjtu.toolbox.ui.components.rememberInsight
import kotlinx.coroutines.delay
import com.xjtu.toolbox.l10n.AppLocale
import com.xjtu.toolbox.l10n.ResolvedLanguage
import com.xjtu.toolbox.schedule.l10n.ScheduleStrings
import com.xjtu.toolbox.schedule.l10n.ScheduleStringsTable
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.safeStringOrNull
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber
import kotlinx.datetime.plus
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** 「一句话排今天」：照今天的课、考试、截止和用户一句话，排出从现在到睡前的安排和路线。 */
private val DAY_PLAN = InsightSpec(
    id = "day_plan_v3",
    tools = setOf("get_schedule", "get_exam_schedule", "campus_map","get_empty_rooms", "get_library", "search_campus_guide", "get_card_info"),
    ttlMs = 2 * 60 * 60 * 1000L,
    thinking = true,
    busyHint = "在排…", // l10n-ignore
    instruction = """ // l10n-ignore
任务：整理用户明确要求的目标日期日程，保留原意、事项、时间、地点与约束，不自行扩展活动。
- 固定安排以给定快照或工具结果为准；目标不是今天时，查询目标日期的课表和考试，不套用今日快照。
- blocks 只包含已确认的课程、考试以及用户明确要求的事项。空闲时段保持空闲，不依据学籍、临近截止或生活惯例填满全天。
- 用户未要求学习活动时，不添加学习活动。建议与已确认安排分开，只写进 tips；建议未经采纳不进入 blocks。
- 执行所必需的时间或地点不明确时，在 tips 中说明待补充信息，不编造确定值。截止时间不等同于任务开始时间或持续时长。
- 仅在用户要求地点推荐或路线安排时查询位置；画像校区和上课地点不能视为当前位置。无可靠当前位置时保持未知。
- 确需跨地点移动时依据地图结果评估可达性，把时间冲突或尚未确认的路程写入 tips，不挪动用户指定的安排。
- 目标是今天时省略已结束事项；没有符合条件的安排时 blocks 为空，summary 如实说明。
- 每块标 type：要占一段时间、到点去做的（课、考试、自习、运动、约饭、开会）为 event；只需在某时刻前办完、不占整段时间的（交材料、缴费、取快递、回消息）为 todo，start 写该办完的时刻，end 留空。
只输出：
{"summary":"不超过 30 字，这一天的主线","blocks":[{"start":"14:00","end":"15:50","title":"不超过 12 字","place":"楼名/食堂/图书馆区域，没有就空串","kind":"class|exam|study|meal|move|sport|rest|other","type":"event|todo","note":"不超过 20 字，可空"}],"tips":["最多两条，不超过 25 字"]}
    """.trimIndent(),
)

/** 交给小岱的今日快照（本地已有的数据，小岱就不必再查课表）。 */
internal fun dayPlanSnapshot(today: LocalDate, entries: List<String>, upcoming: List<UpcomingItem>): String = buildString {
    append("日期：$today\n今天的固定安排（开始–结束｜事项｜地点）：\n") // l10n-ignore
    if (entries.isEmpty()) append("- 无\n") else entries.forEach { append("- $it\n") } // l10n-ignore
    if (upcoming.isNotEmpty()) {
        append("接下来几天：\n") // l10n-ignore
        upcoming.take(8).forEach { append("- ${it.title}｜${it.subtitle}\n") }
    }
}

/** 排日程卡里能加进去的一项（课、考试、赶路不算）。[todo] 由小岱判断：只需到点前办完的进待办，其余进日程。 */
data class PlanItem(val title: String, val startMinute: Int, val endMinute: Int, val place: String, val note: String, val todo: Boolean = false)

private val HHMM = Regex("""(\d{1,2}):(\d{2})""")

private fun minuteOf(text: String?): Int? =
    HHMM.matchEntire(text?.trim().orEmpty())?.destructured?.let { (h, m) -> (h.toInt() * 60 + m.toInt()).takeIf { it in 0 until 24 * 60 } }

/** 小岱给的一块安排能不能加进日程；不能就 null。没写结束时间按一小时算。 */
private fun planItemOf(block: JsonObject): PlanItem? {
    if (block["kind"].safeStringOrNull() in setOf("class", "exam", "move")) return null
    val title = block["title"].safeStringOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: return null
    val start = minuteOf(block["start"].safeStringOrNull()) ?: return null
    val end = minuteOf(block["end"].safeStringOrNull())?.takeIf { it > start } ?: (start + 60).coerceAtMost(24 * 60 - 1)
    return PlanItem(
        title, start, end,
        place = block["place"].safeStringOrNull().orEmpty(),
        note = block["note"].safeStringOrNull().orEmpty(),
        todo = block["type"].safeStringOrNull() == "todo",
    )
}

/** 待办按「该办完的时刻」建，提醒由用户在待办里自己开。 */
private fun addTodo(date: LocalDate, item: PlanItem): Boolean {
    val hhmm = minuteOfDayText(item.startMinute)
    val due = SelfTodoRules.parseDue("$date $hhmm") ?: return false
    return SelfTodoStore.create(
        title = item.title,
        content = listOf(item.place, item.note).filter { it.isNotBlank() }.joinToString(" · "),
        dueDate = due.first,
        source = "agent",
        allDay = due.second,
    ) != null
}

@Composable
internal fun DayPlanPanel(
    scope: PidaiPanelScope,
    snapshot: String,
    today: LocalDate,
    /** 把安排写进日程；null = 这一端不能写（只陈列）。 */
    onAdd: ((LocalDate, List<PlanItem>) -> Unit)? = null,
) {
    val strings = ScheduleStrings.current
    val lang = AppLocale.current
    var draft by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable(today.toString()) { mutableStateOf(today.toString()) }
    var asked by rememberSaveable(today.toString()) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var choosingDay by remember { mutableStateOf(false) }
    val targetDate = remember(target) { LocalDate.parse(target) }
    val state = rememberInsight(
        DAY_PLAN,
        asked?.let { said ->
            buildString {
                append("目标日期：$targetDate ${dayLabel(targetDate, today)}\n") // l10n-ignore
                append("用户说：${said.ifBlank { "（仅整理已确认的固定安排）" }}\n") // l10n-ignore
                if (targetDate != today) append("（那天的课和考试请自己查；下面是今天的情况，供参考）\n") // l10n-ignore
                append(snapshot)
            }
        },
    )
    fun submit() {
        val text = draft.trim()
        // 同一句话、同一天再点一次 = 重排（不然只会拿回缓存）
        if (text == asked) state.refresh() else asked = text
    }
    val choices = remember(today, strings, lang) { dayChoices(today, strings, lang) }
    val presets = remember(strings) { dayPlanPresets(strings) }
    // 占位轮播常用说法
    var hintAt by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(3500); hintAt++ } }
    // 这次结果里已经加进去的块（按块的下标记），重排后换一批
    var added by remember(state.outcome) { mutableStateOf(emptySet<Int>()) }
    // 日程要这一端能写日程；待办哪端都能建
    fun addable(item: PlanItem?) = item != null && (item.todo || onAdd != null)
    fun add(indexed: List<Pair<Int, PlanItem>>) {
        val (todos, events) = indexed.partition { it.second.todo }
        val ok = todos.filter { addTodo(targetDate, it.second) } + events
        if (events.isNotEmpty()) onAdd?.invoke(targetDate, events.map { it.second })
        added = added + ok.map { it.first }
    }
    fun pending(json: JsonObject) = planBlocks(json).map(::planItemOf).withIndex()
        .mapNotNull { (i, it) -> it?.takeIf { addable(it) && i !in added }?.let { i to it } }
    // 排的是哪天，标题和输入框里的标记都跟着说
    val dayName = choices.firstOrNull { it.second == targetDate }?.first ?: target.substring(5).replace('-', '/')
    PidaiInsightPanel(
        title = strings.dayPlanTitle(dayName),
        state = state,
        hint = strings.dayPlanHint,
        trailing = scope.trailing,
        controls = {
            InsightComposer(
                value = draft,
                onValueChange = { draft = it },
                placeholder = strings.dayPlanPlaceholder(presets[hintAt % presets.size]),
                onSubmit = { submit() },
                busy = state.loading,
                suggestions = presets,
                // 还没排过：常用说法直接摆出来，不用先点进输入框
                showSuggestions = state.outcome == null && !state.loading,
                submitLabel = strings.dayPlanSubmit,
                leading = {
                    Box {
                        InsightToken(dayName) { choosingDay = true }
                        AppDropdownMenu(
                            expanded = choosingDay,
                            onDismissRequest = { choosingDay = false },
                            alignment = Alignment.TopStart,
                            morph = MenuMorph.FromRow,
                        ) {
                            choices.forEach { (label, date) ->
                                option(label, selected = date == targetDate) { target = date.toString() }
                            }
                            option(strings.dayPlanPickDate, selected = choices.none { it.second == targetDate }) { picking = true }
                        }
                    }
                },
            )
        },
        primary = { json ->
            val all = pending(json)
            if (all.size > 1) PillButton(strings.dayPlanAddAll(all.size.toString()), icon = Icons.Filled.EventAvailable, onClick = { add(all) }, small = true, primary = true)
        },
    ) { json ->
        InsightSummary(json["summary"].safeStringOrNull())
        val blocks = planBlocks(json)
        val items = blocks.map(::planItemOf)
        Column {
            blocks.forEachIndexed { i, block ->
                val item = items[i]
                PlanRow(block, first = i == 0, last = i == blocks.lastIndex, todo = item?.todo == true, added = i in added,
                    onAdd = if (addable(item)) { { add(listOf(i to item!!)) } } else null)
            }
        }
        (json["tips"] as? JsonArray).orEmpty().mapNotNull { it.safeStringOrNull() }.filter { it.isNotBlank() }.forEach { InsightTip(it) }
        DayPlanMap(blocks)
    }
    io.github.dzhz.ui.controls.AppDatePickerDialog(
        show = picking,
        title = strings.dayPlanDatePickerTitle,
        date = targetDate,
        minDate = today,
        maxDate = today.plus(60, DateTimeUnit.DAY),
        onDismiss = { picking = false },
        onConfirm = { target = it.toString(); picking = false },
    )
}

/** 今天、明天、后天，加上最近的周六周日（已在前三天里的不重复）。 */
private fun dayChoices(today: LocalDate, strings: ScheduleStringsTable, lang: ResolvedLanguage): List<Pair<String, LocalDate>> {
    val base = listOf(strings.dayToday to today, strings.dayTomorrow to today.plus(1, DateTimeUnit.DAY), strings.dayAfterTomorrow to today.plus(2, DateTimeUnit.DAY))
    val weekend = (1..7).map { today.plus(it, DateTimeUnit.DAY) }
        .filter { it.dayOfWeek.isoDayNumber >= 6 && base.none { b -> b.second == it } }
        .take(2)
        .map { localizedWeekdayShort(it.dayOfWeek.isoDayNumber, lang) to it }
    return base + weekend
}

private fun dayLabel(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "（今天）" // l10n-ignore
    today.plus(1, DateTimeUnit.DAY) -> "（明天）" // l10n-ignore
    today.plus(2, DateTimeUnit.DAY) -> "（后天）" // l10n-ignore
    else -> "（${localizedWeekdayShort(date.dayOfWeek.isoDayNumber, ResolvedLanguage.ZH_CN)}）"
}

private fun planBlocks(json: JsonObject): List<JsonObject> =
    (json["blocks"] as? JsonArray).orEmpty().mapNotNull { runCatching { it.jsonObject }.getOrNull() }
        .filter { !it["title"].safeStringOrNull().isNullOrBlank() }

/** 时间线的一格：左时间、中间圆点连线（课和考试实心，自己的安排空心），右侧加入按钮。 */
@Composable
private fun PlanRow(block: JsonObject, first: Boolean, last: Boolean, todo: Boolean, added: Boolean, onAdd: (() -> Unit)?) {
    val kind = block["kind"].safeStringOrNull().orEmpty()
    val fixed = kind == "class" || kind == "exam"
    val primary = DzhzTheme.colors.accent
    val rail = DzhzTheme.colors.muted.copy(alpha = 0.25f)
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.width(44.dp)) {
            Text(block["start"].safeStringOrNull().orEmpty(), style = DzhzTheme.type.small, fontWeight = FontWeight.Bold,
                color = if (fixed) primary else DzhzTheme.colors.ink)
            block["end"].safeStringOrNull()?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
            }
        }
        Box(
            Modifier.width(18.dp).fillMaxHeight().drawBehind {
                val x = size.width / 2
                val cy = size.height / 2
                val r = 4.dp.toPx()
                val w = 1.5.dp.toPx()
                if (!first) drawLine(rail, Offset(x, 0f), Offset(x, cy - r - w), w)
                if (!last) drawLine(rail, Offset(x, cy + r + w), Offset(x, size.height), w)
                if (fixed) drawCircle(primary, r, Offset(x, cy))
                else drawCircle(primary, r - w / 2, Offset(x, cy), style = Stroke(w))
            },
        )
        Column(Modifier.weight(1f).padding(start = 8.dp, top = 9.dp, bottom = 9.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(block["title"].safeStringOrNull().orEmpty(), style = DzhzTheme.type.small, fontWeight = FontWeight.Medium)
            val sub = listOfNotNull(block["place"].safeStringOrNull(), block["note"].safeStringOrNull()).filter { it.isNotBlank() }
            if (sub.isNotEmpty()) {
                Text(sub.joinToString(" · "), style = DzhzTheme.type.note, color = DzhzTheme.colors.muted)
            }
        }
        // 课和考试本来就在课表里；其余安排按小岱标的类型进日程或待办
        if (onAdd != null) {
            val strings = ScheduleStrings.current
            InsightIconAction(
                if (todo) Icons.Filled.AddTask else Icons.Filled.EventAvailable,
                if (added) strings.dayPlanAdded else if (todo) strings.dayPlanAddTodo else strings.dayPlanAddEvent,
                onClick = onAdd, emphasized = true, done = added,
            )
        }
    }
}

/** 今天要去的地方按顺序连成路线；地图上找不到的地点列在下面，不悄悄丢掉。 */
@Composable
private fun DayPlanMap(blocks: List<JsonObject>) {
    val places = remember(blocks) {
        blocks.mapNotNull { b -> b["place"].safeStringOrNull()?.trim()?.takeIf { it.isNotBlank() } }.distinct()
    }
    val resolved = remember(places) { places.associateWith { CampusMaps.find(it) } }
    val stops = remember(blocks, resolved) {
        blocks.mapNotNull { b -> b["place"].safeStringOrNull()?.trim()?.let { resolved[it] } }
            .fold(mutableListOf<Pair<com.xjtu.toolbox.campusmap.CampusMapData, com.xjtu.toolbox.campusmap.CampusPlace>>()) { acc, hit ->
                if (acc.lastOrNull()?.second !== hit.second) acc += hit
                acc
            }
    }
    val missing = resolved.filterValues { it == null }.keys
    val map = stops.groupingBy { it.first }.eachCount().maxByOrNull { it.value }?.key
    if (map != null) {
        val marks = stops.filter { it.first === map }.mapIndexed { i, (_, p) -> MapMark(p, p.name, order = i + 1) }
        CampusMapView(map, marks, route = true, height = 240.dp)
    }
    if (missing.isNotEmpty()) {
        val strings = ScheduleStrings.current
        Text(
            strings.dayPlanMissingPlaces(missing.joinToString(strings.weeksListSep)),
            style = DzhzTheme.type.note,
            color = DzhzTheme.colors.muted,
        )
    }
}

/** 一键填进输入框的常用说法。 */
private fun dayPlanPresets(strings: ScheduleStringsTable) = listOf(
    strings.dayPlanPreset1,
    strings.dayPlanPreset2,
    strings.dayPlanPreset3,
    strings.dayPlanPreset4,
    strings.dayPlanPreset5,
    strings.dayPlanPreset6,
)
