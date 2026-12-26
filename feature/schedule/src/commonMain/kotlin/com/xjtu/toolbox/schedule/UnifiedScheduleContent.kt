package com.xjtu.toolbox.schedule

import com.xjtu.toolbox.ui.components.EmptyState
import com.xjtu.toolbox.ui.components.LocalFrostedWallpaper
import com.xjtu.toolbox.ui.components.pageSummaryColor
import com.xjtu.toolbox.ui.components.hasUserWallpaper
import com.xjtu.toolbox.ui.theme.readableOn
import androidx.compose.ui.layout.layout
import com.xjtu.toolbox.ui.components.enterOnce
import com.xjtu.toolbox.ui.components.GapNote
import com.xjtu.toolbox.ui.components.stableLazyListKeys
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.animation.animateContentSize
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.inbox.SelfTodoStore
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.outlined.EventAvailable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.xjtu.toolbox.attendance.WaterType
import com.xjtu.toolbox.lms.LmsDue
import com.xjtu.toolbox.lms.remaining
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.overlay.LocalMorphSourceTracker
import com.xjtu.toolbox.ui.overlay.LocalMorphViewport
import com.xjtu.toolbox.ui.overlay.Publish
import com.xjtu.toolbox.ui.overlay.morphAnchor
import com.xjtu.toolbox.ui.overlay.morphSource
import com.xjtu.toolbox.ui.overlay.morphViewport
import com.xjtu.toolbox.ui.overlay.rememberMorphSource
import com.xjtu.toolbox.ui.overlay.rememberMorphSharedText
import com.xjtu.toolbox.ui.overlay.rememberMorphViewport
import com.xjtu.toolbox.ui.theme.SemanticColors
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.LocalContentColor
import top.yukonga.miuix.kmp.theme.MiuixTheme
import com.xjtu.toolbox.ui.components.overScrollVertical
import com.xjtu.toolbox.util.formatTwoDigits
import com.xjtu.toolbox.util.WEEKDAY_NAMES_ZH
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.util.weekdayZh
import com.xjtu.toolbox.util.CampusTimeZone
import com.xjtu.toolbox.util.nowOnCampus
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlin.time.Instant

/**
 * 日程页三级里的「今日」与「学期」两级（「日程」那一级是周视图网格，直接在
 * ScheduleScreen.kt 里的 ScheduleTabContent，二维对齐是它唯一不可替代的地方，
 * 一眼看出哪段时间是空的）。
 *
 * 这两级本身不含任何数据获取，课程、考试、教材都由 ScheduleScreen 传进来。
 */

/**
 * 今日：课、考试、今天截止的作业合并成一条竖直时间轴，下面接一段「接下来」：
 * 3 天内的考试、7 天内没提交的作业，按时间混排。
 *
 * 这几类在这里不分家。用户脑子里"今天几点要到哪去、接下来要忙什么"是一件事，
 * 之所以来自三个不同接口，只是我们的实现细节，不该变成用户要自己合并的几张表。
 */
