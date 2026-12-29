package com.xjtu.toolbox.widget

import android.content.Context
import android.util.Log
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import com.xjtu.toolbox.R
import com.xjtu.toolbox.bus.BusCardStore
import com.xjtu.toolbox.bus.BusRules
import com.xjtu.toolbox.bus.BusRun
import com.xjtu.toolbox.bus.appBusApi
import com.xjtu.toolbox.demo.DemoBusSource
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.util.todayOnCampus
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** 可翻页卡片里的校车那张：接下来几班。时刻表一天查一次，画卡片时不等网络。 */
internal object BusCardPage {
    private const val RETRY_MS = 30 * 60_000L

    /** 查的时候进程可能被系统收走，过这么久还没查到就再画一次、再查一次。 */
    private const val RECHECK_MS = 5 * 60_000L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val fetching = AtomicBoolean(false)
    @Volatile private var failedAt = 0L

    /** [upcoming] 是还没发车的，null = 今天的还没查到。 */
    data class Content(val upcoming: List<BusRun>?, val label: String) {
        /** 最近一班开走后重画；还没查到的到时再查。 */
        fun nextChange(now: LocalDateTime): Long? {
            if (upcoming == null) return maxOf(failedAt + RETRY_MS, System.currentTimeMillis() + RECHECK_MS)
            val time = upcoming.firstOrNull()?.let { runCatching { LocalTime.parse(it.time) }.getOrNull() } ?: return null
            return now.toLocalDate().atTime(time).plusMinutes(1).atZone(CampusZoneId).toInstant().toEpochMilli()
        }
    }

    fun load(context: Context, now: LocalDateTime, demo: Boolean): Content {
        val today = todayOnCampus()
        val filter = BusCardStore.filter
        val runs = if (demo) runBlocking { DemoBusSource.runs(today) } else BusCardStore.runs(today)
        if (runs == null) fetch(context.applicationContext)
        val hhmm = "%02d:%02d".format(java.util.Locale.ROOT, now.hour, now.minute)
        return Content(
            runs?.let { all -> (if (demo) all else filter.pick(all)).filterNot { BusRules.hasDeparted(it, hhmm) }.sortedBy { it.time } },
            if (demo) "" else filter.label,
        )
    }

    private fun fetch(app: Context) {
        if (System.currentTimeMillis() - failedAt < RETRY_MS || !fetching.compareAndSet(false, true)) return
        scope.launch {
            try {
                val day = todayOnCampus()
                BusCardStore.save(day, withTimeout(20_000) { appBusApi.runs(day) })
                failedAt = 0L
                StackWidgetUpdater.requestUpdate(app)
            } catch (e: Exception) {
                failedAt = System.currentTimeMillis()
                Log.w("BusCard", "校车时刻表没查到", e) // l10n-ignore
            } finally {
                fetching.set(false)
            }
        }
    }

    /** 和待办那张用同一套版式：时间、起终点、线路。 */
    fun build(context: Context, content: Content, w: Float, h: Float, scale: Float): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_todo)
        WidgetScale.apply(context, views, R.layout.widget_todo, scale)
        views.setTextViewText(R.id.widget_todo_heading, context.getString(R.string.stack_widget_bus))
        views.setViewLayoutMargin(R.id.widget_todo_count, RemoteViews.MARGIN_END, 48f, TypedValue.COMPLEX_UNIT_DIP)
        views.setTextViewText(R.id.widget_todo_count, content.label)
        views.removeAllViews(R.id.widget_todo_list)
        val runs = content.upcoming.orEmpty()
        val rows = WidgetScale.rows(context, R.layout.widget_todo, R.id.widget_todo_list, w, h - 8f * scale, scale)
        runs.take(rows).forEach { run ->
            views.addView(R.id.widget_todo_list, RemoteViews(context.packageName, R.layout.widget_todo_row).apply {
                WidgetScale.apply(context, this, R.layout.widget_todo_row, scale)
                setColorBlock(R.id.widget_todo_accent, context.getColor(R.color.widget_accent), cornerDp = 2f)
                setTextViewText(R.id.widget_todo_source, run.time)
                setTextViewText(R.id.widget_todo_title, "${run.from} → ${run.to}")
                setTextViewText(R.id.widget_todo_due, BusRules.shortLineName(run.lineName))
            })
        }
        views.setTextViewText(
            R.id.widget_todo_empty_title,
            context.getString(
                when {
                    content.upcoming == null -> R.string.stack_widget_bus_loading
                    content.label.isEmpty() -> R.string.stack_widget_bus_none
                    else -> R.string.stack_widget_bus_none_filtered
                },
            ),
        )
        views.setViewVisibility(R.id.widget_todo_empty_detail, View.GONE)
        views.setViewVisibility(R.id.widget_todo_list, if (runs.isEmpty()) View.GONE else View.VISIBLE)
        views.setViewVisibility(R.id.widget_todo_empty, if (runs.isEmpty()) View.VISIBLE else View.GONE)
        return views
    }
}
