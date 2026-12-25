package com.xjtu.toolbox.agent

import com.xjtu.toolbox.auth.StaleSessionOperation
import com.xjtu.toolbox.error.AccountSwitchedFailure
import com.xjtu.toolbox.error.SessionExpiredFailure
import com.xjtu.toolbox.schedule.SCHOOL_COURSE_CAMPUSES
import com.xjtu.toolbox.schedule.SCHOOL_COURSE_ELECTIVE_CATEGORIES
import com.xjtu.toolbox.schedule.SchoolCourse
import com.xjtu.toolbox.schedule.SchoolCourseQuery
import com.xjtu.toolbox.schedule.SchoolCourseSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonObject

/** 共用全校开课筛选、代码转换和首屏摘要。无筛选条件时不触发教务登录。 */
object SchoolCourseAgentQuery {
    suspend fun search(
        args: JsonObject,
        open: suspend () -> SchoolCourseSource?,
        isCurrent: () -> Boolean,
        unavailable: suspend () -> String = { ToolReply.failed("search_school_courses", "unavailable") },
        failure: (Exception) -> String = { ToolReply.failed("search_school_courses", "request_failed") },
    ): String {
        val context = currentCoroutineContext()
        fun checkOwner() {
            context.ensureActive()
            if (!isCurrent()) throw StaleSessionOperation()
        }
        checkOwner()
        val courseName = args.argStr("course_name")
        val teacher = args.argStr("teacher")
        val courseCode = args.argStr("course_code")
        val className = args.argStr("class_name")
        val department = args.argStr("department")
        val campus = args.argStr("campus")
        val term = args.argStr("term")
        val weekday = args.argInt("weekday")
        val section = args.argInt("section")
        val startSection = args.argInt("start_section")
        val endSection = args.argInt("end_section")
        val publicElective = args.argBool("public_elective")
        val electiveCategory = args.argStr("elective_category")
        val limit = args.argInt("limit") ?: 10
        val hasFilter = listOf(courseName, teacher, courseCode, className, department, campus, term, electiveCategory)
            .any { !it.isNullOrBlank() } || weekday != null || section != null ||
            startSection != null || endSection != null || publicElective != null
        if (!hasFilter) return ToolReply.missing("any_filter")
        if (weekday != null && weekday !in 1..7) return ToolReply.outOfRange("weekday", "1-7")
        if (section != null && section !in 1..11) return ToolReply.outOfRange("section", "1-11")
        if (startSection != null && startSection !in 1..11) return ToolReply.outOfRange("start_section", "1-11")
        if (endSection != null && endSection !in 1..11) return ToolReply.outOfRange("end_section", "1-11")
        return try {
            val source = open()
            checkOwner()
            if (source == null) return unavailable()
            val termCode = term?.takeIf { it.isNotBlank() } ?: source.currentTerm()
            checkOwner()
            if (termCode.isBlank()) return ToolReply.missing("term")
            val departmentCode = department?.takeIf { it.isNotBlank() }?.let { name ->
                source.departments().also { checkOwner() }.firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("department", name)
            }
            val campusCode = campus?.takeIf { it.isNotBlank() }?.let { name ->
                SCHOOL_COURSE_CAMPUSES.firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("campus", name, SCHOOL_COURSE_CAMPUSES.map { it.name })
            }
            val electiveCategoryCode = electiveCategory?.takeIf { it.isNotBlank() }?.let { name ->
                SCHOOL_COURSE_ELECTIVE_CATEGORIES.firstOrNull {
                    namesMatch(it.name, name)
                }?.code ?: return ToolReply.notFound("elective_category", name, SCHOOL_COURSE_ELECTIVE_CATEGORIES.map { it.name })
            }
            val result = source.query(
                SchoolCourseQuery(
                    termCode = termCode,
                    courseName = courseName.orEmpty(),
                    courseCode = courseCode.orEmpty(),
                    teacher = teacher.orEmpty(),
                    departmentCode = departmentCode.orEmpty(),
                    className = className.orEmpty(),
                    campusCode = campusCode.orEmpty(),
                    isPublicElective = publicElective,
                    electiveCategoryCode = electiveCategoryCode.orEmpty(),
                    weekday = weekday ?: 0,
                    startSection = startSection ?: section ?: 0,
                    endSection = endSection ?: section ?: 0,
                ),
                page = 1,
                pageSize = limit.coerceIn(1, 20),
            )
            checkOwner()
            if (result.courses.isEmpty()) return ToolReply.empty("school_courses")
            buildString {
                append("全校课程查询：共找到${result.totalSize}条，展示${result.courses.size}条：\n")
                result.courses.forEach { appendSchoolCourse(it) }
                if (result.totalSize > result.courses.size) append("shown: ${result.courses.size}/${result.totalSize}")
            }.trimEnd()
        } catch (e: Exception) {
            if (e is CancellationException || e is AccountSwitchedFailure || e is SessionExpiredFailure) throw e
            checkOwner()
            failure(e)
        }
    }

    /** 模型给的名称和列表里的名称互相包含就算对上。 */
    private fun namesMatch(listed: String, name: String) = listed == name || listed.contains(name) || name.contains(listed)

    private fun StringBuilder.appendSchoolCourse(course: SchoolCourse) {
        append("• ${course.courseName}（${course.courseCode}-${course.sectionNumber}）")
        if (course.teacher.isNotBlank()) append(" / ${course.teacher}")
        append("\n")
        append("  ${course.credit}学分")
        if (course.className.isNotBlank()) append(" · 班级:${course.className}")
        if (course.department.isNotBlank()) append(" · ${course.department}")
        if (course.campus.isNotBlank()) append(" · ${course.campus}")
        if (course.scheduleLocation.isNotBlank()) append("\n  ${course.scheduleLocation}")
        // 人数类字段可空（campus-api 不投影它们），只在有值时输出。
        val capacity = course.capacity
        val enrolled = course.enrollCount
        val remaining = course.remaining
        if (capacity != null && enrolled != null && remaining != null && capacity > 0) {
            append("\n  已选${enrolled}/${capacity}，剩余${remaining.coerceAtLeast(0)}")
        }
        append("\n")
    }
}