@Composable
fun TodayTimeline(
    courses: List<CourseItem>,
    exams: List<ExamItem>,
    today: LocalDate,
    allCourseNames: List<String>,
    onCourseClick: (CourseItem) -> Unit,
    bottomPadding: Dp = 0.dp,
    /** 顶部留白，加在列表内容里（不是列表外面）：日程页顶栏是玻璃时，内容要从它下面滚过去。 */
    topPadding: Dp = 0.dp,
    /** 页面的提示与入口：排在列表最上面，跟着列表滚走；null = 没有。 */
    header: (@Composable () -> Unit)? = null,
    /** 3 天内的考试 + 7 天内没提交的作业，见 [buildUpcoming]。 */
    upcoming: List<UpcomingItem> = emptyList(),
    /** 今天截止的作业，插进时间轴对应的时刻（不是「接下来」——那是给以后的）。 */
    todayHomework: List<LmsDue> = emptyList(),
    dueHomeworkGap: String? = null,
    /** 「排今天」面板里的安排写进日程（见 [DayPlanPanel]）。 */
    onAddPlan: ((LocalDate, List<PlanItem>) -> Unit)? = null,
    onNavigate: (AppRoute) -> Unit = {},
    /** 系统日历里的日程（设置里打开才有）：落在今天的那段插进时间轴，以后的在 [buildUpcoming] 里。 */
    calendarEvents: List<SystemCalendarEvent> = emptyList(),
    onCalendarClick: (SystemCalendarEvent) -> Unit = {},
    /** 点时间轴上的考试卡：考试详情从这张卡长出来（调用方从 LocalMorphSourceTracker 取刚点的元素）。 */
    onExamClick: (ExamItem) -> Unit = {},
    /** 当前真实教学周（> 0 时用于查今日已上课的考勤记录）。 */
    currentWeek: Int = 0,
    /** 考勤索引（null 表示未开启或未就绪）。 */
    attendanceMarks: AttendanceMarks? = null,
    /** 考勤拉取失败（与「没有记录」区分，给一处低调提示）。 */
    attendanceFailed: Boolean = false,
) {
    val courseColors = rememberCourseColors(allCourseNames)
    val isSummer = remember(today) { XjtuTime.isSummerTime(today.monthNumber) }
    // 今天的自建待办（含排日程、小岱精选加进来的）：存储一改动就重读（#545）
    val todoRevision = SelfTodoStore.revision
    val (untimedTodos, timedTodos) = remember(today, todoRevision) { todayTodosOf(SelfTodoStore.open(), today) }
    /** 点开的待办详情：从时间轴的待办卡长出来；不带时刻的那几行从底边滑上来（见 DetailSheets）。 */
    val todoSheets = remember { DetailSheets<SelfTodo>() }
    val morphTracker = LocalMorphSourceTracker.current
    val completeTodo: (SelfTodo) -> Unit = { t ->
        SelfTodoStore.complete(t.id)
        todoSheets.close { it.id == t.id }
        com.xjtu.toolbox.platform.showBriefMessage("已完成：${stripDatePrefix(t.title)}")
    }
    val entries = remember(courses, exams, today, todayHomework, calendarEvents, timedTodos) {
        val dow = today.dayOfWeek.ordinal + 1
        val fromCourses = courses.filter { it.dayOfWeek == dow }.map { c ->
            val (start, end) = c.clockMinutes(isSummer)
            TimelineEntry(
                identity = "course:${c.courseCode.ifBlank { c.courseName }}:${c.dayOfWeek}:$start:$end",
                startMinute = start,
                endMinute = end,
                title = c.courseName,
                place = c.location,
                detail = c.teacher,
                kind = EntryKind.COURSE,
                course = c,
            )
        }
        val fromExams = ExamSchedule.onDate(exams, today)
            .map { entry ->
                val e = entry.exam
                val showRawTime = entry.startMinute == null && e.examTime.isNotBlank()
                TimelineEntry(
                    identity = "exam:${e.courseCode.ifBlank { e.courseName }}:${e.examDate}:${e.examTime}",
                    // 考试时间解析不出就排到最后，不猜时间——排错位置比排在末尾更误导人。
                    startMinute = entry.startMinute ?: 24 * 60,
                    endMinute = entry.endMinute ?: 0,
                    title = e.courseName.ifBlank { "考试" },
                    place = e.location,
                    detail = listOfNotNull(
                        e.examTime.takeIf { showRawTime },
                        e.seatNumber.takeIf { it.isNotBlank() }?.let { "座位 $it" },
                    ).joinToString("  "),
                    kind = EntryKind.EXAM,
                    course = null,
                    exam = e,
                )
            }
        val fromHomework = todayHomework
            .filter { !it.submitted }
            .mapNotNull { hw ->
                val deadline = runCatching { Instant.parse(hw.deadline) }.getOrNull() ?: return@mapNotNull null
                val zoned = deadline.toLocalDateTime(CampusTimeZone)
                if (zoned.date != today) return@mapNotNull null
                TimelineEntry(
                    identity = "homework:${hw.courseId}:${hw.activityId}",
                    startMinute = zoned.hour * 60 + zoned.minute,
                    endMinute = 0,
                    title = "[${hw.courseName}] ${stripDatePrefix(hw.title)}",
                    place = "",
                    detail = "${formatTwoDigits(zoned.hour)}:${formatTwoDigits(zoned.minute)} 截止",
                    kind = EntryKind.HOMEWORK,
                    course = null,
                    route = AppRoute.Lms(hw.courseId, hw.activityId),
                )
            }
        val fromCalendar = calendarSlicesOn(today, calendarEvents).map { slice ->
            val e = slice.event
            TimelineEntry(
                identity = "calendar:$e",
                startMinute = slice.startMinute,
                endMinute = slice.endMinute,
                title = stripDatePrefix(e.title),
                place = e.location,
                detail = listOfNotNull(
                    e.calendarName.takeIf { it.isNotBlank() },
                    slice.spanLabel(),
                ).joinToString("  "),
                kind = EntryKind.CALENDAR,
                course = null,
                allDay = slice.allDay,
                event = e,
            )
        }
        val fromTodos = timedTodos.map { (t, minute) ->
            TimelineEntry(
                identity = "todo:${t.id}",
                startMinute = minute,
                endMinute = 0,
                title = stripDatePrefix(t.title),
                place = "",
                detail = "${minuteOfDayText(minute)} 截止",
                kind = EntryKind.TODO,
                course = null,
                todo = t,
            )
        }
        // 全天的排最前面：它不占某个时刻，是这一天的背景（画的时候单独成一组，不进时间轴）
        (fromCourses + fromExams + fromHomework + fromCalendar + fromTodos)
            .sortedWith(compareBy<TimelineEntry> { !it.allDay }.thenBy { it.startMinute })
    }

    val allDayEntries = remember(entries) { entries.filter { it.allDay } }
    val timedEntries = remember(entries) { entries.filterNot { it.allDay } }
    val allDayKeys = remember(allDayEntries) { allDayEntries.stableLazyListKeys { "all_day:${it.identity}" } }
    val timedKeys = remember(timedEntries) { timedEntries.stableLazyListKeys { "timed:${it.identity}" } }
    val upcomingKeys = remember(upcoming) {
        upcoming.stableLazyListKeys { "upcoming:${it.kind}:${it.at}:${it.route ?: it.title}" }
    }

    // 点小岱球先出「排今天」面板：本地已有的课、考试、截止直接交给它
    val planSnapshot = remember(entries, upcoming, today) {
        dayPlanSnapshot(
            today,
            entries.map { e ->
                val time = if (e.allDay) "全天" else minuteOfDayText(e.startMinute) +
                    (if (e.endMinute > 0) "–" + minuteOfDayText(e.endMinute) else "")
                val what = when (e.kind) {
                    EntryKind.COURSE -> "上课 ${e.title}"
                    EntryKind.EXAM -> "考试 ${e.title}"
                    EntryKind.HOMEWORK -> "作业截止 ${e.title}"
                    EntryKind.CALENDAR -> "日历日程 ${e.title}"
                    EntryKind.TODO -> "待办截止 ${e.title}"
                }
                "$time｜$what｜${e.place}"
            } + untimedTodos.map { "今天内｜待办 ${stripDatePrefix(it.title)}｜" },
            upcoming,
        )
    }

    val planState = rememberUpdatedState(planSnapshot)
    val planToday = rememberUpdatedState(today)
    val planAdd = rememberUpdatedState(onAddPlan)
    com.xjtu.toolbox.ui.components.RegisterPidaiPanel(
        remember {
            com.xjtu.toolbox.ui.components.PidaiPanel("排今天", ask = "帮我再调一调这个安排") { scope ->
                DayPlanPanel(scope, planState.value, planToday.value, onAdd = planAdd.value)
            }
        },
    )

    // 待办详情：看一眼就走的东西用底部面板，不跳页
    todoSheets.entries.forEach { entry ->
        key(entry) {
            TodoDetailSheet(entry, onComplete = { completeTodo(entry.item) }, onNavigate = onNavigate, onDismiss = { todoSheets.remove(entry) })
        }
    }

    // 两边都没内容才是真的空——只要「接下来」有东西，就不该用一整页空状态盖住它。
    if (entries.isEmpty() && upcoming.isEmpty() && untimedTodos.isEmpty()) {
        Column(Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding)) {
          header?.invoke()
          Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            EmptyState("今天一节课都没有", com.xjtu.toolbox.ui.skin.AppSkins.current?.copy?.freeDay.orEmpty(), icon = Icons.Outlined.EventAvailable)
          }
        }
        return
    }

    val campusNow = com.xjtu.toolbox.ui.rememberCampusNow()
    val nowMinute = campusNow.time.toMinuteOfDay()
    // 顶栏毛玻璃 / 按钮轮廓按列表实际位置（短内容回弹时也对得上）
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState)
    // 卡片长成详情弹层时只接手露在外面的那截：顶栏、底栏压着的那截仍由卡片自己画（见 MorphSheet）
    val viewport = rememberMorphViewport()
    CompositionLocalProvider(LocalMorphViewport provides viewport) {
        LazyColumn(
            Modifier.fillMaxSize().morphViewport(viewport, top = topPadding, bottom = bottomPadding).overScrollVertical(),
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp + topPadding, bottom = 12.dp + bottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (header != null) item(key = "page_header") { Box(Modifier.bleed(16.dp)) { header() } }
            // 今天内要做、没有具体时刻的待办放最上面，圆圈直接勾掉
            if (untimedTodos.isNotEmpty()) {
                item(key = "todo_label") { Box(Modifier.enterOnce(0)) { SectionLabel("今天要做") } }
                itemsIndexed(untimedTodos, key = { _, t -> "todo_${t.id}" }) { i, t ->
                    Box(Modifier.animateItem().enterOnce(1 + i)) {
                        TodoRow(t, onCheck = { completeTodo(t) }, onClick = { todoSheets.open(t, null) })
                    }
                }
            }
            val todoBase = if (untimedTodos.isEmpty()) 0 else untimedTodos.size + 1
            // 全天日程单独一组放在最上面，不占时间轴上的某个钟点
            if (allDayEntries.isNotEmpty()) {
                item(key = "all_day_label") { Box(Modifier.enterOnce(todoBase)) { SectionLabel("全天") } }
                itemsIndexed(allDayEntries, key = { index, _ -> allDayKeys[index] }) { i, e ->
                    Box(Modifier.enterOnce(todoBase + 1 + i)) { AllDayRow(e) { e.event?.let(onCalendarClick) } }
                }
            }
            val timedBase = todoBase + if (allDayEntries.isEmpty()) 0 else allDayEntries.size + 1
            if (entries.isEmpty() && untimedTodos.isEmpty()) {
                // 今天没课也没考试没作业，但「接下来」有内容——给个小卡片交代一下，
                // 别让页面看着像没加载出来。
                item(key = "no_courses_today") { Box(Modifier.enterOnce(0)) { NoCourseTodayCard() } }
            } else {
                itemsIndexed(timedEntries, key = { index, _ -> timedKeys[index] }) { i, e ->
                    // 已经过去的条目压暗。今天这一级的价值就是"接下来干什么"，
                    // 上午的课到了下午还跟没上过一样醒目，等于每次都要自己再筛一遍。
                    val past = e.endMinute in 1 until nowMinute
                    val progress = if (e.endMinute > e.startMinute && nowMinute in e.startMinute until e.endMinute)
                        (nowMinute - e.startMinute).toFloat() / (e.endMinute - e.startMinute) else null
                    val attendanceStatus = if (
                        past && currentWeek > 0 && attendanceMarks != null &&
                        e.kind == EntryKind.COURSE && e.course != null &&
                        !e.course.isExam && !e.course.isUserCreated
                    ) {
                        attendanceMarks.recordOn(e.course, currentWeek)?.status
                            ?.takeIf { it != WaterType.UNKNOWN }
                    } else {
                        null
                    }
                    Box(Modifier.enterOnce(timedBase + i)) {
                        TimelineRow(
                            e, past, courseColors, onCourseClick, progress, onNavigate,
                            onTodoClick = { todoSheets.open(it, morphTracker?.tapping) },
                            onCalendarClick = onCalendarClick,
                            onExamClick = onExamClick,
                            onTodoCheck = completeTodo,
                            attendanceStatus = attendanceStatus,
                        )
                    }
                }
            }
            if (upcoming.isNotEmpty()) {
                val base = (timedBase + timedEntries.size).coerceAtLeast(1)
                item(key = "upcoming_label") { Box(Modifier.enterOnce(base)) { SectionLabel("接下来") } }
                itemsIndexed(upcoming, key = { index, _ -> upcomingKeys[index] }) { i, item ->
                    Box(Modifier.enterOnce(base + 1 + i)) { UpcomingRow(item, onNavigate, onCalendarClick) }
                }
            }
            dueHomeworkGap?.let { gap -> item(key = "homework_gap") { GapNote(gap) } }
            if (attendanceFailed && courses.any { !it.isExam && !it.isUserCreated }) {
                item(key = "attendance_failed_note") {
                    GapNote("考勤状态拉取失败，仅展示课表")
                }
            }
        }
    }
}

