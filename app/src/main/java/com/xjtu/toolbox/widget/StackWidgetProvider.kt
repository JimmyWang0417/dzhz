package com.xjtu.toolbox.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.widget.RemoteViews
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.card.CampusCardCache
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.util.RequestCodes
import com.xjtu.toolbox.util.campusClockText
import com.xjtu.toolbox.util.minuteOfDayText
import java.time.Instant
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

class StackWidgetProvider : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == WidgetRollover.ACTION_ROLLOVER) {
            updateWidgetsAsync { StackWidgetUpdater.updateAll(context) }
        } else {
            super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, appWidgetIds: IntArray) {
        updateWidgetsAsync { StackWidgetUpdater.update(context, manager, appWidgetIds) }
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        updateWidgetLatest("stack:$id") { StackWidgetUpdater.update(context, manager, intArrayOf(id)) }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        StackWidgetPreferences(context).remove(appWidgetIds)
    }

    override fun onRestored(context: Context, oldWidgetIds: IntArray, newWidgetIds: IntArray) {
        StackWidgetPreferences(context).restore(oldWidgetIds, newWidgetIds)
    }

    override fun onDisabled(context: Context) {
        WidgetRollover.cancel(context, StackWidgetProvider::class.java, RequestCodes.STACK_WIDGET_ROLLOVER)
    }
}

internal object StackWidgetUpdater {
    const val OPEN_CARD = "com.xjtu.toolbox.widget.OPEN_STACK_CARD"
    const val EXTRA_CARD = "stack_card"

    private val refreshQueued = AtomicBoolean(false)

    fun requestUpdate(context: Context) {
        val app = context.applicationContext
        if (!refreshQueued.compareAndSet(false, true)) return
        launchWidgetUpdate {
            refreshQueued.set(false)
            updateAll(app)
        }
    }

    fun updateAll(context: Context) {
        val manager = AppWidgetManager.getInstance(context)
        update(context, manager, manager.getAppWidgetIds(provider(context)))
    }

    fun provider(context: Context) = ComponentName(context, StackWidgetProvider::class.java)

