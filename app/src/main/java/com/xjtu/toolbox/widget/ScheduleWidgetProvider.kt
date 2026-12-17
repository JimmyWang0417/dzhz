package com.xjtu.toolbox.widget

import com.xjtu.toolbox.account.restoreIfNeeded

import com.xjtu.toolbox.util.toJavaTime
import com.xjtu.toolbox.util.toKx

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import com.xjtu.toolbox.main.BottomTab
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.schedule.CourseItem
import com.xjtu.toolbox.schedule.ExamItem
import com.xjtu.toolbox.schedule.ExamSchedule
import com.xjtu.toolbox.schedule.SYSTEM_CALENDAR_COLOR
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.calendarSlicesOn
import com.xjtu.toolbox.schedule.toCustomCourse
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.calendar.SystemCalendar
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.schedule.XjtuTime
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.schedule.courseColorMap
import androidx.compose.ui.graphics.toArgb
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.WEEKDAY_CHARS_ZH
import com.xjtu.toolbox.util.minuteOfDayText

enum class WidgetSize { SMALL, LARGE }

internal data class WidgetCourse(
    val name: String,
    val location: String,
    /** 真实起止（距 00:00 的分钟），按这一天的作息算，见 [CourseItem.clockMinutes]。 */
    val startMinute: Int,
    val endMinute: Int,
    /** 课程色（ARGB），和课表页、思源学堂同一套，用户改过的也认。 */
    val color: Int,
    /** 已经上完：之前的日子全算，今天看下课时间。 */
    val done: Boolean = false,
    /**
     * 这节课的节次（1 起）。智能卡片靠「日期 + 节次」这一格去考勤流水里取本堂状态，
     * 自建日程没有节次（0），也就不可能有考勤。
     */
    val startSection: Int = 0,
    /** 结束节次；连上多节时学校可能只报起始节，取记录时用它兜一层。 */
    val endSection: Int = 0,
    /**
     * 教务课程号。智能卡片认考勤流水时优先用它 —— 考勤系统和教务是同一套课程号，
     * 比课名可靠（两边对全角括号、班号后缀的写法未必一致）。
     */
    val courseCode: String = "",
    /** 是否为考试条目（小组件展示考试标识与警示色，智能卡片不将其纳入上课考勤）。 */
    val isExam: Boolean = false,
    /** 自定义时间文案（如无具体起止时刻的考试显示「时间待定」或「14:30」）；空串按 startMinute/endMinute 格式化。 */
    val timeText: String = "",
    /** 系统日历的日程（设置里打开才有）；全天的 [timeText] 为「全天」。 */
    val isCalendar: Boolean = false,
)

/**
 * 4x2「今天 / 明天」两栏要的数据。
 *
 * 和 [WidgetScheduleData] 分开：那个带着周次偏移、选中星期这些**浏览状态**，
 * 是 2x2 的翻页交互要用的；4x2 改版后没有翻页，只认真实的今天和明天，
 * 混用会让"明天"跟着用户在 2x2 上翻到的那一天跑。
 */
internal data class WidgetTwoDayData(
    val dayNumber: String,
    val monthText: String,
    val dowText: String,
    val weekText: String,
    val today: List<WidgetCourse>,
    val tomorrow: List<WidgetCourse>,
    val todayEmpty: EmptyState,
    val tomorrowEmpty: EmptyState,
)

internal data class WidgetScheduleData(
    val weekText: String,
    val dayText: String,
    val courses: List<WidgetCourse>,
    val empty: EmptyState,
)

/** 没课（或没缓存）时列表位置显示的：一行醒目的标题，一行有用的提示（下一节课、放假）。 */
internal data class EmptyState(val title: String, val detail: String = "")

private val NO_CACHE = EmptyState("还没有课表", "打开 App 就会同步")

object ScheduleWidgetUpdater {
    const val ACTION_REFRESH = "com.xjtu.toolbox.widget.ACTION_REFRESH_SCHEDULE_WIDGET"
    const val EXTRA_RESET_TO_TODAY = "com.xjtu.toolbox.widget.EXTRA_RESET_TO_TODAY"
    const val ACTION_DAY_PREV = "com.xjtu.toolbox.widget.ACTION_SCHEDULE_WIDGET_DAY_PREV"
    const val ACTION_DAY_NEXT = "com.xjtu.toolbox.widget.ACTION_SCHEDULE_WIDGET_DAY_NEXT"

    /** 适配器要取哪一天：0=今天，1=明天。只有 4x2 用。 */
    const val EXTRA_DAY_OFFSET = "widget_day_offset"

    private const val PREFS_NAME = "schedule_widget_prefs"
    private const val KEY_WEEK_OFFSET = "week_offset"
    /** 小组件上是否显示考场与座位号。默认不显示：桌面谁都看得到，考场座位属于个人信息。 */
    private const val KEY_SHOW_EXAM_PLACE = "show_exam_place"

    /** 考场被隐藏时小组件上显示的占位文案。 */
    internal const val EXAM_PLACE_HIDDEN = "考场在 App 内查看"

    fun showExamPlace(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_SHOW_EXAM_PLACE, false)

