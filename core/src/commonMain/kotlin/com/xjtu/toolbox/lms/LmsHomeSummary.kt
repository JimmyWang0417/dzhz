package com.xjtu.toolbox.lms

import com.xjtu.toolbox.home.HomeLine
import com.xjtu.toolbox.home.HomeStat
import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomePreviewCache
import com.xjtu.toolbox.home.PublicHomeCards
import com.xjtu.toolbox.nav.AppRoute
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 只读现有课程列表和课纲。首页的短时限不能删掉思源页仍可使用的学期缓存。 */
internal suspend fun cachedLmsHome(cache: ScheduleCacheStore, clock: () -> Long): CachedHomeStat? {
    val preview = HomePreviewCache(cache, clock)
    val local = StoreLmsCache(preview)
    val courses = newestTermCourses(local.readCourses().orEmpty())
    if (courses.isEmpty()) return null
    var complete = true
    val perCourse = courses.map { course ->
        currentCoroutineContext().ensureActive()
        val outline = local.readOutline(course.id)
        val activities = outline?.activities ?: local.readActivities(course.id)
        if (activities == null || outline?.homeworkComplete == false) complete = false
        course to activities.orEmpty()
    }
    currentCoroutineContext().ensureActive()
    return CachedHomeStat(lmsHomeSummary(perCourse, complete), preview.validThrough)
}

/**
 * 选出"最新学期"的全部课程。
 *
 * 认不出学期的课（`academic_year` / `semester` 为 null）不参与，也不会被当成最新；
 * 一门都认不出时退化成不筛——宁可多查几门，也别让待办空着。
 */
fun newestTermCourses(courses: List<LmsCourseSummary>): List<LmsCourseSummary> {
    fun order(c: LmsCourseSummary) = lmsTermOrder(c.semester.code, c.academicYear.code)
    val newest = courses.mapNotNull(::order).maxOrNull() ?: return courses
    return courses.filter { order(it) == newest }
}

/**
 * 思源学期排序键：`2026-1` → `202601`，越大越新；认不出返回 null。
 *
 * 为什么不用 `academicYear.sort` + `semester.sort`：实测 `academic_year.sort` 恒为 0
 * （字段在，值不区分学年），退化后只剩 `semester.sort`，而它的顺序是**越旧越大**
 * （2025-1=5 > 2025-2=4 > 2026-1=1），于是"最新学期"恰好选中一年前那个。
 * `semester.name` / `real_name` 实测全是 null，`code` 是唯一单调可比的锚点。
 */
fun lmsTermOrder(semesterCode: String?, academicYearCode: String?): Int? {
    val year = semesterCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: academicYearCode?.substringBefore('-')?.trim()?.toIntOrNull()
        ?: return null
    val term = semesterCode?.substringAfter('-', "")?.trim()?.toIntOrNull() ?: 0
    return year * 100 + term
}
