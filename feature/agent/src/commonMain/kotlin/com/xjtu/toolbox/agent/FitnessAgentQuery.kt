package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.fitness.pickFitnessYear
import com.xjtu.toolbox.fitness.yearValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 只查教务体测报告。发送到模型的预览默认不包含姓名、学号。 */
suspend fun fitnessAgentQuery(
    api: FitnessSource,
    year: String?,
    isCurrent: () -> Boolean,
    includeIdentity: Boolean = false,
    failure: (Exception) -> String = { ToolReply.failed("get_fitness_score", "request_failed") },
): String {
    val context = currentCoroutineContext()
    fun checkOwner() {
        context.ensureActive()
        if (!isCurrent()) throw StaleSessionOperation()
    }
    checkOwner()
    return try {
        val years = api.years()
        checkOwner()
        val selected = pickFitnessYear(years, year)
        if (selected == null) {
            val opts = orderedFitnessYears(years).mapNotNull { it.yearValue() }.distinct()
            return ToolReply.notFound("year", year.orEmpty(), opts.map { it.toString() })
        }
        val score = api.score(selected.yearNum)
        checkOwner()
        buildString {
            append("体测成绩（${selected.name}）")
            if (includeIdentity) append("：${score.studentName} ${score.studentNumber}")
            append("\n总分：${score.totalScore}，等级：${score.totalGrade}\n")
            if (score.reportStatus.isNotBlank()) append("状态：${score.reportStatus}\n")
            score.items.forEach { item ->
                append("• ${item.name}: ${item.value}")
                if (item.grade.isNotBlank()) append("（${item.grade}）")
                append("\n")
            }
        }.trimEnd()
    } catch (e: Exception) {
        if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
        checkOwner()
        failure(e)
    }
}
