package com.xjtu.toolbox.schedule

internal data class ScheduleLoadProblem(val message: String, val loginRequired: Boolean = false)

/** 教务取数口暂不可用时，已保存凭据的账号仍可重试登录。空课表也算有效缓存。 */
internal fun offlineScheduleProblem(
    hasCachedCourses: Boolean,
    accountId: String,
    hasCredentials: Boolean,
): ScheduleLoadProblem? = when {
    hasCachedCourses -> null
    accountId.isEmpty() && !hasCredentials -> ScheduleLoadProblem("查看学校课表需要登录", loginRequired = true)
    else -> ScheduleLoadProblem("所选学期暂无缓存课表，请联网后重试")
}
