package com.xjtu.toolbox.widget

import com.xjtu.toolbox.nav.AppRoute

enum class StackWidgetCard(val key: String, val route: AppRoute) {
    SCHEDULE("schedule", AppRoute.Schedule),
    BALANCE("balance", AppRoute.CampusCard),
    TODO("todo", AppRoute.Inbox),
    BUS("bus", AppRoute.CampusBus);

    companion object {
        /** 刚摆上去的样子。校车不是人人都坐，要的人自己在编辑页里加。 */
        val DEFAULT = listOf(SCHEDULE, BALANCE, TODO)

        fun fromKey(key: String?): StackWidgetCard? = entries.firstOrNull { it.key == key }

        fun decode(value: String?): List<StackWidgetCard> =
            value.orEmpty().split(',').mapNotNull(::fromKey).distinct().ifEmpty { DEFAULT }

        fun edit(cards: List<StackWidgetCard>, action: String, card: StackWidgetCard): List<StackWidgetCard> {
            val index = cards.indexOf(card)
            return when {
                action == "add" && index < 0 -> cards + card
                action == "remove" && index >= 0 && cards.size > 1 -> cards - card
                action == "up" && index > 0 -> cards.toMutableList().apply { add(index - 1, removeAt(index)) }
                action == "down" && index in 0 until cards.lastIndex -> cards.toMutableList().apply { add(index + 1, removeAt(index)) }
                else -> cards
            }
        }

        fun encode(cards: List<StackWidgetCard>): String = cards.joinToString(",") { it.key }
    }
}
