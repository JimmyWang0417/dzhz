package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.coupons
import com.xjtu.toolbox.agent.CouponAgentQuery
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal suspend fun readAgentCoupons(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    cache: ScheduleCacheStore,
    status: String?,
): String = withContext(Dispatchers.IO) {
    CouponAgentQuery.read(
        status, cache,
        query = accounts.coupons(epoch, interactive = false)::queryCoupons,
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}
