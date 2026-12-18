package com.xjtu.toolbox.widget

import com.xjtu.toolbox.account.restoreIfNeeded

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.compose.ui.graphics.toArgb
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxItem
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.colorOf
import com.xjtu.toolbox.schedule.courseColorMap
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.CampusZoneId
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 待办桌面小组件：收纳页「待办」栏的前几条（行数按卡片高度算），快截止的在前。一行一条：左边一道色条，作业按科目取课表那门课的颜色，
 * 其余待办用分类色；科目名不上色，课程色可自选，浅色当字色看不清。右边是截止时间。
 *
 * 数据来自 [InboxStore]，每次收纳写入都重画，小组件自己不发请求。点击进收纳页。
 */
object TodoWidgetUpdater {
    private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

    /** 截止时间：今天、明天带钟点，更远只给日期；没有截止时间给空串。 */
    internal fun dueLabel(expiresAt: Long, now: Long, zone: ZoneId = CampusZoneId): String {
        if (expiresAt <= 0) return ""
        val at = Instant.ofEpochMilli(expiresAt).atZone(zone)
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return when (at.toLocalDate()) {
            today -> "今天 " + at.format(CLOCK)
            today.plusDays(1) -> "明天 " + at.format(CLOCK)
            else -> "${at.monthValue}/${at.dayOfMonth}"
        }
    }

    internal fun itemTitle(item: InboxItem): String =
        if (item.title == item.source && item.body.isNotBlank()) item.body else item.title

    internal fun nextChange(inbox: InboxData?, now: Long): Long? =
        inbox?.todos?.values?.flatten().orEmpty()
            .flatMap { listOf(it.expiresAt, it.availableAt) }
            .filter { it > now }
            .minOrNull()

    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        launchWidgetUpdate {
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, TodoWidgetProvider::class.java))
            if (ids.isNotEmpty()) update(app, manager, ids)
        }
        StackWidgetUpdater.requestUpdate(app)
    }

    /** 读缓存到提交整段加锁：改尺寸的重排和数据变化的重画交错时，先读到旧数据的那次不会后提交。 */
    @Synchronized
    fun update(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        val demo = com.xjtu.toolbox.dev.DemoOptions.isActive()
        if (!demo) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()

        val now = System.currentTimeMillis()
        val inbox = if (demo) null else InboxStore.load()
        val todos = if (inbox == null) emptyList() else InboxRules.todos(inbox, now)
        // 过零点「今天 / 明天」要换，到期的要消失、定时出现的要出来：约到最近的那个时刻再画一次（#1011）
        val nextChange = nextChange(inbox, now)
        WidgetRollover.schedule(
            context, TodoWidgetProvider::class.java, RequestCodes.TODO_WIDGET_ROLLOVER,
            minOf(WidgetRollover.nextMidnight(), nextChange?.plus(1_000) ?: Long.MAX_VALUE),
        )
        val launchIntent = MainActivity.internalLaunchIntent(context, AppRoute.Inbox.id)
        val pendingIntent = PendingIntent.getActivity(context, RequestCodes.TODO_WIDGET,launchIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

        // 小组件一律锁外发布（#1033）
        com.xjtu.toolbox.dev.DemoOptions.publishWidgetIfCurrent(generation, onStale = { requestUpdate(context) }) {
            for (id in appWidgetIds) {
                runCatching {
                    val views = WidgetScale.responsive(appWidgetManager, id) { w, h ->
                        val scale = WidgetScale.of(context, appWidgetManager, id, w, h)
                        buildContent(context, todos, now, w, h, scale, rowClicks = true).apply {
                            setOnClickPendingIntent(R.id.widget_todo_root, pendingIntent)
                        }
                    }
                    appWidgetManager.updateAppWidget(id, views)
                }.onFailure {
                    val fallback = RemoteViews(context.packageName, R.layout.widget_fallback)
                    fallback.setTextViewText(R.id.widget_fallback_text, todos.firstOrNull()?.title ?: context.getString(R.string.todo_widget_name))
                    fallback.setOnClickPendingIntent(R.id.widget_fallback_root, pendingIntent)
                    appWidgetManager.updateAppWidget(id, fallback)
                }
            }
        }
    }

    internal fun buildContent(
        context: Context, todos: List<InboxItem>, now: Long, w: Float, h: Float, scale: Float,
        rowClicks: Boolean = false,
    ): RemoteViews {
        val courseColors = courseColorMap(todos.mapNotNull { it.colorCourse })
        // 思源学堂作业和自建作业按课程上色，自建待办用自己挑的色，其余按分类
        fun accent(item: InboxItem) = item.colorCourse?.let { courseColors.colorOf(it).toArgb() }
            ?: item.colorArgb ?: InboxCategories.argb(item.category)

        val views = RemoteViews(context.packageName, R.layout.widget_todo)
        WidgetScale.apply(context, views, R.layout.widget_todo, scale)
        if (!rowClicks) {
            views.setViewLayoutMargin(R.id.widget_todo_count, RemoteViews.MARGIN_END, 48f, TypedValue.COMPLEX_UNIT_DIP)
        }
        views.setTextViewText(R.id.widget_todo_count, if (todos.isEmpty()) "" else "${todos.size} 项")
        val rowHeight = if (rowClicks) h else h - 8f * scale
        val rows = WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, w, rowHeight, scale)
        // 桌面在旧视图上 reapply，不清空的话新行接在旧行后面
        views.removeAllViews(R.id.widget_todo_list)
        todos.take(rows).forEachIndexed { i, item ->
            views.addView(R.id.widget_todo_list, row(context, item, i, now, accent(item), scale, rowClicks))
        }
        val empty = todos.isEmpty()
        views.setViewVisibility(R.id.widget_todo_list, if (empty) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_todo_empty, if (empty) View.VISIBLE else View.GONE)
        return views
    }

    private fun row(context: Context, item: InboxItem, index: Int, now: Long, accent: Int, scale: Float, clickable: Boolean): RemoteViews {
        val row = RemoteViews(context.packageName, R.layout.widget_todo_row)
        WidgetScale.apply(context, row, R.layout.widget_todo_row, scale)
        row.setColorBlock(R.id.widget_todo_accent, accent, cornerDp = 2f) // 不对共用的形状图着色，见 setColorBlock
        row.setTextViewText(R.id.widget_todo_source, item.source)
        // 学校不少待办的标题就是系统名，这时拿正文当标题
        row.setTextViewText(R.id.widget_todo_title, itemTitle(item))
        row.setTextViewText(R.id.widget_todo_due, dueLabel(item.expiresAt, now))
        // 点单条直接进它自己的页面，没有专属页面的回收纳箱
        if (clickable) row.setOnClickPendingIntent(
            R.id.widget_todo_row,
            PendingIntent.getActivity(
                context,
                RequestCodes.TODO_WIDGET_ROW + index,
                MainActivity.internalLaunchIntent(context, item.route ?: AppRoute.Inbox.id),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ),
        )
        return row
    }
}

class TodoWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action == WidgetRollover.ACTION_ROLLOVER) TodoWidgetUpdater.requestUpdate(context)
        else super.onReceive(context, intent)
    }

    override fun onDisabled(context: Context) {
        WidgetRollover.cancel(context, TodoWidgetProvider::class.java, RequestCodes.TODO_WIDGET_ROLLOVER)
    }

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgetsAsync { TodoWidgetUpdater.update(context, appWidgetManager, appWidgetIds) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        updateWidgetLatest("todo:$appWidgetId") { TodoWidgetUpdater.update(context, appWidgetManager, intArrayOf(appWidgetId)) }
    }
}
