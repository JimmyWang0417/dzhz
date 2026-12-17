package com.xjtu.toolbox.widget

import com.xjtu.toolbox.card.todayCardFloat
import com.xjtu.toolbox.account.restoreIfNeeded

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.widget.RemoteViews
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.util.RequestCodes

object CampusCardWidgetUpdater {
    fun requestUpdate(context: Context, refreshSmartWidget: Boolean = true) {
        val app = context.applicationContext
        launchWidgetUpdate {
            val manager = AppWidgetManager.getInstance(app)
            val ids = manager.getAppWidgetIds(ComponentName(app, CampusCardWidgetProvider::class.java))
            if (ids.isNotEmpty()) update(app, manager, ids)
        }
        // 智能卡片里的余额也来自这份缓存
        if (refreshSmartWidget) SmartWidgetUpdater.requestUpdate(context)
        StackWidgetUpdater.requestUpdate(app)
    }

    fun update(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val generation = com.xjtu.toolbox.dev.DemoOptions.generation
        val demo = com.xjtu.toolbox.dev.DemoOptions.schedule
        if (demo == null) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        val prefs = if (demo != null) null else com.xjtu.toolbox.card.CampusCardCache.cardPrefs(context)
        val balance = demo?.student?.cardInfo?.balance?.toFloat() ?: prefs?.getFloat("card_balance_cache", -1f) ?: -1f
        val todaySpend = prefs?.todayCardFloat("card_today_spend_cache") ?: -1f
        val breakfast = prefs?.todayCardFloat("card_today_breakfast_cache") ?: -1f
        val lunch = prefs?.todayCardFloat("card_today_lunch_cache") ?: -1f
        val dinner = prefs?.todayCardFloat("card_today_dinner_cache") ?: -1f
        val cacheTime = prefs?.getLong("card_cache_time", 0L) ?: 0L

        val balanceText = formatMoney(balance)
        val todayText = formatMoney(todaySpend)
        val breakfastText = formatMealMoney(breakfast)
        val lunchText = formatMealMoney(lunch)
        val dinnerText = formatMealMoney(dinner)
        val updateTimeText = if (cacheTime == 0L) "--:--" else {
            com.xjtu.toolbox.util.campusClockText(cacheTime)
        }

        val launchIntent = MainActivity.internalLaunchIntent(context, AppRoute.CampusCard.id)
        val pendingIntent = PendingIntent.getActivity(
            context,
            RequestCodes.CAMPUS_CARD_WIDGET,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // 小组件一律锁外发布（#1033）
        com.xjtu.toolbox.dev.DemoOptions.publishWidgetIfCurrent(
            generation,
            onStale = { requestUpdate(context, refreshSmartWidget = false) },
        ) {
            for (id in appWidgetIds) {
                // 多尺寸合成的 RemoteViews 不能再改，每个尺寸都要填完整
                val views = WidgetScale.responsive(appWidgetManager, id) { w, h ->
                    RemoteViews(context.packageName, R.layout.widget_campus_card).apply {
                        WidgetScale.apply(context, this, R.layout.widget_campus_card, WidgetScale.of(context, appWidgetManager, id, w, h))
                        setTextViewText(R.id.widget_card_balance, balanceText)
                        setTextViewText(R.id.widget_card_today, todayText)
                        setTextViewText(R.id.widget_card_breakfast, breakfastText)
                        setTextViewText(R.id.widget_card_lunch, lunchText)
                        setTextViewText(R.id.widget_card_dinner, dinnerText)
                        setTextViewText(R.id.widget_card_update_time, updateTimeText)
                        setOnClickPendingIntent(R.id.widget_card_root, pendingIntent)
                    }
                }
                appWidgetManager.updateAppWidget(id, views)
            }
        }
    }

    private fun formatMoney(value: Float): String {
        return if (value < 0f) "--" else "¥%.2f".format(value)
    }

    private fun formatMealMoney(value: Float): String {
        if (value < 0f) return "--"
        return when {
            value >= 100f -> "%.0f".format(value)
            value >= 10f -> "%.1f".format(value)
            else -> "%.2f".format(value)
        }
    }
}

class CampusCardWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateWidgetsAsync { CampusCardWidgetUpdater.update(context, appWidgetManager, appWidgetIds) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle) {
        updateWidgetLatest("campus:$appWidgetId") { CampusCardWidgetUpdater.update(context, appWidgetManager, intArrayOf(appWidgetId)) }
    }
}
