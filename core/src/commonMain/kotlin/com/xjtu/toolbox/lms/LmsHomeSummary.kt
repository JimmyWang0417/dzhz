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

/** 网络和离线共用活动选择、排序和链接。部分课程未缓存时不能断言没有作业。 */
fun lmsHomeSummary(
    perCourse: List<Pair<LmsCourseSummary, List<LmsActivity>>>,
    complete: Boolean = true,
): HomeStat {
    val inTerm = perCourse.map { it.first }
    val wanted = setOf(
        LmsActivityType.HOMEWORK,
        LmsActivityType.MATERIAL,
    )
    val all = perCourse.flatMap { (c, acts) -> acts.map { Triple(c.id, c.name, it) } }
    // 不再要求 published：活动列表接口返回的本就是学生可见的内容，而该字段在**列表**响应里
    // 常常缺失（详情接口才有），safeBoolean() 于是一律得到 false，把所有活动都滤没了。
    val acts = all.filter { it.third.type in wanted }
    if (acts.isEmpty()) return HomeStat("${inTerm.size} 门课程", if (complete) "本学期暂无作业或资料" else "部分课程活动未缓存",
        inTerm.take(PublicHomeCards.TILE_LINES).map { HomeLine(it.name, "app:${AppRoute.Lms(it.id).id}") })

    // 排序时间要逐级兜底：**部分作业既没有 updated_at 也没有 created_at**
    // （用户实测遇到过），只用这两个字段的话它们会以空串排到最后，永远选不中。
    // 作业还有截止/开始时间可用，最后才退回空串。截止优先读列表里的 deadline，
    // 与详情页、截止提醒同一口径（end_time 可能比真截止早）。
    val latest = acts.sortedByDescending { (_, _, a) ->
        a.updatedAt.ifBlank { a.createdAt }
            .ifBlank { a.deadline.orEmpty() }
            .ifBlank { a.endTime.orEmpty() }
            .ifBlank { a.startTime.orEmpty() }
    }.take(PublicHomeCards.TILE_LINES)

    fun label(triple: Triple<Int, String, LmsActivity>): String {
        val (_, course, a) = triple
        val kind = if (a.type == LmsActivityType.HOMEWORK) "作业" else "资料"
        return "$kind · ${a.title.ifBlank { course }.take(14)}"
    }
    return HomeStat(
        label(latest[0]),
        latest.getOrNull(1)?.let(::label),
        latest.map { t -> HomeLine("${t.second.take(6)} · ${t.third.title.ifBlank { "未命名" }}", "app:${AppRoute.Lms(t.first, t.third.id).id}") },
    )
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