private enum class EntryKind { COURSE, EXAM, HOMEWORK, CALENDAR, TODO }

/** 自建待办在今日里的颜色：与收纳里「我的待办」的默认绿一致。 */
private val TodoAccent = Color(0xFF34A853)

/**
 * 去掉标题开头的日期前缀，如 `2026-11-26-1400 小组汇报`、`2026.11.26 作业`、`2026年11月26日 讲座`：
 * 日期已经单独显示，标题里再来一遍只是噪音（#545）。去掉后什么都不剩就保留原样。
 */
internal fun stripDatePrefix(title: String): String {
    val stripped = DATE_PREFIX.replaceFirst(title, "")
    return stripped.ifBlank { title }
}

private val DATE_PREFIX = Regex("""^\s*\d{4}\s*[-./年]\s*\d{1,2}\s*[-./月]\s*\d{1,2}\s*日?(?:\s*[-_ T]?\s*\d{1,2}[:：]?\d{2})?[\s\-_:：·|｜,，、]*""")

/** 截止落在 [today] 的未办待办；全天或 23:59（「今天」快捷项）的算没有具体时刻。 */
private fun todayTodosOf(todos: List<SelfTodo>, today: LocalDate): Pair<List<SelfTodo>, List<Pair<SelfTodo, Int>>> {
    val untimed = mutableListOf<SelfTodo>()
    val timed = mutableListOf<Pair<SelfTodo, Int>>()
    todos.forEach { t ->
        val ms = SelfTodoRules.dueMillis(t).takeIf { it > 0 } ?: return@forEach
        val local = Instant.fromEpochMilliseconds(ms).toLocalDateTime(CampusTimeZone)
        if (local.date != today) return@forEach
        val minute = local.hour * 60 + local.minute
        if (t.isAllDay || minute >= 23 * 60 + 59) untimed += t else timed += t to minute
    }
    return untimed to timed
}

private data class TimelineEntry(
    val identity: String,
    val startMinute: Int,
    val endMinute: Int,
    val title: String,
    val place: String,
    val detail: String,
    val kind: EntryKind,
    val course: CourseItem?,
    val route: AppRoute? = null,
    /** 系统日历的全天日程：时刻列写「全天」，不算进「已过去」。 */
    val allDay: Boolean = false,
    /** 有具体时刻的自建待办：点开看详情，圆圈直接勾掉。 */
    val todo: SelfTodo? = null,
    val event: SystemCalendarEvent? = null,
    val exam: ExamItem? = null,
)

/** 今日列表的卡底和字色，时间轴与详情转场共用同一份。 */
internal class TodayCardStyle(
    val backing: Modifier?,
    val color: Color,
    plainSubtitle: Color,
    private val wallpaperInk: Color? = null,
) {
    val subtitle = wallpaperInk ?: plainSubtitle

    fun textAlpha(past: Boolean): Float = when {
        !past -> 1f
        wallpaperInk != null -> 0.88f
        else -> 0.45f
    }
}

@Composable
internal fun todayCardStyle(tint: Color, subtitle: Color, radius: Dp = 12.dp): TodayCardStyle {
    val wallpaper = scheduleGlassWallpaper()
    if (wallpaper == null) {
        // 经典模式的卡片仍然透出用户壁纸。保留原色底，不创建玻璃采样层。
        return TodayCardStyle(null, tint, subtitle, wallpaperInk = if (hasUserWallpaper) pageSummaryColor else null)
    }

    // 壁纸遮罩只保证正文字色。副标题也用正文色，过去的条目只略微变淡。
    // 系统壁纸只画柔光，和已糊平的自定义壁纸一样，在条目色下补一次主题底，
    // 给进行中的进度色也留出对比度。能采样时保留玻璃原本的通透度。
    val colors = MiuixTheme.colorScheme
    val backing = scheduleCardBacking(radius, Color.Transparent)
    val color = if (wallpaper.system || LocalFrostedWallpaper.current == null) {
        tint.compositeOver(colors.surfaceContainer.copy(alpha = 0.9f))
    } else tint
    return TodayCardStyle(backing, color, subtitle, wallpaperInk = colors.onSurface)
}