    fun setShowExamPlace(context: Context, show: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_SHOW_EXAM_PLACE, show).apply()
        // 已经画在桌面上的考场要立刻换掉，不等下一次定时刷新
        requestUpdate(context, resetToToday = false)
    }
    private const val KEY_DAY_OF_WEEK = "day_of_week"
    /** 周次偏移、选中星期是哪天定下的；换了一天就作废，回到今天。 */
    private const val KEY_BROWSE_DATE = "browse_date"
    private const val MIN_WEEK_OFFSET = -30
    private const val MAX_WEEK_OFFSET = 30

    private val clockListeners = mutableMapOf<WidgetSize, AlarmManager.OnAlarmListener>()
    private val clockHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }

    private val holidayFetchInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    /**
     * 小组件用的节假日表：**只读本地缓存**。
     *
     * 这里的调用链跑在 AppWidgetProvider.onUpdate/onReceive 里，也就是主线程。以前直接
     * runBlocking 调 [com.xjtu.toolbox.schedule.HolidayApi.getHolidayDates]，缓存为空时会在
     * 主线程同步请求两个外部接口（各 10s 超时），而换包会清空 DataCache，于是每次升级后
     * 第一次刷新小组件都有 ANR 风险。缓存为空就先按"无节假日"渲染，后台拉到后再刷一次。
     */
    private fun widgetHolidays(context: Context): Map<LocalDate, String> {
        val cached = com.xjtu.toolbox.schedule.HolidayApi.peekCached(com.xjtu.toolbox.data.DataCache(context))
            .mapKeys { it.key.toJavaTime() }
        if (cached.isNotEmpty()) return cached
        if (holidayFetchInFlight.compareAndSet(false, true)) {
            val app = context.applicationContext
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
                try {
                    val fetched = runCatching {
                        com.xjtu.toolbox.schedule.HolidayApi.getHolidayDates(com.xjtu.toolbox.data.DataCache(app))
                    }.getOrDefault(emptyMap()).mapKeys { it.key.toJavaTime() }
                    // 拉不到就别刷新，否则每次刷新又触发一次拉取，形成循环
                    if (fetched.isNotEmpty()) {
                        requestUpdate(app, resetToToday = false, refreshSmartWidget = false)
                        SmartWidgetUpdater.requestUpdate(app, redrawOnly = true)
                    }
                } finally {
                    holidayFetchInFlight.set(false)
                }
            }
        }
        return emptyMap()
    }

    fun requestUpdate(context: Context, resetToToday: Boolean = true, refreshSmartWidget: Boolean = true) {
        context.sendBroadcast(
            Intent(context, ScheduleWidget2x2Provider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(EXTRA_RESET_TO_TODAY, resetToToday)
            }
        )
        context.sendBroadcast(
            Intent(context, ScheduleWidget4x2Provider::class.java).apply {
                action = ACTION_REFRESH
                putExtra(EXTRA_RESET_TO_TODAY, resetToToday)
            }
        )
        // 智能卡片也按课表挑场景，课表一变跟着重画
        if (refreshSmartWidget) SmartWidgetUpdater.requestUpdate(context)
        StackWidgetUpdater.requestUpdate(context)
    }

    fun handleAction(context: Context, action: String?): Boolean {
        when (action) {
            ACTION_DAY_PREV -> {
                adjustSelectedDayOfWeek(context, -1)
                requestUpdate(context, resetToToday = false)
                return true
            }

            ACTION_DAY_NEXT -> {
                adjustSelectedDayOfWeek(context, 1)
                requestUpdate(context, resetToToday = false)
                return true
            }
        }
        return false
    }

    internal fun resetBrowseSelectionToToday(context: Context) {
        val today = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_WEEK_OFFSET, 0)
            .putInt(KEY_DAY_OF_WEEK, today.dayOfWeek.value)
            .putLong(KEY_BROWSE_DATE, today.toEpochDay())
            .apply()
    }

    /** 翻页状态是前些天留下的就回到今天，否则过了零点还停在昨天那个星期几。 */
    private fun dropStaleBrowseState(context: Context) {
        val browseDate = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_BROWSE_DATE, -1L)
        if (browseDate != LocalDate.now(com.xjtu.toolbox.util.CampusZoneId).toEpochDay()) resetBrowseSelectionToToday(context)
    }

    fun updateSpecific(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
        size: WidgetSize
    ) {
        if (appWidgetIds.isEmpty()) return
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        if (!com.xjtu.toolbox.dev.DemoOptions.isActive()) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        val now = LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId)
        val loaded = agendaOf(context)
        val term = loadTerm(context, loaded)
        val smallData = if (size == WidgetSize.SMALL) loadScheduleData(context, loaded) else null
        val largeData = if (size == WidgetSize.LARGE) twoDayData(now.toLocalDate(), term) else null
        val refreshAt = nextRefreshAt(now, term?.coursesOn(now.toLocalDate()).orEmpty())
        val views = appWidgetIds.map { widgetId ->
            // 列表项由桌面另取、不分尺寸，整张卡统一按最小尺寸的比例放大，和列表项一致
            val scale = WidgetScale.smallest(context, appWidgetManager, widgetId)
            when (size) {
                WidgetSize.SMALL -> buildSmallViews(context, checkNotNull(smallData), widgetId)
                    .also { WidgetScale.apply(context, it, R.layout.widget_schedule_2x2, scale) }
                WidgetSize.LARGE -> buildLargeViews(context, checkNotNull(largeData), widgetId)
                    .also { WidgetScale.apply(context, it, R.layout.widget_schedule_4x2, scale) }
            }
        }
        // 锁外发布：updateAppWidget 可能同步回调本进程的 RemoteViewsService（#1033）
        com.xjtu.toolbox.dev.DemoOptions.publishWidgetIfCurrent(
            generation,
            onStale = { requestUpdate(context, resetToToday = false, refreshSmartWidget = false) },
        ) {
            appWidgetIds.forEachIndexed { index, widgetId ->
                appWidgetManager.updateAppWidget(widgetId, views[index])
            }
            appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_course_list)
            // 4x2 有第二个集合视图（明天那栏）。漏了它，明天的课会一直停在上次的数据上。
            if (size == WidgetSize.LARGE) {
                appWidgetManager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_course_list_next)
            }
            scheduleNextRefresh(context, size, refreshAt)
        }
    }

    /** 课多时把列表滚到第一节还没上完的课。 */
    private fun scrollToUpcoming(views: RemoteViews, listId: Int, courses: List<WidgetCourse>) {
        val index = courses.indexOfFirst { !it.done }
        if (index > 0) views.setScrollPosition(listId, index)
    }

    private fun buildLaunchPendingIntent(context: Context): PendingIntent {
        val launchIntent = MainActivity.internalLaunchIntent(context, AppRoute.Main.id).apply {
            putExtra(MainActivity.EXTRA_LAUNCH_TAB, BottomTab.COURSES.name)
        }
        return PendingIntent.getActivity(
            context,
            RequestCodes.SCHEDULE_WIDGET,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun buildActionPendingIntent(
        context: Context,
        requestCode: Int,
        action: String,
        providerClass: Class<out AppWidgetProvider>
    ): PendingIntent {
        val intent = Intent(context, providerClass).apply { this.action = action }
        return PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * @param dayOffset 0=今天，1=明天。会进 Intent 的 data（[Intent.toUri] 把 extra 也编了进去），
     *                  两栏因此拿到两个不同的 Intent —— 系统按 filterEquals 复用
     *                  RemoteViewsFactory，data 一样的话两栏会共用同一个工厂、显示同一天。
     */
    private fun buildCourseListAdapterIntent(
        context: Context,
        appWidgetId: Int,
        size: WidgetSize,
        dayOffset: Int = 0,
    ): Intent {
        return Intent(context, ScheduleWidgetRemoteViewsService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
            putExtra("widget_size", size.name)
            putExtra(EXTRA_DAY_OFFSET, dayOffset)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
    }

    /** 2x2：第一行「周几 第几周 ‹ ›」，其余全给课表。左右按钮逐天翻，跨周自动滚。 */
    private fun buildSmallViews(context: Context, data: WidgetScheduleData, appWidgetId: Int): RemoteViews {
        val provider = ScheduleWidget2x2Provider::class.java
        val views = RemoteViews(context.packageName, R.layout.widget_schedule_2x2)
        views.setTextViewText(R.id.widget_day_text, data.dayText)
        views.setTextViewText(R.id.widget_week, data.weekText)
        views.setOnClickPendingIntent(R.id.widget_root, buildLaunchPendingIntent(context))
        views.setOnClickPendingIntent(R.id.widget_day_prev, buildActionPendingIntent(context, RequestCodes.SCHEDULE_DAY_PREV, ACTION_DAY_PREV, provider))
        views.setOnClickPendingIntent(R.id.widget_day_next, buildActionPendingIntent(context, RequestCodes.SCHEDULE_DAY_NEXT, ACTION_DAY_NEXT, provider))
        views.setRemoteAdapter(R.id.widget_course_list, buildCourseListAdapterIntent(context, appWidgetId, WidgetSize.SMALL))
        views.setEmptyView(R.id.widget_course_list, R.id.widget_empty)
        views.setPendingIntentTemplate(R.id.widget_course_list, buildLaunchPendingIntent(context))
        bindEmpty(views, R.id.widget_empty, R.id.widget_empty_title, R.id.widget_empty_detail, data.empty, data.courses.isEmpty())
        scrollToUpcoming(views, R.id.widget_course_list, data.courses)
        return views
    }

    private fun bindEmpty(views: RemoteViews, containerId: Int, titleId: Int, detailId: Int, state: EmptyState, show: Boolean) {
        views.setViewVisibility(containerId, if (show) View.VISIBLE else View.GONE)
        views.setTextViewText(titleId, state.title)
        views.setTextViewText(detailId, state.detail)
        views.setViewVisibility(detailId, if (state.detail.isEmpty()) View.GONE else View.VISIBLE)
    }

    /** 4x2：今天 | 明天 两栏，没有任何翻页控件，不受 2x2 浏览状态影响。 */
    private fun buildLargeViews(context: Context, data: WidgetTwoDayData, appWidgetId: Int): RemoteViews {
        val views = buildLargeContent(context, data)
        views.setOnClickPendingIntent(R.id.widget_root, buildLaunchPendingIntent(context))

        listOf(
            Triple(R.id.widget_course_list, R.id.widget_empty, 0),
            Triple(R.id.widget_course_list_next, R.id.widget_empty_next, 1),
        ).forEach { (listId, emptyId, dayOffset) ->
            views.setRemoteAdapter(
                listId,
                buildCourseListAdapterIntent(context, appWidgetId, WidgetSize.LARGE, dayOffset)
            )
            views.setEmptyView(listId, emptyId)
            views.setPendingIntentTemplate(listId, buildLaunchPendingIntent(context))
        }

        scrollToUpcoming(views, R.id.widget_course_list, data.today)
        return views
    }

    private fun buildLargeContent(context: Context, data: WidgetTwoDayData): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_schedule_4x2)
        views.setTextViewText(R.id.widget_date_day, data.dayNumber)
        views.setTextViewText(R.id.widget_date_month, data.monthText)
        views.setTextViewText(R.id.widget_date_dow, data.dowText)
        views.setTextViewText(R.id.widget_week, data.weekText)
        bindEmpty(views, R.id.widget_empty, R.id.widget_empty_title, R.id.widget_empty_detail, data.todayEmpty, data.today.isEmpty())
        bindEmpty(
            views, R.id.widget_empty_next, R.id.widget_empty_next_title, R.id.widget_empty_next_detail,
            data.tomorrowEmpty, data.tomorrow.isEmpty(),
        )
        return views
    }

    internal fun buildStackPage(
        context: Context, data: WidgetTwoDayData, width: Float, height: Float, scale: Float,
    ): RemoteViews = buildLargeContent(context, data).apply {
        val layout = R.layout.widget_schedule_4x2
        WidgetScale.apply(context, this, layout, scale)
        // 垂直手势交给外层翻页。沿用日程双栏和课程条目，但用静态条目填充。
        fun bindCourses(listId: Int, rowsId: Int, courses: List<WidgetCourse>) {
            setViewVisibility(listId, View.GONE)
            setViewVisibility(rowsId, if (courses.isEmpty()) View.GONE else View.VISIBLE)
            removeAllViews(rowsId)
            val rows = WidgetScale.rows(context, layout, listId, width, height, scale)
            val first = courses.indexOfFirst { !it.done }.coerceAtLeast(0)
            courses.drop(first.coerceAtMost((courses.size - rows).coerceAtLeast(0))).take(rows).forEach { course ->
                addView(rowsId, buildScheduleWidgetRow(context, course, WidgetSize.LARGE, scale))
            }
        }
        bindCourses(R.id.widget_course_list, R.id.widget_stack_schedule_today, data.today)
        bindCourses(R.id.widget_course_list_next, R.id.widget_stack_schedule_tomorrow, data.tomorrow)
    }

    /**
     * 今天和明天的课，外加左上角那个日期块。
     *
     * 明确**不读** [PREFS_NAME] 里的周次/星期偏移：那是 2x2 翻页留下的浏览状态，
     * 4x2 要的是"现在"。
     */
    internal fun loadTwoDayData(context: Context): WidgetTwoDayData {
        if (!com.xjtu.toolbox.dev.DemoOptions.isActive()) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        val today = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId)
        return twoDayData(today, loadTerm(context))
    }

    internal fun emptyTwoDayData(today: LocalDate): WidgetTwoDayData = twoDayData(today, null)

    private fun twoDayData(today: LocalDate, term: TermSchedule?): WidgetTwoDayData {
        val tomorrow = today.plusDays(1)
        val header = { d: LocalDate ->
            Triple(
                d.dayOfMonth.toString(),
                "${d.monthValue}月",
                "周${weekdayLabel(d.dayOfWeek.value)}",
            )
        }
        val (dayNumber, monthText, dowText) = header(today)

        if (term == null) return WidgetTwoDayData(
                dayNumber, monthText, dowText, "",
                today = emptyList(), tomorrow = emptyList(),
                todayEmpty = NO_CACHE, tomorrowEmpty = EmptyState(""),
            )

        val weekText = term.weekLabel(today)
        val todayCourses = term.coursesOn(today)
        val tomorrowCourses = term.coursesOn(tomorrow)
        // 今天没课：明天有安排就报明天几节（或几场考试）、几点开始，否则往后找最近一项
        val todayEmpty = EmptyState(
            title = term.holidays[today] ?: "今天没课",
            detail = tomorrowCourses.firstOrNull()
                ?.let { first ->
                    val countLabel = if (tomorrowCourses.all { it.isExam }) {
                        "${tomorrowCourses.size} 场考试"
                    } else {
                        "${tomorrowCourses.size} ${if (tomorrowCourses.any { it.isCalendar }) "项" else "节"}"
                    }
                    val startHint = first.takeIf { it.startMinute < CourseItem.MINUTES_PER_DAY && it.timeText != ALL_DAY }
                        ?.let { "，${minuteOfDayText(it.startMinute)} 开始" }
                        .orEmpty()
                    "明天 $countLabel$startHint"
                }
                ?: term.nextClassText(from = today.plusDays(2), today),
        )
        // 明天没课：今天那栏已经报过下一节就不重复
        val tomorrowEmpty = EmptyState(
            title = term.holidays[tomorrow] ?: "明天没课",
            detail = when {
                todayCourses.isEmpty() -> if (tomorrow in term.holidays) "放假" else ""
                else -> term.nextClassText(from = tomorrow.plusDays(1), today)
            },
        )

        return WidgetTwoDayData(
            dayNumber = dayNumber,
            monthText = monthText,
            dowText = dowText,
            weekText = weekText,
            today = todayCourses,
            tomorrow = tomorrowCourses,
            todayEmpty = todayEmpty,
            tomorrowEmpty = tomorrowEmpty,
        )
    }

    /** 往后最多找几天的下一节课。 */
    private const val LOOKAHEAD_DAYS = 14L

    /** 考试条目在桌面小组件里的警示色（与全 App 考试红一致）。 */
    internal const val EXAM_WIDGET_COLOR = 0xFFE5484D.toInt()

    /** 将落在 [date] 的考试转成桌面小组件条目（去重、容错、按开考时间排序）。 */
    internal fun examsToWidgetCourses(
        exams: List<ExamItem>,
        date: LocalDate,
        now: LocalDateTime,
        showPlace: Boolean = false,
    ): List<WidgetCourse> = ExamSchedule.onDate(exams, date.toKx()).map { entry ->
        val start = entry.startMinute ?: CourseItem.MINUTES_PER_DAY
        val end = entry.endMinute ?: start
        WidgetCourse(
            name = entry.exam.courseName.ifBlank { "考试" },
            location = if (showPlace) entry.placeLabel else EXAM_PLACE_HIDDEN,
            startMinute = start,
            endMinute = end,
            color = EXAM_WIDGET_COLOR,
            done = entry.isDoneAt(now.toKx()),
            courseCode = ExamSchedule.examCourseCode(entry.exam, date.toKx()),
            isExam = true,
            timeText = entry.timeDisplayText(),
        )
    }

    private const val ALL_DAY = "全天"

    /** 系统日历落在 [date] 的日程转成小组件条目。 */
    internal fun calendarToWidgetCourses(
        events: List<SystemCalendarEvent>,
        date: LocalDate,
        now: LocalDateTime,
    ): List<WidgetCourse> {
        val nowMinute = now.hour * 60 + now.minute
        return calendarSlicesOn(date.toKx(), events).map { slice ->
            WidgetCourse(
                name = slice.event.title,
                location = slice.event.location,
                startMinute = slice.startMinute,
                endMinute = if (slice.allDay) CourseItem.MINUTES_PER_DAY else slice.drawnEndMinute,
                color = SYSTEM_CALENDAR_COLOR.toInt(),
                done = date < now.toLocalDate() || (date == now.toLocalDate() && !slice.allDay && slice.drawnEndMinute <= nowMinute),
                timeText = if (slice.allDay) ALL_DAY else "",
                isCalendar = true,
            )
        }
    }

    /** 小组件要的系统日历：[from] 起 [days] 天，去掉已存成自建日程的；没打开「小组件也显示」返回空表。 */
    private fun widgetCalendar(context: Context, termCode: String, startDate: LocalDate?, from: LocalDate, days: Int): List<SystemCalendarEvent> {
        if (!SystemCalendar.showInWidget(context)) return emptyList()
        val (begin, end) = SystemCalendarRules.queryWindow(from.toKx(), days)
        val events = SystemCalendar.events(context, begin, end)
        if (events.isEmpty()) return events
        val saved = runCatching {
            runBlocking {
                AppDatabase.getInstance(context).customCourseDao()
                    .getByTerm(com.xjtu.toolbox.account.AccountContext.activeAccountId ?: "", termCode)
                    .map { it.toCustomCourse() }
            }
        }.getOrDefault(emptyList())
        return events.withoutSaved(saved, startDate?.toKx())
    }

    /** 合并同一天的课程与考试条目：按开始时刻排序，同时刻考试排在前。 */
    internal fun mergeDayItems(
        courses: List<WidgetCourse>,
        exams: List<WidgetCourse>,
    ): List<WidgetCourse> = (courses + exams).sortedWith(
        compareBy<WidgetCourse>({ it.startMinute }, { it.endMinute }, { !it.isExam }),
    )

    /**
     * 一次读好的本学期课表（教务课 + 自建日程）、考试、开学日期和节假日，按日期取课。
     * 以前每取一天都要查一次 Room，往后找下一节课时就是十几次。
     */
    private class TermSchedule(
        val all: List<CourseItem>,
        val startDate: LocalDate?,
        val holidays: Map<LocalDate, String>,
        val exams: List<ExamItem> = emptyList(),
        val showExamPlace: Boolean = false,
        val calendar: List<SystemCalendarEvent> = emptyList(),
        val demoWeeks: Int? = null,
        val totalWeeks: Int = com.xjtu.toolbox.schedule.TermWeeks.DEFAULT_TOTAL_WEEKS,
    ) {
        /** 周次那一格：学期内「第 N 周」，开学前「未开学」，结束后「假期中」（不再数出「第 41 周」）。 */
        fun weekLabel(date: LocalDate): String = startDate?.let {
            com.xjtu.toolbox.schedule.TermAgenda("", emptyList(), it.toKx(), demoWeeks ?: totalWeeks).weekLabel(date.toKx())
        }.orEmpty()

        // 按整学期的课分配颜色，和课表页一样，避开撞色的顺延结果才对得上
        private val colors = courseColorMap(com.xjtu.toolbox.schedule.termCourseColorNames(all), useSavedColors = demoWeeks == null)

        /** 某一天的课与考试，按开始时间排。节假日只滤掉教务的课，自建日程与考试照常显示。 */
        fun coursesOn(
            date: LocalDate,
            now: LocalDateTime = LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId),
            includeExams: Boolean = true,
        ): List<WidgetCourse> {
            val isHoliday = date in holidays
            // 没有开学日期就算不出周次；这时按星期给出全部同星期的课，总好过一片空白
            val week = startDate?.let { com.xjtu.toolbox.schedule.TermWeeks.weekOf(it.toKx(), date.toKx()) }
            val classItems = all
                .filter { it.dayOfWeek == date.dayOfWeek.value }
                .filter { !isHoliday || it.isUserCreated }
                .filter { week == null || it.isInWeek(week) }
                .toWidgetCourses(date, colors, now)
            if (!includeExams || exams.isEmpty() && calendar.isEmpty()) return classItems
            return mergeDayItems(
                classItems + calendarToWidgetCourses(calendar, date, now),
                examsToWidgetCourses(exams, date, now, showExamPlace),
            )
        }

        /** 从 [from]（含）起两周内最近一项还没结束的课或考试。 */
        /** 从 [from]（含）起两周内最近一项还没结束的课或考试：「今天 / 明天 / 12/9 周三」与那一项。 */
        fun nextClass(from: LocalDate, today: LocalDate): Pair<String, WidgetCourse>? {
            val (date, course) = (0 until LOOKAHEAD_DAYS)
                .map { from.plusDays(it) }
                .firstNotNullOfOrNull { d -> coursesOn(d).firstOrNull { !it.done && it.timeText != ALL_DAY }?.let { d to it } }
                ?: return null
            val day = when (date) {
                today -> "今天"
                today.plusDays(1) -> "明天"
                else -> "${date.monthValue}/${date.dayOfMonth} 周${weekdayLabel(date.dayOfWeek.value)}"
            }
            return day to course
        }

        fun nextClassText(from: LocalDate, today: LocalDate): String {
            val (day, course) = nextClass(from, today) ?: return "近两周都没有课"
            return if (course.isExam) {
                val whenText = if (course.startMinute < CourseItem.MINUTES_PER_DAY) {
                    minuteOfDayText(course.startMinute)
                } else {
                    course.timeText.ifBlank { "时间待定" }
                }
                "下一场考试 $day $whenText ${course.name}"
            } else {
                "${if (course.isCalendar) "下一项" else "下一节"} $day ${minuteOfDayText(course.startMinute)} ${course.name}"
            }
        }
    }

    /** 一次更新里只读一次本学期（[loaded] 由调用方共享，用到才读）。 */
    private fun agendaOf(context: Context) = lazy { com.xjtu.toolbox.schedule.LocalAgenda.load(context) }

    private fun loadTerm(
        context: Context,
        loaded: Lazy<com.xjtu.toolbox.schedule.TermAgenda?> = agendaOf(context),
    ): TermSchedule? {
        loadDemoTerm()?.let { return it }
        // 学期、教务课 + 自建日程、学期周数和首页、屁岱同一口径（LocalAgenda）
        // 课表还没落盘（换包后正在同步）时说「还没有课表」，不假装今天没课
        val agenda = loaded.value?.takeIf { it.synced } ?: return null
        val termCode = agenda.termCode
        val exams = ScheduleCache.readExams(DataCache(context), termCode).orEmpty()
        val startDate = agenda.start?.toJavaTime()
        return TermSchedule(
            agenda.courses, startDate, widgetHolidays(context), exams, totalWeeks = agenda.totalWeeks,
            showExamPlace = showExamPlace(context),
            calendar = widgetCalendar(
                context, termCode, startDate, LocalDate.now(com.xjtu.toolbox.util.CampusZoneId), LOOKAHEAD_DAYS.toInt() + 3,
            ),
        )
    }

    private fun loadDemoTerm(): TermSchedule? =
        com.xjtu.toolbox.dev.DemoOptions.schedule?.currentSchedule()?.let {
            TermSchedule(it.courses, it.start.toJavaTime(), emptyMap(), it.exams, showExamPlace = true, demoWeeks = it.weeks)
        }

    /**
     * [date] 那天的条目转成卡片条目：按那天的作息算真实起止（自建日程用它自己的钟点），按开始时间排。
     * 之前的日子全算上完，今天看下课时刻。
     */
    private fun List<CourseItem>.toWidgetCourses(
        date: LocalDate,
        colors: Map<String, androidx.compose.ui.graphics.Color>,
        now: LocalDateTime,
    ): List<WidgetCourse> {
        val summer = XjtuTime.isSummerTime(date.monthValue)
        val today = now.toLocalDate()
        val nowMinute = now.hour * 60 + now.minute
        return map { c ->
            val (start, end) = c.clockMinutes(summer)
            WidgetCourse(
                name = c.courseName,
                location = c.location,
                startMinute = start,
                endMinute = end,
                color = colors.colorOf(c.courseName).toArgb(),
                done = date < today || (date == today && end <= nowMinute),
                startSection = c.startSection,
                endSection = c.endSection,
                courseCode = c.courseCode,
            )
        }.sortedWith(compareBy({ it.startMinute }, { it.endMinute }))
    }

    /** 智能卡片要的日程三件事，读一次本学期算齐。 */
    internal class SmartSchedule(
        /** 今天的课（不含考试，考试另有一块）。 */
        val today: List<WidgetCourse>,
        /** 明天起最近一节：（「明天 08:00」, 课名）；今天还有没上完的、或两周内没有，为 null。 */
        val next: Pair<String, String>?,
        /** 本学期课表落过盘；false 时「今天没课」说不准。 */
        val synced: Boolean,
    )

    internal fun smartSchedule(context: Context): SmartSchedule {
        val loaded = agendaOf(context)
        val term = loadTerm(context, loaded)
        val today = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId)
        val courses = term?.coursesOn(today, includeExams = false).orEmpty()
        // 「下一节」只在今天没事时用得上
        val next = if (courses.any { !it.done }) null else term?.nextClass(from = today.plusDays(1), today)?.let { (day, course) ->
            val clock = if (course.startMinute < CourseItem.MINUTES_PER_DAY) minuteOfDayText(course.startMinute) else course.timeText
            val name = when {
                course.isExam -> "考试 · ${course.name}"
                course.isCalendar -> "日程 · ${course.name}"
                else -> course.name
            }
            "$day $clock".trim() to name
        }
        val synced = com.xjtu.toolbox.dev.DemoOptions.isActive() || loaded.value?.synced == true
        return SmartSchedule(courses, next, synced)
    }

    /** 当前学期码（如 `2025-2026-2`），与课表页同一个键；没缓存返回 null。智能卡片按它读考勤流水。 */
    internal fun currentTermCode(context: Context): String? {
        com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        return ScheduleCache.readCurrentTerm(DataCache(context))
    }

    /**
     * 约下一次刷新：今天下一个上课或下课时刻，今天没有了就约到明天零点。系统自带的定时刷新半小时起步、
     * 省电时还会推迟，全靠它的话下课标记、「正在进行」、跨天都会滞后。闹钟能拉起已经退出的进程；
     * 进程存活时另用 OnAlarmListener 精准回调（不要求精准闹钟权限）；保留非精准 PendingIntent
     * 作为进程退出后的恢复途径。系统省电 / 杀进程仍可能推迟后者。
     */
    internal fun nextRefreshAt(now: LocalDateTime, courses: List<WidgetCourse>): Long {
        val today = now.toLocalDate()
        val nowMinute = now.hour * 60 + now.minute
        val at = courses
            .flatMap { listOf(it.startMinute, it.endMinute) }
            .filter { it in (nowMinute + 1) until CourseItem.MINUTES_PER_DAY }
            .minOrNull()
            // 结束在 24:00 的条目落到明天零点，和跨天刷新是同一次
            ?.let { today.atStartOfDay().plusMinutes(it.toLong()) }
            ?: today.plusDays(1).atStartOfDay()
        return at.atZone(com.xjtu.toolbox.util.CampusZoneId).toInstant().toEpochMilli()
    }

    private fun scheduleNextRefresh(context: Context, size: WidgetSize, millis: Long) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.setWindow(AlarmManager.RTC, millis, 10 * 60_000L, refreshAlarmIntent(context, size))
        val app = context.applicationContext
        synchronized(clockListeners) {
            clockListeners.remove(size)?.let(alarms::cancel)
            val listener = AlarmManager.OnAlarmListener { requestUpdate(app, resetToToday = false) }
            clockListeners[size] = listener
            runCatching {
                alarms.setExact(AlarmManager.RTC, millis, "schedule-widget-$size", listener, clockHandler)
            }.onFailure {
                clockListeners.remove(size)
                android.util.Log.w("ScheduleWidget", "精准回调不可用，保留系统窗口刷新", it)
            }
        }
    }

    internal fun cancelScheduledRefresh(context: Context, size: WidgetSize) {
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        alarms.cancel(refreshAlarmIntent(context, size))
        synchronized(clockListeners) { clockListeners.remove(size)?.let(alarms::cancel) }
    }

    private fun refreshAlarmIntent(context: Context, size: WidgetSize): PendingIntent {
        val provider = when (size) {
            WidgetSize.SMALL -> ScheduleWidget2x2Provider::class.java
            WidgetSize.LARGE -> ScheduleWidget4x2Provider::class.java
        }
        return buildActionPendingIntent(context, RequestCodes.SCHEDULE_REFRESH_ALARM + size.ordinal, ACTION_REFRESH, provider)
    }

    internal fun loadScheduleData(
        context: Context,
        loaded: Lazy<com.xjtu.toolbox.schedule.TermAgenda?> = agendaOf(context),
    ): WidgetScheduleData {
        val demo = loadDemoTerm()
        if (demo == null) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        dropStaleBrowseState(context)
        val nowAt = LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId)
        val nowDate = nowAt.toLocalDate()
        val todayDow = nowDate.dayOfWeek.value

        val cache = if (demo == null) DataCache(context) else null
        val agenda = if (demo == null) loaded.value?.takeIf { it.synced } else null
        if (demo == null && agenda == null) return WidgetScheduleData(
            weekText = "",
            dayText = "周${weekdayLabel(todayDow)}",
            courses = emptyList(),
            empty = NO_CACHE,
        )
        val termCode = agenda?.termCode.orEmpty()

        val allCourses = demo?.all ?: checkNotNull(agenda).courses
        val exams = demo?.exams ?: ScheduleCache.readExams(checkNotNull(cache), termCode).orEmpty()
        // 按整学期的课分配颜色，和课表页一样，避开撞色的顺延结果才对得上
        val colors = courseColorMap(com.xjtu.toolbox.schedule.termCourseColorNames(allCourses), useSavedColors = demo == null)

        val startDate = if (demo != null) demo.startDate else agenda?.start?.toJavaTime()

        val baseWeek = startDate?.let {
            com.xjtu.toolbox.schedule.TermWeeks.weekOf(it.toKx(), nowDate.toKx())
        }

        // 考试周常排在最后一个教学周之后：上限要算上考试周，不然当天会被截到前面某一周、考试看不到
        val maxWeek = maxOf(
            demo?.demoWeeks ?: checkNotNull(agenda).totalWeeks,
            ExamSchedule.maxWeekOf(exams, startDate?.toKx()),
        ).takeIf { it > 0 } ?: com.xjtu.toolbox.schedule.TermWeeks.DEFAULT_TOTAL_WEEKS
        val firstTeachWeek = allCourses
            .asSequence()
            .flatMap { course ->
                course.weekBits.asSequence().mapIndexedNotNull { index, bit ->
                    if (bit == '1') index + 1 else null
                }
            }
            .minOrNull()
        val displayBaseWeek = when {
            baseWeek == null -> null
            baseWeek <= 0 -> 1
            // 开学头几周没课时默认跳到第一个教学周；但本周有考试就留在本周，不然今天的考试看不到
            firstTeachWeek != null && baseWeek in 1..maxWeek && baseWeek < firstTeachWeek &&
                !ExamSchedule.hasExamInWeek(exams, startDate?.toKx(), baseWeek) -> firstTeachWeek
            else -> baseWeek.coerceIn(1, maxWeek)
        }
        val weekOffset = getWeekOffset(context)
        val selectedDayOfWeek = getSelectedDayOfWeek(context, todayDow)
        val effectiveWeek = when {
            displayBaseWeek != null -> (displayBaseWeek + weekOffset).coerceIn(1, maxWeek)
            else -> (1 + weekOffset).coerceIn(1, maxWeek)
        }
        val shouldFilterByWeek = baseWeek != null || weekOffset != 0

        val selectedDate = if (startDate != null) {
            com.xjtu.toolbox.schedule.TermWeeks.dateOf(startDate.toKx(), effectiveWeek, selectedDayOfWeek).toJavaTime()
        } else {
            val relativeWeekDelta = effectiveWeek - (displayBaseWeek ?: 1)
            nowDate.plusDays(relativeWeekDelta * 7L + (selectedDayOfWeek - todayDow).toLong())
        }
        val dayText = "周${weekdayLabel(selectedDayOfWeek)}"

        val holidayDates = demo?.holidays ?: widgetHolidays(context)
        val isHoliday = holidayDates.containsKey(selectedDate)

        val classCourses = allCourses
            .filter { !isHoliday || it.isUserCreated }
            .filter { it.dayOfWeek == selectedDayOfWeek }
            .filter { if (shouldFilterByWeek) it.isInWeek(effectiveWeek) else true }
            .toWidgetCourses(selectedDate, colors, nowAt)
        // 从所看的那天读到往后找下一项的尽头，两处共用
        val calendar = if (demo != null) emptyList() else widgetCalendar(
            context, termCode, startDate, minOf(selectedDate, nowDate),
            (java.time.temporal.ChronoUnit.DAYS.between(minOf(selectedDate, nowDate), maxOf(selectedDate, nowDate)) + LOOKAHEAD_DAYS + 2).toInt(),
        )
        val todayCourses = if (exams.isEmpty() && calendar.isEmpty()) {
            classCourses
        } else {
            mergeDayItems(
                classCourses + calendarToWidgetCourses(calendar, selectedDate, nowAt),
                examsToWidgetCourses(exams, selectedDate, nowAt, demo != null || showExamPlace(context)),
            )
        }

        // 学期过完了还停在本周：不硬拿最后一周的课充数，顶栏和列表都说「假期中」
        val afterTerm = baseWeek != null && weekOffset == 0 && baseWeek > maxWeek
        val weekText = if (baseWeek != null) {
            when {
                baseWeek <= 0 -> "未开学"
                afterTerm -> "假期中"
                else -> "第${effectiveWeek}周"
            }
        } else {
            if (weekOffset == 0) "周次未同步" else "第${effectiveWeek}周"
        }

        // 没课：放假就写节日名；下一节从所看那天的次日找，看的是过去的日子就从今天找
        val term = demo ?: TermSchedule(allCourses, startDate, holidayDates, exams, calendar = calendar)
        return WidgetScheduleData(
            weekText = weekText,
            dayText = dayText,
            courses = if (afterTerm) emptyList() else todayCourses,
            empty = EmptyState(
                title = if (afterTerm) "假期中" else holidayDates[selectedDate] ?: "${dayText}没课",
                detail = term.nextClassText(from = maxOf(selectedDate.plusDays(1), nowDate), nowDate),
            ),
        )
    }

    private fun getWeekOffset(context: Context): Int {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_WEEK_OFFSET, 0)
            .coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)
    }

    private fun getSelectedDayOfWeek(context: Context, todayDow: Int): Int {
        val saved = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_DAY_OF_WEEK, todayDow)
        return saved.coerceIn(1, 7)
    }

    internal fun adjustSelectedDayOfWeek(context: Context, delta: Int) {
        dropStaleBrowseState(context)
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val todayDow = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId).dayOfWeek.value
        val currentDay = prefs.getInt(KEY_DAY_OF_WEEK, todayDow).coerceIn(1, 7)
        val currentOffset = prefs.getInt(KEY_WEEK_OFFSET, 0).coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)

        var nextDay = currentDay + delta
        var nextOffset = currentOffset

        while (nextDay < 1) {
            nextDay += 7
            nextOffset = (nextOffset - 1).coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)
        }
        while (nextDay > 7) {
            nextDay -= 7
            nextOffset = (nextOffset + 1).coerceIn(MIN_WEEK_OFFSET, MAX_WEEK_OFFSET)
        }

        prefs.edit()
            .putInt(KEY_DAY_OF_WEEK, nextDay)
            .putInt(KEY_WEEK_OFFSET, nextOffset)
            .apply()
    }

    private fun weekdayLabel(dayOfWeek: Int): String = WEEKDAY_CHARS_ZH.getOrElse(dayOfWeek - 1) { "?" }
}

