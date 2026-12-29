package com.xjtu.toolbox.widget

import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.text.SpannableString
import android.text.style.StrikethroughSpan
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.xjtu.toolbox.R
import com.xjtu.toolbox.util.minuteOfDayText
import com.xjtu.toolbox.app.l10n.AppStrings

class ScheduleWidgetRemoteViewsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory {
        val size = intent.getStringExtra("widget_size")
            ?.let { runCatching { WidgetSize.valueOf(it) }.getOrNull() }
            ?: WidgetSize.SMALL
        // 4x2 有今天、明天两栏，各挂一个适配器，靠这个 extra 区分。
        val dayOffset = intent.getIntExtra(ScheduleWidgetUpdater.EXTRA_DAY_OFFSET, 0)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        return ScheduleWidgetCourseFactory(applicationContext, size, dayOffset, widgetId)
    }
}

private class ScheduleWidgetCourseFactory(
    private val context: Context,
    private val widgetSize: WidgetSize,
    /** 0=今天，1=明天。仅 [WidgetSize.LARGE] 使用；2x2 的"哪一天"由翻页状态决定。 */
    private val dayOffset: Int = 0,
    private val widgetId: Int,
) : RemoteViewsService.RemoteViewsFactory {

    /** 和卡片头部同一个比例（[WidgetScale.smallest]），每次刷新数据时重算。 */
    @Volatile private var scale = 1f

    private data class Rows(val generation: Long, val courses: List<WidgetCourse>)
    @Volatile private var rows = Rows(-1, emptyList())
    private fun courses() = rows.let { if (it.generation == com.xjtu.toolbox.dev.DemoOptions.generation) it.courses else emptyList() }

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        // 一屏放 3 条，多的上下滑；刷新时滚到第一节没上完的课（见 ScheduleWidgetUpdater.scrollToUpcoming）。
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        // 读失败（存储迁移中、日历权限刚变）只让这一轮列表为空，不带崩 binder 线程
        val courses = runCatching {
            when (widgetSize) {
                // 2x2 跟随翻页状态，显示"用户正在看的那天"。
                WidgetSize.SMALL -> ScheduleWidgetUpdater.loadScheduleData(context).courses
                // 4x2 是今天 / 明天两栏。
                WidgetSize.LARGE -> ScheduleWidgetUpdater.loadTwoDayData(context)
                    .let { if (dayOffset == 0) it.today else it.tomorrow }
            }
        }.getOrDefault(emptyList())
        scale = WidgetScale.smallest(context, AppWidgetManager.getInstance(context), widgetId)
        // 不拿 DemoOptions 的锁：这里可能正被持锁的 updateAppWidget 同步等着（#1033）。rows 带着代数，读的时候再核对
        if (generation == com.xjtu.toolbox.dev.DemoOptions.generation) rows = Rows(generation, courses)
    }

    override fun onDestroy() {
        rows = Rows(-1, emptyList())
    }

    override fun getCount(): Int = courses().size

    override fun getViewAt(position: Int): RemoteViews? {
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        val course = courses().getOrNull(position) ?: return null
        val views = buildScheduleWidgetRow(context, course, widgetSize, scale)
        views.setOnClickFillInIntent(R.id.widget_course_item_root, Intent())
        return views.takeIf { generation == com.xjtu.toolbox.dev.DemoOptions.generation }
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    /**
     * 不声明稳定身份：这里的条目身份就是行号，可同一行今天是英语、明天是体育，上课前后状态也不同。
     * 声明了稳定，桌面就可能按「还是那一条」复用旧视图、不重画颜色（#966）。一屏几行，重画没有负担。
     */
    override fun hasStableIds(): Boolean = false
}


internal fun buildScheduleWidgetRow(
    context: Context,
    course: WidgetCourse,
    widgetSize: WidgetSize,
    scale: Float,
): RemoteViews {
    val itemLayout = when (widgetSize) {
        WidgetSize.SMALL -> R.layout.widget_schedule_course_item
        WidgetSize.LARGE -> R.layout.widget_schedule_course_accent_item
    }
    val views = RemoteViews(context.packageName, itemLayout)
    WidgetScale.apply(context, views, itemLayout, scale)
    val timeRange = course.timeText.ifBlank {
        "${minuteOfDayText(course.startMinute)}-${minuteOfDayText(course.endMinute)}"
    }
    val displayName = if (course.isExam) AppStrings.current.widgetScheduleExamPrefix(course.name) else course.name
    val place = course.location.ifBlank {
        if (course.isExam) AppStrings.current.widgetScheduleRoomTbd else if (course.isCalendar) AppStrings.current.widgetScheduleCalendar else AppStrings.current.widgetScheduleLocationTbd
    }
    // 2x2 着整块浅底，4x2 着左侧色条
    val colorTarget = when (widgetSize) {
        WidgetSize.SMALL -> R.id.widget_course_tone
        WidgetSize.LARGE -> R.id.widget_course_accent
    }
    // 上完的课：灰色、课名删除线。条目视图会被复用，没上完的也要把颜色设回去。
    fun title(text: String): CharSequence =
        if (!course.done) text
        else SpannableString(text).apply { setSpan(StrikethroughSpan(), 0, length, 0) }
    // 每行自己的纯色背景（见 setColorBlock）：2x2 是课程色的浅底，4x2 是课程色条；上完的课都是灰的
    val tone = if (course.done) context.getColor(R.color.widget_course_done) else course.color
    when (widgetSize) {
        WidgetSize.SMALL -> views.setColorBlock(colorTarget, tone.withAlpha(COURSE_TONE_ALPHA), cornerDp = 16f)
        WidgetSize.LARGE -> views.setColorBlock(colorTarget, tone, cornerDp = 2f)
    }
    views.setColorStateList(
        R.id.widget_course_desc, "setTextColor",
        if (course.done) R.color.widget_on_surface_secondary else R.color.widget_on_surface,
    )
    when (widgetSize) {
        // 2x2：一行放得下「课名 · 地点」，时间单独一行。
        WidgetSize.SMALL -> {
            views.setTextViewText(R.id.widget_course_desc, title("$displayName · $place"))
            views.setTextViewText(R.id.widget_course_time, timeRange)
        }
        // 4x2：每栏只有半个部件宽，课名独占一行，时间和地点合并到第二行。
        WidgetSize.LARGE -> {
            views.setTextViewText(R.id.widget_course_desc, title(displayName))
            views.setTextViewText(R.id.widget_course_time, "$timeRange $place")
        }
    }
    return views
}