/** 今日顶上「全天」那一组的一行：系统日历的全天日程（含把今天整个盖住的跨天日程），不画钟点。 */
@Composable
private fun AllDayRow(e: TimelineEntry, onClick: () -> Unit) {
    val style = todayCardStyle(SystemCalendarAccent.copy(alpha = 0.12f), MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).then(style.backing ?: Modifier),
        cornerRadius = 12.dp,
        colors = CardDefaults.defaultColors(color = style.color),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            ScheduleBadge("全天", SystemCalendarAccent)
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    e.title,
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = listOfNotNull(e.place.takeIf { it.isNotBlank() }, e.detail.takeIf { it.isNotBlank() }).joinToString("  ·  ")
                if (sub.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(sub, style = MiuixTheme.textStyles.footnote1, color = style.subtitle)
                }
            }
        }
    }
}

@Composable
private fun ScheduleBadge(label: String, accent: Color) {
    // 共享用户壁纸时，按不透明的标签底选字色，避免小号白字压在亮色上。
    val onWallpaper = hasUserWallpaper
    val background = accent.copy(alpha = if (onWallpaper) 1f else 0.9f)
    Surface(shape = RoundedCornerShape(4.dp), color = background) {
        Text(
            label,
            Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            style = MiuixTheme.textStyles.footnote2,
            color = if (onWallpaper) readableOn(background, Color.White) else Color.White,
        )
    }
}

@Composable
private fun NoCourseTodayCard() {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MiuixTheme.colorScheme.surfaceVariant,
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                Icons.Outlined.EventAvailable, null, Modifier.size(18.dp),
                tint = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "今天暂无安排，下面还有近期提醒",
                style = MiuixTheme.textStyles.body2,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
    }
}

@Composable
private fun TimelineRow(
    e: TimelineEntry,
    past: Boolean,
    courseColors: Map<String, Color>,
    onCourseClick: (CourseItem) -> Unit,
    /** 正在进行时是已过去的比例（0~1），否则 null。 */
    progress: Float? = null,
    onNavigate: (AppRoute) -> Unit,
    onTodoClick: (SelfTodo) -> Unit = {},
    onTodoCheck: (SelfTodo) -> Unit = {},
    onCalendarClick: (SystemCalendarEvent) -> Unit = {},
    onExamClick: (ExamItem) -> Unit = {},
    attendanceStatus: WaterType? = null,
) {
    val accent = when (e.kind) {
        EntryKind.EXAM -> MiuixTheme.colorScheme.error
        EntryKind.HOMEWORK -> MiuixTheme.colorScheme.primary
        EntryKind.COURSE -> courseColors.colorOf(e.title)
        EntryKind.CALENDAR -> SystemCalendarAccent
        EntryKind.TODO -> TodoAccent
    }
    val alpha = if (past) 0.45f else 1f
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val style = todayCardStyle(accent.copy(alpha = 0.12f * alpha), summary)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        // 左侧时刻列固定宽度，让所有行的竖线和时间都对齐成一条轴。
        Column(
            Modifier.width(52.dp).padding(top = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                when {
                    e.allDay -> "全天"
                    e.startMinute >= 24 * 60 -> "待定"
                    else -> minuteOfDayText(e.startMinute)
                },
                style = MiuixTheme.textStyles.body2,
                fontWeight = FontWeight.Bold,
                color = schedulePageInk(accent.copy(alpha = alpha)),
            )
            if (e.endMinute > 0) {
                Text(
                    minuteOfDayText(e.endMinute),
                    style = MiuixTheme.textStyles.footnote1,
                    color = schedulePageInk(summary.copy(alpha = alpha)),
                )
            }
        }
        Spacer(Modifier.width(4.dp))
        Box(
            Modifier.padding(top = 14.dp).size(8.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = alpha)),
        )
        Spacer(Modifier.width(10.dp))
        val cardColors = CardDefaults.defaultColors(color = style.color)
        // 正在上的课：卡底从左到右铺一层更深的颜色表示已上的部分，进场时长出来。
        // 长度由这一行持有：课程卡交给详情弹层画的那一份读的是同一个值，不会在弹层里从零再长一遍
        val grown = com.xjtu.toolbox.ui.components.rememberRollingValue((progress ?: 0f).toDouble(), 700)
        val body: @Composable () -> Unit = {
            TimelineCardBody(
                e, accent, style.textAlpha(past), style.subtitle, progress != null,
                { grown.value }, onTodoCheck, attendanceStatus,
            )
        }
        // 课程、考试、日历、待办卡能长成各自的详情弹层（见 MorphSheet）：交出去的底和内容就是这张卡自己的那两份。
        // 点击和按压反馈仍是 miuix Card 自己的 onClick（原来的样子，没有缩放、压暗），只多登记一下「刚点的是它」
        val source = rememberMorphSource()
        if (e.course != null || e.exam != null || e.event != null || e.todo != null) {
            val latestColors = rememberUpdatedState(cardColors)
            val latestBody = rememberUpdatedState(body)
            val background: @Composable BoxScope.() -> Unit = remember(source) {
                {
                    // OverlayLayer 继承页面壁纸。转场时原卡仍在画被顶栏遮住的部分，不能共用玻璃的采样坐标。
                    val backing = scheduleCardBacking(12.dp, Color.Transparent)
                    Card(
                        Modifier.fillMaxSize().then(backing ?: Modifier),
                        cornerRadius = 12.dp,
                        colors = latestColors.value,
                    ) {}
                }
            }
            val content: @Composable BoxScope.() -> Unit = remember(source) {
                { CompositionLocalProvider(LocalContentColor provides latestColors.value.contentColor) { latestBody.value() } }
            }
            // miuix Card 的底是 squircleSurface：平滑圆角
            source.Publish(cornerRadius = 12.dp, smoothCorners = true, background = background, content = content)
        }
        Card(
            modifier = Modifier.weight(1f).morphAnchor(source).then(style.backing ?: Modifier),
            cornerRadius = 12.dp,
            colors = cardColors,
            onClick = source.clickHandler {
                when {
                    e.course != null -> onCourseClick(e.course)
                    e.exam != null -> onExamClick(e.exam)
                    e.todo != null -> onTodoClick(e.todo)
                    e.event != null -> onCalendarClick(e.event)
                    else -> e.route?.let(onNavigate)
                }
            },
        ) {
            body()
        }
    }
}

