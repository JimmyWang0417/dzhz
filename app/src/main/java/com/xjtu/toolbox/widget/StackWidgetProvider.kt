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
import android.util.TypedValue
import android.widget.RemoteViews
import com.xjtu.toolbox.MainActivity
import com.xjtu.toolbox.R
import com.xjtu.toolbox.account.AccountContext
import com.xjtu.toolbox.account.restoreIfNeeded
import com.xjtu.toolbox.dev.DemoOptions
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.util.CampusZoneId
import com.xjtu.toolbox.util.RequestCodes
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

    /** 桌面上有没有哪张小组件放了 [card]。 */
    fun shows(context: Context, card: StackWidgetCard): Boolean {
        val prefs = StackWidgetPreferences(context)
        return runCatching { AppWidgetManager.getInstance(context).getAppWidgetIds(provider(context)).any { card in prefs.cards(it) } }.getOrDefault(false)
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
        val todos = todoSnapshot?.let { InboxRules.todos(it, now) }.orEmpty()
        val balance = if (StackWidgetCard.BALANCE in needed) {
            runCatching { CampusCardWidgetUpdater.loadContent(context) }
                .getOrDefault(CampusCardWidgetUpdater.Content(balance = -1f))
        } else null
        val bus = if (StackWidgetCard.BUS in needed) runCatching { BusCardPage.load(context, nowAt, demo) }.getOrNull() else null
        val isCurrent = { epoch == AccountContext.switchEpoch && generation == DemoOptions.generation }
        var published: Set<Int> = emptySet()
        DemoOptions.publishWidgetIfCurrent(generation, onStale = { requestUpdate(context) }) {
            published = publishInstances(active, isCurrent) { id ->
                val order = orders.getValue(id)
                val sizes = WidgetScale.sizes(manager, id)
                val width = sizes.minOfOrNull { it.width } ?: 250f
                val height = sizes.minOfOrNull { it.height } ?: 110f
                val scale = WidgetScale.of(context, manager, id, width, height)
                // Android StackView reserves roughly a tenth for its stacked cards.
                val cards = order.associateWith { card ->
                    when (card) {
                        StackWidgetCard.SCHEDULE -> ScheduleWidgetUpdater.buildStackPage(
                            context, schedule ?: ScheduleWidgetUpdater.emptyTwoDayData(nowAt.toLocalDate()),
                            width * 0.9f, height * 0.9f, scale,
                        )
                        StackWidgetCard.BALANCE -> CampusCardWidgetUpdater.buildStackPage(
                            context, checkNotNull(balance), height * 0.9f, scale,
                        )
                        StackWidgetCard.TODO -> TodoWidgetUpdater.buildContent(
                            context, todos, now, width * 0.9f, height * 0.9f, scale,
                        )
                        StackWidgetCard.BUS -> BusCardPage.build(context, bus ?: BusCardPage.Content(null, ""), width * 0.9f, height * 0.9f, scale)
                    }
                }
                val views = WidgetScale.responsive(manager, id) { w, h ->
                    build(context, id, order, cards, w.takeIf { it > 0 } ?: 340f, h.takeIf { it > 0 } ?: 150f)
                }
                manager.updateAppWidget(id, views)
            }
            if (isCurrent()) {
                val retryAt = (System.currentTimeMillis() + 60_000).takeIf { published.size < active.size }
                WidgetRollover.schedule(
                    context, StackWidgetProvider::class.java, RequestCodes.STACK_WIDGET_ROLLOVER,
                    nextRefreshAt(nowAt, schedule?.today.orEmpty(), TodoWidgetUpdater.nextChange(todoSnapshot, now), listOfNotNull(retryAt, bus?.nextChange(nowAt)).minOrNull()),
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
                Log.w("StackWidget", "小组件 $id 发布失败", error) // l10n-ignore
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

    internal fun build(
        context: Context,
        id: Int,
        order: List<StackWidgetCard>,
        cards: Map<StackWidgetCard, RemoteViews>,
        width: Float = 340f,
        height: Float = 150f,
    ): RemoteViews {
        val items = RemoteViews.RemoteCollectionItems.Builder().setHasStableIds(true).setViewTypeCount(1)
        order.forEach { card ->
            val item = RemoteViews(context.packageName, R.layout.widget_stack_card).apply {
                removeAllViews(R.id.widget_stack_content)
                addView(R.id.widget_stack_content, cards.getValue(card))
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
            // StackView shifts backing pages right and up. Cover those strips without handling touch.
            setViewLayoutWidth(R.id.widget_stack_cover_right, width * 0.1f + 6f, TypedValue.COMPLEX_UNIT_DIP)
            setViewLayoutHeight(R.id.widget_stack_cover_top, height * 0.1f + 4f, TypedValue.COMPLEX_UNIT_DIP)
            setRemoteAdapter(R.id.widget_stack_pages, items.build())
            setEmptyView(R.id.widget_stack_pages, R.id.widget_stack_empty)
            setPendingIntentTemplate(R.id.widget_stack_pages, open)
            setOnClickPendingIntent(R.id.widget_stack_configure, config)
        }
    }
}
