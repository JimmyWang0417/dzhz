package com.xjtu.toolbox.widget

import android.content.Context
import com.xjtu.toolbox.R
import com.xjtu.toolbox.nav.AppRoute

internal enum class StackWidgetCard(val key: String, val label: Int, val route: AppRoute) {
    SCHEDULE("schedule", R.string.stack_widget_schedule, AppRoute.Schedule),
    BALANCE("balance", R.string.stack_widget_balance, AppRoute.CampusCard),
    TODO("todo", R.string.todo_widget_name, AppRoute.Inbox);

    companion object {
        fun fromKey(key: String?): StackWidgetCard? = entries.firstOrNull { it.key == key }

        fun decode(value: String?): List<StackWidgetCard> =
            value.orEmpty().split(',').mapNotNull(::fromKey).distinct().ifEmpty { entries }

        fun encode(cards: List<StackWidgetCard>): String = cards.joinToString(",") { it.key }
    }
}

internal class StackWidgetPreferences(context: Context) {
    private val prefs = context.getSharedPreferences("stack_widget", Context.MODE_PRIVATE)

    fun cards(id: Int): List<StackWidgetCard> = StackWidgetCard.decode(prefs.getString(id.toString(), null))

    fun save(id: Int, cards: List<StackWidgetCard>) {
        prefs.edit().putString(id.toString(), StackWidgetCard.encode(cards)).apply()
    }

    fun remove(ids: IntArray) {
        val edit = prefs.edit()
        ids.forEach { edit.remove(it.toString()) }
        edit.apply()
    }

    fun restore(oldIds: IntArray, newIds: IntArray) {
        val saved = oldIds.map { prefs.getString(it.toString(), null) }
        val edit = prefs.edit()
        oldIds.forEach { edit.remove(it.toString()) }
        newIds.zip(saved).forEach { (id, order) -> edit.putString(id.toString(), order) }
        edit.apply()
    }
}
