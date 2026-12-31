package com.xjtu.toolbox.agent

import com.xjtu.toolbox.fitness.FitnessSource
import com.xjtu.toolbox.fitness.orderedFitnessYears
import com.xjtu.toolbox.fitness.pickFitnessYear
import com.xjtu.toolbox.fitness.yearValue

/** 只查教务体测报告。发送到模型的预览默认不包含姓名、学号。 */
suspend fun fitnessAgentQuery(
    api: FitnessSource,
    year: String?,
    isCurrent: () -> Boolean = { true },
    includeIdentity: Boolean = false,
): String = agentLiveQuery(
    isCurrent,
    read = {
        val years = api.years()
        val selected = pickFitnessYear(years, year)
        Triple(years, selected, selected?.let { api.score(it.yearNum) })
    },
    onFailure = { agentFailure("get_fitness_score", it) },
) { (years, selected, score) ->
    if (selected == null || score == null) {
        val options = orderedFitnessYears(years).mapNotNull { it.yearValue() }.distinct().map { it.toString() }
        ToolReply.notFound("year", year.orEmpty(), options)
    } else buildString {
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
}
