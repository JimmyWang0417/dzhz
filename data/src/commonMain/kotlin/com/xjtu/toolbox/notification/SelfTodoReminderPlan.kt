package com.xjtu.toolbox.notification

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.inbox.InboxData
import com.xjtu.toolbox.inbox.InboxRules
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules

/** 自建待办的排期和通知文案。宿主负责排除已提醒的条目、分配通知编号。 */
object SelfTodoReminderPlan {
    data class Entry(
        val todoId: String,
        val dueMs: Long,
        val deadlineMs: Long,
        val title: String,
        val text: String,
    )

    fun entries(account: String?, todos: List<SelfTodo>, now: Long): List<Entry> {
        val inbox by lazy { InboxStore.load(account) }
        return todos.mapNotNull { todo ->
            val at = pendingAt(todo, now) ?: return@mapNotNull null
            val message = message(todo, inbox)
            Entry(todo.id, SelfTodoRules.dueMillis(todo), at, message.title, message.text)
        }
    }

    internal fun pendingAt(todo: SelfTodo, now: Long): Long? = SelfTodoRules.reminderAt(todo, now)

    internal data class Message(val title: String, val text: String)

    internal fun message(todo: SelfTodo, inbox: InboxData): Message {
        val level = InboxRules.importanceOf(inbox, SelfTodoRules.inboxId(todo.id))
        val prefix = InboxRules.importanceLabel(level)?.let { "$it · " }.orEmpty()
        val s = DataStrings.current
        return Message(
            title = s.selfTodoReminderTitle(prefix, todo.title),
            text = SelfTodoRules.dueText(todo)?.let { s.selfTodoReminderDue(it) } ?: s.selfTodoReminderSoon,
        )
    }
}
