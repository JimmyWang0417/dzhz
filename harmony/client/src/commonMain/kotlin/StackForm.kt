package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.platform.keyValueStore
import com.xjtu.toolbox.platform.withFreshSnapshot
import com.xjtu.toolbox.widget.StackWidgetCard
import kotlinx.serialization.json.*

// Only presentation choices survive. No card contents, account ID or target URL in form settings.
internal fun stackForm(command: String, snapshot: (String) -> JsonObject): JsonObject {
    // The ArkTS stack can only render cards with a registered local snapshot.
    val templates = mapOf(
        StackWidgetCard.SCHEDULE to "TwoDayCard",
        StackWidgetCard.TODO to "TodoCard",
        StackWidgetCard.BALANCE to "BalanceCard",
    )
    fun decode(value: String?) = StackWidgetCard.decode(value).filter { it in templates }.ifEmpty { StackWidgetCard.DEFAULT }
    val parts = command.split(':')
    val id = parts[1]
    require(id.matches(Regex("[0-9]{1,24}")))
    val action = parts.getOrNull(2).orEmpty()
    val prefs = keyValueStore("launcher_stack")
    val state = prefs.withFreshSnapshot {
        if (action == "removeForm") {
            prefs.remove(id)
            return@withFreshSnapshot null
        }
        val old = prefs.getString(id).orEmpty().split('|')
        var cards = decode(old[0])
        var page = old.getOrNull(1)?.toIntOrNull()?.takeIf { it in cards.indices } ?: 0
        var draft = old.getOrNull(2)?.let(::decode)
        when (action) {
            "next" -> page = (page + 1) % cards.size
            "prev" -> page = (page + cards.size - 1) % cards.size
            "edit" -> draft = cards
            "cancel" -> draft = null
            "save" -> draft?.let { cards = it; page = 0; draft = null }
            "add", "up", "down", "remove" -> {
                val card = StackWidgetCard.fromKey(parts.getOrNull(3))
                if (card != null && card in templates) draft = draft?.let { StackWidgetCard.edit(it, action, card) }
            }
        }
        if (action.isNotEmpty() && action != "toggle" && action != "refresh") {
            val value = StackWidgetCard.encode(cards) + "|" + page + (draft?.let { "|" + StackWidgetCard.encode(it) } ?: "")
            prefs.putString(id, value)
        }
        Triple(cards, page, draft)
    } ?: return buildJsonObject {}
    val (cards, page, draft) = state
    val target = cards[page]
    // Only the currently visible child may handle an action. Another instance or
    // an earlier page can send a late event after the stack has changed.
    val child = when {
        target == StackWidgetCard.TODO && action == "toggle" && parts.size == 4 &&
            parts[3].matches(Regex("[0-9a-f]{64}")) -> "TodoCard:toggle:${parts[3]}"
        target == StackWidgetCard.BALANCE && action == "refresh" && parts.size == 3 -> "BalanceCard:refresh"
        else -> templates.getValue(target)
    }
    val fields = if (draft == null) snapshot(child) else null
    return buildJsonObject {
        fields?.forEach { (key, value) -> put(key, value) }
        put("selected", target.key)
        put("position", "${page + 1}/${cards.size}")
        put("multiple", cards.size > 1)
        put("editing", draft != null)
        putJsonArray("choices") {
            if (draft != null) (draft + (templates.keys - draft.toSet())).forEachIndexed { i, card ->
                addJsonObject {
                    put("key", card.key)
                    put("active", i < draft.size)
                    put("up", i in 1 until draft.size)
                    put("down", i < draft.lastIndex)
                    put("remove", i < draft.size && draft.size > 1)
                }
            }
        }
    }
}
