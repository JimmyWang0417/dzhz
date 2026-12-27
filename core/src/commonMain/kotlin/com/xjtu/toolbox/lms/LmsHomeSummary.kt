package com.xjtu.toolbox.lms

import com.xjtu.toolbox.home.CachedHomeStat
import com.xjtu.toolbox.home.HomePreviewCache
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
