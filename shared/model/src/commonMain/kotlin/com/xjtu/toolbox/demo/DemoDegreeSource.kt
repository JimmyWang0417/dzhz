package com.xjtu.toolbox.demo

import com.xjtu.toolbox.degree.*
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class DemoDegreeSource(private val student: DemoStudent, private val schedule: DemoScheduleSource) : com.xjtu.toolbox.cache.DemoData, DegreeSource {
    private val primary = DegreePlanSummary("demo-cs", "计算机科学与技术（示例）", student.department, "2026")
    private val alternative = DegreePlanSummary("demo-se", "软件工程（示例）", "软件学院", "2026")

    override suspend fun fetch() = fetchPlan(primary)
    override suspend fun recalculate() = true

    override suspend fun searchPlans(keyword: String, grade: String): DegreePlanPage {
        val plans = listOf(primary, alternative).filter {
            (grade.isBlank() || it.grade == grade) && (it.name.contains(keyword.trim()) || it.college.contains(keyword.trim()))
        }
        return DegreePlanPage(plans, plans.size)
    }

    override suspend fun fetchPlan(plan: DegreePlanSummary): DegreeRaw {
        require(plan.code == primary.code || plan.code == alternative.code)
        val alternate = plan.code == alternative.code
        val current = schedule.currentSchedule()
        val inProgress = current.courses.distinctBy { it.courseCode }
        val scores = student.scores.getGrade()
        val completed = scores.filter { it.termCode != current.term }.flatMap { term ->
            term.scoreList.map { DegreeGrade(it.courseCode.orEmpty(), it.courseName, it.coursePoint, it.score, it.passFlag, it.gpa, term.termCode) }
        }
        val credits = scores.flatMap { it.scoreList }.associate { it.courseCode to it.coursePoint }
        val core = if (alternate) 60.0 else 52.0
        val general = 42.0
        val elective = if (alternate) 58.0 else 66.0
        val rows = completed.mapIndexed { index, grade ->
            course(grade.code, grade.name, grade.credit, if (alternate && index == 0) "elective" else "core")
        } + inProgress.mapIndexed { index, item ->
            course(item.courseCode, item.courseName, credits.getValue(item.courseCode), if (index % 3 == 0) "general" else "core")
        } + course(if (alternate) "DEMO-SE2" else "DEMO-CS2", if (alternate) "软件工程实践" else "计算机系统实践", 4.0, "core")
        return DegreeRaw(
            plan.code, plan.name, core + general + elective, "演示培养方案", listOf(
                group("core", "专业基础与核心", core), group("general", "通识教育", general), group("elective", "专业选修", elective),
            ), rows, null, completed, plan.grade,
            inProgress.map { DegreeCurrentCourse(it.courseCode, it.courseName, current.term) },
        )
    }

    private fun group(id: String, name: String, credits: Double) = buildJsonObject {
        put("KZH", id)
        put("KZM", name)
        put("FKZH", DegreeBuilder.ROOT_PARENT)
        put("ZSXDXF", credits)
    }

    private fun course(code: String, name: String, credits: Double, group: String) = buildJsonObject {
        put("KCH", code)
        put("KCM", name)
        put("XF", credits)
        put("KZH", group)
    }
}
