package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.agent.SchoolCourseAgentQuery
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

internal suspend fun readAgentSchoolCourses(
    accounts: KtorAccounts,
    epoch: Long,
    accountId: String,
    args: JsonObject,
): String = withContext(Dispatchers.IO) {
    SchoolCourseAgentQuery.search(
        args,
        open = { accounts.schoolCourses(epoch, interactive = false) },
        isCurrent = { accounts.ownsSession(epoch, accountId) },
    )
}
