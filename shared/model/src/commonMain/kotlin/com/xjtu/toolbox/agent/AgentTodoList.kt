package com.xjtu.toolbox.agent

import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules

/** Both hosts use SelfTodoStore.open ordering. Only the full tool provides extra row details. */
fun agentTodoList(open: List<SelfTodo>, details: StringBuilder.(SelfTodo) -> Unit = {}): String {
    if (open.isEmpty()) return ToolReply.empty("todos")
    return buildString {
        append("待办（${open.size} 条未办，按截止时间排）\n")
        open.forEach { t ->
            append("- ${t.title}")
            SelfTodoRules.dueText(t)?.let { append("｜截止 $it") }
            details(t)
            append('\n')
        }
    }
}