    /** 返回本次真正提交给 AppWidgetManager 的实例，供配置页确认保存。 */
    fun update(context: Context, manager: AppWidgetManager, ids: IntArray): Set<Int> {
        if (ids.isEmpty()) return emptySet()
        val installed = manager.getAppWidgetIds(provider(context))
        val active = ids.filter { it in installed }
        if (active.isEmpty()) return emptySet()
        val prefs = StackWidgetPreferences(context)
        val orders = installed.associateWith(prefs::cards)
        val needed = orders.values.flatten().toSet()
        val generation = DemoOptions.generation
        val demo = DemoOptions.isActive()
        if (!demo) AccountContext.restoreIfNeeded()
        val epoch = AccountContext.switchEpoch
        val now = System.currentTimeMillis()
        val nowAt = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), CampusZoneId)
        val schedule = if (StackWidgetCard.SCHEDULE in needed) {
            runCatching { ScheduleWidgetUpdater.loadTwoDayData(context) }.getOrNull()
        } else null
        val todoSnapshot = if (!demo && StackWidgetCard.TODO in needed) runCatching { InboxStore.load() }.getOrNull() else null
        val cards = needed.associateWith { card ->
            when (card) {
                StackWidgetCard.SCHEDULE -> scheduleCard(schedule)
                StackWidgetCard.BALANCE -> balance(context)
                StackWidgetCard.TODO -> {
                    val todos = todoSnapshot?.let { InboxRules.todos(it, now) }.orEmpty()
                    if (todos.isEmpty()) CardText("暂无待办", "打开收纳查看或添加待办")
                    else CardText(
                        TodoWidgetUpdater.itemTitle(todos.first()),
                        listOfNotNull(
                            TodoWidgetUpdater.dueLabel(todos.first().expiresAt, now).takeIf { it.isNotEmpty() },
                            (todos.size - 1).takeIf { it > 0 }?.let { "另有 ${it} 项待办" },
                        ).joinToString(" · "),
                    )
                }
            }
        }
        val isCurrent = { epoch == AccountContext.switchEpoch && generation == DemoOptions.generation }
        var published: Set<Int> = emptySet()
        DemoOptions.publishWidgetIfCurrent(generation, onStale = { requestUpdate(context) }) {
            published = publishInstances(active, isCurrent) { id ->
                manager.updateAppWidget(id, build(context, id, orders.getValue(id), cards))
            }
            if (isCurrent()) {
                val retryAt = (System.currentTimeMillis() + 60_000).takeIf { published.size < active.size }
                WidgetRollover.schedule(
                    context, StackWidgetProvider::class.java, RequestCodes.STACK_WIDGET_ROLLOVER,
                    nextRefreshAt(nowAt, schedule?.today.orEmpty(), TodoWidgetUpdater.nextChange(todoSnapshot, now), retryAt),
                )
            }
        }
        if (!isCurrent()) requestUpdate(context)
        return published
    }

    internal fun publishInstances(ids: List<Int>, isCurrent: () -> Boolean, publish: (Int) -> Unit): Set<Int> {
        val published = mutableSetOf<Int>()
        for (id in ids) {
            if (!isCurrent()) break
            try {
                publish(id)
                published.add(id)
            } catch (error: Exception) {
                Log.w("StackWidget", "小组件 $id 发布失败", error)
            }
        }
        return published
    }

    internal fun nextRefreshAt(
        now: LocalDateTime,
        courses: List<WidgetCourse>,
        nextTodoChange: Long?,
        retryAt: Long?,
    ): Long = minOf(
        ScheduleWidgetUpdater.nextRefreshAt(now, courses),
        nextTodoChange?.plus(1_000) ?: Long.MAX_VALUE,
        retryAt ?: Long.MAX_VALUE,
    )

    private fun scheduleCard(data: WidgetTwoDayData?): CardText {
        if (data == null) return CardText("还没有课表", "打开 App 同步日程")
        val upcoming = data.today.filterNot { it.done }
        val next = upcoming.firstOrNull() ?: data.today.lastOrNull()
            ?: return CardText(data.todayEmpty.title, data.todayEmpty.detail)
        val time = next.timeText.ifBlank { minuteOfDayText(next.startMinute) }
        return CardText(
            next.name,
            listOf(time, next.location, if (next.done) "已结束" else "")
                .filter { it.isNotBlank() }.joinToString(" · "),
        )
    }

    private fun balance(context: Context): CardText {
        val demo = DemoOptions.schedule
        val prefs = if (demo == null) runCatching { CampusCardCache.cardPrefs(context) }.getOrNull() else null
        val balance = demo?.student?.cardInfo?.balance?.toFloat() ?: prefs?.getFloat("card_balance_cache", -1f) ?: -1f
        if (balance < 0f) return CardText("余额未同步", "打开校园卡查看")
        val updated = prefs?.getLong("card_cache_time", 0L) ?: 0L
        return CardText("¥%.2f".format(balance), if (updated == 0L) "" else "更新于 ${campusClockText(updated)}")
    }

    internal fun build(
        context: Context,
        id: Int,
        order: List<StackWidgetCard>,
        cards: Map<StackWidgetCard, CardText>,
    ): RemoteViews {
        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        order.forEachIndexed { index, card ->
            val text = cards.getValue(card)
            val item = RemoteViews(context.packageName, R.layout.widget_stack_card).apply {
                setTextViewText(R.id.widget_stack_title, context.getString(card.label))
                setTextViewText(R.id.widget_stack_main, text.main)
                setTextViewText(R.id.widget_stack_detail, text.detail)
                setTextViewText(R.id.widget_stack_position, if (order.size > 1) "${index + 1} / ${order.size}" else "")
                setOnClickFillInIntent(R.id.widget_stack_card, Intent().putExtra(EXTRA_CARD, card.key))
            }
            items.addItem(card.ordinal.toLong(), item)
        }
        val open = PendingIntent.getActivity(
            context, RequestCodes.STACK_WIDGET_OPEN,
            MainActivity.internalLaunchIntent(context).setAction(OPEN_CARD),
            PendingIntent.FLAG_MUTABLE,
        )
        val config = PendingIntent.getActivity(
            context, RequestCodes.STACK_WIDGET_CONFIG,
            Intent(context, StackWidgetConfigActivity::class.java)
                .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                // PendingIntent 的身份不看 extras；用 data 区分每一张桌面小组件。
                .setData(Uri.fromParts("widget", id.toString(), null))
                .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return RemoteViews(context.packageName, R.layout.widget_stack).apply {
            setRemoteAdapter(R.id.widget_stack_pages, items.build())
            setEmptyView(R.id.widget_stack_pages, R.id.widget_stack_empty)
            setPendingIntentTemplate(R.id.widget_stack_pages, open)
            setOnClickPendingIntent(R.id.widget_stack_configure, config)
        }
    }

    internal data class CardText(val main: String, val detail: String)
}
