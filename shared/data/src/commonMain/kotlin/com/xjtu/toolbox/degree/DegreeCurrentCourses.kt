package com.xjtu.toolbox.degree

import com.xjtu.toolbox.auth.SessionManager
import com.xjtu.toolbox.auth.ensureSite
import com.xjtu.toolbox.schedule.JwxtScheduleApi
import com.xjtu.toolbox.schedule.ScheduleCache
import com.xjtu.toolbox.schedule.ScheduleCacheStore
import com.xjtu.toolbox.schedule.ScheduleSourceRouter

/** 通过各端的 JVM 课表缓存读取教务在修课程。 */
suspend fun degreeCurrentCourses(sessionManager: SessionManager, cache: ScheduleCacheStore): List<DegreeCurrentCourse> =
    collectDegreeCurrentCourses(
        currentTerm = { ScheduleCache.readCurrentTerm(cache) },
        loadCourses = { term ->
            if (!ScheduleCache.isReady(cache, term)) {
                val site = sessionManager.ensureSite("jwxt", silent = true)
                ScheduleSourceRouter.ensureCached(cache, JwxtScheduleApi(site), sessionManager, term)
            }
            (term ?: ScheduleCache.readCurrentTerm(cache))?.let { ScheduleCache.readCourses(cache, it) }.orEmpty()
        },
    )