/** 时间轴卡片里的字（透明底）：卡片自己和课程详情弹层画的都是它。 */
@Composable
private fun TimelineCardBody(
    e: TimelineEntry,
    accent: Color,
    alpha: Float,
    subtitle: Color,
    ongoing: Boolean,
    grown: () -> Float,
    onTodoCheck: (SelfTodo) -> Unit,
    attendanceStatus: WaterType?,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (ongoing) {
                    drawRect(accent.copy(alpha = 0.14f), size = size.copy(width = size.width * grown()))
                }
            }
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            e.todo?.let { todo ->
                TodoCheck(accent, e.title, onCheck = { onTodoCheck(todo) })
                Spacer(Modifier.width(8.dp))
            }
            val badge = when (e.kind) {
                EntryKind.EXAM -> "考试"
                EntryKind.HOMEWORK -> "作业"
                EntryKind.CALENDAR -> "日历"
                EntryKind.TODO -> "待办"
                EntryKind.COURSE -> null
            }
            if (badge != null) {
                ScheduleBadge(badge, accent)
                Spacer(Modifier.width(6.dp))
            }
            // 课名是和详情弹层色块标题共享的那一行字（见 MorphSheet）
            val sharedTitle = rememberMorphSharedText()
            Text(
                e.title,
                style = MiuixTheme.textStyles.body1,
                fontWeight = FontWeight.Bold,
                color = MiuixTheme.colorScheme.onSurface.copy(alpha = alpha),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).then(sharedTitle.modifier),
                onTextLayout = sharedTitle.onTextLayout,
            )
            if (attendanceStatus != null) {
                Spacer(Modifier.width(8.dp))
                TodayAttendanceBadge(attendanceStatus)
            }
        }
        val sub = listOfNotNull(
            e.place.takeIf { it.isNotBlank() },
            e.detail.takeIf { it.isNotBlank() },
        ).joinToString("  ·  ")
        if (sub.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                sub,
                style = MiuixTheme.textStyles.footnote1,
                color = subtitle.copy(alpha = alpha),
            )
        }
    }
}

@Composable
private fun TodayAttendanceBadge(status: WaterType) {
    val colors = SemanticColors.current
    val (fg, bg) = when (status) {
        WaterType.NORMAL -> colors.success.foreground to colors.success.container
        WaterType.LATE -> colors.warning.foreground to colors.warning.container
        WaterType.ABSENCE -> colors.danger.foreground to colors.danger.container
        WaterType.LEAVE, WaterType.UNKNOWN ->
            MiuixTheme.colorScheme.onSurfaceVariantSummary to MiuixTheme.colorScheme.surfaceVariant
    }
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = bg,
    ) {
        Text(
            status.displayName,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
            style = MiuixTheme.textStyles.footnote2,
            fontWeight = FontWeight.Medium,
            color = fg,
        )
    }
}

/** 待办前面的空心圆：点一下就勾掉（勾完这条会从今日里消失，收纳里进「已完成」）。 */
@Composable
private fun TodoCheck(accent: Color, title: String, onCheck: () -> Unit) {
    Box(
        Modifier
            .size(20.dp)
            .clip(CircleShape)
            .border(1.6.dp, accent, CircleShape)
            .clickable(role = Role.Button, onClickLabel = "完成", onClick = onCheck)
            .semantics { contentDescription = "完成待办：$title" },
    )
}

