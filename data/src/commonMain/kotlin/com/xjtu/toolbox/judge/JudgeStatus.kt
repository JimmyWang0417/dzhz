package com.xjtu.toolbox.judge

import com.xjtu.toolbox.data.l10n.DataStrings
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeStatStore
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute

/**
 * 评教还剩几门：收纳里的「评教未完成」待办和首页那格摘要，由这里一处写。
 * 首页一周才查一次评教，所以评教页每次拉到列表也走这里，评完、撤回之后当场跟着变。
 */
object JudgeStatus {
    /** 首页那格的摘要；一门都没有（不在评教期）时为 null。 */
    fun stat(todo: Int, done: Int): HomeStat? {
        val strings = DataStrings.current
        val all = todo + done
        return when {
            all == 0 -> null
            todo == 0 -> HomeStat(strings.judgeAllDone, strings.judgeTermDone)
            else -> HomeStat(strings.judgePendingCount(todo, all), strings.judgeTotalCount(all))
        }
    }

    /** 还有没评的就留一条待办，评完了就撤掉（收纳把它挪进「已完成」）。 */
    fun publishTodo(todo: Int, account: String?) {
        val strings = DataStrings.current
        val item = OwnInbox.todo(InboxCategories.JUDGE, "judge", strings.judgeShortTitle, strings.judgeInboxPending(todo), AppRoute.Judge.id)
        InboxStore.setTodos(InboxCategories.JUDGE, listOfNotNull(item.takeIf { todo > 0 }), account)
    }

    /** 评教页拉到了最新列表：待办和首页摘要一起更新。 */
    fun publish(store: HomeStatStore, todo: Int, done: Int, account: String?) {
        publishTodo(todo, account)
        store.push(AppRoute.Judge, stat(todo, done))
    }
}
