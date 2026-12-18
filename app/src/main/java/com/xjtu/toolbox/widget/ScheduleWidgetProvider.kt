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
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.SystemCalendarEvent
import com.xjtu.toolbox.schedule.SystemCalendarRules
import com.xjtu.toolbox.schedule.toCustomCourse
import com.xjtu.toolbox.schedule.withoutSaved
import com.xjtu.toolbox.calendar.SystemCalendar
import com.xjtu.toolbox.data.AppDatabase
import com.xjtu.toolbox.data.DataCache
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.schedule.courseColorMap
import androidx.compose.ui.graphics.toArgb
import java.time.LocalDate
import java.time.LocalDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.widget.ScheduleCards.TermSchedule
import com.xjtu.toolbox.util.minuteOfDayText

enum class WidgetSize { SMALL, LARGE }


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
    internal const val EXAM_PLACE_HIDDEN = ScheduleCards.EXAM_PLACE_HIDDEN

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
    private const val MIN_WEEK_OFFSET = ScheduleCards.MIN_WEEK_OFFSET
    private const val MAX_WEEK_OFFSET = ScheduleCards.MAX_WEEK_OFFSET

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
        val refreshAt = nextRefreshAt(now, term?.coursesOn(now.toLocalDate().toKx()).orEmpty())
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

    private fun twoDayData(today: LocalDate, term: TermSchedule?) =
        ScheduleCards.twoDayData(today.toKx(), term)

    private const val LOOKAHEAD_DAYS = ScheduleCards.LOOKAHEAD_DAYS
    internal const val EXAM_WIDGET_COLOR = ScheduleCards.EXAM_WIDGET_COLOR

    internal fun examsToWidgetCourses(
        exams: List<ExamItem>, date: LocalDate, now: LocalDateTime, showPlace: Boolean = false,
    ) = ScheduleCards.examsToWidgetCourses(exams, date.toKx(), now.toKx(), showPlace)

    internal fun calendarToWidgetCourses(
        events: List<SystemCalendarEvent>, date: LocalDate, now: LocalDateTime,
    ) = ScheduleCards.calendarToWidgetCourses(events, date.toKx(), now.toKx())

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

    internal fun mergeDayItems(courses: List<WidgetCourse>, exams: List<WidgetCourse>) =
        ScheduleCards.mergeDayItems(courses, exams)

    private fun colorsFor(courses: List<CourseItem>, demo: Boolean = false): (String) -> Int {
        val colors = courseColorMap(com.xjtu.toolbox.schedule.termCourseColorNames(courses), useSavedColors = !demo)
        return { colors.colorOf(it).toArgb() }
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
            LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId).toKx(), colorsFor(agenda.courses),
            agenda.courses, agenda.start, widgetHolidays(context).mapKeys { it.key.toKx() }, exams, totalWeeks = agenda.totalWeeks,
            showExamPlace = showExamPlace(context),
            calendar = widgetCalendar(
                context, termCode, startDate, LocalDate.now(com.xjtu.toolbox.util.CampusZoneId), LOOKAHEAD_DAYS.toInt() + 3,
            ),
        )
    }

    private fun loadDemoTerm(): TermSchedule? =
        com.xjtu.toolbox.dev.DemoOptions.schedule?.currentSchedule()?.let {
            TermSchedule(LocalDateTime.now(com.xjtu.toolbox.util.CampusZoneId).toKx(), colorsFor(it.courses, true),
                it.courses, it.start, emptyMap(), it.exams, showExamPlace = true, demoWeeks = it.weeks)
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
        val courses = term?.coursesOn(today.toKx(), includeExams = false).orEmpty()
        // 「下一节」只在今天没事时用得上
        val next = if (courses.any { !it.done }) null else term?.nextClass(from = today.plusDays(1).toKx(), today.toKx())?.let { (day, course) ->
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
    internal fun nextRefreshAt(now: LocalDateTime, courses: List<WidgetCourse>): Long =
        ScheduleCards.nextRefreshAt(now.toKx(), courses)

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

        val agenda = if (demo == null) loaded.value?.takeIf { it.synced } else null
        val term = demo ?: agenda?.let {
            TermSchedule(
                nowAt.toKx(), colorsFor(it.courses), it.courses, it.start,
                widgetHolidays(context).mapKeys { entry -> entry.key.toKx() },
                ScheduleCache.readExams(DataCache(context), it.termCode).orEmpty(),
                showExamPlace = showExamPlace(context), totalWeeks = it.totalWeeks,
            )
        }
        return ScheduleCards.selectedDay(term, nowAt.toKx(), getWeekOffset(context),
            getSelectedDayOfWeek(context, todayDow)) { from, days ->
            if (agenda == null) emptyList()
            else widgetCalendar(context, agenda.termCode, agenda.start?.toJavaTime(), from.toJavaTime(), days)
        }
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

        val (nextDay, nextOffset) = ScheduleCards.shift(currentDay, currentOffset, delta)

        prefs.edit()
            .putInt(KEY_DAY_OF_WEEK, nextDay)
            .putInt(KEY_WEEK_OFFSET, nextOffset)
            .apply()
    }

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