/** 今日顶上「今天要做」的一行：没有具体时刻的待办。 */
@Composable
private fun TodoRow(todo: SelfTodo, onCheck: () -> Unit, onClick: () -> Unit) {
    val style = todayCardStyle(TodoAccent.copy(alpha = 0.12f), MiuixTheme.colorScheme.onSurfaceVariantSummary)
    Card(
        modifier = Modifier.fillMaxWidth().then(style.backing ?: Modifier),
        cornerRadius = 12.dp,
        colors = CardDefaults.defaultColors(color = style.color),
        onClick = onClick,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TodoCheck(TodoAccent, stripDatePrefix(todo.title), onCheck)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stripDatePrefix(todo.title),
                    style = MiuixTheme.textStyles.body1,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val sub = todo.course ?: todo.content.lineSequence().firstOrNull { it.isNotBlank() && !it.startsWith("http") }
                if (!sub.isNullOrBlank()) {
                    Text(sub, style = MiuixTheme.textStyles.footnote1, color = style.subtitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/**
 * 待办详情：备注全文、原文链接，和「标记完成」。从点开它的待办卡长出来，标题飞成弹层标题（见 MorphSheet）；
 * 不是点卡片打开的从底边滑上来。勾掉以后卡片没了，弹层就滑下去。
 */
@Composable
private fun TodoDetailSheet(entry: DetailSheet<SelfTodo>, onComplete: () -> Unit, onNavigate: (AppRoute) -> Unit, onDismiss: () -> Unit) {
    val todo = entry.item
    val link = remember(todo.content) { Regex("""https?://\S+""").find(todo.content)?.value }
    val note = remember(todo.content, link) { link?.let { todo.content.replace(it, "") }?.trim() ?: todo.content.trim() }
    com.xjtu.toolbox.ui.overlay.MorphSheet(
        visible = entry.show.value,
        onDismissRequest = { entry.show.value = false },
        onDismissed = onDismiss,
        anchor = entry.anchor,
        title = stripDatePrefix(todo.title),
    ) {
        val meta = listOfNotNull(todo.course, SelfTodoRules.dueText(todo)?.let { "$it 截止" }).joinToString(" · ")
        if (meta.isNotEmpty()) {
            Text(meta, style = MiuixTheme.textStyles.footnote1, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
            Spacer(Modifier.height(8.dp))
        }
        if (note.isNotEmpty()) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Text(note, style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onSurface)
            }
            Spacer(Modifier.height(8.dp))
        }
        if (link != null) {
            // 跳去原文：页面马上要换走，不演收起
            com.xjtu.toolbox.ui.components.TextLink(
                text = "查看原文",
                chevron = true,
                onClick = { onDismiss(); onNavigate(AppRoute.Browser(link)) },
                modifier = Modifier.offset(x = (-10).dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        top.yukonga.miuix.kmp.basic.TextButton(
            text = "标记完成",
            onClick = onComplete,
            modifier = Modifier.fillMaxWidth(),
            colors = top.yukonga.miuix.kmp.basic.ButtonDefaults.textButtonColorsPrimary(),
        )
    }
}

/** 「接下来」一行：考试、作业或系统日历里的日程，比今天更晚一点。 */
enum class UpcomingKind { EXAM, HOMEWORK, CALENDAR }

data class UpcomingItem(
    val kind: UpcomingKind,
    val title: String,
    val subtitle: String,
    /** 排序用，不展示。 */
    val at: Instant,
    val route: AppRoute? = null,
    /** 系统日历的全天日程：行首带「全天」标，不写钟点。 */
    val allDay: Boolean = false,
    /** 系统日历的那一条，点开看详情。 */
    val event: SystemCalendarEvent? = null,
)

/**
 * 「接下来」的构建：3 天内的考试（今天的已经在时间轴本体里了，不重复）+
 * 7 天内没提交、且不是今天截止的作业（今天截止的同样已经在时间轴里）。
 * 两类按时间混排。
 *
 * 纯函数，不碰 Context，方便单测。
 */
fun buildUpcoming(
    exams: List<ExamItem>,
    homework: List<LmsDue>,
    now: LocalDateTime = nowOnCampus(),
    calendar: List<SystemCalendarEvent> = emptyList(),
): List<UpcomingItem> {
    val today = now.date
    val zone = CampusTimeZone
    val examItems = exams
        .filter { ExamCountdown.phaseOf(it, now) == ExamCountdown.ExamPhase.SOON }
        .mapNotNull { e ->
            val date = ExamCountdown.parseDate(e.examDate) ?: return@mapNotNull null
            val days = (date.toEpochDays() - today.toEpochDays()).toInt()
            val time = ExamCountdown.startTimeOf(e)
            val whenText = weekdayZh(date.dayOfWeek.ordinal + 1) + (time?.let { " ${formatTwoDigits(it.hour)}:${formatTwoDigits(it.minute)}" } ?: "")
            val subtitle = listOfNotNull(whenText, e.location.takeIf { it.isNotBlank() }).joinToString(" · ")
            UpcomingItem(
                kind = UpcomingKind.EXAM,
                title = e.courseName,
                subtitle = "还有 $days 天 · $subtitle",
                // 考完时刻只精确到分钟（`ExamCountdown.startTimeOf` 正则也只抓 hh:mm），
                // 拿不到时刻的排到当天最后一刻。
                at = LocalDateTime(
                    date.year, date.monthNumber, date.dayOfMonth,
                    time?.hour ?: 23, time?.minute ?: 59, 59,
                ).toInstant(zone),
            )
        }
    val nowInstant = now.toInstant(zone)
    val horizon = nowInstant + 7.days
    val homeworkItems = homework
        .filter { !it.submitted }
        .mapNotNull { hw ->
            val deadline = runCatching { Instant.parse(hw.deadline) }.getOrNull() ?: return@mapNotNull null
            if (deadline < nowInstant || deadline > horizon) return@mapNotNull null
            // 今天截止的已经作为时间轴条目出现，这里不重复。
            if (deadline.toLocalDateTime(zone).date == today) return@mapNotNull null
            UpcomingItem(
                kind = UpcomingKind.HOMEWORK,
                title = "[${hw.courseName}] ${stripDatePrefix(hw.title)}",
                subtitle = "还${remaining(nowInstant, deadline)}",
                at = deadline,
                route = AppRoute.Lms(hw.courseId, hw.activityId),
            )
        }
    // 系统日历：明天起 7 天，按天切开（今天的在时间轴里）。跨天的每天各一行，全天的排在当天最前面。
    val calendarItems = (1..UPCOMING_CALENDAR_DAYS).flatMap { offset ->
        val day = today.plus(offset, DateTimeUnit.DAY)
        val dayStart = day.atStartOfDayIn(zone)
        val dow = weekdayZh(day.dayOfWeek.ordinal + 1)
        calendarSlicesOn(day, calendar, zone).map { slice ->
            val e = slice.event
            val time = when {
                slice.allDay -> "全天"
                slice.endMinute > slice.startMinute -> minuteOfDayText(slice.startMinute) + "–" + minuteOfDayText(slice.endMinute)
                else -> minuteOfDayText(slice.startMinute)
            }
            val whenText = "$dow $time" + (slice.spanLabel()?.let { " · $it" } ?: "")
            UpcomingItem(
                kind = UpcomingKind.CALENDAR,
                title = stripDatePrefix(e.title),
                subtitle = listOfNotNull(whenText, e.location.takeIf { it.isNotBlank() }).joinToString(" · "),
                at = if (slice.allDay) dayStart else dayStart + slice.startMinute.minutes,
                allDay = slice.allDay,
                event = e,
            )
        }
    }
    return (examItems + homeworkItems + calendarItems).sortedWith(compareBy<UpcomingItem> { it.at }.thenBy { !it.allDay })
}

/** 「接下来」里系统日历看几天（明天起）。 */
private const val UPCOMING_CALENDAR_DAYS = 7

/** 系统日历日程的强调色：和课（按课名配色）、考试（红）、作业（主色）都分得开。 */
internal val SystemCalendarAccent = Color(SYSTEM_CALENDAR_COLOR)

@Composable
private fun UpcomingRow(item: UpcomingItem, onNavigate: (AppRoute) -> Unit, onCalendarClick: (SystemCalendarEvent) -> Unit) {
    val onClick = item.event?.let { { onCalendarClick(it) } } ?: item.route?.let { { onNavigate(it) } }
    val accent = when (item.kind) {
        UpcomingKind.EXAM -> MiuixTheme.colorScheme.error
        UpcomingKind.HOMEWORK -> MiuixTheme.colorScheme.primary
        UpcomingKind.CALENDAR -> SystemCalendarAccent
    }
    val style = todayCardStyle(accent.copy(alpha = 0.10f), accent)
    Card(
        modifier = Modifier.fillMaxWidth()
            .then(onClick?.let { Modifier.clickable(onClick = it) } ?: Modifier)
            .then(style.backing ?: Modifier),
        cornerRadius = 12.dp,
        colors = CardDefaults.defaultColors(color = style.color),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (item.allDay) {
                    ScheduleBadge("全天", SystemCalendarAccent)
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    item.title,
                    style = MiuixTheme.textStyles.body2,
                    fontWeight = FontWeight.Bold,
                    color = MiuixTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(item.subtitle, style = MiuixTheme.textStyles.footnote1, color = style.subtitle)
        }
    }
}

/**
 * 学期：一门课一行，教材直接显示在行里。
 *
 * 这一级替掉了旧布局的「教材」tab。开学时"这学期都有什么课、要买哪些书"是一次性查询，
 * 值得有个地方一眼看完；但它是**课程的属性**，按课列而不是按书列才对得上人的问法。
 */
@Composable
fun SemesterCourseList(
    courses: List<CourseItem>,
    textbooks: List<TextbookItem>,
    onCourseClick: (CourseItem) -> Unit,
    bottomPadding: Dp = 0.dp,
    /** 顶部留白，加在列表内容里（不是列表外面）：日程页顶栏是玻璃时，内容要从它下面滚过去。 */
    topPadding: Dp = 0.dp,
    /** 页面的提示与入口：排在列表最上面，跟着列表滚走；null = 没有。 */
    header: (@Composable () -> Unit)? = null,
    /** 整学期的考试。分级布局没有独立的「考试」页，它们排在课程列表前面。 */
    exams: List<ExamItem> = emptyList(),
    /** 本周是第几周；0 = 不看本学期，不判断哪些已经上完。 */
    currentWeek: Int = 0,
) {
    // 同一门课一周上两次会有两条记录，按课程号合并，周次取并集。
    val merged = remember(courses) {
        courses.groupBy { it.courseCode.ifBlank { it.courseName } }
            .values
            .map { group ->
                SemesterRow(
                    // 临时换教室会让同一门课多出只上一两周的几条；代表行取上课周数最多的那条，
                    // 别让"第 5 周借用的教室"冒充这门课的教室。
                    course = group.maxBy { it.getWeeks().size },
                    weeks = group.flatMap { it.getWeeks() }.distinct().sorted(),
                    // 一门课一周可能上两次（周一 1-2 节、周三 3-4 节）。只取 first()
                    // 会把另一次悄悄丢掉，整学期视图里本来就该看得到全部时段。
                    slots = group.map { it.dayOfWeek to (it.startSection to it.endSection) }
                        .distinct()
                        .sortedWith(compareBy({ it.first }, { it.second.first })),
                )
            }
            .sortedBy { it.course.courseName }
    }
    // 课程、日程（自建的、教务排的活动）分开列；最后一周早于本周的整段沉底折叠
    val (ended, active) = remember(merged, currentWeek) {
        merged.partition { currentWeek > 0 && it.weeks.isNotEmpty() && it.weeks.last() < currentWeek }
    }
    val (activeSchedules, activeCourses) = remember(active) { active.partition { it.isSchedule } }
    var coursesEndedExpanded by rememberSaveable { mutableStateOf(false) }
    // 排好序的考试：未结束在前、已结束折叠。与考试倒计时横幅点开的弹窗共用同一套排序，见 ExamList.kt。
    val examData = remember(exams) { sortExamsForList(exams) }
    var examsEndedExpanded by rememberSaveable { mutableStateOf(false) }

    if (merged.isEmpty() && examData.total == 0) {
        Column(Modifier.fillMaxSize().padding(top = topPadding, bottom = bottomPadding)) {
          header?.invoke()
          Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            EmptyState("本学期没有课程数据")
          }
        }
        return
    }
    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    com.xjtu.toolbox.ui.glass.ReportScrollPosition(listState)
    // 卡片长成详情弹层时只接手露在外面的那截：顶栏、底栏压着的那截仍由卡片自己画（见 MorphSheet）
    val viewport = rememberMorphViewport()
    CompositionLocalProvider(LocalMorphViewport provides viewport) {
        LazyColumn(
            Modifier.fillMaxSize().morphViewport(viewport, top = topPadding, bottom = bottomPadding).overScrollVertical(),
            state = listState,
            contentPadding = PaddingValues(
                start = 16.dp, end = 16.dp, top = 8.dp + topPadding, bottom = 12.dp + bottomPadding,
            ),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (header != null) item(key = "page_header") { Box(Modifier.bleed(16.dp)) { header() } }
            if (examData.total > 0) {
                // 全考完时不再报「还有 N 场」——那句话在这个场景下没有意义，
                // 直接就是那一行折叠的「已结束 N 场」。
                if (examData.active.isNotEmpty()) {
                    item(key = "semester_exam_label") { SectionLabel("考试安排 · 还有 ${examData.active.size} 场") }
                }
                examListItems(examData, examsEndedExpanded, { examsEndedExpanded = !examsEndedExpanded }, onSchedulePage = true)
            }
            // 只有一段时不写分组标题
            val labelled = examData.total > 0 || activeSchedules.isNotEmpty() || ended.isNotEmpty()
            if (labelled && activeCourses.isNotEmpty()) item(key = "semester_courses_label") { SectionLabel("本学期课程 · ${activeCourses.size} 门") }
            items(activeCourses, key = { it.listKey }) { row -> SemesterRowCard(row, textbooks, onCourseClick) }
            if (activeSchedules.isNotEmpty()) item(key = "semester_schedules_label") { SectionLabel("日程 · ${activeSchedules.size} 项") }
            items(activeSchedules, key = { it.listKey }) { row -> SemesterRowCard(row, textbooks, onCourseClick) }
            if (ended.isNotEmpty()) item(key = "semester_ended_group") {
                Card(
                    modifier = Modifier.fillMaxWidth().animateContentSize(),
                    cornerRadius = 14.dp,
                    colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant),
                ) {
                    Column {
                        EndedToggleRow("已结束 · ${ended.size} 项", coursesEndedExpanded, { coursesEndedExpanded = !coursesEndedExpanded })
                        if (coursesEndedExpanded) ended.forEach { row ->
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 14.dp),
                                color = MiuixTheme.colorScheme.outline.copy(alpha = 0.12f),
                            )
                            EndedSemesterRow(row, textbooks, onCourseClick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SemesterRowCard(row: SemesterRow, textbooks: List<TextbookItem>, onCourseClick: (CourseItem) -> Unit) {
    // 页面底色就是 surface，卡片再用 surface 就等于没有卡片——
    // 看上去是一堆字直接浮在背景上。全 app 的卡片都用 surfaceVariant。
    val colors = CardDefaults.defaultColors(color = MiuixTheme.colorScheme.surfaceVariant)
    // 能长成课程详情弹层（见 MorphSheet）：交出去的底和内容就是这张卡自己的那两份。
    // 点击和按压反馈仍是 miuix Card 自己的 onClick（原来的样子），只多登记一下「刚点的是它」
    val source = rememberMorphSource()
    val latestColors = rememberUpdatedState(colors)
    val latestRow = rememberUpdatedState(row to textbooks)
    val background: @Composable BoxScope.() -> Unit = remember(source) {
        { Card(Modifier.fillMaxSize(), cornerRadius = 14.dp, colors = latestColors.value) {} }
    }
    val content: @Composable BoxScope.() -> Unit = remember(source) {
        {
            val (r, books) = latestRow.value
            CompositionLocalProvider(LocalContentColor provides latestColors.value.contentColor) { SemesterRowContent(r, books) }
        }
    }
    // miuix Card 的底是 squircleSurface：平滑圆角
    source.Publish(cornerRadius = 14.dp, smoothCorners = true, background = background, content = content)
    Card(
        modifier = Modifier.fillMaxWidth().morphAnchor(source),
        cornerRadius = 14.dp,
        colors = colors,
        onClick = source.clickHandler { onCourseClick(row.course) },
    ) {
        SemesterRowContent(row, textbooks)
    }
}

/**
 * 「已结束」折叠组里的一行：没有自己的底（底是外面那张卡），从这一行的位置长出课程详情弹层。
 * 按压反馈照原来整行的样子：不缩放，缓缓压暗（和全局按压反馈同一条节奏），压暗的程度交给弹层，打开那一帧对得上。
 */
@Composable
private fun EndedSemesterRow(row: SemesterRow, textbooks: List<TextbookItem>, onCourseClick: (CourseItem) -> Unit) {
    val source = rememberMorphSource(highlight = MiuixTheme.colorScheme.onSurface)
    val latestRow = rememberUpdatedState(row to textbooks)
    val content: @Composable BoxScope.() -> Unit = remember(source) {
        {
            val (r, books) = latestRow.value
            SemesterRowContent(r, books)
        }
    }
    source.Publish(cornerRadius = 0.dp, background = {}, content = content)
    SemesterRowContent(row, textbooks, Modifier.morphSource(source, role = null) { onCourseClick(row.course) })
}

@Composable
private fun SemesterRowContent(row: SemesterRow, textbooks: List<TextbookItem>, modifier: Modifier = Modifier) {
    val course = row.course
    val books = remember(course.courseName, course.courseCode, textbooks) {
        TextbookLinks.textbooksFor(course.courseName, textbooks, course.courseCode)
    }
    // 课名是和详情弹层色块标题共享的那一行字（见 MorphSheet）
    val sharedName = rememberMorphSharedText()
    Column(modifier.fillMaxWidth().padding(14.dp)) {
        Text(
            course.courseName,
            modifier = sharedName.modifier,
            style = MiuixTheme.textStyles.body1,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
            onTextLayout = sharedName.onTextLayout,
        )
        // 第一行给上课时间：整学期视图里最常被问的是「这课周几」
        val slotLine = row.slots.joinToString("，") { (dow, sec) ->
            "周${DOW_NAMES.getOrElse(dow) { "?" }} ${sec.first}-${sec.second}节"
        }
        if (slotLine.isNotBlank()) {
            Spacer(Modifier.height(4.dp))
            Text(
                slotLine,
                style = MiuixTheme.textStyles.footnote1,
                fontWeight = FontWeight.Medium,
                color = MiuixTheme.colorScheme.onSurface,
            )
        }
        val line = listOfNotNull(
            course.teacher.takeIf { it.isNotBlank() },
            course.location.takeIf { it.isNotBlank() },
            row.weeks.takeIf { it.isNotEmpty() }?.let { "${TermWeeks.formatRanges(it)}周" },
        ).joinToString("  ·  ")
        if (line.isNotBlank()) {
            Spacer(Modifier.height(2.dp))
            Text(
                line,
                style = MiuixTheme.textStyles.footnote1,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
            )
        }
        if (books.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Default.EditCalendar, null, Modifier.size(14.dp),
                    tint = MiuixTheme.colorScheme.primary,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    books.joinToString("；") { it.textbookName },
                    style = MiuixTheme.textStyles.footnote1,
                    color = MiuixTheme.colorScheme.primary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** 学期一级的一行：一门课 + 它这学期的全部时段和周次。 */
private data class SemesterRow(
    val course: CourseItem,
    val weeks: List<Int>,
    /** (星期, (起始节, 结束节))，已按星期、节次排序。 */
    val slots: List<Pair<Int, Pair<Int, Int>>>,
) {
    val listKey: String get() = "semester:${course.courseCode.ifBlank { course.courseName }}"

    /** 不是课而是日程：自建的，或教务排的活动（没有课程号，或没有老师且只排一两周，如舍长大会）。 */
    val isSchedule: Boolean
        get() = course.isUserCreated || course.courseCode.isBlank() || (course.teacher.isBlank() && weeks.size <= 2)
}

private val DOW_NAMES = listOf("", "一", "二", "三", "四", "五", "六", "日")

/** 直接画在壁纸上的文字用遮罩计算时的正文色。实体卡片和弹窗保留原有层次。 */
@Composable
internal fun schedulePageInk(plain: Color): Color =
    if (hasUserWallpaper) pageSummaryColor else plain

/** 分组标题。列表里没有分隔时，考试和课程会糊成一片。 */
@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MiuixTheme.textStyles.footnote1,
        fontWeight = FontWeight.Bold,
        color = pageSummaryColor,
        modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
    )
}

// ── 小工具 ────────────────────────────────────────────────

private fun LocalTime.toMinuteOfDay() = hour * 60 + minute

/** 宽屏「今日」栏右边要默认展开的那节课：正在上的，或者今天接下来最近的一节。 */
internal data class FocusCourse(val course: CourseItem, val ongoing: Boolean)

/**
 * 从本周的课里挑出今天「正在上」或「下一节」。今天的课都上完了、或者今天没课，返回 null。
 * 起止时间和今日时间轴（[TodayTimeline]）一样用 [CourseItem.clockMinutes]，两处必须一致，
 * 否则右栏说「正在上」、左栏却已经把它压暗了。
 */
internal fun focusCourseOf(weekCourses: List<CourseItem>, today: LocalDate, now: LocalTime): FocusCourse? {
    val isSummer = XjtuTime.isSummerTime(today.monthNumber)
    val nowMinute = now.toMinuteOfDay()
    val todays = weekCourses
        .filter { it.dayOfWeek == today.dayOfWeek.ordinal + 1 }
        .map { c -> c.clockMinutes(isSummer).let { (start, end) -> Triple(c, start, end) } }
        .sortedBy { it.second }
    todays.firstOrNull { nowMinute in it.second until it.third }?.let { return FocusCourse(it.first, ongoing = true) }
    return todays.firstOrNull { it.second > nowMinute }?.let { FocusCourse(it.first, ongoing = false) }
}

/**
 * 宽屏「今日」栏右边在今天没有（剩余）课时显示的本周概览：这周还剩几节、哪天最满、每天几节。
 * 左边已经是今天的时间轴和「接下来」，这里换个尺度，回答「这周还要忙多少」。
 */
@Composable
internal fun WeekGlance(courses: List<CourseItem>, today: LocalDate) {
    val todayDow = today.dayOfWeek.ordinal + 1
    val perDay = remember(courses) { (1..7).map { d -> courses.count { it.dayOfWeek == d } } }
    val remaining = perDay.withIndex().filter { it.index + 1 > todayDow }.sumOf { it.value }
    val busiest = perDay.withIndex().maxByOrNull { it.value }?.takeIf { it.value > 0 }
    val dayNames = WEEKDAY_NAMES_ZH
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text("本周", style = MiuixTheme.textStyles.subtitle, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(4.dp))
        Text(
            when {
                courses.isEmpty() -> "这周没有课"
                remaining == 0 -> "今天之后这周没有课了"
                else -> "今天之后还有 $remaining 节课" + (busiest?.let { "，${dayNames[it.index]}最满（${it.value} 节）" } ?: "")
            },
            style = MiuixTheme.textStyles.body2,
            color = pageSummaryColor,
        )
        Spacer(Modifier.height(12.dp))
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.defaultColors(color = com.xjtu.toolbox.ui.components.AppCardColor),
        ) {
            Column(Modifier.padding(vertical = 6.dp)) {
                perDay.forEachIndexed { i, n ->
                    val isToday = i + 1 == todayDow
                    val past = i + 1 < todayDow
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            dayNames[i] + if (isToday) " · 今天" else "",
                            style = MiuixTheme.textStyles.body2,
                            fontWeight = if (isToday) FontWeight.Bold else FontWeight.Normal,
                            color = when {
                                isToday -> MiuixTheme.colorScheme.primary
                                past -> MiuixTheme.colorScheme.onSurfaceVariantSummary
                                else -> MiuixTheme.colorScheme.onSurface
                            },
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            if (n == 0) "没课" else "$n 节",
                            style = MiuixTheme.textStyles.footnote1,
                            color = MiuixTheme.colorScheme.onSurfaceVariantSummary,
                        )
                    }
                }
            }
        }
    }
}

/** 列表两侧有内边距，而页头要顶到屏幕边：按内边距往两边各伸出去。 */
private fun Modifier.bleed(side: Dp): Modifier = layout { measurable, constraints ->
    val extra = side.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = 0, maxWidth = constraints.maxWidth + extra))
    layout((placeable.width - extra).coerceAtLeast(0), placeable.height) { placeable.place(-side.roundToPx(), 0) }
}
