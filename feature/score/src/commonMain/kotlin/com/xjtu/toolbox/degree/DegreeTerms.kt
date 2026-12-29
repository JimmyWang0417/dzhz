package com.xjtu.toolbox.degree

/** 归属课组仍用于修改手动抵扣。学期只取培养方案，不拿出分或实际上课的学期补缺。 */
internal data class DegreeTermCourse(val nodeId: String, val course: DegreeCourse)

internal class DegreeTerm(val plannedTerm: String?, val rows: List<DegreeTermCourse>) {
    val credits = rows.sumOf { it.course.credit }
    val passed = rows.count { it.course.status == DegreeCourseStatus.PASSED }
}

private val digits = Regex("[0-9]+")

internal fun DegreeProgress.plannedTerms(): List<DegreeTerm> {
    val rows = nodes.flatMap { it.flattened }.flatMap { node ->
        node.courses.map { DegreeTermCourse(node.id, it) }
    }
    return rows.groupBy { it.course.plannedTerm?.trim()?.takeIf(String::isNotEmpty) }
        .map { (term, entries) ->
            // 同一学期，多组可选的同一课程只列一次。没有课程号时不能凭同名合并不同课组。
            val unique = entries.groupBy {
                val code = it.course.code.trim().uppercase()
                if (code.isEmpty()) it.nodeId to it.course.name else null to code
            }.values.map { matches ->
                matches.maxBy {
                    when {
                        it.course.userConfirmed -> 5
                        it.course.status == DegreeCourseStatus.PASSED -> 4
                        it.course.status == DegreeCourseStatus.IN_PROGRESS -> 3
                        it.course.status == DegreeCourseStatus.FAILED -> 2
                        it.course.status == DegreeCourseStatus.OTHER -> 1
                        else -> 0
                    }
                }
            }
            DegreeTerm(term, unique)
        }
        .sortedWith(compareBy({ it.plannedTerm == null }, { group ->
            group.plannedTerm?.let { digits.replace(it) { n -> n.value.padStart(10, '0') } }
        }))
}
