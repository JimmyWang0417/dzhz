package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.agent.fitnessAgentQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

internal suspend fun readAgentFitnessScore(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    year: String?,
): String = withContext(Dispatchers.IO) {
    fitnessAgentQuery(
        phoneFitnessSource(accounts, epoch, interactive = false),
        year,
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}
