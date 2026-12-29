package com.xjtu.toolbox.widget

import android.content.Context
import com.xjtu.toolbox.R

internal val StackWidgetCard.label: Int
    get() = when (this) {
        StackWidgetCard.SCHEDULE -> R.string.stack_widget_schedule
        StackWidgetCard.BALANCE -> R.string.stack_widget_balance
        StackWidgetCard.TODO -> R.string.todo_widget_name
        StackWidgetCard.BUS -> R.string.stack_widget_bus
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
