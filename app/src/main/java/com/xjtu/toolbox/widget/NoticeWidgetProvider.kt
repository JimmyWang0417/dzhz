package com.xjtu.toolbox.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes
import java.time.LocalDate
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 教务通知桌面 Widget。
 *
 * 数据来源：[NoticeWidgetStore]。写入方：
 * - [com.xjtu.toolbox.notification.NotificationScreen] 打开通知页成功后
 * - [com.xjtu.toolbox.home.HomeStatsRefresher] 首页 4 小时一轮的教务处抓取
 * Widget 自己不发请求，只渲染缓存。
 *
 * 版式：标题行（名称 + 更新时间），下面最近几条通知一行一条，左边是发布日期（今天 / 昨天 / 9/28）；
 * 放几行按卡片高度算，整体按卡片大小放大（[WidgetScale]）。没有通知时显示一句说明，点击进通知页。
 */
object NoticeWidgetUpdater {
    internal fun publish(context: Context, entries: List<com.xjtu.toolbox.notification.NoticeCard.Entry>) {
        NoticeWidgetStore.write(context, entries)
        requestUpdate(context)
        // 智能卡片底部也报「新通知」
        SmartWidgetUpdater.requestUpdate(context, redrawOnly = true)
    }

    private fun dayLabel(day: Long?, today: LocalDate): String {
        val date = day?.let(LocalDate::ofEpochDay) ?: return ""
        return when (date) {
            today -> AppStrings.current.widgetNoticeToday
            today.minusDays(1) -> AppStrings.current.widgetNoticeYesterday
            else -> "${date.monthValue}/${date.dayOfMonth}"
        }
    }

    private fun rowIntent(context: Context, index: Int, route: String): PendingIntent = PendingIntent.getActivity(
        context,
        RequestCodes.NOTICE_WIDGET_ROW + index,
        MainActivity.internalLaunchIntent(context, route),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        launchWidgetUpdate {
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, NoticeWidgetProvider::class.java))
            if (ids.isNotEmpty()) update(app, manager, ids)
        }
    }

    /** 读缓存到提交整段加锁：改尺寸的重排和数据变化的重画交错时，先读到旧数据的那次不会后提交。 */
    @Synchronized
    fun update(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return

        val (entries, updatedAt) = NoticeWidgetStore.read(context)
        val timeText = if (updatedAt == 0L) "" else {
            AppStrings.current.widgetNoticeUpdated(com.xjtu.toolbox.util.campusClockText(updatedAt))
        }
        val today = LocalDate.now(com.xjtu.toolbox.util.CampusZoneId)
        // 「今天 / 昨天」按日期算，过零点要重画（#1011）
        WidgetRollover.schedule(context, NoticeWidgetProvider::class.java, RequestCodes.NOTICE_WIDGET_ROLLOVER, WidgetRollover.nextMidnight())
        // 只在显示时变短，缓存里是原标题；「下学期」这类说法按当天算
        val campusToday = com.xjtu.toolbox.util.todayOnCampus()
        val noSource = entries.isEmpty() && com.xjtu.toolbox.notification.NoticeWatchStore.sources().isEmpty()

        val launchIntent = MainActivity.internalLaunchIntent(context, AppRoute.Notification.id)
        val pendingIntent = PendingIntent.getActivity(
            context,
            RequestCodes.NOTICE_WIDGET,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        for (id in appWidgetIds) {
            runCatching {
                val views = WidgetScale.responsive(appWidgetManager, id) { w, h ->
                    val scale = WidgetScale.of(context, appWidgetManager, id, w, h)
                    val views = RemoteViews(context.packageName, R.layout.widget_notice)
                    WidgetScale.apply(context, views, R.layout.widget_notice, scale)
                    views.setTextViewText(R.id.widget_notice_update_time, timeText)
                    val rows = WidgetScale.rows(context, R.layout.widget_notice, R.id.widget_notice_list, w, h, scale)
                    // 桌面在旧视图上 reapply，不清空的话新行接在旧行后面
                    views.removeAllViews(R.id.widget_notice_list)
                    entries.take(rows).forEachIndexed { i, entry ->
                        val row = RemoteViews(context.packageName, R.layout.widget_notice_row)
                        WidgetScale.apply(context, row, R.layout.widget_notice_row, scale)
                        row.setTextViewText(R.id.widget_notice_date, dayLabel(entry.day, today))
                        row.setTextViewText(R.id.widget_notice_title, entry.shortLabel(campusToday))
                        // 点哪条进哪条的正文（#138），没有链接的行走整卡的通知列表
                        entry.link?.let { row.setOnClickPendingIntent(R.id.widget_notice_row, rowIntent(context, i, AppRoute.Browser(it).id)) }
                        views.addView(R.id.widget_notice_list, row)
                    }
                    val empty = entries.isEmpty()
                    views.setViewVisibility(R.id.widget_notice_list, if (empty) View.GONE else View.VISIBLE)
                    views.setViewVisibility(R.id.widget_notice_empty, if (empty) View.VISIBLE else View.GONE)
                    if (empty) {
                        views.setTextViewText(R.id.widget_notice_empty_title, if (noSource) AppStrings.current.widgetNoticeNoSourceTitle else AppStrings.current.widgetNoticeEmptyTitle)
                        views.setTextViewText(R.id.widget_notice_empty_detail, if (noSource) AppStrings.current.widgetNoticeNoSourceDetail else AppStrings.current.widgetNoticeEmptyDetail)
                    }
                    views.setOnClickPendingIntent(R.id.widget_notice_root, pendingIntent)
                    views
                }
                appWidgetManager.updateAppWidget(id, views)
            }.onFailure {
                val fallback = RemoteViews(context.packageName, R.layout.widget_fallback)
                fallback.setTextViewText(R.id.widget_fallback_text, entries.firstOrNull()?.shortLabel(campusToday) ?: context.getString(R.string.notice_widget_name))
                fallback.setOnClickPendingIntent(R.id.widget_fallback_root, pendingIntent)
                appWidgetManager.updateAppWidget(id, fallback)
            }
        }
    }
}

class NoticeWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: android.content.Intent) {
        if (intent.action == WidgetRollover.ACTION_ROLLOVER) NoticeWidgetUpdater.requestUpdate(context)
        else super.onReceive(context, intent)
    }

    override fun onDisabled(context: Context) {
        WidgetRollover.cancel(context, NoticeWidgetProvider::class.java, RequestCodes.NOTICE_WIDGET_ROLLOVER)
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        updateWidgetsAsync { NoticeWidgetUpdater.update(context, appWidgetManager, appWidgetIds) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        updateWidgetLatest("notice:$appWidgetId") { NoticeWidgetUpdater.update(context, appWidgetManager, intArrayOf(appWidgetId)) }
    }
}
