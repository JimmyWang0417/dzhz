package com.xjtu.toolbox.agent

import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.score.ReportedGrade

/** 本人成绩。查不到时退回同一学期上次查到的那份，并写明是什么时候的。 */
object GradesAgentQuery {
    private const val CACHE = "agent_grades"

    suspend fun query(
        term: String?,
        cache: ScheduleCacheStore,
        current: () -> Boolean = { true },
        read: suspend () -> List<ReportedGrade>,
    ): AgentGradesResult {
        // 每个学期各存一份：先查全部再查某学期，不会互相顶掉
        val key = "${CACHE}_${term ?: "all"}"
        return agentLiveQuery(
            current,
            read = read,
            onFailure = { AgentGradesResult(cache.previousAgentReply(key, "", "get_grades", it)) },
        ) { all -> agentGrades(all, term).also { if (it.widget != null) cache.saveAgentReply(key, "", it.text) } }
    }
}
