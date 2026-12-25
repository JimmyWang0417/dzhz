package com.xjtu.toolbox.agent

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.KtorScores

/** Use the same JWXT report as the score screen. No tool cache or model delivery here. */
internal suspend fun readAgentGrades(accounts: KtorAccounts, epoch: Long, term: String?): AgentGradesResult {
    val source = KtorScores(accounts, epoch, interactive = false, preciseInteractive = false)
    return agentGrades(source.reportedGrades(), term)
}
