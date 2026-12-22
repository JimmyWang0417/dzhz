package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.agent.SsActivityAgentQuery
import com.xjtu.toolbox.agent.argStr
import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.ss.SsActivityApi
import com.xjtu.toolbox.ss.SsActivitySite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal suspend fun readAgentActivities(
    accounts: KtorAccounts, epoch: Long, accountId: String, args: JsonObject,
): String = withContext(Dispatchers.IO) {
    if (!accounts.ownsSession(epoch, accountId)) throw StaleSessionOperation()
    val api = SsActivityApi(SsActivitySite(accounts, epoch, interactive = false))
    val text = SsActivityAgentQuery(api).query(
        args.argStr("action").orEmpty(), args.argStr("keyword"), args.argStr("id"), args.argStr("order"),
    )
    if (!accounts.ownsSession(epoch, accountId)) throw StaleSessionOperation()
    text
}
