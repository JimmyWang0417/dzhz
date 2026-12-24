package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.AccountSwitchedException
import com.xjtu.toolbox.schedule.CourseItem
import kotlinx.coroutines.CancellationException

private const val TERMS_WITH_COURSES = 2
private const val MAX_TERMS_BACK = 4

/**
 * 学业进度要的「在修课程」：各端只差课表缓存放在哪，取法是同一份。
 *
 * 取最近两个有课的学期：进小学期时上学期成绩常常还没出，只看当前学期会漏。
 * 小学期可能没课，所以往回找、跳过空学期，最多看 [MAX_TERMS_BACK] 个。
 * [loadCourses] 的 null 学期表示当前学期；允许课表源先完成缓存初始化，再由 [currentTerm] 读取学期代码。
 * 调用方只提供教务课表。
 */
suspend fun collectDegreeCurrentCourses(
    currentTerm: suspend () -> String?,
    loadCourses: suspend (term: String?) -> List<CourseItem>,
): List<DegreeCurrentCourse> {
    suspend fun coursesOf(term: String?): List<CourseItem> = try {
        loadCourses(term)
    } catch (e: CancellationException) {
        throw e
    } catch (e: AccountSwitchedException) {
        throw e
    } catch (_: Exception) {
        // 某个学期取不到不影响其他学期。
        emptyList()
    }
    val first = coursesOf(null)
    var term = currentTerm()
    val found = ArrayList<DegreeCurrentCourse>()
    var termsWithCourses = 0
    var looked = 0
    while (term != null && looked < MAX_TERMS_BACK && termsWithCourses < TERMS_WITH_COURSES) {
        val code = term
        val courses = if (looked == 0) first else coursesOf(code)
        if (courses.isNotEmpty()) {
            termsWithCourses++
            courses.mapTo(found) { DegreeCurrentCourse(it.courseCode, it.courseName, code) }
        }
        looked++
        term = DegreeBuilder.previousTerm(code)
    }
    // 同一门课两学期都有时留新的那条
    return found.distinctBy { it.code.ifBlank { it.name } }
}
