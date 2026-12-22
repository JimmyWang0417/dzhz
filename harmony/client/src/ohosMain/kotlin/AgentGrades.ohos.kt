package com.xjtu.toolbox.harmony

import com.xjtu.toolbox.account.KtorAccounts
import com.xjtu.toolbox.account.KtorScores
import com.xjtu.toolbox.agent.AgentGradesResult
import com.xjtu.toolbox.agent.agentGrades

/** Use the same JWXT report as the score screen. No tool cache or model delivery here. */
internal suspend fun readAgentGrades(accounts: KtorAccounts, epoch: Long, term: String?): AgentGradesResult {
    val source = KtorScores(accounts, epoch, interactive = false, preciseInteractive = false)
    return agentGrades(source.reportedGrades(), term)
}
