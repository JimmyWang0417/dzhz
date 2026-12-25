package com.xjtu.toolbox.notification

import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.SelfTodo
import com.xjtu.toolbox.inbox.SelfTodoRules
import com.xjtu.toolbox.nav.AppRoute

/**
 * 自建待办截止提醒的判定。提醒时刻由 [SelfTodoRules.reminderAt] 推算：截止前 48 小时，撞上 0–7 点顺延到 7 点，
 * 建得太晚就立刻补一条。**只提醒一次**：推过的记进 [ReminderKind.SELF_TODO] 的游标，之后改颜色、改备注不再重排；
 * 改了截止则清掉记录、按新时间再提醒一回。纯本地，不受后台提醒那几个开关约束。
 */
object SelfTodoReminderRules {

    /** 存储变化后清「已提醒」记录：删掉的、改了截止的。 */
    fun forgetStale(state: ReminderState, before: List<SelfTodo>, after: List<SelfTodo>) {
        val keep = after.mapTo(HashSet()) { it.id }
        val gone = before.filter { it.id !in keep }.map { it.id }
        val beforeById = before.associateBy { it.id }
        val changedDue = after.filter { beforeById[it.id]?.dueDate != it.dueDate }.map { it.id }
        state.forget(ReminderKind.SELF_TODO, gone + changedDue)
    }

    /**
     * 这条待办该在什么时刻提醒；不用提醒（办完、没截止、推过了）为 null。
     * 推过的不再排：reminderAt 对「该提醒的时刻已过」的待办返回「此刻」，不拦的话改个颜色就再推一遍。
     */
    fun pendingAt(state: ReminderState, todo: SelfTodo, now: Long): Long? =
        if (state.hasSeen(ReminderKind.SELF_TODO, todo.id)) null else SelfTodoReminderPlan.pendingAt(todo, now)

    /** 通知内容。重要程度是用户对「收纳里那条」的标注，标过的在标题前带一句。 */
    fun message(todo: SelfTodo, account: String?): ReminderMessage {
        val message = SelfTodoReminderPlan.message(todo, InboxStore.load(account))
        return ReminderMessage(
            tag = ReminderMessage.TODO,
            title = message.title,
            text = message.text,
            route = AppRoute.Inbox,
            key = "self_todo:${todo.id}",
        )
    }
}
