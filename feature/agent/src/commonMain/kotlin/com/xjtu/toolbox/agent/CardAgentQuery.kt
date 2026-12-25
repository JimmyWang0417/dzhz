package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.card.CampusCardSource
import com.xjtu.toolbox.card.allTransactions
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.util.todayOnCampus
import kotlinx.coroutines.*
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
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (!current()) throw StaleSessionOperation()
        }
        fun checkFailure(e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            checkOwner()
        }
        checkOwner()
        val days = requestedDays?.coerceIn(1, 180)
        val scope = "v1:${days ?: 0}:${days != null && detail}"
        val card = try {
            coroutineScope {
                val flow = days?.let { count ->
                    async {
                        checkOwner()
                        try {
                            source.allTransactions(today.minus(count, DateTimeUnit.DAY), today,
                                maxPages = 80, allowIncomplete = false)
                        } catch (e: Exception) {
                            checkFailure(e)
                            null
                        }
                    }
                }
                val info = source.card()
                checkOwner()
                agentCardWidget(info, flow?.await(), days)
            }
        } catch (e: Exception) {
            checkFailure(e)
            val text = cache.previousAgentReply(CACHE, scope, "get_card_info")
            checkOwner()
            return ScheduleAgentResult(text)
        }
        checkOwner()
        val text = agentCardText(card, days, detail)
        checkOwner()
        cache.saveAgentReply(CACHE, scope, text)
        checkOwner()
        return ScheduleAgentResult(text, card)
    }
}
