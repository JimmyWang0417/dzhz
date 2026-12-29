package com.xjtu.toolbox.card

import com.xjtu.toolbox.account.AccountContext
import kotlinx.datetime.LocalDate

/** 校园卡的宿主存储缝 —— 把「写到哪里」从取数实现里切出来。 */
interface CampusCardStore {

    /** 上次落盘的那份快照，不裁（覆盖的区间与落盘时刻见 [CampusCardSnapshot.rangeStart] / `rangeEnd` / `savedAt`）；没有缓存返回 null。 */
    suspend fun load(accountId: String? = AccountContext.activeAccountId): CampusCardSnapshot?

    /** 只写「首页卡片与桌面小组件读的那组 key」（余额 / 卡名 / 落盘时刻）。 */
    suspend fun persistCard(
        card: CardInfo,
        accountId: String? = AccountContext.activeAccountId,
    )

    /** 先写那组 key（含今日三餐与近 30 天日均），再写「下次进屏要的那份快照」，覆盖 [from]..[to]。 */
    suspend fun persist(
        card: CardInfo,
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    )

    /** 只替换流水、范围及其统计，保留已存卡面与余额更新时间。 */
    suspend fun persistTransactions(
        transactions: List<Transaction>,
        from: LocalDate,
        to: LocalDate,
        accountId: String? = AccountContext.activeAccountId,
    ) = Unit
}

/** 流水和覆盖区间一起替换，保留原卡面和余额更新时间。 */
fun CampusCardSnapshot.withTransactions(
    transactions: List<Transaction>,
    from: LocalDate,
    to: LocalDate,
) = copy(
    transactions = transactions,
    rangeStart = from.toString(),
    rangeEnd = to.toString(),
    transactionsComplete = true,
)

/** 旧区间只更新余额，不用旧交易覆盖首页和下次进屏所读的近期流水。 */
fun coversCurrentCardPeriod(to: LocalDate, today: LocalDate = com.xjtu.toolbox.util.todayOnCampus()) =
    to >= today
