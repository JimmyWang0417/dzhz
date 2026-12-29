package com.xjtu.toolbox.judge

import android.content.Context
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.HomeStats
import com.xjtu.toolbox.inbox.InboxCategories
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.app.l10n.AppStrings

/**
 * 评教还剩几门：收纳里的「评教未完成」待办和首页那格摘要，由这里一处写。
 *
 * 首页刷新一周才查一次评教（开没开评教窗口一周内不会反复变），所以只靠它的话，用户评完后待办还要挂到下一轮。
 * 评教页每次拉到列表也走这里：评完、一键评教、撤回之后，待办和首页摘要当场跟着变。
 */
internal object JudgeStatus {
    /** 首页那格的摘要；一门都没有（不在评教期）时为 null。 */
    fun stat(todo: Int, done: Int): HomeStat? {
        val all = todo + done
        if (all == 0) return null
        return HomeStat(
            if (todo == 0) AppStrings.current.judgeAllDone else AppStrings.current.judgePendingCount(todo, all),
            if (todo == 0) AppStrings.current.judgeTermDone else AppStrings.current.judgeTotalCount(all),
        )
    }

    /** 写收纳待办：还有没评的就留一条，评完了就撤掉（收纳把它挪进「已完成」）。 */
    fun publishTodo(todo: Int, account: String?) {
        InboxStore.setTodos(
            InboxCategories.JUDGE,
            if (todo > 0) listOf(OwnInbox.todo(InboxCategories.JUDGE, "judge", AppStrings.current.judgeShortTitle, AppStrings.current.judgeInboxPending(todo), AppRoute.Judge.id)) else emptyList(),
            account,
        )
    }

    /** 评教页拉到了最新列表：待办和首页摘要一起更新。 */
    fun publish(context: Context, todo: Int, done: Int, account: String?) {
        publishTodo(todo, account)
        val stat = stat(todo, done)
        HomeStats.push(context, AppRoute.Judge, stat?.value, stat?.detail, accountId = account)
    }
}
