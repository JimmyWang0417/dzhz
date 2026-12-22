package com.xjtu.toolbox.notification

import com.xjtu.toolbox.card.Transaction
import com.xjtu.toolbox.card.dailySpendRate
import com.xjtu.toolbox.card.runwayDays
import com.xjtu.toolbox.inbox.InboxStore
import com.xjtu.toolbox.inbox.OwnInbox
import com.xjtu.toolbox.nav.AppRoute
import kotlin.time.Clock
import kotlin.time.Instant

/** 已知余额的本地检查。宿主先确认账号归属，拿到返回值后再尝试系统通知。 */
class CampusCardReminder(
    private val state: ReminderState = ReminderState(),
    private val clock: () -> Instant = { Clock.System.now() },
) {
    /** 流水请求失败传 null，不能按空流水恢复提醒；成功但样本不足才用金额阈值。 */
    fun check(
        balance: Double,
        pendingAmount: Double,
        recentTransactions: List<Transaction>?,
        account: String?,
        expectedGeneration: Int? = null,
    ): ReminderMessage? {
        if (recentTransactions == null || !state.isEnabled(ReminderKind.CAMPUS_CARD)) return null
        val runway = runwayDays(balance, dailySpendRate(recentTransactions))
        return state.recordCampusCardCheck(ReminderRules.campusCardLowKey(account), balance, runway, expectedGeneration) {
            val body = ReminderRules.campusCardLowBody(balance, runway, pendingAmount)
            val item = OwnInbox.campusCardLow(body, clock())
            InboxStore.post(item, account)
            ReminderMessage(ReminderMessage.CAMPUS_CARD, item.title, body, AppRoute.CampusCard)
        }
    }
}
