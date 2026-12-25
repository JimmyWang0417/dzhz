package com.xjtu.toolbox.agent

import com.xjtu.toolbox.score.ReportedGrade
import com.xjtu.toolbox.score.ScoreCalculator
import com.xjtu.toolbox.util.formatHalfUp

data class AgentGradesResult(val text: String, val widget: GradeWidget? = null)

/** Pure get_grades result. The caller owns the session, preview, and any caching. */
fun agentGrades(
    all: List<ReportedGrade>,
    term: String?,
): AgentGradesResult {
    val grades = if (term == null) all else all.filter { it.term == term }.ifEmpty { all.filter { term in it.term } }
    if (grades.isEmpty()) {
        if (term == null) return AgentGradesResult(ToolReply.empty("grades"))
        val terms = all.map { it.term }.filter { it.isNotBlank() }.distinct().sortedDescending()
        return AgentGradesResult(ToolReply.notFound("term", term, terms))
    }

    val contributions = grades.map { g ->
        ScoreCalculator.calculateOneCourseContribution(g.score, g.coursePoint, g.gpa)
    }
    val (weightedGpaSum, totalPoints) = ScoreCalculator.accumulate(contributions.asSequence())
    val gpa = if (totalPoints > 0) weightedGpaSum / totalPoints else null
    // Numeric averages and GPA can have different credit denominators.
    val numeric = grades.mapNotNull { g -> g.score.trim().toDoubleOrNull()?.let { it to g.coursePoint } }
        .filter { it.second > 0 }
    val numericCredit = numeric.sumOf { it.second }
    val weightedAvg = if (numericCredit > 0) numeric.sumOf { it.first * it.second } / numericCredit else null
    val notInGpa = contributions.count { it.credit <= 0.0 }
    val text = buildString {
        append("${grades.size} 门｜总学分 ${formatHalfUp(grades.sumOf { it.coursePoint }, 1)}")
        gpa?.let { append("｜加权 GPA ${formatHalfUp(it, 3)}") }
        weightedAvg?.let { append("｜加权均分 ${formatHalfUp(it, 2)}（仅数值成绩）") }
        if (notInGpa > 0) append("｜不计入 GPA $notInGpa 门")
        append("\n")
        val groups = grades.groupBy { it.term }
        for (code in groups.keys.sortedDescending()) {
            val courses = groups.getValue(code)
            if (term == null || groups.size > 1) append("【${code.ifBlank { "学期不明" }}｜${courses.size} 门】\n")
            for (course in courses) {
                append("${course.courseName}｜${course.score}｜${course.coursePoint} 学分")
                course.gpa?.let { append("｜绩点 ${formatHalfUp(it, 2)}") }
                append("\n")
            }
        }
    }
    return AgentGradesResult(text, GradeWidget(grades, gpa, totalPoints))
}
