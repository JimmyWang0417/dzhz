package com.xjtu.toolbox.home

import com.xjtu.toolbox.fitness.FitnessScore
import com.xjtu.toolbox.fitness.hasUsableTotal
import com.xjtu.toolbox.home.l10n.HomeStrings

fun fitnessHomeStat(year: String, score: FitnessScore): HomeStat = HomeStat(
    value = if (score.hasUsableTotal()) score.totalScore else HomeStrings.current.fitnessPartialScores,
    detail = listOf(year, score.totalGrade).filter { it.isNotBlank() && it != "未测" }.joinToString(" · "), // l10n-ignore
    lines = score.items.filter { it.value.isNotBlank() && it.value !in listOf("--", "未测") && it.grade != "缺项" } // l10n-ignore
        .map { HomeLine(it.name, detail = listOf(it.value, it.grade).filter(String::isNotBlank).joinToString(" · ")) },
)
