package com.xjtu.toolbox.agent

import com.xjtu.toolbox.agent.l10n.AgentStrings
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.serialization.json.JsonObject

/** 仅用卡面和分页读接口。独立的工具缓存不改变首页最近流水的范围。 */
object CardAgentQuery {
    private const val CACHE = "agent_card"

    suspend fun query(
        source: CampusCardSource, cache: ScheduleCacheStore, args: JsonObject, current: () -> Boolean,
    ) = query(source, cache, args.argInt("days"), args.argBool("detail") == true, current)

    suspend fun query(
        source: CampusCardSource, cache: ScheduleCacheStore, requestedDays: Int?, detail: Boolean,
        current: () -> Boolean = { true }, today: LocalDate = todayOnCampus(),
    ): ScheduleAgentResult {
        val days = requestedDays?.coerceIn(1, 180)
        val scope = "v1:${days ?: 0}:${days != null && detail}"
        return agentLiveQuery(
            current,
            read = {
                // 余额和流水是两个接口、互不依赖，一起取；流水取不到时余额照给
                coroutineScope {
                    val flow = days?.let { count ->
                        async {
                            try {
                                Result.success(source.allTransactions(today.minus(count, DateTimeUnit.DAY), today, maxPages = 80, allowIncomplete = false))
                            } catch (e: Exception) {
                                e.rethrowIfTurnEnds()
                                Result.failure(e)
                            }
                        }
                    }
                    val info = source.card()
                    val rows = flow?.await()
                    val card = agentCardWidget(info, rows?.getOrNull(), days)
                        .copy(rangeLabel = days?.let { AgentStrings.current.widgetCardRecentDays(it) }.orEmpty())
                    card to rows?.exceptionOrNull()?.let(::agentFailureReason)
                }
            },
            onFailure = { ScheduleAgentResult(cache.previousAgentReply(CACHE, scope, "get_card_info", it)) },
        ) { (card, flowProblem) ->
            val text = agentCardText(card, days, detail, flowProblem)
            // 流水没取到的这份不完整，不拿它盖掉上次的
            if (flowProblem == null) cache.saveAgentReply(CACHE, scope, text)
            ScheduleAgentResult(text, card)
        }
    }
}
