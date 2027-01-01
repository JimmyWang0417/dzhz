package com.xjtu.toolbox.widget

import com.xjtu.toolbox.card.todayCardFloat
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
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.ui.PrivateThings
import com.xjtu.toolbox.ui.l10n.CommonStrings
import com.xjtu.toolbox.util.RequestCodes
import kotlin.math.roundToInt
import com.xjtu.toolbox.app.l10n.AppStrings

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
        val content = buildContent(context, loadContent(context))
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
                    RemoteViews(content).apply {
                        WidgetScale.apply(context, this, R.layout.widget_campus_card, WidgetScale.of(context, appWidgetManager, id, w, h))
                        setOnClickPendingIntent(R.id.widget_card_root, pendingIntent)
                    }
                }
                appWidgetManager.updateAppWidget(id, views)
            }
        }
    }

    internal data class Content(
        val balance: Float,
        val todaySpend: Float = -1f,
        val breakfast: Float = -1f,
        val lunch: Float = -1f,
        val dinner: Float = -1f,
        val cacheTime: Long = 0L,
        /** 「隐藏余额和成绩」开着，金额都不显示。 */
        val hidden: Boolean = false,
    )

    internal fun loadContent(context: Context): Content {
        val demo = com.xjtu.toolbox.dev.DemoOptions.schedule
        if (demo == null) com.xjtu.toolbox.account.AccountContext.restoreIfNeeded()
        val prefs = if (demo != null) null else com.xjtu.toolbox.card.CampusCardCache.cardPrefs(context)
        val balance = demo?.student?.cardInfo?.balance?.toFloat() ?: prefs?.getFloat("card_balance_cache", -1f) ?: -1f
        val todaySpend = prefs?.todayCardFloat("card_today_spend_cache") ?: -1f
        val breakfast = prefs?.todayCardFloat("card_today_breakfast_cache") ?: -1f
        val lunch = prefs?.todayCardFloat("card_today_lunch_cache") ?: -1f
        val dinner = prefs?.todayCardFloat("card_today_dinner_cache") ?: -1f
        val cacheTime = prefs?.getLong("card_cache_time", 0L) ?: 0L

        return Content(balance, todaySpend, breakfast, lunch, dinner, cacheTime, PrivateThings.hidesAmounts)
    }

    internal fun buildContent(context: Context, data: Content) =
        RemoteViews(context.packageName, R.layout.widget_campus_card).apply {
            setAmountText(R.id.widget_card_balance, formatMoney(data.balance, data.hidden))
            setAmountText(R.id.widget_card_today, formatMoney(data.todaySpend, data.hidden))
            setAmountText(R.id.widget_card_breakfast, formatMealMoney(data.breakfast, data.hidden))
            setAmountText(R.id.widget_card_lunch, formatMealMoney(data.lunch, data.hidden))
            setAmountText(R.id.widget_card_dinner, formatMealMoney(data.dinner, data.hidden))
            setTextViewText(
                R.id.widget_card_update_time,
                if (data.cacheTime == 0L) "--:--" else com.xjtu.toolbox.util.campusClockText(data.cacheTime),
            )
        }

    internal fun buildStackPage(context: Context, data: Content, height: Float, scale: Float): RemoteViews =
        buildContent(context, data).apply {
            WidgetScale.apply(context, this, R.layout.widget_campus_card, scale)
            val density = context.resources.displayMetrics.density
            val horizontal = (10 * scale * density).roundToInt()
            val vertical = (3 * scale * density).roundToInt()
            setViewPadding(R.id.widget_card_root, horizontal, vertical, horizontal, vertical)
            val compactMargins = listOf(
                R.id.widget_card_balance, R.id.widget_card_today_label,
                R.id.widget_card_meals, R.id.widget_card_meals_evening,
            )
            for (id in compactMargins) {
                setViewLayoutMargin(id, RemoteViews.MARGIN_TOP, 0f, TypedValue.COMPLEX_UNIT_DIP)
            }
            setTextViewTextSize(R.id.widget_card_balance, TypedValue.COMPLEX_UNIT_SP, 19f * scale)
            setTextViewTextSize(R.id.widget_card_today, TypedValue.COMPLEX_UNIT_SP, 13f * scale)
            if (height / scale < 115f) {
                val spending = listOf(
                    formatMoney(data.todaySpend, data.hidden),
                    AppStrings.current.widgetMealBreakfast(formatMealMoney(data.breakfast, data.hidden)),
                    AppStrings.current.widgetMealLunch(formatMealMoney(data.lunch, data.hidden)),
                    AppStrings.current.widgetMealDinner(formatMealMoney(data.dinner, data.hidden)),
                )
                setAmountText(R.id.widget_card_today, spending.joinToString(" · "))
                setTextViewTextSize(R.id.widget_card_today, TypedValue.COMPLEX_UNIT_SP, 11f * scale)
                setViewVisibility(R.id.widget_card_meals, View.GONE)
            }
        }

    private fun localized(value: Float, digits: Int) = "%.${digits}f".format(value)
    internal fun formatMoney(value: Float, hidden: Boolean) = BalanceCard.money(value, ::localized, hidden)
    private fun formatMealMoney(value: Float, hidden: Boolean) = BalanceCard.meal(value, ::localized, hidden)
}

/**
 * 写可能带金额的文字，读屏把遮住的金额念成「已隐藏」，其余照念。
 * 没遮也要写说明：桌面在旧视图上重画，不写会留着上一次的「已隐藏」。
 */
internal fun RemoteViews.setAmountText(id: Int, text: String) {
    setTextViewText(id, text)
    setContentDescription(id, text.replace(BalanceCard.HIDDEN, CommonStrings.current.amountHidden))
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