/**
 * 两个尺寸的小组件除了尺寸和 provider 类，逻辑完全一样。
 * 渲染要读缓存目录、查 Room，不能占着接收广播的主线程：goAsync 之后放到 IO 线程做。
 */
abstract class ScheduleWidgetProviderBase(
    private val size: WidgetSize,
    private val self: Class<out AppWidgetProvider>,
) : AppWidgetProvider() {

    private fun updateAsync(context: Context, ids: () -> IntArray) {
        val app = context.applicationContext
        updateWidgetsAsync { ScheduleWidgetUpdater.updateSpecific(app, AppWidgetManager.getInstance(app), ids(), size) }
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateAsync(context) { appWidgetIds }
    }

    /** 拖大拖小、横竖屏切换后按新尺寸重排，列表项也跟着重取。 */
    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: android.os.Bundle) {
        val app = context.applicationContext
        updateWidgetLatest("schedule:$appWidgetId") {
            ScheduleWidgetUpdater.updateSpecific(app, AppWidgetManager.getInstance(app), intArrayOf(appWidgetId), size)
        }
    }

    override fun onDisabled(context: Context) {
        ScheduleWidgetUpdater.cancelScheduledRefresh(context, size)
    }

    override fun onReceive(context: Context, intent: Intent?) {
        super.onReceive(context, intent)
        if (ScheduleWidgetUpdater.handleAction(context, intent?.action)) return
        if (intent?.action == ScheduleWidgetUpdater.ACTION_REFRESH) {
            if (intent.getBooleanExtra(ScheduleWidgetUpdater.EXTRA_RESET_TO_TODAY, false)) {
                ScheduleWidgetUpdater.resetBrowseSelectionToToday(context)
            }
            updateAsync(context) {
                AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, self))
            }
        }
    }
}

class ScheduleWidget2x2Provider : ScheduleWidgetProviderBase(WidgetSize.SMALL, ScheduleWidget2x2Provider::class.java)

class ScheduleWidget4x2Provider : ScheduleWidgetProviderBase(WidgetSize.LARGE, ScheduleWidget4x2Provider::class.java)
